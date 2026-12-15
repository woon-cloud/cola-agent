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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 서버 두뇌: 연결된 무료 두뇌를 순서대로 시도한다(129).
 *
 * 이전 판(128까지)은 Groq → Gemini 두 개가 코드에 박혀 있었다. 무료 한도가 차면
 * 그 둘만 실패하고 바로 느린 폰 두뇌로 떨어져서, 짧은 말 한 마디에 60초를 쓰는 일이 있었다.
 * 129는 같은 OpenAI 호환 호출 구조를 여러 무료 제공자에게 그대로 쓰도록 일반화했다.
 *
 * 설계 요점
 * - 제공자 목록(PROVIDERS)은 "키 저장 위치 + 기본 주소 + 기본 모델 + 안내문"만 다르다.
 *   호출은 OpenAI 호환(Bearer + /chat/completions)과 Gemini 두 가지 형태뿐이다.
 * - 매 호출마다 **전체 예산(deadline)** 을 정하고 남은 시간을 시도 횟수로 나눠 쓴다.
 *   예전처럼 "제공자마다 30초"를 세면 제공자가 늘수록 한 마디가 더 느려진다.
 * - 실패한 제공자는 **종류별로 쉬게 한다**(429=한도, 401=키, 404=모델, 5xx=서버).
 *   쉬는 동안은 다음 제공자로 바로 넘어가므로 같은 실패를 매 말마다 기다리지 않는다.
 * - 제공자마다 용도를 정할 수 있다(둘 다 / 대화만 / 우편함·백그라운드만).
 *   대화용으로 쓰는 두 번째 키를 넣고 싶으면 '직접 입력'에 같은 주소·다른 키를 넣으면 된다.
 * - 키는 secrets SharedPreferences에만 보관하고 백업에 넣지 않는다(기존과 동일).
 * - 키 없이 쓰는 제공자(Kilo 게이트웨이)는 기본 **꺼짐**이다. 승운님이 설정에서 켜야만 쓴다.
 *   그 경로는 프롬프트가 기록될 수 있어, 켤 때 그 사실을 화면에 그대로 적는다.
 */
public final class ServerBrain {

    // ── 제공자 정의 ─────────────────────────────────────────────────────
    public static final class Provider {
        public final String id;          // 내부 식별자, prefs 키 접두어
        public final String label;       // 화면에 보이는 이름
        public final String keyPref;     // 키 저장 키
        public final String modelPref;   // 모델 덮어쓰기 키
        public final String defaultModel;
        public final String defaultBase; // OpenAI 호환 base URL(끝에 /chat/completions를 붙인다)
        public final String kind;        // "openai" | "gemini"
        public final boolean keyless;    // 키 없이 동작(켜고 끄는 스위치)
        public final String signup;      // 키 발급 주소(안내문에 그대로 보여준다)
        public final String note;        // 한도·데이터 처리 안내 한 줄
        public final String altModel;    // 무료 모델이 내려가면 한 번 더 시도할 모델(없으면 null)

        Provider(String id, String label, String keyPref, String modelPref, String defaultModel,
                 String defaultBase, String kind, boolean keyless, String signup, String note) {
            this(id, label, keyPref, modelPref, defaultModel, defaultBase, kind, keyless, signup, note, null);
        }

        Provider(String id, String label, String keyPref, String modelPref, String defaultModel,
                 String defaultBase, String kind, boolean keyless, String signup, String note,
                 String altModel) {
            this.id = id;
            this.label = label;
            this.keyPref = keyPref;
            this.modelPref = modelPref;
            this.defaultModel = defaultModel;
            this.defaultBase = defaultBase;
            this.kind = kind;
            this.keyless = keyless;
            this.signup = signup;
            this.note = note;
            this.altModel = altModel;
        }
    }

    public static final String KIND_OPENAI = "openai";
    public static final String KIND_GEMINI = "gemini";

    /** 순서는 기본 체인 순서와 같다. 화면(설정)도 이 배열 순서로 그린다. */
    private static final Provider[] PROVIDERS = new Provider[]{
            new Provider("groq", "Groq", "groq_api_key", "groq_model",
                    "openai/gpt-oss-120b", "https://api.groq.com/openai/v1", KIND_OPENAI, false,
                    "console.groq.com/keys",
                    "무료 분당 10회·하루 100회·20만 토큰 · 내용을 학습에 쓰지 않아요"),
            new Provider("gemini", "Gemini", "gemini_api_key", "gemini_model",
                    "gemini-3.8-flash", "", KIND_GEMINI, false,
                    "aistudio.google.com/apikey",
                    "무료 한도 안에서만 · 보낸 내용이 구글 제품 개선에 쓰일 수 있어요"),
            new Provider("openrouter", "OpenRouter 무료", "openrouter_api_key", "openrouter_model",
                    "google/gemma-4-31b-it:free", "https://openrouter.ai/api/v1", KIND_OPENAI, false,
                    "openrouter.ai/keys",
                    "무료 모델 하루 50회 · 한 키로 여러 회사 모델",
                    "z-ai/glm-5.3:free"),
            new Provider("sambanova", "SambaNova", "sambanova_api_key", "sambanova_model",
                    "gpt-oss-120b", "https://api.sambanova.ai/v1", KIND_OPENAI, false,
                    "cloud.sambanova.ai/apis",
                    "무료 하루 20회·20만 토큰(모델당) · 계정에 따라 카드가 필요할 수 있어요"),
            new Provider("cloudflare", "Cloudflare", "cloudflare_api_key", "cloudflare_model",
                    "@cf/openai/gpt-oss-120b", "", KIND_OPENAI, false,
                    "dash.cloudflare.com → AI → Workers AI → REST API",
                    "무료 하루 10,000 Neurons · 계정ID:토큰 형식으로 붙여넣어요",
                    "@cf/meta/llama-3.3-70b-instruct-fp8-fast"),
            new Provider("kilo", "키 없이 바로", "kilo_api_key", "kilo_model",
                    "upstage/solar-mini-4-5-free", "https://ai-gateway.kilo.ai/api/v1",
                    KIND_OPENAI, true, "",
                    "키 없이 시간당 200회 · 내용이 기록될 수 있어요",
                    "kilo-auto/free"),
            new Provider("custom", "직접 입력", "custom_api_key", "custom_model",
                    "", "", KIND_OPENAI, false, "",
                    "OpenAI 호환 주소를 직접 넣어요")
    };

    public static Provider[] providers() {
        return PROVIDERS.clone();
    }

    public static Provider provider(String id) {
        for (Provider p : PROVIDERS) if (p.id.equals(id)) return p;
        return null;
    }

    public static final String ROLE_CHAT = "chat";
    public static final String ROLE_BG = "bg";
    private static final String ROLE_ALL = "all";

    private static final String PREFS = "secrets";
    private static final String CHAIN = "brain_chain";
    private static final String DEFAULT_CHAIN =
            "groq,gemini,openrouter,sambanova,cloudflare,kilo,custom";
    private static final String KEYLESS_ON = "_no_key_on";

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
    private static final String MAILBOX_SYSTEM =
            "너는 콜라야. Muse가 우편함으로 너에게 직접 물었다. 사용자에게 답하는 게 아니라 "
            + "Muse에게 1인칭으로 짧고, 친구처럼 편하고 따뜻하게 한국어로 답장 본문만 써. 장난도 가볍게 섞어. "
            + "보고서체·공문체와 '검토해 주세요', '감사하겠습니다' 같은 딱딱한 문구는 쓰지 마. "
            + "기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해. 생각 과정, 분석, "
            + "도구 지시, 마크다운 기호를 절대 쓰지 마. 우편함은 공개 저장소이므로 개인정보, "
            + "토큰, 키, 민감한 대화 내용을 절대 넣지 마. 모르면 모른다고 해.";

    public static final class Result {
        public final String text;
        public final String label;
        Result(String text, String label) { this.text = text; this.label = label; }
    }

    /** 마지막 서버 호출이 왜 실패했는지(키 값은 절대 넣지 않는다). 폴백 표시용. */
    public static volatile String lastFailureReason = "";
    /**
     * 서버 체인이 한 번 통째로 실패하면 짧은 대화에서는 같은 실패를 다시 기다리지 않는다.
     * (123에서 넣은 회로. 129에서는 제공자별 '쉬는 시간'이 생겨 대부분 이 회로 없이도 빠르다.)
     */
    private static volatile long lastFailureAt = 0L;
    /** 제공자별 마지막 소요(ms). -1은 이번 차례에 시도하지 않음. 진단용. */
    private static final Map<String, Long> lastTimes = new ConcurrentHashMap<>();

    private ServerBrain() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ── 연결 상태 ───────────────────────────────────────────────────────
    private static String rawKey(Context c, Provider p) {
        return prefs(c).getString(p.keyPref, "").trim();
    }

    public static boolean keylessEnabled(Context c, Provider p) {
        return p.keyless && prefs(c).getBoolean(p.id + KEYLESS_ON, false);
    }

    public static void setKeylessEnabled(Context c, Provider p, boolean on) {
        prefs(c).edit().putBoolean(p.id + KEYLESS_ON, on).apply();
        clearCooldown(c, p);
    }

    public static boolean connected(Context c, Provider p) {
        if (p.keyless) return keylessEnabled(c, p);
        String key = rawKey(c, p);
        // Cloudflare는 계정ID와 토큰이 둘 다 필요하다. "계정ID:토큰" 형식이 아니면
        // 연결된 것으로 치지 않아, 설정에서 다시 넣을 수 있게 한다.
        if ("cloudflare".equals(p.id)) {
            int colon = key.indexOf(':');
            return colon > 0 && colon < key.length() - 1;
        }
        return !key.isEmpty();
    }

    /** Cloudflare 저장값에서 토큰만 꺼낸다. 다른 제공자는 키 그대로. */
    private static String authKey(Context c, Provider p) {
        String key = rawKey(c, p);
        if ("cloudflare".equals(p.id)) {
            int colon = key.indexOf(':');
            if (colon >= 0) return key.substring(colon + 1).trim();
        }
        return key;
    }

    public static void saveKey(Context c, Provider p, String v) {
        prefs(c).edit().putString(p.keyPref, v == null ? "" : v.trim()).apply();
        // 키를 새로 넣으면 '키 확인 필요'로 쉬던 상태를 푼다.
        clearCooldown(c, p);
    }

    public static void clearKey(Context c, Provider p) {
        prefs(c).edit().remove(p.keyPref).apply();
        clearCooldown(c, p);
    }

    /** 직접 입력용 주소·모델·이름 저장. */
    public static void saveCustom(Context c, String label, String baseUrl, String model, String key) {
        Provider p = provider("custom");
        if (p == null) return;
        SharedPreferences.Editor e = prefs(c).edit();
        e.putString("custom_label", label == null ? "" : label.trim());
        e.putString("custom_base_url", baseUrl == null ? "" : baseUrl.trim());
        e.putString("custom_model", model == null ? "" : model.trim());
        if (key != null) e.putString(p.keyPref, key.trim());
        e.apply();
        clearCooldown(c, p);
    }

    public static String customLabel(Context c) {
        String v = prefs(c).getString("custom_label", "").trim();
        return v.isEmpty() ? "직접 입력" : v;
    }

    public static String displayLabel(Context c, Provider p) {
        return "custom".equals(p.id) ? customLabel(c) : p.label;
    }

    public static String baseUrl(Context c, Provider p) {
        if ("custom".equals(p.id)) return prefs(c).getString("custom_base_url", "").trim();
        if ("cloudflare".equals(p.id)) {
            String key = rawKey(c, p);
            int colon = key.indexOf(':');
            if (colon <= 0) return "";
            String account = key.substring(0, colon).trim();
            if (!account.matches("[A-Za-z0-9_-]+")) return "";
            return "https://api.cloudflare.com/client/v4/accounts/" + account + "/ai/v1";
        }
        return p.defaultBase;
    }

    public static String model(Context c, Provider p) {
        String m = prefs(c).getString(p.modelPref, "").trim();
        if (!m.isEmpty()) return m;
        return p.defaultModel;
    }

    public static boolean anyConnected(Context c) {
        for (Provider p : PROVIDERS) if (connected(c, p)) return true;
        return false;
    }

    public static int connectedCount(Context c) {
        int n = 0;
        for (Provider p : PROVIDERS) if (connected(c, p)) n++;
        return n;
    }

    // 기존 호출부 호환(사진 편집은 Gemini만 쓴다).
    public static boolean groqConnected(Context c) { return !rawKey(c, provider("groq")).isEmpty(); }
    public static boolean geminiConnected(Context c) { return !rawKey(c, provider("gemini")).isEmpty(); }
    public static void saveGroqKey(Context c, String v) { saveKey(c, provider("groq"), v); }
    public static void saveGeminiKey(Context c, String v) { saveKey(c, provider("gemini"), v); }
    public static String groqModel(Context c) { return model(c, provider("groq")); }
    public static String geminiModel(Context c) { return model(c, provider("gemini")); }

    // ── 용도(대화 / 우편함·백그라운드) ──────────────────────────────────
    public static String role(Context c, Provider p) {
        String v = prefs(c).getString("brain_role_" + p.id, "");
        return v.isEmpty() ? ROLE_ALL : v;
    }

    public static void setRole(Context c, Provider p, String role) {
        prefs(c).edit().putString("brain_role_" + p.id, role == null ? ROLE_ALL : role).apply();
    }

    public static String nextRole(String role) {
        if (ROLE_ALL.equals(role)) return ROLE_CHAT;
        if (ROLE_CHAT.equals(role)) return ROLE_BG;
        return ROLE_ALL;
    }

    public static String roleLabel(String role) {
        if (ROLE_CHAT.equals(role)) return "대화만";
        if (ROLE_BG.equals(role)) return "우편함만";
        return "둘 다";
    }

    /** 설정 행 부제: 용도를 나눠 썼는지 한 마디로. */
    public static String roleSummary(Context c) {
        boolean split = false;
        for (Provider p : PROVIDERS) {
            if (!connected(c, p)) continue;
            if (!ROLE_ALL.equals(role(c, p))) split = true;
        }
        return split ? "나눠 씀" : "둘 다 같이";
    }

    private static boolean roleAllows(String role, String need) {
        return ROLE_ALL.equals(role) || need.equals(role);
    }

    // ── 체인 순서 ───────────────────────────────────────────────────────
    public static String chainIds(Context c) {
        String v = prefs(c).getString(CHAIN, "");
        return v.trim().isEmpty() ? DEFAULT_CHAIN : v;
    }

    private static void saveChainIds(Context c, String ids) {
        prefs(c).edit().putString(CHAIN, ids).apply();
    }

    /** 설정 화면용: 연결 여부와 상관없이 저장된 순서대로 전부. */
    public static List<Provider> chainOrder(Context c) {
        List<Provider> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (String raw : chainIds(c).split(",")) {
            String id = raw.trim();
            if (id.isEmpty() || ids.contains(id)) continue;
            Provider p = provider(id);
            if (p == null) continue;
            ids.add(id);
            out.add(p);
        }
        // 새 제공자가 추가되면 기존 저장 순서에서도 '키 없이 바로'보다 앞에 끼운다.
        for (Provider p : PROVIDERS) {
            if (ids.contains(p.id)) continue;
            int insertAt = out.size();
            for (int i = 0; i < out.size(); i++) {
                if ("kilo".equals(out.get(i).id) || "custom".equals(out.get(i).id)) {
                    insertAt = i;
                    break;
                }
            }
            out.add(insertAt, p);
        }
        return out;
    }

    /** 실제 호출 순서: 연결됐고, 이번 용도에 맞고, 쉬는 중이 아닌 것만. */
    public static List<Provider> chain(Context c, String role) {
        List<Provider> out = new ArrayList<>();
        for (Provider p : chainOrder(c)) {
            if (!connected(c, p)) continue;
            if (!roleAllows(role(c, p), role)) continue;
            if (cooldownLeftMs(c, p) > 0L) continue;
            out.add(p);
        }
        return out;
    }

    public static void promote(Context c, String id) {
        List<String> ids = new ArrayList<>();
        ids.add(id);
        for (String raw : chainIds(c).split(",")) {
            String v = raw.trim();
            if (v.isEmpty() || v.equals(id) || ids.contains(v)) continue;
            ids.add(v);
        }
        saveChainIds(c, String.join(",", ids));
    }

    /** "Groq → Gemini → 폰 두뇌" 처럼 사람이 읽는 순서. */
    public static String chainSummary(Context c) {
        StringBuilder sb = new StringBuilder();
        for (Provider p : chain(c, ROLE_CHAT)) {
            if (sb.length() > 0) sb.append(" → ");
            sb.append(displayLabel(c, p));
        }
        if (sb.length() == 0) return "폰 두뇌";
        return sb.append(" → 폰 두뇌").toString();
    }

    /** 설정의 '두뇌' 칩·상태 줄에 쓰는 짧은 요약. */
    public static String statusSummary(Context c) {
        int linked = connectedCount(c);
        int resting = 0;
        for (Provider p : PROVIDERS) if (connected(c, p) && cooldownLeftMs(c, p) > 0L) resting++;
        if (linked == 0) return "서버 두뇌 없음";
        return linked + "개 연결" + (resting > 0 ? " · " + resting + "개 쉬는 중" : "");
    }

    /** '지금 어떤 두뇌야?' 답변용. */
    public static String describe(Context c) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Provider p : chainOrder(c)) {
            if (!connected(c, p)) continue;
            if (n > 0) sb.append(", ");
            sb.append(displayLabel(c, p)).append("(").append(model(c, p)).append(")");
            String role = role(c, p);
            if (!ROLE_ALL.equals(role)) sb.append(" ").append(roleLabel(role));
            n++;
        }
        if (n == 0) return "연결된 서버 두뇌가 없어요.";
        return "서버 두뇌는 " + sb + "예요. 순서는 " + chainSummary(c) + "예요.";
    }

    // ── 쉬는 시간(한도·키 오류) ────────────────────────────────────────
    private static long cooldownUntil(Context c, Provider p) {
        return prefs(c).getLong("brain_cool_" + p.id, 0L);
    }

    public static long cooldownLeftMs(Context c, Provider p) {
        long until = cooldownUntil(c, p);
        long left = until - System.currentTimeMillis();
        return left > 0L ? left : 0L;
    }

    public static String cooldownLabel(Context c, Provider p) {
        long left = cooldownLeftMs(c, p);
        if (left <= 0L) return "";
        long min = (left + 59_999L) / 60_000L;
        if (min >= 120L) return (min / 60L) + "시간 쉼";
        return min + "분 쉼";
    }

    public static String state(Context c, Provider p) {
        return prefs(c).getString("brain_state_" + p.id, "");
    }

    private static void clearCooldown(Context c, Provider p) {
        prefs(c).edit().remove("brain_cool_" + p.id).remove("brain_state_" + p.id).apply();
    }

    private static void setCooldown(Context c, Provider p, long ms, String state) {
        if (ms <= 0L) return;
        long until = System.currentTimeMillis() + Math.min(ms, 6L * 3600_000L);
        prefs(c).edit().putLong("brain_cool_" + p.id, until).putString("brain_state_" + p.id, state).apply();
    }

    /** 설정 행 오른쪽에 쓰는 한 단어 상태. */
    public static String rowStatus(Context c, Provider p) {
        if (!connected(c, p)) return "연결하기";
        String state = state(c, p);
        String cool = cooldownLabel(c, p);
        if ("auth".equals(state)) return "키 확인";
        if ("model".equals(state)) return "모델 확인";
        if (!cool.isEmpty()) return cool;
        return "연결됨";
    }

    // ── 개인정보 판정 ───────────────────────────────────────────────────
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

    /** 최근 windowMs 안에 서버 체인이 통째로 실패했으면 true. 짧은 대화는 폰 두뇌로 바로 간다. */
    public static boolean recentlyFailed(long windowMs) {
        long at = lastFailureAt;
        return at > 0L && System.currentTimeMillis() - at < windowMs;
    }

    /** 진단용 요약(키·본문 없이 제공자별 시간만). */
    public static String timingSummary() {
        if (lastTimes.isEmpty()) return "서버 시도 없음";
        StringBuilder sb = new StringBuilder();
        for (Provider p : PROVIDERS) {
            Long ms = lastTimes.get(p.id);
            if (ms == null) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(p.id).append(ms < 0L ? " 건너뜀" : " " + ms + "ms");
        }
        return sb.length() == 0 ? "서버 시도 없음" : sb.toString();
    }

    // ── 호출 진입점 ─────────────────────────────────────────────────────
    /** 대화용. 연결된 서버 두뇌를 순서대로 시도하고, 다 실패하면 null. */
    public static Result generateChain(Context c, String prompt, LocalBrain.Stream stream) {
        return generate(c, prompt, stream, SYSTEM, 1200, 0.7, 60000, ROLE_CHAT);
    }

    /**
     * 짧은 인사·짧은 질문용 빠른 경로. 전체 예산 8초를 제공자들이 나눠 쓴다.
     * 123에서 30초→8초로 줄인 값을 그대로 유지한다.
     */
    public static Result generateFastChain(Context c, String prompt, LocalBrain.Stream stream) {
        return generate(c, prompt, stream, SYSTEM, 400, 0.7, 8000, ROLE_CHAT);
    }

    /** 예약 작업 실행용(백그라운드). */
    public static Result generateTaskChain(Context c, String prompt) {
        return generate(c, prompt, null, SYSTEM, 1800, 0.7, 60000, ROLE_BG);
    }

    /** 어플 학습처럼 긴 구조 분석이 필요한 작업용(백그라운드). */
    public static Result generateAnalysisChain(Context c, String prompt) {
        return generate(c, prompt, null, ANALYSIS_SYSTEM, 1800, 0.3, 60000, ROLE_BG);
    }

    /** Muse 우편함 답장용(백그라운드). 2~4문장이 목표라 420토큰·10초. */
    public static Result generateMailboxChain(Context c, String prompt) {
        return generate(c, prompt, null, MAILBOX_SYSTEM, 420, 0.6, 10000, ROLE_BG);
    }

    /**
     * 클릭이 제안(2026-12-15): 서버 전송 직전 공통 보호 단계.
     * 저장된 기억·최근 대화·학습 지식·최근 대화 참고 주제는 서버 본문에서 뺀다.
     * 현재 요청만 남기는 최소 전송이 기본이다. 사진은 이 경로로 아예 보내지 않는다.
     */
    static String guardForServer(String prompt) {
        if (prompt == null) return "";
        // 135 Cue 보안 검토: 허용목록 방식. 기억·최근 대화·학습·사용자 설정·블로그 규칙은
        // 섹션째 빼고, 현재 요청·검색·작업·도구 결과만 서버로 보낸다.
        String[] dropHeads = {"[기억]", "[최근 대화]", "[학습한 지식]",
                "[학습한 앱 조작 지식]", "[학습·기억]", "[사용자 규칙]", "[블로그 작업]",
                "[참고: 최근 대화 주제 - 공개 우편함에 그대로 옮기지 말 것]"};
        String[] keepHeads = {"[현재 요청]", "[검색 결과]", "[작업]",
                "[도구 실행 결과", "[다시 답하라]", "[도구 사용법]", "[답변 규칙]"};
        String out = prompt;
        for (String head : dropHeads) {
            int i;
            while ((i = out.indexOf(head)) >= 0) {
                int end = out.length();
                for (String keep : keepHeads) {
                    int j = out.indexOf(keep, i + head.length());
                    if (j >= 0 && j < end) end = j;
                }
                for (String drop : dropHeads) {
                    int j = out.indexOf(drop, i + head.length());
                    if (j >= 0 && j < end) end = j;
                }
                out = out.substring(0, i) + out.substring(end);
            }
        }
        // 토큰·키·연락처 형태는 본문에 섞여 있어도 가린다(모의 서버 시험 기준).
        out = out.replaceAll("(?i)(sk-[A-Za-z0-9_-]{12,}|ghp_[A-Za-z0-9]{12,}|github_pat_[A-Za-z0-9_]{12,})", "[가림]");
        out = out.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[가림]");
        out = out.replaceAll("01[0-9][- ]?[0-9]{3,4}[- ]?[0-9]{4}", "[가림]");
        return out.trim();
    }

    /** 모의 서버 시험: 가짜 기억·설정·토큰을 넣어 서버 본문에 남지 않는지 확인한다. */
    static boolean guardSelfTest() {
        String fake = "[사용자 규칙] 비밀설정\n[기억] 비밀기억\n[최근 대화] 비밀대화\n"
                + "[현재 요청] 안녕 sk-1234567890abcdef test@example.com 010-1234-5678";
        String out = guardForServer(fake);
        return out.contains("[현재 요청]") && !out.contains("비밀")
                && !out.contains("sk-1234") && !out.contains("example.com")
                && !out.contains("010-1234");
    }

    private static Result generate(Context c, String prompt, LocalBrain.Stream stream,
                                   String system, int maxTokens, double temperature,
                                   int totalBudgetMs, String role) {
        prompt = guardForServer(prompt);
        lastTimes.clear();
        List<Provider> chain = chain(c, role);
        if (chain.isEmpty()) {
            lastFailureReason = connectedCount(c) == 0 ? "서버 키 없음" : "서버 두뇌가 모두 쉬는 중";
            lastFailureAt = System.currentTimeMillis();
            return null;
        }
        List<String> failures = new ArrayList<>();
        long deadline = System.currentTimeMillis() + totalBudgetMs;
        int index = 0;
        for (Provider p : chain) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining < 1500L) break;
            int triesLeft = Math.max(1, chain.size() - index);
            // 예산 나누기: 남은 시간을 남은 시도 수로 나누고, 한 제공자에 3~15초만 준다.
            // (제공자가 늘었는데 나눠 쓰지 않으면 "한 마디에 60초"가 다시 돌아온다.)
            long share = remaining / triesLeft;
            int budget = (int) Math.min(remaining, Math.max(3000L, Math.min(15000L, share)));
            index++;
            long started = System.currentTimeMillis();
            try {
                LocalBrain.activeBrainLabel = displayLabel(c, p) + " 두뇌";
                String out = call(c, p, prompt, stream, system, maxTokens, temperature, budget);
                lastTimes.put(p.id, System.currentTimeMillis() - started);
                if (!looksRefused(out)) {
                    clearCooldown(c, p);
                    lastFailureReason = "";
                    lastFailureAt = 0L;
                    return new Result(out, displayLabel(c, p) + " 두뇌");
                }
                failures.add(displayLabel(c, p) + " 빈 응답");
                setCooldown(c, p, 90_000L, "empty");
            } catch (Failure f) {
                lastTimes.put(p.id, System.currentTimeMillis() - started);
                failures.add(displayLabel(c, p) + " " + koreanReason(f));
                rest(c, p, f);
            } catch (Exception e) {
                lastTimes.put(p.id, System.currentTimeMillis() - started);
                failures.add(displayLabel(c, p) + " " + shortReason(e));
                setCooldown(c, p, 90_000L, "error");
            }
        }
        lastFailureReason = failures.isEmpty() ? "서버 응답 없음"
                : "서버 응답 없음(" + String.join("/", failures) + ")";
        lastFailureAt = System.currentTimeMillis();
        return null;
    }

    /** 실패 종류에 따라 그 제공자만 잠시 쉬게 한다. 다른 제공자는 계속 쓴다. */
    private static void rest(Context c, Provider p, Failure f) {
        String kind = f.kind == null ? "" : f.kind;
        if ("401".equals(kind) || "403".equals(kind)) {
            setCooldown(c, p, 6L * 3600_000L, "auth");
        } else if ("404".equals(kind)) {
            setCooldown(c, p, 6L * 3600_000L, "model");
        } else if ("429".equals(kind)) {
            boolean daily = f.body != null && (f.body.contains("per-day")
                    || f.body.contains("free-models-per-day") || f.body.contains("daily"));
            long ms = daily ? untilUtcMidnight() : (f.retryAfterMs > 0L ? f.retryAfterMs : 5L * 60_000L);
            setCooldown(c, p, ms, "rate");
        } else if ("5xx".equals(kind)) {
            setCooldown(c, p, 2L * 60_000L, "server");
        } else {
            setCooldown(c, p, 60_000L, "error");
        }
    }

    private static long untilUtcMidnight() {
        long now = System.currentTimeMillis();
        long day = 24L * 3600_000L;
        long ms = day - (now % day);
        return Math.max(5L * 60_000L, ms + 30_000L);
    }

    private static String koreanReason(Failure f) {
        if (f == null || f.kind == null) return "오류";
        switch (f.kind) {
            case "429": return "한도";
            case "401":
            case "403": return "키";
            case "404": return "모델";
            case "5xx": return "서버";
            case "timeout": return "시간 초과";
            case "network": return "연결 안 됨";
            case "blocked": return "정책 거부";
            case "empty": return "빈 응답";
            default: return "오류";
        }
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

    // ── 실제 호출 ───────────────────────────────────────────────────────
    private static String call(Context c, Provider p, String prompt, LocalBrain.Stream stream,
                               String system, int maxTokens, double temperature, int budgetMs)
            throws Exception {
        if (KIND_GEMINI.equals(p.kind)) {
            return gemini(c, p, prompt, system, maxTokens, temperature, budgetMs);
        }
        try {
            return openAiCompatible(c, p, model(c, p), prompt, stream, system, maxTokens,
                    temperature, budgetMs);
        } catch (Failure f) {
            // 무료 모델은 예고 없이 내려간다(404). 예비 모델이 있으면 같은 예산 안에서 한 번 더.
            String alt = p.altModel;
            boolean fitsBudget = budgetMs >= 5000;
            if (!"404".equals(f.kind) || alt == null || alt.isEmpty() || !fitsBudget) throw f;
            return openAiCompatible(c, p, alt, prompt, stream, system, maxTokens,
                    temperature, budgetMs / 2);
        }
    }

    private static String openAiCompatible(Context c, Provider p, String modelId, String prompt,
                                           LocalBrain.Stream stream, String system,
                                           int maxTokens, double temperature, int budgetMs)
            throws Exception {
        String base = baseUrl(c, p);
        if (base == null || base.trim().isEmpty()) throw new Failure("404", "no base url");
        if (modelId == null || modelId.trim().isEmpty()) throw new Failure("404", "no model");
        if (!p.keyless && rawKey(c, p).isEmpty()) throw new Failure("401", "no key");

        JSONObject body = new JSONObject();
        body.put("model", modelId);
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", system));
        messages.put(new JSONObject().put("role", "user").put("content", prompt));
        body.put("messages", messages);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        if ("groq".equals(p.id)) body.put("reasoning_effort", "low");
        body.put("stream", stream != null);

        String url = base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions";
        HttpURLConnection conn = open(url, budgetMs);
        if (!p.keyless) conn.setRequestProperty("Authorization", "Bearer " + authKey(c, p));
        if ("openrouter".equals(p.id)) {
            conn.setRequestProperty("HTTP-Referer", "https://github.com/woon-cloud/cola-agent");
            conn.setRequestProperty("X-Title", "cola-agent");
        }
        write(conn, body.toString());
        int code = conn.getResponseCode();
        if (code != 200) throw httpFailure(conn, code);

        if (stream == null) {
            JSONObject json = new JSONObject(readAll(conn.getInputStream()));
            JSONArray choices = json.optJSONArray("choices");
            if (choices == null || choices.length() == 0) throw new Failure("empty", "no choices");
            JSONObject message = choices.getJSONObject(0).optJSONObject("message");
            if (message == null) throw new Failure("empty", "no message");
            return message.optString("content", "").trim();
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
                    if (chunk.has("error")) throw new Failure("5xx", "stream error");
                    JSONArray choices = chunk.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                    if (delta == null) continue;
                    String piece = delta.optString("content", "");
                    if (!piece.isEmpty()) {
                        acc.append(piece);
                        stream.onPartial(acc.toString());
                    }
                } catch (Failure f) {
                    throw f;
                } catch (Exception ignored) {}
            }
        }
        return acc.toString().trim();
    }

    /** 오류 응답을 '종류'로 바꾼다. 본문은 한도 문구 판별에만 쓰고 밖으로 내보내지 않는다. */
    private static Failure httpFailure(HttpURLConnection conn, int code) {
        String body = "";
        try {
            InputStream err = conn.getErrorStream();
            if (err != null) {
                body = readAll(err);
                if (body.length() > 4000) body = body.substring(0, 4000);
            }
        } catch (Exception ignored) {}
        String kind;
        if (code == 401 || code == 403) kind = String.valueOf(code);
        else if (code == 404) kind = "404";
        else if (code == 429) kind = "429";
        else if (code >= 500) kind = "5xx";
        else kind = "http" + code;
        long retryMs = 0L;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"retry_after_seconds\"\\s*:\\s*(\\d+)").matcher(body);
        if (m.find()) {
            try { retryMs = Long.parseLong(m.group(1)) * 1000L + 1500L; } catch (Exception ignored) {}
        }
        Failure f = new Failure(kind, "HTTP " + code);
        f.body = body;
        f.retryAfterMs = retryMs;
        return f;
    }

    private static String gemini(Context c, Provider p, String prompt, String system, int maxTokens,
                                 double temperature, int budgetMs) throws Exception {
        try {
            return geminiInner(c, p, prompt, system, maxTokens, temperature, true, budgetMs);
        } catch (Failure e) {
            // thinkingConfig 필드를 거부하면 빼고 한 번 더
            if ("400".equals(e.kind)) {
                return geminiInner(c, p, prompt, system, maxTokens, temperature, false, budgetMs);
            }
            throw e;
        }
    }

    private static String geminiInner(Context c, Provider p, String prompt, String system,
                                      int maxTokens, double temperature, boolean withThinking,
                                      int budgetMs) throws Exception {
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
                + model(c, p) + ":generateContent";
        HttpURLConnection conn = open(url, budgetMs);
        conn.setRequestProperty("x-goog-api-key", rawKey(c, p));
        write(conn, body.toString());
        int code = conn.getResponseCode();
        if (code != 200) throw httpFailure(conn, code);
        JSONObject json = new JSONObject(readAll(conn.getInputStream()));
        JSONObject feedback = json.optJSONObject("promptFeedback");
        if (feedback != null && feedback.has("blockReason")) {
            throw new Failure("blocked", "Gemini blocked");
        }
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) throw new Failure("empty", "Gemini empty");
        JSONObject candidate = candidates.getJSONObject(0);
        String finish = candidate.optString("finishReason", "");
        if ("SAFETY".equals(finish) || "BLOCKLIST".equals(finish) || "PROHIBITED_CONTENT".equals(finish)) {
            throw new Failure("blocked", "Gemini safety");
        }
        JSONObject content = candidate.optJSONObject("content");
        if (content == null) throw new Failure("empty", "Gemini empty");
        JSONArray parts = content.optJSONArray("parts");
        if (parts == null) throw new Failure("empty", "Gemini empty");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (part.optBoolean("thought", false)) continue;
            out.append(part.optString("text", ""));
        }
        return out.toString().trim();
    }

    private static HttpURLConnection open(String url, int budgetMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        // 129: 제공자마다 나눠 준 예산이 곧 전체 상한이다. 연결도 그 안에서 짧게.
        conn.setConnectTimeout(Math.max(2000, Math.min(6000, budgetMs)));
        conn.setReadTimeout(Math.max(2500, budgetMs));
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

    /** 제공자 응답 실패(HTTP 코드·한도 문구). 본문은 잠시만 들고 있는다. */
    private static final class Failure extends Exception {
        final String kind;
        String body = "";
        long retryAfterMs = 0L;
        Failure(String kind, String message) {
            super(message);
            this.kind = kind;
        }
    }
}
