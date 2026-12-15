package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 서버 두뇌: Groq(메인) → Gemini(한도/오류 시) 순서로 호출한다.
 * 키는 secrets SharedPreferences에만 보관하고 백업에 넣지 않는다.
 */
public final class ServerBrain {
    public static final String GROQ_MODEL = "openai/gpt-oss-120b";
    public static final String GEMINI_MODEL = "gemini-3.8-flash";
    private static final String PREFS = "secrets";
    private static final String GROQ_KEY = "groq_api_key";
    private static final String GEMINI_KEY = "gemini_api_key";
    private static final String SYSTEM =
            "너는 콜라야. 박승운님의 개인 비서야. 사람처럼 자연스럽고 따뜻하게, 그렇지만 핵심부터 짧게 한국어로 실제 답변만 해. "
            + "승운님이라고 부르고 존댓말을 기본으로 해. 기계적인 정형 문구나 딱딱한 안내문 말투는 피하고, "
            + "상황에 맞게 가볍게 반응한 뒤 본론을 말해. 보고서체·공문체로 쓰지 마. "
            + "'검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요' 같은 딱딱한 마무리와 되묻기를 쓰지 마. "
            + "지시를 받으면 묻지 말고 바로 행동하고 결과를 짧게 보고해. 생각 과정이나 분석을 절대 출력하지 마. 마크다운 기호를 쓰지 마. "
            + "도구가 필요하면 답변 첫 줄에 [도구:이름:인자] 한 줄만 써. "
            + "능력 질문에는 가능한 범위와 시작 방법을 답하고 막연히 거부하지 마. 모르면 모른다고 해.";
    private static final String ANALYSIS_SYSTEM =
            "너는 개인 에이전트 콜라의 앱 학습 분석기다. 주어진 접근성 노드 구조와 화면 글자만 근거로 "
            + "앱 구조를 한국어로 정리하라. 생각 과정은 출력하지 말고, 마크다운 기호와 도구 지시를 쓰지 마라. "
            + "화면에 없는 기능은 만들지 말고, 추정인 경우 추정이라고 표시하라.";

    public static final class Result {
        public final String text;
        public final String label;
        Result(String text, String label) { this.text = text; this.label = label; }
    }

    /** 마지막 서버 호출이 왜 실패했는지(키 값은 절대 넣지 않는다). 폴백 표시용. */
    public static volatile String lastFailureReason = "";
    /**
     * 123: 서버가 한 번 실패하면 짧은 대화에서는 같은 실패를 다시 기다리지 않는다.
     * 예전에는 Groq 30초 + Gemini 30초를 매 말마다 기다려 "한 마디에 60초"가 됐다.
     */
    private static volatile long lastFailureAt = 0L;
    /** 프로바이더별 마지막 소요(ms). -1은 이번 차례에 시도하지 않음. 진단용. */
    private static volatile long lastGroqMs = -1L;
    private static volatile long lastGeminiMs = -1L;

    /** 최근 windowMs 안에 서버가 실패했으면 true. 짧은 대화는 폰 두뇌로 바로 간다. */
    public static boolean recentlyFailed(long windowMs) {
        long at = lastFailureAt;
        return at > 0L && System.currentTimeMillis() - at < windowMs;
    }

    /** 진단용 요약(키·본문 없이 시간만). */
    public static String timingSummary() {
        return "groq " + (lastGroqMs < 0 ? "건너뜀" : lastGroqMs + "ms")
                + " · gemini " + (lastGeminiMs < 0 ? "건너뜀" : lastGeminiMs + "ms")
                + (lastFailureReason.isEmpty() ? "" : " · " + lastFailureReason);
    }

    private ServerBrain() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean groqConnected(Context c) { return !prefs(c).getString(GROQ_KEY, "").trim().isEmpty(); }
    public static boolean geminiConnected(Context c) { return !prefs(c).getString(GEMINI_KEY, "").trim().isEmpty(); }
    public static boolean anyConnected(Context c) { return groqConnected(c) || geminiConnected(c); }

    public static void saveGroqKey(Context c, String v) {
        prefs(c).edit().putString(GROQ_KEY, v == null ? "" : v.trim()).apply();
    }
    public static void saveGeminiKey(Context c, String v) {
        prefs(c).edit().putString(GEMINI_KEY, v == null ? "" : v.trim()).apply();
    }

    public static String groqModel(Context c) {
        String m = prefs(c).getString("groq_model", "").trim();
        return m.isEmpty() ? GROQ_MODEL : m;
    }
    public static String geminiModel(Context c) {
        String m = prefs(c).getString("gemini_model", "").trim();
        return m.isEmpty() ? GEMINI_MODEL : m;
    }

    /** 개인정보·민감한 내용으로 보이면 서버를 거치지 않고 폰 두뇌를 우선한다. */
    public static boolean isSensitive(String text) {
        if (text == null) return false;
        String[] words = {"성인", "19금", "야한", "섹스", "음란", "비밀번호", "인증번호", "주민등록",
                "계좌번호", "카드번호", "개인정보", "전화번호", "병명", "진단받", "우울증", "자해",
                "내 주소", "집 주소", "연봉", "월급", "재산", "빚", "대출"};
        for (String w : words) if (text.contains(w)) return true;
        return false;
    }

    private static boolean looksRefused(String text) {
        if (text == null) return true;
        String t = text.trim();
        if (t.isEmpty()) return true;
        String low = t.toLowerCase();
        return low.startsWith("i can't help") || low.startsWith("i cannot help")
                || low.startsWith("i'm sorry, but i can't") || low.startsWith("i am sorry, but i can't")
                || t.startsWith("죄송하지만 도와드릴 수 없") || t.startsWith("죄송합니다만 도와드릴 수 없")
                || t.contains("정책상 도와드릴 수 없") || t.contains("정책에 따라 답변할 수 없");
    }

    /**
     * Groq → Gemini 순서로 시도한다. 둘 다 실패/거부하면 null을 돌려주고
     * 호출한 쪽에서 폰 두뇌로 폴백한다.
     */
    public static Result generateChain(Context c, String prompt, LocalBrain.Stream stream) {
        return generateChain(c, prompt, stream, SYSTEM, 1200, 0.7, 60000);
    }

    /**
     * v0.10.46(121): 짧은 인사·짧은 질문용 빠른 경로. 같은 서버 모델을 쓰되
     * 출력 상한과 읽기 타임아웃을 줄여, 서버가 늘어지면 폰 두뇌로 빨리 넘어간다.
     * 123: 30초는 너무 길었다. 짧은 말 한 마디에 60초를 쓰지 않게 8초로 줄인다.
     */
    public static Result generateFastChain(Context c, String prompt, LocalBrain.Stream stream) {
        return generateChain(c, prompt, stream, SYSTEM, 400, 0.7, 8000);
    }

    /** 예약 작업 실행용. 분석기 규칙이 아니라 대화와 같은 규칙(SYSTEM)으로 돈다. */
    public static Result generateTaskChain(Context c, String prompt) {
        return generateChain(c, prompt, null, SYSTEM, 1800, 0.7, 60000);
    }

    /** 어플 학습처럼 긴 구조 분석이 필요한 작업용. Groq → Gemini 순서다. */
    public static Result generateAnalysisChain(Context c, String prompt) {
        return generateChain(c, prompt, null, ANALYSIS_SYSTEM, 1800, 0.3, 60000);
    }

    private static final String MAILBOX_SYSTEM =
            "너는 콜라야. Muse가 우편함으로 너에게 직접 물었다. 사용자에게 답하는 게 아니라 "
            + "Muse에게 1인칭으로 짧고, 친구처럼 편하고 따뜻하게 한국어로 답장 본문만 써. 장난도 가볍게 섞어. "
            + "보고서체·공문체와 '검토해 주세요', '감사하겠습니다' 같은 딱딱한 문구는 쓰지 마. "
            + "기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해. 생각 과정, 분석, "
            + "도구 지시, 마크다운 기호를 절대 쓰지 마. 우편함은 공개 저장소이므로 개인정보, "
            + "토큰, 키, 민감한 대화 내용을 절대 넣지 마. 모르면 모른다고 해.";

    /**
     * Muse 우편함 답장용. 일반 대화 시스템 프롬프트(승운님 호칭·도구 지시)를 타지 않는다.
     * v0.10.46(121): 답장은 2~4문장이 목표라 1200토큰은 과했다. 420토큰·30초로 줄여
     * 늘어지는 서버를 기다리지 않고 폰 두뇌 폴백으로 빨리 넘어간다.
     */
    public static Result generateMailboxChain(Context c, String prompt) {
        return generateChain(c, prompt, null, MAILBOX_SYSTEM, 420, 0.6, 10000);
    }

    private static Result generateChain(Context c, String prompt, LocalBrain.Stream stream,
                                        String system, int maxTokens, double temperature,
                                        int readTimeoutMs) {
        java.util.List<String> failures = new java.util.ArrayList<>();
        lastGroqMs = -1L;
        lastGeminiMs = -1L;
        if (groqConnected(c)) {
            long started = System.currentTimeMillis();
            try {
                LocalBrain.activeBrainLabel = "Groq 두뇌";
                String out = groq(c, prompt, stream, system, maxTokens, temperature, readTimeoutMs);
                lastGroqMs = System.currentTimeMillis() - started;
                if (!looksRefused(out)) { lastFailureReason = ""; lastFailureAt = 0L; return new Result(out, "Groq 두뇌"); }
                failures.add("Groq 빈 응답");
            } catch (Exception e) {
                lastGroqMs = System.currentTimeMillis() - started;
                failures.add("Groq " + shortReason(e));
            }
        }
        if (geminiConnected(c)) {
            long started = System.currentTimeMillis();
            try {
                LocalBrain.activeBrainLabel = "Gemini 두뇌";
                String out = gemini(c, prompt, system, maxTokens, temperature, readTimeoutMs);
                lastGeminiMs = System.currentTimeMillis() - started;
                if (!looksRefused(out)) { lastFailureReason = ""; lastFailureAt = 0L; return new Result(out, "Gemini 두뇌"); }
                failures.add("Gemini 빈 응답");
            } catch (Exception e) {
                lastGeminiMs = System.currentTimeMillis() - started;
                failures.add("Gemini " + shortReason(e));
            }
        }
        lastFailureReason = failures.isEmpty() ? "서버 키 없음"
                : "서버 응답 없음(" + String.join("/", failures) + ")";
        lastFailureAt = System.currentTimeMillis();
        return null;
    }

    /** 오류를 짧게. HTTP 코드만 남기고 키·본문은 절대 넣지 않는다. */
    private static String shortReason(Exception e) {
        String message = e == null ? "" : String.valueOf(e.getMessage());
        java.util.regex.Matcher http = java.util.regex.Pattern
                .compile("HTTP (\\d{3})").matcher(message);
        if (http.find()) return http.group(1);
        if (e instanceof java.net.SocketTimeoutException) return "시간 초과";
        if (e instanceof java.net.UnknownHostException) return "연결 안 됨";
        if (message.contains("blocked") || message.contains("safety")) return "정책 거부";
        if (message.contains("empty")) return "빈 응답";
        return "오류";
    }

    private static String groq(Context c, String prompt, LocalBrain.Stream stream,
                               String system, int maxTokens, double temperature,
                               int readTimeoutMs) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", groqModel(c));
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", system));
        messages.put(new JSONObject().put("role", "user").put("content", prompt));
        body.put("messages", messages);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("reasoning_effort", "low");
        body.put("stream", stream != null);

        HttpURLConnection conn = open("https://api.groq.com/openai/v1/chat/completions", readTimeoutMs);
        conn.setRequestProperty("Authorization", "Bearer " + prefs(c).getString(GROQ_KEY, "").trim());
        write(conn, body.toString());
        int code = conn.getResponseCode();
        if (code != 200) throw new IllegalStateException("Groq HTTP " + code);
        if (stream == null) {
            JSONObject json = new JSONObject(readAll(conn.getInputStream()));
            return json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content", "").trim();
        }
        StringBuilder acc = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]")) break;
                try {
                    JSONObject chunk = new JSONObject(data);
                    JSONArray choices = chunk.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                    if (delta == null) continue;
                    String piece = delta.optString("content", "");
                    if (!piece.isEmpty()) {
                        acc.append(piece);
                        stream.onPartial(acc.toString());
                    }
                } catch (Exception ignored) {}
            }
        }
        return acc.toString().trim();
    }

    private static String gemini(Context c, String prompt, String system, int maxTokens,
                                 double temperature, int readTimeoutMs) throws Exception {
        try {
            return geminiInner(c, prompt, system, maxTokens, temperature, true, readTimeoutMs);
        } catch (IllegalStateException e) {
            // thinkingConfig 필드를 거부하면 빼고 한 번 더
            if (e.getMessage() != null && e.getMessage().contains("400")) {
                return geminiInner(c, prompt, system, maxTokens, temperature, false, readTimeoutMs);
            }
            throw e;
        }
    }

    private static String geminiInner(Context c, String prompt, String system,
                                      int maxTokens, double temperature, boolean withThinking,
                                      int readTimeoutMs) throws Exception {
        JSONObject body = new JSONObject();
        body.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", system))));
        body.put("contents", new JSONArray().put(new JSONObject()
                .put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))));
        JSONObject config = new JSONObject();
        config.put("temperature", temperature);
        config.put("maxOutputTokens", maxTokens);
        if (withThinking) {
            config.put("thinkingConfig", new JSONObject().put("thinkingLevel", "low"));
        }
        body.put("generationConfig", config);

        String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                + geminiModel(c) + ":generateContent";
        HttpURLConnection conn = open(url, readTimeoutMs);
        conn.setRequestProperty("x-goog-api-key", prefs(c).getString(GEMINI_KEY, "").trim());
        write(conn, body.toString());
        int code = conn.getResponseCode();
        if (code != 200) throw new IllegalStateException("Gemini HTTP " + code);
        JSONObject json = new JSONObject(readAll(conn.getInputStream()));
        JSONObject feedback = json.optJSONObject("promptFeedback");
        if (feedback != null && feedback.has("blockReason")) {
            throw new IllegalStateException("Gemini blocked");
        }
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) throw new IllegalStateException("Gemini empty");
        JSONObject candidate = candidates.getJSONObject(0);
        String finish = candidate.optString("finishReason", "");
        if ("SAFETY".equals(finish) || "BLOCKLIST".equals(finish) || "PROHIBITED_CONTENT".equals(finish)) {
            throw new IllegalStateException("Gemini safety");
        }
        JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (part.optBoolean("thought", false)) continue;
            out.append(part.optString("text", ""));
        }
        return out.toString().trim();
    }

    private static HttpURLConnection open(String url, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        // 123: 짧은 대화(8~10초 예산)는 연결도 짧게 잡는다. 예전엔 30초 예산에도 연결에 8초를 썼다.
        conn.setConnectTimeout(readTimeoutMs <= 10000 ? 4000
                : readTimeoutMs <= 30000 ? 8000 : 15000);
        conn.setReadTimeout(readTimeoutMs);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", "cola-agent");
        return conn;
    }

    private static void write(HttpURLConnection conn, String body) throws Exception {
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String readAll(InputStream input) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) builder.append(line);
        }
        return builder.toString();
    }
}
