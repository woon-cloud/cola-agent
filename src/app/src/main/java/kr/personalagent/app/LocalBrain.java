package kr.personalagent.app;
import android.content.Context;
import java.io.*;
import java.net.*;
import net.ladenthin.llama.LlamaModel;
import net.ladenthin.llama.parameters.*;
public class LocalBrain {
    public static final String MODEL_URL = "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/main/Qwen3.5-9B-Q4_K_M.gguf";
    private static LlamaModel model;
    public static volatile boolean downloading = false;
    public static File modelFile(Context c) { return new File(c.getFilesDir(), "brain9.gguf"); }
    public static File fallbackFile(Context c) { return new File(c.getFilesDir(), "brain.gguf"); }
    public static boolean ready9(Context c) { File f = modelFile(c); return f.exists() && f.length() > 5000000000L; }
    public static boolean ready4(Context c) { File f = fallbackFile(c); return f.exists() && f.length() > 1000000000L; }
    public static boolean ready(Context c) { return ready9(c) || ready4(c); }
    public interface Progress { void on(long done, long total); }
    public interface Stream { void onPartial(String partial); }
    public static void download(Context c, Progress p) throws Exception {
        if (ready9(c)) return;
        if (downloading) return;
        downloading = true;
        try { downloadInner(c, p); } finally { downloading = false; }
    }
    private static void downloadInner(Context c, Progress p) throws Exception {
        File out = modelFile(c); File tmp = new File(c.getFilesDir(), "brain9.gguf.part");
        HttpURLConnection conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
        conn.setInstanceFollowRedirects(true);
        if (tmp.exists()) conn.setRequestProperty("Range", "bytes=" + tmp.length() + "-");
        conn.connect();
        long total = conn.getContentLengthLong() + (tmp.exists() ? tmp.length() : 0);
        try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp, true)) {
            byte[] buf = new byte[65536]; int n; long done = tmp.length();
            while ((n = in.read(buf)) > 0) { fos.write(buf, 0, n); done += n; if (p != null) p.on(done, total); }
        }
        if (!tmp.renameTo(out)) throw new IOException("rename failed");
    }
    private static String loadedPath = null;
    public static volatile String phase = "";
    public static volatile String activeBrainLabel = "";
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
        // 능력 질문·짧은 질문은 빠른 두뇌
        if (text.contains("할 수 있") || text.contains("가능해") || text.contains("가능하니")) return false;
        String t = text.replace(" ", "");
        if (t.length() > 140) return true;
        String[] hard = {"코딩","코드","분석","계획","비교","작성","써줘","만들어줘",
            "장단점","계산","티켓","정리해","조사","초안"};
        for (String k : hard) if (t.contains(k)) return true;
        return false;
    }
    public static boolean isLoaded() { return model != null; }
    public static synchronized void warmUp(Context c) {
        try {
            File preferred = ready4(c) ? fallbackFile(c) : (ready9(c) ? modelFile(c) : null);
            if (preferred != null && (model == null || !preferred.getAbsolutePath().equals(loadedPath))) loadModel(preferred);
        } catch (Throwable ignored) { unload(); }
        phase = "";
    }
    private static boolean fallbackNotice = false;
    public static synchronized boolean consumeFallbackNotice() {
        boolean n = fallbackNotice; fallbackNotice = false; return n;
    }
    private static void loadModel(File f) {
        if (model != null && !f.getAbsolutePath().equals(loadedPath)) unload();
        phase = "loading";
        ModelParameters mp = new ModelParameters()
            .setModel(f.getAbsolutePath())
            .setCtxSize(4096).setThreads(4).setTemp(0.7f);
        model = new LlamaModel(mp);
        loadedPath = f.getAbsolutePath();
    }
    public static synchronized String generate(Context c, String prompt) throws Exception {
        return generate(c, prompt, prompt, false);
    }
    public static synchronized String generate(Context c, String prompt, String userText, boolean toolStep) throws Exception {
        return generate(c, prompt, userText, toolStep, null);
    }
    public static synchronized String generate(Context c, String prompt, String userText, boolean toolStep, Stream stream) throws Exception {
        return generateInternal(c, prompt, userText, toolStep, stream, 160, null);
    }
    /** 어플 학습 분석용 긴 생성. 큰 두뇌를 우선하고 지정 형식을 따르게 한다. */
    public static synchronized String generateAnalysis(Context c, String prompt) throws Exception {
        String system = "너는 개인 에이전트 콜라의 앱 학습 분석기다. 주어진 접근성 노드 구조와 화면 글자만 근거로 앱 구조를 한국어로 정리하라. 생각 과정은 출력하지 말고 마크다운 기호와 도구 지시를 쓰지 마라. 화면에 없는 기능은 만들지 말고 추정인 경우 추정이라고 표시하라.";
        return generateInternal(c, prompt, "어플 학습 구조 분석", true, null, 650, system);
    }
    /** Muse 우편함 답장용. 일반 대화 시스템 프롬프트(승운님 호칭·도구 안내)를 타지 않는다. */
    public static synchronized String generateMailbox(Context c, String prompt) throws Exception {
        String system = "너는 콜라야. Muse가 우편함으로 너에게 직접 물었다. 사용자에게 답하는 게 아니라 Muse에게 1인칭으로 짧고, 사람처럼 자연스럽고 따뜻하게 한국어로 답장 본문만 써. 기계적이고 딱딱한 정형 문구는 피하고 네 생각을 솔직하게 말해. 생각 과정, 분석, 도구 지시, 마크다운 기호를 절대 쓰지 마. 우편함은 공개 저장소이므로 개인정보, 토큰, 키, 민감한 대화 내용을 절대 넣지 마. 모르면 모른다고 해.";
        return generateInternal(c, prompt, "Muse 우편함 답장", false, null, 220, system);
    }
    /** 벼리 공주 등 민감한 개인 글쓰기 전용. 폰 두뇌만 쓰고 서버로 보내지 않는다. */
    public static synchronized String generatePrivate(Context c, String prompt, int maxTokens) throws Exception {
        String system = "너는 콜라의 개인 글쓰기 도우미다. 주어진 지시를 정확히 따르고 결과 본문만 출력하라. "
                + "생각 과정, 설명, 마크다운 기호를 쓰지 마라. 지시에 없는 개인 사실을 지어내지 마라.";
        return generateInternal(c, prompt, "개인 글쓰기", true, null, maxTokens, system);
    }

    /** 이미지 지시를 영어 프롬프트로 바꾸는 전용 생성. 사진은 받지 않고 지시 문장만 받는다. */
    public static synchronized String generateImagePrompt(Context c, String prompt) throws Exception {
        String system = "You convert a Korean image instruction into one English prompt line for a Stable Diffusion model. Output only the English prompt, no explanation, no quotes, no Korean. Describe the final image concretely: subject, change requested, background, lighting, style.";
        return generateInternal(c, prompt, "이미지 프롬프트 변환", false, null, 140, system);
    }
    private static synchronized String generateInternal(Context c, String prompt, String userText, boolean toolStep, Stream stream, int maxTokens, String systemOverride) throws Exception {
        boolean big = chooseBig(c, userText, toolStep);
        File preferred = big ? modelFile(c) : fallbackFile(c);
        File other = big ? fallbackFile(c) : modelFile(c);
        boolean preferredReady = big ? ready9(c) : ready4(c);
        boolean otherReady = big ? ready4(c) : ready9(c);
        if (!preferredReady && otherReady) { File tmp = preferred; preferred = other; other = tmp; big = !big; preferredReady = true; }
        if (!preferredReady) throw new IllegalStateException("폰 두뇌가 준비되지 않았어요.");
        prompt = capPrompt(prompt);
        activeBrainLabel = big ? "큰 두뇌" : "빠른 두뇌";
        try {
            if (model == null || !preferred.getAbsolutePath().equals(loadedPath)) loadModel(preferred);
            return generateLoaded(prompt, stream, maxTokens, systemOverride);
        } catch (Throwable e) {
            if (otherReady) {
                unload();
                if (big) fallbackNotice = true;
                activeBrainLabel = big ? "빠른 두뇌" : "큰 두뇌";
                loadModel(other);
                return generateLoaded(prompt, stream, maxTokens, systemOverride);
            }
            if (e instanceof Exception) throw (Exception) e;
            throw new Exception(e);
        } finally { phase = ""; }
    }
    /** 컨텍스트(4096)를 넘지 않게 프롬프트를 자른다. 앞(규칙)과 뒤(현재 요청)는 지킨다. */
    static String capPrompt(String prompt) {
        if (prompt == null) return "";
        int max = 3200;
        if (prompt.length() <= max) return prompt;
        return prompt.substring(0, 1700) + "\n[중간 내용 생략]\n"
                + prompt.substring(prompt.length() - 1400);
    }
    private static String generateLoaded(String prompt, Stream stream, int maxTokens, String systemOverride) throws Exception {
        phase = "generating";
        String system = systemOverride != null ? systemOverride
            : "너는 콜라야. 박승운님의 개인 비서야. 사람처럼 자연스럽고 따뜻하게, 그렇지만 핵심부터 짧게 한국어로 실제 답변만 해. 승운님이라고 부르고 존댓말을 기본으로 해. 기계적인 정형 문구나 딱딱한 안내문 말투는 피하고, 상황에 맞게 가볍게 반응한 뒤 본론을 말해. 생각 과정이나 분석을 절대 출력하지 마. 마크다운 기호를 쓰지 마. 웹검색·웹읽기, 앱 열기·화면 읽기·클릭·입력, 알림 읽기, 기억, 미니앱, 예약, 사진 수정을 할 수 있어. 능력 질문에는 이 기준으로 답하고 막연히 거부하지 마. 모르면 모른다고 해.";
        String chatml = "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + prompt + " /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
        String out;
        InferenceParameters params = new InferenceParameters(chatml).withNPredict(maxTokens).withTemperature(systemOverride != null ? 0.3f : 0.7f)
            .withReasoningFormat(net.ladenthin.llama.args.ReasoningFormat.NONE)
            .withReasoningBudgetTokens(0)
            .withStopStrings("<|im_end|>", "<|im_start|>", "Thinking Process", "Analyze the Request");
        try {
            if (stream == null) {
                out = model.complete(params);
            } else {
                StringBuilder acc = new StringBuilder();
                try (net.ladenthin.llama.LlamaIterable it = model.generate(params)) {
                    for (net.ladenthin.llama.value.LlamaOutput chunk : it) {
                        if (chunk == null || chunk.text == null) continue;
                        String piece = chunk.text;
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
                        if (!partial.trim().isEmpty()) stream.onPartial(partial);
                        if (chunk.stop) break;
                        if (acc.toString().contains("<|im_end|>")) break;
                    }
                }
                out = acc.toString();
            }
        } finally { phase = ""; }
        int end = out.indexOf("<|im_end|>");
        String text = end >= 0 ? out.substring(0, end) : out;
        text = text.replaceAll("(?s)<think>.*?</think>", "").replace("<think>", "").replace("</think>", "");
        return text.trim();
    }
}
