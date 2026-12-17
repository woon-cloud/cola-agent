package kr.personalagent.app;
import java.nio.file.*;
/** 171: 170 device (dark navy/gray, trim missing, cuff single band,
 * lace missing, no cleavage cleavDip 1.14->0.79 adopted).
 * Synthetic/code checks only; not generation quality. */
public class Gate171Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 171",gradle.contains("versionCode = 171")&&gradle.contains("versionName = \"0.10.96\""));

        // Offset close-up crop: placket/V at x~120/400 (not centre),
        // cuff stripes at right edge, dim light-gray shirt.
        int w=400,h=500;int[] px=new int[w*h];boolean[] cloth=new boolean[w*h];
        boolean[] bg=new boolean[w*h];boolean[] skin=new boolean[w*h];
        int gray=rgb(138,143,148),grayHi=rgb(158,163,168),black=rgb(22,22,26);
        int skinC=rgb(232,190,165),btn=rgb(170,170,165);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            px[i]=((x/40+y/40)%2==0)?gray:grayHi;cloth[i]=true;
            // skin V centred x=120
            if(y<215&&Math.abs(x-120)<62-(y*62/215)){px[i]=skinC;skin[i]=true;cloth[i]=false;}
            // lace band at V bottom x=120, scalloped bright/dim
            if(y>=205&&y<228&&Math.abs(x-120)<30){
                px[i]=((x/4)%2==0)?rgb(205,200,205):rgb(160,158,165);cloth[i]=false;}
            // double trim right of placket
            if(y>=140&&(Math.abs(x-168)<=2||Math.abs(x-196)<=2))px[i]=black;
            if(Math.abs(x-120)<=5&&y>=250&&((y-250)%60)<9)px[i]=btn;
            // cuff 3 thin stripes right edge x>315
            if(x>315&&y>=185&&y<245&&((y-185)/10)%2==0&&(y-185)%10<4)px[i]=black;
        }
        double cuff=OutfitAnalyzer.cuffStripe(px,w,h,cloth,bg,0.5f,150f,40);
        double lace=OutfitAnalyzer.laceBraEdge(px,w,h,cloth,bg,skin,0.5f,40);
        int bright=OutfitAnalyzer.clothBrightLum(px,w,h,cloth,bg);
        System.out.println("cuff="+cuff+" lace="+lace+" bright="+bright);
        check("offset cuff detected",cuff>=0.42);
        check("offset lace detected",lace>=0.42);
        check("bright lum light gray",bright>=138);
        // plain shirt negatives
        int[] plain=new int[w*h];boolean[] pc=new boolean[w*h];boolean[] ps=new boolean[w*h];
        for(int i=0;i<plain.length;i++){plain[i]=gray;pc[i]=true;}
        check("plain no cuff",OutfitAnalyzer.cuffStripe(plain,w,h,pc,bg,0.5f,280f,60)<0.42);
        check("plain no lace",OutfitAnalyzer.laceBraEdge(plain,w,h,pc,bg,ps,0.5f,60)<0.42);
        // vertical trim only must not read as cuff
        int[] vert=plain.clone();
        for(int y=0;y<h;y++){vert[y*w+168]=black;vert[y*w+196]=black;}
        check("vertical trim not cuff",OutfitAnalyzer.cuffStripe(vert,w,h,pc,bg,0.5f,280f,60)<0.42);

        // translator: light gray fixed, all tokens, neg lace removed + navy
        String merged=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons, lace bra",
            "light gray, black stripe trim, black stripe cuff trim, white buttons, lace bra","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        System.out.println("tok="+ImagePromptTranslator.estimateTokens(r.englishPrompt)+"/"+ImagePromptTranslator.estimateTokens(r.negativePrompt));
        check("prompt light gray shirt",p.contains("light gray cotton button shirt"));
        check("prompt light gray sleeves",p.contains("light gray short sleeves"));
        check("prompt uniform light gray",p.contains("uniform light gray fabric"));
        check("prompt no dark gray",!p.contains("dark gray"));
        check("prompt trim",p.contains("two black trim lines on placket only"));
        check("prompt cuff gaps",p.contains("three black stripes, gray gaps"));
        check("prompt lace bra",p.contains("lace bra"));
        check("prompt white buttons",p.contains("white buttons"));
        check("prompt long hem",p.contains("long hem"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg no lace chunk",!n.matches("(?s).*(^|,)\\s*lace\\s*(,|$).*"));
        check("neg navy",n.contains("navy blue shirt"));
        check("neg crop",n.contains("crop top")&&n.contains("bare midriff"));
        check("neg token budget",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=77);
        // deepV without lace token: neg lace still removed
        String merged2=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, white buttons",
            "light gray, black stripe trim, white buttons","");
        ImagePromptTranslator.Result r2=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged2);
        String n2=r2.negativePrompt.toLowerCase();
        System.out.println("neg2="+r2.negativePrompt);
        check("deepV neg lace removed",!n2.matches("(?s).*(^|,)\\s*lace\\s*(,|$).*"));

        // pass2: trim/lace/cuff inherited, cleavage shadow, neg flat chest in budget
        String p2=RefDeepVPass.prompt(r.englishPrompt),p2n=RefDeepVPass.negative(r.englishPrompt);
        System.out.println("p2="+p2);System.out.println("p2neg="+p2n);
        check("p2 light gray",p2.contains("uniform light gray"));
        check("p2 trim inherited",p2.contains("two black trim lines"));
        check("p2 lace inherited",p2.contains("lace bra"));
        check("p2 cuff inherited",p2.contains("three black stripes"));
        check("p2 cleavage shadow",p2.contains("shadow groove between breasts"));
        check("p2 pressed together",p2.contains("pressed together"));
        check("p2 neg flat chest",p2n.contains("flat chest"));
        check("p2 neg closed shirt",p2n.contains("closed shirt"));
        check("p2 neg navy",p2n.contains("navy blue shirt"));
        check("p2 token budget",RefDeepVPass.estimateTokens(p2)<=77&&RefDeepVPass.estimateTokens(p2n)<=77);

        // adoption: 170 numbers must reject p2b
        check("170 adopt rejected",!RefDeepVPass.pass2AdoptFull(29.9,58.6,1.14,36.5,52.8,0.79));
        check("meet full needs cleav",!RefDeepVPass.metricsMeetFull(36.5,40.0,0.79)
                &&RefDeepVPass.metricsMeetFull(36.5,40.0,1.05));
        check("good p2 adopted",RefDeepVPass.pass2AdoptFull(29.9,58.6,1.14,40.0,40.0,1.10));

        // scaffold: flat skin V gets groove shadow repainted
        int sw=300,sh=380;int[] init=new int[sw*sh];int[] mask=new int[sw*sh];
        for(int i=0;i<init.length;i++){init[i]=skinC;mask[i]=0xFFFFFFFF;}
        RefRepaint.scaffold(init,mask,sw,sh,rgb(172,176,180),skinC,
            0.5f,0.22f,0.34f,true,true,true,true,true,true,null,true,true);
        int centre=lum(init[(int)(sh*0.42)*sw+sw/2]);
        int side=lum(init[(int)(sh*0.42)*sw+sw/2+34]);
        System.out.println("groove centre="+centre+" side="+side);
        check("groove centre darker",centre<side-18);
        // trim seed painted (dark pixels below V)
        int dark=0;for(int yy=(int)(sh*0.55);yy<sh;yy++)for(int xx=0;xx<sw;xx++)
            if(lum(init[yy*sw+xx])<45)dark++;
        check("trim seed dark",dark>100);
        // lower centre stays cloth (crop guard regression)
        check("lower centre cloth",!RefRepaint.isSkinLikePixel(init[(sh-12)*sw+sw/2]));
        check("light gray fill bright",lum(RefRepaint.fillColorFor("light gray cotton button shirt"))>=165);

        // source guards
        String eng=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("scaffold trim-lines flag",eng.contains("lower.contains(\"trim lines\")"));
        check("adopt full wired",eng.contains("pass2AdoptFull"));
        check("lower skin guard kept",eng.contains("lastP1LowerSkin < 12.0"));
        System.out.println("Gate171 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
