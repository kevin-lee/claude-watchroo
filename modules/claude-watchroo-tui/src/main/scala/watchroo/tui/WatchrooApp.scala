package watchroo.tui

import layoutz.*
import watchroo.domain.*
import watchroo.engine.*
import watchroo.tui.views.SplitView

final case class UiConfig(
  rootLabel: String,
  staleSeconds: Int,
  width: Int,
  height: Int,
  home: Option[String],
  colorEnabled: Boolean,
  initialMaskMode: MaskMode
)

enum Screen {
  case Split
  case Zoom(sessionId: SessionId)
}

enum MaskMode {
  case ShowAll
  case MaskSessionId
  case Privacy

  def next: MaskMode = this match {
    case ShowAll => MaskSessionId
    case MaskSessionId => Privacy
    case Privacy => ShowAll
  }
}

enum UiMsg {
  case Tick
  case MoveUp
  case MoveDown
  case Open
  case Back
  case ToggleHelp
  case CycleMask
  case Quit
}

final case class UiState(
  snapshot: DashboardSnapshot,
  screen: Screen,
  selected: Int,
  frame: Int,
  showHelp: Boolean,
  maskMode: MaskMode
)

final class WatchrooApp(bridge: StateBridge, cfg: UiConfig) extends LayoutzApp[UiState, UiMsg] {

  override def init: (UiState, Cmd[UiMsg]) =
    (UiState(bridge.current, Screen.Split, 0, 0, showHelp = false, maskMode = cfg.initialMaskMode), Cmd.none)

  override def subscriptions(state: UiState): Sub[UiMsg] =
    Sub.batch(
      Sub.time.everyMs(250L, UiMsg.Tick),
      Sub.onKeyPress {
        case Key.Char('q') => Some(UiMsg.Quit)
        case Key.Char('?') => Some(UiMsg.ToggleHelp)
        case Key.Char('p') => Some(UiMsg.CycleMask)
        case Key.Char('j') | Key.Down => Some(UiMsg.MoveDown)
        case Key.Char('k') | Key.Up => Some(UiMsg.MoveUp)
        case Key.Enter | Key.Char('l') => Some(UiMsg.Open)
        case Key.Escape | Key.Char('h') => Some(UiMsg.Back)
        case _ => None
      }
    )

  override def update(msg: UiMsg, state: UiState): (UiState, Cmd[UiMsg]) =
    msg match {
      case UiMsg.Tick =>
        val snapshot   = bridge.current
        val clamped    = clampSelection(state.selected, snapshot)
        val nextScreen = state.screen match {
          case Screen.Zoom(id) if !snapshot.sessions.exists(_.meta.sessionId == id) => Screen.Split
          case other => other
        }
        (state.copy(snapshot = snapshot, selected = clamped, frame = state.frame + 1, screen = nextScreen), Cmd.none)

      case UiMsg.Quit => (state, Cmd.exit)

      case UiMsg.MoveDown =>
        (state.copy(selected = clampSelection(state.selected + 1, state.snapshot)), Cmd.none)

      case UiMsg.MoveUp =>
        (state.copy(selected = clampSelection(state.selected - 1, state.snapshot)), Cmd.none)

      case UiMsg.Open =>
        state.screen match {
          case Screen.Split =>
            state.snapshot.sessions.lift(state.selected) match {
              case Some(view) => (state.copy(screen = Screen.Zoom(view.meta.sessionId)), Cmd.none)
              case None => (state, Cmd.none)
            }
          case _ => (state, Cmd.none)
        }

      case UiMsg.Back =>
        if (state.showHelp) (state.copy(showHelp = false), Cmd.none)
        else (state.copy(screen = Screen.Split), Cmd.none)

      case UiMsg.ToggleHelp => (state.copy(showHelp = !state.showHelp), Cmd.none)

      case UiMsg.CycleMask => (state.copy(maskMode = state.maskMode.next), Cmd.none)
    }

  private def clampSelection(selected: Int, snapshot: DashboardSnapshot): Int =
    if (snapshot.sessions.isEmpty) 0
    else math.min(math.max(selected, 0), snapshot.sessions.size - 1)

  override def view(state: UiState): Element =
    if (state.showHelp) helpView
    else
      state.screen match {
        case Screen.Split => SplitView.render(state, cfg)
        case Screen.Zoom(id) =>
          state.snapshot.sessions.find(_.meta.sessionId == id) match {
            case Some(sessionView) => SplitView.renderZoom(sessionView, state, cfg)
            case None => SplitView.render(state, cfg)
          }
      }

  private val helpView: Element =
    box("help")(
      ul(
        "↑/k, ↓/j — move selection (detail follows the cursor)",
        "Enter/l  — zoom the detail full-width",
        "Esc/h    — back / close help",
        "?        — toggle this help",
        "p        — cycle masking: show all → session id → privacy",
        "q, Ctrl+Q — quit"
      )
    )
}
