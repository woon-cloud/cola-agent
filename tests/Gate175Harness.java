package kr.personalagent.app;
import java.nio.file.*;
/** 175: 174 device (1821s) black lace sheer top + white hot pants,
 * lower body generated, lowerSkin 53.1 adopted as-is,
 * finish173 trim0/cuff0/skip12. Synthetic/code checks only;
 * not generation quality. */
public class Gate175Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 175",gradle.contains("versionCode = 175")&&gradle.contains("versionName = \"0.11.0\""));

        // (a) estimate bottom: device jaw 0.527, clothes seg to bottom
        float b1=ClothesFallback.estimateBottom(0.527f,0.99f);
        float b2=ClothesFallback.estimateBottom(0.527f,0.60f);
        float b3=ClothesFallback.estimateBottom(0.527f,0.75f);
        System.out.println("estBottom cap="+b1+" floor="+b2+" mid="+b3);
        check("bottom capped jaw+0.34",Math.abs(b1-0.867f)<0.001f);
        check("bottom above lower zone",b1<0.527f+0.38f);
        check("bottom floor jaw+0.18",Math.abs(b2-0.707f)<0.001f);
        check("bottom near clothes seg",Math.abs(b3-0.80f)<0.001f);

        // close-up synthetic like device: 343x775, jaw 0.527, clothes 2.7%
        int w=343,h=775;
        boolean[] face=new boolean[w*h],hair=new boolean[w*h];
        boolean[] skin=new boolean[w*h];
        float faceCx=0.5f,faceW=0.297f,jawY=0.527f;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            float nx=(x+0.5f)/w,ny=(y+0.5f)/h;
            if(Math.abs(nx-faceCx)<faceW/2&&ny>0.375f&&ny<jawY)face[i]=true;
            if(((nx>0.20f&&nx<0.36f)||(nx>0.64f&&nx<0.80f))&&ny>0.30f&&ny<0.85f)hair[i]=true;
            if(ny>=jawY&&ny<0.62f&&Math.abs(nx-faceCx)<0.08f)skin[i]=true;
        }
        boolean[] est=ClothesFallback.estimate(w,h,faceCx,faceW,jawY,b1,
            face,hair,skin,skin);
        long estN=0,belowBottom=0,faceHit=0,hairHit=0,lowerZone=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;if(!est[i])continue;estN++;
            float ny=(y+0.5f)/h;
            if(ny>b1)belowBottom++;
            if(ny>=jawY+0.38f)lowerZone++;
            if(face[i])faceHit++;
            if(hair[i])hairHit++;
        }
        System.out.println("est="+estN+" ("+(estN*100.0/(w*h))+"%) belowBottom="
            +belowBottom+" lowerZone="+lowerZone);
        check("estimate non-empty",estN>w*h*0.03);
        check("estimate not below bottom",belowBottom==0);
        check("estimate not in lower zone",lowerZone==0);
        check("no face invasion",faceHit==0);
        check("no hair invasion",hairHit==0);

        // (b) lower restore: generated skin/shorts below jaw+0.38
        int[] src=new int[w*h],out=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            src[i]=rgb(90,120,80); // original background/body
            out[i]=src[i];
            float ny=(y+0.5f)/h,nx=(x+0.5f)/w;
            if(ny>=jawY&&Math.abs(nx-faceCx)<0.30f)out[i]=rgb(150,152,156); // shirt
            if(ny>=jawY+0.38f&&Math.abs(nx-faceCx)<0.28f)out[i]=rgb(226,182,158); // gen legs
        }
        int[] outBefore=out.clone();
        long restored=RefRepaint.restoreLowerZone(src,out,w,h,jawY,faceCx,faceW);
        System.out.println("restored="+restored);
        check("restore happened",restored>1000);
        int cy=(int)(0.97f*h),cxp=w/2;
        check("centre bottom back to original",out[cy*w+cxp]==src[cy*w+cxp]);
        int sy=(int)((jawY+0.20f)*h);
        check("shirt zone untouched",out[sy*w+cxp]==outBefore[sy*w+cxp]);
        check("side untouched",out[cy*w+5]==outBefore[cy*w+5]);
        check("limit constant",RefRepaint.LOWER_SKIN_LIMIT==12.0);

        // (c) prompt/neg: sheer top blocked, lace narrowed, tokens kept
        String merged=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons",
            "light gray, black stripe trim, black stripe cuff trim, white buttons","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        check("neg sheer top",n.contains("sheer top")&&n.contains("see-through top")
            &&n.contains("lace top")&&n.contains("off-shoulder"));
        check("lace narrowed",p.contains("narrow lace edge only along neckline")
            &&!p.contains("lace bra"));
        check("opaque fabric",p.contains("uniform opaque gray fabric"));
        check("shirt tokens kept",p.contains("gray cotton button shirt")
            &&p.contains("short sleeves")&&p.contains("large white buttons")
            &&p.contains("two black trim lines on placket only")
            &&p.contains("three black stripes"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg token budget",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=71);
        String p2=RefDeepVPass.prompt(r.englishPrompt).toLowerCase();
        String n2=RefDeepVPass.negative(r.englishPrompt).toLowerCase();
        System.out.println("p2="+p2);
        System.out.println("p2neg="+n2);
        check("p2 lace narrowed",p2.contains("narrow lace edge only along neckline"));
        check("p2 neg sheer top",n2.contains("sheer top")&&n2.contains("lace top"));
        check("p2 neg budget",RefDeepVPass.estimateTokens(n2)<=74);
        check("p2 neg lower guard kept",n2.contains("transparent lower body"));

        // finish on gray shirt whose mask ends mid-frame (175 shirtBottom):
        // trim continuity must be judged over shirt region, not to bottom
        int W=512,H=900;int[] gen=new int[W*H];int[] mask=new int[W*H];
        int[] clothes=new int[W*H];int[] hairM=new int[W*H];
        int shirt=rgb(168,170,174),skinC=rgb(226,182,158);
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            gen[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<640){ // shirt region only
                gen[i]=shirt;mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;}
            if(y>=330&&y<540&&Math.abs(x-256)<60-((y-330)*60/210)){
                gen[i]=skinC;clothes[i]=0;} // skin V, mask stays open
            if(y>=520&&(x<150||x>362)&&x>60&&x<452){
                gen[i]=skinC;clothes[i]=0;} // forearms below cuffs
            if(y>=640&&Math.abs(x-256)<120)gen[i]=skinC; // generated legs below
            if(Math.abs(x-256)<=6&&y>=548&&((y-548)%44)<11&&y<630){
                gen[i]=rgb(30,30,34);clothes[i]=0xFFFFFFFF;}
        }
        int[] before=gen.clone();
        long[] c=RefRepaint.finishDetails(gen,mask,clothes,hairM,W,H,
            0.5f,0.36f,0.34f,true,true,true,true);
        System.out.println("finish trim="+c[0]+" btn="+c[1]+" cuff="+c[2]
            +" lace="+c[3]+" skip="+c[5]+" clothLum="+c[6]);
        check("trim painted over shirt region",c[0]>200);
        check("buttons painted",c[1]>40);
        check("cuff painted",c[2]>100);
        check("no trim skip code",(c[5]&4)==0);
        int belowChanged=0;
        for(int y=645;y<H;y++)for(int x=0;x<W;x++)
            if(gen[y*W+x]!=before[y*W+x])belowChanged++;
        check("nothing painted below shirt",belowChanged==0);

        // source guards
        String eng=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("lower guard wired",eng.contains("applyLowerSkinGuard(composited, src)")
            &&eng.contains("applyLowerSkinGuard(composited2, src)")
            &&eng.contains("lowerGuard175="));
        String seg=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/AutoSegmentation.java"));
        check("estimate bottom wired",seg.contains("ClothesFallback.estimateBottom")
            &&seg.contains("estBottom175="));
        System.out.println("Gate175 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
