package watchroo.engine

import fs2.io.file.Path
import hedgehog.*
import hedgehog.runner.*
import watchroo.data.KnownPaths
import watchroo.domain.*

object PathsCacheSpec extends Properties {

  override def tests: List[Test] = List(
    property("retains exactly the registry ids plus the view-backed cached ids", propRetention),
    property("prefers the previously cached entry over a re-resolved one", propPrefersPrevious),
    example("a dead-but-present registry id stays cached without a view, then drops with the file", exampleDeadEntry)
  )

  private def knownPaths(id: SessionId, tag: String): KnownPaths =
    KnownPaths(
      slug = ProjectSlug(s"-tmp-$tag"),
      transcriptPath = Path(s"/tmp/$tag/${id.value}.jsonl"),
      sessionDir = Path(s"/tmp/$tag/${id.value}")
    )

  private val genIds: Gen[List[SessionId]] =
    Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 6)), Range.linear(0, 10)).map(_.distinct.map(SessionId(_)))

  def propRetention: Property =
    for {
      prevIds <- genIds.forAll
      resIds  <- genIds.forAll
      viewIds <- genIds.forAll
    } yield {
      val previous = prevIds.map(id => id -> knownPaths(id, "prev")).toMap
      val resolved = resIds.map(id => id -> knownPaths(id, "res")).toMap
      val views    = viewIds.toSet
      val result   = PathsCache.update(previous, resolved, views)
      (result.keySet ==== (resolved.keySet ++ previous.keySet.intersect(views)))
        .log("survivors = registry ids + previously cached ids that still have a view")
    }

  def propPrefersPrevious: Property =
    for {
      prevIds <- genIds.forAll
      resIds  <- genIds.forAll
      viewIds <- genIds.forAll
    } yield {
      val previous = prevIds.map(id => id -> knownPaths(id, "prev")).toMap
      val resolved = resIds.map(id => id -> knownPaths(id, "res")).toMap
      val result   = PathsCache.update(previous, resolved, viewIds.toSet)
      Result.all(
        result.toList.map {
          case (id, paths) =>
            previous.get(id) match {
              case Some(cached) => (paths ==== cached).log(s"kept cached entry for ${id.value}")
              case None => (paths ==== knownPaths(id, "res")).log(s"took resolved entry for ${id.value}")
            }
        }
      )
    }

  def exampleDeadEntry: Result = {
    val id       = SessionId("dead-1")
    val resolved = Map(id -> knownPaths(id, "res"))
    val cached   = PathsCache.update(Map.empty, resolved, Set.empty)
    val dropped  = PathsCache.update(cached, Map.empty, Set.empty)
    Result.all(
      List(
        (cached ==== resolved).log("dead entry cached while its registry file exists"),
        (dropped ==== Map.empty[SessionId, KnownPaths]).log("dead entry dropped once the registry file is gone")
      )
    )
  }
}
