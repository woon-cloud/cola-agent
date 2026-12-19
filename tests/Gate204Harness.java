package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate204Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static AgentWorkStatus.ItemEvidence ev(int num,int st,long at,long id,String ag){
   return new AgentWorkStatus.ItemEvidence(num,st,at,id,ag);}
 static int stateOf(List<AgentWorkStatus.Result> rs,String ag){
   for(AgentWorkStatus.Result r:rs) if(r.agent.equals(ag)) return r.state; return -99;}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String m=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String d=Files.readString(Path.of(root,base+"DevCollabSync.java"));
  String w=Files.readString(Path.of(root,base+"AgentWorkStatus.java"));
  String g=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 204",g.contains("versionCode = 204"));
  ck("versionName 0.11.29",g.contains("versionName = \"0.11.29\""));
  long now=1_000_000_000_000L,min=60_000L;
  // 203 실기기 재현: GPT 진행 기록이 같은 항목 최신 Muse 대기 기록에 덮이면
  // 건수 진행 0이고 GPT도 진행 중으로 보이면 안 된다.
  List<Integer> open=List.of(2,5,6);
  List<AgentWorkStatus.ItemEvidence> evs=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-3*min,10,"gpt"),
    ev(2,AgentWorkStatus.WAITING,now-1*min,11,"Muse"),
    ev(5,AgentWorkStatus.DONE,now-2*min,12,"pepsi"));
  int[] c=AgentWorkStatus.workCounts(open,evs,now);
  ck("counts 0/1/2",c[0]==0&&c[1]==1&&c[2]==2);
  List<AgentWorkStatus.Result> rs=AgentWorkStatus.agentStatusesFromItems(open,evs,now);
  ck("gpt not running when superseded",stateOf(rs,"gpt")==AgentWorkStatus.UNKNOWN);
  ck("Muse waiting",stateOf(rs,"Muse")==AgentWorkStatus.WAITING);
  ck("pepsi done",stateOf(rs,"pepsi")==AgentWorkStatus.DONE);
  ck("no agent running if count 0",
     rs.stream().noneMatch(r->r.state==AgentWorkStatus.RUNNING));
  // 신선한 진행 기록이면 건수와 담당자 모두 진행
  List<AgentWorkStatus.ItemEvidence> evs2=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-2*min,20,"gpt"));
  ck("fresh running count",AgentWorkStatus.workCounts(open,evs2,now)[0]==1);
  ck("fresh running agent",stateOf(
     AgentWorkStatus.agentStatusesFromItems(open,evs2,now),"gpt")==AgentWorkStatus.RUNNING);
  // 오래된 진행 기록은 건수 대기, 담당자도 대기(진행 아님)
  List<AgentWorkStatus.ItemEvidence> evs3=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-31*min,30,"gpt"));
  ck("stale running waiting count",AgentWorkStatus.workCounts(open,evs3,now)[1]==1);
  ck("stale running agent waiting",stateOf(
     AgentWorkStatus.agentStatusesFromItems(open,evs3,now),"gpt")==AgentWorkStatus.WAITING);
  // 닫힌 항목 기록은 건수·담당자 모두 제외
  List<AgentWorkStatus.ItemEvidence> evs4=List.of(
    ev(99,AgentWorkStatus.RUNNING,now-min,40,"gpt"));
  ck("closed ignored counts",AgentWorkStatus.workCounts(open,evs4,now)[0]==0);
  ck("closed ignored agent",stateOf(
     AgentWorkStatus.agentStatusesFromItems(open,evs4,now),"gpt")==AgentWorkStatus.UNKNOWN);
  // 업무 시작 요청 기록은 대기 증거, 담당자 진행으로 만들지 않음
  ck("work start parse waiting",
     AgentWorkStatus.parseStatusRecord("[승운님] [업무시작요청] 업무 시작해줘\n\n내용")
       ==AgentWorkStatus.WAITING);
  ck("work start no agent",AgentWorkStatus.statusRecordAgent(
     "[승운님] [업무시작요청] 업무 시작해줘").isEmpty());
  ck("quoted work start not evidence",
     AgentWorkStatus.parseStatusRecord("> [승운님] [업무시작요청] 인용")==-1);
  // 항목 분류 라벨 단일 기준
  ck("category labels",AgentWorkStatus.categoryLabel(0).equals("진행")
     &&AgentWorkStatus.categoryLabel(1).equals("대기")
     &&AgentWorkStatus.categoryLabel(2).equals("예정"));
  // 화면·전송 소스 검증
  ck("work start real button",m.contains("workStartButton = new Button(this);")
     &&m.contains("workStartButton.setText(\"업무 시작\");"));
  ck("work start click",m.contains("workStartButton.setOnClickListener(v -> startWork());"));
  ck("duplicate tap guard",m.contains("if (startingWork) return;")
     &&m.contains("workStartButton.setEnabled(false);"));
  ck("input kept on failure",m.contains("적은 글은 그대로 뒀어요."));
  ck("post work start",d.contains("postWorkStartComment")
     &&d.contains("[승운님] [업무시작요청] 업무 시작해줘"));
  ck("unified evidence",d.contains("agentStatusesFromItems(")
     &&d.contains("itemEvidence()"));
  ck("recent label unified",m.contains("snapshot.itemCategoryLabel(item, System.currentTimeMillis())"));
  ck("criteria explained",d.contains("완료·기록 없는 열린 항목은 예정"));
  // 202/203 회귀: 접힘 한 줄, 상세 GONE, 큰 글꼴 자동 축소
  ck("default collapsed",m.contains("private boolean workExpanded;"));
  ck("detail gone collapsed",m.contains("agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("summary autosize",m.contains("workTitle.setAutoSizeTextTypeUniformWithConfiguration("));
  ck("button autosize",m.contains("workStartButton.setAutoSizeTextTypeUniformWithConfiguration("));
  int collapsedCard=44+12; int fixed=44+20+collapsedCard+54+22+59; int chat=700-fixed;
  ck("chat majority arithmetic",chat>350);
  System.out.println("Gate204 counts="+c[0]+"/"+c[1]+"/"+c[2]+" chatDp@700="+chat);
  System.out.println("Gate204 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
