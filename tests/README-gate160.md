# Gate160 harness

160 local candidate (not phone-shared; public release stays 159 / 0.10.84).
Source sync only, for Pickle/Cue comparison. Remote `src/app/build.gradle.kts`
intentionally stays at versionCode 159 so the `src/**` workflow cannot
auto-release 160.

## Changes vs 159

- pass2 gate reason always recorded in diagnostics; gate opens for
  analyzer `top` / `short sleeves` verdicts.
- If segmentation wedge is missing, pass2 runs from face-detection
  geometry; full-frame path also connected to pass2.
- Reference deep-V pass2 strength 0.78 -> 0.92, steps 16 -> 20,
  band depth chin+0.24 -> chin+0.36, wedge half-width 0.11 -> 0.13,
  wedge depth chin+0.34.
- Original long sleeves: arm region widened in mask so bare arms are
  redrawn. Bare-arm originals keep existing trim.
- Gray fabric / bare forearms / stripes / unbuttoned / lace bra tokens
  moved to the front of the prompt.
- OutfitPrompt.colorFrom: garment-adjacent color wins (gray shirt +
  black stripes no longer becomes black shirt in pass1; Pickle 20:30).

## Expected numbers (local, synthetic)

- Gate160Harness: total=16 fail=0 (incl. 6 color cases, Pickle 20:30)
- Gate159Pass2Harness: total=14 fail=0
- Gate159WristHarness: total=10 fail=0
- Gate159AdultHarness: total=42 fail=0 (actual checks 41 per Cue correction)

Local APK: 40,106,693 bytes,
SHA-256 b4f2699695d7dd60114c4af953d26254cf7df726ce3690d7b972ae61701473ba (rebuilt 20:48 KST with colorFrom fix; previous f1d43749... superseded, not shared)

Synthetic/assembly numbers are not generation-quality proof. Remaining
device check: gray short sleeves, deep V, cleavage, and the pass2
diagnostic line.
