# dev.omalauncher (from Omalauncher, MIT)

Omalauncher's Compose widget renderer, its runtime and its theme code, copied from
[Omalauncher](https://github.com/SimonSchubert/omalauncher) at commit c4b3b4a, packages kept, so
that OWL widgets draw on the headset as they do on a phone. MIT, Copyright (c) 2026 Simon Schubert
and contributors: see [owl/LICENSE](../../../../../../../owl/LICENSE).

omaxr's side, which hosts these in Spatial SDK panels and gives widgets the headset's data, is in
`dev.omaxr.owl` and `dev.omaxr.theme`.

What differs from upstream:

- Every file: `R` is `dev.omaxr.R`.
- `widgets/render/Canvas.kt`: the shader guard comes from `ShaderGuards.of(context)` (added at the
  end of `ShaderGuard.kt`) instead of Omalauncher's `App`.
- `ui/Theme.kt`: the system bar handling is left out; a headset panel has no system bars.
- Written for omaxr, standing in for upstream files it doesn't carry: `linux/ShellResult.kt`,
  `upgrade/WriteAtomically.kt`, `system/AppLanguage.kt`, `system/Streams.kt`, `widgets/Http.kt`,
  `ui/ExtraKeys.kt`, `ui/home/TerminalTiles.kt` and `widgets/render/Embedded.kt` (the embedded
  terminal and browser are placeholders for now).
