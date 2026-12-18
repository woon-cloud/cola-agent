# Gate194 (194, v0.11.19) PR 상태 오표시 + 협업 화면 레이아웃 수정

합성·소스 검증이며 실기기 통과가 아니다.

- 실기기 결함: 열린 PR #3이 협업 화면에서 '병합 완료'로 표시됐다. 원인은 `merged_at` JSON null을 `optString`으로 읽으면 문자열 "null"이 돼 병합으로 오판한 것이다.
- 신규 `PrState.java`: Android·JSON 무의존 순수 판정. merged_at null/"null"/빈 값은 미병합, 열린 PR은 병합 완료 표시 금지, state 불명 시 '상태 미확인'.
- `DevCollabSync`: `pr.isNull("merged_at")`로 먼저 가르고, 193 캐시에 잘못 저장된 열린 PR merged=true를 정리한다.
- 상단 카드 '자동 검토' 표기를 'GitHub Actions'로 바꿔 GPT 예약 검토와 구분한다.
- 실기기 결함: 작업 진행 카드(최근 작업 5건 포함)가 화면 절반을 차지해 대화가 가려졌다. 기본은 한 줄 요약(최대 2줄)으로 접고, 카드를 누르면 전체 작업 목록이 펼쳐지며 다시 누르면 접힌다. 부제 한 줄, 버튼 높이 축소, 입력칸 위 경고 한 줄 제거로 대화 영역을 넓혔다.

실행: `javac -encoding UTF-8 -d /tmp/gate194 app/src/main/java/kr/personalagent/app/PrState.java tests/Gate194Harness.java && java -cp /tmp/gate194 kr.personalagent.app.Gate194Harness .`

결과: Gate194 29/0. 회귀 Gate193 37/2(194 버전 핀 1건 + 의도한 Actions 표기 변경 1건).
미검증(실기기): PR #3·#4가 '열림 · 검토 중'으로 보이는지, 작업 카드 접힌 상태에서 대화가 넓게 보이고 눌러 펼치기/접기가 되는지, 30초 자동 갱신, 댓글 전송, 기존 데이터 유지.
