package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 건의를 GitHub 저장소 suggestions.md에 추가해 Muse에게 전달한다. 토큰은 기기 내부에만 보관. */
public final class SuggestionSync {
    private static final String API_BASE = "https://api.github.com/repos/woon-cloud/cola-agent/contents/";
    private static final String API = API_BASE + "suggestions.md";
    private static final String PREFS = "secrets";
    private static final String KEY = "github_token";

    public interface Callback { void onDone(boolean ok); }

    public interface OwnerCallback { void onDone(boolean ok, String reason); }

    /** 공개 저장소에 올리면 안 되는 형태가 걸리면 무엇이 걸렸는지 돌려준다. 없으면 null. */
    public static String sensitiveBlockReason(String text) {
        if (text == null) return null;
        String[][] patterns = {
                {"(?i)(ghp|gho|ghu|ghs|ghr|github_pat|sk|gsk|AIza|xox[baprs])[_\\-]?[A-Za-z0-9_\\-]{8,}", "API 키·토큰"},
                {"(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}", "인증 토큰"},
                {"(?i)https?://\\S*[?&](token|key|secret|auth|password)=\\S+", "토큰 붙은 URL"},
                {"[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}", "이메일"},
                {"\\d{6}[\\- ]?[1-4]\\d{6}", "주민등록번호"},
                {"(?:\\d{4}[\\- ]){3}\\d{4}", "카드번호"},
                {"01[016789][\\- ]?\\d{3,4}[\\- ]?\\d{4}", "전화번호"},
                {"\\b\\d{3,6}-\\d{2,6}-\\d{4,7}\\b", "계좌번호"},
        };
        for (String[] p : patterns) {
            if (java.util.regex.Pattern.compile(p[0]).matcher(text).find()) return p[1];
        }
        return null;
    }

    private SuggestionSync() {}

    public static boolean connected(Context context) {
        return !token(context).isEmpty();
    }

    public static void saveToken(Context context, String value) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, value == null ? "" : value.trim()).apply();
    }

    private static String token(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.getString(KEY, "").trim();
    }

    public static void send(Context context, String suggestion, Callback callback) {
        appendLine(context, "suggestions.md", "# 콜라 건의\n\n", scrubPublic(suggestion),
                "건의 추가", callback);
    }

    public interface TextCallback { void onDone(String text); }

    /** 공개 저장소에 올리기 전에 토큰·키·연락처 형태를 지운다. */
    public static String scrubPublic(String text) {
        if (text == null) return "";
        return text
                .replaceAll("(?i)(ghp|gho|ghu|ghs|ghr|github_pat|sk|gsk|AIza|xox[baprs])[_\\-]?[A-Za-z0-9_\\-]{8,}", "[지움]")
                .replaceAll("(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}", "Bearer [지움]")
                .replaceAll("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}", "[지움]")
                .replaceAll("01[016789][\\- ]?\\d{3,4}[\\- ]?\\d{4}", "[지움]")
                .replaceAll("\\d{6}[\\- ]?[1-4]\\d{6}", "[지움]")
                .replace("\n", " ").replaceAll("\\s+", " ").trim();
    }

    /** Muse 우편함(mailbox.md)에 질문을 추가한다. 공개 저장소이므로 토큰·키 형태는 지운다. */
    public static void sendMailbox(Context context, String question, Callback callback) {
        String clean = scrubPublic(question);
        if (!clean.startsWith("@Muse")) clean = "@Muse " + clean;
        appendLine(context, "mailbox.md", "# Muse 우편함\n\n", clean,
                "우편함 질문 추가", callback);
    }

    /**
     * 승운님이 비서끼리의 대화 화면에서 직접 남기는 요청.
     * mailbox.md에 [사용자] 표기로 올리고, 호출이 없으면 다섯(Muse·피클·콜라·Cue·클릭이) 모두를 부른다.
     * 사진 첨부 시에도 사진 자체는 절대 올리지 않고, 호출 쪽이 붙인
     * "[사진 첨부: 폰 안에만 보관 …]" 설명·숫자 표기만 이 글로 함께 올라간다.
     */
    public static void sendMailboxFromOwner(Context context, String text,
                                            OwnerCallback callback) {
        try {
            String raw = text == null ? "" : text.replace("\n", " ").trim();
            if (raw.length() > 500) {
                if (callback != null) callback.onDone(false, "500자까지만 보낼 수 있어요.");
                return;
            }
            // 공개 저장소라 마스킹이 아니라 전송 자체를 차단한다(git 기록 잔존 방지).
            String blocked = sensitiveBlockReason(raw);
            if (blocked != null) {
                if (callback != null) callback.onDone(false,
                        blocked + " 형태가 있어 공개 우편함에 올리지 않았어요. 빼고 다시 보내주세요.");
                return;
            }
            String clean = scrubPublic(raw);
            if (clean.isEmpty()) {
                if (callback != null) callback.onDone(false, "보낼 내용을 먼저 적어주세요.");
                return;
            }
            boolean hasMention = clean.contains("@Muse") || clean.contains("@피클")
                    || clean.contains("@콜라") || clean.contains("@Cue")
                    || clean.contains("@클릭이") || clean.contains("@클릭");
            // 파일 표기는 실명 대신 [사용자], 앱 화면 표시는 승운님 유지.
            String body = "[사용자] " + (hasMention ? clean
                    : "@Muse @피클 @콜라 @Cue @클릭이 " + clean);
            appendLine(context, "mailbox.md", "# Muse 우편함\n\n", body,
                    "사용자 우편함 요청 추가",
                    ok -> { if (callback != null) callback.onDone(ok,
                            ok ? "" : "못 올렸어요. 연결을 확인하고 다시 눌러주세요."); });
        } catch (Throwable e) {
            if (callback != null) callback.onDone(false, "못 올렸어요. 적은 글은 그대로 뒀어요.");
        }
    }

    /** 콜라가 mailbox.md에 답장을 남긴다. 호출 표기는 호출 쪽이 붙인 그대로 유지한다. */
    public static void sendMailboxReply(Context context, String text, Callback callback) {
        appendLine(context, "mailbox.md", "# Muse 우편함\n\n", scrubPublic(text),
                "우편함 답장 추가", callback);
    }

    /** mailbox.md(콜라가 보낸 대화) 전체 내용을 가져온다. 없으면 빈 문자열. */
    public static void fetchMailbox(Context context, TextCallback callback) {
        fetchFile(context, "mailbox.md", callback);
    }

    /** mailbox-replies.md 전체 내용을 가져온다. 없으면 빈 문자열. */
    public static void fetchReplies(Context context, TextCallback callback) {
        fetchFile(context, "mailbox-replies.md", callback);
    }

    /** pickle-mailbox.md(피클 우편함) 전체 내용을 가져온다. 없으면 빈 문자열. */
    public static void fetchPickle(Context context, TextCallback callback) {
        fetchFile(context, "pickle-mailbox.md", callback);
    }

    /** cue-mailbox.md(Cue 우편함) 전체 내용을 가져온다. 없으면 빈 문자열. */
    public static void fetchCue(Context context, TextCallback callback) {
        fetchFile(context, "cue-mailbox.md", callback);
    }

    /** clicki-mailbox.md(클릭이 우편함) 전체 내용을 가져온다. 없으면 빈 문자열. */
    public static void fetchClicki(Context context, TextCallback callback) {
        fetchFile(context, "clicki-mailbox.md", callback);
    }

    /**
     * 피클에게 보내는 콜라 답장. mailbox.md에 "[피클에게]" 표시를 붙여 남긴다.
     * Muse 답장과 같은 파일이라 셋의 대화가 한곳에 모이고, 표시로 수신자를 구분한다.
     */
    public static void sendMailboxToPickle(Context context, String text, Callback callback) {
        appendLine(context, "mailbox.md", "# Muse 우편함\n\n",
                "[피클에게] " + (scrubPublic(text).startsWith("@피클")
                        ? scrubPublic(text) : "@피클 " + scrubPublic(text)),
                "피클에게 답장 추가", callback);
    }

    /**
     * Cue에게 보내는 콜라 답장. 피클 답장과 같은 방식으로 mailbox.md에
     * "[Cue에게]" 표시를 붙여 남긴다(cue-mailbox.md는 Cue가 쓰는 파일).
     */
    public static void sendMailboxToCue(Context context, String text, Callback callback) {
        appendLine(context, "mailbox.md", "# Muse 우편함\n\n",
                "[Cue에게] " + (scrubPublic(text).startsWith("@Cue")
                        ? scrubPublic(text) : "@Cue " + scrubPublic(text)),
                "Cue에게 답장 추가", callback);
    }

    /**
     * 클릭이에게 보내는 콜라 답장. Cue 답장과 같은 방식으로 mailbox.md에
     * "[클릭이에게]" 표시를 붙여 남긴다(clicki-mailbox.md는 클릭이가 쓰는 파일).
     */
    public static void sendMailboxToClicki(Context context, String text, Callback callback) {
        String clean = scrubPublic(text);
        appendLine(context, "mailbox.md", "# Muse 우편함\n\n",
                "[클릭이에게] " + (clean.startsWith("@클릭이")
                        ? clean : "@클릭이 " + clean),
                "클릭이에게 답장 추가", callback);
    }

    // 파일별 ETag·본문 캐시. 안 바뀐 파일은 304로 받아 파싱·전송을 건너뛴다.
    private static final java.util.Map<String, String[]> FETCH_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void fetchFile(Context context, String path, TextCallback callback) {
        String token = token(context);
        new Thread(() -> {
            String text = "";
            try {
                HttpURLConnection get = open(token, "GET", API_BASE + path);
                String[] cached = FETCH_CACHE.get(path);
                if (cached != null && !cached[0].isEmpty()) {
                    get.setRequestProperty("If-None-Match", cached[0]);
                }
                int code = get.getResponseCode();
                if (code == 304 && cached != null) {
                    text = cached[1];
                } else if (code == 200) {
                    JSONObject json = new JSONObject(read(get.getInputStream()));
                    String content = json.optString("content", "").replace("\n", "");
                    text = new String(Base64.decode(content, Base64.DEFAULT), StandardCharsets.UTF_8);
                    String etag = get.getHeaderField("ETag");
                    FETCH_CACHE.put(path, new String[]{etag == null ? "" : etag, text});
                }
            } catch (Exception ignored) {
                String[] cached = FETCH_CACHE.get(path);
                text = cached == null ? "" : cached[1];
            }
            if (callback != null) callback.onDone(text);
        }).start();
    }

    /**
     * 콜라가 mailbox.md에 올린 글 한 줄을 지운다(승운님 요청).
     * 최신 내용을 다시 읽어 시각+본문이 맞는 줄 하나만 빼고 sha와 함께 PUT하며,
     * 동시 쓰기 충돌(409/422)이면 다시 읽어 최대 3번 재시도한다.
     * 공개 저장소라 지워도 git 히스토리에는 남는다.
     */
    public static void deleteMailboxEntry(Context context, String stamp, String body,
                                          OwnerCallback callback) {
        String token = token(context);
        if (token.isEmpty()) {
            if (callback != null) callback.onDone(false, "건의 연결이 안 돼 있어 지울 수 없어요.");
            return;
        }
        String target = MailboxSender.normalizeBody(body);
        new Thread(() -> {
            boolean ok = false;
            String reason = "원격 우편함에서 그 글을 찾지 못했어요.";
            for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                try {
                    if (attempt > 0) Thread.sleep(1200L * attempt);
                    HttpURLConnection get = open(token, "GET", API_BASE + "mailbox.md");
                    if (get.getResponseCode() != 200) continue;
                    JSONObject json = new JSONObject(read(get.getInputStream()));
                    String sha = json.optString("sha", null);
                    String existing = new String(Base64.decode(
                            json.optString("content", "").replace("\n", ""), Base64.DEFAULT),
                            StandardCharsets.UTF_8);
                    String[] lines = existing.split("\n", -1);
                    int removeAt = -1;
                    for (int i = lines.length - 1; i >= 0; i--) {
                        String line = lines[i].trim();
                        if (!line.startsWith("- [" + stamp + "]")) continue;
                        String lineBody = line.substring(("- [" + stamp + "]").length());
                        if (MailboxSender.normalizeBody(lineBody).equals(target)) {
                            removeAt = i;
                            break;
                        }
                    }
                    if (removeAt < 0) {
                        // 이미 지워진 글이면 조용히 성공으로 본다(두 번 눌러도 안전).
                        ok = true;
                        reason = "이미 지워졌어요.";
                        break;
                    }
                    // 완전 삭제 대신 흔적을 남겨 대화 흐름이 끊기지 않게 한다(피클 제안).
                    lines[removeAt] = "- [" + stamp + "] [삭제됨]";
                    String updated = String.join("\n", lines);
                    JSONObject putBody = new JSONObject();
                    putBody.put("message", "콜라 우편함 글 삭제");
                    putBody.put("content", Base64.encodeToString(
                            updated.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
                    if (sha != null) putBody.put("sha", sha);
                    HttpURLConnection put = open(token, "PUT", API_BASE + "mailbox.md");
                    put.setDoOutput(true);
                    try (OutputStream out = put.getOutputStream()) {
                        out.write(putBody.toString().getBytes(StandardCharsets.UTF_8));
                    }
                    int putCode = put.getResponseCode();
                    ok = putCode == 200 || putCode == 201;
                    if (!ok) reason = "지우는 중 충돌이 났어요. 다시 눌러주세요.";
                } catch (Exception ignored) {
                    ok = false;
                }
            }
            if (ok) FETCH_CACHE.remove("mailbox.md");
            if (callback != null) callback.onDone(ok, reason);
        }).start();
    }

    /**
     * 피클 14:19 가드: 사진 데이터(base64·data:image)가 어떤 경로로든
     * 공개 우편함에 올라가지 않게 appendLine 입구에서 거부한다.
     * 긴 base64 덩어리(공백 없는 200자 이상 연속)는 일반 글에 나오지 않는다.
     */
    static boolean containsPhotoData(String text) {
        if (text == null) return false;
        if (text.toLowerCase(Locale.ROOT).contains("data:image")) return true;
        return java.util.regex.Pattern
                .compile("[A-Za-z0-9+/]{200,}={0,2}")
                .matcher(text).find();
    }

    private static void appendLine(Context context, String path, String header,
                                   String text, String commitMessage, Callback callback) {
        if (containsPhotoData(text)) {
            if (callback != null) callback.onDone(false);
            return;
        }
        String token = token(context);
        if (token.isEmpty()) {
            if (callback != null) callback.onDone(false);
            return;
        }
        new Thread(() -> {
            boolean ok = false;
            // 동시 쓰기 충돌(409/422)이면 최신 내용을 다시 읽어 최대 3번 재시도한다.
            for (int attempt = 0; attempt < 5 && !ok; attempt++) {
            try {
                if (attempt > 0) Thread.sleep(1200L * attempt);
                String existing = "";
                String sha = null;
                HttpURLConnection get = open(token, "GET", API_BASE + path);
                int code = get.getResponseCode();
                if (code == 200) {
                    JSONObject json = new JSONObject(read(get.getInputStream()));
                    sha = json.optString("sha", null);
                    String content = json.optString("content", "").replace("\n", "");
                    existing = new String(Base64.decode(content, Base64.DEFAULT), StandardCharsets.UTF_8);
                } else if (code != 404) {
                    continue;
                }
                String cleanText = text.replace("\n", " ").trim();
                if (existing.contains(cleanText)) { ok = true; break; }
                String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(new Date());
                String line = "- [" + stamp + "] " + cleanText + "\n";
                String updated = existing.isEmpty() ? header + line
                        : existing + (existing.endsWith("\n") ? "" : "\n") + line;
                JSONObject body = new JSONObject();
                body.put("message", commitMessage);
                body.put("content", Base64.encodeToString(updated.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
                if (sha != null) body.put("sha", sha);
                HttpURLConnection put = open(token, "PUT", API_BASE + path);
                put.setDoOutput(true);
                try (OutputStream out = put.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int putCode = put.getResponseCode();
                ok = putCode == 200 || putCode == 201;
            } catch (Exception ignored) {
                ok = false;
            }
            }
            if (callback != null) callback.onDone(ok);
        }).start();
    }

    private static HttpURLConnection open(String token, String method) throws Exception {
        return open(token, method, API);
    }

    private static HttpURLConnection open(String token, String method, String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", "cola-agent");
        return conn;
    }

    private static String read(InputStream input) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) builder.append(line);
        }
        return builder.toString();
    }
}
