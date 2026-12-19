package kr.personalagent.app;

/** 209: 버그 고정 답변 반복 장애 조치. 순수 로직만 둔다(하네스 검증용). */
final class BugReportGate209 {
    private BugReportGate209() {}

    /**
     * 단순 불만 보고만 고정 답변 대상이다.
     * 질문·수정 지시·반복 지적이 섞이면 명령 라우터/두뇌로 넘긴다.
     * (기존: "버그" 단어만 있어도 가로채 같은 답변이 반복됐다.)
     */
    // 210: 문맥 분류. 단일 키워드만으로는 고정 답변을 실행하지 않는다.
    static final int NONE = 0;       // 일반 대화/질문/지시 -> 라우터·두뇌로 전달
    static final int REPORT = 1;     // 증상 서술이 있는 문제 신고 -> 기록 경로
    static final int AMBIGUOUS = 2;  // 키워드만 있음 -> 확인 질문(기록하지 않음)

    private static final String[] KEYWORDS = {"버그", "오류", "렉", "멈춤", "먹통",
            "튕기", "튕겨", "안 되네", "안되네", "계속 안", "또 안"};

    static int classify(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return NONE;
        boolean hasKeyword = false;
        for (String k : KEYWORDS) if (t.contains(k)) { hasKeyword = true; break; }
        if (!hasKeyword) return NONE;
        // 질문·수정 지시·원인/점검/업데이트 문의는 가로채지 않는다.
        String[] escape = {"왜", "어떻게", "고쳐", "수정", "확인해", "설명", "반복",
                "뭐야", "뭔데", "해줘", "해주세요", "알려", "?", "？",
                "원인", "점검", "진단", "업데이트"};
        for (String w : escape) if (t.contains(w)) return NONE;
        // 단어 자체를 화제로 삼는 일반 대화는 전달한다.
        String[] general = {"얘기", "이야기", "단어", "뜻", "의미", "라고", "라는"};
        for (String w : general) if (t.contains(w)) return NONE;
        // 증상 서술(발생·상태 술어)이 있어야 신고로 본다.
        String[] symptom = {"걸렸", "걸려", "났어", "나서", "생겼", "발생", "있어", "있네",
                "멈췄", "멈춰", "안 돼", "안돼", "안 되", "안되", "튕겨", "튕기",
                "먹통이", "먹통 됐", "먹통됐", "심해", "자꾸", "계속"};
        for (String w : symptom) if (t.contains(w)) return REPORT;
        // 키워드만 있거나 맥락이 부족하면 확인 질문으로 되묻는다.
        return AMBIGUOUS;
    }

    static boolean isBugReport(String text) {
        return classify(text) == REPORT;
    }

    static boolean isAmbiguous(String text) {
        return classify(text) == AMBIGUOUS;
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
