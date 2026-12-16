/**
 * 159 synthetic reproduction harness (no private photos).
 *
 * Replays the pixel classification used by ImageEngine.wristClothRatio:
 * skin = r>g>b, 25<=r-b<=130, r>=90.
 * 159 additionally skips green-dominant background pixels
 * (g>r+12 and g>b+8) before counting cloth.
 *
 * Expected output:
 * bare+park old=0.75 new=0.00
 * long+park old=1.00 new=1.00
 * bare old=0.00 new=0.00
 * long old=1.00 new=1.00
 * total=4 fail=0
 */
public class Gate159WristHarness {
    private static final int SKIN = (200 << 16) | (150 << 8) | 110;
    private static final int GREEN = (60 << 16) | (150 << 8) | 70;
    private static final int CLOTH = (45 << 16) | (45 << 8) | 50;

    private static int[] mix(int a, int na, int b, int nb) {
        int[] px = new int[na + nb];
        java.util.Arrays.fill(px, 0, na, a);
        java.util.Arrays.fill(px, na, na + nb, b);
        return px;
    }

    private static float ratio(int[] px, boolean skipGreen) {
        long total = 0, cloth = 0;
        for (int p : px) {
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            boolean skin = r > g && g > b && r - b >= 25 && r - b <= 130 && r >= 90;
            if (skipGreen && g > r + 12 && g > b + 8) continue;
            total++;
            if (!skin) cloth++;
        }
        return total == 0 ? 0.45f : (float) cloth / total;
    }

    public static void main(String[] args) {
        Object[][] cases = {
            {"bare+park", mix(SKIN, 25, GREEN, 75), 0.75f, 0.00f},
            {"long+park", mix(CLOTH, 25, GREEN, 75), 1.00f, 1.00f},
            {"bare", mix(SKIN, 100, SKIN, 0), 0.00f, 0.00f},
            {"long", mix(CLOTH, 100, CLOTH, 0), 1.00f, 1.00f},
        };
        int fail = 0;
        for (Object[] c : cases) {
            float oldR = ratio((int[]) c[1], false);
            float newR = ratio((int[]) c[1], true);
            System.out.printf("%s old=%.2f new=%.2f%n", c[0], oldR, newR);
            if (Math.abs(oldR - (Float) c[2]) > 0.001f
                    || Math.abs(newR - (Float) c[3]) > 0.001f) fail++;
        }
        System.out.printf("total=%d fail=%d%n", cases.length, fail);
        if (fail != 0) System.exit(1);
    }
}
