# Gate190 (190, v0.11.15)

예약·알람 개선 합성 검증. 실기기 통과가 아니다.

- 예약 실행 알림 제목·본문에 실제 예약 내용·예약 시각 표시 (`Alarm190.notificationTitle/Body`), 단순 리마인더는 두뇌 없이 내용 그대로 알림.
- 기상·알람 요청은 `ACTION_SET_ALARM` + `EXTRA_SKIP_UI`로 삼성 시계(`com.sec.android.app.clockpackage`, 없으면 기본 시계 앱) 등록 시도. 콜라 자체 예약은 항상 유지.
- 등록 검증은 `AlarmManager.getNextAlarmClock()` 대조: 시각·시계 패키지 일치만 VERIFIED, 다음 알람이 다르면 UNVERIFIED(성공 단정 금지), 없으면 FAILED로 콜라 자체 예약 대체 보고.
- 일회성 24시간 밖 예약은 시계 앱이 다음 발생만 잡으므로 콜라 자체 예약만 사용. 반복(매일/평일/요일)은 `EXTRA_DAYS` 전달.
- 예약 목록에 `삼성 시계 연동` 표기로 자체 예약과 구분.

실행: `javac -encoding UTF-8 -d /tmp/gate190 app/src/main/java/kr/personalagent/app/Alarm190.java app/src/main/java/kr/personalagent/app/LocalTools.java app/src/main/java/kr/personalagent/app/ToolLoop187.java tests/Gate190Harness.java && java -cp /tmp/gate190 kr.personalagent.app.Gate190Harness .`

결과: Gate190 40/0. 회귀 Gate189 44/1(버전 핀 1건만).
미검증: 실기기 삼성 시계 등록·검증 보고, 예약 알림 표시.
