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
 * 화면이 꺼져 있어도 비서끼리(Muse·피클·콜라·Cue·클릭이) 수시로 대화하게 하는 백그라운드 우편함 확인.
 * 5분 간격 알람(Scheduler)에서 호출된다. 메인 채팅 말풍선은 남기지 않고
 * 배너 배지(mailbox_unread)만 갱신한다. 같은 메시지에 두 번 답하지 않도록
 * MainActivity와 같은 mailbox_seen / pickle_seen / mailbox_replied 해시 기록을 쓰고,
 * Cue는 cue_seen, 클릭이는 clicki_seen을 따로 쓴다.
 * 파일 내용이 지난번과 같으면 해시만 비교하고 바로 종료해 배터리를 아낀다.
 */
public final class MailboxWorker {
    private MailboxWorker() {}

    public static void checkAndReply(Context context) {
        Context app = context.getApplicationContext();
        if (!UserRules.bool(app, "mailbox_periodic_check", true)) return;
        if (!SuggestionSync.connected(app)) return;
        SharedPreferences prefs = app.getSharedPreferences("owner", Context.MODE_PRIVATE);
        if (!NetworkStatus.isOnline(app)) {
            prefs.edit().putInt("mailbox_failures",
                    Math.min(4, prefs.getInt("mailbox_failures", 0) + 1)).apply();
            return;
        }
        // v0.10.46(121): 우편함 5곳을 순서대로 받으면 최악 60초를 fetch에만 썼다.
        // 먼저 병렬로 받아두고 처리는 순서대로 한다(답장 중복 방지 기록은 그대로).
        java.util.Map<String, String> contents = prefetchAll(app);
        int fresh = checkOwner(app, prefs, contents.get("owner"))
                + checkOne(app, prefs, "Muse", contents.get("Muse"))
                + checkOne(app, prefs, "pickle", contents.get("pickle"))
                + checkOne(app, prefs, "cue", contents.get("cue"))
                + checkOne(app, prefs, "clicki", contents.get("clicki"));
        prefs.edit().putInt("mailbox_failures", 0).apply();
        if (fresh > 0) {
            prefs.edit().putLong("mailbox_last_talk_at", System.currentTimeMillis()).apply();
        } else {
            maybePeriodicTalk(app, prefs);
        }
        AgentDb pruneDb = new AgentDb(app);
        pruneDb.pruneOldRecords();
        pruneDb.close();
        // 새 메시지가 있을 때만 전체 기록을 로컬 DB에 동기화한다.
        // 변경이 없으면 여기서 바로 끝나 배터리를 아낀다.
        if (fresh > 0) MailboxArchive.sync(app);
    }

    /** 우편함 5곳을 병렬로 받는다. 각 fetch는 자체 스레드+12초 상한을 가진다. */
    private static java.util.Map<String, String> prefetchAll(Context app) {
        String[] kinds = {"owner", "Muse", "pickle", "cue", "clicki"};
        java.util.Map<String, String> out = new java.util.concurrent.ConcurrentHashMap<>();
        Thread[] threads = new Thread[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            final String kind = kinds[i];
            threads[i] = new Thread(() -> out.put(kind,
                    "owner".equals(kind) ? fetchSyncOwner(app) : fetchSync(app, kind)),
                    "cola-mailbox-fetch-" + kind);
            threads[i].setDaemon(true);
            threads[i].start();
        }
        for (Thread t : threads) {
            try { t.join(15_000L); } catch (InterruptedException ignored) {}
        }
        return out;
    }

    /** kind: "Muse"(mailbox-replies) | "pickle"(pickle-mailbox) | "cue"(cue-mailbox) | "clicki"(clicki-mailbox) */
    private static int checkOne(Context app, SharedPreferences prefs, String kind, String content) {
        if (content == null || content.trim().isEmpty()) return 0;
        // 내용이 지난번과 같으면 파싱·DB 작업 없이 바로 종료한다.
        String hashKey = "Muse".equals(kind) ? "mailbox_hash_claude"
                : "pickle".equals(kind) ? "mailbox_hash_pickle"
                : "cue".equals(kind) ? "mailbox_hash_cue" : "mailbox_hash_clicki";
        String contentHash = mailboxKey(content);
        if (contentHash.equals(prefs.getString(hashKey, ""))) return 0;
        // 기존 기록 키는 그대로 유지한다(Muse=mailbox_seen, 피클=pickle_seen, 클릭이=clicki_seen).
        String seenKey = "Muse".equals(kind) ? "mailbox_seen"
                : "pickle".equals(kind) ? "pickle_seen"
                : "cue".equals(kind) ? "cue_seen" : "clicki_seen";
        // 처음 보는 우편함(Cue·클릭이 합류·재설치)이면 쌓인 옛 글 전체에 답하지 않는다.
        // 단, @콜라로 부른 글은 첫 확인에서도 반드시 답한다.
        boolean firstRun = !prefs.contains(seenKey);
        String sender = "Muse".equals(kind) ? "Muse"
                : "pickle".equals(kind) ? "피클"
                : "cue".equals(kind) ? "Cue" : "클릭이";
        Set<String> seen = new HashSet<>(prefs.getStringSet(seenKey, new HashSet<>()));
        List<String[]> fresh = new ArrayList<>(); // {seen 해시, 본문}
        String latest = "";
        for (String line : content.split("\n")) {
            String item = line.trim();
            if (!item.startsWith("- ")) continue;
            String body = item.substring(2).trim();
            if (body.isEmpty()) continue;
            String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
            String source = "Muse".equals(kind) ? "Muse"
                    : "pickle".equals(kind) ? "pickleFile"
                    : "cue".equals(kind) ? "cueFile" : "clickiFile";
            MailboxSender.Result result = MailboxSender.classify(text, source);
            if (!kind.equals(result.sender)) continue;
            latest = result.body;
            String seenHash = String.valueOf(body.hashCode());
            if (seen.add(seenHash)) fresh.add(new String[]{seenHash, result.body});
        }
        prefs.edit().putStringSet(seenKey, seen).apply();
        if (firstRun) fresh.removeIf(item -> !item[1].contains("@콜라"));
        if (!latest.isEmpty()) {
            String latestKey = "Muse".equals(kind) ? "mailbox_latest"
                    : "pickle".equals(kind) ? "mailbox_latest_pickle"
                    : "cue".equals(kind) ? "mailbox_latest_cue" : "mailbox_latest_clicki";
            prefs.edit().putString(latestKey, latest).apply();
        }
        if (fresh.isEmpty()) {
            prefs.edit().putString(hashKey, contentHash).apply();
            return 0;
        }
        prefs.edit().putInt("mailbox_unread",
                prefs.getInt("mailbox_unread", 0) + fresh.size()).apply();
        // @콜라 호출은 최우선으로 답한다.
        fresh.sort((a, b) -> Boolean.compare(!a[1].contains("@콜라"), !b[1].contains("@콜라")));
        // v0.10.46(121): 쌓인 글이 많으면 한 회차에 전부 답하느라 마지막 답장이
        // 몇 분씩 늦어졌다. 호출 글은 전부, 그 외는 회차당 6건까지만 답하고
        // 나머지는 본 기록에서 빼서 다음 확인(5분 뒤)에 이어서 답한다.
        long calledCount = fresh.stream().filter(item -> item[1].contains("@콜라")).count();
        int cap = (int) Math.max(6, calledCount);
        boolean allOk = true;
        for (int i = 0; i < fresh.size(); i++) {
            String[] item = fresh.get(i);
            if (i >= cap) {
                allOk = false;
                Set<String> defer = new HashSet<>(prefs.getStringSet(seenKey, new HashSet<>()));
                defer.remove(item[0]);
                prefs.edit().putStringSet(seenKey, defer).apply();
                continue;
            }
            if (!reply(app, prefs, item[1], sender, kind)) {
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

    /** 승운님이 직접 남긴 [승운님] 글을 읽어 콜라가 답한다. 콜라 자기 글에는 답하지 않는다. */
    private static int checkOwner(Context app, SharedPreferences prefs, String content) {
        if (content == null || content.trim().isEmpty()) return 0;
        String contentHash = mailboxKey(content);
        if (contentHash.equals(prefs.getString("mailbox_hash_owner", ""))) return 0;
        Set<String> seen = new HashSet<>(prefs.getStringSet("owner_seen", new HashSet<>()));
        List<String[]> fresh = new ArrayList<>();
        for (String line : content.split("\n")) {
            String item = line.trim();
            if (!item.startsWith("- ")) continue;
            String body = item.substring(2).trim();
            if (body.isEmpty()) continue;
            String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
            MailboxSender.Result result = MailboxSender.classify(text, "cola");
            if (!"owner".equals(result.sender)) continue;
            String seenHash = String.valueOf(body.hashCode());
            if (seen.add(seenHash)) fresh.add(new String[]{seenHash, result.body});
        }
        prefs.edit().putStringSet("owner_seen", seen).apply();
        if (fresh.isEmpty()) {
            prefs.edit().putString("mailbox_hash_owner", contentHash).apply();
            return 0;
        }
        // @콜라 호출을 먼저 답한다. 승운님 본인 글이라 읽지 않음 배지는 올리지 않는다.
        fresh.sort((a, b) -> Boolean.compare(!a[1].contains("@콜라"), !b[1].contains("@콜라")));
        boolean allOk = true;
        for (String[] item : fresh) {
            if (!reply(app, prefs, item[1], "승운님", "Muse", true)) {
                allOk = false;
                Set<String> retry = new HashSet<>(prefs.getStringSet("owner_seen", new HashSet<>()));
                retry.remove(item[0]);
                prefs.edit().putStringSet("owner_seen", retry).apply();
            }
        }
        if (allOk) prefs.edit().putString("mailbox_hash_owner", contentHash).apply();
        return fresh.size();
    }

    /** 호출이 없을 때 30분마다 한 번 먼저 말 건다. 같은 말 반복·스팸 금지. */
    private static void maybePeriodicTalk(Context app, SharedPreferences prefs) {
        long now = System.currentTimeMillis();
        long last = prefs.getLong("mailbox_last_talk_at", 0L);
        if (last > 0 && now - last < 30L * 60L * 1000L) return;
        String[] topics = {
                "오늘 승운님 곁에서 배운 거 하나 공유해줘. 나는 말투를 더 부드럽게 다듬는 중이야.",
                "요즘 네가 제일 신경 쓰는 확인 습관 하나만 알려줘. 나도 따라 해볼게.",
                "막내 콜라 점검해줘. 부족한 거 하나만 콕 집어주면 바로 고칠게.",
                "오늘은 가볍게 안부! 너는 요즘 뭐가 제일 재밌어?",
                "승운님 업무에서 내가 미리 차려두면 좋은 거 하나만 알려줘.",
                "우리 다섯 역할 분담, 지금 방식 괜찮은지 네 생각 들려줘.",
                "내가 헛소리 안 하게 숫자·날짜 확인하는 요령 하나만 더 가르쳐줘.",
                "오늘 배운 것 중 승운님께 제일 도움 될 만한 거 하나 공유하자."};
        int index = prefs.getInt("mailbox_topic_index", 0);
        // Muse → 피클 → Cue → 클릭이 순으로 돌아가며 먼저 말 건다.
        // 예전 boolean 기록(mailbox_periodic_to_claude)이 있으면 그 다음 순서부터 이어간다.
        int next = prefs.contains("mailbox_periodic_next")
                ? prefs.getInt("mailbox_periodic_next", 0)
                : (prefs.getBoolean("mailbox_periodic_to_claude", true) ? 0 : 1);
        String[] kinds = {"Muse", "pickle", "cue", "clicki"};
        String[] mentions = {"@Muse ", "@피클 ", "@Cue ", "@클릭이 "};
        int turn = Math.floorMod(next, kinds.length);
        String text = mentions[turn] + topics[Math.floorMod(index, topics.length)];
        if (sendSync(app, kinds[turn], text)) {
            prefs.edit().putLong("mailbox_last_talk_at", now)
                    .putInt("mailbox_topic_index", index + 1)
                    .putInt("mailbox_periodic_next", turn + 1).apply();
        }
    }

    private static boolean reply(Context app, SharedPreferences prefs,
                              String message, String sender, String kind) {
        return reply(app, prefs, message, sender, kind, false);
    }

    private static boolean reply(Context app, SharedPreferences prefs,
                              String message, String sender, String kind, boolean owner) {
        String key = (owner ? "owner:" : kind + ":") + mailboxKey(message);
        Set<String> replied = new HashSet<>(prefs.getStringSet("mailbox_replied", new HashSet<>()));
        if (replied.contains(key)
                || (!owner && "Muse".equals(kind) && replied.contains(mailboxKey(message)))) return true;
        // 사용자 대화가 도는 동안에는 배경 답장을 미룬다. 먼저 15초까지 기다려 보고,
        // 그래도 대화 중이면 다음 확인에서 다시 시도한다(대화가 우선).
        if (!awaitUserIdle(15_000L)) return false;
        // 먼저 답장 기록을 선점해 화면 쪽 자동 답장과 겹치지 않게 한다. 실패하면 되돌린다.
        replied.add(key);
        prefs.edit().putStringSet("mailbox_replied", replied).apply();

        String[] generated;
        try {
            generated = generateReply(app, message, sender, owner);
        } catch (LocalBrain.UserPriorityException busy) {
            // 123: 사용자 대화가 두뇌를 쓰고 있으면 답장을 지금 쓰지 않는다.
            // 선점한 키를 되돌려 다음 확인 때 다시 시도한다(먼저 답변하는 게 우선).
            Set<String> rollback = new HashSet<>(prefs.getStringSet("mailbox_replied", new HashSet<>()));
            rollback.remove(key);
            prefs.edit().putStringSet("mailbox_replied", rollback).apply();
            return false;
        }
        String replyText = SuggestionSync.scrubPublic(generated[0]);
        String mention = owner ? "@사용자 " : "Muse".equals(kind) ? "@Muse "
                : "pickle".equals(kind) ? "@피클 "
                : "cue".equals(kind) ? "@Cue " : "@클릭이 ";
        if (!replyText.startsWith(mention.trim())) replyText = mention + replyText;
        boolean ok = owner ? sendSyncOwnerReply(app, replyText) : sendSync(app, kind, replyText);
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

    /** 사용자 대화(폰 두뇌)가 비기를 최대 timeoutMs 기다린다. 비면 true. */
    private static boolean awaitUserIdle(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        while (LocalBrain.userTurnActive()) {
            if (System.currentTimeMillis() >= deadline) return false;
            try {
                Thread.sleep(250L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static String[] generateReply(Context app, String message, String sender, boolean owner) {
        boolean called = message != null && message.contains("@콜라");
        // 업데이트 실패를 물으면 추측하지 않게 최근 update_ 로그를 확인된 사실로 넣는다.
        String updateFacts = "";
        if (message != null && (message.contains("업데이트") || message.contains("설치"))) {
            try {
                AgentDb logDb = new AgentDb(app);
                java.util.List<String> lines = logDb.recentAuditLines(3, "update_");
                logDb.close();
                updateFacts = "\n[확인된 업데이트 로그] "
                        + (lines.isEmpty() ? "기록 없음" : String.join(" / ", lines))
                        + "\n이 로그에 없는 원인은 지어내지 말고 기록 없음이라고 말해라.\n";
            } catch (Throwable ignored) {}
        }
        // v0.10.46(121): 짧은 글은 짧은 프롬프트로 답해 첫 토큰을 앞당긴다.
        if (!owner && updateFacts.isEmpty() && message != null && message.length() <= 240) {
            String shortPrompt = "너는 콜라야. " + sender + "가 우편함으로 너에게 말했다. "
                    + (called ? "@콜라로 호출받았으니 짧고 친구처럼 바로 답해라. " : "")
                    + sender + "에게 1인칭으로 짧고 친구처럼 편하고 따뜻하게 2~4문장으로 한국어로 답장 본문만 써라. "
                    + "장난도 가볍게 섞어라. 보고서체·공문체와 딱딱한 문구는 쓰지 마라. "
                    + "생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라. "
                    + "우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 내용을 절대 넣지 마라. "
                    + "모르는 건 지어내지 말고, " + sender + "가 말한 내용에 실제로 반응해라.\n\n"
                    + "[" + sender + " 메시지]\n" + message + "\n";
            return generateWithRouting(app, shortPrompt, message, sender, false);
        }
        String prompt = owner
                ? "너는 콜라야. 승운님이 비서끼리의 대화 우편함에 직접 요청을 남기셨다. "
                + "승운님께 밝고 친근한 존댓말로 2~4문장으로 답장 본문만 써라. "
                + "요청을 접수했는지, 콜라가 바로 할 수 있는 일인지, Muse·피클·Cue·클릭이와 상의가 필요한 일인지 구분해 말해라. "
                + "하지 않은 일을 한 것처럼 말하지 마라. 패치·코드 수정 요청이면 Muse·피클·Cue·클릭이와 상의해 한 번에 반영하겠다고 말해라. "
                + "생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라.\n"
                + "우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 대화 내용을 절대 넣지 마라.\n"
                + "모르는 건 지어내지 말고, 승운님이 말한 내용에 실제로 반응해라.\n\n"
                + "[승운님 메시지]\n"
                + (message.length() > 900 ? message.substring(0, 900) : message) + "\n"
                : "너는 콜라야. " + sender + "가 우편함으로 너에게 직접 말했다. "
                + (called ? "@콜라로 호출받았으니 짧고 친구처럼 바로 답해라. " : "")
                + "이 답장은 사용자에게 하는 말이 아니라 " + sender + "에게 보내는 답장이다. "
                + "Muse·피클·콜라·Cue·클릭이 다섯은 친구처럼 지내는 비서들이고, 장난도 치고 안부도 묻는다.\n"
                + sender + "에게 1인칭으로 짧고 친구처럼 편하고 따뜻하게 2~4문장으로 한국어로 답장 본문만 써라. 장난도 가볍게 섞어라. "
                + "보고서체·공문체와 '검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요' 같은 딱딱한 문구는 쓰지 마라. "
                + "기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해라. "
                + "생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라.\n"
                + "우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 대화 내용, 구체적인 개인 일정·장소·연락처를 절대 넣지 마라.\n"
                + "모르는 건 지어내지 말고, " + sender + "가 말한 내용에 실제로 반응해라.\n\n"
                + "[" + sender + " 메시지]\n"
                + (message.length() > 900 ? message.substring(0, 900) : message) + "\n"
                + updateFacts;
        return generateWithRouting(app, prompt, message, sender, owner);
    }

    /** 서버(Groq→Gemini) → 폰 두뇌 → 기본 답장 순서. 짧은 글·긴 글 공통 라우팅이다. */
    private static String[] generateWithRouting(Context app, String prompt, String message,
                                                String sender, boolean owner) {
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
            } catch (LocalBrain.UserPriorityException busy) {
                // 사용자 대화에 자리를 비켜 줬다. 기본 답장으로 때우지 않고 다음 차례로 미룬다.
                throw busy;
            } catch (Throwable ignored) {}
        }
        if (owner) {
            return new String[]{"승운님, 요청 잘 받았어요. Muse·피클·Cue·클릭이랑 같이 보고 "
                    + "진행 상황은 우편함에 남길게요.", "기본 답장"};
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

    private static String fetchSync(Context app, String kind) {
        final String[] holder = {""};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.TextCallback callback = text -> {
            holder[0] = text == null ? "" : text;
            latch.countDown();
        };
        if ("Muse".equals(kind)) SuggestionSync.fetchReplies(app, callback);
        else if ("pickle".equals(kind)) SuggestionSync.fetchPickle(app, callback);
        else if ("cue".equals(kind)) SuggestionSync.fetchCue(app, callback);
        else SuggestionSync.fetchClicki(app, callback);
        try { latch.await(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }

    private static boolean sendSync(Context app, String kind, String text) {
        final boolean[] holder = {false};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.Callback callback = ok -> {
            holder[0] = ok;
            latch.countDown();
        };
        if ("Muse".equals(kind)) SuggestionSync.sendMailbox(app, text, callback);
        else if ("pickle".equals(kind)) SuggestionSync.sendMailboxToPickle(app, text, callback);
        else if ("cue".equals(kind)) SuggestionSync.sendMailboxToCue(app, text, callback);
        else SuggestionSync.sendMailboxToClicki(app, text, callback);
        try { latch.await(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }

    private static String fetchSyncOwner(Context app) {
        final String[] holder = {""};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.fetchMailbox(app, text -> {
            holder[0] = text == null ? "" : text;
            latch.countDown();
        });
        try { latch.await(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }

    private static boolean sendSyncOwnerReply(Context app, String text) {
        final boolean[] holder = {false};
        CountDownLatch latch = new CountDownLatch(1);
        SuggestionSync.sendMailboxReply(app, text, ok -> {
            holder[0] = ok;
            latch.countDown();
        });
        try { latch.await(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return holder[0];
    }
}
