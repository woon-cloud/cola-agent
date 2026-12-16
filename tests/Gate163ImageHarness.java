import kr.personalagent.app.ImagePromptTranslator;
import kr.personalagent.app.RefDeepVPass;
import kr.personalagent.app.RefRepaint;
/** 163: 162 device fail (black long-sleeve crew neck almost unchanged).
 *  Init neutralization inside mask + low-delta retry gate.
 *  Synthetic checks only; not generation quality. */
public class Gate163ImageHarness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a){
        int gray=RefRepaint.fillColorFor("medium gray cotton button shirt, short sleeves, double black stripe trim");
        check("fill light gray not black stripe", ((gray>>16)&0xFF)>150 && ((gray>>8)&0xFF)>150);
        int black=RefRepaint.fillColorFor("black shirt, long sleeves");
        check("fill black shirt dark", ((black>>16)&0xFF)<80);
        int white=RefRepaint.fillColorFor("white blouse, short sleeves");
        check("fill white blouse bright", ((white>>16)&0xFF)>220);
        int none=RefRepaint.fillColorFor("button shirt");
        check("fill no color mid gray", ((none>>16)&0xFF)==160);
        // neutralize only inside mask
        int[] init={0xFF101010,0xFF101010,0xFF101010,0xFF101010};
        int[] mask={0xFFFFFFFF,0xFF000000,0xFF202020,0xFF212121};
        long changed=RefRepaint.neutralize(init,mask,gray);
        check("neutralize count mask>32", changed==2);
        check("neutralize inside filled", init[0]==gray && init[3]==gray);
        check("neutralize outside kept", init[1]==0xFF101010 && init[2]==0xFF101010);
        check("neutralize length mismatch noop", RefRepaint.neutralize(new int[2],new int[3],gray)==0);
        // delta
        int[] src={0xFF000000,0xFF000000};
        int[] gen={0xFFFFFFFF,0xFF000000};
        int[] m={0xFFFFFFFF,0xFFFFFFFF};
        check("delta mean", Math.abs(RefRepaint.maskDelta(src,gen,m)-127.5)<0.01);
        check("delta empty mask -1", RefRepaint.maskDelta(src,gen,new int[]{0,0})==-1);
        check("delta identical 0", RefRepaint.maskDelta(src,src,m)==0);
        // retry gate
        check("retry ref low delta", RefRepaint.shouldRetry(true,5.0));
        check("retry ref threshold edge no", !RefRepaint.shouldRetry(true,RefRepaint.RETRY_DELTA_THRESHOLD));
        check("retry ref high delta no", !RefRepaint.shouldRetry(true,60.0));
        check("retry non-ref no", !RefRepaint.shouldRetry(false,5.0));
        check("retry measure fail no", !RefRepaint.shouldRetry(true,-1));
        check("retry cfg raised", RefRepaint.RETRY_CFG>8.5f);
        check("retry extra steps", RefRepaint.RETRY_EXTRA_STEPS>=4);
        // 163 diagnostic: example=dark_gray_long_sleeves misclassification.
        // Prompt was 11 tokens, pass2 gate all zero. Fallback must revive
        // shirt/short sleeves/collar/buttons/stripe/deep-V + pass2 gate.
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,
            "참고옷 그대로 입혀줘",true,null,"dark_gray_long_sleeves");
        String pos=r.englishPrompt, neg=r.negativePrompt;
        System.out.println("fallback pos="+pos);
        System.out.println("fallback neg="+neg);
        check("fallback refMode", r.referenceAsIs);
        check("fallback garment first light gray shirt", pos.startsWith("medium gray cotton button shirt, short sleeves"));
        check("fallback collar buttons stripe", pos.contains("open collar")&&pos.contains("white buttons")
            &&pos.contains("double black stripe trim")&&pos.contains("short sleeve cuffs"));
        check("fallback deepV cleavage lace", pos.contains("deep plunging V-neckline")
            &&pos.contains("visible cleavage")&&pos.contains("thin lace neckline edge"));
        check("fallback no long sleeves/different outfit", !pos.contains("long sleeves")
            &&!pos.contains("different outfit")&&!pos.contains("dark gray"));
        check("fallback pass2 gate opens", RefDeepVPass.gate(true,pos.toLowerCase(java.util.Locale.ROOT)));
        check("fallback neg black long off-shoulder", neg.contains("long sleeves")
            &&neg.contains("black fabric")&&neg.contains("off-shoulder"));
        check("fallback fill light gray", ((RefRepaint.fillColorFor(pos)>>16)&0xFF)>150);
        // genuine long-sleeve shirt classification must not be overridden
        ImagePromptTranslator.Result r2=ImagePromptTranslator.translate(null,
            "참고옷 그대로 입혀줘",true,null,"black shirt, long sleeves, deep plunging V-neckline, visible cleavage");
        System.out.println("genuine pos="+r2.englishPrompt);
        check("genuine long sleeve kept", r2.englishPrompt.contains("long sleeves")
            &&!r2.englishPrompt.contains("short sleeves"));
        // 피클 01:28 검사 4종
        check("no different outfit in fallback", !pos.contains("different outfit"));
        String merged=RefDeepVPass.fixDemotedExample("dark gray, long sleeves");
        System.out.println("merged="+merged);
        check("mergeDesc no long-sleeves-alone return",
            merged.contains("shirt")&&merged.contains("short sleeves")
            &&!merged.contains("long sleeves"));
        String dgPos="dark gray button shirt, short sleeves, deep plunging V-neckline, visible cleavage";
        check("dark gray gate+p2 black guard",
            RefDeepVPass.gate(true,dgPos)
            && RefDeepVPass.negative(dgPos).contains("black fabric")
            && RefDeepVPass.prompt(dgPos).startsWith("medium gray cotton button shirt"));
        check("isReferenceTop unified cases",
            RefDeepVPass.isReferenceTop("dark_gray_long_sleeves")
            && RefDeepVPass.isReferenceTop("gray shirt, short sleeves")
            && !RefDeepVPass.isReferenceTop("black dress, long sleeves")
            && !RefDeepVPass.isReferenceTop("dark gray, skirt"));
        System.out.println("total="+total+" fail="+fail);
        if(fail>0) System.exit(1);
    }
}
