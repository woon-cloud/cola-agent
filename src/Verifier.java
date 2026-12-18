package kr.personalagent.app;

/**
 * 191 A단계: 실행 결과 검증 전담. StepVerdict를 발급한다.
 *
 * <p>원칙: 모델이 생성한 설명은 evidence가 아니다. evidence는 실제
 * 도구 실행 결과 문자열(executeTool 반환값)이나 행동 후 화면 관찰처럼
 * 확인 가능한 실행 결과에서만 만든다. evidence가 비어 있으면
 * VERIFIED를 발급하지 않고 UNVERIFIED로 강등한다.
 *
 * <p>판정 규칙은 기존 ToolLoop187.evaluate와 동일 결과를 유지하되,
 * 다음 두 가지를 강화한다(약화가 아니다).
 * <ul>
 *   <li>미등록 도구는 성공 문구가 있어도 FAILED/UNKNOWN_TOOL이다.</li>
 *   <li>실행 결과가 비어 있으면 근거가 없어 UNVERIFIED다.</li>
 * </ul>
 * 중복 실행 차단·위험 작업 자동 재시도 금지는 ToolLoop187/ToolRegistry
 * 규칙을 그대로 계승한다.
 */
public final class Verifier {
    private Verifier() {}

    public static final class StepVerdict {
        public final ExperienceIds ids;
        public final String tool, arg, text, signature;
        public final ToolLoop187.Risk risk;
        public final ToolLoop187.Status status;
        public final ToolLoop187.Failure failure;
        public final boolean retryable;
        /** 실제 실행 결과에서 만든 검증 근거. 모델 설명이 아니다. */
        public final String evidence;
        public final ToolRegistry.VerifyMethod verifyMethod;
        public final long verifiedAt;
        public final String sideEffects;

        StepVerdict(ExperienceIds ids, String tool, String arg, String text,
                    ToolLoop187.Risk risk, ToolLoop187.Status status,
                    ToolLoop187.Failure failure, boolean retryable,
                    String evidence, ToolRegistry.VerifyMethod verifyMethod,
                    String sideEffects) {
            this.ids = ids;
            this.tool = tool;
            this.arg = arg;
            this.text = text;
            this.signature = ToolLoop187.signature(tool, arg);
            this.risk = risk;
            this.status = status;
            this.failure = failure;
            this.retryable = retryable;
            this.evidence = evidence == null ? "" : evidence;
            this.verifyMethod = verifyMethod == null
                    ? ToolRegistry.VerifyMethod.NONE : verifyMethod;
            this.verifiedAt = System.currentTimeMillis();
            this.sideEffects = sideEffects == null ? "" : sideEffects;
        }

        public boolean verified() {
            return status == ToolLoop187.Status.VERIFIED
                    && !evidence.trim().isEmpty()
                    && verifyMethod != ToolRegistry.VerifyMethod.NONE;
        }

        /** 기존 ToolLoop187.Result 호환 변환. */
        public ToolLoop187.Result toResult() {
            return new ToolLoop187.Result(tool, arg, text, risk, status, failure, retryable);
        }
    }

    /** 실패 문구 판정. 기존 ToolLoop187.failureOf와 동일(189 차단2 수정 포함). */
    public static ToolLoop187.Failure failureOf(String text) {
        String s = text == null ? "" : text;
        // 성공 본문 속 단어 오판을 줄이려고 오류 판정은 앞부분만 본다.
        String head = s.length() > 200 ? s.substring(0, 200) : s;
        if (head.contains("[핸드오프 필요]")) return ToolLoop187.Failure.APPROVAL;
        if (head.contains("모르는 도구")) return ToolLoop187.Failure.UNKNOWN_TOOL;
        if (head.contains("권한") || head.contains("꺼져 있어요") || head.contains("승인"))
            return ToolLoop187.Failure.PERMISSION;
        if (head.contains("시간 초과") || head.contains("타임아웃"))
            return ToolLoop187.Failure.TIMEOUT;
        if (head.contains("못 찾") || head.contains("없어요") && head.contains("찾"))
            return ToolLoop187.Failure.NOT_FOUND;
        if (containsAny(head, "실패", "못 알아들", "잘못됐", "못했", "열 수 없어요",
                "읽은 화면이 없어요", "스크롤할 화면이 없어요"))
            return ToolLoop187.Failure.OTHER;
        return ToolLoop187.Failure.NONE;
    }

    /**
     * 도구 실행 결과를 검증한다.
     *
     * @param resultText   executeTool의 실제 반환값(모델 설명 아님)
     * @param observedText 행동 후 화면 관찰 원문. 없으면 빈 문자열.
     */
    public static StepVerdict verify(ExperienceIds ids, String tool, String arg,
                                     String resultText, String observedText) {
        String t = tool == null ? "" : tool.trim();
        String s = resultText == null ? "" : resultText;
        String observed = observedText == null ? "" : observedText;
        ToolRegistry.ToolSpec spec = ToolRegistry.specOf(t);
        ToolLoop187.Risk risk = ToolRegistry.riskOf(t, arg);
        ToolRegistry.VerifyMethod method = spec == null
                ? ToolRegistry.VerifyMethod.NONE : spec.verifyMethod;
        String sideEffects = spec == null ? "" : spec.sideEffects;

        // 미등록 도구: 어떤 성공 문구가 와도 검증 완료가 될 수 없다.
        if (spec == null) {
            return new StepVerdict(ids, tool, arg, resultText, risk,
                    ToolLoop187.Status.FAILED, ToolLoop187.Failure.UNKNOWN_TOOL, false,
                    evidenceOf("미등록 도구 차단", s), method, sideEffects);
        }
        // 승인·직접 조작이 필요한 작업은 완료가 아니다(기존과 동일).
        if (s.contains("[핸드오프 필요]") || s.contains("승인 요청") || s.contains("승인 없이")
                || s.contains("직접 눌러주세요") || s.contains("직접 입력")
                || s.contains("준비 중이에요")) {
            return new StepVerdict(ids, tool, arg, resultText, risk,
                    ToolLoop187.Status.UNVERIFIED, ToolLoop187.Failure.APPROVAL, false,
                    evidenceOf("도구 실행 결과", s), method, sideEffects);
        }
        ToolLoop187.Failure failure = failureOf(s);
        if (failure != ToolLoop187.Failure.NONE) {
            boolean retryable = risk == ToolLoop187.Risk.READ_ONLY
                    && failure != ToolLoop187.Failure.UNKNOWN_TOOL;
            return new StepVerdict(ids, tool, arg, resultText, risk,
                    ToolLoop187.Status.FAILED, failure, retryable,
                    evidenceOf("도구 실행 결과", s), method, sideEffects);
        }

        boolean verified;
        String evidence;
        if (risk == ToolLoop187.Risk.READ_ONLY) {
            // 읽기 전용은 실제 반환값 자체가 결과다. 비어 있으면 근거가 없다.
            verified = !s.trim().isEmpty();
            evidence = evidenceOf("읽기 결과", s);
        } else if (t.equals("기억") || t.equals("건의") || t.equals("미니앱")) {
            // 저장 성공 문구만으로 검증 완료로 세지 않는다(191 GPT 검토 필수수정 1).
            // 도구가 저장 후 DB/상태를 다시 읽어 확인한 표지가 실제 결과에
            // 있을 때만 VERIFIED다. 표지 없는 성공 문구는 UNVERIFIED다.
            String marker = t.equals("기억") ? "기억 저장 확인"
                    : t.equals("건의") ? "건의 저장 확인" : "미니앱 저장 확인";
            verified = s.contains(marker);
            evidence = verified ? evidenceOf("저장 후 재조회 확인 표지", s) : "";
        } else if (spec.internallyVerified) {
            // 도구 내부에서 DB/파일 상태를 확인하고 낸 실제 결과만 근거가 된다.
            verified = !s.trim().isEmpty();
            evidence = evidenceOf("도구 내부 상태 확인 결과", s);
        } else if (spec.requiresObservation) {
            // UI 조작은 행동 후 화면 관찰 원문이 있을 때만 VERIFIED다.
            verified = !observed.trim().isEmpty();
            evidence = verified ? evidenceOf("행동 후 화면 관찰", observed) : "";
        } else {
            verified = false;
            evidence = "";
        }
        // 근거 없는 VERIFIED 금지: evidence가 비면 강등한다.
        if (verified && evidence.trim().isEmpty()) verified = false;
        return new StepVerdict(ids, tool, arg, resultText, risk,
                verified ? ToolLoop187.Status.VERIFIED : ToolLoop187.Status.UNVERIFIED,
                verified ? ToolLoop187.Failure.NONE : ToolLoop187.Failure.NO_EFFECT,
                false, evidence, method, sideEffects);
    }

    /** 중복 실행 차단 판정. 기존 ToolLoop187.blocked와 동일 문구·상태. */
    public static StepVerdict blocked(ExperienceIds ids, String tool, String arg) {
        String text = "같은 작업을 반복 실행하지 않았어요. 중복 실행 방지 가드가 막았어요.";
        ToolRegistry.ToolSpec spec = ToolRegistry.specOf(tool);
        return new StepVerdict(ids, tool, arg, text, ToolRegistry.riskOf(tool, arg),
                ToolLoop187.Status.BLOCKED, ToolLoop187.Failure.NO_EFFECT, false,
                evidenceOf("중복 실행 차단", text),
                spec == null ? ToolRegistry.VerifyMethod.NONE : spec.verifyMethod,
                spec == null ? "" : spec.sideEffects);
    }

    private static String evidenceOf(String label, String actualResult) {
        String s = actualResult == null ? "" : actualResult.trim();
        if (s.isEmpty()) return "";
        String clip = s.length() > 300 ? s.substring(0, 300) + "…" : s;
        return label + ": " + clip;
    }

    private static boolean containsAny(String s, String... needles) {
        if (s == null) return false;
        for (String n : needles) if (s.contains(n)) return true;
        return false;
    }
}
