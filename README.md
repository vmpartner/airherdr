# AirHerdr

[Русская версия](README.ru.md)

A GoLand plugin that brings [herdr-core](https://herdr.dev) (`hc`) agent
sessions into the IDE. Agents, sub-agents and long-lived terminals come from
`hc`; git, files and the editor stay with the IDE.

![AirHerdr in GoLand](docs/screenshot.png)

## Features

- **AirHerdr** panel on the left: `hc` sessions grouped by Today / This week /
  Older, each with its agent icon (Claude, Codex, …), title, status (working,
  blocked, done, idle) and time since last activity.
- Sub-agents shown as a collapsible tree under their parent.
- Click a session to open it as an editor tab. Closing the tab only
  detaches; the agent keeps running.
- **terminal** button or **Ctrl+Shift+T** opens a new `hc` shell in the
  project folder.
- Launchers: buttons that start a new session and run a command in it
  (`claude`, `codex`, …). Add them with the gear button.
- Sessions survive a reboot. A Claude session started from a launcher
  resumes the same conversation.
- Right-click a session: Send Message, Interrupt, Kill.
- A sound when an agent finishes or waits for you; the bell button mutes it.
- Shows the current project's sessions; the funnel button shows all.

## Requirements

- GoLand 2026.3 or newer. Other JetBrains IDEs of the same version may work,
  but are untested.
- [herdr-core](https://herdr.dev): `hc` in `~/.local/bin` or on `PATH`.
- Optional: the Herdr app, for agent icons. Without it, generic icons are shown.

## Installation

1. Download `airherdr.jar` from the
   [latest release](https://github.com/vmpartner/airherdr/releases/latest).
2. In the IDE: **Settings → Plugins → ⚙ → Install Plugin from Disk…** and
   pick the jar.
3. Restart the IDE. The **AirHerdr** panel appears on the left.

To update, install the new jar the same way.

Ctrl+Shift+T replaces Navigate → Test and the terminal's New Tab. To change
it: **Settings → Keymap → AirHerdr: New Session**.

## Limitations

- Sounds work on Linux only (`paplay`).
- Only local terminals; sessions on other `hc` machines aren't shown.
- Sessions started from the plugin don't show up in the Herdr app window
  (they do in `hc ls`).
- The plugin uses the IDE's internal terminal API, so a new GoLand version may
  need a plugin update.

## Building from source

The build uses GoLand's own JDK and jars: no Gradle, no downloads.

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
