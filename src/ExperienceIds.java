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
    /** Plan.Step.idempotencyKey와 같은 중복 방지 키. 시도마다 바뀌지 않는다. */
    public final String idempotencyKey;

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
        this.idempotencyKey = "";
    }

    public ExperienceIds(long taskId, String planId, int planVersion, String stepId,
                         int attemptNo, String toolId, int toolVersion,
                         String modelId, String modelVersion, String idempotencyKey) {
        this.taskId = taskId;
        this.planId = planId == null ? "" : planId;
        this.planVersion = planVersion;
        this.stepId = stepId == null ? "" : stepId;
        this.attemptNo = attemptNo;
        this.toolId = toolId == null ? "" : toolId.trim();
        this.toolVersion = toolVersion;
        this.modelId = modelId == null ? "" : modelId.trim();
        this.modelVersion = modelVersion == null ? "" : modelVersion.trim();
        this.idempotencyKey = idempotencyKey == null ? "" : idempotencyKey.trim();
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

    /**
     * 192 B단계: 실제 Plan/Step 기준 식별자. 임시 planId가 아니라
     * 실행 중인 계획 버전과 단계 ID를 그대로 싣는다.
     */
    public static ExperienceIds forStep(Plan plan, Plan.Step step, int priorSame,
                                        String brainLabel) {
        ToolRegistry.ToolSpec spec = ToolRegistry.specOf(step.toolId);
        return new ExperienceIds(
                plan.taskId, plan.planId, plan.version, step.stepId,
                priorSame + 1, step.toolId,
                spec == null ? 0 : spec.toolVersion, brainLabel, "",
                step.idempotencyKey);
    }

    /**
     * 중복 실행 방지 키. Plan.Step.idempotencyKey와 같은 체계(taskId:시그니처)이며
     * 계획 버전·단계·시도 번호가 바뀌어도 같은 작업이면 같은 키다.
     */
    public String idempotencyKey(String signature) {
        if (!idempotencyKey.isEmpty()) return idempotencyKey;
        return taskId + ":" + (signature == null ? toolId : signature);
    }
}
