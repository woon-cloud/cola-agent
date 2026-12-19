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

    /**
     * 211: 버그에 대한 질문("왜 반복돼?", "이거 버그야?")은 두뇌로 넘기지 않는다.
     * 실기기 210에서 두뇌가 무관한 기억과 거짓 수정완료를 섞어 답했다.
     * 수정 지시·업데이트 문의는 여기서 가로채지 않는다.
     */
    static boolean isBugQuestion(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.contains("업데이트")) return false;
        boolean hasKeyword = false;
        for (String k : KEYWORDS) if (t.contains(k)) { hasKeyword = true; break; }
        if (!hasKeyword) return false;
        if (t.contains("고쳐") || t.contains("수정해") || t.contains("확인해줘")) return false;
        String[] q = {"왜", "반복", "이거", "뭐야", "뭔데", "원인", "점검", "진단", "?", "？"};
        for (String w : q) if (t.contains(w)) return true;
        return false;
    }

    /** 질문 응답: 원인 단정·수정 완료 주장 없이 증상·화면·재현을 확인한다. */
    static String bugQuestionReply() {
        return bugQuestionReply("");
    }

    /** 212: 질문 유형별로 문구를 나눠 같은 답변이 반복되지 않게 한다. */
    static String bugQuestionReply(String text) {
        String t = text == null ? "" : text.trim();
        if (t.contains("왜") || t.contains("반복")) {
            return "승운님, 아직 원인을 확정하지 못했어요. 고쳤다고 말할 단계도 아니에요. "
                    + "어떤 화면에서, 어떤 증상이, 언제부터 반복되는지 알려주시면 "
                    + "그 순서대로 원인을 좁혀볼게요.";
        }
        if (t.contains("이거") || t.contains("뭐야") || t.contains("뭔데")) {
            return "승운님, 버그인지부터 같이 확인할게요. 어느 화면에서 무엇을 눌렀을 때 "
                    + "어떻게 됐는지 알려주시면, 정상 동작인지 문제인지 나눠서 볼게요. "
                    + "확인 전에는 버그라고 단정하지 않을게요.";
        }
        return "승운님, 원인은 아직 확인 중이에요. 증상이 생긴 화면과 재현 순서를 "
                + "알려주시면 점검 범위를 좁혀볼게요.";
    }

    /** 212: 중복 신고라도 안내만 하지 않고 진단 질문을 함께 묻는다. */
    static String duplicateReportReply() {
        return "승운님, 같은 신고는 이미 기록해뒀어요. 중복으로 또 남기지는 않을게요. "
                + "대신 원인을 좁히게 세 가지만 알려주세요. 어느 화면에서 생겼는지, "
                + "증상이 정확히 어떤지, 다시 하면 또 생기는지요.";
    }

    /** 211: 신고 응답은 옛 고정 문구 대신 원인 분석 방향으로 답한다. */
    static String reportReply() {
        return "승운님, 문제 신고로 기록했어요. 원인을 좁히려면 세 가지만 알려주세요. "
                + "어느 화면에서 생겼는지, 증상이 정확히 어떤지, 다시 하면 또 생기는지요. "
                + "확인 전에는 고쳤다고 하지 않을게요.";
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
