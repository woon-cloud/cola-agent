package kr.personalagent.app;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 191 A단계: 도구 선언 표(단일 기준).
 *
 * <p>MainActivity.executeTool switch의 각 case와 1:1로 선언한다.
 * Gate191Harness가 소스의 switch case 집합과 이 표의 집합이 정확히
 * 일치하는지 검증한다. 도구 구현은 여기 두지 않는다.
 *
 * <p>위험도 판정은 기존 ToolLoop187.riskOf와 동일 결과를 유지한다.
 * 기본 위험도는 표에 두고, 인자에 결제·삭제·전송 같은 위험 단어가
 * 있으면 DANGEROUS로 올리는 규칙은 그대로 계승한다(약화 금지).
 */
public final class ToolRegistry {
    private ToolRegistry() {}

    /** 실제 결과를 확인하는 방법. 모델 설명은 검증 방법이 아니다. */
    public enum VerifyMethod {
        /** 읽기 전용 도구의 실제 반환값 자체가 결과다. */
        READ_RESULT,
        /** 도구 내부에서 DB를 다시 읽어 확인한 표지/결과. */
        DB_REREAD,
        /** 파일 생성·다운로드 등 도구 내부 상태 확인 결과. */
        INTERNAL_STATE,
        /** 행동 후 화면 관찰이 있어야 검증된다. */
        SCREEN_OBSERVE,
        /** 검증할 방법이 없다. VERIFIED 금지. */
        NONE
    }

    public static final class ToolSpec {
        public final String toolId;
        public final int toolVersion;
        public final ToolLoop187.Risk baseRisk;
        public final VerifyMethod verifyMethod;
        /** 같은 도구·인자 반복 허용 횟수(최초 실행 포함). */
        public final int maxAttempts;
        public final long timeoutMs;
        public final String sideEffects;
        /** 도구 내부에서 실제 상태를 확인하고 성공을 반환하는 도구. */
        public final boolean internallyVerified;
        /** 행동 후 화면 관찰이 있어야 VERIFIED가 되는 도구. */
        public final boolean requiresObservation;

        ToolSpec(String toolId, ToolLoop187.Risk baseRisk, VerifyMethod verifyMethod,
                 long timeoutMs, String sideEffects,
                 boolean internallyVerified, boolean requiresObservation) {
            this.toolId = toolId;
            this.toolVersion = 1;
            this.baseRisk = baseRisk;
            this.verifyMethod = verifyMethod;
            // 기존 ToolLoop187.maxAttempts와 동일: 읽기 전용만 재시도 1회 포함 2회.
            this.maxAttempts = baseRisk == ToolLoop187.Risk.READ_ONLY ? 2 : 1;
            this.timeoutMs = timeoutMs;
            this.sideEffects = sideEffects;
            this.internallyVerified = internallyVerified;
            this.requiresObservation = requiresObservation;
        }
    }

    private static final Map<String, ToolSpec> SPECS = new LinkedHashMap<>();

    private static void add(String id, ToolLoop187.Risk risk, VerifyMethod method,
                            long timeoutMs, String sideEffects,
                            boolean internallyVerified, boolean requiresObservation) {
        SPECS.put(id, new ToolSpec(id, risk, method, timeoutMs, sideEffects,
                internallyVerified, requiresObservation));
    }

    static {
        // executeTool switch case 순서와 동일하게 선언한다(36개).
        add("열기", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "앱 실행", false, true);
        add("화면읽기", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "없음", false, false);
        add("클릭", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "화면 버튼 실행(민감 버튼은 승인)", false, true);
        add("스크롤", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 10_000, "화면 스크롤", false, true);
        add("뒤로", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 10_000, "화면 이동", false, true);
        add("홈", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 10_000, "화면 이동", false, true);
        add("입력", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "입력칸 텍스트 변경", false, true);
        add("계산", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 5_000, "없음", false, false);
        add("웹검색", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 30_000, "네트워크 조회", false, false);
        add("웹읽기", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 30_000, "네트워크 조회", false, false);
        // 기억: DB 재읽기 확인 표지("기억 저장 확인")가 있을 때만 VERIFIED(Verifier에서 강제).
        add("기억", ToolLoop187.Risk.MUTATING, VerifyMethod.DB_REREAD, 10_000, "기억 DB 저장", false, false);
        add("기억찾기", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "없음", false, false);
        add("기억수정", ToolLoop187.Risk.MUTATING, VerifyMethod.DB_REREAD, 10_000, "기억 DB 수정", true, false);
        add("기억삭제", ToolLoop187.Risk.DANGEROUS, VerifyMethod.DB_REREAD, 10_000, "기억 DB 삭제", true, false);
        // 건의·미니앱: 저장 후 재조회 확인 표지가 있을 때만 VERIFIED(Verifier에서 강제).
        add("건의", ToolLoop187.Risk.MUTATING, VerifyMethod.DB_REREAD, 15_000, "건의 기록·전달 시도", true, false);
        add("로그확인", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "없음", false, false);
        add("알림읽기", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "없음", false, false);
        add("미니앱", ToolLoop187.Risk.MUTATING, VerifyMethod.DB_REREAD, 15_000, "미니앱 DB 저장", true, false);
        add("예약", ToolLoop187.Risk.MUTATING, VerifyMethod.DB_REREAD, 20_000, "예약 DB·알람 등록, 기상 시 삼성 시계 요청", true, false);
        add("전화", ToolLoop187.Risk.DANGEROUS, VerifyMethod.SCREEN_OBSERVE, 15_000, "전화 앱 열기(통화는 직접)", false, true);
        add("일정", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "일정 추가 화면 열기(저장은 직접)", false, true);
        add("연락처", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "연락처 조회", false, false);
        add("파일", ToolLoop187.Risk.MUTATING, VerifyMethod.INTERNAL_STATE, 15_000, "파일 생성", true, false);
        add("아이디클릭", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "화면 버튼 실행", false, true);
        add("좌표클릭", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "화면 좌표 실행", false, true);
        add("롱프레스", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 15_000, "화면 길게 누르기", false, true);
        add("스와이프", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 10_000, "화면 스와이프", false, true);
        add("입력칸채우기", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 20_000, "입력칸 텍스트 변경", false, true);
        add("웹열기", ToolLoop187.Risk.MUTATING, VerifyMethod.SCREEN_OBSERVE, 20_000, "웹 화면 열기", false, true);
        add("예약목록", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "없음", false, false);
        add("예약취소", ToolLoop187.Risk.DANGEROUS, VerifyMethod.DB_REREAD, 15_000, "예약 DB·알람 삭제", true, false);
        add("일정조회", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 10_000, "일정 조회", false, false);
        // 메일: 연동 준비 중이라 검증 방법이 없다. VERIFIED가 되면 안 된다.
        add("메일", ToolLoop187.Risk.DANGEROUS, VerifyMethod.NONE, 10_000, "없음(미연동)", false, false);
        add("파일만들기", ToolLoop187.Risk.MUTATING, VerifyMethod.INTERNAL_STATE, 20_000, "파일 생성", true, false);
        add("파일읽기", ToolLoop187.Risk.READ_ONLY, VerifyMethod.READ_RESULT, 15_000, "파일 조회", false, false);
        add("다운로드", ToolLoop187.Risk.MUTATING, VerifyMethod.INTERNAL_STATE, 60_000, "파일 다운로드", true, false);
    }

    public static boolean isKnown(String toolId) {
        return toolId != null && SPECS.containsKey(toolId.trim());
    }

    public static ToolSpec specOf(String toolId) {
        return toolId == null ? null : SPECS.get(toolId.trim());
    }

    public static Set<String> toolIds() {
        return Collections.unmodifiableSet(SPECS.keySet());
    }

    public static int size() {
        return SPECS.size();
    }

    /**
     * 기존 ToolLoop187.riskOf와 동일 판정.
     * 표의 기본 위험도에 더해, 인자의 위험 단어는 DANGEROUS로 올린다.
     * 미등록 도구는 MUTATING으로 본다(기존 기본값과 동일, 재시도 불가).
     */
    public static ToolLoop187.Risk riskOf(String tool, String arg) {
        String t = tool == null ? "" : tool.trim();
        String a = arg == null ? "" : arg;
        ToolSpec spec = SPECS.get(t);
        if (spec != null && spec.baseRisk == ToolLoop187.Risk.DANGEROUS) {
            return ToolLoop187.Risk.DANGEROUS;
        }
        String s = t + " " + a;
        if (containsAny(s, "결제", "송금", "이체", "삭제", "지워", "전송", "보내기", "구매", "주문", "취소해")) {
            return ToolLoop187.Risk.DANGEROUS;
        }
        if (spec != null) return spec.baseRisk;
        return ToolLoop187.Risk.MUTATING;
    }

    /** 같은 시그니처 반복 허용 횟수. 위험·변경 작업 1회, 읽기 전용 2회(기존과 동일). */
    public static int maxAttempts(ToolLoop187.Risk risk) {
        return risk == ToolLoop187.Risk.READ_ONLY ? 2 : 1;
    }

    private static boolean containsAny(String s, String... needles) {
        if (s == null) return false;
        for (String n : needles) if (s.contains(n)) return true;
        return false;
    }
}
