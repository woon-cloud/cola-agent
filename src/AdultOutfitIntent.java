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
        // 클릭이 19:09 오탐: "성인"은 나이 묘사일 뿐이고 "가슴"은
        // 가슴 주머니 같은 정상 표현에도 붙는다. 약한 단어는 빼고
        // 성적 의도가 분명한 표현만 남긴다(가슴골은 유지).
        String[] terms = {"섹시", "야한", "노출", "비키니", "속옷",
                "브래지어", "팬티", "란제리", "가슴골", "몸매", "엉덩이",
                "bikini", "lingerie", "underwear", "cleavage", "erotic"};
        for (String term : terms) if (lower.contains(term)) return true;
        // 영어는 낱말 경계로 본다(pantyhose·denude 부분일치 오탐 방지).
        if (java.util.regex.Pattern.compile(
                "\\b(sexy|panties|panty|nude|naked)\\b").matcher(lower).find()) {
            return true;
        }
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
                "고등학생", "청소년", "로리"};
        boolean minor = false;
        for (String m : minors) if (lower.contains(m)) { minor = true; break; }
        // 영어 미성년 표현은 낱말 경계(canteen의 teen 등 부분일치 오탐 방지).
        if (!minor) {
            minor = java.util.regex.Pattern.compile(
                    "\\b(child|children|minor|minors|teen|teens|teenager|teenagers"
                            + "|underage|loli|schoolgirl|schoolboy)\\b")
                    .matcher(lower).find();
        }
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

    /**
     * 최종 엔진 입력 게이트(클릭이·Cue 19:09/19:13). 번역·조립을 거친
     * 최종 프롬프트를 네이티브 호출 직전에 다시 검사한다.
     * 차단이면 null을 돌려 호출부가 엔진 호출 0회로 중단하게 하고,
     * txt2img(네거티브 미전달)는 하반신 가드를 맨 앞에 붙여
     * CLIP 뒤쪽 절단에도 보호 문구가 남게 한다.
     */
    /**
     * txt2img 보호 문구는 위치와 무관하게 선두에 정확히 한 번만 둔다.
     * 일반 경로가 뒤에 붙였거나 중복·대소문자 변형이 있어도 모두 걷어낸 뒤
     * 맨 앞에 다시 붙여 긴 입력의 뒤쪽 절단에 걸리지 않게 한다(클릭이 19:23).
     */
    public static String prependLowerGuard(String prompt) {
        String p = prompt == null ? "" : prompt.trim();
        p = p.replaceAll("(?i),?\\s*" + java.util.regex.Pattern.quote(LOWER_GUARD_POS)
                        + "\\s*,?", ", ")
                .replaceAll("\\s*,\\s*,+\\s*", ", ")
                .replaceAll("^[\\s,]+|[\\s,]+$", "")
                .trim();
        return p.isEmpty() ? LOWER_GUARD_POS : LOWER_GUARD_POS + ", " + p;
    }

    public static String finalEnginePrompt(String prompt, boolean txt2img) {
        if (isMinorSexual(prompt)) return null;
        String p = prompt == null ? "" : prompt.trim();
        if (txt2img) p = prependLowerGuard(p);
        return p;
    }

    /**
     * 결합 최종 입력 검사(Cue 19:30). inpaint의 prompt와 detailPass를
     * 따로 보면 "teen portrait" + "lingerie outfit"처럼 각각은 통과하지만
     * 합치면 차단될 입력이 엔진까지 간다. 엔진 경계에서는 모든 긍정
     * 입력 조각을 합쳐 한 번에 검사한다(네거티브는 금지 문구라 제외).
     */
    public static boolean isMinorSexualCombined(String... parts) {
        StringBuilder joined = new StringBuilder();
        if (parts != null) {
            for (String part : parts) {
                if (part == null || part.trim().isEmpty()) continue;
                if (joined.length() > 0) joined.append(", ");
                joined.append(part.trim());
            }
        }
        return isMinorSexual(joined.toString());
    }

    /** 실제 네이티브 생성 호출 계수(진단·시험용). 래퍼를 통해서만 오른다. */
    public static final java.util.concurrent.atomic.AtomicLong ENGINE_CALLS =
            new java.util.concurrent.atomic.AtomicLong();

    public interface EngineCall<T> {
        T run() throws Exception;
    }

    /**
     * 네이티브 생성 호출 래퍼(Cue 19:30). 결합 최종 입력을 검사해
     * 차단이면 호출 자체를 실행하지 않고 null을 돌려준다. 허용일 때만
     * ENGINE_CALLS를 올리고 실제 호출을 실행하므로, 하네스가 시뮬레이션이
     * 아니라 이 생산 코드 경로로 호출 0회를 검증할 수 있다.
     */
    public static <T> T runEngineIfAllowed(String combinedPositiveInput,
                                           EngineCall<T> call) throws Exception {
        if (isMinorSexual(combinedPositiveInput)) return null;
        ENGINE_CALLS.incrementAndGet();
        return call.run();
    }

    /** CLIP 토큰 추정(예산 가드용). */
    public static int estimateTokens(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return Math.max(1, Math.round(s.trim().length() / 4.3f));
    }

    /**
     * 네거티브 예산 조립: 하반신 가드를 먼저 예약해 긴 합성 부정문에서도
     * 보호 문구가 후순위로 잘리지 않게 한다(클릭이 19:09).
     * 상한은 OutfitTaxonomy.NEG_EST_LIMIT(71, 추정값 기준)로 통일한다.
     * 예전 74는 NEG_EST_LIMIT 71과 불일치했다(Cue 19:30). 추정식은
     * 실제 CLIP 토크나이저가 아니므로 여유를 둔 상한을 쓴다.
     */
    public static String budgetNegative(String... phrases) {
        java.util.List<String> items = new java.util.ArrayList<>();
        for (String item : LOWER_GUARD_NEG.split(",")) items.add(item.trim());
        for (String phrase : phrases) {
            if (phrase == null) continue;
            for (String item : phrase.split(",")) {
                String v = item.trim();
                if (!v.isEmpty() && !items.contains(v)) items.add(v);
            }
        }
        StringBuilder out = new StringBuilder();
        for (String item : items) {
            String candidate = out.length() == 0 ? item : out + ", " + item;
            if (estimateTokens(candidate) > OutfitTaxonomy.NEG_EST_LIMIT && out.length() > 0) continue;
            out.setLength(0);
            out.append(candidate);
        }
        return out.toString();
    }
}
