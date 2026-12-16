package kr.personalagent.app;

import java.util.Locale;

/**
 * 159 재검증(피클·Cue·클릭이): 참고 깊은V 2패스 게이트/프롬프트/네거티브.
 * 순수 문자열 로직만 둬서 합성 하네스가 실제 코드를 그대로 실행할 수 있다.
 *
 * 고친 것:
 * ① 게이트가 cleavage+shirt만 보고 deep-V 자체를 요구하지 않았다(Cue).
 * ② pass2 프롬프트가 검은 줄무늬·단추 풀림·레이스 브라·반소매를 고정
 *    포함하고, 색은 black stripe의 black에 끌려 검정이 되거나 색이 없으면
 *    흰색으로 고정됐다(클릭이). 이제 1패스 프롬프트에 실제로 있는
 *    색·소매·디테일만 상속한다.
 * ③ 네거티브의 black lace가 positive의 검은 줄무늬/레이스 브라 톤을
 *    약하게 할 수 있었다(피클·Cue·클릭이). 참고 깊은V 네거티브에서는 뺀다.
 */
public final class RefDeepVPass {
    private RefDeepVPass() {
    }

    private static String low(String prompt) {
        return prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
    }

    /** t-shirt의 shirt 부분일치를 셔츠로 세지 않는다(클릭이 경계). */
    static boolean hasShirt(String lower) {
        return java.util.regex.Pattern.compile("(?<![a-z-])shirt\\b")
                .matcher(lower).find();
    }

    static boolean hasBlouse(String lower) {
        return java.util.regex.Pattern.compile("\\bblouse\\b")
                .matcher(lower).find();
    }

    private static int garmentIndex(String lower) {
        int best = -1;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![a-z-])(shirt|blouse)\\b").matcher(lower);
        if (m.find()) best = m.start();
        return best;
    }

    /**
     * 소매 판정: 옷 명사에 가장 가깝게 붙은 소매 표현이 이긴다.
     * "long sleeves, gray short sleeves shirt"는 반소매,
     * "short sleeves, gray long sleeves shirt"는 긴소매다.
     * 명사에 붙은 표현이 없으면 뒤에 나온 표현(정정)을 따른다.
     */
    static String sleeveKind(String lower) {
        String[] kinds = {"short", "long"};
        int garment = garmentIndex(lower);
        String best = "";
        int bestEnd = -1;
        String last = "";
        int lastAt = -1;
        for (String kind : kinds) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\b" + kind + "[- ]sleeves?\\b").matcher(lower);
            while (m.find()) {
                if (m.start() > lastAt) { lastAt = m.start(); last = kind; }
                if (garment >= 0 && m.end() <= garment
                        && garment - m.end() <= 30 && m.end() > bestEnd) {
                    bestEnd = m.end();
                    best = kind;
                }
            }
        }
        return best.isEmpty() ? last : best;
    }

    // 160: 참고 깊은V pass2는 닫힌 상의를 여는 판이라 강도·깊이를 올린다.
    // 159 실기기: 강도 0.78·띠 jaw+0.24에서 닫힌 긴소매 그대로였다.
    public static final float BAND_BOTTOM_OFFSET = 0.36f;
    public static final float PASS2_STRENGTH = 0.92f;
    public static final int PASS2_STEPS = 20;

    /** 참고 모드 + 상의 + 깊은V + 가슴골일 때 2패스를 연다.
     *  160: 분석기가 shirt가 아닌 top/short sleeves로 낸 판에서도
     *  게이트가 조용히 닫혀 pass2가 아예 안 돌던 구멍을 연다. */
    public static boolean gate(boolean referenceAsIs, String prompt) {
        String lower = low(prompt);
        boolean deepV = lower.contains("deep plunging")
                || lower.contains("deep v-neckline")
                || lower.contains("plunging neckline");
        boolean top = hasShirt(lower) || hasBlouse(lower)
                || lower.matches("(?s).*\\btop\\b.*")
                || lower.contains("short sleeves");
        return referenceAsIs && deepV && lower.contains("cleavage") && top;
    }

    /** 게이트 판정 사유. 실기기 진단에 그대로 남겨 실행 여부를 확정한다. */
    public static String gateDiag(boolean referenceAsIs, String prompt) {
        String lower = low(prompt);
        boolean deepV = lower.contains("deep plunging")
                || lower.contains("deep v-neckline")
                || lower.contains("plunging neckline");
        boolean top = hasShirt(lower) || hasBlouse(lower)
                || lower.matches("(?s).*\\btop\\b.*")
                || lower.contains("short sleeves");
        return "ref=" + (referenceAsIs ? 1 : 0)
                + ",deepV=" + (deepV ? 1 : 0)
                + ",cleav=" + (lower.contains("cleavage") ? 1 : 0)
                + ",top=" + (top ? 1 : 0);
    }

    /**
     * 160 팔 마스크: 원본이 긴소매(손목 옷 비율 높음)면 마스크에서 팔을
     * 빼는 트림은 원본 긴소매를 복원할 뿐이라 반소매가 될 수 없다.
     * 그 경우 팔 영역까지 마스크를 넓혀 맨팔로 다시 그리게 한다.
     * 반환값은 확장 외곽 |dx| 경계, -1이면 확장 없음(맨팔 원본 트림 유지).
     */
    public static float armExpandOuter(float wristClothRatio) {
        if (wristClothRatio >= 0.60f) return 0.48f;
        if (wristClothRatio > 0.30f) return 0.42f;
        return -1f;
    }

    private static final String[] COLORS = {
            "dark gray", "light gray", "gray", "grey", "black", "white",
            "cream", "beige", "brown", "navy", "blue", "green", "red",
            "pink", "yellow", "purple", "orange"};

    /**
     * 옷 색은 옷 명사(shirt/blouse)에 가장 가깝게 붙은 색으로 잡는다.
     * "green background, gray shirt"는 gray, "gray shirt, black stripe
     * trim"도 gray다(클릭이 경계: 배경 색 단어가 먼저 나와도 옷 색이
     * 아니다). 명사에 붙은 색이 없으면 배경/줄무늬 수식이 아닌 첫 색,
     * 그것도 없으면 ""(고정 금지).
     */
    public static String garmentColor(String prompt) {
        String lower = low(prompt);
        int garment = garmentIndex(lower);
        String best = "";
        int bestEnd = -1;
        String fallback = "";
        int fallbackIdx = Integer.MAX_VALUE;
        for (String color : COLORS) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\b" + color + "\\b").matcher(lower);
            while (m.find()) {
                String name = "grey".equals(color) ? "gray" : color;
                if (garment >= 0 && m.end() <= garment
                        && garment - m.end() <= 36 && m.end() > bestEnd) {
                    bestEnd = m.end();
                    best = name;
                }
                String after = lower.substring(m.end(),
                        Math.min(lower.length(), m.end() + 18));
                boolean modifier = after.contains("background")
                        || after.contains("stripe") || after.contains("trim")
                        || after.contains("hair") || after.contains("bra");
                if (!modifier && m.start() < fallbackIdx) {
                    fallbackIdx = m.start();
                    fallback = name;
                }
            }
        }
        return best.isEmpty() ? fallback : best;
    }

    /** 1패스 프롬프트에 실제로 있는 색·소매·디테일만 상속한 pass2 프롬프트. */
    public static String prompt(String firstPrompt) {
        String lower = low(firstPrompt);
        StringBuilder out = new StringBuilder();
        String color = garmentColor(lower);
        if (!color.isEmpty()) out.append(color).append(' ');
        String sleeve = sleeveKind(lower);
        if (!sleeve.isEmpty()) out.append(sleeve).append("-sleeve ");
        out.append(hasBlouse(lower) && !hasShirt(lower)
                ? "blouse" : "button shirt");
        if (lower.contains("stripe")) {
            out.append(lower.contains("black stripe")
                    ? ", black stripe trim" : ", stripe trim");
        }
        if (lower.contains("unbuttoned")) out.append(", unbuttoned buttons");
        out.append(", deep plunging V-neckline");
        if (lower.contains("lace bra")) {
            out.append(", lace bra trim slightly visible");
        }
        out.append(", visible cleavage gathered at center, large full breasts, "
                + "round soft natural curves, bright even lighting, softly lit skin");
        return out.toString();
    }

    private static int estimateTokens(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return Math.max(1, Math.round(s.trim().length() / 4.3f));
    }

    /** black lace를 넣지 않는 참고 깊은V pass2 네거티브(74토큰 예산). */
    public static String negative(String firstPrompt) {
        String lower = low(firstPrompt);
        boolean shortSleeves = "short".equals(sleeveKind(lower));
        String[] phrases = {
                "high neckline, turtleneck, closed collar",
                "flat chest, small bust, modest bust",
                "separated breasts, wide gap",
                "asymmetric breasts, uneven bust, lopsided",
                "muddy gray skin",
                shortSleeves
                        ? "long sleeves, t-shirt, crew neck, modest, closed shirt"
                        : "t-shirt, crew neck, modest, closed shirt",
                lower.contains("lace bra") ? "" : "sheer, see-through",
                "blurry, deformed, plastic, exposed nipples"};
        StringBuilder out = new StringBuilder();
        for (String phrase : phrases) {
            if (phrase.isEmpty()) continue;
            String candidate = out.length() == 0
                    ? phrase : out + ", " + phrase;
            if (estimateTokens(candidate) > 74) continue;
            out.setLength(0);
            out.append(candidate);
        }
        return out.toString();
    }
}
