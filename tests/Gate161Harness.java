import kr.personalagent.app.ImagePromptTranslator;
import kr.personalagent.app.OutfitPrompt;
import kr.personalagent.app.RefDeepVPass;
/** 161: 160 device (cleavage open, long sleeve + wrong color remained).
 *  Pickle 21:50 flow regressions: plural trigger, shirt-collar color
 *  contamination, long-sleeve reference converted to short.
 *  Translator flow checks run the real translate() with minimal stubs
 *  (tests/stubs). Expected: total=46 fail=0 */
public class Gate161Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a){
        float fcx=0.55f,jaw=0.42f;
        // arm garment fill: navy long sleeve in mask gap (adx .30, below band)
        check("navy sleeve gap filled",RefDeepVPass.armGarmentPixel(0.25f,0.62f,fcx,jaw,20,35,80));
        check("black forearm filled",RefDeepVPass.armGarmentPixel(0.10f,0.78f,fcx,jaw,25,25,28));
        check("dark torso side filled",RefDeepVPass.armGarmentPixel(0.82f,0.66f,fcx,jaw,30,32,30));
        check("skin excluded",!RefDeepVPass.armGarmentPixel(0.25f,0.62f,fcx,jaw,220,180,150));
        check("green park excluded",!RefDeepVPass.armGarmentPixel(0.15f,0.62f,fcx,jaw,40,90,35));
        check("brown cup excluded",!RefDeepVPass.armGarmentPixel(0.72f,0.70f,fcx,jaw,90,55,30));
        check("bright path excluded",!RefDeepVPass.armGarmentPixel(0.15f,0.62f,fcx,jaw,190,180,160));
        check("above jaw excluded",!RefDeepVPass.armGarmentPixel(0.25f,0.40f,fcx,jaw,20,20,20));
        check("center chest excluded",!RefDeepVPass.armGarmentPixel(0.55f,0.62f,fcx,jaw,20,20,20));
        check("far background excluded",!RefDeepVPass.armGarmentPixel(0.99f,0.62f,0.40f,jaw,20,20,20));
        String p1="light gray fabric, bare forearms, gray shirt, short sleeves, black stripes, deep plunging V-neckline, visible cleavage, lace bra";
        String p2=RefDeepVPass.prompt(p1);
        System.out.println("pass2="+p2);
        check("pass2 light gray front",p2.startsWith("medium gray cotton button shirt"));
        check("pass2 bare forearms",p2.contains("bare forearms")&&!p2.contains("exposed arms"));
        check("pass2 stripe+lace kept",p2.contains("double black stripe trim")&&p2.contains("thin lace neckline edge"));
        check("pass2 collar white buttons",p2.contains("open folded shirt collar")&&p2.contains("white buttons")&&p2.contains("button placket"));
        check("pass2 sleeve cuffs",p2.contains("short sleeve cuffs"));
        check("pass2 lace weakened",!p2.contains("lace bra"));
        check("forearm low filled",RefDeepVPass.armGarmentPixel(0.95f,0.92f,0.55f,0.38f,20,35,80));
        check("band V collar preserved",RefDeepVPass.BAND_TOP_OFFSET<=0.04f&&RefDeepVPass.BAND_HALF_TOP_FACEW<=0.42f); // 162 피클 칼라띠
        check("pass2 strength lowered",RefDeepVPass.PASS2_STRENGTH>=0.82f&&RefDeepVPass.PASS2_STRENGTH<=0.92f); // 162 0.90
        String neg=RefDeepVPass.negative(p1);
        System.out.println("pass2neg="+neg);
        check("pass2 neg color guard",neg.contains("navy sleeves")&&neg.contains("green shirt"));
        check("pass2 neg long sleeves",neg.contains("long sleeves"));
        check("pass2 neg no lace conflict",!neg.matches("(?s).*\\blace\\b.*"));
        check("pass2 neg no closed collar",!neg.contains("closed collar")&&!neg.contains("muddy gray"));
        check("pass2 neg sleeveless bra",neg.contains("sleeveless")&&neg.contains("exposed bra"));
        // 1pass outfit negative: lace chunk exists pre-strip; strip regex used in translator
        OutfitPrompt.Request r=new OutfitPrompt.Request();
        r.instruction="";r.exampleDesc="gray shirt, short sleeves, black stripes, deep plunging V-neckline, visible cleavage, lace bra";
        r.gender="F";r.referenceAsIs=true;r.hasPhoto=true;
        OutfitPrompt.Result res=OutfitPrompt.build(r);
        System.out.println("pos="+res.positive);System.out.println("neg="+res.negative);
        String stripped=res.negative.replaceAll("(?i)(^|,)\\s*lace\\s*(,|$)","$1")
            .replaceAll(",\\s*,",",").replaceAll("^[,\\s]+","").trim();
        check("1pass lace neg stripped",!stripped.matches("(?s)(^|,)\\s*lace\\s*(,|$)"));
        check("1pass long sleeves neg kept",stripped.contains("long sleeves"));
        check("dark gray to medium gray cotton (163 pickle)",RefDeepVPass.prompt("dark gray shirt, short sleeves, deep plunging V-neckline, visible cleavage").startsWith("medium gray cotton"));
        check("gray stripes not black",RefDeepVPass.prompt("gray shirt, short sleeves, gray stripes, deep plunging V-neckline, visible cleavage").contains("double stripe trim"));
        // --- Pickle 21:50 flow regressions (real translator output) ---
        check("trigger plural short sleeves",
            RefDeepVPass.isShortSleeves("person, gray shirt, short sleeves, deep plunging V-neckline, visible cleavage")
            && RefDeepVPass.isShortSleeves("gray top, short sleeves")
            && RefDeepVPass.isShortSleeves("white blouse, short sleeves"));
        check("trigger variants, long excluded",
            RefDeepVPass.isShortSleeves("gray short-sleeved shirt")
            && RefDeepVPass.isShortSleeves("gray half sleeves shirt")
            && !RefDeepVPass.isShortSleeves("gray shirt, long sleeves"));
        String ins="참고옷 그대로 입혀줘";
        String darkPos=ImagePromptTranslator.translate(null,ins,true,null,
            "dark gray shirt, short sleeves, black stripe trim, deep plunging V-neckline, visible cleavage").englishPrompt;
        System.out.println("flowDarkPos="+darkPos);
        System.out.println("flowDarkP2="+RefDeepVPass.prompt(darkPos));
        check("flow dark gray not white",
            "medium gray".equals(RefDeepVPass.garmentColor(darkPos))
            && RefDeepVPass.prompt(darkPos).startsWith("medium gray cotton button shirt"));
        String blackPos=ImagePromptTranslator.translate(null,ins,true,null,
            "black shirt, short sleeves, gray stripes, deep plunging V-neckline, visible cleavage").englishPrompt;
        System.out.println("flowBlackPos="+blackPos);
        System.out.println("flowBlackP2="+RefDeepVPass.prompt(blackPos));
        check("flow black not white",
            "black".equals(RefDeepVPass.garmentColor(blackPos))
            && RefDeepVPass.prompt(blackPos).startsWith("black short-sleeve button shirt"));
        String grayPos=ImagePromptTranslator.translate(null,ins,true,null,
            "gray shirt, short sleeves, black stripes, deep plunging V-neckline, visible cleavage, lace bra").englishPrompt;
        String grayP2=RefDeepVPass.prompt(grayPos);
        System.out.println("flowGrayPos="+grayPos);
        System.out.println("flowGrayP2="+grayP2);
        check("flow gray short cuffs kept",
            grayPos.contains("short sleeve cuffs")
            && grayP2.startsWith("medium gray cotton button shirt"));
        String longPos=ImagePromptTranslator.translate(null,ins,true,null,
            "gray shirt, long sleeves, deep plunging V-neckline, visible cleavage").englishPrompt;
        String longP2=RefDeepVPass.prompt(longPos);
        System.out.println("flowLongPos="+longPos);
        System.out.println("flowLongP2="+longP2);
        check("flow long pos keeps long, no cuffs",
            longPos.contains("long sleeves") && !longPos.contains("short sleeve cuffs"));
        check("flow long p2 stays long",
            longP2.startsWith("medium gray cotton button shirt") && longP2.contains("long sleeves")
            && !longP2.contains("bare forearms") && !longP2.contains("short sleeve cuffs"));
        check("flow long neg keeps sleeves",
            !RefDeepVPass.negative(longPos).contains("long sleeves, t-shirt"));
        int p2Tok=ImagePromptTranslator.estimateTokens(grayP2);
        int cleavTok=ImagePromptTranslator.estimateTokens(
            grayP2.substring(0,grayP2.indexOf("visible cleavage")));
        System.out.println("pass2TokEst="+p2Tok+" cleavageAtEst="+cleavTok);
        check("pass2 total within 77 est",p2Tok<=77 && cleavTok<=77);
        check("white buttons not garment color",
            "navy".equals(RefDeepVPass.garmentColor(
                "open folded shirt collar, white buttons, button placket, person, navy shirt, short sleeves")));
        // --- Pickle 22:44 residual 3 ---
        boolean sleeveForms=true;
        for(String form:new String[]{"short-sleeved","short sleeved","short-sleeves","half sleeves"}){
            String fp="gray shirt, "+form+", deep plunging V-neckline, visible cleavage, lace bra";
            String pp=RefDeepVPass.prompt(fp);
            sleeveForms &= pp.contains("short sleeves") && pp.contains("bare forearms")
                && pp.contains("short sleeve cuffs")
                && RefDeepVPass.negative(fp).contains("long sleeves");
        }
        check("sleeveKind 4 forms unified",sleeveForms);
        check("pass2 worst-case tokens <=77 est",
            ImagePromptTranslator.estimateTokens(grayP2)<=77
            && grayP2.contains("medium gray cotton button shirt")
            && grayP2.contains("open folded shirt collar")
            && grayP2.contains("visible cleavage")
            // 162: 1패스에서 lace 토큰을 빼 오프숄더 유인을 줄였다.
            && !grayP2.contains("lace bra")
            && !grayP2.contains("bright even lighting"));
        // --- Pickle 23:12 / Cue 23:14: full translate->pass2 flow, 4 forms ---
        // OutfitPrompt used to check the literal "short sleeves" only, so
        // these exampleDesc forms lost the body sleeve token and pass2
        // sleeveKind came back empty (no bare forearms/cuffs/long neg).
        for(String form:new String[]{"short-sleeved","short sleeved","short-sleeves","half sleeves"}){
            String fpos=ImagePromptTranslator.translate(null,ins,true,null,
                "gray shirt, "+form+", black stripes, deep plunging V-neckline, visible cleavage, lace bra").englishPrompt;
            String fp2=RefDeepVPass.prompt(fpos);
            System.out.println("flowForm["+form+"]Pos="+fpos);
            System.out.println("flowForm["+form+"]P2="+fp2);
            check("flow form "+form+" body+pass2 sleeves",
                fpos.contains("short sleeves")
                && fp2.contains("short sleeves") && fp2.contains("bare forearms")
                && fp2.contains("short sleeve cuffs")
                && RefDeepVPass.negative(fpos).contains("long sleeves"));
        }
        // Pickle 23:44 residual / Cue 23:52: stripSleeveWords -ed residue
        try{
            java.lang.reflect.Method strip=OutfitPrompt.class.getDeclaredMethod("stripSleeveWords",String.class);
            strip.setAccessible(true);
            check("stripSleeveWords no -ed residue",
                "gray shirt".equals(strip.invoke(null,"gray shirt, short sleeved"))
                && "shirt".equals(strip.invoke(null,"short-sleeved shirt"))
                && "gray shirt".equals(strip.invoke(null,"gray shirt, long sleeved"))
                && "shirt".equals(strip.invoke(null,"long-sleeved shirt"))
                && "gray shirt".equals(strip.invoke(null,"gray shirt, short sleeves")));
        }catch(Exception e){ check("stripSleeveWords no -ed residue",false); }
        check("hairMask pixel excluded",
            RefDeepVPass.hairMaskPixel(0xFFFFFFFF)
            && RefDeepVPass.hairMaskPixel(0xFF210000)
            && !RefDeepVPass.hairMaskPixel(0xFF200000)
            && !RefDeepVPass.hairMaskPixel(0xFF000000));
        System.out.printf("total=%d fail=%d%n",total,fail);
        if(fail!=0)System.exit(1);
    }
}
