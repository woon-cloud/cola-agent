package kr.personalagent.app;

/** 209: 버그 고정 답변 반복 장애 조치. 순수 로직만 둔다(하네스 검증용). */
final class BugReportGate209 {
    private BugReportGate209() {}

    /**
     * 단순 불만 보고만 고정 답변 대상이다.
     * 질문·수정 지시·반복 지적이 섞이면 명령 라우터/두뇌로 넘긴다.
     * (기존: "버그" 단어만 있어도 가로채 같은 답변이 반복됐다.)
     */
    static boolean isBugReport(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return false;
        String[] escape = {"왜", "어떻게", "고쳐", "수정", "확인해", "설명", "반복",
                "뭐야", "뭔데", "해줘", "해주세요", "알려", "?", "？",
                "원인", "점검", "진단", "업데이트"};
        for (String w : escape) if (t.contains(w)) return false;
        return t.contains("튕기") || t.contains("튕겨") || t.contains("안 되네")
                || t.contains("안되네") || t.contains("버그") || t.contains("먹통")
                || t.contains("계속 안") || t.contains("또 안");
    }

    static String normalize(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ");
    }

    /** 같은 문장이 짧은 시간 안에 다시 들어오면 중복 전송으로 본다(더블탭·음성+클릭). */
    static boolean isDuplicateSend(String prevText, long prevMs, String text, long nowMs) {
        if (prevText == null || text == null) return false;
        long dt = nowMs - prevMs;
        return dt >= 0 && dt < 1500 && normalize(prevText).equals(normalize(text))
                && !normalize(text).isEmpty();
    }

    /** 같은 버그 보고를 10분 안에 다시 기록·전송하지 않는다. */
    static boolean isSameBugRecently(String prevHash, long prevMs, String hash, long nowMs) {
        if (prevHash == null || hash == null || prevHash.isEmpty()) return false;
        long dt = nowMs - prevMs;
        return dt >= 0 && dt < 600_000L && prevHash.equals(hash);
    }

    static String bugHash(String text) {
        return Integer.toHexString(normalize(text).hashCode());
    }
}
