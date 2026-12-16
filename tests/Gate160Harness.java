import kr.personalagent.app.RefDeepVPass;

/** 160: 159 device failure (closed long sleeve, no cleavage) fixes.
 *  Expected: total=10 fail=0 */
public class Gate160Harness {
    static int fail = 0, total = 0;
    static void check(String name, boolean ok) {
        total++;
        System.out.println(name + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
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
        check("pass2 strength raised", RefDeepVPass.PASS2_STRENGTH >= 0.90f);
        check("pass2 band deeper", RefDeepVPass.BAND_BOTTOM_OFFSET >= 0.34f
                && RefDeepVPass.PASS2_STEPS >= 20);
        System.out.printf("total=%d fail=%d%n", total, fail);
        if (fail != 0) System.exit(1);
    }
}
