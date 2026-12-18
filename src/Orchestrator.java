package kr.personalagent.app;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 192 B단계: 실행 순서·상태·중단·재개 전담.
 *
 * <p>Orchestrator는 계획 내용을 결정하지 않는다(Planner 몫). 어떤 Plan
 * 버전을 실행 중인지와 단계별 판정 상태를 소유하고, 이미 검증된 단계의
 * 불필요한 재실행과 같은 작업 반복을 막으며, 실패 시 재계획이 필요한지
 * 중단해야 하는지를 판정한다. 최종 완료 보고는 VERIFIED 근거가 있는
 * 단계만 완료로 센다.
 *
 * <p>기존 실행 루프의 중복 차단(ToolLoop187.shouldBlock)과 위험 작업
 * 보호는 그대로 유지되며, 이 클래스는 그 위에 상태 판정을 얹는다.
 */
public final class Orchestrator {
    public enum Decision {
        EXECUTE, SKIP_ALREADY_VERIFIED, BLOCKED_DUPLICATE,
        CONTINUE, REPLAN, NEEDS_USER, ABORT, DONE
    }

    /** 재계획 허용 횟수. 넘으면 중단하고 원인을 보고한다. */
    public static final int MAX_REPLANS = 3;
    /** 기존 실행 루프 상한과 동일. */
    public static final int MAX_STEPS = 16;

    private Plan current;
    private final Map<String, ToolLoop187.Status> stepStatus = new HashMap<>();
    private final Set<String> verifiedKeys = new HashSet<>();
    private int replans = 0;
    private int executedSteps = 0;
    /** 작업 전체 도구 이력: idempotencyKey별 실제 시도 횟수(A-B-A 반복도 잡는다). */
    private final Map<String, Integer> attemptsByKey = new HashMap<>();
    /** ABORT/NEEDS_USER는 종료 상태다. 이후 어떤 단계도 실행하지 않는다. */
    private Decision terminal = null;
    /** 최대 단계 도달 등으로 사용자 목표 달성을 확인하지 못한 상태. */
    private boolean goalUnconfirmed = false;

    public Orchestrator(Plan initial) {
        this.current = initial;
    }

    public Plan currentPlan() { return current; }
    public int replans() { return replans; }
    public int executedSteps() { return executedSteps; }
    public ToolLoop187.Status statusOf(String stepId) { return stepStatus.get(stepId); }

    /** 새 계획 버전을 실행 대상으로 채택한다. 이전 단계 상태는 유지한다. */
    public void adopt(Plan plan) {
        if (plan != null) current = plan;
    }

    /**
     * 단계 실행 전 판정.
     *
     * @param priorSame 같은 도구·인자 시그니처의 이전 시도 횟수(기존 루프 값)
     */
    public Decision begin(Plan.Step step, int priorSame) {
        if (terminal != null) return terminal;
        if (step == null) { terminal = Decision.ABORT; return terminal; }
        if (executedSteps >= MAX_STEPS) { terminal = Decision.ABORT; return terminal; }
        for (String dep : step.dependsOn) {
            if (stepStatus.get(dep) != ToolLoop187.Status.VERIFIED) return noteReplan();
        }
        // 이미 검증된 변경·위험 작업은 다시 실행하지 않는다.
        // 읽기 전용은 최신 결과 확인을 위해 기존 허용 횟수 안에서 다시 볼 수 있다.
        if (step.risk != ToolLoop187.Risk.READ_ONLY
                && verifiedKeys.contains(step.idempotencyKey)) {
            return Decision.SKIP_ALREADY_VERIFIED;
        }
        int prior = Math.max(priorSame,
                attemptsByKey.getOrDefault(step.idempotencyKey, 0));
        if (prior >= step.retryPolicy.maxAttempts) return Decision.BLOCKED_DUPLICATE;
        return Decision.EXECUTE;
    }

    /** 단계 판정을 기록하고 다음 행동을 정한다. */
    public Decision complete(Plan.Step step, Verifier.StepVerdict verdict) {
        if (terminal != null) return terminal;
        if (step == null || verdict == null) { terminal = Decision.ABORT; return terminal; }
        executedSteps++;
        attemptsByKey.merge(step.idempotencyKey, 1, Integer::sum);
        stepStatus.put(step.stepId, verdict.status);
        if (verdict.verified()) {
            verifiedKeys.add(step.idempotencyKey);
            return Decision.CONTINUE;
        }
        switch (verdict.status) {
            case UNVERIFIED:
                // 승인·직접 조작이 필요하면 사용자 몫이다. 그 밖의 미검증은
                // 완료로 말하지 않고 확인 필요 상태로 다음 판단을 받는다.
                if (verdict.failure == ToolLoop187.Failure.APPROVAL) {
                    terminal = Decision.NEEDS_USER;
                    return terminal;
                }
                return Decision.CONTINUE;
            case FAILED:
                // 읽기 전용 재시도 가능 실패만 같은 단계 재시도를 허용한다.
                // 위험·변경 작업 실패는 자동 재시도 없이 재계획으로 간다.
                if (verdict.retryable && step.risk == ToolLoop187.Risk.READ_ONLY) {
                    return Decision.CONTINUE;
                }
                return noteReplan();
            case BLOCKED:
            default:
                return noteReplan();
        }
    }

    private Decision noteReplan() {
        replans++;
        if (replans > MAX_REPLANS) { terminal = Decision.ABORT; return terminal; }
        return Decision.REPLAN;
    }

    /** 이미 검증된 같은 작업의 재제안: 실행하지 않고 검증 완료로만 표시한다. */
    public void markSkippedVerified(Plan.Step step) {
        if (step != null && verifiedKeys.contains(step.idempotencyKey)) {
            stepStatus.put(step.stepId, ToolLoop187.Status.VERIFIED);
        }
    }

    public int attemptsOf(String idempotencyKey) {
        return attemptsByKey.getOrDefault(idempotencyKey, 0);
    }

    public Decision terminalDecision() { return terminal; }
    public boolean isGoalUnconfirmed() { return goalUnconfirmed; }

    /**
     * 최대 실행 단계에 도달했거나 최종 확인 답변 없이 루프가 끝난 경우.
     * 단계가 모두 검증됐더라도 목표 달성 확인이 없으면 DONE이 아니다.
     */
    public Decision markGoalUnconfirmed() {
        goalUnconfirmed = true;
        if (terminal == null) terminal = Decision.NEEDS_USER;
        return terminal;
    }

    /**
     * 최종 보고 판정. 도구를 쓰지 않은 답변이거나 모든 단계가 VERIFIED면
     * DONE, 미검증·실패 단계가 남아 있으면 완료로 세지 않는다.
     */
    public Decision finish() {
        if (terminal != null) return terminal;
        if (goalUnconfirmed) return Decision.NEEDS_USER;
        if (current == null || current.steps.isEmpty()) return Decision.DONE;
        // 같은 키의 해소는 시간 순서로만 인정한다. 실패·미검증 뒤의
        // VERIFIED만 이전 상태를 해소하고, 과거 VERIFIED 뒤에 생긴
        // 실패·미실행·미검증은 그대로 미완료로 남는다.
        Map<String, ToolLoop187.Status> unresolvedByKey = new HashMap<>();
        for (Plan.Step s : current.steps) {
            ToolLoop187.Status st = stepStatus.get(s.stepId);
            if (st == ToolLoop187.Status.VERIFIED) {
                unresolvedByKey.remove(s.idempotencyKey);
            } else {
                unresolvedByKey.put(s.idempotencyKey, st);
            }
        }
        boolean needsUser = false;
        for (ToolLoop187.Status st : unresolvedByKey.values()) {
            if (st == ToolLoop187.Status.FAILED || st == ToolLoop187.Status.BLOCKED) {
                return Decision.REPLAN;
            }
            needsUser = true; // 미실행(null)·미검증
        }
        return needsUser ? Decision.NEEDS_USER : Decision.DONE;
    }

    /** 검증 완료 단계 수. 근거 있는 VERIFIED만 센다. */
    public int verifiedStepCount() {
        int n = 0;
        for (ToolLoop187.Status st : stepStatus.values()) {
            if (st == ToolLoop187.Status.VERIFIED) n++;
        }
        return n;
    }
}
