package kr.personalagent.app;

/**
 * 178: "참고 옷처럼 입기" 버튼의 순수 판정 로직.
 * 버튼은 장식이 아니라 참고옷 모드를 결정적으로 켜는 실행 경로다.
 * 텍스트 분류에 기대지 않고, 누락 안내·지시 병합·진단 표기를 여기서 고정한다.
 */
public final class RefWear {
    public static final String BUTTON_LABEL = "참고 옷처럼 입기";
    public static final String BASE_INSTRUCTION =
            "참고 옷 사진에 나온 옷처럼 입혀줘. 얼굴·머리카락·배경·소품은 그대로 두고 "
                    + "옷만 참고옷처럼 바꿔줘.";

    public static final int START = 0;
    public static final int NEED_SOURCE = 1;
    public static final int NEED_EXAMPLE = 2;
    public static final int ALREADY_RUNNING = 3;

    private RefWear() {}

    /** 실행 가능 여부. 이미 도는 작업이 있으면 중복 시작을 막는 것이 먼저다. */
    public static int decide(boolean hasSource, boolean hasExample, boolean running) {
        if (running) return ALREADY_RUNNING;
        if (!hasSource) return NEED_SOURCE;
        if (!hasExample) return NEED_EXAMPLE;
        return START;
    }

    public static String messageFor(int decision) {
        switch (decision) {
            case NEED_SOURCE:
                return "먼저 바꿀 사진을 넣어주세요.";
            case NEED_EXAMPLE:
                return "참고 옷 사진을 넣어주세요.";
            case ALREADY_RUNNING:
                return "이미 다른 이미지 작업이 돌고 있어요. 그 작업이 끝난 뒤에 다시 눌러주세요.";
            default:
                return "";
        }
    }

    /**
     * 버튼 기본 지시에 사용자가 이미 쓴 내용을 덧붙인다.
     * 쓴 내용이 없으면 기본 지시만으로 시작하고, 이미 같은 지시면 중복하지 않는다.
     */
    public static String mergeInstruction(String userText) {
        String user = userText == null ? "" : userText.trim();
        if (user.isEmpty()) return BASE_INSTRUCTION;
        if (user.equals(BASE_INSTRUCTION)) return BASE_INSTRUCTION;
        if (user.contains("참고 옷") && user.contains("입혀")) return user;
        return BASE_INSTRUCTION + " " + user;
    }

    /** 진단 기록 한 줄. 참고 속성은 분석 설명 원문을 그대로 남긴다. */
    public static String diagnostic(boolean refButton, boolean refMode, String exampleDesc) {
        String attrs = exampleDesc == null ? "" : exampleDesc.trim()
                .replace('\n', ' ').replace(' ', '_');
        if (attrs.isEmpty()) attrs = "없음";
        return "refButton178=" + (refButton ? "on" : "off")
                + " · refMode=" + (refMode ? "on" : "off")
                + " · refAttrs=" + attrs;
    }
}
