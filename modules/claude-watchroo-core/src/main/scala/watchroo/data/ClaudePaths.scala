package watchroo.data

import cats.syntax.all.*
import fs2.io.file.Path
import watchroo.domain.*

final case class ClaudePaths(root: Path)

object ClaudePaths {

  extension (claudePaths: ClaudePaths) {
    def sessionsDir: Path = claudePaths.root / "sessions"

    def projectsDir: Path = claudePaths.root / "projects"

    def projectDir(slug: ProjectSlug): Path = claudePaths.projectsDir / slug.value

    def transcriptPath(slug: ProjectSlug, sessionId: SessionId): Path =
      claudePaths.projectDir(slug) / s"${sessionId.value}.jsonl"

    def sessionDir(slug: ProjectSlug, sessionId: SessionId): Path =
      claudePaths.projectDir(slug) / sessionId.value

    def subagentsDir(slug: ProjectSlug, sessionId: SessionId): Path =
      claudePaths.sessionDir(slug, sessionId) / "subagents"
  }

  def resolve(flagValue: Option[Path], env: Map[String, String]): Path =
    flagValue
      .orElse(env.get("CLAUDE_CONFIG_DIR").filter(_.nonEmpty).map(Path(_)))
      .getOrElse(Path(env.getOrElse("HOME", ".")) / ".claude")

  /* Slug rule (community-observed, verified locally on Claude Code 2.1.226):
   * every '/' and '.' in the absolute path becomes '-'. RegistryReader falls
   * back to a one-time glob when the derived path does not exist. */
  def slugify(path: String): ProjectSlug =
    ProjectSlug(path.map(c => if (c === '/' || c === '.') '-' else c))
}
