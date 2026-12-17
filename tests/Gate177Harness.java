package kr.personalagent.app;
import java.nio.file.*;
/** 177: 176 device (1375s) black upper/lace sleeves and square
 * boundary gone, short sleeves/deep V/lowerSkin 0 kept, but shirt
 * almost white (clothLum162), no front trim/cuff stripes/lace,
 * finish173 trim0/btn0/cuff0/lace773/skip10. Also record copy.
 * Synthetic/code checks only; not generation quality. */
public class Gate177Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}

    static int[][] shirtScene(int shirtLum){
        int W=512,H=900;
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H],hair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<700){
                int v=shirtLum+((x+y)%17)-8;
                px[i]=rgb(v,v+2,v+4);mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;
            }
            if(y>=330&&y<524&&Math.abs(x-256)<60-((y-330)*60/194)){
                px[i]=rgb(226,182,158);clothes[i]=0;
            }
            if(y>=560&&(x<150||x>362)&&x>60&&x<452){
                px[i]=rgb(226,182,158);clothes[i]=0;
            }
            if(x>95&&x<140&&y>300&&y<620){px[i]=rgb(18,18,22);hair[i]=0xFFFFFFFF;}
        }
        return new int[][]{px,mask,clothes,hair};
    }

    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 177",gradle.contains("versionCode = 177")&&gradle.contains("versionName = \"0.11.2\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;

        // (1) white shirt -> light gray, protected pixels unchanged
        int[][] s=shirtScene(190);
        int[] px=s[0],mask=s[1],clothes=s[2],hair=s[3];
        // dark trim, white button, bright lace edge, brown cup in mask
        for(int y=520;y<690;y++){px[y*W+244]=rgb(30,30,34);px[y*W+268]=rgb(30,30,34);}
        for(int y=574;y<586;y++)for(int x=250;x<262;x++)px[y*W+x]=rgb(242,242,239);
        for(int y=360;y<500;y++){int half=60-((y-330)*60/194);px[y*W+256-half]=rgb(236,230,236);px[y*W+256+half]=rgb(236,230,236);}
        for(int y=560;y<650;y++)for(int x=390;x<450;x++){px[y*W+x]=rgb(96,58,34);clothes[y*W+x]=0;}
        int[] before=px.clone();
        long[] cg=RefRepaint.repaintWhiteShirtToLightGray(px,mask,clothes,hair,W,H,cx,jaw,fw);
        System.out.println("colorGuard painted="+cg[0]+" median="+cg[1]+"->"+cg[2]
            +" white="+(cg[3]/10.0)+"->"+(cg[4]/10.0)+"% cand="+cg[5]);
        check("color guard fired",cg[0]>10000);
        check("median before white",cg[1]>=155);
        check("median after light gray 138-150",cg[2]>=138&&cg[2]<=150);
        check("white ratio drops",cg[4]<cg[3]);
        int hairChanged=0,bgChanged=0,skinChanged=0,trimChanged=0,btnChanged=0,laceChanged=0,cupChanged=0;
        for(int i=0;i<px.length;i++){if(px[i]==before[i])continue;
            if(hair[i]!=0)hairChanged++;
            if(mask[i]==0)bgChanged++;
            if(RefRepaint.isSkinLikePixel(before[i]))skinChanged++;
        }
        for(int y=520;y<690;y++){if(px[y*W+244]!=before[y*W+244])trimChanged++;if(px[y*W+268]!=before[y*W+268])trimChanged++;}
        for(int y=574;y<586;y++)for(int x=250;x<262;x++)if(px[y*W+x]!=before[y*W+x])btnChanged++;
        for(int y=360;y<500;y++){int half=60-((y-330)*60/194);
            if(px[y*W+256-half]!=before[y*W+256-half])laceChanged++;
            if(px[y*W+256+half]!=before[y*W+256+half])laceChanged++;}
        for(int y=560;y<650;y++)for(int x=390;x<450;x++)if(px[y*W+x]!=before[y*W+x])cupChanged++;
        System.out.println("color protected hair="+hairChanged+" bg="+bgChanged+" skin="+skinChanged
            +" trim="+trimChanged+" btn="+btnChanged+" lace="+laceChanged+" cup="+cupChanged);
        check("color hair protected",hairChanged==0);
        check("color background protected",bgChanged==0);
        check("color skin protected",skinChanged==0);
        check("color trim protected",trimChanged==0);
        check("color button protected",btnChanged==0);
        check("color lace protected",laceChanged==0);
        check("color cup protected",cupChanged==0);

        // normal light gray: no over-darkening
        int[][] n=shirtScene(145);
        long[] ng=RefRepaint.repaintWhiteShirtToLightGray(n[0],n[1],n[2],n[3],W,H,cx,jaw,fw);
        System.out.println("normalGray painted="+ng[0]+" median="+ng[1]+"->"+ng[2]);
        check("normal gray guard off",ng[0]==0&&ng[2]>=138&&ng[2]<=150);

        // (2) finish with no detectable buttons: geometry fallback paints
        int[][] f=shirtScene(145);
        int[] fbefore=f[0].clone();
        long[] c=RefRepaint.finishDetails(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw,true,true,true,true);
        System.out.println("finish trim="+c[0]+" btn="+c[1]+" cuff="+c[2]+" lace="+c[3]
            +" skip="+c[5]+" clothLum="+c[6]+" centerSrc="+c[7]+" cuffSrc="+c[8]+" laceRows="+c[9]);
        check("geometry centre used",c[7]==2);
        check("trim painted without buttons",c[0]>200);
        check("synthetic buttons painted",c[1]>100);
        check("cuff stripes painted",c[2]>100);
        check("cuff source recorded",c[8]>=1&&c[8]<=3);
        check("lace painted",c[3]>200&&c[9]>50);
        check("no cuff skip", (c[5]&8)==0);
        int fHair=0,fBg=0,fSkin=0;
        for(int i=0;i<f[0].length;i++){if(f[0][i]==fbefore[i])continue;
            if(f[3][i]!=0)fHair++;
            if(f[1][i]==0)fBg++;
            if(RefRepaint.isSkinLikePixel(fbefore[i]))fSkin++;}
        System.out.println("finish protected hair="+fHair+" bg="+fBg+" skin="+fSkin);
        check("finish hair protected",fHair==0);
        check("finish background protected",fBg==0);
        check("finish skin protected",fSkin==0);
        // trim/button/cuff/lace actually dark or white where expected
        check("trim line dark",lum(f[0][620*W+244])<90);
        check("button white",lum(f[0][548*W+256])>210);
        boolean cuffDark=false;
        for(int y=520;y<565;y++)if(lum(f[0][y*W+400])<90)cuffDark=true;
        check("cuff stripe dark",cuffDark);
        boolean laceDark=false,laceLight=false;
        for(int y=360;y<500;y++){int half=60-((y-330)*60/194);
            for(int d=0;d<=4;d++){int v=lum(f[0][y*W+256+half+d]);
                if(v<90)laceDark=true; if(v>190)laceLight=true;}}
        int laceMin=999,laceMax=-1;
        for(int y=360;y<500;y++){int half=60-((y-330)*60/194);
            for(int d=0;d<=5;d++){int v=lum(f[0][y*W+256+half+d]);
                laceMin=Math.min(laceMin,v);laceMax=Math.max(laceMax,v);}}
        System.out.println("lace lum range="+laceMin+".."+laceMax);
        check("lace contrast dark+light",laceDark&&laceLight);

        // (4) upper dark guard regression
        int[][] u=shirtScene(168);
        for(int y=330;y<560;y++)for(int x=110;x<402;x++){
            if(Math.abs(x-256)>=60-((y-330)*60/194)||y>=524)u[0][y*W+x]=rgb(30,30,36);
        }
        long[] ug=RefRepaint.repaintUpperDark(u[0],u[1],u[2],u[3],W,H,cx,jaw,fw,
            rgb(128,132,136),rgb(226,182,158),true);
        System.out.println("upperGuard gray="+ug[0]+" skin="+ug[1]+" dark="+(ug[2]/10.0)+"%");
        check("upper guard regression",ug[0]>3000);

        // lower guard regression
        int[] src=new int[W*H],out=new int[W*H];
        for(int i=0;i<src.length;i++){src[i]=rgb(40,40,44);out[i]=rgb(226,182,158);}
        long restored=RefRepaint.restoreLowerZone(src,out,W,H,jaw,cx,fw);
        check("lower guard regression",restored>1000&&out[100*W+256]==rgb(226,182,158));

        // neg budget / tokens
        String merged=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons",
            "light gray, black stripe trim, black stripe cuff trim, white buttons","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),neg=r.negativePrompt.toLowerCase();
        check("neg white shirt kept",neg.contains("white shirt"));
        check("neg budget 71",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=71);
        check("prompt gray shirt",p.contains("gray")&&p.contains("shirt"));
        String n2=RefDeepVPass.negative(r.englishPrompt).toLowerCase();
        check("p2 neg budget 71",RefDeepVPass.estimateTokens(n2)<=71);

        // (6) record copy text preserves full diagnostic
        String message="사진 수정을 완성했어요. 1375초 걸렸어요.\n진단: 시작 "
            +"x".repeat(3000)+" · finish173[트림0] · 꼬리표시177";
        String record=ImageRecordText.format(177,"0.11.2","사진 수정","완료",
            1375,"2026-12-17 23:41:00",message);
        check("record version",record.contains("177 (v0.11.2)"));
        check("record elapsed/status",record.contains("사진 수정 · 완료 · 1375초"));
        check("record full message exact",record.endsWith(message)&&record.contains("꼬리표시177"));
        check("record no photo marker",!record.contains("[사진:"));

        // source wiring
        String eng=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("color guard wired both paths",eng.contains("applyColorGuard(composited, src")
            &&eng.contains("applyColorGuard(composited2, src")&&eng.contains("colorGuard177["));
        check("finish sources in diag",eng.contains("중심출처%d")&&eng.contains("소매출처%d"));
        String ai=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageAiActivity.java"));
        check("image record copy button",ai.contains("copyRecordButton")
            &&ai.contains("\"기록 복사\"")&&ai.contains("기록을 복사했어요"));
        check("image record full text",ai.contains("recordForJob(last)")
            &&ai.contains("lastRecordText")&&ai.contains("setTextIsSelectable(true)"));
        String main=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/MainActivity.java"));
        check("chat card record copy",main.contains("ImageRecordText.format(")
            &&main.contains("\"기록 복사\"")&&main.contains("기록을 복사했어요"));
        String jobs=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageJobs.java"));
        String cards=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageResultCards.java"));
        check("version stored job+card",jobs.contains("appVersionCode")
            &&cards.contains("appVersionCode"));
        System.out.println("Gate177 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
