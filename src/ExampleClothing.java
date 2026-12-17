package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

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
        // 133: 다크모드 스크린샷의 검은 UI 띠를 저장 전에 잘라낸다. 저장해 두면
        // 이후 분석이 항상 같은 좌표계를 쓰고, 검은 띠를 '검은 긴팔'로 읽지 않는다.
        Bitmap stored = screenCropBitmap(bitmap);
        try (FileOutputStream out = new FileOutputStream(file(context))) {
            boolean ok = stored.compress(Bitmap.CompressFormat.JPEG, 90, out);
            if (ok) clearRefined(context);
            return ok;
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
     *
     * 133: ① 상하단 UI 띠를 먼저 잘라낸다(130 실기기에서 다크모드 캡처의 검은 UI를
     * 검은 긴팔 셔츠로 읽은 사고) ② 레거시 판정(깊은 V·시스루 레이스·소매·미니스커트)은
     * 그대로 두고 ③ 옷 분석기(OutfitAnalyzer)가 뽑은 넥라인·소매·하의·기장·재질·패턴을
     * 겹치지 않게 덧붙인다. 교복 셔츠 캡처처럼 레거시가 '검은 긴팔'로만 읽던 사진도
     * 하이넥·흰색·플리츠 같은 실제 속성이 함께 남는다.
     */
    public static String describe(Bitmap bitmap) {
        if (bitmap == null) return "";
        try {
            Bitmap shot = screenCropBitmap(bitmap);
            String base = describeLegacy(shot);
            OutfitAnalyzer.Attrs attrs = analyze(shot);
            String extra = attrs == null ? "" : attrs.toEnglish();
            String gender = attrs == null || attrs.genderHint.isEmpty() ? ""
                    : ("M".equals(attrs.genderHint) ? "male figure" : "female figure");
            return mergeDesc(base, extra, gender);
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 133: A단계(옷 마스크) 분석 결과를 캐시해 두고 쓰는 진입점.
     * 세그멘테이션 모델이 준비돼 있으면 배경 스레드에서 한 번 정밀 분석해 두고,
     * 그 전에는 B단계(픽셀) 결과를 바로 돌려준다(화면이 기다리지 않게).
     */
    public static String describe(Context context, Bitmap bitmap) {
        if (bitmap == null) return "";
        String base = describe(bitmap);
        if (context == null) return base;
        String key = cacheKey(context);
        String cachedKey = prefs(context).getString("desc_key", "");
        String cachedDesc = prefs(context).getString("desc", "");
        if (!cachedDesc.isEmpty() && cachedKey.equals(key)) return cachedDesc;
        refineAsync(context, bitmap, base, key);
        return base;
    }

    /** 화면 표시용(폰 안 분석 결과). */
    public static String describeKorean(Bitmap bitmap) {
        if (bitmap == null) return "";
        try {
            return analyze(screenCropBitmap(bitmap)).toKorean();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 옷 분석기 B단계(픽셀만). 마스크가 없을 때의 기본 경로. */
    public static OutfitAnalyzer.Attrs analyze(Bitmap bitmap) {
        if (bitmap == null) return new OutfitAnalyzer.Attrs();
        try {
            Bitmap shot = screenCropBitmap(bitmap);
            int w = shot.getWidth(), h = shot.getHeight();
            if (w < 32 || h < 32) return new OutfitAnalyzer.Attrs();
            int[] px = new int[w * h];
            shot.getPixels(px, 0, w, 0, 0, w, h);
            return OutfitAnalyzer.analyze(new OutfitAnalyzer.Input(px, w, h));
        } catch (Throwable e) {
            return new OutfitAnalyzer.Attrs();
        }
    }

    /** 스크린샷 상하단 UI 띠를 잘라낸 사본. 자를 게 없으면 원본을 그대로 준다. */
    static Bitmap screenCropBitmap(Bitmap bitmap) {
        if (bitmap == null) return null;
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            if (w < 32 || h < 32) return bitmap;
            int[] px = new int[w * h];
            bitmap.getPixels(px, 0, w, 0, 0, w, h);
            int[] crop = OutfitAnalyzer.screenCrop(px, w, h);
            if (crop == null || crop[2] <= 0 || crop[3] <= 0) return bitmap;
            return Bitmap.createBitmap(bitmap, crop[0], crop[1], crop[2], crop[3]);
        } catch (Throwable e) {
            return bitmap;
        }
    }

    /**
     * 133: 레거시 판정과 분석기 판정을 합친다. 같은 것을 두 번 쓰면 CLIP 토큰만 먹고
     * 서로 부딪히므로, 넥라인·소매·하의는 이미 말한 쪽을 남기고 건너뛴다.
     */
    /** 154: mergeDesc에서 버린 토큰(진단용). */
    static volatile String lastMergeDropped = "";
    /** 163 피클 진단: exampleBase/exampleExtra/demoted. 사진 자체 아님. */
    public static volatile String lastExampleDiag = "";

    static String mergeDesc(String base, String extra, String genderToken) {
        // 154(피클 02:36): 레거시(base)가 먼저 와서 조용히 이기던 구조를 뒤집는다.
        // 분석기(extra: 마스크/픽셀 속성+clothColor)가 소매·넥라인·하의·색에서 우선하고,
        // 레거시는 분석기가 말하지 않은 것만 보탠다. dress↔skirt는 배타다.
        String b = base == null ? "" : base.trim();
        String e = extra == null ? "" : extra.trim();
        java.util.List<String> dropped = new java.util.ArrayList<>();
        String eLow = e.toLowerCase(Locale.ROOT);
        // 색 통일: 분석기 색이 맨 앞 토큰이면 레거시 대표색을 그 색으로 교체한다.
        String[] colors = {"dark gray", "light gray", "navy blue", "light blue", "black",
                "white", "ivory", "cream", "beige", "gray", "navy", "red", "pink",
                "purple", "silver", "blue", "green", "brown", "burgundy", "orange"};
        String extraColor = null;
        for (String c : colors) if (eLow.startsWith(c)) { extraColor = c; break; }
        if (extraColor != null) {
            String bLow = b.toLowerCase(Locale.ROOT);
            for (String c : colors) {
                if (bLow.startsWith(c) && !c.equals(extraColor)) {
                    dropped.add("color:" + c);
                    b = extraColor + b.substring(c.length());
                    break;
                }
            }
        }
        // 소매: 분석기가 말하면 레거시 소매를 버린다(반소매가 long으로 증발하던 문제).
        if (eLow.contains("sleeve") || eLow.contains("sleeveless")) {
            String nb = b.replaceAll("(?i),?\\s*long sheer lace sleeves", "")
                    .replaceAll("(?i),?\\s*long sleeves", "")
                    .replaceAll("(?i),?\\s*short sleeves", "")
                    .replaceAll("(?i),?\\s*sleeveless", "").trim()
                    .replaceAll("^,\\s*", "");
            if (!nb.equals(b)) dropped.add("legacy-sleeve");
            b = nb;
        }
        // 넥라인: 분석기가 말하면 레거시 넥라인 조각을 버린다.
        if (eLow.contains("neckline") || eLow.contains("deep v") || eLow.contains("turtleneck")) {
            String nb = b.replaceAll("(?i),?\\s*deep plunging V-neckline", "")
                    .replaceAll("(?i),?\\s*high neckline", "").trim().replaceAll("^,\\s*", "");
            if (!nb.equals(b)) dropped.add("legacy-neck");
            b = nb;
        }
        // dress↔skirt 배타: 분석기 쪽을 남긴다.
        boolean eSkirt = eLow.matches("(?s).*\\bskirt\\b.*");
        boolean eDress = eLow.contains("dress");
        if (eSkirt && !eDress && b.toLowerCase(Locale.ROOT).contains("dress")) {
            b = b.replaceAll("(?i),?\\s*(knit )?dress", "").trim().replaceAll("^,\\s*", "");
            dropped.add("dress-vs-skirt");
        }
        if (eDress && b.toLowerCase(Locale.ROOT).contains("skirt")
                && !b.toLowerCase(Locale.ROOT).contains("mini skirt")) {
            b = b.replaceAll("(?i),?\\s*skirt", "").trim().replaceAll("^,\\s*", "");
            dropped.add("skirt-vs-dress");
        }
        // 157: 분석기가 상의+반소매를 확정하면 legacy sheer/lace/deep/long/skirt는
        // 버린다. 남으면 fromAttributes가 sexy_sheer 룩을 골라 레이스로 번진다(156 실기기).
        boolean analyzerTop = (eLow.contains("shirt") || eLow.contains("blouse")
                || eLow.matches("(?s).*\\btop\\b.*")) && eLow.contains("short sleeves");
        if (analyzerTop) {
            java.util.List<String> keptPieces = new java.util.ArrayList<>();
            for (String piece : b.split(",")) {
                String low = piece.trim().toLowerCase(Locale.ROOT);
                // deep plunging은 버리지 않는다(참고옷 자체 깊은 V 유지).
                // 168: lace trim(V 테두리 레이스)은 레이스 브라 신호라
                // 남긴다. sheer/lace fabric(옷 전체 레이스화)만 버린다.
                // 167은 여기서 레이스가 통째로 사라져 토큰이 안 나왔다.
                if (low.contains("sheer")
                        || (low.contains("lace") && !low.contains("lace trim"))
                        || low.contains("long sleeves")
                        || low.contains("mini skirt")) {
                    dropped.add("legacy:" + piece.trim());
                    continue;
                }
                if (!piece.trim().isEmpty()) keptPieces.add(piece.trim());
            }
            b = String.join(", ", keptPieces);
        }
        StringBuilder out = new StringBuilder(b);
        String cur = out.toString().toLowerCase(Locale.ROOT);
        if (genderToken != null && !genderToken.isEmpty() && !cur.contains(genderToken)) {
            if (out.length() > 0) out.append(", ");
            out.append(genderToken);
            cur = out.toString().toLowerCase(Locale.ROOT);
        }
        if (!e.isEmpty()) {
            for (String piece : e.split(",")) {
                String pieceTrim = piece.trim();
                if (pieceTrim.isEmpty()) continue;
                String low = pieceTrim.toLowerCase(Locale.ROOT);
                if (cur.contains(low)) { continue; }
                boolean neck = low.contains("neckline") || low.contains("deep v") || low.contains("turtleneck");
                if (neck && (cur.contains("neckline") || cur.contains("v-neck"))) { dropped.add(pieceTrim); continue; }
                if (low.contains("sleeve") && cur.contains("sleeve")) { dropped.add(pieceTrim); continue; }
                if ((low.equals("skirt") || low.equals("pants"))
                        && (cur.contains("skirt") || cur.contains("pants"))) { dropped.add(pieceTrim); continue; }
                if (low.equals("dress") && cur.contains("skirt")) { dropped.add(pieceTrim); continue; }
                if (low.contains("mini length") && cur.contains("mini skirt")) { dropped.add(pieceTrim); continue; }
                if (out.length() > 0) out.append(", ");
                out.append(pieceTrim);
                cur = out.toString().toLowerCase(Locale.ROOT);
            }
        }
        String result = out.toString().replaceAll(",\\s*,", ",").replaceAll("^,\\s*", "").trim();
        // 169: 트림 신호와 일반 striped pattern이 같이 오면 일반 무늬를
        // 버린다. 168 핀스트라이프 원피스형의 직접 원인이었다.
        String rLow = result.toLowerCase(Locale.ROOT);
        if (rLow.contains("stripe trim") || rLow.contains("cuff trim")) {
            java.util.List<String> kept = new java.util.ArrayList<>();
            for (String piece : result.split(",")) {
                String low = piece.trim().toLowerCase(Locale.ROOT);
                if (low.contains("striped pattern")
                        || low.contains("plaid pattern")) {
                    dropped.add("generic:" + piece.trim());
                    continue;
                }
                if (!piece.trim().isEmpty()) kept.add(piece.trim());
            }
            result = String.join(", ", kept);
        }
        // 163 피클: 강등으로 legacy long sleeves만 단독 잔류하면
        // dark_gray_long_sleeves처럼 옷 명사·넥라인이 통째로 사라진다.
        // 명사 없는 long sleeves 단독 반환을 금지하고 셔츠 폴백으로 바꾼다.
        String fixed = RefDeepVPass.fixDemotedExample(result);
        boolean demoted = fixed.endsWith("\u0001demoted");
        if (demoted) {
            result = fixed.substring(0, fixed.length() - "\u0001demoted".length());
            dropped.add("demoted-long-sleeves-alone");
        }
        lastMergeDropped = String.join("|", dropped);
        // 164 피클: 최종 방출 토큰 목록을 진단에 남긴다. stripe 같은
        // 토큰이 분석기→병합→프롬프트 중 어디서 소실됐는지 구분용.
        java.util.List<String> emit = new java.util.ArrayList<>();
        for (String piece : result.split(",")) {
            if (!piece.trim().isEmpty()) emit.add(piece.trim());
        }
        lastExampleDiag = "exampleBase=[" + b + "] exampleExtra=[" + e
                + "] demoted=" + (demoted ? 1 : 0)
                + " emitTokens=[" + String.join("|", emit) + "]"
                + (lastMergeDropped.isEmpty() ? "" : " dropped=" + lastMergeDropped);
        return result;
    }

    // ── 133: A단계(옷 마스크) 정밀 분석 캐시 ─────────────────────────
    private static final AtomicBoolean REFINING = new AtomicBoolean(false);

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("example_clothing", Context.MODE_PRIVATE);
    }

    private static String cacheKey(Context context) {
        File f = file(context);
        return f.length() + ":" + f.lastModified();
    }

    private static void clearRefined(Context context) {
        try {
            prefs(context).edit().remove("desc").remove("desc_key").apply();
        } catch (Throwable ignored) {}
    }

    /**
     * 세그멘테이션 모델이 준비돼 있으면 옷 마스크(A단계)로 한 번 더 정밀하게 읽어 캐시한다.
     * 흰·크림 옷은 픽셀만으로 배경에 삼켜지므로(합성 검증) A단계가 있으면 그쪽이 낫다.
     * 모델이 없으면(다운로드 전) 아무 것도 하지 않고 B단계 결과를 그대로 쓴다.
     */
    private static void refineAsync(Context context, final Bitmap bitmap, final String base,
                                    final String key) {
        if (!AutoSegmentation.modelReady(context)) return;
        if (!REFINING.compareAndSet(false, true)) return;
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                OutfitAnalyzer.Attrs attrs = analyzeWithMask(app, bitmap);
                if (attrs == null) return;
                String gender = attrs.genderHint.isEmpty() ? ""
                        : ("M".equals(attrs.genderHint) ? "male figure" : "female figure");
                String merged = mergeDesc(base, attrs.toEnglish(), gender);
                if (merged.equals(base)) return;
                prefs(app).edit().putString("desc_key", key).putString("desc", merged).apply();
            } catch (Throwable ignored) {
            } finally {
                REFINING.set(false);
            }
        }, "cola-example-outfit").start();
    }

    /** A단계: MediaPipe 옷 마스크 + 얼굴 좌표를 분석기에 넣는다. */
    static OutfitAnalyzer.Attrs analyzeWithMask(Context context, Bitmap bitmap) {
        if (bitmap == null) return new OutfitAnalyzer.Attrs();
        Bitmap shot = screenCropBitmap(bitmap);
        int w = shot.getWidth(), h = shot.getHeight();
        if (w < 32 || h < 32) return new OutfitAnalyzer.Attrs();
        int[] px = new int[w * h];
        shot.getPixels(px, 0, w, 0, 0, w, h);
        OutfitAnalyzer.Input in = new OutfitAnalyzer.Input(px, w, h);
        try {
            AutoSegmentation.Result seg = AutoSegmentation.segmentClothes(context, shot);
            if (seg != null && seg.clothesMask != null) {
                int mw = seg.clothesMask.getWidth(), mh = seg.clothesMask.getHeight();
                int[] mp = new int[mw * mh];
                seg.clothesMask.getPixels(mp, 0, mw, 0, 0, mw, mh);
                byte[] mask = new byte[mw * mh];
                for (int i = 0; i < mp.length; i++) {
                    int p = mp[i];
                    int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8;
                    mask[i] = (byte) (lum > 128 ? 255 : 0);
                }
                in.withMask(mask, mw, mh);
            }
            if (seg != null) {
                in.withFace(seg.faceBoxFor(w, h), seg.jawYFor(w, h));
            }
        } catch (Throwable ignored) {
        }
        try {
            return OutfitAnalyzer.analyze(in);
        } catch (Throwable e) {
            return new OutfitAnalyzer.Attrs();
        }
    }

    private static String describeLegacy(Bitmap bitmap) {
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int x0 = (int) (w * 0.20f), x1 = (int) (w * 0.80f);
            int y0 = (int) (h * 0.25f), y1 = (int) (h * 0.90f);
            int step = Math.max(1, Math.min(w, h) / 120);
            // 154: 레터박스·UI 띠·배경을 색 버킷에서 뺀다(검은 띠가 대표색이 되던 문제).
            int[] allPx = new int[w * h];
            bitmap.getPixels(allPx, 0, w, 0, 0, w, h);
            boolean[] bg = OutfitAnalyzer.backgroundMask(allPx, w, h);
            java.util.Map<Integer, long[]> buckets = new java.util.HashMap<>();
            for (int y = y0; y < y1; y += step) {
                for (int x = x0; x < x1; x += step) {
                    if (bg[y * w + x]) continue;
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
        float bestCx = 0.5f;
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
                bestCx = cx;
                deepV = wideOpen && ((vBands >= 3 && vBandsLow >= 2) || vBands >= 6);
            }
        }

        long sideCloth = 0, sideN = 0, texN = 0, texHit = 0;
        long lowSideCloth = 0, lowSideN = 0;
        boolean[] bgMask = OutfitAnalyzer.backgroundMask(px, w, h);
        for (int y = (int) (h * 0.35f); y < h * 0.92f; y += step) {
            for (int x = 0; x < w; x += step) {
                if (bgMask[y * w + x]) continue; // 154: 배경·레터박스를 소매로 세지 않는다
                float nx = (float) x / w;
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                boolean skin = isSkinToneSoft(r, g, b);
                if (nx < 0.16f || nx > 0.84f) {
                    sideN++; if (!skin) sideCloth++;
                    if (y >= h * 0.62f) { lowSideN++; if (!skin) lowSideCloth++; }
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
        // 130: 재질을 색·소매 길이까지만 뽑던 것을 넓힌다. 승운님이 127 결과와 비교해
        //      짚은 세 가지(어깨만 두꺼운 레이스 패치 / 중앙 V넥만 매끈한 검은 천 /
        //      하의 실루엣 약함)의 원인은 describe()가 "black deep plunging
        //      V-neckline, lace, long sleeves"까지만 남겨 프롬프트가 일반
        //      'black lace dress'로 수렴한 것이다. 그래서 ① 시스루(오픈워크)
        //      ② V넥 테두리 레이스 ③ 레이스 소매 ④ 미니스커트를 따로 판정한다.
        boolean lace = texN > 0 && (double) texHit / texN > 0.22;
        boolean sheer = openworkRatio(px, w, h, step, bestCx, bgMask) >= 0.10;
        lace = lace || sheer;
        boolean trim = deepV && lace;
        // 154: 아래팔 띠까지 옷일 때만 긴소매(반소매+팔/배경을 긴소매로 오판 방지).
        boolean sleeves = sideN > 0 && (double) sideCloth / sideN > 0.62
                && lowSideN > 0 && (double) lowSideCloth / lowSideN > 0.50;
        boolean skirt = hasMiniSkirt(px, w, h, step, bestCx);
        StringBuilder out = new StringBuilder();
        if (deepV) appendPart(out, "deep plunging V-neckline");
        if (sheer) appendPart(out, "sheer floral lace fabric");
        else if (lace) appendPart(out, "lace fabric");
        if (trim) appendPart(out, "lace trim along the V-neckline");
        if (sleeves) appendPart(out, sheer ? "long sheer lace sleeves" : "long sleeves");
        if (skirt) appendPart(out, "fitted mini skirt");
        return out.toString();
    }

    private static void appendPart(StringBuilder out, String part) {
        if (out.length() > 0) out.append(", ");
        out.append(part);
    }

    /**
     * 130: 시스루(오픈워크) 레이스 판정.
     * 어두운 천 한가운데에 피부색이 섞여 보이면(패턴 구멍으로 피부가 비침) 시스루
     * 레이스다. 매끈한 검은 천은 타일 전체가 어둡고, 시스루라도 불투명 안감이 있으면
     * 피부가 안 섞인다. 그래서 "한 타일 안에 어두운 천(25% 이상)과 피부(15% 이상)가
     * 같이 있는 타일"의 비율로 본다. 얼굴·목은 y<0.38에서 제외하고 몸통 폭
     * (cx±0.26)만 본다. 반환값은 그 비율(0~1).
     * 한계: 피부 판정이 r>78이라 아주 어둡게 찍힌 피부는 세지 못한다(그때는
     * 시스루로 판정하지 않고 기존 'lace fabric'으로 남는다 — 틀려도 손해가 작다).
     */
    private static double openworkRatio(int[] px, int w, int h, int step, float cx, boolean[] bgMask) {
        int tile = Math.max(3, step * 3);
        long clothTiles = 0, openTiles = 0;
        int y0 = (int) (h * 0.38f), y1 = (int) (h * 0.86f);
        int x0 = Math.max(0, (int) (w * (cx - 0.26f)));
        int x1 = Math.min(w, (int) (w * (cx + 0.26f)));
        for (int ty = y0; ty + tile <= y1; ty += tile) {
            for (int tx = x0; tx + tile <= x1; tx += tile) {
                int dark = 0, skin = 0, n = 0;
                for (int y = ty; y < ty + tile; y += 2) {
                    for (int x = tx; x < tx + tile; x += 2) {
                        if (bgMask != null && bgMask[y * w + x]) continue; // 154: 레터박스 띠를 시스루로 세지 않는다
                        int p = px[y * w + x];
                        int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                        boolean isSkin = isSkinToneSoft(r, g, b);
                        int lum = (r * 77 + g * 151 + b * 28) >> 8;
                        n++;
                        if (!isSkin && lum < 95) dark++;
                        if (isSkin) skin++;
                    }
                }
                if (n == 0) continue;
                double darkF = (double) dark / n;
                double skinF = (double) skin / n;
                if (darkF >= 0.25) clothTiles++;
                if (darkF >= 0.18 && skinF >= 0.15) openTiles++;
            }
        }
        return clothTiles == 0 ? 0 : (double) openTiles / clothTiles;
    }

    /**
     * 130: 타이트한 미니스커트 판정. 엉덩이 띠(0.60~0.72)는 천인데 그 아래
     * 허벅지 띠(0.80~0.96)가 피부면 하의가 짧게 끝난 미니스커트다.
     * 상반신만 나온 참고 사진은 두 띠가 모두 천이라 걸리지 않는다.
     */
    private static boolean hasMiniSkirt(int[] px, int w, int h, int step, float cx) {
        // 하반신 띠는 몸 중심이 화면 가운데에서 크게 벗어나지 않는다. V를 못 찾은
        // 사진(bestCx=0.38 그대로)에서 창이 왼쪽으로 밀리지 않게 0.42~0.58로 묶는다.
        float bodyCx = Math.max(0.42f, Math.min(0.58f, cx));
        int x0 = Math.max(0, (int) (w * (bodyCx - 0.22f)));
        int x1 = Math.min(w, (int) (w * (bodyCx + 0.22f)));
        double hipCloth = bandRatio(px, w, h, step, x0, x1, 0.60f, 0.72f, false);
        double thighSkin = bandRatio(px, w, h, step, x0, x1, 0.80f, 0.96f, true);
        // 허벅지 띠에 배경(발밑 바닥)이 섞이는 사진이 흔해서 0.42로 둔다.
        // 긴 하의 사진은 이 띠가 천이라 0에 가깝다(오인 위험 낮음).
        return hipCloth >= 0.55 && thighSkin >= 0.42;
    }

    /**
     * 가로 띠에서 피부 비율(skin=true) 또는 '어두운 천' 비율(skin=false)을 센다.
     * 천은 비피부이면서 어두운(휘도<120) 픽셀만 센다 — 회색 배경·밝은 벽을
     * 하의로 오인하지 않게.
     */
    private static double bandRatio(int[] px, int w, int h, int step,
                                    int x0, int x1, float y0, float y1, boolean skin) {
        int yy0 = Math.max(0, (int) (h * y0));
        int yy1 = Math.min(h, (int) (h * y1));
        long hit = 0, n = 0;
        for (int y = yy0; y < yy1; y += step) {
            for (int x = x0; x < x1; x += step) {
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                boolean isSkin = isSkinToneSoft(r, g, b);
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                n++;
                if (skin ? isSkin : (!isSkin && lum < 120)) hit++;
            }
        }
        return n == 0 ? 0 : (double) hit / n;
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
        return r > 110 && r > g && g > b && (r - b) > 45 && (r - g) < 90; // 154: 따뜻한 회색 옷을 피부로 지우지 않게 채도 하한 상향
    }

    /**
     * 그림자 진 가슴골·검은 레이스 아래 피부까지 잡는 완화판.
     * 색상 순서(r&gt;g&gt;b)와 r-b 차이는 유지해 갈색 머리·배경 오인을 줄인다.
     */
    private static boolean isSkinToneSoft(int r, int g, int b) {
        // 156 후보(피클 합성 실측): 회색 셔츠 r-g 10~24가 피부로 읽혀 deep plunging·
        // sheer lace를 발명했다. 실제 피부 r-g≈44라 하한 30을 둔다. 어두운 피부
        // 오판 위험은 합성 스윕으로 확인 전이라 후보로 표시한다.
        return r > 78 && r > g && g >= b && (r - b) > 26 && (r - g) >= 30 && (r - g) < 95;
    }

    private static String colorName(int r, int g, int b) {
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max < 45) return "black";
        if (min > 205) return "white";
        if (max - min < 28) return max > 150 ? "light gray" : "dark gray";
        if (r >= g && r >= b) {
            if (g > b + 45 && r - g < 70) return "orange";
            if (b > g + 18 && r > 170) return "pink"; // 154: 연분홍이 red로 가던 경계
            return "red";
        }
        if (g >= r && g >= b) return "green";
        if (b >= r && b >= g) return r > g + 30 ? "purple" : "navy blue";
        return "colorful";
    }
}
