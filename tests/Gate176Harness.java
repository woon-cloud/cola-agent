package kr.personalagent.app;
import java.nio.file.*;
/** 176: 175 device (2139s) lower body gone, lowerSkin 0.0, gray shirt
 * bottom + white buttons + deep V, but upper black bra-like top +
 * lace sheer sleeves, no front trim / cuff stripes, horizontal
 * square boundary on chest, finish173 trim0/btn0/cuff0/lace477/skip10.
 * Synthetic/code checks only; not generation quality. */
public class Gate176Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    static int lum(int v){return (((v>>16)&0xFF)*77+((v>>8)&0xFF)*151+(v&0xFF)*28)>>8;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 176",gradle.contains("versionCode = 176")&&gradle.contains("versionName = \"0.11.1\""));

        // (5a) estimateBottom clamp effective at low jaw
        check("bottom cap jaw+0.34",Math.abs(ClothesFallback.estimateBottom(0.527f,0.99f)-0.867f)<0.001f);
        check("bottom floor jaw+0.18",Math.abs(ClothesFallback.estimateBottom(0.527f,0.60f)-0.707f)<0.001f);
        check("bottom low jaw within frame",ClothesFallback.estimateBottom(0.80f,0.99f)<=1f
            &&ClothesFallback.estimateBottom(0.80f,0.10f)>=0.98f-0.001f);
        check("bottom never above jaw+0.05",ClothesFallback.estimateBottom(0.95f,0.10f)>=0.95f);

        // (1) estimate covers shoulders/sleeve caps, no face/hair/lateral skin
        int w=343,h=775;
        boolean[] face=new boolean[w*h],hair=new boolean[w*h],skin=new boolean[w*h];
        float faceCx=0.5f,faceW=0.297f,jawY=0.527f;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            float nx=(x+0.5f)/w,ny=(y+0.5f)/h;
            if(Math.abs(nx-faceCx)<faceW/2&&ny>0.375f&&ny<jawY)face[i]=true;
            if(((nx>0.28f&&nx<0.35f)||(nx>0.65f&&nx<0.72f))&&ny>0.30f&&ny<0.85f)hair[i]=true;
            // lateral arm skin below sleeve, central chest skin
            if(ny>=jawY+0.10f&&(nx<0.16f||nx>0.84f))skin[i]=true;
            if(ny>=jawY&&ny<0.62f&&Math.abs(nx-faceCx)<0.08f)skin[i]=true;
        }
        float bottom=ClothesFallback.estimateBottom(jawY,0.99f);
        boolean[] est=ClothesFallback.estimate(w,h,faceCx,faceW,jawY,bottom,face,hair,skin,skin);
        long estN=0,faceHit=0,hairHit=0,latSkinHit=0,shoulderCover=0,shoulderZone=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            float nx=(x+0.5f)/w,ny=(y+0.5f)/h;
            float adx=Math.abs(nx-faceCx)/faceW;
            // shoulder/sleeve cap zone: adx 0.62..0.95 faceW, jaw+0.03..0.10
            if(adx>=0.62f&&adx<=0.90f&&ny>=jawY+0.05f&&ny<=jawY+0.12f&&!hair[i]&&!skin[i]){
                shoulderZone++; if(est[i])shoulderCover++;}
            if(!est[i])continue; estN++;
            if(face[i])faceHit++; if(hair[i])hairHit++;
            if(skin[i]&&Math.abs(nx-faceCx)>0.30f*faceW)latSkinHit++;
        }
        System.out.println("est="+estN+" shoulderCover="+shoulderCover+"/"+shoulderZone);
        check("estimate covers shoulder caps",shoulderZone>0&&shoulderCover*100>=shoulderZone*85);
        check("no face invasion",faceHit==0);
        check("no hair invasion",hairHit==0);
        check("no lateral arm skin invasion",latSkinHit==0);

        // scaffold: shoulder cap painted gray, cuff seed at sleeve end,
        // forearm skin only below cuff
        int W=512,H=900;
        int[] init=new int[W*H],mask=new int[W*H],clothes=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            init[i]=rgb(28,28,32); // original black long sleeve
            if(x>40&&x<472&&y>320&&y<760){mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;}
        }
        float cx=0.5f,jaw=0.36f,fw=0.34f; float faceH=fw*W/H;
        long[] sc=RefRepaint.scaffold(init,mask,W,H,rgb(128,132,136),rgb(226,182,158),
            cx,jaw,fw,true,true,true,true,true,true,clothes,false,true);
        int shoulderY=Math.round((jaw+0.30f*faceH)*H);
        int shoulderX=Math.round((cx+0.85f*fw)*W);
        int cuffY=Math.round((jaw+0.70f*faceH)*H);
        int foreY=Math.round((jaw+1.60f*faceH)*H);
        int foreX=Math.round((cx+1.05f*fw)*W);
        System.out.println("scaffold changed="+sc[0]+" shoulderLum="+lum(init[shoulderY*W+shoulderX])
            +" cuffLum="+lum(init[cuffY*W+shoulderX])+" fore="+Integer.toHexString(init[foreY*W+foreX]));
        check("scaffold shoulder gray",lum(init[shoulderY*W+shoulderX])>90);
        check("scaffold cuff stripe dark seed",lum(init[cuffY*W+shoulderX])<70);
        check("scaffold forearm skin",RefRepaint.isSkinLikePixel(init[foreY*W+foreX]));

        // (1b) upper dark guard: black bra top + lace sleeves -> gray/skin,
        // hair/background/skin V/trim preserved
        int[] gen=new int[W*H],gmask=new int[W*H],gclothes=new int[W*H],ghair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            gen[i]=rgb(70,130,60); // background
            float nx=(x+0.5f)/W,ny=(y+0.5f)/H;
            float adx=Math.abs(nx-cx)/fw;
            if(x>60&&x<452&&y>320&&y<700){gmask[i]=0xFFFFFFFF;gclothes[i]=0xFFFFFFFF;
                gen[i]=rgb(168,170,174);} // gray shirt bottom
            if(y>=330&&y<560&&adx<1.05f){gen[i]=rgb(30,30,36);} // black bra top
            if(y>=330&&y<640&&adx>=0.78f&&adx<1.20f){gen[i]=rgb(35,33,40);} // lace sleeves to 3/4
            if(y>=340&&y<545&&Math.abs(x-256)<62-((y-340)*62/205)){gen[i]=rgb(226,182,158);} // skin V
            if(y>=560&&(x<130||x>382)&&x>60&&x<452){gen[i]=rgb(226,182,158);} // forearms
            if(x>95&&x<140&&y>300&&y<620){gen[i]=rgb(18,18,22);ghair[i]=0xFFFFFFFF;} // hair strand
            if(Math.abs(Math.abs(x-256)-Math.round(0.070f*fw*W))<=2&&y>=545&&y<690){gen[i]=rgb(30,30,34);} // trim line
        }
        int[] before=gen.clone();
        long[] ug=RefRepaint.repaintUpperDark(gen,gmask,gclothes,ghair,W,H,cx,jaw,fw,
            rgb(128,132,136),rgb(226,182,158),true);
        System.out.println("upperGuard gray="+ug[0]+" skin="+ug[1]+" darkRatio="+(ug[2]/10.0)+"% zone="+ug[3]);
        check("upper guard painted gray",ug[0]>3000);
        check("upper guard sleeve skin",ug[1]>500);
        int braY=430,braX=Math.round((cx+0.45f*fw)*W);
        check("black bra now gray",lum(gen[braY*W+braX])>90);
        int sleeveY=Math.round((jaw+0.80f*faceH)*H);
        check("upper sleeve now gray",lum(gen[sleeveY*W+shoulderX])>90);
        int foreSleeveY=Math.round((jaw+1.35f*faceH)*H);
        check("lower sleeve now skin",RefRepaint.isSkinLikePixel(gen[foreSleeveY*W+shoulderX]));
        int hairChanged=0,bgChanged=0,skinChanged=0,trimChanged=0;
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            if(gen[i]==before[i])continue;
            if(ghair[i]!=0)hairChanged++;
            if(gmask[i]==0)bgChanged++;
            if(RefRepaint.isSkinLikePixel(before[i]))skinChanged++;
        }
        int trimX=256+Math.round(0.070f*fw*W);
        for(int y=560;y<680;y++)if(gen[y*W+trimX]!=before[y*W+trimX])trimChanged++;
        System.out.println("protected hair="+hairChanged+" bg="+bgChanged+" skin="+skinChanged+" trim="+trimChanged);
        check("hair protected",hairChanged==0);
        check("background protected",bgChanged==0);
        check("skin protected",skinChanged==0);
        check("trim line preserved",trimChanged==0);
        // normal gray shirt: guard must not fire
        int[] gen2=before.clone();
        for(int i=0;i<gen2.length;i++)if(lum(gen2[i])<92&&ghair[i]==0)gen2[i]=rgb(168,170,174);
        long[] ug2=RefRepaint.repaintUpperDark(gen2,gmask,gclothes,ghair,W,H,cx,jaw,fw,
            rgb(128,132,136),rgb(226,182,158),true);
        check("guard off on gray shirt",ug2[0]+ug2[1]==0);

        // (2) jaw blend + curved band ramp: no hard horizontal step
        check("jaw blend above=0",RefRepaint.jawBlendFactor(jaw-0.01f,jaw,0.025f)==0f);
        float mid=RefRepaint.jawBlendFactor(jaw+0.0125f,jaw,0.025f);
        check("jaw blend mid smooth",mid>0.3f&&mid<0.7f);
        check("jaw blend below=1",RefRepaint.jawBlendFactor(jaw+0.03f,jaw,0.025f)==1f);
        int[] band=new int[W*H];
        for(int y=300;y<560;y++)for(int x=156;x<356;x++)band[y*W+x]=0xFFFFFFFF;
        RefRepaint.applyCurvedBandRamp(band,W,H,560,256,100,56);
        int centerAlpha=band[545*W+256]&0xFF, edgeAlpha=band[545*W+350]&0xFF;
        int aboveAlpha=band[480*W+256]&0xFF, belowAlpha=band[565*W+256]&0xFF;
        System.out.println("band center="+centerAlpha+" edge="+edgeAlpha+" above="+aboveAlpha+" below="+belowAlpha);
        check("band ramp curved (edge fades earlier)",edgeAlpha<centerAlpha);
        check("band ramp smooth centre",centerAlpha>0&&centerAlpha<255);
        check("band above untouched",aboveAlpha==255);
        check("band below zero",belowAlpha==0);

        // (3) finish with white buttons only (175): trim/buttons/cuff paint
        int[] fgen=new int[W*H],fmask=new int[W*H],fclothes=new int[W*H],fhair=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            fgen[i]=rgb(70,130,60);
            if(x>60&&x<452&&y>300&&y<700){fgen[i]=rgb(168,170,174);fmask[i]=0xFFFFFFFF;fclothes[i]=0xFFFFFFFF;}
            if(y>=330&&y<540&&Math.abs(x-256)<60-((y-330)*60/210)){fgen[i]=rgb(226,182,158);fclothes[i]=0;}
            if(y>=560&&(x<150||x>362)&&x>60&&x<452){fgen[i]=rgb(226,182,158);fclothes[i]=0;}
            // white buttons only, no dark blobs
            if(Math.abs(x-256)<=6&&y>=552&&((y-552)%44)<12&&y<690){fgen[i]=rgb(242,242,239);fclothes[i]=0xFFFFFFFF;}
            if(x>95&&x<140&&y>300&&y<620){fgen[i]=rgb(18,18,22);fhair[i]=0xFFFFFFFF;}
        }
        int[] fbefore=fgen.clone();
        long[] c=RefRepaint.finishDetails(fgen,fmask,fclothes,fhair,W,H,cx,jaw,fw,true,true,true,true);
        System.out.println("finish trim="+c[0]+" btn="+c[1]+" cuff="+c[2]+" lace="+c[3]+" skip="+c[5]+" clothLum="+c[6]);
        check("white-button centre found (no skip2)",(c[5]&2)==0);
        check("trim painted",c[0]>200);
        check("buttons painted",c[1]>40);
        check("cuff painted",c[2]>100);
        int fHairChanged=0,fBgChanged=0,fSkinChanged=0;
        for(int i=0;i<fgen.length;i++){if(fgen[i]==fbefore[i])continue;
            if(fhair[i]!=0)fHairChanged++;
            if(fmask[i]==0)fBgChanged++;
            if(RefRepaint.isSkinLikePixel(fbefore[i]))fSkinChanged++;}
        check("finish hair protected",fHairChanged==0);
        check("finish background protected",fBgChanged==0);
        check("finish skin protected",fSkinChanged==0);

        // (5) prompt/neg: pinstripes/dress back, no striped fabric conflict,
        // black bra/lace sleeves blocked, budgets 71
        String merged=ExampleClothing.mergeDesc(
            "light gray shirt, short sleeves, deep plunging V-neckline, black stripe trim, black stripe cuff trim, white buttons",
            "light gray, black stripe trim, black stripe cuff trim, white buttons","");
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고 옷 그대로 입혀줘",true,"",merged);
        String p=r.englishPrompt.toLowerCase(),n=r.negativePrompt.toLowerCase();
        System.out.println("prompt="+r.englishPrompt);
        System.out.println("neg="+r.negativePrompt);
        check("neg pinstripes+dress",n.contains("pinstripes")&&n.contains("dress"));
        check("neg no striped fabric conflict",!n.contains("striped fabric"));
        check("neg black bra+lace sleeves",n.contains("black bra")&&n.contains("lace sleeves"));
        check("neg sheer top kept",n.contains("sheer top")&&n.contains("lace top")&&n.contains("off-shoulder"));
        check("shirt tokens kept",p.contains("three black stripes")&&p.contains("large white buttons")
            &&p.contains("two black trim lines on placket only"));
        check("prompt token budget",ImagePromptTranslator.estimateTokens(r.englishPrompt)<=77);
        check("neg token budget 71",ImagePromptTranslator.estimateTokens(r.negativePrompt)<=71);
        String p2=RefDeepVPass.prompt(r.englishPrompt).toLowerCase();
        String n2=RefDeepVPass.negative(r.englishPrompt).toLowerCase();
        System.out.println("p2="+p2);
        System.out.println("p2neg="+n2);
        check("p2 neg pinstripes+dress",n2.contains("pinstripes")&&n2.contains("dress"));
        check("p2 neg no striped fabric",!n2.contains("striped fabric"));
        check("p2 neg black bra+sleeveless",n2.contains("black bra")&&n2.contains("sleeveless"));
        check("p2 neg all-black+long sleeves",n2.contains("all-black shirt")&&n2.contains("long sleeves"));
        check("p2 neg budget 71",RefDeepVPass.estimateTokens(n2)<=71);
        check("p2 neg lower guard kept",n2.contains("transparent lower body")&&n2.contains("exposed nipples"));

        // source guards
        String eng=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        check("upper guard wired both paths",eng.contains("applyUpperDarkGuard(composited, src")
            &&eng.contains("applyUpperDarkGuard(composited2, src")&&eng.contains("upperGuard176["));
        check("jaw blend wired",eng.contains("jawBlendFactor(ny, jaw, 0.025f)"));
        check("curved ramp wired",eng.contains("applyCurvedBandRamp"));
        check("lace edge seed wired",eng.contains("lace edge"));
        String seg=Files.readString(Paths.get(base,"app/src/main/java/kr/personalagent/app/AutoSegmentation.java"));
        check("shoulder estimate exception",seg.contains("!effectiveClothes[i]"));
        System.out.println("Gate176 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
