package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.aatricks.llmedge.image.diffusion.EasyCacheParams;
import io.aatricks.llmedge.image.diffusion.GenerateParams;
import io.aatricks.llmedge.image.diffusion.SampleMethod;
import io.aatricks.llmedge.image.diffusion.Scheduler;
import io.aatricks.llmedge.image.diffusion.StableDiffusion;
import io.aatricks.llmedge.image.diffusion.StableDiffusion.Companion;
import kotlin.Result;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;

/**
 * 콜라 내장 이미지 생성 엔진.
 * 엔진: llmedge(Apache-2.0)에 포함된 stable-diffusion.cpp(MIT) 네이티브 라이브러리.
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
    private static StableDiffusion loaded;
    private static android.os.PowerManager.WakeLock generationWakeLock;
    private static String loadedPath;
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

    public static void forceStopGeneration() {
        generationToken.incrementAndGet();
        generating = false;
        releaseWakeLock();
        StableDiffusion current;
        synchronized (STATE_LOCK) {
            current = loaded;
            loaded = null;
            loadedPath = null;
        }
        if (current != null) {
            try { current.cancelGeneration(); } catch (Throwable ignored) {}
            try { current.close(); } catch (Throwable ignored) {}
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
        if (generationToken.get() != token || !generating) {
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
        if (generationToken.get() == token) {
            generating = false;
            releaseWakeLock();
            try { markerFile(context).delete(); } catch (Throwable ignored) {}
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

    /** Kotlin suspend 함수를 동기 호출로 감싼다. 오래 걸리면 취소 요청 후 포기한다. */
    private static <T> T await(Object result, CountDownLatch latch,
                               AtomicReference<Object> holder) throws Exception {
        return await(result, latch, holder, GENERATION_TIMEOUT_SECONDS);
    }

    private static <T> T await(Object result, CountDownLatch latch,
                               AtomicReference<Object> holder, long timeoutSeconds) throws Exception {
        if (result != kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
            holder.set(result);
        } else {
            if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                forceStopGeneration();
                throw new IllegalStateException("이미지 생성이 너무 오래 걸려서 중단했어요.");
            }
        }
        Object value = holder.get();
        if (value instanceof Result.Failure) {
            throw new Exception(((Result.Failure) value).exception);
        }
        @SuppressWarnings("unchecked") T out = (T) value;
        return out;
    }

    private static Continuation<Object> continuation(CountDownLatch latch,
                                                     AtomicReference<Object> holder) {
        return new Continuation<Object>() {
            @Override public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
            @Override public void resumeWith(Object result) {
                holder.set(result);
                latch.countDown();
            }
        };
    }

    private static void ensureLoaded(Context context, long token) throws Exception {
        if (!ready(context)) throw new IllegalStateException("이미지 모델이 아직 없어요.");
        File model = modelFile(context);
        if (loaded == null || !model.getAbsolutePath().equals(loadedPath)) {
            closeLoaded();
            // 두뇌 모델과 동시에 메모리에 올리지 않는다.
            LocalBrain.unloadModel();
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Object> holder = new AtomicReference<>();
            // load$default: context(0)와 modelPath(3)만 지정하고 나머지는 라이브러리 기본값 사용.
            int mask = ((1 << 22) - 1) ^ (1 | (1 << 3) | (1 << 7));
            java.lang.reflect.Method loadDefault = null;
            for (java.lang.reflect.Method m : Companion.class.getDeclaredMethods()) {
                if (m.getName().equals("load$default")) loadDefault = m;
            }
            if (loadDefault == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            loadDefault.setAccessible(true);
            Object result = loadDefault.invoke(null,
                    StableDiffusion.Companion,
                    context.getApplicationContext(),
                    null, null, model.getAbsolutePath(), null, null, null,
                    safeLevel(context) > 0 ? 2 : 4, false, false, false, false, false, null,
                    false, false, false, null, false, 0f, null, null,
                    continuation(latch, holder), mask, null);
            StableDiffusion fresh = await(result, latch, holder, 180L);
            if (fresh == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            synchronized (STATE_LOCK) {
                if (generationToken.get() != token || !generating) {
                    try { fresh.close(); } catch (Throwable ignored) {}
                    throw new IllegalStateException("이미지 작업을 취소했어요.");
                }
                loaded = fresh;
                loadedPath = model.getAbsolutePath();
            }
        }
    }

    public static Bitmap generate(Context context, String prompt,
                                               StepProgress stepProgress) throws Exception {
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "txt2img");
            ensureLoaded(context, token);
            checkToken(token);
            StableDiffusion engine = loaded;
            if (engine == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            if (stepProgress != null) {
                engine.setProgressCallback((step, total, frame, frames, seconds) ->
                        stepProgress.on(step, total));
            }
            int size = generationSize(context, false);
            GenerateParams params = new GenerateParams(
                    prompt, "", size, size, 1, 1.0f,
                    System.currentTimeMillis() % 100000000L, false, new EasyCacheParams());
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Object> holder = new AtomicReference<>();
            Object result = engine.txt2img(params, continuation(latch, holder));
            Bitmap bitmap = await(result, latch, holder);
            checkToken(token);
            if (bitmap == null) throw new IllegalStateException("이미지를 만들지 못했어요.");
            return bitmap;
        } finally {
            if (token != 0L) endGeneration(context, token);
            releaseEngine();
        }
    }


    /**
     * 실제 사진 지시 수정(img2img). prompt는 지시를 영어로 바꾼 최종 사진 설명이다.
     * llmedge 0.3.9의 suspend txt2vid는 (1) 프레임 수 5~64 검증과
     * (2) "비디오 모델이 아님" 검사 때문에 이미지 모델(SDXS)로 1프레임 변환을
     * 할 수 없다. v0.8.5까지 이 경로를 써서 변환이 항상 실패했고, 오류 표시가
     * 화면 위쪽에만 떠서 먹통처럼 보였다.
     * 그래서 검증 없는 원시 바이트 경로(txt2vid byte[][])를 직접 호출한다.
     * 네이티브 라이브러리 안에는 stable-diffusion.cpp의 IMG2IMG 모드가 들어 있다.
     * 이 호출은 부른 스레드를 막으므로 반드시 백그라운드 스레드에서 불러야 한다.
     * strength(0~1)가 클수록 원본에서 멀어진다.
     */
    public static Bitmap img2img(Context context, Bitmap source, String prompt,
                                              float strength, StepProgress stepProgress) throws Exception {
        if (source == null) throw new IllegalStateException("변환할 사진이 없어요.");
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "img2img");
            ensureLoaded(context, token);
            checkToken(token);
            StableDiffusion engine = loaded;
            if (engine == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            int size = generationSize(context, true);
            Bitmap init = centerCrop(source, size);
            if (stepProgress != null) {
                engine.setProgressCallback((step, total, frame, frames, seconds) ->
                        stepProgress.on(step, total));
            }
            float denoise = Math.max(0.05f, Math.min(0.95f, strength));
            kotlin.Triple<byte[], Integer, Integer> rgb = engine.bitmapToRgbBytes(init);
            // img2img에서는 EasyCache를 끈다. 캐시 경로가 네이티브 크래시 후보였다.
            EasyCacheParams easy = new EasyCacheParams(false, 0f, 0f, 0f);
            byte[][] frames = engine.txt2vid(
                    prompt, "blurry, low quality, distorted", size, size, 1, 1, 1.0f,
                    System.currentTimeMillis() % 100000000L,
                    SampleMethod.DEFAULT, Scheduler.DEFAULT, denoise,
                    rgb.getFirst(), rgb.getSecond(), rgb.getThird(), 0f,
                    easy.getEnabled(), easy.getReuseThreshold(),
                    easy.getStartPercent(), easy.getEndPercent());
            if (frames == null || frames.length == 0 || frames[0] == null) {
                throw new IllegalStateException("사진 변환 결과를 받지 못했어요.");
            }
            checkToken(token);
            java.util.List<Bitmap> bitmaps = engine.convertFramesToBitmaps(
                    normalizeRgb24(frames, size, size), size, size);
            if (bitmaps == null || bitmaps.isEmpty() || bitmaps.get(0) == null) {
                throw new IllegalStateException("사진 변환 결과를 받지 못했어요.");
            }
            checkToken(token);
            return bitmaps.get(0);
        } finally {
            if (token != 0L) endGeneration(context, token);
            releaseEngine();
        }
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

    /** 엔진을 닫는다. 생성 중이면 강제 종료까지 해서 다음 요청이 새로 로드한다. */
    public static void release() { forceStopGeneration(); }

    public static void closeLoaded() {
        StableDiffusion current;
        synchronized (STATE_LOCK) {
            current = loaded;
            loaded = null;
            loadedPath = null;
        }
        if (current != null) {
            try { current.close(); } catch (Throwable ignored) {}
        }
    }
}
