package kr.personalagent.app;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 폰 두뇌·이미지 엔진처럼 메모리를 많이 쓰는 작업의 동시 실행 제한.
 * 전체 무거운 작업은 최대 2개, 이미지 엔진은 그중 1개만 허용해 OOM을 막는다.
 */
public final class HeavyWorkGate {
    private static final Semaphore GATE = new Semaphore(2, true);

    private HeavyWorkGate() {}

    public static boolean tryAcquire(long timeoutSeconds) throws InterruptedException {
        return GATE.tryAcquire(Math.max(0L, timeoutSeconds), TimeUnit.SECONDS);
    }

    public static void release() {
        // 과다 해제로 permit이 늘어나는 것을 막는다.
        if (GATE.availablePermits() < 2) GATE.release();
    }

    public static int available() {
        return GATE.availablePermits();
    }
}
