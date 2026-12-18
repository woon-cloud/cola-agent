# Gate195 (195, v0.11.20) 협업 화면 버튼 글자 잘림 수정

합성·소스 검증이며 실기기 통과가 아니다.

- 실기기 결함(2026-12-18 18:11 KST): 194 협업 화면은 잘 동작하지만 '지금 확인하기'·'GitHub에서 열기' 버튼 글자가 위아래로 잘려 보였다.
- 원인: 버튼 높이 36dp인데 `UiTheme.warmSecondary`가 위아래 패딩 12dp씩(합 24dp)에 글자 15sp를 넣어 내용 높이가 버튼을 넘었다.
- 수정: `styleCollabButton`으로 협업 화면 버튼(연결 바꾸기·지금 확인하기·GitHub에서 열기·이전 대화 더 보기)의 위아래 패딩을 0으로 하고 높이를 48dp(연결 버튼 44dp), 글자 14sp(연결 13sp), 가운데 정렬·한 줄로 맞췄다. 보내기 버튼도 높이 52dp·위아래 패딩 0으로 맞췄다.

실행: `javac -encoding UTF-8 -d /tmp/gate195 tests/Gate195Harness.java && java -cp /tmp/gate195 kr.personalagent.app.Gate195Harness .`

결과: Gate195 19/0. 회귀 Gate194 29/1(195 버전 핀 1건만).
미검증(실기기): 버튼 글자가 온전히 보이는지, 대화 영역·작업 카드 접힘 유지, 기존 데이터 유지.
