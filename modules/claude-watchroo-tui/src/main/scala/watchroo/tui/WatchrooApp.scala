package watchroo.tui

import cats.syntax.all.*
import layoutz.*
import watchroo.domain.*
import watchroo.engine.*
import watchroo.tui.views.SplitView

enum ColorMode {
  case Enabled
  case Disabled
}

final case class UiConfig(
  rootLabel: String,
  staleSeconds: Int,
  width: Int,
  height: Int,
  home: Option[String],
  colorMode: ColorMode,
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
}

object MaskMode {
  extension (maskMode: MaskMode) {
    def next: MaskMode =
      maskMode match {
        case ShowAll => MaskSessionId
        case MaskSessionId => Privacy
        case Privacy => ShowAll
      }
  }
}

enum HelpVisibility {
  case Shown
  case Hidden
}

object HelpVisibility {
  extension (helpVisibility: HelpVisibility) {
    def toggled: HelpVisibility =
      helpVisibility match {
        case Shown => Hidden
        case Hidden => Shown
      }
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
  helpVisibility: HelpVisibility,
  maskMode: MaskMode
)

final class WatchrooApp(bridge: StateBridge, cfg: UiConfig) extends LayoutzApp[UiState, UiMsg] {

  override def init: (UiState, Cmd[UiMsg]) =
    (
      UiState(
        bridge.current,
        Screen.Split,
        0,
        0,
        helpVisibility = HelpVisibility.Hidden,
        maskMode = cfg.initialMaskMode
      ),
      Cmd.none
    )

  /* Key is an open, library-owned type with an unbounded Char case, so the
   * wildcard here cannot be replaced by explicit constructors. */
  override def subscriptions(state: UiState): Sub[UiMsg] =
    Sub.batch(
      Sub.time.everyMs(250L, UiMsg.Tick),
      Sub.onKeyPress {
        case Key.Char('q') => UiMsg.Quit.some
        case Key.Char('?') => UiMsg.ToggleHelp.some
        case Key.Char('p') => UiMsg.CycleMask.some
        case Key.Char('j') | Key.Down => UiMsg.MoveDown.some
        case Key.Char('k') | Key.Up => UiMsg.MoveUp.some
        case Key.Enter | Key.Char('l') => UiMsg.Open.some
        case Key.Escape | Key.Char('h') => UiMsg.Back.some
        case _ => none[UiMsg]
      }
    )

  override def update(msg: UiMsg, state: UiState): (UiState, Cmd[UiMsg]) =
    msg match {
      case UiMsg.Tick =>
        val snapshot   = bridge.current
        val clamped    = clampSelection(state.selected, snapshot)
        val nextScreen = state.screen match {
          case Screen.Zoom(id) if !snapshot.sessions.exists(_.meta.sessionId === id) => Screen.Split
          case Screen.Split | Screen.Zoom(_) => state.screen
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
          case Screen.Zoom(_) => (state, Cmd.none)
        }

      case UiMsg.Back =>
        state.helpVisibility match {
          case HelpVisibility.Shown => (state.copy(helpVisibility = HelpVisibility.Hidden), Cmd.none)
          case HelpVisibility.Hidden => (state.copy(screen = Screen.Split), Cmd.none)
        }

      case UiMsg.ToggleHelp => (state.copy(helpVisibility = state.helpVisibility.toggled), Cmd.none)

      case UiMsg.CycleMask => (state.copy(maskMode = state.maskMode.next), Cmd.none)
    }

  private def clampSelection(selected: Int, snapshot: DashboardSnapshot): Int =
    if (snapshot.sessions.isEmpty) 0
    else math.min(math.max(selected, 0), snapshot.sessions.size - 1)

  override def view(state: UiState): Element =
    state.helpVisibility match {
      case HelpVisibility.Shown => helpView
      case HelpVisibility.Hidden =>
        state.screen match {
          case Screen.Split => SplitView.render(state, cfg)
          case Screen.Zoom(id) =>
            state.snapshot.sessions.find(_.meta.sessionId === id) match {
              case Some(sessionView) => SplitView.renderZoom(sessionView, state, cfg)
              case None => SplitView.render(state, cfg)
            }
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
