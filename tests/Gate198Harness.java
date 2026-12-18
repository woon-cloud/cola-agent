package kr.personalagent.app;
import java.nio.file.*;
public class Gate198Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static int gray(int v){return 0xFF000000|(v<<16)|(v<<8)|v;}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String engine=Files.readString(Path.of(root,base+"ImageEngine.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 198",gradle.contains("versionCode = 198")&&gradle.contains("versionName = \"0.11.23\""));
  // 배선: 단계별 계측 + 패스별 계측 + 기록 복사 경로(diagnosticContext)
  ck("post stages wired",engine.contains("applyPost198(composited, src,")
      &&engine.contains("applyPost198(composited2, src,"));
  ck("stage names",engine.contains("\"upperGuard176\"")
      &&engine.contains("\"colorGuard177\"")
      &&engine.contains("\"finish173\"")
      &&engine.contains("\"scaffoldFill\""));
  ck("pass counters",engine.contains("pass1Calls198++")
      &&engine.contains("pass2Calls198++")
      &&engine.contains("passDiag198()"));
  ck("diag appended",engine.contains("lastPostDiag198 + passDiag198()"));

  int w=20,h=20,n=w*h;
  int[] mask=new int[n];
  for(int y=0;y<h;y++)for(int x=0;x<w;x++)
    mask[y*w+x]=gray(x>=5&&x<15&&y>=5&&y<15?255:(x==4?16:0));
  // 1) 동일성: 후처리 비활성화 시 변경 0·마스크밖 0
  int[] before=new int[n];
  for(int i=0;i<n;i++)before[i]=gray(50+(i%37));
  PostDiag198.Metrics id=PostDiag198.compare(before,before.clone(),mask,w,h);
  ck("identity changed 0",id.changed==0&&id.outsideChanged==0);
  ck("identity corr 1",Math.abs(id.lumCorr-1.0)<1e-9);
  // 2) 마스크 안만 변경: 마스크밖 0, 페더 0
  int[] after=before.clone();
  for(int y=5;y<15;y++)for(int x=5;x<15;x++)after[y*w+x]=gray(200);
  PostDiag198.Metrics in=PostDiag198.compare(before,after,mask,w,h);
  ck("inside only",in.changed==100&&in.outsideChanged==0&&in.featherChanged==0);
  ck("flat increase detected",in.flatAfterPct>in.flatBeforePct+1.0);
  ck("flat warning format",PostDiag198.format("colorGuard177",in,3).contains("평탄증가"));
  // 3) 마스크 밖 변경과 페더 구간 분리
  int[] leak=before.clone(); leak[0]=gray(255); leak[5*w+4]=gray(255);
  PostDiag198.Metrics lk=PostDiag198.compare(before,leak,mask,w,h);
  ck("outside counted",lk.outsideChanged==1);
  ck("feather counted",lk.featherChanged==1);
  // 4) 국소 명암 보존: 균일 휘도 이동은 상관 1
  int[] shifted=before.clone();
  for(int y=5;y<15;y++)for(int x=5;x<15;x++)
    shifted[y*w+x]=gray(Math.min(255,PostDiag198.lum(before[y*w+x])+30));
  PostDiag198.Metrics sh=PostDiag198.compare(before,shifted,mask,w,h);
  ck("lum shift corr ~1",sh.lumCorr>0.999);
  ck("lum shift diff ~30",Math.abs(sh.meanAbsLumDiff-30)<0.01);
  // 5) 경계 점프: 경계 안쪽을 배경과 같게 만들면 점프 감소
  int[] smooth=before.clone();
  for(int y=5;y<15;y++)for(int x=5;x<15;x++)smooth[y*w+x]=gray(50);
  PostDiag198.Metrics sm=PostDiag198.compare(after,smooth,mask,w,h);
  ck("edge jump measured",sm.edgeJumpBefore>0&&sm.edgeJumpAfter<sm.edgeJumpBefore);
  // 6) 잘못된 입력은 null(측정불가로 표기, 크래시 없음)
  ck("null safe",PostDiag198.compare(null,after,mask,w,h)==null
      &&PostDiag198.format("finish173",null,1).contains("측정불가"));
  System.out.println("Gate198 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
