import kr.personalagent.app.OutfitPrompt;
import kr.personalagent.app.RefDeepVPass;
/** 161: 160 device (cleavage open, long sleeve + wrong color remained).
 *  Expected: total=28 fail=0 */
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
        check("pass2 light gray front",p2.startsWith("light gray short-sleeve button shirt, light gray cotton fabric"));
        check("pass2 bare forearms",p2.contains("bare forearms")&&!p2.contains("exposed arms"));
        check("pass2 stripe+lace kept",p2.contains("double black stripe trim")&&p2.contains("thin lace edge"));
        check("pass2 collar white buttons",p2.contains("open folded shirt collar")&&p2.contains("white buttons")&&p2.contains("button placket"));
        check("pass2 sleeve cuffs",p2.contains("short sleeve cuffs"));
        check("pass2 lace weakened",!p2.contains("lace bra"));
        check("forearm low filled",RefDeepVPass.armGarmentPixel(0.95f,0.92f,0.55f,0.38f,20,35,80));
        check("band V collar preserved",RefDeepVPass.BAND_TOP_OFFSET>=0.08f&&RefDeepVPass.BAND_HALF_TOP_FACEW<=0.30f);
        check("pass2 strength lowered",RefDeepVPass.PASS2_STRENGTH>=0.82f&&RefDeepVPass.PASS2_STRENGTH<=0.88f);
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
        check("dark gray not lightened",RefDeepVPass.prompt("dark gray shirt, short sleeves, deep plunging V-neckline, visible cleavage").startsWith("dark gray"));
        check("gray stripes not black",RefDeepVPass.prompt("gray shirt, short sleeves, gray stripes, deep plunging V-neckline, visible cleavage").contains("double stripe trim"));
        System.out.printf("total=%d fail=%d%n",total,fail);
        if(fail!=0)System.exit(1);
    }
}
