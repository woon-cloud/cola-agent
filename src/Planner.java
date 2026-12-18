package kr.personalagent.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 192 B단계: 계획 수립·재계획 전담.
 *
 * <p>Planner는 계획 내용만 결정하고 실행 순서·상태·중단·재개는
 * Orchestrator가 소유한다. 기존 계획을 덮어쓰지 않는다: 단계 추가와
 * 재계획은 planVersion+1, parentPlanId를 가진 새 Plan을 반환한다.
 *
 * <p>현재 실행 루프는 모델이 한 번에 도구 하나를 제안하는 동적 구조라,
 * 최초 계획은 목표·성공조건·중단조건을 가진 골격으로 시작하고 제안된
 * 도구가 단계로 편입될 때마다 새 버전이 된다. 단계의 완료조건은
 * ToolRegistry의 검증법에서 도출한다(모델 설명이 완료 근거가 아니다).
 */
public final class Planner {
    private Planner() {}

    public static final String DEFAULT_SUCCESS =
            "사용자 목표 달성. 도구를 쓴 단계는 Verifier VERIFIED(실제 결과 근거)일 때만 완료로 센다";
    public static final String DEFAULT_ABORT =
            "16단계 초과, 승인·직접 조작 필요, 같은 작업 반복 차단, 위험 작업 자동 재시도 금지, 사용자 중단";

    /** 최초 계획(v1, 단계 없음). */
    public static Plan initial(long taskId, String goal, String createdBy) {
        String g = goal == null || goal.trim().isEmpty() ? "사용자 요청 처리" : goal;
        return new Plan(taskId, 1, "", g, DEFAULT_SUCCESS, DEFAULT_ABORT,
                Collections.emptyList(), createdBy, "", "");
    }

    /**
     * 모델이 제안한 도구를 단계로 만들어 새 계획 버전에 편입한다.
     * 미등록 도구·완료조건 누락은 Plan.Step 검증에서 차단된다.
     */
    public static Plan withStep(Plan plan, String toolId, String args) {
        Plan.Step step = stepFor(plan, toolId, args);
        List<Plan.Step> steps = new ArrayList<>(plan.steps);
        steps.add(step);
        return new Plan(plan.taskId, plan.version + 1, plan.planId, plan.goal,
                plan.successCondition, plan.abortCondition, steps,
                plan.createdBy, plan.modelVersion, "");
    }

    /** 제안 도구 하나의 단계 정의. 완료조건은 검증법에서 도출한다. */
    public static Plan.Step stepFor(Plan plan, String toolId, String args) {
        ToolRegistry.ToolSpec spec = ToolRegistry.specOf(toolId);
        ToolLoop187.Risk risk = ToolRegistry.riskOf(toolId, args);
        String completion;
        if (spec == null) {
            completion = "미등록 도구는 실행하지 않고 차단한다";
        } else {
            switch (spec.verifyMethod) {
                case READ_RESULT:
                    completion = "도구의 실제 반환값이 비어 있지 않다";
                    break;
                case DB_REREAD:
                    completion = "저장 후 DB/상태 재조회 확인 표지가 실제 결과에 있다";
                    break;
                case INTERNAL_STATE:
                    completion = "도구 내부 상태 확인 결과가 실제 반환값에 있다";
                    break;
                case SCREEN_OBSERVE:
                    completion = "행동 후 화면이 실제로 달라진 관찰 원문이 있다";
                    break;
                default:
                    completion = "검증 방법이 없어 VERIFIED로 세지 않고 확인 필요로 보고한다";
                    break;
            }
        }
        int maxAttempts = ToolRegistry.maxAttempts(risk);
        return new Plan.Step(
                "step-" + (plan.steps.size() + 1),
                toolId, args,
                "도구 등록 확인, 이전 단계 판정 확인, 중복 실행 가드 통과"
                        + (risk == ToolLoop187.Risk.DANGEROUS ? ", 위험 작업이라 자동 재시도 금지" : ""),
                completion, risk,
                new Plan.RetryPolicy(maxAttempts, risk == ToolLoop187.Risk.READ_ONLY, 0L),
                spec == null ? 10_000L : spec.timeoutMs,
                plan.taskId + ":" + ToolLoop187.signature(toolId, args),
                Collections.emptyList());
    }

    /**
     * 실패·중단 후 재계획. 단계 이력은 보존하고 사유만 새 버전에 남긴다.
     * 다음 도구 제안은 이 계획 위에 withStep으로 편입된다.
     */
    public static Plan replan(Plan plan, String reason) {
        String r = reason == null || reason.trim().isEmpty() ? "실패 후 대안 계획" : reason.trim();
        return new Plan(plan.taskId, plan.version + 1, plan.planId, plan.goal,
                plan.successCondition, plan.abortCondition, plan.steps,
                plan.createdBy, plan.modelVersion, r);
    }
}
