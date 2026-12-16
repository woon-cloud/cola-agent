# Gate162
161 실기기 실패: 검은 긴소매 오프숄더, 칼라·단추·줄무늬 없음, 가슴골 약함.
원인 좁히기: 1패스 프롬프트 추정 64토큰 중 옷 명사가 디테일 앞토큰 9개
뒤(person, gray shirt)였고 thin lace edge·bare forearms가 오프숄더를 끌었으며,
네거티브에 black shirt/black sleeves/off-shoulder가 없었다. pass2 띠
반폭 0.30faceW·강도 0.86은 중앙만 건드려 몸통·어깨를 못 바꿨다.
162: 옷 명사 맨 앞 짧은 프롬프트(추정 40토큰 안팎, lace/person/중복 제거,
covered shoulders), 네거티브 black/off-shoulder 우선, pass2 띠 반폭
0.40/0.44faceW·강도 0.90, 참고옷 1패스 강도 하한 0.98·CFG 10.
합성 숫자이며 생성 품질 통과가 아니다.

```sh
mkdir -p /tmp/gate162-out
SRC=src/app/src/main/java/kr/personalagent/app
javac -encoding UTF-8 -d /tmp/gate162-out \
  tests/stubs/android/content/Context.java \
  tests/stubs/kr/personalagent/app/UserRules.java \
  tests/stubs/kr/personalagent/app/LocalBrain.java \
  tests/stubs/kr/personalagent/app/ImageEngine.java \
  $SRC/RefDeepVPass.java $SRC/OutfitPrompt.java \
  $SRC/AdultOutfitIntent.java $SRC/OutfitTaxonomy.java \
  $SRC/ImagePromptTranslator.java $SRC/WristClothRatio.java \
  tests/Gate162Harness.java tests/Gate161Harness.java
java -cp /tmp/gate162-out Gate162Harness
java -cp /tmp/gate162-out Gate161Harness
```
기대값: Gate162 total=18 fail=0, Gate161 total=46 fail=0.
