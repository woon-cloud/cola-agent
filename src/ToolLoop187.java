package kr.personalagent.app;

/**
 * 187: 도구 시도·검증·재시도 판정 구조화. 191 A단계부터 판정 구현은
 * ToolRegistry(선언·위험도)와 Verifier(StepVerdict 발급)로 분리됐고,
 * 이 클래스는 기존 호출·하네스 호환을 위한 위임만 남긴다.
 * 중복 실행 차단과 위험 작업 보호 규칙은 약화되지 않았다.
 */
public final class ToolLoop187 {
    private ToolLoop187() {}

    public enum Risk { READ_ONLY, MUTATING, DANGEROUS }
    public enum Status { VERIFIED, UNVERIFIED, FAILED, BLOCKED }
    public enum Failure { NONE, NOT_FOUND, PERMISSION, TIMEOUT, UNKNOWN_TOOL, NO_EFFECT, APPROVAL, OTHER }

    public static final class Result {
        public final String tool, arg, text, signature;
        public final Risk risk;
        public final Status status;
        public final Failure failure;
        public final boolean retryable;
        Result(String tool,String arg,String text,Risk risk,Status status,Failure failure,boolean retryable){
            this.tool=tool;this.arg=arg;this.text=text;this.risk=risk;this.status=status;
            this.failure=failure;this.retryable=retryable;this.signature=signature(tool,arg);
        }
        public boolean verified(){return status==Status.VERIFIED;}
    }

    public static String signature(String tool,String arg){
        return (tool==null?"":tool.trim())+":"+(arg==null?"":arg.trim());
    }

    public static Risk riskOf(String tool,String arg){
        return ToolRegistry.riskOf(tool, arg);
    }

    /** 같은 시그니처 반복 허용 횟수. 위험 작업은 1회만, 읽기 전용은 재시도 1회 포함 2회. */
    public static int maxAttempts(Risk risk){
        return ToolRegistry.maxAttempts(risk);
    }
    public static boolean shouldBlock(String tool,String arg,int priorSameSignature){
        return priorSameSignature >= maxAttempts(riskOf(tool,arg));
    }

    public static Failure failureOf(String text){
        return Verifier.failureOf(text);
    }

    /**
     * 호환 위임. observed=true는 행동 후 화면 관찰이 있었다는 뜻이며,
     * 실제 관찰 원문을 가진 새 코드는 Verifier.verify를 직접 쓴다.
     */
    public static Result evaluate(String tool,String arg,String text,boolean observed){
        return Verifier.verify(null, tool, arg, text,
                observed ? "[행동 후 화면 관찰 확인]" : "").toResult();
    }

    public static Result blocked(String tool,String arg){
        return Verifier.blocked(null, tool, arg).toResult();
    }
}
