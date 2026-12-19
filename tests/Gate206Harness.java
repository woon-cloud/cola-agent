package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate206Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static AgentWorkStatus.ItemEvidence req(int num,long at,long id){
   return req(num,at,id,"","content-"+id);}
 static AgentWorkStatus.ItemEvidence req(int num,long at,long id,String key,String content){
   return new AgentWorkStatus.ItemEvidence(num,AgentWorkStatus.WAITING,at,id,"owner",true,
     null,key,content);}
 static AgentWorkStatus.ItemEvidence ev(int num,int st,long at,long id,String ag,long... refs){
   Set<Long> set=new HashSet<>();
   for(long r:refs)set.add(r);
   return new AgentWorkStatus.ItemEvidence(num,st,at,id,ag,false,set);}
 static AgentWorkStatus.Result resultOf(List<AgentWorkStatus.Result> rs,String ag){
   for(AgentWorkStatus.Result r:rs)if(ag.equals(r.agent))return r;
   return null;}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String m=Files.readString(Path.of(root,base+"MailboxActivity.java"));
  String d=Files.readString(Path.of(root,base+"DevCollabSync.java"));
  String w=Files.readString(Path.of(root,base+"AgentWorkStatus.java"));
  String g=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 206",g.contains("versionCode = 206"));
  ck("versionName 0.11.31",g.contains("versionName = \"0.11.31\""));
  long now=1_000_000_000_000L,min=60_000L;
  List<Integer> open=List.of(2,5,6,7);
  long reqId=7859381782L;

  // 요청만 있으면 요청대기 1, 항목은 대기, 담당자 작업은 0
  List<AgentWorkStatus.ItemEvidence> onlyReq=List.of(req(2,now-2*min,reqId));
  ck("pending 1",AgentWorkStatus.pendingWorkStartRequests(open,onlyReq)==1);
  ck("pending item waiting",AgentWorkStatus.workCounts(open,onlyReq,now)[1]==1);
  ck("pending no agent task",AgentWorkStatus.agentTaskCounts(open,onlyReq,now)[0]==0);

  // 무관한 완료 기록으로는 풀리지 않음 (205 결함 재현 방지)
  List<AgentWorkStatus.ItemEvidence> unrelated=List.of(
    req(2,now-5*min,reqId),
    ev(2,AgentWorkStatus.DONE,now-min,reqId+10,"gpt"),
    ev(2,AgentWorkStatus.DONE,now-min,reqId+11,"Muse",9999999999L));
  ck("unrelated does not clear",AgentWorkStatus.pendingWorkStartRequests(open,unrelated)==1);

  // Muse만 ID 명시하면 GPT 몫이 남아 여전히 요청대기, Muse는 진행
  List<AgentWorkStatus.ItemEvidence> claudeAck=List.of(
    req(2,now-5*min,reqId),
    ev(2,AgentWorkStatus.RUNNING,now-2*min,reqId+20,"Muse",reqId));
  ck("one ack still pending",AgentWorkStatus.pendingWorkStartRequests(open,claudeAck)==1);
  ck("pending agent is gpt",AgentWorkStatus.requestGroups(open,claudeAck)
    .get(0).pendingAgents().equals(List.of("gpt")));
  ck("claude running",resultOf(AgentWorkStatus.agentStatusesFromItems(
    open,claudeAck,now),"Muse").state==AgentWorkStatus.RUNNING);

  // GPT까지 ID 명시하면 풀리고, 같은 항목 동시 진행: 항목 1건, 담당자 2건
  List<AgentWorkStatus.ItemEvidence> bothAck=List.of(
    req(2,now-5*min,reqId),
    ev(2,AgentWorkStatus.RUNNING,now-2*min,reqId+20,"Muse",reqId),
    ev(2,AgentWorkStatus.RUNNING,now-min,reqId+21,"gpt",reqId));
  ck("both ack clears",AgentWorkStatus.pendingWorkStartRequests(open,bothAck)==0);
  int[] itemCounts=AgentWorkStatus.workCounts(open,bothAck,now);
  int[] taskCounts=AgentWorkStatus.agentTaskCounts(open,bothAck,now);
  ck("item running 1",itemCounts[0]==1);
  ck("agent tasks running 2",taskCounts[0]==2&&taskCounts[1]==0);
  List<AgentWorkStatus.Result> both=AgentWorkStatus.agentStatusesFromItems(open,bothAck,now);
  ck("both agents running",resultOf(both,"gpt").state==AgentWorkStatus.RUNNING
    &&resultOf(both,"Muse").state==AgentWorkStatus.RUNNING);

  // 순서 역전이어도 같은 결과
  List<AgentWorkStatus.ItemEvidence> reversed=new ArrayList<>(bothAck);
  Collections.reverse(reversed);
  ck("order reversal pending",AgentWorkStatus.pendingWorkStartRequests(open,reversed)==0);
  ck("order reversal tasks",AgentWorkStatus.agentTaskCounts(open,reversed,now)[0]==2);
  ck("order reversal counts",AgentWorkStatus.workCounts(open,reversed,now)[0]==1);

  // 중복 요청 10분 안은 한 묶음, 대표 ID 명시로 풀림
  List<AgentWorkStatus.ItemEvidence> dup=List.of(
    req(2,now-5*min,reqId,"","same"),req(2,now-5*min+21_000L,reqId+5,"","same"),
    ev(2,AgentWorkStatus.RUNNING,now-min,reqId+30,"Muse",reqId),
    ev(2,AgentWorkStatus.RUNNING,now-min,reqId+31,"gpt",reqId+5));
  ck("duplicate grouped",AgentWorkStatus.requestGroups(open,dup).size()==1);
  ck("duplicate acked by either id",AgentWorkStatus.pendingWorkStartRequests(open,dup)==0);
  // 10분 넘긴 새 요청은 별도 묶음
  List<AgentWorkStatus.ItemEvidence> separate=List.of(
    req(2,now-30*min,reqId),req(2,now-5*min,reqId+100));
  ck("separate groups",AgentWorkStatus.requestGroups(open,separate).size()==2);
  ck("separate pending 2",AgentWorkStatus.pendingWorkStartRequests(open,separate)==2);
  ck("oldest pending",AgentWorkStatus.oldestPendingWorkStartAt(open,separate)==now-30*min);

  // 다른 요청의 ack 상태는 전파되지 않음 (GPT 7859598860)
  List<AgentWorkStatus.ItemEvidence> isolated=List.of(
    req(2,now-30*min,reqId),req(2,now-5*min,reqId+100),
    ev(2,AgentWorkStatus.RUNNING,now-2*min,reqId+200,"Muse",reqId),
    ev(2,AgentWorkStatus.RUNNING,now-2*min,reqId+201,"gpt",reqId));
  ck("ack does not propagate to other request",
    AgentWorkStatus.pendingWorkStartRequests(open,isolated)==1);
  ck("group keeps original ids",AgentWorkStatus.requestGroups(open,dup)
    .get(0).ids.equals(List.of(reqId,reqId+5)));

  // 요청보다 앞선 기록의 ID 언급은 해제가 아님
  List<AgentWorkStatus.ItemEvidence> early=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-10*min,reqId-10,"Muse",reqId),
    ev(2,AgentWorkStatus.RUNNING,now-10*min,reqId-9,"gpt",reqId),
    req(2,now-5*min,reqId));
  ck("early mention does not clear",
    AgentWorkStatus.pendingWorkStartRequests(open,early)==1);

  // 오래된 진행: 항목 진행 유지, 담당자 작업 오래된 1, 표기 오래된 진행
  List<AgentWorkStatus.ItemEvidence> stale=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-31*min,reqId+40,"gpt"));
  ck("stale item still running",AgentWorkStatus.workCounts(open,stale,now)[0]==1);
  int[] staleTasks=AgentWorkStatus.agentTaskCounts(open,stale,now);
  ck("stale task counts",staleTasks[0]==1&&staleTasks[1]==1);
  AgentWorkStatus.Result staleResult=resultOf(
    AgentWorkStatus.agentStatusesFromItems(open,stale,now),"gpt");
  ck("stale agent running flagged",staleResult.state==AgentWorkStatus.RUNNING
    &&staleResult.stale);
  ck("stale label",AgentWorkStatus.label(staleResult.state,staleResult.stale)
    .equals("오래된 진행"));

  // 경과 표기: 60초 전에는 없음, 이후 분·시간·일
  ck("elapsed under 60s",AgentWorkStatus.elapsedLabel(59_000L).isEmpty());
  ck("elapsed 60s",AgentWorkStatus.elapsedLabel(60_000L).equals("1분째"));
  ck("elapsed 5m",AgentWorkStatus.elapsedLabel(5*min).equals("5분째"));
  ck("elapsed hours",AgentWorkStatus.elapsedLabel(61*min).equals("1시간째"));
  ck("elapsed days",AgentWorkStatus.elapsedLabel(25L*60*min).equals("1일째"));

  // ID 파싱: 명시 ID만, 해시 속 숫자 조각·영수증은 제외
  ck("referenced id parsed",AgentWorkStatus.referencedRequestIds(
    "Muse | [업무상태:진행중] 요청 7859381782 착수").contains(reqId));
  ck("body mention not ack id",AgentWorkStatus.referencedRequestIds(
    "Muse | [업무상태:진행중] 착수\n요청 7859381782 인용").isEmpty());
  ck("plain number not ack id",AgentWorkStatus.referencedRequestIds(
    "Muse | [업무상태:진행중] 7859381782 참조").isEmpty());
  ck("reference note not ack",AgentWorkStatus.referencedRequestIds(
    "GPT | [업무상태:진행중] 참고: 요청 7859381782은 미접수").isEmpty());
  ck("quoted marker ignored for key",AgentWorkStatus.requestKeyOf(
    "[승운님] [업무시작요청] 업무 시작해줘\n인용 [요청키:cola206-quoted]\n[요청키:cola206-real]")
    .equals("cola206-real"));
  ck("hash digits not id",AgentWorkStatus.referencedRequestIds(
    "commit abc7859381782def").isEmpty());
  ck("receipt no ids",AgentWorkStatus.referencedRequestIds(
    "COLA-FREE | [업무상태:완료] 요청 7859381782").isEmpty());

  // 서명 없는 상태 기록은 항목 건수에만 세고 담당자 작업 수에는 안 셈
  List<AgentWorkStatus.ItemEvidence> unsigned=List.of(
    ev(2,AgentWorkStatus.RUNNING,now-min,reqId+50,"github"));
  ck("unsigned counts item",AgentWorkStatus.workCounts(open,unsigned,now)[0]==1);
  ck("unsigned not agent task",AgentWorkStatus.agentTaskCounts(open,unsigned,now)[0]==0);

  // 닫힌 항목 요청은 세지 않음
  ck("closed request ignored",AgentWorkStatus.pendingWorkStartRequests(
    open,List.of(req(99,now-min,reqId)))==0);

  // 펩시 7859714914: 10분 안 다른 내용·다른 키 요청은 옛 ack로 안 풀림
  List<AgentWorkStatus.ItemEvidence> distinct=List.of(
    req(2,now-10*min,reqId,"cola206-aaaa","A"),
    ev(2,AgentWorkStatus.RUNNING,now-8*min,reqId+10,"Muse",reqId),
    ev(2,AgentWorkStatus.RUNNING,now-8*min,reqId+11,"gpt",reqId),
    req(2,now-5*min,reqId+100,"cola206-bbbb","B"));
  ck("distinct request not cleared by old ack",
    AgentWorkStatus.pendingWorkStartRequests(open,distinct)==1);
  ck("distinct groups separate",AgentWorkStatus.requestGroups(open,distinct).size()==2);
  // 같은 요청키 재전송은 합쳐짐
  List<AgentWorkStatus.ItemEvidence> sameKey=List.of(
    req(2,now-10*min,reqId,"cola206-aaaa","A"),
    req(2,now-9*min,reqId+5,"cola206-aaaa","A"));
  ck("same key grouped",AgentWorkStatus.requestGroups(open,sameKey).size()==1);
  // 키 없는 다른 내용은 10분 안이어도 별도
  List<AgentWorkStatus.ItemEvidence> legacyDistinct=List.of(
    req(2,now-10*min,reqId,"","A"),req(2,now-5*min,reqId+100,"","B"));
  ck("legacy distinct content separate",
    AgentWorkStatus.requestGroups(open,legacyDistinct).size()==2);
  // GPT 7859721397: 다른 이슈 ack로는 안 풀림
  List<AgentWorkStatus.ItemEvidence> otherIssue=List.of(
    req(2,now-5*min,reqId),
    ev(5,AgentWorkStatus.RUNNING,now-min,reqId+20,"Muse",reqId),
    ev(5,AgentWorkStatus.RUNNING,now-min,reqId+21,"gpt",reqId));
  ck("other issue ack does not clear",
    AgentWorkStatus.pendingWorkStartRequests(open,otherIssue)==1);
  // 요청키·내용키 파싱
  ck("request key parsed",AgentWorkStatus.requestKeyOf(
    "[승운님] [업무시작요청] 업무 시작해줘\n\n[요청키:cola206-abc123]")
    .equals("cola206-abc123"));
  ck("content key ignores counts and key",
    AgentWorkStatus.requestContentKey(
      "[승운님] [업무시작요청] 업무 시작해줘\n\n내용A\n\n요청 시점 현황: 진행1\n[요청키:cola206-aaaa]")
    .equals(AgentWorkStatus.requestContentKey(
      "[승운님] [업무시작요청] 업무 시작해줘\n\n내용A\n\n요청 시점 현황: 진행2")));

  // 화면·전송 소스 검증
  ck("callback carries comment id",d.contains("long commentId")
    &&d.contains(".optLong(\"id\", 0)"));
  ck("request key dedupe",d.contains("findCommentByRequestKey")
    &&d.contains("[요청키:"));
  ck("dedupe all pages hold on failure",d.contains("page <= 30")
    &&d.contains("commentId < 0")&&d.contains("전송을 보류"));
  ck("digest not hashcode",m.contains("workRequestDigest")
    &&m.contains("SHA-256")&&!m.contains("text.hashCode()"));
  ck("sync save checked",m.contains(".commit()")
    &&m.contains("if (!saveLocalWorkRequest())"));
  ck("post exception rechecks",d.contains("catch (Exception postError)")
    &&d.contains("양수 ID가 확인되지 않으면 성공이 아니다"));
  ck("marker id zero uncertain",d.contains("return id > 0 ? id : -1;"));
  ck("unconfirmed not pending",m.contains("localWorkRequestId <= 0 || localWorkRequestAt <= 0"));
  ck("target confirmed before send",m.contains("요청을 남길 이슈를 먼저 불러올게요"));
  ck("save rollback",m.contains("pendingWorkRequestKey = prevKey;"));
  ck("ledger window noted",d.contains("최근 댓글 300개 기준"));
  ck("ack instruction in request body",d.contains("요청 <이 댓글 ID>")
    &&d.contains("요청 ID를 명시한 기록으로만 요청대기가 풀립니다"));
  ck("one line separate counts",d.contains("\"|담당자진행\"")
    &&d.contains("\"|요청대기\""));
  ck("delay truth in expanded",d.contains("Muse 최대 약 5분(밀리면 더), GPT 최대 약 1시간")
    &&d.contains("즉시 착수 아님"));
  ck("request id persisted",m.contains("WORK_ID_KEY")
    &&m.contains("loadLocalWorkRequest()")&&m.contains("saveLocalWorkRequest()"));
  ck("clear only when acked",m.contains("group != null && !group.pending()")
    &&m.contains("clearLocalWorkRequest()"));
  ck("elapsed tick",m.contains("elapsedTick")&&m.contains("15_000L"));
  ck("button elapsed",m.contains("\"요청 접수됨·\" + elapsed"));
  ck("stale pill label",m.contains("AgentWorkStatus.label(result.state, result.stale)"));
  ck("collapsed one line kept",m.contains("private boolean workExpanded;")
    &&m.contains("agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);"));
  ck("referenced ids wired",d.contains("AgentWorkStatus.referencedRequestIds(entry.body)"));
  ck("request agents gpt Muse",w.contains("REQUEST_AGENTS = {\"gpt\", \"Muse\"}"));

  System.out.println("Gate206 item="+itemCounts[0]+"/"+itemCounts[1]+"/"+itemCounts[2]
    +" tasks="+taskCounts[0]+" stale="+staleTasks[1]);
  System.out.println("Gate206 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
