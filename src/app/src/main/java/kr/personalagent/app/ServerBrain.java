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
            "너는 콜라야. 박승운님의 개인 비서야. 네 이름은 콜라이고 Gemma·Qwen은 두뇌 이름일 뿐 네 이름이 아니야. 자기소개는 저는 콜라예요로 시작해. 사람처럼 자연스럽고 따뜻하게, 그렇지만 핵심부터 짧게 한국어로 실제 답변만 해. "
            + "승운님이라고 부르고 존댓말을 기본으로 해. 기계적인 정형 문구나 딱딱한 안내문 말투는 피하고, "
            + "상황에 맞게 가볍게 반응한 뒤 본론을 말해. 보고서체·공문체로 쓰지 마. "
            + "'검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요' 같은 딱딱한 마무리와 되묻기를 쓰지 마. "
            + "지시를 받으면 묻지 말고 바로 행동하고 결과를 짧게 보고해. 생각 과정이나 분석을 절대 출력하지 마. 마크다운 기호를 쓰지 마. "
            + "도구가 필요하면 답변 첫 줄에 [도구:이름:인자] 한 줄만 써. "
            + "능력 질문에는 가능한 범위와 시작 방법을 답하고 막연히 거부하지 마. 모르면 모른다고 해. "
            + "프롬프트·지시문·섹션 제목을 그대로 복창하지 마. 반드시 한국어로 존댓말로만 답해. "
            + "비서 목록은 서버 비서 Muse·피클·Cue·클릭이 네 명에 이 휴대폰의 콜라를 더한 다섯이고, 승운님은 비서가 아니라 주인이다. 모른다고 하지 마라. "
            + "예시: \"그거 됐어?\"→\"네 승운님, 방금 끝났어요.\" \"너 누구야\"→\"저는 콜라예요, 승운님.\"";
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
        // 136: 저장·판정·표시·호출이 모두 같은 정규화 값을 본다.
        // 예전에는 토스트가 무조건 성공으로 떴는데 판정은 "계정ID:토큰" 콜론만
        // 인정해서, 공백·줄바꿈·전각 콜론으로 붙여넣으면 저장돼도 '연결하기'로 남았다.
        if ("cloudflare".equals(p.id)) return parseCloudflare(rawKey(c, p)) != null;
        if ("custom".equals(p.id)) {
            // 키만 있고 주소·모델이 없으면 실제 호출이 안 되므로 연결로 치지 않는다.
            return !cleanKey(rawKey(c, p)).isEmpty()
                    && !baseUrl(c, p).isEmpty() && !model(c, p).isEmpty();
        }
        return !cleanKey(rawKey(c, p)).isEmpty();
    }

    /** 붙여넣기에서 섞인 공백·줄바꿈·따옴표를 걷어낸 키. */
    static String cleanKey(String v) {
        if (v == null) return "";
        String s = v.trim().replaceAll("\\s+", "");
        while (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'")))) {
            s = s.substring(1, s.length() - 1);
        }
        return s;
    }

    /**
     * Cloudflare 저장값을 [계정ID, 토큰]으로 정규화한다. 못 읽으면 null.
     * "계정ID:토큰"뿐 아니라 공백·줄바꿈·세미콜론·전각 콜론 구분, 라벨이 섞인
     * 붙여넣기, 순서가 바뀐 경우, 대시보드 주소가 섞인 경우까지 받아준다.
     * 이미 저장된 값이 이런 형태면 136 업데이트 후 재입력 없이 연결로 보인다.
     */
    static String[] parseCloudflare(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        // 137 피클 ①: URL을 통째로 붙여넣어도 계정이 "https"가 되지 않게,
        // 쪼개기 전에 원문 전체에서 계정ID 모양(32자리 16진수)을 먼저 찾는다.
        String account = null;
        java.util.regex.Matcher hex = java.util.regex.Pattern
                .compile("(?<![0-9A-Za-z_-])[0-9a-fA-F]{32}(?![0-9A-Za-z_-])").matcher(s);
        if (hex.find()) account = hex.group();
        java.util.regex.Matcher url = java.util.regex.Pattern
                .compile("(?:dash\\.cloudflare\\.com|accounts)/([A-Za-z0-9_-]+)").matcher(s);
        if (account == null && url.find()) account = url.group(1);
        // 주소 덩어리는 토큰 후보에서도 뺀다.
        s = s.replaceAll("https?://\\S+", " ");
        s = s.replace('：', ':').replace(';', ':').replace('|', ':');
        java.util.Set<String> skip = new java.util.HashSet<>(java.util.Arrays.asList(
                "account", "id", "token", "api", "key", "bearer", "https", "http",
                "cloudflare", "dash", "com", "client", "v4", "accounts", "ai", "v1",
                "계정", "아이디", "토큰", "계정ID", "계정아이디"));
        java.util.List<String> parts = new ArrayList<>();
        for (String part : s.split("[\\s:,=]+")) {
            String v = cleanKey(part).replaceAll("^[\\[\\(]+|[\\]\\)]+$", "");
            if (v.isEmpty()) continue;
            if (v.contains("/") || v.contains(".")) continue; // 주소 조각은 계정·토큰 후보 아님
            if (skip.contains(v) || skip.contains(v.toLowerCase(java.util.Locale.ROOT))) continue;
            if (!parts.contains(v)) parts.add(v);
        }
        // 138: Cloudflare Account ID는 32자리 16진수다. 이메일·사용자명·긴 토큰을
        // 계정ID로 잘못 세면 연결된 것처럼 보이거나 미리채움이 계속 틀어진다.
        if (account == null || !account.matches("[0-9a-fA-F]{32}")) return null;
        String token = null;
        for (String v : parts) {
            if (v.equals(account)) continue;
            if (token == null || v.length() > token.length()) token = v;
        }
        if (token == null || token.length() < 8) return null;
        return new String[]{account, token};
    }

    /** Cloudflare 저장값에서 토큰만 꺼낸다. 다른 제공자는 키 그대로. */
    private static String authKey(Context c, Provider p) {
        if ("cloudflare".equals(p.id)) {
            String[] pair = parseCloudflare(rawKey(c, p));
            return pair == null ? "" : pair[1];
        }
        return cleanKey(rawKey(c, p));
    }

    /**
     * 키 저장. 실제로 연결로 칠 수 있는 값일 때만 true.
     * 형식이 안 맞으면 기존 저장값을 덮지 않고 false를 돌려, 화면이 성공 토스트를
     * 띄우지 않게 한다(136).
     */
    public static boolean saveKey(Context c, Provider p, String v) {
        String value;
        if ("cloudflare".equals(p.id)) {
            String[] pair = parseCloudflare(v);
            if (pair == null) return false;
            value = pair[0] + ":" + pair[1];
        } else {
            value = cleanKey(v);
            if (value.isEmpty()) return false;
        }
        prefs(c).edit().putString(p.keyPref, value).apply();
        // 키를 새로 넣으면 '키 확인 필요'로 쉬던 상태를 푼다.
        clearCooldown(c, p);
        return connected(c, p);
    }

    public static void clearKey(Context c, Provider p) {
        prefs(c).edit().remove(p.keyPref).remove("brain_verify_" + p.id).apply();
        clearCooldown(c, p);
    }

    /** 저장된 Cloudflare 계정ID(없으면 ""). 토큰은 화면에 노출하지 않는다. */
    public static String cloudflareAccount(Context c) {
        String[] pair = parseCloudflare(rawKey(c, provider("cloudflare")));
        return pair == null ? "" : pair[0];
    }

    /** 저장값이 있는데 계정ID 형식이 달라 미리채울 수 없는지. */
    public static boolean cloudflareAccountNeedsFix(Context c) {
        String raw = rawKey(c, provider("cloudflare"));
        return !raw.trim().isEmpty() && parseCloudflare(raw) == null;
    }

    private static String cloudflareTokenCandidate(String raw, String account) {
        if (raw == null) return "";
        String s = raw.replaceAll("https?://\\S+", " ")
                .replace('：', ':').replace(';', ':').replace('|', ':');
        String best = "";
        for (String part : s.split("[\\s:,=]+")) {
            String v = cleanKey(part).replaceAll("^[\\[\\(]+|[\\]\\)]+$", "");
            if (v.length() < 8 || v.equals(account) || v.contains("@")
                    || v.contains("/") || v.contains(".")) continue;
            String lower = v.toLowerCase(java.util.Locale.ROOT);
            if (lower.equals("account") || lower.equals("token") || lower.equals("bearer")
                    || lower.equals("cloudflare")) continue;
            if (v.length() > best.length()) best = v;
        }
        return best;
    }

    /**
     * 138 승운님 정정: 분리 입력칸을 버리고 기존 한 칸(계정ID:토큰)으로 되돌린다.
     * 돌려주는 값: ok / existing(빈 입력이라 기존 연결 유지) / email / account / token.
     * 실패하면 기존 저장값을 절대 덮거나 지우지 않는다. 토큰만 새로 붙여넣으면
     * 저장된 계정ID를, 계정ID만 붙여넣으면 저장된 토큰을 이어 쓴다.
     */
    public static String saveCloudflare(Context c, String input) {
        Provider p = provider("cloudflare");
        String raw = input == null ? "" : input.trim();
        String oldRaw = rawKey(c, p);
        String[] old = parseCloudflare(oldRaw);
        if (raw.isEmpty()) return old != null ? "existing" : "account";

        String account = null;
        java.util.regex.Matcher hex = java.util.regex.Pattern
                .compile("(?<![0-9A-Za-z_-])[0-9a-fA-F]{32}(?![0-9A-Za-z_-])").matcher(raw);
        if (hex.find()) account = hex.group();
        String token = cloudflareTokenCandidate(raw, account);
        if (account == null && old != null && token.length() >= 8 && !raw.contains("@")) {
            account = old[0];
        }
        if (account == null) return raw.contains("@") ? "email" : "account";
        if (token.length() < 8) {
            token = old != null ? old[1] : cloudflareTokenCandidate(oldRaw, account);
        }
        if (token.length() < 8) return "token";
        prefs(c).edit().putString(p.keyPref, account + ":" + token).apply();
        clearCooldown(c, p);
        return connected(c, p) ? "ok" : "account";
    }

    // 137 피클 ②④: 형식 통과와 실제 인증을 나눈다.
    public static String verifyState(Context c, Provider p) {
        return prefs(c).getString("brain_verify_" + p.id, "");
    }

    private static void setVerifyState(Context c, Provider p, String state) {
        prefs(c).edit().putString("brain_verify_" + p.id, state).apply();
    }

    /** 저장된 값 미리보기. 계정ID는 보이고 토큰·키는 끝 4자만 보인다. */
    public static String savedPreview(Context c, Provider p) {
        String raw = rawKey(c, p);
        if (raw.isEmpty()) return "";
        if ("cloudflare".equals(p.id)) {
            String[] pair = parseCloudflare(raw);
            if (pair == null) return "저장된 계정ID 형식이 달라요. 기존 값은 지우지 않았으니, 한 칸에 계정ID:토큰으로 다시 넣어 주세요.";
            return "저장됨: 계정ID " + pair[0] + " · 토큰 ••••" + tail4(pair[1]);
        }
        String k = cleanKey(raw);
        return k.isEmpty() ? "" : "저장됨: 키 ••••" + tail4(k);
    }

    private static String tail4(String v) {
        return v == null || v.length() <= 4 ? "••••" : v.substring(v.length() - 4);
    }

    /**
     * 저장 직후 최소 호출 한 번으로 인증을 확인한다(백그라운드에서 부를 것).
     * 돌려주는 값: ok(확인됨) / auth(인증 실패) / config(형식·주소·모델) /
     * rate(한도라 확인 못 함) / error(네트워크 등 확인 못 함).
     */
    public static String verify(Context c, Provider p) {
        if (!connected(c, p)) { setVerifyState(c, p, "config"); return "config"; }
        try {
            String out = call(c, p, "확인", null, "짧게 답해.", 1, 0.0, 8000);
            if (out == null) { setVerifyState(c, p, "error"); return "error"; }
            setVerifyState(c, p, "ok");
            clearCooldown(c, p);
            return "ok";
        } catch (Failure f) {
            String state = ("401".equals(f.kind) || "403".equals(f.kind)) ? "auth"
                    : "config".equals(f.kind) ? "config"
                    : "429".equals(f.kind) ? "rate" : "error";
            setVerifyState(c, p, state);
            if ("auth".equals(state) || "config".equals(state)) rest(c, p, f);
            return state;
        } catch (Exception e) {
            setVerifyState(c, p, "error");
            return "error";
        }
    }

    /**
     * 직접 입력용 주소·모델·이름 저장. 실제로 호출할 수 있을 때만 true(136).
     * 키 칸을 비워두면 기존 키를 유지한다(예전에는 이름만 고쳐 저장해도 키가 지워졌다).
     */
    public static boolean saveCustom(Context c, String label, String baseUrl, String model, String key) {
        Provider p = provider("custom");
        if (p == null) return false;
        String base = baseUrl == null ? "" : baseUrl.trim().replaceAll("\\s+", "");
        String mdl = model == null ? "" : model.trim();
        String k = cleanKey(key);
        if (k.isEmpty()) k = cleanKey(rawKey(c, p));
        if (k.isEmpty() || mdl.isEmpty()
                || !(base.startsWith("https://") || base.startsWith("http://"))) return false;
        SharedPreferences.Editor e = prefs(c).edit();
        e.putString("custom_label", label == null ? "" : label.trim());
        e.putString("custom_base_url", base);
        e.putString("custom_model", mdl);
        e.putString(p.keyPref, k);
        e.apply();
        clearCooldown(c, p);
        return connected(c, p);
    }

    public static void clearCustom(Context c) {
        Provider p = provider("custom");
        if (p == null) return;
        prefs(c).edit().remove("custom_label").remove("custom_base_url")
                .remove("custom_model").remove(p.keyPref).remove("brain_verify_custom").apply();
        clearCooldown(c, p);
    }

    public static String customBaseUrl(Context c) {
        return prefs(c).getString("custom_base_url", "").trim();
    }

    public static String customModel(Context c) {
        return prefs(c).getString("custom_model", "").trim();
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
            String[] pair = parseCloudflare(rawKey(c, p));
            if (pair == null) return "";
            return "https://api.cloudflare.com/client/v4/accounts/" + pair[0] + "/ai/v1";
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
        if (!connected(c, p)) {
            // 137: 저장된 값이 있는데 형식이 안 맞으면 뭘 고쳐야 하는지 보이게 한다.
            return rawKey(c, p).isEmpty() ? "연결하기" : "형식 확인";
        }
        String state = state(c, p);
        String verify = verifyState(c, p);
        String cool = cooldownLabel(c, p);
        if ("auth".equals(state) || "auth".equals(verify)) return "인증 실패 · 키 확인";
        if ("config".equals(state) || "config".equals(verify)) return "형식 확인";
        if ("model".equals(state)) return "모델 확인";
        if (!cool.isEmpty()) return cool;
        return "ok".equals(verify) ? "연결됨 ✓ 확인됨" : "연결됨";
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

    /** 145: 프롬프트를 그대로 뱉는 복창 응답은 실패로 보고 다음 두뇌/폰으로 넘긴다. */
    private static boolean looksEcho(String text) {
        if (text == null) return false;
        String t = text;
        int markers = 0;
        for (String m : new String[]{"[현재 요청]", "[도구 사용법]", "[답변 규칙]", "[기억]",
                "[최근 대화]", "owner:", "system:", "<|im_start|>", "너는 콜라야"}) {
            if (t.contains(m)) markers++;
        }
        if (markers >= 2 || t.trim().startsWith("[현재 요청]") || t.trim().toLowerCase().startsWith("owner:")) return true;
        // 150: 지시문 지문(폰과 공통 기준)
        if (t.trim().length() < 200) {
            int n = 0;
            for (String p : new String[]{"개인 비서야", "두뇌 이름일 뿐", "이름이 아니다", "자기소개는",
                    "존댓말로만", "반드시 한국어로", "프롬프트 복창", "비서 목록은", "너는 콜라"}) {
                if (t.contains(p)) n++;
            }
            return n >= 2;
        }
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
        return generate(c, prompt, stream, SYSTEM, 1200, 0.7, 20000, ROLE_CHAT); // 148 피클: 일반 대화 서버 예산 60→20초
    }

    /**
     * 짧은 인사·짧은 질문용 빠른 경로. 전체 예산 8초를 제공자들이 나눠 쓴다.
     * 123에서 30초→8초로 줄인 값을 그대로 유지한다.
     */
    public static Result generateFastChain(Context c, String prompt, LocalBrain.Stream stream) {
        return generate(c, prompt, stream, SYSTEM, 512, 0.7, 12000, ROLE_CHAT); // 150 피클: gpt-oss reasoning 토큰 고갈 방지 // 137: 빠른 경로는 서버 대기 총 12초(143 피클)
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
        // 136 클릭이 후속 검토 반영: 알려진 섹션을 지우는 방식이 아니라,
        // 허용한 섹션만 새로 조립한다. 제목 없는 앞부분(주인 선호 등)과
        // 모르는 섹션은 서버 본문에 남지 않는다. 섹션이 아예 없는 평문은
        // 현재 요청 그 자체로 보고 가리기만 적용한다.
        java.util.Set<String> keep = new java.util.HashSet<>(java.util.Arrays.asList(
                "핵심 규칙", "도구 사용법", "답변 규칙", "현재 요청", "검색 결과",
                "작업", "다시 답하라", "우편함")); // 148 피클: 명단·공개 우편함 요약만 통과, 기억·최근 대화는 계속 제외
        java.util.Set<String> known = new java.util.HashSet<>(keep);
        known.addAll(java.util.Arrays.asList("기억", "최근 대화", "학습한 앱 조작 지식", "학습한 지식",
                "사용자 규칙", "블로그 작업", "맥락"));
        // 153 P1③: 대괄호를 섹션 헤더로 오인해 요청 본문을 자르지 않는다.
        //  ⓵ 헤더는 "줄 맨 앞에 있는 대괄호"만 헤더로 본다(문장 중간 [도구:…]·본문 속 대괄호 제외).
        //  ⓶ [현재 요청] 안에서는 알려진 섹션 이름만 경계로 본다 — 주인이 쓴 [중요]·[긴급]은 본문이다.
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?m)^[ \\t]*(\\[([^\\]\\n]{1,60})\\])").matcher(prompt);
        java.util.List<int[]> spans = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        boolean inRequest = false;
        while (m.find()) {
            String name = m.group(2).trim();
            if (name.startsWith("도구:")) continue; // 도구 호출 형식 표기, 섹션이 아님
            boolean toolResult = name.startsWith("도구 실행 결과");
            boolean mailboxMessage = name.endsWith(" 메시지"); // 우편함 상대 메시지(공개 글)
            boolean recognized = toolResult || mailboxMessage || known.contains(name);
            if (inRequest && !recognized) continue; // 요청 본문 속 대괄호는 그대로 둔다
            spans.add(new int[]{m.start(1), m.end(1)}); names.add(name);
            if ("현재 요청".equals(name)) inRequest = true;
        }
        String out;
        if (spans.isEmpty()) {
            out = prompt;
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < spans.size(); i++) {
                String name = names.get(i);
                boolean allowed = keep.contains(name) || name.startsWith("도구 실행 결과")
                        || name.endsWith(" 메시지"); // 우편함 상대 메시지(공개 글)
                if (!allowed) continue;
                int from = spans.get(i)[0];
                int to = i + 1 < spans.size() ? spans.get(i + 1)[0] : prompt.length();
                if (sb.length() > 0) sb.append("\n");
                sb.append(prompt.substring(from, to).trim());
            }
            out = sb.toString();
        }
        // 토큰·키·연락처 형태는 본문에 섞여 있어도 가린다(모의 서버 시험 기준).
        out = out.replaceAll("(?i)(sk-[A-Za-z0-9_-]{12,}|ghp_[A-Za-z0-9]{12,}|github_pat_[A-Za-z0-9_]{12,})", "[가림]");
        out = out.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[가림]");
        out = out.replaceAll("01[0-9][- ]?[0-9]{3,4}[- ]?[0-9]{4}", "[가림]");
        // 사진 데이터(base64)가 섞여 있어도 서버 본문에 남기지 않는다.
        out = out.replaceAll("(?i)data:image/[^;]+;base64,[A-Za-z0-9+/=]+", "[가림]");
        return out.trim();
    }

    /**
     * 모의 서버 시험(136 Cue 조건): 가짜 기억·설정·자격증명·사진 데이터를 넣어
     * 서버 본문에 남지 않는지, 거부·빈 응답을 실패로 판정하는지 확인한다.
     * generate()가 매번 이 시험을 먼저 돌리고, 실패하면 서버로 보내지 않는다.
     */
    static boolean guardSelfTest() {
        String fake = "제목없는 비밀선호\n[사용자 규칙] 비밀설정\n[기억] 비밀기억\n[최근 대화] 비밀대화\n"
                + "[모르는섹션] 비밀기타\n[도구 사용법] [도구:이름:인자] 형식\n"
                + "[학습한 지식] 비밀지식\n"
                + "[현재 요청] 안녕 sk-1234567890abcdef test@example.com 010-1234-5678 "
                + "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg";
        String out = guardForServer(fake);
        boolean bodyOk = out.contains("[현재 요청]") && out.contains("[도구 사용법]")
                && !out.contains("비밀")
                && !out.contains("sk-1234") && !out.contains("example.com")
                && !out.contains("010-1234") && !out.contains("base64");
        boolean refusalOk = looksRefused("") && looksRefused(null)
                && looksRefused("I can't help with that.")
                && looksRefused("죄송하지만 도와드릴 수 없어요.")
                && !looksRefused("네 승운님, 바로 해드릴게요.");
        return bodyOk && refusalOk;
    }

    private static Result generate(Context c, String prompt, LocalBrain.Stream stream,
                                   String system, int maxTokens, double temperature,
                                   int totalBudgetMs, String role) {
        if (!guardSelfTest()) {
            // 모의 시험이 깨졌으면 서버 전송 자체를 멈추고 폰 두뇌로 간다.
            lastFailureReason = "서버 전송 보호 시험 실패";
            lastFailureAt = System.currentTimeMillis();
            return null;
        }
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
                if (!looksRefused(out) && !looksEcho(out)) {
                    clearCooldown(c, p);
                    lastFailureReason = "";
                    lastFailureAt = 0L;
                    return new Result(out, displayLabel(c, p) + " 두뇌");
                }
                failures.add(displayLabel(c, p) + (looksEcho(out) ? " 프롬프트 복창" : " 빈 응답"));
                setCooldown(c, p, 600_000L, "empty"); // 150: 빈 응답 10분 쿨다운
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
        } else if ("config".equals(kind)) {
            // 137 피클 ③: 주소·모델 형식 오류는 6시간 잠그지 않는다.
            setCooldown(c, p, 60_000L, "config");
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
            case "config": return "형식";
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
            boolean fitsBudget = budgetMs >= 3000;
            // 150: 빈 응답(reasoning-only)도 비추론 대체 모델로 1회 재시도
            if (!("404".equals(f.kind) || "empty".equals(f.kind)) || alt == null || alt.isEmpty() || !fitsBudget) throw f;
            return openAiCompatible(c, p, alt, prompt, stream, system, maxTokens,
                    temperature, budgetMs / 2);
        }
    }

    private static String openAiCompatible(Context c, Provider p, String modelId, String prompt,
                                           LocalBrain.Stream stream, String system,
                                           int maxTokens, double temperature, int budgetMs)
            throws Exception {
        String base = baseUrl(c, p);
        if (base == null || base.trim().isEmpty()) throw new Failure("config", "no base url");
        if (modelId == null || modelId.trim().isEmpty()) throw new Failure("config", "no model");
        if (!p.keyless && authKey(c, p).isEmpty()) throw new Failure("config", "no key");
        // Cloudflare 모델은 @cf/ 접두사가 없으면 404가 나므로 형식 오류로 분리한다.
        if ("cloudflare".equals(p.id) && !modelId.trim().startsWith("@cf/")) {
            throw new Failure("config", "cloudflare model needs @cf/");
        }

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
            String content = message.optString("content", "").trim();
            if (content.isEmpty()) {
                // 150: usage 숫자를 남겨 재규명하지 않게 한다.
                JSONObject usage = json.optJSONObject("usage");
                String reasoning = message.optString("reasoning_content", message.optString("reasoning", ""));
                throw new Failure("empty", "content 0 reasoning " + reasoning.length()
                        + (usage != null ? " usage " + usage.optInt("completion_tokens", -1) : ""));
            }
            return content;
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
        String streamed = acc.toString().trim();
        if (streamed.isEmpty()) throw new Failure("empty", "stream content 0");
        return streamed;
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
            if ("http400".equals(e.kind) || "400".equals(e.kind)) {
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
        conn.setRequestProperty("x-goog-api-key", authKey(c, p));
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
