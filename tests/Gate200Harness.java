package kr.personalagent.app;
import java.nio.file.*;
public class Gate200Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static int gray(int v){return 0xFF000000|(v<<16)|(v<<8)|v;}
 static int lum(int p){return ((((p>>16)&255)*77+((p>>8)&255)*151+(p&255)*28)>>8);}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String rr=Files.readString(Path.of(root,base+"RefRepaint.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 200",gradle.contains("versionCode = 200")&&gradle.contains("versionName = \"0.11.25\""));
  ck("texture wired in scaffold",rr.contains("highPassLuminance(initPx, w, h)")&&rr.contains("tintWithLocalTexture(clothColor, highPass200[i])"));
  int target=0xFF808488;
  ck("hp0 = target",RefRepaint.tintWithLocalTexture(target,0)==target);
  ck("hp positive brighter",lum(RefRepaint.tintWithLocalTexture(target,72))>lum(target)+20);
  ck("hp negative darker",lum(RefRepaint.tintWithLocalTexture(target,-72))<lum(target)-20);
  ck("hp clamped",RefRepaint.tintWithLocalTexture(target,10000)==RefRepaint.tintWithLocalTexture(target,72));
  // 큰 검은 영역 + 주름: 고역통과는 큰 영역 평균을 끌고 가지 않는다
  int w=112,h=112,n=w*h;
  int[] px=new int[n],mask=new int[n];
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){
    int baseV=x<w/2?25:225; // 큰 검정/흰 영역
    int fold=((x/4)%2==0)?28:-28; // 주름 질감
    px[y*w+x]=gray(Math.max(0,Math.min(255,baseV+fold)));
    mask[y*w+x]=gray(255);
  }
  int[] hp=RefRepaint.highPassLuminance(px,w,h);
  ck("hp computed",hp!=null&&hp.length==n);
  // 영역 내부(경계에서 먼 곳) 평균 hp는 0 근처: 큰 색 영역이 사라진다
  double sumL=0,sumR=0;int cL=0,cR=0;
  for(int y=20;y<h-20;y++){for(int x=8;x<w/2-16;x++){sumL+=hp[y*w+x];cL++;}for(int x=w/2+16;x<w-8;x++){sumR+=hp[y*w+x];cR++;}}
  ck("large dark area mean hp ~0",Math.abs(sumL/cL)<6);
  ck("large bright area mean hp ~0",Math.abs(sumR/cR)<6);
  // scaffold 적용 후 평탄 비율: 압축 tint 대비 크게 낮아야 한다
  int[] before=px.clone();
  int[] after=px.clone();
  long[] counts=RefRepaint.scaffold(after,mask,w,h,target,0xFFD4B09A,0.5f,0.05f,0.34f,true,true,true,true,true,false,null,false,true,false);
  ck("scaffold painted",counts[0]>n/2);
  PostDiag198.Metrics m=PostDiag198.compare(before,after,mask,w,h);
  System.out.println("flat before="+m.flatBeforePct+" after="+m.flatAfterPct+" corr="+m.lumCorr);
  ck("flat increase much smaller than 198 (+61.2)",m.flatAfterPct-m.flatBeforePct<30);
  ck("mask outside 0",m.outsideChanged==0);
  // 옷 영역 평균색은 목표 근처(검은 영역에 끌려가지 않음)
  double mean=0;int c=0;
  for(int y=h/2;y<h-10;y++)for(int x=10;x<w/2-10;x++){mean+=lum(after[y*w+x]);c++;}
  mean/=c; System.out.println("dark-side cloth mean lum="+mean+" target="+lum(target));
  ck("dark side mean near target",Math.abs(mean-lum(target))<35);
  System.out.println("Gate200 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
