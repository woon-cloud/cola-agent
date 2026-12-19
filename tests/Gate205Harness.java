package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate205Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static AgentWorkStatus.ItemEvidence req(int num,long at,long id){
   return new AgentWorkStatus.ItemEvidence(num,AgentWorkStatus.WAITING,at,id,"owner",true);}
 static AgentWorkStatus.ItemEvidence ev(int num,int st,long at,long id,String ag){
   return new AgentWorkStatus.ItemEvidence(num,st,at,id,ag);}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String m=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String d=Files.readString(Path.of(root,base+"DevCollabSync.java"));
  String g=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 205",g.contains("versionCode = 205"));
  ck("versionName 0.11.30",g.contains("versionName = \"0.11.30\""));
  long now=1_000_000_000_000L,min=60_000L;
  List<Integer> open=List.of(2,5,6,7);
  // 204 실기기 재현: 이슈 #2가 이미 대기라 요청이 달려도 건수는 그대로지만
  // 요청대기 1건이 따로 보여야 한다. 중복 요청 2건은 1건으로 묶인다.
  List<AgentWorkStatus.ItemEvidence> evs=List.of(
    ev(2,AgentWorkStatus.WAITING,now-5*min,10,"Muse"),
    req(2,now-2*min,11),
    req(2,now-min,12),
    ev(5,AgentWorkStatus.DONE,now-3*min,13,"pepsi"));
  int[] c=AgentWorkStatus.workCounts(open,evs,now);
  ck("counts unchanged 0/1/3",c[0]==0&&c[1]==1&&c[2]==3);
  ck("pending deduped 1",AgentWorkStatus.pendingWorkStartRequests(open,evs)==1);
  ck("pending latest at",AgentWorkStatus.latestPendingWorkStartAt(open,evs)==now-min);
  // 담당자 진행 기록이 오면 요청대기에서 빠지고 진행으로 바뀐다
  List<AgentWorkStatus.ItemEvidence> evs2=List.of(
    req(2,now-2*min,11),
    ev(2,AgentWorkStatus.RUNNING,now-min,12,"Muse"));
  ck("followup clears pending",AgentWorkStatus.pendingWorkStartRequests(open,evs2)==0);
  ck("followup running count",AgentWorkStatus.workCounts(open,evs2,now)[0]==1);
  // 담당자 완료 기록도 요청대기를 닫는다
  List<AgentWorkStatus.ItemEvidence> evs3=List.of(
    req(2,now-2*min,11),ev(2,AgentWorkStatus.DONE,now-min,12,"gpt"));
  ck("done clears pending",AgentWorkStatus.pendingWorkStartRequests(open,evs3)==0);
  // 닫힌 항목 요청은 세지 않음, 다른 항목 요청은 각각 셈
  List<AgentWorkStatus.ItemEvidence> evs4=List.of(
    req(99,now-min,20),req(5,now-min,21),req(6,now-min,22));
  ck("pending per item",AgentWorkStatus.pendingWorkStartRequests(open,evs4)==2);
  // 요청 기록 판별: 인용·일반 글은 요청 아님
  ck("request parse",AgentWorkStatus.isWorkStartRequest(
    "[승운님] [업무시작요청] 업무 시작해줘\n\n내용"));
  ck("quoted not request",!AgentWorkStatus.isWorkStartRequest(
    "> [승운님] [업무시작요청] 인용"));
  ck("plain not request",!AgentWorkStatus.isWorkStartRequest("[승운님] 그냥 글"));
  // 화면: 즉시 접수 표시, 버튼 상태, 빠른 후속 확인, 중복 방지
  ck("button received state",m.contains("workStartButton.setText(\"요청 접수됨\");")
    &&m.contains("workStartButton.setEnabled(false);"));
  ck("button sending state",m.contains("workStartButton.setText(\"요청 중…\");"));
  ck("local pending line",m.contains("countsLine += \" · 요청대기 1건\";"));
  ck("fast refresh",m.contains("handler.postDelayed(fastRefresh, 3_000L);")
    &&m.contains("handler.postDelayed(fastRefresh, 60_000L);"));
  ck("fast refresh cleared on pause",m.contains("handler.removeCallbacks(fastRefresh);"));
  ck("counts line pending",d.contains("line += \" · 요청대기 \" + pending + \"건\";"));
  ck("pending explained",d.contains("요청대기는 대기 중 업무 시작 요청이 접수돼"));
  ck("evidence request flag",d.contains("AgentWorkStatus.isWorkStartRequest(entry.body)"));
  // 202~204 회귀
  ck("default collapsed",m.contains("private boolean workExpanded;"));
  ck("detail gone collapsed",m.contains(
    "agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("summary autosize",m.contains("workTitle.setAutoSizeTextTypeUniformWithConfiguration("));
  ck("input kept on failure",m.contains("적은 글은 그대로 뒀어요."));
  System.out.println("Gate205 counts="+c[0]+"/"+c[1]+"/"+c[2]
    +" pending="+AgentWorkStatus.pendingWorkStartRequests(open,evs));
  System.out.println("Gate205 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
