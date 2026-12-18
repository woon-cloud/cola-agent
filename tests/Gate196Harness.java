package kr.personalagent.app;
import java.nio.file.*;
public class Gate196Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String mailbox=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 196",gradle.contains("versionCode = 196")&&gradle.contains("versionName = \"0.11.21\""));
  // 195 실기기 결함: 접기/자세히가 본문 글자뿐이라 버튼으로 안 보임
  ck("toggle is real Button field",mailbox.contains("private Button workToggleButton;"));
  ck("toggle created as Button",mailbox.contains("workToggleButton = new Button(this);"));
  ck("collapsed label on button",mailbox.contains("workToggleButton.setText(workExpanded ? \"접기 ▴\" : \"자세히 보기 ▾\");"));
  ck("initial label 자세히 보기",mailbox.contains("workToggleButton.setText(\"자세히 보기 ▾\");"));
  ck("no 자세히 in body text",!mailbox.contains("· 자세히 ▾\""));
  ck("no 접기 prefix in body text",!mailbox.contains("\"작업 진행 · 접기 ▴\\n\""));
  ck("body collapsed first line only",mailbox.contains("workStatusView.setText(firstLine);"));
  ck("body expanded status only",mailbox.contains("workStatusView.setText(snapshot.statusLine() + workListText());"));
  ck("toggle click flips state",mailbox.contains("workToggleButton.setOnClickListener")&&mailbox.contains("workExpanded = !workExpanded;"));
  ck("card text not clickable toggle",!mailbox.contains("workStatusView.setOnClickListener"));
  ck("toggle styled pill",mailbox.contains("private void styleWorkToggleButton(Button button)")
      &&mailbox.contains("bg.setCornerRadius(dp(999));")
      &&mailbox.contains("bg.setColor(UiTheme.CHAT_SURFACE_2);")
      &&mailbox.contains("bg.setStroke(dp(1), UiTheme.CHAT_ACCENT);"));
  ck("toggle accent bold text",mailbox.contains("button.setTextColor(UiTheme.CHAT_ACCENT);")
      &&mailbox.contains("button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);"));
  ck("toggle height 44",mailbox.contains("ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))")
      &&mailbox.contains("button.setMinHeight(dp(44));"));
  ck("toggle min width 112",mailbox.contains("button.setMinWidth(dp(112));"));
  ck("toggle hidden when empty",mailbox.contains("workToggleButton.setVisibility(View.GONE);"));
  ck("toggle visible with data",mailbox.contains("workToggleButton.setVisibility(View.VISIBLE);"));
  ck("header title 작업 진행",mailbox.contains("workTitle.setText(\"작업 진행\");"));
  // 195 회귀: 다른 버튼 글자 잘림 수정 유지
  ck("195 button style kept",mailbox.contains("private void styleCollabButton(Button button, float textSp)")
      &&mailbox.contains("button.setPadding(dp(14), 0, dp(14), 0);"));
  ck("195 labels kept",mailbox.contains("\"지금 확인하기\"")&&mailbox.contains("\"GitHub에서 열기\"")&&mailbox.contains("\"보내기\""));
  ck("transcript remaining height",mailbox.contains("ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f"));
  System.out.println("Gate196 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
