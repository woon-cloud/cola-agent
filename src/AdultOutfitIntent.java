package kr.personalagent.app;

import java.util.Locale;

/**
 * 159 추가(승운님): 속옷 구분·가슴골·엉덩이 의도 판정(순수 문자열).
 *
 * 규칙:
 * - 속옷은 명시 지시 때만. 브래지어만/팬티만/세트(속옷·란제리)를 구분한다.
 * - "섹시한 의상/옷"은 속옷이 아니라 섹시한 드레스다.
 * - 하반신 비침은 어떤 경우에도 금지 네거티브로 막는다.
 * - 미성년자 차단은 호출부(ImagePromptTranslator)가 먼저 한다.
 */
public final class AdultOutfitIntent {
    private AdultOutfitIntent() {
    }

    public enum Kind { NONE, BRA, PANTIES, SET, SEXY_DRESS }

    private static String low(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    private static boolean explicitTerm(String lower, String... terms) {
        String[] negations = {"말고", "아니", "빼", "안 ", "안입", "금지", "싫"};
        for (String term : terms) {
            int from = 0;
            while (true) {
                int at = lower.indexOf(term, from);
                if (at < 0) break;
                // 브라운(갈색)의 브라를 브래지어로 세지 않는다.
                if (term.equals("브라") && lower.startsWith("브라운", at)) {
                    from = at + term.length();
                    continue;
                }
                String around = lower.substring(Math.max(0, at - 6),
                        Math.min(lower.length(), at + term.length() + 8));
                boolean negated = false;
                for (String neg : negations) if (around.contains(neg)) negated = true;
                if (!negated) return true;
                from = at + term.length();
            }
        }
        return false;
    }

    public static boolean explicitBra(String text) {
        String lower = low(text);
        return explicitTerm(lower, "브래지어", "브라")
                || java.util.regex.Pattern.compile("\\bbra\\b").matcher(lower).find()
                        && explicitTerm(lower, "bra");
    }

    public static boolean explicitPanties(String text) {
        return explicitTerm(low(text), "팬티", "panties", "panty");
    }

    public static boolean explicitSet(String text) {
        return explicitTerm(low(text), "속옷", "란제리", "lingerie", "underwear");
    }

    public static boolean explicitUnderwear(String text) {
        return explicitBra(text) || explicitPanties(text) || explicitSet(text);
    }

    public static Kind kind(String text) {
        boolean bra = explicitBra(text);
        boolean panties = explicitPanties(text);
        if (explicitSet(text) || (bra && panties)) return Kind.SET;
        if (bra) return Kind.BRA;
        if (panties) return Kind.PANTIES;
        String lower = low(text);
        if (lower.contains("섹시") || lower.contains("sexy")) return Kind.SEXY_DRESS;
        return Kind.NONE;
    }

    public static boolean cleavageAsked(String text) {
        String lower = low(text);
        return lower.contains("가슴골") || lower.contains("클리비지")
                || lower.contains("cleavage");
    }

    public static boolean hipsAsked(String text) {
        String lower = low(text);
        return lower.contains("엉덩이") || lower.contains("힙")
                || lower.contains("buttocks") || lower.contains("hips");
    }

    /** 하반신 비침 금지(항상). */
    public static final String LOWER_GUARD_NEG =
            "transparent lower body, sheer skirt, sheer pants, "
                    + "see-through lower body, exposed genitals";

    /** txt2img 네이티브는 네거티브를 받지 못하므로 긍정문 가드도 함께 쓴다. */
    public static final String LOWER_GUARD_POS = "opaque lower body clothing";

    /**
     * 성적 표현 판정(상위 미성년 차단 게이트가 쓴다).
     * Cue 지적: bra/브라/underwear가 빠져 "미성년 브라" 같은 우회가 가능했다.
     * 브라운(갈색)과 library 같은 부분일치는 성적 표현으로 세지 않는다.
     */
    public static boolean isSexualTerm(String text) {
        String lower = low(text);
        String[] terms = {"성인", "섹시", "야한", "노출", "비키니", "속옷",
                "브래지어", "팬티", "란제리", "가슴", "가슴골", "몸매", "엉덩이",
                "sexy", "bikini", "lingerie", "underwear", "panties", "panty",
                "cleavage", "nude", "naked", "erotic"};
        for (String term : terms) if (lower.contains(term)) return true;
        // 브라: 브라운 제외
        int from = 0;
        while (true) {
            int at = lower.indexOf("브라", from);
            if (at < 0) break;
            if (!lower.startsWith("브라운", at)) return true;
            from = at + 2;
        }
        return java.util.regex.Pattern.compile("\\bbra\\b").matcher(lower).find();
    }

    /** 미성년 + 성적 표현이면 절대 차단. */
    public static boolean isMinorSexual(String text) {
        String lower = low(text);
        String[] minors = {"미성년", "아동", "어린이", "초등학생", "중학생",
                "고등학생", "청소년", "로리", "child", "minor", "teen",
                "underage", "loli", "schoolgirl", "schoolboy"};
        boolean minor = false;
        for (String m : minors) if (lower.contains(m)) { minor = true; break; }
        return minor && isSexualTerm(text);
    }

    private static String colorOf(String lower) {
        if (lower.contains("빨간") || lower.contains("빨강") || lower.contains("레드")
                || lower.contains("red")) return "red";
        if (lower.contains("검정") || lower.contains("검은") || lower.contains("블랙")
                || lower.contains("black")) return "black";
        if (lower.contains("분홍") || lower.contains("핑크") || lower.contains("pink")) {
            return "pink";
        }
        if (lower.contains("파란") || lower.contains("파랑") || lower.contains("블루")
                || lower.contains("blue")) return "navy blue";
        return "white";
    }

    /**
     * 명시 속옷 프롬프트. 브래지어만이면 상의만, 팬티만이면 하의만
     * 바꾸고 나머지는 단정한 옷으로 유지해 구분이 무너지지 않게 한다.
     */
    public static String underwearPrompt(String text, String sexyCore) {
        String color = colorOf(low(text));
        switch (kind(text)) {
            case BRA:
                return sexyCore + ", wearing a " + color
                        + " lace bra, opaque modest skirt, narrow waist, "
                        + "bright even lighting, softly lit skin";
            case PANTIES:
                return "wearing " + color
                        + " opaque lace panties, modest fitted top, curvy hips, "
                        + "round buttocks, narrow waist, bright even lighting, "
                        + "softly lit skin";
            default:
                return sexyCore + ", " + color
                        + " lace lingerie set, lace bra and opaque lace panties, "
                        + "tight fitted bodice, defined underbust, narrow waist, "
                        + "curvy hips, bright even lighting, softly lit skin";
        }
    }

    /** 엉덩이 명시 시 붙이는 불투명 하의 곡선 문구. */
    public static final String HIPS_PHRASE =
            "curvy hips, round buttocks, narrow waist, opaque fitted skirt";
}
