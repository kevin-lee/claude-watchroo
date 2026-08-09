package watchroo.data

import cats.effect.kernel.{Async, Clock}
import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import fs2.io.file.{Files, Path}
import watchroo.domain.*

object SubagentScanner {
  private val MetaPrefix = "agent-"
  private val MetaSuffix = ".meta.json"

  /** Lists `<sessionDir>/subagents/agent-*.meta.json` (read-only); a missing directory simply yields no subagents.
    */
  def scan[F[_]: Fx: Async](sessionDir: Path): F[(List[(AgentId, SubagentMeta)], List[Diagnostic])] = {
    val files = Files.forAsync[F]
    val dir   = sessionDir / "subagents"
    files.exists(dir).flatMap {
      case false => pureOf[F]((List.empty[(AgentId, SubagentMeta)], List.empty[Diagnostic]))
      case true =>
        files
          .list(dir)
          .filter { path =>
            val name = path.fileName.toString
            name.startsWith(MetaPrefix) && name.endsWith(MetaSuffix)
          }
          .evalMap(path => files.readUtf8(path).compile.string.attempt.map(path -> _))
          .compile
          .toList
          .flatMap { raws =>
            raws
              .traverse {
                case (path, contentOrError) =>
                  val agentId = AgentId(path.fileName.toString.stripPrefix(MetaPrefix).stripSuffix(MetaSuffix))
                  contentOrError
                    .left
                    .map(err => Option(err.getMessage).getOrElse(err.getClass.getName))
                    .flatMap(RegistryCodecs.decodeSubagentMeta) match {
                    case Right(meta) => pureOf[F]((agentId -> meta).asRight[Diagnostic])
                    case Left(error) =>
                      Clock[F]
                        .realTimeInstant
                        .map(now => Diagnostic(now, s"subagent-meta:${path.fileName}", error).asLeft)
                  }
              }
              .map(_.partitionMap(identity))
              .map { case (diagnostics, metas) => (metas, diagnostics) }
          }
    }
  }
}
