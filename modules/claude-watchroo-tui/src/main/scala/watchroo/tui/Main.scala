package watchroo.tui

import cats.data.ValidatedNel
import cats.effect.{ExitCode, IO}
import cats.syntax.all.*
import com.monovore.decline.{Opts, Visibility}
import com.monovore.decline.effect.CommandIOApp
import effectie.instances.ce3.ClockBasedTimeSource
import effectie.instances.ce3.fx.given
import effectie.time.TimeSource
import fs2.io.file.{Files, Path}
import watchroo.data.ClaudePaths
import watchroo.engine.{Engine, EngineConfig, TimingMode}

import scala.concurrent.duration.*

object Main
    extends CommandIOApp(
      name = "watchroo",
      header = "Live TUI monitor for local Claude Code sessions (reads ~/.claude, never writes to it)",
      version = watchroo.info.WatchrooInfo.version
    ) {

  private given timeSource: TimeSource[IO] = ClockBasedTimeSource[IO]

  private val claudeDirOpt: Opts[Option[Path]] =
    Opts
      .option[String]("claude-dir", "Claude Code data directory (default: $CLAUDE_CONFIG_DIR, else ~/.claude)")
      .map(Path(_))
      .orNone

  private val tailIntervalOpt: Opts[Int] =
    Opts.option[Int]("tail-interval-ms", "transcript poll interval in milliseconds").withDefault(500)

  private val registryIntervalOpt: Opts[Int] =
    Opts.option[Int]("registry-interval-ms", "session registry poll interval in milliseconds").withDefault(1000)

  private val staleSecondsOpt: Opts[Int] =
    Opts.option[Int]("stale-seconds", "seconds of inactivity before a waiting session renders as idle").withDefault(300)

  private val debugTimingOpt: Opts[TimingMode] =
    Opts
      .flag(
        "debug-timing",
        "emit one watchroo-timing line per measured engine stage to stderr",
        visibility = Visibility.Partial
      )
      .orFalse
      .map(enabled => if (enabled) TimingMode.Enabled else TimingMode.Disabled)

  private val contextWindowOpt: Opts[Map[String, Long]] =
    Opts
      .options[String]("context-window", "context window override by model prefix, e.g. claude-fable-5=1000000")
      .orEmpty
      .mapValidated(_.traverse(parseOverride).map(_.toMap))

  private val maskOpt: Opts[MaskMode] =
    Opts
      .option[String]("mask", "initial masking state: off, id, or privacy")
      .withDefault("off")
      .mapValidated(parseMaskMode)

  private def parseMaskMode(raw: String): ValidatedNel[String, MaskMode] =
    raw match {
      case "off" => MaskMode.ShowAll.validNel
      case "id" => MaskMode.MaskSessionId.validNel
      case "privacy" => MaskMode.Privacy.validNel
      case other => s"expected off, id or privacy but got '$other'".invalidNel
    }

  private def parseOverride(raw: String): ValidatedNel[String, (String, Long)] =
    raw.split('=') match {
      case Array(prefix, size) if prefix.nonEmpty =>
        size
          .toLongOption
          .filter(_ > 0L)
          .map(prefix -> _)
          .toValidNel(s"invalid context window size in '$raw'")
      case _ =>
        s"expected <modelPrefix>=<tokens> but got '$raw'".invalidNel
    }

  override def main: Opts[IO[ExitCode]] =
    (claudeDirOpt, tailIntervalOpt, registryIntervalOpt, staleSecondsOpt, contextWindowOpt, debugTimingOpt, maskOpt)
      .mapN(run)

  private def run(
    claudeDir: Option[Path],
    tailIntervalMs: Int,
    registryIntervalMs: Int,
    staleSeconds: Int,
    contextWindowOverrides: Map[String, Long],
    timingMode: TimingMode,
    initialMaskMode: MaskMode
  ): IO[ExitCode] =
    for {
      env <- IO(sys.env)
      root = ClaudePaths.resolve(claudeDir, env)
      exists <- Files.forAsync[IO].exists(root)
      code   <-
        if (!exists)
          IO.blocking(System.err.println(s"Claude Code data directory not found: $root")).as(ExitCode(1))
        else {
          val cfg = EngineConfig(
            tailInterval = tailIntervalMs.millis,
            registryInterval = registryIntervalMs.millis,
            staleSeconds = staleSeconds,
            contextWindowOverrides = contextWindowOverrides,
            timingMode = timingMode
          )
          terminalSize.flatMap {
            case (rows, cols) =>
              Engine.resource[IO](cfg, ClaudePaths(root)).use { bridge =>
                IO.blocking {
                  val home      = env.get("HOME").filter(_.nonEmpty)
                  val colorMode = if (env.contains("NO_COLOR")) ColorMode.Disabled else ColorMode.Enabled
                  val uiConfig  =
                    UiConfig(
                      format.tildify(root.toString, home),
                      staleSeconds,
                      cols,
                      rows,
                      home,
                      colorMode,
                      initialMaskMode
                    )
                  new WatchrooApp(bridge, uiConfig).run(tickIntervalMs = 50, renderIntervalMs = 50)
                }.as(ExitCode.Success)
              }
          }
        }
    } yield code

  /* Measured before layoutz starts. Cols: lines longer than the terminal
   * width wrap physically and break layoutz's logical-line repaint. Rows:
   * frames are padded/truncated to a constant height so the status bar stays
   * pinned to the bottom. */
  private def terminalSize: IO[(Int, Int)] =
    IO.blocking {
      import scala.sys.process.*
      scala
        .util
        .Try(Seq("sh", "-c", "stty size < /dev/tty 2>/dev/null").!!.trim.split("\\s+").toList)
        .toOption
        .collect { case List(rows, cols) => rows.toIntOption.zip(cols.toIntOption) }
        .flatten
        .filter { case (rows, cols) => rows > 0 && cols > 0 }
        .getOrElse((40, 80))
    }
}
