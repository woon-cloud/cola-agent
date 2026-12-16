# 159 candidate verification material

159 is a local candidate (versionCode 159 / versionName 0.10.84,
local APK 40,098,501 bytes, SHA-256
`24c182c1f9c8e4939c64307625d6639e2f750be9c66d302b0995f3607f751673`).
It has NOT been released to the phone. `update.json` must stay on 158.

To prevent the `src/**` auto-build workflow from releasing 159 by itself,
`src/app/build.gradle.kts` on main is intentionally held at 158 during this
verification sync: the workflow skips release when the existing
`update.json` versionCode is >= the built versionCode. The 159 code changes
themselves are synced in:

- `src/ImageEngine.java` and
  `src/app/src/main/java/kr/personalagent/app/ImageEngine.java`
  - reference deep-V shirt now opens the cleavage pass2
    (`refDeepVPass`), with a reference-garment pass2 prompt and a negative
    prompt against long sleeves / t-shirt / crew neck / modest closed shirt
    instead of the old shirt ban.
  - `wristClothRatio` skips green-dominant background pixels
    (`g > r + 12 && g > b + 8`).
- `src/ImagePromptTranslator.java` and
  `src/app/src/main/java/kr/personalagent/app/ImagePromptTranslator.java`
  - reference deep-V shirt prompt gains
    `black stripe trim, unbuttoned buttons, lace bra trim slightly visible`.

## Synthetic wrist-ratio check

No private photos. `Gate159WristHarness.java` replays the pixel
classification on synthetic skin / green-background / cloth mixes.

```sh
mkdir -p /tmp/gate159-out
javac -encoding UTF-8 -d /tmp/gate159-out tests/Gate159WristHarness.java
java -cp /tmp/gate159-out Gate159WristHarness
```

Expected:

```text
bare+park old=0.75 new=0.00
long+park old=1.00 new=1.00
bare old=0.00 new=0.00
long old=1.00 new=1.00
total=4 fail=0
```

This directory is outside `src/**`, so pushing it does not trigger the APK
build workflow. Generation quality on a real photo is not proven by these
numbers.

## 159 re-verification fixes (2026-12-16 18:34 KST decision)

Secretary findings applied locally, still NOT released (public stays 158):
- `RefDeepVPass` (new pure class): gate now requires deep-V itself
  (deep plunging / deep v-neckline / plunging neckline) + cleavage +
  shirt/blouse in reference mode (Cue). Pass2 prompt inherits only the
  color/sleeve/details actually present in pass1 (green long-sleeve no
  longer becomes black short-sleeve with lace bra; no color/sleeve is
  fixed when absent) (clicki). Pass2 negative no longer contains
  `black lace` (pickle/Cue/clicki); long-sleeve negative only when
  short sleeves were asked.
- Pass1: when lace bra trim is added to positive, `black lace` is
  stripped from the outfit negative (clicki).
- `wristClothRatio`: green is skipped only in the outer band
  (|dx|>0.32, park background); inner-band green counts as cloth so a
  green sleeve is not excluded (clicki). Gray background still cannot
  be distinguished from gray cloth by color — known limitation.

Checks (actual code where possible):
- `Gate159WristHarness`: total=6 fail=0
  (bare+park 0.75->0.00, long+park 1.00, greenSleeve 0.75,
  greenCloth 1.00, bare 0.00, long 1.00)
- `Gate159Pass2Harness` (compiles real `RefDeepVPass.java`):
  total=8 fail=0
- Local rebuild APK_READY 159/0.10.84, 40,098,501 bytes,
  SHA-256 `a9a4f7cf5d80a89f92d5e5efebd68869a19b67aff756f83c81bbc0e886de6b64`.
  Generation quality remains unproven until a device run.

## 159 boundary + adult-outfit fixes (2026-12-16 18:45 KST decision)

Clicki boundary cases applied, still NOT released (public stays 158):
- `WristClothRatio` (new pure class, actual code in harness): background
  reference color is sampled from the far sides (|dx|>0.44) of the same
  height band; only background-like pixels are skipped. Outer green
  sleeve on gray background counts (0.47), inner green background is
  skipped (0.00), bare arm + gray background is 0.00 (was 0.75), inner
  gray shirt is protected (1.00). Limitation: sleeve color equal to
  background color is still skipped (green-on-green 0.00).
- `RefDeepVPass`: t-shirt no longer counts as shirt; garment color is
  the color adjacent to the garment noun ("green background, gray
  shirt" -> gray); when short and long sleeves both appear, the sleeve
  phrase adjacent to the garment noun wins.
- `AdultOutfitIntent` (new pure class): underwear only on explicit
  instruction, bra-only / panties-only / set distinguished (bra keeps a
  modest skirt, panties are opaque with a modest top); "sexy outfit"
  stays a dress, never underwear; cleavage and hips phrases added;
  lower-body see-through guard negative always applied. Minor-sexual
  blocking in the translator is unchanged.

Checks (actual code): Gate159WristHarness total=10 fail=0,
Gate159Pass2Harness total=14 fail=0, Gate159AdultHarness total=12
fail=0. Generation quality remains unproven until a device run.

## 159 Cue safety fixes (2026-12-16)
- Minor-sexual gate: `AdultOutfitIntent.isSexualTerm/isMinorSexual`
  (pure, actual code in harness) now includes bra / 브라 / underwear
  (브라운 and library are not sexual terms). Translator delegates to it;
  PhotoPrivacy sensitive list also gained bra/underwear terms.
- Text-to-image path: lower-body opaque guard negative is now applied
  in `negativePrompt` for !hasPhoto and in the outfit early-return
  (always, via budgetNegative); because native txt2img takes no
  negative, positive prompt also gains `opaque lower body clothing`
  (outfit path and withQuality txt2img path).
- Checks: Gate159AdultHarness total=20 fail=0 (8 new Cue regression
  cases), Gate159Pass2Harness total=14 fail=0,
  Gate159WristHarness total=10 fail=0. Still NOT released (158 public).

## 159 clicki 19:09 fixes (2026-12-16)
- False positives: weak terms 성인/가슴 removed from sexual terms
  (가슴골 kept); English minor/sexual terms use word boundaries
  (canteen/pantyhose/denude no longer match). Normal allow 5/5,
  blocked 3/3 in harness.
- Final engine gate: `AdultOutfitIntent.finalEnginePrompt` checked in
  `ImageEngine.generate` (txt2img) and `inpaint` before any native
  call; blocked prompt throws with engine calls = 0 (pure-gate harness).
  Native txt2img still takes no negative, so the lower-body guard is
  prepended to the positive prompt to survive CLIP tail truncation.
- Long negative: `budgetNegative` (now pure in AdultOutfitIntent)
  reserves the lower-body guard first and fills the rest item by item
  within the 74-token estimate; guard can no longer be dropped as a
  late chunk. Output inspection before exposure is NOT implemented.
- Checks: Gate159AdultHarness total=32 fail=0. Local rebuild
  APK_READY 159/0.10.84, 40,102,597 bytes, SHA-256
  b69e44bb2ea867e7cdd908ef77bffaadad3141c03a32156bb33a92ca934bdf9f.
  Still NOT released (158 public, no phone share).

## 159 clicki 19:23 guard-front fix (2026-12-16)
- txt2img lower-body guard (`opaque lower body clothing`) is now
  normalized to the front exactly once on every txt2img path:
  `AdultOutfitIntent.prependLowerGuard` strips existing occurrences
  (any position, duplicates, case variants) and prepends one copy.
  `finalEnginePrompt(txt2img)` and the general `withQuality` txt2img
  path (previously appended at the tail) and the outfit early-return
  all use it, so a long input cannot truncate the guard off the tail.
- Checks: Gate159AdultHarness total=36 fail=0 (4 new: tail guard moved
  to front once, duplicate/case normalization, guard-only, empty).
  Local rebuild APK_READY 159/0.10.84, 40,102,597 bytes, SHA-256
  c432a7fd8dbe3e88dd869a98224c88bf5de6c0f7131e3d54958027c607d62d53.
  Still NOT released (158 public, no phone share). Output inspection
  and real-tokenizer / actual engine-call counting remain unimplemented.

## 159 Cue 19:30 combined-gate fixes (2026-12-16)
- Combined final input: `AdultOutfitIntent.isMinorSexualCombined(prompt,
  detailPass)` is checked at the `ImageEngine.inpaint` boundary, so
  "teen portrait" + "lingerie outfit" (each passing alone) is blocked
  together. Negative prompt is excluded (it is a prohibition list).
- Real engine-call counting: all five native generation sites
  (txt2img, inpaint x2, img2img fallback, Klein ref-edit) now go through
  `AdultOutfitIntent.runEngineIfAllowed`, which increments
  `ENGINE_CALLS` only when it actually runs the call. The harness runs
  this production wrapper: blocked = callable not run and counter 0,
  allowed = counter 1. No longer a simulation.
- Guard placement: already normalized to the front exactly once on all
  txt2img paths (19:23 fix); harness re-confirms tail/duplicate cases.
- Negative budget unified: `budgetNegative` now uses
  `OutfitTaxonomy.NEG_EST_LIMIT` (71, estimate-based) instead of the
  mismatched 74. Estimate is still not a real CLIP tokenizer.
- Checks: Gate159AdultHarness total=42 fail=0 (compile with
  AdultOutfitIntent.java + OutfitTaxonomy.java), Pass2 14/0, Wrist 10/0.
  Still NOT released (158 public, no phone share). Output inspection,
  Android/JNI integration and device generation remain unverified.
