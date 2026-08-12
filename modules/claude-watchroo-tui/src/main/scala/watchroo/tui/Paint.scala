package watchroo.tui

import layoutz.*

/** Conditional color layer. When disabled, `Color.NoColor` / `Style.NoStyle` wrappers render byte-identical output to
  * the uncolored TUI.
  *
  * Iron rule: fit/measure plain strings first, paint whole fitted lines/elements after — never measure a colored
  * string.
  */
final class Paint(colorMode: ColorMode) {

  private def colored(color: Color)(element: Element): Element =
    (colorMode match {
      case ColorMode.Enabled => color
      case ColorMode.Disabled => Color.NoColor
    })(element)

  private def styled(s: Style)(element: Element): Element =
    style(colorMode match {
      case ColorMode.Enabled => s
      case ColorMode.Disabled => Style.NoStyle
    })(element)

  def ok(element: Element): Element = colored(Color.Green)(element)

  def info(element: Element): Element = colored(Color.Cyan)(element)

  def warn(element: Element): Element = colored(Color.Yellow)(element)

  def err(element: Element): Element = colored(Color.Red)(element)

  def calm(element: Element): Element = colored(Color.Blue)(element)

  def dim(element: Element): Element = styled(Style.Dim)(element)

  def bold(element: Element): Element = styled(Style.Bold)(element)

  /** Context-usage color, matching Kevin's statusline thresholds. */
  def ctx(pct: Double)(element: Element): Element =
    if (pct < 0.70) ok(element)
    else if (pct < 0.90) warn(element)
    else err(element)
}

object Paint {
  def from(cfg: UiConfig): Paint = new Paint(cfg.colorMode)
}
