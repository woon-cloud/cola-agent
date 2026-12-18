package kr.personalagent.app;
import java.nio.file.*;
/** 183: 182 normal-seg judgment. Synthetic/code checks only. */
public class Gate183Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path src=Paths.get(base,"app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 183",gradle.contains("versionCode = 183")&&gradle.contains("versionName = \"0.11.8\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;

        // V tip rounded
        check("vHalf top full",Math.abs(RefRepaint.vHalf183(0.17f,0f)-0.17f)<0.001f);
        check("vHalf tip zero",RefRepaint.vHalf183(0.17f,1f)==0f);
        check("vHalf near tip wider than linear",RefRepaint.vHalf183(0.17f,0.8f)>0.17f*0.2f*1.5f);

        // colorGuard sleeve blue/white patch (chroma 65, below old row limit)
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H],hair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(90,140,70); // background
            if(x>70&&x<442&&y>330&&y<780){mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;px[i]=rgb(185,200,228);}
            if(x>=80&&x<190&&y>=560&&y<700)px[i]=rgb(170,195,235); // sleeve patch chroma65
            if(x>=90&&x<170&&y>=580&&y<640)px[i]=rgb(245,248,252); // white patch
            if(x>235&&x<277&&y>330&&y<470)px[i]=rgb(228,184,158); // V skin
            if(x<60&&y>300&&y<700){px[i]=rgb(25,25,28);hair[i]=0xFFFFFFFF;}
        }
        int[] before=px.clone();
        long[] cg=RefRepaint.repaintWhiteShirtToLightGray(px,mask,clothes,hair,W,H,cx,jaw,fw);
        System.out.println("colorGuard painted="+cg[0]+" median "+cg[1]+"->"+cg[2]+" white "+cg[3]+"->"+cg[4]+" blue "+cg[6]+"->"+cg[7]);
        check("colorGuard fired",cg[0]>0);
        check("white ratio <=10pct",cg[4]<=100);
        check("blue ratio zero",cg[7]==0);
        int patch=px[620*W+120];
        check("sleeve patch desaturated",Math.abs((patch&0xFF)-((patch>>16)&0xFF))<=12);
        check("skin unchanged",px[400*W+256]==before[400*W+256]);
        check("hair unchanged",px[500*W+30]==before[500*W+30]);
        check("bg unchanged",px[100*W+30]==before[100*W+30]);

        // finish: gray shirt, V skin, sleeves with skin below, neck dot
        int[] fp=new int[W*H],fm=new int[W*H],fc=new int[W*H],fh=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            fp[i]=rgb(90,140,70);
            boolean torso=x>150&&x<362&&y>330&&y<780;
            boolean sleeveL=x>=70&&x<=150&&y>380&&y<=560;
            boolean sleeveR=x>=362&&x<=442&&y>380&&y<=560;
            if(torso||sleeveL||sleeveR){fm[i]=0xFFFFFFFF;fc[i]=0xFFFFFFFF;fp[i]=rgb(150,152,154);}
            // V skin triangle
            float t=(y-330)/170f;
            if(y>=330&&y<=500&&Math.abs(x-256)<70*(1-t))fp[i]=rgb(228,184,158);
            if(y>560&&y<760&&((x>=70&&x<=150)||(x>=362&&x<=442)))fp[i]=rgb(228,184,158); // arms below sleeves
            if(x<55&&y>300&&y<700){fp[i]=rgb(25,25,28);fh[i]=0xFFFFFFFF;}
        }
        fp[380*W+256]=rgb(130,130,132); // neck gray dot surrounded by skin
        int[] fbefore=fp.clone();
        long[] fin=RefRepaint.finishDetails(fp,fm,fc,fh,W,H,cx,jaw,fw,true,true,true,true,false);
        System.out.println("finish trim="+fin[0]+" btn="+fin[1]+" cuff="+fin[2]+" lace="+fin[3]+" centerShift="+fin[4]+" skip="+fin[5]+" laceRows="+fin[9]);
        check("trim painted",fin[0]>0);
        check("buttons painted",fin[1]>0);
        check("cuff stripes painted",fin[2]>0);
        check("lace painted",fin[3]>0);
        check("neck dot restored to skin",RefRepaint.isSkinLikePixel(fp[380*W+256]));
        check("hair unchanged finish",fp[500*W+30]==fbefore[500*W+30]);
        check("bg unchanged finish",fp[100*W+30]==fbefore[100*W+30]);
        check("arm skin below sleeve unchanged",fp[700*W+110]==fbefore[700*W+110]);

        // prompt fallback keeps short sleeve intent
        String p=RefRepaint.prompt182("gray short sleeves, bare forearms",true);
        check("bare lower arms kept",p.contains("bare lower arms below short sleeves"));
        // wiring regressions
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        check("ref button kept",Files.readString(src.resolve("RefWear.java")).contains("refButton178"));
        check("record copy top kept",Files.readString(src.resolve("ImageAiActivity.java")).contains("resultCopyRow.addView(copyDiagButton,"));
        check("prop guard kept",eng.contains("propGuard181"));
        System.out.println("Gate183 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
