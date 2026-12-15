package kr.personalagent.app;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 폰 두뇌·이미지 엔진처럼 메모리를 많이 쓰는 작업의 동시 실행 제한.
 * 전체 무거운 작업은 최대 2개, 이미지 엔진은 그중 1개만 허용해 OOM을 막는다.
 *
 * v0.10.28(103): 이미지 엔진이 모델을 들고 있는 동안(acquireEngine~releaseEngine)은
 * 폰 두뇌가 남은 1칸을 그대로 잡지 못하게 막는다. 예전에는 이미지가 1칸을 잡아도
 * 두뇌가 나머지 1칸을 잡아 두 모델이 같이 떠서 둘 다 느려지고 엔진이 죽었다.
 */
public final class HeavyWorkGate {
    private static final Semaphore GATE = new Semaphore(2, true);
    /** 지금 이미지 엔진이 모델을 들고 있는 작업 수(보통 0 또는 1). */
    private static final AtomicInteger IMAGE_WORK = new AtomicInteger(0);

    private HeavyWorkGate() {}

    public static boolean tryAcquire(long timeoutSeconds) throws InterruptedException {
        return GATE.tryAcquire(Math.max(0L, timeoutSeconds), TimeUnit.SECONDS);
    }

    /** 148 피클: 폰 두뇌 대기는 초 단위가 아니라 ms 단위로 끊는다. */
    public static boolean tryAcquireMs(long timeoutMs) throws InterruptedException {
        return GATE.tryAcquire(Math.max(0L, timeoutMs), TimeUnit.MILLISECONDS);
    }

    public static void release() {
        // 과다 해제로 permit이 늘어나는 것을 막는다.
        if (GATE.availablePermits() < 2) GATE.release();
    }

    public static int available() {
        return GATE.availablePermits();
    }

    /** 이미지 엔진이 모델을 들고 있는 동안 폰 두뇌는 올리지 않는다. */
    public static boolean imageWorkActive() {
        return IMAGE_WORK.get() > 0;
    }

    public static void beginImageWork() {
        IMAGE_WORK.incrementAndGet();
    }

    public static void endImageWork() {
        IMAGE_WORK.updateAndGet(v -> Math.max(0, v - 1));
    }

    /**
     * 이미지 작업 중이라 두뇌를 올리지 않았을 때. 화면은 이 예외를 잡아
     * 지어낸 답 대신 실제 작업 상태 문자열로 답한다.
     */
    public static final class ImageBusyException extends IllegalStateException {
        public ImageBusyException() {
            super("이미지 작업이 도는 동안에는 폰 두뇌를 올리지 않아요.");
        }
    }
}
