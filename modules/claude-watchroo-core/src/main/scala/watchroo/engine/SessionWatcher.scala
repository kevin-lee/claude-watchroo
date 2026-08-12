package watchroo.engine

import cats.effect.kernel.Async
import cats.syntax.all.*
import effectie.core.Fx
import effectie.time.TimeSource
import fs2.Stream
import watchroo.data.*
import watchroo.domain.*

import java.time.Instant
import scala.collection.immutable.VectorMap

final case class SubagentView(id: AgentId, meta: SubagentMeta, totals: TokenUsage, agentActivity: AgentActivity)

final case class SessionView(
  meta: LiveSessionMeta,
  stats: SessionStats,
  activity: ActivityStatus,
  windowSize: Long,
  subagents: List[SubagentView],
  endedAt: Option[Instant]
)

object SessionView {
  extension (sessionView: SessionView) {
    def contextPct: Double =
      sessionView.stats.lastUsage.fold(0.0)(u => u.contextEstimate.toDouble / sessionView.windowSize.toDouble)
  }
}

final case class SessionUpdate(sessionId: SessionId, view: SessionView)

final case class DashboardSnapshot(
  sessions: List[SessionView],
  generatedAt: Instant,
  totalParseErrors: Long,
  diagnostics: Vector[Diagnostic]
)

object DashboardSnapshot {
  def empty(at: Instant): DashboardSnapshot = DashboardSnapshot(List.empty, at, 0L, Vector.empty)
}

object SessionWatcher {
  private val SubagentScanEveryNTicks = 4L

  final private case class AgentState(meta: SubagentMeta, tail: TailState, stats: SessionStats)

  final private case class WState(
    tick: Long,
    tail: TailState,
    stats: SessionStats,
    maxObserved: Long,
    agents: VectorMap[AgentId, AgentState]
  )

  private object WState {
    val initial: WState = WState(0L, TailState.initial, SessionStats.empty, 0L, VectorMap.empty)
  }

  def stream[F[*]: {Fx, Async, TimeSource}](
    cfg: EngineConfig,
    meta: LiveSessionMeta,
    pidLiveness: Pid => F[Liveness]
  ): Stream[F, SessionUpdate] = {
    val timing = new Timing[F](cfg.timingMode)
    Stream
      .awakeEvery[F](cfg.tailInterval)
      .evalMapAccumulate(WState.initial)((st, _) =>
        timing.time("session.tick")(tick(cfg, meta, pidLiveness, timing, st))
      )
      .map { case (_, update) => update }
  }

  private def foldLines(stats: SessionStats, lines: List[String]): SessionStats =
    lines.foldLeft(stats) { (acc, line) =>
      if (line.isBlank) acc
      else
        TranscriptCodec.decodeLine(line) match {
          case Right(record) => StatsFold.step(acc, record)
          case Left(_) => StatsFold.withParseError(acc)
        }
    }

  private def tick[F[*]: {Fx, Async, TimeSource}](
    cfg: EngineConfig,
    meta: LiveSessionMeta,
    pidLiveness: Pid => F[Liveness],
    timing: Timing[F],
    st: WState
  ): F[(WState, SessionUpdate)] =
    for {
      stepped <- timing.time("session.tail")(FileTailer.step(meta.transcriptPath, st.tail))
      (tail2, stats2) = stepped match {
                          case (tail, TailEvent.Lines(lines)) => (tail, foldLines(st.stats, lines))
                          case (tail, TailEvent.Truncated) => (tail, SessionStats.empty)
                          case (tail, TailEvent.Missing) => (tail, st.stats)
                        }
      agents2  <-
        if (st.tick % SubagentScanEveryNTicks === 0L)
          timing.time("session.refreshAgents")(refreshAgents(meta, timing, st.agents))
        else st.agents.pure[F]
      liveness <- pidLiveness(meta.pid)
      maxObserved    = math.max(st.maxObserved, stats2.lastUsage.map(_.contextEstimate).getOrElse(0L))
      windowSize     = StatsFold.windowSizeFor(stats2.lastModel, maxObserved, cfg.contextWindowOverrides)
      activityStatus = StatsFold.activity(stats2, liveness)
      subagentViews  = agents2.toList.map {
                         case (id, agent) =>
                           SubagentView(
                             id = id,
                             meta = agent.meta,
                             totals = agent.stats.totals,
                             agentActivity =
                               if (agent.meta.toolUseId.exists(t => stats2.pendingTools.contains(ToolUseId(t))))
                                 AgentActivity.Active
                               else AgentActivity.Idle
                           )
                       }
      view           = SessionView(meta, stats2, activityStatus, windowSize, subagentViews, endedAt = none[Instant])
    } yield (WState(st.tick + 1L, tail2, stats2, maxObserved, agents2), SessionUpdate(meta.sessionId, view))

  /** Pure merge of scanned metas into the known-agent map: existing ids keep their state untouched, new ids are
    * appended in scan order. Extracted for property testing.
    */
  private[engine] def mergeNew[M, A](agents: VectorMap[AgentId, A], metas: List[(AgentId, M)])(
    init: M => A
  ): VectorMap[AgentId, A] =
    metas.foldLeft(agents) {
      case (acc, (id, meta)) =>
        if (acc.contains(id)) acc
        else acc.updated(id, init(meta))
    }

  private def refreshAgents[F[*]: {Fx, Async, TimeSource}](
    meta: LiveSessionMeta,
    timing: Timing[F],
    agents: VectorMap[AgentId, AgentState]
  ): F[VectorMap[AgentId, AgentState]] =
    for {
      scanned <- timing.time("session.scanAgents")(SubagentScanner.scan(meta.sessionDir, agents.keySet))
      (metas, _) = scanned
      withNew    = mergeNew(agents, metas)(agentMeta => AgentState(agentMeta, TailState.initial, SessionStats.empty))
      refreshed <- withNew.toList.traverse {
                     case (id, agent) =>
                       val transcript = meta.sessionDir / "subagents" / s"agent-${id.value}.jsonl"
                       FileTailer.step(transcript, agent.tail).map {
                         case (tail, TailEvent.Lines(lines)) =>
                           id -> agent.copy(tail = tail, stats = foldLines(agent.stats, lines))
                         case (tail, TailEvent.Truncated) => id -> agent.copy(tail = tail, stats = SessionStats.empty)
                         case (tail, TailEvent.Missing) => id   -> agent.copy(tail = tail)
                       }
                   }
    } yield VectorMap.from(refreshed)
}
