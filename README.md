# claude-watchroo

A live TUI monitor for local [Claude Code](https://claude.com/claude-code) sessions, written in Scala 3 with Scala Native. It compiles to a single self-contained binary — no JVM and no Node.js at runtime — and it treats `~/.claude` as strictly **read-only**: it never writes, moves, or locks anything there.

## What it shows

A three-pane screen (2 : 8, with a bottom status bar):

- **Left** — every currently running Claude Code session (discovered from `~/.claude/sessions/<pid>.json`, verified with a pid liveness check), each with a status glyph (spinner = working/tool running, `·` waiting, `○` starting, `✕` ended) and context %
- **Right** — the live detail of the session under the cursor: session info (pid, project, model with detected context-window size, entrypoint, version, permission mode, queued prompts), cumulative and last-response tokens (input / output / cache-read / cache-write), a context bar, an output-tokens sparkline, the subagent tree with per-agent token totals, and recent message previews; `Enter` zooms it full-width
- **Bottom** — a status bar pinned to the last line: live count, token totals across sessions, key hints (plus a parse-error line when relevant)

Token numbers are derived live by tailing the append-only transcript JSONL files (`~/.claude/projects/<slug>/<sessionId>.jsonl` and `<sessionId>/subagents/agent-*.jsonl`), with usage deduplicated by `requestId`/`message.id` the same way `/usage` accounting works.

## Requirements

- Runtime: macOS or Linux, an ANSI terminal, and the POSIX `stty` binary (raw-mode handling via layoutz)
- Build time only: a JDK, sbt (project pins 1.12.15), and clang/LLVM for Scala Native 0.5

## Build

```
sbt tui/nativeLink
```

The binary lands at `modules/claude-watchroo-tui/target/scala-3.8.4/claude-watchroo-tui` (a `releaseFast` build, roughly 15 MB on macOS arm64 - the exact size varies by platform). Copy or symlink it anywhere as `watchroo`.

For a faster edit-link loop during development, build unoptimised instead:

```
sbt 'set tui/nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.debug))' tui/nativeLink
```

## Download a release

Each [GitHub release](https://github.com/kevin-lee/claude-watchroo/releases) ships per-OS binaries named `claude-watchroo-tui-<os-suffix>`, each with a `.sha256` file next to it. To verify a download, put both files in the same directory and run `sha256sum -c claude-watchroo-tui-<suffix>.sha256` (Linux) or `shasum -a 256 -c claude-watchroo-tui-<suffix>.sha256` (macOS).

On macOS, a binary downloaded in a browser carries the `com.apple.quarantine` attribute and refuses to start ("cannot be opened because the developer cannot be verified"). Clear it with `xattr -d com.apple.quarantine ./claude-watchroo-tui-<suffix>`. Downloads made with `curl` or `wget` do not set the attribute.

## Run

```
./modules/claude-watchroo-tui/target/scala-3.8.4/claude-watchroo-tui
```

| Flag                                 | Default                                | Meaning                                                                             |
|--------------------------------------|----------------------------------------|-------------------------------------------------------------------------------------|
| `--claude-dir <path>`                | `$CLAUDE_CONFIG_DIR`, else `~/.claude` | Claude Code data directory                                                          |
| `--tail-interval-ms <n>`             | `500`                                  | transcript poll interval                                                            |
| `--registry-interval-ms <n>`         | `1000`                                 | session-registry poll interval                                                      |
| `--stale-seconds <n>`                | `300`                                  | inactivity before a waiting session renders as idle                                 |
| `--context-window <prefix>=<tokens>` | —                                      | context-window override by model prefix (repeatable), e.g. `claude-fable-5=1000000` |
| `--mask <off\|id\|privacy>`          | `off`                                  | initial masking state (`p` cycles it at runtime)                                    |
| `--help`, `--version`                | —                                      | usual meanings                                                                      |

Without an override, the context window is assumed to be 200k and switches to 1M automatically once a session's observed context exceeds 200k.

## Keys

| Key              | Action                                   |
|------------------|------------------------------------------|
| `↑`/`k`, `↓`/`j` | move selection (the detail pane follows) |
| `Enter`/`l`      | zoom the detail full-width               |
| `Esc`/`h`        | back from zoom / close help              |
| `?`              | toggle help                              |
| `p`              | cycle masking: show all → session id → privacy |
| `q`, `Ctrl+Q`    | quit                                     |

## Colors

Status: green = working · cyan = tool running · dim = idle (stale) · blue = starting · red = ended. The context bar follows the 70% / 90% thresholds (green → yellow → red), the selected list row is bold, section headings are cyan, the parse-error line is yellow, and the output-tokens sparkline heat-colors each bar by its height relative to the visible window (dim → green → yellow → red across 25% / 50% / 75%). Set `NO_COLOR=1` to disable all color — the output is then byte-identical to the uncolored layout.

## Data sources (all read-only)

| Path                                               | Used for                                                     |
|----------------------------------------------------|--------------------------------------------------------------|
| `~/.claude/sessions/<pid>.json`                    | live-session registry (pid, sessionId, cwd, name, startedAt) |
| `~/.claude/projects/<slug>/<sessionId>.jsonl`      | transcript tail → tokens, activity, titles, queue, mode      |
| `~/.claude/projects/<slug>/<sessionId>/subagents/` | subagent metas + transcripts                                 |

## Notes and limitations (v1)

- Terminal size (rows and columns) is sampled once at startup and every frame renders at a constant height (that's what keeps the bar pinned and repaints residue-free); resizing mid-run requires a restart.
- The transcript format is undocumented and drifts between Claude Code versions (built against 2.1.226). Unknown record types are ignored; malformed lines are counted and surfaced as `⚠ parse errors`, never fatal.
- Verified on macOS. Linux is expected to use the identical file layout but has not yet been verified on a real machine.
- Dollar cost and rate limits are intentionally out of scope for v1 (see the v2 plan docs under `.ai/plans/2026-08/`): transcripts carry tokens, not cost.
- Tests: `sbt test` (hedgehog property + example tests).

## Roadmap

- **v2-1** — push channels (statusline tap + hooks) for exact cost, rate limits, and instant events: `.ai/plans/2026-08/2026-08-09-0000-v2-1-push-channels.md`
- **v2-2** — chat-history browser and accurate usage analytics over all past sessions: `.ai/plans/2026-08/2026-08-09-0000-v2-2-history-browser-analytics.md`
- **v3** — GUI reusing the UI-free `core` module
