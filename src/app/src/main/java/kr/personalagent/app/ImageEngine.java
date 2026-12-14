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

    public static boolean isGenerating() { return generating; }

    /** 진행 중인 네이티브 생성에 취소 요청을 보낸다. 멈추는 데 시간이 걸릴 수 있다. */
    public static void cancelGeneration() {
        StableDiffusion current = loaded;
        if (current != null) {
            try { current.cancelGeneration(); } catch (Throwable ignored) {}
        }
    }

    private static long beginGeneration(Context context) {
        android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            if (info.lowMemory || info.availMem < 700L * 1024 * 1024) {
                LocalBrain.unloadModel();
            }
            if (info.availMem < 350L * 1024 * 1024) {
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
        long token = generationToken.incrementAndGet();
        generating = true;
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(GENERATION_TIMEOUT_SECONDS * 1000L);
            } catch (InterruptedException ignored) {
                return;
            }
            if (generating && generationToken.get() == token) cancelGeneration();
        }, "cola-image-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        return token;
    }

    private static void endGeneration(long token) {
        if (generationToken.get() == token) {
            generating = false;
            if (generationWakeLock != null && generationWakeLock.isHeld()) generationWakeLock.release();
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
                cancelGeneration();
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

    private static void ensureLoaded(Context context) throws Exception {
        if (!ready(context)) throw new IllegalStateException("이미지 모델이 아직 없어요.");
        File model = modelFile(context);
        if (loaded == null || !model.getAbsolutePath().equals(loadedPath)) {
            closeLoaded();
            // 두뇌 모델과 동시에 메모리에 올리지 않는다.
            LocalBrain.unloadModel();
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Object> holder = new AtomicReference<>();
            // load$default: context(0)와 modelPath(3)만 지정하고 나머지는 라이브러리 기본값 사용.
            int mask = ((1 << 22) - 1) ^ (1 | (1 << 3));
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
                    0, false, false, false, false, false, null,
                    false, false, false, null, false, 0f, null, null,
                    continuation(latch, holder), mask, null);
            loaded = await(result, latch, holder, 180L);
            if (loaded == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            loadedPath = model.getAbsolutePath();
        }
    }

    public static synchronized Bitmap generate(Context context, String prompt,
                                               StepProgress stepProgress) throws Exception {
        long token = beginGeneration(context);
        try {
            ensureLoaded(context);
            if (stepProgress != null) {
                loaded.setProgressCallback((step, total, frame, frames, seconds) ->
                        stepProgress.on(step, total));
            }
            GenerateParams params = new GenerateParams(
                    prompt, "", 512, 512, 1, 1.0f,
                    System.currentTimeMillis() % 100000000L, false, new EasyCacheParams());
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Object> holder = new AtomicReference<>();
            Object result = loaded.txt2img(params, continuation(latch, holder));
            Bitmap bitmap = await(result, latch, holder);
            if (bitmap == null) throw new IllegalStateException("이미지를 만들지 못했어요.");
            return bitmap;
        } finally {
            endGeneration(token);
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
    public static synchronized Bitmap img2img(Context context, Bitmap source, String prompt,
                                              float strength, StepProgress stepProgress) throws Exception {
        if (source == null) throw new IllegalStateException("변환할 사진이 없어요.");
        long token = beginGeneration(context);
        try {
            ensureLoaded(context);
            Bitmap init = centerCrop512(source);
            if (stepProgress != null) {
                loaded.setProgressCallback((step, total, frame, frames, seconds) ->
                        stepProgress.on(step, total));
            }
            float denoise = Math.max(0.05f, Math.min(0.95f, strength));
            kotlin.Triple<byte[], Integer, Integer> rgb = loaded.bitmapToRgbBytes(init);
            EasyCacheParams easy = new EasyCacheParams();
            byte[][] frames = loaded.txt2vid(
                    prompt, "blurry, low quality, distorted", 512, 512, 1, 1, 1.0f,
                    System.currentTimeMillis() % 100000000L,
                    SampleMethod.DEFAULT, Scheduler.DEFAULT, denoise,
                    rgb.getFirst(), rgb.getSecond(), rgb.getThird(), 0f,
                    easy.getEnabled(), easy.getReuseThreshold(),
                    easy.getStartPercent(), easy.getEndPercent());
            if (frames == null || frames.length == 0 || frames[0] == null) {
                throw new IllegalStateException("사진 변환 결과를 받지 못했어요.");
            }
            java.util.List<Bitmap> bitmaps = loaded.convertFramesToBitmaps(
                    normalizeRgb24(frames, 512, 512), 512, 512);
            if (bitmaps == null || bitmaps.isEmpty() || bitmaps.get(0) == null) {
                throw new IllegalStateException("사진 변환 결과를 받지 못했어요.");
            }
            return bitmaps.get(0);
        } finally {
            endGeneration(token);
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

    private static Bitmap centerCrop512(Bitmap source) {
        int size = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - size) / 2;
        int y = (source.getHeight() - size) / 2;
        Bitmap cropped = Bitmap.createBitmap(source, x, y, size, size);
        if (cropped.getWidth() == 512) return cropped;
        return Bitmap.createScaledBitmap(cropped, 512, 512, true);
    }

    public static synchronized void release() { closeLoaded(); }
    public static synchronized void closeLoaded() {
        if (loaded != null) {
            try { loaded.close(); } catch (Throwable ignored) {}
            loaded = null;
            loadedPath = null;
        }
    }
}
