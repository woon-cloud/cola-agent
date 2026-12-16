import kr.personalagent.app.OutfitPrompt;
import kr.personalagent.app.RefDeepVPass;

/** 160: 159 device failure (closed long sleeve, no cleavage) fixes.
 *  Expected: total=16 fail=0 */
public class Gate160Harness {
    static int fail = 0, total = 0;
    static void check(String name, boolean ok) {
        total++;
        System.out.println(name + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
    }
    static String pos(String example) {
        OutfitPrompt.Request r = new OutfitPrompt.Request();
        r.instruction = ""; r.exampleDesc = example; r.gender = "F";
        r.referenceAsIs = true; r.hasPhoto = true;
        return OutfitPrompt.build(r).positive;
    }
    public static void main(String[] args) {
        check("gate top noun opens", RefDeepVPass.gate(true,
                "woman, gray top, short sleeves, deep plunging V-neckline, visible cleavage"));
        check("gate short sleeves only opens", RefDeepVPass.gate(true,
                "gray short sleeves, deep plunging V-neckline, visible cleavage"));
        check("gate t-shirt still closed", !RefDeepVPass.gate(true,
                "gray t-shirt, deep plunging V-neckline, visible cleavage"));
        check("gateDiag names missing deepV",
                RefDeepVPass.gateDiag(true, "gray shirt, visible cleavage")
                        .contains("deepV=0"));
        check("gateDiag all on",
                RefDeepVPass.gateDiag(true,
                        "gray shirt, deep plunging V-neckline, visible cleavage")
                        .equals("ref=1,deepV=1,cleav=1,top=1"));
        check("arm expand long sleeve orig", RefDeepVPass.armExpandOuter(0.9f) == 0.48f);
        check("arm expand middle", RefDeepVPass.armExpandOuter(0.45f) == 0.42f);
        check("arm no expand bare orig", RefDeepVPass.armExpandOuter(0.1f) == -1f);
        check("pass2 strength raised", RefDeepVPass.PASS2_STRENGTH >= 0.82f); // 161 피클: 0.92->0.86 칼라 보존
        check("pass2 band deeper", RefDeepVPass.BAND_BOTTOM_OFFSET >= 0.34f
                && RefDeepVPass.PASS2_STEPS >= 20);
        // Pickle 20:30: colorFrom picked black (COLORS order) over the
        // gray shirt when black stripes were present, splitting pass1
        // (black) from pass2 (gray). Garment-adjacent color must win.
        check("color gray shirt black stripes", pos(
                "gray shirt, short sleeves, black stripes, deep plunging V-neckline, visible cleavage, lace bra")
                .contains("gray shirt"));
        check("color stripes first still gray", pos(
                "black stripes, gray shirt, short sleeves, deep plunging V-neckline, visible cleavage")
                .contains("gray shirt"));
        check("color green background ignored", pos(
                "green background, gray shirt, short sleeves, deep plunging V-neckline, visible cleavage")
                .contains("gray shirt"));
        check("color dark gray kept", pos(
                "dark gray shirt, short sleeves, black stripe trim, deep plunging V-neckline, visible cleavage")
                .contains("dark gray shirt"));
        check("color black shirt gray stripes", pos(
                "black shirt, short sleeves, gray stripes, deep plunging V-neckline, visible cleavage")
                .contains("black shirt"));
        check("color white blouse kept", pos(
                "white blouse, short sleeves, deep plunging V-neckline, visible cleavage")
                .contains("white blouse"));
        System.out.printf("total=%d fail=%d%n", total, fail);
        if (fail != 0) System.exit(1);
    }
}
