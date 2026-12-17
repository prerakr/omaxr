# omaxr

**An agentic workspace in AR for Meta Quest 3:** Arch Linux, coding agents and live widgets, pinned
around your real room over passthrough.

> [!WARNING]
> **Experimental hobby project, very much a work in progress.** It's a prototype I build in my spare
> time to explore what a Linux and agent workspace could feel like in mixed reality. Expect rough
> edges, breaking changes and missing pieces. It's sideload-only, it isn't on any store, and it isn't
> affiliated with or endorsed by Meta, OmaLauncher, Omarchy or Anthropic.

omaxr is the headset cousin of [OmaLauncher](https://github.com/SimonSchubert/omalauncher), the
Android launcher that runs Arch Linux and draws home-screen widgets written in OWL. omaxr takes the
same ideas off the phone and into your room. A big part of it is OmaLauncher's own work, reused
under its MIT licence (see [Thanks](#thanks)).

## What works today

- **Passthrough first.** Panels float in your real room. The room scan (MRUK) finds your desk, and
  widgets stand on it.
- **Arch Linux on the headset.** Arch Linux ARM runs under proot, set up from inside the app (about
  800 MB). A foreground service keeps it running while the headset sleeps. Real builds (Rust, C,
  TypeScript) run at close to desktop speed; creating many small files, as `npm install` does, is
  slower.
- **Terminals.** Any number of terminal panels, each with tabs, resizable by a corner.
  - A key row (Esc, Tab, Ctrl, arrows, Enter, Copy, Paste) and A−/A+ text size.
  - Tap a link to open it, or pick lines to copy.
  - A searchable command palette (⌘).
- **Coding agents.** Claude Code runs in a tab. Speak or type a prompt into the prompt bar.
  - Claude Code's hooks mark a tab that is waiting for you, outline its panel and chime.
  - A tab that finishes out of sight gets a ✓.
- **Control panel** on the left-palm pinch or the controller's ☰ button. It opens new terminals,
  finds lost panels, lists widgets and picks the theme.
- **OWL widgets.** Every `.owl` file in `~/.config/omaxr/widgets` is a resizable panel in the room,
  drawn by OmaLauncher's own renderer.
  - An agent adds a widget by writing a file. Compile and runtime errors go to
    `.errors/<name>.owl.txt` for it to read.
  - Widgets can run commands in Arch, fetch from the web, and read the headset's battery, system,
    network, apps and more.
- **Widget gallery.** Browse the 525 community widgets of
  [omarchy-widgets](https://github.com/SimonSchubert/omarchy-widgets), previewed in your theme.
  - Each one shows what it runs and fetches before you add it. Its download is checked against the
    store's reviewed SHA-256, and the Arch packages it needs install with pacman.
  - "In your room" removes any widget and can put removed ones back.
- **Omarchy themes.** All 23 themes recolour the terminals (ANSI colours included), the widgets and
  every panel, light themes too.

## Not there yet

- Phone-only widget data (calls, SMS, location, media, notifications) shows as unavailable, and
  `Terminal` / `Browser` nodes inside widgets are placeholders.
- Panel layouts aren't saved yet: things go back to their default places after a restart.
- No GUI Linux apps yet. A Wayland compositor (OmaLauncher has one) is on the list.
- Agents can write widgets, but can't yet see or move things in the room. An `omaxr` command and an
  MCP server for that are next.
- Only tested on one Quest 3.

## Build and run

You need a Quest 3 in developer mode, the Android SDK with NDK 29, and JDK 17.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open **omaxr** from Unknown Sources in the app library and allow spatial data when asked. Then tap
**Install Arch Linux** in the terminal or the control panel. The first Linux shell sets up pacman's
keys. Claude Code installs like on any Linux machine (`curl -fsSL https://claude.ai/install.sh | bash`).

The proot binaries in `app/src/main/jniLibs/arm64-v8a` come from OmaLauncher's v1.22.0 release
(`scripts/fetch-proot-libs.sh`).

For development, the debug build takes intent extras that drive the workspace over adb, since panels
in an immersive scene can't be tapped with `adb shell input`. For example,
`--ez menu true` (control panel), `--es control gallery`, `--es theme gruvbox`,
`--es add-widget author/name` and `--es type 'ls\n'`. They're all listed in
[`WorkspaceActivity.kt`](app/src/main/java/dev/omaxr/WorkspaceActivity.kt).

## How it's put together

| Where | What |
|---|---|
| `app/src/main/java/dev/omaxr/` | The app: Spatial SDK activity, room placement, terminals, control panel |
| `…/omaxr/linux/` | Arch Linux under proot (adapted from OmaLauncher) |
| `…/omaxr/owl/` | OWL widgets in the room: panels, the headset's data for widgets, the folder watch, the gallery and store |
| `…/omaxr/theme/` | Omarchy themes for every panel and the terminal |
| `app/src/main/java/dev/omalauncher/` | OmaLauncher's widget renderer and runtime, ported with small changes ([what changed](app/src/main/java/dev/omalauncher/README.md)) |
| `owl/` | The OWL language from OmaLauncher, vendored unchanged ([details](owl/README.md)) |

`./gradlew :owl:test` checks that the widgets omaxr ships compile. Add
`-PowlDirs=<path to omarchy-widgets>/widgets` to compile the whole store too.

## Thanks

- **[OmaLauncher](https://github.com/SimonSchubert/omalauncher)** by Simon Schubert and
  contributors. This project would not exist without it. omaxr reuses its OWL widget language, its
  widget renderer and runtime, its proot setup and build, its native 3D scene code and its docs, all
  under the MIT licence. Its design was the blueprint for running Linux and agents on a standalone
  Android device.
- **The [omarchy-widgets](https://github.com/SimonSchubert/omarchy-widgets) authors**, whose
  community widgets fill the gallery (MIT).
- **[Omarchy](https://github.com/omacom/omarchy)** by David Heinemeier Hansson, for the themes (MIT).
- **[Termux](https://github.com/termux)**, for the terminal view and emulator libraries and its proot
  fork, and **[PRoot](https://proot-me.github.io)**, which makes Linux without root possible.
- **[Arch Linux ARM](https://archlinuxarm.org)**.
- **[Meta Spatial SDK](https://github.com/meta-quest/Meta-Spatial-SDK-Samples)** and its samples,
  which the app's setup follows.
- **[Nerd Fonts](https://www.nerdfonts.com)**, **[Weather Icons](https://erikflowers.github.io/weather-icons/)**
  and **[Material Design Icons](https://pictogrammers.com/library/mdi/)**, for the symbols widgets draw.
- **[Claude Code](https://claude.com/claude-code)**, which helped write much of this.

## Licence

omaxr's own code is [MIT](LICENSE). Code and files from other projects keep their licences and
notices, listed in [THIRD_PARTY.md](THIRD_PARTY.md). Among them is proot, which is GPL-2.0.
