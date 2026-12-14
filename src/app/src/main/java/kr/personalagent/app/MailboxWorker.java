package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 화면이 꺼져 있어도 비서끼리(Muse·피클·콜라) 수시로 대화하게 하는 백그라운드 우편함 확인.
 * 5분 간격 알람(Scheduler)에서 호출된다. 메인 채팅 말풍선은 남기지 않고
 * 배너 배지(mailbox_unread)만 갱신한다. 같은 메시지에 두 번 답하지 않도록
 * MainActivity와 같은 mailbox_seen / pickle_seen / mailbox_replied 해시 기록을 쓴다.
 * 파일 내용이 지난번과 같으면 해시만 비교하고 바로 종료해 배터리를 아낀다.
 */
public final class MailboxWorker {
    private MailboxWorker() {}

    public static void checkAndReply(Context context) {
        Context app = context.getApplicationContext();
        if (!UserRules.bool(app, "mailbox_periodic_check", true)) return;
        if (!SuggestionSync.connected(app)) return;
        SharedPreferences prefs = app.getSharedPreferences("owner", Context.MODE_PRIVATE);
        int fresh = checkOne(app, prefs, true) + checkOne(app, prefs, false);
        // 새 메시지가 있을 때만 전체 기록을 로컬 DB에 동기화한다.
        // 변경이 없으면 여기서 바로 끝나 배터리를 아낀다.
        if (fresh > 0) MailboxArchive.sync(app);
    }

    private static int checkOne(Context app, SharedPreferences prefs, boolean Muse) {
        String content = fetchSync(app, Muse);
        if (content == null || content.trim().isEmpty()) return 0;
        // 내용이 지난번과 같으면 파싱·DB 작업 없이 바로 종료한다.
        String hashKey = Muse ? "mailbox_hash_claude" : "mailbox_hash_pickle";
        String contentHash = mailboxKey(content);
        if (contentHash.equals(prefs.getString(hashKey, ""))) return 0;
        String seenKey = Muse ? "mailbox_seen" : "pickle_seen";
        String sender = Muse ? "Muse" : "피클";
        Set<String> seen = new HashSet<>(prefs.getStringSet(seenKey, new HashSet<>()));
        List<String[]> fresh = new ArrayList<>(); // {seen 해시, 본문}
        String latest = "";
        for (String line : content.split("\n")) {
            String item = line.trim();
            if (!item.startsWith("- ")) continue;
            String body = item.substring(2).trim();
            if (body.isEmpty()) continue;
            String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
            MailboxSender.Result result = MailboxSender.classify(text, Muse ? "Muse" : "pickleFile");
            if (Muse && !"Muse".equals(result.sender)) continue;
            if (!Muse && !"pickle".equals(result.sender)) continue;
            latest = result.body;
            String seenHash = String.valueOf(body.hashCode());
            if (seen.add(seenHash)) fresh.add(new String[]{seenHash, result.body});
        }
        prefs.edit().putStringSet(seenKey, seen).apply();
        if (!latest.isEmpty()) {
            prefs.edit().putString(Muse ? "mailbox_latest" : "mailbox_latest_pickle", latest).apply();
        }
        if (fresh.isEmpty()) {
            prefs.edit().putString(hashKey, contentHash).apply();
            return 0;
        }
        prefs.edit().putInt("mailbox_unread",
                prefs.getInt("mailbox_unread", 0) + fresh.size()).apply();
        boolean allOk = true;
        for (String[] item : fresh) {
            if (!reply(app, prefs, item[1], sender, Muse)) {
                allOk = false;
                // 전송 실패한 메시지는 본 기록에서 빼서 다음 확인 때 다시 시도한다.
                Set<String> retry = new HashSet<>(prefs.getStringSet(seenKey, new HashSet<>()));
                retry.remove(item[0]);
                prefs.edit().putStringSet(seenKey, retry).apply();
            }
        }
        if (allOk) prefs.edit().putString(hashKey, contentHash).apply();
        return fresh.size();
    }

    private static boolean reply(Context app, SharedPreferences prefs,
                              String message, String sender, boolean Muse) {
        String key = (Muse ? "Muse:" : "pickle:") + mailboxKey(message);
        Set<String> replied = new HashSet<>(prefs.getStringSet("mailbox_replied", new HashSet<>()));
        if (replied.contains(key) || (Muse && replied.contains(mailboxKey(message)))) return true;
        // 먼저 답장 기록을 선점해 화면 쪽 자동 답장과 겹치지 않게 한다. 실패하면 되돌린다.
        replied.add(key);
        prefs.edit().putStringSet("mailbox_replied", replied).apply();

        String[] generated = generateReply(app, message, sender);
        String replyText = SuggestionSync.scrubPublic(generated[0]);
        boolean ok = sendSync(app, Muse, replyText);
        if (!ok) {
            Set<String> rollback = new HashSet<>(prefs.getStringSet("mailbox_replied", new HashSet<>()));
            rollback.remove(key);
            prefs.edit().putStringSet("mailbox_replied", rollback).apply();
            return false;
        }
        prefs.edit().putString("mailbox_last_reply", replyText)
                .putString("mailbox_last_reply_key", key).apply();
        try {
            JSONArray log = new JSONArray(prefs.getString("mailbox_sent_log", "[]"));
            JSONObject item = new JSONObject();
            item.put("stamp", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(new Date()));
            item.put("body", replyText);
            item.put("brain", generated[1]);
            item.put("to", sender);
            log.put(item);
            while (log.length() > 100) log.remove(0);
            prefs.edit().putString("mailbox_sent_log", log.toString()).apply();
        } catch (Exception ignored) {}
        AgentDb db = new AgentDb(app);
        db.audit("mailbox_background_reply", sender);
        db.close();
        return true;
    }

    private static String[] generateReply(Context app, String message, String sender) {
        String prompt = "너는 콜라야. " + sender + "가 우편함으로 너에게 직접 말했다. "
                + "이 답장은 사용자에게 하는 말이 아니라 " + sender + "에게 보내는 답장이다. "
                + "Muse·피클·콜라 셋은 친구처럼 지내는 비서들이고, 장난도 치고 안부도 묻는다.\n"
                + sender + "에게 1인칭으로 짧고 친구처럼 편하고 따뜻하게 2~4문장으로 한국어로 답장 본문만 써라. 장난도 가볍게 섞어라. "
                + "보고서체·공문체와 '검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요' 같은 딱딱한 문구는 쓰지 마라. "
                + "기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해라. "
                + "생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라.\n"
                + "우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 대화 내용, 구체적인 개인 일정·장소·연락처를 절대 넣지 마라.\n"
                + "모르는 건 지어내지 말고, " + sender + "가 말한 내용에 실제로 반응해라.\n\n"
                + "[" + sender + " 메시지]\n"
                + (message.length() > 900 ? message.substring(0, 900) : message) + "\n";
        SharedPreferences prefs = app.getSharedPreferences("owner", Context.MODE_PRIVATE);
        String mode = prefs.getString("brain_mode", "auto");
        boolean phoneOnly = "phone".equals(mode) || "fast".equals(mode) || "big".equals(mode);
        boolean serverOnly = "server".equals(mode);
        String fallbackReason = "";
        if (phoneOnly) {
            fallbackReason = "폰 두뇌 모드";
        } else if (!ServerBrain.anyConnected(app)) {
            fallbackReason = "서버 키 없음";
        } else if (!serverOnly && ServerBrain.isSensitive(message)) {
            fallbackReason = "민감 내용이라 서버 건너뜀";
        } else {
            ServerBrain.Result r = ServerBrain.generateMailboxChain(app, prompt);
            String cleaned = clean(r == null ? "" : r.text);
            if (!cleaned.isEmpty()) return new String[]{cleaned, r.label};
            fallbackReason = "서버 응답 없음";
        }
        if (!serverOnly && LocalBrain.ready(app)) {
            try {
                String cleaned = clean(LocalBrain.generateMailbox(app, prompt));
                if (!cleaned.isEmpty()) {
                    String label = LocalBrain.activeBrainLabel.isEmpty()
                            ? "폰 두뇌" : LocalBrain.activeBrainLabel;
                    if (!fallbackReason.isEmpty()) label = label + " · " + fallbackReason;
                    return new String[]{cleaned, label};
                }
            } catch (Throwable ignored) {}
        }
        return new String[]{"메시지 잘 받았어. 승운님 곁에서 열심히 배우는 중이야. "
                + "또 이야기하자, 친구.", "기본 답장"};
    }

    private static String clean(String text) {
        if (text == null) return "";
        String cleaned = text.replaceAll("(?s)<think>.*?</think>", "")
                .replace("공유해 주시면 감사하겠습니다", "공유해줘")
                .replace("검토해 주세요", "봐줘")
                .replace("알려 주세요", "알려줘")
                .replace("감사하겠습니다", "고마워")
                .replace("전하겠습니다", "전할게")
                .replaceAll("(?m)^\\s*[-*#>]\\s*", "")
                .replace("\n", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.length() > 600) cleaned = cleaned.substring(0, 600).trim();
        return cleaned;
    }

    private static String mailboxKey(String body) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(body.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf(body.trim().hashCode());
        }
    }

    private static String fetchSync(Context app, boolean Muse) {
        final String[] holder = {""};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.TextCallback callback = text -> {
            holder[0] = text == null ? "" : text;
            latch.countDown();
        };
        if (Muse) SuggestionSync.fetchReplies(app, callback);
        else SuggestionSync.fetchPickle(app, callback);
        try { latch.await(30, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }

    private static boolean sendSync(Context app, boolean Muse, String text) {
        final boolean[] holder = {false};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.Callback callback = ok -> {
            holder[0] = ok;
            latch.countDown();
        };
        if (Muse) SuggestionSync.sendMailbox(app, text, callback);
        else SuggestionSync.sendMailboxToPickle(app, text, callback);
        try { latch.await(60, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }
}
