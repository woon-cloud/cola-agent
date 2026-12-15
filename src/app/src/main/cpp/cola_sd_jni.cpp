// 콜라 전용 img2img JNI.
// stable-diffusion.cpp (MIT, leejet) C API를 감싼다.
// 취소는 sd_cancel_generation으로 요청만 보내고, 컨텍스트 해제는
// 생성 스레드가 끝난 뒤에만 한다 (use-after-free 방지).
#include <jni.h>
#include <atomic>
#include <cstring>
#include <string>

#include "stable-diffusion.h"

namespace {

std::string lastError() {
    const char* err = sd_get_last_error();
    return err ? std::string(err) : std::string("unknown error");
}

bool setOk(sd_status_t status) { return status == SD_STATUS_OK; }

// 진행률 콜백이 기록하는 현재 샘플링 스텝. Java가 폴링해 화면에 보여준다.
std::atomic<int> progressStep{0};
std::atomic<int> progressTotal{0};
// 진단용 실제 옵션 적용 결과. 하드코딩 문자열로 성공한 척하지 않는다.
std::atomic<bool> batchedCfgOk{false};
std::atomic<bool> convDirectOk{false};
std::atomic<bool> vaeTilingOn{false};

void onProgress(const sd_generation_progress_t* progress, void*) {
    if (!progress || !progress->stage) return;
    if (std::strcmp(progress->stage, "sampling") == 0) {
        progressStep.store(static_cast<int>(progress->completed));
        progressTotal.store(static_cast<int>(progress->total));
    }
}

}  // namespace

extern "C" {

static sd_ctx_t* createCtx(const char* path, jint threads, bool cpuOnly) {
    sd_ctx_opt_t* opt = sd_ctx_opt_create();
    sd_ctx_t* ctx = nullptr;
    bool ok = opt != nullptr &&
              setOk(sd_opt_set_string(opt, "model_path", path)) &&
              setOk(sd_opt_set_int(opt, "n_threads", threads > 0 ? threads : 4));
    if (ok) {
        // 속도 옵션은 ok 체인 밖에 둔다. 한 옵션이 거부돼도 생성 자체는
        // 계속하고, 실제 반환값을 진단에 그대로 남긴다.
        batchedCfgOk.store(setOk(sd_opt_set_bool(opt, "batched_cfg", true)));
        bool diffusionConv = setOk(sd_opt_set_bool(opt, "diffusion_conv_direct", true));
        bool vaeConv = setOk(sd_opt_set_bool(opt, "vae_conv_direct", true));
        convDirectOk.store(diffusionConv && vaeConv);
    }
    if (ok && cpuOnly) {
        // 안전 모드: GPU(Vulkan)를 끄고 CPU만 쓴다.
        ok = setOk(sd_opt_set_string(opt, "backend", "*=cpu")) &&
             setOk(sd_opt_set_string(opt, "params_backend", "*=cpu"));
    }
    // cpuOnly가 아니면 backend를 지정하지 않아 ggml이 GPU(Vulkan)를 먼저 고른다.
    if (ok) ok = setOk(sd_ctx_create(opt, &ctx));
    if (ok && ctx) {
        // 샘플링 진행률을 Java가 읽을 수 있게 콜백을 건다. 프리뷰는 끈다.
        sd_progress_options_t progressOpt{};
        progressOpt.console_progress = false;
        progressOpt.preview.mode = "none";
        progressOpt.preview.interval = 0;
        progressOpt.preview.denoised = false;
        progressOpt.preview.noisy = false;
        sd_ctx_set_progress_callback(ctx, onProgress, nullptr, &progressOpt);
    }
    if (opt) sd_opt_free(opt);
    if (!ok || !ctx) {
        if (ctx) sd_ctx_free(ctx);
        return nullptr;
    }
    return ctx;
}

JNIEXPORT jlong JNICALL
Java_kr_personalagent_app_NativeSd_nativeCreate(JNIEnv* env, jclass, jstring modelPath,
                                                jint threads, jboolean useVulkan) {
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (!path) return 0;
    sd_ctx_t* ctx = createCtx(path, threads, !useVulkan);
    if (!ctx && useVulkan) {
        // Vulkan 초기화가 실패하면 CPU로 한 번 더 시도한다.
        ctx = createCtx(path, threads, true);
    }
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(ctx);
}

// maskGray가 nullptr이면 일반 img2img, 있으면 mask_image 인페인팅.
// 마스크 255=바꿀 영역, 0=원본 유지 (stable-diffusion.cpp 규약).
static jbyteArray img2imgImpl(JNIEnv* env, jlong ctxHandle,
                              jstring prompt, jstring negativePrompt,
                              jbyteArray rgb, jbyteArray maskGray, jint width, jint height,
                              jfloat strength, jint steps, jfloat cfg, jlong seed) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(ctxHandle);
    if (!ctx || !rgb || width <= 0 || height <= 0) return nullptr;
    const char* promptChars = env->GetStringUTFChars(prompt, nullptr);
    const char* negativeChars =
            negativePrompt ? env->GetStringUTFChars(negativePrompt, nullptr) : nullptr;
    jbyte* pixels = env->GetByteArrayElements(rgb, nullptr);
    jbyte* maskPixels = maskGray ? env->GetByteArrayElements(maskGray, nullptr) : nullptr;
    if (!promptChars || !pixels || (maskGray && !maskPixels)) {
        if (promptChars) env->ReleaseStringUTFChars(prompt, promptChars);
        if (negativeChars) env->ReleaseStringUTFChars(negativePrompt, negativeChars);
        if (pixels) env->ReleaseByteArrayElements(rgb, pixels, JNI_ABORT);
        if (maskPixels) env->ReleaseByteArrayElements(maskGray, maskPixels, JNI_ABORT);
        return nullptr;
    }

    int64_t shape[3] = {3, width, height};
    sd_tensor_t* initImage = sd_tensor_create(
            SD_TENSOR_U8, 3, shape, pixels, static_cast<size_t>(width) * height * 3);
    env->ReleaseByteArrayElements(rgb, pixels, JNI_ABORT);
    sd_tensor_t* maskImage = nullptr;
    if (maskPixels) {
        int64_t maskShape[3] = {1, width, height};
        maskImage = sd_tensor_create(
                SD_TENSOR_U8, 3, maskShape, maskPixels,
                static_cast<size_t>(width) * height);
        env->ReleaseByteArrayElements(maskGray, maskPixels, JNI_ABORT);
    }
    if (!initImage || (maskGray && !maskImage)) {
        if (initImage) sd_tensor_free(initImage);
        if (maskImage) sd_tensor_free(maskImage);
        env->ReleaseStringUTFChars(prompt, promptChars);
        if (negativeChars) env->ReleaseStringUTFChars(negativePrompt, negativeChars);
        return nullptr;
    }

    sd_img_gen_opt_t* opt = sd_img_gen_opt_create();
    sd_result_t* result = nullptr;
    bool ok = opt != nullptr &&
              setOk(sd_opt_set_string(opt, "prompt", promptChars)) &&
              setOk(sd_opt_set_int(opt, "width", width)) &&
              setOk(sd_opt_set_int(opt, "height", height)) &&
              setOk(sd_opt_set_int(opt, "seed", seed)) &&
              setOk(sd_opt_set_int(opt, "sample.steps", steps > 0 ? steps : 1)) &&
              setOk(sd_opt_set_float(opt, "sample.guidance.txt_cfg", cfg)) &&
              setOk(sd_opt_set_float(opt, "strength", strength)) &&
              setOk(sd_opt_set_bool(opt, "vae_tiling.enabled", false)) &&
              setOk(sd_opt_set_tensor(opt, "init_image", initImage));
    if (ok && negativeChars && negativeChars[0] != '\0') {
        ok = setOk(sd_opt_set_string(opt, "negative_prompt", negativeChars));
    }
    if (ok && maskImage) {
        ok = setOk(sd_opt_set_tensor(opt, "mask_image", maskImage));
    }
    sd_tensor_free(initImage);
    if (maskImage) sd_tensor_free(maskImage);
    if (ok) {
        ok = setOk(sd_generate_image(ctx, opt, &result));
    }
    if (opt) sd_opt_free(opt);
    env->ReleaseStringUTFChars(prompt, promptChars);
    if (negativeChars) env->ReleaseStringUTFChars(negativePrompt, negativeChars);

    jbyteArray out = nullptr;
    if (ok && result && sd_result_get_image_count(result) > 0) {
        const sd_tensor_t* image = sd_result_get_image(result, 0);
        if (image) {
            size_t bytes = sd_tensor_byte_size(image);
            const void* data = sd_tensor_data(image);
            if (data && bytes == static_cast<size_t>(width) * height * 3) {
                out = env->NewByteArray(static_cast<jsize>(bytes));
                if (out) {
                    env->SetByteArrayRegion(out, 0, static_cast<jsize>(bytes),
                                            static_cast<const jbyte*>(data));
                }
            }
        }
    }
    if (result) sd_result_free(result);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_kr_personalagent_app_NativeSd_nativeImg2Img(JNIEnv* env, jclass, jlong ctxHandle,
                                                 jstring prompt, jstring negativePrompt,
                                                 jbyteArray rgb, jint width, jint height,
                                                 jfloat strength, jint steps, jfloat cfg,
                                                 jlong seed) {
    return img2imgImpl(env, ctxHandle, prompt, negativePrompt, rgb, nullptr,
                       width, height, strength, steps, cfg, seed);
}

JNIEXPORT jbyteArray JNICALL
Java_kr_personalagent_app_NativeSd_nativeInpaint(JNIEnv* env, jclass, jlong ctxHandle,
                                                 jstring prompt, jstring negativePrompt,
                                                 jbyteArray rgb, jbyteArray maskGray,
                                                 jint width, jint height,
                                                 jfloat strength, jint steps, jfloat cfg,
                                                 jlong seed) {
    return img2imgImpl(env, ctxHandle, prompt, negativePrompt, rgb, maskGray,
                       width, height, strength, steps, cfg, seed);
}

JNIEXPORT jbyteArray JNICALL
Java_kr_personalagent_app_NativeSd_nativeTxt2Img(JNIEnv* env, jclass, jlong ctxHandle,
                                                 jstring prompt, jint width, jint height,
                                                 jint steps, jfloat cfg, jlong seed) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(ctxHandle);
    if (!ctx || width <= 0 || height <= 0) return nullptr;
    const char* promptChars = env->GetStringUTFChars(prompt, nullptr);
    if (!promptChars) return nullptr;
    sd_img_gen_opt_t* opt = sd_img_gen_opt_create();
    sd_result_t* result = nullptr;
    bool ok = opt != nullptr &&
              setOk(sd_opt_set_string(opt, "prompt", promptChars)) &&
              setOk(sd_opt_set_int(opt, "width", width)) &&
              setOk(sd_opt_set_int(opt, "height", height)) &&
              setOk(sd_opt_set_int(opt, "seed", seed)) &&
              setOk(sd_opt_set_int(opt, "sample.steps", steps > 0 ? steps : 1)) &&
              setOk(sd_opt_set_float(opt, "sample.guidance.txt_cfg", cfg)) &&
              setOk(sd_opt_set_bool(opt, "vae_tiling.enabled", false));
    if (ok) ok = setOk(sd_generate_image(ctx, opt, &result));
    if (opt) sd_opt_free(opt);
    env->ReleaseStringUTFChars(prompt, promptChars);
    jbyteArray out = nullptr;
    if (ok && result && sd_result_get_image_count(result) > 0) {
        const sd_tensor_t* image = sd_result_get_image(result, 0);
        if (image) {
            size_t bytes = sd_tensor_byte_size(image);
            const void* data = sd_tensor_data(image);
            if (data && bytes == static_cast<size_t>(width) * height * 3) {
                out = env->NewByteArray(static_cast<jsize>(bytes));
                if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(bytes),
                                                 static_cast<const jbyte*>(data));
            }
        }
    }
    if (result) sd_result_free(result);
    return out;
}

JNIEXPORT void JNICALL
Java_kr_personalagent_app_NativeSd_nativeCancel(JNIEnv*, jclass, jlong ctxHandle) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(ctxHandle);
    if (ctx) sd_cancel_generation(ctx, SD_CANCEL_ALL);
}

JNIEXPORT void JNICALL
Java_kr_personalagent_app_NativeSd_nativeDestroy(JNIEnv*, jclass, jlong ctxHandle) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(ctxHandle);
    if (ctx) sd_ctx_free(ctx);
}

JNIEXPORT jint JNICALL
Java_kr_personalagent_app_NativeSd_nativeProgressStep(JNIEnv*, jclass) {
    return progressStep.load();
}

JNIEXPORT jint JNICALL
Java_kr_personalagent_app_NativeSd_nativeProgressTotal(JNIEnv*, jclass) {
    return progressTotal.load();
}

JNIEXPORT jstring JNICALL
Java_kr_personalagent_app_NativeSd_nativeOptionStatus(JNIEnv* env, jclass) {
    std::string status = std::string("batched=") + (batchedCfgOk.load() ? "ok" : "fail")
            + " conv=" + (convDirectOk.load() ? "ok" : "fail")
            + " vae_tile=" + (vaeTilingOn.load() ? "on" : "off");
    return env->NewStringUTF(status.c_str());
}

JNIEXPORT jstring JNICALL
Java_kr_personalagent_app_NativeSd_nativeLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(lastError().c_str());
}

}  // extern "C"
