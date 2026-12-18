# Gate182 (2026-12-18)

긴급 정정: 원본은 팔짱이 아니다. 테스트 원본 2장 모두 셀카로
한쪽 팔을 앞으로 뻗고 다른 손에 커피컵을 든 구도이며, 하나는
검은 집업 긴소매, 다른 하나는 검은 오프숄더 긴소매다.
180 결과의 팔짱·흰 컵 덩어리·가슴 과노출은 생성 붕괴였다.
181 armCross 보호 전제가 틀렸으므로 181은 시험하지 말고
182로 교체한다.

182 조치:
- protectFallback182: fallback에서 중앙 가슴 코어
  (|dx|<=0.30faceW, jaw~jaw+0.22) 밖 원본 피부(뻗은 팔·컵 든
  손·목·어깨)를 전부 생성/옷 마스크에서 제외.
- 스캐폴드 fallback: 전완 피부존 칠 끔, 원본 피부 픽셀 보존.
  없는 팔짱·맨팔을 씨앗으로 만들지 않는다.
- 프롬프트 fallback: bare forearms/bare arms 제거,
  네거티브 앞에 crossed arms, folded arms,
  arms crossed over chest 추가(1패스·pass2).
- pose182 진단: 턱 아래 피부 좌/우/하단 분포와
  fallbackProtect182 제거 px를 기록해 두 원본을 사진 없이 구분.
- 181의 vOpen 상한·upperGuard 약하게·propGuard·pass2 축소는 유지.

검증: Gate182 21/0 (protect182 제거 42400 합성, 뻗은 팔·컵 손·
목 피부 마스크 제외, 가슴 코어 유지, 스캐폴드 전완존 0,
원본 팔/손 픽셀 무변경, V 씨앗 유지, bare forearms 제거,
crossed arms 네거티브). 회귀 Gate181/180/178은 옛 버전 표기
1건씩만 실패, Gate166 26/0, Gate167 24/0.
합성·코드 숫자이며 생성 품질·실기기 통과 아님.
