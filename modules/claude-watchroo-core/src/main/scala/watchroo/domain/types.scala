package watchroo.domain

import cats.Eq
import cats.kernel.Monoid
import cats.syntax.all.*
import refined4s.*
import refined4s.modules.cats.derivation.CatsEq
import refined4s.types.numeric.PosInt

import java.time.Instant

type SessionId = SessionId.Type
object SessionId extends Newtype[String], CatsEq[String]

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

type Cwd = Cwd.Type
object Cwd extends Newtype[String]

type ClaudeVersion = ClaudeVersion.Type
object ClaudeVersion extends Newtype[String]

type Entrypoint = Entrypoint.Type
object Entrypoint extends Newtype[String]

type PermissionMode = PermissionMode.Type
object PermissionMode extends Newtype[String]

type Pid = Pid.Type
object Pid extends Newtype[PosInt]

final case class TokenUsage(input: Long, output: Long, cacheRead: Long, cacheCreation: Long)
object TokenUsage {
  val empty: TokenUsage = TokenUsage(0L, 0L, 0L, 0L)

  extension (tokenUsage: TokenUsage) {
    def contextEstimate: Long = tokenUsage.input + tokenUsage.cacheRead + tokenUsage.cacheCreation
  }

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

/** Whether the OS process behind a session is still running. */
enum Liveness {
  case Alive
  case Dead
}
object Liveness {
  extension (liveness: Liveness) {
    def isAlive: Boolean =
      liveness match {
        case Alive => true
        case Dead => false
      }
  }
}

/** Whether the tool call that spawned a subagent is still open. */
enum AgentActivity {
  case Active
  case Idle
}

enum QueueOperation {
  case Enqueue
  case Dequeue
  case Remove
}
object QueueOperation {

  /* The transcript carries the operation as a free-form string; anything
   * unrecognized decodes as TranscriptRecord.Unknown rather than a QueueOp
   * that every consumer would have to remember to ignore. */
  def from(raw: String): Option[QueueOperation] =
    raw match {
      case "enqueue" => Enqueue.some
      case "dequeue" => Dequeue.some
      case "remove" => Remove.some
      case _ => none[QueueOperation]
    }
}

enum ActivityStatus {
  case Starting
  case Working
  case RunningTool(tools: List[ToolName])
  case WaitingForUser
  case Ended
}
object ActivityStatus {
  given eq: Eq[ActivityStatus] = Eq.fromUniversalEquals
}

final case class Diagnostic(at: Instant, source: Diagnostic.Source, message: Diagnostic.Message)
object Diagnostic {
  type Source = Source.Type
  object Source extends Newtype[String]

  type Message = Message.Type
  object Message extends Newtype[String]
}
