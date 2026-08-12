package watchroo.engine

import cats.syntax.all.*
import fs2.io.file.Path
import hedgehog.*
import hedgehog.runner.*
import refined4s.types.numeric.PosInt
import watchroo.data.LiveSessionMeta
import watchroo.domain.*

import java.time.Instant

object RegistryDiffSpec extends Properties {

  override def tests: List[Test] = List(
    property("spawn only alive sessions not yet watched; stop watched sessions gone or dead", propDiff),
    example("dead registry entry is never spawned and is stopped when watched", exampleDeadPid)
  )

  private def meta(id: String, liveness: Liveness): LiveSessionMeta =
    LiveSessionMeta(
      sessionId = SessionId(id),
      pid = Pid(PosInt(1234)),
      cwd = Cwd("/tmp/project"),
      name = SessionName(s"name-$id").some,
      startedAt = Instant.parse("2026-08-08T10:00:00Z"),
      version = ClaudeVersion("2.1.226").some,
      entrypoint = Entrypoint("cli").some,
      slug = ProjectSlug("-tmp-project"),
      transcriptPath = Path(s"/tmp/project/$id.jsonl"),
      sessionDir = Path(s"/tmp/project/$id"),
      liveness = liveness
    )

  def propDiff: Property =
    for {
      currentIds   <- Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 6)), Range.linear(0, 8)).map(_.distinct).forAll
      registryIds  <- Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 6)), Range.linear(0, 8)).map(_.distinct).forAll
      livenessList <- Gen.list(Gen.element1(Liveness.Alive, Liveness.Dead), Range.linear(0, 8)).forAll
    } yield {
      val current  = currentIds.map(SessionId(_)).toSet
      val registry = registryIds.zipWithIndex.map {
        case (id, i) => meta(id, livenessList.lift(i).getOrElse(Liveness.Alive))
      }
      val decision = RegistryDiff.diff(current, registry)

      val aliveIds = registry.filter(_.liveness.isAlive).map(_.sessionId).toSet
      Result.all(
        List(
          Result
            .assert(decision.toSpawn.forall(m => m.liveness.isAlive && !current.contains(m.sessionId)))
            .log("spawn invariant"),
          (decision.toSpawn.map(_.sessionId).toSet ==== (aliveIds -- current)).log("spawn = alive minus current"),
          (decision.toStop ==== (current -- aliveIds)).log("stop = current minus alive")
        )
      )
    }

  def exampleDeadPid: Result = {
    val dead     = meta("dead-1", Liveness.Dead)
    val decision = RegistryDiff.diff(Set(SessionId("dead-1")), List(dead))
    Result.all(
      List(
        decision.toSpawn ==== Nil,
        decision.toStop ==== Set(SessionId("dead-1"))
      )
    )
  }
}
