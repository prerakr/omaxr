# Third-party material

omaxr carries code and files from other projects. They stay under their owners' terms.

## Omalauncher (MIT)

From [Omalauncher](https://github.com/SimonSchubert/omalauncher) at commit c4b3b4a,
MIT, Copyright (c) 2026 Simon Schubert and contributors ([owl/LICENSE](owl/LICENSE)):

- `owl/`: the OWL widget language, vendored unchanged (see [owl/README.md](owl/README.md)).
- `app/src/main/java/dev/omalauncher/`: its widget renderer, runtime and theme code, with the
  changes listed in [that folder's README](app/src/main/java/dev/omalauncher/README.md).
- `app/src/main/cpp/scene3d.c`, `mesh3d.c`, `pixels.c`: its native 3D scene and pixel code.
- `app/src/main/java/dev/omaxr/linux/Proot.kt` and `Bootstrap.kt`: adapted from its Linux setup.
- `app/src/main/assets/owl/docs/`, `examples/` and `README.upstream.md`: its widget docs and examples.

omaxr is not affiliated with or endorsed by Omalauncher.

## Fonts

`app/src/main/res/font/nerd_symbols.ttf`, from Omalauncher: symbols from
[Nerd Fonts](https://www.nerdfonts.com) (MIT), [Weather Icons](https://erikflowers.github.io/weather-icons/)
(SIL OFL 1.1) and [Material Design Icons](https://pictogrammers.com/library/mdi/) (Apache-2.0).

## Omarchy themes

`app/src/main/assets/themes/*.toml` and `theme-backgrounds.txt`, by way of Omalauncher, come from
[Omarchy](https://github.com/omacom/omarchy), MIT, Copyright (c) David Heinemeier Hansson.
omaxr is not affiliated with Omarchy.

## proot and its libraries

`app/src/main/jniLibs/arm64-v8a/` holds binaries taken from Omalauncher's v1.22.0 release APK by
`scripts/fetch-proot-libs.sh`:

- `libproot.so`, `libproot-loader.so`: [PRoot](https://proot-me.github.io), GPL-2.0, built from
  Termux's fork (v5.1.107.105) with Omalauncher's patches. Source:
  https://github.com/termux/proot and
  https://github.com/SimonSchubert/omalauncher/tree/main/patches/proot.
- `libtalloc.so`: [talloc](https://talloc.samba.org), LGPL-3.0.
- `libandroid-shmem.so`: [libandroid-shmem](https://github.com/termux/libandroid-shmem), BSD-3-Clause.

## Termux

The terminal uses Termux's `terminal-view` and `terminal-emulator` libraries (Apache-2.0).

## Meta Spatial SDK

The app's Spatial SDK setup follows Meta's StarterSample and HybridSample
([Meta-Spatial-SDK-Samples](https://github.com/meta-quest/Meta-Spatial-SDK-Samples), MIT). The
Spatial SDK itself is a Maven dependency under Meta's own terms, not part of this repository.
