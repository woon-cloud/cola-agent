package kr.personalagent.app;

import java.util.Locale;

/**
 * 163: 참고옷 재그리기 구조 수정.
 *
 * 154~162 실기기에서 프롬프트·마스크·강도를 바꿔도 원본 검은 긴소매가
 * 반복 복원됐다. 인페인팅 모델은 init 이미지 자체를 조건으로 받으므로,
 * 마스크 안 원본 픽셀(검은 옷)이 조건에 그대로 실리면 프롬프트보다
 * 원본 복원이 이긴다. 그래서 참고 모드에서는 네이티브 호출 전에
 * 마스크 안쪽 init 픽셀을 목표 옷 색으로 중화해 원본 옷 정보를 지운다.
 * 마스크 밖(얼굴·배경·손·컵)은 건드리지 않는다.
 *
 * 또 생성 뒤 마스크 안 변화량(genΔ)을 재서, 거의 안 바뀌었으면
 * 한 번만 더 강하게(강도 1.0·CFG 상향·스텝 추가) 재시도한다.
 * 순수 로직만 둬서 합성 하네스가 실제 코드를 실행할 수 있다.
 */
public final class RefRepaint {
    private RefRepaint() {
    }

    /** 마스크 안 평균 변화량이 이보다 작으면 "거의 안 바뀐 판"으로 본다. */
    public static final double RETRY_DELTA_THRESHOLD = 18.0;
    /** 재시도 CFG. 1차 8.5에서 프롬프트 쪽으로 더 민다. */
    public static final float RETRY_CFG = 10.0f;
    /** 재시도 추가 스텝. */
    public static final int RETRY_EXTRA_STEPS = 8;

    /**
     * 프롬프트 옷 색 → 중화 채움색(RGB packed). 색을 못 찾으면 중간 회색.
     * 164: 163 실기기에서 회색 참고 셔츠가 흰 긴소매 셔츠로 밀렸다.
     * 인페인팅은 init 채움색보다 밝게 재생성하는 경향이 있어(밝은 조명·
     * 흰 셔츠 사전), 회색 가족 채움은 목표 명도보다 한 단계 어둡게 보상한다
     * (medium 158→122, dark 96→78, light 178→150, charcoal 110→88,
     * gray 150→118). 프롬프트 색 단어는 그대로라 모델이 목표 색을 읽고,
     * init 조건만 어두운 쪽에서 출발해 흰색화를 상쇄한다. 다른 색은
     * 흰색화 실측이 없어 건드리지 않는다.
     */
    public static int fillColorFor(String prompt) {
        String color = RefDeepVPass.garmentColor(
                prompt == null ? "" : prompt.toLowerCase(Locale.ROOT));
        switch (color) {
            case "light gray": return rgb(150, 154, 158);
            case "dark gray": return rgb(78, 82, 86);
            case "medium gray": return rgb(122, 126, 130);
            case "charcoal": return rgb(88, 92, 96);
            case "gray": return rgb(118, 122, 126);
            case "black": return rgb(42, 42, 46);
            case "white": return rgb(232, 232, 230);
            case "ivory": case "cream": return rgb(238, 230, 214);
            case "beige": return rgb(214, 196, 172);
            case "navy": case "navy blue": return rgb(38, 48, 84);
            case "light blue": return rgb(158, 196, 228);
            case "blue": return rgb(70, 110, 180);
            case "red": return rgb(178, 52, 52);
            case "pink": return rgb(238, 178, 196);
            case "green": return rgb(84, 138, 92);
            case "brown": return rgb(128, 92, 66);
            case "yellow": return rgb(238, 210, 110);
            case "purple": return rgb(128, 92, 168);
            case "orange": return rgb(232, 138, 70);
            default: return rgb(124, 124, 124); // 색 미상도 밝은 단색은 흰색화 위험이라 어둡게
        }
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * 164 피클 처방: 피부처럼 보이는 픽셀 판정(순수 함수, 하네스 검증용).
     * sampleSkin의 피부 근사와 같은 기준을 쓴다: r>g>b, 붉은기 적당,
     * 너무 어둡거나(머리카락) 너무 밝은(배경·흰 옷) 픽셀 제외.
     * 회색·검정·흰색 옷은 r≈g≈b라 걸리지 않는다.
     */
    public static boolean isSkinLike(int r, int g, int b) {
        if (r < 90 || r > 252 || r <= g || g <= b) return false;
        if (r - b < 15 || r - b > 95 || r - g > 55) return false;
        return true;
    }

    public static boolean isSkinLikePixel(int pixel) {
        return isSkinLike((pixel >> 16) & 0xFF, (pixel >> 8) & 0xFF, pixel & 0xFF);
    }

    /**
     * 164 피클 처방: 단색 채움 대신 원본 휘도를 압축 보존하는 tint.
     * 목표색 채널 비율(색 방향)은 그대로 두고, 밝기만 원본 휘도에 따라
     * 0.82~1.18배로 흔들어 옷 주름·명암이 init 조건에 남게 한다.
     * 원본 휘도를 1:1로 보존하면 검은 긴소매(휘도~30)가 검은 덩어리
     * 그대로 조건에 실려 복원되므로, 범위를 압축하는 것이 핵심이다.
     * 원본이 밝을수록 결과도 밝아지는 단조성은 유지한다.
     */
    public static int tintPreservingLuminance(int originalPixel, int targetColor) {
        int lum = ((((originalPixel >> 16) & 0xFF) * 77
                + ((originalPixel >> 8) & 0xFF) * 151
                + (originalPixel & 0xFF) * 28) >> 8);
        float factor = 0.82f + 0.36f * (lum / 255f);
        int r = Math.min(255, Math.round(((targetColor >> 16) & 0xFF) * factor));
        int g = Math.min(255, Math.round(((targetColor >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round((targetColor & 0xFF) * factor));
        return rgb(r, g, b);
    }

    /**
     * init 픽셀 배열에서 마스크(최대 채널>32) 안쪽을 중화한다.
     * 164 피클 처방: 피부처럼 보이는 픽셀은 원래 피부로 보고 덮지 않고,
     * 옷 픽셀은 단색이 아니라 휘도 압축 tint로 물들인다.
     * 바꾼(tint한) 픽셀 수를 돌려준다. 배열 길이가 다르면 아무것도 하지 않는다.
     */
    public static long neutralize(int[] initPx, int[] maskPx, int fillColor) {
        if (initPx == null || maskPx == null || initPx.length != maskPx.length) return 0;
        long changed = 0;
        for (int i = 0; i < initPx.length; i++) {
            int v = Math.max((maskPx[i] >> 16) & 0xFF,
                    Math.max((maskPx[i] >> 8) & 0xFF, maskPx[i] & 0xFF));
            if (v > 32) {
                if (isSkinLikePixel(initPx[i])) continue; // 원래 피부 유지
                initPx[i] = tintPreservingLuminance(initPx[i], fillColor);
                changed++;
            }
        }
        return changed;
    }

    /** 마스크 안 |생성-원본| 채널 평균. 마스크가 비면 -1. */
    public static double maskDelta(int[] srcPx, int[] genPx, int[] maskPx) {
        if (srcPx == null || genPx == null || maskPx == null
                || srcPx.length != genPx.length || srcPx.length != maskPx.length) {
            return -1;
        }
        double sum = 0;
        long n = 0;
        for (int i = 0; i < srcPx.length; i++) {
            int v = Math.max((maskPx[i] >> 16) & 0xFF,
                    Math.max((maskPx[i] >> 8) & 0xFF, maskPx[i] & 0xFF));
            if (v <= 32) continue;
            sum += (Math.abs(((genPx[i] >> 16) & 0xFF) - ((srcPx[i] >> 16) & 0xFF))
                    + Math.abs(((genPx[i] >> 8) & 0xFF) - ((srcPx[i] >> 8) & 0xFF))
                    + Math.abs((genPx[i] & 0xFF) - (srcPx[i] & 0xFF))) / 3.0;
            n++;
        }
        return n == 0 ? -1 : sum / n;
    }

    /** 참고 모드에서 변화량이 문턱 미만이면 재시도한다. 측정 실패(-1)는 재시도 안 함. */
    public static boolean shouldRetry(boolean referenceAsIs, double delta) {
        return referenceAsIs && delta >= 0 && delta < RETRY_DELTA_THRESHOLD;
    }

    /** 피부톤 샘플 실패 시 기본값. 중간 밝기 따뜻한 피부톤 근사. */
    public static final int DEFAULT_SKIN = 0xFF000000 | (222 << 16) | (184 << 8) | 158;

    private static boolean maskOpen(int pixel) {
        return Math.max((pixel >> 16) & 0xFF,
                Math.max((pixel >> 8) & 0xFF, pixel & 0xFF)) > 32;
    }

    /**
     * init에서 목·턱 옆 피부톤을 샘플한다. 반환 {packedColor, 샘플수}.
     * 기하는 init 좌표계 정규화값(cx, jawY, faceW=얼굴폭/너비).
     * 턱 위 양옆 띠에서 피부처럼 보이는 픽셀만 모아 채널별 중앙값을 쓴다
     * (머리카락·배경·옷이 섞여도 중앙값이 버틴다). 샘플이 20개 미만이면
     * DEFAULT_SKIN과 샘플수(진단에서 기본값 사용을 구분)를 돌려준다.
     * 마스크 안 픽셀은 원본 옷일 수 있어 제외한다.
     */
    public static int[] sampleSkin(int[] initPx, int[] maskPx, int w, int h,
                                   float cx, float jawY, float faceW) {
        if (initPx == null || maskPx == null || w <= 0 || h <= 0
                || initPx.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f) {
            return new int[]{DEFAULT_SKIN, 0};
        }
        float faceH = faceW * w / (float) h; // 세로 정규화 단위의 얼굴폭
        java.util.List<Integer> rs = new java.util.ArrayList<>();
        java.util.List<Integer> gs = new java.util.ArrayList<>();
        java.util.List<Integer> bs = new java.util.ArrayList<>();
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < jawY - 0.42f * faceH || ny > jawY - 0.02f * faceH) continue;
            for (int x = 0; x < w; x++) {
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - cx);
                if (adx < 0.10f * faceW || adx > 0.55f * faceW) continue;
                int i = y * w + x;
                if (maskOpen(maskPx[i])) continue;
                int r = (initPx[i] >> 16) & 0xFF;
                int g = (initPx[i] >> 8) & 0xFF;
                int b = initPx[i] & 0xFF;
                if (!isSkinLike(r, g, b)) continue;
                rs.add(r); gs.add(g); bs.add(b);
            }
        }
        if (rs.size() < 20) return new int[]{DEFAULT_SKIN, rs.size()};
        return new int[]{rgb(median(rs), median(gs), median(bs)), rs.size()};
    }

    private static int median(java.util.List<Integer> values) {
        java.util.Collections.sort(values);
        return values.get(values.size() / 2);
    }

    /**
     * 164 init 레이아웃 스캐폴드: 참고 모드 1패스 중화 때 단색 덩어리 대신
     * 거친 목표 레이아웃을 init 조건으로 칠한다.
     * 163 실패 구조: 마스크가 원본 긴소매 실루엣을 열고 init 단색 중화가
     * 그 긴소매 모양 덩어리를 조건으로 줘서, 프롬프트가 반소매여도
     * 긴소매 셔츠가 재생성됐다. 스캐폴드는 마스크 안에서
     *  ① 옷 영역 = 옷색(어둡게 보상된 채움색)
     *  ② deepV면 V 쐐기 = 피부톤 (가슴골 자리 선점)
     *  ③ 반소매면 어깨 캡 아래 바깥 띠(전완 튜브) = 피부톤 (맨팔 선점)
     *  ④ 버튼 셔츠면 V 꼭짓점 아래 중앙 플래킷 세로선 = 어두운 선
     *     (163 단추 양쪽 기둥 중복 방지: 단추 열은 중앙 한 줄만)
     * 을 칠해 모델이 레이아웃을 따라가게 한다. 마스크 밖은 건드리지 않는다.
     *
     * 기하는 init 좌표계 정규화값이다: cx=몸 중심x, jawY=턱 y,
     * faceW=얼굴폭(너비 비율). 세로 거리는 faceW*w/h로 환산해
     * 비정사각 캔버스에서도 물리 비율을 지킨다.
     * 164 피클 처방: 어느 구역이든 피부처럼 보이는 원본 픽셀은 덮지
     * 않는다(원래 피부 유지). V/전완 구역에서는 그 픽셀이 이미 피부라
     * 선점 목적이 그대로 달성되고, 옷 구역의 맨살(목·가슴·팔)도
     * 옷색으로 지워지지 않는다. 옷 픽셀은 단색이 아니라 휘도 압축
     * tint, V/전완의 비피부 픽셀은 피부톤 tint로 칠한다.
     * 반환 {바꾼 픽셀, V피부 칠한 픽셀, 전완피부 칠한 픽셀, 플래킷 픽셀,
     *       피부 유지 픽셀, 옷 tint 픽셀}.
     * 입력이 어긋나면 전부 0(호출측이 중화로 폴백).
     */
    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt) {
        long[] counts = new long[6];
        if (initPx == null || maskPx == null || w <= 0 || h <= 0
                || initPx.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f
                || cx < 0f || cx > 1f || jawY < -0.30f || jawY > 0.95f) {
            return counts;
        }
        float faceH = faceW * w / (float) h;
        // V 쐐기: 턱에서 시작해 아래로 좁아지는 삼각형. 상단 반폭
        // 0.28×얼굴폭(칼라 안쪽), 깊이 1.0×얼굴폭(깊은 V 꼭짓점).
        float vTop = jawY + 0.02f * faceH;
        float vApex = jawY + 1.00f * faceH;
        float vHalfTop = 0.28f * faceW;
        // 전완 띠: 어깨 캡(턱+0.55×얼굴폭) 아래, 중심에서 1.05×얼굴폭
        // 바깥부터 피부. 아래로 갈수록 팔이 몸쪽으로 모이는 자세를 감안해
        // 경계를 0.70×얼굴폭까지 서서히 좁힌다(허리 옆 맨팔 자리).
        // 몸통 중앙은 경계 안이라 옷색으로 남는다.
        float forearmTop = jawY + 0.55f * faceH;
        // 플래킷: V 꼭짓점 조금 위부터 마스크 아래 끝까지 중앙 세로선.
        float placketTop = vApex - 0.06f * faceH;
        float placketHalfPx = Math.max(1.0f, w * 0.0035f);
        int placketColor = darken(clothColor, 0.55f);
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!maskOpen(maskPx[i])) continue;
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - cx);
                // 피부 픽셀 불변: 구역과 무관하게 원래 피부를 유지한다.
                if (isSkinLikePixel(initPx[i])) { counts[4]++; continue; }
                int paint = tintPreservingLuminance(initPx[i], clothColor);
                int zone = 0;
                if (shortSleeves && ny > forearmTop) {
                    float t = Math.min(1f, (ny - forearmTop) / (0.90f * faceH));
                    float outer = faceW * (1.05f - 0.35f * t);
                    if (adx > outer) {
                        paint = tintPreservingLuminance(initPx[i], skinColor);
                        zone = 2;
                    }
                }
                if (deepV && ny >= vTop && ny <= vApex) {
                    float t = (ny - vTop) / Math.max(0.0001f, vApex - vTop);
                    if (adx <= vHalfTop * (1f - t)) {
                        paint = tintPreservingLuminance(initPx[i], skinColor);
                        zone = 1;
                    }
                }
                if (buttonShirt && ny >= placketTop
                        && Math.abs(x + 0.5f - cx * w) <= placketHalfPx) {
                    paint = placketColor; zone = 3;
                }
                initPx[i] = paint;
                counts[0]++;
                if (zone > 0) counts[zone]++;
                else counts[5]++;
            }
        }
        return counts;
    }

    private static int darken(int color, float factor) {
        int r = Math.round(((color >> 16) & 0xFF) * factor);
        int g = Math.round(((color >> 8) & 0xFF) * factor);
        int b = Math.round((color & 0xFF) * factor);
        return rgb(r, g, b);
    }
}
