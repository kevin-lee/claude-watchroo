package watchroo.engine

import cats.syntax.all.*
import watchroo.domain.*

import java.time.{Duration, Instant}
import scala.collection.immutable.VectorMap

enum LastKind {
  case AssistantKind, UserKind
}

final case class SessionStats(
  totals: TokenUsage,
  lastUsage: Option[TokenUsage],
  lastModel: Option[ModelName],
  assistantMessages: Long,
  userMessages: Long,
  toolCalls: Long,
  pendingTools: VectorMap[ToolUseId, ToolName],
  title: Option[String],
  customTitle: Option[String],
  lastPrompt: Option[String],
  permissionMode: Option[PermissionMode],
  queuedPrompts: Int,
  lastRecordKind: Option[LastKind],
  lastActivityAt: Option[Instant],
  parseErrors: Long,
  seenUsageKeys: Set[String],
  outputHistory: Vector[Long],
  /* Required by the detail screen (§4.3, "last 10 assistant/user previews");
   * not in the §3.7 field list — flagged as a plan addition. */
  recentEvents: Vector[String]
)

object SessionStats {
  val empty: SessionStats = SessionStats(
    totals = TokenUsage.empty,
    lastUsage = none[TokenUsage],
    lastModel = none[ModelName],
    assistantMessages = 0L,
    userMessages = 0L,
    toolCalls = 0L,
    pendingTools = VectorMap.empty,
    title = none[String],
    customTitle = none[String],
    lastPrompt = none[String],
    permissionMode = none[PermissionMode],
    queuedPrompts = 0,
    lastRecordKind = none[LastKind],
    lastActivityAt = none[Instant],
    parseErrors = 0L,
    seenUsageKeys = Set.empty,
    outputHistory = Vector.empty,
    recentEvents = Vector.empty
  )

  extension (sessionStats: SessionStats) {
    def displayTitle: String =
      sessionStats
        .customTitle
        .orElse(sessionStats.title)
        .orElse(sessionStats.lastPrompt.map(_.take(60)))
        .getOrElse("(untitled)")
  }
}

object StatsFold {
  val DefaultWindowSize: Long = 200_000L
  val LargeWindowSize: Long   = 1_000_000L
  private val HistoryLimit    = 50
  private val RecentLimit     = 10

  def step(stats: SessionStats, record: TranscriptRecord): SessionStats =
    record match {
      case TranscriptRecord.Assistant(uuid, requestId, messageId, timestamp, model, usage, blocks) =>
        /* One API response is split into multiple assistant lines sharing
         * requestId / message.id with identical usage — count usage once. */
        val key         = requestId.getOrElse("") + "/" + messageId.orElse(uuid).getOrElse("")
        val unseen      = !stats.seenUsageKeys.contains(key)
        val toolUses    = blocks.collect { case Block.ToolUseBlock(id, name) => (id, name) }
        val counted     = usage match {
          case Some(u) if unseen =>
            stats.copy(
              totals = stats.totals |+| u,
              outputHistory = (stats.outputHistory :+ u.output).takeRight(HistoryLimit)
            )
          case Some(_) | None => stats
        }
        val textPreview = blocks.collectFirst { case Block.TextBlock(preview) if preview.nonEmpty => preview }
        counted.copy(
          lastUsage = usage.orElse(counted.lastUsage),
          lastModel = model.orElse(counted.lastModel),
          assistantMessages = counted.assistantMessages + (if (unseen) 1L else 0L),
          toolCalls = counted.toolCalls + toolUses.size,
          pendingTools = counted.pendingTools ++ toolUses,
          seenUsageKeys = counted.seenUsageKeys + key,
          lastRecordKind = LastKind.AssistantKind.some,
          lastActivityAt = timestamp.orElse(counted.lastActivityAt),
          recentEvents = textPreview.fold(counted.recentEvents)(preview =>
            (counted.recentEvents :+ s"⏺ $preview").takeRight(RecentLimit)
          )
        )

      case TranscriptRecord.User(timestamp, isMeta, closedToolUses, textPreview) =>
        val cleared = stats.copy(pendingTools = stats.pendingTools -- closedToolUses)
        if (isMeta) cleared
        else
          cleared.copy(
            userMessages = cleared.userMessages + (if (textPreview.exists(_.nonEmpty)) 1L else 0L),
            lastRecordKind = LastKind.UserKind.some,
            lastActivityAt = timestamp.orElse(cleared.lastActivityAt),
            recentEvents = textPreview
              .filter(_.nonEmpty)
              .fold(cleared.recentEvents)(preview => (cleared.recentEvents :+ s"❯ $preview").takeRight(RecentLimit))
          )

      case TranscriptRecord.AiTitle(value) => stats.copy(title = value.some)

      case TranscriptRecord.CustomTitle(value) => stats.copy(customTitle = value.some)

      case TranscriptRecord.LastPrompt(value) => stats.copy(lastPrompt = value.some)

      case TranscriptRecord.ModeChange(mode) => stats.copy(permissionMode = mode.some)

      case TranscriptRecord.QueueOp(operation) =>
        operation match {
          case QueueOperation.Enqueue => stats.copy(queuedPrompts = stats.queuedPrompts + 1)
          case QueueOperation.Dequeue | QueueOperation.Remove =>
            stats.copy(queuedPrompts = math.max(0, stats.queuedPrompts - 1))
        }

      case TranscriptRecord.Unknown(_) => stats
    }

  def withParseError(stats: SessionStats): SessionStats =
    stats.copy(parseErrors = stats.parseErrors + 1)

  /* Staleness is presentation-only (dimmed "idle Xm"): see isStale. */
  def activity(stats: SessionStats, liveness: Liveness): ActivityStatus =
    liveness match {
      case Liveness.Dead => ActivityStatus.Ended
      case Liveness.Alive =>
        if (stats.pendingTools.nonEmpty) ActivityStatus.RunningTool(stats.pendingTools.values.toList)
        else
          stats.lastRecordKind match {
            case Some(LastKind.UserKind) => ActivityStatus.Working
            case Some(LastKind.AssistantKind) => ActivityStatus.WaitingForUser
            case None => ActivityStatus.Starting
          }
    }

  def isStale(stats: SessionStats, now: Instant, staleSeconds: Int): Boolean =
    stats.lastActivityAt.exists(at => Duration.between(at, now).getSeconds > staleSeconds.toLong)

  def windowSizeFor(model: Option[ModelName], maxObservedContextEstimate: Long, overrides: Map[String, Long]): Long = {
    val fromOverride =
      model.flatMap { m =>
        overrides
          .toList
          .filter { case (prefix, _) => m.value.startsWith(prefix) }
          .sortBy { case (prefix, _) => -prefix.length }
          .headOption
          .map { case (_, size) => size }
      }
    fromOverride.getOrElse(
      if (maxObservedContextEstimate > DefaultWindowSize) LargeWindowSize else DefaultWindowSize
    )
  }
}
