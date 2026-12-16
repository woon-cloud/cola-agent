# Gate161
160 실기기: 가슴골 열림, 그러나 긴소매·다른 색 잔류.
161: 팔·몸통 옆 어두운 옷 픽셀 마스크 채움(피부·초록·갈색 제외),
pass2 light gray 반복+맨팔, 남색/초록 옷 네거티브, lace 네거티브 충돌 제거.

피클 21:50·Cue 21:49 독립 검증 회귀 수정 (세 결함 한정):
- 트리거 정규식이 복수형 `short sleeves`를 못 잡던 것 수정
  (`RefDeepVPass.isShortSleeves`: short sleeves/sleeve/sleeved, half sleeves).
  앞토큰 없는 블라우스·top 참고옷도 팔 코리도 분기에 들어간다.
- 번역기 앞토큰 `open folded shirt collar`의 shirt를 옷 명사로 집어
  dark gray/black 셔츠 흐름에서 pass2 색이 white로 오염되던 것 수정
  (`shirt collar` 제외, `white buttons`는 옷 색 아님).
- 긴소매 참고옷에 `short sleeve cuffs`가 붙어 반소매로 바뀌던 것 수정
  (cuffs는 참고가 반소매일 때만, 긴소매는 `long sleeves` 보존).
- `lastRefArmFillPct` 실행 시작 리셋.
- Gate159Pass2 기대 문자열 4개 갱신 (light gray, double black stripe
  trim, thin lace edge at neckline).

Gate161 흐름 검사는 번역기 실제 산출(`translate()` + tests/stubs 최소
스텁)을 RefDeepVPass에 넣어 복수형 감지·색 오염·긴소매 유지·토큰
추정(pass2 추정 65토큰, 77 예산 안)을 검사한다.

```sh
mkdir -p /tmp/gate161-out
SRC=src/app/src/main/java/kr/personalagent/app
javac -encoding UTF-8 -d /tmp/gate161-out \
  tests/stubs/android/content/Context.java \
  tests/stubs/kr/personalagent/app/UserRules.java \
  tests/stubs/kr/personalagent/app/LocalBrain.java \
  tests/stubs/kr/personalagent/app/ImageEngine.java \
  $SRC/RefDeepVPass.java $SRC/OutfitPrompt.java \
  $SRC/AdultOutfitIntent.java $SRC/OutfitTaxonomy.java \
  $SRC/ImagePromptTranslator.java $SRC/WristClothRatio.java \
  tests/Gate161Harness.java tests/Gate159Pass2Harness.java \
  tests/Gate160Harness.java
java -cp /tmp/gate161-out Gate161Harness
java -cp /tmp/gate161-out Gate159Pass2Harness
java -cp /tmp/gate161-out Gate160Harness
```

기대값: Gate161 total=46 fail=0, Gate159Pass2 total=14 fail=0,
Gate160 total=16 fail=0. 합성 숫자이며 생성 품질 통과가 아니다.
피클 22:44 잔여 3건 (161 안에 묶음):
- `sleeveKind`를 `isShortSleeves`와 같은 표기 집합으로 통일
  (short-sleeved·short sleeved·short-sleeves·half sleeves에서도
  pass2 소매 토큰·bare forearms·cuffs·긴소매 네거티브가 켜진다).
- pass2 프롬프트 추정 77토큰 압축: `light gray cotton button shirt`
  한 번, unbuttoned 중복·bright even lighting 삭제,
  `thin lace neckline edge`, 핵심 앞·장식 뒤, 예산 초과 시 장식 탈락.
  번역기가 lace bra를 thin lace edge로 바꿔 내는 흐름도 감지한다.
- `armGarmentPixel` 채움 경로에 hairMask 제외 + `armHairSkip%` 진단.

공개 버전은 160/0.10.85 유지, 161 폰 공유·APK 릴리스 없음.
161 APK는 로컬 빌드만 해 바이트·SHA-256을 대조 기준으로 적는다.
원격 `src/app/build.gradle.kts`는 160으로 유지해 자동공유를 막는다.

피클 23:12·Cue 23:14 남은 틈 수정:
- OutfitPrompt(및 번역기)의 리터럴 `short sleeves` 검사를
  `RefDeepVPass.isShortSleeves` 공통 판정으로 통일. exampleDesc의
  short-sleeved·short sleeved·short-sleeves·half sleeves 네 표기도
  본체에 정규형 `short sleeves`가 남아 pass2 소매 토큰·bare forearms·
  cuffs·긴소매 네거티브가 켜진다.
- Gate161에 네 표기 full translate→pass2 흐름 검사 4개 추가
  (수정 전 total=45 fail=4로 재현, 수정 후 fail=0).
- 피클 23:44 잔여·Cue 23:52 지시: `stripSleeveWords` 정규식을
  `sleeve[ds]?`로 고쳐 `-ed` 끝 `d` 잔류(gray shirtd) 제거,
  Gate161에 helper 직접 검사 1개 추가(total 46).
