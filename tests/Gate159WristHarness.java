/**
 * 159 synthetic reproduction harness (no private photos).
 *
 * Replays ImageEngine.wristClothRatio pixel classification with position:
 * skin = r>g>b, 25<=r-b<=130, r>=90. Green-dominant pixels
 * (g>r+12 and g>b+8) are skipped only in the outer band (|dx|>0.32,
 * likely park background); inner-band green counts as cloth so a green
 * sleeve is not excluded (clicki 18:28 limitation).
 *
 * Expected output:
 * bare+park old=0.75 new=0.00
 * long+park old=1.00 new=1.00
 * greenSleeve old=0.75 new=0.75
 * greenCloth old=1.00 new=1.00
 * bare old=0.00 new=0.00
 * long old=1.00 new=1.00
 * total=6 fail=0
 */
public class Gate159WristHarness {
    private static final int SKIN = (200 << 16) | (150 << 8) | 110;
    private static final int GREEN = (60 << 16) | (150 << 8) | 70;
    private static final int CLOTH = (45 << 16) | (45 << 8) | 50;
    private static final float INNER = 0.28f;
    private static final float OUTER = 0.36f;

    private static int[] mix(int a, int na, int b, int nb) {
        int[] px = new int[na + nb];
        java.util.Arrays.fill(px, 0, na, a);
        java.util.Arrays.fill(px, na, na + nb, b);
        return px;
    }

    private static float[] adxMix(float a, int na, float b, int nb) {
        float[] px = new float[na + nb];
        java.util.Arrays.fill(px, 0, na, a);
        java.util.Arrays.fill(px, na, na + nb, b);
        return px;
    }

    private static float ratio(int[] px, float[] adx, boolean skipOuterGreen) {
        long total = 0, cloth = 0;
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            boolean skin = r > g && g > b && r - b >= 25 && r - b <= 130
                    && r >= 90;
            if (skipOuterGreen && g > r + 12 && g > b + 8
                    && adx[i] > 0.32f) continue;
            total++;
            if (!skin) cloth++;
        }
        return total == 0 ? 0.45f : (float) cloth / total;
    }

    public static void main(String[] args) {
        Object[][] cases = {
            // bare arm inner, park green outer
            {"bare+park", mix(SKIN, 25, GREEN, 75),
                    adxMix(INNER, 25, OUTER, 75), 0.75f, 0.00f},
            // dark long sleeve inner, park green outer
            {"long+park", mix(CLOTH, 25, GREEN, 75),
                    adxMix(INNER, 25, OUTER, 75), 1.00f, 1.00f},
            // green sleeve inner, bare skin outer (clicki case)
            {"greenSleeve", mix(GREEN, 75, SKIN, 25),
                    adxMix(INNER, 75, OUTER, 25), 0.75f, 0.75f},
            // green cloth inner only
            {"greenCloth", mix(GREEN, 100, GREEN, 0),
                    adxMix(INNER, 100, INNER, 0), 0.00f, 1.00f},
            {"bare", mix(SKIN, 100, SKIN, 0),
                    adxMix(INNER, 100, INNER, 0), 0.00f, 0.00f},
            {"long", mix(CLOTH, 100, CLOTH, 0),
                    adxMix(INNER, 100, INNER, 0), 1.00f, 1.00f},
        };
        int fail = 0;
        for (Object[] c : cases) {
            float oldR = ratio((int[]) c[1], (float[]) c[2], false);
            // old = pre-159 (no green skip at all)
            float newR = ratio((int[]) c[1], (float[]) c[2], true);
            System.out.printf("%s old=%.2f new=%.2f%n", c[0], oldR, newR);
            if (Math.abs(newR - (Float) c[4]) > 0.001f) fail++;
        }
        System.out.printf("total=%d fail=%d%n", cases.length, fail);
        if (fail != 0) System.exit(1);
    }
}
