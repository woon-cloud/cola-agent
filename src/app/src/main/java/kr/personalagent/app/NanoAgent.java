package kr.personalagent.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.genai.common.DownloadCallback;
import com.google.mlkit.genai.common.FeatureStatus;
import com.google.mlkit.genai.common.GenAiException;
import com.google.mlkit.genai.prompt.GenerateContentRequest;
import com.google.mlkit.genai.prompt.GenerateContentResponse;
import com.google.mlkit.genai.prompt.Generation;
import com.google.mlkit.genai.prompt.TextPart;
import com.google.mlkit.genai.prompt.java.GenerativeModelFutures;

public final class NanoAgent {
    public interface Callback {
        void onResult(String text);
        void onError(String message);
    }

    private final Context context;
    private final GenerativeModelFutures model;
    public static volatile long downloadTotal = 0;
    public static volatile long downloadDone = 0;
    public static volatile String downloadState = "";
    public static volatile long downloadStartedAt = 0;
    public static volatile long lastProgressAt = 0;
    public static volatile long lastProgressBytes = 0;
    public static volatile double bytesPerSecond = 0;

    public NanoAgent(Context context) {
        this.context = context.getApplicationContext();
        this.model = GenerativeModelFutures.from(Generation.INSTANCE.getClient());
    }

    public void checkAndDownload(Callback callback) {
        ListenableFuture<Integer> future = model.checkStatus();
        Futures.addCallback(future, new FutureCallback<Integer>() {
            @Override
            public void onSuccess(Integer status) {
                if (status == FeatureStatus.AVAILABLE) {
                    downloadState = "사용 가능"; callback.onResult("Gemini Nano 사용 가능");
                } else if (status == FeatureStatus.DOWNLOADABLE) {
                    downloadState = "다운로드 시작"; callback.onResult("Gemini Nano 다운로드 시작");
                    attachDownload(callback);
                } else if (status == FeatureStatus.DOWNLOADING) {
                    downloadState = "다운로드 중";
                    if (downloadStartedAt == 0) downloadStartedAt = System.currentTimeMillis();
                    callback.onResult("Gemini Nano 다운로드 중");
                } else {
                    downloadState = "사용 불가"; callback.onError("이 기기에서는 Gemini Nano를 사용할 수 없어요.");
                }
            }

            @Override
            public void onFailure(@NonNull Throwable throwable) {
                callback.onError("모델 상태 확인 실패: " + throwable.getMessage());
            }
        }, ContextCompat.getMainExecutor(context));
    }

    private void attachDownload(Callback callback) {
        try {
            model.download(new DownloadCallback() {
                @Override public void onDownloadStarted(long bytesToDownload) {
                    downloadTotal = bytesToDownload; downloadState = "다운로드 중";
                    if (downloadStartedAt == 0) downloadStartedAt = System.currentTimeMillis();
                    lastProgressAt = System.currentTimeMillis(); lastProgressBytes = downloadDone;
                }
                @Override public void onDownloadProgress(long totalBytesDownloaded) {
                    long now = System.currentTimeMillis();
                    if (downloadStartedAt == 0) downloadStartedAt = now;
                    if (lastProgressAt > 0 && now > lastProgressAt && totalBytesDownloaded > lastProgressBytes) {
                        double speed = (totalBytesDownloaded - lastProgressBytes) * 1000.0 / (now - lastProgressAt);
                        bytesPerSecond = bytesPerSecond == 0 ? speed : bytesPerSecond * 0.7 + speed * 0.3;
                    }
                    downloadDone = totalBytesDownloaded; downloadState = "다운로드 중";
                    lastProgressAt = now; lastProgressBytes = totalBytesDownloaded;
                }
                @Override public void onDownloadCompleted() { downloadState = "다운로드 완료, 확인 중"; callback.onResult("Gemini Nano 다운로드 완료"); }
                @Override public void onDownloadFailed(@NonNull GenAiException e) { downloadState = "다운로드 실패"; }
            });
        } catch (Exception ignored) {}
    }

    public void generate(String prompt, Callback callback) {
        Futures.addCallback(model.checkStatus(), new FutureCallback<Integer>() {
            @Override public void onSuccess(Integer status) {
                if (status == FeatureStatus.AVAILABLE) {
                    generateNow(prompt, callback);
                } else if (status == FeatureStatus.DOWNLOADABLE) {
                    checkAndDownload(new Callback() {
                        @Override public void onResult(String text) {}
                        @Override public void onError(String message) {}
                    });
                    callback.onError("Gemini Nano 모델을 내려받는 중이에요. 잠시 뒤 다시 말해 주세요.");
                } else if (status == FeatureStatus.DOWNLOADING) {
                    downloadState = "다운로드 중";
                    callback.onError("Gemini Nano 모델 다운로드 중이에요. 완료되면 다시 말해 주세요.");
                } else {
                    callback.onError("이 기기에서 Gemini Nano를 사용할 수 없어요. AICore 업데이트와 기기 지원을 확인해야 합니다.");
                }
            }
            @Override public void onFailure(@NonNull Throwable throwable) {
                callback.onError("모델 상태 확인 실패: " + throwable.getMessage());
            }
        }, ContextCompat.getMainExecutor(context));
    }

    private void generateNow(String prompt, Callback callback) {
        GenerateContentRequest.Builder builder = new GenerateContentRequest.Builder(new TextPart(prompt));
        builder.setTemperature(0.3f);
        builder.setTopK(20);
        builder.setCandidateCount(1);
        builder.setMaxOutputTokens(700);
        GenerateContentRequest request = builder.build();

        ListenableFuture<GenerateContentResponse> future = model.generateContent(request);
        Futures.addCallback(future, new FutureCallback<GenerateContentResponse>() {
            @Override
            public void onSuccess(GenerateContentResponse response) {
                String text = "";
                if (response != null && response.getCandidates() != null &&
                        !response.getCandidates().isEmpty() &&
                        response.getCandidates().get(0).getText() != null) {
                    text = response.getCandidates().get(0).getText().trim();
                }
                callback.onResult(text.isEmpty() ? "모델이 빈 응답을 반환했어요." : text);
            }

            @Override
            public void onFailure(@NonNull Throwable throwable) {
                callback.onError(throwable.getMessage() == null
                        ? "모델 실행 실패" : throwable.getMessage());
            }
        }, ContextCompat.getMainExecutor(context));
    }
}
