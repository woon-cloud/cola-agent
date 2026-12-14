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

    private static void fetchFile(Context context, String path, TextCallback callback) {
        String token = token(context);
        new Thread(() -> {
            String text = "";
            try {
                HttpURLConnection get = open(token, "GET", API_BASE + path);
                if (get.getResponseCode() == 200) {
                    JSONObject json = new JSONObject(read(get.getInputStream()));
                    String content = json.optString("content", "").replace("\n", "");
                    text = new String(Base64.decode(content, Base64.DEFAULT), StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
                text = "";
            }
            if (callback != null) callback.onDone(text);
        }).start();
    }

    private static void appendLine(Context context, String path, String header,
                                   String text, String commitMessage, Callback callback) {
        String token = token(context);
        if (token.isEmpty()) {
            if (callback != null) callback.onDone(false);
            return;
        }
        new Thread(() -> {
            boolean ok = false;
            // 동시 쓰기 충돌(409/422)이면 최신 내용을 다시 읽어 최대 3번 재시도한다.
            for (int attempt = 0; attempt < 3 && !ok; attempt++) {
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
