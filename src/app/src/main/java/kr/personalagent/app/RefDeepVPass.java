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

    /** t-shirt의 shirt 부분일치를 셔츠로 세지 않는다(클릭이 경계).
     *  161 피클 21:50: 앞토큰 "shirt collar"의 shirt도 옷 명사가 아니다.
     *  그걸 집으면 garmentColor가 white buttons를 옷 색으로 오염시킨다. */
    static boolean hasShirt(String lower) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![a-z-])shirt\\b").matcher(lower);
        while (m.find()) {
            if (!lower.startsWith(" collar", m.end())) return true;
        }
        return false;
    }

    static boolean hasBlouse(String lower) {
        return java.util.regex.Pattern.compile("\\bblouse\\b")
                .matcher(lower).find();
    }

    private static int garmentIndex(String lower) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![a-z-])(shirt|blouse)\\b").matcher(lower);
        while (m.find()) {
            // "shirt collar"는 구조 토큰이지 옷 명사가 아니다(피클 21:50).
            if ("shirt".equals(m.group(1))
                    && lower.startsWith(" collar", m.end())) continue;
            return m.start();
        }
        return -1;
    }

    /**
     * 161 피클 21:50 치명 회귀: 옛 정규식 short[- ]sleeved?는 복수형
     * "short sleeves"를 못 잡아 앞토큰 없는 참고옷(블라우스·top)에서
     * 팔 코리도 분기 전체가 건너뛰어졌다. 복수·단수·하이픈·half 전부.
     */
    public static boolean isShortSleeves(String prompt) {
        return low(prompt).matches(
                "(?s).*\\b(short[- ]sleeves?|short[- ]sleeved|half sleeves)\\b.*");
    }

    /**
     * 163 피클: 참고 상의 판정 단일 헬퍼. 곳마다 식이 달라
     * dark_gray_long_sleeves가 어느 곳에서도 상의로 안 잡혔다.
     * 하의 신호가 없으면 long sleeves도 상의 신호로 본다.
     */
    public static boolean isReferenceTop(String exampleDesc) {
        String ex = low(exampleDesc).replace('_', ' ');
        if (ex.contains("shirt") || ex.contains("blouse")
                || ex.contains("knit top") || isShortSleeves(ex)
                || ex.matches("(?s).*\\btop\\b.*")) return true;
        boolean bottom = ex.contains("skirt") || ex.contains("pants")
                || ex.contains("dress") || ex.contains("jeans");
        return !bottom && ex.contains("long sleeves");
    }

    /**
     * 163 피클: 명사 없는 long sleeves 단독 결과를 셔츠 폴백으로 교체.
     * 교체했으면 끝에 \u0001demoted 표식을 붙인다(호출측이 떼고 진단에 남김).
     */
    public static String fixDemotedExample(String result) {
        if (result == null) return "";
        String rLow = result.toLowerCase(java.util.Locale.ROOT);
        boolean hasNoun = rLow.contains("shirt") || rLow.contains("blouse")
                || rLow.contains("dress") || rLow.contains("skirt")
                || rLow.contains("pants") || rLow.contains("knit")
                || rLow.matches("(?s).*\\btop\\b.*");
        if (!hasNoun && rLow.contains("long sleeves")) {
            return result.replaceAll("(?i)long sleeves",
                    "shirt, short sleeves, deep plunging V-neckline, visible cleavage")
                    + "\u0001demoted";
        }
        return result;
    }

    /** 163 피클: 회색 가족 전체(dark/medium/charcoal 포함). */
    public static boolean isGrayFamily(String prompt) {
        String p = low(prompt);
        return p.contains("gray") || p.contains("grey") || p.contains("charcoal");
    }

    /**
     * 소매 판정: 옷 명사에 가장 가깝게 붙은 소매 표현이 이긴다.
     * "long sleeves, gray short sleeves shirt"는 반소매,
     * "short sleeves, gray long sleeves shirt"는 긴소매다.
     * 명사에 붙은 표현이 없으면 뒤에 나온 표현(정정)을 따른다.
     */
    static String sleeveKind(String lower) {
        // 161 피클 22:44: isShortSleeves와 같은 표기 집합을 본다.
        // short-sleeved·short sleeved·short-sleeves·half sleeves에서
        // 게이트·코리도는 열리는데 pass2 소매 토큰만 빠지던 불일치 해소.
        String[] kinds = {"short", "long"};
        String[] patterns = {
                "\\b(short[- ]sleeves?|short[- ]sleeved|half sleeves)\\b",
                "\\b(long[- ]sleeves?|long[- ]sleeved)\\b"};
        int garment = garmentIndex(lower);
        String best = "";
        int bestEnd = -1;
        String last = "";
        int lastAt = -1;
        for (int k = 0; k < kinds.length; k++) {
            String kind = kinds[k];
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile(patterns[k]).matcher(lower);
            while (m.find()) {
                // "short sleeve cuffs" 구조 토큰이 긴소매 본체를 이기지 않게.
                if (lower.startsWith(" cuffs", m.end())) continue;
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
    // 162: 161에서 강도 0.86·반폭 0.30 띠는 1패스가 만든 검은 오프숄더를
    // 중앙만 건드려 몸통 색·어깨를 못 바꿨다. 띠를 넓히고 강도를 되올린다.
    // 칼라 토큰이 프롬프트 앞쪽이라 칼라 재생성으로 지킨다.
    public static final float PASS2_STRENGTH = 0.90f;
    public static final float BAND_TOP_OFFSET = 0.03f; // 162 피클: 0.08이면 칼라띠 커버리지 0%
    /** 162 피클: 코리도/어두운옷 채움 하한. jaw+0.08이면 칼라띠가 잠긴다. */
    public static final float CORRIDOR_TOP_OFFSET = 0.03f;
    public static final float BAND_HALF_TOP_FACEW = 0.40f;
    public static final float BAND_HALF_BOTTOM_FACEW = 0.44f;
    // 162: 참고옷 1패스 강도 하한·CFG. 원본 어두운 옷 맥락이 강해
    // 슬라이더 95%·CFG 8.5로는 검은 긴소매로 복원됐다.
    public static final float REF_STRENGTH_FLOOR = 0.98f;
    public static final float REF_CFG = 8.5f; // 162 피클: CFG 10 근거 없음, 강도만 조정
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
                || isShortSleeves(lower);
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
                || isShortSleeves(lower);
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

    /**
     * 161: 160 실기기에서 가슴골은 열렸으나 긴소매·다른 색이 남았다.
     * 팔 확장은 boundary~0.48 띠뿐이라 몸통 마스크(torsoHalf 0.34~0.40)
     * 안쪽~경계 사이와 띠 아래 전완의 원본 긴소매가 마스크 밖에 남아
     * composite가 원본 픽셀을 그대로 복원했다. 손목 비율 오판이면
     * 트림이 원본 소매를 복원하는 방향으로까지 갔다.
     * 그래서 참고 반소매면 비율과 무관하게, 팔·몸통 옆 영역의
     * 어두운 옷 픽셀(원본 긴소매/어두운 상의)만 마스크에 채운다.
     * 피부·초록 배경·갈색 컵/나무는 색으로 제외해 배경·컵·손을 지킨다.
     */
    public static boolean armGarmentPixel(float nx, float ny, float fcx,
                                          float jaw, int r, int g, int b) {
        float adx = Math.abs(nx - fcx);
        if (ny <= jaw + CORRIDOR_TOP_OFFSET || ny >= Math.min(0.97f, jaw + 0.62f)) return false; // 피클: 전완 ny 0.76~0.95 잠김
        if (adx < 0.15f || adx > 0.58f) return false;
        int max = Math.max(r, Math.max(g, b));
        if (max > 125) return false;                 // 밝은 피부·배경·회색 셔츠 자리
        if (g > r + 15 && g > b + 10) return false;  // 초록 배경/그늘
        if (r - b >= 30) return false;               // 갈색 컵·나무·피부 그늘
        if (r > g && g > b && r - b >= 25) return false; // 피부
        return true;
    }

    /**
     * 161 피클 22:44: 어두운 옷 채움 경로도 코리도와 같은 hairMask
     * 제외를 쓴다. 어깨로 흘러내린 긴 흑발이 옷으로 오분류돼 열리는 것 방지.
     * hairMask 픽셀의 R 채널이 32를 넘으면 머리카락으로 본다.
     */
    public static boolean hairMaskPixel(int pixel) {
        return ((pixel >> 16) & 0xFF) > 32;
    }

    private static final String[] COLORS = {
            "dark gray", "medium gray", "light gray", "charcoal", "gray", "grey", "black", "white",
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
                        || after.contains("hair") || after.contains("bra")
                        // 161: "white buttons"는 단추 색이지 옷 색이 아니다.
                        || after.contains("button") || after.contains("collar")
                        || after.contains("cuff") || after.contains("placket");
                if (!modifier && m.start() < fallbackIdx) {
                    fallbackIdx = m.start();
                    fallback = name;
                }
            }
        }
        return best.isEmpty() ? fallback : best;
    }

    /** 번역기가 lace bra를 thin lace edge로 바꿔 내므로 둘 다 본다. */
    static boolean hasLaceEdge(String lower) {
        return lower.contains("lace bra") || lower.contains("thin lace")
                || lower.contains("lace edge") || lower.contains("lace neckline");
    }

    /**
     * 1패스 프롬프트에 실제로 있는 색·소매·디테일만 상속한 pass2 프롬프트.
     * 161 피클 22:44: 추정 91토큰이라 꼬리가 잘렸다. 핵심(색·옷·칼라·
     * 단추·스트라이프·소매·가슴골·레이스)을 앞에 두고, 추정 77토큰
     * 예산을 넘으면 꼬리 장식부터 떨어뜨린다(실제 CLIP 토크나이저 미확인).
     */
    public static String prompt(String firstPrompt) {
        String lower = low(firstPrompt);
        String color = garmentColor(lower);
        boolean gray = isGrayFamily(color);
        String sleeve = sleeveKind(lower);
        boolean blouse = hasBlouse(lower) && !hasShirt(lower);
        java.util.List<String> phrases = new java.util.ArrayList<>();
        // (a) 164: 회색을 medium gray로 강등하지 않는다. 163에서 dark gray
        // 참고 셔츠가 pass2 medium gray + 밝은 채움으로 흰 셔츠가 됐다.
        // 1패스에 실제로 있는 명도(dark/medium/light/charcoal)를 그대로 상속.
        if (gray) {
            String shade = color.isEmpty() ? "gray" : color;
            String sleeveWord = sleeve.isEmpty() ? "" : sleeve + "-sleeve ";
            phrases.add(shade + " cotton " + sleeveWord
                    + (blouse ? "blouse" : "button shirt"));
        } else {
            StringBuilder head = new StringBuilder();
            if (!color.isEmpty()) head.append(color).append(' ');
            if (!sleeve.isEmpty()) head.append(sleeve).append("-sleeve ");
            head.append(blouse ? "blouse" : "button shirt");
            phrases.add(head.toString());
        }
        phrases.add("open folded shirt collar");
        phrases.add("white buttons");
        if (lower.contains("stripe")) {
            phrases.add(lower.contains("black stripe")
                    ? "double black stripe trim" : "double stripe trim");
        }
        phrases.add("deep plunging V-neckline");
        phrases.add("visible cleavage");
        if (hasLaceEdge(lower)) phrases.add("thin lace neckline edge");
        if ("short".equals(sleeve)) {
            phrases.add("bare forearms");
            phrases.add("short sleeve cuffs");
        }
        // 장식: 예산이 남을 때만. white buttons가 있어 unbuttoned 중복 삭제,
        // bright even lighting·softly lit skin은 삭제(피클 22:44).
        phrases.add("button placket");
        phrases.add("large full breasts");
        phrases.add("round soft natural curves");
        StringBuilder out = new StringBuilder();
        for (String phrase : phrases) {
            String candidate = out.length() == 0
                    ? phrase : out + ", " + phrase;
            if (estimateTokens(candidate) > 77) continue;
            out.setLength(0);
            out.append(candidate);
        }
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
        String color = garmentColor(lower);
        boolean gray = isGrayFamily(color);
        // 162: 검은 오프숄더 재생성 방향을 맨 앞에, 긴소매 금지를
        // 예산 탈락 전에 둔다. 분리·비대칭 같은 장식 네거티브는 뺀다.
        String[] phrases = {
                gray ? (shortSleeves ? "long sleeves, " : "") + "black fabric, black top, black sleeves, "
                        + "off-shoulder, strapless, one shoulder, dark clothing, "
                        + "navy sleeves, green shirt" : "off-shoulder, strapless, one shoulder",
                shortSleeves
                        ? "t-shirt, modest, closed shirt"
                        : "t-shirt, modest, closed shirt",
                "high neckline, turtleneck, crew neck",
                "sleeveless, exposed bra, bra as outerwear",
                "flat chest, small bust, modest bust",
                hasLaceEdge(lower) ? "" : "sheer, see-through",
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
