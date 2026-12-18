package kr.personalagent.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 192 B단계: 실행 계획 객체.
 *
 * <p>Plan은 불변이다. 단계를 더하거나 실패 후 다시 계획할 때는 기존
 * 계획을 덮어쓰지 않고 planVersion이 오른 새 Plan을 만든다
 * (Planner.withStep / Planner.replan). parentPlanId가 직전 버전을 가리켜
 * 계획-실행 차이와 재계획 이력을 추적할 수 있다.
 *
 * <p>완료조건 없는 단계, 미등록 도구, 위험 작업 자동 재시도는 계획
 * 단계에서 차단한다. 모델 답변 자체는 계획의 성공 근거가 아니며,
 * 성공은 Verifier의 실제 결과 검증으로만 판정한다.
 */
public final class Plan {
    public final String planId;
    public final int version;
    public final String parentPlanId;
    public final long taskId;
    public final long createdAt;
    public final String goal;
    /** 전체 성공 조건. */
    public final String successCondition;
    /** 중단 조건. */
    public final String abortCondition;
    public final List<Step> steps;
    /** 계획 생성 주체(로컬/서버/규칙 등). 알 수 없으면 빈 값. */
    public final String createdBy;
    /** 모델 버전은 알 수 없으면 지어내지 않고 빈 값으로 둔다. */
    public final String modelVersion;
    /** 재계획 사유. 최초 계획과 단계 추가에서는 빈 값. */
    public final String replanReason;

    Plan(long taskId, int version, String parentPlanId, String goal,
         String successCondition, String abortCondition, List<Step> steps,
         String createdBy, String modelVersion, String replanReason) {
        if (version < 1) throw new IllegalArgumentException("planVersion은 1 이상이어야 해요");
        if (version == 1 && parentPlanId != null && !parentPlanId.trim().isEmpty())
            throw new IllegalArgumentException("v1 계획에는 parentPlanId가 없어야 해요");
        if (version > 1 && (parentPlanId == null || parentPlanId.trim().isEmpty()))
            throw new IllegalArgumentException("v2 이상 계획에는 parentPlanId가 필요해요");
        if (goal == null || goal.trim().isEmpty())
            throw new IllegalArgumentException("계획 목표가 비어 있어요");
        if (successCondition == null || successCondition.trim().isEmpty())
            throw new IllegalArgumentException("성공 조건이 비어 있어요");
        if (abortCondition == null || abortCondition.trim().isEmpty())
            throw new IllegalArgumentException("중단 조건이 비어 있어요");
        List<Step> copy = steps == null ? new ArrayList<>() : new ArrayList<>(steps);
        Set<String> seen = new HashSet<>();
        for (Step s : copy) {
            if (s == null) throw new IllegalArgumentException("빈 단계는 계획에 넣을 수 없어요");
            if (!seen.add(s.stepId))
                throw new IllegalArgumentException("중복 stepId: " + s.stepId);
            for (String dep : s.dependsOn) {
                // 의존 단계는 반드시 앞 단계여야 한다(순환·미래 의존 차단).
                if (!seen.contains(dep) || dep.equals(s.stepId))
                    throw new IllegalArgumentException("잘못된 dependsOn: " + dep);
            }
        }
        this.taskId = taskId;
        this.version = version;
        this.parentPlanId = parentPlanId == null ? "" : parentPlanId.trim();
        this.planId = planIdOf(taskId, version);
        this.createdAt = System.currentTimeMillis();
        this.goal = goal.trim();
        this.successCondition = successCondition.trim();
        this.abortCondition = abortCondition.trim();
        this.steps = Collections.unmodifiableList(copy);
        this.createdBy = createdBy == null ? "" : createdBy.trim();
        this.modelVersion = modelVersion == null ? "" : modelVersion.trim();
        this.replanReason = replanReason == null ? "" : replanReason.trim();
    }

    public static String planIdOf(long taskId, int version) {
        return taskId > 0 ? "plan-" + taskId + "-v" + version : "plan-local-v" + version;
    }

    public Step lastStep() {
        return steps.isEmpty() ? null : steps.get(steps.size() - 1);
    }

    /** 작업 카드·프롬프트에 넣을 짧은 계획 요약. 인자 원문은 넣지 않는다. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("계획 v").append(version).append(" · 단계 ").append(steps.size()).append("개");
        if (!replanReason.isEmpty()) sb.append(" · 재계획: ").append(replanReason);
        for (Step s : steps) sb.append(" → ").append(s.toolId);
        return sb.toString();
    }

    /** 단계 재시도 정책. 위험 작업은 자동 재시도를 허용하지 않는다. */
    public static final class RetryPolicy {
        public final int maxAttempts;
        public final boolean autoRetry;
        public final long backoffMs;

        public RetryPolicy(int maxAttempts, boolean autoRetry, long backoffMs) {
            if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts는 1 이상이어야 해요");
            this.maxAttempts = maxAttempts;
            this.autoRetry = autoRetry && maxAttempts > 1;
            this.backoffMs = Math.max(0L, backoffMs);
        }
    }

    public static final class Step {
        public final String stepId;
        public final String toolId;
        public final String args;
        /** 사전 조건. */
        public final String precondition;
        /** 완료 조건. 비어 있으면 계획에 넣을 수 없다. */
        public final String completionCondition;
        public final ToolLoop187.Risk risk;
        public final RetryPolicy retryPolicy;
        public final long timeoutMs;
        /** 중복 실행 방지 키(작업·도구·인자 시그니처 기준). */
        public final String idempotencyKey;
        public final List<String> dependsOn;

        public Step(String stepId, String toolId, String args, String precondition,
                    String completionCondition, ToolLoop187.Risk risk,
                    RetryPolicy retryPolicy, long timeoutMs, String idempotencyKey,
                    List<String> dependsOn) {
            if (stepId == null || stepId.trim().isEmpty())
                throw new IllegalArgumentException("stepId가 비어 있어요");
            if (!ToolRegistry.isKnown(toolId))
                throw new IllegalArgumentException("미등록 도구는 계획에 넣을 수 없어요: " + toolId);
            if (completionCondition == null || completionCondition.trim().isEmpty())
                throw new IllegalArgumentException("완료조건 없는 단계는 계획에 넣을 수 없어요");
            if (risk == null) throw new IllegalArgumentException("위험도가 비어 있어요");
            ToolLoop187.Risk registryRisk = ToolRegistry.riskOf(toolId, args);
            if (risk.ordinal() < registryRisk.ordinal())
                throw new IllegalArgumentException(
                        "Plan.Step 위험도는 ToolRegistry 위험도보다 낮을 수 없어요: "
                                + toolId + " " + risk + " < " + registryRisk);
            if (retryPolicy == null) throw new IllegalArgumentException("재시도 정책이 비어 있어요");
            if (risk == ToolLoop187.Risk.DANGEROUS
                    && (retryPolicy.maxAttempts > 1 || retryPolicy.autoRetry))
                throw new IllegalArgumentException("위험 작업은 자동 재시도를 허용하지 않아요");
            if (timeoutMs <= 0) throw new IllegalArgumentException("timeoutMs는 양수여야 해요");
            if (idempotencyKey == null || idempotencyKey.trim().isEmpty())
                throw new IllegalArgumentException("idempotencyKey가 비어 있어요");
            this.stepId = stepId.trim();
            this.toolId = toolId.trim();
            this.args = args == null ? "" : args;
            this.precondition = precondition == null ? "" : precondition.trim();
            this.completionCondition = completionCondition.trim();
            this.risk = risk;
            this.retryPolicy = retryPolicy;
            this.timeoutMs = timeoutMs;
            this.idempotencyKey = idempotencyKey.trim();
            this.dependsOn = dependsOn == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(dependsOn));
        }
    }
}
