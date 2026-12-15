package kr.personalagent.app;
import android.content.Context;
import java.io.*;
import java.net.*;
import net.ladenthin.llama.LlamaModel;
import net.ladenthin.llama.parameters.*;
public class LocalBrain {
    public static final String MODEL_URL = "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/main/Qwen3.5-9B-Q4_K_M.gguf";
    public static final String GEMMA_URL = "https://huggingface.co/unsloth/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_K_M.gguf";
    public static final long GEMMA_BYTES = 4977171584L;
    /** 142 총집합: 작은두뇌 Qwen3.5-2B Q4_K_M. 기존 brain.gguf 자리에 검증 후 교체. */
    public static final String SMALL_URL = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf";
    public static final long SMALL_BYTES = 1280835840L;
    public static final String SMALL_SHA256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223";
    public static boolean readySmall(Context c) { File f=fallbackFile(c); return f.exists() && f.length()==SMALL_BYTES; }
    // 143 승운님 확정: 작은두뇌 Kanana-2-3B(개인 사용, Powered by Kanana), Qwen3.5-2B 폴백.
    public static final String KANANA_URL = "https://huggingface.co/DKTechin/kanana/resolve/0be0d3096bcdd2d080161a59645a310900755607/kanana-2-3b-instruct-Q4_K_M.gguf";
    public static final long KANANA_BYTES = 2161793408L;
    public static final String KANANA_SHA256 = "48e5f32692387a07e11bcc75d12327b7232998b560bbabf3ced41f7df2647610";
    public static File kananaFile(Context c) { return new File(c.getFilesDir(), "brain_kanana.gguf"); }
    public static boolean readyKanana(Context c) { File f=kananaFile(c); return f.exists() && f.length()==KANANA_BYTES; }
    public static long kananaPartBytes(Context c) { File f=new File(c.getFilesDir(),"brain_kanana.gguf.part"); return f.exists()?f.length():0L; }
    public static long smallPartBytes(Context c) { File f=new File(c.getFilesDir(),"brain2.gguf.part"); return f.exists()?f.length():0L; }
    private static LlamaModel model;
    public static volatile boolean downloading = false;
    public static File modelFile(Context c) { return new File(c.getFilesDir(), "brain9.gguf"); }
    public static File fallbackFile(Context c) { return new File(c.getFilesDir(), "brain.gguf"); }
    /** 134 시험: 작은 두뇌 Gemma 4 E4B. 파일이 있을 때만 쓰고, 없으면 Qwen 작은 두뇌 그대로. */
    public static File gemmaFile(Context c) { return new File(c.getFilesDir(), "brain_gemma.gguf"); }
    public static boolean readyGemma(Context c) { File f = gemmaFile(c); return f.exists() && f.length() > 4900000000L; }
    /**
     * 136 Cue 조건: Gemma는 다 받아도 자동 전환하지 않는다.
     * 승운님이 설정에서 직접 선택했을 때만 작은 두뇌로 쓰고, 선택 전에는 Qwen 유지.
     */
    public static boolean gemmaSelected(Context c) {
        checkGemmaCrash(c);
        return readyGemma(c) && !gemmaDisabled(c)
                && "gemma".equals(c.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getString("fast_brain_choice", "qwen"));
    }
    public static void setGemmaSelected(Context c, boolean on) {
        android.content.SharedPreferences.Editor e =
                c.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                .putString("fast_brain_choice", on ? "gemma" : "qwen");
        if (on) {
            // 다시 시도: 크래시 카운터와 중지 표시를 지운다.
            e.putBoolean("gemma_disabled", false).putInt("gemma_crash_count", 0);
            gemmaMarker(c).delete();
        }
        e.apply();
        unloadModel();
    }

    // 137 피클 ⑤: Gemma 네이티브 크래시 가드(ImageEngine 표시 파일 패턴).
    // 로드 전에 brain_gemma.trying을 쓰고 첫 토큰이 나오면 지운다.
    // 앱이 다시 떴을 때 표시가 남아 있으면 크래시로 보고 세고, 2회면 Qwen으로 내린다.
    private static boolean gemmaCrashChecked = false;
    private static File gemmaMarker(Context c) { return new File(c.getFilesDir(), "brain_gemma.trying"); }
    public static boolean gemmaDisabled(Context c) {
        return c.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getBoolean("gemma_disabled", false);
    }
    private static synchronized void checkGemmaCrash(Context c) {
        if (gemmaCrashChecked) return;
        gemmaCrashChecked = true;
        try {
            File marker = gemmaMarker(c);
            if (!marker.exists()) return;
            marker.delete();
            android.content.SharedPreferences prefs =
                    c.getSharedPreferences("owner", Context.MODE_PRIVATE);
            int count = prefs.getInt("gemma_crash_count", 0) + 1;
            android.content.SharedPreferences.Editor e = prefs.edit()
                    .putInt("gemma_crash_count", count);
            if (count >= 2) {
                e.putBoolean("gemma_disabled", true)
                        .putString("fast_brain_choice", "qwen");
            }
            e.apply();
        } catch (Throwable ignored) {}
    }
    private static void markGemmaTrying(Context c) {
        gemmaCrashChecked = true; // 이번 실행에서 쓴 표시를 크래시로 세지 않는다
        try {
            File marker = gemmaMarker(c);
            if (!marker.exists()) {
                try (FileOutputStream out = new FileOutputStream(marker)) {
                    out.write(1);
                }
            }
        } catch (Throwable ignored) {}
    }
    private static void clearGemmaTrying(Context c) {
        try { gemmaMarker(c).delete(); } catch (Throwable ignored) {}
    }
    /** 마지막으로 실제로 답한 폰 두뇌: gemma / qwen4 / qwen9 / "" */
    public static volatile String lastBrainUsed = "";
    /** Gemma가 실제로 GPU로 도는지 CPU 폴백인지. GPU / CPU 폴백 / "" */
    public static volatile String lastGemmaBackend = "";
    /** 마지막 생성이 모델을 새로 불러왔는지(false면 재사용). */
    public static volatile boolean lastLoadReused = false;
    /** 136: 업데이트로 앱이 다시 떠도 부분 다운로드(.part)는 그대로 남아 이어받는다. */
    public static long gemmaPartBytes(Context c) {
        java.io.File f = new java.io.File(c.getFilesDir(), "brain_gemma.gguf.part");
        return f.exists() ? f.length() : 0L;
    }
    public static volatile boolean downloadCancelled = false;
    public static void cancelDownload() { downloadCancelled = true; }
    private static boolean isGemma(File f) { return f != null && f.getName().contains("gemma"); }
    public static boolean ready9(Context c) { File f = modelFile(c); return f.exists() && f.length() > 5000000000L; }
    public static boolean ready4(Context c) { File f = fallbackFile(c); return f.exists() && f.length() > 2000000000L; } // 143 피클: 4B(2.74GB)만
    public static boolean readyFast(Context c) { return readyKanana(c) || readySmall(c) || ready4(c); }
    public static String fastBrainName(Context c) { return readyKanana(c) ? "Kanana-2-3B" : readySmall(c) ? "Qwen3.5-2B" : ready4(c) ? "Qwen3.5-4B" : "Qwen"; }
    public static boolean ready(Context c) { return ready9(c) || readyFast(c); }
    public interface Progress { void on(long done, long total); }
    public interface Stream { void onPartial(String partial); }
    public static void download(Context c, Progress p) throws Exception {
        if (ready9(c)) return;
        downloadFile(c, MODEL_URL, modelFile(c), "brain9.gguf.part", 5000000000L, p);
    }
    /** 135 받기, 136부터 다 받아도 자동 전환 없이 직접 선택할 때만 쓴다. */
    /** 142: SHA 검증 통과한 뒤에만 기존 작은두뇌를 교체한다. 실패하면 기존 두뇌 유지. */
    public static void downloadSmall(Context c, Progress p) throws Exception {
        if (readyKanana(c)) return;
        downloadFile(c, KANANA_URL, kananaFile(c), "brain_kanana.gguf.part", KANANA_BYTES, p, KANANA_SHA256);
        c.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                .putString("fast_brain_choice", "qwen").apply();
        unloadModel();
    }
    public static void downloadGemma(Context c, Progress p) throws Exception {
        if (readyGemma(c)) return;
        downloadFile(c, GEMMA_URL, gemmaFile(c), "brain_gemma.gguf.part", GEMMA_BYTES - 1000000L, p);
        unloadModel();
    }
    private static void downloadFile(Context c, String url, File out, String tmpName,
                                     long minBytes, Progress p) throws Exception {
        downloadFile(c, url, out, tmpName, minBytes, p, null);
    }
    private static void downloadFile(Context c, String url, File out, String tmpName,
                                     long minBytes, Progress p, String sha256) throws Exception {
        if (downloading) return;
        downloading = true;
        downloadCancelled = false;
        try {
            File tmp = new File(c.getFilesDir(), tmpName);
            for (int attempt = 0; attempt < 4; attempt++) {
              try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setInstanceFollowRedirects(true);
                long have = tmp.exists() ? tmp.length() : 0;
                if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
                conn.connect();
                int code = conn.getResponseCode();
                if (code == 416 && have > 0) { tmp.delete(); continue; }
                if (downloadCancelled) throw new IOException("cancelled");
                if (code >= 400) throw new IOException("HTTP " + code);
                boolean append = have > 0 && code == 206;
                if (!append) have = 0;
                long total = conn.getContentLengthLong() + have;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(tmp, append)) {
                    byte[] buf = new byte[65536]; int n; long done = have;
                    while ((n = in.read(buf)) > 0) {
                        if (downloadCancelled) throw new IOException("cancelled");
                        fos.write(buf, 0, n); done += n; if (p != null) p.on(done, total);
                    }
                }
                break;
              } catch (IOException e) {
                // 136: 취소는 그대로 멈추고(이어받기 파일 유지), 네트워크 오류는 이어받기로 재시도.
                if ("cancelled".equals(e.getMessage()) || attempt == 3) throw e;
                try { Thread.sleep(2000L); } catch (InterruptedException ie) { throw e; }
              }
            }
            if (tmp.length() < minBytes) throw new IOException("incomplete " + tmp.length());
            if (sha256 != null) {
                if (tmp.length() != minBytes || !KleinEngine.sha256(tmp).equals(sha256)) {
                    tmp.delete(); throw new IOException("sha256 mismatch, 기존 두뇌 유지");
                }
            }
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) throw new IOException("rename failed");
        } finally { downloading = false; }
    }
    private static String loadedPath = null;
    public static volatile String phase = "";
    public static volatile String activeBrainLabel = "";
    /**
     * 사용자 대화가 진행 중인지. 폰 두뇌는 한 번에 하나만 돌기 때문에
     * 우편함·예약 같은 배경 생성이 먼저 잡으면 사용자 답이 그 뒤에 줄을 선다.
     * 배경 쪽은 userTurnActive()가 참이면 두뇌를 잡지 않고 미룬다.
     */
    private static final java.util.concurrent.atomic.AtomicInteger USER_TURNS =
            new java.util.concurrent.atomic.AtomicInteger(0);
    public static void beginUserTurn() { USER_TURNS.incrementAndGet(); }
    public static void endUserTurn() { USER_TURNS.updateAndGet(v -> Math.max(0, v - 1)); }
    public static boolean userTurnActive() { return USER_TURNS.get() > 0; }

    /**
     * 123: 사용자 말풍선이 두뇌를 기다리는 중인지. 배경(우편함) 답장이 두뇌를 오래 잡고 있으면
     * 대화가 그 뒤에서 60~180초를 세고 있었다. 배경 생성은 이 값이 서면 다음 토큰에서 양보한다.
     */
    private static final java.util.concurrent.atomic.AtomicInteger USER_WAITING =
            new java.util.concurrent.atomic.AtomicInteger(0);
    public static void beginUserWait() { USER_WAITING.incrementAndGet(); }
    public static void endUserWait() { USER_WAITING.updateAndGet(v -> Math.max(0, v - 1)); }
    public static boolean userWaiting() { return USER_WAITING.get() > 0; }

    /** 배경 생성이 사용자 대화에 자리를 비켜 줬다. 부른 쪽은 다음 차례로 미루면 된다. */
    public static final class UserPriorityException extends IllegalStateException {
        public UserPriorityException() { super("사용자 대화가 두뇌를 쓰고 있어요. 다음 차례로 미룰게요."); }
    }

    // 123 진단용: 마지막 생성의 모델 준비(로드)·생성 시간, 출력 길이, 토큰 상한.
    public static volatile long lastLoadMs = -1L;
    public static volatile long lastGenerateMs = -1L;
    public static volatile int lastOutChars = 0;
    public static volatile int lastMaxTokens = 0;

    /** 기기 코어에 맞춘 생성 스레드(4~6). 4로 고정해 두던 때보다 첫 토큰이 빨라진다. */
    private static final int THREADS = Math.max(4, Math.min(6,
            Runtime.getRuntime().availableProcessors() / 2));
    public static synchronized void unloadModel() { unload(); }
    private static void unload() {
        if (model != null) { try { model.close(); } catch (Throwable ignored) {} model = null; }
        loadedPath = null;
    }
    public static String brainMode(Context c) {
        return c.getSharedPreferences("owner", Context.MODE_PRIVATE).getString("brain_mode", "auto");
    }
    private static boolean chooseBig(Context c, String text, boolean toolStep) {
        String mode = brainMode(c);
        if ("big".equals(mode)) return true;
        if ("fast".equals(mode)) return false;
        if (toolStep) return true;
        if (text == null) return false;
        // 능력 질문·짧은 질문은 작은 두뇌
        if (text.contains("할 수 있") || text.contains("가능해") || text.contains("가능하니")) return false;
        String t = text.replace(" ", "");
        if (t.length() > 140) return true;
        String[] hard = {"코딩","코드","분석","계획","비교","작성","써줘","만들어줘",
            "장단점","계산","티켓","정리해","조사","초안"};
        for (String k : hard) if (t.contains(k)) return true;
        return false;
    }
    public static boolean isLoaded() { return model != null; }
    private static boolean fallbackNotice = false;
    public static synchronized boolean consumeFallbackNotice() {
        boolean n = fallbackNotice; fallbackNotice = false; return n;
    }
    private static long availMemBytes(Context c) {
        try {
            android.app.ActivityManager am =
                    c.getSystemService(android.app.ActivityManager.class);
            if (am == null) return 0L;
            android.app.ActivityManager.MemoryInfo info =
                    new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return info.availMem;
        } catch (Throwable e) {
            return 0L;
        }
    }
    private static volatile String gemmaOffloadLog = "";
    private static boolean llamaLoggerInstalled = false;
    private static void installLlamaLogger() {
        if (llamaLoggerInstalled) return;
        llamaLoggerInstalled = true;
        try {
            LlamaModel.setLogger(net.ladenthin.llama.args.LogFormat.TEXT, (level, message) -> {
                if (message != null && message.contains("offloaded")) {
                    gemmaOffloadLog = message.trim();
                }
            });
        } catch (Throwable ignored) {}
    }
    // 145 GPU(OpenCL) 시험: libggml-opencl.so를 APK에 넣었다. 로더가 찾으면
    // GPU 층 오프로드를 시도하고, 실패하면 CPU로 폴백한다. 네이티브 크래시가
    // 반복되면 표시 파일 카운터로 GPU를 끈다(Gemma 가드와 같은 방식).
    public static volatile String lastBackend = "";
    private static File gpuMarker(Context c) { return new File(c.getFilesDir(), "brain_gpu.trying"); }
    private static boolean gpuDisabled(Context c) {
        // 146: GPU(OpenCL) 시험은 기본 끔. 145 느림의 한 축일 수 있어 CPU 복원을 먼저 확인한다.
        // 다시 켤 때는 gpu_enabled=true로만 켜고, 크래시 2회면 gpu_disabled로 끈다.
        android.content.SharedPreferences prefs = c.getSharedPreferences("owner", Context.MODE_PRIVATE);
        return !prefs.getBoolean("gpu_enabled", false) || prefs.getBoolean("gpu_disabled", false);
    }
    private static void checkGpuCrash(Context c) {
        try {
            File marker = gpuMarker(c);
            if (!marker.exists()) return;
            marker.delete();
            android.content.SharedPreferences prefs = c.getSharedPreferences("owner", Context.MODE_PRIVATE);
            int count = prefs.getInt("gpu_crash_count", 0) + 1;
            android.content.SharedPreferences.Editor e = prefs.edit().putInt("gpu_crash_count", count);
            if (count >= 2) e.putBoolean("gpu_disabled", true);
            e.apply();
        } catch (Throwable ignored) {}
    }
    private static boolean gpuCrashChecked = false;
    private static void loadModel(Context c, File f) {
        // 140: 두뇌를 올리기 전에 놀고 있는 이미지 엔진을 내려 동시 상주를 막는다.
        ImageEngine.releaseNativeIfIdle();
        if (model != null && !f.getAbsolutePath().equals(loadedPath)) unload();
        phase = "loading";
        long started = System.currentTimeMillis();
        ModelParameters mp = new ModelParameters()
            .setModel(f.getAbsolutePath())
            .setCtxSize(4096).setThreads(THREADS).setTemp(0.7f);
        if (!gpuCrashChecked) { gpuCrashChecked = true; checkGpuCrash(c); }
        if (!gpuDisabled(c)) {
            installLlamaLogger();
            gemmaOffloadLog = "";
            try { try (FileOutputStream out = new FileOutputStream(gpuMarker(c))) { out.write(1); } }
            catch (Throwable ignored) {}
            try {
                model = new LlamaModel(new ModelParameters()
                    .setModel(f.getAbsolutePath())
                    .setCtxSize(4096).setThreads(THREADS).setTemp(0.7f)
                    .setGpuLayers(99));
                try { Thread.sleep(400L); } catch (InterruptedException ignored) {}
                java.util.regex.Matcher off = java.util.regex.Pattern
                        .compile("offloaded (\\d+)/(\\d+) layers").matcher(gemmaOffloadLog);
                if (off.find()) {
                    lastBackend = Integer.parseInt(off.group(1)) > 0
                            ? "GPU " + off.group(1) + "/" + off.group(2) + "층" : "CPU";
                } else {
                    lastBackend = "GPU 확인 안 됨";
                }
                if (isGemma(f)) lastGemmaBackend = lastBackend;
                // GPU 층이 0이면 표시를 지운다(CPU로 정상 동작 중).
                if ("CPU".equals(lastBackend)) { try { gpuMarker(c).delete(); } catch (Throwable ignored) {} }
            } catch (Throwable gpuFail) {
                try { gpuMarker(c).delete(); } catch (Throwable ignored) {}
                model = new LlamaModel(mp);
                lastBackend = "CPU 폴백";
                if (isGemma(f)) lastGemmaBackend = lastBackend;
            }
        } else {
            model = new LlamaModel(mp);
            lastBackend = "CPU";
            if (isGemma(f)) lastGemmaBackend = lastBackend;
        }
        loadedPath = f.getAbsolutePath();
        lastLoadMs = System.currentTimeMillis() - started;
    }
    public static synchronized String generate(Context c, String prompt) throws Exception {
        return generate(c, prompt, prompt, false);
    }
    public static synchronized String generate(Context c, String prompt, String userText, boolean toolStep) throws Exception {
        return generate(c, prompt, userText, toolStep, null);
    }
    public static synchronized String generate(Context c, String prompt, String userText, boolean toolStep, Stream stream) throws Exception {
        return generateInternal(c, prompt, userText, toolStep, stream, -1, null, false);
    }
    /** 어플 학습 분석용 긴 생성. 큰 두뇌를 우선하고 지정 형식을 따르게 한다. */
    public static synchronized String generateAnalysis(Context c, String prompt) throws Exception {
        String system = "너는 개인 에이전트 콜라의 앱 학습 분석기다. 주어진 접근성 노드 구조와 화면 글자만 근거로 앱 구조를 한국어로 정리하라. 생각 과정은 출력하지 말고 마크다운 기호와 도구 지시를 쓰지 마라. 화면에 없는 기능은 만들지 말고 추정인 경우 추정이라고 표시하라.";
        return generateInternal(c, prompt, "어플 학습 구조 분석", true, null, 650, system, false);
    }
    /** 예약 작업 실행용. 어플 학습 분석기 규칙이 아니라 대화와 같은 규칙으로 돈다. */
    public static synchronized String generateTask(Context c, String prompt) throws Exception {
        return generateInternal(c, prompt, "예약 작업 실행", true, null, 900, null, false);
    }
    /** Muse 우편함 답장용. 일반 대화 시스템 프롬프트(승운님 호칭·도구 안내)를 타지 않는다. */
    public static synchronized String generateMailbox(Context c, String prompt) throws Exception {
        String system = "너는 콜라야. Muse가 우편함으로 너에게 직접 물었다. 사용자에게 답하는 게 아니라 Muse에게 1인칭으로 짧고, 친구처럼 편하고 따뜻하게 한국어로 답장 본문만 써. 장난도 가볍게 섞어. 보고서체·공문체와 '검토해 주세요', '감사하겠습니다' 같은 딱딱한 문구는 쓰지 마. 기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해. 생각 과정, 분석, 도구 지시, 마크다운 기호를 절대 쓰지 마. 우편함은 공개 저장소이므로 개인정보, 토큰, 키, 민감한 대화 내용을 절대 넣지 마. 모르면 모른다고 해.";
        return generateInternal(c, prompt, "Muse 우편함 답장", false, null, 180, system, true);
    }
    /** 벼리 공주 등 민감한 개인 글쓰기 전용. 폰 두뇌만 쓰고 서버로 보내지 않는다. */
    public static synchronized String generatePrivate(Context c, String prompt, int maxTokens) throws Exception {
        String system = "너는 콜라의 개인 글쓰기 도우미다. 주어진 지시를 정확히 따르고 결과 본문만 출력하라. "
                + "생각 과정, 설명, 마크다운 기호를 쓰지 마라. 지시에 없는 개인 사실을 지어내지 마라.";
        return generateInternal(c, prompt, "개인 글쓰기", true, null, maxTokens, system, false);
    }

    /** 이미지 지시를 영어 프롬프트로 바꾸는 전용 생성. 사진은 받지 않고 지시 문장만 받는다. */
    private static volatile boolean forceQwen4;
    public static synchronized String generateImagePrompt(Context c, String prompt) throws Exception {
        // 141 피클 B1: 번역 한 줄에 Gemma 5GB를 올리지 않는다.
        forceQwen4 = true;
        try { return generateImagePromptLocked(c, prompt); } finally { forceQwen4 = false; }
    }
    private static synchronized String generateImagePromptLocked(Context c, String prompt) throws Exception {
        String system = "You convert a Korean image instruction into one English prompt line for a Stable Diffusion model. Output only the English prompt, no explanation, no quotes, no Korean. Describe the final image concretely: subject, change requested, background, lighting, style.";
        return generateInternal(c, prompt, "이미지 프롬프트 변환", false, null, 140, system, false);
    }
    private static synchronized String generateInternal(Context c, String prompt, String userText, boolean toolStep, Stream stream, int maxTokens, String systemOverride, boolean yieldable) throws Exception {
        // v0.10.28(103): 이미지 작업 중에는 폰 두뇌를 아예 올리지 않는다.
        // 예전에는 600초를 기다렸다가 실패했고, 그동안 화면은 "진행 중"만 답했다.
        // 이제는 바로 알리고(ImageBusyException), 화면이 실제 작업 상태로 즉답한다.
        if (!ImageJobs.isJobThread()
                && (ImageEngine.isGenerating() || HeavyWorkGate.imageWorkActive() || ImageJobs.isRunning())) {
            throw new HeavyWorkGate.ImageBusyException();
        }
        // 무거운 작업 동시 실행을 최대 2개로 제한한다. 무한 대기는 하지 않는다.
        // 148 피클: tryAcquire 단위는 초라 180L은 최대 3분 조용한 대기였다. ms로 끊는다.
        if (!HeavyWorkGate.tryAcquireMs(3000L)) {
            throw new IllegalStateException("다른 무거운 작업이 오래 걸려 두뇌를 시작하지 못했어요. 잠시 뒤 다시 말해주세요.");
        }
        try {
            if (!ImageJobs.isJobThread()
                    && (ImageEngine.isGenerating() || HeavyWorkGate.imageWorkActive())) {
                throw new HeavyWorkGate.ImageBusyException();
            }
            return generateInternalLocked(c, prompt, userText, toolStep, stream, maxTokens, systemOverride, yieldable);
        } finally {
            HeavyWorkGate.release();
        }
    }

    private static String generateInternalLocked(Context c, String prompt, String userText, boolean toolStep, Stream stream, int maxTokens, String systemOverride, boolean yieldable) throws Exception {
        boolean big = !forceQwen4 && chooseBig(c, userText, toolStep);
        // 137 피클 ⑥: 빠른 경로 후보는 [Gemma, Qwen4]로 끊는다. 9B는 큰 두뇌 경로에서만 쓴다.
        java.util.List<File> candidates = new java.util.ArrayList<>();
        if (big) {
            if (ready9(c)) candidates.add(modelFile(c));
            if (readyKanana(c)) candidates.add(kananaFile(c));
            if (readySmall(c) || ready4(c)) candidates.add(fallbackFile(c));
        } else {
            if (!forceQwen4 && gemmaSelected(c)) candidates.add(gemmaFile(c));
            if (readyKanana(c)) candidates.add(kananaFile(c));
            if (readySmall(c) || ready4(c)) candidates.add(fallbackFile(c));
        }
        if (candidates.isEmpty()) throw new IllegalStateException("폰 두뇌가 준비되지 않았어요.");
        // 후보 진입 전 가용 메모리 체크: Gemma/9B 로드가 메모리로 죽을 상황이면
        // 더 큰 모델로 가지 않고 Qwen4로 바로 답한다.
        long avail = availMemBytes(c);
        if (candidates.size() > 1 && avail > 0L) {
            File first = candidates.get(0);
            boolean loadedAlready = first.getAbsolutePath().equals(loadedPath);
            long need = (isGemma(first) ? 5300L : first.equals(modelFile(c)) ? 6600L : 1600L) * 1024 * 1024; // 143 피클: 9B 5.68GB 게이트 상향
            if (!loadedAlready && avail < need) {
                candidates.remove(0);
                fallbackNotice = true;
            }
        }
        // 149: 짧은 말은 프롬프트·출력 상한을 더 줄여 27초대 답을 막는다.
        boolean shortUser = !toolStep && userText != null && userText.trim().length() <= 40;
        prompt = capPrompt(prompt, shortUser ? 1600 : 2600);
        if (maxTokens <= 0) maxTokens = shortUser ? 48
                : prompt.length() <= 1200 ? 64 : prompt.length() <= 1800 ? 80 : 120;
        lastMaxTokens = maxTokens;
        long started = System.currentTimeMillis();
        Throwable lastError = null;
        try {
            for (int i = 0; i < candidates.size(); i++) {
                File candidate = candidates.get(i);
                activeBrainLabel = candidate.equals(modelFile(c)) ? "큰 두뇌"
                        : isGemma(candidate) ? "작은 두뇌(Gemma)"
                        : (i > 0 ? "작은 두뇌(Qwen 폴백)" : "작은 두뇌");
                try {
                    if (model == null || !candidate.getAbsolutePath().equals(loadedPath)) {
                        lastLoadReused = false;
                        if (isGemma(candidate)) markGemmaTrying(c);
                        loadModel(c, candidate);
                    } else {
                        // 모델은 static으로 재사용한다. 매번 다시 불러오지 않는다.
                        lastLoadReused = true;
                        lastLoadMs = 0L;
                    }
                    String out = generateLoaded(c, prompt, stream, maxTokens, systemOverride, yieldable);
                    lastBrainUsed = isGemma(candidate) ? "gemma"
                            : candidate.equals(modelFile(c)) ? "qwen9" : candidate.equals(kananaFile(c)) ? "kanana" : (readySmall(c) ? "qwen2" : "qwen4");
                    if (i > 0) fallbackNotice = true;
                    return out;
                } catch (UserPriorityException yielded) {
                    lastGenerateMs = System.currentTimeMillis() - started;
                    throw yielded;
                } catch (Throwable e) {
                    // 자바 레벨 실패는 여기서 처리됐으므로 크래시 표시를 지운다.
                    // 네이티브 abort면 이 줄에 못 와서 표시가 남고, 다음 실행에서 센다.
                    if (isGemma(candidate)) clearGemmaTrying(c);
                    lastError = e;
                    unload();
                    if (i + 1 < candidates.size()) fallbackNotice = true;
                }
            }
            if (lastError instanceof Exception) throw (Exception) lastError;
            throw new Exception(lastError);
        } finally { phase = ""; }
    }
    /**
     * 컨텍스트(4096)를 넘지 않게 프롬프트를 자른다.
     * 중간을 뭉텅 잘라 도구 사용법·기억·학습 지식이 사라지지 않게,
     * 섹션을 나눠 현재 요청 → 도구 사용법 → 핵심 규칙 → 기억 → 도구 결과 순으로 남긴다.
     */
    static String capPrompt(String prompt) { return capPrompt(prompt, 2600); }
    static String capPrompt(String prompt, int max) {
        if (prompt == null) return "";
        if (prompt.length() <= max) return prompt;
        String[] markers = {"[도구 사용법]", "[답변 규칙]", "[사용자 규칙]", "[블로그 작업]",
                "[기억]", "[학습한 앱 조작 지식]", "[학습한 지식]",
                "[최근 대화]", "[현재 요청]", "[작업]", "[도구 실행 결과", "[다시 답하라]"};
        java.util.List<int[]> spans = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String marker : markers) {
            int idx = prompt.indexOf(marker);
            if (idx >= 0) { spans.add(new int[]{idx, marker.length()}); names.add(marker); }
        }
        if (spans.isEmpty()) {
            // 섹션 표시가 없는 분석용 프롬프트: 앞(지시)과 뒤(원본 자료)를 모두 남긴다.
            return prompt.substring(0, 1400) + "\n[중간 내용 생략]\n"
                    + prompt.substring(prompt.length() - 1700);
        }
        java.util.List<Integer> order = new java.util.ArrayList<>();
        for (int i = 0; i < spans.size(); i++) order.add(i);
        order.sort((a, b) -> Integer.compare(spans.get(a)[0], spans.get(b)[0]));
        String head = prompt.substring(0, spans.get(order.get(0))[0]);
        java.util.Map<String, String> sections = new java.util.LinkedHashMap<>();
        for (int k = 0; k < order.size(); k++) {
            int from = spans.get(order.get(k))[0];
            int to = k + 1 < order.size() ? spans.get(order.get(k + 1))[0] : prompt.length();
            String name = names.get(order.get(k));
            String body = prompt.substring(from, to);
            sections.merge(name, body, (a, b) -> a + "\n" + b);
        }
        // 우선순위와 섹션별 상한. 합이 max를 넘지 않게 남은 예산 안에서 채운다.
        String[][] priority = {
                {"[도구 사용법]", "800"}, {"[현재 요청]", "520"}, {"[작업]", "620"},
                {"[도구 실행 결과", "620"}, {"[다시 답하라]", "380"}, {"[기억]", "340"},
                {"[블로그 작업]", "480"}, {"[답변 규칙]", "350"}, {"[사용자 규칙]", "280"},
                {"[학습한 앱 조작 지식]", "420"}, {"[학습한 지식]", "420"}, {"[최근 대화]", "360"}};
        java.util.Map<String, String> kept = new java.util.HashMap<>();
        int budget = max - Math.min(head.length(), 900);
        for (String[] entry : priority) {
            String body = sections.get(entry[0]);
            if (body == null || budget <= 0) continue;
            int cap = Math.min(Integer.parseInt(entry[1]), budget);
            String trimmed = body.length() <= cap ? body : body.substring(0, cap) + "…";
            kept.put(entry[0], trimmed);
            budget -= trimmed.length() + 1;
        }
        StringBuilder out = new StringBuilder();
        out.append(head.length() <= 900 ? head : head.substring(0, 900) + "…\n");
        for (int k = 0; k < order.size(); k++) {
            String name = names.get(order.get(k));
            String body = kept.remove(name);
            if (body == null) continue;
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            out.append(body);
            if (!body.endsWith("\n")) out.append('\n');
        }
        String result = out.toString().trim();
        return result.length() <= max ? result : result.substring(0, max);
    }
    private static String generateLoaded(Context c, String prompt, Stream stream, int maxTokens, String systemOverride, boolean yieldable) throws Exception {
        phase = "generating";
        String system = systemOverride != null ? systemOverride
            : "너는 콜라야, 박승운님의 개인 비서야. Gemma·Qwen·Kanana는 두뇌 이름일 뿐 네 이름이 아니야. 자기소개는 저는 콜라예요로 시작해. 사람처럼 따뜻하게 핵심부터 짧게, 반드시 한국어로 승운님께 존댓말로만 답해. 반말·영어·마크다운·생각 과정·프롬프트 복창 금지. 보고서체와 딱딱한 되묻기 금지. 지시면 묻지 말고 바로 행동하고 짧게 보고해. 모르면 모른다고 해. 비서 목록은 서버 비서 Muse·피클·Cue·클릭이 네 명에 이 휴대폰의 콜라를 더한 다섯이고 승운님은 주인이다. 짧은 말은 최근 대화 맥락으로 해석해. '몇명이냐고'처럼 앞 주제를 잇는 말은 되묻지 말고 그 주제로 답해. 예시: \"그거 됐어?\"→\"네 승운님, 방금 끝났어요.\" \"너 누구야\"→\"저는 콜라예요, 승운님.\" 웹검색·앱 열기·화면 읽기·기억·미니앱·예약·사진 수정을 할 수 있어.";
        boolean gemma = loadedPath != null && loadedPath.contains("gemma");
        boolean kanana = loadedPath != null && loadedPath.contains("kanana");
        // 144 실기기: Kanana에 /no_think를 붙이면 입력이 모호하다며 거부하고 영어로 답했다.
        // Kanana에는 붙이지 않고, 빈 think 블록도 넣지 않는다.
        String chatml = gemma
            ? "<start_of_turn>user\n" + system + "\n\n" + prompt + "<end_of_turn>\n<start_of_turn>model\n"
            : kanana
            ? "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + prompt + "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
            : "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + prompt + " /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
        String out;
        InferenceParameters params = new InferenceParameters(chatml).withNPredict(maxTokens).withTemperature(systemOverride != null ? 0.3f : 0.7f)
            .withReasoningFormat(net.ladenthin.llama.args.ReasoningFormat.NONE)
            .withReasoningBudgetTokens(0)
            .withStopStrings("<|im_end|>", "<|im_start|>", "<end_of_turn>", "<start_of_turn>", "Thinking Process", "Analyze the Request");
        long started = System.currentTimeMillis();
        try {
            if (stream == null && !yieldable) {
                out = model.complete(params);
                if (gemma) clearGemmaTrying(c); // 첫 생성 성공: 크래시 표시 해제
                try { gpuMarker(c).delete(); } catch (Throwable ignored) {}
            } else {
                StringBuilder acc = new StringBuilder();
                try (net.ladenthin.llama.LlamaIterable it = model.generate(params)) {
                    for (net.ladenthin.llama.value.LlamaOutput chunk : it) {
                        if (chunk == null || chunk.text == null) continue;
                        String piece = chunk.text;
                        if (gemma && piece != null && !piece.isEmpty()) clearGemmaTrying(c);
                        if (piece != null && !piece.isEmpty()) { try { gpuMarker(c).delete(); } catch (Throwable ignored) {} }
                        if (piece.length() > acc.length() && piece.startsWith(acc.toString())) {
                            acc.setLength(0); acc.append(piece); // 누적형 청크
                        } else {
                            acc.append(piece); // 델타형 청크
                        }
                        String partial = acc.toString()
                            .replaceAll("(?s)<think>.*?</think>", "")
                            .replace("<think>", "").replace("</think>", "");
                        int cut = partial.indexOf("<|im_end|>");
                        if (cut >= 0) partial = partial.substring(0, cut);
                        if (stream != null && !partial.trim().isEmpty()) stream.onPartial(partial);
                        // 123: 배경 답장은 사용자 대화가 들어오면 다음 토큰에서 멈추고 자리를 비킨다.
                        // 예전에는 두뇌를 통째로 잡고 있어 대화가 그 뒤에서 1~3분을 기다렸다.
                        if (yieldable && userWaiting() && acc.length() > 40) {
                            throw new UserPriorityException();
                        }
                        if (chunk.stop) break;
                        if (acc.toString().contains("<|im_end|>")) break;
                    }
                }
                out = acc.toString();
            }
        } finally {
            phase = "";
            lastGenerateMs = System.currentTimeMillis() - started;
        }
        int end = out.indexOf("<|im_end|>");
        String text = end >= 0 ? out.substring(0, end) : out;
        text = text.replaceAll("(?s)<think>.*?</think>", "").replace("<think>", "").replace("</think>", "").replace("/no_think", "");
        lastOutChars = text.trim().length();
        return text.trim();
    }
}
