package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
public class Gate192Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static boolean throwsIAE(Runnable r){try{r.run();return false;}catch(IllegalArgumentException e){return true;}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String main=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/MainActivity.java"));
  String cards=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/WorkCards.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));

  // 1. 최초 계획: 목표·성공조건·중단조건·버전·부모 없음
  Plan p1=Planner.initial(42,"내일 7시에 깨워줘","두뇌 제안·규칙 검증");
  ck("p1 id",p1.planId.equals("plan-42-v1")&&p1.version==1&&p1.parentPlanId.isEmpty());
  ck("p1 goal",p1.goal.contains("깨워줘"));
  ck("p1 success",p1.successCondition.contains("VERIFIED"));
  ck("p1 abort",p1.abortCondition.contains("16단계")&&p1.abortCondition.contains("위험"));
  ck("p1 no steps",p1.steps.isEmpty()&&p1.lastStep()==null);
  ck("p1 model unknown empty",p1.modelVersion.isEmpty());
  ck("empty goal fallback",Planner.initial(0,"","").goal.equals("사용자 요청 처리"));
  ck("local plan id",Planner.initial(0,"목표","").planId.equals("plan-local-v1"));

  // 2. 단계 편입: 새 버전, 부모 연결, 기존 계획 불변
  Plan p2=Planner.withStep(p1,"예약","내일 7시|깨워줘");
  ck("p2 version",p2.version==2&&p2.planId.equals("plan-42-v2"));
  ck("p2 parent",p2.parentPlanId.equals("plan-42-v1"));
  ck("p1 immutable",p1.steps.isEmpty()&&p1.version==1);
  Plan.Step s1=p2.lastStep();
  ck("step id tool",s1.stepId.equals("step-1")&&s1.toolId.equals("예약"));
  ck("step completion db",s1.completionCondition.contains("재조회"));
  ck("step precondition",!s1.precondition.isEmpty());
  ck("step risk timeout",s1.risk==ToolLoop187.Risk.MUTATING&&s1.timeoutMs==20_000);
  ck("step retry mutating",s1.retryPolicy.maxAttempts==1&&!s1.retryPolicy.autoRetry);
  ck("step idempotency",s1.idempotencyKey.equals("42:예약:내일 7시|깨워줘"));
  Plan p3=Planner.withStep(p2,"예약목록","");
  ck("p3 version parent",p3.version==3&&p3.parentPlanId.equals("plan-42-v2")&&p3.steps.size()==2);
  ck("readonly retry",p3.lastStep().retryPolicy.maxAttempts==2&&p3.lastStep().retryPolicy.autoRetry);
  ck("readonly completion",p3.lastStep().completionCondition.contains("반환값"));
  ck("summary",p3.summary().contains("계획 v3")&&p3.summary().contains("예약목록"));

  // 3. 완료조건 도출: 검증법별
  ck("completion screen",Planner.stepFor(p1,"클릭","버튼").completionCondition.contains("화면"));
  ck("completion read",Planner.stepFor(p1,"웹검색","q").completionCondition.contains("반환값"));
  ck("completion none mail",Planner.stepFor(p1,"메일","").completionCondition.contains("VERIFIED로 세지"));
  ck("dangerous step",Planner.stepFor(p1,"기억삭제","x").risk==ToolLoop187.Risk.DANGEROUS);
  ck("dangerous no retry policy",Planner.stepFor(p1,"기억삭제","x").retryPolicy.maxAttempts==1
      &&!Planner.stepFor(p1,"기억삭제","x").retryPolicy.autoRetry);
  ck("dangerous precondition",Planner.stepFor(p1,"기억삭제","x").precondition.contains("자동 재시도 금지"));

  // 4. 계획 검증 차단
  ck("unknown tool blocked",throwsIAE(()->Planner.withStep(p1,"없는도구","x")));
  ck("empty completion blocked",throwsIAE(()->new Plan.Step("step-1","예약","x","사전","",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),1000,"k",List.of())));
  ck("dangerous retry blocked",throwsIAE(()->new Plan.Step("step-1","기억삭제","x","사전","완료",
      ToolLoop187.Risk.DANGEROUS,new Plan.RetryPolicy(2,true,0),1000,"k",List.of())));
  ck("bad timeout blocked",throwsIAE(()->new Plan.Step("step-1","예약","x","사전","완료",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),0,"k",List.of())));
  ck("empty idempotency blocked",throwsIAE(()->new Plan.Step("step-1","예약","x","사전","완료",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),1000,"",List.of())));
  Plan.Step dup1=Planner.stepFor(p1,"예약","x");
  ck("dup stepId blocked",throwsIAE(()->new Plan(42,2,"plan-42-v1","목표","성공","중단",
      List.of(dup1,dup1),"","", "")));
  ck("future dep blocked",throwsIAE(()->new Plan(42,2,"plan-42-v1","목표","성공","중단",
      List.of(new Plan.Step("step-1","예약","x","사전","완료",ToolLoop187.Risk.MUTATING,
          new Plan.RetryPolicy(1,false,0),1000,"k",List.of("step-9"))),"","", "")));
  ck("v1 parent blocked",throwsIAE(()->new Plan(42,1,"plan-42-v0","목표","성공","중단",
      List.of(),"","", "")));
  ck("v2 no parent blocked",throwsIAE(()->new Plan(42,2,"","목표","성공","중단",
      List.of(),"","", "")));
  ck("empty success blocked",throwsIAE(()->new Plan(42,1,"","목표","","중단",
      List.of(),"","", "")));
  ck("steps unmodifiable",throwsIAE(()->{try{p2.steps.add(s1);}catch(UnsupportedOperationException e){
      throw new IllegalArgumentException(e);}}));

  // 5. 재계획: 이력 보존, 새 버전, 사유 기록
  Plan pr=Planner.replan(p2,"예약 FAILED/OTHER");
  ck("replan version parent",pr.version==3&&pr.parentPlanId.equals("plan-42-v2"));
  ck("replan keeps steps",pr.steps.size()==1&&pr.lastStep().stepId.equals("step-1"));
  ck("replan reason",pr.replanReason.contains("FAILED"));
  ck("replan original intact",p2.version==2&&p2.replanReason.isEmpty());
  Plan p4=Planner.withStep(pr,"예약목록","");
  ck("after replan step",p4.version==4&&p4.steps.size()==2&&p4.lastStep().stepId.equals("step-2"));

  // 6. Orchestrator: 실행·중복·검증 완료 재실행 차단
  Orchestrator orch=new Orchestrator(p1);
  orch.adopt(p2);
  ck("orch current",orch.currentPlan()==p2);
  ck("orch begin execute",orch.begin(s1,0)==Orchestrator.Decision.EXECUTE);
  ck("orch begin duplicate",orch.begin(s1,1)==Orchestrator.Decision.BLOCKED_DUPLICATE);
  var ok=Verifier.verify(ExperienceIds.forStep(p2,s1,0,"작은 두뇌"),"예약","내일 7시|깨워줘",
      "'깨워줘' 예약했어요.","");
  ck("verdict verified",ok.verified());
  ck("ids from plan",ok.ids.planId.equals("plan-42-v2")&&ok.ids.planVersion==2
      &&ok.ids.stepId.equals("step-1")&&ok.ids.taskId==42);
  ck("orch complete continue",orch.complete(s1,ok)==Orchestrator.Decision.CONTINUE);
  ck("orch verified count",orch.verifiedStepCount()==1);
  ck("orch skip verified mutating",orch.begin(s1,0)==Orchestrator.Decision.SKIP_ALREADY_VERIFIED);
  ck("orch finish done",orch.finish()==Orchestrator.Decision.DONE);

  // 읽기 전용은 검증 후에도 허용 횟수 안에서 다시 볼 수 있다
  Orchestrator orch2=new Orchestrator(p1);
  Plan prd=Planner.withStep(p1,"웹검색","q");
  orch2.adopt(prd);
  var rd=Verifier.verify(null,"웹검색","q","검색 결과 2건","");
  orch2.complete(prd.lastStep(),rd);
  ck("readonly recheck allowed",orch2.begin(prd.lastStep(),1)==Orchestrator.Decision.EXECUTE);
  ck("readonly third blocked",orch2.begin(prd.lastStep(),2)==Orchestrator.Decision.BLOCKED_DUPLICATE);

  // 7. Orchestrator: 실패→재계획, 재시도 가능 읽기 실패, 승인 필요, 미검증
  Orchestrator orch3=new Orchestrator(p1);
  Plan pf=Planner.withStep(p1,"예약","x");
  orch3.adopt(pf);
  var failed=Verifier.verify(null,"예약","x","예약 저장에 실패했어요.","");
  ck("mutating fail replan",orch3.complete(pf.lastStep(),failed)==Orchestrator.Decision.REPLAN);
  ck("replans counted",orch3.replans()==1);
  ck("finish after fail replan",orch3.finish()==Orchestrator.Decision.REPLAN);
  Orchestrator orch4=new Orchestrator(p1);
  Plan prf=Planner.withStep(p1,"웹검색","q");
  orch4.adopt(prf);
  var rfail=Verifier.verify(null,"웹검색","q","검색 결과를 가져오지 못했어요.","");
  ck("readonly fail retry continue",orch4.complete(prf.lastStep(),rfail)==Orchestrator.Decision.CONTINUE);
  ck("readonly fail no replan count",orch4.replans()==0);
  Orchestrator orch5=new Orchestrator(p1);
  Plan pa=Planner.withStep(p1,"클릭","결제");
  orch5.adopt(pa);
  var approval=Verifier.verify(null,"클릭","결제","승인 요청을 보냈어요.","[행동 후 화면]\nx");
  ck("approval needs user",orch5.complete(pa.lastStep(),approval)==Orchestrator.Decision.NEEDS_USER);
  ck("finish unverified needs user",orch5.finish()==Orchestrator.Decision.NEEDS_USER);
  Orchestrator orch6=new Orchestrator(p1);
  ck("finish no steps done",orch6.finish()==Orchestrator.Decision.DONE);
  // 재계획 상한 초과 시 중단
  Orchestrator orch7=new Orchestrator(p1);
  Plan pb=Planner.withStep(p1,"예약","x");
  orch7.adopt(pb);
  Orchestrator.Decision last=null;
  for(int i=0;i<5;i++) last=orch7.complete(pb.lastStep(),failed);
  ck("replan cap abort",last==Orchestrator.Decision.ABORT&&orch7.replans()>Orchestrator.MAX_REPLANS);

  // 8. 기존 보호 약화 없음(191 회귀 핵심)
  ck("block mutating repeat",ToolLoop187.shouldBlock("기억","x",1));
  ck("danger no retry",!Verifier.verify(null,"기억삭제","x","실패","").retryable);
  ck("evidence required",Verifier.verify(null,"건의","x","건의 기록했어요.","").status
      ==ToolLoop187.Status.UNVERIFIED);
  ck("registry 36",ToolRegistry.size()==36);

  // 9. 배선: MainActivity·WorkCards
  ck("main planner initial",main.contains("Planner.initial(workId, userText"));
  ck("main with step",main.contains("Planner.withStep(plan192, tool[0], tool[1])"));
  ck("main orchestrator begin",main.contains("orchestrator192.begin(step192, priorSame)"));
  ck("main orchestrator complete",main.contains("orchestrator192.complete(step192, finalVerdict)"));
  ck("main replan",main.contains("Planner.replan(plan192,"));
  ck("main ids for step",main.contains("ExperienceIds.forStep("));
  ck("main record plan",main.contains("WorkCards.recordPlan(db, workId, plan192)"));
  ck("main prompt plan conditions",main.contains("성공조건:")&&main.contains("중단조건:"));
  ck("main loop cap kept",main.contains("step < 16"));
  ck("cards record plan",cards.contains("public static void recordPlan"));
  ck("cards plans additive",cards.contains("\"plans\"")&&cards.contains("\"parentPlanId\"")
      &&cards.contains("\"completionCondition\"")&&cards.contains("\"replanReason\""));
  ck("cards plan history preserved",cards.contains("같은 버전 재기록은 덮어쓰지 않고"));
  ck("cards attempts kept",cards.contains("\"attempts\"")&&cards.contains("\"verifiedCount\""));
  ck("version192",gradle.contains("versionCode = 192")&&gradle.contains("0.11.17"));


  // 10. GPT 배포 차단 재현: ABORT/NEEDS_USER 종료 상태, finish, 전체 이력, 키 일치
  String orchSrc=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/Orchestrator.java"));
  String idsSrc=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/ExperienceIds.java"));
  // ABORT 후에는 어떤 단계도 실행 판정을 받지 못한다
  Orchestrator orchA=new Orchestrator(p1);
  Plan pA=Planner.withStep(p1,"예약","x"); orchA.adopt(pA);
  Orchestrator.Decision dA=null;
  for(int i=0;i<5;i++) dA=orchA.complete(pA.lastStep(),failed);
  ck("abort terminal decision",dA==Orchestrator.Decision.ABORT);
  ck("abort blocks begin",orchA.begin(pA.lastStep(),0)==Orchestrator.Decision.ABORT);
  ck("abort finish",orchA.finish()==Orchestrator.Decision.ABORT);
  int execBefore=orchA.executedSteps();
  orchA.complete(pA.lastStep(),ok);
  ck("abort no more execution counted",orchA.executedSteps()==execBefore);
  // NEEDS_USER 후 후속 실행 차단
  Orchestrator orchN=new Orchestrator(p1);
  Plan pN=Planner.withStep(p1,"클릭","결제"); orchN.adopt(pN);
  ck("needs user terminal",orchN.complete(pN.lastStep(),approval)==Orchestrator.Decision.NEEDS_USER);
  ck("needs user blocks begin",orchN.begin(pN.lastStep(),0)==Orchestrator.Decision.NEEDS_USER);
  ck("needs user finish",orchN.finish()==Orchestrator.Decision.NEEDS_USER);
  // 미실행 단계가 남으면 완료 아님
  Orchestrator orchU=new Orchestrator(p1);
  Plan pU=Planner.withStep(p1,"예약","y"); orchU.adopt(pU);
  ck("unexecuted not done",orchU.finish()==Orchestrator.Decision.NEEDS_USER);
  // 같은 키가 나중에 VERIFIED면 이전 실패 해소, 다른 키 실패는 남는다
  Orchestrator orchR=new Orchestrator(p1);
  Plan pR1=Planner.withStep(p1,"웹검색","q");
  Plan pR2=Planner.withStep(pR1,"웹검색","q");
  orchR.adopt(pR2);
  orchR.complete(pR2.steps.get(0),rfail);
  orchR.complete(pR2.steps.get(1),rd);
  ck("same key verified resolves fail",orchR.finish()==Orchestrator.Decision.DONE);
  // 작업 전체 이력: A-B-A 반복은 priorSame=0으로 와도 내부 이력으로 차단
  Orchestrator orchH=new Orchestrator(p1);
  Plan pH1=Planner.withStep(p1,"기억","메모");
  Plan pH2=Planner.withStep(pH1,"웹검색","q");
  Plan pH3=Planner.withStep(pH2,"기억","메모");
  orchH.adopt(pH3);
  var memFail=Verifier.verify(null,"기억","메모","기억 저장에 실패했어요.","");
  orchH.complete(pH3.steps.get(0),memFail);
  orchH.complete(pH3.steps.get(1),rd);
  ck("aba history blocked",orchH.begin(pH3.steps.get(2),0)==Orchestrator.Decision.BLOCKED_DUPLICATE);
  ck("attempts tracked",orchH.attemptsOf(pH3.steps.get(0).idempotencyKey)==1);
  // ExperienceIds 키 = Plan.Step 키, 시도·버전이 바뀌어도 동일
  ExperienceIds idsA=ExperienceIds.forStep(p2,s1,0,"작은 두뇌");
  ExperienceIds idsB=ExperienceIds.forStep(pr,s1,3,"작은 두뇌");
  ck("ids key equals step key",idsA.idempotencyKey("예약:내일 7시|깨워줘").equals(s1.idempotencyKey));
  ck("ids key stable across attempts",idsA.idempotencyKey("x").equals(idsB.idempotencyKey("x")));
  ck("ids key field",idsA.idempotencyKey.equals(s1.idempotencyKey));
  // 배선: MainActivity 즉시 중단·finish 반영·전체 이력
  ck("main abort break",main.contains("begin192 == Orchestrator.Decision.ABORT")
      &&main.contains("decision192 == Orchestrator.Decision.ABORT"));
  ck("main needs user break",main.contains("decision192 == Orchestrator.Decision.NEEDS_USER")
      &&main.contains("후속 실행을 중단했어요"));
  ck("main finish reflected",main.contains("orchestrator192.finish()")
      &&main.contains("finishModelTask(workId, reply,")
      &&main.contains("Orchestrator.Decision planDecision"));
  ck("main whole history",main.contains("signatureAttempts192"));
  ck("main skip verified",main.contains("markSkippedVerified(step192)"));
  ck("orch terminal state",orchSrc.contains("private Decision terminal"));
  ck("ids key scheme",idsSrc.contains("step.idempotencyKey"));
  // WorkCards plans 보호·누락 필드
  ck("cards empty guard",cards.contains("card.length() == 0"));
  ck("cards plan fields full",cards.contains("\"modelVersion\"")&&cards.contains("\"dependsOn\"")
      &&cards.contains("\"backoffMs\""));
  ck("cards no partial overwrite",cards.contains("부분 기록으로 기존 카드를 덮지 않는다"));

  // 11. GPT 재검토 추가 실패 재현: 순서·최대단계·예약우회·위험도·상한·카드보호
  // 과거 VERIFIED 뒤 같은 키 실패는 해소되지 않는다.
  Orchestrator orchVF=new Orchestrator(p1);
  Plan pVF1=Planner.withStep(p1,"웹검색","q");
  Plan pVF2=Planner.withStep(pVF1,"웹검색","q");
  orchVF.adopt(pVF2);
  orchVF.complete(pVF2.steps.get(0),rd);
  orchVF.complete(pVF2.steps.get(1),rfail);
  ck("verified then fail not done",orchVF.finish()==Orchestrator.Decision.REPLAN);
  // 과거 VERIFIED 뒤 같은 키 미실행도 완료가 아니다.
  Orchestrator orchVU=new Orchestrator(p1);
  orchVU.adopt(pVF2);
  orchVU.complete(pVF2.steps.get(0),rd);
  ck("verified then unexecuted not done",orchVU.finish()==Orchestrator.Decision.NEEDS_USER);
  // 실패 뒤 검증 성공만 해소한다(기존 케이스와 반대 순서 대조).
  ck("fail then verified resolves",orchR.finish()==Orchestrator.Decision.DONE);
  // 최대 단계·목표 미확인: 전부 검증돼도 DONE 아님, 이후 실행 차단.
  Orchestrator orchGoal=new Orchestrator(p1);
  Plan pGoal=Planner.withStep(p1,"예약","z"); orchGoal.adopt(pGoal);
  orchGoal.complete(pGoal.lastStep(),ok);
  ck("goal confirmed done before cap",orchGoal.finish()==Orchestrator.Decision.DONE);
  ck("goal unconfirmed decision",orchGoal.markGoalUnconfirmed()==Orchestrator.Decision.NEEDS_USER);
  ck("goal unconfirmed finish",orchGoal.finish()==Orchestrator.Decision.NEEDS_USER);
  ck("goal unconfirmed blocks begin",orchGoal.begin(pGoal.lastStep(),0)==Orchestrator.Decision.NEEDS_USER);
  // Plan.Step 위험도 하한: 기본 위험도와 인자 위험 단어 모두.
  ck("step risk below registry blocked",throwsIAE(()->new Plan.Step("step-1","예약","x","사전","완료",
      ToolLoop187.Risk.READ_ONLY,new Plan.RetryPolicy(2,true,0),1000,"k",List.of())));
  ck("step arg risk below registry blocked",throwsIAE(()->new Plan.Step("step-1","클릭","결제","사전","완료",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),1000,"k",List.of())));
  ck("step higher risk allowed",new Plan.Step("step-1","웹검색","q","사전","완료",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),1000,"k",List.of()).risk
      ==ToolLoop187.Risk.MUTATING);
  // 의존 미검증 REPLAN도 재계획 상한에 포함된다.
  Plan.Step depStep=new Plan.Step("step-2","예약","x","사전","완료",
      ToolLoop187.Risk.MUTATING,new Plan.RetryPolicy(1,false,0),1000,"dep-key",List.of("step-1"));
  Plan pDep=new Plan(42,2,"plan-42-v1","목표","성공","중단",
      List.of(Planner.stepFor(p1,"웹검색","q"),depStep),"","", "");
  Orchestrator orchDep=new Orchestrator(pDep);
  Orchestrator.Decision depDecision=null;
  for(int i=0;i<5;i++) depDecision=orchDep.begin(depStep,0);
  ck("dependency replan counted",orchDep.replans()>Orchestrator.MAX_REPLANS);
  ck("dependency replan cap abort",depDecision==Orchestrator.Decision.ABORT);
  ck("dependency abort terminal",orchDep.begin(depStep,0)==Orchestrator.Decision.ABORT);
  // MainActivity 배선: 최대단계, 판정 맞춤 답변, 예약 보정 우회 차단.
  ck("main goal unconfirmed wired",main.contains("markGoalUnconfirmed()")
      &&main.contains("최대 실행 단계에 도달해 목표 달성을 확인하지 못했어요"));
  ck("main truthful final reply",main.contains("작업을 완료로 확인하지 못했어요")
      &&main.contains("finish192 == Orchestrator.Decision.DONE"));
  ck("main no warning append",!main.contains("일부 단계의 실제 결과가 검증되지 않아 완료로 처리하지 않았어요. 확인이 필요해요.)"));
  ck("main alarm correction guarded",main.contains("cancelled192")
      &&main.contains("terminal192 == Orchestrator.Decision.ABORT")
      &&main.contains("terminal192 == Orchestrator.Decision.NEEDS_USER"));
  ck("main alarm correction orchestrated",main.contains("alarmBegin192")
      &&main.contains("orchestrator192.complete(alarmStep192, alarmVerdict192)")
      &&main.contains("WorkCards.recordToolResult(db, workId, alarmVerdict192)"));
  // WorkCards 모든 갱신 경로 보호: 단일 mutate, 잠금, 조회 실패 시 무저장.
  ck("cards lock",cards.contains("private static final Object CARD_LOCK"));
  ck("cards mutate single path",cards.contains("private static boolean mutate")
      &&cards.contains("synchronized (CARD_LOCK)"));
  ck("cards existing only",cards.contains("readExisting(db, id)")
      &&cards.contains("if (card == null) return false"));
  ck("cards all mutators protected",cards.contains("mutate(db, id, card ->")
      &&!cards.contains("JSONObject card = read(db, id);\n        try"));
  ck("cards update writes only mutate recover",cards.split("db.updateMessage").length-1==2);

  // 12. GPT 재검토: 사용자 취소(양수·음수 ID) 후 새 도구 실행 금지
  ck("cancel helper both signs",main.contains("workId != 0 && cancelledWorkIds.contains(workId)"));
  ck("cancel no positive-only gate",!main.contains("workId > 0 && cancelledWorkIds.contains(workId)"));
  ck("cancel alarm correction negative",main.contains("boolean cancelled192 = isWorkCancelled(workId);"));
  ck("cancel alarm recheck before execute",main.contains("alarmBegin192 == Orchestrator.Decision.EXECUTE\n                            && isWorkCancelled(workId)"));
  ck("cancel loop guards",main.split(java.util.regex.Pattern.quote("if (isWorkCancelled(workId)) { finalReply")).length-1>=5);
  ck("cancel after model response",main.indexOf("String reply = generateRouted")<main.indexOf("if (isWorkCancelled(workId)) { finalReply",main.indexOf("String reply = generateRouted"))
      &&main.indexOf("if (isWorkCancelled(workId)) { finalReply",main.indexOf("String reply = generateRouted"))<main.indexOf("executeTool(tool[0], tool[1])",main.indexOf("String reply = generateRouted")));
  ck("cancel nano async guards",main.split(java.util.regex.Pattern.quote("if (isWorkCancelled(workId)) return;")).length-1>=4);
  ck("cancel nano execute guarded",main.contains("agentExecutor.execute(() -> {\n                        if (isWorkCancelled(workId)) return;"));
  ck("interrupt restored loop",main.contains("catch (InterruptedException e) {\n                Thread.currentThread().interrupt();"));
  ck("interrupt observation not ignored",!main.contains("Thread.sleep(1200); } catch (InterruptedException ignored)"));
  // 취소 집합 의미: 양수 카드·음수 대화 모두, 0은 대상 아님
  java.util.Set<Long> cancelledSim=new java.util.HashSet<>(java.util.List.of(42L,-7L));
  ck("cancel positive id",42L!=0&&cancelledSim.contains(42L));
  ck("cancel negative id",-7L!=0&&cancelledSim.contains(-7L));
  ck("cancel zero not work",!(0L!=0&&cancelledSim.contains(0L)));

  System.out.println("Gate192 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
