import kr.personalagent.app.ImagePromptTranslator;
import kr.personalagent.app.RefDeepVPass;
import kr.personalagent.app.RefRepaint;
/** 164: 163 device fail (white long-sleeve, button columns, no cleavage).
 *  Mechanism: init scaffold layout, dark-gray anchor kept, darker fill,
 *  stripe only from analyzer signal. Synthetic checks only;
 *  not generation quality. */
public class Gate164Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a){
        // color anchor: fill darker than 163 (medium 158->122, dark 96->78)
        int med=RefRepaint.fillColorFor("medium gray cotton button shirt, short sleeves");
        check("fill medium gray darkened", ((med>>16)&0xFF)==122);
        int dark=RefRepaint.fillColorFor("dark gray cotton button shirt, short sleeves");
        check("fill dark gray darkened", ((dark>>16)&0xFF)==78);
        int black=RefRepaint.fillColorFor("black shirt, long sleeves");
        check("fill black stays dark", ((black>>16)&0xFF)<80);
        // dark gray not demoted in pass2 prompt
        String dg="dark gray cotton button shirt, short sleeves, open collar, white buttons, deep plunging V-neckline, visible cleavage";
        String p2=RefDeepVPass.prompt(dg);
        System.out.println("p2 dark="+p2);
        check("p2 keeps dark gray", p2.contains("dark gray") && !p2.contains("medium gray"));
        check("p2 gate opens", RefDeepVPass.gate(true,dg));
        check("p2 neg black guard", RefDeepVPass.negative(dg).contains("black fabric")
            && RefDeepVPass.negative(dg).contains("long sleeves"));
        // stripe only when analyzer signal present
        ImagePromptTranslator.Result noStripe=ImagePromptTranslator.translate(null,
            "참고옷 그대로 입혀줘",true,null,
            "dark gray shirt, short sleeves, deep plunging V-neckline, visible cleavage");
        System.out.println("noStripe pos="+noStripe.englishPrompt);
        check("no stripe invented", !noStripe.englishPrompt.contains("stripe"));
        check("dark gray kept in p1", noStripe.englishPrompt.contains("dark gray"));
        ImagePromptTranslator.Result stripe=ImagePromptTranslator.translate(null,
            "참고옷 그대로 입혀줘",true,null,
            "dark gray shirt, short sleeves, black stripe trim, deep plunging V-neckline, visible cleavage");
        System.out.println("stripe pos="+stripe.englishPrompt);
        check("stripe from signal kept", stripe.englishPrompt.contains("stripe"));
        // scaffold layout on synthetic 100x100, mask = lower 70 rows full width
        int w=100,h=100;
        int[] init=new int[w*h]; int[] mask=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            init[y*w+x]=0xFF101010;
            mask[y*w+x]= y>=30?0xFFFFFFFF:0xFF000000;
        }
        int cloth=dark, skin=RefRepaint.DEFAULT_SKIN;
        long[] c=RefRepaint.scaffold(init,mask,w,h,cloth,skin,0.5f,0.30f,0.34f,true,true,true);
        System.out.println("scaffold counts="+java.util.Arrays.toString(c));
        check("scaffold changed mask area", c[0]==70L*100L);
        check("scaffold V skin painted", c[1]>0);
        check("scaffold forearm skin painted", c[2]>0);
        check("scaffold placket painted", c[3]>0);
        check("scaffold outside mask untouched", init[10*w+50]==0xFF101010);
        check("scaffold V center skin", ((init[35*w+50]>>16)&0xFF)>150);
        check("scaffold torso cloth", init[80*w+50]!=skin);
        check("scaffold forearm edge skin", ((init[90*w+2]>>16)&0xFF)>150);
        // bad geometry -> fallback signal (all zero)
        long[] bad=RefRepaint.scaffold(new int[w*h],mask,w,h,cloth,skin,0.5f,0.3f,0.0f,true,true,true);
        check("scaffold bad geometry zero", bad[0]==0);
        // skin sampling: skin-colored band above jaw
        int[] init2=new int[w*h]; int[] mask2=new int[w*h];
        for(int i=0;i<w*h;i++){init2[i]=0xFFDCB49E;mask2[i]=0xFF000000;}
        int[] s=RefRepaint.sampleSkin(init2,mask2,w,h,0.5f,0.30f,0.34f);
        check("skin sample found", s[1]>=20);
        check("skin sample color near", Math.abs(((s[0]>>16)&0xFF)-220)<=2);
        // retry gate unchanged
        check("retry low delta", RefRepaint.shouldRetry(true,5.0));
        check("retry high delta no", !RefRepaint.shouldRetry(true,60.0));

        // pickle 04:13 cases
        check("p1 bare arms", noStripe.englishPrompt.contains("bare arms"));
        check("p1 no white buttons gray target", !noStripe.englishPrompt.contains("white buttons"));
        check("p2 no collar/buttons/placket/cuffs", !p2.contains("collar")&&!p2.contains("button")&&!p2.contains("placket")&&!p2.contains("cuff"));
        check("p2 has V cleavage color", p2.contains("deep plunging")&&p2.contains("cleavage")&&p2.contains("dark gray"));
        String p2neg=RefDeepVPass.negative(dg);
        System.out.println("p2neg="+p2neg);
        check("p2 neg exposed nipples guard", p2neg.contains("exposed nipples"));
        check("p2 neg lower guard", p2neg.contains("transparent lower body")||p2neg.contains("see-through lower body"));
        check("p2 neg white shirt guard", p2neg.contains("white shirt"));
        // skin pixel unchanged by scaffold
        int[] init3=new int[w*h]; int[] mask3=new int[w*h];
        for(int i=0;i<w*h;i++){init3[i]=0xFFDCB49E;mask3[i]=0xFFFFFFFF;}
        RefRepaint.scaffold(init3,mask3,w,h,cloth,skin,0.5f,0.30f,0.34f,true,true,true);
        check("skin pixels unchanged", init3[80*w+50]==0xFFDCB49E && init3[35*w+50]==0xFFDCB49E);
        System.out.println("Gate164 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
