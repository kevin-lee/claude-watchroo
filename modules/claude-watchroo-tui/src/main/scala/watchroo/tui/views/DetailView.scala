package watchroo.tui.views

import cats.syntax.all.*
import layoutz.*
import watchroo.domain.*
import watchroo.engine.*
import watchroo.tui.{format, MaskMode, Paint, UiConfig, UiState}

object DetailView {

  def pane(session: Option[SessionView], state: UiState, cfg: UiConfig, width: Int): Element =
    session match {
      case None => "no live Claude Code sessions found"
      case Some(current) => renderSession(current, state, cfg, width)
    }

  private def renderSession(session: SessionView, state: UiState, cfg: UiConfig, width: Int): Element = {
    val stats    = session.stats
    val now      = state.snapshot.generatedAt
    val paint    = Paint.from(cfg)
    val budget   = math.max(20, width - 4)
    val maskMode = state.maskMode

    def clip(text: String): String =
      if (text.length > budget) text.take(budget - 1) + "…" else text

    def redact(text: String): String =
      maskMode match {
        case MaskMode.Privacy => format.redactHome(text, cfg.home)
        case MaskMode.ShowAll | MaskMode.MaskSessionId => text
      }

    val sessionIdText =
      maskMode match {
        case MaskMode.ShowAll => session.meta.sessionId.value
        case MaskMode.MaskSessionId | MaskMode.Privacy => format.maskSessionId(session.meta.sessionId.value)
      }

    val projectPath = {
      val tildified = format.tildify(session.meta.cwd.value, cfg.home)
      maskMode match {
        case MaskMode.Privacy => format.privacyPath(tildified)
        case MaskMode.ShowAll | MaskMode.MaskSessionId => tildified
      }
    }

    val info = kv(
      ("session", sessionIdText),
      ("pid", session.meta.pid.toValue.toString),
      ("project", format.fitPath(projectPath, math.max(20, budget - 20))),
      ("model", s"${modelText(session)} · ${format.humanTokens(session.windowSize)} window"),
      ("entrypoint", session.meta.entrypoint.fold("-")(_.value)),
      ("version", session.meta.version.fold("-")(_.value)),
      ("mode", stats.permissionMode.fold("-")(_.value)),
      ("started", s"${session.meta.startedAt} (${format.agoText(now, session.meta.startedAt)})"),
      ("queued prompts", stats.queuedPrompts.toString)
    )

    val usageCards = row(
      statusCard("cumulative in/out/cacheR/cacheW", format.tokensSummary(stats.totals)),
      statusCard("last response", stats.lastUsage.fold("-")(format.tokensSummary)),
      statusCard("status", statusCell(session, state, cfg))
    )

    val contextBar = paint.ctx(session.contextPct)(inlineBar("context", format.clampPct(session.contextPct)))

    val outputSpark: Element =
      if (stats.outputHistory.isEmpty) empty
      else
        layout(sectionHeading(paint, "output tokens per response"), heatSparkline(paint, stats.outputHistory, budget))

    val agents: Element =
      if (session.subagents.isEmpty) empty
      else {
        val children = session.subagents.map { agent =>
          val glyph = agent.agentActivity match {
            case AgentActivity.Active => "⚡ "
            case AgentActivity.Idle => ""
          }
          val kind  = agent.meta.agentType.getOrElse("agent")
          val desc  = agent.meta.description.fold("")(d => s" — $d")
          tree(clip(redact(s"$glyph$kind$desc (${format.tokensSummary(agent.totals)})")))
        }
        tree("subagents")(children*)
      }

    val recent: Element =
      if (stats.recentEvents.isEmpty) empty
      else layout(sectionHeading(paint, "recent"), ul(stats.recentEvents.map(e => clip(redact(e)): Element)*))

    layout(
      paint.bold(clip(s"❯ ${stats.displayTitle}")),
      hr,
      info,
      usageCards,
      contextBar,
      outputSpark,
      agents,
      recent
    )
  }

  private def sectionHeading(paint: Paint, title: String): Element =
    paint.info(s"═══ $title ═══")

  private val SparkBlocks = "▁▂▃▄▅▆▇█"

  /* Per-bar heat coloring by height relative to the visible window's max:
   * dim < 25% ≤ green < 50% ≤ yellow < 75% ≤ red. Bars are painted
   * individually after glyph selection (fit first, paint after). */
  private def heatSparkline(paint: Paint, values: Vector[Long], budget: Int): Element = {
    val visible = values.takeRight(math.max(1, budget))
    val max     = math.max(1L, visible.max)
    val cells   = visible.map { value =>
      val ratio = value.toDouble / max.toDouble
      val glyph = SparkBlocks(math.min(SparkBlocks.length - 1, (ratio * SparkBlocks.length).toInt)).toString
      val tier: Element => Element =
        if (ratio < 0.25) paint.dim
        else if (ratio < 0.5) paint.ok
        else if (ratio < 0.75) paint.warn
        else paint.err
      tier(glyph)
    }
    rowTight(cells.toList*)
  }

  def sessionName(session: SessionView): String =
    session.meta.name.fold(session.meta.sessionId.value.take(8))(_.value)

  def modelText(session: SessionView): String = {
    val model = session.stats.lastModel.fold("-")(_.value)
    if (session.windowSize === StatsFold.LargeWindowSize) s"$model [1m]" else model
  }

  def statusCell(session: SessionView, state: UiState, cfg: UiConfig): Element = {
    val paint = Paint.from(cfg)
    session.activity match {
      case ActivityStatus.Working => paint.ok(spinner("working", state.frame, SpinnerStyle.Dots))
      case ActivityStatus.RunningTool(tools) =>
        val full  = tools.headOption.fold("tool")(_.value) + (if (tools.sizeIs > 1) s" +${tools.size - 1}" else "")
        val label = if (full.length > 16) full.take(15) + "…" else full
        paint.info(spinner(label, state.frame, SpinnerStyle.Dots))
      case ActivityStatus.WaitingForUser =>
        if (StatsFold.isStale(session.stats, state.snapshot.generatedAt, cfg.staleSeconds))
          paint.dim(
            session.stats.lastActivityAt.fold("idle")(at => s"idle ${format.agoText(state.snapshot.generatedAt, at)}")
          )
        else "waiting"
      case ActivityStatus.Ended => paint.err("ended")
      case ActivityStatus.Starting => paint.calm("starting")
    }
  }
}
