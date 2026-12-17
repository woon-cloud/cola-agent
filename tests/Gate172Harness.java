package kr.personalagent.app;
import java.nio.file.*;
/** 172: 171 device (1776s, bright shirt+deepV+cleavage OK, black
 * buttons, trim fragment only, cuff single gray band, no lace;
 * colorFrom=dark gray fill #606468, laceBraTok=0, cleavDip
 * 0.77->0.91->0.99 under-meet adopted).
 * Synthetic/code checks only; not generation quality. */
public class Gate172Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 172",gradle.contains("versionCode = 172")&&gradle.contains("versionName = \"0.10.97\""));

        // Dim photo: light-gray shirt lum ~118-132, black letterbox rows,
        // black trim, skin V offset, dim lace band lum ~132 scalloped.
        int w=400,h=500;int[] px=new int[w*h];boolean[] cloth=new boolean[w*h];
        boolean[] bg=new boolean[w*h];boolean[] skin=new boolean[w*h];
        int gray=rgb(118,122,127),grayHi=rgb(132,136,141),black=rgb(18,18,22);
        int skinC=rgb(226,182,158);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            if(y<45||y>=460){px[i]=black;bg[i]=true;continue;}
            px[i]=((x/36+y/36)%2==0)?gray:grayHi;cloth[i]=true;
            if(y>=45&&y<250&&Math.abs(x-150)<58-((y-45)*58/205)){px[i]=skinC;skin[i]=true;cloth[i]=false;}
            // dim lace scallop at V bottom
            if(y>=232&&y<254&&Math.abs(x-150)<28){
                px[i]=((x/4)%2==0)?rgb(150,146,152):rgb(104,102,110);cloth[i]=false;skin[i]=false;}
            if(y>=170&&(Math.abs(x-196)<=2||Math.abs(x-222)<=2))px[i]=black;
            if(x>320&&y>=210&&y<268&&((y-210)/10)%2==0&&(y-210)%10<4)px[i]=black;
        }
        int bright=OutfitAnalyzer.clothBrightLum(px,w,h,cloth,bg);
        double lace=OutfitAnalyzer.laceBraEdge(px,w,h,cloth,bg,skin,0.5f,60);
        System.out.println("bright="+bright+" lace="+lace);
        check("dim bright lum >=120",bright>=120);
        check("dim lace detected",lace>=0.42);
        // truly dark gray shirt must not upgrade
        int[] dark=new int[w*h];boolean[] dc=new boolean[w*h];
        for(int i=0;i<dark.length;i++){dark[i]=rgb(96,100,104);dc[i]=true;}
        int darkBright=OutfitAnalyzer.clothBrightLum(dark,w,h,dc,bg);
        System.out.println("darkBright="+darkBright);
        check("dark gray stays dark",darkBright<120);
        // plain shirt under skin V: no lace (flat sd guard)
        int[] plain=new int[w*h];boolean[] pc=new boolean[w*h];boolean[] ps=new boolean[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;plain[i]=gray;pc[i]=true;
            if(y<200&&Math.abs(x-200)<50-(y*50/200)){plain[i]=skinC;ps[i]=true;pc[i]=false;}}
        check("plain V no lace",OutfitAnalyzer.laceBraEdge(plain,w,h,pc,bg,ps,0.5f,40)<0.42);

        // translator: lace fallback (stripe+cuff, no lace token), large
        // white buttons, black buttons negative, token budget
        String merged=ExampleClothing.mergeDesc(
            "dark gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons",
            "dark gray, black stripe trim, black stripe cuff trim, white buttons","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        System.out.println("tok="+ImagePromptTranslator.estimateTokens(r.englishPrompt)+"/"+ImagePromptTranslator.estimateTokens(r.negativePrompt));
        check("lace fallback token",p.contains("lace bra edge"));
        check("large white buttons",p.contains("large white buttons"));
        check("neg black buttons",n.contains("black buttons"));
        check("neg no lace chunk",!n.matches("(?s).*(^|,)\\s*lace\\s*(,|$).*"));
        check("neg crop kept",n.contains("crop top")&&n.contains("bare midriff"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg token budget",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=77);
        // no stripe/cuff -> no invented lace
        String merged2=ExampleClothing.mergeDesc(
            "gray shirt, short sleeves, deep plunging V-neckline",
            "gray","");
        ImagePromptTranslator.Result r2=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged2);
        check("no lace invented",!r2.englishPrompt.toLowerCase().contains("lace"));

        // cleavDip calibrated: 171 p2 0.91 meets, 170 0.79 does not
        check("171 p2 meets",RefDeepVPass.metricsMeetFull(60.2,32.5,0.91));
        check("170 no-cleavage not meet",!RefDeepVPass.metricsMeetFull(36.5,52.8,0.79));
        check("170 adopt still rejected",!RefDeepVPass.pass2AdoptFull(29.9,58.6,1.14,36.5,52.8,0.79));
        check("171 p2 adopted",RefDeepVPass.pass2AdoptFull(32.5,32.2,0.77,60.2,32.5,0.91));

        // fill colors: dark raised, light lowered (no whitewash)
        int darkFill=lum(RefRepaint.fillColorFor("dark gray cotton button shirt"));
        int lightFill=lum(RefRepaint.fillColorFor("light gray cotton button shirt"));
        System.out.println("fill dark="+darkFill+" light="+lightFill);
        check("dark fill >=108",darkFill>=108);
        check("light fill 155..175",lightFill>=155&&lightFill<=175);

        // finishDetails on a 171-like generated result: bright shirt,
        // black buttons, no trim, gray cuff band, skin V, green bg sides
        int fw=512,fh=512;int[] gen=new int[fw*fh];int[] mask=new int[fw*fh];
        int shirt=rgb(176,170,162),shirtD=rgb(158,152,146);
        for(int y=0;y<fh;y++)for(int x=0;x<fw;x++){int i=y*fw+x;
            gen[i]=rgb(70,130,60); // green background
            if(x>70&&x<442&&y>150){gen[i]=((x/48+y/48)%2==0)?shirt:shirtD;mask[i]=0xFFFFFFFF;}
            // skin V centre x=256 jaw~170 apex~370
            if(y>=170&&y<370&&Math.abs(x-256)<62-((y-170)*62/200)){gen[i]=skinC;mask[i]=0xFFFFFFFF;}
            // black buttons below apex
            if(Math.abs(x-256)<=6&&y>=390&&((y-390)%52)<12)gen[i]=rgb(30,30,34);
            // gray cuff band sleeves
            if(((x>70&&x<150)||(x>362&&x<442))&&y>=300&&y<345)gen[i]=rgb(140,140,142);
            // hair strip left of V
            if(x>=150&&x<178&&y>=170&&y<430)gen[i]=rgb(24,22,26);
        }
        long[] counts=RefRepaint.finishDetails(gen,mask,fw,fh,0.5f,0.33f,0.34f,
            true,true,true,true);
        System.out.println("finish trim="+counts[0]+" btn="+counts[1]
            +" cuff="+counts[2]+" lace="+counts[3]+" shift="+counts[4]);
        check("finish trim painted",counts[0]>800);
        check("finish buttons painted",counts[1]>80);
        check("finish cuff painted",counts[2]>300);
        check("finish lace painted",counts[3]>80);
        // button centre now white
        check("button white",lum(gen[396*fw+256])>210);
        // trim line dark below apex (off1=0.070*0.34*512=12)
        check("trim dark low",lum(gen[470*fw+256+12])<70);
        check("trim dark low left",lum(gen[470*fw+256-20])<70);
        // cuff stripe dark, gap stays gray
        // cuffTop=0.33+0.40*0.34=0.466,bot=0.609; first stripe y~238-262
        int cuffY=245;
        check("cuff stripe dark",lum(gen[cuffY*fw+110])<80);
        // background untouched, hair untouched, skin centre untouched
        check("bg untouched",gen[400*fw+20]==rgb(70,130,60));
        check("hair untouched",lum(gen[400*fw+164])<45);
        check("skin centre untouched",gen[250*fw+256]==skinC);
        // lower centre cloth not skin (crop guard regression)
        check("lower centre not skin",!RefRepaint.isSkinLikePixel(gen[(fh-14)*fw+256+40]));

        // scaffold seeds bigger: button disc + trim dark count
        int sw=512,sh=512;int[] init=new int[sw*sh];int[] smask=new int[sw*sh];
        for(int i=0;i<init.length;i++){init[i]=shirt;smask[i]=0xFFFFFFFF;}
        RefRepaint.scaffold(init,smask,sw,sh,rgb(164,168,172),skinC,
            0.5f,0.33f,0.34f,true,true,true,true,true,true,null,false,true);
        int white=0,darkPx=0;
        for(int y=(int)(sh*0.7);y<sh;y++)for(int x=0;x<sw;x++){
            if(lum(init[y*sw+x])>225)white++;
            if(lum(init[y*sw+x])<45)darkPx++;}
        System.out.println("seed white="+white+" dark="+darkPx);
        check("seed buttons white",white>60);
        check("seed trim dark",darkPx>400);

        // source guards
        String eng=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("finish wired",eng.contains("finishReferenceDetails(composited, src"));
        check("finish diag",eng.contains("finish172["));
        check("lower skin guard kept",eng.contains("lastP1LowerSkin < 12.0")
            ||eng.contains("lower >= 12.0"));
        System.out.println("Gate172 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
