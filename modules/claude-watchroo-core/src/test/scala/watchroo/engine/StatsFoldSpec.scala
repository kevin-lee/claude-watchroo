package watchroo.engine

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import watchroo.Fixtures
import watchroo.data.TranscriptCodec
import watchroo.domain.*

import java.time.Instant

object StatsFoldSpec extends Properties {

  override def tests: List[Test] = List(
    example("duplicate assistant lines count usage exactly once", exampleDedup),
    example("tool_use opens and tool_result closes pending tools", examplePendingTools),
    example("title precedence: custom > ai > lastPrompt > (untitled)", exampleTitlePrecedence),
    property("queued prompts never go below zero", propQueueFloor),
    property("totals equal the Monoid sum of unique usages regardless of duplication", propUniqueSum)
  )

  private def fold(lines: List[String]): SessionStats =
    lines.foldLeft(SessionStats.empty) { (stats, line) =>
      TranscriptCodec.decodeLine(line).fold(_ => StatsFold.withParseError(stats), StatsFold.step(stats, _))
    }

  def exampleDedup: Result = {
    val stats = fold(List(Fixtures.assistantWithToolUse, Fixtures.assistantDuplicateTwin))
    Result.all(
      List(
        stats.totals ==== TokenUsage(input = 100L, output = 50L, cacheRead = 1000L, cacheCreation = 200L),
        stats.assistantMessages ==== 1L,
        stats.outputHistory ==== Vector(50L)
      )
    )
  }

  def examplePendingTools: Result = {
    val open   = fold(List(Fixtures.assistantWithToolUse))
    val closed = fold(List(Fixtures.assistantWithToolUse, Fixtures.userToolResult))
    Result.all(
      List(
        open.pendingTools.toList ==== List(ToolUseId("toolu_001") -> ToolName("Bash")),
        closed.pendingTools.isEmpty ==== true,
        closed.toolCalls ==== 1L
      )
    )
  }

  def exampleTitlePrecedence: Result = {
    val none   = SessionStats.empty
    val prompt = fold(List(Fixtures.lastPrompt))
    val ai     = fold(List(Fixtures.lastPrompt, Fixtures.aiTitle))
    val custom = fold(List(Fixtures.lastPrompt, Fixtures.aiTitle, Fixtures.customTitle))
    Result.all(
      List(
        none.displayTitle ==== "(untitled)",
        prompt.displayTitle ==== "do the thing",
        ai.displayTitle ==== "Fix the tailer",
        custom.displayTitle ==== "My session"
      )
    )
  }

  def propQueueFloor: Property =
    for {
      ops <- Gen
               .list(
                 Gen.element1(QueueOperation.Enqueue, QueueOperation.Dequeue, QueueOperation.Remove),
                 Range.linear(0, 30)
               )
               .forAll
    } yield {
      val stats = ops.foldLeft(SessionStats.empty)((s, op) => StatsFold.step(s, TranscriptRecord.QueueOp(op)))
      Result.assert(stats.queuedPrompts >= 0)
    }

  private def usageGen: Gen[TokenUsage] =
    for {
      input         <- Gen.long(Range.linear(0L, 100000L))
      output        <- Gen.long(Range.linear(0L, 100000L))
      cacheRead     <- Gen.long(Range.linear(0L, 100000L))
      cacheCreation <- Gen.long(Range.linear(0L, 100000L))
    } yield TokenUsage(input, output, cacheRead, cacheCreation)

  def propUniqueSum: Property =
    for {
      usages    <- Gen.list(usageGen, Range.linear(0, 10)).forAll
      dupCounts <- Gen.list(Gen.int(Range.linear(1, 3)), Range.linear(0, 10)).forAll
    } yield {
      val unique  = usages.zipWithIndex
      val records = unique.flatMap {
        case (usage, index) =>
          val copies = dupCounts.lift(index).getOrElse(1)
          List.fill(copies)(
            TranscriptRecord.Assistant(
              uuid = s"uuid-$index".some,
              requestId = s"req-$index".some,
              messageId = s"msg-$index".some,
              timestamp = none[Instant],
              model = none[ModelName],
              usage = usage.some,
              blocks = Nil
            )
          )
      }
      val stats   = records.foldLeft(SessionStats.empty)(StatsFold.step)
      Result.all(
        List(
          stats.totals ==== usages.combineAll,
          stats.assistantMessages ==== unique.size.toLong
        )
      )
    }
}
