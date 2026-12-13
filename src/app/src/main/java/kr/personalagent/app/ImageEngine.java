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
import io.aatricks.llmedge.image.diffusion.VideoGenerateParams;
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
    private static StableDiffusion loaded;
    private static String loadedPath;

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

    /** Kotlin suspend 함수를 동기 호출로 감싼다. */
    private static <T> T await(Object result, CountDownLatch latch,
                               AtomicReference<Object> holder) throws Exception {
        if (result != kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
            holder.set(result);
        } else {
            if (!latch.await(15, TimeUnit.MINUTES)) {
                throw new IllegalStateException("이미지 생성이 너무 오래 걸려요.");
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

    /** AI 변환 스타일별 영어 프롬프트. CLIP은 영어가 더 잘 먹힌다. */
    public static String stylePrompt(String style) {
        if (style == null) return "high quality, detailed";
        switch (style) {
            case "anime":
                return "anime style illustration, clean line art, vibrant colors, studio quality";
            case "illustration":
                return "digital illustration, painterly, detailed, warm colors";
            case "watercolor":
                return "watercolor painting, soft washes, paper texture, gentle colors";
            case "photo":
                return "photorealistic, natural skin texture, sharp focus, professional photo";
            default:
                return style;
        }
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
            loaded = await(result, latch, holder);
            if (loaded == null) throw new IllegalStateException("이미지 엔진을 불러오지 못했어요.");
            loadedPath = model.getAbsolutePath();
        }
    }

    public static synchronized Bitmap generate(Context context, String prompt,
                                               StepProgress stepProgress) throws Exception {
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
    }


    /**
     * 사진 AI 변환(img2img).
     * llmedge 0.3.9에는 전용 img2img API가 없어, initImage와 strength를 받는
     * txt2vid 경로를 1프레임으로 호출한다. 네이티브 라이브러리 안에는
     * stable-diffusion.cpp의 IMG2IMG 모드가 들어 있다.
     * strength(0~1)가 클수록 원본에서 멀어진다.
     */
    public static synchronized Bitmap img2img(Context context, Bitmap source, String prompt,
                                              float strength, StepProgress stepProgress) throws Exception {
        if (source == null) throw new IllegalStateException("변환할 사진이 없어요.");
        ensureLoaded(context);
        Bitmap init = centerCrop512(source);
        if (stepProgress != null) {
            loaded.setProgressCallback((step, total, frame, frames, seconds) ->
                    stepProgress.on(step, total));
        }
        float denoise = Math.max(0.05f, Math.min(0.95f, strength));
        VideoGenerateParams params = new VideoGenerateParams(
                prompt, "blurry, low quality, distorted", 512, 512, 1, 1, 1.0f,
                System.currentTimeMillis() % 100000000L, init, denoise, 0f,
                SampleMethod.DEFAULT, Scheduler.DEFAULT, new EasyCacheParams());
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Object> holder = new AtomicReference<>();
        Object result = loaded.txt2vid(params,
                (step, total, frame, frames, seconds) -> {
                    if (stepProgress != null) stepProgress.on(step, total);
                }, continuation(latch, holder));
        java.util.List<Bitmap> frames = await(result, latch, holder);
        if (frames == null || frames.isEmpty() || frames.get(0) == null) {
            throw new IllegalStateException("사진 변환 결과를 받지 못했어요.");
        }
        return frames.get(0);
    }

    private static Bitmap centerCrop512(Bitmap source) {
        int size = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - size) / 2;
        int y = (source.getHeight() - size) / 2;
        Bitmap cropped = Bitmap.createBitmap(source, x, y, size, size);
        if (cropped.getWidth() == 512) return cropped;
        return Bitmap.createScaledBitmap(cropped, 512, 512, true);
    }

    public static synchronized void closeLoaded() {
        if (loaded != null) {
            try { loaded.close(); } catch (Throwable ignored) {}
            loaded = null;
            loadedPath = null;
        }
    }
}
