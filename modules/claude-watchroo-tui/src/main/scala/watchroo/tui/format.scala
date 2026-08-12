package watchroo.tui

import cats.syntax.all.*
import watchroo.data.ClaudePaths
import watchroo.domain.TokenUsage

import java.time.{Duration, Instant}

object format {

  def humanTokens(n: Long): String =
    if (n >= 1000000L) trimmed(n / 1000000.0) + "M"
    else if (n >= 1000L) trimmed(n / 1000.0) + "k"
    else n.toString

  private def trimmed(value: Double): String = {
    val rounded = math.round(value * 10.0) / 10.0
    if (rounded === math.floor(rounded)) rounded.toLong.toString else rounded.toString
  }

  def humanDuration(duration: Duration): String = {
    val total   = math.max(0L, duration.getSeconds)
    val hours   = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total  % 60L
    if (hours > 0L) s"${hours}h ${minutes}m"
    else if (minutes > 0L) s"${minutes}m ${seconds}s"
    else s"${seconds}s"
  }

  def agoText(now: Instant, at: Instant): String =
    humanDuration(Duration.between(at, now)) + " ago"

  /** Renders a path under the home directory with a leading `~`. */
  def tildify(path: String, home: Option[String]): String =
    home.filter(_.nonEmpty).fold(path) { h =>
      if (path === h) "~"
      else if (path.startsWith(h + "/")) "~" + path.drop(h.length)
      else path
    }

  /** Path shortened from the middle to fit the given width budget, keeping as many trailing segments as possible:
    * `~/…/public/claude-watchroo`.
    */
  def fitPath(path: String, budget: Int): String =
    if (path.length <= budget) path
    else {
      val segments  = path.split('/').toList
      val head      = segments.headOption.getOrElse("")
      val shortened = (segments.length - 2 to 1 by -1)
        .view
        .map(keep => s"$head/…/${segments.takeRight(keep).mkString("/")}")
        .find(_.length <= budget)
      shortened.getOrElse("…" + path.takeRight(math.max(1, budget - 1)))
    }

  /** Length-preserving partial mask: the first 8 characters stay visible, after that only `-` survives and every other
    * character becomes `*`.
    */
  def maskSessionId(value: String): String =
    value.zipWithIndex.map { case (c, i) => if (i < 8 || c === '-') c else '*' }.mkString

  /** Replaces every occurrence of the home directory and of its slugified form (per the `~/.claude/projects` dir
    * naming) with `~`.
    */
  def redactHome(text: String, home: Option[String]): String =
    home.filter(_.length > 1).fold(text) { h =>
      text.replace(h, "~").replace(ClaudePaths.slugify(h).value, "~")
    }

  /** Path collapsed to its first and last segments: `~/…/claude-watchroo`. Paths with at most two segments are returned
    * unchanged.
    */
  def privacyPath(path: String): String = {
    val segments = path.split('/')
    if (segments.length <= 2) path
    else s"${segments.head}/…/${segments.last}"
  }

  def pctText(pct: Double): String = s"${math.round(clampPct(pct) * 100.0)}%"

  def clampPct(pct: Double): Double = math.min(math.max(pct, 0.0), 1.0)

  def tokensSummary(usage: TokenUsage): String =
    s"${humanTokens(usage.input)}/${humanTokens(usage.output)}/${humanTokens(usage.cacheRead)}/${humanTokens(usage.cacheCreation)}"
}
