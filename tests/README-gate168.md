# Gate168 (2026-12-17)

167 실기기 판정(숫자만): 1076초 완주, 반소매·단추 1열 성공,
옷 검정/회색 혼합, 가슴골 미달 chestDark%=82.9 cleavDip=0.36
vOpen=0.51 p1/p2 지표미달, 목 아래 사각 합성 경계, hairEaten%=28.6,
safeLevel 2→1, scaffoldFill #4E5256 49.5%, V피부 5.0%,
pass2 넥라인띠크롭 448px 강도80% 20스텝, stripeTok=0.
참고옷: 회색 반소매 셔츠, 앞단추 양쪽 검정 이중 줄무늬 트림,
소매 끝 검정 줄무늬 3줄, 흰 단추, 깊은 V에 레이스 브라.

원인 분석과 조치 (토큰 추가가 아니라 메커니즘):
1. 사각 경계: 마스크 상단이 턱선 가로 직선인데 1패스 페더 5px뿐이고
   합성 뒤 턱 위 원본 100% 복원이라 알파가 0→약 50%로 점프했다.
   구역별 페더(RefRepaint.zonedFeatherAlpha): 목 중앙은 넓은 블러
   18px+턱선에서 0으로 시작하는 안쪽 램프(14~32px), 소매 구역은
   111 교훈대로 좁은 기본 페더 유지. 구역 경계는 smoothstep 혼합.
2. 가슴골: pass2 init이 닫힌 셔츠 픽셀 그대로라 강도 80%에서도
   닫힌 셔츠가 재생성됐고, 스캐폴드 V는 평평한 피부 삼각형이라
   골 그림자를 모델이 발명해야 했다. pass2 init 중앙 V 삼각형만
   피부 음영(중심 골 그림자+레이스 가장자리)으로 씨앗을 심고
   (띠 전체 중화 아님, 칼라·단추 조건 유지), 스캐폴드 V를 넓히고
   (반폭 0.28→0.34 얼굴폭, 깊이 1.00→1.15) 같은 음영을 칠한다.
   지표 미달 p2가 p1을 덮던 채택 규칙을 합격 또는 지표합 +0.05
   개선일 때만 채택으로 바꾸고, 참고 깊은V에서 미달이면 V 씨앗을
   넓히고 강도 0.80→0.92로 p1에서 한 번 더 여는 에스컬레이션을
   넣었다(시간은 pass2 한 판만큼 늘어날 수 있다).
3. 색 통일 dark gray: 채움 #4E5256(휘도 약 80)+휘도 tint 0.82~1.18이
   원본 휘도 지도를 검정/회색 얼룩으로 옮겼다. 회색 채움을 목표
   명도 쪽으로 되돌리고(dark 78→96 등), 옷 tint를 0.94~1.06으로
   압축, 프롬프트에 uniform dark gray fabric, 네거티브에서
   dark gray와 충돌하는 dark clothing 제거·patchy two-tone 추가,
   검정 트림 신호 시 black fabric/sleeves가 트림을 누르지 않게 분리.
4. 머리카락: 분할 쐐기·참고 쐐기 삼각형·pass2 띠가 머리 클래스를
   무조건 열었다. 중심 코어 0.16×얼굴폭 밖 머리카락은 세 곳 모두
   닫는다(hairProtectedAt, subtractHairFromBand, 진단 hairProtect%).
5. 줄무늬: 검출기가 중심 오프셋·얇은 이중선 평균 희석·V 구간
   coverage·dark gray 대비 문턱에서 떨어졌고, 크롭 강등 시 패턴이
   버려졌으며, 소매줄·흰단추 검출기가 아예 없었고, 레이스는 병합
   (analyzerTop lace 드롭)과 번역기 조건(plain lace 미인정)에서
   사라졌다. 검출기 재작성(중심 이동 탐색, 가장 어두운 열, 구간
   밀기, 문턱 완화), cuffStripe·whiteButtons 검출 추가, 강등 시
   패턴 방출, lace trim 병합 유지, 번역기·pass2 토큰 상속,
   스캐폴드에 트림선·흰단추·레이스 가장자리 씨앗까지 연결.
   p1 프롬프트는 디테일이 늘며 추정 82토큰이 돼 중복 문구를 줄여
   73토큰으로 맞췄다(bare arms→bare forearms 등).

검증: Gate168 total=64 fail=0. 전체 소스 javac 타입 검사 통과
(APK 빌드·공유는 하지 않음). 기존 게이트 회귀는 수정 전 기준선과
비교: Gate165 56/0, Gate166 26/0, Gate167 24/0, Gate163Mailbox 32/0,
Gate158/159Adult/159Wrist fail=0. Gate159Pass2 fail=6, Gate160 fail=1,
Gate161 fail=20→21, Gate162 fail=13→14, Gate163Image fail=6은
수정 전부터 있던 실패(164~167 의도 변경 미반영)이고, 168에서
늘어난 실패는 의도한 변경뿐이다(채움색 상향, bare arms 제거,
레이스 문구, 네거티브 정합). Gate164 fail=0→3도 같은 의도 변경.
합성 숫자이며 생성 품질·실기기 통과가 아니다.

```sh
export PATH=$HOME/workspace/tools/jdk-17/bin:$PATH
cd ~/workspace
SRC=personal-agent-app/app/src/main/java/kr/personalagent/app
ANDROID=$HOME/workspace/android-sdk/platforms/android-36/android.jar
mkdir -p /tmp/gate168-out
javac -encoding UTF-8 -cp "$ANDROID" -d /tmp/gate168-out \
  cola-tests/stubs/kr/personalagent/app/UserRules.java \
  cola-tests/stubs/kr/personalagent/app/LocalBrain.java \
  cola-tests/stubs/kr/personalagent/app/ImageEngine.java \
  cola-tests/stubs/kr/personalagent/app/AutoSegmentation.java \
  $SRC/RefDeepVPass.java $SRC/RefRepaint.java $SRC/OutfitAnalyzer.java \
  $SRC/OutfitPrompt.java $SRC/AdultOutfitIntent.java \
  $SRC/OutfitTaxonomy.java $SRC/ImagePromptTranslator.java \
  $SRC/WristClothRatio.java $SRC/ExampleClothing.java \
  cola-tests/Gate168Harness.java
java -cp "/tmp/gate168-out:$ANDROID" \
  kr.personalagent.app.Gate168Harness ~/workspace/personal-agent-app
```

## 168 델타 (피클 13:33 P0-P2, 같은 168/v0.10.93 로컬)
P0① 스캐폴드 전완존에 옷 마스크 적용: scaffold clothesPx 인자 추가,
전완 피부는 옷 실루엣 안쪽만 칠하고 배경은 원본 유지+전완차단% 진단.
마스크도 옷 실루엣+넥라인 쐐기로 축소(refTopMaskAdjust 사각 확장 게이트+
옆 영역 비옷 픽셀 닫기, maskShrink% 진단). 크롭/전체프레임 모두 옷
마스크를 같은 좌표로 전달한다.
P0② 마스크 상단 목 곡선: RefRepaint.neckMaskTopY(중심 jaw+0.015 →
어깨 jaw+0.060), 분할 쐐기·참고 마스크·스캐폴드 V·V 씨앗 상단이 곡선
아래만 열린다(옷 실루엣 픽셀은 분할 경계 자체가 피부 경계라 예외).
maskTop>=jawY·faceInMask=0 목표 유지, neckSkin%는 목 띠에서 마스크
밖에 지켜진 피부 비율로 재정의(목표30 표기).
P0③ 검정 네거티브를 all-black shirt, entirely black garment로 좁힘
(1패스 번역기+pass2). double black stripe trim positive 유지.
P1④ chestLight%(휘도>=200 도달 불가) 폐기, 쐐기 V피부% 신설.
pass2 생략/채택/에스컬레이션 게이트를 V피부>=25·chestDark<50으로 교체
(채택 개선폭 점수 V피부-chestDark +5%p). vOpen/cleavDip는 진단만.
P1⑤ pass2 init에 1패스와 같은 스캐폴드 적용(옷 tint 통일·V 피부 쐐기
음영·플래킷/트림/단추, 피부 픽셀 유지, 에스컬레이션은 V 넓게).
P2⑥ 스레드 A/B: image_native_threads=4/6/8, 기본 6 유지(167 실측
기록, 실측 없이 기본 변경 안 함), 값 바꾸면 컨텍스트 재오픈, 진단에
스레드·코어 표기. 스텝초는 네이티브 호출마다 크기별 키
(image_step_sec_512/_448)에 분리 기록(종전 합산 기록이 512에 448
스텝을 섞던 버그 수정), stepSec 진단 표기.
검증: Gate168 total=95 fail=0(델타 31검사 추가). 전체 소스 javac
타입 검사 통과(APK 빌드·공유 안 함). 회귀: Gate165 56/0, Gate166
26/0, Gate167 24/0, Gate163Mailbox 32/0, Gate158 fail=0,
Gate159Adult 42/0, Gate159Wrist 10/0. Gate164 fail=3→4는 P0③
의도 변경(p2 neg black guard가 옛 black fabric을 기대)뿐이다.
합성 숫자이며 생성 품질·실기기 통과가 아니다.
