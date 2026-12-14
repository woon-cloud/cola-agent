package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.TimeUnit;

/**
 * 콜라 내장 이미지 생성 엔진.
 * 엔진: stable-diffusion.cpp(MIT)를 직접 빌드한 전용 JNI(libcola_sd.so).
 * 모델: SDXS-512 tinySDdistilled Q8_0 GGUF (CreativeML Open RAIL++-M), 약 651MB.
 * 모델은 APK에 넣지 않고 설정/이미지 AI 화면에서 내려받는다.
 * SDXS는 1스텝 전용 증류 모델이라 512x512, steps=1, cfg=1 로 생성한다.
 */
public final class ImageEngine {
    public static final String MODEL_NAME = "SDXS-512 (Q8_0)";
    public static final long MODEL_BYTES = 682847200L;
    private static final String MODEL_URL =
            "https://huggingface.co/concedo/sdxs-512-tinySDdistilled-GGUF/resolve/"
                    + "3144d898d61492f8382ffcabec055733fc5b2a0e/"
                    + "sdxs-512-tinySDdistilled_Q8_0.gguf";

    public interface Progress { void on(long done, long total, long etaSeconds); }
    public interface StepProgress { void on(int step, int total); }

    private static volatile boolean downloading = false;
    private static volatile boolean generating = false;
    private static final java.util.concurrent.atomic.AtomicLong generationToken =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /** 네이티브 생성이 이 시간(초)을 넘기면 취소 요청을 보낸다. */
    public static final long GENERATION_TIMEOUT_SECONDS = 300L;
    /** 전용 이미지 JNI 컨텍스트 핸들. 0이면 없음. */
    private static long nativeCtx = 0L;
    private static android.os.PowerManager.WakeLock generationWakeLock;
    /** 이미지 엔진 동시 사용은 1개만. 대기에도 제한을 둬 다음 요청이 무한 대기하지 않는다. */
    private static final java.util.concurrent.Semaphore ENGINE_GATE =
            new java.util.concurrent.Semaphore(1, true);
    private static final long ENGINE_WAIT_SECONDS = 60L;
    private static final Object STATE_LOCK = new Object();
    private static boolean crashCheckedThisProcess = false;

    /** 안전 단계: 0=보통, 1=낮은 해상도, 2=가장 낮음. 비정상 종료가 감지되면 올라간다. */
    public static int safeLevel(Context context) {
        return context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getInt("image_safe_level", 0);
    }

    private static File markerFile(Context context) {
        return new File(context.getFilesDir(), "image_generation_in_progress");
    }

    /**
     * 이전 실행에서 이미지 생성 중 앱이 죽었는지 확인한다.
     * 네이티브 크래시는 잡을 수 없으므로 생성 시작 전에 남긴 표시 파일로 감지한다.
     * 감지되면 안전 단계를 올리고 사용자에게 보여줄 짧은 안내를 돌려준다.
     */
    public static synchronized String checkPreviousCrash(Context context) {
        if (crashCheckedThisProcess) return null;
        crashCheckedThisProcess = true;
        File marker = markerFile(context);
        if (!marker.exists() || generating) return null;
        marker.delete();
        int level = Math.min(2, safeLevel(context) + 1);
        context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .edit().putInt("image_safe_level", level).apply();
        return "지난번 이미지 작업 중 앱이 종료된 걸 감지했어요. 안전 모드("
                + (level == 1 ? "낮은 해상도" : "가장 낮은 해상도")
                + ")로 바꿨어요. 다시 시도해 주세요.";
    }

    private static int generationSize(Context context, boolean photoEdit) {
        int level = safeLevel(context);
        if (photoEdit) return level == 0 ? 384 : level == 1 ? 320 : 256;
        return level == 0 ? 512 : level == 1 ? 384 : 320;
    }

    public static boolean isGenerating() { return generating; }

    /**
     * 진행 중인 네이티브 생성을 취소한다.
     * 표시만 취소하고 엔진이 계속 도는 일이 없게 generating을 강제로 내리고,
     * 엔진을 닫아 다음 요청이 새로 로드하게 한다.
     */
    public static void cancelGeneration() {
        forceStopGeneration();
    }

    /**
     * 취소 요청만 보낸다. 생성 스레드가 네이티브 호출 안에 있을 때 close()를
     * 부르면 use-after-free로 앱이 죽으므로, close는 생성 스레드의 finally
     * (endGeneration)에서만 한다.
     */
    public static void forceStopGeneration() {
        generationToken.incrementAndGet();
        long nativeHandle;
        synchronized (STATE_LOCK) { nativeHandle = nativeCtx; }
        // 전용 엔진에 취소 요청만 보낸다. 해제는 생성 스레드 finally에서만.
        if (nativeHandle != 0L) {
            try { NativeSd.nativeCancel(nativeHandle); } catch (Throwable ignored) {}
        }
    }

    private static void releaseWakeLock() {
        try {
            if (generationWakeLock != null && generationWakeLock.isHeld()) {
                generationWakeLock.release();
            }
        } catch (Throwable ignored) {}
    }

    private static void checkToken(long token) {
        if (generationToken.get() != token) {
            throw new IllegalStateException("이미지 작업을 취소했어요.");
        }
    }

    private static void acquireEngine() throws Exception {
        if (!HeavyWorkGate.tryAcquire(ENGINE_WAIT_SECONDS)) {
            throw new IllegalStateException("다른 무거운 작업이 오래 걸려 이미지 작업을 시작하지 못했어요. 잠시 뒤 다시 해주세요.");
        }
        try {
            if (!ENGINE_GATE.tryAcquire(ENGINE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("이전 이미지 작업이 아직 끝나지 않아 시작하지 못했어요. 잠시 뒤 다시 해주세요.");
            }
        } catch (Throwable e) {
            HeavyWorkGate.release();
            if (e instanceof Exception) throw (Exception) e;
            throw new Exception(e);
        }
    }

    private static void releaseEngine() {
        if (ENGINE_GATE.availablePermits() < 1) ENGINE_GATE.release();
        HeavyWorkGate.release();
    }

    private static long beginGeneration(Context context, String mode) {
        android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            // 이미지 생성 전에 폰 두뇌 모델을 항상 해제해 메모리를 확보한다.
            LocalBrain.unloadModel();
            System.gc();
            am.getMemoryInfo(info);
            if (info.lowMemory || info.availMem < 600L * 1024 * 1024) {
                throw new IllegalStateException("메모리가 부족해 이미지 생성을 시작하지 않았어요. 다른 앱을 닫고 다시 해주세요.");
            }
        }
        android.os.PowerManager pm = context.getSystemService(android.os.PowerManager.class);
        if (pm != null && (generationWakeLock == null || !generationWakeLock.isHeld())) {
            generationWakeLock = pm.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK, "PersonalAgent:ImageGeneration");
            generationWakeLock.setReferenceCounted(false);
            generationWakeLock.acquire(6 * 60 * 1000L);
        }
        // 네이티브 크래시 감지용 표시를 먼저 남긴다. 정상 종료하면 지운다.
        try {
            java.io.FileOutputStream markerOut = new java.io.FileOutputStream(markerFile(context));
            markerOut.write((mode + " " + System.currentTimeMillis()).getBytes("UTF-8"));
            markerOut.close();
        } catch (Throwable ignored) {}
        long token = generationToken.incrementAndGet();
        generating = true;
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(GENERATION_TIMEOUT_SECONDS * 1000L);
            } catch (InterruptedException ignored) {
                return;
            }
            if (generating && generationToken.get() == token) forceStopGeneration();
        }, "cola-image-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        return token;
    }

    private static void endGeneration(Context context, long token) {
        boolean cancelled = generationToken.get() != token;
        generating = false;
        releaseWakeLock();
        try { markerFile(context).delete(); } catch (Throwable ignored) {}
        // 취소됐던 엔진은 생성 스레드가 끝난 지금(finally)에서만 닫는다.
        if (cancelled) closeNativeInternal();
    }

    private static void closeNativeInternal() {
        long handle;
        synchronized (STATE_LOCK) {
            handle = nativeCtx;
            nativeCtx = 0L;
        }
        if (handle != 0L) {
            try { NativeSd.nativeDestroy(handle); } catch (Throwable ignored) {}
        }
    }


    private ImageEngine() {}

    public static File modelFile(Context context) {
        File dir = new File(context.getFilesDir(), "image");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "sdxs-512.gguf");
    }

    public static boolean ready(Context context) {
        File file = modelFile(context);
        return file.exists() && file.length() > MODEL_BYTES * 9 / 10;
    }

    public static long downloadedBytes(Context context) {
        File file = modelFile(context);
        if (file.exists()) return file.length();
        File part = new File(file.getParentFile(), file.getName() + ".part");
        return part.exists() ? part.length() : 0L;
    }

    public static boolean isDownloading() { return downloading; }

    public static void download(Context context, Progress progress) throws Exception {
        if (ready(context)) return;
        if (downloading) throw new IllegalStateException("이미 내려받고 있어요.");
        downloading = true;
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
            if (code != 200 && code != 206) throw new IllegalStateException("다운로드 실패 (" + code + ")");
            boolean append = code == 206 && existing > 0;
            long done = append ? existing : 0L;
            long total = MODEL_BYTES;
            long startMs = System.currentTimeMillis();
            long startDone = done;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(part, append)) {
                byte[] buf = new byte[131072];
                int n;
                long lastReport = 0L;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (progress != null && now - lastReport > 500) {
                        lastReport = now;
                        double rate = (done - startDone) * 1000.0 / Math.max(1L, now - startMs);
                        long eta = rate > 0 ? (long) ((total - done) / rate) : -1L;
                        progress.on(done, total, eta);
                    }
                }
            }
            if (part.length() < MODEL_BYTES * 9 / 10) {
                throw new IllegalStateException("다운로드가 중간에 끊겼어요. 다시 누르면 이어받아요.");
            }
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new IllegalStateException("모델 파일을 옮기지 못했어요.");
            if (progress != null) progress.on(out.length(), total, 0L);
        } finally {
            downloading = false;
        }
    }

    private static long ensureNative(Context context) throws Exception {
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!ready(context)) throw new IllegalStateException("이미지 모델이 아직 없어요.");
        long handle;
        synchronized (STATE_LOCK) { handle = nativeCtx; }
        if (handle == 0L) {
            // 두뇌 모델과 동시에 메모리에 올리지 않는다.
            LocalBrain.unloadModel();
            handle = NativeSd.nativeCreate(modelFile(context).getAbsolutePath(),
                    safeLevel(context) > 0 ? 2 : 4);
            if (handle == 0L) {
                throw new IllegalStateException("이미지 엔진을 불러오지 못했어요. "
                        + NativeSd.nativeLastError());
            }
            synchronized (STATE_LOCK) { nativeCtx = handle; }
        }
        return handle;
    }

    public static Bitmap generate(Context context, String prompt,
                                               StepProgress stepProgress) throws Exception {
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "txt2img");
            long handle = ensureNative(context);
            checkToken(token);
            int size = generationSize(context, false);
            if (stepProgress != null) stepProgress.on(0, 1);
            byte[] out = NativeSd.nativeTxt2Img(handle, prompt, size, size, 1, 1.0f,
                    System.currentTimeMillis() % 100000000L);
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                throw new IllegalStateException("이미지를 만들지 못했어요. "
                        + NativeSd.nativeLastError());
            }
            if (stepProgress != null) stepProgress.on(1, 1);
            return rgbToBitmap(out, size, size);
        } finally {
            if (token != 0L) endGeneration(context, token);
            releaseEngine();
        }
    }


    /**
     * 실제 사진 지시 수정(img2img)은 전용 JNI(libcola_sd.so)로 한다.
     * llmedge 0.3.9에는 img2img API가 없고 txt2vid 원시 호출은 크래시라 쓰지 않는다.
     * 엔진은 stable-diffusion.cpp(MIT)를 직접 빌드한 것이고, 기존 SDXS-512
     * GGUF 모델 파일을 그대로 쓴다. 사진 처리는 폰 안에서만 한다.
     */
    public static final String IMG2IMG_UNSUPPORTED_MESSAGE =
            "사진 수정 엔진을 불러오지 못했어요. 밝게·흑백·회전·자르기 같은 간단 보정은 되고, "
                    + "사진 없이 지시만으로 그림을 새로 그릴 수도 있어요.";

    public static boolean img2imgSupported() { return NativeSd.available(); }

    public static Bitmap img2img(Context context, Bitmap source, String prompt,
                                              float strength, StepProgress stepProgress) throws Exception {
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!ready(context)) throw new IllegalStateException("이미지 모델이 아직 없어요.");
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "img2img");
            long handle = ensureNative(context);
            checkToken(token);
            int size = generationSize(context, true);
            Bitmap cropped = centerCrop(source, size);
            byte[] rgb = bitmapToRgb(cropped);
            if (stepProgress != null) stepProgress.on(0, 1);
            // SDXS는 1스텝 증류 모델이라 steps=1, cfg=1 로 수정한다.
            byte[] out = NativeSd.nativeImg2Img(handle, prompt, "", rgb, size, size,
                    Math.max(0.05f, Math.min(0.95f, strength)), 1, 1.0f,
                    System.currentTimeMillis() % 100000000L);
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                throw new IllegalStateException("사진을 수정하지 못했어요. "
                        + NativeSd.nativeLastError());
            }
            if (stepProgress != null) stepProgress.on(1, 1);
            return rgbToBitmap(out, size, size);
        } finally {
            if (token != 0L) endGeneration(context, token);
            releaseEngine();
        }
    }

    private static byte[] bitmapToRgb(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        byte[] rgb = new byte[width * height * 3];
        for (int i = 0; i < pixels.length; i++) {
            rgb[i * 3] = (byte) ((pixels[i] >> 16) & 0xFF);
            rgb[i * 3 + 1] = (byte) ((pixels[i] >> 8) & 0xFF);
            rgb[i * 3 + 2] = (byte) (pixels[i] & 0xFF);
        }
        return rgb;
    }

    private static Bitmap rgbToBitmap(byte[] rgb, int width, int height) {
        int[] pixels = new int[width * height];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000
                    | ((rgb[i * 3] & 0xFF) << 16)
                    | ((rgb[i * 3 + 1] & 0xFF) << 8)
                    | (rgb[i * 3 + 2] & 0xFF);
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    /** 네이티브 프레임이 RGBA/회색조로 오면 RGB24로 맞춘다. */
    private static byte[][] normalizeRgb24(byte[][] frames, int width, int height) {
        int pixels = width * height;
        byte[][] out = new byte[frames.length][];
        for (int i = 0; i < frames.length; i++) {
            byte[] frame = frames[i];
            if (frame == null || frame.length == pixels * 3) {
                out[i] = frame;
            } else if (frame.length == pixels * 4) {
                byte[] rgb = new byte[pixels * 3];
                for (int p = 0; p < pixels; p++) {
                    rgb[p * 3] = frame[p * 4];
                    rgb[p * 3 + 1] = frame[p * 4 + 1];
                    rgb[p * 3 + 2] = frame[p * 4 + 2];
                }
                out[i] = rgb;
            } else if (frame.length == pixels) {
                byte[] rgb = new byte[pixels * 3];
                for (int p = 0; p < pixels; p++) {
                    rgb[p * 3] = frame[p];
                    rgb[p * 3 + 1] = frame[p];
                    rgb[p * 3 + 2] = frame[p];
                }
                out[i] = rgb;
            } else {
                out[i] = frame;
            }
        }
        return out;
    }

    private static Bitmap centerCrop(Bitmap source, int target) {
        int size = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - size) / 2;
        int y = (source.getHeight() - size) / 2;
        Bitmap cropped = Bitmap.createBitmap(source, x, y, size, size);
        if (cropped.getWidth() == target) return cropped;
        return Bitmap.createScaledBitmap(cropped, target, target, true);
    }

    /** 엔진을 닫는다. 생성 중이면 취소만 보내고 close는 생성 스레드 finally에서 한다. */
    public static void release() {
        if (generating) forceStopGeneration();
        else closeNativeInternal();
    }

    public static void closeLoaded() {
        if (generating) { forceStopGeneration(); return; }
        closeNativeInternal();
    }
}
