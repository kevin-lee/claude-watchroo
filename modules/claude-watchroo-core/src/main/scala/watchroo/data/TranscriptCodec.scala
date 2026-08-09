package watchroo.data

import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.*
import watchroo.domain.*

import java.time.Instant
import scala.util.Try

final case class RawBlock(
  `type`: Option[String] = None,
  id: Option[String] = None,
  name: Option[String] = None,
  tool_use_id: Option[String] = None,
  text: Option[String] = None
)

/** `message.content` is either a plain JSON string (~2% of user lines) or an array of content blocks; this wrapper
  * normalizes both shapes.
  */
final case class RawContent(blocks: List[RawBlock])

final case class RawUsage(
  input_tokens: Option[Long] = None,
  output_tokens: Option[Long] = None,
  cache_creation_input_tokens: Option[Long] = None,
  cache_read_input_tokens: Option[Long] = None
)

final case class RawMessage(
  id: Option[String] = None,
  role: Option[String] = None,
  model: Option[String] = None,
  usage: Option[RawUsage] = None,
  content: Option[RawContent] = None
)

/* All fields optional and unmapped record types funnel to Unknown: the
 * transcript schema is undocumented and drifts across Claude Code versions,
 * so decoding must never fail hard. `toolUseResult` and other heavy fields
 * are intentionally undeclared so jsoniter skips them. */
final case class RawLine(
  `type`: Option[String] = None,
  uuid: Option[String] = None,
  parentUuid: Option[String] = None,
  timestamp: Option[String] = None,
  requestId: Option[String] = None,
  isMeta: Option[Boolean] = None,
  isSidechain: Option[Boolean] = None,
  aiTitle: Option[String] = None,
  customTitle: Option[String] = None,
  lastPrompt: Option[String] = None,
  mode: Option[String] = None,
  operation: Option[String] = None,
  message: Option[RawMessage] = None
)

object TranscriptCodec {
  private val PreviewLength = 200

  private val blocksCodec: JsonValueCodec[List[RawBlock]] = JsonCodecMaker.make

  private given JsonValueCodec[RawContent] = new JsonValueCodec[RawContent] {
    override def decodeValue(in: JsonReader, default: RawContent): RawContent =
      if (in.isNextToken('"')) {
        in.rollbackToken()
        RawContent(List(RawBlock(`type` = Some("text"), text = Some(in.readString(null)))))
      } else {
        in.rollbackToken()
        RawContent(blocksCodec.decodeValue(in, blocksCodec.nullValue))
      }

    override def encodeValue(x: RawContent, out: JsonWriter): Unit =
      blocksCodec.encodeValue(x.blocks, out)

    override def nullValue: RawContent = RawContent(Nil)
  }

  /* Unknown JSON fields are skipped by jsoniter-scala's default
   * CodecMakerConfig — required for schema-drift tolerance. */
  private given lineCodec: JsonValueCodec[RawLine] = JsonCodecMaker.make

  def decodeLine(line: String): Either[String, TranscriptRecord] =
    Try(readFromString[RawLine](line))
      .toEither
      .left
      .map(err => Option(err.getMessage).getOrElse(err.getClass.getName))
      .map(toRecord)

  private def parseInstant(raw: Option[String]): Option[Instant] =
    raw.flatMap(s => Try(Instant.parse(s)).toOption)

  /* Previews must be single-line: embedded newlines make TUI frames taller
   * than their logical line count, which breaks layoutz's repaint math. */
  private def oneLine(text: String): String = text.replaceAll("\\s+", " ").trim

  private def toBlock(raw: RawBlock): Block =
    raw.`type` match {
      case Some("text") => Block.TextBlock(oneLine(raw.text.getOrElse("")).take(PreviewLength))
      case Some("thinking") => Block.ThinkingBlock
      case Some("tool_use") =>
        (raw.id, raw.name) match {
          case (Some(id), Some(name)) => Block.ToolUseBlock(ToolUseId(id), ToolName(name))
          case _ => Block.OtherBlock
        }
      case _ => Block.OtherBlock
    }

  private def toRecord(raw: RawLine): TranscriptRecord =
    raw.`type` match {
      case Some("assistant") =>
        val message = raw.message
        val usage   = message.flatMap(_.usage).map { u =>
          TokenUsage(
            input = u.input_tokens.getOrElse(0L),
            output = u.output_tokens.getOrElse(0L),
            cacheRead = u.cache_read_input_tokens.getOrElse(0L),
            cacheCreation = u.cache_creation_input_tokens.getOrElse(0L)
          )
        }
        val blocks  = message.flatMap(_.content).map(_.blocks).getOrElse(Nil).map(toBlock)
        TranscriptRecord.Assistant(
          uuid = raw.uuid,
          requestId = raw.requestId,
          messageId = message.flatMap(_.id),
          timestamp = parseInstant(raw.timestamp),
          model = message.flatMap(_.model).map(ModelName(_)),
          usage = usage,
          blocks = blocks
        )

      case Some("user") =>
        val blocks  = raw.message.flatMap(_.content).map(_.blocks).getOrElse(Nil)
        val closed  = blocks.filter(_.`type`.contains("tool_result")).flatMap(_.tool_use_id).map(ToolUseId(_))
        val preview = blocks
          .find(_.`type`.contains("text"))
          .flatMap(_.text)
          .map(t => oneLine(t).take(PreviewLength))
          .filter(_.nonEmpty)
        TranscriptRecord.User(
          timestamp = parseInstant(raw.timestamp),
          isMeta = raw.isMeta.getOrElse(false),
          closedToolUses = closed,
          textPreview = preview
        )

      case Some("ai-title") => raw.aiTitle.fold(unknown("ai-title"))(TranscriptRecord.Title(_, isCustom = false))
      case Some("custom-title") =>
        raw.customTitle.fold(unknown("custom-title"))(TranscriptRecord.Title(_, isCustom = true))
      case Some("last-prompt") => raw.lastPrompt.fold(unknown("last-prompt"))(TranscriptRecord.LastPrompt(_))
      case Some("mode") => raw.mode.fold(unknown("mode"))(TranscriptRecord.ModeChange(_))
      case Some("queue-operation") => raw.operation.fold(unknown("queue-operation"))(TranscriptRecord.QueueOp(_))
      case Some(other) => TranscriptRecord.Unknown(other)
      case None => TranscriptRecord.Unknown("<missing>")
    }

  private def unknown(recordType: String): TranscriptRecord = TranscriptRecord.Unknown(recordType)
}
