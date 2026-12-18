package kr.personalagent.app;
import java.nio.file.*;
public class Gate194Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static String read(String root,String p)throws Exception{return Files.readString(Path.of(root,p));}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String sync=read(root,base+"DevCollabSync.java");
  String mailbox=read(root,base+"MailboxActivity.java");
  String gradle=read(root,"app/build.gradle.kts");

  ck("version 194",gradle.contains("versionCode = 194")&&gradle.contains("versionName = \"0.11.19\""));

  // 실기기 결함 재현: 열린 PR, merged=false, merged_at=null
  ck("open pr null merged_at not merged",!PrState.isMerged(false,null));
  ck("open pr string null not merged",!PrState.isMerged(false,"null"));
  ck("open pr empty merged_at not merged",!PrState.isMerged(false,""));
  ck("open pr label reviewing","열림 · 검토 중".equals(PrState.label(true,"open",false,false)));
  ck("open pr never merged label",!"병합 완료".equals(PrState.label(true,"open",true,false)));
  ck("open draft label","초안 · 검토 전".equals(PrState.label(true,"open",false,true)));
  ck("closed merged flag",PrState.isMerged(true,null));
  ck("closed merged_at timestamp",PrState.isMerged(false,"2026-12-18T08:55:46Z"));
  ck("closed merged label","병합 완료".equals(PrState.label(true,"closed",true,false)));
  ck("closed unmerged label","닫힘(미병합)".equals(PrState.label(true,"closed",false,false)));
  ck("open issue label","진행 중".equals(PrState.label(false,"open",false,false)));
  ck("closed issue label","닫힘".equals(PrState.label(false,"closed",false,false)));
  ck("unknown state label","상태 미확인".equals(PrState.label(true,"",false,false)));
  ck("null state label","상태 미확인".equals(PrState.label(true,null,true,false)));
  ck("garbage state label","상태 미확인".equals(PrState.label(false,"weird",false,false)));

  ck("sync null-safe merged_at",sync.contains("pr.isNull(\"merged_at\")")&&sync.contains("PrState.isMerged"));
  ck("sync label delegates",sync.contains("PrState.label(item.pullRequest"));
  ck("cache open merged cleared",sync.contains("if (\"open\".equals(w.state)) w.merged = false;"));
  ck("actions label distinct",sync.contains("GitHub Actions: ")&&!sync.contains("자동 검토: "));
  ck("old optstring merged bug gone",!sync.contains("!pr.optString(\"merged_at\", \"\").isEmpty()"));

  // 193 실기기: 작업 카드가 대화창을 가림 -> 기본 접힘 한 줄 요약
  ck("work card collapsed by default",mailbox.contains("private boolean workExpanded;"));
  ck("work card toggle",mailbox.contains("workExpanded = !workExpanded;"));
  ck("collapsed summary two lines max",mailbox.contains("workStatusView.setMaxLines(2);"));
  ck("collapsed shows detail hint",mailbox.contains("자세히 ▾"));
  ck("expanded shows full list",mailbox.contains("접기 ▴")&&mailbox.contains("+ workListText()"));
  ck("transcript takes remaining height",mailbox.contains("ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f"));
  ck("subtitle single line",mailbox.contains("subtitle.setSingleLine(true);"));
  ck("warn line removed",!mailbox.contains("그래도 토큰·키·개인정보는 넣지 마세요."));

  System.out.println("Gate194 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
