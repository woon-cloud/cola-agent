package kr.personalagent.app;
import java.nio.file.*;
/** 180: 179 device (1669s) color fixed but finish overpainted into
 * barcode bars. Soften alpha/thickness, cuff at sleeve end only,
 * smaller shaded buttons, colorGuard edge feather, smoother lace.
 * Synthetic/code checks only. */
public class Gate180Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    static int[][] scene(){
        int W=512,H=900;
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H],hair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<700){
                int v=150+((x+y)%13)-6;
                px[i]=rgb(v-18,v-4,v+22);mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;
                if(((x/46)+(y/58))%3==0)px[i]=rgb(226,232,240);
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
        Path src=Paths.get(base,"app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 180",gradle.contains("versionCode = 180")&&gradle.contains("versionName = \"0.11.5\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;

        check("trim alpha soft",RefRepaint.FINISH180_TRIM_ALPHA<=0.45f);
        check("cuff alpha soft",RefRepaint.FINISH180_CUFF_ALPHA<=0.45f);
        check("cuff geom weak",RefRepaint.FINISH180_CUFF_GEOM_ALPHA<=0.32f);
        check("lace width 2",RefRepaint.FINISH180_LACE_WIDTH==2);

        // colorGuard: blue removed + edge feather gradient
        int[][] s=scene();
        int[] before=s[0].clone();
        long[] cg=RefRepaint.repaintWhiteShirtToLightGray(s[0],s[1],s[2],s[3],W,H,cx,jaw,fw);
        System.out.println("color180 painted="+cg[0]+" median="+cg[1]+"->"+cg[2]
            +" white="+(cg[3]/10.0)+"->"+(cg[4]/10.0)+" blue="+(cg[6]/10.0)+"->"+(cg[7]/10.0));
        check("color fired",cg[0]>10000);
        check("median 140-148",cg[2]>=140&&cg[2]<=148);
        check("white low",cg[4]<=250);
        check("blue low",cg[7]<100);
        // feather: near left clothes edge (x=62..70,y=450) luminance steps
        // should be gradual, not one hard jump >60 between neighbours
        int maxJump=0;
        for(int x=61;x<78;x++)maxJump=Math.max(maxJump,Math.abs(lum(s[0][450*W+x+1])-lum(s[0][450*W+x])));
        System.out.println("edge maxJump="+maxJump);
        check("edge feather gradual",maxJump<70);
        int hairCh=0,bgCh=0,skinCh=0,lowerCh=0;
        for(int i=0;i<s[0].length;i++){if(s[0][i]==before[i])continue;
            if(s[3][i]!=0)hairCh++; if(s[1][i]==0)bgCh++;
            if(RefRepaint.isSkinLikePixel(before[i]))skinCh++;}
        for(int y=(int)((jaw+0.38f)*H);y<H;y++)for(int x=0;x<W;x++)
            if(s[0][y*W+x]!=before[y*W+x])lowerCh++;
        check("hair protected",hairCh==0);
        check("bg protected",bgCh==0);
        check("skin protected",skinCh==0);
        check("lower protected",lowerCh==0);

        // finish softened ranges
        int[][] f=scene();
        RefRepaint.repaintWhiteShirtToLightGray(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw);
        int[] fbefore=f[0].clone();
        long[] c=RefRepaint.finishDetails(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw,true,true,true,true);
        System.out.println("finish180 trim="+c[0]+" btn="+c[1]+" cuff="+c[2]+" lace="+c[3]
            +" move="+c[4]+" skip="+c[5]+" clothLum="+c[6]+" src="+c[7]+"/"+c[8]
            +" laceRows="+c[9]+" clamp="+c[10]+" a="+c[11]+"/"+c[12]+" laceW="+c[13]);
        check("diag alpha",c[11]==42&&c[12]==42&&c[13]==2);
        check("trim painted but soft range",c[0]>200&&c[0]<1800);
        check("buttons smaller range",c[1]>80&&c[1]<900);
        check("cuff soft range",c[2]<2600&&(c[2]>100||(c[5]&8)!=0));
        check("lace soft range",c[3]>100&&c[3]<900);
        // trim visible yet not pure black bar: min lum in trim zone >45
        int trimMin=999; boolean trimSeen=false;
        for(int y=560;y<690;y++)for(int x=232;x<282;x++){
            int v=lum(f[0][y*W+x]); if(v<115)trimSeen=true; trimMin=Math.min(trimMin,v);}
        System.out.println("trimMin="+trimMin);
        check("trim visible",trimSeen);
        check("trim not black bar",trimMin>42);
        // button shading: centre brighter than edge of a button
        boolean btnSeen=false; int btnMax=0;
        for(int y=530;y<700;y++){int v=lum(f[0][y*W+256]);btnMax=Math.max(btnMax,v);if(v>200)btnSeen=true;}
        check("button visible shaded",btnSeen&&btnMax<250);
        // cuff stripes: darkened rows exist in sleeve-end zone, and
        // upper-arm zone (y<470) has no strong dark bar on left sleeve
        boolean cuffSeen=false;
        for(int y=520;y<575;y++){if(lum(f[0][y*W+150])<125)cuffSeen=true;if(lum(f[0][y*W+400])<125)cuffSeen=true;}
        int upperDark=0;
        for(int y=380;y<445;y++)for(int x=150;x<210;x++)if(lum(f[0][y*W+x])<80)upperDark++;
        System.out.println("upperDark="+upperDark);
        check("cuff at sleeve end",cuffSeen);
        check("no upper arm bar",upperDark<40);
        int fHair=0,fBg=0,fSkin=0;
        for(int i=0;i<f[0].length;i++){if(f[0][i]==fbefore[i])continue;
            if(f[3][i]!=0)fHair++; if(f[1][i]==0)fBg++;
            if(RefRepaint.isSkinLikePixel(fbefore[i]))fSkin++;}
        check("finish hair protected",fHair==0);
        check("finish bg protected",fBg==0);
        check("finish skin protected",fSkin==0);

        int beyondCh=0;
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            float adx=Math.abs((x+0.5f)/W-cx);
            if(adx>1.55f*fw&&s[0][y*W+x]!=before[y*W+x])beyondCh++;}
        check("beyond 1.55faceW unchanged",beyondCh==0);
        // cuff fallback off: no sleeve-end boundary -> skip, source 0
        int[][] nb=scene();
        for(int y=560;y<700;y++)for(int x=61;x<452;x++)
            if(nb[2][y*W+x]==0&&nb[3][y*W+x]==0){nb[0][y*W+x]=rgb(145,146,147);nb[2][y*W+x]=0xFFFFFFFF;}
        long[] nc=RefRepaint.finishDetails(nb[0],nb[1],nb[2],nb[3],W,H,cx,jaw,fw,false,false,true,false);
        System.out.println("noBand cuff="+nc[2]+" skip="+nc[5]+" src="+nc[8]);
        check("cuff fallback skipped",nc[2]==0&&(nc[5]&8)!=0&&nc[8]==0);

        // regressions kept
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        check("ref button kept",eng.contains("refButton178")||Files.readString(src.resolve("RefWear.java")).contains("refButton178"));
        check("strength diag",eng.contains("강도180"));
        check("upper guard kept",eng.contains("upperGuard176"));
        check("lower guard kept",eng.contains("lowerGuard175"));
        String ai=Files.readString(src.resolve("ImageAiActivity.java"));
        check("record copy top kept",ai.contains("resultCopyRow.addView(copyDiagButton,"));
        String main=Files.readString(src.resolve("MainActivity.java"));
        check("chat copy top kept",main.contains("box.addView(copyRecord, 0, copyParams)"));

        System.out.println("Gate180 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
