import kr.personalagent.app.WristClothRatio;

/**
 * 159 wrist-ratio harness. Runs the actual WristClothRatio code on
 * synthetic grids (no private photos). Background reference is sampled
 * from the far sides (|dx|>0.44) of the same height band.
 * Expected: total=10 fail=0
 */
public class Gate159WristHarness {
    private static final int SKIN = (200 << 16) | (150 << 8) | 110;
    private static final int GREEN = (60 << 16) | (150 << 8) | 70;
    private static final int GRAY = (130 << 16) | (130 << 8) | 135;
    private static final int DARK = (45 << 16) | (45 << 8) | 50;
    private static final int W = 100, H = 100;
    private static final float FCX = 0.5f, JAW = 0.20f;

    /** bg fills everything; inner/outer fill the wrist band zones. */
    private static float ratio(int bg, int inner, int outer) {
        int[] px = new int[W * H];
        java.util.Arrays.fill(px, bg);
        for (int y = 0; y < H; y++) {
            float ny = (float) y / H;
            if (ny < JAW + 0.24f || ny > JAW + 0.40f) continue;
            for (int x = 0; x < W; x++) {
                float adx = Math.abs((float) x / W - FCX);
                if (adx >= 0.24f && adx <= 0.32f) px[y * W + x] = inner;
                else if (adx > 0.32f && adx <= 0.40f) px[y * W + x] = outer;
            }
        }
        return WristClothRatio.ratio(px, W, H, FCX, JAW);
    }

    public static void main(String[] args) {
        Object[][] cases = {
            // name, bg, inner, outer, expected
            {"bare+park", GREEN, SKIN, GREEN, 0.00f},
            {"long+park", GREEN, DARK, DARK, 1.00f},
            {"greenSleeveInner+grayBg", GRAY, GREEN, SKIN, 0.53f},
            // clicki boundary: outer green sleeve, gray background
            {"greenSleeveOuter+grayBg", GRAY, SKIN, GREEN, 0.47f},
            // clicki boundary: inner green background, bare outer arm
            {"greenBgInner+bareOuter", GREEN, GREEN, SKIN, 0.00f},
            // clicki boundary: bare arm + gray background (was 0.75)
            {"bare+grayBg", GRAY, SKIN, GRAY, 0.00f},
            // gray shirt inner protected against gray background
            {"grayShirtInner+grayBg", GRAY, GRAY, GRAY, 1.00f},
            {"bare", GRAY, SKIN, SKIN, 0.00f},
            {"long", GRAY, DARK, DARK, 1.00f},
            // known limitation: sleeve color == background color
            {"greenSleeve+greenBg(limitation)", GREEN, SKIN, GREEN, 0.00f},
        };
        int fail = 0;
        for (Object[] c : cases) {
            float r = ratio((int) c[1], (int) c[2], (int) c[3]);
            System.out.printf("%s ratio=%.2f expected=%.2f%n",
                    c[0], r, (Float) c[4]);
            if (Math.abs(r - (Float) c[4]) > 0.001f) fail++;
        }
        System.out.printf("total=%d fail=%d%n", cases.length, fail);
        if (fail != 0) System.exit(1);
    }
}
