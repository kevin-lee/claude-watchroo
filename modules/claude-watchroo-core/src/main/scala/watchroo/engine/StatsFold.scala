package watchroo.engine

import cats.syntax.monoid.*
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
  permissionMode: Option[String],
  queuedPrompts: Int,
  lastRecordKind: Option[LastKind],
  lastActivityAt: Option[Instant],
  parseErrors: Long,
  seenUsageKeys: Set[String],
  outputHistory: Vector[Long],
  /* Required by the detail screen (§4.3, "last 10 assistant/user previews");
   * not in the §3.7 field list — flagged as a plan addition. */
  recentEvents: Vector[String]
) {
  def displayTitle: String =
    customTitle
      .orElse(title)
      .orElse(lastPrompt.map(_.take(60)))
      .getOrElse("(untitled)")
}

object SessionStats {
  val empty: SessionStats = SessionStats(
    totals = TokenUsage.empty,
    lastUsage = None,
    lastModel = None,
    assistantMessages = 0L,
    userMessages = 0L,
    toolCalls = 0L,
    pendingTools = VectorMap.empty,
    title = None,
    customTitle = None,
    lastPrompt = None,
    permissionMode = None,
    queuedPrompts = 0,
    lastRecordKind = None,
    lastActivityAt = None,
    parseErrors = 0L,
    seenUsageKeys = Set.empty,
    outputHistory = Vector.empty,
    recentEvents = Vector.empty
  )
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
          case _ => stats
        }
        val textPreview = blocks.collectFirst { case Block.TextBlock(preview) if preview.nonEmpty => preview }
        counted.copy(
          lastUsage = usage.orElse(counted.lastUsage),
          lastModel = model.orElse(counted.lastModel),
          assistantMessages = counted.assistantMessages + (if (unseen) 1L else 0L),
          toolCalls = counted.toolCalls + toolUses.size,
          pendingTools = counted.pendingTools ++ toolUses,
          seenUsageKeys = counted.seenUsageKeys + key,
          lastRecordKind = Some(LastKind.AssistantKind),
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
            lastRecordKind = Some(LastKind.UserKind),
            lastActivityAt = timestamp.orElse(cleared.lastActivityAt),
            recentEvents = textPreview
              .filter(_.nonEmpty)
              .fold(cleared.recentEvents)(preview => (cleared.recentEvents :+ s"❯ $preview").takeRight(RecentLimit))
          )

      case TranscriptRecord.Title(value, isCustom) =>
        if (isCustom) stats.copy(customTitle = Some(value)) else stats.copy(title = Some(value))

      case TranscriptRecord.LastPrompt(value) => stats.copy(lastPrompt = Some(value))

      case TranscriptRecord.ModeChange(mode) => stats.copy(permissionMode = Some(mode))

      case TranscriptRecord.QueueOp(operation) =>
        operation match {
          case "enqueue" => stats.copy(queuedPrompts = stats.queuedPrompts + 1)
          case "dequeue" | "remove" => stats.copy(queuedPrompts = math.max(0, stats.queuedPrompts - 1))
          case _ => stats
        }

      case TranscriptRecord.Unknown(_) => stats
    }

  def withParseError(stats: SessionStats): SessionStats =
    stats.copy(parseErrors = stats.parseErrors + 1)

  /* Staleness is presentation-only (dimmed "idle Xm"): see isStale. */
  def activity(stats: SessionStats, pidAlive: Boolean): ActivityStatus =
    if (!pidAlive) ActivityStatus.Ended
    else if (stats.pendingTools.nonEmpty) ActivityStatus.RunningTool(stats.pendingTools.values.toList)
    else
      stats.lastRecordKind match {
        case Some(LastKind.UserKind) => ActivityStatus.Working
        case Some(LastKind.AssistantKind) => ActivityStatus.WaitingForUser
        case None => ActivityStatus.Starting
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
