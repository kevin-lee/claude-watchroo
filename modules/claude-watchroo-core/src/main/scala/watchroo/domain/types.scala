package watchroo.domain

import cats.kernel.Monoid
import refined4s.*
import refined4s.types.numeric.PosInt

import java.time.Instant

type SessionId = SessionId.Type
object SessionId extends Newtype[String]

type ProjectSlug = ProjectSlug.Type
object ProjectSlug extends Newtype[String]

type SessionName = SessionName.Type
object SessionName extends Newtype[String]

type ModelName = ModelName.Type
object ModelName extends Newtype[String]

type AgentId = AgentId.Type
object AgentId extends Newtype[String]

type ToolName = ToolName.Type
object ToolName extends Newtype[String]

type ToolUseId = ToolUseId.Type
object ToolUseId extends Newtype[String]

type Pid = PosInt

final case class TokenUsage(input: Long, output: Long, cacheRead: Long, cacheCreation: Long) {
  def contextEstimate: Long = input + cacheRead + cacheCreation
}
object TokenUsage {
  val empty: TokenUsage = TokenUsage(0L, 0L, 0L, 0L)

  given monoid: Monoid[TokenUsage] =
    Monoid.instance(
      empty,
      (a, b) =>
        TokenUsage(
          input = a.input + b.input,
          output = a.output + b.output,
          cacheRead = a.cacheRead + b.cacheRead,
          cacheCreation = a.cacheCreation + b.cacheCreation
        )
    )
}

enum ActivityStatus {
  case Starting
  case Working
  case RunningTool(tools: List[ToolName])
  case WaitingForUser
  case Ended
}

final case class Diagnostic(at: Instant, source: String, message: String)
