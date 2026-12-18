package kr.personalagent.app;

/**
 * 194: GitHub PR/이슈 상태 판정. Android·JSON에 의존하지 않는 순수 로직이라
 * Gate 하네스에서 그대로 실행해 검증한다.
 *
 * 결함 배경: merged_at이 JSON null이면 org.json optString이 문자열 "null"을
 * 돌려줘, 비어 있지 않다는 이유로 열린 PR까지 병합 완료로 표시됐다.
 */
public final class PrState {
    private PrState() {}

    /** merged 플래그 또는 실제 merged_at 시각이 있을 때만 병합으로 본다. */
    public static boolean isMerged(boolean mergedFlag, String mergedAt) {
        if (mergedFlag) return true;
        if (mergedAt == null) return false;
        String value = mergedAt.trim();
        return !value.isEmpty() && !"null".equalsIgnoreCase(value);
    }

    /**
     * 화면 표시 문구. 열린 PR은 어떤 경우에도 병합 완료로 표시하지 않고,
     * state를 알 수 없으면 추측하지 않고 미확인으로 표시한다.
     */
    public static String label(boolean pullRequest, String state, boolean merged, boolean draft) {
        String value = state == null ? "" : state.trim();
        if ("open".equals(value)) {
            if (draft) return "초안 · 검토 전";
            return pullRequest ? "열림 · 검토 중" : "진행 중";
        }
        if ("closed".equals(value)) {
            if (pullRequest && merged) return "병합 완료";
            return pullRequest ? "닫힘(미병합)" : "닫힘";
        }
        return "상태 미확인";
    }
}
