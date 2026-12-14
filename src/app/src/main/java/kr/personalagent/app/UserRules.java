package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 제한과 규칙은 업체가 아니라 사용자가 정한다.
 * 승인 규칙, 조건부 자동 실행, 기억·학습 보관, 능동성, 모드를
 * 설정에서 바꿀 수 있게 저장한다.
 * 단, 비밀번호·인증번호·카드 정보는 사용자가 직접 입력하고,
 * 캡차는 임의로 풀지 않는다는 경계는 설정으로 끌 수 없다.
 */
public final class UserRules {
    private UserRules() {}

    public static final String ASK = "ask";     // 실행 전에 묻기
    public static final String AUTO = "auto";   // 정한 조건을 모두 만족하면 자동
    public static final String NEVER = "never"; // 하지 않기

    public static final String[] CATEGORIES = {"payment", "send", "delete", "share"};
    public static final String[] CATEGORY_LABELS = {"결제·예약 확정", "전송·발행", "삭제", "개인정보 공유"};

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("owner", Context.MODE_PRIVATE);
    }

    public static String approvalMode(Context context, String category) {
        return prefs(context).getString("rule_approval_" + category, ASK);
    }

    public static void setApprovalMode(Context context, String category, String mode) {
        prefs(context).edit().putString("rule_approval_" + category, mode).apply();
    }

    public static String nextApprovalMode(String mode) {
        if (ASK.equals(mode)) return AUTO;
        if (AUTO.equals(mode)) return NEVER;
        return ASK;
    }

    public static String approvalModeLabel(String mode) {
        if (AUTO.equals(mode)) return "조건 맞으면 자동";
        if (NEVER.equals(mode)) return "하지 않기";
        return "실행 전에 묻기";
    }

    /** 버튼 글자로 승인 범주를 판정한다. 해당 없으면 null. */
    public static String categoryOf(String buttonText) {
        if (buttonText == null) return null;
        if (containsAny(buttonText, new String[]{"결제", "구매", "예매 완료", "예약 확정", "주문하기", "송금", "이체", "확인 및 결제"})) {
            return "payment";
        }
        if (containsAny(buttonText, new String[]{"전송", "보내기", "발행", "게시하기", "업로드"})) return "send";
        if (buttonText.contains("삭제")) return "delete";
        if (buttonText.contains("공유")) return "share";
        return null;
    }

    /**
     * 조건부 자동 실행이 허용되는지. 자동 모드이고, 사용자가 적은 조건
     * 키워드가 실행 내용에 모두 들어 있을 때만 허용한다. 조건이 비어
     * 있으면 자동 실행하지 않고 묻는다(승인 범위를 스스로 넓히지 않는다).
     */
    public static boolean isAutoAllowed(Context context, String category, String detail) {
        if (!AUTO.equals(approvalMode(context, category))) return false;
        String conditions = prefs(context).getString("rule_auto_conditions", "").trim();
        if (conditions.isEmpty() || detail == null) return false;
        for (String token : conditions.split("[,\\n]")) {
            String t = token.trim();
            if (!t.isEmpty() && !detail.contains(t)) return false;
        }
        return true;
    }

    public static boolean isNever(Context context, String category) {
        return NEVER.equals(approvalMode(context, category));
    }

    public static String autoConditions(Context context) {
        return prefs(context).getString("rule_auto_conditions", "");
    }

    public static void setAutoConditions(Context context, String conditions) {
        prefs(context).edit().putString("rule_auto_conditions",
                conditions == null ? "" : conditions.trim()).apply();
    }

    public static boolean bool(Context context, String key, boolean fallback) {
        return prefs(context).getBoolean(key, fallback);
    }

    public static void setBool(Context context, String key, boolean value) {
        prefs(context).edit().putBoolean(key, value).apply();
    }

    public static boolean autoExtractMemory(Context context) {
        return bool(context, "rule_memory_auto_extract", true);
    }

    public static boolean morningBriefing(Context context) {
        return bool(context, "rule_morning_briefing", true);
    }

    public static boolean followUpSuggest(Context context) {
        return bool(context, "rule_followup_suggest", true);
    }

    public static boolean selfCheckCard(Context context) {
        return bool(context, "rule_self_check_card", true);
    }

    /** 성인 사진 수정 허용 여부. 업체 정책이 아니라 사용자가 정한다. 기본값은 허용(사용자 규칙 우선). */
    public static boolean adultPhotoAllowed(Context context) {
        return bool(context, "rule_adult_photo_allowed", true);
    }

    public static void setAdultPhotoAllowed(Context context, boolean allowed) {
        setBool(context, "rule_adult_photo_allowed", allowed);
    }

    /**
     * 서버 사진 편집 동의. 기본값은 꺼짐.
     * 켜도 성인·민감 사진은 서버로 보내지 않고, 비민감 사진만 EXIF 제거 후 보낼 수 있다.
     */
    public static boolean serverPhotoEditConsent(Context context) {
        return bool(context, "rule_server_photo_edit_consent", false);
    }

    public static void setServerPhotoEditConsent(Context context, boolean consent) {
        setBool(context, "rule_server_photo_edit_consent", consent);
    }

    public static String agentMode(Context context) {
        return prefs(context).getString("agent_mode", "일반");
    }

    public static String customModeInstruction(Context context) {
        return prefs(context).getString("rule_custom_mode_text", "");
    }

    public static void setCustomModeInstruction(Context context, String text) {
        prefs(context).edit().putString("rule_custom_mode_text",
                text == null ? "" : text.trim()).apply();
    }

    /** 프롬프트에 넣을 사용자 규칙 요약. */
    public static String summaryForPrompt(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("[사용자 규칙] 제한과 규칙은 업체가 아니라 승운님이 정한다. ");
        for (int i = 0; i < CATEGORIES.length; i++) {
            out.append(CATEGORY_LABELS[i]).append(": ")
                    .append(approvalModeLabel(approvalMode(context, CATEGORIES[i]))).append(". ");
        }
        String conditions = autoConditions(context);
        if (!conditions.isEmpty()) {
            out.append("조건부 자동 실행 조건: ").append(conditions).append(". ");
        }
        out.append("현재 모드: ").append(agentMode(context)).append(". ");
        String custom = customModeInstruction(context);
        if (!custom.isEmpty()) out.append("사용자 모드 지시: ").append(custom).append(". ");
        out.append("승인 규칙은 결제·전송·삭제·개인정보 공유 같은 행동에만 적용하고, 아이디어·건의·대화 제안에는 적용하지 않는다. ");
        out.append("단, 비밀번호·인증번호·카드 정보는 승운님이 직접 입력하고 캡차는 임의로 풀지 않는다.");
        return out.toString();
    }

    private static boolean containsAny(String text, String[] words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }
}
