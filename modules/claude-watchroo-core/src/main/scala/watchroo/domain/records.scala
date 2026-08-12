package watchroo.domain

import java.time.Instant

enum Block {
  case TextBlock(preview: String)
  case ThinkingBlock
  case ToolUseBlock(id: ToolUseId, name: ToolName)
  case OtherBlock
}

enum TranscriptRecord {
  case Assistant(
    uuid: Option[String],
    requestId: Option[String],
    messageId: Option[String],
    timestamp: Option[Instant],
    model: Option[ModelName],
    usage: Option[TokenUsage],
    blocks: List[Block]
  )
  case User(
    timestamp: Option[Instant],
    isMeta: Boolean,
    closedToolUses: List[ToolUseId],
    textPreview: Option[String]
  )
  case AiTitle(value: String)
  case CustomTitle(value: String)
  case LastPrompt(value: String)
  case ModeChange(mode: PermissionMode)
  case QueueOp(operation: QueueOperation)
  case Unknown(recordType: String)
}
