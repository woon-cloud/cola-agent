package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
/** 186: girlfriend-name extraction false-positive guard. Synthetic/code checks only. */
public class Gate186Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    static String from(String... lines){return LocalTools.girlfriendNameFromMemories(Arrays.asList(lines));}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path root=Paths.get(base);
        Path src=root.resolve("app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(root.resolve("app/build.gradle.kts"));
        check("version 186",gradle.contains("versionCode = 186")&&gradle.contains("versionName = \"0.11.11\""));
        // 185 device failure: question verb must never become the name
        check("question verb not name",from("사용자: 내 이름이랑 여자친구 이름 알려줘")==null);
        check("question what not name",from("여자친구 이름이 뭐야")==null);
        check("question remember not name",from("여자친구 이름 기억해?")==null);
        check("question who not name",from("여자친구 이름은 누구야")==null);
        // Pickle probes from 185 review
        check("student not name",from("여자친구는 학생이에요")==null);
        check("our princess not name",from("우리 공주는 예뻐")==null);
        check("loving princess not name",from("사랑하는 공주는 항상 예뻐")==null);
        // poisoned agent claim is not evidence
        check("agent claim ignored",from("콜라: 여자친구 이름은 알려줘이에요.")==null);
        check("agent claim ignored 2",from("콜라: 네, 기억해요. 여자친구 이름은 가나다예요.")==null);
        // explicit declarative records still work (synthetic names)
        check("explicit statement", "가나다".equals(from("여자친구 이름은 가나다예요")));
        check("explicit colon", "라마바".equals(from("여자친구 이름: 라마바")));
        check("explicit short", "가나".equals(from("여친 이름은 가나야")));
        check("princess explicit", "가나다".equals(from("내 공주 이름은 가나다")));
        check("is girlfriend", "가나다".equals(from("가나다는 내 여자친구야")));
        check("question then record", "가나다".equals(from(
            "사용자: 여자친구 이름 알려줘","여자친구 이름은 가나다")));
        // user-provided name saving structure
        check("statement extracted","가나다".equals(LocalTools.girlfriendNameStatement("여자친구 이름은 가나다야")));
        check("statement question null",LocalTools.girlfriendNameStatement("여자친구 이름은 뭐야")==null);
        check("bare name","가나다".equals(LocalTools.bareNameReply("가나다")));
        check("bare question word null",LocalTools.bareNameReply("알려줘")==null);
        check("dialogue bare recovery","가나다".equals(LocalTools.girlfriendNameFromRecentDialogue(Arrays.asList(
            "사용자: 여자친구 이름 알려줘",
            "콜라: 여자친구 이름이 제 기억에 없어요, 승운님. 알려주시면 기억해둘게요.",
            "사용자: 가나다"))));
        check("dialogue no context null",LocalTools.girlfriendNameFromRecentDialogue(Arrays.asList(
            "사용자: 가나다"))==null);
        // Pickle blocker 1: negative/unspecified replies must never be saved as a name
        String[] badStatements={"여자친구 이름은 몰라","여자친구 이름은 아직 몰라",
            "여자친구 이름은 없어","여자친구 이름은 몰라요","여자친구 이름은 없어요",
            "여자친구 이름은 생각 안 나","여자친구 이름은 나중에 알려줄게",
            "여자친구 이름은 비밀이야","여자친구 이름은 아직 정하지 않았어",
            "여자친구 이름은 그냥 비밀이야","여자친구 이름은 자주 바꿔",
            "여자친구 이름은 작년에 알았어"};
        boolean badStmtNull=true;
        for(String s:badStatements) if(LocalTools.girlfriendNameStatement(s)!=null) badStmtNull=false;
        check("negative statements not saved",badStmtNull);
        String[] badBare={"몰라","몰라요","모르겠어","없어","없어요","아니야","글쎄",
            "글쎄요","비밀","비밀이야","생각","나중에","패스","노코멘트"};
        boolean badBareNull=true;
        for(String s:badBare) if(LocalTools.bareNameReply(s)!=null) badBareNull=false;
        check("negative bare replies not saved",badBareNull);
        check("dialogue negative bare null",LocalTools.girlfriendNameFromRecentDialogue(Arrays.asList(
            "콜라: 여자친구 이름이 제 기억에 없어요. 알려주시면 폰 안에만 기억해둘게요.",
            "사용자: 몰라"))==null);
        // Pickle blocker 2 + ending punctuation
        check("reverse plain da","테스트".equals(from("테스트는 내 여자친구다")));
        check("ending bang","가나다".equals(from("여자친구 이름은 가나다야!")));
        check("ending tilde","가나다".equals(from("여자친구 이름은 가나다예요~")));
        check("ending bare bang","가나다".equals(from("여자친구 이름은 가나다!")));
        // question detection narrowed for princess/her
        check("gf question",LocalTools.isGirlfriendNameQuestion("여자친구 이름 알려줘"));
        check("princess name question",LocalTools.isGirlfriendNameQuestion("공주 이름이 뭐야"));
        check("princess memory not question",!LocalTools.isGirlfriendNameQuestion("공주 기억해"));
        // wiring in MainActivity: save on statement, no hardcoding
        String ma=Files.readString(src.resolve("MainActivity.java"));
        check("statement save wired",ma.contains("girlfriendNameStatement(text)")
            &&ma.contains("db.addMemory(\"여자친구 이름은 \" + statedName"));
        check("bare save wired",ma.contains("bareNameReply(text)")
            &&ma.contains("db.addMemory(\"여자친구 이름은 \" + bareName"));
        check("dialogue recovery wired",ma.contains("girlfriendNameFromRecentDialogue(recent)"));
        check("unknown answer kept",ma.contains("여자친구 이름은 기억에서 못 찾았어요"));
        String lt=Files.readString(src.resolve("LocalTools.java"));
        check("question guard present",lt.contains("isQuestionLike")&&lt.contains("isPlausibleName"));

        // 186 image: texture-preserving upperGuard (185 flat patch failure)
        {
            int W=400,H=500; int[] px=new int[W*H]; int[] mask=new int[W*H];
            int[] clothes=new int[W*H]; int[] hair=new int[W*H];
            java.util.Random rnd=new java.util.Random(42);
            for(int y=0;y<H;y++)for(int x=0;x<W;x++){int i=y*W+x;
                int lum=28+((x/7+y/11)%2)*22+rnd.nextInt(14); // woven dark texture
                if(x>300)lum=105+(x-300)/4; // gradient boundary zone
                px[i]=0xFF000000|(lum<<16)|((lum+2)<<8)|(lum+4);
                mask[i]=0xFFFFFFFF; clothes[i]=0xFFFFFFFF;
            }
            int[] before=px.clone();
            long[] c=RefRepaint.repaintUpperDark(px,mask,clothes,hair,W,H,
                0.5f,0.20f,0.30f,RefRepaint.fillColorFor("gray shirt"),
                0xFFD4B09A,true,false);
            java.util.List<Integer> lums=new java.util.ArrayList<>();
            double mean=0; int n=0;
            for(int y=180;y<420;y++)for(int x=60;x<280;x++){
                int v=(px[y*W+x]>>8)&0xFF; lums.add(v); mean+=v; n++;}
            mean/=n; double var=0; for(int v:lums)var+=(v-mean)*(v-mean);
            double sd=Math.sqrt(var/n);
            java.util.Collections.sort(lums); int med=lums.get(lums.size()/2);
            System.out.println("upper186 painted="+c[0]+" darkPct="+(c[2]/10.0)
                +" median="+med+" textureSd="+String.format("%.1f",sd));
            check("upper186 fires",c[0]>20000);
            check("upper186 median light gray",med>=118&&med<=162);
            check("upper186 texture preserved",sd>=8.0);
            // boundary: adjacent column mean step in gradient zone stays small
            double maxStep=0;
            for(int x=295;x<395;x++){double aa=0,bb=0;int m=0;
                for(int y=200;y<400;y+=4){aa+=(px[y*W+x]>>8)&0xFF;bb+=(px[y*W+x+1]>>8)&0xFF;m++;}
                maxStep=Math.max(maxStep,Math.abs(bb/m-aa/m));}
            System.out.println("upper186 maxBoundaryStep="+String.format("%.1f",maxStep));
            check("upper186 no hard boundary",maxStep<14.0);
            check("texture lum detail kept",
                RefRepaint.texturePreservingLum186(70,45,140)
                -RefRepaint.texturePreservingLum186(30,45,140)>=30);
        }
        System.out.println("Gate186 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
