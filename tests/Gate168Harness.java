package kr.personalagent.app;
import java.nio.file.*;
/** 168: 167 device result (square boundary below neck, cleavage under,
 *  black/gray mix, hairEaten 28.6, stripeTok=0).
 *  Mechanism fixes, synthetic/code checks only;
 *  not generation quality, not device proof. */
public class Gate168Harness {
    static int fail = 0, total = 0;
    static void check(String n, boolean ok) {
        total++; System.out.println(n + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
    }
    static int lum(int p) {
        return ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                + (p & 0xFF) * 28) >> 8);
    }
    static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public static void main(String[] a) throws Exception {
        String base = a.length > 0 ? a[0]
                : System.getProperty("user.home")
                        + "/workspace/personal-agent-app";
        String engine = Files.readString(Paths.get(base,
                "app/src/main/java/kr/personalagent/app/ImageEngine.java"));
        String seg = Files.readString(Paths.get(base,
                "app/src/main/java/kr/personalagent/app/AutoSegmentation.java"));
        String gradle = Files.readString(Paths.get(base,
                "app/build.gradle.kts"));
        check("version 168", gradle.contains("versionCode = 168")
                && gradle.contains("versionName = \"0.10.93\""));
        // wiring (source checks; behaviour below is executed)
        check("wire zoned feather", engine.contains("zonedFeatherAlpha"));
        check("wire v seed", engine.contains("seedCleavageV")
                && engine.contains("vSeedGeom"));
        check("wire escalation", engine.contains("runPass2WithEscalation")
                && engine.contains("PASS2_ESCALATE_STRENGTH"));
        check("wire hair subtract", engine.contains("subtractHairFromBand")
                && seg.contains("hairProtectedAt"));
        check("wire token diag", engine.contains("cuffStripeTok=")
                && engine.contains("laceBraTok="));

        // 1) zoned feather: neck centre ramps from 0 at jaw, sleeve stays narrow
        {
            int w = 200, h = 200;
            int[] mask = new int[w * h];
            for (int y = 80; y < h; y++)
                for (int x = 0; x < w; x++) mask[y * w + x] = 0xFFFFFFFF;
            int[] alpha = RefRepaint.zonedFeatherAlpha(mask, w, h,
                    0.5f, 0.4f, 0.3f, 5);
            int centreJaw = alpha[80 * w + 100];
            int centreBelow = alpha[115 * w + 100];
            int sleeveJaw = alpha[82 * w + 190];
            System.out.println("feather centreJaw=" + centreJaw
                    + " centreBelow=" + centreBelow
                    + " sleeveJaw=" + sleeveJaw
                    + " neckRampPx=" + RefRepaint.neckRampPx(w, 0.3f));
            check("feather neck no jump at jaw", centreJaw < 40);
            check("feather neck full below ramp", centreBelow > 220);
            check("feather sleeve narrow kept", sleeveJaw > 120);
            boolean mono = true;
            for (int y = 80; y < 110; y++)
                if (alpha[(y + 1) * w + 100] < alpha[y * w + 100] - 2)
                    mono = false;
            check("feather neck monotonic", mono);
            // thin sleeve band must not be diluted by wide blur
            int[] band = new int[w * h];
            for (int y = 0; y < h; y++)
                for (int x = 170; x <= 182; x++) band[y * w + x] = 0xFFFFFFFF;
            int[] bandAlpha = RefRepaint.zonedFeatherAlpha(band, w, h,
                    0.5f, 0.4f, 0.3f, 5);
            check("feather thin sleeve centre full",
                    bandAlpha[100 * w + 176] > 220);
        }

        // 2) colour unification: fill + compressed tint
        {
            int dark = RefRepaint.fillColorFor(
                    "dark gray cotton button shirt, short sleeves");
            check("fill dark gray raised 78->96", ((dark >> 16) & 0xFF) == 96);
            int fromBlack = RefRepaint.tintCompressed(rgb(15, 15, 15), dark);
            int fromWhite = RefRepaint.tintCompressed(rgb(240, 240, 240), dark);
            System.out.println("tintCompressed lum black/white="
                    + lum(fromBlack) + "/" + lum(fromWhite));
            check("tint compressed uniform",
                    Math.abs(lum(fromWhite) - lum(fromBlack)) <= 16);
            int oldBlack = RefRepaint.tintPreservingLuminance(rgb(15, 15, 15), dark);
            int oldWhite = RefRepaint.tintPreservingLuminance(rgb(240, 240, 240), dark);
            check("tint old was patchy (sanity)",
                    Math.abs(lum(oldWhite) - lum(oldBlack)) > 16);
        }

        // 3) scaffold: V groove, trim lines, white buttons, uniform cloth
        {
            int w = 200, h = 200;
            int[] init = new int[w * h];
            int[] mask = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                // checker of black/white originals: cloth must come out uniform
                init[y * w + x] = ((x / 8 + y / 8) % 2 == 0)
                        ? rgb(12, 12, 12) : rgb(235, 235, 235);
                mask[y * w + x] = y >= 60 ? 0xFFFFFFFF : 0xFF000000;
            }
            int cloth = RefRepaint.fillColorFor("dark gray shirt");
            long[] c = RefRepaint.scaffold(init, mask, w, h, cloth,
                    RefRepaint.DEFAULT_SKIN, 0.5f, 0.30f, 0.34f,
                    true, true, true, true, true, true);
            System.out.println("scaffold counts="
                    + java.util.Arrays.toString(c)
                    + " Vpct=" + (c[0] == 0 ? 0 : c[1] * 100.0 / c[0]));
            check("scaffold V painted", c[1] > 0);
            check("scaffold V share up", c[0] > 0 && c[1] * 100.0 / c[0] > 5.0);
            // groove: centre of V darker than V side at same row
            int centre = lum(init[95 * w + 100]);
            int side = lum(init[95 * w + 106]);
            System.out.println("scaffold V centre/side lum=" + centre + "/" + side);
            check("scaffold cleavage groove darker", centre < side - 10);
            // cloth uniformity away from V/placket/forearm
            int c1 = lum(init[170 * w + 60]);
            int c2 = lum(init[170 * w + 68]);
            check("scaffold cloth uniform", Math.abs(c1 - c2) <= 16);
            // trim line at cx + 0.055*faceW*w = 100+3.7, below apex
            int trim = lum(init[185 * w + 104]);
            int clothNear = lum(init[185 * w + 120]);
            System.out.println("scaffold trim/cloth lum=" + trim + "/" + clothNear);
            check("scaffold stripe trim seeded", trim < 60 && clothNear > 70);
            // white button dot near centre below apex: scan column
            boolean brightDot = false;
            for (int y = 150; y < 200; y++)
                if (lum(init[y * w + 100]) > 200) brightDot = true;
            check("scaffold white button seeded", brightDot);
            check("scaffold outside mask untouched",
                    init[10 * w + 100] == rgb(12, 12, 12)
                            || init[10 * w + 100] == rgb(235, 235, 235));
        }

        // 4) pass2 V seed
        {
            int w = 200, h = 200;
            int[] init = new int[w * h];
            java.util.Arrays.fill(init, rgb(70, 72, 76)); // closed dark shirt
            long painted = RefRepaint.seedCleavageV(init, w, h,
                    RefRepaint.DEFAULT_SKIN, 0.5f, 0.30f, 0.34f, false, true);
            int centre = lum(init[95 * w + 100]);
            int side = lum(init[95 * w + 106]);
            int outside = lum(init[95 * w + 160]);
            System.out.println("vSeed painted=" + painted
                    + " centre/side/outside=" + centre + "/" + side + "/" + outside);
            check("vSeed painted", painted > 200);
            check("vSeed groove darker", centre < side - 10);
            check("vSeed outside untouched", outside == lum(rgb(70, 72, 76)));
            int[] init2 = new int[w * h];
            java.util.Arrays.fill(init2, rgb(70, 72, 76));
            long wide = RefRepaint.seedCleavageV(init2, w, h,
                    RefRepaint.DEFAULT_SKIN, 0.5f, 0.30f, 0.34f, true, true);
            check("vSeed wide paints more", wide > painted);
        }

        // 5) pass2 adoption rule (167 numbers: dip 0.36, vOpen 0.51)
        check("adopt under no-improve rejected",
                !RefDeepVPass.pass2Adopt(0.60, 0.40, 0.51, 0.36));
        check("adopt under improved accepted",
                RefDeepVPass.pass2Adopt(0.40, 0.30, 0.51, 0.36));
        check("adopt meet accepted",
                RefDeepVPass.pass2Adopt(0.51, 0.36, 1.25, 1.20));
        check("adopt NaN keeps p2",
                RefDeepVPass.pass2Adopt(Double.NaN, Double.NaN, 0.51, 0.36));
        check("metricsMeet 167 under", !RefDeepVPass.metricsMeet(0.51, 0.36));
        check("escalate strength up",
                RefDeepVPass.PASS2_ESCALATE_STRENGTH > RefDeepVPass.PASS2_STRENGTH);

        // 6) hair protection decision
        check("hair core open", !RefDeepVPass.hairProtectedAt(0.10f));
        check("hair outer protected", RefDeepVPass.hairProtectedAt(0.30f));

        // 7) analyzer detectors on synthetic reference-like shirt
        {
            int w = 400, h = 520;
            int[] px = new int[w * h];
            boolean[] cloth = new boolean[w * h];
            boolean[] bg = new boolean[w * h];
            for (int i = 0; i < px.length; i++) {
                px[i] = rgb(105, 108, 112); // dark gray shirt
                cloth[i] = true;
            }
            // black double trim both sides of placket (cx=200)
            for (int y = 80; y < 460; y++) {
                for (int off : new int[]{-36, -22, 22, 36})
                    for (int dx = -1; dx <= 1; dx++)
                        px[y * w + 200 + off + dx] = rgb(18, 18, 20);
            }
            // centre estimate shifted (0.47) like a misread body centre
            double[] stripe = OutfitAnalyzer.placketStripe(px, w, h,
                    cloth, bg, 0.47f, 0.15f, 0.85f);
            System.out.println("placketStripe score=" + stripe[0]
                    + " off=" + stripe[1]);
            check("stripe detected despite centre shift", stripe[0] >= 0.55);
            // plain shirt: no stripe
            int[] plain = new int[w * h];
            java.util.Arrays.fill(plain, rgb(105, 108, 112));
            double[] none = OutfitAnalyzer.placketStripe(plain, w, h,
                    cloth, bg, 0.5f, 0.15f, 0.85f);
            check("stripe plain shirt none", none[0] < 0.55);
            // V skin upper part: cloth false in centre triangle top half
            boolean[] clothV = cloth.clone();
            int[] pxV = px.clone();
            for (int y = 80; y < 280; y++) {
                int half = Math.round(70 * (280 - y) / 200f);
                for (int x = 200 - half; x <= 200 + half; x++) {
                    clothV[y * w + x] = false;
                    pxV[y * w + x] = rgb(222, 184, 158);
                }
            }
            double[] stripeV = OutfitAnalyzer.placketStripe(pxV, w, h,
                    clothV, bg, 0.5f, 0.15f, 0.85f);
            System.out.println("placketStripe V score=" + stripeV[0]);
            check("stripe detected below deep V", stripeV[0] >= 0.55);
        }
        {
            int w = 400, h = 520;
            int[] px = new int[w * h];
            boolean[] cloth = new boolean[w * h];
            boolean[] bg = new boolean[w * h];
            java.util.Arrays.fill(px, rgb(105, 108, 112));
            java.util.Arrays.fill(cloth, true);
            // three black horizontal bands on both sleeve zones
            for (int bandY : new int[]{150, 168, 186}) {
                for (int y = bandY; y < bandY + 6; y++) {
                    for (int x = 55; x <= 120; x++) px[y * w + x] = rgb(18, 18, 20);
                    for (int x = 280; x <= 345; x++) px[y * w + x] = rgb(18, 18, 20);
                }
            }
            double cuff = OutfitAnalyzer.cuffStripe(px, w, h, cloth, bg,
                    0.5f, 240f, 80);
            System.out.println("cuffStripe score=" + cuff);
            check("cuff stripes detected", cuff >= 0.55);
            int[] plain = new int[w * h];
            java.util.Arrays.fill(plain, rgb(105, 108, 112));
            check("cuff plain none", OutfitAnalyzer.cuffStripe(plain, w, h,
                    cloth, bg, 0.5f, 240f, 80) < 0.55);
            // white buttons down the placket
            int[] pxB = plain.clone();
            for (int cy = 220; cy <= 420; cy += 50)
                for (int y = cy - 4; y <= cy + 4; y++)
                    for (int x = 196; x <= 204; x++)
                        pxB[y * w + x] = rgb(240, 240, 238);
            int buttons = OutfitAnalyzer.whiteButtons(pxB, w, h, cloth, bg,
                    0.5f, 80);
            System.out.println("whiteButtons count=" + buttons);
            check("white buttons detected", buttons >= 3);
            check("white buttons plain none",
                    OutfitAnalyzer.whiteButtons(plain, w, h, cloth, bg,
                            0.5f, 80) < 3);
            // demoted attrs still emit pixel-evidence patterns
            OutfitAnalyzer.Attrs at = new OutfitAnalyzer.Attrs();
            at.color = "dark gray";
            at.confNeck = 0.3f; at.confSleeve = 0.3f; at.confBottom = 0.3f;
            at.patterns = new String[]{"black stripe trim",
                    "black stripe cuff trim", "white buttons"};
            String demoted = at.toEnglish();
            System.out.println("demoted emit=" + demoted);
            check("demoted emits stripe+buttons",
                    demoted.contains("stripe") && demoted.contains("white buttons"));
        }

        // 8) mergeDesc keeps lace trim, drops sheer/lace fabric
        {
            String merged = ExampleClothing.mergeDesc(
                    "dark gray deep plunging V-neckline, lace trim along the V-neckline, sheer floral lace fabric",
                    "dark gray, black stripe trim, short sleeves, shirt",
                    "female figure");
            System.out.println("merged=" + merged);
            check("merge keeps lace trim", merged.contains("lace trim"));
            check("merge drops sheer", !merged.contains("sheer"));
            check("merge keeps stripe", merged.contains("stripe"));
        }

        // 9) translator reference mode emits all reference details
        {
            String example = "dark gray shirt, short sleeves, black stripe trim, "
                    + "black stripe cuff trim, white buttons, "
                    + "deep plunging V-neckline, visible cleavage, "
                    + "lace trim along the V-neckline";
            ImagePromptTranslator.Result r = ImagePromptTranslator.translate(
                    null, "참고옷 그대로 입혀줘", true, null, example);
            String pos = r.englishPrompt;
            String neg = r.negativePrompt;
            System.out.println("p1 pos=" + pos);
            System.out.println("p1 neg=" + neg);
            System.out.println("p1 posTok~"
                    + ImagePromptTranslator.estimateTokens(pos)
                    + " negTok~" + ImagePromptTranslator.estimateTokens(neg));
            check("emit dark gray shirt", pos.contains("dark gray")
                    && pos.contains("shirt"));
            check("emit short sleeves", pos.contains("short sleeves"));
            check("emit double stripe trim",
                    pos.contains("double black stripe trim"));
            check("emit cuff stripes",
                    pos.contains("short sleeve cuffs with three black stripes"));
            check("emit white buttons", pos.contains("white buttons"));
            check("emit lace bra edge", pos.contains("lace bra"));
            check("emit uniform fabric", pos.contains("uniform dark gray fabric"));
            check("neg patchy guard", neg.contains("patchy"));
            check("neg no dark clothing conflict",
                    !neg.contains("dark clothing"));
            check("neg stripe not suppressed",
                    !neg.contains("black sleeves") && !neg.contains("black fabric"));
            check("p1 token budget",
                    ImagePromptTranslator.estimateTokens(pos) <= 77);
            // no signal -> nothing invented
            ImagePromptTranslator.Result r2 = ImagePromptTranslator.translate(
                    null, "참고옷 그대로 입혀줘", true, null,
                    "dark gray shirt, short sleeves, deep plunging V-neckline, visible cleavage");
            System.out.println("p1 nosignal pos=" + r2.englishPrompt);
            check("no stripe invented", !r2.englishPrompt.contains("stripe"));
            check("no white buttons invented",
                    !r2.englishPrompt.contains("white buttons"));
            // plain lace material signal -> lace edge token
            ImagePromptTranslator.Result r3 = ImagePromptTranslator.translate(
                    null, "참고옷 그대로 입혀줘", true, null,
                    "dark gray shirt, short sleeves, lace, deep plunging V-neckline, visible cleavage");
            check("plain lace emits edge",
                    r3.englishPrompt.contains("lace neckline edge"));
            // pass2 inherits colour/lace/stripe, negative aligned
            String p2 = RefDeepVPass.prompt(pos);
            String p2neg = RefDeepVPass.negative(pos);
            System.out.println("p2 pos=" + p2);
            System.out.println("p2 neg=" + p2neg);
            check("p2 uniform dark gray", p2.contains("uniform dark gray"));
            check("p2 lace bra inherited", p2.contains("lace bra"));
            check("p2 stripe inherited", p2.contains("stripe trim"));
            check("p2 token budget", RefDeepVPass.estimateTokens(p2) <= 77);
            check("p2 neg patchy, no conflict",
                    p2neg.contains("patchy")
                            && !p2neg.contains("dark clothing")
                            && !p2neg.contains("black sleeves"));
            check("p2 gate opens", RefDeepVPass.gate(true, pos));
        }

        System.out.println("Gate168 total=" + total + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
