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
        check("garment first",pos.startsWith("medium gray cotton button shirt, short sleeves"));
        check("shoulder seam no bare arms",pos.contains("shoulder seam on shoulders")&&pos.contains("shirt over shoulders")&&!pos.contains("bare arms")&&!pos.contains("covered shoulders"));
        check("collar buttons stripe cleavage",pos.contains("open collar")&&pos.contains("white buttons")
            &&pos.contains("double black stripe trim")&&pos.contains("visible cleavage"));
        check("lace restored no person/detail",pos.contains("thin lace neckline edge")&&!pos.contains("person")
            &&!pos.contains("button placket")&&!pos.contains("unbuttoned"));
        check("neg no standalone lace",!neg.matches("(?s)(^|.*, )lace(,.*|$)"));
        check("pos compact <=58 tok est",ImagePromptTranslator.estimateTokens(pos)<=58);
        check("gray shirt token <=6",pos.indexOf("gray cotton button shirt")>=0&&pos.indexOf("gray cotton button shirt")<=8);
        check("neg black off-shoulder priority",neg.contains("black fabric")&&neg.contains("black top")
            &&neg.contains("black sleeves")&&neg.contains("off-shoulder")&&neg.contains("strapless")
            &&neg.contains("one shoulder")&&neg.contains("long sleeves"));
        // long sleeves is first item after the 5-item lower-body guard
        check("neg long sleeves first after guard",neg.indexOf("long sleeves")>=0
            &&neg.substring(0,neg.indexOf("long sleeves")).split(",").length<=6);
        check("neg within budget est",ImagePromptTranslator.estimateTokens(neg)<=77);
        String p2=RefDeepVPass.prompt(pos), p2neg=RefDeepVPass.negative(pos);
        System.out.println("p2="+p2); System.out.println("p2neg="+p2neg);
        check("p2 garment first",p2.startsWith("medium gray cotton button shirt"));
        check("p2neg long black off-shoulder",p2neg.startsWith("long sleeves")
            &&p2neg.contains("black fabric")&&p2neg.contains("off-shoulder")&&p2neg.contains("strapless"));
        check("band widened",RefDeepVPass.BAND_HALF_TOP_FACEW>=0.38f
            &&RefDeepVPass.BAND_HALF_BOTTOM_FACEW>=0.42f&&RefDeepVPass.PASS2_STRENGTH>=0.90f);
        check("strength floor cfg 8.5",RefDeepVPass.REF_STRENGTH_FLOOR>=0.98f&&RefDeepVPass.REF_CFG==8.5f);
        check("band top offset <=0.04",RefDeepVPass.BAND_TOP_OFFSET<=0.04f);
        check("halfTop >=0.36faceW",RefDeepVPass.BAND_HALF_TOP_FACEW>=0.36f);
        check("corridor top <=jaw+0.03",RefDeepVPass.CORRIDOR_TOP_OFFSET<=0.03f);
        // collar band jaw+0.02..+0.08 vs pass2 band top: vertical coverage
        double collarCov=(0.08-RefDeepVPass.BAND_TOP_OFFSET)/(0.08-0.02)*100;
        System.out.printf("collarBandCovEst=%.1f%%%n",collarCov);
        check("collar band coverage >=60%",collarCov>=60);
        check("p2 lace preserved",p2.contains("thin lace neckline edge"));
        check("armGarment collar row open",RefDeepVPass.armGarmentPixel(0.75f,0.45f,0.5f,0.40f,20,20,25));
        // color/sleeve preservation flows
        String dark=ImagePromptTranslator.translate(null,ins,true,null,
            "dark gray shirt, short sleeves, black stripe trim, deep plunging V-neckline, visible cleavage").englishPrompt;
        check("dark gray to medium gray cotton (163 pickle)",dark.startsWith("medium gray cotton button shirt")
            &&"medium gray".equals(RefDeepVPass.garmentColor(dark)));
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
            check("form "+form+" garment first short",fp.startsWith("medium gray cotton button shirt, short sleeves"));
        }
        System.out.printf("total=%d fail=%d%n",total,fail);
        if(fail!=0)System.exit(1);
    }
}
