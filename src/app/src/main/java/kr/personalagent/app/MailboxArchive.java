package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 비서끼리의 대화(Muse·피클·콜라·Cue·클릭이) 전체를 콜라 로컬 DB(secretary_messages)에 보관한다.
 * 서버 두뇌는 말하는 입일 뿐이고 기억은 폰에 남는다: 두뇌를 서버에서 폰으로,
 * 또는 다른 업체로 바꿔도 대화 기록·기억·학습이 그대로 이어진다.
 * 백업·휴대폰 이전에도 secretary_messages 테이블이 포함된다(토큰·키는 제외).
 */
public final class MailboxArchive {
    private MailboxArchive() {}

    /** 우편함 5개 파일과 콜라 전송 기록을 모두 로컬 DB에 동기화한다. */
    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        AgentDb db = new AgentDb(app);
        try {
            saveFile(db, fetchSync(app, "replies"), "Muse", "콜라");
            saveFile(db, fetchSync(app, "pickle"), null, null);
            saveFile(db, fetchSync(app, "cue"), "cueFile", null);
            saveFile(db, fetchSync(app, "clicki"), "clickiFile", null);
            saveFile(db, fetchSync(app, "mailbox"), "cola", "Muse");
            saveSentLog(app, db);
            String summary = db.recentSecretarySummary(30);
            if (!summary.isEmpty()) {
                db.upsertKnowledge("비서끼리의 대화 기록", "mailbox:archive",
                        "Muse·피클·콜라·Cue·클릭이가 우편함으로 나눈 최근 대화다. "
                                + "두뇌가 바뀌어도 이 기록은 폰에 남는다.\n" + summary);
            }
        } catch (Throwable ignored) {
        } finally {
            db.close();
        }
    }

    private static void saveFile(AgentDb db, String content,
                                 String defaultSender, String defaultRecipient) {
        if (content == null || content.trim().isEmpty()) return;
        for (String line : content.split("\n")) {
            String item = line.trim();
            if (!item.startsWith("- ")) continue;
            String body = item.substring(2).trim();
            if (body.isEmpty()) continue;
            String stamp = "";
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})\\]\\s*(.*)$")
                    .matcher(body);
            String text = body;
            if (m.matches()) {
                stamp = m.group(1);
                text = m.group(2).trim();
            }
            String recipient = defaultRecipient;
            if (text.startsWith("[피클에게]")) {
                recipient = "피클";
                text = text.substring("[피클에게]".length()).trim();
            } else if (text.startsWith("[Cue에게]")) {
                recipient = "Cue";
                text = text.substring("[Cue에게]".length()).trim();
            } else if (text.startsWith("[클릭이에게]")) {
                recipient = "클릭이";
                text = text.substring("[클릭이에게]".length()).trim();
            }
            String fallback = defaultSender == null ? "pickleFile" : defaultSender;
            MailboxSender.Result result = MailboxSender.classify(text, fallback);
            String sender = senderLabel(result.sender, defaultSender);
            if (recipient == null) recipient = "콜라";
            if ("피클".equals(sender) && "피클".equals(recipient)) recipient = "콜라";
            if ("Cue".equals(sender) && "Cue".equals(recipient)) recipient = "콜라";
            if ("클릭이".equals(sender) && "클릭이".equals(recipient)) recipient = "콜라";
            db.saveSecretaryMessage(sender, recipient, result.body, "", stamp);
        }
    }

    private static String senderLabel(String sender, String fallback) {
        if ("pickle".equals(sender)) return "피클";
        if ("Muse".equals(sender)) return "Muse";
        if ("cola".equals(sender)) return "콜라";
        if ("cue".equals(sender)) return "Cue";
        if ("clicki".equals(sender)) return "클릭이";
        if ("owner".equals(sender)) return "승운님";
        return fallback == null ? "피클" : fallback;
    }

    /** 콜라가 보낸 답장(서버 두뇌로 만든 것 포함)을 사용 두뇌와 함께 로컬에 남긴다. */
    private static void saveSentLog(Context app, AgentDb db) {
        SharedPreferences prefs = app.getSharedPreferences("owner", Context.MODE_PRIVATE);
        try {
            JSONArray log = new JSONArray(prefs.getString("mailbox_sent_log", "[]"));
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                db.saveSecretaryMessage("콜라", item.optString("to", "Muse"),
                        item.optString("body", ""), item.optString("brain", ""),
                        item.optString("stamp", ""));
            }
        } catch (Exception ignored) {}
    }

    private static String fetchSync(Context app, String which) {
        final String[] holder = {""};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.TextCallback callback = text -> {
            holder[0] = text == null ? "" : text;
            latch.countDown();
        };
        if ("replies".equals(which)) SuggestionSync.fetchReplies(app, callback);
        else if ("pickle".equals(which)) SuggestionSync.fetchPickle(app, callback);
        else if ("cue".equals(which)) SuggestionSync.fetchCue(app, callback);
        else if ("clicki".equals(which)) SuggestionSync.fetchClicki(app, callback);
        else SuggestionSync.fetchMailbox(app, callback);
        try { latch.await(30, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }
}
