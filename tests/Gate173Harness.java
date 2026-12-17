package kr.personalagent.app;
import java.nio.file.*;
/** 173: 172 device (1411s) finishDetails disaster - barcode trim over
 * hair/shoulder/background, white shirt, black buttons remain.
 * Synthetic/code checks only; not generation quality. */
public class Gate173Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 173",gradle.contains("versionCode = 173")&&gradle.contains("versionName = \"0.10.98\""));

        // color: light gray reference must not repeat light gray in prompt
        String merged=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons",
            "light gray, black stripe trim, black stripe cuff trim, white buttons","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        check("no light gray repeat",!p.contains("light gray"));
        check("gray shirt kept",p.contains("gray cotton button shirt"));
        check("neg white shirt",n.contains("white shirt"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg token budget",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=77);
        String p2=RefDeepVPass.prompt(r.englishPrompt).toLowerCase();
        System.out.println("p2="+p2);
        check("p2 no light gray",!p2.contains("light gray"));
        int lightFill=lum(RefRepaint.fillColorFor("light gray cotton button shirt"));
        System.out.println("lightFill="+lightFill);
        check("light fill <=155",lightFill<=155);

        // 172-like generated result: near-white shirt, hair with highlights
        // over chest, green background, black buttons slightly right of
        // centre, sleeve bands ending in skin, skin V.
        int w=512,h=640;int[] gen=new int[w*h];int[] mask=new int[w*h];
        int[] clothes=new int[w*h];int[] hairM=new int[w*h];
        boolean[] prot=new boolean[w*h]; // hair/bg/skin must not change
        int shirt=rgb(196,194,190),shirtD=rgb(182,180,176);
        int skinC=rgb(226,182,158);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            gen[i]=rgb(70,130,60);prot[i]=true; // background
            if(x>60&&x<452&&y>190){ // torso+sleeves cloth
                gen[i]=((x/48+y/48)%2==0)?shirt:shirtD;
                mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;prot[i]=false;}
            // skin V centre 256, jaw~211 apex~460 (faceW .34 faceH .272)
            if(y>=220&&y<460&&Math.abs(x-256)<70-((y-220)*70/240)){
                gen[i]=skinC;mask[i]=0xFFFFFFFF;clothes[i]=0;prot[i]=true;}
            // forearms skin below sleeve bands y>=430 sides
            if(y>=430&&(x<150||x>362)&&x>60&&x<452){
                gen[i]=skinC;mask[i]=0xFFFFFFFF;clothes[i]=0;prot[i]=true;}
            // hair strip over left chest with bright highlights
            if(x>=150&&x<205&&y>=190&&y<560){
                gen[i]=((y/9)%3==0)?rgb(96,92,96):rgb(24,22,26);
                mask[i]=0xFFFFFFFF;hairM[i]=0xFFFFFFFF;prot[i]=true;}
            // black buttons offset right x=266 below apex
            if(Math.abs(x-266)<=6&&y>=478&&((y-478)%54)<12&&y<620){
                gen[i]=rgb(30,30,34);clothes[i]=0xFFFFFFFF;prot[i]=false;}
        }
        int[] before=gen.clone();
        long[] c=RefRepaint.finishDetails(gen,mask,clothes,hairM,w,h,
            0.5f,0.33f,0.34f,true,true,true,true);
        System.out.println("finish trim="+c[0]+" btn="+c[1]+" cuff="+c[2]
            +" lace="+c[3]+" shift="+c[4]+" skip="+c[5]+" clothLum="+c[6]);
        int protChanged=0,bgChanged=0,hairChanged=0,skinChanged=0;
        for(int i=0;i<w*h;i++)if(gen[i]!=before[i]&&prot[i]){
            protChanged++;
            if(before[i]==rgb(70,130,60))bgChanged++;
            else if(before[i]==skinC)skinChanged++;
            else hairChanged++;}
        System.out.println("protChanged="+protChanged+" bg="+bgChanged
            +" hair="+hairChanged+" skin="+skinChanged);
        check("protected pixels untouched",protChanged==0);
        check("trim painted",c[0]>300);
        check("buttons painted",c[1]>60);
        check("button centre white",lum(gen[484*w+266])>215);
        check("button2 white",lum(gen[538*w+266])>215);
        // trim line right of centre dark below apex (off1=12 from 266)
        check("trim dark right",lum(gen[600*w+266+12])<110);
        check("cuff painted",c[2]>200);
        // cuff stripe inside band (band bottom 430, stripes near 400-430)
        boolean cuffDark=false;
        for(int y=395;y<430;y++)if(lum(gen[y*w+105])<110)cuffDark=true;
        check("cuff stripe dark in band",cuffDark);
        // no stripes on shoulder above band
        boolean shoulderDark=false;
        for(int y=230;y<360;y++)if(lum(gen[y*w+105])<110)shoulderDark=true;
        check("no shoulder stripes",!shoulderDark);
        check("lace painted thin",c[3]>30&&c[3]<3000);

        // no buttons detected -> trim/buttons skipped, no fake detail
        int[] gen2=before.clone();
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            if(Math.abs(x-266)<=6&&y>=478)gen2[y*w+x]=shirt;}
        int[] before2=gen2.clone();
        long[] c2=RefRepaint.finishDetails(gen2,mask,clothes,hairM,w,h,
            0.5f,0.33f,0.34f,true,true,false,false);
        System.out.println("noBtn trim="+c2[0]+" btn="+c2[1]+" skip="+c2[5]);
        check("no buttons -> trim skipped",c2[0]==0&&c2[1]==0);
        check("no buttons skip code",(c2[5]&2)!=0);
        int changed2=0;for(int i=0;i<w*h;i++)if(gen2[i]!=before2[i])changed2++;
        check("no buttons -> zero paint",changed2==0);

        // hair-only centre (continuous dark column) is not a button
        int[] gen3=before.clone();
        for(int y=460;y<h;y++)for(int x=258;x<274;x++)gen3[y*w+x]=rgb(28,26,30);
        long[] c3=RefRepaint.finishDetails(gen3,mask,clothes,hairM,w,h,
            0.5f,0.33f,0.34f,true,true,false,false);
        System.out.println("hairCol trim="+c3[0]+" btn="+c3[1]+" skip="+c3[5]);
        check("hair column not buttons",c3[1]==0);

        // source guards
        String eng=Files.readString(Paths.get(base,
            "app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("finish173 diag",eng.contains("finish173["));
        check("clothes/hair masks wired",eng.contains("lastSegmentation.clothesMask")
            &&eng.contains("lastSegmentation.hairMask"));
        check("cx coord fix",eng.contains("cx = fb[0] + fb[2] / 2f"));
        check("lower skin guard kept",eng.contains("lastP1LowerSkin < 12.0")
            ||eng.contains("lower >= 12.0"));
        System.out.println("Gate173 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
