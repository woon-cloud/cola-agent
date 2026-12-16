package kr.personalagent.app;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 우편함 메시지 보낸 사람 판정.
 * 우선순위: 명시 표기([피클]/[Muse]/[콜라]/[Cue]/[클릭이], 피클:/Muse:/콜라:/Cue:/클릭이:)
 * → 자기소개("나 피클이야", "나 Muse야", "나 Cue야", "나 클릭이야")
 * → 부르는 대상("피클, 안녕"이면 피클이 아님, "안녕 Muse"이면 Muse가 아님)
 * → 파일 기본값(mailbox-replies=Muse, mailbox=콜라, pickle-mailbox=피클, cue-mailbox=Cue,
 * clicki-mailbox=클릭이).
 */
final class MailboxSender {
    static final class Result {
        final String sender; // "Muse" | "cola" | "pickle" | "cue" | "clicki" | "owner"
        final String body;

        Result(String sender, String body) {
            this.sender = sender;
            this.body = body;
        }
    }

    private static final Pattern SELF_PICKLE = Pattern.compile(
            "(나|저|저는|나는)\\s*피클(이야|이에요|예요|입니다)|^피클(이야|이에요|예요|입니다)");
    private static final Pattern SELF_CLAUDE = Pattern.compile(
            "(나|저|저는|나는)\\s*Muse(야|이에요|예요|입니다)|^Muse(야|이에요|예요|입니다)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SELF_COLA = Pattern.compile(
            "(나|저|저는|나는)\\s*콜라(야|이에요|예요|입니다)|^콜라(야|이에요|예요|입니다)");
    private static final Pattern SELF_CUE = Pattern.compile(
            "(나|저|저는|나는)\\s*Cue(야|이에요|예요|입니다)|^Cue(야|이에요|예요|입니다)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SELF_CLICKI = Pattern.compile(
            "(나|저|저는|나는)\\s*클릭이(야|이에요|예요|입니다)|^클릭이(야|이에요|예요|입니다)");

    private MailboxSender() {}

    /** 현재 비서 단톡방 명단(163): Muse·피클·콜라 셋. Cue·클릭이는 제외됐다. */
    static final String[] MEMBERS = {"Muse", "pickle", "cola"};
    /** 호출이 없을 때 붙이는 기본 멘션. 화면 낙관 말풍선과 실제 본문이 이 값을 공유한다. */
    static final String DEFAULT_MENTION_PREFIX = "@Muse @피클 @콜라 ";

    static boolean hasMention(String text) {
        return text != null && (text.contains("@Muse") || text.contains("@피클")
                || text.contains("@콜라"));
    }

    /** 원격에 올라갈 모습(호출 기본값 포함). */
    static String displayBody(String combined) {
        String body = combined == null ? "" : combined;
        return hasMention(body) ? body : DEFAULT_MENTION_PREFIX + body;
    }

    /** 승운님 글의 실제 우편함 본문. displayBody와 멘션이 같아야 한다. */
    static String ownerBody(String clean) {
        return "[사용자] " + displayBody(clean);
    }

    /** 이 글을 아직 안 읽은 현재 명단 인원(보낸 사람 제외, 최대 3). */
    static int unreadCount(String sender, java.util.Map<String, String> readUpTo, String stamp) {
        int unread = 0;
        for (String who : MEMBERS) {
            if (who.equals(sender)) continue;
            String upTo = readUpTo == null ? null : readUpTo.get(who);
            if (upTo == null || stamp == null || upTo.compareTo(stamp) < 0) unread++;
        }
        return unread;
    }

    /** 말풍선마다 붙는 작성자 표시 이름. 제외된 Cue·클릭이 옛 글도 이름을 그대로 보여준다. */
    static String label(String sender) {
        if ("owner".equals(sender)) return "승운님";
        if ("Muse".equals(sender)) return "Muse";
        if ("pickle".equals(sender)) return "피클";
        if ("cue".equals(sender)) return "Cue";
        if ("clicki".equals(sender)) return "클릭이";
        if ("cola".equals(sender)) return "콜라";
        return sender == null || sender.isEmpty() ? "알 수 없음" : sender;
    }

    /**
     * 중복 판정용 본문 정규화.
     * 수신 표기([피클에게]/(피클에게) 등), 보낸 사람 표기, 두뇌 표기((Groq 두뇌) 등)를
     * 떼고 공백을 하나로 줄여, 로컬 전송 기록과 원격 기록이 같은 메시지로 판정되게 한다.
     */
    static String normalizeBody(String raw) {
        String body = raw == null ? "" : raw.trim();
        body = body.replaceFirst("^\\[(피클|Muse|콜라|Cue|클릭이|승운님|사용자)에게\\]\\s*", "");
        body = body.replaceFirst("^\\((피클|Muse|콜라|Cue|클릭이|승운님|사용자)에게\\)\\s*", "");
        body = body.replaceFirst("^\\[(피클|Muse|콜라|Cue|클릭이|승운님|사용자)\\]\\s*", "");
        body = body.replaceFirst("^(피클|Muse|콜라|Cue|클릭이|승운님|사용자)[:：]\\s*", "");
        body = body.replaceAll("\\s*\\((피클|Muse|콜라|Cue|클릭이|승운님|사용자)에게\\)\\s*$", "");
        body = body.replaceAll("\\s*\\[[^\\]]*두뇌[^\\]]*\\]\\s*$", "");
        body = body.replaceAll("\\s*\\([^)]*두뇌[^)]*\\)\\s*$", "");
        body = body.replaceAll("\\s*·\\s*[^·]*두뇌\\s*$", "");
        return body.replaceAll("\\s+", " ").trim();
    }

    /** source: "Muse"(mailbox-replies) | "cola"(mailbox) | "pickleFile"(pickle-mailbox) | "cueFile"(cue-mailbox) | "clickiFile"(clicki-mailbox) */
    static Result classify(String rawBody, String source) {
        String body = rawBody == null ? "" : rawBody.trim();

        // 1) 명시 표기
        String[][] tags = {
                {"[피클]", "pickle"}, {"[Muse]", "Muse"}, {"[콜라]", "cola"}, {"[Cue]", "cue"},
                {"[클릭이]", "clicki"}, {"[클릭]", "clicki"},
                {"[승운님]", "owner"}, {"[사용자]", "owner"},
                {"피클:", "pickle"}, {"피클：", "pickle"},
                {"Muse:", "Muse"}, {"Muse：", "Muse"},
                {"Cue:", "cue"}, {"Cue：", "cue"},
                {"클릭이:", "clicki"}, {"클릭이：", "clicki"},
                {"클릭:", "clicki"}, {"클릭：", "clicki"},
                {"콜라:", "cola"}, {"콜라：", "cola"}, {"승운님:", "owner"}, {"승운님：", "owner"}, {"사용자:", "owner"}, {"사용자：", "owner"},
        };
        for (String[] tag : tags) {
            if (body.regionMatches(true, 0, tag[0], 0, tag[0].length())) {
                return new Result(tag[1], body.substring(tag[0].length()).trim());
            }
        }
        // 수신자 표기는 콜라가 남긴 답장이다.
        if (body.startsWith("[피클에게]")) {
            return new Result("cola",
                    body.substring("[피클에게]".length()).trim() + " (피클에게)");
        }
        if (body.startsWith("[Muse에게]")) {
            return new Result("cola",
                    body.substring("[Muse에게]".length()).trim() + " (Muse에게)");
        }
        if (body.startsWith("[Cue에게]")) {
            return new Result("cola",
                    body.substring("[Cue에게]".length()).trim() + " (Cue에게)");
        }
        if (body.startsWith("[클릭이에게]")) {
            return new Result("cola",
                    body.substring("[클릭이에게]".length()).trim() + " (클릭이에게)");
        }

        // 2) 자기소개
        if (SELF_PICKLE.matcher(body).find()) return new Result("pickle", body);
        if (SELF_CLAUDE.matcher(body).find()) return new Result("Muse", body);
        if (SELF_COLA.matcher(body).find()) return new Result("cola", body);
        if (SELF_CUE.matcher(body).find()) return new Result("cue", body);
        if (SELF_CLICKI.matcher(body).find()) return new Result("clicki", body);

        // 3) 부르는 대상: 상대 이름을 부르면 보낸 사람은 그 상대가 아니다.
        String lower = body.toLowerCase(Locale.ROOT);
        boolean callsPickle = body.startsWith("피클,") || body.startsWith("피클，")
                || body.startsWith("피클!") || body.startsWith("안녕 피클")
                || body.startsWith("피클 안녕");
        boolean callsClaude = lower.startsWith("Muse,") || lower.startsWith("Muse!")
                || body.startsWith("안녕 Muse") || lower.startsWith("Muse 안녕");
        boolean callsClick = body.startsWith("클릭이,") || body.startsWith("클릭이，")
                || body.startsWith("클릭이!") || body.startsWith("안녕 클릭이")
                || body.startsWith("클릭이 안녕");
        if ("pickleFile".equals(source)) {
            if (callsPickle) return new Result("Muse", body);
            if (callsClaude) return new Result("pickle", body);
            if (callsClick) return new Result("pickle", body);
        }
        if ("clickiFile".equals(source)) {
            if (callsClick) return new Result("Muse", body);
            if (callsClaude) return new Result("clicki", body);
            if (callsPickle) return new Result("clicki", body);
        }

        // 4) 파일 기본값
        if ("pickleFile".equals(source)) return new Result("pickle", body);
        if ("cueFile".equals(source)) return new Result("cue", body);
        if ("clickiFile".equals(source)) return new Result("clicki", body);
        if ("cola".equals(source)) return new Result("cola", body);
        return new Result("Muse", body);
    }
}
