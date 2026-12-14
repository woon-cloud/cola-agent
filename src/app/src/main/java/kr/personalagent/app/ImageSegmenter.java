package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

import org.tensorflow.lite.Interpreter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

/**
 * v0.10.29(104) 온디바이스 자동 인식(분할) 모듈.
 *
 * MediaPipe {@code selfie_multiclass_256x256.tflite}(6클래스: 0 배경 / 1 머리카락 /
 * 2 몸 피부 / 3 얼굴 피부 / 4 옷 / 5 기타)를 표준 TFLite 인터프리터로 돌려
 * ① 얼굴 상자(face-skin 성분 bbox) ② 턱선(jawY) ③ 옷 마스크 ④ 보호 마스크
 * (얼굴 피부 + 머리카락)를 만든다. 예전처럼 얼굴 검출 실패 시 추정치로 밀지 않고
 * 안전 실패(이유 한 줄)로 끝낸다.
 *
 * 모델은 APK에 넣지 않고 SD 모델과 같은 방식으로 첫 사용 때 내려받아
 * SHA-256을 검증한다(16,371,837B / c6748b1253…07e0e0). 사진은 폰 밖으로 나가지 않는다.
 */
public final class ImageSegmenter {
    private ImageSegmenter() {}

    public static final String MODEL_NAME = "selfie_multiclass_256x256";
    public static final String MODEL_URL =
            "https://storage.googleapis.com/mediapipe-models/image_segmenter/"
                    + "selfie_multiclass_256x256/float32/latest/selfie_multiclass_256x256.tflite";
    public static final long MODEL_BYTES = 16371837L;
    public static final String MODEL_SHA256 =
            "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0";

    public static final String FACE_NOT_FOUND = "얼굴 피부 영역을 찾지 못했어요. 얼굴이 크게 나온 사진으로 다시 시도해 주세요.";
    public static final String CLOTHES_NOT_FOUND = "옷 영역을 찾지 못했어요. 상의가 잘 보이는 사진으로 다시 시도해 주세요.";

    static final int CLS_BG = 0, CLS_HAIR = 1, CLS_BODY = 2, CLS_FACE = 3, CLS_CLOTHES = 4, CLS_OTHER = 5;
    private static final int INPUT = 256;

    /** 분할 결과. 좌표는 모두 source 비트맵 기준 픽셀이다. */
    public static final class Result {
        public final int[] faceBox;        // {x0,y0,x1,y1}
        public final int jawY;             // 턱선 y(px)
        public final Bitmap clothesMask;   // 흰색=바꿀 영역(옷), 검정=원본 유지
        public final Bitmap protectMask;   // 흰색=얼굴 피부·머리카락(원본 100% 유지)
        public final int[] contentBox;     // {x,y,w,h} 검은 띠를 뺀 콘텐츠 영역
        public final int maskPct;          // 콘텐츠 영역 대비 마스크 비율
        public final int clothesCoveredPct;
        public final int faceInMaskPct;
        public final int hairInMaskPct;
        public final float meanConf;
        public final float faceConf;
        public final long elapsedMs;
        public final String failReason;    // null이면 성공

        private Result(int[] faceBox, int jawY, Bitmap clothesMask, Bitmap protectMask,
                       int[] contentBox, int maskPct, int clothesCoveredPct,
                       int faceInMaskPct, int hairInMaskPct, float meanConf,
                       float faceConf, long elapsedMs, String failReason) {
            this.faceBox = faceBox;
            this.jawY = jawY;
            this.clothesMask = clothesMask;
            this.protectMask = protectMask;
            this.contentBox = contentBox;
            this.maskPct = maskPct;
            this.clothesCoveredPct = clothesCoveredPct;
            this.faceInMaskPct = faceInMaskPct;
            this.hairInMaskPct = hairInMaskPct;
            this.meanConf = meanConf;
            this.faceConf = faceConf;
            this.elapsedMs = elapsedMs;
            this.failReason = failReason;
        }

        static Result fail(String reason) {
            return new Result(null, -1, null, null, null, 0, 0, 0, 0, 0f, 0f, 0L, reason);
        }

        public boolean ok() { return failReason == null; }
    }

    public static File modelFile(Context context) {
        File dir = new File(context.getFilesDir(), "image");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, MODEL_NAME + ".tflite");
    }

    /** 모델이 준비됐는지. 크기가 정확히 맞아야 한다(잘린 파일 방지). */
    public static boolean ready(Context context) {
        File f = modelFile(context);
        return f.exists() && f.length() == MODEL_BYTES;
    }

    public static long downloadedBytes(Context context) {
        File f = modelFile(context);
        if (f.exists()) return f.length();
        File part = new File(f.getParentFile(), f.getName() + ".part");
        return part.exists() ? part.length() : 0L;
    }

    /**
     * 모델을 내려받고 SHA-256을 검증한다(이어받기 지원). 실패하면 예외.
     * 16MB라 보통 수 초 안에 끝난다.
     */
    public static void download(Context context, ImageEngine.Progress progress) throws Exception {
        if (ready(context)) return;
        if (!downloading.compareAndSet(false, true)) {
            throw new IllegalStateException("자동 인식 모델을 이미 내려받고 있어요.");
        }
        try {
            File out = modelFile(context);
            File part = new File(out.getParentFile(), out.getName() + ".part");
            long existing = part.exists() ? part.length() : 0L;
            HttpURLConnection conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            conn.connect();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) {
                throw new IllegalStateException("자동 인식 모델 다운로드 실패 (" + code + ")");
            }
            boolean append = code == 206 && existing > 0;
            long done = append ? existing : 0L;
            long startMs = System.currentTimeMillis();
            long startDone = done;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(part, append)) {
                byte[] buf = new byte[65536];
                int n;
                long lastReport = 0L;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (progress != null && now - lastReport > 400) {
                        lastReport = now;
                        double rate = (done - startDone) * 1000.0 / Math.max(1L, now - startMs);
                        long eta = rate > 0 ? (long) ((MODEL_BYTES - done) / rate) : -1L;
                        progress.on(done, MODEL_BYTES, eta);
                    }
                }
            }
            if (part.length() != MODEL_BYTES) {
                throw new IllegalStateException("자동 인식 모델이 덜 받아졌어요(" + part.length()
                        + "/" + MODEL_BYTES + "). 다시 시도하면 이어받아요.");
            }
            String hash = sha256(part);
            if (!MODEL_SHA256.equalsIgnoreCase(hash)) {
                part.delete();
                throw new IllegalStateException("자동 인식 모델 검증에 실패했어요(sha256 " + hash + ").");
            }
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new IllegalStateException("모델 파일을 옮기지 못했어요.");
            if (progress != null) progress.on(MODEL_BYTES, MODEL_BYTES, 0L);
        } finally {
            downloading.set(false);
        }
    }

    /** 첫 사용 시 자동 다운로드. 실패하면 이유를 담아 null. */
    public static String ensureModel(Context context, ImageEngine.Progress progress) {
        if (ready(context)) return null;
        try {
            download(context, progress);
            return null;
        } catch (Throwable e) {
            return e.getMessage() == null ? "자동 인식 모델을 준비하지 못했어요." : e.getMessage();
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean downloading =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final Object LOCK = new Object();
    private static final WeakHashMap<Bitmap, Result> CACHE = new WeakHashMap<>();
    private static Interpreter interpreter;
    private static File interpreterFor;
    private static String interpreterError;

    /** 사진 한 장을 분할한다. 같은 비트맵은 결과를 재사용한다(작업 한 판에 한 번). */
    public static Result analyse(Context context, Bitmap source) {
        if (source == null) return Result.fail("사진을 읽지 못했어요.");
        File file = modelFile(context);
        if (!file.exists() || file.length() != MODEL_BYTES) {
            return Result.fail("자동 인식 모델이 아직 없어요.");
        }
        synchronized (LOCK) {
            Result cached = CACHE.get(source);
            if (cached != null) return cached;
            Result r = run(file, source);
            CACHE.put(source, r);
            return r;
        }
    }

    /** 사진 한 판이 끝나면 호출해 결과·비트맵 참조를 놓아준다. */
    public static void clearCache() {
        synchronized (LOCK) { CACHE.clear(); }
    }

    private static Result run(File model, Bitmap source) {
        long startMs = System.currentTimeMillis();
        try {
            int w = source.getWidth(), h = source.getHeight();
            int[] content = ImageEngine.contentRect(source);   // {x,y,w,h}
            int cx = content[0], cy = content[1], cw = content[2], ch = content[3];
            if (cw < 48 || ch < 48) return Result.fail("사진이 너무 작아요.");

            // ── 1. 콘텐츠를 256 정사각에 letterbox(비율 유지)로 넣는다.
            int side = Math.max(cw, ch);
            float scale = (float) INPUT / side;
            int tw = Math.max(1, Math.round(cw * scale));
            int th = Math.max(1, Math.round(ch * scale));
            int ox = (INPUT - tw) / 2, oy = (INPUT - th) / 2;
            Bitmap contentBmp = Bitmap.createBitmap(source, cx, cy, cw, ch);
            Bitmap square = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(square);
            canvas.drawColor(Color.BLACK);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(contentBmp, null,
                    new Rect(ox, oy, ox + tw, oy + th), paint);

            float[][][][] input = new float[1][INPUT][INPUT][3];
            int[] px = new int[INPUT * INPUT];
            square.getPixels(px, 0, INPUT, 0, 0, INPUT, INPUT);
            for (int y = 0; y < INPUT; y++) {
                for (int x = 0; x < INPUT; x++) {
                    int p = px[y * INPUT + x];
                    input[0][y][x][0] = ((p >> 16) & 0xFF) / 255f;
                    input[0][y][x][1] = ((p >> 8) & 0xFF) / 255f;
                    input[0][y][x][2] = (p & 0xFF) / 255f;
                }
            }
            square.recycle();
            contentBmp.recycle();

            float[][][][] output = new float[1][INPUT][INPUT][6];
            Interpreter engine = engine(model);
            if (engine == null) {
                return Result.fail("자동 인식 엔진을 열지 못했어요" +
                        (interpreterError == null ? "." : "(" + interpreterError + ")"));
            }
            engine.run(input, output);

            // ── 2. 클래스 맵(256) + 평균 신뢰도. 출력은 logit이라 softmax로 확률로 바꾼다.
            byte[] cls = new byte[INPUT * INPUT];
            float[] maxProb = new float[INPUT * INPUT];
            float confSum = 0f;
            for (int y = 0; y < INPUT; y++) {
                for (int x = 0; x < INPUT; x++) {
                    float max = output[0][y][x][0];
                    int bestK = 0;
                    for (int k = 1; k < 6; k++) {
                        float v = output[0][y][x][k];
                        if (v > max) { max = v; bestK = k; }
                    }
                    float sum = 0f;
                    for (int k = 0; k < 6; k++) sum += (float) Math.exp(output[0][y][x][k] - max);
                    float prob = 1f / Math.max(1e-6f, sum);
                    cls[y * INPUT + x] = (byte) bestK;
                    maxProb[y * INPUT + x] = prob;
                    confSum += prob;
                }
            }

            // ── 3. 얼굴 피부 성분: 가장 큰 덩어리(콘텐츠 1% 이상, 위쪽 70%)
            List<Blob> faces = blobs(cls, ox, oy, tw, th, CLS_FACE);
            Blob face = null;
            int minArea = Math.max(64, Math.round(tw * th * 0.01f));
            for (Blob b : faces) {
                if (b.area < minArea) continue;
                float relY = (b.cy - oy) / (float) th;
                if (relY > 0.70f) continue;
                if (face == null || b.area > face.area) face = b;
            }
            if (face == null) return Result.fail(FACE_NOT_FOUND);
            // 얼굴 덩어리의 평균 확률이 너무 낮으면 추정으로 밀지 않고 멈춘다.
            float faceConf = 0f;
            int faceCells = 0;
            for (int y = face.y0; y < face.y1; y++) {
                for (int x = face.x0; x < face.x1; x++) {
                    int i = y * INPUT + x;
                    if (cls[i] != (byte) CLS_FACE) continue;
                    faceConf += maxProb[i];
                    faceCells++;
                }
            }
            faceConf = faceCells == 0 ? 0f : faceConf / faceCells;
            if (faceConf < 0.45f) {
                return Result.fail("얼굴을 확신할 수 없어 멈췄어요(신뢰도 "
                        + Math.round(faceConf * 100) + "%). 얼굴이 잘 보이는 사진으로 다시 시도해 주세요.");
            }

            // 얇은 슬리버를 뺀 단단한 bbox(행/열 질량 3% 기준)
            int[] rb = robustBox(cls, CLS_FACE, face, ox, oy, tw, th);
            int fx0 = cx + Math.round((rb[0] - ox) * (float) cw / tw);
            int fy0 = cy + Math.round((rb[1] - oy) * (float) ch / th);
            int fx1 = cx + Math.round((rb[2] - ox) * (float) cw / tw);
            int fy1 = cy + Math.round((rb[3] - oy) * (float) ch / th);
            fx0 = Math.max(cx, Math.min(cx + cw - 1, fx0));
            fx1 = Math.max(fx0 + 1, Math.min(cx + cw, fx1));
            fy0 = Math.max(cy, Math.min(cy + ch - 1, fy0));
            fy1 = Math.max(fy0 + 1, Math.min(cy + ch, fy1));
            int jawY = fy1;

            // ── 4. 옷 마스크: 옷 클래스 − (얼굴 피부·머리카락), 턱선 위는 강제로 0
            int jawRow = oy + Math.round((jawY - cy) * (float) th / ch);
            byte[] maskCells = new byte[INPUT * INPUT];
            int clothesTotal = 0, maskCount = 0, clothesInMask = 0;
            int faceTotal = 0, faceInMask = 0, hairTotal = 0, hairInMask = 0;
            for (int y = oy; y < oy + th; y++) {
                for (int x = ox; x < ox + tw; x++) {
                    int i = y * INPUT + x;
                    int k = cls[i];
                    boolean faceOrHair = (k == CLS_FACE || k == CLS_HAIR);
                    if (k == CLS_FACE) faceTotal++;
                    if (k == CLS_HAIR) hairTotal++;
                    if (k == CLS_CLOTHES) clothesTotal++;
                    boolean inMask = (k == CLS_CLOTHES) && !faceOrHair && y >= jawRow;
                    if (inMask) {
                        maskCells[i] = 1;
                        maskCount++;
                        clothesInMask++;
                        if (k == CLS_FACE) faceInMask++;
                        if (k == CLS_HAIR) hairInMask++;
                    }
                }
            }
            // 작은 티끌(콘텐츠 0.5% 미만) 제거
            int speck = Math.max(16, Math.round(tw * th * 0.005f));
            for (Blob b : blobs(maskCells, ox, oy, tw, th, 1)) {
                if (b.area >= speck) continue;
                for (int y = b.y0; y < b.y1; y++) {
                    for (int x = b.x0; x < b.x1; x++) {
                        int i = y * INPUT + x;
                        if (maskCells[i] != 0) { maskCells[i] = 0; maskCount--; }
                    }
                }
            }
            if (maskCount == 0) return Result.fail(CLOTHES_NOT_FOUND);
            // 티끌 제거 뒤 다시 센다(정확한 수치)
            clothesInMask = 0; faceInMask = 0; hairInMask = 0;
            for (int y = oy; y < oy + th; y++) {
                for (int x = ox; x < ox + tw; x++) {
                    int i = y * INPUT + x;
                    if (maskCells[i] == 0) continue;
                    int k = cls[i];
                    if (k == CLS_CLOTHES) clothesInMask++;
                    if (k == CLS_FACE) faceInMask++;
                    if (k == CLS_HAIR) hairInMask++;
                }
            }

            // ── 5. 마스크·보호 비트맵을 원본 크기로 되돌린다(최근접 확대).
            Bitmap mask = project(maskCells, ox, oy, tw, th, cx, cy, cw, ch, w, h);
            byte[] protectCells = new byte[INPUT * INPUT];
            for (int y = 0; y < INPUT; y++) {
                for (int x = 0; x < INPUT; x++) {
                    int k = cls[y * INPUT + x];
                    if (k == CLS_FACE || k == CLS_HAIR) protectCells[y * INPUT + x] = 1;
                }
            }
            Bitmap protect = project(protectCells, ox, oy, tw, th, cx, cy, cw, ch, w, h);

            int maskPct = Math.round(maskCount * 100f / Math.max(1, tw * th));
            int covered = clothesTotal == 0 ? 0
                    : Math.round(clothesInMask * 100f / clothesTotal);
            int facePct = faceTotal == 0 ? 0 : Math.round(faceInMask * 100f / faceTotal);
            int hairPct = hairTotal == 0 ? 0 : Math.round(hairInMask * 100f / hairTotal);
            float conf = confSum / (INPUT * INPUT);
            return new Result(new int[]{fx0, fy0, fx1, fy1}, jawY, mask, protect,
                    new int[]{cx, cy, cw, ch}, maskPct, covered, facePct, hairPct,
                    conf, faceConf, System.currentTimeMillis() - startMs, null);
        } catch (Throwable e) {
            return Result.fail("자동 인식에 실패했어요: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** 클래스 맵을 원본 크기 흑백 마스크 비트맵으로 확대해 콘텐츠 위치에 붙인다. */
    private static Bitmap project(byte[] cells, int ox, int oy, int tw, int th,
                                  int cx, int cy, int cw, int ch, int w, int h) {
        int[] small = new int[INPUT * INPUT];
        for (int i = 0; i < small.length; i++) {
            small[i] = cells[i] != 0 ? 0xFFFFFFFF : 0xFF000000;
        }
        Bitmap src = Bitmap.createBitmap(small, INPUT, INPUT, Bitmap.Config.ARGB_8888);
        Bitmap crop = Bitmap.createBitmap(src, ox, oy, tw, th);
        Bitmap scaled = Bitmap.createScaledBitmap(crop, cw, ch, false);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(scaled, cx, cy, null);
        src.recycle();
        if (crop != src) crop.recycle();
        if (scaled != crop) scaled.recycle();
        return out;
    }

    /** 한 성분(연결 요소) 정보. 좌표는 256 클래스 맵 기준. */
    private static final class Blob {
        int area, x0, y0, x1, y1;
        float cx, cy;
    }

    /** 콘텐츠 영역 안에서 값이 target인 4연결 성분을 모두 찾는다. */
    private static List<Blob> blobs(byte[] cls, int ox, int oy, int tw, int th, int target) {
        List<Blob> out = new ArrayList<>();
        boolean[] seen = new boolean[INPUT * INPUT];
        int[] stack = new int[INPUT * INPUT];
        for (int y = oy; y < oy + th; y++) {
            for (int x = ox; x < ox + tw; x++) {
                int start = y * INPUT + x;
                if (seen[start] || (cls[start] & 0xFF) != target) continue;
                Blob b = new Blob();
                b.x0 = x; b.y0 = y; b.x1 = x + 1; b.y1 = y + 1;
                int sp = 0;
                stack[sp++] = start;
                seen[start] = true;
                long sumX = 0, sumY = 0;
                while (sp > 0) {
                    int i = stack[--sp];
                    int px = i % INPUT, py = i / INPUT;
                    b.area++;
                    sumX += px; sumY += py;
                    if (px < b.x0) b.x0 = px;
                    if (py < b.y0) b.y0 = py;
                    if (px + 1 > b.x1) b.x1 = px + 1;
                    if (py + 1 > b.y1) b.y1 = py + 1;
                    for (int d = 0; d < 4; d++) {
                        int nx = px + (d == 0 ? 1 : d == 1 ? -1 : 0);
                        int ny = py + (d == 2 ? 1 : d == 3 ? -1 : 0);
                        if (nx < ox || nx >= ox + tw || ny < oy || ny >= oy + th) continue;
                        int ni = ny * INPUT + nx;
                        if (seen[ni] || (cls[ni] & 0xFF) != target) continue;
                        seen[ni] = true;
                        stack[sp++] = ni;
                    }
                }
                b.cx = sumX / (float) Math.max(1, b.area);
                b.cy = sumY / (float) Math.max(1, b.area);
                out.add(b);
            }
        }
        Collections.sort(out, new Comparator<Blob>() {
            @Override public int compare(Blob a, Blob b) { return b.area - a.area; }
        });
        return out;
    }

    /**
     * 성분 bbox 안에서 행·열 질량이 최대치의 rel 이상인 구간만 남긴 단단한 bbox.
     * 앞머리 사이로 보이는 얇은 피부 슬리버가 상자를 위로 늘리는 것을 막는다.
     */
    private static int[] robustBox(byte[] cls, int target, Blob blob,
                                   int ox, int oy, int tw, int th) {
        int iw = Math.max(1, blob.x1 - blob.x0), ih = Math.max(1, blob.y1 - blob.y0);
        int[] rows = new int[ih], cols = new int[iw];
        for (int y = blob.y0; y < blob.y1; y++) {
            for (int x = blob.x0; x < blob.x1; x++) {
                if ((cls[y * INPUT + x] & 0xFF) != target) continue;
                rows[y - blob.y0]++;
                cols[x - blob.x0]++;
            }
        }
        int maxRow = 1, maxCol = 1;
        for (int v : rows) maxRow = Math.max(maxRow, v);
        for (int v : cols) maxCol = Math.max(maxCol, v);
        int ry0 = 0, ry1 = ih - 1, rx0 = 0, rx1 = iw - 1;
        while (ry0 < ih - 1 && rows[ry0] < maxRow * 0.03f) ry0++;
        while (ry1 > ry0 && rows[ry1] < maxRow * 0.03f) ry1--;
        while (rx0 < iw - 1 && cols[rx0] < maxCol * 0.03f) rx0++;
        while (rx1 > rx0 && cols[rx1] < maxCol * 0.03f) rx1--;
        return new int[]{blob.x0 + rx0, blob.y0 + ry0, blob.x0 + rx1 + 1, blob.y0 + ry1 + 1};
    }

    private static Interpreter engine(File model) {
        synchronized (LOCK) {
            if (interpreter != null && model.equals(interpreterFor)) return interpreter;
            closeEngine();
            try {
                Interpreter.Options opts = new Interpreter.Options();
                int cores = Runtime.getRuntime().availableProcessors();
                opts.setNumThreads(Math.max(2, Math.min(4, cores - 1)));
                interpreter = new Interpreter(model, opts);
                interpreterFor = model;
                interpreterError = null;
            } catch (Throwable e) {
                interpreter = null;
                interpreterFor = model;
                interpreterError = e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage();
            }
            return interpreter;
        }
    }

    /** 엔진을 닫는다. 생성 전 메모리를 비울 때 함께 부른다. */
    public static void closeEngine() {
        synchronized (LOCK) {
            if (interpreter != null) {
                try { interpreter.close(); } catch (Throwable ignored) { }
                interpreter = null;
            }
            CACHE.clear();
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(java.util.Locale.US, "%02x", b));
        return sb.toString();
    }
}
