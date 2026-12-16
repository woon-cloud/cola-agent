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
