package kr.personalagent.app;
import java.nio.file.*;
public class Gate187Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String main=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/MainActivity.java"));
  String cards=Files.readString(Path.of(root,"app/src/main/java/kr/personalagent/app/WorkCards.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  // 신규: 구조화 판정
  ck("read verified",ToolLoop187.evaluate("웹검색","x","결과",false).verified());
  ck("read fail retryable",ToolLoop187.evaluate("웹검색","x","검색 실패",false).retryable);
  ck("unknown not retry",!ToolLoop187.evaluate("없는도구","x","모르는 도구예요",false).retryable);
  ck("reservation verified",ToolLoop187.evaluate("예약","30분|물","예약했어요",false).verified());
  ck("click unverified no obs",ToolLoop187.evaluate("클릭","버튼","눌렀어요",false).status==ToolLoop187.Status.UNVERIFIED);
  ck("click verified obs",ToolLoop187.evaluate("클릭","버튼","눌렀어요",true).verified());
  ck("approval unverified",ToolLoop187.evaluate("클릭","결제","승인 요청을 보냈어요",true).status==ToolLoop187.Status.UNVERIFIED);
  ck("danger delete",ToolLoop187.riskOf("기억삭제","x")==ToolLoop187.Risk.DANGEROUS);
  ck("danger keyword",ToolLoop187.riskOf("클릭","결제하기")==ToolLoop187.Risk.DANGEROUS);
  ck("danger no retry",!ToolLoop187.evaluate("기억삭제","x","실패",false).retryable);
  ck("danger block repeat",ToolLoop187.shouldBlock("기억삭제","x",1));
  ck("mutating block repeat",ToolLoop187.shouldBlock("기억","x",1));
  ck("readonly retry once",!ToolLoop187.shouldBlock("웹검색","x",1)&&ToolLoop187.shouldBlock("웹검색","x",2));
  ck("blocked status",ToolLoop187.blocked("예약취소","1").status==ToolLoop187.Status.BLOCKED);
  ck("failure permission",ToolLoop187.failureOf("앱 제어가 꺼져 있어요")==ToolLoop187.Failure.PERMISSION);
  ck("failure timeout",ToolLoop187.failureOf("시간 초과")==ToolLoop187.Failure.TIMEOUT);
  // 신규: 배선
  ck("attempt before",main.contains("markToolAttempt(db, workId, tool[0])"));
  ck("no executed in loop",!main.contains("markToolExecuted(db, workId, tool[0])"));
  ck("record after",main.contains("recordToolResult(db, workId"));
  ck("attempts json",cards.contains("\"attempts\"")&&cards.contains("\"verifiedCount\""));
  ck("actual verified only",cards.contains("if (r.verified())"));
  ck("legacy compat",cards.contains("187 이전 카드 호환"));
  ck("unverified status",main.contains("\"확인 필요\"")&&cards.contains("\"확인 필요\""));
  ck("version187",gradle.contains("versionCode = 187")&&gradle.contains("0.11.12"));
  System.out.println("Gate187 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
