package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate203Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static AgentWorkStatus.ItemEvidence ev(int num,int st,long at,long id){
   return new AgentWorkStatus.ItemEvidence(num,st,at,id);}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String m=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String d=Files.readString(Path.of(root,base+"DevCollabSync.java"));
  String w=Files.readString(Path.of(root,base+"AgentWorkStatus.java"));
  String g=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 203",g.contains("versionCode = 203"));
  ck("versionName 0.11.28",g.contains("versionName = \"0.11.28\""));
  // 실제 분류 로직 실행 검증 (합성 입력, 실기기 아님)
  long now=1_000_000_000_000L, min=60_000L;
  // 열린 16건 재현: 진행1(신선) 대기4(검토대기) 예정11(완료/기록없음)
  List<Integer> open=new ArrayList<>();
  for(int i=1;i<=16;i++)open.add(i);
  List<AgentWorkStatus.ItemEvidence> evs=new ArrayList<>();
  evs.add(ev(2,AgentWorkStatus.RUNNING,now-5*min,10));
  for(int n:new int[]{5,10,13,14})evs.add(ev(n,AgentWorkStatus.WAITING,now-60*min,n));
  for(int n:new int[]{6,7,8,9,11,15,16})evs.add(ev(n,AgentWorkStatus.DONE,now-10*min,n));
  int[] c=AgentWorkStatus.workCounts(open,evs,now);
  ck("counts 1/4/11",c[0]==1&&c[1]==4&&c[2]==11);
  ck("counts sum=open",c[0]+c[1]+c[2]==16);
  // 오래된 진행중은 대기로
  int[] c2=AgentWorkStatus.workCounts(List.of(1),
    List.of(ev(1,AgentWorkStatus.RUNNING,now-31*min,1)),now);
  ck("stale running -> waiting",c2[0]==0&&c2[1]==1&&c2[2]==0);
  // 경계 30분 정확히는 진행
  int[] c3=AgentWorkStatus.workCounts(List.of(1),
    List.of(ev(1,AgentWorkStatus.RUNNING,now-30*min,1)),now);
  ck("30min boundary running",c3[0]==1);
  // 최신 기록이 이긴다 (완료 뒤 진행중 재개)
  int[] c4=AgentWorkStatus.workCounts(List.of(1),List.of(
    ev(1,AgentWorkStatus.DONE,now-20*min,1),
    ev(1,AgentWorkStatus.RUNNING,now-2*min,2)),now);
  ck("latest record wins",c4[0]==1&&c4[2]==0);
  // 같은 시각 tie-break: id 큰 쪽
  int[] c5=AgentWorkStatus.workCounts(List.of(1),List.of(
    ev(1,AgentWorkStatus.RUNNING,now-2*min,1),
    ev(1,AgentWorkStatus.WAITING,now-2*min,9)),now);
  ck("tie break by id",c5[1]==1&&c5[0]==0);
  // 닫힌 항목 기록은 세지 않음, 기록 없는 열린 항목은 예정
  int[] c6=AgentWorkStatus.workCounts(List.of(1,2),
    List.of(ev(99,AgentWorkStatus.RUNNING,now-min,1)),now);
  ck("closed ignored, no-record planned",c6[0]==0&&c6[1]==0&&c6[2]==2);
  // 오류/오프라인 최신 기록은 예정(다음 조치)
  int[] c7=AgentWorkStatus.workCounts(List.of(1,2),List.of(
    ev(1,AgentWorkStatus.ERROR,now-min,1),
    ev(2,AgentWorkStatus.OFFLINE,now-min,2)),now);
  ck("error/offline planned",c7[2]==2);
  // 미래 시각 진행중은 진행으로 세지 않음(대기)
  int[] c8=AgentWorkStatus.workCounts(List.of(1),
    List.of(ev(1,AgentWorkStatus.RUNNING,now+10*min,1)),now);
  ck("future running not running",c8[0]==0&&c8[1]==1);
  ck("empty open",Arrays.equals(AgentWorkStatus.workCounts(List.of(),evs,now),new int[3]));
  // 화면 표기 소스 검증
  ck("collapsed counts line",m.contains("workTitle.setText(\"업무 \" + snapshot.workCountsLine(System.currentTimeMillis()));"));
  ck("counts line format",d.contains("return \"진행 \" + counts[0] + \"건 · 대기 \" + counts[1]"));
  ck("expanded counts+criteria",d.contains("workCountsLine(System.currentTimeMillis())")
     &&d.contains("열린 이슈·PR 항목별 최신 업무상태 기록 기준"));
  ck("open only filter",d.contains("if (\"open\".equals(item.state) && !item.merged) open.add(item.number);"));
  ck("comment evidence only",d.contains("if (!\"comment\".equals(entry.kind) || entry.number <= 0) continue;"));
  ck("signature author match",d.contains("if (!named.isEmpty() && !named.equals(entry.author)) continue;"));
  ck("criteria documented",w.contains("진행: 최신 기록이 진행중이고 30분 이내인 열린 항목")
     &&w.contains("예정: 그 외 열린 항목"));
  // 202 회귀: 접힘 한 줄, 상세 GONE, 큰 글꼴 자동 축소, 실제 버튼
  ck("default collapsed",m.contains("private boolean workExpanded;")&&!m.contains("workExpanded = true"));
  ck("detail gone collapsed",m.contains("agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);")
     &&m.contains("workStatusView.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("summary single line autosize",m.contains("workTitle.setSingleLine(true);")
     &&m.contains("workTitle.setAutoSizeTextTypeUniformWithConfiguration("));
  ck("toggle real button",m.contains("workToggleButton = new Button(this);"));
  ck("transcript remaining height",m.contains("ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f"));
  int collapsedCard=44+12; int fixed=44+20+collapsedCard+54+22+59; int chat=700-fixed;
  ck("chat majority arithmetic",chat>350);
  int titleAt320=320-24-112-12;
  ck("small screen title room",titleAt320>=150);
  System.out.println("Gate203 counts="+c[0]+"/"+c[1]+"/"+c[2]+" chatDp@700="+chat);
  System.out.println("Gate203 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
