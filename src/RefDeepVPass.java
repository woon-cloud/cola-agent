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
    // 164 피클 처방: 강도 0.90→0.80. 163에서 pass2가 중앙 셔츠를
    // 통째로 재생성해 흰색화·단추 기둥 중복을 만들었다. 띠도 아래로
    // 좁혀(V형) 1패스가 만든 칼라·단추·플래킷을 건드리지 않는다.
    public static final float PASS2_STRENGTH = 0.80f;
    public static final float BAND_TOP_OFFSET = 0.03f; // 162 피클: 0.08이면 칼라띠 커버리지 0%
    /** 162 피클: 코리도/어두운옷 채움 하한. jaw+0.08이면 칼라띠가 잠긴다. */
    public static final float CORRIDOR_TOP_OFFSET = 0.03f;
    public static final float BAND_HALF_TOP_FACEW = 0.40f;
    /** 164 피클: 띠 하단 반폭 0.44→0.18 faceW(0.16~0.20 범위). V형 띠. */
    public static final float BAND_HALF_BOTTOM_FACEW = 0.18f;
    // 162: 참고옷 1패스 강도 하한·CFG. 원본 어두운 옷 맥락이 강해
    // 슬라이더 95%·CFG 8.5로는 검은 긴소매로 복원됐다.
    public static final float REF_STRENGTH_FLOOR = 0.98f;
    public static final float REF_CFG = 8.5f; // 162 피클: CFG 10 근거 없음, 강도만 조정
    public static final int PASS2_STEPS = 20;
    /** 168: pass2 지표 미달 시 한 번만 더 여는 재시도 강도.
     *  167 강도 80%·닫힌 셔츠 init에서 cleavDip=0.36·vOpen=0.51이었다.
     *  재시도는 V 씨앗을 넓히고 강도를 올려 같은 조건 반복을 피한다. */
    public static final float PASS2_ESCALATE_STRENGTH = 0.92f;
    /** 168 머리 보호: 중심에서 이만큼(얼굴폭 배수) 밖의 머리카락은
     *  쐐기·띠 마스크가 열지 않는다. 안쪽은 가슴골 자리라 연다.
     *  167 hairEaten%=28.6의 주범은 쐐기/띠가 머리 클래스를
     *  무조건 연 것이었다. */
    public static final float HAIR_PROTECT_ADX_FACEW = 0.16f;

    /** 중심에서 adxFaceW(얼굴폭 배수) 떨어진 머리카락을 보호할지. */
    public static boolean hairProtectedAt(float adxFaceW) {
        return adxFaceW > HAIR_PROTECT_ADX_FACEW;
    }

    /** 가슴골 지표 합격선(164부터 같은 기준). */
    public static boolean metricsMeet(double vOpen, double cleavDip) {
        return !Double.isNaN(vOpen) && !Double.isNaN(cleavDip)
                && vOpen >= 1.2 && cleavDip >= 1.15;
    }

    public static double metricScore(double vOpen, double cleavDip) {
        return (Double.isNaN(vOpen) || Double.isNaN(cleavDip))
                ? Double.NaN : vOpen + cleavDip;
    }

    /**
     * 168 pass2 채택 규칙. 167까지는 지표 미달이어도 p1보다 0.05 넘게
     * 나빠지지 않으면 p2를 채택해, 닫힌 셔츠를 다시 그린 판이 단추·
     * 소매가 맞은 p1을 덮었다. 이제는 합격선을 넘거나 지표 합이
     * p1보다 0.05 이상 좋아질 때만 p2를 채택한다. 측정 불가면
     * 기존대로 p2를 유지한다(판단 근거가 없을 때 되돌리지 않는다).
     */
    public static boolean pass2Adopt(double p1VOpen, double p1CleavDip,
                                     double p2VOpen, double p2CleavDip) {
        double p1 = metricScore(p1VOpen, p1CleavDip);
        double p2 = metricScore(p2VOpen, p2CleavDip);
        if (Double.isNaN(p1) || Double.isNaN(p2)) return true;
        if (metricsMeet(p2VOpen, p2CleavDip)) return true;
        return p2 >= p1 + 0.05;
    }

    /**
     * 168델타 P1④: 지표 교체. chestLight%(휘도>=200)는 피부 휘도가
     * 보통 200 아래라 도달 불가 지표였다. 대신 쐐기 안 피부 비율
     * V피부%와 chestDark%로 판정한다: V피부>=25이고 chestDark<50이면
     * V가 열린 것으로 본다. pass2 생략·채택·에스컬레이션 게이트가
     * 전부 이 기준을 쓴다(vOpen/cleavDip는 진단 표기만 유지).
     */
    public static final double VSKIN_MEET_PCT = 25.0;
    public static final double CHEST_DARK_MEET_PCT = 50.0;

    public static boolean metricsMeetVSkin(double vSkinPct, double chestDarkPct) {
        return !Double.isNaN(vSkinPct) && !Double.isNaN(chestDarkPct)
                && vSkinPct >= VSKIN_MEET_PCT
                && chestDarkPct < CHEST_DARK_MEET_PCT;
    }

    /** V피부-어둠 점수(%p). 채택 개선폭 판정용. */
    public static double vSkinScore(double vSkinPct, double chestDarkPct) {
        return (Double.isNaN(vSkinPct) || Double.isNaN(chestDarkPct))
                ? Double.NaN : vSkinPct - chestDarkPct;
    }

    /**
     * 168델타 pass2 채택(V피부 기준): 합격선을 넘거나 점수가 p1보다
     * 5%p 이상 좋아질 때만 p2를 채택한다. 측정 불가면 p2 유지.
     */
    public static boolean pass2AdoptVSkin(double p1VSkin, double p1ChestDark,
                                          double p2VSkin, double p2ChestDark) {
        double p1 = vSkinScore(p1VSkin, p1ChestDark);
        double p2 = vSkinScore(p2VSkin, p2ChestDark);
        if (Double.isNaN(p1) || Double.isNaN(p2)) return true;
        if (metricsMeetVSkin(p2VSkin, p2ChestDark)) return true;
        return p2 >= p1 + 5.0;
    }

    /**
     * 171 가슴골 합격선 1.0 → 172 실물 보정 0.90.
     * 171 실기기에서 가슴골이 실제로 생긴 판이 p2 0.91·p2b 0.99였는데
     * 1.0 기준이라 지표미달로 p2b 재시도(568초)를 한 번 더 돌았다.
     * 가슴골이 없던 170은 0.79였다. 생김(0.91)과 없음(0.79) 사이인
     * 0.90을 합격선으로 두면 시간만 먹는 재시도를 줄이면서 170형
     * 골 소실 채택은 계속 막는다.
     */
    public static final double CLEAV_DIP_MEET = 0.90;

    /** V피부·chestDark·cleavDip 동시 합격(170: 앞 둘만 봐 골 없는 판 채택). */
    public static boolean metricsMeetFull(double vSkinPct, double chestDarkPct,
                                          double cleavDip) {
        return metricsMeetVSkin(vSkinPct, chestDarkPct)
                && !Double.isNaN(cleavDip) && cleavDip >= CLEAV_DIP_MEET;
    }

    /**
     * 171 채택: cleavDip가 합격선 아래로 p1보다 0.10 넘게 나빠지면
     * V피부 점수가 좋아져도 채택하지 않는다(170 p1 1.14→p2b 0.79
     * 채택이 골 소실의 직접 원인). 그 외는 기존 V피부 규칙.
     */
    public static boolean pass2AdoptFull(double p1VSkin, double p1ChestDark,
                                         double p1CleavDip,
                                         double p2VSkin, double p2ChestDark,
                                         double p2CleavDip) {
        if (!Double.isNaN(p1CleavDip) && !Double.isNaN(p2CleavDip)
                && p2CleavDip < CLEAV_DIP_MEET
                && p2CleavDip < p1CleavDip - 0.10) return false;
        return pass2AdoptVSkin(p1VSkin, p1ChestDark, p2VSkin, p2ChestDark);
    }

    /**
     * 181: vOpen 과열림 상한. 180 fallback 판은 p2 vOpen9.50,
     * p2b 2.57로 가슴이 하얗게 과노출·형태 붕괴했는데 V피부
     * 점수만으로 채택됐다. 정상 판(179 p2 1.09·최종1.40)과
     * 과열림(2.57) 사이인 2.20을 상한으로 둔다. 상한을 넘고
     * p1보다 0.60 넘게 벌어진 판은 채택하지 않고, 에스컬레이션
     * (더 강한 재시도)도 하지 않는다.
     */
    public static final double VOPEN_CAP = 2.0;
    public static boolean vOpenOverOpened(double p1VOpen, double p2VOpen) {
        if (Double.isNaN(p2VOpen)) return false;
        if (p2VOpen <= VOPEN_CAP) return false;
        return Double.isNaN(p1VOpen) || p2VOpen > p1VOpen + 0.60;
    }
    /** 181 채택: 기존 규칙 + vOpen 과열림 거부. */
    public static boolean pass2Adopt181(double p1VSkin, double p1ChestDark,
                                        double p1CleavDip, double p1VOpen,
                                        double p2VSkin, double p2ChestDark,
                                        double p2CleavDip, double p2VOpen) {
        if (vOpenOverOpened(p1VOpen, p2VOpen)) return false;
        // 181 피클: cleavDip 붕괴(<0.80)+과열림 경향(vOpen>1.8)
        // 동시 판은 점수가 좋아도 채택하지 않는다(180 p2b
        // cleav0.71·vOpen2.57). 179 p2(cleav0.87·vOpen1.09)는 통과.
        if (!Double.isNaN(p2CleavDip) && !Double.isNaN(p2VOpen)
                && p2CleavDip < 0.80 && p2VOpen > 1.8) return false;
        return pass2AdoptFull(p1VSkin, p1ChestDark, p1CleavDip,
                p2VSkin, p2ChestDark, p2CleavDip);
    }
    /** 181 후보 점수: 과열림 후보에 큰 벌점을 줘 약한 판을 고른다. */
    public static double candidateScore181(double vSkin, double chestDark,
                                           double cleavDip, double vOpen) {
        double s = vSkinScore(vSkin, chestDark);
        if (Double.isNaN(s)) return s;
        if (!Double.isNaN(cleavDip)) s += cleavDip * 30.0;
        if (!Double.isNaN(vOpen) && vOpen > VOPEN_CAP) {
            s -= (vOpen - VOPEN_CAP) * 40.0;
        }
        return s;
    }
    /** 181 fallback 구도 pass2 강도(정상 0.80/0.92보다 약하게). */
    public static float pass2Strength181(boolean fallback, int attempt) {
        if (fallback) return attempt >= 1 ? 0.78f : 0.68f;
        return attempt >= 1 ? PASS2_ESCALATE_STRENGTH : PASS2_STRENGTH;
    }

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

    /** 번역기가 lace bra를 thin lace edge로 바꿔 내므로 둘 다 본다.
     *  168: lace trim 표기도 레이스 신호로 본다(병합에서 살아남는 표기). */
    static boolean hasLaceEdge(String lower) {
        return lower.contains("lace bra") || lower.contains("thin lace")
                || lower.contains("lace edge") || lower.contains("lace neckline")
                || lower.contains("lace trim");
    }

    /**
     * 164 피클 처방 pass2 프롬프트: 칼라·단추·플래킷·커프스·줄무늬를
     * 빼고 V·가슴골·피부·색만 남긴다. 163에서 pass2가 셔츠 구조를
     * 다시 그리며 단추 기둥이 양쪽으로 중복되고 흰 셔츠로 밀렸다.
     * 구조는 1패스가 만든 것을 init 조건으로 지키고, pass2는 좁은
     * V형 띠 안에서 넥라인 개방만 담당한다. 색은 1패스 명도를 그대로
     * 상속한다(dark gray를 medium gray로 강등하지 않는다).
     * white buttons도 넣지 않는다: 목표가 흰색일 때만 쓰는 토큰이고,
     * 회색 목표에서는 흰 셔츠 방향으로 끈다(164 피클).
     */
    public static String prompt(String firstPrompt) {
        String lower = low(firstPrompt);
        String color = garmentColor(lower);
        java.util.List<String> phrases = new java.util.ArrayList<>();
        // 168: 색 통일. uniform을 붙여 검정/회색 얼룩 방향을 막는다.
        phrases.add(color.isEmpty() ? "cotton fabric"
                // 173: light gray 반복이 흰 셔츠를 만들어 gray로 낮춘다.
                : "uniform opaque " + ("light gray".equals(color) ? "gray" : color)
                        + " cotton fabric");
        phrases.add("deep plunging V-neckline");
        phrases.add("visible cleavage gathered at center");
        // 171: 170은 V만 열리고 중앙 골이 없었다(cleavDip 0.79).
        // 골 음영·모임을 pass2 프롬프트에 직접 넣는다.
        phrases.add("large full breasts pressed together");
        phrases.add("deep shadow groove between breasts");
        // 168: 1패스에 실제로 있는 레이스 브라·검정 트림만 상속한다.
        // 167은 pass2에서 둘 다 사라져 넥라인이 민무늬로 닫혔다.
        if (lower.contains("lace bra")) {
            phrases.add("narrow lace edge only along neckline");
        } else if (hasLaceEdge(lower)) {
            phrases.add("narrow lace edge only along neckline");
        }
        // 171: 1패스 문구는 "trim lines"라 stripe 검사에 안 걸려
        // pass2에서 트림이 사라졌다. 두 표기 모두 상속한다.
        if (lower.contains("stripe") || lower.contains("trim lines")) {
            phrases.add("two black trim lines on placket");
        }
        if (lower.contains("three black stripes")) {
            phrases.add("cuffs, three black stripes, gray gaps");
        }
        phrases.add("soft natural skin");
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

    /** 추정 토큰(문자수/4.3). 실제 CLIP 토크나이저가 아닌 예산 가드용. */
    public static int estimateTokens(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return Math.max(1, Math.round(s.trim().length() / 4.3f));
    }

    /**
     * AdultOutfitIntent.LOWER_GUARD_NEG와 같은 문자열. 순수 하네스가
     * 이 파일만 컴파일할 수 있게 복사해 둔다(바뀌면 같이 바꿀 것).
     */
    public static final String P2_LOWER_GUARD_NEG =
            "transparent lower body, sheer skirt, sheer pants, "
                    + "see-through lower body, exposed genitals";

    /**
     * 참고 깊은V pass2 네거티브(추정 71토큰 예산, 1패스와 통일).
     * 164 피클 처방: exposed nipples와 하반신 가드를 맨 앞에 예약해
     * 예산 절단으로 빠지는 일이 없게 하고, 나머지를 우선순위 순으로
     * 예산 안에서만 붙인다.
     * 176: 옛 조립은 긴 구 단위라 예산을 넘으면 구 전체가 빠져
     * all-black/pinstripes/dress/sleeveless/exposed bra가 실제로는
     * 하나도 안 들어갔다(175 p2negTok≈74인데 검은 브라형 상의).
     * 짧은 구로 쪼개 우선순위대로 채우고, striped fabric은
     * positive three black stripes와 충돌해 뺀다(피클 비차단).
     */
    public static String negative(String firstPrompt) {
        String lower = low(firstPrompt);
        boolean shortSleeves = "short".equals(sleeveKind(lower));
        String color = garmentColor(lower);
        boolean gray = isGrayFamily(color);
        java.util.List<String> phrases = new java.util.ArrayList<>();
        // 앞단 예약: 과노출·하반신 가드는 어떤 예산에서도 빠지지 않는다.
        phrases.add("exposed nipples");
        phrases.add(P2_LOWER_GUARD_NEG);
        // 175/176: 상의 시스루·레이스 소매·검은 브라 차단.
        phrases.add("sheer top, lace top, lace sleeves");
        phrases.add("black bra, sleeveless");
        // 171: 가슴골 반대 방향을 색 방향보다 앞에 둔다.
        phrases.add("high neckline, flat chest");
        phrases.add("off-shoulder");
        if (gray) {
            phrases.add("white shirt");
            phrases.add("all-black shirt, black sleeves");
            phrases.add("pinstripes, dress");
        }
        if (shortSleeves) phrases.add("long sleeves");
        phrases.add("turtleneck, modest");
        if (!hasLaceEdge(lower)) phrases.add("sheer, see-through");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < phrases.size(); i++) {
            String phrase = phrases.get(i);
            if (phrase.isEmpty()) continue;
            String candidate = out.length() == 0
                    ? phrase : out + ", " + phrase;
            // 앞단 예약 두 구(exposed nipples·하반신 가드)는 예산과
            // 무관하게 반드시 포함한다.
            if (i >= 2 && estimateTokens(candidate) > 71) continue;
            out.setLength(0);
            out.append(candidate);
        }
        return out.toString();
    }
}
