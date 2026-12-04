# AirHerdr

[Русская версия](README.ru.md)

A JetBrains IDE plugin that brings CLI AI agents (**Claude Code**, **Codex**,
**Antigravity (`agy`)**, **OpenCode**, and any other terminal agent) right into
your editor on top of [herdr-core](https://herdr.dev) (`hc`).

All agent sessions, their live statuses, and sub-agent trees stay visible in a
sidebar panel on the left, while sessions open as regular editor tabs right
next to your code, project tree, and Git tools.

![AirHerdr in JetBrains](docs/screenshot.png)

## Why `hc` (herdr-core) — and how it beats a plain terminal

In `hc`, every agent terminal is an addressable session (for example, `t1b`;
hover a row to see its address) running in the background independently from
the IDE. That unlocks things a built-in terminal can't do:

- **Hand off a task to another agent in one sentence.** Claude hit a rate
  limit, got stuck, or you want Codex to review and finish the feature? Open
  another agent and tell it:
  *"read session `t1b` through `hc` and continue its work."*
  The new agent reads the session's history and output itself — no copy-pasting
  logs or re-explaining the context.
- **Agents can spawn and talk to each other.** One agent can spin up sub-agents
  through `hc` (e.g., one writes code, another writes tests), send them
  messages, and wait for their results.
- **Sessions don't die.** Closing a tab or the entire IDE doesn't stop your
  agents — they keep running in the background and survive even a reboot.

## What AirHerdr adds inside the IDE

Using `hc` from a raw terminal or a standalone app means losing IDE navigation,
files, and Git — and with several agents running, it's hard to see what's going
on. AirHerdr keeps everything in one IDE window:

- **Everything visible next to code and Git.** On the left is a list of all
  project sessions (Today / This week / Older) with each agent's icon, task
  title, live status (`working`, `blocked`, `done`, `idle`), and time since
  last activity. Click a row to open it as an editor tab right beside `git
  diff` and your source files. When an agent finishes or waits for input, a
  sound plays so you don't have to keep checking tabs.
- **Live sub-agent tree.** When an agent spawns child agents via `hc` (for
  example, with [agent-router](https://github.com/vmpartner/agent-router)),
  they show up as a collapsible tree under the parent session. You immediately
  see who started whom, who is already done, and who is still writing tests.
  Click any child session to open it, or right-click to send a message or
  interrupt it.

  ![Sub-agent tree](docs/tree.png)

- **One-click launchers and reboot resume.** Add your own launcher buttons to
  the panel (`opus`, `codex`, `agy` — with your flags and shell aliases). One
  click opens a new session in the project folder and starts the agent. After a
  reboot, Claude, Codex, and `agy` sessions started from a launcher
  automatically resume the same conversation.
- **Pause and auto-stop to save RAM.** Collected 10 sessions over the week?
  Click the status icon to stop an agent — the row stays greyed out with a
  **▶** button. Come back two days later, click **▶**, and the same
  conversation resumes in the same shell (Claude, Codex, and `agy` started from
  a launcher). Forget to stop one yourself? Agents idle for 12 hours are
  stopped automatically, while working ones are left alone.

## More details

- **terminal** button or **Ctrl+Shift+T** opens a new `hc` shell in the project
  folder.
- Configure launchers with the gear button; right-click a launcher to edit or
  remove it.
- Right-click a session: **Send Message**, **Interrupt**, **Kill**.
- The bell button mutes sound notifications; the funnel button toggles between
  the current project and all sessions.

## Requirements

- JetBrains IDE 2026.3 or newer.
- [herdr-core](https://herdr.dev): `hc` in `~/.local/bin` or on `PATH`.
- Optional: the Herdr app, for agent icons. Without it, generic icons are shown.

## Installation

From [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/36536-airherdr):
**Settings → Plugins → Marketplace**, search for **AirHerdr**, **Install**,
restart the IDE. The **AirHerdr** panel appears on the left. The IDE updates
it like any other plugin.

Or from disk: download `airherdr.jar` from the
[latest release](https://github.com/vmpartner/airherdr/releases/latest), then
**Settings → Plugins → ⚙ → Install Plugin from Disk…**.

Ctrl+Shift+T replaces Navigate → Test and the terminal's New Tab. To change
it: **Settings → Keymap → AirHerdr: New Session**.

## Limitations

- Sounds work on Linux only (`paplay`).
- Only local terminals; sessions on other `hc` machines aren't shown.
- Sessions started from the plugin don't show up in the Herdr app window
  (they do in `hc ls`).
- The plugin uses the IDE's experimental terminal API, so a new IDE version
  may need a plugin update.

## Building from source

```bash
./build.sh                       # → /var/tmp/airherdr-build/airherdr.jar
IDE=/path/to/goland ./build.sh   # GoLand outside ~/.local/share/JetBrains/Toolbox/apps/goland
```

How it works, design notes and known pitfalls (in Russian):
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## See also

- [agent-router](https://github.com/vmpartner/agent-router): a Claude Code skill
  that splits a long task between agents (Claude, Codex, agy, OpenCode). Run
  in `hc`, its agents show up in AirHerdr as a sub-agent tree under the
  session that started them.

## License

[MIT](LICENSE)
