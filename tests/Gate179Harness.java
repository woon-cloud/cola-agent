package kr.personalagent.app;
import java.nio.file.*;
/** 179: 177 device (1164s) deep V/cleavage/lower0 kept, colorGuard
 * fired 158->145 white 50.4->38.9, finish painted all, but shirt
 * light-blue with white blotches, trim centre moved 72px and broke,
 * buttons scattered dots, cuff stripes/lace invisible. Record copy
 * moved to card top. Synthetic/code checks only. */
public class Gate179Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}

    static int[][] blueScene(){
        int W=512,H=900;
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H],hair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<700){
                // light blue shirt + white blotches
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
        check("version 179",gradle.contains("versionCode = 179")&&gradle.contains("versionName = \"0.11.4\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;

        // (1) blue + white blotches -> neutral light gray
        int[][] s=blueScene();
        int[] px=s[0],mask=s[1],clothes=s[2],hair=s[3];
        for(int y=560;y<650;y++)for(int x=390;x<450;x++){px[y*W+x]=rgb(96,58,34);clothes[y*W+x]=0;}
        int[] before=px.clone();
        long[] cg=RefRepaint.repaintWhiteShirtToLightGray(px,mask,clothes,hair,W,H,cx,jaw,fw);
        System.out.println("color179 painted="+cg[0]+" median="+cg[1]+"->"+cg[2]
            +" white="+(cg[3]/10.0)+"->"+(cg[4]/10.0)+"% blue="+(cg[6]/10.0)+"->"+(cg[7]/10.0)+"%");
        check("color fired",cg[0]>10000);
        check("median 140-148",cg[2]>=140&&cg[2]<=148);
        check("white ratio <=25",cg[4]<=250);
        check("blue ratio drops hard",cg[7]<cg[6]/3);
        int hairCh=0,bgCh=0,skinCh=0,cupCh=0;
        for(int i=0;i<px.length;i++){if(px[i]==before[i])continue;
            if(hair[i]!=0)hairCh++;
            if(mask[i]==0)bgCh++;
            if(RefRepaint.isSkinLikePixel(before[i]))skinCh++;}
        for(int y=560;y<650;y++)for(int x=390;x<450;x++)if(px[y*W+x]!=before[y*W+x])cupCh++;
        System.out.println("protected hair="+hairCh+" bg="+bgCh+" skin="+skinCh+" cup="+cupCh);
        check("hair protected",hairCh==0);
        check("background protected",bgCh==0);
        check("skin protected",skinCh==0);
        check("cup protected",cupCh==0);
        // pickle: rows at/below jaw+0.38 (lower zone) stay untouched
        int lowerCh=0;
        for(int y=(int)((jaw+0.38f)*H);y<H;y++)for(int x=0;x<W;x++)
            if(px[y*W+x]!=before[y*W+x])lowerCh++;
        System.out.println("lower zone changed="+lowerCh);
        check("lower zone protected",lowerCh==0);

        // normal gray stays
        int[][] n=blueScene();
        for(int y=300;y<700;y++)for(int x=61;x<452;x++){
            if(n[2][y*W+x]!=0){int v=145+((x+y)%9)-4;n[0][y*W+x]=rgb(v,v+1,v+2);}}
        long[] ng=RefRepaint.repaintWhiteShirtToLightGray(n[0],n[1],n[2],n[3],W,H,cx,jaw,fw);
        System.out.println("normalGray painted="+ng[0]+" median="+ng[1]+"->"+ng[2]+" blue="+(ng[6]/10.0));
        check("normal gray off",ng[0]==0);

        // (2) offset detected buttons -> centre clamped, trim continuous
        int[][] f=blueScene();
        // neutralize first like real pipeline
        RefRepaint.repaintWhiteShirtToLightGray(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw);
        // scattered bright button blobs far right of centre (72px-ish at 738w)
        for(int by:new int[]{560,620,680})
            for(int y=by-6;y<by+6;y++)for(int x=300;x<312;x++)f[0][y*W+x]=rgb(244,244,241);
        int[] fbefore=f[0].clone();
        long[] c=RefRepaint.finishDetails(f[0],f[1],f[2],f[3],W,H,cx,jaw,fw,true,true,true,true);
        System.out.println("finish179 trim="+c[0]+" btn="+c[1]+" cuff="+c[2]+" lace="+c[3]
            +" move="+c[4]+" skip="+c[5]+" clothLum="+c[6]+" src="+c[7]+"/"+c[8]
            +" laceRows="+c[9]+" clamp="+c[10]);
        check("centre clamp applied",c[10]==1);
        check("centre move limited",Math.abs(c[4])<=16);
        check("trim painted",c[0]>800);
        check("buttons column painted",c[1]>200);
        check("cuff stripes visible px",c[2]>600);
        check("lace visible px",c[3]>500);
        // trim dark near geometry centre, not at offset blob column
        boolean trimNear=false;
        for(int x=246;x<=294;x++)if(lum(f[0][640*W+x])<100)trimNear=true;
        check("trim at geometry",trimNear);
        // button white on centre line somewhere in column
        boolean btnWhite=false;
        for(int y=530;y<700;y++)if(lum(f[0][y*W+256])>215)btnWhite=true;
        check("button on centre line",btnWhite);
        // cuff dark rows on both sleeves
        boolean cuffL=false,cuffR=false;
        for(int y=500;y<580;y++){if(lum(f[0][y*W+120])<100)cuffL=true;if(lum(f[0][y*W+392])<100)cuffR=true;}
        check("cuff left dark",cuffL);
        check("cuff right dark",cuffR);
        // lace contrast
        int laceMin=999,laceMax=-1;
        for(int y=360;y<500;y++){int half=60-((y-330)*60/194);
            for(int d=0;d<=5;d++){int v=lum(f[0][y*W+256+half+d]);
                laceMin=Math.min(laceMin,v);laceMax=Math.max(laceMax,v);}}
        System.out.println("lace lum "+laceMin+".."+laceMax);
        check("lace contrast",laceMin<90&&laceMax>190);
        int fHair=0,fBg=0,fSkin=0;
        for(int i=0;i<f[0].length;i++){if(f[0][i]==fbefore[i])continue;
            if(f[3][i]!=0)fHair++;
            if(f[1][i]==0)fBg++;
            if(RefRepaint.isSkinLikePixel(fbefore[i]))fSkin++;}
        System.out.println("finish protected hair="+fHair+" bg="+fBg+" skin="+fSkin);
        check("finish hair protected",fHair==0);
        check("finish bg protected",fBg==0);
        check("finish skin protected",fSkin==0);

        // (3) record copy on top wiring
        String ai=Files.readString(src.resolve("ImageAiActivity.java"));
        int recRow=ai.indexOf("root.addView(recordRow, recordParams);");
        int statusAdd=ai.indexOf("root.addView(statusView, statusParams);");
        check("imageAI copy above diagnostic",recRow>0&&statusAdd>recRow);
        check("result copy top row",ai.contains("resultCopyRow.addView(copyDiagButton,"));
        check("result copy pill wrap",ai.contains("resultCopyRow.addView(copyDiagButton, new LinearLayout.LayoutParams(")
            &&ai.contains("ViewGroup.LayoutParams.WRAP_CONTENT,\n                ViewGroup.LayoutParams.WRAP_CONTENT));"));
        check("no bottom copy duplicate",!ai.contains("resultRow.addView(copyDiagButton)"));
        String main=Files.readString(src.resolve("MainActivity.java"));
        check("chat card copy at top",main.contains("box.addView(copyRecord, 0, copyParams)"));
        String message="사진 수정을 완성했어요. 1164초 걸렸어요.\n진단: 시작 "
            +"x".repeat(3000)+" · finish173[트림5352] · 꼬리표시179";
        String record=ImageRecordText.format(179,"0.11.4","사진 수정","완료",
            1164,"2026-12-18 07:08:00",message);
        check("record version",record.contains("179 (v0.11.4)"));
        check("record full exact",record.endsWith(message)&&record.contains("꼬리표시179"));
        check("record toast kept",ai.contains("기록을 복사했어요")||main.contains("기록을 복사했어요"));

        // (4) 178 button + guards kept
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        check("178 ref button diag kept",eng.contains("refButton178")||Files.readString(src.resolve("RefWear.java")).contains("refButton178"));
        check("color diag blue ratio",eng.contains("파랑비율"));
        check("finish diag clamp",eng.contains("중심제한"));
        check("upper guard kept",eng.contains("upperGuard176"));
        check("lower guard kept",eng.contains("lowerGuard175"));

        System.out.println("Gate179 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
