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
 * 167: 목적별 모델 둘을 따로 둔다.
 * - 사진 수정(inpaint=true): SD1.5 인페인팅 전용 Q4_0 GGUF(약 1.75GB, 9채널 마스크 조건).
 * - 그림 생성(inpaint=false): 일반 txt2img 모델(4채널). 9채널 인페인팅 모델로
 *   그림을 그리던 문제를 끊기 위한 분리다.
 * 모델은 APK에 넣지 않고 이미지 AI 화면·설정에서 목적별로 한 번씩 내려받는다.
 * 저장공간은 두 모델 합산만큼 더 쓴다(승운님 허용).
 *
 * 사진 수정은 마스크 영역을 중심으로 512x512 정사각으로 잘라 생성하고,
 * 결과를 원본 위에 되붙인 뒤 마스크 밖 픽셀(얼굴·손·배경)은 원본을 그대로 쓴다.
 * cfg는 7.0 고정(LCM 1.5와 섞지 않는다), 요청 스텝은 14~16이고
 * 강도로 잘려 실제 샘플링은 12~14스텝이 된다.
 * 사진 없이 지시만으로 그리는 그림은 일반 모델 txt2img 경로를 쓴다.
 * 사진과 지시는 폰 밖으로 나가지 않는다.
 */
public final class ImageEngine {
    /** 빠른 모델: SDXS 1스텝 증류. 빠르지만 얼굴·손·구도 품질 한계가 크다. */
    public static final String MODEL_FAST = "fast";
    /** 고품질 모델: DreamShaper 7 LCM(SD1.5 실사 파인튠) Q4_0 GGUF, 약 1.75GB. */
    public static final String MODEL_QUALITY = "quality";
    /** 대형 모델: SDXL-Turbo Q4_0 GGUF 약 2.7GB. 폰에서 512px 약 45초 수준(타 기기 실측).
     *  라이선스는 Stability AI Community License(비상업 조건)라 개인용으로만 쓴다. */
    public static final String MODEL_XL = "xl";
    /** 인페인팅 전용 모델: SD1.5 Inpainting Q4_0 GGUF, 약 1.75GB.
     *  CreativeML OpenRAIL-M. gpustack 변환본은 llama-box 패치 sd.cpp용 실험본이라
     *  현재 엔진 호환은 실기기 확인이 필요하다. 일반 모델보다 마스크 경계가 낫도록
     *  9채널 인페인팅으로 학습된 모델이다. */
    public static final String MODEL_INPAINT = "inpaint";
    /** 167 일반 생성 모델: 사진 없이 그림을 그리는 txt2img 전용(4채널).
     *  인페인팅 모델과 파일·다운로드·네이티브 로드를 완전히 갈라 쓴다. */
    public static final String MODEL_GENERAL = "general";

    /**
     * 164 피클: 이미지 모델 메타를 한 곳 상수 표로 모은다.
     * 이름/파일명/바이트/SHA/출처/9채널 여부를 여기서만 바꾼다.
     * sha256은 현재 모델 파일의 실제 해시를 확인한 적이 없어 비워 둔다
     * (지어내지 않는다). SDXS URL의 커밋 해시는 리비전이지 파일
     * SHA256이 아니다. 해시를 실측해 채우면 download()가 검증하고,
     * 비어 있으면 크기 검사만 한다(ready()는 호출이 잦아 해시를
     * 매번 다시 계산하지 않는다).
     *
     * 상태 리셋 지점 표시:
     * - image_safe_level: selectedModel() v1018 마이그레이션에서 0으로
     *   1회 초기화, checkPreviousCrash()에서 크래시 시 +1,
     *   endGeneration()에서 완주 시 -1.
     * - image_step_sec(+_size/_last_*): recordInpaintStepSeconds()가
     *   완주 판에서만 갱신한다. 별도 리셋은 없고, 60초 초과 기록은
     *   inpaintStepSeconds448()가 버리고 기본값 29.6초를 쓴다.
     */
    public static final class ModelMeta {
        public final String id;
        public final String name;
        public final String fileName;
        public final long bytes;
        public final String url;
        /** 출처 저장소. url과 같은 곳을 가리킨다. */
        public final String source;
        /** 파일 SHA256(소문자 hex). 미확인이라 ""(핀 없음). */
        public final String sha256;
        /** 9채널 인페인팅 헤더 모델인지. */
        public final boolean nineChannel;

        ModelMeta(String id, String name, String fileName, long bytes,
                  String url, String source, String sha256, boolean nineChannel) {
            this.id = id;
            this.name = name;
            this.fileName = fileName;
            this.bytes = bytes;
            this.url = url;
            this.source = source;
            this.sha256 = sha256;
            this.nineChannel = nineChannel;
        }
    }

    public static final ModelMeta[] MODEL_META = {
            // 167 실사 인페인팅 교체: Realistic Vision V6.0 B1 inpainting fp16
            // 단일 safetensors(VAE·CLIP 내장, 9채널 헤더 [320,9,3,3] 실측,
            // sd-cli 직접 로드 인페인팅 완주 확인). CreativeML OpenRAIL-M,
            // 제작 SG161222 크레딧 유지. 옛 SD1.5 파일은 새 모델 받기 전
            // 폴백으로만 쓴다(legacyInpaintFile).
            new ModelMeta(MODEL_INPAINT,
                    "Realistic Vision V6.0 B1 실사 인페인팅 (fp16, 약 2.14GB, SG161222)",
                    "realistic-vision-v6.0-b1-inpainting-fp16.safetensors", 2136906350L,
                    "https://huggingface.co/SG161222/Realistic_Vision_V6.0_B1_noVAE/resolve/main/"
                            + "Realistic_Vision_V6.0_NV_B1_inpainting_fp16.safetensors",
                    "huggingface.co/SG161222/Realistic_Vision_V6.0_B1_noVAE (OpenRAIL-M)",
                    "d939cbdbce19a9d8837794acd06ef8db1ad4a2f2bcf1418432d897eac98f1afd", true),
            new ModelMeta(MODEL_FAST, "SDXS-512 (Q8_0)",
                    "sdxs-512.gguf", 682847200L,
                    "https://huggingface.co/concedo/sdxs-512-tinySDdistilled-GGUF/resolve/"
                            + "3144d898d61492f8382ffcabec055733fc5b2a0e/"
                            + "sdxs-512-tinySDdistilled_Q8_0.gguf",
                    "huggingface.co/concedo/sdxs-512-tinySDdistilled-GGUF",
                    "", false),
            new ModelMeta(MODEL_QUALITY, "DreamShaper 7 LCM (Q4_0)",
                    "dreamshaper-7-lcm-q4_0.gguf", 1747190784L,
                    "https://huggingface.co/darkmaniac7/TokForge-SD-GGUF-6GB/resolve/main/"
                            + "dreamshaper-7-lcm-q4_0-clipf16.gguf",
                    "huggingface.co/darkmaniac7/TokForge-SD-GGUF-6GB",
                    "", false),
            new ModelMeta(MODEL_XL, "SDXL-Turbo (Q4_0, 약 2.7GB)",
                    "sdxl-turbo-q4_0.gguf", 2700000000L,
                    "https://huggingface.co/FraserB-dev/sdxl-turbo-gguf/resolve/main/"
                            + "sdxl_turbo-q4_0.gguf",
                    "huggingface.co/FraserB-dev/sdxl-turbo-gguf",
                    "", false),
            // 167 일반 생성: second-state Realistic_Vision_V6.0_B1 Q4_0 GGUF
            // (4채널 헤더·txt2img 완주·HF LFS 해시 일치 실측). 원본
            // SG161222 OpenRAIL-M 크레딧 유지, 양자화 Second State.
            new ModelMeta(MODEL_GENERAL,
                    "Realistic Vision V6.0 B1 일반 생성 (Q4_0, 약 1.57GB, SG161222)",
                    "realistic-vision-v6.0-b1-q4_0.gguf", 1570410496L,
                    "https://huggingface.co/second-state/Realistic_Vision_V6.0_B1-GGUF/resolve/"
                            + "81bf97de0845f1373bf99b7d9b541642deac3dab/"
                            + "realisticVisionV60B1_v51HyperVAE-Q4_0.gguf",
                    "huggingface.co/second-state/Realistic_Vision_V6.0_B1-GGUF (OpenRAIL-M)",
                    "04b3a83ff7511dca57e4733d7093f3f5eefd6dc88b1b44ed97279119ccecfa26", false),
    };

    public static ModelMeta metaFor(String model) {
        for (ModelMeta meta : MODEL_META) {
            if (meta.id.equals(model)) return meta;
        }
        return MODEL_META[1]; // 알 수 없는 id는 빠른 모델로 폴백(종전 동작)
    }

    // 종전 상수 이름 유지(다른 화면이 참조). 값은 메타 표에서 온다.
    public static final String MODEL_NAME = metaFor(MODEL_FAST).name;
    public static final long MODEL_BYTES = metaFor(MODEL_FAST).bytes;
    public static final String QUALITY_MODEL_NAME = metaFor(MODEL_QUALITY).name;
    public static final long QUALITY_MODEL_BYTES = metaFor(MODEL_QUALITY).bytes;
    public static final String INPAINT_MODEL_NAME = metaFor(MODEL_INPAINT).name;
    public static final long INPAINT_MODEL_BYTES = metaFor(MODEL_INPAINT).bytes;
    public static final String XL_MODEL_NAME = metaFor(MODEL_XL).name;
    public static final long XL_MODEL_BYTES = metaFor(MODEL_XL).bytes;
    public static final String GENERAL_MODEL_NAME = metaFor(MODEL_GENERAL).name;
    public static final long GENERAL_MODEL_BYTES = metaFor(MODEL_GENERAL).bytes;

    /**
     * 167 목적별 모델 선택의 단일 지점(순수 함수).
     * inpaint=true(사진 수정)면 9채널 인페인팅 모델, false(그림 생성)면
     * 일반 txt2img 모델이다. image_model 설정값은 이 선택에 관여하지 않는다.
     */
    public static String modelForPurpose(boolean inpaint) {
        return inpaint ? MODEL_INPAINT : MODEL_GENERAL;
    }

    /** 목적 표시 이름(화면 문구 공용). */
    public static String purposeLabel(boolean inpaint) {
        return inpaint ? "사진 수정" : "그림 생성";
    }

    /** 목적별 모델 표시 이름(순수 함수). */
    public static String modelNameFor(boolean inpaint) {
        return metaFor(modelForPurpose(inpaint)).name;
    }

    /** 목적별 모델 파일 바이트(순수 함수). */
    public static long modelBytesFor(boolean inpaint) {
        return metaFor(modelForPurpose(inpaint)).bytes;
    }

    /**
     * 종전 호출 호환용: 사진 수정(inpaint) 목적 모델을 돌려준다.
     * 167부터 실제 모델 선택은 modelForPurpose(boolean)가 목적별로 하고,
     * image_model 설정값은 옛 마이그레이션 기록일 뿐 선택을 바꾸지 않는다.
     * 그림 생성 경로는 이 메서드를 쓰지 않는다.
     */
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
        return modelForPurpose(true);
    }

    private static File modelFileFor(Context context, String model) {
        File dir = new File(context.getFilesDir(), "image");
        return new File(dir, metaFor(model).fileName);
    }

    /** 종전 호환: 사진 수정 기준 예상 소요 시간(초). */
    public static long estimatedSeconds(Context context) {
        return estimatedSecondsFor(context, true);
    }

    /** 지금 돌고 있는 작업(없으면 사진 수정) 기준 예상 소요 시간(초). */
    public static long estimatedSecondsCurrent(Context context) {
        return estimatedSecondsFor(context, !"txt2img".equals(lastRunMode));
    }

    /** 목적별 모델·속도 기준 예상 소요 시간(초). 진행 표시에 쓴다. */
    public static long estimatedSecondsFor(Context context, boolean inpaint) {
        String speed = selectedSpeed(context);
        if (!inpaint) {
            // 167 일반 생성: 실측 스텝 시간이 아직 없어 인페인팅 448px 실측 T를
            // 캔버스 면적비로 환산한 근사를 쓴다(검증 후 실측으로 교체).
            int size = generationSize(context, false);
            double scale = (double) size / INPAINT_BASE_SIZE;
            double sampling = inpaintStepSeconds448(context) * scale * scale
                    * modelStepsFor(context, false);
            long load = isModelResident(context, MODEL_GENERAL) ? 0L : 110L;
            return Math.max(60L, Math.round(sampling + load));
        }
        if (inpaintSelected(context)) {
            // 448·12는 샘플링만 480초를 넘긴 실측이 있어 첫 예상은 600초로
            // 솔직히 잡고, 실측 스텝 평균이 쌓이면 그 값으로 바꾼다.
            // 모델 로드(약 110초 역산)를 더한다.
            int[] profile = inpaintProfile(context);
            double t448 = inpaintStepSeconds448(context);
            double scale = (double) profile[0] / INPAINT_BASE_SIZE;
            // 102 실측: 샘플링 496초·12/12 완주·스텝평균 T=29.6초.
            double sampling = t448 * scale * scale * profile[1];
            // 126: 넥라인 2패스는 띠가 잡힐 때만 도는 선택 경로다. 예상에 늘 넣으면
            //      16스텝 판에서 시간이 거의 두 배로 부풀어 0/16스텝에 "약 87분"이 떴다.
            //      첫 예상은 1패스로 잡고, 실제 2패스가 돌면 진행 스텝이 이어 세어져
            //      진행 중 남은 시간 추정이 그 몫을 따라간다.
            long load = lastModelReused ? 0L : 110L;
            return Math.max(120L, Math.round(sampling + load));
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

    public static int plannedSteps(Context context) {
        return plannedStepsFor(context, true);
    }

    public static int plannedStepsFor(Context context, boolean inpaint) {
        return modelStepsFor(context, inpaint);
    }

    /**
     * 옛 단일 모델 선택 기록용. 167 목적별 구조에서는 이 값이 모델 선택을
     * 바꾸지 않는다(호출부 없음). 네이티브 핸들을 비우는 동작만 유지한다.
     */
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
        return metaFor(selectedModel(context)).name;
    }

    public static long selectedModelBytes(Context context) {
        return metaFor(selectedModel(context)).bytes;
    }

    private static String modelUrlFor(boolean inpaint) {
        return metaFor(modelForPurpose(inpaint)).url;
    }

    // PROFILE_DECISION: 사용자 확정은 "오래 기다려도 완성도 먼저"다.
    // 사진 수정은 저장된 속도 등급과 무관하게 448px·12스텝·cfg 7.0을 유지하고,
    // 샘플링 벽시계 제한은 두지 않는다. 스텝 평균 T는 예상 시간과 진단에만 쓴다.
    private static final int INPAINT_BASE_SIZE = 448;
    private static final int INPAINT_QUALITY_SIZE = 512;
    private static volatile String lastCanvasDecision = "";
    private static final int INPAINT_BASE_STEPS = 16;
    /** 진행 콜백이 이 시간 동안 전혀 없으면 멈춤으로 보고 중단한다.
     *  정상 스텝 평균이 40초를 넘을 수 있어 40초 기준은 쓰지 않는다. */
    private static final long STALL_TIMEOUT_SECONDS = 150L;
    /**
     * 128: 2패스는 원칙적으로 항상 돈다(승운님 12-15 "2패스 안 하면 가슴골 이런거
     * 작업 안 되잖아 / 안 돼.."). 그래서 예전처럼 안전 단계·600MB 기준으로
     * 건너뛰지 않고, 폰이 정말 극한으로 빠듯할 때만(남은 메모리 180MB 미만이거나
     * 시스템이 lowMemory를 띄운 상태) 1패스 결과를 쓴다.
     */
    private static final long PASS2_EXTREME_MIN_MEMORY_BYTES = 180L * 1024 * 1024;
    /** 164 피클: 2패스 합성 페더 반경 14→32px(28~36 범위).
     *  boxBlurAlpha가 가로·세로 분리형이라 전 방향 램프가 된다.
     *  1패스는 111 결정대로 5px을 유지한다. */
    private static final int PASS2_FEATHER_PX = 32;
    // 다음 빌드 기준: T가 저장된 뒤에는 max(2.5×T, 90초)로 조정한다.

    /** 저장된 스텝 평균 T초를 448px 기준으로 환산한다. 기록 없으면 0. */
    private static double inpaintStepSeconds448(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        // 168델타 P2⑥: 448 기록이 따로 있으면 그 값을 그대로 쓴다.
        // 512(1패스)와 448(pass2) 스텝초를 한 기록에 섞던 버그 수정.
        float t448 = prefs.getFloat(
                RefRepaint.stepSecondsKey(INPAINT_BASE_SIZE), 0f);
        if (t448 > 0f && t448 <= 60f) {
            return Math.max(1.0, Math.min(90.0, t448));
        }
        float t = prefs.getFloat("image_step_sec", 0f);
        int size = prefs.getInt("image_step_sec_size", INPAINT_BASE_SIZE);
        // 기록이 없으면 102 실측 T=29.6초(448px)를 기준으로 쓴다.
        if (t <= 0f || Float.isNaN(t) || Float.isInfinite(t) || size <= 0) return 29.6;
        // 126: 스텝당 60초를 넘는 기록은 완주한 판에서 나올 수 없다(중간에 끊긴 판의
        //      시간이 스텝 수로 나뉘어 저장된 값). 그런 값이 남아 있으면 0/16스텝에
        //      "약 87분 뒤 종료 예상"처럼 몇 배 뻥튀기되어 보인다. 버리고 기본값을 쓴다.
        if (t > 60f) return 29.6;
        double scale = (double) INPAINT_BASE_SIZE / size;
        return Math.max(1.0, Math.min(90.0, t * scale * scale));
    }

    /**
     * 사진 수정 프로필 {크롭 px, 요청 스텝}. 완성도 우선이라 512·12를 기본으로 한다.
     * 메모리 추정(512): 모델 파일 1.75GB + UNet/VAE 활성·작업 버퍼 약 0.65GB
     * + Java 비트맵·네이티브 입출력 약 0.15GB = 피크 약 2.55GB.
     * 448 활성 버퍼는 면적비로 약 0.50GB라 차이는 약 0.15GB(+31% 활성)다.
     * 전체 RAM 8GB 미만, 가용 메모리 3.0GB 미만, 이전 비정상 종료 안전 단계에서는
     * 448로 낮춰 OOM 위험을 피한다. S25 울트라급 12GB에서는 512가 안전하다.
     */
    private static int[] inpaintProfile(Context context) {
        int size = INPAINT_QUALITY_SIZE;
        String reason = "512·메모리충분";
        try {
            android.app.ActivityManager am =
                    context.getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo info =
                    new android.app.ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(info);
            long totalGb10 = info.totalMem * 10L / (1024L * 1024L * 1024L);
            long availGb10 = info.availMem * 10L / (1024L * 1024L * 1024L);
            if (safeLevel(context) >= 2) {
                size = 384;
                reason = "384·안전단계2";
            } else if (safeLevel(context) >= 1) {
                size = INPAINT_BASE_SIZE;
                reason = "448·안전단계1";
            } else if (info.totalMem > 0 && info.totalMem < 8L * 1024 * 1024 * 1024) {
                size = INPAINT_BASE_SIZE;
                reason = "448·RAM" + (totalGb10 / 10.0) + "GB";
            } else if (info.availMem > 0 && info.availMem < 22L * 1024 * 1024 * 1024 / 10L) {
                size = 384;
                reason = "384·가용" + (availGb10 / 10.0) + "GB";
            } else if (info.availMem > 0 && info.availMem < 3L * 1024 * 1024 * 1024) {
                size = INPAINT_BASE_SIZE;
                reason = "448·가용" + (availGb10 / 10.0) + "GB";
            } else {
                reason = "512·RAM" + (totalGb10 / 10.0)
                        + "GB·가용" + (availGb10 / 10.0) + "GB·피크추정2.55GB";
            }
        } catch (Throwable ignored) {
            // 메모리 조회 실패만으로 품질을 낮추지 않는다. 512 기본 유지.
        }
        lastCanvasDecision = reason;
        return new int[]{size, INPAINT_BASE_STEPS};
    }

    /**
     * 168델타 P2⑥: 패스별(크기별) 스텝초 기록. 종전에는 종료 시점에
     * 전체 샘플링 시간(p1 512 + pass2 448 + 합성)을 합산 스텝으로 나눠
     * 512 기록에 넣어, 448 스텝이 섞여 512 스텝초가 과소 기록됐다.
     * 이제 네이티브 호출마다 그 크기 키(image_step_sec_<size>)에 따로
     * 기록하고, 같은 크기 기록끼리만 반반 섞는다. 레거시 키는 마지막
     * 기록으로만 갱신한다(구버전 읽기 호환).
     */
    private static void recordInpaintStepSeconds(Context context, int size,
                                                 int completedSteps,
                                                 long samplingSeconds,
                                                 boolean secondPass) {
        if (context == null || size <= 0 || samplingSeconds < 10L) return;
        if (completedSteps < 1) return;
        double t = (double) samplingSeconds / completedSteps;
        t = Math.max(1.0, Math.min(300.0, t));
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        String key = RefRepaint.stepSecondsKey(size);
        float prev = prefs.getFloat(key, 0f);
        if (prev > 0f && prev <= 60f) t = prev * 0.5 + t * 0.5;
        prefs.edit()
                .putFloat(key, (float) t)
                .putInt("image_step_last_steps_" + size, completedSteps)
                .putLong("image_step_last_sampling_seconds_" + size,
                        samplingSeconds)
                .putFloat("image_step_sec", (float) t)
                .putInt("image_step_sec_size", size)
                .putInt("image_step_last_steps", completedSteps)
                .putLong("image_step_last_sampling_seconds", samplingSeconds)
                .apply();
        String diag = String.format(java.util.Locale.US,
                "·stepSec%d%s=%.1f초(%d스텝/%d초)", size,
                secondPass ? "p2" : "p1", t, completedSteps, samplingSeconds);
        if (!lastStepSecDiag.contains(diag)) lastStepSecDiag += diag;
    }

    /** 167 일반 생성 기본값(검증 중 모델 기준, 실측 후 조정): 비LCM SD1.5 계열. */
    private static final int GENERAL_STEPS = 20;
    private static final float GENERAL_CFG = 7.0f;

    private static int modelStepsFor(Context context, boolean inpaint) {
        if (!inpaint) return GENERAL_STEPS;
        String speed = selectedSpeed(context);
        if (inpaintSelected(context)) {
            // 강도 95%에서는 floor(8*0.95)+1=8이라 요청 스텝이 곧 실제 스텝이다.
            return inpaintProfile(context)[1];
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

    private static float modelCfgFor(Context context, boolean inpaint) {
        if (!inpaint) return GENERAL_CFG;
        if (inpaintSelected(context)) return 8.5f; // 105 P4
        return qualitySelected(context) ? 1.5f : 1.0f;
    }

    public interface Progress { void on(long done, long total, long etaSeconds); }
    public interface StepProgress { void on(int step, int total); }

    private static volatile boolean downloading = false;
    /** 지금 받는 중인 모델 id. 안 받는 중이면 "". 동시 다운로드는 1개만 허용한다. */
    private static volatile String downloadingModelId = "";
    private static volatile boolean generating = false;
    /** 마지막 취소 사유: ""=없음, "user"=사용자 취소, "timeout"=시간 초과. */
    private static volatile String cancelReason = "";
    private static final java.util.concurrent.atomic.AtomicLong generationToken =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /** 샘플링에는 벽시계 제한을 두지 않는다(완성도 우선). 대신 진행 콜백이
     *  STALL_TIMEOUT_SECONDS 동안 없을 때만 멈춤으로 보고 중단한다. */
    /** 준비(모델 로드 등) 단계 제한(초). 샘플링 시계와 따로 잰다. */
    public static final long PREPARE_TIMEOUT_SECONDS = 240L;
    /** 현재 단계: "prepare"=준비, "sampling"=샘플링, ""=대기. UI도 이 시계를 쓴다. */
    private static volatile String generationPhase = "";
    private static volatile long generationStartMs = 0L;
    private static volatile long phaseStartMs = 0L;
    private static volatile String timeoutPhase = "";
    // 실패 진단용 마지막 실행 상태. 타임아웃·취소·실패에서도 화면에 남긴다.
    private static volatile int lastProgressStep = -1;
    private static volatile int lastProgressTotal = -1;
    private static volatile long lastPrepareSeconds = -1L;
    private static volatile long lastSamplingSeconds = -1L;
    private static volatile String lastRunMode = "";
    private static volatile int lastRunSize = -1;
    private static volatile int lastRunSteps = -1;
    private static volatile String lastRunSpeed = "";
    private static volatile String diagnosticContext = "";
    private static volatile long startAvailMemBytes = 0L;
    private static volatile long lastProgressAtMs = 0L;
    private static volatile int stallStep = -1;
    // 114 넥라인 2패스: 진행 스텝이 2패스에서 0으로 되돌아가지 않게 오프셋을 더한다.
    private static volatile int progressStepOffset = 0;
    private static volatile int progressGrandTotal = -1;
    private static volatile String lastPass2Diag = "";
    /** 115 진단용: 이번 작업의 참고 옷 사진 설명(색·디자인). 사진 자체 아님. */
    public static volatile String lastExampleDesc = "";
    public static volatile String lastLookId = "";
    /** 156: 의도 플래그(translator가 설정). pass2는 단어가 아니라 의도로 건다. */
    public static volatile boolean lastSexyRequested = false;
    public static volatile boolean lastReferenceAsIs = false;
    /** 178: "참고 옷처럼 입기" 버튼으로 시작한 작업인지. */
    public static volatile boolean lastRefButton178 = false;
    /** 158 재검증 진단: 손목 띠 옷 비율과 적용된 트림 경계. -1이면 미측정. */
    public static volatile float lastRefWristClothRatio = -1f;
    public static volatile float lastRefTrimBoundary = -1f;
    public static volatile float lastRefArmFillPct = -1f;
    /** 161 피클 22:44: hairMask 제외로 빠진 어두운 옷 픽셀 비율. -1이면 미측정. */
    public static volatile float lastRefArmHairSkipPct = -1f;
    /** 162 피클 진단: 칼라띠/어깨띠/팔 총 개방%. -1이면 미측정. */
    public static volatile float lastCollarBandOpenPct = -1f;
    public static volatile float lastShoulderBandOpenPct = -1f;
    public static volatile float lastArmOpenPct = -1f;
    /** 168 진단: 참고 마스크에서 머리 보호로 닫은 픽셀 비율. -1이면 미측정. */
    public static volatile float lastRefHairProtectPct = -1f;
    /** 168 진단: 구역별 합성 페더 적용 여부·목 램프 길이. */
    private static volatile String lastCompositeDiag = "";
    public static volatile boolean lastKeepFace = true;
    /** 163 진단: 참고옷 init 중화 채움색·재시도 여부. 164: 스캐폴드 구역% 포함. */
    public static volatile String lastRepaintDiag = "";
    /** 164 진단: 단계별 시드(p1/p2). 같은 조건 재현·비교용. */
    private static volatile String lastSeedDiag = "";
    /** 164 진단: 1패스 합성본과 pass2 후 지표 분리(p1/p2). */
    private static volatile String lastStageDiag = "";
    /** 164 피클: p1 지표 숫자. pass2 생략/A-B 채택 판단용. NaN=미측정. */
    private static volatile double lastP1VOpen = Double.NaN;
    private static volatile double lastP1CleavDip = Double.NaN;
    /** 168델타 P1④: p1 V피부%·chestDark%. pass2 생략/채택 게이트 기준. */
    private static volatile double lastP1VSkin = Double.NaN;
    private static volatile double lastP1ChestDark = Double.NaN;
    /** 170: p1 하단(허리) 피부%. 크롭탑을 지표충족으로 오판 방지. */
    private static volatile double lastP1LowerSkin = Double.NaN;
    /** 168델타 P0①: 옷 실루엣 밖이라 닫은 마스크 비율. -1이면 미측정. */
    public static volatile float lastRefMaskShrinkPct = -1f;
    /** 168델타 P2⑥: 패스별(크기별) 스텝초 기록 진단. */
    private static volatile String lastStepSecDiag = "";
    /** 168델타 P1⑤: pass2 스캐폴드 구역 진단. */
    private static volatile String lastPass2ScaffoldDiag = "";
    /** 168델타 P1⑤: pass2 에스컬레이션 때 V 쐐기를 넓힌다. */
    private static volatile boolean lastPass2Wide = false;
    /** 172: 디테일 마감(트림·단추·소매줄·레이스) 픽셀 수 진단. */
    private static volatile String lastFinishDiag = "";
    /** 175: 하단피부 임계 초과 시 원본 복원 진단. */
    private static volatile String lastLowerGuardDiag = "";
    private static volatile String lastUpperGuardDiag = "";
    private static volatile String lastPropGuardDiag = "";
    /** 181: 옷 세그가 작아 몸통을 추정한 fallback 구도인지. */
    private static boolean fallback181() {
        return lastSegmentation != null && lastSegmentation.clothesFallback;
    }
    /** 177: 흰 셔츠를 밝은 회색으로 되돌린 색 가드 진단. */
    private static volatile String lastColorGuardDiag = "";
    /** 198: 후처리 단계별 진단(scaffold→upper→color→finish) 숫자만. */
    private static volatile String lastPostDiag198 = "";
    private static volatile long postMs198 = 0L;
    /** 198: 패스별 샘플링 호출 횟수·실측 시간(펩시 제안). */
    private static volatile int pass1Calls198 = 0;
    private static volatile int pass2Calls198 = 0;
    private static volatile long pass1Ms198 = 0L;
    private static volatile long pass2Ms198 = 0L;
    /** 163: 재시도 때만 CFG를 덮는다. 0이면 기본 규칙. */
    private static volatile float cfgOverride = 0f;
    /** 전용 이미지 JNI 컨텍스트 핸들. 0이면 없음. */
    private static long nativeCtx = 0L;
    private static String nativeModelPath = null;
    /** 진단용: 마지막 모델 로드 시간(ms)과 재사용 여부. -1이면 아직 로드 전. */
    private static volatile long lastModelLoadMs = -1L;
    private static volatile boolean lastModelReused = false;
    /** 168델타 P2⑥: 스레드 A/B. 기본 6(167 실측 기록), 설정
     *  image_native_threads=4/6/8로 바꿔 비교할 수 있다. */
    private static volatile int nativeThreadsUsed = -1;
    private static int nativeThreads(Context context) {
        int pref = context == null ? 0 : context
                .getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getInt("image_native_threads", 0);
        return RefRepaint.nativeThreadsForPref(pref);
    }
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

    /**
     * 164 피클 처방: 완주(스텝 완료·취소 없음)하면 안전 단계를 1 내린다.
     * 크래시 시 +1(checkPreviousCrash)은 그대로다. 한 번 크래시로
     * 낮아진 해상도가 영원히 고정되지 않게, 성공할 때마다 한 단계씩
     * 회복한다. 순수 함수라 하네스로 검증할 수 있다.
     */
    public static int safeLevelAfterSuccess(int level) {
        return Math.max(0, Math.min(2, level) - 1);
    }

    /** 164 진단: 이번 판 safeLevel 변화 표기. 없으면 빈 문자열. */
    private static volatile String lastSafeLevelDiag = "";

    private static File markerFile(Context context) {
        return new File(context.getFilesDir(), "image_generation_in_progress");
    }

    /** 지금 남은 메모리(바이트). 못 읽으면 0. */
    private static long availMemBytes(Context context) {
        try {
            android.app.ActivityManager am =
                    context.getSystemService(android.app.ActivityManager.class);
            if (am == null) return 0L;
            android.app.ActivityManager.MemoryInfo info =
                    new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return info.availMem;
        } catch (Throwable e) {
            return 0L;
        }
    }

    /**
     * 임시 비트맵을 GC를 기다리지 않고 즉시 돌려준다.
     * 안드로이드 8+에서 비트맵 픽셀은 네이티브 힙에 있어, recycle()해야
     * LMK가 보는 프로세스 메모리가 바로 줄어든다(2패스 직전 피크 절감).
     */
    private static void recycleQuietly(Bitmap bitmap) {
        if (bitmap == null) return;
        try {
            if (!bitmap.isRecycled()) bitmap.recycle();
        } catch (Throwable ignored) {
        }
    }

    /** 같은 객체면 두 번 해제하지 않는다(createScaledBitmap은 크기가 같으면 원본을 돌려준다). */
    private static void recycleIfOther(Bitmap bitmap, Bitmap keep) {
        if (bitmap == null || bitmap == keep) return;
        recycleQuietly(bitmap);
    }

    /** 메모리 숫자를 "1.4GB"처럼 짧게. */
    private static String gbText(long bytes) {
        if (bytes <= 0L) return "?";
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        return (Math.round(gb * 10.0) / 10.0) + "GB";
    }

    /**
     * 128: 생성 시작 전에 요구할 여유 메모리.
     *
     * 이 엔진의 피크는 모델 파일 1.75GB + UNet·VAE 활성·작업 버퍼 0.65GB +
     * Java 비트맵·네이티브 입출력 0.15GB ≈ 2.55GB다(inpaintProfile 주석의 추정).
     * 127까지는 600MB만 보고 통과시켜, 시작은 되고 10여 분 뒤 메모리 압박으로
     * 프로세스가 통째로 잘리는 일이 있었다(승운님 127 실기기: 2패스 무렵 14분 43초 종료).
     *
     * 다만 모델을 이미 메모리에 들고 있는 재사용 런에서는 같은 몫을 또 요구하면
     * 정상 기기까지 막히므로, 그때는 낮은 기준만 본다.
     */
    private static long memoryNeedBytes() {
        long resident;
        synchronized (STATE_LOCK) { resident = nativeCtx; }
        if (resident != 0L) return 700L * 1024 * 1024;
        return 1600L * 1024 * 1024;
    }

    // 164: 참조 편집 전용 엔진은 폰 완주 실측이 없어 토글까지 제거했다.
    // 이미지 경로는 SD 인페인팅 하나로 통일한다.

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
                + ")로 바꿨어요. 중단된 카드의 다시 시작을 눌러 이어 돌릴 수 있어요.";
    }

    private static int generationSize(Context context, boolean photoEdit) {
        // 사진 수정은 메모리 조건을満た하면 512·12 품질 프로필을 유지한다.
        if (photoEdit && inpaintSelected(context)) return inpaintProfile(context)[0];
        int level = safeLevel(context);
        if (level == 1) return 384;
        if (level == 2) return 320;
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

    /** 진행 스텝 기준 남은 시간 추정(초). 아직 스텝이 없으면 -1. */
    public static long estimatedRemainingSeconds() {
        if (!generating) return -1L;
        // 스텝 평균 T가 안정되는 3스텝 뒤부터 남은 시간을 보여준다.
        if ("sampling".equals(generationPhase) && lastProgressStep >= 3
                && lastProgressTotal > lastProgressStep) {
            // 102 실측 T=29.6초를 3스텝분 사전값으로 섞어 초반 흔들림을 줄인다.
            double avg = (phaseElapsedSeconds() + 29.6 * 3.0) / (lastProgressStep + 3.0);
            return Math.max(0L, Math.round(avg * (lastProgressTotal - lastProgressStep)));
        }
        return -1L;
    }

    /** 피클 레지스트리·화면이 읽는 진행 문자열. */
    public static String progressText() {
        if (!generating || lastProgressStep < 0 || lastProgressTotal <= 0) return "";
        return "생성 " + lastProgressStep + "/" + lastProgressTotal + " 스텝";
    }

    /** 남은 시간(초). 3스텝 뒤부터, 실측 T=29.6초를 사전값으로 섞어 계산한다. */
    public static long remainingSecondsEstimate() {
        long remaining = estimatedRemainingSeconds();
        return remaining < 0L ? 0L : remaining;
    }

    public static String generationPhaseLabel() {
        if (!generating) return "";
        return "sampling".equals(generationPhase) ? "샘플링" : "준비";
    }

    /** 네이티브 호출 직전에 샘플링 시계를 새로 시작한다. */
    private static void markSamplingStart(long token) {
        if (generationToken.get() != token) return;
        long now = System.currentTimeMillis();
        lastPrepareSeconds = generationStartMs > 0L
                ? Math.max(0L, (now - generationStartMs) / 1000L) : -1L;
        lastSamplingSeconds = -1L;
        lastProgressStep = 0;
        lastProgressAtMs = now;
        stallStep = -1;
        if (lastRunSteps > 0) lastProgressTotal = lastRunSteps;
        generationPhase = "sampling";
        phaseStartMs = now;
    }

    private static String runDiagnostic() {
        long prepare = lastPrepareSeconds;
        long sampling = lastSamplingSeconds;
        if (generating) {
            if ("sampling".equals(generationPhase)) {
                sampling = phaseElapsedSeconds();
            } else if (prepare < 0L) {
                prepare = generationElapsedSeconds();
            }
        }
        StringBuilder sb = new StringBuilder("진단: 진행 ");
        sb.append(lastProgressStep < 0 ? "?" : String.valueOf(lastProgressStep))
                .append('/').append(lastProgressTotal < 0 ? "?" : String.valueOf(lastProgressTotal))
                .append("스텝 · 준비 ").append(prepare < 0L ? "?" : String.valueOf(prepare))
                .append("초 · 샘플링 ").append(sampling < 0L ? "?" : String.valueOf(sampling))
                .append("초 · 속도설정 ").append(lastRunSpeed.isEmpty() ? "?" : lastRunSpeed)
                .append(" · 적용 ").append(lastRunSize < 0 ? "?" : String.valueOf(lastRunSize))
                .append("px·").append(lastRunSteps < 0 ? "?" : String.valueOf(lastRunSteps))
                .append("스텝 · 스텝평균 ")
                .append(lastProgressStep > 0 && sampling >= 0L
                        ? String.format(java.util.Locale.US, "%.1f초",
                                (double) sampling / lastProgressStep)
                        : "?");
        if (startAvailMemBytes > 0L) sb.append(" · 시작가용 ").append(gbText(startAvailMemBytes));
        if (!diagnosticContext.isEmpty()) sb.append(" · ").append(diagnosticContext);
        if (!lastSafeLevelDiag.isEmpty()) sb.append(" · ").append(lastSafeLevelDiag);
        return sb.toString();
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

    private static void renewWakeLock() {
        try {
            android.os.PowerManager.WakeLock lock = generationWakeLock;
            if (lock == null) return;
            synchronized (STATE_LOCK) {
                if (lock.isHeld()) lock.release();
                // 화면 꺼짐·백그라운드에서도 생성이 이어지게 25분씩 갱신한다.
                lock.acquire(25L * 60L * 1000L);
            }
        } catch (Throwable ignored) {}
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
            throw new IllegalStateException(cancelMessage());
        }
    }

    private static String cancelMessage() {
        if ("stall".equals(cancelReason)) {
            return "생성이 멈춘 것 같아 중단했어요. " + stallStep
                    + "번째 스텝이 " + STALL_TIMEOUT_SECONDS
                    + "초 안에 끝나지 않았어요.\n" + runDiagnostic();
        }
        if (!"timeout".equals(cancelReason)) {
            return "사용자가 취소했어요.\n" + runDiagnostic();
        }
        return "시간 초과로 중단했어요. 준비 단계가 " + PREPARE_TIMEOUT_SECONDS
                + "초 안에 끝나지 않아 멈췄어요.\n" + runDiagnostic();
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
        // v0.10.28(103): 모델을 들고 있는 동안 폰 두뇌가 남은 칸을 잡지 못하게 표시한다.
        HeavyWorkGate.beginImageWork();
    }

    private static void releaseEngine() {
        if (ENGINE_GATE.availablePermits() < 1) ENGINE_GATE.release();
        HeavyWorkGate.release();
        HeavyWorkGate.endImageWork();
    }

    private static long beginGeneration(Context context, String mode) {
        ExampleClothing.lastExampleDiag = ""; // 163 피클: 이전 판 진단 잔류 방지
        android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            // 이미지 생성 전에 폰 두뇌 모델을 항상 해제해 메모리를 확보한다.
            LocalBrain.unloadModel();
            System.gc();
            am.getMemoryInfo(info);
            startAvailMemBytes = info.availMem;
            if (info.lowMemory || info.availMem < memoryNeedBytes()) {
                throw new IllegalStateException("메모리가 부족해 이미지 생성을 시작하지 않았어요(남은 "
                        + gbText(info.availMem) + "). 다른 앱을 닫고 다시 해주세요.");
            }
        }
        android.os.PowerManager pm = context.getSystemService(android.os.PowerManager.class);
        if (pm != null && (generationWakeLock == null || !generationWakeLock.isHeld())) {
            generationWakeLock = pm.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK, "PersonalAgent:ImageGeneration");
            generationWakeLock.setReferenceCounted(false);
            generationWakeLock.acquire(25L * 60L * 1000L);
        }
        // 네이티브 크래시 감지용 표시를 먼저 남긴다. 정상 종료하면 지운다.
        try {
            java.io.FileOutputStream markerOut = new java.io.FileOutputStream(markerFile(context));
            markerOut.write((mode + " " + System.currentTimeMillis()).getBytes("UTF-8"));
            markerOut.close();
        } catch (Throwable ignored) {}
        cancelReason = "";
        timeoutPhase = "";
        lastProgressStep = -1;
        lastProgressTotal = -1;
        lastPrepareSeconds = -1L;
        lastSamplingSeconds = -1L;
        lastRunMode = mode == null ? "" : mode;
        lastRunSize = -1;
        lastRunSteps = -1;
        lastRunSpeed = speedLabel(context);
        diagnosticContext = "";
        lastDiagnostic = "";
        lastProgressAtMs = 0L;
        stallStep = -1;
        progressStepOffset = 0;
        progressGrandTotal = -1;
        lastPass2Diag = "";
        lastRefArmFillPct = -1f; // 161 피클: 이전 판 armFill% 잔류 방지
        lastCollarBandOpenPct = -1f; lastShoulderBandOpenPct = -1f; lastArmOpenPct = -1f;
        lastRefArmHairSkipPct = -1f;
        lastRefHairProtectPct = -1f;
        lastCompositeDiag = "";
        lastRepaintDiag = "";
        lastSeedDiag = "";
        lastStageDiag = "";
        lastSafeLevelDiag = "";
        lastP1VOpen = Double.NaN;
        lastP1CleavDip = Double.NaN;
        lastP1VSkin = Double.NaN;
        lastP1ChestDark = Double.NaN;
        lastP1LowerSkin = Double.NaN;
        lastRefMaskShrinkPct = -1f;
        lastStepSecDiag = "";
        lastPass2ScaffoldDiag = "";
        lastPostDiag198 = "";
        postMs198 = 0L;
        pass1Calls198 = 0;
        pass2Calls198 = 0;
        pass1Ms198 = 0L;
        pass2Ms198 = 0L;
        cfgOverride = 0f;
        long token = generationToken.incrementAndGet();
        generating = true;
        generationPhase = "prepare";
        generationStartMs = System.currentTimeMillis();
        phaseStartMs = generationStartMs;
        // 워치독은 엔진 하나만 둔다. 준비 단계만 시간 제한이 있고,
        // 샘플링은 벽시계 제한 없이 90초 무진행일 때만 멈춤으로 중단한다.
        Thread watchdog = new Thread(() -> {
            while (generating && generationToken.get() == token) {
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (!generating || generationToken.get() != token) return;
                if ("sampling".equals(generationPhase)) {
                    long last = lastProgressAtMs;
                    if (last > 0L && System.currentTimeMillis() - last
                            > STALL_TIMEOUT_SECONDS * 1000L) {
                        timeoutPhase = generationPhase;
                        stallStep = Math.max(1, lastProgressStep + 1);
                        cancelGeneration("stall");
                        return;
                    }
                } else if (phaseElapsedSeconds() > PREPARE_TIMEOUT_SECONDS) {
                    timeoutPhase = generationPhase;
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
        if ("sampling".equals(generationPhase)) {
            lastSamplingSeconds = phaseElapsedSeconds();
            // 126: 취소·정지·타임아웃처럼 중간에 끝난 판의 시간을 스텝 평균으로 저장하면
            //      다음 판 첫 예상이 몇 배로 뻥튀기된다(0/16스텝 "약 87분"의 원인).
            //      모든 스텝을 끝낸 정상 완주만 스텝 평균에 반영한다.
            boolean completedRun = cancelReason.isEmpty() && lastProgressTotal > 0
                    && lastProgressStep >= lastProgressTotal;
            // 168델타 P2⑥: 스텝초는 네이티브 호출마다 크기별로 기록한다.
            // 여기서 합산 기록하면 p1/p2 크기가 섞인다(버그였음).
            if (completedRun) {
                // 164 피클: 완주하면 안전 단계 -1(크래시 +1은 유지).
                int before = safeLevel(context);
                int after = safeLevelAfterSuccess(before);
                if (after != before) {
                    context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                            .edit().putInt("image_safe_level", after).apply();
                }
                lastSafeLevelDiag = "safeLevel=" + before + "→" + after
                        + (after != before ? "(완주하향)" : "(완주,유지)");
            }
        } else if (lastPrepareSeconds < 0L) {
            lastPrepareSeconds = generationElapsedSeconds();
        }
        if (lastDiagnostic.isEmpty() || !cancelReason.isEmpty()) {
            lastDiagnostic = runDiagnostic();
        } else if (!lastSafeLevelDiag.isEmpty()
                && !lastDiagnostic.contains("safeLevel=")) {
            // 성공 판 진단은 이미 만들어져 있어 safeLevel 표기만 뒤에 붙인다.
            lastDiagnostic = lastDiagnostic + " · " + lastSafeLevelDiag;
        }
        generating = false;
        generationPhase = "";
        releaseWakeLock();
        try { markerFile(context).delete(); } catch (Throwable ignored) {}
        // 피클 조언: 타임아웃·취소·실패 때 컨텍스트를 닫지 않고 살려 재사용한다.
        // 닫으면 다음 시도에서 1.75GB 모델을 다시 로드해 더 느려진다.
        // 취소 요청(sd_cancel_generation) 뒤 컨텍스트는 다음 생성에 그대로 쓴다.
    }

    /** 140: 이미지 작업이 없을 때 폰 두뇌를 올리기 전에 이미지 엔진을 내려
     *  Gemma와 이미지 모델이 동시에 메모리에 남지 않게 한다. */
    public static void releaseNativeIfIdle() {
        if (generating || HeavyWorkGate.imageWorkActive()) return;
        closeNativeInternal();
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

    /** 종전 호환: 사진 수정 모델 파일. */
    public static File modelFile(Context context) {
        return modelFileForPurpose(context, true);
    }

    /** 167 이전 SD1.5 인페인팅 파일. 새 실사 모델을 받기 전 폴백으로만 쓴다. */
    private static final String LEGACY_INPAINT_FILE = "sd15-inpainting-q4_0.gguf";
    private static final long LEGACY_INPAINT_BYTES = 1747219584L;

    private static File legacyInpaintFile(Context context) {
        return new File(new File(context.getFilesDir(), "image"), LEGACY_INPAINT_FILE);
    }

    /** 새 실사 인페인팅 모델 파일 자체가 준비됐는지(옛 모델 폴백 제외). */
    public static boolean newInpaintReady(Context context) {
        File file = modelFileFor(context, MODEL_INPAINT);
        return file.exists() && file.length() > modelBytesFor(true) * 9 / 10;
    }

    /** 옛 모델만 있어 새 모델 받기가 필요한 상태인지. */
    public static boolean legacyInpaintOnly(Context context) {
        if (newInpaintReady(context)) return false;
        File legacy = legacyInpaintFile(context);
        return legacy.exists() && legacy.length() > LEGACY_INPAINT_BYTES * 9 / 10;
    }

    /** 167 목적별 모델 파일. 두 모델은 같은 image 폴더에 다른 이름으로 공존한다. */
    public static File modelFileForPurpose(Context context, boolean inpaint) {
        File dir = new File(context.getFilesDir(), "image");
        if (!dir.exists()) dir.mkdirs();
        if (inpaint && legacyInpaintOnly(context)) return legacyInpaintFile(context);
        return modelFileFor(context, modelForPurpose(inpaint));
    }

    /** 종전 호환: 사진 수정 모델 준비 여부. */
    public static boolean ready(Context context) {
        return readyFor(context, true);
    }

    /** 167 목적별 모델 준비 여부. 한쪽이 있어도 다른 쪽 준비로 치지 않는다. */
    public static boolean readyFor(Context context, boolean inpaint) {
        // SHA 핀은 여기서 검사하지 않는다: 호출이 잦고 1.75GB 해시는
        // 비싸다. 핀이 채워지면 downloadFor() 완료 시점에 한 번 검증한다.
        if (inpaint && legacyInpaintOnly(context)) return true;
        File file = modelFileFor(context, modelForPurpose(inpaint));
        return file.exists() && file.length() > modelBytesFor(inpaint) * 9 / 10;
    }

    /**
     * 164: SHA 핀이 있으면 파일 해시를 검증한다. 핀이 비어 있으면
     * (현재 전부 미확인) 검사를 건너뛰고 true를 돌려준다.
     * 해시를 지어내지 않기 위한 구조만 먼저 둔다.
     */
    private static boolean verifySha256IfPinned(File file, ModelMeta meta)
            throws Exception {
        if (meta == null || meta.sha256 == null || meta.sha256.isEmpty()) return true;
        java.security.MessageDigest digest =
                java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[131072];
            int n;
            while ((n = in.read(buf)) > 0) digest.update(buf, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) {
            hex.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
        }
        return meta.sha256.equalsIgnoreCase(hex.toString());
    }

    /** 종전 호환: 사진 수정 모델 받은 바이트. */
    public static long downloadedBytes(Context context) {
        return downloadedBytesFor(context, true);
    }

    /** 167 목적별 받은 바이트(완성 파일 또는 이어받기 .part). */
    public static long downloadedBytesFor(Context context, boolean inpaint) {
        File file = modelFileFor(context, modelForPurpose(inpaint));
        if (file.exists()) return file.length();
        File part = new File(file.getParentFile(), file.getName() + ".part");
        return part.exists() ? part.length() : 0L;
    }

    public static boolean isDownloading() { return downloading; }

    /** 지금 받는 중인 모델 id(""=없음). 화면이 어느 모델인지 표시할 때 쓴다. */
    public static String downloadingModel() { return downloadingModelId; }

    /** 종전 호환: 사진 수정 모델 받기. */
    public static void download(Context context, Progress progress) throws Exception {
        downloadFor(context, true, progress);
    }

    /**
     * 167 목적별 모델 받기. 파일·URL·총량·SHA 검증이 전부 그 목적 메타를 따른다.
     * 동시 다운로드는 한 번에 하나만(다른 모델을 받는 중이면 거절) 허용한다.
     */
    public static void downloadFor(Context context, boolean inpaint,
                                   Progress progress) throws Exception {
        File target = modelFileFor(context, modelForPurpose(inpaint));
        if (target.exists() && target.length() > modelBytesFor(inpaint) * 9 / 10) return;
        if (downloading) throw new IllegalStateException("이미 내려받고 있어요.");
        downloading = true;
        downloadingModelId = modelForPurpose(inpaint);
        try {
            File out = target;
            File part = new File(out.getParentFile(), out.getName() + ".part");
            long existing = part.exists() ? part.length() : 0L;
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    modelUrlFor(inpaint)).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            conn.connect();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new IllegalStateException("다운로드 실패 (" + code + ")");
            boolean append = code == 206 && existing > 0;
            long done = append ? existing : 0L;
            long total = modelBytesFor(inpaint);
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
            if (part.length() < modelBytesFor(inpaint) * 9 / 10) {
                throw new IllegalStateException("다운로드가 중간에 끊겼어요. 다시 누르면 이어받아요.");
            }
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new IllegalStateException("모델 파일을 옮기지 못했어요.");
            // 164: SHA 핀이 채워진 모델은 여기서 한 번 검증한다.
            // 현재는 핀이 비어 있어 크기 검사만으로 통과한다.
            if (!verifySha256IfPinned(out, metaFor(modelForPurpose(inpaint)))) {
                out.delete();
                throw new IllegalStateException(
                        "모델 파일 해시가 맞지 않아 지웠어요. 다시 받아주세요.");
            }
            if (progress != null) progress.on(out.length(), total, 0L);
        } finally {
            downloading = false;
            downloadingModelId = "";
        }
    }

    private static final Object ENSURE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean PRELOADING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * 사진 화면 진입 시 모델을 미리 연다. 생성 시작 때 로드 시간을 줄인다.
     * 이미 열려 있거나 생성 중이면 아무것도 하지 않는다.
     */
    /** 종전 호환: 사진 수정 모델 미리 열기. */
    public static void preloadAsync(Context context) {
        preloadAsyncFor(context, true);
    }

    /**
     * 167 목적별 모델 미리 열기. 다른 목적 모델이 메모리에 있으면
     * ensureNativeModel이 닫고 이 목적 모델로 다시 연다(핸들은 항상 1개).
     */
    public static void preloadAsyncFor(Context context, boolean inpaint) {
        if (generating || !NativeSd.available() || !readyFor(context, inpaint)) return;
        if (isModelResident(context, modelForPurpose(inpaint))) return;
        if (!PRELOADING.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean gate = false;
            try {
                // 최종점검: preload가 게이트 밖이라 생성 판과 겹쳐 이중 컨텍스트가 생기던 경합 차단.
                gate = ENGINE_GATE.tryAcquire();
                if (gate && !generating) ensureNativeFor(app, inpaint);
            } catch (Throwable ignored) {
            } finally {
                if (gate) releaseEngine();
                PRELOADING.set(false);
            }
        }, "cola-image-preload").start();
    }

    /** 네이티브 진행률(현재 스텝/전체)을 폴링해 진단에 남기고 화면 콜백으로 넘긴다. */
    private static Thread startProgressPoller(StepProgress stepProgress, long token) {
        if (!NativeSd.available()) return null;
        Thread poller = new Thread(() -> {
            int lastStep = -1, lastTotal = -1;
            while (generating && generationToken.get() == token) {
                try {
                    int step = NativeSd.nativeProgressStep();
                    int total = NativeSd.nativeProgressTotal();
                    // 준비 단계에서는 이전 실행의 네이티브 진행값이 남아 있을 수
                    // 있어 샘플링 단계에서만 기록한다.
                    if ("sampling".equals(generationPhase) && total > 0
                            && (step != lastStep || total != lastTotal)) {
                        lastStep = step;
                        lastTotal = total;
                        // 114: 2패스에서는 1패스 스텝만큼 오프셋을 더해
                        // 진행 표시가 뒤로 가지 않게 한다.
                        int shownStep = step + progressStepOffset;
                        int shownTotal = progressGrandTotal > 0
                                ? progressGrandTotal : total + progressStepOffset;
                        lastProgressStep = shownStep;
                        lastProgressTotal = shownTotal;
                        lastProgressAtMs = System.currentTimeMillis();
                        renewWakeLock();
                        if (stepProgress != null) stepProgress.on(shownStep, shownTotal);
                    }
                    Thread.sleep(500L);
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

    /** 그 모델 파일이 지금 네이티브 핸들에 올라가 있는지. */
    private static boolean isModelResident(Context context, String model) {
        File file = modelFileFor(context, model);
        synchronized (STATE_LOCK) {
            return nativeCtx != 0L && file.getAbsolutePath().equals(nativeModelPath);
        }
    }

    /** 167 목적별 모델 핸들. 그림 생성은 일반 모델, 사진 수정은 인페인팅 모델만 연다. */
    private static long ensureNativeFor(Context context, boolean inpaint) throws Exception {
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!readyFor(context, inpaint)) {
            throw new IllegalStateException(inpaint
                    ? "이미지 모델이 아직 없어요."
                    : "그림 생성 모델이 아직 없어요. 이미지 AI 화면에서 한 번 받아주세요.");
        }
        return ensureNativeModelFile(context, modelFileForPurpose(context, inpaint));
    }

    private static long ensureNativeModel(Context context, String model) throws Exception {
        return ensureNativeModelFile(context, modelFileFor(context, model));
    }

    private static long ensureNativeModelFile(Context context, File file) throws Exception {
        synchronized (ENSURE_LOCK) {
            return ensureNativeModelLocked(context, file);
        }
    }

    private static long ensureNativeModelLocked(Context context, File file) throws Exception {
        long handle;
        String residentPath;
        synchronized (STATE_LOCK) {
            handle = nativeCtx;
            residentPath = nativeModelPath;
        }
        // 167 모델 전환: 다른 목적 모델이 올라가 있으면 핸들을 닫고
        // 이 모델 파일로 다시 연다. 두 모델을 동시에 메모리에 두지 않는다.
        if (handle != 0L && !file.getAbsolutePath().equals(residentPath)) {
            closeNativeInternal();
            handle = 0L;
        }
        // 168델타 P2⑥: 스레드 A/B 값을 바꾸면 컨텍스트를 다시 연다.
        // 안 그러면 설정만 바뀌고 실제 스레드는 옛 값으로 남는다.
        int threads = nativeThreads(context);
        if (handle != 0L && nativeThreadsUsed > 0
                && nativeThreadsUsed != threads) {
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
                    threads, false);
            nativeThreadsUsed = threads;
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
        // 최종 엔진 입력 게이트: 차단이면 네이티브 호출 0회로 중단.
        // txt2img는 네거티브를 못 받으므로 하반신 가드를 긍정문 맨 앞에 둔다.
        prompt = AdultOutfitIntent.finalEnginePrompt(prompt, true);
        if (prompt == null) {
            throw new IllegalStateException("미성년자 관련 성적 내용은 만들 수 없어요.");
        }
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "txt2img");
            startProgressPoller(stepProgress, token);
            // 167: 그림 생성은 일반 모델만 연다(9채널 인페인팅 모델 금지).
            long handle = ensureNativeFor(context, false);
            checkToken(token);
            int size = generationSize(context, false);
            int steps = modelStepsFor(context, false);
            lastRunSize = size;
            lastRunSteps = steps;
            diagnosticContext = modelDiagFor(context, false);
            if (stepProgress != null) stepProgress.on(0, steps);
            markSamplingStart(token);
            final String enginePrompt = prompt;
            byte[] out = AdultOutfitIntent.runEngineIfAllowed(enginePrompt,
                    () -> NativeSd.nativeTxt2Img(handle, enginePrompt, size, size,
                            steps, modelCfgFor(context, false),
                            System.currentTimeMillis() % 100000000L));
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                throw new IllegalStateException("이미지를 만들지 못했어요. "
                        + NativeSd.nativeLastError() + "\n" + runDiagnostic());
            }
            if (stepProgress != null) stepProgress.on(steps, steps);
            lastProgressStep = steps;
            lastProgressTotal = steps;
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

    /** 마지막 사진 수정이 실제로 탄 경로 1줄 진단. 화면 완료 문구에 붙여 보여준다. */
    public static volatile String lastDiagnostic = "";
    private static volatile AutoSegmentation.Result lastSegmentation;
    private static volatile boolean lastAutoSegUsed;

    private static String nativeOptionStatus() {
        try {
            String status = NativeSd.nativeOptionStatus();
            return status == null || status.isEmpty()
                    ? "batched=? conv=? vae_tile=?" : status;
        } catch (Throwable e) {
            return "batched=? conv=? vae_tile=?";
        }
    }

    /** 목적별 모델 진단 1줄. 실제로 연 모델 기준으로 찍는다. */
    private static String modelDiagFor(Context context, boolean inpaint) {
        return modelDiagModel(context, modelForPurpose(inpaint));
    }

    private static String modelDiagModel(Context context, String model) {
        File dir = new File(context.getFilesDir(), "image");
        File f = new File(dir, metaFor(model).fileName);
        ModelMeta meta = metaFor(model);
        return meta.name + " · 캔버스 " + lastCanvasDecision + " · " + f.getName()
                + " (" + (f.exists() ? (f.length() / 1048576L) + "MB" : "파일 없음") + ")"
                + " · " + (meta.nineChannel ? "9채널" : "4채널")
                + " · sha=" + (meta.sha256.isEmpty() ? "미핀" : "핀")
                + " · 출처 " + meta.source
                + " · 스레드 " + nativeThreads(context)
                + "(기본" + RefRepaint.NATIVE_THREADS_DEFAULT
                + "·A/B image_native_threads·코어"
                + Runtime.getRuntime().availableProcessors() + ")"
                + " · " + nativeOptionStatus()
                + (lastModelReused ? " · 모델 재사용"
                        : lastModelLoadMs >= 0
                                ? " · 모델 로드 " + Math.round(lastModelLoadMs / 1000.0) + "초"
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
    private static volatile String lastGenDelta = "";
    private static volatile float lastBandRevPct = 0f;

    private static boolean isClothingPrompt(String prompt) {
        if (prompt == null) return false;
        String l = prompt.toLowerCase(java.util.Locale.ROOT);
        return l.contains("dress") || l.contains("outfit") || l.contains("clothes")
                || l.contains("lingerie") || l.contains("cleavage") || l.contains("neckline")
                || l.contains("bodice") || l.contains("top") || prompt.contains("옷")
                || prompt.contains("의상") || prompt.contains("드레스");
    }

    /** 109 지표: 최종 결과에서 머리카락 영역이 원본과 얼마나 달라졌는지. */
    private static String genDeltaHair(Bitmap source, Bitmap result) {
        try {
            if (!lastAutoSegUsed || lastSegmentation == null
                    || lastSegmentation.hairMask == null) return "";
            Bitmap hm = lastSegmentation.hairMask;
            int w = Math.min(256, source.getWidth());
            int h = Math.max(1, Math.round(source.getHeight() * (float) w / source.getWidth()));
            Bitmap ss = Bitmap.createScaledBitmap(source, w, h, true);
            Bitmap rr = Bitmap.createScaledBitmap(result, w, h, true);
            Bitmap mm = Bitmap.createScaledBitmap(hm, w, h, true);
            int[] sp = new int[w*h], rp = new int[w*h], mp = new int[w*h];
            ss.getPixels(sp,0,w,0,0,w,h); rr.getPixels(rp,0,w,0,0,w,h); mm.getPixels(mp,0,w,0,0,w,h);
            double sum=0; long n=0;
            for (int i=0;i<sp.length;i++) {
                int v=mp[i];
                if (Math.max((v>>16)&0xFF,Math.max((v>>8)&0xFF,v&0xFF))<=32) continue;
                sum += (Math.abs(((rp[i]>>16)&0xFF)-((sp[i]>>16)&0xFF))
                      + Math.abs(((rp[i]>>8)&0xFF)-((sp[i]>>8)&0xFF))
                      + Math.abs((rp[i]&0xFF)-(sp[i]&0xFF)))/3.0;
                n++;
            }
            // 111(피클) 지표: chestDark%(쐐기 결과 휘도<100), sleeveΔ(소매 띠 옷 변화량)
            double chestDark = 0, vSkin = 0, sleeveDelta = 0, cleavDip = 0, vOpen = 0, lowerSkin = 0;
            try {
                float[] wg = lastSegmentation.wedge;
                float[] fb = lastSegmentation.faceBoxFor(source.getWidth(), source.getHeight());
                float jaw = lastSegmentation.jawYFor(source.getWidth(), source.getHeight());
                Bitmap cm = lastSegmentation.clothesMask == null ? null
                        : Bitmap.createScaledBitmap(lastSegmentation.clothesMask, w, h, true);
                int[] cp = new int[w*h];
                if (cm != null) cm.getPixels(cp,0,w,0,0,w,h);
                long darkN=0, skinN=0, wedgeN=0, sleeveN=0, cleavCN=0, cleavSN=0, vUpN=0, vDownN=0, lowerN=0, lowerSkinN=0; double sleeveSum=0, cleavCSum=0, cleavSSum=0, vUpSum=0, vDownSum=0;
                float faceCx = fb[0] + fb[2]/2f;
                for (int y=0;y<h;y++) {
                    float ny=(y+0.5f)/h;
                    float t = wg[2]>wg[1] ? (ny-wg[1])/(wg[2]-wg[1]) : 0f;
                    float half = wg[3] + (wg[4]-wg[3])*t;
                    for (int x=0;x<w;x++) {
                        float nx=(x+0.5f)/w; int i=y*w+x;
                        if (ny>=wg[1] && ny<=wg[2] && Math.abs(nx-wg[0])<=half) {
                            wedgeN++;
                            int rp2=rp[i];
                            int lum=(((rp2>>16)&0xFF)*77+((rp2>>8)&0xFF)*151+(rp2&0xFF)*28)>>8;
                            if (lum<100) darkN++;
                            // 168델타 P1④: chestLight(휘도>=200)는 피부
                            // 휘도가 보통 그 아래라 도달 불가였다. 쐐기 안
                            // 피부 비율 V피부%로 교체한다.
                            if (RefRepaint.isSkinLikePixel(rp2)) skinN++;
                        }
                        float adxFace = fb[2]>0 ? Math.abs(nx-faceCx)/fb[2] : 99f;
                        int cv=cp[i];
                        boolean isClothes = Math.max((cv>>16)&0xFF,Math.max((cv>>8)&0xFF,cv&0xFF))>32;
                        if (isClothes && ny>=jaw+0.08f && ny<=jaw+0.22f && adxFace>=0.85f && adxFace<=1.35f) {
                            sleeveSum += (Math.abs(((rp[i]>>16)&0xFF)-((sp[i]>>16)&0xFF))
                                  + Math.abs(((rp[i]>>8)&0xFF)-((sp[i]>>8)&0xFF))
                                  + Math.abs((rp[i]&0xFF)-(sp[i]&0xFF)))/3.0;
                            sleeveN++;
                        }
                        // 112(피클) cleavDip: 중심 열 휘도 C vs 좌우 S, S/C>=1.15면 골이 모인 것
                        boolean centerCol = Math.abs(nx-wg[0]) <= 3.0f/Math.max(1,source.getWidth());
                        if (ny>=jaw+0.12f && ny<=jaw+0.22f) {
                            int rp3=rp[i];
                            int lum3=(((rp3>>16)&0xFF)*77+((rp3>>8)&0xFF)*151+(rp3&0xFF)*28)>>8;
                            if (centerCol) { cleavCSum+=lum3; cleavCN++; vUpSum+=lum3; vUpN++; }
                            else if (adxFace>=0.10f && adxFace<=0.20f) { cleavSSum+=lum3; cleavSN++; }
                        }
                        // 116(피클 14:19) V개방: 중심 열 위쪽(jaw+0.12~0.22)이
                        // 아래쪽(jaw+0.30~0.38)보다 밝으면 V넥이 열린 것.
                        // vOpen>=1.2가 합격선. cleavDip만으로는 검은 옷이
                        // 남아 있어도 골 그림자만으로 합격이 나올 수 있다.
                        // 170 하단피부%: 허리 구간(jaw+0.38~0.62) 몸통
                        // 중앙에서 원래 옷이던 자리가 피부로 바뀐 비율.
                        // 169 크롭탑·배 노출이 V 지표만으로 통과했다.
                        if (isClothes && ny>=jaw+0.38f && ny<=jaw+0.62f
                                && adxFace<=0.85f) {
                            lowerN++;
                            if (RefRepaint.isSkinLikePixel(rp[i])) lowerSkinN++;
                        }
                        if (centerCol && ny>=jaw+0.30f && ny<=jaw+0.38f) {
                            int rp4=rp[i];
                            int lum4=(((rp4>>16)&0xFF)*77+((rp4>>8)&0xFF)*151+(rp4&0xFF)*28)>>8;
                            vDownSum+=lum4; vDownN++;
                        }
                    }
                }
                chestDark = wedgeN==0?0:darkN*100.0/wedgeN;
                vSkin = wedgeN==0?0:skinN*100.0/wedgeN;
                sleeveDelta = sleeveN==0?0:sleeveSum/sleeveN;
                cleavDip = (cleavCN==0||cleavSN==0||cleavCSum<=0)?0:(cleavSSum/cleavSN)/(cleavCSum/cleavCN);
                vOpen = (vUpN==0||vDownN==0||vDownSum<=0)?0:(vUpSum/vUpN)/(vDownSum/vDownN);
                lowerSkin = lowerN==0?0:lowerSkinN*100.0/lowerN;
            } catch (Throwable ignored) {}
            return String.format(java.util.Locale.US,
                    " · bandRev%%=%.1f · genΔ머리=%.1f · chestDark%%=%.1f · V피부%%=%.1f · 하단피부%%=%.1f · sleeveΔ=%.1f · cleavDip=%.2f · vOpen=%.2f",
                    lastBandRevPct, n==0?0:sum/n, chestDark, vSkin, lowerSkin, sleeveDelta, cleavDip, vOpen);
        } catch (Throwable e) { return ""; }
    }

    /**
     * 114 진단: 프롬프트·네거티브 토큰 추정과 참고 옷 사진 프리픽스 여부.
     * 112 실패가 네거티브 77토큰 절단이었는데 앱이 그걸 몰랐던 게 문제였다.
     * 참고 사진 색 프리픽스(exampleDesc)가 프롬프트 앞에 붙었는지도 남긴다.
     */
    private static String tokenDiag(String prompt, String negativePrompt) {
        String example = (lastExampleDesc == null || lastExampleDesc.trim().isEmpty())
                ? "없음" : lastExampleDesc.trim().replace(' ', '_');
        // 154(피클): 토큰 수만으로는 경로 재구성이 안 돼 prompt 앞 120자·lookId·keepFace를 남긴다.
        String p120 = prompt == null ? "" : prompt.trim();
        if (p120.length() > 120) p120 = p120.substring(0, 120);
        // 164: stripe 토큰이 프롬프트/example 어디에서 왔는지 구분한다.
        String promptLower = prompt == null ? ""
                : prompt.toLowerCase(java.util.Locale.ROOT);
        // 168: 트림·소매줄·흰단추·레이스브라 토큰이 실제로 나갔는지 분리 표기.
        String stripeDiag = " · stripeTok="
                + ((promptLower.contains("stripe")
                        || promptLower.contains("trim lines")) ? 1 : 0)
                + "·cuffStripeTok="
                + (promptLower.contains("three black stripes") ? 1 : 0)
                + "·whiteBtnTok="
                + (promptLower.contains("white buttons") ? 1 : 0)
                + "·laceBraTok="
                + (promptLower.contains("lace") ? 1 : 0)
                + "·exampleStripe="
                + (lastExampleDesc != null
                        && lastExampleDesc.toLowerCase(java.util.Locale.ROOT)
                                .contains("stripe") ? 1 : 0)
                + (lastRefHairProtectPct >= 0
                        ? String.format(java.util.Locale.US,
                                "·hairProtect%%=%.1f", lastRefHairProtectPct)
                        : "")
                + (lastRefMaskShrinkPct >= 0
                        ? String.format(java.util.Locale.US,
                                "·maskShrink%%=%.1f", lastRefMaskShrinkPct)
                        : "")
                + lastCompositeDiag + lastStepSecDiag;
        return " · " + RefWear.diagnostic(lastRefButton178, lastReferenceAsIs, lastExampleDesc)
                + String.format(java.util.Locale.US,
                " · promptTok≈%d · negTok≈%d · example=%s · lookId=%s · keepFace=%s"
                        + " · wristCloth=%.2f · trimB=%.2f · armFill%%=%.1f · armHairSkip%%=%.1f"
                        + " · collarBandOpen%%=%.1f · shoulderBandOpen%%=%.1f · armOpen%%=%.1f"
                        + " · colorFrom=%s · promptFull=[%s] · negFull=[%s]",
                ImagePromptTranslator.estimateTokens(prompt),
                ImagePromptTranslator.estimateTokens(negativePrompt), example,
                lastLookId == null || lastLookId.isEmpty() ? "없음" : lastLookId,
                lastKeepFace ? "1" : "0", lastRefWristClothRatio, lastRefTrimBoundary,
                lastRefArmFillPct, lastRefArmHairSkipPct,
                lastCollarBandOpenPct, lastShoulderBandOpenPct, lastArmOpenPct,
                RefDeepVPass.garmentColor(prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT))
                        + lastRepaintDiag
                        + (ExampleClothing.lastExampleDiag.isEmpty() ? ""
                                : " · " + ExampleClothing.lastExampleDiag),
                (prompt == null ? "" : prompt.trim().replace('\n', ' ')),
                (negativePrompt == null ? "" : negativePrompt.trim().replace('\n', ' ')))
                + stripeDiag + lastSeedDiag + lastStageDiag;
    }

    /** 105 진단: 마스크 안 |생성-원본| 평균을 세로 중앙 기준 위/아래로. */
    private static String genDelta(Bitmap source, Bitmap generated, Bitmap mask) {
        try {
            int w = Math.min(256, source.getWidth());
            int h = Math.max(1, Math.round(source.getHeight() * (float) w / source.getWidth()));
            Bitmap s = Bitmap.createScaledBitmap(source, w, h, true);
            Bitmap g = Bitmap.createScaledBitmap(generated, w, h, true);
            Bitmap m = Bitmap.createScaledBitmap(mask, w, h, true);
            int[] sp = new int[w * h], gp = new int[w * h], mp = new int[w * h];
            s.getPixels(sp, 0, w, 0, 0, w, h);
            g.getPixels(gp, 0, w, 0, 0, w, h);
            m.getPixels(mp, 0, w, 0, 0, w, h);
            int top = h, bottom = -1;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int v = mp[y * w + x];
                if (Math.max((v >> 16) & 0xFF, Math.max((v >> 8) & 0xFF, v & 0xFF)) > 32) {
                    top = Math.min(top, y); bottom = Math.max(bottom, y);
                }
            }
            if (bottom < top) return "";
            int mid = (top + bottom) / 2;
            double upSum = 0, dnSum = 0; long upN = 0, dnN = 0;
            for (int y = top; y <= bottom; y++) for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int v = mp[i];
                if (Math.max((v >> 16) & 0xFF, Math.max((v >> 8) & 0xFF, v & 0xFF)) <= 32) continue;
                double d = (Math.abs(((gp[i] >> 16) & 0xFF) - ((sp[i] >> 16) & 0xFF))
                        + Math.abs(((gp[i] >> 8) & 0xFF) - ((sp[i] >> 8) & 0xFF))
                        + Math.abs((gp[i] & 0xFF) - (sp[i] & 0xFF))) / 3.0;
                if (y <= mid) { upSum += d; upN++; } else { dnSum += d; dnN++; }
            }
            return String.format(java.util.Locale.US, " · genΔ상/하=%.1f/%.1f",
                    upN == 0 ? 0 : upSum / upN, dnN == 0 ? 0 : dnSum / dnN);
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 164 스캐폴드 기하(원본 정규화 {중심x, 턱y, 얼굴폭}). 분할 쐐기·
     * faceBox·jaw를 우선하고, 없으면 얼굴 검출 대체값을 쓴다.
     * 둘 다 못 구하면 null(단색 중화 폴백).
     */
    private static float[] scaffoldGeometry(Bitmap src) {
        try {
            if (src == null) return null;
            int w = src.getWidth(), h = src.getHeight();
            float cx, jaw, faceW;
            if (lastAutoSegUsed && lastSegmentation != null
                    && lastSegmentation.wedge != null) {
                float[] fb = lastSegmentation.faceBoxFor(w, h);
                if (fb == null || fb.length < 3) return null;
                // 173: wedge는 트림 좌표계라 전체 프레임에서는 중심이
                // 어긋난다(172 마감 줄이 가슴 중앙·머리카락에 그어진
                // 원인 중 하나). 같은 좌표계의 얼굴 박스 중심을 쓴다.
                cx = fb[0] + fb[2] / 2f;
                jaw = lastSegmentation.jawYFor(w, h);
                faceW = fb[2];
            } else {
                float[] face = detectFace(src);
                if (face == null) return null;
                float fy = faceFy(face[2], w, h);
                cx = face[0];
                jaw = jawY(face[1], fy);
                faceW = face[2] * 1.84f; // maskDiag faceBox 근사와 같은 환산
            }
            if (faceW < 0.05f || faceW > 0.60f || cx < 0.05f || cx > 0.95f
                    || jaw < -0.10f || jaw > 0.85f) return null;
            return new float[]{cx, jaw, faceW};
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 163/164: init 사본의 마스크 안쪽을 중화해 돌려준다. 실패하면 원본.
     * geom은 이 init 좌표계의 {중심x, 턱y, 얼굴폭} 정규화값이며,
     * 있으면 단색 대신 레이아웃 스캐폴드(RefRepaint.scaffold)를 칠하고,
     * 없으면 기존 단색 중화로 폴백한다. 진단에 구역별 비율을 남긴다.
     */
    private static Bitmap neutralizeInit(Bitmap init, Bitmap mask, String prompt,
                                         float[] geom) {
        return neutralizeInit(init, mask, prompt, geom, null, false, -1);
    }

    /**
     * 168델타: clothes(init와 같은 크기 옷 마스크)가 있으면 전완존
     * 피부 칠을 옷 실루엣 안쪽으로 제한한다(P0①). pass2=true면
     * 1패스와 같은 스캐폴드를 pass2 init에도 적용한다(P1⑤): 옷 tint
     * 통일·V 피부 쐐기 음영·플래킷/트림/단추 씨앗을 같은 기하로 다시
     * 심어, 닫힌 셔츠 init이 그대로 재생성되는 구조를 끊는다. 반소매
     * 전완존은 넥라인 띠 밖이라 pass2에서는 칠하지 않는다.
     * skinOverride>=0이면 피부 샘플 대신 그 색을 쓴다(pass2 샘플 재사용).
     */
    private static Bitmap neutralizeInit(Bitmap init, Bitmap mask, String prompt,
                                         float[] geom, Bitmap clothes,
                                         boolean pass2, int skinOverride) {
        try {
            if (init == null || mask == null
                    || init.getWidth() != mask.getWidth()
                    || init.getHeight() != mask.getHeight()) return init;
            int w = init.getWidth(), h = init.getHeight();
            int[] initPx = new int[w * h];
            int[] maskPx = new int[w * h];
            init.getPixels(initPx, 0, w, 0, 0, w, h);
            mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            // 198: scaffold 단계 전후 계측용 스냅샷(기기 내부 비교만).
            int[] beforePx198 = initPx.clone();
            long scaffoldT0198 = System.currentTimeMillis();
            int[] clothesPx = null;
            if (clothes != null && clothes.getWidth() == w
                    && clothes.getHeight() == h) {
                clothesPx = new int[w * h];
                clothes.getPixels(clothesPx, 0, w, 0, 0, w, h);
            }
            int fill = RefRepaint.fillColorFor(prompt);
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            long[] counts = null;
            int[] skin = null;
            if (geom != null && geom.length >= 3) {
                skin = skinOverride >= 0
                        ? new int[]{skinOverride, 999}
                        : RefRepaint.sampleSkin(initPx, maskPx, w, h,
                                geom[0], geom[1], geom[2]);
                counts = RefRepaint.scaffold(initPx, maskPx, w, h, fill,
                        skin[0], geom[0], geom[1], geom[2],
                        !pass2 && RefDeepVPass.isShortSleeves(lower),
                        lower.contains("deep plunging")
                                || lower.contains("visible cleavage"),
                        lower.contains("shirt") || lower.contains("buttons")
                                || lower.contains("placket"),
                        // 168: 프롬프트에 실제로 있는 디테일만 init에 씨앗으로 칠한다.
                        // 171: 문구가 "trim lines"라 stripe 검사에 안 걸려
                        // 170 트림 씨앗이 아예 안 칠해졌다. 두 표기 모두.
                        lower.contains("stripe") || lower.contains("trim lines"),
                        lower.contains("white buttons"),
                        lower.contains("lace bra") || lower.contains("lace trim")
                                || lower.contains("lace edge")
                                || lower.contains("lace neckline"),
                        clothesPx, pass2 && lastPass2Wide && !fallback181(),
                        lower.contains("three black stripes"),
                        fallback181());
                // 전부 피부라 바꾼 픽셀이 0이어도 스캐폴드는 성공이다.
                if (counts[0] == 0 && (counts.length < 5 || counts[4] == 0)) {
                    counts = null;
                }
            }
            long changed;
            if (counts != null) {
                changed = counts[0];
                long skinKept = counts.length > 4 ? counts[4] : 0;
                long tinted = counts.length > 5 ? counts[5] : 0;
                long forearmBlocked = counts.length > 6 ? counts[6] : 0;
                String diag = String.format(java.util.Locale.US,
                        " · scaffoldFill=#%06X(%.1f%%)·V피부%.1f%%·전완피부%.1f%%"
                                + "·전완차단%.1f%%·플래킷%.2f%%·옷tint%.1f%%·피부유지%.1f%%"
                                + "·피부#%06X(%s)·geom=%.2f/%.2f/%.2f",
                        fill & 0xFFFFFF, changed * 100.0 / Math.max(1, w * h),
                        counts[1] * 100.0 / Math.max(1, changed),
                        counts[2] * 100.0 / Math.max(1, changed),
                        forearmBlocked * 100.0
                                / Math.max(1, changed + forearmBlocked),
                        counts[3] * 100.0 / Math.max(1, changed),
                        tinted * 100.0 / Math.max(1, changed),
                        skinKept * 100.0 / Math.max(1, changed + skinKept),
                        skin[0] & 0xFFFFFF,
                        skin[1] >= 20 ? "샘플" + skin[1] : "기본값",
                        geom[0], geom[1], geom[2]);
                if (pass2) {
                    lastPass2ScaffoldDiag = "·p2스캐폴드(V피부"
                            + String.format(java.util.Locale.US, "%.1f",
                                    counts[1] * 100.0 / Math.max(1, changed))
                            + "%·옷tint"
                            + String.format(java.util.Locale.US, "%.1f",
                                    tinted * 100.0 / Math.max(1, changed))
                            + "%)";
                } else {
                    lastRepaintDiag = diag + lastRepaintDiag;
                }
            } else if (pass2) {
                // 168델타: pass2 스캐폴드 실패 시 띠 전체를 옷색으로
                // 중화하면 V가 사라진다. 1패스 합성본 그대로 둔다.
                return init;
            } else {
                changed = RefRepaint.neutralize(initPx, maskPx, fill);
                if (changed == 0) return init;
                lastRepaintDiag = String.format(java.util.Locale.US,
                        " · repaintFill=#%06X(%.1f%%,스캐폴드폴백)",
                        fill & 0xFFFFFF,
                        changed * 100.0 / Math.max(1, w * h)) + lastRepaintDiag;
            }
            try {
                lastPostDiag198 = lastPostDiag198 + " · post198:"
                        + PostDiag198.format(
                                pass2 ? "scaffoldFillP2" : "scaffoldFill",
                                PostDiag198.compare(beforePx198, initPx,
                                        maskPx, w, h),
                                Math.max(0L, System.currentTimeMillis()
                                        - scaffoldT0198));
            } catch (Throwable ignored) {}
            return Bitmap.createBitmap(initPx, w, h, Bitmap.Config.ARGB_8888);
        } catch (Throwable e) {
            return init;
        }
    }

    /** 198: 단계 전후 픽셀을 기기 내부에서만 비교해 숫자만 남긴다. */
    private static Bitmap diagStage198(String stage, Bitmap before,
                                       Bitmap mask, boolean post,
                                       java.util.function.Supplier<Bitmap> run) {
        int[] beforePx = null;
        int[] maskPx = null;
        int w = 0, h = 0;
        try {
            if (before != null && mask != null
                    && before.getWidth() == mask.getWidth()
                    && before.getHeight() == mask.getHeight()) {
                w = before.getWidth(); h = before.getHeight();
                beforePx = new int[w * h];
                maskPx = new int[w * h];
                before.getPixels(beforePx, 0, w, 0, 0, w, h);
                mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            }
        } catch (Throwable ignored) { beforePx = null; }
        long t0 = System.currentTimeMillis();
        Bitmap out = run.get();
        long ms = Math.max(0L, System.currentTimeMillis() - t0);
        if (post) postMs198 += ms;
        try {
            PostDiag198.Metrics m = null;
            if (beforePx != null && out != null
                    && out.getWidth() == w && out.getHeight() == h) {
                int[] afterPx = new int[w * h];
                out.getPixels(afterPx, 0, w, 0, 0, w, h);
                m = PostDiag198.compare(beforePx, afterPx, maskPx, w, h);
            }
            lastPostDiag198 = lastPostDiag198 + " · post198:"
                    + PostDiag198.format(stage, m, ms);
        } catch (Throwable ignored) {}
        return out;
    }

    /** 198: 후처리 순서·동작은 그대로, 단계별 계측만 감싼다. */
    private static Bitmap applyPost198(Bitmap composited, Bitmap src,
                                       Bitmap mask, String prompt) {
        final Bitmap b0 = composited;
        composited = diagStage198("lowerGuard175", b0, mask, true,
                () -> applyLowerSkinGuard(b0, src));
        final Bitmap b1 = composited;
        composited = diagStage198("upperGuard176", b1, mask, true,
                () -> applyUpperDarkGuard(b1, src, mask, prompt));
        final Bitmap b2 = composited;
        composited = diagStage198("colorGuard177", b2, mask, true,
                () -> applyColorGuard(b2, src, mask, prompt));
        if (lastReferenceAsIs) {
            final Bitmap b3 = composited;
            composited = diagStage198("finish173", b3, mask, true,
                    () -> finishReferenceDetails(b3, src, mask, prompt));
        }
        final Bitmap b4 = composited;
        composited = diagStage198("propGuard181", b4, mask, true,
                () -> applyPropGuard181(b4, src, mask, prompt));
        return composited;
    }

    /** 198: 패스별 호출·시간 + 후처리 총시간 한 줄. */
    private static String passDiag198() {
        return String.format(java.util.Locale.US,
                " · pass198[p1호출%d·%.1f초·p2호출%d·%.1f초·후처리%dms]",
                pass1Calls198, pass1Ms198 / 1000.0,
                pass2Calls198, pass2Ms198 / 1000.0, postMs198);
    }

    /**
     * 175: 하단피부 안전장치. 채택 규칙은 V피부·chestDark·cleavDip만
     * 봐서 하단피부 53.1 지표미달 판이 그대로 나갔다(174). 최종 합성
     * 뒤 하단피부%를 재고 임계(12%) 이상이면 허리 아래 중앙을 원본으로
     * 되돌려 하반신 생성을 내보내지 않는다. 참고 모드에서만 건다
     * (명시 하의 지시 경로를 막지 않기 위해).
     */
    private static Bitmap applyLowerSkinGuard(Bitmap composited, Bitmap src) {
        lastLowerGuardDiag = "";
        try {
            if (!lastReferenceAsIs || composited == null || src == null
                    || composited.getWidth() != src.getWidth()
                    || composited.getHeight() != src.getHeight()) {
                return composited;
            }
            double lower = metricDouble(genDeltaHair(src, composited),
                    "하단피부%=");
            if (Double.isNaN(lower)) {
                lastLowerGuardDiag = " · lowerGuard175=측정불가";
                return composited;
            }
            if (lower < RefRepaint.LOWER_SKIN_LIMIT) {
                lastLowerGuardDiag = String.format(java.util.Locale.US,
                        " · lowerGuard175=off(하단피부%.1f)", lower);
                return composited;
            }
            float[] geom = scaffoldGeometry(src);
            if (geom == null) {
                lastLowerGuardDiag = String.format(java.util.Locale.US,
                        " · lowerGuard175=기하없음(하단피부%.1f)", lower);
                return composited;
            }
            int w = composited.getWidth(), h = composited.getHeight();
            int[] srcPx = new int[w * h];
            int[] outPx = new int[w * h];
            src.getPixels(srcPx, 0, w, 0, 0, w, h);
            composited.getPixels(outPx, 0, w, 0, 0, w, h);
            long restored = RefRepaint.restoreLowerZone(srcPx, outPx, w, h,
                    geom[1], geom[0], geom[2]);
            if (restored == 0) {
                lastLowerGuardDiag = String.format(java.util.Locale.US,
                        " · lowerGuard175=복원0(하단피부%.1f)", lower);
                return composited;
            }
            Bitmap out = Bitmap.createBitmap(outPx, w, h,
                    Bitmap.Config.ARGB_8888);
            double after = metricDouble(genDeltaHair(src, out), "하단피부%=");
            lastLowerGuardDiag = String.format(java.util.Locale.US,
                    " · lowerGuard175=복원%dpx(하단피부%.1f→%.1f)",
                    restored, lower, after);
            recycleIfOther(composited, out);
            return out;
        } catch (Throwable e) {
            return composited;
        }
    }

    /**
     * 176: 상단 검은 영역 강제 회색화 적용. 175는 회색 셔츠·불투명·
     * 시스루 차단 토큰이 다 있었는데도 상단이 검은 브라형+레이스
     * 소매로 나왔다. 마감(finish) 전에 상단 몸통 검은 픽셀을
     * 결정적으로 회색 천으로 되칠하고, 반소매 끝 아래 검은 소매는
     * 피부로 끊는다(RefRepaint.repaintUpperDark). 참고 모드에서만.
     */
    private static Bitmap applyUpperDarkGuard(Bitmap composited, Bitmap src,
                                              Bitmap mask, String prompt) {
        lastUpperGuardDiag = "";
        try {
            if (!lastReferenceAsIs || composited == null || mask == null
                    || composited.getWidth() != mask.getWidth()
                    || composited.getHeight() != mask.getHeight()) {
                return composited;
            }
            float[] geom = scaffoldGeometry(src);
            if (geom == null) {
                lastUpperGuardDiag = " · upperGuard176=기하없음";
                return composited;
            }
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            int w = composited.getWidth(), h = composited.getHeight();
            int[] px = new int[w * h];
            int[] maskPx = new int[w * h];
            composited.getPixels(px, 0, w, 0, 0, w, h);
            mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            int[] clothesPx = null;
            int[] hairPx = null;
            if (lastSegmentation != null) {
                if (lastSegmentation.clothesMask != null
                        && lastSegmentation.clothesMask.getWidth() == w
                        && lastSegmentation.clothesMask.getHeight() == h) {
                    clothesPx = new int[w * h];
                    lastSegmentation.clothesMask.getPixels(
                            clothesPx, 0, w, 0, 0, w, h);
                }
                if (lastSegmentation.hairMask != null
                        && lastSegmentation.hairMask.getWidth() == w
                        && lastSegmentation.hairMask.getHeight() == h) {
                    hairPx = new int[w * h];
                    lastSegmentation.hairMask.getPixels(
                            hairPx, 0, w, 0, 0, w, h);
                }
            }
            int[] skin = RefRepaint.sampleSkin(px, maskPx, w, h,
                    geom[0], geom[1], geom[2]);
            long[] counts = RefRepaint.repaintUpperDark(px, maskPx,
                    clothesPx, hairPx, w, h, geom[0], geom[1], geom[2],
                    RefRepaint.fillColorFor(prompt), skin[0],
                    RefDeepVPass.isShortSleeves(lower), fallback181());
            lastUpperGuardDiag = String.format(java.util.Locale.US,
                    " · upperGuard176[회색%d·피부%d·검은비율%.1f%%%s]",
                    counts[0], counts[1], counts[2] / 10.0,
                    fallback181() ? "·fallback181약하게" : "");
            if (counts[0] + counts[1] == 0) return composited;
            Bitmap out = Bitmap.createBitmap(px, w, h,
                    Bitmap.Config.ARGB_8888);
            recycleIfOther(composited, out);
            return out;
        } catch (Throwable e) {
            return composited;
        }
    }

    /**
     * 177: 흰 셔츠 색 가드 적용. 참고 모드에서 프롬프트 옷 색이
     * 회색 가족일 때만, 마감 전에 옷 중앙휘도를 재서 흰색으로
     * 끌어올려진 판을 밝은 회색으로 되돌린다
     * (RefRepaint.repaintWhiteShirtToLightGray).
     */
    private static Bitmap applyColorGuard(Bitmap composited, Bitmap src,
                                          Bitmap mask, String prompt) {
        lastColorGuardDiag = "";
        try {
            if (!lastReferenceAsIs || composited == null || mask == null
                    || composited.getWidth() != mask.getWidth()
                    || composited.getHeight() != mask.getHeight()) {
                return composited;
            }
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            String color = RefDeepVPass.garmentColor(lower);
            if (!color.contains("gray") && !color.contains("grey")
                    && !color.contains("charcoal")) {
                return composited;
            }
            float[] geom = scaffoldGeometry(src);
            if (geom == null) {
                lastColorGuardDiag = " · colorGuard177=기하없음";
                return composited;
            }
            int w = composited.getWidth(), h = composited.getHeight();
            int[] px = new int[w * h];
            int[] maskPx = new int[w * h];
            composited.getPixels(px, 0, w, 0, 0, w, h);
            mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            int[] clothesPx = null;
            int[] hairPx = null;
            if (lastSegmentation != null) {
                if (lastSegmentation.clothesMask != null
                        && lastSegmentation.clothesMask.getWidth() == w
                        && lastSegmentation.clothesMask.getHeight() == h) {
                    clothesPx = new int[w * h];
                    lastSegmentation.clothesMask.getPixels(
                            clothesPx, 0, w, 0, 0, w, h);
                }
                if (lastSegmentation.hairMask != null
                        && lastSegmentation.hairMask.getWidth() == w
                        && lastSegmentation.hairMask.getHeight() == h) {
                    hairPx = new int[w * h];
                    lastSegmentation.hairMask.getPixels(
                            hairPx, 0, w, 0, 0, w, h);
                }
            }
            long[] counts = RefRepaint.repaintWhiteShirtToLightGray(
                    px, maskPx, clothesPx, hairPx, w, h,
                    geom[0], geom[1], geom[2]);
            lastColorGuardDiag = String.format(java.util.Locale.US,
                    " · colorGuard177[%s·칠%d·중앙휘도%d→%d"
                            + "·흰색비율%.1f→%.1f%%·파랑비율%.1f→%.1f%%]",
                    counts[0] > 0 ? "발동" : "미발동", counts[0],
                    counts[1], counts[2], counts[3] / 10.0,
                    counts[4] / 10.0,
                    counts.length > 6 ? counts[6] / 10.0 : -1,
                    counts.length > 7 ? counts[7] / 10.0 : -1);
            if (counts[0] == 0) return composited;
            Bitmap out = Bitmap.createBitmap(px, w, h,
                    Bitmap.Config.ARGB_8888);
            recycleIfOther(composited, out);
            return out;
        } catch (Throwable e) {
            return composited;
        }
    }

    /** 181: finish 건너뜀 비트를 사람이 읽는 사유로 푼다. */
    private static String skipReason181(long skip) {
        if (skip == 0) return "";
        StringBuilder b = new StringBuilder("·건너뜀사유:");
        boolean first = true;
        if ((skip & 1) != 0) { b.append("옷색표본부족"); first = false; }
        if ((skip & 2) != 0) { if (!first) b.append('+'); b.append("중심폴백"); first = false; }
        if ((skip & 4) != 0) { if (!first) b.append('+'); b.append("트림연속성부족"); first = false; }
        if ((skip & 8) != 0) { if (!first) b.append('+'); b.append("소매밴드미탐지"); first = false; }
        if ((skip & 16) != 0) { if (!first) b.append('+'); b.append("레이스행부족"); }
        return b.toString();
    }

    /**
     * 181: fallback 구도 소품·손·전완 원본 복원 적용. 마감 뒤
     * 마지막에 걸어 finish가 컵·손 위에 칠한 것도 되돌린다.
     * 회색 옷 참고 모드에서만(고채도 원본=소품 판정 전제).
     */
    private static Bitmap applyPropGuard181(Bitmap composited, Bitmap src,
                                            Bitmap mask, String prompt) {
        lastPropGuardDiag = "";
        try {
            if (!lastReferenceAsIs || !fallback181()
                    || composited == null || src == null || mask == null
                    || composited.getWidth() != src.getWidth()
                    || composited.getHeight() != src.getHeight()
                    || composited.getWidth() != mask.getWidth()
                    || composited.getHeight() != mask.getHeight()) {
                return composited;
            }
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            String color = RefDeepVPass.garmentColor(lower);
            if (!color.contains("gray") && !color.contains("grey")
                    && !color.contains("charcoal")) {
                return composited;
            }
            float[] geom = scaffoldGeometry(src);
            if (geom == null) return composited;
            int w = composited.getWidth(), h = composited.getHeight();
            int[] srcPx = new int[w * h];
            int[] outPx = new int[w * h];
            int[] maskPx = new int[w * h];
            src.getPixels(srcPx, 0, w, 0, 0, w, h);
            composited.getPixels(outPx, 0, w, 0, 0, w, h);
            mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            long restored = RefRepaint.restoreProps181(srcPx, outPx,
                    maskPx, w, h, geom[0], geom[1], geom[2]);
            lastPropGuardDiag = String.format(java.util.Locale.US,
                    " · propGuard181[복원%dpx]", restored);
            if (restored == 0) return composited;
            Bitmap out = Bitmap.createBitmap(outPx, w, h,
                    Bitmap.Config.ARGB_8888);
            recycleIfOther(composited, out);
            return out;
        } catch (Throwable e) {
            return composited;
        }
    }

    /**
     * 172: 참고 모드 디테일 마감 적용. 프롬프트에 실제로 있는 디테일만
     * 입히고, 기하를 못 구하면 원본 그대로 돌려준다.
     */
    private static Bitmap finishReferenceDetails(Bitmap composited, Bitmap src,
                                                 Bitmap mask, String prompt) {
        lastFinishDiag = "";
        try {
            if (composited == null || mask == null
                    || composited.getWidth() != mask.getWidth()
                    || composited.getHeight() != mask.getHeight()) {
                return composited;
            }
            float[] geom = scaffoldGeometry(src);
            if (geom == null) return composited;
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            boolean trim = lower.contains("trim lines")
                    || lower.contains("stripe trim");
            boolean buttons = lower.contains("white buttons");
            boolean cuff = lower.contains("three black stripes");
            boolean lace = lower.contains("lace bra")
                    || lower.contains("lace neckline")
                    || lower.contains("lace edge");
            if (!trim && !buttons && !cuff && !lace) return composited;
            int w = composited.getWidth(), h = composited.getHeight();
            int[] px = new int[w * h];
            int[] maskPx = new int[w * h];
            composited.getPixels(px, 0, w, 0, 0, w, h);
            mask.getPixels(maskPx, 0, w, 0, 0, w, h);
            // 173: 세그 옷/머리카락 마스크를 마감 허용 구역으로 강제한다.
            int[] clothesPx = null;
            int[] hairPx = null;
            if (lastSegmentation != null) {
                if (lastSegmentation.clothesMask != null
                        && lastSegmentation.clothesMask.getWidth() == w
                        && lastSegmentation.clothesMask.getHeight() == h) {
                    clothesPx = new int[w * h];
                    lastSegmentation.clothesMask.getPixels(
                            clothesPx, 0, w, 0, 0, w, h);
                }
                if (lastSegmentation.hairMask != null
                        && lastSegmentation.hairMask.getWidth() == w
                        && lastSegmentation.hairMask.getHeight() == h) {
                    hairPx = new int[w * h];
                    lastSegmentation.hairMask.getPixels(
                            hairPx, 0, w, 0, 0, w, h);
                }
            }
            long[] counts = RefRepaint.finishDetails(px, maskPx,
                    clothesPx, hairPx, w, h,
                    geom[0], geom[1], geom[2], trim, buttons, cuff, lace,
                    fallback181());
            lastFinishDiag = String.format(java.util.Locale.US,
                    " · finish173[트림%d·단추%d·소매줄%d·레이스%d"
                            + "·중심이동%dpx·건너뜀%d·옷휘도%d"
                            + "·중심출처%d·소매출처%d·레이스행%d"
                            + "·중심제한%d·강도180 a%d/%d·레이스%dpx]",
                    counts[0], counts[1], counts[2], counts[3], counts[4],
                    counts.length > 5 ? counts[5] : -1,
                    counts.length > 6 ? counts[6] : -1,
                    counts.length > 7 ? counts[7] : -1,
                    counts.length > 8 ? counts[8] : -1,
                    counts.length > 9 ? counts[9] : -1,
                    counts.length > 10 ? counts[10] : -1,
                    counts.length > 11 ? counts[11] : -1,
                    counts.length > 12 ? counts[12] : -1,
                    counts.length > 13 ? counts[13] : -1)
                    + skipReason181(counts.length > 5 ? counts[5] : 0);
            if (counts[0] + counts[1] + counts[2] + counts[3] == 0) {
                return composited;
            }
            Bitmap out = Bitmap.createBitmap(px, w, h,
                    Bitmap.Config.ARGB_8888);
            recycleIfOther(composited, out);
            return out;
        } catch (Throwable e) {
            return composited;
        }
    }

    /** 164: 단계 시드를 만들고 진단에 남긴다. 고정 시드 구조는 아직 없어
     *  매 판 새 시드지만, 기록이 있어야 판끼리 조건 비교가 된다. */
    private static long nextSeed(boolean secondPass) {
        long seed = System.currentTimeMillis() % 100000000L;
        lastSeedDiag = lastSeedDiag + (lastSeedDiag.isEmpty() ? " · " : "·")
                + (secondPass ? "seedP2=" : "seedP1=") + seed;
        return seed;
    }

    /**
     * 164 단계 지표: 기존 genDeltaHair 지표(V피부/cleavDip/vOpen/
     * chestDark)를 재사용해 p1/p2를 분리 표기한다. 지표 미달이면
     * (cleavDip<1.15 또는 vOpen<1.2) 미달로 표시만 하고 재시도 기준은
     * 기존 genΔ 문턱을 유지한다. 측정 불가면 그 사실을 남긴다.
     */
    private static String stageDiag(String label, Bitmap source, Bitmap result) {
        try {
            String metrics = genDeltaHair(source, result);
            if (metrics == null || metrics.isEmpty()) {
                return " · " + label + "[지표측정불가]";
            }
            // 168델타 P1④: 판정은 V피부%·chestDark% 비율로 한다.
            String vSkin = metricValue(metrics, "V피부%=");
            String chestDark = metricValue(metrics, "chestDark%=");
            String cleavDip = metricValue(metrics, "cleavDip=");
            String vOpen = metricValue(metrics, "vOpen=");
            String lowerSkin = metricValue(metrics, "하단피부%=");
            boolean under = false;
            try {
                double skin = Double.parseDouble(vSkin);
                double dark = Double.parseDouble(chestDark);
                double lower = Double.parseDouble(lowerSkin);
                // 171: cleavDip도 미달 판정에 포함(골 없는 판 통과 금지).
                under = !RefDeepVPass.metricsMeetFull(skin, dark,
                                Double.parseDouble(cleavDip))
                        || lower >= 12.0; // 170 크롭 오판 방지
                if ("p1".equals(label)) {
                    lastP1VSkin = skin;
                    lastP1ChestDark = dark;
                    lastP1CleavDip = Double.parseDouble(cleavDip);
                    lastP1VOpen = Double.parseDouble(vOpen);
                    lastP1LowerSkin = lower;
                }
            } catch (Throwable ignored) {}
            return String.format(java.util.Locale.US,
                    " · %s[V피부%%=%s·chestDark%%=%s·하단피부%%=%s·cleavDip=%s·vOpen=%s%s]",
                    label, vSkin, chestDark, lowerSkin, cleavDip, vOpen,
                    under ? "·지표미달" : "");
        } catch (Throwable e) {
            return " · " + label + "[지표측정불가]";
        }
    }

    private static String metricValue(String metrics, String key) {
        int at = metrics.indexOf(key);
        if (at < 0) return "?";
        int from = at + key.length();
        int to = from;
        while (to < metrics.length()
                && "0123456789.".indexOf(metrics.charAt(to)) >= 0) to++;
        return to > from ? metrics.substring(from, to) : "?";
    }

    private static double metricDouble(String diag, String key) {
        try {
            return Double.parseDouble(metricValue(diag, key));
        } catch (Throwable e) {
            return Double.NaN;
        }
    }

    /**
     * 164 피클 처방: p1 지표가 이미 합격선(vOpen≥1.2·cleavDip≥1.15)이면
     * pass2를 생략한다. 측정 불가(NaN)면 생략하지 않는다.
     */
    public static boolean pass2SkipByMetrics(double vSkinPct,
                                             double chestDarkPct) {
        // 168델타 P1④: V피부>=25·chestDark<50이면 pass2 생략.
        return RefDeepVPass.metricsMeetVSkin(vSkinPct, chestDarkPct);
    }

    /**
     * 164 피클 처방 A/B: pass2 뒤 지표 합(vOpen+cleavDip)이 p1보다
     * 0.05 넘게 나빠지면 p1을 채택한다. 측정 불가면 p2를 유지한다.
     */
    public static boolean pass2WorseThanP1(double p1VOpen, double p1CleavDip,
                                           double p2VOpen, double p2CleavDip) {
        if (Double.isNaN(p1VOpen) || Double.isNaN(p1CleavDip)
                || Double.isNaN(p2VOpen) || Double.isNaN(p2CleavDip)) return false;
        return (p2VOpen + p2CleavDip) < (p1VOpen + p1CleavDip) - 0.05;
    }

    /**
     * 168 pass2 채택: 합격선을 넘거나 지표 합이 p1보다 0.05 이상
     * 좋아질 때만 p2를 채택한다(RefDeepVPass.pass2Adopt).
     * 167까지는 지표 미달 p2가 단추·소매 맞은 p1을 덮었다.
     * lastStageDiag를 완성하고, 채택되지 않은 비트맵은 호출측이 해제한다.
     */
    private static Bitmap choosePass2Result(Bitmap p1, Bitmap p2,
                                            String p1Diag, String p2Diag) {
        // 168델타 P1④: 채택 판정은 V피부%·chestDark% 기준이다.
        double p2VSkin = metricDouble(p2Diag, "V피부%=");
        double p2ChestDark = metricDouble(p2Diag, "chestDark%=");
        boolean adopt = RefDeepVPass.pass2Adopt181(lastP1VSkin,
                lastP1ChestDark, lastP1CleavDip, lastP1VOpen,
                p2VSkin, p2ChestDark,
                metricDouble(p2Diag, "cleavDip="),
                metricDouble(p2Diag, "vOpen="));
        String label;
        if (Double.isNaN(lastP1VSkin) || Double.isNaN(p2VSkin)) {
            label = "·p2채택(지표비교불가)";
        } else {
            label = String.format(java.util.Locale.US,
                    "·%s(V피부%.1f→%.1f·chestDark%.1f→%.1f)",
                    adopt ? "p2채택" : "p2미달→p1채택",
                    lastP1VSkin, p2VSkin, lastP1ChestDark, p2ChestDark);
        }
        lastStageDiag = p1Diag + p2Diag + label;
        return adopt ? p2 : p1;
    }

    /**
     * 168: pass2 실행 + 지표 미달 시 1회 에스컬레이션.
     * 참고 깊은V에서 p2 지표가 합격선(vOpen≥1.2·cleavDip≥1.15)에
     * 못 미치면, 같은 조건 반복이 아니라 V 씨앗을 넓히고 강도를
     * 0.80→0.92로 올려 p1에서 한 번 더 연다. 최종 채택은
     * p1/p2/p2b 중 채택 규칙을 통과한 가장 좋은 쪽이다.
     * 반환 비트맵만 살아 있고 나머지는 여기서 해제한다.
     * lastStageDiag는 호출 전에 p1 진단으로 채워져 있어야 한다.
     */
    private static Bitmap runPass2WithEscalation(Context context, Bitmap p1,
                                                 Bitmap src, Bitmap useMask,
                                                 String prompt,
                                                 String negativePrompt,
                                                 long token, int cropSize,
                                                 int steps, boolean keepFace,
                                                 String detailPass) {
        String p1Diag = lastStageDiag;
        String lower = prompt == null ? ""
                : prompt.toLowerCase(java.util.Locale.ROOT);
        boolean refDeepV = RefDeepVPass.gate(lastReferenceAsIs, lower);
        Bitmap pass2 = necklineSecondPass(context, p1, useMask,
                prompt, negativePrompt, token, cropSize, steps, keepFace,
                detailPass, 0);
        if (pass2 == null) {
            // 게이트·지표충족·메모리로 건너뛴 경우는 재시도하지 않는다.
            // 생성 실패로 떨어진 참고 깊은V만 강한 조건으로 한 번 더 연다.
            if (refDeepV && lastPass2Diag.contains("pass2=실패")) {
                String diagA = lastPass2Diag;
                pass2 = necklineSecondPass(context, p1, useMask,
                        prompt, negativePrompt, token, cropSize, steps,
                        keepFace, detailPass, 1);
                lastPass2Diag = diagA + " · 재시도" + lastPass2Diag;
            }
            if (pass2 == null) {
                lastStageDiag = p1Diag + " · p2[없음]";
                return p1;
            }
        }
        String p2Diag = stageDiag("p2", src, pass2);
        // 168델타 P1④: 에스컬레이션 판정도 V피부%·chestDark% 기준.
        double p2VSkin = metricDouble(p2Diag, "V피부%=");
        double p2ChestDark = metricDouble(p2Diag, "chestDark%=");
        if (!refDeepV || Double.isNaN(p2VSkin) || Double.isNaN(p2ChestDark)
                // 181: 이미 과열림(vOpen9.50)이면 더 강한 재시도는
                // 붕괴를 키운다. p1/p2 채택 판정으로 바로 간다.
                || RefDeepVPass.vOpenOverOpened(lastP1VOpen,
                        metricDouble(p2Diag, "vOpen="))
                || RefDeepVPass.metricsMeetFull(p2VSkin, p2ChestDark,
                        metricDouble(p2Diag, "cleavDip="))) {
            Bitmap chosen = choosePass2Result(p1, pass2, p1Diag, p2Diag);
            recycleIfOther(chosen == pass2 ? p1 : pass2, chosen);
            return chosen;
        }
        // 지표 미달: 강한 조건으로 p1에서 한 번 더 연다.
        String diagA = lastPass2Diag;
        Bitmap pass2b = necklineSecondPass(context, p1, useMask,
                prompt, negativePrompt, token, cropSize, steps, keepFace,
                detailPass, 1);
        lastPass2Diag = diagA + " · 재시도" + lastPass2Diag;
        if (pass2b == null) {
            Bitmap chosen = choosePass2Result(p1, pass2, p1Diag,
                    p2Diag + " · p2b[없음]");
            recycleIfOther(chosen == pass2 ? p1 : pass2, chosen);
            return chosen;
        }
        String p2bDiag = stageDiag("p2b", src, pass2b);
        double p2bVSkin = metricDouble(p2bDiag, "V피부%=");
        double p2bChestDark = metricDouble(p2bDiag, "chestDark%=");
        double cleav2 = metricDouble(p2Diag, "cleavDip=");
        double cleav2b = metricDouble(p2bDiag, "cleavDip=");
        // 171 cleav 반영 + 181 vOpen 과열림 벌점.
        double score2 = RefDeepVPass.candidateScore181(p2VSkin,
                p2ChestDark, cleav2, metricDouble(p2Diag, "vOpen="));
        double score2b = RefDeepVPass.candidateScore181(p2bVSkin,
                p2bChestDark, cleav2b, metricDouble(p2bDiag, "vOpen="));
        boolean bBetter = !Double.isNaN(score2b)
                && (Double.isNaN(score2) || score2b > score2);
        Bitmap best = bBetter ? pass2b : pass2;
        double bestVSkin = bBetter ? p2bVSkin : p2VSkin;
        double bestChestDark = bBetter ? p2bChestDark : p2ChestDark;
        boolean adopt = RefDeepVPass.pass2Adopt181(lastP1VSkin,
                lastP1ChestDark, lastP1CleavDip, lastP1VOpen,
                bestVSkin, bestChestDark,
                bBetter ? cleav2b : cleav2,
                metricDouble(bBetter ? p2bDiag : p2Diag, "vOpen="));
        String label = (Double.isNaN(lastP1VSkin) || Double.isNaN(bestVSkin))
                ? "·p2채택(지표비교불가)"
                : String.format(java.util.Locale.US,
                        "·%s(V피부%.1f→%.1f·chestDark%.1f→%.1f)",
                        adopt ? (bBetter ? "p2b채택" : "p2채택")
                                : "p2·p2b미달→p1채택",
                        lastP1VSkin, bestVSkin,
                        lastP1ChestDark, bestChestDark);
        lastStageDiag = p1Diag + p2Diag + p2bDiag + label;
        Bitmap chosen = adopt ? best : p1;
        if (p1 != chosen) recycleIfOther(p1, chosen);
        if (pass2 != chosen) recycleIfOther(pass2, chosen);
        if (pass2b != chosen) recycleIfOther(pass2b, chosen);
        return chosen;
    }

    /** 163: 마스크 안 변화량 숫자판(256px 축소). 측정 실패 -1. */
    private static double maskDeltaBitmap(Bitmap source, Bitmap generated, Bitmap mask) {
        try {
            int w = Math.min(256, source.getWidth());
            int h = Math.max(1, Math.round(source.getHeight() * (float) w / source.getWidth()));
            Bitmap s = Bitmap.createScaledBitmap(source, w, h, true);
            Bitmap g = Bitmap.createScaledBitmap(generated, w, h, true);
            Bitmap m = Bitmap.createScaledBitmap(mask, w, h, true);
            int[] sp = new int[w * h], gp = new int[w * h], mp = new int[w * h];
            s.getPixels(sp, 0, w, 0, 0, w, h);
            g.getPixels(gp, 0, w, 0, 0, w, h);
            m.getPixels(mp, 0, w, 0, 0, w, h);
            return RefRepaint.maskDelta(sp, gp, mp);
        } catch (Throwable e) {
            return -1;
        }
    }

    private static String maskDiag(Bitmap source, Bitmap mask, int[] cropBox) {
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
        AutoSegmentation.Result segResult = lastAutoSegUsed ? lastSegmentation : null;
        float[] segBox = segResult == null ? null : segResult.faceBoxFor(sw0, sh0);
        float jaw = segResult == null ? jawY(fcy, fy) : segResult.jawYFor(sw0, sh0);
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
                    boolean inFace = segBox != null
                            ? nx >= segBox[0] && nx < segBox[0] + segBox[2]
                                    && ny >= segBox[1] && ny < segBox[1] + segBox[3]
                            : ellipse(nx - fcx, ny - (fcy - fy * 0.08f),
                                    fr * 0.92f, fy * 0.82f);
                    if (inFace) {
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
        String faceBox = segBox != null
                ? String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f,%.3f]",
                        segBox[0], segBox[1], segBox[2], segBox[3])
                : String.format(java.util.Locale.US,
                        "[%.3f,%.3f,%.3f,%.3f]%s",
                        fcx - fr * 0.92f, fcy - fy * 0.90f, fr * 1.84f, fy * 1.64f,
                        face == null ? "(추정)" : "");
        String seg = lastSegmentation == null ? " · faceSrc=피부블롭"
                : " · " + lastSegmentation.diagnostic;
        String faceWarn = (segResult != null && segResult.faceBoxFor(sw0, sh0) != null
                && segResult.faceBoxFor(sw0, sh0)[2] > 0.45f)
                ? " · ⚠faceW%>45" : "";
        return seg + faceWarn + " · mask " + pct + "% · cropBox " + box
                        + " · neckTop=곡선(maskTop>=jawY·faceInMask=0목표)" 
                + " · faceBox " + faceBox
                + String.format(java.util.Locale.US,
                        " · maskTop %.3f · jawY %.3f · faceInMask=%d%%",
                        maskTop, jaw, faceInMaskPct);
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
        return inpaint(context, source, autoMask(context, source, prompt), prompt,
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

    /** keepFace=true면 얼굴·머리카락 원본 100% 복원, false면 얼굴도 생성에 맡긴다. */
    public static Bitmap inpaint(Context context, Bitmap source, Bitmap mask,
                                              String prompt, String negativePrompt,
                                              float strength,
                                              StepProgress stepProgress,
                                              boolean keepFace) throws Exception {
        return inpaint(context, source, mask, prompt, negativePrompt, strength,
                stepProgress, keepFace, "");
    }

    /**
     * 133: detailPass는 룩별 2패스(디테일) 프롬프트다. 비어 있으면 2패스를 하지 않고,
     *   값이 있으면 1패스 뒤에 넥라인 띠 크롭을 한 번 더 그린다(기하·강도·스텝은
     *   섹시룩 2패스와 같은 448px·16스텝·강도 78%를 그대로 쓴다).
     */
    public static Bitmap inpaint(Context context, Bitmap source, Bitmap mask,
                                              String prompt, String negativePrompt,
                                              float strength,
                                              StepProgress stepProgress,
                                              boolean keepFace,
                                              String detailPass) throws Exception {
        // 최종 엔진 입력 게이트: 차단이면 네이티브 호출 0회로 중단.
        // 결합 최종 입력 검사: prompt+detailPass를 합쳐 봐야 우회가 없다(Cue 19:30).
        boolean combinedBlocked = AdultOutfitIntent.isMinorSexualCombined(prompt, detailPass);
        prompt = AdultOutfitIntent.finalEnginePrompt(prompt, false);
        if (prompt == null || combinedBlocked) {
            throw new IllegalStateException("미성년자 관련 성적 내용은 만들 수 없어요.");
        }
        lastKeepFace = keepFace;
        // 162: 참고옷이면 강도 하한 98%. 원본 어두운 옷으로 복원되는 것을 막는다.
        if (lastReferenceAsIs) strength = Math.max(strength, RefDeepVPass.REF_STRENGTH_FLOOR);
        // 164: 진입 게이트는 SD 기준 하나로 통일한다.
        if (!NativeSd.available()) throw new IllegalStateException(IMG2IMG_UNSUPPORTED_MESSAGE);
        if (!readyFor(context, true)) throw new IllegalStateException(
                "사진 수정 전용 모델이 아직 없어요. 이미지 AI 화면에서 SD 약 1.75GB 모델을 한 번 받아주세요.");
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
        Bitmap rawMask = alignedMask != null ? alignedMask : autoMask(context, src, prompt);
        Bitmap useMask = lastAutoSegUsed ? rawMask
                : protectClothingMask(src, rawMask, prompt, keepFace);
        if (keepFace && !lastAutoSegUsed && detectFace(src) == null
                && !(prompt != null && (prompt.toLowerCase(java.util.Locale.ROOT).contains("expression")
                        || prompt.contains("표정")))) {
            // 얼굴 인식 실패 시 추정 faceBox로 진행하면 얼굴이 바뀐다(102 실측).
            // 생성 전에 멈추고 이유와 진단을 카드·화면에 남긴다.
            diagnosticContext = "강도 "
                    + Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100)
                    + "%" + maskDiag(src, useMask, null);
            lastDiagnostic = runDiagnostic();
            throw new IllegalStateException(
                    "얼굴을 자동으로 찾지 못해, 얼굴이 바뀔 위험이 있어 생성 전에 멈췄어요. "
                            + "얼굴이 더 크게·정면으로 보이는 사진으로 다시 시도해 주세요.\n"
                            + lastDiagnostic);
        }
        // v0.10.19: 직접 칠한 마스크가 얼굴을 덮어도 생성 마스크에서 얼굴 타원을
        // 잘라낸다. 최종 합성에서도 얼굴·머리카락은 원본 픽셀로 되돌린다.
        useMask = keepFace ? clipFaceFromMask(src, useMask, prompt)
                : addFaceToMask(src, useMask);
        // 158: 참고 반소매+깊은 V 마스크 보정(아래 refTopMaskAdjust 주석).
        useMask = refTopMaskAdjust(src, useMask, prompt, keepFace);
        // 182 정정: 원본은 팔짱이 아니다. fallback에서는 맨팔 유도
        // 문구를 빼고 없는 팔짱 생성을 네거티브로 막는다.
        if (fallback181()) {
            prompt = RefRepaint.prompt182(prompt, true);
            negativePrompt = RefRepaint.negative182(negativePrompt, true);
        }
        // 164: 참조 편집 전용 엔진 분기 제거. SD 인페인팅이 유일한 경로다.
        acquireEngine();
        long token = 0L;
        try {
            token = beginGeneration(context, "inpaint");
            startProgressPoller(stepProgress, token);
            int[] profile = inpaintProfile(context);
            int cropSize = profile[0];
            int steps = profile[1];
            lastRunSize = cropSize;
            lastRunSteps = steps;
            if (stepProgress != null) stepProgress.on(0, steps);
            // 옷 변경은 안전 단계와 무관하게 크롭 인페인팅을 강제한다.
            // 전체 프레임으로 가면 옷 영역 픽셀이 너무 적어 넥라인이 안 바뀐다.
            int[] cropBox = inpaintCropBox(useMask, src, cropSize);
            diagnosticContext = diagnosticContext + "강도 "
                    + Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100)
                    + "%" + maskDiag(src, useMask, cropBox);
            if (cropBox != null) {
                Bitmap cropped = inpaintCropped(context, src, useMask, cropBox,
                        prompt, negativePrompt, strength, token, cropSize, steps);
                // 163: 참고 모드에서 마스크 안 변화량이 문턱 미만이면
                // 거의 안 바뀐 판이다. 강도 1.0·CFG 상향·스텝 추가로 한 번만 재시도.
                if (cropped != null && lastReferenceAsIs) {
                    double delta = maskDeltaBitmap(src, cropped, useMask);
                    if (RefRepaint.shouldRetry(true, delta)) {
                        cfgOverride = RefRepaint.RETRY_CFG;
                        Bitmap retry = null;
                        try {
                            retry = inpaintCropped(context, src, useMask, cropBox,
                                    prompt, negativePrompt, 1.0f, token, cropSize,
                                    steps + RefRepaint.RETRY_EXTRA_STEPS);
                        } finally {
                            cfgOverride = 0f;
                        }
                        double retryDelta = retry == null ? -1
                                : maskDeltaBitmap(src, retry, useMask);
                        // 164: 재시도 진단은 스캐폴드 진단을 덮지 않고 뒤에 붙인다.
                        lastRepaintDiag = lastRepaintDiag + String.format(java.util.Locale.US,
                                " · repaintRetry=1(delta %.1f→%.1f,문턱%.1f%s)",
                                delta, retryDelta, RefRepaint.RETRY_DELTA_THRESHOLD,
                                retryDelta >= 0
                                        && retryDelta < RefRepaint.RETRY_DELTA_THRESHOLD
                                        ? ",재시도후도미달" : "");
                        if (retry != null && retryDelta > delta) {
                            recycleIfOther(cropped, retry);
                            cropped = retry;
                        } else if (retry != null) {
                            recycleIfOther(retry, cropped);
                        }
                    } else {
                        lastRepaintDiag = lastRepaintDiag + String.format(java.util.Locale.US,
                                " · repaintRetry=0(delta %.1f,문턱%.1f)", delta,
                                RefRepaint.RETRY_DELTA_THRESHOLD);
                    }
                }
                if (cropped != null) {
                    lastGenDelta = genDelta(src, cropped, useMask);
                    diagnosticContext = "강도 "
                            + Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100)
                            + "% · " + modelDiagFor(context, true)
                            + maskDiag(src, useMask, cropBox) + lastGenDelta;
                    lastProgressStep = steps;
                    lastProgressTotal = steps;
                    lastDiagnostic = runDiagnostic();
                    // 마스크 밖은 compositeMasked가 원본 픽셀 100%로 되돌린다.
                    // 115: 114 cleavDip=0.84(<1.15)라 사전 합의대로 넥라인
                    // 340px 크롭·강도 0.55·16스텝 2패스를 실제로 연결한다.
                    // (114까지는 함수만 있고 호출이 없었다.)
                    Bitmap composited = compositeMasked(src, cropped, useMask, prompt, keepFace);
                    // 164: pass2 전 1패스 합성본 지표를 먼저 남긴다.
                    lastStageDiag = stageDiag("p1", src, composited);
                    // 128: 1패스 생성본(cropped)은 합성에 다 썼으니 2패스 전에 바로 돌려준다.
                    //      127 실기기에서 2패스 무렵 프로세스가 통째로 잘렸다(14분 43초).
                    //      전체 크기 비트맵 하나가 그대로 남아 있던 것이 피크에 그대로 더해졌다.
                    recycleQuietly(cropped);
                    // 168: pass2+지표 미달 에스컬레이션+채택 규칙을 한곳에서.
                    composited = runPass2WithEscalation(context, composited,
                            src, useMask, prompt, negativePrompt, token,
                            cropSize, steps, keepFace, detailPass);
                    // 172: 참고 모드 디테일 마감. 토큰·씨앗으로 안 살아난
                    // 이중트림·흰 단추·소매 3줄·레이스를 마스크 안 옷
                    // 픽셀에만 입힌다(RefRepaint.finishDetails).
                    composited = applyPost198(composited, src,
                            useMask, prompt);
                    // 완주 표기: 폴러 지연과 무관하게 스텝 완료를 확정한다
                    // (safeLevel 하향·스텝평균 기록의 완주 판정용).
                    if (lastProgressTotal > 0) lastProgressStep = lastProgressTotal;
                    composited = trimBlackBorders(composited);
                    if (stepProgress != null) {
                        stepProgress.on(lastProgressTotal > 0 ? lastProgressTotal : steps,
                                lastProgressTotal > 0 ? lastProgressTotal : steps);
                    }
                    diagnosticContext = diagnosticContext + tokenDiag(prompt, negativePrompt)
                            + lastPass2Diag + lastLowerGuardDiag + lastUpperGuardDiag
                            + lastColorGuardDiag + lastFinishDiag + lastPropGuardDiag
                            + lastPostDiag198 + passDiag198()
                            + genDeltaHair(src, composited);
                    lastDiagnostic = runDiagnostic();
                    return composited;
                }
                // 크롭이 실패했는데 전체 프레임으로 다시 돌리면 같은 시간을 또 써서
                // 10분 타임아웃에 걸렸다. 재시도 없이 이유를 바로 보여준다.
                diagnosticContext = "강도 "
                        + Math.round(Math.max(0.50f, Math.min(1.0f, strength)) * 100)
                        + "% · " + modelDiagFor(context, true)
                        + maskDiag(src, useMask, cropBox);
                throw new IllegalStateException("크롭 인페인팅에 실패했어요. "
                        + NativeSd.nativeLastError() + "\n" + runDiagnostic());
            }
            int size = cropSize;
            Letterbox box = letterbox(src, size);
            Letterbox maskBox = letterboxMask(useMask, size, box);
            if (lastReferenceAsIs) {
                // 164: 전체프레임도 스캐폴드. 기하를 letterbox 캔버스 좌표로 변환.
                float[] geom = scaffoldGeometry(src);
                float[] canvasGeom = geom == null ? null : new float[]{
                        (box.x + geom[0] * box.width) / (float) size,
                        (box.y + geom[1] * box.height) / (float) size,
                        geom[2] * box.width / (float) size};
                // 168델타 P0①: 전체프레임도 옷 마스크를 letterbox로 맞춰
                // 전완존 피부 칠을 옷 실루엣 안쪽으로 제한한다.
                Bitmap clothesCanvas = null;
                if (lastSegmentation != null
                        && lastSegmentation.clothesMask != null
                        && lastSegmentation.clothesMask.getWidth()
                                == src.getWidth()
                        && lastSegmentation.clothesMask.getHeight()
                                == src.getHeight()) {
                    clothesCanvas = letterboxMask(
                            lastSegmentation.clothesMask, size, box).canvas;
                }
                Bitmap neutral = neutralizeInit(box.canvas, maskBox.canvas, prompt,
                        canvasGeom, clothesCanvas, false, -1);
                recycleQuietly(clothesCanvas);
                if (neutral != null) box.canvas = neutral;
            }
            byte[] rgb = bitmapToRgb(box.canvas);
            byte[] maskGray = bitmapToGray(maskBox.canvas);
            // 기본 강도 95%. 75%에서는 원본 검은 옷 형태로 복원돼 버렸다.
            // 상한도 1.0까지 열어 슬라이더 95~100%가 실제로 적용되게 한다.
            float useStrength = Math.max(0.50f, Math.min(1.0f, strength));
            byte[] out = null;
            String inpaintError = "";
            long nativeStartMs = System.currentTimeMillis();
            try {
                long handle = ensureNativeFor(context, true);
                diagnosticContext = "강도 " + Math.round(useStrength * 100)
                        + "% · " + modelDiagFor(context, true)
                        + maskDiag(src, useMask, null);
                checkToken(token);
                markSamplingStart(token);
                final String enginePrompt = prompt;
                final String engineNegative = negativePrompt;
                nativeStartMs = System.currentTimeMillis();
                pass1Calls198++;
                out = AdultOutfitIntent.runEngineIfAllowed(enginePrompt,
                        () -> NativeSd.nativeInpaint(handle, enginePrompt,
                                engineNegative == null ? "" : engineNegative, rgb, maskGray,
                                size, size, useStrength, steps,
                                lastReferenceAsIs ? RefDeepVPass.REF_CFG
                                        : modelCfgFor(context, true),
                                nextSeed(false)));
            } catch (IllegalStateException e) {
                if (generationToken.get() != token) throw e;
                inpaintError = e.getMessage() == null ? "" : e.getMessage();
            }
            pass1Ms198 += Math.max(0L,
                    System.currentTimeMillis() - nativeStartMs);
            checkToken(token);
            if (out == null || out.length != size * size * 3) {
                // 인페인팅 모델이 안 열리거나 실패하면 파란 블러 같은 결과를
                // 내지 않는다. 기존 고품질 모델이 있으면 마스크 없이
                // img2img + 얼굴·배경 원본 합성으로 돌아간다.
                lastPass2Diag = " · pass2=건너뜀(경로fallbackImg2img) · 경로=fallbackImg2img";
                Bitmap fallback = fallbackImg2Img(context, src, prompt,
                        negativePrompt, useStrength, stepProgress, token, keepFace);
                if (fallback != null) {
                    if (lastProgressTotal > 0) lastProgressStep = lastProgressTotal;
                    lastDiagnostic = "진단: 인페인팅 실패로 폴백(img2img) 사용 · 강도 "
                            + Math.round(useStrength * 100) + "% · " + modelDiagFor(context, true)
                            + maskDiag(src, useMask, null)
                            + (inpaintError.isEmpty() ? "" : " · 오류: " + inpaintError);
                    return trimBlackBorders(fallback);
                }
                throw new IllegalStateException("사진을 수정하지 못했어요. "
                        + (inpaintError.isEmpty() ? NativeSd.nativeLastError() : inpaintError)
                        + "\n" + runDiagnostic());
            }
            // 168델타 P2⑥: 전체프레임 1패스도 크기별로 따로 기록한다.
            if (cancelReason.isEmpty()) {
                int nativeTotal = 0;
                try { nativeTotal = NativeSd.nativeProgressTotal(); }
                catch (Throwable ignored) {}
                recordInpaintStepSeconds(context, size,
                        RefRepaint.effectiveSteps(steps, useStrength,
                                nativeTotal),
                        Math.max(0L, (System.currentTimeMillis()
                                - nativeStartMs) / 1000L),
                        false);
            }
            lastProgressStep = steps;
            lastProgressTotal = steps;
            lastDiagnostic = runDiagnostic();
            if (stepProgress != null) stepProgress.on(steps, steps);
            Bitmap generated = rgbToBitmap(out, size, size);
            Bitmap restored = unletterbox(generated, box, src);
            lastGenDelta = genDelta(src, restored, useMask);
            diagnosticContext = diagnosticContext + lastGenDelta;
            lastDiagnostic = runDiagnostic();
            Bitmap composited2 = compositeMasked(src, restored, useMask, prompt, keepFace);
            lastStageDiag = stageDiag("p1", src, composited2);
            // 160: 전체프레임 경로에도 pass2를 연결한다(크롭 경로에만 있었다).
            composited2 = runPass2WithEscalation(context, composited2,
                    src, useMask, prompt, negativePrompt, token,
                    cropSize, steps, keepFace, detailPass);
            composited2 = applyPost198(composited2, src,
                    useMask, prompt);
            if (lastProgressTotal > 0) lastProgressStep = lastProgressTotal;
            composited2 = trimBlackBorders(composited2);
            diagnosticContext = diagnosticContext + tokenDiag(prompt, negativePrompt)
                    + lastPass2Diag + lastLowerGuardDiag + lastUpperGuardDiag
                    + lastColorGuardDiag + lastFinishDiag + lastPropGuardDiag
                    + lastPostDiag198 + passDiag198()
                    + genDeltaHair(src, composited2);
            lastDiagnostic = runDiagnostic();
            return composited2;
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
    private static int[] inpaintCropBox(Bitmap mask, Bitmap content, int cropSize) {
        int[] bounds = maskBounds(mask);
        if (bounds == null || content == null) return null;
        int cw = content.getWidth(), ch = content.getHeight();
        if (cw < cropSize / 2 || ch < cropSize / 2) return null;
        int side = Math.round(Math.max(bounds[2], bounds[3]) * 1.15f); // v0.10.25 피클 ⑦ 크롭 배율 1.5→1.15
        side = Math.max(cropSize, side);
        side = Math.min(side, Math.min(cw, ch));
        int cx = bounds[0] + bounds[2] / 2;
        // 109(피클): 크롭 중심을 마스크 bbox 중앙이 아니라 쐐기(몸) 중심으로.
        // bbox가 머리·팔 보호로 비대칭이라 몸 중심선이 512 안에서 밀렸다.
        if (lastAutoSegUsed && lastSegmentation != null && lastSegmentation.wedge != null) {
            cx = Math.round(lastSegmentation.wedge[0] * cw);
        }
        int cy = bounds[1] + bounds[3] / 2;
        int left = cx - side / 2;
        // bbox가 크롭 밖으로 나가지 않게 clamp
        int lo = Math.max(0, bounds[0] + bounds[2] - side);
        int hi = Math.min(bounds[0], cw - side);
        if (lo <= hi) left = Math.max(lo, Math.min(left, hi));
        left = Math.max(0, Math.min(left, cw - side));
        int top = Math.max(0, Math.min(cy - side / 2, ch - side));
        return new int[]{left, top, side, side};
    }

    /**
     * 마스크 주변 크롭 영역만 512x512로 인페인팅하고 원본 위에 되붙인 사본을 돌려준다.
     * 실패하면 null을 돌려 전체 프레임 경로가 이어받게 한다.
     */
    private static Bitmap inpaintCropped(Context context, Bitmap src, Bitmap mask, int[] box,
                                         String prompt, String negativePrompt, float strength,
                                         long token, int cropSize, int steps) {
        return inpaintCropped(context, src, mask, box, prompt, negativePrompt,
                strength, token, cropSize, steps, false);
    }

    private static Bitmap inpaintCropped(Context context, Bitmap src, Bitmap mask, int[] box,
                                         String prompt, String negativePrompt, float strength,
                                         long token, int cropSize, int steps,
                                         boolean secondPass) {
        // 128: 전체 사진 크기의 마스크에서 크롭 영역만 띄어 낸다. 이 조각은
        //      inpaintCroppedMask가 다 쓰고 돌려주므로 여기서 바로 해제한다.
        Bitmap maskRegion;
        try {
            maskRegion = Bitmap.createBitmap(mask, box[0], box[1], box[2], box[3]);
        } catch (Throwable e) {
            return null;
        }
        Bitmap out = inpaintCroppedMask(context, src, maskRegion, box, prompt, negativePrompt,
                strength, token, cropSize, steps, secondPass);
        recycleIfOther(maskRegion, mask);
        return out;
    }

    /**
     * 크롭 영역 마스크를 이미 만들어 둔 상태의 크롭 인페인팅이다.
     * maskRegion은 호출자가 빌려준 것이라 여기서 해제하지 않는다(src와 같은 이유).
     */
    /** 분할 옷 마스크를 크롭 박스로 잘라 cropSize로 맞춘다. 없으면 null. */
    private static Bitmap clothesCropFor(Bitmap src, int[] box, int cropSize) {
        try {
            if (src == null || box == null || lastSegmentation == null
                    || lastSegmentation.clothesMask == null
                    || lastSegmentation.clothesMask.getWidth() != src.getWidth()
                    || lastSegmentation.clothesMask.getHeight()
                            != src.getHeight()) {
                return null;
            }
            Bitmap region = Bitmap.createBitmap(
                    lastSegmentation.clothesMask, box[0], box[1], box[2], box[3]);
            Bitmap scaled = Bitmap.createScaledBitmap(
                    region, cropSize, cropSize, false);
            recycleIfOther(region, scaled);
            return scaled;
        } catch (Throwable e) {
            return null;
        }
    }

    private static Bitmap inpaintCroppedMask(Context context, Bitmap src, Bitmap maskRegion,
                                             int[] box, String prompt, String negativePrompt,
                                             float strength, long token, int cropSize, int steps,
                                             boolean secondPass) {
        return inpaintCroppedMask(context, src, maskRegion, box, prompt,
                negativePrompt, strength, token, cropSize, steps, secondPass,
                null, RefRepaint.DEFAULT_SKIN, false, false, prompt);
    }

    /**
     * 168: vSeedGeom이 있으면 pass2 init 크롭의 중앙 V 삼각형만 피부
     * 음영으로 칠한다(RefRepaint.seedCleavageV). 기하는 크롭 박스
     * 정규화 좌표 {중심x, 턱y, 얼굴폭}이다. 띠 전체 중화가 아니라
     * 삼각형만이라 칼라·단추·플래킷 조건은 1패스 그대로 남는다.
     */
    private static Bitmap inpaintCroppedMask(Context context, Bitmap src, Bitmap maskRegion,
                                             int[] box, String prompt, String negativePrompt,
                                             float strength, long token, int cropSize, int steps,
                                             boolean secondPass, float[] vSeedGeom,
                                             int vSeedSkin, boolean vSeedWide,
                                             boolean vSeedLace,
                                             String scaffoldPrompt) {
        Bitmap initRegion = null, initCrop = null;
        Bitmap maskCrop = null, maskRaw = null;
        Bitmap generated = null, restored = null;
        try {
            initRegion = Bitmap.createBitmap(src, box[0], box[1], box[2], box[3]);
            initCrop = Bitmap.createScaledBitmap(
                    initRegion, cropSize, cropSize, true);
            maskCrop = Bitmap.createScaledBitmap(
                    maskRegion, cropSize, cropSize, true);
            // 줄일 때 부드러운 필터가 얇은 획을 지울 수 있다. 필터 없이 만든 것과
            // 면적을 비교해 90% 미만으로 줄었으면 필터 없이 다시 만들어 살린다.
            maskRaw = Bitmap.createScaledBitmap(
                    maskRegion, cropSize, cropSize, false);
            if (maskPixels(maskCrop) * 100L < maskPixels(maskRaw) * 90L) {
                recycleIfOther(maskCrop, maskRaw);
                maskCrop = maskRaw;
                maskRaw = null;
            }
            // 163: 참고 모드면 마스크 안 init 픽셀을 목표 옷 색으로 중화한다.
            // 원본 검은 옷이 init 조건에 실려 프롬프트를 이기던 구조를 끊는다.
            // 164: pass2에서는 중화하지 않는다. 163에서 pass2 중화가 중앙
            // 셔츠를 단색에서 재생성해 단추 기둥 중복·흰색화를 만들었다.
            // pass2 init은 1패스 합성본 그대로 조건으로 준다.
            if (lastReferenceAsIs && !secondPass) {
                // 스캐폴드 기하를 크롭 좌표계로 변환해 전달한다.
                float[] geom = scaffoldGeometry(src);
                float[] cropGeom = geom == null ? null : new float[]{
                        (geom[0] * src.getWidth() - box[0]) / (float) box[2],
                        (geom[1] * src.getHeight() - box[1]) / (float) box[3],
                        geom[2] * src.getWidth() / (float) box[2]};
                // 168델타 P0①: 옷 마스크를 같은 크롭으로 잘라 전완존
                // 피부 칠을 옷 실루엣 안쪽으로 제한한다.
                Bitmap clothesCrop = clothesCropFor(src, box, cropSize);
                Bitmap neutral = neutralizeInit(initCrop, maskCrop, prompt,
                        cropGeom, clothesCrop, false, -1);
                recycleQuietly(clothesCrop);
                if (neutral != null && neutral != initCrop) {
                    if (initCrop != src) recycleQuietly(initCrop);
                    initCrop = neutral;
                }
            }
            if (secondPass && vSeedGeom != null && vSeedGeom.length >= 3) {
                // 168델타 P1⑤: 2패스 init에도 1패스와 같은 스캐폴드를
                // 적용한다. V 삼각형 씨앗만으로는 띠 나머지 닫힌 셔츠
                // 픽셀이 init 조건으로 남아 재생성됐다. 같은 기하로
                // 옷 tint 통일·V 피부 쐐기 음영·플래킷/트림/단추를 다시
                // 심되, 피부 픽셀은 스캐폴드가 유지하므로 1패스 피부·
                // 가슴골은 덮지 않는다. 신호(색·트림·단추·레이스)는
                // 1패스 프롬프트에서 가져온다.
                lastPass2Wide = vSeedWide;
                Bitmap seeded = neutralizeInit(initCrop, maskCrop,
                        scaffoldPrompt == null ? prompt : scaffoldPrompt,
                        vSeedGeom, null, true, vSeedSkin);
                if (seeded != null && seeded != initCrop) {
                    if (initCrop != src) recycleQuietly(initCrop);
                    initCrop = seeded;
                }
            }
            byte[] rgb = bitmapToRgb(initCrop);
            byte[] maskGray = bitmapToGray(maskCrop);
            // 128: 네이티브에 넘길 rgb·maskGray 바이트가 이미 있으니 크롭 비트맵 넷은
            //      샘플링(수 분) 동안 들고 있지 않는다. src와 같은 객체(크롭이 사진 전체인
            //      정사각 사진)면 해제하면 호출자 비트맵이 죽으므로 절대 건드리지 않는다.
            if (initRegion != src) recycleQuietly(initRegion);
            initRegion = null;
            if (initCrop != src) recycleQuietly(initCrop);
            initCrop = null;
            if (maskCrop != maskRegion) recycleQuietly(maskCrop);
            maskCrop = null;
            if (maskRaw != maskRegion) recycleQuietly(maskRaw);
            maskRaw = null;
            // 크롭 경로는 마스크 영역을 채우는 일만 하므로 강도 상한을 1.0까지 연다.
            float useStrength = Math.max(0.50f, Math.min(1.0f, strength));
            long handle = ensureNativeFor(context, true);
            if (!secondPass) diagnosticContext = diagnosticContext + " · " + modelDiagFor(context, true);
            checkToken(token);
            // 114: 2패스에서는 샘플링 시계·진행 스텝을 리셋하지 않는다.
            // 리셋하면 진단의 총 샘플링 시간과 스텝평균이 2패스만으로 찍힌다.
            if (secondPass) {
                lastProgressAtMs = System.currentTimeMillis();
                generationPhase = "sampling";
            } else {
                markSamplingStart(token);
            }
            long nativeStartMs = System.currentTimeMillis();
            if (secondPass) pass2Calls198++; else pass1Calls198++;
            byte[] out = AdultOutfitIntent.runEngineIfAllowed(prompt,
                    () -> NativeSd.nativeInpaint(handle, prompt,
                            negativePrompt == null ? "" : negativePrompt, rgb, maskGray,
                            cropSize, cropSize, useStrength,
                            steps, cfgOverride > 0f ? cfgOverride
                                    : lastReferenceAsIs ? RefDeepVPass.REF_CFG : 8.5f,
                            nextSeed(secondPass)));
            if (secondPass) {
                pass2Ms198 += Math.max(0L,
                        System.currentTimeMillis() - nativeStartMs);
            } else {
                pass1Ms198 += Math.max(0L,
                        System.currentTimeMillis() - nativeStartMs);
            }
            checkToken(token);
            if (out == null || out.length != cropSize * cropSize * 3) {
                return null;
            }
            // 168델타 P2⑥: 이 패스의 크기·실행스텝으로만 스텝초를 기록한다.
            if (cancelReason.isEmpty()) {
                int nativeTotal = 0;
                try { nativeTotal = NativeSd.nativeProgressTotal(); }
                catch (Throwable ignored) {}
                recordInpaintStepSeconds(context, cropSize,
                        RefRepaint.effectiveSteps(steps, useStrength,
                                nativeTotal),
                        Math.max(0L, (System.currentTimeMillis()
                                - nativeStartMs) / 1000L),
                        secondPass);
            }
            generated = rgbToBitmap(out, cropSize, cropSize);
            restored = Bitmap.createScaledBitmap(generated, box[2], box[3], true);
            recycleIfOther(generated, restored);
            generated = null;
            Bitmap full = src.copy(Bitmap.Config.ARGB_8888, true);
            if (full == null) {
                recycleIfOther(restored, src);
                restored = null;
                return null;
            }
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
        } finally {
            // 샘플링 중 이미 해제한 것은 null로 두었으니 여기서는 남은 것만 정리된다.
            if (initRegion != src) recycleQuietly(initRegion);
            if (initCrop != src) recycleQuietly(initCrop);
            if (maskCrop != maskRegion) recycleQuietly(maskCrop);
            if (maskRaw != maskRegion) recycleQuietly(maskRaw);
            recycleQuietly(generated);
            recycleQuietly(restored);
        }
    }

    /**
     * 넥라인 2패스(114 도입, 115 연결, 116 피클 스펙 반영).
     * 115 실측: 크롭 342px·강도 55%·16스텝에서 cleavDip 0.84→0.87로
     * 목표 1.15에 못 미쳤다. 강도가 낮아 1패스 형태를 거의 그대로
     * 복원했고, 쐐기 마스크(상단 반폭 0.30×얼굴폭 ∩ 1패스 마스크)가
     * 넥라인 가장자리를 움직일 자리를 주지 않았다.
     * 116(피클 13:26 검산): 강도 0.55→0.78, 크롭 side=448 고정,
     * 캔버스도 448 고정이라 진짜 1:1이다(피클 14:15 재검산: side를
     * clamp(얼굴폭×1.06,352,448)로 줄이면 faceW≈253에서 352가 돼
     * 448 캔버스에 1.27배 확대되므로 1:1이 아니다. 반폭
     * 0.42×faceW≈106px는 ±224px 안에 양쪽 다 들어간다).
     * 1패스 512여도 2패스는 448이라 스텝당 면적비 0.77로 빨라진다.
     * 마스크는 쐐기
     * 대신 넥라인 띠(상단 반폭 0.42×얼굴폭, jaw+0.02~jaw+0.24).
     * 띠 하단 반폭은 0.36×얼굴폭으로 살짝 좁혀 컵 바깥·소매를 덜 건드린다.
     * 띠를 1패스 마스크와 교집합하지 않는다. 교집합하면 상단이 옛 쐐기
     * 반폭 0.30에 다시 갇혀 넓힌 의미가 사라진다. 얼굴은 띠 상단이
     * 턱 아래이고 합성에서 턱 위를 원본 복원하므로 보호된다.
     * 실패하면 null을 돌려 1패스 결과를 그대로 쓴다.
     * 섹시 의상/속옷 명시 프롬프트(cleavage 포함)이고 분할 쐐기가 있을 때만 돈다.
     */
    private static Bitmap necklineSecondPass(Context context, Bitmap composited,
                                             Bitmap useMask, String prompt,
                                             String negativePrompt, long token,
                                             int cropSize, int firstSteps,
                                             boolean keepFace, String detailPass,
                                             int attempt) {
        try {
            String lower = prompt == null ? ""
                    : prompt.toLowerCase(java.util.Locale.ROOT);
            // 133: 2패스는 두 경우에 돈다.
            //  ① 섹시룩(130 검증): 프롬프트에 cleavage가 있을 때 — 기하·강도·스텝 그대로
            //  ② 룩별 디테일: ImagePromptTranslator가 만든 detailPass가 있을 때
            //     (교복 칼라·리본, 수트 라펠·타이, 골지·트위드 짜임처럼 넥라인 띠에서 보이는 것만)
            // 155: 참고 상의/셔츠/반소매 프롬프트에서는 cleavage pass2를 돌리지
            // 않는다. pass2 프롬프트가 SEXY_CORE+lace dress이고 네거티브에
            // button-up shirt 금지가 있어 셔츠를 원피스로 밀어낸다(154 실기기).
            // 156(피클 14:09): 단어 게이트는 실패 판에서 안 걸리고 정당한 섹시에서
            // 걸리는 양방향 오류라 의도 플래그로 교체. 참고 모드면 무조건 금지.
            // 159: 참고옷 깊은V도 가슴골 패스가 필요하다(158 건전 티셔츠 실패).
            // 단 pass2 프롬프트는 참고 garment를 상속하고 셔츠 금지를 뺀다.
            // 159 재검증(Cue): cleavage+shirt만으로 열지 않고 deep-V 자체를 요구한다.
            boolean refDeepVPass = RefDeepVPass.gate(lastReferenceAsIs, lower);
            boolean cleavagePass = (lastSexyRequested && !lastReferenceAsIs
                    && lower.contains("cleavage")) || refDeepVPass;
            String detail = detailPass == null ? "" : detailPass.trim();
            if (!cleavagePass && detail.isEmpty()) {
                // 160: 게이트에서 조용히 반환하면 실기기에서 pass2 실행
                // 여부를 알 수 없었다. 사유를 진단에 반드시 남긴다.
                lastPass2Diag = " · pass2=건너뜀(게이트:"
                        + RefDeepVPass.gateDiag(lastReferenceAsIs, lower)
                        + ",sexy=" + (lastSexyRequested ? 1 : 0) + ")";
                return null;
            }
            // 164 피클: p1 지표가 이미 합격선이면 pass2를 생략한다.
            // 룩 디테일 전용 pass2(cleavagePass 아님)는 지표와 무관하게 돈다.
            if (cleavagePass && pass2SkipByMetrics(lastP1VSkin, lastP1ChestDark)
                    && (Double.isNaN(lastP1CleavDip)
                            || lastP1CleavDip >= RefDeepVPass.CLEAV_DIP_MEET)
                    && (Double.isNaN(lastP1LowerSkin) || lastP1LowerSkin < 12.0)) {
                lastPass2Diag = String.format(java.util.Locale.US,
                        " · pass2=건너뜀(p1지표충족 V피부%%=%.1f·chestDark%%=%.1f·하단피부%%=%.1f)",
                        lastP1VSkin, lastP1ChestDark, lastP1LowerSkin);
                return null;
            }
            // 128: 2패스는 1패스 결과 위에 448 생성을 한 번 더 얹는다(모델은 그대로 들고 있음).
            //      승운님 12-15: "2패스 안 하면 가슴골 작업이 안 된다" — 그래서 안전 단계
            //      (비정상 종료 뒤)·600MB 기준으로는 더 이상 건너뛰지 않는다.
            //      폰이 정말 극한으로 빠듯할 때만 1패스 결과를 쓴다(그 경우만 이유를 남긴다).
            long pass2Avail = availMemBytes(context);
            boolean pass2LowMemory = pass2Avail > 0L
                    && pass2Avail < PASS2_EXTREME_MIN_MEMORY_BYTES;
            if (pass2LowMemory) {
                lastPass2Diag = " · pass2=건너뜀(메모리극한" + gbText(pass2Avail) + ")";
                return null;
            }
            int w = composited.getWidth(), h = composited.getHeight();
            if (Math.min(w, h) < 256) {
                lastPass2Diag = " · pass2=건너뜀(사진작음)";
                return null;
            }
            // 160: 분할 쐐기가 없으면 얼굴 검출 기하로 대체한다.
            // 분할 실패 판에서 pass2가 통째로 빠지던 구멍을 닫는다.
            float[] wg;
            float[] fb;
            float jaw;
            String p2path; // 161 Cue: pass2 진입·경로 확정용 진단
            if (lastAutoSegUsed && lastSegmentation != null
                    && lastSegmentation.wedge != null) {
                p2path = "seg";
                wg = lastSegmentation.wedge;
                fb = lastSegmentation.faceBoxFor(w, h);
                jaw = lastSegmentation.jawYFor(w, h);
            } else {
                p2path = "face";
                float[] face = detectFace(composited);
                float fcx = face != null ? face[0] : 0.5f;
                float fcy = face != null ? face[1] : 0.24f;
                float fr = face != null ? face[2] : 0.20f;
                float fy = faceFy(fr, w, h);
                jaw = jawY(fcy, fy);
                wg = new float[]{fcx, jaw + 0.02f, jaw + 0.24f, fr * 0.6f, fr * 0.9f};
                fb = new float[]{fcx - fr, fcy - fy, fr * 2f, fy * 2f};
            }
            float faceWpx = fb[2] * w;
            if (faceWpx < 80f) {
                lastPass2Diag = " · pass2=건너뜀(얼굴작음)";
                return null;
            }
            float bandTop = jaw + (refDeepVPass ? RefDeepVPass.BAND_TOP_OFFSET : 0.02f);
            float bandBottom = Math.min(1f, jaw + (refDeepVPass
                    ? (fallback181() ? 0.26f
                            : RefDeepVPass.BAND_BOTTOM_OFFSET)
                    : 0.24f));
            // 181: fallback 구도는 띠를 좁혀 컵·전완·어깨를 덜 연다.
            float halfTop = (refDeepVPass
                    ? (fallback181() ? 0.28f
                            : RefDeepVPass.BAND_HALF_TOP_FACEW)
                    : 0.42f) * fb[2];
            float halfBottom = (refDeepVPass
                    ? (fallback181() ? 0.12f
                            : RefDeepVPass.BAND_HALF_BOTTOM_FACEW)
                    : 0.36f) * fb[2]; // 162 띠 하단 확장
            // 피클 14:15 재검산: side·캔버스 모두 448 고정으로 진짜 1:1.
            // 사진 자체가 448보다 작으면 side를 사진 크기로 줄이고
            // 캔버스도 side에 맞춰 확대·축소 없는 1:1을 유지한다.
            int side = Math.min(448, Math.min(w, h));
            int pass2Canvas = side;
            int cx = Math.round(wg[0] * w);
            int cy = Math.round((bandTop + bandBottom) / 2f * h);
            int left = Math.max(0, Math.min(cx - side / 2, w - side));
            int top = Math.max(0, Math.min(cy - side / 2, h - side));
            int[] box = new int[]{left, top, side, side};
            // 128: 띠 마스크를 사진 전체(w×h)에 그리면 1600×2048에서 ARGB 13MB +
            //      검사용 int[13MB]가 2패스 샘플링 내내 살아 있었다. 이제 생성에 쓰는
            //      마스크는 크롭 크기(side²)로 바로 그리고, 전체 크기 마스크는 네이티브가
            //      끝난 뒤 합성할 때만 만든다(그 사이가 메모리 피크다).
            //      사다리꼴 좌표는 사진 좌표 그대로 두고 평행이동만 한다 — 예전처럼
            //      전체 마스크를 그린 뒤 box로 잘라 쓴 것과 픽셀이 같다.
            float[] bandPts = new float[]{
                    w * (wg[0] - halfTop), h * bandTop,
                    w * (wg[0] + halfTop), h * bandTop,
                    w * (wg[0] + halfBottom), h * bandBottom,
                    w * (wg[0] - halfBottom), h * bandBottom};
            Bitmap bandCrop = drawBandMask(side, side, left, top, bandPts);
            if (bandCrop == null) {
                lastPass2Diag = " · pass2=실패(1패스 유지)";
                return null;
            }
            // 168: 띠가 중심 코어 밖 머리카락을 열지 않게 닫는다.
            // 167 hairEaten 28.6%의 한 갈래가 이 띠였다.
            if (keepFace) {
                subtractHairFromBand(bandCrop, left, top, w, h,
                        wg[0], fb[2]);
            }
            int[] wp = new int[side * side];
            bandCrop.getPixels(wp, 0, side, 0, 0, side, side);
            long hit = 0;
            for (int v : wp) {
                if (Math.max((v >> 16) & 0xFF,
                        Math.max((v >> 8) & 0xFF, v & 0xFF)) > 32) hit++;
            }
            wp = null;
            if (hit < (long) side * side / 200) {
                recycleQuietly(bandCrop);
                lastPass2Diag = " · pass2=건너뜀(마스크작음)";
                return null;
            }
            Bitmap mask2 = bandCrop;
            int pass2Steps = refDeepVPass ? RefDeepVPass.PASS2_STEPS : 16;
            // 168: 재시도(attempt>=1)는 강도를 올려 같은 조건 반복을 피한다.
            float pass2Strength = refDeepVPass
                    ? RefDeepVPass.pass2Strength181(fallback181(), attempt)
                    : 0.78f;
            // 진행 표시: 1패스 스텝 뒤에 이어 붙인다(실제 스텝은 강도만큼).
            progressStepOffset = firstSteps;
            progressGrandTotal = firstSteps
                    + Math.max(1, Math.round(pass2Steps * pass2Strength));
            lastRunSteps = progressGrandTotal;
            // 2패스는 좁은 크롭이라 넥라인·가슴골 핵심 문구만 앞세운다.
            // 색은 1패스 프롬프트에서 가져온다(참고 검은 레이스면 black).
            // 157: 낱말 경계로 찾는다. 부분일치면 gathered가 red로 읽힌다(피클 지적).
            // 159 재검증(클릭이): 색은 가장 먼저 나오는 색 단어 기준.
            // "green shirt, black stripe"가 black으로 끌리던 문제 수정.
            String garmentColor = RefDeepVPass.garmentColor(lower);
            String color = garmentColor.isEmpty() ? "white" : garmentColor;
            // 130: 2패스가 "black lace dress"처럼 뭉뚱그린 문구로 다시 그려서
            //      어깨(1패스 레이스)와 중앙 V넥(2패스 매끈한 천)의 재질이 끊겼다
            //      (127 실기기). 그래서 1패스 프롬프트에 실제로 들어간 재질 토큰
            //      (참고 옷 유래 sheer floral lace·V넥 테두리·소매)을 그대로 이어받는다.
            ImagePromptTranslator.Fabric p1Fabric =
                    ImagePromptTranslator.fabricOf(prompt);
            // 참고 옷에서 온 재질 토큰(sheer floral lace·lace trim)이 있을 때만
            // 2패스 프롬프트를 바꾼다. 스타일 선택지만 있는 예전 경로는
            // 127에서 잘 돌던 "black lace dress" 문구를 그대로 둔다(회귀 방지).
            boolean refFabric = p1Fabric.sheer || p1Fabric.trim;
            String pass2Prompt;
            if (!cleavagePass && !detail.isEmpty()) {
                // 룩별 디테일: ImagePromptTranslator가 주제·의상·넥라인+디테일 문구로
                // 이미짧게 만든 프롬프트를 그대로 쓴다(여기서 색·재질을 지어내지 않는다).
                pass2Prompt = detail;
            } else if (refDeepVPass) {
                // 159 재검증: 색·소매·디테일은 1패스에 실제로 있는 것만 상속.
                pass2Prompt = RefDeepVPass.prompt(lower);
            } else if (refFabric) {
                pass2Prompt = ImagePromptTranslator.SEXY_CORE + ", "
                        + ImagePromptTranslator.fabricOutfit(p1Fabric, color, false)
                        + ", bright even lighting, softly lit skin";
            } else {
                pass2Prompt = ImagePromptTranslator.SEXY_CORE + ", "
                        + color + " lace dress, tight fitted bodice, "
                        + "bright even lighting, softly lit skin";
            }
            // 네거티브도 1패스와 같은 74토큰 예산 가드로 조립한다.
            // 검은색을 지시한 경우에만 어둠 가드를 뺀다(115 규칙 유지).
            boolean blackAsked = "black".equals(color);
            // 130: 1패스가 시스루 레이스면 2패스에서 sheer/see-through를
            //      네거티브로 두면 안 된다(중앙만 매끈한 천이 되는 직접 원인).
            //      대신 매끈한 천·이음선을 네거티브로 밀어 1패스 질감에 붙인다.
            String pass2NegativeRaw = (!cleavagePass && !detail.isEmpty())
                    ? (negativePrompt == null ? "" : negativePrompt)
                    : refDeepVPass ? RefDeepVPass.negative(lower)
                    : ImagePromptTranslator.budgetNegative(
                    // 164 피클: exposed nipples를 앞쪽에(budgetNegative가
                    // 하반신 가드를 그보다 앞에 예약한다).
                    "exposed nipples",
                    refDeepVPass ? "high neckline, turtleneck, closed collar"
                            : "high neckline, collar, turtleneck",
                    "flat chest, small bust, modest bust",
                    "separated breasts, wide gap",
                    "asymmetric breasts, uneven bust, lopsided",
                    blackAsked ? "" : "black lace",
                    blackAsked ? "" : "dark shadow on chest",
                    "muddy gray skin",
                    refDeepVPass ? "long sleeves, t-shirt, crew neck, modest, closed shirt"
                            : "button-up shirt, buttons, placket",
                    refFabric ? "" : "sheer, see-through",
                    refFabric
                            ? "smooth plain fabric, flat matte cotton, hard seam line" : "",
                    "blurry, deformed, plastic");
            String pass2Negative = RefRepaint.negative182(
                    pass2NegativeRaw, fallback181());
            String pass2FabricDiag = (!cleavagePass && !detail.isEmpty())
                    ? "p2디테일=" + (detail.length() > 24 ? detail.substring(0, 24) + "…" : detail)
                    : refFabric
                    ? (p1Fabric.sheer ? "p2재질=시스루레이스" : "p2재질=레이스테두리")
                    : "p2재질=기본";
            // 128: 샘플링 전에 자바 힙을 한 번 정리하고 남은 메모리를 진단에 남긴다.
            //      (다음 실기기에서 이 숫자가 2패스 생존 여부를 가른다.)
            System.gc();
            long pass2AvailAfterGc = availMemBytes(context);
            // 168: 참고 깊은V pass2 init에 V 삼각형 피부 씨앗을 심는다.
            // 닫힌 셔츠 init 조건이 강도 80%에서도 닫힌 셔츠를 재생성하던
            // 구조를 끊는다. 피부톤은 합성본 목 옆에서 샘플한다.
            float[] vSeedGeom = null;
            int vSeedSkin = RefRepaint.DEFAULT_SKIN;
            if (refDeepVPass) {
                vSeedGeom = new float[]{
                        (wg[0] * w - left) / (float) side,
                        (jaw * h - top) / (float) side,
                        fb[2] * w / (float) side};
                try {
                    int sampleW = Math.min(256, w);
                    int sampleH = Math.max(1,
                            Math.round(h * (float) sampleW / w));
                    Bitmap small = Bitmap.createScaledBitmap(
                            composited, sampleW, sampleH, true);
                    int[] smallPx = new int[sampleW * sampleH];
                    int[] zeroMask = new int[sampleW * sampleH];
                    small.getPixels(smallPx, 0, sampleW, 0, 0,
                            sampleW, sampleH);
                    int[] sampled = RefRepaint.sampleSkin(smallPx, zeroMask,
                            sampleW, sampleH, wg[0], jaw, fb[2]);
                    if (sampled != null && sampled.length >= 1) {
                        vSeedSkin = sampled[0];
                    }
                    recycleIfOther(small, composited);
                } catch (Throwable ignored) {
                }
            }
            Bitmap generated = inpaintCroppedMask(context, composited, mask2, box,
                    pass2Prompt, pass2Negative, pass2Strength, token, pass2Canvas,
                    pass2Steps, true, vSeedGeom, vSeedSkin, attempt >= 1,
                    lower.contains("lace bra") || lower.contains("lace trim")
                                || lower.contains("lace edge")
                                || lower.contains("lace neckline"),
                    prompt);
            recycleQuietly(mask2);
            mask2 = null;
            if (generated == null) {
                lastPass2Diag = " · pass2=실패(1패스 유지)";
                return null;
            }
            lastPass2Diag = String.format(java.util.Locale.US,
                    " · pass2=넥라인띠크롭%dpx·캔버스%d·강도%d%%·%d스텝"
                            + "·반폭상%.2f/하%.2ffaceW·jaw+%.2f~%.2f·페더%dpx·%s"
                            + "·p2promptTok≈%d·p2negTok≈%d·p2전가용%s·gate=%s·p2색=%s·경로=%s"
                            + "·p2promptFull=[%s]·p2negFull=[%s]·attempt=%d·vSeed=%s%s",
                    side, pass2Canvas, Math.round(pass2Strength * 100), pass2Steps,
                    halfTop / Math.max(0.01f, fb[2]),
                    halfBottom / Math.max(0.01f, fb[2]),
                    bandTop - jaw, bandBottom - jaw, PASS2_FEATHER_PX,
                    pass2FabricDiag,
                    ImagePromptTranslator.estimateTokens(pass2Prompt),
                    ImagePromptTranslator.estimateTokens(pass2Negative),
                    gbText(pass2AvailAfterGc),
                    RefDeepVPass.gateDiag(lastReferenceAsIs, lower), color, p2path,
                    pass2Prompt.replace('\n', ' '), pass2Negative.replace('\n', ' '),
                    attempt, vSeedGeom == null ? "없음"
                            : (attempt >= 1 ? "스캐폴드넓게" : "스캐폴드기본"),
                    lastPass2ScaffoldDiag);
            // 띠 밖은 1패스 합성본 픽셀 그대로, 턱 위는 원본 복원 유지.
            // 합성용 사본만 아래 가장자리 구간을 알파 램프로 눅인다
            // (인페인팅 마스크는 원본 띠 그대로 써서 생성 강도는 유지).
            // 164 피클: 램프도 페더와 같은 32px로 맞춘다.
            Bitmap fullBand = drawBandMask(w, h, 0f, 0f, bandPts);
            // 176: 띠 하단 직선 램프가 가슴 수평 절단선을 남겼다.
            // 곡선 램프(중심 낮고 가장자리 높게)+56px로 눅인다.
            Bitmap blendMask = fullBand == null ? null
                    : rampBandBottom(fullBand, bandBottom, 56,
                            Math.round(wg[0] * w),
                            Math.round(halfBottom * w));
            recycleIfOther(fullBand, blendMask);
            // 168: 합성 마스크에서도 중심 코어 밖 머리카락은 닫아
            // 페더가 머리 위로 생성 결과를 번지게 하지 않는다.
            if (blendMask != null && keepFace) {
                subtractHairFromBand(blendMask, 0, 0, w, h, wg[0], fb[2]);
            }
            if (blendMask == null) {
                recycleQuietly(generated);
                lastPass2Diag = " · pass2=실패(1패스 유지)";
                return null;
            }
            // 164 피클: 2패스 합성 페더 32px(전 방향). 띠 하단이 좁아져
            // (반폭 0.18 faceW) 경계 이음선이 더 눈에 띄므로 넓게 눅인다.
            Bitmap result = compositeMasked(composited, generated, blendMask, prompt,
                    keepFace, PASS2_FEATHER_PX);
            // 합성까지 마쳤으니 2패스 임시본은 바로 돌려준다.
            recycleQuietly(blendMask);
            recycleQuietly(generated);
            return result;
        } catch (IllegalStateException e) {
            if (generationToken.get() != token) throw e;
            lastPass2Diag = " · pass2=실패(1패스 유지)";
            return null;
        } catch (Throwable e) {
            if (generationToken.get() != token) {
                throw new IllegalStateException(cancelMessage());
            }
            lastPass2Diag = " · pass2=실패(1패스 유지)";
            return null;
        }
    }

    /**
     * 168: 마스크에서 중심 코어(0.16×얼굴폭) 밖 머리카락 픽셀을 닫는다.
     * mask는 사진 전체이거나 (offsetX,offsetY)에서 잘린 조각이다.
     * 분할 머리 마스크가 사진과 같은 크기일 때만 동작한다.
     * 닫은 픽셀 수를 돌려준다.
     */
    private static long subtractHairFromBand(Bitmap mask, int offsetX,
                                             int offsetY, int fullW, int fullH,
                                             float cxNorm, float faceWNorm) {
        try {
            if (mask == null || lastSegmentation == null
                    || lastSegmentation.hairMask == null
                    || faceWNorm <= 0.01f) return 0;
            int mw = mask.getWidth(), mh = mask.getHeight();
            // 머리 마스크는 검은 띠 트림 전 원본 크기일 수 있다. 트림
            // 영역으로 잘라 현재 사진 크기에 맞춰야 좌표가 맞는다.
            // (크기가 다르면 조용히 꺼지던 기존 hairPx 경로와 같은 함정)
            Bitmap hairFull = lastSegmentation.hairMask;
            Bitmap hairTemp = null;
            if (hairFull.getWidth() != fullW || hairFull.getHeight() != fullH) {
                int[] trim = lastSegmentation.trimCrop;
                Bitmap cropped = hairFull;
                if (trim != null && trim.length >= 4
                        && trim[0] >= 0 && trim[1] >= 0
                        && trim[0] + trim[2] <= hairFull.getWidth()
                        && trim[1] + trim[3] <= hairFull.getHeight()) {
                    cropped = Bitmap.createBitmap(hairFull,
                            trim[0], trim[1], trim[2], trim[3]);
                }
                hairTemp = (cropped.getWidth() == fullW
                        && cropped.getHeight() == fullH)
                        ? cropped
                        : Bitmap.createScaledBitmap(cropped, fullW, fullH, false);
                if (cropped != hairFull && cropped != hairTemp) {
                    recycleQuietly(cropped);
                }
                hairFull = hairTemp;
            }
            Bitmap hairRegion = (offsetX == 0 && offsetY == 0
                    && mw == fullW && mh == fullH)
                    ? hairFull
                    : Bitmap.createBitmap(hairFull, offsetX, offsetY, mw, mh);
            int[] maskPx = new int[mw * mh];
            int[] hairPx = new int[mw * mh];
            mask.getPixels(maskPx, 0, mw, 0, 0, mw, mh);
            hairRegion.getPixels(hairPx, 0, mw, 0, 0, mw, mh);
            long closed = 0;
            for (int y = 0; y < mh; y++) {
                for (int x = 0; x < mw; x++) {
                    int i = y * mw + x;
                    if (!RefDeepVPass.hairMaskPixel(hairPx[i])) continue;
                    float nx = (offsetX + x + 0.5f) / fullW;
                    float adxFaceW = Math.abs(nx - cxNorm) / faceWNorm;
                    if (!RefDeepVPass.hairProtectedAt(adxFaceW)) continue;
                    if (maskPx[i] != 0xFF000000) closed++;
                    maskPx[i] = 0xFF000000;
                }
            }
            mask.setPixels(maskPx, 0, mw, 0, 0, mw, mh);
            if (hairRegion != hairFull) recycleQuietly(hairRegion);
            // hairTemp는 트림/스케일로 만든 사본이라 항상 여기서 해제한다.
            if (hairTemp != null) recycleQuietly(hairTemp);
            return closed;
        } catch (Throwable e) {
            return 0;
        }
    }

    /**
     * 넥라인 띠 사다리꼴 마스크를 canvasW×canvasH 캔버스에 그린다.
     * pts는 사진 좌표의 네 점 {x1,y1,x2,y2,x3,y3,x4,y4}이고,
     * (offsetX, offsetY)만큼 평행이동해 그린다(크롭 영역을 그릴 때 쓴다).
     * 예전에는 사진 전체 크기로 그린 뒤 box로 잘라 썼는데, 픽셀은 같고
     * 메모리만 13MB씩 더 썼다(128).
     */
    private static Bitmap drawBandMask(int canvasW, int canvasH,
                                       float offsetX, float offsetY, float[] pts) {
        if (canvasW <= 0 || canvasH <= 0 || pts == null || pts.length < 8) return null;
        try {
            Bitmap mask = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(mask);
            canvas.drawColor(android.graphics.Color.BLACK);
            android.graphics.Paint white = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            white.setColor(android.graphics.Color.WHITE);
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(pts[0] - offsetX, pts[1] - offsetY);
            path.lineTo(pts[2] - offsetX, pts[3] - offsetY);
            path.lineTo(pts[4] - offsetX, pts[5] - offsetY);
            path.lineTo(pts[6] - offsetX, pts[7] - offsetY);
            path.close();
            canvas.drawPath(path, white);
            return mask;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 띠 마스크 사본의 아래 가장자리만 rampPx 구간 선형 알파 램프로 눅인다.
     * compositeMasked는 마스크 RGB 최댓값을 알파로 쓰므로 회색값으로 줄인다.
     * 위·옆 가장자리는 건드리지 않는다(넥라인 경계는 또렷해야 한다).
     * bandBottomNorm은 띠 하단의 정규화 y(0~1)다.
     */
    private static Bitmap rampBandBottom(Bitmap mask, float bandBottomNorm,
                                         int rampPx, int cxPx,
                                         int halfBottomPx) {
        try {
            int w = mask.getWidth(), h = mask.getHeight();
            int bottomY = Math.max(0, Math.min(h, Math.round(bandBottomNorm * h)));
            if (bottomY < 2) return mask;
            Bitmap copy = mask.copy(Bitmap.Config.ARGB_8888, true);
            if (copy == null) return mask;
            int[] px = new int[w * h];
            copy.getPixels(px, 0, w, 0, 0, w, h);
            // 176: 곡선 하단 램프(RefRepaint.applyCurvedBandRamp).
            RefRepaint.applyCurvedBandRamp(px, w, h, bottomY, cxPx,
                    halfBottomPx, rampPx);
            copy.setPixels(px, 0, w, 0, 0, w, h);
            return copy;
        } catch (Throwable e) {
            return mask;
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
            lastRunMode = "fallback";
            lastRunSize = size;
            lastRunSteps = 4;
            diagnosticContext = diagnosticContext + " · 폴백 img2img · "
                    + modelDiagModel(context, MODEL_QUALITY);
            Letterbox box = letterbox(src, size);
            byte[] rgb = bitmapToRgb(box.canvas);
            if (stepProgress != null) stepProgress.on(0, 4);
            markSamplingStart(token);
            byte[] out = AdultOutfitIntent.runEngineIfAllowed(prompt,
                    () -> NativeSd.nativeImg2Img(handle, prompt,
                            negativePrompt == null ? "" : negativePrompt, rgb,
                            size, size, Math.min(0.65f, strength), 4, 1.5f,
                            System.currentTimeMillis() % 100000000L));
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

    /** 사진 가장자리의 검은 띠(레터박스)를 잘라낼 영역 {x, y, width, height}. */
    static int[] blackBorderCrop(Bitmap bitmap) {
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

    static Bitmap cropBitmap(Bitmap bitmap, int[] crop) {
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
    /**
     * 옷 변경이면 SelfieMulticlass 분할로 옷 클래스만 내부 영역으로 만든다.
     * 모델이 없으면 첫 사용 때 내려받고, 실패하면 안전하게 예외를 던진다.
     * 배경·표정 지시는 기존 기하 영역을 쓴다.
     */
    public static Bitmap autoMask(Context context, Bitmap source, String prompt)
            throws Exception {
        String lower = prompt == null ? "" : prompt.toLowerCase(java.util.Locale.ROOT);
        boolean clothing = lower.contains("outfit") || lower.contains("clothes")
                || lower.contains("top") || lower.contains("dress") || lower.contains("shirt")
                || lower.contains("jacket") || lower.contains("coat") || lower.contains("bikini")
                || lower.contains("lingerie") || lower.contains("swimwear")
                || lower.contains("sexy") || lower.contains("camisole")
                || lower.contains("cleavage") || lower.contains("neckline")
                || lower.contains("off-shoulder") || lower.contains("lace")
                || lower.contains("옷") || lower.contains("상의") || lower.contains("의상")
                || lower.contains("섹시");
        lastAutoSegUsed = false;
        if (context != null && clothing) {
            AutoSegmentation.Result seg = AutoSegmentation.segmentClothes(context, source);
            lastSegmentation = seg;
            lastAutoSegUsed = true;
            return seg.mask;
        }
        lastSegmentation = null;
        return autoMask(source, prompt);
    }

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
            float bottom = Math.min(0.88f, top + Math.max(0.40f, fy * 2.60f));
            bottom = Math.min(0.88f, Math.max(bottom, top + 0.38f));
            float halfW = Math.max(0.34f, Math.min(0.40f, fr * 1.90f));
            float left = Math.max(0.06f, fcx - halfW);
            float right = Math.min(0.94f, fcx + halfW);
            // 어깨: 몸통보다 살짝 넓은 타원으로 어깨선이 자연스럽게 들어간다.
            canvas.drawOval(new android.graphics.RectF(
                    w * Math.max(0f, fcx - halfW), h * Math.max(top, top - fy * 0.06f),
                    w * Math.min(1f, fcx + halfW), h * bottom), white);
            canvas.drawRoundRect(new android.graphics.RectF(
                    w * left, h * top, w * right, h * bottom),
                    w * 0.08f, w * 0.08f, white);
            // 양옆 바깥 끝만 조금 되돌려 머리카락·팔 라인을 지킨다.
            float edge = Math.min(0.03f, halfW * 0.10f);
            canvas.drawRect(new android.graphics.RectF(
                    w * left, h * top, w * Math.min(1f, left + edge), h * bottom), black);
            canvas.drawRect(new android.graphics.RectF(
                    w * Math.max(0f, right - edge), h * top, w * right, h * bottom), black);
            // 깊은 V넥라인이 들어갈 중앙 쐐기: 가슴 중앙까지 마스크를 열어
            // 모델이 피부·가슴골 라인을 새로 그릴 공간을 만든다.
            // 158 피클: autoMask 옷 분기 옛 쐐기 0.30 잔류를 참고 경로와
            // 같은 반폭 0.11·깊이 턱+0.28로 맞춘다.
            android.graphics.Path wedge = new android.graphics.Path();
            wedge.moveTo(w * (fcx - 0.11f), h * top);
            wedge.lineTo(w * (fcx + 0.11f), h * top);
            wedge.lineTo(w * fcx, h * Math.min(bottom, top + 0.28f));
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
    /**
     * 158: 157 실기기에서 프롬프트가 "gray shirt, short sleeves, deep plunging,
     * visible cleavage"여도 결과가 짙은 녹색 긴소매+가슴골 없음이었다.
     * 인페인팅은 마스크 실루엣을 채우므로, 원본 옷/팔 영역까지 든 마스크는
     * 프롬프트와 무관하게 긴소매를 강제하고, 쐐기가 닫혀 있으면 가슴골이
     * 생길 자리 자체가 없다. 참고 반소매면 몸통 밖 팔 영역을 마스크에서
     * 빼 원본 팔 피부를 복원하고, 참고 깊은 V면 중앙 쐐기를 연다.
     */
    /**
     * 158 재검증(기하 점검): 옛 경계 |dx|>0.36은 마스크 torsoHalf(0.34~0.40)와
     * 겹쳐 잘리는 폭이 0~10%뿐이라 팔 띠(dx 0.20~0.36)가 100% 남아 긴소매
     * 자리가 유지됐다. 경계를 몸통 안쪽으로 좁히되, 피클 손목 비율 분기를
     * 따른다: 손목 띠 옷 비율 ≥0.60이면 원본 긴소매라 마스크에 팔을 포함해
     * 맨팔로 덮어쓰고(경계 0.40=트림 없음), ≤0.30이면 원본 맨팔이라 경계
     * 0.24로 트림해 원본 팔을 복원, 사이는 보류로 경계 0.30 부분 트림.
     */
    static float refTrimBoundary(float wristClothRatio) {
        if (wristClothRatio >= 0.60f) return 0.40f;
        if (wristClothRatio <= 0.30f) return 0.24f;
        return 0.30f;
    }

    static boolean refShortSleeveTrim(float nx, float ny, float fcx, float jaw,
                                      float boundary) {
        // 어깨 캡(턱 아래 10% 이내)은 반소매 자리라 남긴다.
        return ny > jaw + 0.10f && Math.abs(nx - fcx) > boundary;
    }

    /** 손목 띠 옷 비율. 판정은 순수 클래스 WristClothRatio가 한다. */
    private static float wristClothRatio(Bitmap src, float fcx, float jaw) {
        if (src == null) return 0.45f;
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        return WristClothRatio.ratio(px, w, h, fcx, jaw);
    }

    private static Bitmap refTopMaskAdjust(Bitmap src, Bitmap mask, String prompt,
                                           boolean keepFace) {
        if (mask == null || !lastReferenceAsIs || prompt == null) return mask;
        String lower = prompt.toLowerCase(java.util.Locale.ROOT);
        // 161 피클 21:50: 복수형 short sleeves를 못 잡던 정규식 교체.
        boolean shortSleeves = RefDeepVPass.isShortSleeves(lower);
        boolean deepV = lower.contains("deep plunging") || lower.contains("visible cleavage");
        if (!shortSleeves && !deepV) return mask;
        Bitmap copy = mask.copy(Bitmap.Config.ARGB_8888, true);
        if (copy == null) return mask;
        int w = copy.getWidth(), h = copy.getHeight();
        float[] face = src == null ? null : detectFace(src);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, w, h);
        float jaw = jawY(fcy, fy);
        float torsoBottom = Math.min(0.88f, jaw + Math.max(0.40f, fy * 2.60f));
        android.graphics.Canvas canvas = new android.graphics.Canvas(copy);
        android.graphics.Paint black = new android.graphics.Paint();
        black.setColor(android.graphics.Color.BLACK);
        if (deepV) {
            // 가슴골 쐐기: 턱 아래에서 허리 쪽으로 좁아지는 중앙 삼각형만 연다.
            android.graphics.Paint white = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            white.setColor(android.graphics.Color.WHITE);
            // 158 재검증: 쐐기 상단 반폭 0.20(화면 40%)은 머리카락·어깨·
            // 배경까지 열었다. 반폭 0.11(화면 22%), 깊이 턱+0.28로 좁힌다.
            android.graphics.Path wedge = new android.graphics.Path();
            // 160: 159 실기기에서 쐐기가 닫힌 상의를 못 열었다. 반폭·깊이 상향.
            wedge.moveTo(w * (fcx - 0.13f), h * jaw);
            wedge.lineTo(w * (fcx + 0.13f), h * jaw);
            wedge.lineTo(w * fcx, h * Math.min(torsoBottom, jaw + 0.34f));
            wedge.close();
            canvas.drawPath(wedge, white);
            if (keepFace) {
                // 쐐기가 얼굴·턱을 침범하지 않게 턱 위는 다시 닫는다.
                canvas.drawRect(new android.graphics.RectF(0f, 0f, w, h * jaw), black);
            }
        }
        if (shortSleeves) {
            float ratio = wristClothRatio(src, fcx, jaw);
            float boundary = refTrimBoundary(ratio);
            lastRefWristClothRatio = ratio;
            lastRefTrimBoundary = boundary;
            float expandOuter = RefDeepVPass.armExpandOuter(ratio);
            int[] px = new int[w * h];
            copy.getPixels(px, 0, w, 0, 0, w, h);
            int[] srcPx = null;
            if (src != null && src.getWidth() == w && src.getHeight() == h) {
                srcPx = new int[w * h];
                src.getPixels(srcPx, 0, w, 0, 0, w, h);
            }
            int[] clothesPx = null;
            int[] hairPx = null;
            if (lastSegmentation != null && lastSegmentation.clothesMask != null
                    && lastSegmentation.clothesMask.getWidth() == w
                    && lastSegmentation.clothesMask.getHeight() == h) {
                clothesPx = new int[w * h];
                lastSegmentation.clothesMask.getPixels(clothesPx, 0, w, 0, 0, w, h);
            }
            // 161 피클 22:44: hairMask는 코리도 유무와 무관하게 읽어
            // 어두운 옷 채움 경로에서도 흑발을 제외한다.
            if (lastSegmentation != null && lastSegmentation.hairMask != null
                    && lastSegmentation.hairMask.getWidth() == w
                    && lastSegmentation.hairMask.getHeight() == h) {
                hairPx = new int[w * h];
                lastSegmentation.hairMask.getPixels(hairPx, 0, w, 0, 0, w, h);
            }
            long armFill = 0;
            long armHairSkip = 0;
            // 164 피클: 팔 확장 하한 jaw+0.38→jaw+0.28. 아래쪽까지
            // 열면 손·컵 구간과 겹쳐 원본 복원이 흔들린다.
            float armBottom = Math.min(torsoBottom, jaw + 0.28f);
            for (int y = 0; y < h; y++) {
                float ny = (float) y / h;
                for (int x = 0; x < w; x++) {
                    float nx = (float) x / w;
                    float adx = Math.abs(nx - fcx);
                    // 161 피클 코리도: 분할 옷 클래스 픽셀은 ny 0.95까지 연다
                    // (머리카락 클래스 제외). 대각 전완이 세로 고리 밖에서
                    // 잠기던 것을 클래스 경계로 연다.
                    if (clothesPx != null && ny > jaw + RefDeepVPass.CORRIDOR_TOP_OFFSET && ny <= 0.95f // 162 피클: 칼라띠 잠금 해소
                            && adx >= 0.12f
                            && ((clothesPx[y * w + x] >> 16) & 0xFF) > 32
                            && (hairPx == null
                                || !RefDeepVPass.hairMaskPixel(hairPx[y * w + x]))) {
                        if (px[y * w + x] != 0xFFFFFFFF) armFill++;
                        px[y * w + x] = 0xFFFFFFFF;
                        continue;
                    }
                    // 161: 손목 비율과 무관하게 어두운 옷 픽셀(원본 긴소매·
                    // 어두운 상의 옆면)은 마스크에 채운다. 160에서 이 틈이
                    // 원본 긴소매·남색을 그대로 복원했다. 피부·초록·갈색 제외.
                    if (srcPx != null) {
                        int sp = srcPx[y * w + x];
                        if (RefDeepVPass.armGarmentPixel(nx, ny, fcx, jaw,
                                (sp >> 16) & 0xFF, (sp >> 8) & 0xFF, sp & 0xFF)) {
                            // 161 피클 22:44: 코리도와 같은 hairMask 제외.
                            // 빠진 픽셀 수를 진단에 남겨 과열림/부족을 가린다.
                            if (hairPx != null
                                    && RefDeepVPass.hairMaskPixel(hairPx[y * w + x])) {
                                armHairSkip++;
                            } else {
                                if (px[y * w + x] != 0xFFFFFFFF) armFill++;
                                px[y * w + x] = 0xFFFFFFFF;
                            }
                            continue;
                        }
                    }
                    if (expandOuter > 0f) {
                        // 160: 원본 긴소매면 팔 영역을 마스크에 넣어 맨팔로
                        // 다시 그린다. 트림(마스크 제거)은 원본 소매 복원이라
                        // 반소매가 될 수 없었다(159 실기기). 어깨 캡 아래부터
                        // 손·컵 보호 구간 전까지만 연다.
                        // 168델타 P0①: 사각형 확장이 배경까지 열어 전완피부
                        // 칠이 배경에 번졌다. 옷 실루엣(옷 마스크) 안쪽,
                        // 마스크가 없으면 옷처럼 보이는 원본 픽셀만 연다.
                        if (ny > jaw + 0.10f && ny < armBottom
                                && adx > boundary && adx <= expandOuter
                                && srcPx != null
                                && RefRepaint.forearmPaintAllowed(
                                        srcPx[y * w + x],
                                        clothesPx != null
                                                && ((clothesPx[y * w + x] >> 16)
                                                        & 0xFF) > 32,
                                        clothesPx != null)) {
                            px[y * w + x] = 0xFFFFFFFF;
                        }
                    } else if (refShortSleeveTrim(nx, ny, fcx, jaw, boundary)) {
                        px[y * w + x] = 0xFF000000;
                    }
                }
            }
            // 168델타 P0①②: 마스크를 옷 실루엣+넥라인 쐐기로 축소한다.
            // 전완/옆 영역에서 옷 클래스도 어두운 옷 픽셀도 아닌 열린
            // 픽셀(배경·피부)은 닫고, 목 곡선 위 비옷 픽셀도 닫아
            // 상단이 턱선 가로 직선이 되지 않게 한다.
            {
                long shrink = 0;
                float faceW = Math.max(0.05f, fr * 2f);
                for (int y = 0; y < h; y++) {
                    float ny = (float) y / h;
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        if (px[i] != 0xFFFFFFFF) continue;
                        float nx = (float) x / w;
                        float adx = Math.abs(nx - fcx);
                        boolean clothesOpen = clothesPx != null
                                && ((clothesPx[i] >> 16) & 0xFF) > 32;
                        boolean aboveCurve = !clothesOpen
                                && !RefRepaint.belowNeckCurve(
                                        ny, jaw, adx / faceW);
                        boolean lateralBg = clothesPx != null
                                && !clothesOpen
                                && ny > jaw + 0.10f && adx > boundary
                                && (srcPx == null
                                    || !RefDeepVPass.armGarmentPixel(
                                            nx, ny, fcx, jaw,
                                            (srcPx[i] >> 16) & 0xFF,
                                            (srcPx[i] >> 8) & 0xFF,
                                            srcPx[i] & 0xFF));
                        if (aboveCurve || lateralBg) {
                            px[i] = 0xFF000000;
                            shrink++;
                        }
                    }
                }
                lastRefMaskShrinkPct = w * h == 0 ? 0f
                        : shrink * 100f / (w * h);
            }
            // 162 피클: 최종 마스크 기준 칼라띠/어깨띠/팔 총 개방% (신규 개방 아님)
            {
                long cTot=0,cOpen=0,sTot=0,sOpen=0,aTot=0,aOpen=0;
                for (int y = 0; y < h; y++) {
                    float ny = (float) y / h;
                    for (int x = 0; x < w; x++) {
                        float adx = Math.abs((float) x / w - fcx);
                        boolean open = px[y * w + x] == 0xFFFFFFFF;
                        if (ny >= jaw + 0.02f && ny <= jaw + 0.08f && adx < 0.13f) { cTot++; if (open) cOpen++; }
                        if (ny > jaw + 0.08f && ny <= jaw + 0.22f && adx >= 0.15f && adx <= 0.58f) { sTot++; if (open) sOpen++; }
                        if (ny > jaw + 0.03f && ny <= 0.95f && adx >= 0.12f) { aTot++; if (open) aOpen++; }
                    }
                }
                lastCollarBandOpenPct = cTot == 0 ? -1f : cOpen * 100f / cTot;
                lastShoulderBandOpenPct = sTot == 0 ? -1f : sOpen * 100f / sTot;
                lastArmOpenPct = aTot == 0 ? -1f : aOpen * 100f / aTot;
            }
            lastRefArmFillPct = w * h == 0 ? 0f : armFill * 100f / (w * h);
            lastRefArmHairSkipPct = w * h == 0 ? 0f : armHairSkip * 100f / (w * h);
            copy.setPixels(px, 0, w, 0, 0, w, h);
            if (keepFace) {
                android.graphics.Canvas guard = new android.graphics.Canvas(copy);
                guard.drawRect(new android.graphics.RectF(0f, 0f, w, h * jaw), black);
            }
        }
        if (deepV && !shortSleeves && keepFace) {
            // 168델타 P0②: 반소매가 아닌 깊은V 판도 쐐기 상단을 목
            // 곡선 아래로 제한한다(옷 실루엣 픽셀은 예외).
            try {
                int[] px = new int[w * h];
                copy.getPixels(px, 0, w, 0, 0, w, h);
                int[] clothesPx = null;
                if (lastSegmentation != null
                        && lastSegmentation.clothesMask != null
                        && lastSegmentation.clothesMask.getWidth() == w
                        && lastSegmentation.clothesMask.getHeight() == h) {
                    clothesPx = new int[w * h];
                    lastSegmentation.clothesMask.getPixels(
                            clothesPx, 0, w, 0, 0, w, h);
                }
                float faceW = Math.max(0.05f, fr * 2f);
                long shrink = 0;
                for (int y = 0; y < h; y++) {
                    float ny = (float) y / h;
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        if (px[i] != 0xFFFFFFFF) continue;
                        boolean clothesOpen = clothesPx != null
                                && ((clothesPx[i] >> 16) & 0xFF) > 32;
                        float adx = Math.abs((float) x / w - fcx);
                        if (!clothesOpen && !RefRepaint.belowNeckCurve(
                                ny, jaw, adx / faceW)) {
                            px[i] = 0xFF000000;
                            shrink++;
                        }
                    }
                }
                lastRefMaskShrinkPct = w * h == 0 ? 0f
                        : shrink * 100f / (w * h);
                copy.setPixels(px, 0, w, 0, 0, w, h);
            } catch (Throwable ignored) {
            }
        }
        // 168: 쐐기 삼각형·팔 확장이 연 중심 코어 밖 머리카락을 마지막에
        // 닫는다. 167 hairEaten%=28.6의 주범이 이 무조건 열림이었다.
        // 얼굴폭은 fr*2 근사(분할 얼굴원 반경=얼굴폭/2)다.
        if (keepFace) {
            long closed = subtractHairFromBand(copy, 0, 0, w, h, fcx, fr * 2f);
            lastRefHairProtectPct = w * h == 0 ? 0f
                    : closed * 100f / (w * h);
        }
        return copy;
    }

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
        float torsoHalf = Math.max(0.34f, Math.min(0.40f, fr * 1.90f));
        // v0.10.26: 얼굴 그대로면 마스크 상단은 턱선 아래(fcy+fy*1.05)부터다.
        // 얼굴도 바꾸는 경우에만 예전처럼 목선 위쪽까지 연다.
        float torsoTop = keepFace ? Math.max(0f, Math.min(0.80f, jaw))
                : Math.min(0.40f, fcy + fy * 0.30f);
        float torsoBottom = Math.min(0.88f, torsoTop + Math.max(0.40f, fy * 2.60f));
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
                    if (adx < (deepNeck ? 0.30f : 0.08f) || adx > torsoHalf) continue;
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
            // 158 피클: protectClothingMask 옛 쐐기 0.30 잔류도 반폭
            // 0.11·깊이 턱+0.28로 맞춘다.
            android.graphics.Path wedge = new android.graphics.Path();
            wedge.moveTo(w * (fcx - 0.11f), h * torsoTop);
            wedge.lineTo(w * (fcx + 0.11f), h * torsoTop);
            wedge.lineTo(w * fcx, h * Math.min(torsoBottom, torsoTop + 0.28f));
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
        if (!lastAutoSegUsed || lastSegmentation == null) {
            drawFaceClip(canvas, copy.getWidth(), copy.getHeight(), fcx, fcy, fr, black);
        }
        // 분할 마스크는 얼굴 18px·머리카락 5~9px 보호 팽창이 이미 적용됐다.
        // 추정 타원을 또 지우면 목선·옷 커버리지가 무너진다. 턱선 위 가드만 유지한다.
        // v0.10.26: 턱선 위 전폭 가드를 되살렸다. v0.10.25에서 전폭 rect를
        // 빼고 세로 오프셋까지 가로 기준으로 잘못 잡아, 얼굴 그대로인데도
        // 얼굴이 생성 영역에 들어가 다른 사람이 됐다. 턱선(fcy+fy*1.05)
        // 아래 목선·쇄골·가슴 마스크는 그대로 열어 둔다.
        float fy = faceFy(fr, copy.getWidth(), copy.getHeight());
        float jaw = lastAutoSegUsed && lastSegmentation != null
                ? lastSegmentation.jawYFor(copy.getWidth(), copy.getHeight())
                : jawY(fcy, fy);
        android.graphics.Paint guard = new android.graphics.Paint();
        guard.setColor(android.graphics.Color.BLACK);
        canvas.drawRect(new android.graphics.RectF(
                0f, 0f, copy.getWidth(),
                copy.getHeight() * Math.max(0f, Math.min(1f, jaw))), guard);
        return copy;
    }

    /** 최종 합성에서 얼굴·머리카락을 원본 픽셀 100%로 되돌린다. */
    private static void restoreFaceAndHair(Bitmap original, int[] origPx, int[] resPx,
                                           int w, int h, boolean clothingChange) {
        long bandTotal = 0, bandReverted = 0;
        float[] face = detectFace(original);
        float fcx = face != null ? face[0] : 0.5f;
        float fcy = face != null ? face[1] : 0.24f;
        float fr = face != null ? face[2] : 0.20f;
        float fy = faceFy(fr, w, h);
        float jaw = lastAutoSegUsed && lastSegmentation != null
                ? lastSegmentation.jawYFor(w, h) : jawY(fcy, fy);
        for (int y = 0; y < h; y++) {
            float ny = (float) y / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                // v0.10.26: 얼굴 그대로면 턱선 위 픽셀은 무조건 원본이다.
                // 생성 결과가 얼굴·머리카락·배경 상단을 바꿔도 합성에서 버린다.
                // 176: 턱선 가로 직선에서 원본 100%로 점프하던 복원이
                // 가슴 수평 사각 경계를 만들었다(175). 턱 위는 원본
                // 그대로, 턱 아래 0.025 구간은 smoothstep으로 넘어간다.
                if (ny < jaw) {
                    resPx[i] = origPx[i];
                    continue;
                }
                float jawFactor = RefRepaint.jawBlendFactor(ny, jaw, 0.025f);
                if (jawFactor < 1f) {
                    resPx[i] = blend(origPx[i], resPx[i], jawFactor);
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
                // 105 P1: 중앙 쐐기 안에서는 어두운 픽셀 복원을 끈다.
                // 안 끄면 방금 그린 넥라인 위에 원본 검은 천을 도로 붙인다.
                boolean inWedge = false;
                if (lastAutoSegUsed && lastSegmentation != null
                        && lastSegmentation.wedge != null) {
                    // 합성 원본은 트림된 사진이라 쐐기 비율 좌표가 그대로 맞는다.
                    float[] wg = lastSegmentation.wedge;
                    if (ny >= wg[1] && ny <= wg[2]) {
                        float t = wg[2] > wg[1] ? (ny - wg[1]) / (wg[2] - wg[1]) : 0f;
                        float half = wg[3] + (wg[4] - wg[3]) * t;
                        inWedge = Math.abs(nx - wg[0]) <= half;
                    }
                }
                // 109(피클): 옷 변경이면 턱 아래 휘도 복원을 끈다. 이 밴드가
                // 목선 양옆에 원본 검은 천을 도로 붙여 소매·옷깃이 그대로
                // 남고 경계가 비대칭해졌다. 턱 위는 위에서 전부 원본 복원이다.
                if (!inWedge && adx > fr * 0.70f && adx < fr * 1.30f
                        && ny > fcy - fy * 0.40f && ny < fcy + fy * 1.60f) {
                    bandTotal++;
                    if (!clothingChange) {
                        int p = origPx[i];
                        int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                        int lum = (r * 77 + g * 151 + b * 28) >> 8;
                        if (lum < 80) { resPx[i] = origPx[i]; bandReverted++; }
                    }
                }
            }
        }
        lastBandRevPct = bandTotal == 0 ? 0f : bandReverted * 100f / bandTotal;
    }

    // (bandRev 계산은 restoreFaceAndHair 끝에서 lastBandRevPct에 남긴다)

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
        // 128: 예전엔 alpha·tmp·out 세 배열을 새로 만들었다. 사진 1600×2048이면
        //      int 배열이 13MB씩이라 합성 한 번에 52MB가 잡혔다(2패스 무렵 종료의 피크).
        //      호출자가 넘긴 px는 이후 다시 쓰지 않으므로 가로 패스는 tmp에,
        //      세로 패스 결과는 px에 바로 쓴다(배열 1개·재할당 1번 절약).
        int[] tmp = new int[w * h];
        {
            int[] alpha = new int[w * h];
            for (int i = 0; i < px.length; i++) {
                alpha[i] = Math.max((px[i] >> 16) & 0xFF,
                        Math.max((px[i] >> 8) & 0xFF, px[i] & 0xFF));
            }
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
        }
        int[] out = px;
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
    private static Bitmap compositeMasked(Bitmap source, Bitmap generated, Bitmap mask,
                                          String prompt, boolean keepFace) {
        return compositeMasked(source, generated, mask, prompt, keepFace, 5);
    }

    /**
     * featherRadius는 마스크 경계를 눅이는 블러 반경이다. 1패스는 5px(111: 8px가
     * 얇은 소매 띠를 반씩 섞었다), 2패스는 PASS2_FEATHER_PX(130)을 쓴다.
     */
    private static Bitmap compositeMasked(Bitmap source, Bitmap generated, Bitmap mask,
                                          String prompt, boolean keepFace, int featherRadius) {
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
        // 111(피클): 8px 페더가 얇은 소매 띠를 반씩 원본 검정과 섞었다 → 1패스 기본 5px.
        // 168 구역별 페더: 목 중앙은 넓은 블러+턱선 안쪽 램프로 사각 경계를
        // 없애고, 소매 구역은 기본 반경을 유지한다(RefRepaint.zonedFeatherAlpha).
        // 기하를 못 구하면 기존 단일 블러로 폴백한다.
        int[] alpha = null;
        if (featherRadius > 0 && keepFace) {
            float[] geom = scaffoldGeometry(original);
            if (geom != null) {
                alpha = RefRepaint.zonedFeatherAlpha(maskPx, w, h,
                        geom[0], geom[1], geom[2], featherRadius);
                String diag = String.format(java.util.Locale.US,
                        "·feather=구역별(기본%dpx·목램프%dpx)",
                        featherRadius, RefRepaint.neckRampPx(w, geom[2]));
                if (!lastCompositeDiag.contains(diag)) {
                    lastCompositeDiag = lastCompositeDiag + diag;
                }
            }
        }
        if (alpha == null && featherRadius > 0) {
            maskPx = boxBlurAlpha(maskPx, w, h, featherRadius);
        }
        for (int i = 0; i < origPx.length; i++) {
            int v = alpha != null ? alpha[i]
                    : Math.max((maskPx[i] >> 16) & 0xFF,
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
            restoreFaceAndHair(original, origPx, resPx, w, h, isClothingPrompt(prompt));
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

    /** 얼굴 검출. 여러 크기로 시도하고, 실패하면 null(추정치로 진행하지 않는다). */
    private static float[] detectFace(Bitmap bitmap) {
        if (bitmap == null) return null;
        AutoSegmentation.Result seg = lastSegmentation;
        if (seg != null) return seg.faceCircleFor(bitmap.getWidth(), bitmap.getHeight());
        int[] widths = {320, 640, 960, 480};
        for (int target : widths) {
            try {
                int w = Math.min(target, bitmap.getWidth() / 2 * 2);
                if (w < 32) continue;
                int h = Math.max(32, bitmap.getHeight() * w / bitmap.getWidth());
                Bitmap small = Bitmap.createScaledBitmap(bitmap, w, h, true)
                        .copy(Bitmap.Config.RGB_565, false);
                android.media.FaceDetector detector = new android.media.FaceDetector(w, h, 1);
                android.media.FaceDetector.Face[] faces = new android.media.FaceDetector.Face[1];
                if (detector.findFaces(small, faces) < 1 || faces[0] == null) continue;
                if (faces[0].confidence() < 0.30f) continue;
                android.graphics.PointF mid = new android.graphics.PointF();
                faces[0].getMidPoint(mid);
                float eye = faces[0].eyesDistance();
                return new float[]{mid.x / w, mid.y / h,
                        Math.max(0.10f, Math.min(0.35f, eye * 1.6f / w))};
            } catch (Throwable ignored) {
            }
        }
        return null;
    }


    // 164: 참조 편집 전용 엔진과 전용 헬퍼(matchBorderColor·
    // outsideDiffPct)는 폰 완주 실측이 없어 제거했다. SD 경로만 남는다.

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
