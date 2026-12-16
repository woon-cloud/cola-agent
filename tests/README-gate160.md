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

## Expected numbers (local, synthetic)

- Gate160Harness: total=10 fail=0
- Gate159Pass2Harness: total=14 fail=0
- Gate159WristHarness: total=10 fail=0
- Gate159AdultHarness: total=42 fail=0 (actual checks 41 per Cue correction)

Local APK: 40,106,693 bytes,
SHA-256 f1d437495a4a673a22a4f8f5919539ca013c2101ee4833fc28cf66d9e2825c1a

Synthetic/assembly numbers are not generation-quality proof. Remaining
device check: gray short sleeves, deep V, cleavage, and the pass2
diagnostic line.
