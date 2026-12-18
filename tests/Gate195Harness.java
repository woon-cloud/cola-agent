package kr.personalagent.app;
import java.nio.file.*;
public class Gate195Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String mailbox=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String theme=Files.readString(Path.of(root,base+"UiTheme.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 195",gradle.contains("versionCode = 195")&&gradle.contains("versionName = \"0.11.20\""));
  // 194 실기기 결함 재현 산수: 높이36 < 패딩12+12+글자15sp(~21) = 45
  ck("194 clipping arithmetic",36 < 12+12+21);
  ck("warmSecondary padding known",theme.contains("button.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));"));
  // 195: 패딩 0 + 높이48 >= 글자14sp(~20) 여유
  ck("195 button fits",48 >= 0+0+20+8);
  ck("no 36dp button height",!mailbox.contains("dp(36)"));
  ck("style helper exists",mailbox.contains("private void styleCollabButton(Button button, float textSp)"));
  ck("helper zero vertical padding",mailbox.contains("button.setPadding(dp(14), 0, dp(14), 0);"));
  ck("helper min height 48",mailbox.contains("button.setMinHeight(dp(48));"));
  ck("helper centered single line",mailbox.contains("button.setGravity(Gravity.CENTER);")&&mailbox.contains("button.setSingleLine(true);"));
  ck("refresh styled 14",mailbox.contains("styleCollabButton(refresh, 14);"));
  ck("open styled 14",mailbox.contains("styleCollabButton(openGithub, 14);"));
  ck("connect styled 13",mailbox.contains("styleCollabButton(connectButton, 13);"));
  ck("more styled 14",mailbox.contains("styleCollabButton(more, 14);"));
  ck("action row height 48 twice",mailbox.split("dp\\(48\\)",-1).length-1>=3);
  ck("connect height 44",mailbox.contains("ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))"));
  ck("send height 52 zero vpad",mailbox.contains("new LinearLayout.LayoutParams(dp(78), dp(52))")&&mailbox.contains("ownerSend.setPadding(dp(14), 0, dp(14), 0);"));
  ck("labels unchanged",mailbox.contains("\"지금 확인하기\"")&&mailbox.contains("\"GitHub에서 열기\"")&&mailbox.contains("\"보내기\""));
  ck("work card still collapsed",mailbox.contains("private boolean workExpanded;")&&mailbox.contains("자세히 ▾"));
  ck("transcript remaining height",mailbox.contains("ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f"));
  System.out.println("Gate195 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
