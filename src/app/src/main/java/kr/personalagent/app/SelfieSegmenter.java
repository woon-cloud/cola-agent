package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayDeque;

/**
 * v0.10.29(104) 온디바이스 인물 분할 — 사진에서 얼굴·머리카락·옷 영역을 스스로 찾는다.
 *
 * 모델: MediaPipe Image Segmenter selfie_multiclass_256x256 (float32)
 *   16,371,837 bytes / sha256 c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0
 *   입력 [1,256,256,3] float32 (0~1) → 출력 [1,256,256,6] softmax
 *   클래스 0 배경 / 1 머리카락 / 2 몸 피부 / 3 얼굴 피부 / 4 옷 / 5 기타
 *
 * 설계 원칙(2026-12-15 사전 검증 결과 반영):
 *  - 분할 전에 검은 레터박스를 먼저 잘라낸다. 여백을 그대로 넣으면 모델이 여백을 '옷'으로 읽어
 *    마스크가 부풀고 bbox가 화면 끝까지 늘어난다(실측: 옷 픽셀 284,918 → 431,920).
 *  - 보호 팽창은 얼굴과 머리카락을 나눈다. 한 값(18px)으로 팽창하면 옷 위로 내려온 머리카락
 *    둘레가 통째로 빠져 옷 커버리지가 88~91%로 떨어진다. 얼굴 18px / 머리카락 9px → 96~97%.
 *  - maskTop 은 얼굴 피부 bbox 하단(턱)보다 아래로 강제한다. 턱선 위는 절대 칠하지 않는다.
 *  - 검출 실패·신뢰도 낮음이면 추정치로 밀지 않고 null 을 돌려 '안전 실패'로 끝낸다.
 */
public final class SelfieSegmenter {

    public static final String MODEL_URL =
            "https://storage.googleapis.com/mediapipe-models/image_segmenter/"
                    + "selfie_multiclass_256x256/float32/latest/selfie_multiclass_256x256.tflite";
    public static final String MODEL_NAME = "selfie_multiclass_256x256.tflite";
    public static final long MODEL_BYTES = 16371837L;
    public static final String MODEL_SHA256 =
            "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0";

    /** 얼굴 피부 보호 팽창(원본 픽셀) */
    private static final int PROTECT_FACE_PX = 18;
    /** 머리카락 보호 팽창(원본 픽셀) — 옷 위로 내려온 머리카락만 살짝 덮는다 */
    private static final int PROTECT_HAIR_PX = 9;
    /** 신뢰도 하한: 이보다 낮으면 안전 실패 */
    private static final float MIN_MEAN_CONF = 0.45f;
    /** 옷 픽셀이 사진의 이 비율보다 적으면 옷을 못 찾은 것으로 본다 */
    private static final float MIN_CLOTHES_FRAC = 0.03f;

    private static final int SIZE = 256;
    private static final Object LOCK = new Object();
    private static org.tensorflow.lite.Interpreter interpreter;
    private static Boolean modelOk;
    private static Context app;

    /** 앱 시작 때 한 번 부르면 Context 없이도 동작한다(autoMask·detectFace 경로). */
    public static void init(Context context) {
        if (context != null) app = context.getApplicationContext();
    }

    public static boolean ready() {
        return app != null && ready(app);
    }

    private SelfieSegmenter() {}

    // ────────────────────────────── 모델 관리 ──────────────────────────────

    public static File modelFile(Context context) {
        return new File(new File(context.getFilesDir(), "image"), MODEL_NAME);
    }

    /** 모델이 없으면 내려받는다(1회). 실패하면 false. 네트워크는 호출 스레드에서 쓴다. */
    public static boolean ensureModel(Context context) {
        File file = modelFile(context);
        if (file.isFile() && file.length() == MODEL_BYTES && MODEL_SHA256.equals(sha256(file))) {
            return true;
        }
        File part = new File(file.getParentFile(), MODEL_NAME + ".part");
        HttpURLConnection conn = null;
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return false;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    total += n;
                    if (total > MODEL_BYTES * 2) return false;   // 비정상 응답 방어
                }
                out.flush();
            }
            if (part.length() != MODEL_BYTES) return false;
            if (!MODEL_SHA256.equals(sha256(part))) return false;
            if (file.exists() && !file.delete()) return false;
            return part.renameTo(file);
        } catch (Throwable e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 모델 파일이 준비돼 있고 인터프리터가 로드되는지. 첫 성공 뒤에는 캐시한다. */
    public static boolean ready(Context context) {
        synchronized (LOCK) {
            if (modelOk != null && modelOk) return true;
            File file = modelFile(context);
            if (!file.isFile() || file.length() != MODEL_BYTES) { modelOk = false; return false; }
            try {
                close();
                interpreter = new org.tensorflow.lite.Interpreter(file);
                interpreter.allocateTensors();
                modelOk = true;
                return true;
            } catch (Throwable e) {
                modelOk = false;
                close();
                return false;
            }
        }
    }

    public static void close() {
        synchronized (LOCK) {
            if (interpreter != null) {
                try { interpreter.close(); } catch (Throwable ignore) {}
                interpreter = null;
            }
        }
    }

    // ────────────────────────────── 얼굴 찾기 ──────────────────────────────

    /**
     * 얼굴 피부 덩어리로 얼굴 자리를 찾는다. 기존 detectFace() 와 같은 계약:
     * {cx, cy, r} 정규화(0~1). 찾지 못하면 null — 추정치로 대신하지 않는다.
     */
    public static float[] faceBox(Bitmap source) {
        Seg seg = segment(source);
        if (seg == null) return null;
        int[] box = seg.faceBoxPx;
        if (box == null) return null;
        int w = seg.width, h = seg.height;
        float cx = (box[0] + box[2]) * 0.5f / w;
        float cy = (box[1] + box[3]) * 0.5f / h;
        float r = Math.max(0.10f, Math.min(0.45f, Math.max(box[2] - box[0], box[3] - box[1]) * 0.5f / w));
        return new float[]{cx, cy, r};
    }

    // ────────────────────────────── 옷 마스크 ──────────────────────────────

    public static final class Result {
        public Bitmap mask;          // 흰색=바꿀 옷 영역, 검정=보호
        public int maskPct;          // 사진 영역 대비 마스크 비율
        public float maskTopNorm;    // 마스크 위쪽(0~1)
        public float jawNorm;        // 얼굴 피부 하단(턱선, 0~1)
        public int inferMs;
        public String fail;          // null 이 아니면 안전 실패 사유
        public String diag() {
            return "faceSrc=분할 · mask=" + maskPct + "% · maskTop=" + fmt(maskTopNorm)
                    + " · jawY=" + fmt(jawNorm) + " · 추론=" + inferMs + "ms";
        }
        private static String fmt(float v) {
            return String.format(java.util.Locale.US, "%.3f", v);
        }
    }

    /**
     * 옷 영역 마스크를 만든다. 화면에서 사용자가 칠할 필요가 없도록 앱이 스스로 정한다.
     * null 을 돌려주면 "옷 영역을 못 찾았어요"로 안전 실패 처리한다(추정 금지).
     */
    public static Result clothingMask(Bitmap source) {
        if (app == null) {
            Result r = new Result();
            r.fail = "인식 모델을 준비하지 못했어요";
            return r;
        }
        return clothingMask(app, source);
    }

    public static Result clothingMask(Context context, Bitmap source) {
        Result out = new Result();
        long t0 = System.currentTimeMillis();
        if (!ready(context)) {
            out.fail = "옷·얼굴 인식 모델이 아직 없어요";
            return out;
        }
        Seg seg = segment(source);
        out.inferMs = (int) (System.currentTimeMillis() - t0);
        if (seg == null) {
            out.fail = "사진을 나눠 보지 못했어요";
            return out;
        }
        if (seg.faceBoxPx == null) {
            out.fail = "얼굴을 찾지 못했어요. 얼굴이 잘 보이는 사진으로 다시 시도해 주세요";
            return out;
        }
        if (seg.clothesFrac < MIN_CLOTHES_FRAC) {
            out.fail = "옷 영역을 못 찾았어요. 상반신이 크게 나온 사진으로 다시 시도해 주세요";
            return out;
        }
        int jaw = seg.faceBoxPx[3];
        int maskTop = Math.max(jaw, seg.faceBoxPx[3]);
        Bitmap mask = seg.buildClothingMask(context, maskTop);
        if (mask == null) {
            out.fail = "옷 영역을 못 찾았어요";
            return out;
        }
        int[] bounds = maskBounds(mask);
        if (bounds == null) {
            mask.recycle();
            out.fail = "옷 영역을 못 찾았어요";
            return out;
        }
        int w = seg.width, h = seg.height;
        out.mask = mask;
        out.maskPct = Math.round(countWhite(mask) * 100f / (w * h));
        out.maskTopNorm = bounds[1] / (float) h;
        out.jawNorm = jaw / (float) h;
        return out;
    }

    // ────────────────────────────── 내부 구현 ──────────────────────────────

    private static final class Seg {
        int width, height;          // 레터박스 제거 후 사진 크기
        int[] box;                  // 사진 안에서의 위치 {x0,y0,x1,y1} (원본 좌표계)
        byte[] cls = new byte[SIZE * SIZE];
        float meanConf;
        int[] faceBoxPx;            // 원본 좌표계
        float clothesFrac;

        int padX, padY, side;

        /** 사진 y(원본 절대 px) → 256 격자 y */
        int toSmallY(float photoY) {
            return Math.round(((photoY - box[1]) + padY) * SIZE / (float) side);
        }

        Bitmap buildClothingMask(Context context, int maskTopPx) {
            // 256 해상도에서 보호/옷 판정 → 원본 해상도로 확대
            int faceR = Math.max(1, Math.round(PROTECT_FACE_PX * (float) SIZE / height));
            int hairR = Math.max(1, Math.round(PROTECT_HAIR_PX * (float) SIZE / height));
            boolean[] face = new boolean[SIZE * SIZE];
            boolean[] hair = new boolean[SIZE * SIZE];
            for (int i = 0; i < cls.length; i++) {
                face[i] = cls[i] == 3;
                hair[i] = cls[i] == 1;
            }
            boolean[] prot = or(dilate(face, faceR), dilate(hair, hairR));

            int topSmall = Math.max(0, toSmallY(maskTopPx));
            int[] pixels = new int[SIZE * SIZE];
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    int i = y * SIZE + x;
                    boolean on = cls[i] == 4 && !prot[i] && y >= topSmall;
                    pixels[i] = on ? Color.WHITE : Color.BLACK;
                }
            }
            Bitmap small = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            small.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
            // 사진 영역만 원본 크기로 확대(필터 없이)해 흰/검 마스크를 만든다
            Bitmap full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(full);
            c.drawColor(Color.BLACK);
            Paint p = new Paint();
            p.setFilterBitmap(false);
            // 사진 영역에 해당하는 256 격자 부분만 잘라 원본 사진 위치에 그대로 그린다.
            // (256 격자에는 위아래/좌우 검은 letterbox 여백이 포함돼 있다)
            android.graphics.Rect dst = new android.graphics.Rect(box[0], box[1], box[2], box[3]);
            android.graphics.Rect src = new android.graphics.Rect(
                    Math.round(padX * SIZE / (float) side),
                    Math.round(padY * SIZE / (float) side),
                    Math.round((padX + (box[2] - box[0])) * SIZE / (float) side),
                    Math.round((padY + (box[3] - box[1])) * SIZE / (float) side));
            c.drawBitmap(small, src, dst, p);
            small.recycle();
            return full;
        }
    }

    /** 사진을 분할한다. 실패하면 null. */
    private static Seg segment(Bitmap source) {
        synchronized (LOCK) {
            if (interpreter == null) return null;
            int w = source.getWidth(), h = source.getHeight();
            if (w < 32 || h < 32) return null;
            int[] content = contentBox(source);
            if (content == null) return null;
            Seg seg = new Seg();
            seg.width = w;
            seg.height = h;
            seg.box = content;

            float[][][][] input = new float[1][SIZE][SIZE][3];
            int cw = content[2] - content[0], ch = content[3] - content[1];
            // 사진 영역을 정사각으로 letterbox(검정) 후 256으로 축소 — 학습 때와 같은 형태
            int side = Math.max(cw, ch);
            int padX = (side - cw) / 2, padY = (side - ch) / 2;
            seg.side = side;
            seg.padX = padX;
            seg.padY = padY;
            int[] row = new int[cw];
            for (int y = 0; y < SIZE; y++) {
                // 256 격자 y → 정사각(letterbox) 좌표 → 사진 좌표
                int relY = (int) ((long) y * side / SIZE) - padY;
                int sy = content[1] + relY;
                boolean rowIn = relY >= 0 && relY < ch;
                if (rowIn) source.getPixels(row, 0, cw, content[0], sy, cw, 1);
                for (int x = 0; x < SIZE; x++) {
                    int relX = (int) ((long) x * side / SIZE) - padX;
                    int sx = relX;
                    if (!rowIn || relX < 0 || relX >= cw) {
                        input[0][y][x][0] = 0f;
                        input[0][y][x][1] = 0f;
                        input[0][y][x][2] = 0f;
                    } else {
                        int px = row[sx];
                        input[0][y][x][0] = ((px >> 16) & 0xFF) / 255f;
                        input[0][y][x][1] = ((px >> 8) & 0xFF) / 255f;
                        input[0][y][x][2] = (px & 0xFF) / 255f;
                    }
                }
            }
            float[][][][] output = new float[1][SIZE][SIZE][6];
            try {
                interpreter.run(input, output);
            } catch (Throwable e) {
                return null;
            }
            float conf = 0f;
            int clothes = 0;
            for (int i = 0; i < SIZE * SIZE; i++) {
                int best = 0;
                float bestP = output[0][(i / SIZE)][(i % SIZE)][0];
                for (int k = 1; k < 6; k++) {
                    float v = output[0][i / SIZE][i % SIZE][k];
                    if (v > bestP) { bestP = v; best = k; }
                }
                seg.cls[i] = (byte) best;
                conf += bestP;
                if (best == 4) clothes++;
            }
            seg.meanConf = conf / (SIZE * SIZE);
            seg.clothesFrac = clothes / (float) (SIZE * SIZE);
            if (seg.meanConf < MIN_MEAN_CONF) return null;

            // 얼굴 = 가장 큰 얼굴 피부 덩어리(화면 아래 손·다리 제외)
            int[] face = largestFaceBlob(seg.cls);
            if (face != null) {
                // 256 좌표 → 정사각(letterbox) 좌표 → 사진 좌표
                int px0 = content[0] + Math.round(face[0] * side / (float) SIZE) - padX;
                int py0 = content[1] + Math.round(face[1] * side / (float) SIZE) - padY;
                int px1 = content[0] + Math.round(face[2] * side / (float) SIZE) - padX;
                int py1 = content[1] + Math.round(face[3] * side / (float) SIZE) - padY;
                seg.faceBoxPx = new int[]{Math.max(0, px0), Math.max(0, py0),
                        Math.min(w, px1), Math.min(h, py1)};
            }
            return seg;
        }
    }

    /** 256 격자에서 얼굴 피부(3)의 가장 큰 연결 덩어리 bbox. 아래 1/5에 붙은 것은 손으로 본다. */
    private static int[] largestFaceBlob(byte[] cls) {
        boolean[] seen = new boolean[cls.length];
        int[] best = null;
        int bestArea = 0;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int i = 0; i < cls.length; i++) {
            if (cls[i] != 3 || seen[i]) continue;
            int area = 0, x0 = SIZE, y0 = SIZE, x1 = 0, y1 = 0;
            q.clear();
            q.add(i);
            seen[i] = true;
            while (!q.isEmpty()) {
                int cur = q.poll();
                int cy = cur / SIZE, cx = cur % SIZE;
                area++;
                if (cx < x0) x0 = cx;
                if (cy < y0) y0 = cy;
                if (cx + 1 > x1) x1 = cx + 1;
                if (cy + 1 > y1) y1 = cy + 1;
                for (int d = 0; d < 4; d++) {
                    int ny = cy + (d == 0 ? 1 : d == 1 ? -1 : 0);
                    int nx = cx + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (ny < 0 || nx < 0 || ny >= SIZE || nx >= SIZE) continue;
                    int ni = ny * SIZE + nx;
                    if (!seen[ni] && cls[ni] == 3) {
                        seen[ni] = true;
                        q.add(ni);
                    }
                }
            }
            int cyMid = (y0 + y1) / 2;
            if (cyMid > SIZE * 0.80f) continue;                 // 화면 아래 = 손/다리
            if (area < SIZE * SIZE * 0.004f) continue;          // 너무 작은 조각
            if (area > bestArea) {
                bestArea = area;
                best = new int[]{x0, y0, x1, y1};
            }
        }
        return best;
    }

    /** 검은 레터박스를 잘라낸 사진 영역 {x0,y0,x1,y1}. 실패하면 전체. */
    private static int[] contentBox(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] row = new int[w];
        int top = -1, bottom = -1, left = w, right = -1;
        for (int y = 0; y < h; y++) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1);
            boolean any = false;
            for (int x = 0; x < w; x++) {
                int px = row[x];
                int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
                if (r > 12 || g > 12 || b > 12) {
                    any = true;
                    if (x < left) left = x;
                    if (x > right) right = x;
                }
            }
            if (any) {
                if (top < 0) top = y;
                bottom = y;
            }
        }
        if (top < 0 || right < 0) return new int[]{0, 0, w, h};
        return new int[]{left, top, right + 1, bottom + 1};
    }

    private static boolean[] dilate(boolean[] src, int radius) {
        if (radius <= 0) return src.clone();
        boolean[] out = new boolean[src.length];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (!src[y * SIZE + x]) continue;
                int y0 = Math.max(0, y - radius), y1 = Math.min(SIZE - 1, y + radius);
                int x0 = Math.max(0, x - radius), x1 = Math.min(SIZE - 1, x + radius);
                for (int ny = y0; ny <= y1; ny++) {
                    for (int nx = x0; nx <= x1; nx++) out[ny * SIZE + nx] = true;
                }
            }
        }
        return out;
    }

    private static boolean[] or(boolean[] a, boolean[] b) {
        boolean[] out = new boolean[a.length];
        for (int i = 0; i < a.length; i++) out[i] = a[i] || b[i];
        return out;
    }

    private static int[] maskBounds(Bitmap mask) {
        int w = mask.getWidth(), h = mask.getHeight();
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            mask.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                if ((row[x] & 0xFF) > 127) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    y1 = y;
                }
            }
        }
        return x1 < 0 ? null : new int[]{x0, y0, x1 + 1, y1 + 1};
    }

    private static long countWhite(Bitmap mask) {
        int w = mask.getWidth(), h = mask.getHeight();
        long count = 0;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            mask.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) if ((row[x] & 0xFF) > 127) count++;
        }
        return count;
    }

    static String sha256(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }
}
