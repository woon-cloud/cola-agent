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
     * 깊은 V넥: 중앙 열 피부 비율이 좌우보다 확연히 높을 때.
     * 레이스: 옷 영역의 이웃 픽셀 밝기 차이가 클 때(짜임 질감).
     * 긴 소매: 좌우 띠가 피부 아닌 옷 색으로 차 있을 때.
     */
    private static String designPhrases(Bitmap bitmap) {
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int step = Math.max(1, Math.min(w, h) / 160);
            long cSkin = 0, cN = 0, sSkin = 0, sN = 0;
            long sideCloth = 0, sideN = 0, texN = 0, texHit = 0;
            for (int y = (int) (h * 0.10f); y < h * 0.55f; y += step) {
                for (int x = 0; x < w; x += step) {
                    float nx = (float) x / w;
                    int px = bitmap.getPixel(x, y);
                    int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
                    boolean skin = isSkinTone(r, g, b);
                    if (nx > 0.42f && nx < 0.58f) { cN++; if (skin) cSkin++; }
                    if ((nx > 0.22f && nx < 0.36f) || (nx > 0.64f && nx < 0.78f)) {
                        sN++; if (skin) sSkin++;
                    }
                    if (nx < 0.18f || nx > 0.82f) {
                        sideN++; if (!skin) sideCloth++;
                    }
                    if (!skin && x + step < w) {
                        int q = bitmap.getPixel(x + step, y);
                        int lum1 = (r * 77 + g * 151 + b * 28) >> 8;
                        int lum2 = (((q >> 16) & 0xFF) * 77 + ((q >> 8) & 0xFF) * 151
                                + (q & 0xFF) * 28) >> 8;
                        texN++; if (Math.abs(lum1 - lum2) > 28) texHit++;
                    }
                }
            }
            StringBuilder out = new StringBuilder();
            double cRatio = cN == 0 ? 0 : (double) cSkin / cN;
            double sRatio = sN == 0 ? 0 : (double) sSkin / sN;
            if (cRatio > 0.22 && cRatio > sRatio + 0.13) {
                out.append("deep plunging V-neckline, visible cleavage");
            }
            if (texN > 0 && (double) texHit / texN > 0.30) {
                if (out.length() > 0) out.append(", ");
                out.append("lace");
            }
            if (sideN > 0 && (double) sideCloth / sideN > 0.62) {
                if (out.length() > 0) out.append(", ");
                out.append("long sleeves");
            }
            return out.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private static boolean isSkinTone(int r, int g, int b) {
        return r > 110 && r > g && g > b && (r - b) > 35 && (r - g) < 90;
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
