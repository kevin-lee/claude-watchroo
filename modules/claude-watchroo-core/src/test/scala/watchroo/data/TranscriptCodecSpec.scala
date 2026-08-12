package watchroo.data

import hedgehog.*
import hedgehog.runner.*
import io.circe.{Json, JsonObject}
import watchroo.Fixtures
import watchroo.domain.*

import java.time.Instant

object TranscriptCodecSpec extends Properties {

  override def tests: List[Test] = List(
    example("assistant line decodes with usage, model, and tool_use", exampleAssistant),
    example("duplicate twin shares requestId and messageId", exampleTwin),
    example("user tool_result line closes the tool use", exampleUserToolResult),
    example("user string content decodes as a text preview", exampleUserString),
    example("multi-line content collapses to a single-line preview", exampleUserMultiline),
    example("meta user line keeps isMeta", exampleUserMeta),
    example("ai-title decodes", exampleAiTitle),
    example("custom-title decodes", exampleCustomTitle),
    example("last-prompt decodes", exampleLastPrompt),
    example("mode decodes", exampleMode),
    example("queue-operation decodes", exampleQueue),
    example("an unrecognized queue operation maps to Unknown", exampleQueueUnknownOperation),
    example("unknown record type maps to Unknown", exampleUnknown),
    example("malformed JSON yields Left, never throws", exampleMalformed),
    property("injecting unknown JSON fields does not change the decoded record", propExtraFields)
  )

  def exampleAssistant: Result =
    TranscriptCodec.decodeLine(Fixtures.assistantWithToolUse) match {
      case Right(TranscriptRecord.Assistant(uuid, requestId, messageId, timestamp, model, usage, blocks)) =>
        Result.all(
          List(
            uuid ==== Some("uuid-a1"),
            requestId ==== Some("req-1"),
            messageId ==== Some("msg-1"),
            timestamp ==== Some(Instant.parse("2026-08-08T10:00:00.000Z")),
            model ==== Some(ModelName("claude-fable-5")),
            usage ==== Some(TokenUsage(input = 100L, output = 50L, cacheRead = 1000L, cacheCreation = 200L)),
            blocks ==== List(
              Block.TextBlock("Let me check."),
              Block.ToolUseBlock(ToolUseId("toolu_001"), ToolName("Bash"))
            )
          )
        )
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleTwin: Result =
    TranscriptCodec.decodeLine(Fixtures.assistantDuplicateTwin) match {
      case Right(TranscriptRecord.Assistant(_, requestId, messageId, _, _, usage, _)) =>
        Result.all(
          List(
            requestId ==== Some("req-1"),
            messageId ==== Some("msg-1"),
            usage ==== Some(TokenUsage(input = 100L, output = 50L, cacheRead = 1000L, cacheCreation = 200L))
          )
        )
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleUserToolResult: Result =
    TranscriptCodec.decodeLine(Fixtures.userToolResult) match {
      case Right(TranscriptRecord.User(_, isMeta, closed, preview)) =>
        Result.all(
          List(
            isMeta ==== false,
            closed ==== List(ToolUseId("toolu_001")),
            preview ==== None
          )
        )
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleUserString: Result =
    TranscriptCodec.decodeLine(Fixtures.userStringContent) match {
      case Right(TranscriptRecord.User(_, isMeta, closed, preview)) =>
        Result.all(List(isMeta ==== false, closed ==== Nil, preview ==== Some("hello there")))
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleUserMultiline: Result =
    TranscriptCodec.decodeLine(Fixtures.userMultilineContent) match {
      case Right(TranscriptRecord.User(_, _, _, preview)) =>
        preview ==== Some("hello there ## C heading")
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleUserMeta: Result =
    TranscriptCodec.decodeLine(Fixtures.userMetaText) match {
      case Right(TranscriptRecord.User(_, isMeta, _, preview)) =>
        Result.all(List(isMeta ==== true, preview ==== Some("meta reminder")))
      case other => Result.failure.log(s"unexpected: $other")
    }

  def exampleAiTitle: Result =
    TranscriptCodec.decodeLine(Fixtures.aiTitle) ==== Right(TranscriptRecord.AiTitle("Fix the tailer"))

  def exampleCustomTitle: Result =
    TranscriptCodec.decodeLine(Fixtures.customTitle) ==== Right(TranscriptRecord.CustomTitle("My session"))

  def exampleLastPrompt: Result =
    TranscriptCodec.decodeLine(Fixtures.lastPrompt) ==== Right(TranscriptRecord.LastPrompt("do the thing"))

  def exampleMode: Result =
    TranscriptCodec.decodeLine(Fixtures.modeNormal) ==== Right(TranscriptRecord.ModeChange(PermissionMode("normal")))

  def exampleQueue: Result =
    Result.all(
      List(
        TranscriptCodec.decodeLine(Fixtures.queueEnqueue) ==== Right(TranscriptRecord.QueueOp(QueueOperation.Enqueue)),
        TranscriptCodec.decodeLine(Fixtures.queueDequeue) ==== Right(TranscriptRecord.QueueOp(QueueOperation.Dequeue))
      )
    )

  def exampleQueueUnknownOperation: Result =
    TranscriptCodec.decodeLine(Fixtures.queueUnknownOperation) ==== Right(TranscriptRecord.Unknown("queue-operation"))

  def exampleUnknown: Result =
    TranscriptCodec.decodeLine(Fixtures.unknownType) ==== Right(TranscriptRecord.Unknown("file-history-snapshot"))

  def exampleMalformed: Result =
    TranscriptCodec.decodeLine(Fixtures.malformed).isLeft ==== true

  private val knownTopLevelKeys: Set[String] = Set(
    "type",
    "uuid",
    "parentUuid",
    "timestamp",
    "requestId",
    "isMeta",
    "isSidechain",
    "aiTitle",
    "customTitle",
    "lastPrompt",
    "mode",
    "operation",
    "message"
  )

  private def fieldNameGen: Gen[String] =
    Gen.string(Gen.alpha, Range.linear(1, 10)).map(name => if (knownTopLevelKeys.contains(name)) s"x$name" else name)

  private def jsonValueGen: Gen[Json] =
    Gen.choice1(
      Gen.string(Gen.alphaNum, Range.linear(0, 12)).map(Json.fromString),
      Gen.int(Range.linear(-1000, 1000)).map(Json.fromInt),
      Gen.boolean.map(Json.fromBoolean),
      Gen.constant(Json.Null),
      Gen.string(Gen.alphaNum, Range.linear(0, 6)).map(s => Json.arr(Json.fromString(s), Json.fromInt(1))),
      Gen.string(Gen.alphaNum, Range.linear(0, 6)).map(s => Json.obj("nested" -> Json.fromString(s)))
    )

  def propExtraFields: Property =
    for {
      fields <- Gen.list(fieldNameGen.flatMap(n => jsonValueGen.map(n -> _)), Range.linear(1, 5)).forAll
    } yield {
      val originalDecoded = TranscriptCodec.decodeLine(Fixtures.assistantWithToolUse)
      val modified        =
        io.circe
          .parser
          .parse(Fixtures.assistantWithToolUse)
          .map { json =>
            val withTop = fields.foldLeft(json.asObject.getOrElse(JsonObject.empty)) {
              case (obj, (k, v)) =>
                obj.add(k, v)
            }
            Json.fromJsonObject(withTop).noSpaces
          }
          .getOrElse("")
      TranscriptCodec.decodeLine(modified) ==== originalDecoded
    }
}
