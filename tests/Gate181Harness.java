package kr.personalagent.app;
import java.nio.file.*;
/** 181: 180 device fallback composition (crossed arms, close-up,
 * clothesFallback=on) collapsed: upperGuard flat gray patches,
 * chest overexposed vOpen2.57, cup turned white blob.
 * Synthetic/code checks only, not generation quality. */
public class Gate181Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}

    // fallback scene: dark lace shoulders/sleeves, gray center,
    // brown cup right-center, skin forearm bottom, green bg sides
    static int[][] scene(){
        int W=512,H=900;
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H],hair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<720){
                mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;
                int v=140+((x*7+y*3)%17)-8;
                px[i]=rgb(v,v+1,v+2);
                // dark lace shoulders + sleeves
                if(y<520&&(x<190||x>330)) px[i]=rgb(28+((x+y)%23),26,32);
                if(y>=520&&y<620&&(x<150||x>390)) px[i]=rgb(34,30,38);
            }
            // cup: brown saturated block right of center
            if(x>=330&&x<410&&y>=520&&y<650){px[i]=rgb(96,52,30);mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;}
            // crossed forearm skin bottom
            if(y>=650&&y<720&&x>90&&x<430){px[i]=rgb(228,184,158);mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;}
            // hair left
            if(x>100&&x<145&&y>300&&y<640){px[i]=rgb(18,18,22);hair[i]=0xFFFFFFFF;}
        }
        return new int[][]{px,mask,clothes,hair};
    }
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path src=Paths.get(base,"app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 181",gradle.contains("versionCode = 181")&&gradle.contains("versionName = \"0.11.6\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;
        int cloth=rgb(128,132,136),skin=rgb(222,184,158);

        // upperGuard fallback vs normal
        int[][] n=scene(); int[] nBefore=n[0].clone();
        long[] nc=RefRepaint.repaintUpperDark(n[0],n[1],n[2],n[3],W,H,cx,jaw,fw,cloth,skin,true,false);
        int[][] f=scene(); int[] fBefore=f[0].clone();
        long[] fc=RefRepaint.repaintUpperDark(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw,cloth,skin,true,true);
        System.out.println("upper normal gray="+nc[0]+" skin="+nc[1]+" dark%="+(nc[2]/10.0)
            +" | fallback gray="+fc[0]+" skin="+fc[1]);
        check("upper fired both",nc[0]>1000&&fc[0]>1000);
        check("fallback no sleeve skin paint",fc[1]==0);
        // mean luminance lift in dark shoulder zone smaller in fallback
        double nLift=0,fLift=0; int cnt=0;
        for(int y=340;y<500;y++)for(int x=70;x<180;x++){int i=y*W+x;
            if(n[3][i]!=0)continue; cnt++;
            nLift+=lum(n[0][i])-lum(nBefore[i]);
            fLift+=lum(f[0][i])-lum(fBefore[i]);}
        nLift/=cnt; fLift/=cnt;
        System.out.println("shoulder lift normal="+nLift+" fallback="+fLift);
        check("fallback gentler lift",fLift>5&&fLift<nLift*0.75);
        // shading preserved: fallback shoulder lum spread > normal spread
        int nMin=999,nMax=0,fMin=999,fMax=0;
        for(int y=340;y<500;y++)for(int x=150;x<185;x++){int i=y*W+x;
            nMin=Math.min(nMin,lum(n[0][i]));nMax=Math.max(nMax,lum(n[0][i]));
            fMin=Math.min(fMin,lum(f[0][i]));fMax=Math.max(fMax,lum(f[0][i]));}
        System.out.println("spread normal="+(nMax-nMin)+" fallback="+(fMax-fMin));
        check("fallback shading spread kept",(fMax-fMin)>=(nMax-nMin));
        // boundary jump at mask left edge smaller in fallback
        // mask-edge jump vs original hard edge (bg -> dark lace).
        // Gentler paint cannot beat full paint against gray center,
        // but must soften the original rectangular mask boundary.
        int oJump=0,fJump=0;
        for(int x=58;x<85;x++){
            oJump=Math.max(oJump,Math.abs(lum(fBefore[420*W+x+1])-lum(fBefore[420*W+x])));
            fJump=Math.max(fJump,Math.abs(lum(f[0][420*W+x+1])-lum(f[0][420*W+x])));}
        System.out.println("mask edge jump orig="+oJump+" fallback="+fJump);
        check("fallback edge softer than orig",fJump<oJump);
        // hair/bg protected in fallback
        int hairCh=0,bgCh=0;
        for(int i=0;i<f[0].length;i++){if(f[0][i]==fBefore[i])continue;
            if(f[3][i]!=0)hairCh++; if(f[1][i]==0)bgCh++;}
        check("fallback hair protected",hairCh==0);
        check("fallback bg protected",bgCh==0);

        // prop restore: simulate generation turning cup/forearm white-gray
        int[][] p=scene(); int[] orig=p[0].clone();
        for(int y=520;y<720;y++)for(int x=90;x<430;x++){
            int i=y*W+x; if(p[1][i]!=0) p[0][i]=rgb(205,206,208);}
        long restored=RefRepaint.restoreProps181(orig,p[0],p[1],W,H,cx,jaw,fw);
        System.out.println("prop restored="+restored);
        check("prop restored many",restored>5000);
        // cup center back near original brown
        int cup=lum(p[0][580*W+370]);
        System.out.println("cup lum after="+cup+" orig="+lum(orig[580*W+370]));
        check("cup restored dark",cup<110);
        // forearm center-left back to skin tone (bright warm)
        int fore=p[0][685*W+180];
        check("forearm restored skin",RefRepaint.isSkinLikePixel(fore));
        // center shirt (adx small) untouched by prop guard
        check("center shirt untouched",p[0][600*W+256]==rgb(205,206,208));
        // gray shirt zone right but low chroma orig: not restored
        check("gray zone untouched",p[0][560*W+300]==rgb(205,206,208));

        // vOpen cap adoption: 180 numbers p1 V14.5/60.1 cleav0.66 vOpen2.57
        // p2 V32.5/57.6 cleav0.72 vOpen9.50 ; p2b V43.4/44.9 cleav0.71 vOpen2.57
        check("vOpen 9.5 over",RefDeepVPass.vOpenOverOpened(2.57,9.50));
        check("vOpen 2.57 vs p1 0.91 over",RefDeepVPass.vOpenOverOpened(0.91,2.57));
        check("vOpen 1.09 normal ok",!RefDeepVPass.vOpenOverOpened(0.91,1.09));
        check("vOpen 1.40 final ok",!RefDeepVPass.vOpenOverOpened(0.91,1.40));
        check("adopt rejects overopened p2",
            !RefDeepVPass.pass2Adopt181(14.5,60.1,0.66,2.57,32.5,57.6,0.72,9.50));
        check("adopt accepts normal good p2",
            RefDeepVPass.pass2Adopt181(36.7,34.9,0.82,0.91,56.9,34.4,0.87,1.09));
        double sOver=RefDeepVPass.candidateScore181(43.4,44.9,0.71,2.57);
        double sWeak=RefDeepVPass.candidateScore181(38.0,46.0,0.80,1.30);
        System.out.println("score over="+sOver+" weak="+sWeak);
        check("weak candidate beats overopened",sWeak>sOver);
        check("fallback strength softer",
            RefDeepVPass.pass2Strength181(true,0)==0.68f
            &&RefDeepVPass.pass2Strength181(true,1)==0.78f
            &&RefDeepVPass.pass2Strength181(false,0)==0.80f
            &&RefDeepVPass.pass2Strength181(false,1)==0.92f);

        // scaffold narrow in fallback: V skin painted less
        int[][] s1=scene(); int[][] s2=scene();
        long[] scN=RefRepaint.scaffold(s1[0],s1[1],W,H,cloth,skin,cx,jaw,fw,
            true,true,true,true,true,true,s1[2],false,true,false);
        long[] scF=RefRepaint.scaffold(s2[0],s2[1],W,H,cloth,skin,cx,jaw,fw,
            true,true,true,true,true,true,s2[2],false,true,true);
        System.out.println("scaffold V normal="+scN[1]+" fallback="+scF[1]);
        check("fallback scaffold V narrower",scF[1]>0&&scF[1]<scN[1]*0.85);

        // armCross + neck band protection (pickle P0)
        {
            boolean[] body=new boolean[W*H],chosen=new boolean[W*H],
                eff=new boolean[W*H],clothesB=new boolean[W*H];
            for(int i=0;i<W*H;i++){chosen[i]=true;eff[i]=true;}
            // crossed forearm horizontal skin run across center
            for(int y=600;y<650;y++)for(int x=120;x<400;x++)body[y*W+x]=true;
            // neck band skin right side
            for(int y=340;y<430;y++)for(int x=330;x<380;x++)body[y*W+x]=true;
            // short skin run (not armCross) center chest
            for(int y=500;y<520;y++)for(int x=240;x<275;x++)body[y*W+x]=true;
            long removed=ClothesFallback.protectFallback181(chosen,eff,body,clothesB,W,H,cx,fw,jaw);
            System.out.println("protect removed="+removed);
            check("armCross removed from mask",!chosen[625*W+256]&&!eff[625*W+256]);
            check("neck band removed",!chosen[380*W+355]);
            check("short skin run kept",chosen[510*W+256]);
            check("non-skin kept",chosen[450*W+256]);
        }
        check("adopt rejects cleav collapse overopen",
            !RefDeepVPass.pass2Adopt181(14.5,60.1,0.66,2.57,43.4,44.9,0.71,2.57));

        // engine wiring + regressions
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        check("fallback181 wired",eng.contains("fallback181()")&&eng.contains("propGuard181"));
        check("adopt181 wired",eng.contains("pass2Adopt181"));
        check("skip reason diag",eng.contains("건너뜀사유")&&eng.contains("소매밴드미탐지"));
        check("ref button kept",Files.readString(src.resolve("RefWear.java")).contains("refButton178")
            ||eng.contains("refButton178"));
        check("upper/lower guard kept",eng.contains("upperGuard176")&&eng.contains("lowerGuard175"));
        check("strength180 diag kept",eng.contains("강도180"));
        String ai=Files.readString(src.resolve("ImageAiActivity.java"));
        check("record copy top kept",ai.contains("resultCopyRow.addView(copyDiagButton,"));

        System.out.println("Gate181 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
