package kr.personalagent.app;
import java.nio.file.*;
/** 169: 168 device (pinstripe dress, black shoulders/sleeves, trim/buttons/lace missing).
 * Synthetic/code checks only; not generation quality. */
public class Gate169Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 169",gradle.contains("versionCode = 169")&&gradle.contains("versionName = \"0.10.94\""));

        // Synthetic reference-like torso crop: gray shirt, skin V, light lace,
        // dim white buttons, black double trim, ONE cuff with 3 stripes.
        int w=400,h=500;int[] px=new int[w*h];boolean[] cloth=new boolean[w*h];
        boolean[] bg=new boolean[w*h];boolean[] skin=new boolean[w*h];
        int gray=rgb(140,145,150),black=rgb(25,25,28),skinC=rgb(232,190,165);
        int lace=rgb(205,200,205),btn=rgb(165,165,160);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;px[i]=gray;cloth[i]=true;
            // skin V centre top
            if(y<210&&Math.abs(x-200)<70-(y*70/210)){px[i]=skinC;skin[i]=true;cloth[i]=false;}
            // lace band at V bottom
            if(y>=200&&y<222&&Math.abs(x-200)<34){px[i]=lace;cloth[i]=false;}
            // double trim lines both sides of placket below V
            if(y>=150&&(Math.abs(Math.abs(x-200)-22)<=2||Math.abs(Math.abs(x-200)-34)<=2))px[i]=black;
            // dim white buttons centre
            if(Math.abs(x-200)<=5&&((y-250)%60+60)%60<9&&y>=240)px[i]=btn;
            // right cuff 3 black stripes only (one sleeve visible)
            if(x>300&&y>=150&&y<230&&((y-150)/14)%2==0)px[i]=black;
        }
        double[] stripe=OutfitAnalyzer.placketStripe(px,w,h,cloth,bg,0.5f,0.30f,0.85f);
        double cuff=OutfitAnalyzer.cuffStripe(px,w,h,cloth,bg,0.5f,280f,60);
        int buttons=OutfitAnalyzer.whiteButtons(px,w,h,cloth,bg,0.5f,60);
        double laceScore=OutfitAnalyzer.laceBraEdge(px,w,h,cloth,bg,skin,0.5f,60);
        System.out.println("stripe="+stripe[0]+" cuff="+cuff+" buttons="+buttons+" lace="+laceScore);
        check("placket trim detected",stripe[0]>=0.55);
        check("one-side cuff detected",cuff>=0.50);
        check("dim white buttons detected",buttons>=2);
        check("lace edge detected",laceScore>=0.50);
        // plain gray shirt: no false trim/cuff/buttons/lace
        int[] plain=new int[w*h];boolean[] pc=new boolean[w*h];boolean[] ps=new boolean[w*h];
        for(int i=0;i<plain.length;i++){plain[i]=gray;pc[i]=true;}
        check("plain no trim",OutfitAnalyzer.placketStripe(plain,w,h,pc,bg,0.5f,0.3f,0.85f)[0]<0.55);
        check("plain no cuff",OutfitAnalyzer.cuffStripe(plain,w,h,pc,bg,0.5f,280f,60)<0.50);
        check("plain no buttons",OutfitAnalyzer.whiteButtons(plain,w,h,pc,bg,0.5f,60)<2);
        check("plain no lace",OutfitAnalyzer.laceBraEdge(plain,w,h,pc,bg,ps,0.5f,60)<0.50);

        // merge drops generic striped pattern when trim present
        String merged=ExampleClothing.mergeDesc(
            "dark gray shirt, short sleeves, deep plunging V-neckline, striped pattern, black stripe trim, black stripe cuff trim, white buttons, lace bra",
            "dark gray, striped pattern, black stripe trim","" );
        System.out.println("merged="+merged);
        check("merge drops striped pattern",!merged.contains("striped pattern"));
        check("merge keeps trim",merged.contains("black stripe trim"));
        check("merge keeps cuff",merged.contains("cuff trim"));
        check("merge keeps buttons",merged.contains("white buttons"));
        check("merge keeps lace bra",merged.contains("lace bra"));

        // translator emits all detail tokens, localized trim, negatives
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        System.out.println("tok="+ImagePromptTranslator.estimateTokens(r.englishPrompt)+"/"+ImagePromptTranslator.estimateTokens(r.negativePrompt));
        check("prompt trim placket only",p.contains("trim lines on front placket only"));
        check("prompt plain solid",p.contains("solid plain fabric"));
        check("prompt no striped pattern",!p.contains("striped pattern")&&!p.contains("pinstripe"));
        check("prompt cuff 3 stripes",p.contains("three black stripes"));
        check("prompt white buttons",p.contains("white buttons"));
        check("prompt lace bra",p.contains("lace bra"));
        check("prompt gray sleeves",p.contains("gray short sleeves"));
        check("prompt shirt noun",p.contains("button shirt"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg pinstripes",n.contains("pinstripes"));
        check("neg dress",n.contains("dress"));
        check("neg black sleeves",n.contains("black sleeves"));
        check("neg black shoulders",n.contains("black shoulders"));
        check("neg token budget",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=77);

        // pass2 inherits localized trim + lace, negative guards
        String p2=RefDeepVPass.prompt(r.englishPrompt),p2n=RefDeepVPass.negative(r.englishPrompt);
        System.out.println("p2="+p2);System.out.println("p2neg="+p2n);
        check("p2 trim placket only",p2.contains("front placket only"));
        check("p2 lace",p2.contains("lace bra"));
        check("p2 neg pinstripes dress",p2n.contains("pinstripes")&&p2n.contains("dress"));
        check("p2 neg black sleeves",p2n.contains("black sleeves"));
        check("p2 token budget",RefDeepVPass.estimateTokens(p2)<=77&&RefDeepVPass.estimateTokens(p2n)<=77);

        // scaffold seeds: trim lines, buttons, cuff stripes painted
        int sw=200,sh=260;int[] init=new int[sw*sh];int[] mask=new int[sw*sh];
        for(int i=0;i<init.length;i++){init[i]=rgb(60,60,60);mask[i]=0xFFFFFFFF;}
        long[] counts=RefRepaint.scaffold(init,mask,sw,sh,rgb(110,115,120),
            rgb(232,190,165),0.5f,0.25f,0.34f,true,true,true,
            true,true,true,null,false,true);
        int dark=0,white=0;
        for(int v:init){int lum=(((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;
            if(lum<45)dark++;if(lum>220)white++;}
        System.out.println("scaffold counts="+java.util.Arrays.toString(counts)+" dark="+dark+" white="+white);
        check("scaffold painted",counts[0]>0);
        check("scaffold trim+cuff dark seed",dark>200);
        check("scaffold button white seed",white>10);

        System.out.println("Gate169 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
