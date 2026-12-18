package kr.personalagent.app;

/** 187: 도구 시도·검증·재시도 판정을 구조화한다. 순수 클래스(하네스 검증용). */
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
        String t=tool==null?"":tool.trim();
        String a=arg==null?"":arg;
        if (t.equals("기억삭제")||t.equals("예약취소")||t.equals("메일")||t.equals("전화"))
            return Risk.DANGEROUS;
        String s=t+" "+a;
        if (containsAny(s,"결제","송금","이체","삭제","지워","전송","보내기","구매","주문","취소해"))
            return Risk.DANGEROUS;
        if (containsAny(t,"화면읽기","계산","웹검색","웹읽기","기억찾기","로그확인","알림읽기",
                "연락처","예약목록","일정조회","파일읽기"))
            return Risk.READ_ONLY;
        return Risk.MUTATING;
    }

    /** 같은 시그니처 반복 허용 횟수. 위험 작업은 1회만, 읽기 전용은 재시도 1회 포함 2회. */
    public static int maxAttempts(Risk risk){
        return risk==Risk.READ_ONLY ? 2 : 1;
    }
    public static boolean shouldBlock(String tool,String arg,int priorSameSignature){
        return priorSameSignature >= maxAttempts(riskOf(tool,arg));
    }

    public static Failure failureOf(String text){
        String s=text==null?"":text;
        // 189 피클 차단2: 실제 실패 문구를 놓쳐 VERIFIED가 되지 않게 한다.
        // 성공 본문 속 단어 오판을 줄이려고 오류 판정은 앞부분만 본다.
        String head=s.length()>200?s.substring(0,200):s;
        if (head.contains("[핸드오프 필요]")) return Failure.APPROVAL;
        if (head.contains("모르는 도구")) return Failure.UNKNOWN_TOOL;
        if (head.contains("권한")||head.contains("꺼져 있어요")||head.contains("승인")) return Failure.PERMISSION;
        if (head.contains("시간 초과")||head.contains("타임아웃")) return Failure.TIMEOUT;
        if (head.contains("못 찾")||head.contains("없어요")&&head.contains("찾")) return Failure.NOT_FOUND;
        if (containsAny(head,"실패","못 알아들","잘못됐","못했","열 수 없어요",
                "읽은 화면이 없어요","스크롤할 화면이 없어요"))
            return Failure.OTHER;
        return Failure.NONE;
    }

    /**
     * 검증 레지스트리: 실제 상태 재읽기가 도구 내부에서 끝난 도구와 읽기 전용 결과만 VERIFIED.
     * UI 조작은 행동 후 화면 관찰(observed)이 있을 때만 VERIFIED, 없으면 UNVERIFIED.
     */
    public static Result evaluate(String tool,String arg,String text,boolean observed){
        Risk risk=riskOf(tool,arg);
        Failure failure=failureOf(text);
        String s=text==null?"":text;
        if (s.contains("[핸드오프 필요]")||s.contains("승인 요청")||s.contains("승인 없이")||s.contains("직접 눌러주세요")
                ||s.contains("직접 입력")||s.contains("준비 중이에요")){
            return new Result(tool,arg,text,risk,Status.UNVERIFIED,Failure.APPROVAL,false);
        }
        if (failure!=Failure.NONE){
            boolean retryable = risk==Risk.READ_ONLY && failure!=Failure.UNKNOWN_TOOL;
            return new Result(tool,arg,text,risk,Status.FAILED,failure,retryable);
        }
        boolean verified;
        String t=tool==null?"":tool.trim();
        if (risk==Risk.READ_ONLY) verified=true;
        else if (t.equals("기억"))
            // 187 실기기 사례: 저장 성공 문구만으로 검증 완료로 세지 않는다.
            // DB 재읽기 확인 표지가 있을 때만 VERIFIED다.
            verified=s.contains("기억 저장 확인");
        else if (containsAny(t,"예약","기억수정","기억삭제","건의","미니앱","파일","파일만들기","다운로드","예약취소"))
            verified=true; // 도구 내부에서 DB/파일 상태를 확인하고 성공 문구를 낸다
        else if (containsAny(t,"열기","클릭","스크롤","뒤로","홈","입력","아이디클릭","좌표클릭","롱프레스","스와이프","입력칸채우기","웹열기","전화","일정"))
            verified=observed;
        else verified=false;
        return new Result(tool,arg,text,risk,
                verified?Status.VERIFIED:Status.UNVERIFIED,
                verified?Failure.NONE:Failure.NO_EFFECT,false);
    }

    public static Result blocked(String tool,String arg){
        return new Result(tool,arg,"같은 작업을 반복 실행하지 않았어요. 중복 실행 방지 가드가 막았어요.",
                riskOf(tool,arg),Status.BLOCKED,Failure.NO_EFFECT,false);
    }

    private static boolean containsAny(String s,String... needles){
        if(s==null) return false;
        for(String n:needles) if(s.contains(n)) return true;
        return false;
    }
}
