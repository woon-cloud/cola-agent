package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate190Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String main=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/MainActivity.java"));
  String fgs=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/AgentForegroundService.java"));
  String manifest=Files.readString(Path.of(root,"app/src/main/AndroidManifest.xml"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  long runAt=1797571980000L; // fixed instant for formatting checks
  // wake intent
  ck("wake tomorrow",Alarm190.isWakeRequest("내일 아침 7시에 깨워줘"));
  ck("wake alarm set",Alarm190.isWakeRequest("알람 7시로 맞춰줘"));
  ck("wake list no",!Alarm190.isWakeRequest("알람 목록 보여줘"));
  ck("wake cancel no",!Alarm190.isWakeRequest("알람 취소해줘"));
  ck("wake capability no",!Alarm190.isWakeRequest("알람 맞출 수 있어?"));
  ck("plain reminder not wake",!Alarm190.isWakeRequest("1분 뒤에 테스트라고 알려줘"));
  // simple reminder
  ck("simple test",Alarm190.isSimpleReminder("1분 뒤에 테스트라고 알려줘","1분 뒤에 테스트라고 알려줘"));
  ck("simple wake",Alarm190.isSimpleReminder("내일 아침 7시에 깨워줘","내일 아침 7시에 깨워줘 [삼성시계]"));
  ck("complex search not simple",!Alarm190.isSimpleReminder("뉴스 검색해서 알려줘","뉴스 검색해서 알려줘"));
  ck("reminder text said","테스트".equals(Alarm190.reminderText("1분 뒤에 테스트라고 알려줘","1분 뒤에 테스트라고 알려줘")));
  ck("reminder text wake","기상 알림".equals(Alarm190.reminderText("내일 아침 7시에 깨워줘","내일 아침 7시에 깨워줘")));
  // notification title/body carry real title+time, never generic only
  String t=Alarm190.notificationTitle("1분 뒤에 테스트라고 알려줘","1분 뒤에 테스트라고 알려줘",true);
  ck("notif title content",t.contains("테스트")&&!t.equals("콜라 작업 완료"));
  String b=Alarm190.notificationBody("1분 뒤에 테스트라고 알려줘","1분 뒤에 테스트라고 알려줘",runAt,"테스트",true);
  ck("notif body time",b.contains("예약")&&b.contains("테스트")&&b.matches(".*\\d+월 \\d+일 \\d{2}:\\d{2}.*"));
  String ft=Alarm190.notificationTitle("내일 아침 7시에 깨워줘","내일 아침 7시에 깨워줘",false);
  ck("notif fail title",ft.contains("기상 알림"));
  // days
  ck("days oneoff empty",Alarm190.daysFor("",runAt).isEmpty());
  ck("days daily 7",Alarm190.daysFor("매일",runAt).size()==7);
  ck("days weekday 5",Alarm190.daysFor("평일",runAt).equals(List.of(2,3,4,5,6)));
  ck("days monday",Alarm190.daysFor("월요일",runAt).equals(List.of(2)));
  // eligibility
  long now=runAt-3600_000L;
  ck("eligible 1h",Alarm190.clockEligible(runAt,now,""));
  ck("not eligible 2days oneoff",!Alarm190.clockEligible(runAt+48L*3600_000L,now,""));
  ck("eligible recurring far",Alarm190.clockEligible(runAt+48L*3600_000L,now,"매일"));
  ck("not eligible past",!Alarm190.clockEligible(now-1000,now,""));
  // verify classification: never claim success without match
  ck("verify match samsung",Alarm190.verifyNextAlarm(runAt,"com.sec.android.app.clockpackage",runAt)==Alarm190.ClockVerify.VERIFIED);
  ck("verify earlier other unverified",Alarm190.verifyNextAlarm(runAt-3600_000L,"com.sec.android.app.clockpackage",runAt)==Alarm190.ClockVerify.UNVERIFIED);
  ck("verify none failed",Alarm190.verifyNextAlarm(0,"",runAt)==Alarm190.ClockVerify.FAILED);
  ck("verify wrong pkg unverified",Alarm190.verifyNextAlarm(runAt,"com.example.other",runAt)==Alarm190.ClockVerify.UNVERIFIED);
  ck("status verified text",Alarm190.clockStatusText(Alarm190.ClockVerify.VERIFIED,runAt).contains("확인했어요"));
  ck("status unverified no claim",Alarm190.clockStatusText(Alarm190.ClockVerify.UNVERIFIED,runAt).contains("단정하지 않을게요"));
  ck("status failed fallback",Alarm190.clockStatusText(Alarm190.ClockVerify.FAILED,runAt).contains("콜라 자체 예약"));
  // wiring
  ck("fgs notif title wired",fgs.contains("Alarm190.notificationTitle(title, body, success)"));
  ck("fgs simple reminder wired",fgs.contains("Alarm190.isSimpleReminder(title, body)"));
  ck("fgs no generic reservation title",!fgs.contains("showResult(this, \"콜라 작업 완료\""));
  ck("main set alarm intent",main.contains("AlarmClock.ACTION_SET_ALARM")&&main.contains("EXTRA_SKIP_UI"));
  ck("main samsung package",main.contains("com.sec.android.app.clockpackage"));
  ck("main verify next alarm",main.contains("getNextAlarmClock()")&&main.contains("Alarm190.verifyNextAlarm"));
  ck("main cola kept",main.contains("콜라 자체 예약도 같이 걸어뒀어요"));
  ck("main list distinguishes",main.contains("삼성 시계 연동"));
  ck("manifest set alarm perm",manifest.contains("com.android.alarm.permission.SET_ALARM"));
  ck("manifest clock query",manifest.contains("com.sec.android.app.clockpackage"));
  ck("version190",gradle.contains("versionCode = 190")&&gradle.contains("0.11.15"));
  System.out.println("Gate190 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
