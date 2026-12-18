package kr.personalagent.app;
import java.nio.file.*;
/** 182 correction: originals are selfie arm-forward + cup in other
 * hand (zip-up / off-shoulder), never crossed arms. 180 crossed
 * arms were generation collapse. Synthetic/code checks only. */
public class Gate182Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static int rgb(int r,int g,int b){return 0xFF000000|(r<<16)|(g<<8)|b;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path src=Paths.get(base,"app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 182",gradle.contains("versionCode = 182")&&gradle.contains("versionName = \"0.11.7\""));
        int W=512,H=900; float cx=0.5f,jaw=0.36f,fw=0.34f;

        // protect182: all body skin except central chest core removed
        boolean[] body=new boolean[W*H],chosen=new boolean[W*H],eff=new boolean[W*H];
        for(int i=0;i<W*H;i++){chosen[i]=true;eff[i]=true;}
        // forward selfie arm bottom-left skin
        for(int y=650;y<820;y++)for(int x=40;x<190;x++)body[y*W+x]=true;
        // cup hand right skin
        for(int y=540;y<650;y++)for(int x=360;x<450;x++)body[y*W+x]=true;
        // neck/shoulder skin
        for(int y=330;y<430;y++)for(int x=330;x<400;x++)body[y*W+x]=true;
        // central chest core skin (V area) kept
        for(int y=360;y<500;y++)for(int x=235;x<280;x++)body[y*W+x]=true;
        long removed=ClothesFallback.protectFallback182(chosen,eff,body,W,H,cx,fw,jaw);
        System.out.println("protect182 removed="+removed);
        check("forward arm removed",!chosen[730*W+100]&&!eff[730*W+100]);
        check("cup hand removed",!chosen[590*W+400]);
        check("neck skin removed",!chosen[380*W+360]);
        check("chest core kept",chosen[430*W+256]);
        check("non-skin torso kept",chosen[600*W+256]);

        // scaffold fallback: no forearm skin zone, original skin preserved
        int[] px=new int[W*H],mask=new int[W*H],clothes=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
            px[i]=rgb(30,30,34);
            if(x>60&&x<452&&y>300&&y<760){mask[i]=0xFFFFFFFF;clothes[i]=0xFFFFFFFF;}
            if(y>=650&&y<760&&x>40&&x<200)px[i]=rgb(228,184,158); // forward arm
            if(y>=540&&y<650&&x>=360&&x<450)px[i]=rgb(228,184,158); // cup hand
        }
        int[] before=px.clone();
        long[] sc=RefRepaint.scaffold(px,mask,W,H,rgb(128,132,136),rgb(222,184,158),
            cx,jaw,fw,true,true,true,true,true,true,clothes,false,true,true);
        System.out.println("scaffold fallback V="+sc[1]+" forearm="+sc[2]+" skinKept="+sc[4]);
        check("fallback forearm zone zero",sc[2]==0);
        check("forward arm pixel unchanged",px[700*W+100]==before[700*W+100]);
        check("cup hand pixel unchanged",px[590*W+400]==before[590*W+400]);
        check("fallback V still seeded",sc[1]>0);

        // prompt/negative 182
        String p="gray cotton button shirt, gray short sleeves, bare forearms, deep plunging V-neckline";
        check("bare forearms removed",!RefRepaint.prompt182(p,true).contains("bare forearms"));
        check("normal prompt unchanged",RefRepaint.prompt182(p,false).equals(p));
        String n=RefRepaint.negative182("long sleeves, white shirt",true);
        check("crossed arms neg first",n.startsWith("crossed arms"));
        check("normal neg unchanged",RefRepaint.negative182("long sleeves",false).equals("long sleeves"));

        // wiring + pose diag + regressions
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        String seg=Files.readString(src.resolve("AutoSegmentation.java"));
        check("prompt182 wired",eng.contains("prompt182")&&eng.contains("negative182"));
        check("protect182 wired",seg.contains("protectFallback182"));
        check("pose182 diag",seg.contains("pose182[")&&seg.contains("fallbackProtect182=제거"));
        check("prop guard kept",eng.contains("propGuard181"));
        check("vopen cap kept",Files.readString(src.resolve("RefDeepVPass.java")).contains("pass2Adopt181"));
        check("ref button kept",Files.readString(src.resolve("RefWear.java")).contains("refButton178"));
        String ai=Files.readString(src.resolve("ImageAiActivity.java"));
        check("record copy top kept",ai.contains("resultCopyRow.addView(copyDiagButton,"));
        System.out.println("Gate182 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
