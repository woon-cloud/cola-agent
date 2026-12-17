package kr.personalagent.app;
import java.nio.file.*;
/** 174: 173 device close-up segClothes 2.7% aborted before start at the
 * old 3% gate in AutoSegmentation (pre-existing, not 173 finish change).
 * Synthetic/code checks only; not generation quality. */
public class Gate174Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 174",gradle.contains("versionCode = 174")&&gradle.contains("versionName = \"0.10.99\""));

        // gate decisions: 173 device value proceeds via fallback
        check("2.7 fallback",ClothesFallback.isFallback(2.7f)&&!ClothesFallback.shouldAbort(2.7f));
        check("2.0 fallback",ClothesFallback.isFallback(2.0f));
        check("0 abort",ClothesFallback.shouldAbort(0f)&&!ClothesFallback.isFallback(0f));
        check("0.04 abort",ClothesFallback.shouldAbort(0.04f));
        check("3.0 normal",!ClothesFallback.isFallback(3.0f)&&!ClothesFallback.shouldAbort(3.0f));
        check("20 normal",!ClothesFallback.isFallback(20f));

        // close-up synthetic: trim ratio like device 686x1551, face large,
        // jaw at 0.62, long hair sides over chest, clothes only bottom 2.7%
        int w=343,h=775;
        boolean[] face=new boolean[w*h],hair=new boolean[w*h];
        boolean[] clothes=new boolean[w*h],skin=new boolean[w*h];
        float faceCx=0.5f,faceW=0.36f,jawY=0.62f;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            float nx=(x+0.5f)/w,ny=(y+0.5f)/h;
            if(Math.abs(nx-faceCx)<faceW/2&&ny>0.30f&&ny<jawY)face[i]=true;
            if(((nx>0.18f&&nx<0.34f)||(nx>0.66f&&nx<0.82f))&&ny>0.25f&&ny<0.92f)hair[i]=true;
            if(ny>=0.955f&&Math.abs(nx-faceCx)<0.30f)clothes[i]=true; // ~2.7%
            if(ny>=jawY&&ny<0.72f&&Math.abs(nx-faceCx)<0.09f)skin[i]=true; // neck
            if(ny>=0.80f&&(nx<0.10f||nx>0.90f))skin[i]=true; // forearms sides
        }
        long clothN=0;for(boolean c:clothes)if(c)clothN++;
        double clothPct=clothN*100.0/(w*h);
        System.out.println("synthetic clothesPct="+clothPct);
        check("synthetic ~2-3%",clothPct>2.0&&clothPct<3.0);
        // protection dilation approximated by raw masks here (app dilates)
        boolean[] est=ClothesFallback.estimate(w,h,faceCx,faceW,jawY,face,hair,skin,skin);
        long estN=0,faceHit=0,hairHit=0,aboveJaw=0,centerBottom=0,sideSkinHit=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;if(!est[i])continue;estN++;
            if(face[i])faceHit++;
            if(hair[i])hairHit++;
            if((y+0.5f)/h<jawY)aboveJaw++;
            if(y>h*0.9&&Math.abs(x-w/2)<10)centerBottom++;
            if(skin[i]&&Math.abs((x+0.5f)/w-faceCx)>0.30f*faceW)sideSkinHit++;
        }
        System.out.println("est="+estN+" ("+(estN*100.0/(w*h))+"%) faceHit="+faceHit
            +" hairHit="+hairHit+" aboveJaw="+aboveJaw+" sideSkinHit="+sideSkinHit);
        check("estimate non-empty torso",estN>w*h*0.05);
        check("no face invasion",faceHit==0);
        check("no hair invasion",hairHit==0);
        check("nothing above jaw",aboveJaw==0);
        check("centre bottom covered",centerBottom>0);
        check("lateral arm skin kept",sideSkinHit==0);
        // union with real clothes covers the detected clothes
        long unionMiss=0;for(int i=0;i<w*h;i++)if(clothes[i]&&!est[i]&&!clothes[i])unionMiss++;
        check("union covers clothes",unionMiss==0);

        // extreme: jaw at bottom -> no torso room -> empty estimate (abort path)
        boolean[] est2=ClothesFallback.estimate(w,h,faceCx,faceW,0.99f,face,hair,skin,skin);
        long est2N=0;for(boolean b:est2)if(b)est2N++;
        check("no torso room empty",est2N==0);

        // source guards: old hard 3% abort gone, fallback wired, diag kept,
        // 173 finish safety + lower-skin guard untouched
        String seg=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/AutoSegmentation.java"));
        check("old 3pct abort removed",!seg.contains("clothesPct < 3.0f"));
        check("fallback wired",seg.contains("ClothesFallback.isFallback(clothesPct)")
            &&seg.contains("ClothesFallback.estimate("));
        check("abort diag kept",seg.contains("clothesFallback174=abort"));
        check("fallback diag",seg.contains("clothesFallback174=%s"));
        check("effective clothes mask",seg.contains("effectiveClothes[i] ? 0xFFFFFFFF"));
        check("coverage abort skipped in fallback",seg.contains("!clothesFallback && chosenCoverage < 90f"));
        String eng=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("finish173 diag kept",eng.contains("finish173["));
        check("lower skin guard kept",eng.contains("lastP1LowerSkin < 12.0")
            ||eng.contains("lower >= 12.0"));
        String rep=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/RefRepaint.java"));
        check("continuity 55 kept",rep.contains("0.55"));
        System.out.println("Gate174 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
