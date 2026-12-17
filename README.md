# omaxr

An agentic workspace in AR for Meta Quest 3: Arch Linux and coding agents in terminal panels that float in
your room over passthrough. Inspired by [OmaLauncher](https://github.com/SimonSchubert/omalauncher) on Android.

Prototype step 1 (this build): opens in passthrough with one terminal panel you can grab and move. It starts as
an Android shell. **Install Arch Linux** downloads Arch Linux ARM (about 800 MB) and runs it under proot, and the
first Linux shell then sets up pacman's keys. A foreground service keeps the shell running while the app is
paused.

Next steps: voice prompt to Claude Code in that terminal, then an Owl-style widget pinned to your desk (MRUK).

## Build

```
./gradlew assembleDebug
```

The proot binaries in `app/src/main/jniLibs/arm64-v8a` are taken from OmaLauncher's v1.22.0 release APK
(`scripts/fetch-proot-libs.sh`).

## Licences

- Spatial SDK setup follows Meta's StarterSample and HybridSample (MIT).
- `linux/Proot.kt` and `linux/Bootstrap.kt` are adapted from OmaLauncher (MIT, Copyright (c) 2026 Simon
  Schubert and contributors).
- proot is GPL-2.0, built from Termux's proot v5.1.107.105 with OmaLauncher's patches; source:
  https://github.com/termux/proot and https://github.com/SimonSchubert/omalauncher/tree/main/patches/proot.
  talloc is LGPL-3.0.
- Termux terminal-view and terminal-emulator libraries: Apache-2.0.
