package watchroo.tui.views

import cats.syntax.all.*
import layoutz.*
import watchroo.domain.*
import watchroo.engine.*
import watchroo.tui.{format, MaskMode, Paint, UiConfig, UiState}

/** Three-pane layout: session list (2) | live detail of the cursor's session (8), with a status bar pinned to the
  * bottom. Frames are padded/truncated to a constant height so layoutz's repaint never leaves residue.
  */
object SplitView {

  private val SpinnerFrames = Vector("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

  private enum ZoomState {
    case Zoomed
    case Unzoomed
  }

  final private case class Geometry(paneHeight: Int, leftWidth: Int, rightWidth: Int)

  private def geometry(state: UiState, cfg: UiConfig): Geometry = {
    val barLines   = if (state.snapshot.totalParseErrors > 0L) 2 else 1
    val paneHeight = math.max(8, cfg.height - 1 - barLines - 1)
    val leftWidth  = math.max(18, cfg.width * 2 / 10)
    val rightWidth = math.max(30, cfg.width - leftWidth - 3)
    Geometry(paneHeight, leftWidth, rightWidth)
  }

  def render(state: UiState, cfg: UiConfig): Element = {
    val geo     = geometry(state, cfg)
    val paint   = Paint.from(cfg)
    val left    = leftPane(state, cfg, paint, geo.leftWidth, geo.paneHeight)
    val right   = DetailView.pane(state.snapshot.sessions.lift(state.selected), state, cfg, geo.rightWidth)
    val content = row(left, vr(geo.paneHeight), right)
    layout((padBottom(content, geo.paneHeight) :: bar(state, cfg, paint, ZoomState.Unzoomed))*)
  }

  def renderZoom(session: SessionView, state: UiState, cfg: UiConfig): Element = {
    val geo     = geometry(state, cfg)
    val paint   = Paint.from(cfg)
    val content = DetailView.pane(session.some, state, cfg, cfg.width - 2)
    layout((padBottom(content, geo.paneHeight) :: bar(state, cfg, paint, ZoomState.Zoomed))*)
  }

  private def leftPane(state: UiState, cfg: UiConfig, paint: Paint, width: Int, height: Int): Element = {
    val sessions                    = state.snapshot.sessions
    val lineElements: List[Element] =
      if (sessions.isEmpty) List(fitCell("no sessions", width): Element)
      else {
        val (slice, before, after) =
          if (sessions.sizeIs <= height) (sessions.zipWithIndex, 0, 0)
          else {
            val start = math.min(math.max(0, state.selected - height / 2), sessions.size - height)
            (sessions.zipWithIndex.slice(start, start + height), start, sessions.size - (start + height))
          }
        val rows: List[Element]    = slice.map {
          case (session, index) =>
            /* Fit first (plain string), paint the whole fitted line after. */
            val fitted  = listRow(session, index === state.selected, state.frame, width)
            val colored = activityPaint(paint, session, state, cfg)(fitted)
            if (index === state.selected) paint.bold(colored) else colored
        }
        val withUp = if (before > 0) rows.updated(0, paint.dim(fitCell(s"↑ $before more", width))) else rows
        if (after > 0) withUp.updated(withUp.size - 1, paint.dim(fitCell(s"↓ $after more", width))) else withUp
      }
    layout(lineElements*)
  }

  private def activityPaint(paint: Paint, session: SessionView, state: UiState, cfg: UiConfig): Element => Element =
    session.activity match {
      case ActivityStatus.Working => paint.ok
      case ActivityStatus.RunningTool(_) => paint.info
      case ActivityStatus.Starting => paint.calm
      case ActivityStatus.Ended => paint.err
      case ActivityStatus.WaitingForUser =>
        if (StatsFold.isStale(session.stats, state.snapshot.generatedAt, cfg.staleSeconds)) paint.dim
        else identity
    }

  private def listRow(session: SessionView, selected: Boolean, frame: Int, width: Int): String = {
    val marker     = if (selected) "▸" else " "
    val glyph      = statusGlyph(session.activity, frame)
    val pct        = format.pctText(session.contextPct)
    val nameBudget = math.max(4, width - 9)
    val rawName    = DetailView.sessionName(session)
    val name       = if (rawName.length > nameBudget) rawName.take(nameBudget - 1) + "…" else rawName
    val base       = s"$marker $glyph $name"
    val padded     = base.padTo(math.max(base.length, width - pct.length - 1), ' ')
    (padded + " " + pct).take(width).padTo(width, ' ')
  }

  private def statusGlyph(activity: ActivityStatus, frame: Int): String =
    activity match {
      case ActivityStatus.Working | ActivityStatus.RunningTool(_) => SpinnerFrames(frame % SpinnerFrames.size)
      case ActivityStatus.WaitingForUser => "·"
      case ActivityStatus.Starting => "○"
      case ActivityStatus.Ended => "✕"
    }

  /** Fixed frame height: truncate overflow (with a final ellipsis line) or pad with blank lines up to the target.
    */
  private def padBottom(element: Element, target: Int): Element = {
    val lines  = element.render.split("\n", -1).toList
    val fitted =
      if (lines.sizeIs > target) lines.take(math.max(0, target - 1)) :+ "…"
      else lines ::: List.fill(target - lines.size)("")
    fitted.mkString("\n")
  }

  private def bar(state: UiState, cfg: UiConfig, paint: Paint, zoomState: ZoomState): List[Element] = {
    val sessions   = state.snapshot.sessions
    val live       = sessions.count(_.activity =!= ActivityStatus.Ended)
    val totals     = sessions.map(_.stats.totals).foldLeft(TokenUsage.empty)(_ |+| _)
    val nav        = zoomState match {
      case ZoomState.Zoomed => "↑/↓ move · Esc back · ? help · q quit"
      case ZoomState.Unzoomed => "↑/↓ move · Enter zoom · ? help · q quit"
    }
    val maskText   = state.maskMode match {
      case MaskMode.ShowAll => ""
      case MaskMode.MaskSessionId => "mask: id · "
      case MaskMode.Privacy => "mask: privacy · "
    }
    val line1      =
      clipTo(s"$live live · Σ ${format.tokensSummary(totals)} (in/out/cacheR/cacheW) · $maskText$nav", cfg.width - 1)
    val errorLines =
      if (state.snapshot.totalParseErrors > 0L)
        List(paint.warn(clipTo(s"⚠ ${state.snapshot.totalParseErrors} parse errors", cfg.width - 1)))
      else Nil
    (hr: Element) :: (line1: Element) :: errorLines
  }

  private def clipTo(text: String, width: Int): String =
    if (text.length > width) text.take(math.max(1, width - 1)) + "…" else text

  private def fitCell(text: String, width: Int): String =
    text.take(width).padTo(width, ' ')
}
