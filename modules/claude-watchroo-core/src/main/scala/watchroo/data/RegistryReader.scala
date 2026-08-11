package watchroo.data

import cats.effect.kernel.Async
import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import effectie.time.TimeSource
import fs2.io.file.{Files, Path}
import refined4s.types.numeric.PosInt
import watchroo.domain.*
import watchroo.engine.Timing

import java.time.Instant

final case class KnownPaths(slug: ProjectSlug, transcriptPath: Path, sessionDir: Path)

final case class LiveSessionMeta(
  sessionId: SessionId,
  pid: Pid,
  cwd: String,
  name: Option[SessionName],
  startedAt: Instant,
  version: Option[String],
  entrypoint: Option[String],
  slug: ProjectSlug,
  transcriptPath: Path,
  sessionDir: Path,
  alive: Boolean
)

object RegistryReader {

  /** Reads the live-session registry (read-only), pid-checks every entry and resolves transcript locations. `known`
    * short-circuits re-resolution for sessions we already track, so the glob fallback runs at most once per session.
    */
  def read[F[*]: {Fx, Async, TimeSource}](
    paths: ClaudePaths,
    isAlive: Pid => F[Boolean],
    known: Map[SessionId, KnownPaths],
    timing: Timing[F]
  ): F[(List[LiveSessionMeta], List[Diagnostic])] = {
    val files = Files.forAsync[F]
    files.exists(paths.sessionsDir).flatMap {
      case false => pureOf[F]((List.empty[LiveSessionMeta], List.empty[Diagnostic]))
      case true =>
        timing
          .time("registry.read")(
            files
              .list(paths.sessionsDir)
              .filter(_.fileName.toString.endsWith(".json"))
              .evalMap(path => files.readUtf8(path).compile.string.attempt.map(path -> _))
              .compile
              .toList
          )
          .flatMap { raws =>
            raws
              .traverse { case (path, contentOrError) => toMeta(paths, isAlive, known, timing, path, contentOrError) }
              .map(_.partitionMap(identity))
              .map { case (diagnostics, metas) => (metas, diagnostics) }
          }
    }
  }

  private def toMeta[F[*]: {Fx, Async, TimeSource}](
    paths: ClaudePaths,
    isAlive: Pid => F[Boolean],
    known: Map[SessionId, KnownPaths],
    timing: Timing[F],
    path: Path,
    contentOrError: Either[Throwable, String]
  ): F[Either[Diagnostic, LiveSessionMeta]] = {
    val decoded =
      for {
        content <- contentOrError.left.map(err => Option(err.getMessage).getOrElse(err.getClass.getName))
        entry   <- RegistryCodecs.decodeRegistryEntry(content)
        pid     <- PosInt.from(entry.pid)
      } yield (entry, pid)

    decoded match {
      case Left(error) =>
        TimeSource[F].currentTime().map(now => Diagnostic(now, s"registry:${path.fileName}", error).asLeft)
      case Right((entry, pid)) =>
        val sessionId = SessionId(entry.sessionId)
        for {
          alive    <- isAlive(pid)
          resolved <- resolvePaths(paths, known, timing, sessionId, entry.cwd)
        } yield LiveSessionMeta(
          sessionId = sessionId,
          pid = pid,
          cwd = entry.cwd,
          name = entry.name.map(SessionName(_)),
          startedAt = Instant.ofEpochMilli(entry.startedAt),
          version = entry.version,
          entrypoint = entry.entrypoint,
          slug = resolved.slug,
          transcriptPath = resolved.transcriptPath,
          sessionDir = resolved.sessionDir,
          alive = alive
        ).asRight
    }
  }

  private def resolvePaths[F[*]: {Fx, Async}](
    paths: ClaudePaths,
    known: Map[SessionId, KnownPaths],
    timing: Timing[F],
    sessionId: SessionId,
    cwd: String
  ): F[KnownPaths] =
    known.get(sessionId) match {
      case Some(resolved) => pureOf[F](resolved)
      case None =>
        timing.time("registry.resolve.miss") {
          val slug    = ClaudePaths.slugify(cwd)
          val derived = KnownPaths(slug, paths.transcriptPath(slug, sessionId), paths.sessionDir(slug, sessionId))
          Files.forAsync[F].exists(derived.transcriptPath).flatMap {
            case true => pureOf[F](derived)
            case false => timing.time("registry.glob")(globFallback(paths, sessionId, derived))
          }
        }
    }

  /* The slug rule is community-observed; when the derived path is absent,
   * search every project dir for `<sessionId>.jsonl` before giving up. */
  private def globFallback[F[*]: {Fx, Async}](
    paths: ClaudePaths,
    sessionId: SessionId,
    derived: KnownPaths
  ): F[KnownPaths] = {
    val files    = Files.forAsync[F]
    val fileName = s"${sessionId.value}.jsonl"
    files.exists(paths.projectsDir).flatMap {
      case false => pureOf[F](derived)
      case true =>
        files
          .list(paths.projectsDir)
          .evalFilter(dir =>
            files.isDirectory(dir).flatMap(isDir => if (isDir) files.exists(dir / fileName) else false.pure[F])
          )
          .head
          .compile
          .last
          .map {
            case Some(dir) =>
              KnownPaths(ProjectSlug(dir.fileName.toString), dir / fileName, dir / sessionId.value)
            case None => derived
          }
    }
  }
}
