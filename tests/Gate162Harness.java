import kr.personalagent.app.ImagePromptTranslator;
import kr.personalagent.app.RefDeepVPass;
/** 162: 161 device fail (black long-sleeve off-shoulder, no collar/buttons/
 *  stripes, weak cleavage). Garment-first compact prompt, black/off-shoulder
 *  negative priority, wider pass2 band, strength floor + CFG constants.
 *  Synthetic checks only; not generation quality. */
public class Gate162Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a){
        String ins="참고옷 그대로 입혀줘";
        ImagePromptTranslator.Result r=ImagePromptTranslator.translate(null,ins,true,null,
            "gray shirt, short sleeves, black stripes, deep plunging V-neckline, visible cleavage, lace bra");
        String pos=r.englishPrompt, neg=r.negativePrompt;
        System.out.println("pos="+pos);
        System.out.println("neg="+neg);
        System.out.println("posTokEst="+ImagePromptTranslator.estimateTokens(pos)
            +" negTokEst="+ImagePromptTranslator.estimateTokens(neg));
        check("garment first",pos.startsWith("light gray button shirt, short sleeves"));
        check("covered shoulders bare arms",pos.contains("covered shoulders")&&pos.contains("bare arms"));
        check("collar buttons stripe cleavage",pos.contains("open collar")&&pos.contains("white buttons")
            &&pos.contains("double black stripe trim")&&pos.contains("visible cleavage"));
        check("no lace/person/detail frontload",!pos.contains("lace")&&!pos.contains("person")
            &&!pos.contains("button placket")&&!pos.contains("unbuttoned"));
        check("pos compact <=45 tok est",ImagePromptTranslator.estimateTokens(pos)<=45);
        check("neg black off-shoulder priority",neg.contains("black shirt")&&neg.contains("black sleeves")
            &&neg.contains("off-shoulder")&&neg.contains("long sleeves")
            &&neg.indexOf("black shirt")<neg.indexOf("dress"));
        check("neg within budget est",ImagePromptTranslator.estimateTokens(neg)<=77);
        String p2=RefDeepVPass.prompt(pos), p2neg=RefDeepVPass.negative(pos);
        System.out.println("p2="+p2); System.out.println("p2neg="+p2neg);
        check("p2 garment first",p2.startsWith("light gray cotton button shirt"));
        check("p2neg black off-shoulder long",p2neg.startsWith("black shirt")
            &&p2neg.contains("off-shoulder")&&p2neg.contains("long sleeves"));
        check("band widened",RefDeepVPass.BAND_HALF_TOP_FACEW>=0.38f
            &&RefDeepVPass.BAND_HALF_BOTTOM_FACEW>=0.42f&&RefDeepVPass.PASS2_STRENGTH>=0.90f);
        check("strength floor cfg",RefDeepVPass.REF_STRENGTH_FLOOR>=0.98f&&RefDeepVPass.REF_CFG>=10.0f);
        // color/sleeve preservation flows
        String dark=ImagePromptTranslator.translate(null,ins,true,null,
            "dark gray shirt, short sleeves, black stripe trim, deep plunging V-neckline, visible cleavage").englishPrompt;
        check("dark gray preserved",dark.startsWith("dark gray button shirt")
            &&"dark gray".equals(RefDeepVPass.garmentColor(dark)));
        String black=ImagePromptTranslator.translate(null,ins,true,null,
            "black shirt, short sleeves, gray stripes, deep plunging V-neckline, visible cleavage").englishPrompt;
        check("black preserved",black.startsWith("black button shirt")
            &&black.contains("double gray stripe trim"));
        String lng=ImagePromptTranslator.translate(null,ins,true,null,
            "gray shirt, long sleeves, deep plunging V-neckline, visible cleavage").englishPrompt;
        check("long preserved no bare arms",lng.contains("long sleeves")
            &&!lng.contains("bare arms")&&!lng.contains("short sleeve cuffs"));
        for(String form:new String[]{"short-sleeved","short sleeved","short-sleeves","half sleeves"}){
            String fp=ImagePromptTranslator.translate(null,ins,true,null,
                "gray shirt, "+form+", black stripes, deep plunging V-neckline, visible cleavage, lace bra").englishPrompt;
            check("form "+form+" garment first short",fp.startsWith("light gray button shirt, short sleeves"));
        }
        System.out.printf("total=%d fail=%d%n",total,fail);
        if(fail!=0)System.exit(1);
    }
}
