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
 * 콜라 내장 이미지 엔진(사진 수정 = 마스크 인페인팅 중심).
 * 엔진: stable-diffusion.cpp(MIT)를 직접 빌드한 전용 JNI(libcola_sd.so).
 * 기본 모델: SD1.5 인페인팅 전용 Q4_0 GGUF(약 1.75GB, 9채널 마스크 조건).
 * 모델은 APK에 넣지 않고 이미지 AI 화면에서 한 번 내려받는다.
 *
 * 사진 수정은 마스크 영역을 중심으로 512x512 정사각으로 잘라 생성하고,
 * 결과를 원본 위에 되붙인 뒤 마스크 밖 픽셀(얼굴·손·배경)은 원본을 그대로 쓴다.
 * cfg는 7.0 고정(LCM 1.5와 섞지 않는다), 사진 수정 스텝은 v0.10.27부터
 * 속도 등급과 무관하게 12로 고정한다(강도 95%에서 실제 12스텝).
 * 사진 없이 지시만으로 그리는 그림은 SDXS-512(1스텝)·SDXL-Turbo(txt2img) 경로를 쓴다.
 * 사진과 지시는 폰 밖으로 나가지 않는다.
 */
public final class ImageEngine {
    /** 빠른 모델: SDXS 1스텝 증류. 빠르지만 얼굴·손·구도 품질 한계가 크다. */
    public static final String MODEL_FAST = "fast";
    /** 고품질 모델: DreamShaper 7 LCM(SD1.5 실사 파인튠) Q4_0 GGUF, 약 1.75GB. */
    public static final String MODEL_QUALITY = "quality";
    public static final String MODEL_NAME = "SDXS-512 (Q8_0)";
    public static final long MODEL_BYTES = 682847200L;
    private static final String MODEL_URL =
            "https://huggingface.co/concedo/sdxs-512-tinySDdistilled-GGUF/resolve/"
                    + "3144d898d61492f8382ffcabec055733fc5b2a0e/"
                    + "sdxs-512-tinySDdistilled_Q8_0.gguf";
    public static final String QUALITY_MODEL_NAME = "DreamShaper 7 LCM (Q4_0)";
    public static final long QUALITY_MODEL_BYTES = 1747190784L;
    private static final String QUALITY_MODEL_URL =
            "https://huggingface.co/darkmaniac7/TokForge-SD-GGUF-6GB/resolve/main/"
                    + "dreamshaper-7-lcm-q4_0-clipf16.gguf";
    /** 대형 모델: SDXL-Turbo Q4_0 GGUF 약 2.7GB. 폰에서 512px 약 45초 수준(타 기기 실측).
     *  라이선스는 Stability AI Community License(비상업 조건)라 개인용으로만 쓴다. */
    public static final String MODEL_XL = "xl";
    /** 인페인팅 전용 모델: SD1.5 Inpainting Q4_0 GGUF, 약 1.75GB.
     *  CreativeML OpenRAIL-M. gpustack 변환본은 llama-box 패치 sd.cpp용 실험본이라
     *  현재 엔진 호환은 실기기 확인이 필요하다. 일반 모델보다 마스크 경계가 낫도록
     *  9채널 인페인팅으로 학습된 모델이다. */
    public static final String MODEL_INPAINT = "inpaint";
    public static final String INPAINT_MODEL_NAME = "SD1.5 인페인팅 전용 (Q4_0, 약 1.75GB)";
    public static final long INPAINT_MODEL_BYTES = 1747219584L;
    private static final String INPAINT_MODEL_URL =
            "https://huggingface.co/gpustack/stable-diffusion-v1-5-inpainting-GGUF/resolve/main/"
                    + "stable-diffusion-v1-5-inpainting-Q4_0.gguf";
    public static final String XL_MODEL_NAME = "SDXL-Turbo (Q4_0, 약 2.7GB)";
    public static final long XL_MODEL_BYTES = 2700000000L;
    private static final String XL_MODEL_URL =
            "https://huggingface.co/FraserB-dev/sdxl-turbo-gguf/resolve/main/"
                    + "sdxl_turbo-q4_0.gguf";

    public static String selectedModel(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("image_defaults_v1018_migrated", false)) {
            // v0.10.18: 안전 단계가 올라가 있으면 크롭 인페인팅을 건너뛰고
            // 전체 프레임 320px로 가서 옷 영역이 너무 작게 그려졌다(395초·변화 없음).
            // 한 번 초기화해 옷 변경이 크롭 경로를 타게 한다.
            prefs.edit().putInt("image_safe_level", 0)
                    .putBoolean("image_defaults_v1018_migrated", true).apply();
        }
        if (!prefs.getBoolean("image_defaults_v1014_migrated", false)) {
            // v0.10.14: LCM 모델 + 마스크 인페인팅 조합이 파란 블러로 뭉개졌다.
            // 사진 수정은 9채널 인페인팅 전용 모델 하나만 기본으로 쓴다.
            // 옵션 버튼은 없다. 모델이 없으면 다운로드 안내만 보여준다.
            prefs.edit().putString("image_model", MODEL_INPAINT)
                    .putString("image_speed", SPEED_FAST)
                    .putBoolean("image_defaults_v1014_migrated", true).apply();
        }
        return MODEL_INPAINT;
    }

    private static File modelFileFor(Context context, String model) {
        File dir = new File(context.getFilesDir(), "image");
        String name = MODEL_INPAINT.equals(model) ? "sd15-inpainting-q4_0.gguf"
                : MODEL_XL.equals(model) ? "sdxl-turbo-q4_0.gguf"
                : MODEL_QUALITY.equals(model) ? "dreamshaper-7-lcm-q4_0.gguf"
                : "sdxs-512.gguf";
        return new File(dir, name);
    }

    /** 모델·속도 기준 예상 소요 시간(초). 진행 표시에 쓴다. */
    public static long estimatedSeconds(Context context) {
        String speed = selectedSpeed(context);
        if (inpaintSelected(context)) {
            // v0.10.27: 크롭 448px·12스텝·cfg 7.0 고정. 실패한 판의 실측(스텝당
            // 40초 안팎, 발열 스로틀 시 50~60초)으로 역산하면 샘플링만 480~720초라
            // 예상치를 거기에 맞춘다. 실제 남은 시간은 3스텝 뒤 평균 T로 계산한다.
            return 540;
        }
        if (xlSelected(context)) return 60;
        if (qualitySelected(context)) {
            // 실기기: 고품질 모델 384px·4스텝이 모델 로드 포함 129초 걸렸다.
            if (SPEED_FAST.equals(speed)) return 90;
            if (SPEED_QUALITY.equals(speed)) return 220;
            return 150;
        }
        return 20;
    }

    public static int plannedSteps(Context context) { return modelSteps(context); }

    public static void selectModel(Context context, String model) {
        context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .edit().putString("image_model", model).apply();
        if (!generating) closeNativeInternal();
    }

    /** 속도: 빠른(기본)/균형/고품질. 화면 선택 버튼은 없앴고 빠른이 기본이다. */
    public static final String SPEED_FAST = "fast";
    public static final String SPEED_BALANCED = "balanced";
    public static final String SPEED_QUALITY = "quality";

    public static String selectedSpeed(Context context) {
        // v0.10.13 기본값 마이그레이션(고품질 모델+빠른 속도)을 먼저 적용한다.
        selectedModel(context);
        return context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getString("image_speed", SPEED_FAST);
    }

    public static void selectSpeed(Context context, String speed) {
        context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .edit().putString("image_speed", speed).apply();
    }

    public static String speedLabel(Context context) {
        String speed = selectedSpeed(context);
        if (SPEED_FAST.equals(speed)) return "빠른";
        if (SPEED_QUALITY.equals(speed)) return "고품질";
        return "균형";
    }

    public static boolean qualitySelected(Context context) {
        return MODEL_QUALITY.equals(selectedModel(context));
    }

    public static boolean xlSelected(Context context) {
        return MODEL_XL.equals(selectedModel(context));
    }

    public static boolean inpaintSelected(Context context) {
        return MODEL_INPAINT.equals(selectedModel(context));
    }

    public static String selectedModelName(Context context) {
        if (inpaintSelected(context)) return INPAINT_MODEL_NAME;
        if (xlSelected(context)) return XL_MODEL_NAME;
        return qualitySelected(context) ? QUALITY_MODEL_NAME : MODEL_NAME;
    }

    public static long selectedModelBytes(Context context) {
        if (inpaintSelected(context)) return INPAINT_MODEL_BYTES;
        if (xlSelected(context)) return XL_MODEL_BYTES;
        return qualitySelected(context) ? QUALITY_MODEL_BYTES : MODEL_BYTES;
    }

    private static String selectedModelUrl(Context context) {
        if (inpaintSelected(context)) return INPAINT_MODEL_URL;
        if (xlSelected(context)) return XL_MODEL_URL;
        return qualitySelected(context) ? QUALITY_MODEL_URL : MODEL_URL;
    }

    private static int modelSteps(Context context) {
        String speed = selectedSpeed(context);
        if (inpaintSelected(context)) {
            // v0.10.27: 속도 등급이 저장되어 있어도 12스텝으로 고정한다.
            // (예전엔 균형/고품질이 14스텝이라 같은 버튼으로 17% 더 걸렸다.)
            return INPAINT_STEPS;
        }
        if (xlSelected(context)) {
            if (SPEED_FAST.equals(speed)) return 2;
            if (SPEED_QUALITY.equals(speed)) return 4;
            return 3;
        }
        if (!qualitySelected(context)) return 1;
        // 고품질 모델 기본(빠른)은 384px·4스텝. 균형/고품질은 더 오래 걸리는 선택지다.
        if (SPEED_FAST.equals(speed)) return 4;
        if (SPEED_QUALITY.equals(speed)) return 8;
        return 6;
    }

    private static float modelCfg(Context context) {
        if (inpaintSelected(context)) return 7.0f;
        return qualitySelected(context) ? 1.5f : 1.0f;
    }

    public interface Progress { void on(long done, long total, long etaSeconds); }
    public interface StepProgress { void on(int step, int total); }

    private static volatile boolean downloading = false;
    private static volatile boolean generating = false;
    /** 마지막 취소 사유: ""=없음, "user"=사용자 취소, "timeout"=시간 초과. */
    private static volatile String cancelReason = "";
    private static final java.util.concurrent.atomic.AtomicLong generationToken =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /** v0.10.27: 480초 벽시계 제한(GENERATION_TIMEOUT_SECONDS)을 없앴다.
     *  448px·12스텝은 이 기기에서 로드 제외 8분 안팎이라, 진행이 살아 있으면
     *  끝까지 완주시키고 진짜 멈춤만 잡는다. 아래는 그 마지막 안전장치다. */
    public static final long SAMPLING_HARD_CAP_SECONDS = 1800L; // 30분
    /** 스텝 진행이 이 시간(초) 동안 없으면 멈춘 것으로 본다.
     *  실패한 판에서 스텝당 40초 이상, 발열 스로틀에서 50~60초가 나왔다.
     *  45~60초로 잡으면 첫 스텝만 느려져도 정상 판을 끊는다. 150초로 둔다. */
    public static final long STEP_STALL_SECONDS = 150L;
    /** 준비(모델 로드 등) 단계 제한(초). 샘플링 시계와 따로 잰다. */
    public static final long PREPARE_TIMEOUT_SECONDS = 240L;
    /** 사진 수정 요청 스텝. 속도 등급(빠른/균형/고품질)과 무관하게 12로 고정한다.
     *  인페인팅은 12와 14의 결과 차이가 거의 없고, 등급이 스텝을 바꾸면
     *  같은 버튼인데 시간이 달라져 진단 숫자의 의미가 없어진다. */
    public static final int INPAINT_STEPS = 12;
    /** 현재 단계: "prepare"=준비, "sampling"=샘플링, ""=대기. UI도 이 시계를 쓴다. */
    private static volatile String generationPhase = "";
    private static volatile long generationStartMs = 0L;
    private static volatile long phaseStartMs = 0L;
    private static volatile String timeoutPhase = "";
    /** 진행률 폴러가 마지막으로 읽은 스텝. UI 표시·진단·멈춤 감지에 쓴다. */
    private static volatile int lastStepNumber = 0;
    private static volatile int lastStepTotal = 0;
    /** 마지막으로 스텝 번호가 바뀐 시각(ms). 멈춤 감지의 기준점이다. */
    private static volatile long lastStepAtMs = 0L;
    /** 스텝 사이 간격의 합과 개수. 평균 T(초)를 여기서 낸다. */
    private static volatile long stepIntervalSumMs = 0L;
    private static volatile int stepIntervalCount = 0;
    /** 이 기기의 .so가 진행 콜백(JNI)을 갖고 있는지. 없으면 스텝 표시·멈춤 감지를 건다. */
    private static volatile boolean stepProgressSupported = false;
    private static volatile boolean stepProgressUnsupported = false;
    /** 크롭 인페인팅 캔버스 한 변(px). 마스크 주변만 이 크기로 생성한다. */
    private static final int INPAINT_CROP_SIZE = 448;
    /** 전용 이미지 JNI 컨텍스트 핸들. 0이면 없음. */
    private static long nativeCtx = 0L;
    private static String nativeModelPath = null;
    /** 진단용: 마지막 모델 로드 시간(ms)과 재사용 여부. -1이면 아직 로드 전. */
    private static volatile long lastModelLoadMs = -1L;
    private static volatile boolean lastModelReused = false;
    private static final int NATIVE_THREADS = 6;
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
        if (level == 1) return 384;
        if (level == 2) return 320;
        if (photoEdit && inpaintSelected(context)) return 448;
        String speed = selectedSpeed(context);
        if (SPEED_FAST.equals(speed)) return 384;
        if (SPEED_QUALITY.equals(speed)) return 512;
        return 448;
    }

    public static boolean isGenerating() { return generating; }

    /** UI·엔진이 함께 쓰는 단일 시계: 전체 경과(초). */
    public static long generationElapsedSeconds() {
        return generating && generationStartMs > 0L
                ? Math.max(0L, (System.currentTimeMillis() - generationStartMs) / 1000L) : 0L;
    }

    /** 현재 단계 경과(초). 준비/샘플링 시계가 따로 돈다. */
    public static long phaseElapsedSeconds() {
        return generating && phaseStartMs > 0L
                ? Math.max(0L, (System.currentTimeMillis() - phaseStartMs) / 1000L) : 0L;
    }

    public static String generationPhaseLabel() {
        if (!generating) return "";
        return "sampling".equals(generationPhase) ? "샘플링" : "준비";
    }

    /** 화면 표시용 진행 문구. 예: "생성 3/12 스텝". 아직 모르면 "". */
    public static String progressText() {
        if (!generating || lastStepNumber <= 0) return "";
        int total = lastStepTotal > 0 ? lastStepTotal : INPAINT_STEPS;
        return "생성 " + lastStepNumber + "/" + total + " 스텝";
    }

    /** 3스텝 이상 지나 평균 T가 잡혔을 때만 남은 시간(초)을 낸다. 모르면 -1. */
    public static long remainingSecondsEstimate() {
        if (!generating || !"sampling".equals(generationPhase)) return -1L;
        int total = lastStepTotal;
        int step = lastStepNumber;
        if (total <= 0 || step < 3 || step >= total) return -1L;
        long avgMs = averageStepMillis();
        if (avgMs <= 0L) return -1L;
        return Math.max(1L, Math.round((total - step) * (double) avgMs / 1000.0));
    }

    /** 이 기기 .so가 진행 콜백을 갖고 있는지. 진단 줄에 그대로 남긴다. */
    public static boolean stepProgressAvailable() { return stepProgressSupported; }

    /** 최근 판에서 잰 스텝 평균 시간(ms). 모르면 0. */
    private static long averageStepMillis() {
        int count = stepIntervalCount;
        return count > 0 ? stepIntervalSumMs / count : 0L;
    }

    /** 네이티브 호출 직전에 샘플링 시계를 새로 시작한다. */
    private static void markSamplingStart(long token) {
        if (generationToken.get() != token) return;
        generationPhase = "sampling";
        phaseStartMs = System.currentTimeMillis();
        lastStepNumber = 0;
        lastStepTotal = 0;
        lastStepAtMs = phaseStartMs;
        stepIntervalSumMs = 0L;
        stepIntervalCount = 0;
        diag("준비", Math.max(0L, (phaseStartMs - generationStartMs) / 1000L) + "초");
    }

    /**
     * 진행 중인 네이티브 생성을 취소한다.
     * 표시만 취소하고 엔진이 계속 도는 일이 없게 generating을 강제로 내리고,
     * 엔진을 닫아 다음 요청이 새로 로드하게 한다.
     */
    public static void cancelGeneration() {
        cancelGeneration("user");
    }

    public static void cancelGeneration(String reason) {
        cancelReason = reason == null ? "user" : reason;
        forceStopGeneration();
    }

    public static String cancelReason() { return cancelReason; }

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

    /** 스텝이 하나 끝날 때마다 웨이크락 만료를 뒤로 민다.
     *  한 번 잡은 시간만 믿으면 긴 판에서 화면이 꺼질 수 있다. */
    private static void renewWakeLock() {
        try {
            if (generationWakeLock != null && generationWakeLock.isHeld()) {
                generationWakeLock.acquire((STEP_STALL_SECONDS * 4L + 300L) * 1000L);
            }
        } catch (Throwable ignored) {}
    }

    private static void checkToken(long token) {
        if (generationToken.get() != token) {
            throw new IllegalStateException(cancelMessage());
        }
    }

    private static String cancelMessage() {
        if ("stall".equals(cancelReason)) {
            int total = lastStepTotal > 0 ? lastStepTotal : INPAINT_STEPS;
            return "샘플링이 " + lastStepNumber + "/" + total + " 스텝에서 "
                    + STEP_STALL_SECONDS + "초 넘게 진행되지 않아 중단했어요.";
        }
        if (!"timeout".equals(cancelReason)) return "사용자가 취소했어요.";
        if ("prepare".equals(timeoutPhase)) {
            return "시간 초과로 중단했어요. 모델 준비 단계가 "
                    + PREPARE_TIMEOUT_SECONDS + "초 안에 끝나지 않았어요.";
        }
        return "시간 초과로 중단했어요. 샘플링이 "
                + SAMPLING_HARD_CAP_SECONDS + "초를 넘어 멈췄어요.";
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
            // v0.10.27: 448·12는 샘플링만 8분을 넘길 수 있다. 실제로는 스텝이
            // 바뀔 때마다 renewWakeLock()이 다시 늘리지만, 한 번 잡을 때도
            // 준비(240초) + 샘플링 상한(30분) + 여유를 덮게 잡는다.
            generationWakeLock.acquire(
                    (PREPARE_TIMEOUT_SECONDS + SAMPLING_HARD_CAP_SECONDS + 300L) * 1000L);
        }
        // 네이티브 크래시 감지용 표시를 먼저 남긴다. 정상 종료하면 지운다.
        try {
            java.io.FileOutputStream markerOut = new java.io.FileOutputStream(markerFile(context));
            markerOut.write((mode + " " + System.currentTimeMillis()).getBytes("UTF-8"));
            markerOut.close();
        } catch (Throwable ignored) {}
        cancelReason = "";
        timeoutPhase = "";
        long token = generationToken.incrementAndGet();
        generating = true;
        generationPhase = "prepare";
        generationStartMs = System.currentTimeMillis();
        phaseStartMs = generationStartMs;
        // 워치독은 엔진 하나만 둔다(UI는 이 시계를 읽기만 한다).
        // 준비 시계와 샘플링 시계를 나눠 각 단계 제한을 따로 잰다.
        Thread watchdog = new Thread(() -> {
            while (generating && generationToken.get() == token) {
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (!generating || generationToken.get() != token) return;
                if ("sampling".equals(generationPhase)) {
                    // v0.10.27: 480초 벽시계 제한을 없앴다. 진행이 살아 있으면
                    // 30분까지 기다리고, 스텝이 150초 넘게 멈추면 그때만 끊는다.
                    if (phaseElapsedSeconds() > SAMPLING_HARD_CAP_SECONDS) {
                        timeoutPhase = "sampling";
                        cancelGeneration("timeout");
                        return;
                    }
                    if (lastStepAtMs > 0L && lastStepTotal > 0
                            && lastStepNumber > 0 && lastStepNumber < lastStepTotal
                            && System.currentTimeMillis() - lastStepAtMs
                                    > STEP_STALL_SECONDS * 1000L) {
                        timeoutPhase = "stall";
                        cancelGeneration("stall");
                        return;
                    }
                } else if (phaseElapsedSeconds() > PREPARE_TIMEOUT_SECONDS) {
                    timeoutPhase = "prepare";
                    cancelGeneration("timeout");
                    return;
                }
            }
        }, "cola-image-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        return token;
    }

    private static void endGeneration(Context context, long token) {
        // v0.10.27: 이번 판의 샘플링 경과와 스텝 평균 T를 진단에 남긴다.
        // T는 저장해 다음 판의 남은 시간 안내(3스텝 뒤부터)에 쓴다.
        if (phaseStartMs > 0L) {
            diag("샘플링", Math.max(0L, (System.currentTimeMillis() - phaseStartMs) / 1000L) + "초");
        }
        long avgMs = averageStepMillis();
        if (avgMs > 0L) {
            try {
                context.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                        .putLong("image_step_ms", avgMs).apply();
            } catch (Throwable ignored) {}
        }
        generating = false;
        generationPhase = "";
        releaseWakeLock();
        try { markerFile(context).delete(); } catch (Throwable ignored) {}
        // 피클 조언: 타임아웃·취소·실패 때 컨텍스트를 닫지 않고 살려 재사용한다.
        // 닫으면 다음 시도에서 1.75GB 모델을 다시 로드해 더 느려진다.
        // 취소 요청(sd_cancel_generation) 뒤 컨텍스트는 다음 생성에 그대로 쓴다.
    }

    private static void closeNativeInternal() {
        long handle;
        synchronized (STATE_LOCK) {
            handle = nativeCtx;
            nativeCtx = 0L;
            nativeModelPath = null;
        }
        if (handle != 0L) {
            try { NativeSd.nativeDestroy(handle); } catch (Throwable ignored) {}
        }
    }


    private ImageEngine() {}

    public static File modelFile(Context context) {
        File dir = new File(context.getFilesDir(), "image");
        if (!dir.exists()) dir.mkdirs();
        return modelFileFor(context, selectedModel(context));
    }

    public static boolean ready(Context context) {
        File file = modelFile(context);
        return file.exists() && file.length() > selectedModelBytes(context) * 9 / 10;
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
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    selectedModelUrl(context)).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            conn.connect();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new IllegalStateException("다운로드 실패 (" + code + ")");
            boolean append = code == 206 && existing > 0;
            long done = append ? existing : 0L;
            long total = selectedModelBytes(context);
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
            if (part.length() < selectedModelBytes(context) * 9 / 10) {
                throw new IllegalStateException("다운로드가 중간에 끊겼어요. 다시 누르면 이어받아요.");
            }
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new IllegalStateException("모델 파일을 옮기지 못했어요.");
            if (progress != null) progress.on(out.length(), total, 0L);
        } finally {
            downloading = false;
        }
    }

    private static final Object ENSURE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean PRELOADING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * 사진 화면 진입 시 모델을 미리 연다. 생성 시작 때 로드 시간을 줄인다.
     * 이미 열려 있거나 생성 중이면 아무것도 하지 않는다.
     */
    public static void preloadAsync(Context context) {
        if (generating || !NativeSd.available() || !ready(context)) return;
        synchronized (STATE_LOCK) {
            if (nativeCtx != 0L) return;
        }
        if (!PRELOADING.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                if (!generating) ensureNative(app);
            } catch (Throwable ignored) {
            } finally {
                PRELOADING.set(false);
            }
        }, "cola-image-preload").start();
    }

    /** 네이티브 진행률(현재 스텝/전체)을 폴링해 화면 콜백으로 넘긴다.
     *  v0.10.27: 읽은 스텝을 엔진 상태로도 남겨 진행 표시·멈춤 감지·진단에 쓴다.
     *  스텝 사이 시간을 모아 평균 T를 내고, 스텝이 바뀔 때마다 웨이크락을 민다. */
    private static Thread startProgressPoller(StepProgress stepProgress, long token) {
        if (stepProgressUnsupported || !NativeSd.available()) return null;
        Thread poller = new Thread(() -> {
            int lastStep = -1, lastTotal = -1;
            long lastAt = 0L;
            while (generating && generationToken.get() == token) {
                try {
                    int step = NativeSd.nativeProgressStep();
                    int total = NativeSd.nativeProgressTotal();
                    stepProgressSupported = true;
                    if (total > 0 && (step != lastStep || total != lastTotal)) {
                        long now = System.currentTimeMillis();
                        if (lastAt > 0L && lastTotal == total && lastStep >= 0 && step > lastStep) {
                            stepIntervalSumMs += Math.max(0L, now - lastAt);
                            stepIntervalCount++;
                        }
                        lastStep = step;
                        lastTotal = total;
                        lastAt = now;
                        lastStepNumber = step;
                        lastStepTotal = total;
                        lastStepAtMs = now;
                        renewWakeLock();
                        if (stepProgress != null) stepProgress.on(step, total);
                    }
                    Thread.sleep(500L);
                } catch (LinkageError e) {
                    // .so에 진행 콜백 JNI가 없으면 여기서 한 번만 표시하고 끝낸다.
                    stepProgressUnsupported = true;
                    return;
                } catch (InterruptedException ignored) {
                    return;
                } catch (Throwable ignored) {
                    return;
                }
            }
        }, "cola-image-progress");
        poller.setDaemon(true);
        poller.start();
        return poller;
    }

    private static long ensureNative(Context context) throws Exception {
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!ready(context)) throw new IllegalStateException("이미지 모델이 아직 없어요.");
        return ensureNativeModel(context, selectedModel(context));
    }

    private static long ensureNativeModel(Context context, String model) throws Exception {
        synchronized (ENSURE_LOCK) {
            return ensureNativeModelLocked(context, model);
        }
    }

    private static long ensureNativeModelLocked(Context context, String model) throws Exception {
        File file = modelFileFor(context, model);
        long handle;
        synchronized (STATE_LOCK) { handle = nativeCtx; }
        if (handle != 0L && !file.getAbsolutePath().equals(nativeModelPath)) {
            closeNativeInternal();
            handle = 0L;
        }
        if (handle != 0L) {
            // 같은 모델이면 컨텍스트를 그대로 재사용한다. 1.75GB 재로드를 피한다.
            lastModelReused = true;
        }
        if (handle == 0L) {
            // 두뇌 모델과 동시에 메모리에 올리지 않는다.
            LocalBrain.unloadModel();
            long loadStart = System.currentTimeMillis();
            // v0.10.10 Vulkan 빌드 뒤 앱이 안 열리는 보고가 있어 CPU 전용으로 되돌렸다.
            handle = NativeSd.nativeCreate(file.getAbsolutePath(),
                    NATIVE_THREADS, false);
            lastModelLoadMs = System.currentTimeMillis() - loadStart;
            lastModelReused = false;
            if (handle == 0L) {
                throw new IllegalStateException("이미지 엔진을 불러오지 못했어요. "
                        + NativeSd.nativeLastError());
            }
            synchronized (STATE_LOCK) {
                nativeCtx = handle;
                nativeModelPath = file.getAbsolutePath();
            }
        }
        return handle;
    }

    public static Bitmap generate(Context context, String prompt,
                                               StepProgress stepProgress) throws Exception {
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "txt2img");
            startProgressPoller(stepProgress, token);
            long handle = ensureNative(context);
            checkToken(token);
            int size = generationSize(context, false);
            if (stepProgress != null) stepProgress.on(0, modelSteps(context));
            markSamplingStart(token);
            byte[] out = NativeSd.nativeTxt2Img(handle, prompt, size, size,
                    modelSteps(context), modelCfg(context),
                    System.currentTimeMillis() % 100000000L);
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                throw new IllegalStateException("이미지를 만들지 못했어요. "
                        + NativeSd.nativeLastError());
            }
            if (stepProgress != null) stepProgress.on(modelSteps(context), modelSteps(context));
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

    /** 마지막 사진 수정이 실제로 탄 경로 1줄 진단. 성공·실패 모두 남는다.
     *  화면은 완료 문구와 실패 문구 뒤에 이 줄을 그대로 붙여 보여준다. */
    public static volatile String lastDiagnostic = "";

    /** 진단 줄을 만드는 조각들. 값이 확인된 것만 넣는다(fix 적용 여부를 섞지 않는다). */
    private static final java.util.LinkedHashMap<String, String> diagParts =
            new java.util.LinkedHashMap<>();
    private static final Object DIAG_LOCK = new Object();

    private static void diagReset() {
        synchronized (DIAG_LOCK) { diagParts.clear(); }
    }

    private static void diag(String key, String value) {
        if (key == null || value == null || value.isEmpty()) return;
        synchronized (DIAG_LOCK) { diagParts.put(key, value); }
    }

    /** 지금까지 모인 값을 한 줄로 만든다. 진행 스텝·평균 T는 그 시점 값으로 채운다. */
    private static String diagText(int steps) {
        if (lastStepTotal > 0) diag("진행", lastStepNumber + "/" + lastStepTotal);
        else diag("요청스텝", steps + "개");
        long avgMs = averageStepMillis();
        if (avgMs > 0L) {
            diag("스텝평균T", String.format(java.util.Locale.US, "%.1f초", avgMs / 1000.0));
        }
        diag("진행콜백", stepProgressSupported ? "ok" : "없음");
        synchronized (DIAG_LOCK) {
            StringBuilder b = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : diagParts.entrySet()) {
                if (b.length() > 0) b.append(" · ");
                b.append(e.getKey()).append('=').append(e.getValue());
            }
            return b.toString();
        }
    }

    /** 모델·스레드·재사용 여부는 자바가 직접 확인한 값이다.
     *  batched_cfg·conv_direct·vae_tiling 셋은 엔진 .so 안에서 생성 옵션으로
     *  박혀 있어 자바에서 값을 확인할 수 없다. v0.10.27: 예전 줄은 옵션 이름만
     *  찍어 "적용됨"처럼 보였으므로, 출처를 글자에 적어 증거와 구분한다. */
    private static String modelDiag(Context context) {
        File f = modelFile(context);
        return selectedModelName(context) + " " + f.getName()
                + " " + (f.exists() ? (f.length() / 1048576L) + "MB" : "파일없음")
                + " 스레드" + NATIVE_THREADS
                + " 옵션(so고정)=batched_cfg·conv_direct·vae_tiling=on"
                + (lastModelReused ? " 재사용"
                        : lastModelLoadMs >= 0
                                ? " 로드" + Math.round(lastModelLoadMs / 1000.0) + "초"
                                : "");
    }

    /** 얼굴 반경 fr은 가로(w) 기준 비율이다. 세로 오프셋은 fy=fr*w/h로 환산한다. */
    private static float faceFy(float fr, int w, int h) {
        return h > 0 ? fr * (float) w / h : fr;
    }

    /** 턱선 y(세로 비율). 얼굴 그대로일 때 마스크·합성 가드의 경계다. */
    private static float jawY(float fcy, float fy) {
        return fcy + fy * 1.05f;
    }

    /**
     * 진단 줄에 마스크 비율·크롭 박스와 얼굴 검출 박스·마스크 상단·
     * 얼굴 타원 안 마스크 비율을 붙인다. faceInMask가 0%가 아니면
     * 얼굴 그대로인데도 얼굴이 생성 영역에 들어갔다는 뜻이다.
     */
    private static void recordMaskDiag(Bitmap source, Bitmap mask, int[] cropBox,
                                      ImageSegmenter.Result seg) {
        if (seg != null && seg.ok() && source != null) {
            // v0.10.29(104): faceBox·jawY는 얼굴 피부 bbox에서 온다(추정치 없음).
            recordSegDiag(source, mask, cropBox, seg);
            return;
        }
        int pct = 0;
        float maskTop = -1f;
        int faceInMaskPct = 0;
        float[] face = source == null ? null : detectFace(source);
        int sw0 = source == null ? 0 : source.getWidth();
        int sh0 = source == null ? 0 : source.getHeight();
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, Math.max(1, sw0), Math.max(1, sh0));
        float jaw = jawY(fcy, fy);
        if (mask != null && mask.getWidth() > 0 && mask.getHeight() > 0) {
            int sw = Math.min(256, mask.getWidth());
            int sh = Math.max(1, Math.round(mask.getHeight() * (float) sw / mask.getWidth()));
            Bitmap small = (sw == mask.getWidth() && sh == mask.getHeight())
                    ? mask : Bitmap.createScaledBitmap(mask, sw, sh, true);
            int[] px = new int[sw * sh];
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            long hit = 0, faceTotal = 0, faceHit = 0;
            for (int y = 0; y < sh; y++) {
                float ny = (y + 0.5f) / sh;
                for (int x = 0; x < sw; x++) {
                    float nx = (x + 0.5f) / sw;
                    int p = px[y * sw + x];
                    int v = Math.max((p >> 16) & 0xFF,
                            Math.max((p >> 8) & 0xFF, p & 0xFF));
                    if (v > 32) {
                        hit++;
                        if (maskTop < 0f) maskTop = ny;
                    }
                    if (ellipse(nx - fcx, ny - (fcy - fy * 0.08f),
                            fr * 0.92f, fy * 0.82f)) {
                        faceTotal++;
                        if (v > 32) faceHit++;
                    }
                }
            }
            pct = Math.round(hit * 100f / Math.max(1, px.length));
            faceInMaskPct = faceTotal == 0 ? 0
                    : Math.round(faceHit * 100f / faceTotal);
        }
        String box = cropBox == null ? "없음"
                : "[" + cropBox[0] + "," + cropBox[1] + "," + cropBox[2] + "," + cropBox[3] + "]";
        String faceBox = String.format(java.util.Locale.US,
                "[%.3f,%.3f,%.3f,%.3f]%s",
                fcx - fr * 0.92f, fcy - fy * 0.90f, fr * 1.84f, fy * 1.64f,
                face == null ? "(추정)" : "");
        diag("mask", pct + "%");
        diag("cropBox", box);
        diag("faceBox", faceBox);
        diag("maskTop", String.format(java.util.Locale.US, "%.3f", maskTop));
        diag("jawY", String.format(java.util.Locale.US, "%.3f", jaw));
        diag("faceInMask", faceInMaskPct + "%");
        diag("faceSrc", "레거시");
    }

    /**
     * v0.10.29(104) 진단: 분할 결과로 mask%·maskTop·faceBox·jawY·faceInMask를
     * 그대로 적고, 얼굴·머리카락이 마스크에 들어간 비율(0%여야 함)도 함께 남긴다.
     */
    private static void recordSegDiag(Bitmap source, Bitmap mask, int[] cropBox,
                                      ImageSegmenter.Result seg) {
        int sw = Math.max(1, source.getWidth()), sh = Math.max(1, source.getHeight());
        int pct = seg.maskPct;
        float maskTop = -1f;
        int faceInMaskPct = seg.faceInMaskPct;
        if (mask != null && mask.getWidth() > 0 && mask.getHeight() > 0) {
            int mw = Math.min(256, mask.getWidth());
            int mh = Math.max(1, Math.round(mask.getHeight() * (float) mw / mask.getWidth()));
            Bitmap small = (mw == mask.getWidth() && mh == mask.getHeight())
                    ? mask : Bitmap.createScaledBitmap(mask, mw, mh, true);
            int[] px = new int[mw * mh];
            small.getPixels(px, 0, mw, 0, 0, mw, mh);
            long hit = 0;
            for (int y = 0; y < mh; y++) {
                for (int x = 0; x < mw; x++) {
                    int p = px[y * mw + x];
                    int v = Math.max((p >> 16) & 0xFF, Math.max((p >> 8) & 0xFF, p & 0xFF));
                    if (v <= 32) continue;
                    hit++;
                    if (maskTop < 0f) maskTop = (y + 0.5f) / mh;
                }
            }
            if (hit > 0) pct = Math.round(hit * 100f / (mw * mh));
        }
        int[] fb = seg.faceBox;
        String faceBox = String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f,%.3f]",
                fb[0] / (float) sw, fb[1] / (float) sh,
                (fb[2] - fb[0]) / (float) sw, (fb[3] - fb[1]) / (float) sh);
        String box = cropBox == null ? "없음"
                : "[" + cropBox[0] + "," + cropBox[1] + "," + cropBox[2] + "," + cropBox[3] + "]";
        diag("mask", pct + "%");
        diag("cropBox", box);
        diag("faceBox", faceBox);
        diag("maskTop", String.format(java.util.Locale.US, "%.3f", maskTop));
        diag("jawY", String.format(java.util.Locale.US, "%.3f", seg.jawY / (float) sh));
        diag("faceInMask", faceInMaskPct + "%");
        diag("faceSrc", "분할");
        diag("분할", seg.elapsedMs + "ms 신뢰" + Math.round(seg.meanConf * 100) + "%"
                + "·얼굴" + Math.round(seg.faceConf * 100) + "%"
                + " 옷" + seg.clothesCoveredPct + "% 머리" + seg.hairInMaskPct + "%");
    }

    public static Bitmap img2img(Context context, Bitmap source, String prompt,
                                              float strength, StepProgress stepProgress) throws Exception {
        return img2img(context, source, prompt, "", strength, stepProgress);
    }

    public static Bitmap img2img(Context context, Bitmap source, String prompt,
                                              String negativePrompt, float strength,
                                              StepProgress stepProgress) throws Exception {
        // 전체를 다시 그리지 않는다. 지시 대상 영역만 마스크 인페인팅하고
        // 나머지 픽셀은 원본 그대로 합성한다.
        // v0.10.29(104): 채팅 경로도 마스크를 직접 만들지 않고 null로 넘긴다.
        // 그래야 inpaint 안에서 온디바이스 분할이 옷 영역을 찾는다(추정 좌표 없음).
        return inpaint(context, source, null, prompt,
                negativePrompt, strength, stepProgress);
    }

    /**
     * 마스크 인페인팅 사진 수정.
     * mask: source와 같은 비율의 흑백 비트맵. 흰색(255)=바꿀 영역, 검정=원본 유지.
     * 생성은 stable-diffusion.cpp mask_image로 하고, 최종 합성에서도 마스크
     * 밖 픽셀은 원본을 그대로 써서 얼굴·배경·팔·손이 바뀌지 않는다.
     */
    public static Bitmap inpaint(Context context, Bitmap source, Bitmap mask,
                                              String prompt, String negativePrompt,
                                              float strength,
                                              StepProgress stepProgress) throws Exception {
        return inpaint(context, source, mask, prompt, negativePrompt, strength,
                stepProgress, true);
    }

    /** keepFace=true면 얼굴·머리카락 원본 100% 복원, false면 얼굴도 생성에 맡긴다.
     *  v0.10.27: 성공·실패와 무관하게 lastDiagnostic에 1줄 진단이 남는다.
     *  실패는 예외를 그대로 던지고 화면이 lastDiagnostic을 이어 붙여 보여준다. */
    public static Bitmap inpaint(Context context, Bitmap source, Bitmap mask,
                                              String prompt, String negativePrompt,
                                              float strength,
                                              StepProgress stepProgress,
                                              boolean keepFace) throws Exception {
        diagReset();
        diag("속도", speedLabel(context));
        try {
            Bitmap out = inpaintInternal(context, source, mask, prompt, negativePrompt,
                    strength, stepProgress, keepFace);
            lastDiagnostic = "진단: " + diagText(INPAINT_STEPS);
            return out;
        } catch (Exception e) {
            lastDiagnostic = "진단: " + diagText(INPAINT_STEPS);
            throw e;
        } catch (Throwable e) {
            lastDiagnostic = "진단: " + diagText(INPAINT_STEPS);
            throw new IllegalStateException(cancelMessage());
        }
    }

    private static Bitmap inpaintInternal(Context context, Bitmap source, Bitmap mask,
                                              String prompt, String negativePrompt,
                                              float strength,
                                              StepProgress stepProgress,
                                              boolean keepFace) throws Exception {
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!ready(context)) throw new IllegalStateException(
                "사진 수정 전용 모델이 아직 없어요. 이미지 AI 화면에서 약 1.75GB 모델을 한 번 받아주세요.");
        // 원본 사진에 검은 띠가 박혀 있으면 잘라낸다. 합성이 원본 픽셀을
        // 보존하므로 띠를 안 자르면 결과에도 검은 띠가 그대로 남는다.
        int[] crop = blackBorderCrop(source);
        Bitmap src = cropBitmap(source, crop);
        Bitmap alignedMask = null;
        if (mask != null) {
            if (mask.getWidth() == src.getWidth() && mask.getHeight() == src.getHeight()) {
                alignedMask = mask;
            } else if (mask.getWidth() == source.getWidth()
                    && mask.getHeight() == source.getHeight()) {
                alignedMask = cropBitmap(mask, crop);
            } else {
                alignedMask = Bitmap.createScaledBitmap(
                        mask, src.getWidth(), src.getHeight(), true);
            }
        }
        Bitmap useMask;
        ImageSegmenter.Result seg = null;
        if (clothingPrompt(prompt) && alignedMask == null) {
            // v0.10.29(104): 옷 영역은 온디바이스 분할 모델이 스스로 찾는다.
            // 모델은 첫 사용 때 내려받고(SHA-256 검증), 얼굴·옷을 못 찾으면
            // 추정 좌표로 밀지 않고 이유 한 줄을 남기고 여기서 멈춘다.
            String segError = ImageSegmenter.ensureModel(context, null);
            if (segError != null) throw new IllegalStateException(segError);
            seg = segmentRaw(context, src);
            if (seg == null) {
                throw new IllegalStateException("자동 인식 모델을 쓰지 못했어요.");
            }
            if (!seg.ok()) {
                diag("자동인식", "실패 " + seg.failReason);
                throw new IllegalStateException(seg.failReason);
            }
            useMask = seg.clothesMask;
        } else {
            useMask = protectClothingMask(src,
                    alignedMask != null ? alignedMask : autoMask(src, prompt), prompt, keepFace);
            // v0.10.19: 직접 칠한 마스크가 얼굴을 덮어도 생성 마스크에서 얼굴 타원을
            // 잘라낸다. 최종 합성에서도 얼굴·머리카락은 원본 픽셀로 되돌린다.
            useMask = keepFace ? clipFaceFromMask(src, useMask, prompt)
                    : addFaceToMask(src, useMask);
        }
        if (seg != null) {
            diag("자동인식", seg.maskPct + "% " + seg.elapsedMs + "ms 분할"
                    + " 옷포함" + seg.clothesCoveredPct + "%");
        }
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "inpaint");
            startProgressPoller(stepProgress, token);
            int steps = modelSteps(context);
            if (stepProgress != null) stepProgress.on(0, steps);
            // 마스크 주변만 잘라 512 정사각으로 인페인팅한다. 사진 전체를 448에
            // 욱여넣으면 바꿀 옷 영역이 실제 생성 픽셀로는 수십 픽셀밖에 안 된다.
            // 메모리 안전 단계에서는 크롭을 건너뛰고 예전처럼 전체 프레임으로 간다.
            // 옷 변경은 안전 단계와 무관하게 크롭 인페인팅을 강제한다.
            // 전체 프레임으로 가면 옷 영역 픽셀이 너무 적어 넥라인이 안 바뀐다.
            int[] cropBox = inpaintCropBox(useMask, src);
            if (cropBox != null) {
                Bitmap cropped = inpaintCropped(context, src, useMask, cropBox,
                        prompt, negativePrompt, strength, token);
                if (cropped != null) {
                    diag("경로", "크롭 인페인팅");
                    diag("캔버스", INPAINT_CROP_SIZE + "px");
                    diag("강도", Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100) + "%");
                    diag("모델", modelDiag(context));
                    recordMaskDiag(src, useMask, cropBox, seg);
                    if (stepProgress != null) stepProgress.on(steps, steps);
                    // 마스크 밖은 compositeMasked가 원본 픽셀 100%로 되돌린다.
                    return trimBlackBorders(compositeMasked(src, cropped, useMask, prompt, keepFace, seg));
                }
                // 크롭이 실패했는데 전체 프레임으로 다시 돌리면 같은 시간을 또 써서
                // 10분 타임아웃에 걸렸다. 재시도 없이 이유를 바로 보여준다.
                diag("경로", "크롭 인페인팅");
                diag("캔버스", INPAINT_CROP_SIZE + "px");
                diag("강도", Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100) + "%");
                diag("모델", modelDiag(context));
                recordMaskDiag(src, useMask, cropBox, seg);
                throw new IllegalStateException("크롭 인페인팅에 실패했어요. "
                        + NativeSd.nativeLastError());
            }
            int size = generationSize(context, true);
            Letterbox box = letterbox(src, size);
            Letterbox maskBox = letterboxMask(useMask, size, box);
            byte[] rgb = bitmapToRgb(box.canvas);
            byte[] maskGray = bitmapToGray(maskBox.canvas);
            // 기본 강도 95%. 75%에서는 원본 검은 옷 형태로 복원돼 버렸다.
            // 상한도 1.0까지 열어 슬라이더 95~100%가 실제로 적용되게 한다.
            float useStrength = Math.max(0.50f, Math.min(1.0f, strength));
            byte[] out = null;
            String inpaintError = "";
            try {
                long handle = ensureNative(context);
                checkToken(token);
                markSamplingStart(token);
                out = NativeSd.nativeInpaint(handle, prompt,
                        negativePrompt == null ? "" : negativePrompt, rgb, maskGray,
                        size, size, useStrength, modelSteps(context), modelCfg(context),
                        System.currentTimeMillis() % 100000000L);
            } catch (IllegalStateException e) {
                if (generationToken.get() != token) throw e;
                inpaintError = e.getMessage() == null ? "" : e.getMessage();
            }
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                // 인페인팅 모델이 안 열리거나 실패하면 파란 블러 같은 결과를
                // 내지 않는다. 기존 고품질 모델이 있으면 마스크 없이
                // img2img + 얼굴·배경 원본 합성으로 돌아간다.
                Bitmap fallback = fallbackImg2Img(context, src, prompt,
                        negativePrompt, useStrength, stepProgress, token, keepFace);
                if (fallback != null) {
                    diag("경로", "폴백(img2img)");
                    diag("캔버스", "384px");
                    diag("강도", Math.round(useStrength * 100) + "%");
                    diag("모델", modelDiag(context));
                    recordMaskDiag(src, useMask, null, seg);
                    diag("오류", inpaintError);
                    return trimBlackBorders(fallback);
                }
                throw new IllegalStateException("사진을 수정하지 못했어요. "
                        + (inpaintError.isEmpty() ? NativeSd.nativeLastError() : inpaintError));
            }
            diag("경로", "전체 프레임 인페인팅");
            diag("캔버스", size + "px");
            diag("강도", Math.round(useStrength * 100) + "%");
            diag("모델", modelDiag(context));
            recordMaskDiag(src, useMask, null, seg);
            if (stepProgress != null) stepProgress.on(modelSteps(context), modelSteps(context));
            Bitmap generated = rgbToBitmap(out, size, size);
            Bitmap restored = unletterbox(generated, box, src);
            return trimBlackBorders(compositeMasked(src, restored, useMask, prompt, keepFace, seg));
        } finally {
            if (token != 0L) endGeneration(context, token);
            releaseEngine();
        }
    }

    /**
     * 최종 마스크(protectClothingMask 통과 후)의 non-zero 픽셀로 정사각 크롭 박스를 잡는다.
     * 상하좌우에 약 7.5%씩 여백을 두는 이유: 인페인팅 모델이 마스크 안쪽만 그리면서도
     * 주변 목선·어깨·옷깃을 컨텍스트로 읽어 경계를 잇는다. 여백이 부족하면
     * 네크라인에서 옷 색이 끊긴다. 마스크가 비어 있으면 null(전체 프레임 경로).
     */
    private static int[] inpaintCropBox(Bitmap mask, Bitmap content) {
        int[] bounds = maskBounds(mask);
        if (bounds == null || content == null) return null;
        int cw = content.getWidth(), ch = content.getHeight();
        if (cw < INPAINT_CROP_SIZE / 2 || ch < INPAINT_CROP_SIZE / 2) return null;
        int side = Math.round(Math.max(bounds[2], bounds[3]) * 1.15f); // v0.10.25 피클 ⑦ 크롭 배율 1.5→1.15
        side = Math.max(INPAINT_CROP_SIZE, side);
        side = Math.min(side, Math.min(cw, ch));
        int cx = bounds[0] + bounds[2] / 2;
        int cy = bounds[1] + bounds[3] / 2;
        int left = Math.max(0, Math.min(cx - side / 2, cw - side));
        int top = Math.max(0, Math.min(cy - side / 2, ch - side));
        return new int[]{left, top, side, side};
    }

    /**
     * 마스크 주변 크롭 영역만 512x512로 인페인팅하고 원본 위에 되붙인 사본을 돌려준다.
     * 실패하면 null을 돌려 전체 프레임 경로가 이어받게 한다.
     */
    private static Bitmap inpaintCropped(Context context, Bitmap src, Bitmap mask, int[] box,
                                         String prompt, String negativePrompt, float strength,
                                         long token) {
        try {
            Bitmap initRegion = Bitmap.createBitmap(src, box[0], box[1], box[2], box[3]);
            Bitmap maskRegion = Bitmap.createBitmap(mask, box[0], box[1], box[2], box[3]);
            Bitmap initCrop = Bitmap.createScaledBitmap(
                    initRegion, INPAINT_CROP_SIZE, INPAINT_CROP_SIZE, true);
            Bitmap maskCrop = Bitmap.createScaledBitmap(
                    maskRegion, INPAINT_CROP_SIZE, INPAINT_CROP_SIZE, true);
            // 줄일 때 부드러운 필터가 얇은 획을 지울 수 있다. 필터 없이 만든 것과
            // 면적을 비교해 90% 미만으로 줄었으면 필터 없이 다시 만들어 살린다.
            Bitmap maskRaw = Bitmap.createScaledBitmap(
                    maskRegion, INPAINT_CROP_SIZE, INPAINT_CROP_SIZE, false);
            if (maskPixels(maskCrop) * 100L < maskPixels(maskRaw) * 90L) {
                maskCrop = maskRaw;
            }
            byte[] rgb = bitmapToRgb(initCrop);
            byte[] maskGray = bitmapToGray(maskCrop);
            // 크롭 경로는 마스크 영역을 채우는 일만 하므로 강도 상한을 1.0까지 연다.
            float useStrength = Math.max(0.50f, Math.min(1.0f, strength));
            long handle = ensureNative(context);
            checkToken(token);
            markSamplingStart(token);
            byte[] out = NativeSd.nativeInpaint(handle, prompt,
                    negativePrompt == null ? "" : negativePrompt, rgb, maskGray,
                    INPAINT_CROP_SIZE, INPAINT_CROP_SIZE, useStrength,
                    modelSteps(context), 7.0f, System.currentTimeMillis() % 100000000L);
            checkToken(token);
            if (out == null || out.length != INPAINT_CROP_SIZE * INPAINT_CROP_SIZE * 3) {
                return null;
            }
            Bitmap generated = rgbToBitmap(out, INPAINT_CROP_SIZE, INPAINT_CROP_SIZE);
            Bitmap restored = Bitmap.createScaledBitmap(generated, box[2], box[3], true);
            Bitmap full = src.copy(Bitmap.Config.ARGB_8888, true);
            if (full == null) return null;
            new android.graphics.Canvas(full).drawBitmap(restored, box[0], box[1], null);
            return full;
        } catch (IllegalStateException e) {
            if (generationToken.get() != token) throw e;
            return null;
        } catch (Throwable e) {
            if (generationToken.get() != token) {
                throw new IllegalStateException(cancelMessage());
            }
            return null;
        }
    }

    /** 마스크에서 값이 32보다 큰 픽셀의 바운딩 박스 {x, y, width, height}. 없으면 null. */
    private static int[] maskBounds(Bitmap mask) {
        if (mask == null) return null;
        int w = mask.getWidth(), h = mask.getHeight();
        if (w < 1 || h < 1) return null;
        // 큰 사진에서 풀사이즈 int 배열을 만들지 않게 마스크를 512 이하로 줄여 본다.
        float scale = Math.min(1f, 512f / Math.max(w, h));
        int sw = Math.max(1, Math.round(w * scale));
        int sh = Math.max(1, Math.round(h * scale));
        Bitmap small = (sw == w && sh == h)
                ? mask : Bitmap.createScaledBitmap(mask, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        int minX = sw, minY = sh, maxX = -1, maxY = -1;
        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            for (int x = 0; x < sw; x++) {
                if (((px[row + x] >> 16) & 0xFF) > 32) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return null;
        int x0 = Math.max(0, Math.min(w - 1,
                (int) Math.floor(minX * (double) w / sw)));
        int y0 = Math.max(0, Math.min(h - 1,
                (int) Math.floor(minY * (double) h / sh)));
        int x1 = Math.max(0, Math.min(w - 1,
                (int) Math.ceil((maxX + 1) * (double) w / sw) - 1));
        int y1 = Math.max(0, Math.min(h - 1,
                (int) Math.ceil((maxY + 1) * (double) h / sh) - 1));
        if (x1 < x0 || y1 < y0) return null;
        return new int[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1};
    }

    /** 마스크에서 값이 32보다 큰 픽셀 수. 축소 후 얇은 획 손실을 재는 데 쓴다. */
    private static long maskPixels(Bitmap mask) {
        if (mask == null) return 0L;
        int w = mask.getWidth(), h = mask.getHeight();
        int[] px = new int[w * h];
        mask.getPixels(px, 0, w, 0, 0, w, h);
        long count = 0L;
        for (int p : px) {
            if (((p >> 16) & 0xFF) > 32) count++;
        }
        return count;
    }

    /**
     * 인페인팅 전용 모델이 실패했을 때의 폴백.
     * 이미 받아둔 고품질(LCM) 모델이 있으면 마스크 없이 img2img로 돌리고
     * 얼굴·배경은 원본 합성으로 보존한다. 모델이 없으면 null.
     */
    private static Bitmap fallbackImg2Img(Context context, Bitmap src, String prompt,
                                          String negativePrompt, float strength,
                                          StepProgress stepProgress, long token,
                                          boolean keepFace) {
        try {
            File quality = modelFileFor(context, MODEL_QUALITY);
            if (!quality.exists() || quality.length() < QUALITY_MODEL_BYTES * 9 / 10) {
                return null;
            }
            closeNativeInternal();
            long handle = ensureNativeModel(context, MODEL_QUALITY);
            checkToken(token);
            int size = 384;
            Letterbox box = letterbox(src, size);
            byte[] rgb = bitmapToRgb(box.canvas);
            if (stepProgress != null) stepProgress.on(0, 4);
            markSamplingStart(token);
            byte[] out = NativeSd.nativeImg2Img(handle, prompt,
                    negativePrompt == null ? "" : negativePrompt, rgb,
                    size, size, Math.min(0.65f, strength), 4, 1.5f,
                    System.currentTimeMillis() % 100000000L);
            checkToken(token);
            if (out == null || out.length != size * size * 3) return null;
            if (stepProgress != null) stepProgress.on(4, 4);
            Bitmap restored = unletterbox(rgbToBitmap(out, size, size), box, src);
            return preserveOriginal(src, restored, prompt, keepFace);
        } catch (Throwable e) {
            if (generationToken.get() != token) {
                throw new IllegalStateException(cancelMessage());
            }
            return null;
        }
    }

    /** v0.10.29(104): 온디바이스 분할 모듈이 쓰는 콘텐츠 영역(검은 띠 제거) 조회. */
    public static int[] contentRect(Bitmap bitmap) {
        return blackBorderCrop(bitmap);
    }

    /** v0.10.29(104): 분할 모델 파일 위치를 찾을 앱 컨텍스트. */
    private static Context appCtx;

    static void attach(Context context) {
        if (context != null) appCtx = context.getApplicationContext();
    }

    /**
     * v0.10.29(104): 온디바이스 분할 결과(실패 사유 포함). 사진 한 장에 한 번만 돌도록
     * ImageSegmenter가 비트맵 단위로 캐시한다.
     */
    public static ImageSegmenter.Result segmentRaw(Context context, Bitmap source) {
        if (source == null) return null;
        Context ctx = context != null ? context : appCtx;
        if (ctx == null) return null;
        return ImageSegmenter.analyse(ctx, source);
    }

    /** 분할에 성공했을 때만 결과를 준다(실패하면 null). */
    public static ImageSegmenter.Result segment(Context context, Bitmap source) {
        ImageSegmenter.Result r = segmentRaw(context, source);
        return r != null && r.ok() ? r : null;
    }

    /** 옷(상의) 변경 지시인지. 자동 마스크·보호 마스크가 같은 목록을 쓴다. */
    static boolean clothingPrompt(String prompt) {
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("outfit") || lower.contains("clothes") || lower.contains("top")
                || lower.contains("dress") || lower.contains("shirt") || lower.contains("jacket")
                || lower.contains("coat") || lower.contains("bikini") || lower.contains("lingerie")
                || lower.contains("swimwear") || lower.contains("sexy") || lower.contains("camisole")
                || lower.contains("cleavage") || lower.contains("neckline")
                || lower.contains("lace") || lower.contains("옷") || lower.contains("상의")
                || lower.contains("의상") || lower.contains("섹시");
    }

    /** 사진 가장자리의 검은 띠(레터박스)를 잘라낼 영역 {x, y, width, height}. */
    private static int[] blackBorderCrop(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] full = {0, 0, w, h};
        if (w < 32 || h < 32) return full;
        int stepX = Math.max(1, w / 64), stepY = Math.max(1, h / 64);
        java.util.function.IntPredicate rowBlack =
                y -> isBandPixels(bitmap, 0, y, w, stepX, true);
        java.util.function.IntPredicate colBlack =
                x -> isBandPixels(bitmap, x, 0, h, stepY, false);
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top < h / 3 && rowBlack.test(top)) top++;
        while (bottom > h * 2 / 3 && rowBlack.test(bottom)) bottom--;
        while (left < w / 3 && colBlack.test(left)) left++;
        while (right > w * 2 / 3 && colBlack.test(right)) right--;
        int cw = right - left + 1, ch = bottom - top + 1;
        if (cw < w / 2 || ch < h / 2) return full;
        if (top == 0 && left == 0 && cw == w && ch == h) return full;
        return new int[]{left, top, cw, ch};
    }

    /**
     * 한 줄(가로 또는 세로)이 검은 띠인지 본다.
     * ① 모든 채널이 24 이하인 순수 검은 줄이거나,
     * ② 아주 어둡고(평균 휘도 32 미만) 휘도 편차가 거의 없는(표준편차 6 미만) 줄이다.
     * ②는 압축 잡음이 섞인 검은 띠를 잡으면서, 어두운 사진 하단처럼 부드러운 결이
     * 있는 부분은 편차가 커서 띠로 보지 않는다(어두운 사진 하단 오탐 방지).
     */
    private static boolean isBandPixels(Bitmap bitmap, int startX, int startY,
                                        int length, int step, boolean horizontal) {
        boolean pureBlack = true;
        long sum = 0L, sumSq = 0L;
        int n = 0;
        for (int i = 0; i < length; i += step) {
            int px = horizontal ? bitmap.getPixel(i, startY) : bitmap.getPixel(startX, i);
            int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
            if (r > 24 || g > 24 || b > 24) pureBlack = false;
            int lum = (r * 77 + g * 151 + b * 28) >> 8;
            sum += lum;
            sumSq += (long) lum * lum;
            n++;
        }
        if (pureBlack) return true;
        if (n == 0) return false;
        double mean = (double) sum / n;
        double variance = (double) sumSq / n - mean * mean;
        return mean < 32.0 && variance < 36.0;
    }

    private static Bitmap cropBitmap(Bitmap bitmap, int[] crop) {
        if (bitmap == null || crop == null) return bitmap;
        if (crop[0] == 0 && crop[1] == 0
                && crop[2] >= bitmap.getWidth() && crop[3] >= bitmap.getHeight()) {
            return bitmap;
        }
        int x = Math.min(crop[0], bitmap.getWidth() - 1);
        int y = Math.min(crop[1], bitmap.getHeight() - 1);
        int w = Math.min(crop[2], bitmap.getWidth() - x);
        int h = Math.min(crop[3], bitmap.getHeight() - y);
        if (w < 8 || h < 8) return bitmap;
        return Bitmap.createBitmap(bitmap, x, y, w, h);
    }

    /** 결과 비트맵 자체에 검은 띠가 있으면 잘라낸다. */
    public static Bitmap trimBlackBorders(Bitmap bitmap) {
        return bitmap == null ? null : cropBitmap(bitmap, blackBorderCrop(bitmap));
    }

    /**
     * 지시에 맞는 자동 마스크를 만든다.
     * 옷 변경이면 몸통/상의 영역, 배경 변경이면 인물 밖, 표정이면 얼굴만.
     * 얼굴 영역은 옷 마스크에서 지워 얼굴이 바뀌지 않게 한다.
     */
    public static Bitmap autoMask(Bitmap source, String prompt) {
        int w = source.getWidth(), h = source.getHeight();
        Bitmap mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(mask);
        canvas.drawColor(android.graphics.Color.BLACK);
        android.graphics.Paint white = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        white.setColor(android.graphics.Color.WHITE);
        android.graphics.Paint black = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        black.setColor(android.graphics.Color.BLACK);
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        float[] face = detectFace(source);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, w, h);
        float jaw = jawY(fcy, fy);
        boolean background = lower.contains("background changed") || lower.contains("beach")
                || lower.contains("cafe interior") || lower.contains("winter season")
                || lower.contains("배경");
        boolean faceEdit = lower.contains("smiling") || lower.contains("expression")
                || lower.contains("표정");
        boolean clothing = lower.contains("outfit") || lower.contains("clothes")
                || lower.contains("top") || lower.contains("dress") || lower.contains("shirt")
                || lower.contains("jacket") || lower.contains("coat") || lower.contains("bikini")
                || lower.contains("lingerie") || lower.contains("swimwear")
                || lower.contains("sexy") || lower.contains("camisole")
                || lower.contains("cleavage") || lower.contains("neckline") || lower.contains("off-shoulder")
                || lower.contains("옷") || lower.contains("상의") || lower.contains("의상")
                || lower.contains("섹시");
        if (background) {
            canvas.drawColor(android.graphics.Color.WHITE);
            // 인물 영역(중앙 타원)과 얼굴은 원본 유지로 지운다.
            canvas.drawOval(new android.graphics.RectF(
                    w * (fcx - 0.34f), h * 0.02f, w * (fcx + 0.34f), h * 1.02f), black);
        } else if (faceEdit) {
            canvas.drawOval(new android.graphics.RectF(
                    w * (fcx - fr), h * (fcy - fy * 1.25f),
                    w * (fcx + fr), h * (fcy + fy * 1.25f)), white);
        } else if (clothing) {
            // 상의만: 목선 아래부터 허리 위까지. 어깨선(양옆 둥근 타원)까지 넓게 잡아
            // 목선·쇄골·어깨 라인이 함께 바뀌고, 양옆은 바깥 끝만 살짝 남겨
            // 어깨로 흘러내린 머리카락을 지킨다.
            // v0.10.26: 얼굴 그대로가 기본이라 마스크 상단은 턱선 아래
            // (fcy+fy*1.05)에서 시작한다. 세로 오프셋은 fy=fr*w/h 기준이다.
            float top = Math.max(0f, Math.min(0.80f, jaw));
            float bottom = Math.min(0.80f, top + Math.max(0.30f, fy * 2.10f));
            bottom = Math.min(0.80f, Math.max(bottom, top + 0.28f));
            float halfW = Math.max(0.22f, Math.min(0.28f, fr * 1.45f));
            float left = Math.max(0.16f, fcx - halfW);
            float right = Math.min(0.84f, fcx + halfW);
            // 어깨: 몸통보다 살짝 넓은 타원으로 어깨선이 자연스럽게 들어간다.
            canvas.drawOval(new android.graphics.RectF(
                    w * Math.max(0f, fcx - halfW), h * Math.max(top, top - fy * 0.06f),
                    w * Math.min(1f, fcx + halfW), h * bottom), white);
            canvas.drawRoundRect(new android.graphics.RectF(
                    w * left, h * top, w * right, h * bottom),
                    w * 0.08f, w * 0.08f, white);
            // 양옆 바깥 끝만 조금 되돌려 머리카락·팔 라인을 지킨다.
            float edge = Math.min(0.07f, halfW * 0.28f);
            canvas.drawRect(new android.graphics.RectF(
                    w * left, h * top, w * Math.min(1f, left + edge), h * bottom), black);
            canvas.drawRect(new android.graphics.RectF(
                    w * Math.max(0f, right - edge), h * top, w * right, h * bottom), black);
            // 깊은 V넥라인이 들어갈 중앙 쐐기: 가슴 중앙까지 마스크를 열어
            // 모델이 피부·가슴골 라인을 새로 그릴 공간을 만든다.
            android.graphics.Path wedge = new android.graphics.Path();
            wedge.moveTo(w * (fcx - 0.23f), h * top);
            wedge.lineTo(w * (fcx + 0.23f), h * top);
            wedge.lineTo(w * fcx, h * bottom);
            wedge.close();
            canvas.drawPath(wedge, white);
            // 허리 아래(손·팔 아래쪽)는 무조건 원본 유지.
            canvas.drawRect(new android.graphics.RectF(0f, h * bottom, w, h), black);
        } else {
            canvas.drawOval(new android.graphics.RectF(
                    w * 0.24f, h * 0.36f, w * 0.76f, h * 0.82f), white);
        }
        if (!faceEdit) {
            // 얼굴은 어떤 경우에도 원본 픽셀을 유지한다.
            // 얼굴만 지운다. 아래쪽까지 지우면 목선·가슴 위쪽 마스크가 사라져
            // 넥라인을 새로 그릴 수 없다.
            // 얼굴 타원만 지운다. 예전 타원은 아래로 너무 길어 목선·가슴골이
            // 그려질 자리까지 지웠고, 페더링이 얼굴로 번져 다른 사람이 됐다.
            drawFaceClip(canvas, w, h, fcx, fcy, fr, black);
            // v0.10.26: 턱선 위 전폭 가드. 얼굴·머리카락·배경 상단은
            // 생성 마스크에 절대 들어가지 않는다(표정 변경만 예외).
            canvas.drawRect(new android.graphics.RectF(
                    0f, 0f, w, h * Math.max(0f, Math.min(1f, jaw))), black);
        }
        return mask;
    }

    /**
     * 옷 변경 마스크에서 손·팔 아래쪽을 강제로 제외한다.
     * 자동 마스크든 직접 칠한 마스크든 허리 아래(하단 32%)와 양쪽 팔
     * 바깥쪽은 원본 유지로 되돌려 손이 왜곡되지 않게 한다.
     */
    private static Bitmap protectClothingMask(Bitmap source, Bitmap mask, String prompt, boolean keepFace) {
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        boolean clothing = lower.contains("outfit") || lower.contains("clothes")
                || lower.contains("top") || lower.contains("dress") || lower.contains("shirt")
                || lower.contains("jacket") || lower.contains("coat") || lower.contains("sexy")
                || lower.contains("bikini") || lower.contains("lingerie") || lower.contains("swimwear")
                || lower.contains("camisole") || lower.contains("cleavage")
                || lower.contains("neckline") || lower.contains("lace")
                || lower.contains("옷") || lower.contains("상의") || lower.contains("의상")
                || lower.contains("섹시");
        if (!clothing || mask == null) return mask;
        Bitmap copy = mask.copy(Bitmap.Config.ARGB_8888, true);
        int w = copy.getWidth(), h = copy.getHeight();
        android.graphics.Canvas canvas = new android.graphics.Canvas(copy);
        android.graphics.Paint black = new android.graphics.Paint();
        black.setColor(android.graphics.Color.BLACK);
        // v0.10.20: 마스크가 팔·컵·머리카락까지 크게 잡혔다. 상의 몸통만 남긴다.
        float[] face = source == null ? null : detectFace(source);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, w, h);
        float jaw = jawY(fcy, fy);
        float torsoHalf = Math.max(0.22f, Math.min(0.28f, fr * 1.45f));
        // v0.10.26: 얼굴 그대로면 마스크 상단은 턱선 아래(fcy+fy*1.05)부터다.
        // 얼굴도 바꾸는 경우에만 예전처럼 목선 위쪽까지 연다.
        float torsoTop = keepFace ? Math.max(0f, Math.min(0.80f, jaw))
                : Math.min(0.40f, fcy + fy * 0.30f);
        float torsoBottom = Math.min(0.80f, torsoTop + Math.max(0.30f, fy * 2.10f));
        // 몸통 밖(양팔·손·컵이 있는 영역)은 전부 원본 유지.
        canvas.drawRect(new android.graphics.RectF(0f, 0f, w * (fcx - torsoHalf), h), black);
        canvas.drawRect(new android.graphics.RectF(w * (fcx + torsoHalf), 0f, w, h), black);
        // 허리 아래(손·컵·팔 아래쪽)와 목선 위(머리카락·얼굴)도 원본 유지.
        canvas.drawRect(new android.graphics.RectF(0f, h * torsoBottom, w, h), black);
        canvas.drawRect(new android.graphics.RectF(0f, 0f, w, h * Math.max(0f, keepFace ? jaw : torsoTop - fy * 0.12f)), black);
        // 몸매 라인은 몸통 안에서 바뀌되, 아래쪽 양옆 손·컵·팔은 보호한다.
        float handTop = torsoBottom - 0.10f;
        canvas.drawRect(new android.graphics.RectF(0f, h * handTop, w * (fcx - 0.16f), h), black);
        canvas.drawRect(new android.graphics.RectF(w * (fcx + 0.16f), h * handTop, w, h), black);
        boolean deepNeck = lower.contains("cleavage") || lower.contains("neckline")
                || lower.contains("plunging") || lower.contains("lace")
                || lower.contains("sexy");
        // 몸통 안으로 흘러내린 머리카락(어두운 원본 픽셀)은 마스크에서 지운다.
        // 단, 검은 상의까지 어두운 픽셀이라 지워 버리면 옷이 거의 안 바뀐다.
        // 깊은 넥라인 지시면 가운데 V 쐐기(|dx|<0.23) 전체를 건드리지 않는다.
        if (source != null && source.getWidth() == w && source.getHeight() == h) {
            int[] srcPx = new int[w * h];
            int[] maskPx = new int[w * h];
            source.getPixels(srcPx, 0, w, 0, 0, w, h);
            copy.getPixels(maskPx, 0, w, 0, 0, w, h);
            // v0.10.25 피클 ①: 상의 휘도 중앙값이 90 미만이면 검은 상의 자체가
            // 어두운 픽셀이라, 어두운 픽셀 제거 루프를 통째로 건너뛴다.
            // (머리카락 보호보다 옷 마스크가 사라지지 않는 게 우선이다.)
            if (torsoMedianLuminance(srcPx, w, h, fcx, torsoHalf, torsoTop, torsoBottom) >= 90) {
            for (int y = 0; y < h; y++) {
                float ny = (float) y / h;
                if (ny < torsoTop || ny > torsoBottom) continue;
                for (int x = 0; x < w; x++) {
                    float adx = Math.abs((float) x / w - fcx);
                    if (adx < (deepNeck ? 0.23f : 0.08f) || adx > torsoHalf) continue;
                    int i = y * w + x;
                    int p = srcPx[i];
                    int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                            + (p & 0xFF) * 28) >> 8;
                    if (lum < 70) maskPx[i] = 0xFF000000;
                }
            }
            copy.setPixels(maskPx, 0, w, 0, 0, w, h);
            }
        }
        if (deepNeck) {
            // 보호 로직이 지운 자리까지 포함해 깊은 V 쐐기를 마지막에 다시 연다.
            // 상단은 턱 아래(torsoTop)라 얼굴에 닿지 않고, 꼭짓점은 허리까지 내려간다.
            android.graphics.Canvas wedgeCanvas = new android.graphics.Canvas(copy);
            android.graphics.Paint white = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            white.setColor(android.graphics.Color.WHITE);
            android.graphics.Path wedge = new android.graphics.Path();
            wedge.moveTo(w * (fcx - 0.23f), h * torsoTop);
            wedge.lineTo(w * (fcx + 0.23f), h * torsoTop);
            wedge.lineTo(w * fcx, h * torsoBottom);
            wedge.close();
            wedgeCanvas.drawPath(wedge, white);
            // 쐐기가 손·컵 보호 영역(아래쪽 양옆)까지 번지지 않게 다시 지운다.
            android.graphics.Paint black2 = new android.graphics.Paint();
            black2.setColor(android.graphics.Color.BLACK);
            wedgeCanvas.drawRect(new android.graphics.RectF(
                    0f, h * handTop, w * (fcx - 0.16f), h), black2);
            wedgeCanvas.drawRect(new android.graphics.RectF(
                    w * (fcx + 0.16f), h * handTop, w, h), black2);
        }
        return copy;
    }


    /** 상의 영역(몸통 박스) 원본 휘도의 중앙값. 샘플링으로 가볍게 잰다. */
    private static int torsoMedianLuminance(int[] srcPx, int w, int h,
                                            float fcx, float torsoHalf,
                                            float torsoTop, float torsoBottom) {
        int[] hist = new int[256];
        long total = 0;
        int x0 = Math.max(0, Math.round(w * (fcx - torsoHalf)));
        int x1 = Math.min(w - 1, Math.round(w * (fcx + torsoHalf)));
        int y0 = Math.max(0, Math.round(h * torsoTop));
        int y1 = Math.min(h - 1, Math.round(h * torsoBottom));
        int stepX = Math.max(1, (x1 - x0 + 1) / 128);
        int stepY = Math.max(1, (y1 - y0 + 1) / 128);
        for (int y = y0; y <= y1; y += stepY) {
            for (int x = x0; x <= x1; x += stepX) {
                int p = srcPx[y * w + x];
                int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                        + (p & 0xFF) * 28) >> 8;
                hist[Math.max(0, Math.min(255, lum))]++;
                total++;
            }
        }
        if (total == 0) return 255;
        long need = (total + 1) / 2;
        long acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= need) return i;
        }
        return 255;
    }

    /** 얼굴·머리 윗부분 타원을 그린다. 아래쪽은 턱선까지만 덮어 목선·가슴골 자리를 남긴다. */
    private static void drawFaceClip(android.graphics.Canvas canvas, int w, int h,
                                     float fcx, float fcy, float fr,
                                     android.graphics.Paint paint) {
        float fy = faceFy(fr, w, h);
        // 얼굴 본체 (세로 반경은 fy 기준)
        canvas.drawOval(new android.graphics.RectF(
                w * (fcx - fr * 0.92f), h * (fcy - fy * 0.90f),
                w * (fcx + fr * 0.92f), h * (fcy + fy * 0.74f)), paint);
        // 머리 윗부분(정수리·앞머리)
        canvas.drawOval(new android.graphics.RectF(
                w * (fcx - fr * 1.22f), h * (fcy - fy * 1.30f),
                w * (fcx + fr * 1.22f), h * (fcy + fy * 0.20f)), paint);
    }

    /** "얼굴도 바꾸기" 선택 시 얼굴 타원을 생성 마스크에 넣는다. */
    private static Bitmap addFaceToMask(Bitmap source, Bitmap mask) {
        if (mask == null) return mask;
        float[] face = detectFace(source);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        Bitmap copy = mask.copy(Bitmap.Config.ARGB_8888, true);
        if (copy == null) return mask;
        android.graphics.Canvas canvas = new android.graphics.Canvas(copy);
        android.graphics.Paint white = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        white.setColor(android.graphics.Color.WHITE);
        drawFaceClip(canvas, copy.getWidth(), copy.getHeight(), fcx, fcy, fr, white);
        return copy;
    }

    /** 생성 마스크에서 얼굴 타원을 잘라낸다(표정 변경 제외). */
    private static Bitmap clipFaceFromMask(Bitmap source, Bitmap mask, String prompt) {
        if (mask == null) return mask;
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("smiling") || lower.contains("expression")
                || lower.contains("표정")) return mask;
        float[] face = detectFace(source);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        Bitmap copy = mask.copy(Bitmap.Config.ARGB_8888, true);
        if (copy == null) return mask;
        android.graphics.Canvas canvas = new android.graphics.Canvas(copy);
        android.graphics.Paint black = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        black.setColor(android.graphics.Color.BLACK);
        drawFaceClip(canvas, copy.getWidth(), copy.getHeight(), fcx, fcy, fr, black);
        // v0.10.26: 턱선 위 전폭 가드를 되살렸다. v0.10.25에서 전폭 rect를
        // 빼고 세로 오프셋까지 가로 기준으로 잘못 잡아, 얼굴 그대로인데도
        // 얼굴이 생성 영역에 들어가 다른 사람이 됐다. 턱선(fcy+fy*1.05)
        // 아래 목선·쇄골·가슴 마스크는 그대로 열어 둔다.
        float fy = faceFy(fr, copy.getWidth(), copy.getHeight());
        float jaw = jawY(fcy, fy);
        android.graphics.Paint guard = new android.graphics.Paint();
        guard.setColor(android.graphics.Color.BLACK);
        canvas.drawRect(new android.graphics.RectF(
                0f, 0f, copy.getWidth(),
                copy.getHeight() * Math.max(0f, Math.min(1f, jaw))), guard);
        return copy;
    }

    /** 최종 합성에서 얼굴·머리카락을 원본 픽셀 100%로 되돌린다. */
    /** 분할 보호 마스크(얼굴 피부·머리카락)와 턱선 위를 원본 100%로 되돌린다. */
    private static void restoreProtected(Bitmap original, int[] origPx, int[] resPx,
                                         int w, int h, ImageSegmenter.Result seg) {
        Bitmap protect = seg.protectMask;
        int ow = protect.getWidth(), oh = protect.getHeight();
        Bitmap sized = (ow == w && oh == h) ? protect : Bitmap.createScaledBitmap(protect, w, h, true);
        int[] pp = new int[w * h];
        sized.getPixels(pp, 0, w, 0, 0, w, h);
        if (sized != protect) sized.recycle();
        int jawRow = Math.round(seg.jawY * (float) h / Math.max(1, original.getHeight()));
        for (int y = 0; y < h; y++) {
            boolean aboveJaw = y < jawRow;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int p = pp[i];
                int v = Math.max((p >> 16) & 0xFF, Math.max((p >> 8) & 0xFF, p & 0xFF));
                if (aboveJaw || v > 32) resPx[i] = origPx[i];
            }
        }
    }

    private static void restoreFaceAndHair(Bitmap original, int[] origPx, int[] resPx,
                                           int w, int h) {
        float[] face = detectFace(original);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, w, h);
        float jaw = jawY(fcy, fy);
        for (int y = 0; y < h; y++) {
            float ny = (float) y / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                // v0.10.26: 얼굴 그대로면 턱선 위 픽셀은 무조건 원본이다.
                // 생성 결과가 얼굴·머리카락·배경 상단을 바꿔도 합성에서 버린다.
                if (ny < jaw) {
                    resPx[i] = origPx[i];
                    continue;
                }
                float nx = (float) x / w;
                float dx = nx - fcx;
                boolean inFace = ellipse(dx, ny - (fcy - fy * 0.08f),
                        fr * 0.92f, fy * 0.82f);
                boolean inCrown = ellipse(dx, ny - (fcy - fy * 0.55f),
                        fr * 1.22f, fy * 0.75f);
                if (inFace || inCrown) {
                    resPx[i] = origPx[i];
                    continue;
                }
                // 머리카락 복원 밴드는 끄지 않는다. 다만 세로 범위를 머리
                // 높이(fy 기준)로만 제한해 가슴·옷 영역까지 원본으로
                // 되돌리지 않는다. 양옆 어두운 원본 픽셀만 되돌린다.
                float adx = Math.abs(dx);
                if (adx > fr * 0.70f && adx < fr * 1.30f
                        && ny > fcy - fy * 0.40f && ny < fcy + fy * 1.60f) {
                    int p = origPx[i];
                    int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                    int lum = (r * 77 + g * 151 + b * 28) >> 8;
                    if (lum < 80) resPx[i] = origPx[i];
                }
            }
        }
    }

    private static boolean ellipse(float dx, float dy, float rx, float ry) {
        if (rx <= 0f || ry <= 0f) return false;
        float a = dx / rx, b = dy / ry;
        return a * a + b * b <= 1f;
    }

    /** 마스크를 이미지와 같은 letterbox 좌표로 넣는다. 패딩은 검정(원본 유지). */
    private static Letterbox letterboxMask(Bitmap mask, int size, Letterbox box) {
        Letterbox out = new Letterbox();
        out.x = box.x; out.y = box.y; out.width = box.width; out.height = box.height;
        Bitmap scaled = Bitmap.createScaledBitmap(mask, box.width, box.height, true);
        out.canvas = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(out.canvas);
        canvas.drawColor(android.graphics.Color.BLACK);
        canvas.drawBitmap(scaled, box.x, box.y, null);
        return out;
    }

    private static byte[] bitmapToGray(Bitmap bitmap) {
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        byte[] gray = new byte[width * height];
        for (int i = 0; i < pixels.length; i++) {
            int v = Math.max((pixels[i] >> 16) & 0xFF,
                    Math.max((pixels[i] >> 8) & 0xFF, pixels[i] & 0xFF));
            gray[i] = (byte) v;
        }
        return gray;
    }

    /** 마스크 알파(최대 채널)에 분리형 박스 블러를 건다. 경계만 부드럽게 잇는다. */
    private static int[] boxBlurAlpha(int[] px, int w, int h, int radius) {
        int[] alpha = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            alpha[i] = Math.max((px[i] >> 16) & 0xFF,
                    Math.max((px[i] >> 8) & 0xFF, px[i] & 0xFF));
        }
        int[] tmp = new int[w * h];
        // 가로 패스 (슬라이딩 윈도우)
        for (int y = 0; y < h; y++) {
            int row = y * w;
            long sum = 0;
            for (int x = -radius; x <= radius; x++) {
                sum += alpha[row + Math.max(0, Math.min(w - 1, x))];
            }
            for (int x = 0; x < w; x++) {
                tmp[row + x] = (int) (sum / (radius * 2 + 1));
                int outX = Math.max(0, Math.min(w - 1, x - radius));
                int inX = Math.max(0, Math.min(w - 1, x + radius + 1));
                sum += alpha[row + inX] - alpha[row + outX];
            }
        }
        int[] out = new int[w * h];
        // 세로 패스
        for (int x = 0; x < w; x++) {
            long sum = 0;
            for (int y = -radius; y <= radius; y++) {
                sum += tmp[Math.max(0, Math.min(h - 1, y)) * w + x];
            }
            for (int y = 0; y < h; y++) {
                int v = (int) (sum / (radius * 2 + 1));
                out[y * w + x] = 0xFF000000 | (v << 16) | (v << 8) | v;
                int outY = Math.max(0, Math.min(h - 1, y - radius));
                int inY = Math.max(0, Math.min(h - 1, y + radius + 1));
                sum += tmp[inY * w + x] - tmp[outY * w + x];
            }
        }
        return out;
    }

    /**
     * 마스크 영역만 생성 결과를 쓰고 나머지는 원본 픽셀 그대로 합성한다.
     * 경계는 마스크를 흐리게 해 자연스럽게 잇는다.
     */
    private static Bitmap compositeMasked(Bitmap source, Bitmap generated, Bitmap mask, String prompt, boolean keepFace) {
        return compositeMasked(source, generated, mask, prompt, keepFace, null);
    }

    private static Bitmap compositeMasked(Bitmap source, Bitmap generated, Bitmap mask, String prompt,
                                          boolean keepFace, ImageSegmenter.Result seg) {
        int w = source.getWidth(), h = source.getHeight();
        int longest = Math.max(w, h);
        if (longest > 2048) {
            float ratio = 2048f / longest;
            w = Math.round(w * ratio);
            h = Math.round(h * ratio);
        }
        Bitmap original = (source.getWidth() == w && source.getHeight() == h)
                ? source : Bitmap.createScaledBitmap(source, w, h, true);
        Bitmap result = Bitmap.createScaledBitmap(generated, w, h, true);
        // v0.10.25 피클 ④: 합성 페더를 반경 8~12px 블러로 바꿨다.
        // 예전 w/72 축소·확대는 알파를 너무 옅게 만들어 생성 결과가
        // 원본에 묻혔다(옷이 거의 안 바뀐 원인 중 하나).
        Bitmap maskSized = (mask.getWidth() == w && mask.getHeight() == h)
                ? mask : Bitmap.createScaledBitmap(mask, w, h, true);
        int[] origPx = new int[w * h];
        int[] resPx = new int[w * h];
        int[] maskPx = new int[w * h];
        original.getPixels(origPx, 0, w, 0, 0, w, h);
        result.getPixels(resPx, 0, w, 0, 0, w, h);
        maskSized.getPixels(maskPx, 0, w, 0, 0, w, h);
        int featherRadius = Math.max(8, Math.min(12, Math.min(w, h) / 90));
        maskPx = boxBlurAlpha(maskPx, w, h, featherRadius);
        for (int i = 0; i < origPx.length; i++) {
            int v = Math.max((maskPx[i] >> 16) & 0xFF,
                    Math.max((maskPx[i] >> 8) & 0xFF, maskPx[i] & 0xFF));
            if (v == 0) {
                resPx[i] = origPx[i]; // 마스크 밖은 원본 픽셀 100%
            } else if (v < 255) {
                resPx[i] = blend(origPx[i], resPx[i], v / 255f);
            }
        }
        // v0.10.19: 크롭 영역에 얼굴이 들어가 생성 결과가 얼굴을 바꿔도,
        // 얼굴 타원·머리 윗부분·양옆 머리카락은 원본 픽셀 100%로 되돌린다.
        // 표정 변경 지시일 때만 얼굴을 건드릴 수 있게 예외로 둔다.
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        boolean faceEdit = lower.contains("smiling") || lower.contains("expression")
                || lower.contains("표정");
        if (keepFace && !faceEdit) {
            if (seg != null && seg.ok() && seg.protectMask != null) {
                // v0.10.29(104): 얼굴 피부·머리카락 클래스 픽셀은 원본 100%로 되돌린다.
                // 추정 타원이 아니라 분할 마스크라서 포함률이 정확히 0%다.
                restoreProtected(original, origPx, resPx, w, h, seg);
            } else {
                restoreFaceAndHair(original, origPx, resPx, w, h);
            }
        }
        return Bitmap.createBitmap(resPx, w, h, Bitmap.Config.ARGB_8888);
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

    private static final class Letterbox {
        Bitmap canvas;
        int x, y, width, height;
    }

    /**
     * 원본 비율을 유지한 채 정사각 캔버스에 넣는다.
     * 긴 쪽은 캔버스를 꽉 채우고, 짧은 쪽 패딩은 검은색이 아니라
     * 가장자리 픽셀을 그대로 복제(edge replicate)해 채운다.
     * 결과에서는 unletterbox로 패딩을 정확히 걷어낸다.
     */
    private static Letterbox letterbox(Bitmap source, int size) {
        Letterbox box = new Letterbox();
        int sw = source.getWidth(), sh = source.getHeight();
        if (sw >= sh) {
            box.width = size;
            box.height = Math.max(8, Math.min(size,
                    Math.round((float) size * sh / sw / 8f) * 8));
        } else {
            box.height = size;
            box.width = Math.max(8, Math.min(size,
                    Math.round((float) size * sw / sh / 8f) * 8));
        }
        box.x = (size - box.width) / 2;
        box.y = (size - box.height) / 2;
        Bitmap scaled = Bitmap.createScaledBitmap(source, box.width, box.height, true);
        int[] scaledPx = new int[box.width * box.height];
        scaled.getPixels(scaledPx, 0, box.width, 0, 0, box.width, box.height);
        int[] canvasPx = new int[size * size];
        for (int y = 0; y < size; y++) {
            int sy = Math.max(0, Math.min(box.height - 1, y - box.y));
            for (int x = 0; x < size; x++) {
                int sx = Math.max(0, Math.min(box.width - 1, x - box.x));
                canvasPx[y * size + x] = scaledPx[sy * box.width + sx];
            }
        }
        box.canvas = Bitmap.createBitmap(canvasPx, size, size, Bitmap.Config.ARGB_8888);
        return box;
    }

    /** 패딩을 걷어내고 원본 비율(최대 1024px)로 복원한다. */
    private static Bitmap unletterbox(Bitmap generated, Letterbox box, Bitmap source) {
        Bitmap crop = Bitmap.createBitmap(generated, box.x, box.y, box.width, box.height);
        int longest = Math.max(source.getWidth(), source.getHeight());
        float scale = Math.min(1f, 1024f / longest);
        int outW = Math.max(1, Math.round(source.getWidth() * scale));
        int outH = Math.max(1, Math.round(source.getHeight() * scale));
        if (crop.getWidth() == outW && crop.getHeight() == outH) return crop;
        return Bitmap.createScaledBitmap(crop, outW, outH, true);
    }

    /**
     * 결과와 원본을 합성해 얼굴·배경을 보존한다.
     * 얼굴 영역은 원본을 강하게, 가장자리 배경은 중간으로, 가운데는 결과를 쓴다.
     * 배경 변경 지시면 배경 보존을 약하게 한다.
     */
    private static Bitmap preserveOriginal(Bitmap source, Bitmap result, String prompt,
                                           boolean keepFace) {
        int w = result.getWidth(), h = result.getHeight();
        Bitmap original = Bitmap.createScaledBitmap(source, w, h, true);
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        boolean backgroundChange = lower.contains("background changed")
                || lower.contains("beach") || lower.contains("cafe interior")
                || lower.contains("winter season");
        float[] face = detectFace(original); // cx, cy, radius (0~1), 없으면 null
        int[] origPx = new int[w * h];
        int[] resPx = new int[w * h];
        original.getPixels(origPx, 0, w, 0, 0, w, h);
        result.getPixels(resPx, 0, w, 0, 0, w, h);
        for (int y = 0; y < h; y++) {
            float ny = (float) y / h;
            for (int x = 0; x < w; x++) {
                float nx = (float) x / w;
                // 가장자리로 갈수록 원본 비중을 높인다(배경 보존).
                float edge = Math.min(Math.min(nx, 1f - nx), Math.min(ny, 1f - ny));
                float alpha = backgroundChange ? 0.92f
                        : 0.45f + 0.55f * Math.min(1f, edge / 0.18f);
                // 얼굴 영역은 원본을 강하게 유지한다.
                float fcx = face != null ? face[0] : 0.5f;
                float fcy = face != null ? face[1] : 0.24f;
                float fr = face != null ? face[2] : 0.20f;
                float fy = faceFy(fr, w, h);
                // 얼굴 그대로면 턱선 위는 무조건 원본이다.
                if (keepFace && ny < jawY(fcy, fy)) alpha = 0f;
                float dx = (nx - fcx) / Math.max(0.05f, fr);
                float dy = (ny - fcy) / Math.max(0.05f, fy * 1.25f);
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist < 1.4f) {
                    float faceAlpha = dist <= 0.85f ? 0f
                            : Math.min(1f, (dist - 0.85f) / 0.55f);
                    alpha = Math.min(alpha, faceAlpha);
                }
                int i = y * w + x;
                resPx[i] = blend(origPx[i], resPx[i], alpha);
            }
        }
        return Bitmap.createBitmap(resPx, w, h, Bitmap.Config.ARGB_8888);
    }

    private static int blend(int original, int result, float alpha) {
        float a = Math.max(0f, Math.min(1f, alpha));
        int r = Math.round(((original >> 16) & 0xFF) * (1f - a) + ((result >> 16) & 0xFF) * a);
        int g = Math.round(((original >> 8) & 0xFF) * (1f - a) + ((result >> 8) & 0xFF) * a);
        int b = Math.round((original & 0xFF) * (1f - a) + (result & 0xFF) * a);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 얼굴 검출. 실패하면 null(상단 중앙 보호 영역으로 대체). */
    private static float[] detectFace(Bitmap bitmap) {
        try {
            int w = Math.min(320, bitmap.getWidth() / 2 * 2);
            if (w < 32) return null;
            int h = Math.max(32, bitmap.getHeight() * w / bitmap.getWidth());
            Bitmap small = Bitmap.createScaledBitmap(bitmap, w, h, true)
                    .copy(Bitmap.Config.RGB_565, false);
            android.media.FaceDetector detector = new android.media.FaceDetector(w, h, 1);
            android.media.FaceDetector.Face[] faces = new android.media.FaceDetector.Face[1];
            if (detector.findFaces(small, faces) < 1 || faces[0] == null) return null;
            android.graphics.PointF mid = new android.graphics.PointF();
            faces[0].getMidPoint(mid);
            float eye = faces[0].eyesDistance();
            return new float[]{mid.x / w, mid.y / h,
                    Math.max(0.10f, Math.min(0.35f, eye * 1.6f / w))};
        } catch (Throwable e) {
            return null;
        }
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
