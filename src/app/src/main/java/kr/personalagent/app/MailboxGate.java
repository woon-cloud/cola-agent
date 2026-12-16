package kr.personalagent.app;

/**
 * 156: 콜라 우편함 쓰기 게이트(승운님 결정 2026-12-16).
 * 무료 서버 5개 한도를 아끼려고, 콜라는 꼭 필요할 때만 우편함에 쓴다.
 * 평소에는 읽기 전용(구경)이며, 교육은 우편함 채팅이 아니라 주기 패치로 한다.
 * 쓰기가 허용되는 경우: @콜라 호출, 승운님 직접 요청(owner/manual),
 * 중요 소식 전달(호출 쪽이 명시). 그 외 자동 답장·30분 인사는 쓰지 않는다.
 */
public final class MailboxGate {
    private MailboxGate() {}

    public static boolean shouldWrite(String message, boolean manual, boolean owner) {
        if (owner || manual) return true;
        return isCalled(message);
    }

    /**
     * 157: 호출은 글 앞머리의 @멘션 나열 안에 있을 때만 인정한다.
     * 본문 중간에서 "@콜라 호출"을 언급·인용한 글(공지·복창)까지 호출로 세면
     * 구경 모드가 새어 콜라가 계속 답장한다(156 공유 뒤 14:40 답장 3건).
     */
    public static boolean isCalled(String message) {
        if (message == null) return false;
        String t = message.trim();
        // 보낸 사람 표기([Muse] 등)와 수신 표기를 걷어낸다.
        t = t.replaceFirst("^\\[(피클|Muse|콜라|Cue|클릭이|승운님|사용자)(에게)?\\]\\s*", "");
        // 앞머리 멘션 나열(@피클 @Cue @콜라 ...) 안에서만 찾는다.
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(@\\S+\\s+)*@콜라(\\s|,|!|\\?|$)").matcher(t);
        return m.find();
    }

    /** 중요 소식 전달처럼 콜라가 먼저 알려야 하는 글인지. */
    public static boolean isImportantNews(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.startsWith("[중요]") || t.startsWith("[긴급]") || t.startsWith("[공지]");
    }

    public static boolean shouldWriteNews(String text) {
        return isImportantNews(text);
    }

    /**
     * 156 크래시 가드: 이미지 작업 중에는 우편함 답장(작은두뇌 포함)을 연기한다.
     * 155 실기기에서 이미지 수정 10분 41초 중단+앱 종료 뒤 작은두뇌 답장이 겹쳐 보였다.
     * 승운님 직접 요청(manual/owner)도 이미지 중에는 연기하되 버리지 않는다(호출 쪽 재시도).
     */
    public static boolean shouldDeferReply(boolean imageGenerating, boolean imageWorkActive,
                                           boolean imageJobRunning) {
        return imageGenerating || imageWorkActive || imageJobRunning;
    }
}
