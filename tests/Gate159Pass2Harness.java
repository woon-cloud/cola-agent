import kr.personalagent.app.RefDeepVPass;

/**
 * 159 pass2 gate/prompt/negative harness. Runs the actual
 * RefDeepVPass code (no private photos).
 * Expected: total=14 fail=0
 */
public class Gate159Pass2Harness {
    static int fail = 0;
    static void check(String name, boolean ok) {
        System.out.println(name + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
    }
    public static void main(String[] args) {
        String ref = "woman, gray shirt, short sleeves, deep plunging "
                + "V-neckline, visible cleavage, black stripe trim, "
                + "unbuttoned buttons, lace bra trim slightly visible";
        check("gate deepV shirt", RefDeepVPass.gate(true, ref));
        check("gate no deepV closed",
                !RefDeepVPass.gate(true,
                        "gray shirt, short sleeves, visible cleavage"));
        check("gate non-ref closed", !RefDeepVPass.gate(false, ref));
        String p = RefDeepVPass.prompt(ref);
        check("prompt inherits gray/short/stripe/lacebra",
                p.startsWith("light gray short-sleeve button shirt")
                        && p.contains("double black stripe trim")
                        && p.contains("thin lace edge at neckline"));
        String green = RefDeepVPass.prompt("green shirt, long sleeves, "
                + "deep plunging V-neckline, visible cleavage, "
                + "black stripe trim");
        check("green long-sleeve not black/short/lacebra",
                green.startsWith("green long-sleeve button shirt")
                        && !green.contains("lace bra"));
        String plain = RefDeepVPass.prompt("shirt, deep plunging "
                + "V-neckline, visible cleavage");
        check("no color/sleeve fixed", plain.startsWith("button shirt"));
        String neg = RefDeepVPass.negative(ref);
        check("negative no black lace, has long sleeves",
                !neg.contains("black lace") && neg.contains("long sleeves"));
        String negLong = RefDeepVPass.negative("green shirt, long sleeves,"
                + " deep plunging V-neckline, visible cleavage");
        check("negative long-sleeve ref keeps sleeves",
                !negLong.contains("long sleeves"));
        // clicki boundaries
        check("gate t-shirt not shirt", !RefDeepVPass.gate(true,
                "gray t-shirt, deep plunging V-neckline, visible cleavage"));
        check("color garment-adjacent beats background",
                "gray".equals(RefDeepVPass.garmentColor(
                        "green background, gray shirt, black stripe trim")));
        check("prompt gray despite green background",
                RefDeepVPass.prompt("green background, gray short sleeves shirt, "
                        + "deep plunging V-neckline, visible cleavage")
                        .startsWith("light gray short-sleeve button shirt"));
        check("both sleeves garment-adjacent long wins",
                RefDeepVPass.prompt("short sleeves, gray long sleeves shirt, "
                        + "deep plunging V-neckline, visible cleavage")
                        .startsWith("light gray long-sleeve button shirt"));
        check("both sleeves garment-adjacent short wins",
                RefDeepVPass.prompt("long sleeves, gray short sleeves shirt, "
                        + "deep plunging V-neckline, visible cleavage")
                        .startsWith("light gray short-sleeve button shirt"));
        check("negative both-sleeves long keeps sleeves",
                !RefDeepVPass.negative("short sleeves, gray long sleeves shirt, "
                        + "deep plunging V-neckline, visible cleavage")
                        .contains("long sleeves, t-shirt"));
        System.out.printf("total=14 fail=%d%n", fail);
        if (fail != 0) System.exit(1);
    }
}
