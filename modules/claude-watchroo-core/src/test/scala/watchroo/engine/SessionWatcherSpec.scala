package watchroo.engine

import hedgehog.*
import hedgehog.runner.*
import watchroo.domain.*

import scala.collection.immutable.VectorMap

object SessionWatcherSpec extends Properties {

  override def tests: List[Test] = List(
    property("merging only unseen metas is identical to merging a full re-read", propMergeSkipEquivalence)
  )

  def propMergeSkipEquivalence: Property =
    for {
      existingIds <- Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 6)), Range.linear(0, 8)).map(_.distinct).forAll
      scannedIds  <- Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 6)), Range.linear(0, 8)).map(_.distinct).forAll
    } yield {
      val agents   = VectorMap.from(existingIds.map(id => AgentId(id) -> s"state-$id"))
      val fullScan = scannedIds.map(id => AgentId(id) -> s"meta-$id")
      val newOnly  = fullScan.filter { case (id, _) => !agents.contains(id) }

      val merged     = SessionWatcher.mergeNew(agents, newOnly)(meta => s"init-$meta")
      val fullMerged = SessionWatcher.mergeNew(agents, fullScan)(meta => s"init-$meta")

      Result.all(
        List(
          (merged.toList ==== fullMerged.toList).log("same entries in the same insertion order"),
          Result
            .assert(agents.forall { case (id, state) => merged.get(id).contains(state) })
            .log("existing agent states untouched")
        )
      )
    }
}
