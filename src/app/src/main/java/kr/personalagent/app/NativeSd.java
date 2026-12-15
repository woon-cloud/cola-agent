package kr.personalagent.app;

/**
 * 콜라 전용 img2img 네이티브 엔진 (stable-diffusion.cpp, MIT).
 * llmedge에는 img2img API가 없어 전용 JNI(libcola_sd.so)로 직접 호출한다.
 * 취소는 요청만 보내고, 컨텍스트 해제는 생성 스레드가 끝난 뒤에만 한다.
 */
final class NativeSd {
    private static volatile boolean libraryLoaded = false;
    private static volatile boolean libraryFailed = false;
    private static volatile String lastLoadError = "";
    static String lastLoadError() { return lastLoadError; }

    private NativeSd() {}

    static synchronized boolean available() {
        if (libraryLoaded) return true;
        if (libraryFailed) return false;
        try {
            System.loadLibrary("cola_sd");
            libraryLoaded = true;
            return true;
        } catch (Throwable e) {
            lastLoadError = String.valueOf(e);
            libraryFailed = true;
            return false;
        }
    }

    static native long nativeCreate(String modelPath, int threads, boolean useVulkan);

    static native byte[] nativeImg2Img(long ctx, String prompt, String negativePrompt,
                                       byte[] rgb, int width, int height,
                                       float strength, int steps, float cfg, long seed);

    /** 마스크 인페인팅. maskGray는 width*height 바이트, 255=바꿀 영역, 0=원본 유지. */
    static native byte[] nativeInpaint(long ctx, String prompt, String negativePrompt,
                                       byte[] rgb, byte[] maskGray, int width, int height,
                                       float strength, int steps, float cfg, long seed);

    static native byte[] nativeTxt2Img(long ctx, String prompt, int width, int height,
                                       int steps, float cfg, long seed);

    static native long nativeCreateKlein(String diffusionPath, String llmPath, String vaePath, int threads);
    static native byte[] nativeRefEdit(long ctx, String prompt, byte[] rgb, int width, int height, int steps, long seed);
    static native void nativeCancel(long ctx);

    /** 진행률 콜백이 기록한 현재 샘플링 스텝/전체 스텝. 아직 없으면 0. */
    static native int nativeProgressStep();

    static native int nativeProgressTotal();

    static native void nativeDestroy(long ctx);

    /** 실제 옵션 적용 결과: batched=ok|fail conv=ok|fail vae_tile=on|off */
    static native String nativeOptionStatus();

    static native String nativeLastError();
}
