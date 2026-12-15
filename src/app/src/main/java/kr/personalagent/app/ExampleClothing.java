package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 예시 옷 사진(승운님이 첨부한 다른 사람 옷 캡처 등).
 * 사진은 폰 내부 저장소에만 두고 우편함·공개 저장소·APK에 절대 올리지 않는다.
 * 지금 SD1.5 인페인팅 경로에는 참조 이미지를 직접 조건으로 거는 기능
 * (IP-Adapter 등)이 없어서, 예시를 그대로 입히지는 못한다. 대신 예시에서
 * 옷의 대표 색을 뽑아 영어 프롬프트 앞에 붙여 비슷한 색·분위기로 유도한다.
 */
public final class ExampleClothing {
    private ExampleClothing() {}

    public static File file(Context context) {
        return new File(context.getFilesDir(), "example_clothing.jpg");
    }

    public static boolean save(Context context, Bitmap bitmap) {
        if (bitmap == null) return false;
        try (FileOutputStream out = new FileOutputStream(file(context))) {
            return bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (Exception e) {
            return false;
        }
    }

    public static Bitmap load(Context context) {
        File f = file(context);
        if (!f.isFile()) return null;
        try {
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable e) {
            return null;
        }
    }

    public static void clear(Context context) {
        try {
            //noinspection ResultOfMethodCallIgnored
            file(context).delete();
        } catch (Throwable ignored) {}
    }

    /**
     * 예시 사진 중앙부(옷이 있을 자리)에서 피부색을 빼고 가장 많은 색을 뽑아
     * 영어 색 이름으로 바꾼다. 실패하면 빈 문자열.
     */
    public static String describe(Bitmap bitmap) {
        if (bitmap == null) return "";
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int x0 = (int) (w * 0.20f), x1 = (int) (w * 0.80f);
            int y0 = (int) (h * 0.25f), y1 = (int) (h * 0.90f);
            int step = Math.max(1, Math.min(w, h) / 120);
            java.util.Map<Integer, long[]> buckets = new java.util.HashMap<>();
            for (int y = y0; y < y1; y += step) {
                for (int x = x0; x < x1; x += step) {
                    int px = bitmap.getPixel(x, y);
                    int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
                    if (isSkinTone(r, g, b)) continue;
                    int key = ((r >> 5) << 6) | ((g >> 5) << 3) | (b >> 5);
                    long[] acc = buckets.computeIfAbsent(key, k -> new long[4]);
                    acc[0]++; acc[1] += r; acc[2] += g; acc[3] += b;
                }
            }
            long[] best = null;
            for (long[] acc : buckets.values()) {
                if (best == null || acc[0] > best[0]) best = acc;
            }
            if (best == null || best[0] == 0) return "";
            int r = (int) (best[1] / best[0]);
            int g = (int) (best[2] / best[0]);
            int b = (int) (best[3] / best[0]);
            // 115: 색만 뽑으면 깊은 V넥 같은 디자인이 색에 눌렸다(114).
            // 디자인 요소를 함께 뽑아 넥라인 문구가 우선 반영되게 한다.
            String color = colorName(r, g, b);
            String design = designPhrases(bitmap);
            return design.isEmpty()
                    ? color + " outfit like the reference clothing"
                    : color + " " + design;
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 참고 사진에서 디자인 요소만 가볍게 추정한다(폰 안 계산, 외부 전송 없음).
     *
     * 116: 115까지의 방식(화면 상단 10~55%를 한 덩어리로 평균한 중앙 열
     * 피부비 vs 좌우 피부비)은 상반신 클로즈업에서 무너졌다. 얼굴·목이
     * 중앙과 좌우를 함께 채워 차이가 사라지고, 가슴골 그림자 피부는
     * 피부 판정(r&gt;110)에서 탈락해, 검은 레이스 깊은 V넥 참고 사진이
     * example=black_long_sleeves로만 잡혔다.
     * 그래서 가로 띠(band) 단위로 본다. 깊은 V의 서명은 "아래쪽 띠에서
     * 중앙은 피부인데 그 양옆은 어두운 옷(컵)인 띠가 세로로 이어지는 것"이다.
     * 얼굴 띠는 양옆이 머리카락·배경이라 비슷해 보일 수 있어 y&gt;=0.30
     * 아래 띠만 세고, 넓게 열린 띠(중앙 넓은 구간 피부비)가 하나는 있어야 한다.
     * 중심 x도 0.38~0.62에서 찾아 몸이 살짝 치우친 구도를 견딘다.
     * 레이스: 어두운 옷 픽셀의 이웃 밝기 차이(검은 레이스는 차이가 작아
     * 임계값을 28→15로 낮췄다). 긴 소매: 아래쪽 좌우 띠 기준(위쪽 배경 오인 방지).
     */
    private static String designPhrases(Bitmap bitmap) {
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            if (w < 40 || h < 40) return "";
            int[] px = new int[w * h];
            bitmap.getPixels(px, 0, w, 0, 0, w, h);
            return designPhrases(px, w, h);
        } catch (Throwable e) {
            return "";
        }
    }

    /** 픽셀 배열판(단위 검증용으로 분리). px는 ARGB, 행 우선. */
    static String designPhrases(int[] px, int w, int h) {
        int step = Math.max(1, Math.min(w, h) / 200);
        // 띠별 통계: [centerSkin, wideSkin, flankSkin, flankDark, centerDark] 비율
        int bands = 20;
        // 중심 후보마다 띠 통계를 다시 세는 대신, 후보별 V 띠 수를 직접 센다.
        int bestScore = -1;
        boolean deepV = false;
        for (float cx = 0.38f; cx <= 0.621f; cx += 0.02f) {
            int vBands = 0, vBandsLow = 0;
            boolean wideOpen = false;
            for (int band = 0; band < bands; band++) {
                float y0 = 0.10f + band * 0.042f;          // 0.10 ~ 0.94
                float y1 = y0 + 0.042f;
                if (y0 < 0.30f) continue;                  // 얼굴·목 띠 제외
                double[] s = bandStats(px, w, h, step, cx, y0, y1);
                double centerSkin = s[0], wideSkin = s[1];
                double flankSkin = s[2], flankDark = s[3];
                if (centerSkin >= 0.34 && flankDark >= 0.34
                        && centerSkin - flankSkin >= 0.16) {
                    vBands++;
                    // 목 띠만으로는 단정한 상의도 V로 오인한다(합성 검증).
                    // 가슴 높이(y>=0.42)까지 중앙 피부+양옆 어두운 컵이
                    // 이어져야 깊은 V다.
                    if (y0 >= 0.42f) vBandsLow++;
                    // 목은 넓은 중앙(±0.11w)의 절반쯤만 피부라 0.65를 못 넘는다.
                    if (y0 >= 0.38f && wideSkin >= 0.65) wideOpen = true;
                }
            }
            int score = vBands + 2 * vBandsLow;
            if (score > bestScore) {
                bestScore = score;
                deepV = wideOpen && ((vBands >= 3 && vBandsLow >= 2) || vBands >= 6);
            }
        }

        long sideCloth = 0, sideN = 0, texN = 0, texHit = 0;
        for (int y = (int) (h * 0.35f); y < h * 0.92f; y += step) {
            for (int x = 0; x < w; x += step) {
                float nx = (float) x / w;
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                boolean skin = isSkinToneSoft(r, g, b);
                if (nx < 0.16f || nx > 0.84f) {
                    sideN++; if (!skin) sideCloth++;
                }
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                if (!skin && lum < 150 && x + step < w) {
                    int q = px[y * w + x + step];
                    int lum2 = (((q >> 16) & 0xFF) * 77 + ((q >> 8) & 0xFF) * 151
                            + (q & 0xFF) * 28) >> 8;
                    texN++; if (Math.abs(lum - lum2) > 15) texHit++;
                }
            }
        }
        StringBuilder out = new StringBuilder();
        if (deepV) {
            out.append("deep plunging V-neckline, visible cleavage");
        }
        if (texN > 0 && (double) texHit / texN > 0.22) {
            if (out.length() > 0) out.append(", ");
            out.append("lace");
        }
        if (sideN > 0 && (double) sideCloth / sideN > 0.62) {
            if (out.length() > 0) out.append(", ");
            out.append("long sleeves");
        }
        return out.toString();
    }

    /**
     * 한 가로 띠에서 중심 cx 기준 피부/어두운 옷 비율을 센다.
     * 반환: {중앙(±0.065) 피부비, 넓은 중앙(±0.11) 피부비,
     *        양옆(0.14~0.30) 피부비, 양옆 어두운 비피부비, 중앙 어두운 비}
     */
    private static double[] bandStats(int[] px, int w, int h, int step,
                                      float cx, float y0, float y1) {
        long cSkin = 0, cN = 0, wideSkin = 0, wideN = 0;
        long fSkin = 0, fDark = 0, fN = 0, cDark = 0;
        int yy0 = Math.max(0, (int) (h * y0));
        int yy1 = Math.min(h, (int) (h * y1));
        for (int y = yy0; y < yy1; y += step) {
            for (int x = 0; x < w; x += step) {
                float dx = (float) x / w - cx;
                float adx = Math.abs(dx);
                if (adx > 0.30f) continue;
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                boolean skin = isSkinToneSoft(r, g, b);
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                boolean dark = !skin && lum < 75; // 회색 배경을 어두운 컵으로 오인하지 않게
                if (adx <= 0.065f) {
                    cN++; if (skin) cSkin++; if (dark) cDark++;
                }
                if (adx <= 0.11f) {
                    wideN++; if (skin) wideSkin++;
                }
                if (adx >= 0.14f) {
                    fN++; if (skin) fSkin++; if (dark) fDark++;
                }
            }
        }
        return new double[]{
                cN == 0 ? 0 : (double) cSkin / cN,
                wideN == 0 ? 0 : (double) wideSkin / wideN,
                fN == 0 ? 0 : (double) fSkin / fN,
                fN == 0 ? 0 : (double) fDark / fN,
                cN == 0 ? 0 : (double) cDark / cN};
    }

    private static boolean isSkinTone(int r, int g, int b) {
        return r > 110 && r > g && g > b && (r - b) > 35 && (r - g) < 90;
    }

    /**
     * 그림자 진 가슴골·검은 레이스 아래 피부까지 잡는 완화판.
     * 색상 순서(r&gt;g&gt;b)와 r-b 차이는 유지해 갈색 머리·배경 오인을 줄인다.
     */
    private static boolean isSkinToneSoft(int r, int g, int b) {
        return r > 78 && r > g && g >= b && (r - b) > 26 && (r - g) < 95;
    }

    private static String colorName(int r, int g, int b) {
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max < 45) return "black";
        if (min > 205) return "white";
        if (max - min < 28) return max > 150 ? "light gray" : "dark gray";
        if (r >= g && r >= b) {
            if (g > b + 45 && r - g < 70) return "orange";
            if (b > g + 25) return "pink";
            return "red";
        }
        if (g >= r && g >= b) return "green";
        if (b >= r && b >= g) return r > g + 30 ? "purple" : "navy blue";
        return "colorful";
    }
}
