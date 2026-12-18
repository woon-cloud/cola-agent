package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;

import org.tensorflow.lite.Interpreter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;

/**
 * MediaPipe SelfieMulticlass(Apache-2.0) 온디바이스 분할.
 * tasks-vision 없이 LiteRT 인터프리터만 쓴다. 모델은 첫 사용 때 한 번 내려받고
 * 크기와 SHA-256이 맞을 때만 쓴다. 사진은 폰 밖으로 나가지 않는다.
 * 클래스: 0 배경, 1 머리카락, 2 몸 피부, 3 얼굴 피부, 4 옷, 5 기타.
 */
public final class AutoSegmentation {
    public static final long MODEL_BYTES = 16371837L;
    public static final String MODEL_SHA256 =
            "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0";
    private static final String MODEL_URL =
            "https://storage.googleapis.com/mediapipe-models/image_segmenter/"
                    + "selfie_multiclass_256x256/float32/latest/"
                    + "selfie_multiclass_256x256.tflite";
    private static final int SIZE = 256;

    private AutoSegmentation() {}

    public static final class Result {
        public final Bitmap mask;
        public final float[] faceBox; // 원본 좌표 x, y, width, height (0~1)
        public final float jawY; // 원본 좌표
        public final float maskTop; // 원본 좌표
        public final float[] trimmedFaceBox;
        public final float trimmedJawY;
        public final float trimmedMaskTop;
        public final int[] trimCrop; // 원본에서 잘라낸 {x,y,width,height}
        public final int sourceWidth;
        public final int sourceHeight;
        public final float facePct;
        public final float hairPct;
        public final float clothesPct;
        public final float maskPct;
        public final float clothesCoveragePct;
        public final int faceProtectPx;
        public final int hairProtectPx;
        public final long inferenceMs;
        public final int chestWpx;
        public final float chestWPct;
        public final int faceWpx;
        public final int chestRunWpx;
        public final float skinWedgePct;
        public final float wedgeSkinPct;
        public final float chestMaskPct;
        public final float hairEatenPct;
        public final float hairInMaskPct;
        /** 중앙 쐐기(트림 좌표 비율): cx, top, bottom, halfTop, halfBottom. */
        public final float[] wedge;
        public final float clothInMaskPct;
        public final float shlCutPct;
        public final float armCutPct;
        public final String armCls;
        public final float neckSkinPct;
        public final Bitmap hairMask;
        public final Bitmap clothesMask;
        public final boolean clothesFallback;
        public final float estimatedMaskPct;
        /** 175: 추정 몸통 하단(트림 좌표 비율). 폴백 아니면 1. */
        public final float estimatedBottomY;
        /** 182: 원본 구도 표기(피부 좌/우/하단 분포). 사진 없이 판정 구분용. */
        public final String pose182;
        public final long fallbackProtect182Removed;
        public final String diagnostic;

        Result(Bitmap mask, float[] faceBox, float jawY, float maskTop,
               float[] trimmedFaceBox, float trimmedJawY, float trimmedMaskTop,
               int[] trimCrop, int sourceWidth, int sourceHeight,
               float facePct, float hairPct, float clothesPct, float maskPct,
               float clothesCoveragePct, int faceProtectPx, int hairProtectPx,
               long inferenceMs, int chestWpx, float chestWPct, int faceWpx, int chestRunWpx,
               float skinWedgePct, float wedgeSkinPct, float chestMaskPct,
               float hairEatenPct, float hairInMaskPct, float[] wedge,
               float clothInMaskPct, float shlCutPct, float armCutPct,
               String armCls, float neckSkinPct, Bitmap hairMask, Bitmap clothesMask,
               boolean clothesFallback, float estimatedMaskPct,
               float estimatedBottomY, String pose182,
               long fallbackProtect182Removed) {
            this.mask = mask;
            this.faceBox = faceBox;
            this.jawY = jawY;
            this.maskTop = maskTop;
            this.trimmedFaceBox = trimmedFaceBox;
            this.trimmedJawY = trimmedJawY;
            this.trimmedMaskTop = trimmedMaskTop;
            this.trimCrop = trimCrop;
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.facePct = facePct;
            this.hairPct = hairPct;
            this.clothesPct = clothesPct;
            this.maskPct = maskPct;
            this.clothesCoveragePct = clothesCoveragePct;
            this.faceProtectPx = faceProtectPx;
            this.hairProtectPx = hairProtectPx;
            this.inferenceMs = inferenceMs;
            this.chestWpx = chestWpx;
            this.chestWPct = chestWPct;
            this.faceWpx = faceWpx;
            this.chestRunWpx = chestRunWpx;
            this.skinWedgePct = skinWedgePct;
            this.wedgeSkinPct = wedgeSkinPct;
            this.chestMaskPct = chestMaskPct;
            this.hairEatenPct = hairEatenPct;
            this.hairInMaskPct = hairInMaskPct;
            this.wedge = wedge;
            this.clothInMaskPct = clothInMaskPct;
            this.shlCutPct = shlCutPct;
            this.armCutPct = armCutPct;
            this.armCls = armCls;
            this.neckSkinPct = neckSkinPct;
            this.hairMask = hairMask;
            this.clothesMask = clothesMask;
            this.clothesFallback = clothesFallback;
            this.estimatedMaskPct = estimatedMaskPct;
            this.estimatedBottomY = estimatedBottomY;
            this.pose182 = pose182 == null ? "" : pose182;
            this.fallbackProtect182Removed = fallbackProtect182Removed;
            // 105: 핵심 숫자(chestW 등)를 앞줄에 둬 잘리지 않게 하고 2줄로 나눈다.
            // 111(피클): 못 받던 숫자를 1줄로. 잘림은 shortLine 400자였다.
            this.diagnostic = String.format(java.util.Locale.US,
                    "clothInMask%%=%.1f · armCls %s · shlCut%%=%.1f · armCut%%=%.1f · neckSkin%%=%.1f(목표30)"
                            + "\nwedgeW=%dpx(%.0f%%) · faceW=%dpx · chestRun=%dpx · wedgeCut%%=%.1f · wedgeSkin%%=%.1f"
                            + " · hairEaten%%=%.1f · hairInMask%%=%.1f · clothesCover%%=%.1f · chestMask%%=%.1f"
                            + "\narmProtect=on · shoulderProtect=on · faceSrc=분할 · trim[%d,%d,%d,%d]"
                            + " · segFace %.1f%% · segHair %.1f%% · segClothes %.1f%% · segMask %.1f%%"
                            + " · protectFace %dpx · protectHair %dpx · segMs %d"
                            + " · clothesFallback174=%s · estMask%%=%.1f · estBottom175=%.2f"
                            + " · pose182[%s] · fallbackProtect182=제거%dpx",
                    clothInMaskPct, armCls, shlCutPct, armCutPct, neckSkinPct,
                    chestWpx, chestWPct, faceWpx, chestRunWpx, skinWedgePct, wedgeSkinPct,
                    hairEatenPct, hairInMaskPct, clothesCoveragePct, chestMaskPct,
                    trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                    facePct, hairPct, clothesPct, maskPct,
                    faceProtectPx, hairProtectPx, inferenceMs,
                    clothesFallback ? "on" : "off", estimatedMaskPct,
                    estimatedBottomY, this.pose182,
                    fallbackProtect182Removed);
        }

        public boolean trimmedDimsPublic(int width, int height) {
            return trimmedDims(width, height)
                    || (width == trimCrop[2] && height == trimCrop[3]);
        }

        private boolean trimmedDims(int width, int height) {
            return width == trimCrop[2] && height == trimCrop[3]
                    && !(width == sourceWidth && height == sourceHeight);
        }

        public float[] faceBoxFor(int width, int height) {
            return trimmedDims(width, height) ? trimmedFaceBox : faceBox;
        }

        public float jawYFor(int width, int height) {
            return trimmedDims(width, height) ? trimmedJawY : jawY;
        }

        public float maskTopFor(int width, int height) {
            return trimmedDims(width, height) ? trimmedMaskTop : maskTop;
        }

        /** detectFace 형식(cx, cy, radius)으로 바꾼다. */
        public float[] faceCircle() {
            return faceCircleFor(sourceWidth, sourceHeight);
        }

        public float[] faceCircleFor(int width, int height) {
            float[] box = faceBoxFor(width, height);
            float cx = box[0] + box[2] / 2f;
            float cy = box[1] + box[3] / 2f;
            float r = Math.max(0.08f, Math.min(0.35f, box[2] / 2f));
            return new float[]{cx, cy, r};
        }
    }

    public static File modelFile(Context context) {
        return new File(new File(context.getFilesDir(), "models"),
                "selfie_multiclass_256x256.tflite");
    }

    public static boolean modelReady(Context context) {
        File f = modelFile(context);
        return f.isFile() && f.length() == MODEL_BYTES;
    }

    /** 모델이 없으면 내려받고 해시를 검증한다. 실패하면 이유를 담아 던진다. */
    public static File ensureModel(Context context) throws Exception {
        File f = modelFile(context);
        if (f.isFile() && f.length() == MODEL_BYTES
                && MODEL_SHA256.equals(sha256(f))) {
            return f;
        }
        File dir = f.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("자동 인식 모델 폴더를 만들지 못했어요.");
        }
        File tmp = new File(dir, f.getName() + ".part");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(120000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(
                        "자동 인식 모델 다운로드에 실패했어요. (HTTP " + code + ")");
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            if (e instanceof IllegalStateException) throw e;
            throw new IllegalStateException(
                    "자동 인식 모델을 받지 못해 안전하게 멈췄어요. 네트워크를 확인해 주세요. ("
                            + e.getClass().getSimpleName() + ")", e);
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (tmp.length() != MODEL_BYTES || !MODEL_SHA256.equals(sha256(tmp))) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IllegalStateException(
                    "자동 인식 모델 파일이 손상돼 안전하게 멈췄어요. 다시 시도해 주세요.");
        }
        if (f.exists() && !f.delete()) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IllegalStateException("자동 인식 모델을 교체하지 못했어요.");
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IllegalStateException("자동 인식 모델을 저장하지 못했어요.");
        }
        return f;
    }

    private static String sha256(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 옷 클래스만 내부 생성 영역으로 변환한다.
     * 검은 레터박스를 먼저 잘라 분할하고, 결과 좌표는 원본으로 역변환한다.
     * 얼굴 피부 보호 팽창과 머리카락 보호 팽창은 분리한다.
     * 얼굴이나 옷을 충분히 찾지 못하면 안전하게 실패한다.
     */
    public static Result segmentClothes(Context context, Bitmap source) throws Exception {
        if (source == null) throw new IllegalStateException("사진이 없어요.");
        File model = ensureModel(context);
        int[] trimCrop = ImageEngine.blackBorderCrop(source);
        Bitmap trimmed = ImageEngine.cropBitmap(source, trimCrop);
        Bitmap small = Bitmap.createScaledBitmap(trimmed, SIZE, SIZE, true);
        int[] px = new int[SIZE * SIZE];
        small.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        ByteBuffer input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4)
                .order(ByteOrder.nativeOrder());
        for (int p : px) {
            input.putFloat((((p >> 16) & 0xFF) - 127.5f) / 127.5f);
            input.putFloat((((p >> 8) & 0xFF) - 127.5f) / 127.5f);
            input.putFloat(((p & 0xFF) - 127.5f) / 127.5f);
        }
        input.rewind();
        float[][][][] output = new float[1][SIZE][SIZE][6];
        long started = System.currentTimeMillis();
        try (FileInputStream fis = new FileInputStream(model)) {
            MappedByteBuffer mapped = fis.getChannel()
                    .map(FileChannel.MapMode.READ_ONLY, 0, model.length());
            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(4);
            try (Interpreter interpreter = new Interpreter(mapped, options)) {
                interpreter.run(input, output);
            }
        } catch (Throwable e) {
            throw new IllegalStateException(
                    "자동 인식 모델을 실행하지 못해 안전하게 멈췄어요. ("
                            + e.getClass().getSimpleName() + ")", e);
        }
        long inferenceMs = System.currentTimeMillis() - started;

        int[] cls = new int[SIZE * SIZE];
        long[] counts = new long[6];
        int faceMinX = SIZE, faceMinY = SIZE, faceMaxX = -1, faceMaxY = -1;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float[] scores = output[0][y][x];
                int best = 0;
                for (int c = 1; c < 6; c++) if (scores[c] > scores[best]) best = c;
                cls[y * SIZE + x] = best;
                counts[best]++;
                if (best == 3) {
                    faceMinX = Math.min(faceMinX, x);
                    faceMinY = Math.min(faceMinY, y);
                    faceMaxX = Math.max(faceMaxX, x);
                    faceMaxY = Math.max(faceMaxY, y);
                }
            }
        }
        float total = SIZE * SIZE;
        float facePct = counts[3] * 100f / total;
        float hairPct = counts[1] * 100f / total;
        float clothesPct = counts[4] * 100f / total;
        if (faceMaxX < 0 || facePct < 0.20f) {
            throw new IllegalStateException(String.format(java.util.Locale.US,
                    "얼굴을 자동으로 찾지 못해 안전하게 멈췄어요. faceSrc=분할 · trim[%d,%d,%d,%d]"
                            + " · segFace %.1f%% · segClothes %.1f%%",
                    trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                    facePct, clothesPct));
        }
        // 174: 기존 3% 게이트는 얼굴 클로즈업 구도(173 실기기 2.7%)에서
        // 시작 전에 중단시켰다. 옷을 전혀 못 찾은 극단에서만 중단하고,
        // 작게라도 찾으면 얼굴 아래 몸통 추정 폴백으로 진행한다.
        if (ClothesFallback.shouldAbort(clothesPct)) {
            throw new IllegalStateException(String.format(java.util.Locale.US,
                    "옷 영역을 찾지 못해 안전하게 멈췄어요. faceSrc=분할 · trim[%d,%d,%d,%d]"
                            + " · segFace %.1f%% · segClothes %.1f%% · clothesFallback174=abort",
                    trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                    facePct, clothesPct));
        }
        boolean clothesFallback = ClothesFallback.isFallback(clothesPct);
        float[] trimmedFaceBox = new float[]{
                faceMinX / (float) SIZE,
                faceMinY / (float) SIZE,
                (faceMaxX - faceMinX + 1) / (float) SIZE,
                (faceMaxY - faceMinY + 1) / (float) SIZE};
        float trimmedJawY = (faceMaxY + 1) / (float) SIZE;

        // 보호 팽창 px는 피클 사전 검증 마스크 폭 711px 기준이다.
        // 작업 해상도가 달라도 같은 상대 크기가 되게 환산한다.
        int workW = trimmed.getWidth();
        int workH = trimmed.getHeight();
        float workScale = Math.min(1f, 1024f / Math.max(workW, workH));
        if (workScale < 1f) {
            workW = Math.max(8, Math.round(workW * workScale));
            workH = Math.max(8, Math.round(workH * workScale));
        }
        float pxScale = workW / 711f;
        int faceProtectPx = Math.max(1, Math.round(18f * pxScale));
        int genDilatePx = Math.max(1, Math.round(2f * workW / SIZE));

        boolean[] face = new boolean[workW * workH];
        boolean[] hair = new boolean[workW * workH];
        boolean[] clothes = new boolean[workW * workH];
        boolean[] bodySkin = new boolean[workW * workH];
        for (int y = 0; y < workH; y++) {
            int sy = Math.min(SIZE - 1, y * SIZE / workH);
            for (int x = 0; x < workW; x++) {
                int sx = Math.min(SIZE - 1, x * SIZE / workW);
                int c = cls[sy * SIZE + sx];
                int i = y * workW + x;
                face[i] = c == 3;
                hair[i] = c == 1;
                // 몸 피부(팔·어깨·목)는 생성 영역에서 제외한다(104 팔 얇아짐 지적).
                bodySkin[i] = c == 2 && (y + 0.5f) / workH >= trimmedJawY;
                clothes[i] = c == 4 && (y + 0.5f) / workH >= trimmedJawY;
            }
        }
        boolean[] faceProtected = dilate(face, workW, workH, faceProtectPx);
        // 111(피클 10:10 검산): 소매를 검게 남긴 건 armProtect가 아니라
        // 어깨 밴드(소매 띠 26% 제외)와 머리 보호 9px, 합성 페더다.
        // 옷 픽셀에만 머리 보호를 5px로 줄인다.
        boolean[] hairProtected5 = dilate(hair, workW, workH,
                Math.max(1, Math.round(5f * pxScale)));

        int armProtectPx = Math.max(2, Math.round(6f * pxScale));
        boolean[] armProtected = dilate(bodySkin, workW, workH, armProtectPx);
        // 174 폴백: 턱 아래 옷 픽셀이 실제로 있을 때만 몸통을 추정한다.
        // 추정 영역은 얼굴·머리카락 보호와 옆쪽 팔 피부를 침범하지 않는다.
        boolean[] effectiveClothes = clothes;
        float estimatedMaskPct = 0f;
        float estimatedBottomY = 1f;
        if (clothesFallback) {
            long belowJawClothes = 0;
            for (boolean c : clothes) if (c) belowJawClothes++;
            if (belowJawClothes == 0) {
                throw new IllegalStateException(String.format(java.util.Locale.US,
                        "턱 아래 옷 영역을 찾지 못해 안전하게 멈췄어요. faceSrc=분할"
                                + " · trim[%d,%d,%d,%d] · segFace %.1f%% · segClothes %.1f%%"
                                + " · clothesFallback174=abort-belowJaw0",
                        trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                        facePct, clothesPct));
            }
            // 175: 원래 옷 세그가 실제로 있던 하단(행에 옷 픽셀이
            // 충분히 있는 마지막 행) 근처로 추정 하단을 제한한다.
            // 합집합도 그 아래는 잘라 하반신·다리가 생성 마스크와
            // 옷 마스크(코리도·마감 입력)에 들어가지 않게 한다.
            float clothesBottomY = trimmedJawY;
            int rowMin = Math.max(3, Math.round(workW * 0.01f));
            for (int y = 0; y < workH; y++) {
                int rowClothes = 0;
                for (int x = 0; x < workW; x++) {
                    if (clothes[y * workW + x]) rowClothes++;
                }
                if (rowClothes >= rowMin) {
                    clothesBottomY = (y + 0.5f) / workH;
                }
            }
            estimatedBottomY = ClothesFallback.estimateBottom(
                    trimmedJawY, clothesBottomY);
            boolean[] estimated = ClothesFallback.estimate(workW, workH,
                    trimmedFaceBox[0] + trimmedFaceBox[2] / 2f,
                    trimmedFaceBox[2], trimmedJawY, estimatedBottomY,
                    faceProtected, hairProtected5, armProtected, bodySkin);
            effectiveClothes = new boolean[workW * workH];
            long estHit = 0;
            for (int y = 0; y < workH; y++) {
                boolean aboveBottom = (y + 0.5f) / workH <= estimatedBottomY;
                for (int x = 0; x < workW; x++) {
                    int i = y * workW + x;
                    effectiveClothes[i] = aboveBottom
                            && (clothes[i] || estimated[i]);
                    if (estimated[i]) estHit++;
                }
            }
            estimatedMaskPct = estHit * 100f / Math.max(1, workW * workH);
            if (estHit == 0) {
                throw new IllegalStateException(String.format(java.util.Locale.US,
                        "몸통 영역을 추정하지 못해 안전하게 멈췄어요. faceSrc=분할"
                                + " · trim[%d,%d,%d,%d] · segFace %.1f%% · segClothes %.1f%%"
                                + " · clothesFallback174=abort-est0",
                        trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                        facePct, clothesPct));
            }
        }
        boolean[] genDilated = dilate(effectiveClothes, workW, workH, genDilatePx);
        int[] hairCandidates = {
                Math.max(1, Math.round(9f * pxScale)),
                Math.max(1, Math.round(7f * pxScale)),
                Math.max(1, Math.round(5f * pxScale))};
        boolean[] chosenMask = null;
        int chosenHairPx = hairCandidates[hairCandidates.length - 1];
        float chosenCoverage = -1f;
        for (int hairPx : hairCandidates) {
            boolean[] hairProtected = dilate(hair, workW, workH, hairPx);
            boolean[] candidate = new boolean[workW * workH];
            long denominator = 0;
            long covered = 0;
            for (int y = 0; y < workH; y++) {
                boolean belowJaw = (y + 0.5f) / workH >= trimmedJawY;
                for (int x = 0; x < workW; x++) {
                    int i = y * workW + x;
                    // 111(피클): 옷 픽셀은 머리 보호 5px, 그 외는 기존 팽창.
                    candidate[i] = belowJaw && genDilated[i]
                            && !faceProtected[i] && !armProtected[i]
                            // 176: 추정 몸통도 옷으로 취급해 머리 보호
                            // 5px 기준을 쓴다(9px면 어깨 추정이 다시 잘린다).
                            && !(effectiveClothes[i] ? hairProtected5[i]
                                    : hairProtected[i]);
                    // 커버리지 기준: 머리카락 보호와 겹치는 옷 픽셀은 분모에서 제외.
                    if (clothes[i] && !hairProtected[i]) {
                        denominator++;
                        if (candidate[i]) covered++;
                    }
                }
            }
            float coverage = denominator == 0 ? 0f
                    : covered * 100f / denominator;
            if (chosenMask == null || coverage > chosenCoverage) {
                chosenMask = candidate;
                chosenHairPx = hairPx;
                chosenCoverage = coverage;
            }
            if (coverage >= 90f) {
                chosenMask = candidate;
                chosenHairPx = hairPx;
                chosenCoverage = coverage;
                break;
            }
        }
        if (!clothesFallback && chosenCoverage < 90f) {
            throw new IllegalStateException(String.format(java.util.Locale.US,
                    "옷 영역을 충분히 덮지 못해 안전하게 멈췄어요. faceSrc=분할"
                            + " · trim[%d,%d,%d,%d] · segClothes %.1f%%"
                            + " · clothesCover %.1f%% · protectFace %dpx · protectHair %dpx",
                    trimCrop[0], trimCrop[1], trimCrop[2], trimCrop[3],
                    clothesPct, chosenCoverage, faceProtectPx, chosenHairPx));
        }

        // 105 P1(피클 06:55): 가슴 중앙 쐐기. 턱+2%h~+22%h, 반폭 0.30→0.45×얼굴폭,
        // 머리카락 클래스 포함. 104는 가슴 폭 75px뿐이라 생성이 문맥에 먹혔다.
        float wedgeCx = trimmedFaceBox[0] + trimmedFaceBox[2] / 2f;
        float wedgeTop = trimmedJawY + 0.02f;
        float wedgeBottom = Math.min(1f, trimmedJawY + 0.22f);
        float wedgeHalfTop = 0.30f * trimmedFaceBox[2];
        float wedgeHalfBottom = 0.45f * trimmedFaceBox[2];
        float[] wedge = {wedgeCx, wedgeTop, wedgeBottom, wedgeHalfTop, wedgeHalfBottom};
        for (int y = 0; y < workH; y++) {
            float ny = (y + 0.5f) / workH;
            if (ny < wedgeTop || ny > wedgeBottom) continue;
            float t = wedgeBottom > wedgeTop
                    ? (ny - wedgeTop) / (wedgeBottom - wedgeTop) : 0f;
            float half = wedgeHalfTop + (wedgeHalfBottom - wedgeHalfTop) * t;
            for (int x = 0; x < workW; x++) {
                float nx = (x + 0.5f) / workW;
                int i = y * workW + x;
                // 107(피클): 쐐기 안에서는 팔 보호(몸 피부)를 빼지 않는다. 턱 아래
                // 몸 피부가 쐐기 한가운데를 잘라 연속 폭이 조각나던 원인이다.
                // 154(피클 02:36 팔 3가닥): 다만 쐐기 가장자리의 옆쪽 몸피부(팔)는
                // 열지 않는다. 중앙 가슴 피부(|dx|<=0.30×얼굴폭)만 쐐기가 열고,
                // 그 밖 팔 피부는 armProtected가 그대로 지켜 경계가 갈리지 않는다.
                boolean lateralArmSkin = bodySkin[i]
                        && Math.abs(nx - wedgeCx) > 0.30f * trimmedFaceBox[2];
                // 168: 쐐기가 머리 클래스를 무조건 열어 hairEaten%=28.6이
                // 됐다. 중심 가슴골 코어(0.16×얼굴폭) 밖 머리카락은 열지
                // 않고, 이미 열려 있던 것도 닫아 원본 머리를 지킨다.
                boolean protectedHair = hair[i] && trimmedFaceBox[2] > 0
                        && RefDeepVPass.hairProtectedAt(
                                Math.abs(nx - wedgeCx) / trimmedFaceBox[2]);
                if (protectedHair) {
                    chosenMask[i] = false;
                } else if (Math.abs(nx - wedgeCx) <= half && !faceProtected[i]
                        && !lateralArmSkin
                        // 168델타 P0②: 쐐기 상단은 턱선 가로 직선이 아니라
                        // 목·어깨 피부 경계 곡선 아래만 연다. 옷 실루엣
                        // 픽셀은 분할 경계 자체가 피부 경계라 예외다.
                        && (clothes[i] || trimmedFaceBox[2] <= 0
                            || RefRepaint.belowNeckCurve(ny, trimmedJawY,
                                    Math.abs(nx - wedgeCx)
                                            / trimmedFaceBox[2]))) {
                    chosenMask[i] = true;
                }
            }
        }
        // 어깨·소매 경계 보호: 턱~+8%h에서 얼굴폭 0.62배 밖(양쪽 어깨선)은
        // 생성에서 제외해 원본 어깨·소매를 그대로 둔다(107: 14→8%h, 피클 판단).
        // 팔 보호 제거는 쐐기 밖에서만 한다. 쐐기 안 몸 피부는 생성 영역이다.
        long armKept = 0, shoulderKept = 0;
        float shoulderHalf = 0.62f * trimmedFaceBox[2];
        for (int y = 0; y < workH; y++) {
            float ny = (y + 0.5f) / workH;
            boolean inWedgeRow = ny >= wedgeTop && ny <= wedgeBottom;
            float wt = wedgeBottom > wedgeTop
                    ? (ny - wedgeTop) / (wedgeBottom - wedgeTop) : 0f;
            float wedgeHalf = wedgeHalfTop + (wedgeHalfBottom - wedgeHalfTop) * wt;
            for (int x = 0; x < workW; x++) {
                int i = y * workW + x;
                if (!chosenMask[i]) continue;
                float nx = (x + 0.5f) / workW;
                boolean inWedge = inWedgeRow && Math.abs(nx - wedgeCx) <= wedgeHalf
                        && Math.abs(nx - wedgeCx) <= 0.30f * trimmedFaceBox[2];
                if (armProtected[i] && !inWedge) {
                    chosenMask[i] = false; armKept++;
                } else if (ny >= trimmedJawY && ny <= trimmedJawY + 0.08f
                        && Math.abs(nx - wedgeCx) > shoulderHalf
                        && !effectiveClothes[i]) {
                    // 111(피클): 어깨 밴드에서 옷 픽셀만 예외. 마스크가 옷
                    // 클래스를 따라가고 몸피부는 계속 보호돼 팔 회귀가 없다.
                    // 176: 추정 몸통(effectiveClothes)도 예외다. 종전엔
                    // 추정 어깨가 세그 옷이 아니라는 이유로 여기서 다시
                    // 지워져 175 상단 검은 소매가 남았다.
                    chosenMask[i] = false; shoulderKept++;
                }
            }
        }
        // 182 정정: 원본은 팔짱이 아니다. fallback에서는 중앙 가슴
        // 코어 밖 원본 피부(뻗은 팔·컵 든 손·목·어깨)를 전부
        // 생성 마스크에서 빼 원본 자세를 그대로 둔다.
        long fallbackProtect182Removed = 0;
        if (clothesFallback) {
            fallbackProtect182Removed = ClothesFallback.protectFallback182(
                    chosenMask, effectiveClothes, bodySkin,
                    workW, workH, wedgeCx, trimmedFaceBox[2], trimmedJawY);
        }
        // 가슴 밴드 지표. chestRun은 쐐기 구간(턱+2%h~+22%h)에서 얼굴 중심 x를
        // 포함하는 연속 마스크 구간의 폭 중앙값이다(107, 피클 측정 기준).
        int bandY0 = Math.max(0, Math.round(wedgeTop * workH));
        int bandY1 = Math.min(workH - 1, Math.round(wedgeBottom * workH));
        java.util.List<Integer> rowWidths = new java.util.ArrayList<>();
        long bandMask = 0, bandHair = 0, bandHairEaten = 0;
        long allMask = 0, allHairInMask = 0;
        int centerX = Math.max(0, Math.min(workW - 1, Math.round(wedgeCx * workW)));
        long wedgePx = 0, wedgeSkinPx = 0, wedgeKeptPx = 0;
        for (int y = 0; y < workH; y++) {
            float ny = (y + 0.5f) / workH;
            boolean inWedgeRow = ny >= wedgeTop && ny <= wedgeBottom;
            float wt = wedgeBottom > wedgeTop
                    ? (ny - wedgeTop) / (wedgeBottom - wedgeTop) : 0f;
            float wedgeHalf = wedgeHalfTop + (wedgeHalfBottom - wedgeHalfTop) * wt;
            for (int x = 0; x < workW; x++) {
                int i = y * workW + x;
                if (chosenMask[i]) {
                    allMask++;
                    if (hair[i]) allHairInMask++;
                }
                if (inWedgeRow && Math.abs((x + 0.5f) / workW - wedgeCx) <= wedgeHalf) {
                    wedgePx++;
                    if (bodySkin[i]) wedgeSkinPx++;
                    // skinWedge는 피클 의도대로 '팔 보호가 쐐기 안에서 지운 비율'이다.
                    // 107은 쐐기 안에서 지우지 않으므로 0이어야 정상이다. 107까지는
                    // 쐐기 안 몸피부 비율을 세어 실기기에서 63.1로 찍혔다.
                    if (armProtected[i] && !chosenMask[i]) wedgeKeptPx++;
                }
                if (y >= bandY0 && y <= bandY1) {
                    if (chosenMask[i]) bandMask++;
                    if (hair[i]) {
                        bandHair++;
                        if (chosenMask[i]) bandHairEaten++;
                    }
                }
            }
            if (y >= bandY0 && y <= bandY1) {
                int width = 0;
                if (chosenMask[y * workW + centerX]) {
                    int left = centerX, right = centerX;
                    while (left > 0 && chosenMask[y * workW + left - 1]) left--;
                    while (right < workW - 1 && chosenMask[y * workW + right + 1]) right++;
                    width = right - left + 1;
                }
                rowWidths.add(width);
            }
        }
        float skinWedgePct = wedgePx == 0 ? 0f : wedgeKeptPx * 100f / wedgePx;
        float skinBodyPct = wedgePx == 0 ? 0f : wedgeSkinPx * 100f / wedgePx;
        java.util.Collections.sort(rowWidths);
        int chestRunWwork = rowWidths.isEmpty() ? 0
                : rowWidths.get(rowWidths.size() / 2);
        int chestRunWpx = Math.round(chestRunWwork * (float) trimmed.getWidth() / workW);
        // 107: chestW는 쐐기 기하 폭(중앙값 행의 전체 폭)으로 잰다. 106까지는
        // 가슴 밴드 전체 행의 연속 마스크 폭 중앙값이라, 팔 보호(몸 피부 팽창)가
        // 쐐기 안 피부 띠를 빼 연속 구간이 쪼개져 38px로 찍혔다(쐐기 자체는
        // 약 185px). 실제 연속 폭은 chestRun으로 따로 남긴다.
        float wedgeHalfMedian = (wedgeHalfTop + wedgeHalfBottom) / 2f;
        int chestWpx = Math.round(2f * wedgeHalfMedian * trimmed.getWidth());
        float chestWPct = 2f * wedgeHalfMedian * 100f;
        float chestMaskPct = bandMask * 100f
                / Math.max(1f, (bandY1 - bandY0 + 1) * (float) workW);
        float hairEatenPct = bandHair == 0 ? 0f : bandHairEaten * 100f / bandHair;
        float hairInMaskPct = allMask == 0 ? 0f : allHairInMask * 100f / allMask;
        // 이상한 결과 방지 가드. 108: hairEaten 정상값은 피클 재현 24.2%,
        // 107 실기기 23.4%로, 가드 20이 정상 마스크를 막았다. 35로 올려
        // 정상에는 여유를 두고 쐐기 과확장(0.55 재현 37.7%)은 여전히 막는다.
        if (hairEatenPct > 35f) { // 109: chestW 가드는 죽은 가드라 제거, 멈춤은 hairEaten만
            throw new IllegalStateException(String.format(java.util.Locale.US,
                    "생성 영역이 예상보다 넓어 이상한 결과가 나올 수 있어 생성 전에 멈췄어요."
                            + " wedgeW=%dpx(%.0f%%) · chestRun=%dpx · wedgeCut%%=%.1f"
                            + " · wedgeSkin%%=%.1f · hairEaten%%=%.1f"
                            + " · armProtect=on · shoulderProtect=on",
                    chestWpx, chestWPct, chestRunWpx, skinWedgePct, skinBodyPct,
                    hairEatenPct));
        }

        // 109 지표(피클): 소매가 마스크 밖인지, 천인지 머리카락인지 가른다.
        long clothesTotal = 0, clothesInMask = 0, shlCutPx = 0, armCutPx = 0;
        long armCls4 = 0, armCls1 = 0, armCls2 = 0, armCls5 = 0;
        long neckTotal = 0, neckSkinPx = 0;
        float faceWfrac = trimmedFaceBox[2];
        for (int y = 0; y < workH; y++) {
            float ny = (y + 0.5f) / workH;
            boolean inWedgeRow2 = ny >= wedgeTop && ny <= wedgeBottom;
            float wt2 = wedgeBottom > wedgeTop
                    ? (ny - wedgeTop) / (wedgeBottom - wedgeTop) : 0f;
            float wedgeHalf2 = wedgeHalfTop + (wedgeHalfBottom - wedgeHalfTop) * wt2;
            for (int x = 0; x < workW; x++) {
                int i = y * workW + x;
                float nx = (x + 0.5f) / workW;
                float adxFace = faceWfrac > 0 ? Math.abs(nx - wedgeCx) / faceWfrac : 99f;
                boolean inWedge2 = inWedgeRow2 && Math.abs(nx - wedgeCx) <= wedgeHalf2;
                if (clothes[i]) {
                    clothesTotal++;
                    if (chosenMask[i]) clothesInMask++;
                    else {
                        if (armProtected[i] && !inWedge2) armCutPx++;
                        if (ny >= trimmedJawY && ny <= trimmedJawY + 0.08f
                                && Math.abs(nx - wedgeCx) > shoulderHalf) shlCutPx++;
                    }
                }
                if (ny >= trimmedJawY + 0.08f && ny <= trimmedJawY + 0.22f
                        && adxFace >= 0.85f && adxFace <= 1.35f) {
                    if (clothes[i]) armCls4++;
                    else if (hair[i]) armCls1++;
                    else if (bodySkin[i]) armCls2++;
                    else armCls5++;
                }
                if (ny >= trimmedJawY && ny <= trimmedJawY + 0.20f
                        && adxFace >= 0.45f && adxFace <= 0.90f) {
                    neckTotal++;
                    // 168델타 P0②: neckSkin%는 목 띠에서 마스크 밖에
                    // 지켜진 피부 비율이다(목표 >=30). 마스크가 목 피부를
                    // 열면 이 값이 떨어져 사각 경계 위험을 드러낸다.
                    if (bodySkin[i] && !chosenMask[i]) neckSkinPx++;
                }
            }
        }
        float clothInMaskPct = clothesTotal == 0 ? 0f : clothesInMask * 100f / clothesTotal;
        float shlCutPct = clothesTotal == 0 ? 0f : shlCutPx * 100f / clothesTotal;
        float armCutPct = clothesTotal == 0 ? 0f : armCutPx * 100f / clothesTotal;
        long armClsTotal = Math.max(1, armCls4 + armCls1 + armCls2 + armCls5);
        String armCls = String.format(java.util.Locale.US, "4:%d/1:%d/2:%d/5:%d",
                Math.round(armCls4 * 100f / armClsTotal),
                Math.round(armCls1 * 100f / armClsTotal),
                Math.round(armCls2 * 100f / armClsTotal),
                Math.round(armCls5 * 100f / armClsTotal));
        float neckSkinPct = neckTotal == 0 ? 0f : neckSkinPx * 100f / neckTotal;
        // genΔ머리용 머리카락 마스크(트림 좌표, 원본 크기로 확장)
        int[] hairPx = new int[workW * workH];
        for (int i = 0; i < hairPx.length; i++) hairPx[i] = hair[i] ? 0xFFFFFFFF : 0xFF000000;
        Bitmap hairWork = Bitmap.createBitmap(hairPx, workW, workH, Bitmap.Config.ARGB_8888);
        Bitmap hairTrimmed = (workW == trimmed.getWidth() && workH == trimmed.getHeight())
                ? hairWork : Bitmap.createScaledBitmap(hairWork, trimmed.getWidth(), trimmed.getHeight(), false);
        Bitmap hairMask = hairTrimmed;
        if (trimmed.getWidth() != source.getWidth() || trimmed.getHeight() != source.getHeight()) {
            hairMask = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas hc = new android.graphics.Canvas(hairMask);
            hc.drawColor(android.graphics.Color.BLACK);
            hc.drawBitmap(hairTrimmed, trimCrop[0], trimCrop[1], null);
        }

        int[] clothesPx = new int[workW * workH];
        for (int i = 0; i < clothesPx.length; i++) clothesPx[i] = effectiveClothes[i] ? 0xFFFFFFFF : 0xFF000000;
        Bitmap clothesWork = Bitmap.createBitmap(clothesPx, workW, workH, Bitmap.Config.ARGB_8888);
        Bitmap clothesTrimmed = (workW == trimmed.getWidth() && workH == trimmed.getHeight())
                ? clothesWork : Bitmap.createScaledBitmap(clothesWork, trimmed.getWidth(), trimmed.getHeight(), false);
        Bitmap clothesMask = clothesTrimmed;
        if (trimmed.getWidth() != source.getWidth() || trimmed.getHeight() != source.getHeight()) {
            clothesMask = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cc = new android.graphics.Canvas(clothesMask);
            cc.drawColor(android.graphics.Color.BLACK);
            cc.drawBitmap(clothesTrimmed, trimCrop[0], trimCrop[1], null);
        }

        long maskHit = 0;
        int maskTopY = workH;
        int[] workMaskPx = new int[workW * workH];
        for (int y = 0; y < workH; y++) {
            for (int x = 0; x < workW; x++) {
                int i = y * workW + x;
                workMaskPx[i] = chosenMask[i] ? 0xFFFFFFFF : 0xFF000000;
                if (chosenMask[i]) {
                    maskHit++;
                    maskTopY = Math.min(maskTopY, y);
                }
            }
        }
        float maskPct = maskHit * 100f / (workW * (float) workH);
        float trimmedMaskTop = maskTopY >= workH ? 1f : maskTopY / (float) workH;
        Bitmap workMask = Bitmap.createBitmap(workMaskPx, workW, workH,
                Bitmap.Config.ARGB_8888);
        Bitmap trimmedMask = (workW == trimmed.getWidth() && workH == trimmed.getHeight())
                ? workMask
                : Bitmap.createScaledBitmap(workMask, trimmed.getWidth(),
                        trimmed.getHeight(), false);
        Bitmap mask = trimmedMask;
        if (trimmed.getWidth() != source.getWidth()
                || trimmed.getHeight() != source.getHeight()) {
            mask = Bitmap.createBitmap(source.getWidth(), source.getHeight(),
                    Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(mask);
            canvas.drawColor(android.graphics.Color.BLACK);
            canvas.drawBitmap(trimmedMask, trimCrop[0], trimCrop[1], null);
        }
        float[] faceBox = new float[]{
                (trimCrop[0] + trimmedFaceBox[0] * trimCrop[2]) / source.getWidth(),
                (trimCrop[1] + trimmedFaceBox[1] * trimCrop[3]) / source.getHeight(),
                trimmedFaceBox[2] * trimCrop[2] / source.getWidth(),
                trimmedFaceBox[3] * trimCrop[3] / source.getHeight()};
        float jawY = (trimCrop[1] + trimmedJawY * trimCrop[3]) / source.getHeight();
        float maskTop = (trimCrop[1] + trimmedMaskTop * trimCrop[3])
                / source.getHeight();
        // 182 원본 구도 표기: 턱 아래 피부 좌/우/하단 분포.
        long skinL = 0, skinR = 0, skinBottom = 0, skinAll = 0;
        for (int y = 0; y < workH; y++) {
            float ny = (y + 0.5f) / workH;
            if (ny < trimmedJawY) continue;
            for (int x = 0; x < workW; x++) {
                if (!bodySkin[y * workW + x]) continue;
                skinAll++;
                if ((x + 0.5f) / workW < wedgeCx) skinL++; else skinR++;
                if (ny > trimmedJawY + 0.30f) skinBottom++;
            }
        }
        String pose182 = String.format(java.util.Locale.US,
                "피부좌%.0f%%·우%.0f%%·하단%.0f%%",
                skinAll == 0 ? 0 : skinL * 100.0 / skinAll,
                skinAll == 0 ? 0 : skinR * 100.0 / skinAll,
                skinAll == 0 ? 0 : skinBottom * 100.0 / skinAll);
        return new Result(mask, faceBox, jawY, maskTop,
                trimmedFaceBox, trimmedJawY, trimmedMaskTop,
                trimCrop, source.getWidth(), source.getHeight(),
                facePct, hairPct, clothesPct, maskPct,
                chosenCoverage, faceProtectPx, chosenHairPx, inferenceMs,
                chestWpx, chestWPct, Math.round(trimmedFaceBox[2] * trimmed.getWidth()),
                chestRunWpx, skinWedgePct, skinBodyPct, chestMaskPct, hairEatenPct, hairInMaskPct,
                wedge, clothInMaskPct, shlCutPct, armCutPct, armCls, neckSkinPct, hairMask, clothesMask,
                clothesFallback, estimatedMaskPct, estimatedBottomY,
                pose182, fallbackProtect182Removed);
    }

    /** 정사각 팽창을 가로·세로 분리 슬라이딩 윈도우로 계산한다. */
    private static boolean[] dilate(boolean[] src, int width, int height, int radius) {
        if (radius <= 0) return src.clone();
        boolean[] horizontal = new boolean[src.length];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            int sum = 0;
            for (int x = -radius; x <= radius; x++) {
                if (x >= 0 && x < width && src[row + x]) sum++;
            }
            for (int x = 0; x < width; x++) {
                horizontal[row + x] = sum > 0;
                int outX = x - radius;
                int inX = x + radius + 1;
                if (outX >= 0 && outX < width && src[row + outX]) sum--;
                if (inX >= 0 && inX < width && src[row + inX]) sum++;
            }
        }
        boolean[] out = new boolean[src.length];
        for (int x = 0; x < width; x++) {
            int sum = 0;
            for (int y = -radius; y <= radius; y++) {
                if (y >= 0 && y < height && horizontal[y * width + x]) sum++;
            }
            for (int y = 0; y < height; y++) {
                out[y * width + x] = sum > 0;
                int outY = y - radius;
                int inY = y + radius + 1;
                if (outY >= 0 && outY < height && horizontal[outY * width + x]) sum--;
                if (inY >= 0 && inY < height && horizontal[inY * width + x]) sum++;
            }
        }
        return out;
    }
}
