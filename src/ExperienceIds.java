package kr.personalagent.app;

/**
 * 191 A단계: 경험 기록 최소 식별자.
 *
 * <p>A단계에서는 ExperienceStore(C단계) 없이, 식별자만 실행 흐름에 실어
 * WorkCards attempts 기록에 남긴다. Plan 객체(B단계)가 아직 없으므로
 * planId는 작업 카드 기준 임시 식별자이고 planVersion은 1로 고정한다.
 * 없는 정보(모델 버전 등)는 지어내지 않고 빈 값으로 둔다.
 */
public final class ExperienceIds {
    public final long taskId;
    public final String planId;
    public final int planVersion;
    public final String stepId;
    public final int attemptNo;
    public final String toolId;
    public final int toolVersion;
    public final String modelId;
    public final String modelVersion;

    public ExperienceIds(long taskId, String planId, int planVersion, String stepId,
                         int attemptNo, String toolId, int toolVersion,
                         String modelId, String modelVersion) {
        this.taskId = taskId;
        this.planId = planId == null ? "" : planId;
        this.planVersion = planVersion;
        this.stepId = stepId == null ? "" : stepId;
        this.attemptNo = attemptNo;
        this.toolId = toolId == null ? "" : toolId.trim();
        this.toolVersion = toolVersion;
        this.modelId = modelId == null ? "" : modelId.trim();
        this.modelVersion = modelVersion == null ? "" : modelVersion.trim();
    }

    /**
     * 실행 루프 한 단계의 식별자를 만든다.
     *
     * @param workId      작업 카드 ID(taskId). 0 이하면 식별자 없음으로 본다.
     * @param stepIndex   루프 단계(0부터)
     * @param priorSame   같은 도구·인자 시그니처의 이전 시도 횟수
     * @param toolId      도구 이름
     * @param brainLabel  실제 답한 두뇌 라벨(모델 버전은 알 수 없어 비운다)
     */
    public static ExperienceIds forTool(long workId, int stepIndex, int priorSame,
                                        String toolId, String brainLabel) {
        ToolRegistry.ToolSpec spec = ToolRegistry.specOf(toolId);
        return new ExperienceIds(
                workId,
                workId > 0 ? "plan-" + workId + "-v1" : "",
                1,
                "step-" + (stepIndex + 1),
                priorSame + 1,
                toolId,
                spec == null ? 0 : spec.toolVersion,
                brainLabel,
                "");
    }

    /** 중복 실행 방지 키. 같은 작업·단계·도구·시도는 같은 키를 가진다. */
    public String idempotencyKey(String signature) {
        return taskId + ":" + planId + ":" + stepId + ":" + attemptNo + ":"
                + (signature == null ? toolId : signature);
    }
}
