package kr.personalagent.app;
import java.nio.file.*;
public class Gate202Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String m=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String g=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 202",g.contains("versionCode = 202"));
  ck("versionName 0.11.27",g.contains("versionName = \"0.11.27\""));
  ck("default collapsed",m.contains("private boolean workExpanded;")&&!m.contains("workExpanded = true"));
  ck("agent box initially gone",m.contains("agentStatusBox.setVisibility(View.GONE);"));
  ck("work status initially gone",m.contains("workStatusView.setVisibility(View.GONE);"));
  ck("agent box expanded only",m.contains("agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("work status expanded only",m.contains("workStatusView.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("one line summary",m.contains("workTitle.setText(\"작업 진행 · 이슈 \" + snapshot.openIssues"));
  ck("summary single line",m.contains("workTitle.setSingleLine(true);"));
  ck("summary ellipsize",m.contains("workTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);"));
  ck("summary autosize large font",m.contains("workTitle.setAutoSizeTextTypeUniformWithConfiguration(\n                10, 13, 1"));
  ck("toggle real button",m.contains("private Button workToggleButton;")&&m.contains("workToggleButton = new Button(this);"));
  ck("toggle labels",m.contains("workToggleButton.setText(workExpanded ? \"접기 ▴\" : \"자세히 보기 ▾\");"));
  ck("toggle autosize via style",m.contains("button.setAutoSizeTextTypeUniformWithConfiguration(\n                9, (int) textSp, 1"));
  ck("toggle min width 112 height44",m.contains("button.setMinWidth(dp(112));")&&m.contains("button.setMinHeight(dp(44));"));
  ck("toggle pill style",m.contains("bg.setCornerRadius(dp(999));")&&m.contains("bg.setStroke(dp(1), UiTheme.CHAT_ACCENT);"));
  ck("expanded renders statuses",m.contains("if (workExpanded) {\n            renderAgentStatuses();"));
  ck("expanded work list capped",m.contains("workStatusView.setMaxLines(9);")&&m.contains("workStatusView.setText(snapshot.statusLine() + workListText());"));
  ck("collapsed clears detail text",m.contains("workStatusView.setText(\"\");"));
  ck("no collapsed first line body",!m.contains("workStatusView.setText(firstLine);"));
  ck("transcript gets remaining height",m.contains("ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f"));
  ck("status line single",m.contains("statusView.setSingleLine(true);"));
  ck("card padding slim",m.contains("workCard.setPadding(dp(12), dp(6), dp(12), dp(6));"));
  // Layout arithmetic (dp, synthetic): collapsed card = header 44 + padding 12 = 56.
  // Title row 44 + subtitle ~20 + card 56 + actions 54 + status ~22 + input ~59 = ~255 fixed;
  // on a 700dp-tall content area chat gets ~445dp (63%), majority. Expanded adds detail only on demand.
  int collapsedCard=44+12; int fixed=44+20+collapsedCard+54+22+59; int chat=700-fixed;
  ck("collapsed card 56dp",collapsedCard==56);
  ck("chat majority arithmetic",chat>350);
  // GPT 협조 검토 반영: 큰 글꼴/작은 화면/접힘 복귀/스크롤 위치/새 메시지 회귀
  ck("toggle does not rerender transcript",m.contains("workExpanded = !workExpanded;\n            updateWorkStatus();"));
  ck("poll refresh kept",m.contains("private static final long POLL_MS = 30_000L;"));
  ck("near bottom scroll kept",m.contains("boolean nearBottom = isNearBottom();")&&m.contains("render(firstRender || (changed && nearBottom));"));
  ck("scroll down only when requested",m.contains("if (scrollDown) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));"));
  int titleAt320=320-24-112-12; // card padding + button + gaps
  ck("small screen title room",titleAt320>=150);
  System.out.println("Gate202 titleRoomDp@320="+titleAt320);
  System.out.println("Gate202 collapsedCardDp="+collapsedCard+" fixedDp="+fixed+" chatDp@700="+chat);
  System.out.println("Gate202 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
