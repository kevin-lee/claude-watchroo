package watchroo.data

import fs2.io.file.Path
import watchroo.domain.*

final case class ClaudePaths(root: Path) {
  def sessionsDir: Path = root / "sessions"

  def projectsDir: Path = root / "projects"

  def projectDir(slug: ProjectSlug): Path = projectsDir / slug.value

  def transcriptPath(slug: ProjectSlug, sessionId: SessionId): Path =
    projectDir(slug) / s"${sessionId.value}.jsonl"

  def sessionDir(slug: ProjectSlug, sessionId: SessionId): Path =
    projectDir(slug) / sessionId.value

  def subagentsDir(slug: ProjectSlug, sessionId: SessionId): Path =
    sessionDir(slug, sessionId) / "subagents"
}

object ClaudePaths {
  def resolve(flagValue: Option[Path], env: Map[String, String]): Path =
    flagValue
      .orElse(env.get("CLAUDE_CONFIG_DIR").filter(_.nonEmpty).map(Path(_)))
      .getOrElse(Path(env.getOrElse("HOME", ".")) / ".claude")

  /* Slug rule (community-observed, verified locally on Claude Code 2.1.226):
   * every '/' and '.' in the absolute cwd becomes '-'. RegistryReader falls
   * back to a one-time glob when the derived path does not exist. */
  def slugify(cwd: String): ProjectSlug =
    ProjectSlug(cwd.map(c => if (c == '/' || c == '.') '-' else c))
}
