# 158 gate harness

36-case prompt-assembly check (9 instructions x 4 reference descriptions)
plus 5 extended cases (off-shoulder knit, reference without a top noun,
white shirt + deep V without a reference).
Expected on the 158 source: `total=36 conflict=0 neckLost=0` and
`extraTotal=5 extraFail=0`.

- conflict: `cleavage` appears in both the positive and the negative prompt.
- neckLost: cleavage/deep-V was instructed but is missing from the positive prompt.

## Run

From the repository root, with a JDK available:

```sh
mkdir -p /tmp/gate158-out
javac -encoding UTF-8 -d /tmp/gate158-out \
  src/app/src/main/java/kr/personalagent/app/OutfitPrompt.java \
  src/app/src/main/java/kr/personalagent/app/OutfitTaxonomy.java \
  tests/Gate158Harness.java
java -cp /tmp/gate158-out Gate158Harness
```

If OutfitPrompt gains new same-package dependencies, add those files to the
javac line. This directory is outside `src/**`, so pushing it does not
trigger the APK build workflow.
