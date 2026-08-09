package watchroo.engine

import hedgehog.*
import hedgehog.runner.*
import watchroo.domain.*

import java.time.Instant
import scala.collection.immutable.VectorMap

object ActivitySpec extends Properties {

  private val now = Instant.parse("2026-08-08T12:00:00Z")

  override def tests: List[Test] = List(
    example("dead pid wins over everything: Ended", exampleEnded),
    example("pending tools: RunningTool with tool names", exampleRunningTool),
    example("last record user: Working", exampleWorking),
    example("last record assistant, nothing pending: WaitingForUser", exampleWaiting),
    example("no records: Starting", exampleStarting),
    example("stale detection compares lastActivityAt against threshold", exampleStale)
  )

  def exampleEnded: Result = {
    val stats = SessionStats.empty.copy(pendingTools = VectorMap(ToolUseId("t1") -> ToolName("Bash")))
    StatsFold.activity(stats, pidAlive = false) ==== ActivityStatus.Ended
  }

  def exampleRunningTool: Result = {
    val stats = SessionStats
      .empty
      .copy(
        pendingTools = VectorMap(ToolUseId("t1") -> ToolName("Bash"), ToolUseId("t2") -> ToolName("Read")),
        lastRecordKind = Some(LastKind.AssistantKind)
      )
    StatsFold.activity(stats, pidAlive = true) ====
      ActivityStatus.RunningTool(List(ToolName("Bash"), ToolName("Read")))
  }

  def exampleWorking: Result = {
    val stats = SessionStats.empty.copy(lastRecordKind = Some(LastKind.UserKind))
    StatsFold.activity(stats, pidAlive = true) ==== ActivityStatus.Working
  }

  def exampleWaiting: Result = {
    val stats = SessionStats.empty.copy(lastRecordKind = Some(LastKind.AssistantKind))
    StatsFold.activity(stats, pidAlive = true) ==== ActivityStatus.WaitingForUser
  }

  def exampleStarting: Result =
    StatsFold.activity(SessionStats.empty, pidAlive = true) ==== ActivityStatus.Starting

  def exampleStale: Result = {
    val recent = SessionStats.empty.copy(lastActivityAt = Some(now.minusSeconds(60L)))
    val old    = SessionStats.empty.copy(lastActivityAt = Some(now.minusSeconds(600L)))
    Result.all(
      List(
        StatsFold.isStale(recent, now, staleSeconds = 300) ==== false,
        StatsFold.isStale(old, now, staleSeconds = 300) ==== true,
        StatsFold.isStale(SessionStats.empty, now, staleSeconds = 300) ==== false
      )
    )
  }
}
