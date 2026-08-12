package watchroo.data

import cats.effect.kernel.Async
import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import effectie.time.TimeSource
import fs2.io.file.{Files, Path}
import watchroo.domain.*

object SubagentScanner {
  private val MetaPrefix = "agent-"
  private val MetaSuffix = ".meta.json"

  private def agentIdOf(path: Path): AgentId =
    AgentId(path.fileName.toString.stripPrefix(MetaPrefix).stripSuffix(MetaSuffix))

  /** Lists `<sessionDir>/subagents/agent-*.meta.json` (read-only); a missing directory simply yields no subagents.
    * Meta files are written once and never change, so ids in `knownIds` are skipped before any read or decode and
    * only newly-seen agents are returned.
    */
  def scan[F[*]: {Fx, Async, TimeSource}](
    sessionDir: Path,
    knownIds: Set[AgentId]
  ): F[(List[(AgentId, SubagentMeta)], List[Diagnostic])] = {
    val files = Files.forAsync[F]
    val dir   = sessionDir / "subagents"
    files.exists(dir).flatMap {
      case false => pureOf[F]((List.empty[(AgentId, SubagentMeta)], List.empty[Diagnostic]))
      case true =>
        files
          .list(dir)
          .filter { path =>
            val name = path.fileName.toString
            name.startsWith(MetaPrefix) && name.endsWith(MetaSuffix) && !knownIds.contains(agentIdOf(path))
          }
          .evalMap(path => files.readUtf8(path).compile.string.attempt.map(path -> _))
          .compile
          .toList
          .flatMap { raws =>
            raws
              .traverse {
                case (path, contentOrError) =>
                  val agentId = agentIdOf(path)
                  contentOrError
                    .left
                    .map(err => Option(err.getMessage).getOrElse(err.getClass.getName))
                    .flatMap(RegistryCodecs.decodeSubagentMeta) match {
                    case Right(meta) => pureOf[F]((agentId -> meta).asRight[Diagnostic])
                    case Left(error) =>
                      TimeSource[F]
                        .currentTime()
                        .map { now =>
                          Diagnostic(
                            now,
                            Diagnostic.Source(s"subagent-meta:${path.fileName}"),
                            Diagnostic.Message(error)
                          ).asLeft
                        }
                  }
              }
              .map(_.partitionMap(identity))
              .map { case (diagnostics, metas) => (metas, diagnostics) }
          }
    }
  }
}
