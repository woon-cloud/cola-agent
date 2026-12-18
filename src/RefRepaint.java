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
    // 180: 179 finish 과칠(트림6524·단추2510·소매줄5330) 바코드화.
    // 보이되 옷에 인쇄된 것처럼 자연스럽게 강도·두께를 낮춘다.
    public static final float FINISH180_TRIM_ALPHA = 0.30f;
    public static final float FINISH180_CUFF_ALPHA = 0.42f;
    public static final float FINISH180_CUFF_GEOM_ALPHA = 0.28f;
    public static final float FINISH180_BUTTON_ALPHA = 0.65f;
    public static final int FINISH180_LACE_WIDTH = 2;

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
     * 164: 163 흰 셔츠 실패로 회색 채움을 어둡게 보상했다.
     * 168: 167 실기기에서 그 보상이 과했다. dark gray 채움 #4E5256
     * (휘도 약 80)에 휘도 tint 하한 0.82가 겹치면 휘도 64대까지 내려가
     * 검정으로 읽혔고, 원본 밝은 자리만 회색으로 남아 검정/회색 혼합이
     * 됐다(chestDark%=82.9). 새 실사 인페인팅 모델에서는 흰색화보다
     * 검정화가 문제라 회색 가족 채움을 목표 명도 쪽으로 되돌린다
     * (dark 78→96, medium 122→132, gray 118→128, light 150→160,
     * charcoal 88→92). 프롬프트·네거티브도 dark gray 하나로 맞춘다.
     */
    public static int fillColorFor(String prompt) {
        String color = RefDeepVPass.garmentColor(
                prompt == null ? "" : prompt.toLowerCase(Locale.ROOT));
        switch (color) {
            // 172: 171 결과 색은 밝았으므로 light 채움은 172→164로
            // 낮춰 흰셔츠화를 막고, dark 채움은 96→112로 올려
            // 색 상향이 안 걸린 판도 남색/검회색으로 떨어지지 않게 한다.
            // 173: 172에서 light gray 반복+채움164가 흰 셔츠를 만들었다.
            // 프롬프트는 gray로 낮추고 채움도 148로 내린다.
            case "light gray": return rgb(148, 152, 156);
            case "dark gray": return rgb(112, 116, 120);
            case "medium gray": return rgb(132, 136, 140);
            case "charcoal": return rgb(92, 96, 100);
            case "gray": return rgb(128, 132, 136);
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
     * 168델타 P0②: 마스크 상단 곡선. 턱선 가로 직선이 목 아래 사각
     * 경계를 만들었다. 상단은 목·어깨 피부 경계를 따라 중심(목)에서
     * jaw+0.015, 어깨 쪽(|dx|>=0.95 얼굴폭)에서 jaw+0.060으로
     * 내려가는 곡선이다. 항상 jawY보다 아래라 maskTop>=jawY이고
     * 얼굴(faceInMask=0)은 열리지 않는다. 반환은 세로 정규화 y.
     */
    public static float neckMaskTopY(float jawY, float adxFaceW) {
        float t = smoothstep(0.25f, 0.95f, Math.abs(adxFaceW));
        return jawY + 0.015f + 0.045f * t;
    }

    /** 곡선 상단 아래인지. 옷 실루엣 픽셀은 호출측이 예외로 둔다. */
    public static boolean belowNeckCurve(float ny, float jawY, float adxFaceW) {
        return ny >= neckMaskTopY(jawY, adxFaceW);
    }

    /**
     * 168델타 P0①: 전완존 피부 칠 허용 판정. 옷 마스크가 있으면
     * 옷 실루엣 안쪽만 칠한다(배경 칠함 방지). 옷 마스크가 없으면
     * 원본이 옷처럼 보일 때만(어둡고 초록 배경·피부가 아님) 칠한다.
     */
    public static boolean forearmPaintAllowed(int originalPixel,
                                              boolean clothesOpen,
                                              boolean hasClothesMask) {
        if (hasClothesMask) return clothesOpen;
        if (isSkinLikePixel(originalPixel)) return false;
        int r = (originalPixel >> 16) & 0xFF;
        int g = (originalPixel >> 8) & 0xFF;
        int b = originalPixel & 0xFF;
        if (g > r + 15 && g > b + 10) return false; // 초록 배경
        int lum = (r * 77 + g * 151 + b * 28) >> 8;
        return lum < 200; // 밝은 배경·벽은 전완 피부로 칠하지 않는다
    }

    /**
     * 168델타 P2⑥: 네이티브 스레드 A/B. 기본 6 유지 근거: 167 실기기
     * 1076초 완주가 6스레드 기록이고, 더 늘리면 발열·메모리 대역폭
     * 경합만 늘 수 있어 실측 없이 기본을 바꾸지 않는다. 설정값
     * image_native_threads가 4/6/8이면 그 값을, 아니면 기본 6을 쓴다.
     */
    public static final int NATIVE_THREADS_DEFAULT = 6;
    public static int nativeThreadsForPref(int pref) {
        return (pref == 4 || pref == 6 || pref == 8)
                ? pref : NATIVE_THREADS_DEFAULT;
    }

    /** 168델타 P2⑥: 크기별 스텝초 기록 키. 패스(크기)를 섞지 않는다. */
    public static String stepSecondsKey(int size) {
        return "image_step_sec_" + size;
    }

    /** 실제 실행 스텝 근사: 네이티브 총스텝이 있으면 그 값, 없으면 요청×강도. */
    public static int effectiveSteps(int requestedSteps, float strength,
                                     int nativeTotal) {
        if (nativeTotal > 0) return nativeTotal;
        return Math.max(1, Math.round(requestedSteps
                * Math.max(0.05f, Math.min(1f, strength))));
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

    /** 183: V 하단 끝이 뾰족하게 깨졌다(182). 직선 삼각형과
     *  타원 곡선을 섞어 끝을 둥글게 만든다. t=0 상단, t=1 꼭짓점. */
    public static float vHalf183(float vHalfTop, float t) {
        float tt = Math.max(0f, Math.min(1f, t));
        float ellipse = (float) Math.sqrt(Math.max(0f, 1f - tt * tt));
        return vHalfTop * (0.35f * (1f - tt) + 0.65f * ellipse); // 185 V 끝 더 둥글게
    }

    /**
     * 168: 옷 구역 전용 압축 tint. 167 검정/회색 혼합의 메커니즘은
     * tintPreservingLuminance의 0.82~1.18 폭이 원본 휘도 지도(검은
     * 원본 옷 자리=어둡게, 밝은 배경·피부 자리=밝게)를 그대로 옷 색
     * 얼룩으로 옮긴 것이다. 옷 색은 한 가지로 통일돼야 하므로 배율을
     * 0.94~1.06으로 좁혀 주름 명암만 살짝 남기고 색 얼룩을 없앤다.
     */
    public static int tintCompressed(int originalPixel, int targetColor) {
        int lum = ((((originalPixel >> 16) & 0xFF) * 77
                + ((originalPixel >> 8) & 0xFF) * 151
                + (originalPixel & 0xFF) * 28) >> 8);
        float factor = 0.94f + 0.12f * (lum / 255f);
        int r = Math.min(255, Math.round(((targetColor >> 16) & 0xFF) * factor));
        int g = Math.min(255, Math.round(((targetColor >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round((targetColor & 0xFF) * factor));
        return rgb(r, g, b);
    }

    /**
     * 200: scaffold 옷 영역 전용 질감 tint. 198 실기기에서 scaffoldFill
     * 평탄 비율이 18.7→79.9%로 뛰어 압축 tint(0.94~1.06)가 init을
     * 거의 단색으로 만드는 것이 평면 패치의 주범으로 좁혀졌다.
     * 원본 절대 휘도를 옮기면 검은 원본 옷 자리가 다시 어두워지므로,
     * 국소 고역통과(픽셀 휘도-주변 평균 휘도)만 목표색에 얹는다.
     * 큰 색 영역은 평균에 흡수돼 사라지고 주름·명암 질감만 남는다.
     * 배율은 ±25%로 상한을 둔다.
     */
    public static int tintWithLocalTexture(int targetColor, int highPass) {
        int hp = Math.max(-72, Math.min(72, highPass));
        float factor = 1.0f + hp / 288.0f;
        int r = Math.min(255, Math.round(((targetColor >> 16) & 0xFF) * factor));
        int g = Math.min(255, Math.round(((targetColor >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round((targetColor & 0xFF) * factor));
        return rgb(r, g, b);
    }

    private static int lum200(int pixel) {
        return ((((pixel >> 16) & 0xFF) * 77
                + ((pixel >> 8) & 0xFF) * 151
                + (pixel & 0xFF) * 28) >> 8);
    }

    /** 200: 휘도 고역통과 맵(적분영상 박스 블러 차감). 실패하면 null. */
    public static int[] highPassLuminance(int[] px, int w, int h) {
        if (px == null || w <= 0 || h <= 0 || px.length != w * h) return null;
        int radius = Math.max(4, Math.min(12, w / 56));
        long[] integral = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            for (int x = 0; x < w; x++) {
                rowSum += lum200(px[y * w + x]);
                integral[(y + 1) * (w + 1) + x + 1] =
                        integral[y * (w + 1) + x + 1] + rowSum;
            }
        }
        int[] hp = new int[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - radius), y1 = Math.min(h, y + radius + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - radius), x1 = Math.min(w, x + radius + 1);
                long sum = integral[y1 * (w + 1) + x1]
                        - integral[y0 * (w + 1) + x1]
                        - integral[y1 * (w + 1) + x0]
                        + integral[y0 * (w + 1) + x0];
                int mean = (int) (sum / Math.max(1, (x1 - x0) * (y1 - y0)));
                hp[y * w + x] = lum200(px[y * w + x]) - mean;
            }
        }
        return hp;
    }

    /**
     * 168: V 피부 음영. 평평한 피부색 삼각형만 칠하면 모델이 가슴골
     * 그림자를 발명해야 해서 167 cleavDip=0.36(중심이 양옆보다 밝음)이
     * 됐다. 중심선에 좁고 부드러운 그림자 골을 미리 칠하고 양옆을
     * 살짝 밝게 해, init 조건 자체가 "중앙으로 모인 골" 모양을 갖게 한다.
     * t는 V 상단 0→꼭짓점 1, u는 중심 0→가장자리 1이다.
     * 골 그림자는 아래쪽(t가 클수록)에서 진해진다.
     */
    public static int cleavageSkinColor(int skinColor, float t, float u) {
        float tt = Math.max(0f, Math.min(1f, t));
        float uu = Math.max(0f, Math.min(1f, u));
        float groove = (float) Math.exp(-(uu * uu) / (2f * 0.16f * 0.16f));
        float factor = 1.04f - 0.38f * groove * (0.35f + 0.65f * tt);
        int r = Math.min(255, Math.round(((skinColor >> 16) & 0xFF) * factor));
        int g = Math.min(255, Math.round(((skinColor >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round((skinColor & 0xFF) * factor));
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
                // 168: 옷 색 얼룩 방지 압축 tint(위 tintCompressed 주석).
                initPx[i] = tintCompressed(initPx[i], fillColor);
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
     *  ① 옷 영역 = 옷색(168 압축 tint로 한 가지 색 통일)
     *  ② deepV면 V 쐐기 = 피부톤+중심 골 음영 (가슴골 자리 선점)
     *  ③ 반소매면 어깨 캡 아래 바깥 띠(전완 튜브) = 피부톤 (맨팔 선점)
     *  ④ 버튼 셔츠면 V 꼭짓점 아래 중앙 플래킷 세로선 = 어두운 선
     *     (단추 열은 중앙 한 줄만)
     *  ⑤ 168: 참고 신호가 있으면 플래킷 양쪽 검정 이중 트림선과
     *     흰 단추 점을 init에 미리 칠한다. 토큰만으로는 167에서
     *     stripeTok=0으로 트림이 통째로 사라졌고, init 레이아웃에
     *     선이 있어야 모델이 그 자리를 따라 그린다.
     * 마스크 밖은 건드리지 않는다. 피부처럼 보이는 원본 픽셀은 덮지
     * 않는다(원래 피부 유지).
     * 반환 {바꾼 픽셀, V피부, 전완피부, 플래킷/트림/단추, 피부 유지, 옷 tint,
     * 전완차단(배경이라 안 칠함)}.
     * 입력이 어긋나면 전부 0(호출측이 중화로 폴백).
     */
    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt) {
        return scaffold(initPx, maskPx, w, h, clothColor, skinColor,
                cx, jawY, faceW, shortSleeves, deepV, buttonShirt,
                false, false, false);
    }

    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt, boolean stripeTrim,
                                  boolean whiteButtons, boolean laceBra) {
        return scaffold(initPx, maskPx, w, h, clothColor, skinColor,
                cx, jawY, faceW, shortSleeves, deepV, buttonShirt,
                stripeTrim, whiteButtons, laceBra, null, false);
    }

    /**
     * 168델타: clothesPx(옷 마스크, init와 같은 크기)가 있으면 전완존
     * 피부 칠을 옷 실루엣 안쪽으로 제한하고, vWide면 V 쐐기를 넓힌다
     * (pass2 에스컬레이션·pass2 스캐폴드 공용).
     */
    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt, boolean stripeTrim,
                                  boolean whiteButtons, boolean laceBra,
                                  int[] clothesPx, boolean vWide) {
        return scaffold(initPx, maskPx, w, h, clothColor, skinColor,
                cx, jawY, faceW, shortSleeves, deepV, buttonShirt,
                stripeTrim, whiteButtons, laceBra, clothesPx, vWide, false);
    }

    /** 169: cuffStripes면 소매 끝 가로 검정 3줄을 init에 씨앗으로 칠한다. */
    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt, boolean stripeTrim,
                                  boolean whiteButtons, boolean laceBra,
                                  int[] clothesPx, boolean vWide,
                                  boolean cuffStripes) {
        return scaffold(initPx, maskPx, w, h, clothColor, skinColor,
                cx, jawY, faceW, shortSleeves, deepV, buttonShirt,
                stripeTrim, whiteButtons, laceBra, clothesPx, vWide,
                cuffStripes, false);
    }

    /** 181: fallback 구도에서는 V 쐐기를 좁고 얕게 심는다.
     *  180은 scaffoldFill64%인 추정 구도에서 넓은 V 씨앗+강한
     *  pass2가 가슴 과노출·과열림(vOpen2.57)으로 이어졌다. */
    public static long[] scaffold(int[] initPx, int[] maskPx, int w, int h,
                                  int clothColor, int skinColor,
                                  float cx, float jawY, float faceW,
                                  boolean shortSleeves, boolean deepV,
                                  boolean buttonShirt, boolean stripeTrim,
                                  boolean whiteButtons, boolean laceBra,
                                  int[] clothesPx, boolean vWide,
                                  boolean cuffStripes, boolean fallback181) {
        long[] counts = new long[7];
        if (initPx == null || maskPx == null || w <= 0 || h <= 0
                || initPx.length != w * h || maskPx.length != w * h
                // 168델타: pass2 띠 크롭에서는 턱이 크롭 위쪽 밖(jawY 음수)
                // 일 수 있고 얼굴폭이 크롭의 80%를 넘을 수도 있다. 종전
                // 범위면 큰 사진에서 스캐폴드가 통째로 폴백으로 떨어졌다.
                || faceW <= 0.02f || faceW > 0.95f
                || cx < -0.20f || cx > 1.20f || jawY < -0.60f || jawY > 0.95f) {
            return counts;
        }
        float faceH = faceW * w / (float) h;
        // 168 V 쐐기 확대: 167 V피부 5.0%·chestDark 82.9%로 쐐기가
        // 좁고 얕아 닫힌 셔츠로 재생성됐다. 상단 반폭 0.28→0.34×얼굴폭,
        // 깊이 1.00→1.15×얼굴폭. 마스크 안쪽만 칠하므로 얼굴·머리
        // 보호는 마스크 쪽(168 hair 보호)이 맡는다.
        float vTop = jawY + 0.02f * faceH;
        float vApex = jawY + (fallback181 ? 0.85f
                : vWide ? 1.30f : deepV ? 1.15f : 1.00f) * faceH;
        float vHalfTop = (fallback181 ? 0.26f
                : vWide ? 0.38f : 0.34f) * faceW;
        boolean hasClothes = clothesPx != null && clothesPx.length == w * h;
        // 176: 전완 피부존이 jaw+0.55×얼굴높이부터 시작해 상완까지
        // 피부로 칠했고, 그 위 소매 캡은 마스크 밖이라 검은 레이스
        // 소매가 남았다(175). 반소매 끝(약 jaw+0.95) 아래부터만
        // 피부로 칠해 회색 소매 구간을 먼저 확보한다.
        float forearmTop = jawY + 0.95f * faceH;
        float placketTop = vApex - 0.06f * faceH;
        float placketHalfPx = Math.max(1.0f, w * 0.0035f);
        int placketColor = darken(clothColor, 0.55f);
        // 168 이중 트림선: 플래킷 양쪽 ±0.055·±0.090 얼굴폭, 검정.
        float trimOff1 = 0.070f * faceW * w; // 171 참고 트림 간격
        float trimOff2 = 0.112f * faceW * w;
        // 172: 얇은 씨앗은 강도 98% 생성에서 씻겨 목선 조각만 남았다.
        float trimHalfPx = Math.max(2.0f, w * 0.0075f);
        int trimColor = rgb(24, 24, 28);
        // 168 흰 단추 점: 꼭짓점 아래 중앙, 0.20×얼굴폭 간격.
        // 172: 지름 8px 점은 검정 단추로 재생성됐다. 반경을 키운다.
        float buttonStep = 0.20f * faceH;
        float buttonRPx = Math.max(3.0f, w * 0.013f);
        int buttonColor = rgb(238, 238, 235);
        int laceColor = rgb(205, 200, 205); // 169: 참고 레이스는 밝은색
        // 200: 옷 영역 질감용 고역통과 맵(칠하기 전 원본 기준).
        int[] highPass200 = highPassLuminance(initPx, w, h);
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!maskOpen(maskPx[i])) continue;
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - cx);
                float adxPx = Math.abs(x + 0.5f - cx * w);
                // 171: V 쐐기 안 피부는 보존하지 않고 골 음영을 다시
                // 칠한다. 170 pass2는 이미 열린 평평한 피부 V를 보존해
                // 중앙 음영 씨앗이 아예 안 들어갔고 골이 안 생겼다.
                boolean inV = deepV && ny >= vTop && ny <= vApex
                        && belowNeckCurve(ny, jawY, adx / faceW)
                        && adx <= vHalf183(vHalfTop, (ny - vTop)
                                / Math.max(0.0001f, vApex - vTop));
                boolean skinOrig = isSkinLikePixel(initPx[i]);
                // 목·얼굴 쪽 피부만 보존한다. 몸통 중앙 아래 피부는
                // 셔츠 밑단 자리라 옷으로 칠한다(크롭 씨앗 방지).
                // 182: fallback에서는 원본 피부(뻗은 팔·컵 든 손·목)를
                // 스캐폴드가 덮지 않는다. 180 팔짱은 생성 붕괴였다.
                if (skinOrig && !inV
                        && (fallback181 || ny < jawY + 0.35f * faceH)) {
                    counts[4]++; continue;
                }
                int paint = highPass200 != null
                        ? tintWithLocalTexture(clothColor, highPass200[i])
                        : tintCompressed(initPx[i], clothColor);
                int zone = 0;
                // 170: 전완 피부존이 아래로 갈수록 안쪽으로 좁아져
                // 허리·배까지 피부로 칠해 크롭탑을 씨앗으로 만들었다
                // (169 베이지 크롭·배 노출). 전완은 소매 아래 구간만,
                // 몸통 중앙(adx<=0.88얼굴폭)은 끝까지 옷으로 둔다.
                // 182: fallback에서는 전완 피부존을 칠하지 않는다.
                if (!fallback181 && shortSleeves && ny > forearmTop
                        && ny < jawY + 1.95f * faceH) {
                    float t = Math.min(1f, (ny - forearmTop) / (0.60f * faceH));
                    float outer = faceW * Math.max(0.88f, 1.05f - 0.17f * t);
                    if (adx > outer) {
                        // 168델타 P0①: 전완 피부는 옷 실루엣 안쪽만.
                        // 배경 픽셀은 칠하지 않고 원본 그대로 둔다.
                        boolean clothesOpen = hasClothes
                                && maskOpen(clothesPx[i]);
                        if (!forearmPaintAllowed(initPx[i], clothesOpen,
                                hasClothes)) {
                            counts[6]++;
                            continue;
                        }
                        paint = tintCompressed(initPx[i], skinColor);
                        zone = 2;
                    }
                }
                // 168델타 P0②: V 피부 쐐기 상단도 목 곡선을 따른다.
                if (deepV && ny >= vTop && ny <= vApex
                        && belowNeckCurve(ny, jawY, adx / faceW)) {
                    float t = (ny - vTop) / Math.max(0.0001f, vApex - vTop);
                    float half = vHalf183(vHalfTop, t);
                    if (adx <= half) {
                        float u = half <= 0.0001f ? 1f : adx / half;
                        // 168: 평평한 피부 대신 중심 골 음영을 칠한다.
                        // 171: 원래 피부면 그 톤에 음영만 입힌다.
                        paint = cleavageSkinColor(
                                isSkinLikePixel(initPx[i]) ? initPx[i] : skinColor,
                                t, u);
                        zone = 1;
                        // 레이스 브라 가장자리: V 경계 안쪽 띠(171 폭 확대).
                        if (laceBra && u > 0.74f) paint = laceColor;
                    }
                }
                if (buttonShirt && ny >= placketTop) {
                    if (adxPx <= placketHalfPx) {
                        paint = placketColor; zone = 3;
                    }
                    if (stripeTrim && (Math.abs(adxPx - trimOff1) <= trimHalfPx
                            || Math.abs(adxPx - trimOff2) <= trimHalfPx)) {
                        paint = trimColor; zone = 3;
                    }
                    if (whiteButtons && adxPx <= buttonRPx) {
                        float rel = (ny - placketTop) / Math.max(0.0001f, buttonStep);
                        float frac = rel - (float) Math.floor(rel);
                        float dyPx = Math.min(frac, 1f - frac) * buttonStep * h;
                        if (dyPx <= buttonRPx) { paint = buttonColor; zone = 3; }
                    }
                }
                // 169 소매 끝 3줄 씨앗: 어깨 캡 아래 바깥 소매 구역에
                // 가로 검정 줄 3개를 칠한다. 토큰만으로는 168에서
                // 소매줄이 나오지 않았다.
                if (cuffStripes && zone == 0) {
                    // 171: 띠를 높이고 줄을 얇게(170 굵은 띠 1개로 합쳐짐).
                    // 176: 소매 끝 구간(jaw+0.68~0.95)으로 내리고,
                    // pass2 스캐폴드(shortSleeves=false)에서도 씨앗이
                    // 칠해지게 shortSleeves 조건을 뺐다.
                    float cuffTop = jawY + 0.68f * faceH;
                    float cuffBot = jawY + 0.95f * faceH;
                    float sleeveInner = faceW * 0.72f;
                    float sleeveOuter = faceW * 1.18f;
                    if (ny >= cuffTop && ny <= cuffBot
                            && adx >= sleeveInner && adx <= sleeveOuter) {
                        float rel = (ny - cuffTop)
                                / Math.max(0.0001f, cuffBot - cuffTop);
                        float band = rel * 3f;
                        float frac = band - (float) Math.floor(band);
                        if (frac < 0.30f) { paint = trimColor; zone = 3; }
                        else {
                            paint = highPass200 != null
                                    ? tintWithLocalTexture(clothColor,
                                            highPass200[i])
                                    : tintCompressed(initPx[i], clothColor);
                        }
                    }
                }
                if (skinOrig && zone == 0 && adx > 0.95f * faceW
                        && ny < jawY + 1.95f * faceH) {
                    counts[4]++; continue; // 옆쪽 원래 피부(팔) 보존
                }
                initPx[i] = paint;
                counts[0]++;
                if (zone > 0) counts[zone]++;
                else counts[5]++;
            }
        }
        return counts;
    }

    /**
     * 168 pass2 V 씨앗: 넥라인 띠 init에서 중앙 V 삼각형만 피부 음영으로
     * 칠한다. 164에서 pass2 중화를 끈 뒤로는 닫힌 셔츠 픽셀이 그대로
     * init 조건이라 강도 80%에서도 닫힌 셔츠가 재생성됐다(167
     * cleavDip=0.36·vOpen=0.51). 띠 전체를 중화하면 163처럼 칼라·단추가
     * 재생성되므로, V 삼각형 안쪽만 칠하고 띠의 나머지(칼라·플래킷·
     * 트림)는 1패스 결과를 조건으로 남긴다.
     * 기하는 init(크롭) 좌표계 정규화값이다. wide면 삼각형을 넓히고
     * 깊게 한다(지표 미달 재시도용). 칠한 픽셀 수를 돌려준다.
     * 피부처럼 보이는 픽셀은 원래 피부라 건드리지 않는다.
     */
    public static long seedCleavageV(int[] initPx, int w, int h, int skinColor,
                                     float cx, float jawY, float faceW,
                                     boolean wide, boolean laceBra) {
        return seedCleavageV(initPx, w, h, skinColor, cx, jawY, faceW,
                wide, laceBra, false);
    }

    /** 181: fallback에서는 pass2 V 씨앗도 좁고 얕게. */
    public static long seedCleavageV(int[] initPx, int w, int h, int skinColor,
                                     float cx, float jawY, float faceW,
                                     boolean wide, boolean laceBra,
                                     boolean fallback181) {
        if (initPx == null || w <= 0 || h <= 0 || initPx.length != w * h
                || faceW <= 0.02f || faceW > 0.90f) return 0;
        float faceH = faceW * w / (float) h;
        float vTop = jawY + 0.02f * faceH;
        float vApex = jawY + (fallback181 ? 0.85f
                : wide ? 1.30f : 1.15f) * faceH;
        float vHalfTop = (fallback181 ? 0.26f
                : wide ? 0.38f : 0.34f) * faceW;
        int laceColor = rgb(205, 200, 205); // 169: 참고 레이스는 밝은색
        long painted = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < vTop || ny > vApex) continue;
            float t = (ny - vTop) / Math.max(0.0001f, vApex - vTop);
            float half = vHalf183(vHalfTop, t);
            for (int x = 0; x < w; x++) {
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - cx);
                if (adx > half) continue;
                // 168델타 P0②: 씨앗 상단도 목 곡선 아래만 칠한다.
                if (!belowNeckCurve(ny, jawY, adx / faceW)) continue;
                int i = y * w + x;
                float u = half <= 0.0001f ? 1f : adx / half;
                // 171: 피부 픽셀도 골 음영을 입힌다(평평한 V 보존 금지).
                initPx[i] = (laceBra && u > 0.74f) ? laceColor
                        : cleavageSkinColor(
                                isSkinLikePixel(initPx[i]) ? initPx[i] : skinColor,
                                t, u);
                painted++;
            }
        }
        return painted;
    }

    /**
     * 168 구역별 합성 페더 알파(0~255). 167 목 아래 사각 경계의 구조:
     * 마스크 상단이 턱선 가로 직선인데 페더가 5px뿐이고, 합성 뒤
     * 턱 위는 원본 100% 복원이라 경계에서 알파가 0→약 50%로 점프한다.
     * 그래서 목 중앙 구역에서는 (a) 넓은 블러(18px 이상)를 쓰고
     * (b) 턱선에서 알파 0으로 시작해 아래로 램프업하는 안쪽 페더로
     * 점프를 없앤다. 소매·팔 구역(|dx|>0.85×얼굴폭)은 111 교훈대로
     * 좁은 기본 페더를 유지해 얇은 소매 띠가 반씩 섞이지 않게 한다.
     * 구역 경계는 smoothstep으로 섞어 새 이음선을 만들지 않는다.
     * 기하가 어긋나면 기본 블러만 돌려준다.
     */
    public static int[] zonedFeatherAlpha(int[] maskPx, int w, int h,
                                          float cx, float jawY, float faceW,
                                          int baseRadius) {
        int[] narrow = boxBlurAlphaValues(maskPx, w, h, Math.max(0, baseRadius));
        if (maskPx == null || w <= 0 || h <= 0 || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f
                || cx < 0f || cx > 1f || jawY < -0.10f || jawY > 0.95f) {
            return narrow;
        }
        int wideRadius = Math.max(18, baseRadius);
        int[] wide = boxBlurAlphaValues(maskPx, w, h, wideRadius);
        float faceWpx = faceW * w;
        float neckRampPx = Math.max(14f, Math.min(32f, faceWpx * 0.10f));
        float jawPx = jawY * h;
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            // 목 구역 세로 가중치: 턱~턱+0.16h에서 1, 턱+0.28h에서 0.
            float yWeight = 1f - smoothstep(jawY + 0.16f, jawY + 0.28f, ny);
            if (ny < jawY - 0.06f) yWeight = 0f;
            float cap = 255f * smoothstep(0f, neckRampPx, (y + 0.5f) - jawPx);
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float adxFaceW = Math.abs((x + 0.5f) / w - cx) / faceW;
                float xWeight = 1f - smoothstep(0.60f, 0.85f, adxFaceW);
                float weight = xWeight * yWeight;
                if (weight <= 0.001f) { out[i] = narrow[i]; continue; }
                float neckAlpha = Math.min(wide[i], cap);
                out[i] = Math.round(narrow[i] * (1f - weight) + neckAlpha * weight);
            }
        }
        return out;
    }

    /** 목 램프 길이(px). 진단 표기용으로 같은 식을 공유한다. */
    public static int neckRampPx(int w, float faceW) {
        return Math.round(Math.max(14f, Math.min(32f, faceW * w * 0.10f)));
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) return x >= edge1 ? 1f : 0f;
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    /** 마스크 최대 채널 알파에 분리형 박스 블러. 반환값은 0~255 알파 배열. */
    static int[] boxBlurAlphaValues(int[] px, int w, int h, int radius) {
        int[] alpha = new int[w * h];
        if (px == null || px.length != w * h) return alpha;
        for (int i = 0; i < px.length; i++) {
            alpha[i] = Math.max((px[i] >> 16) & 0xFF,
                    Math.max((px[i] >> 8) & 0xFF, px[i] & 0xFF));
        }
        if (radius <= 0) return alpha;
        int[] tmp = new int[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            long sum = 0;
            for (int x = -radius; x <= radius; x++) {
                sum += alpha[row + Math.max(0, Math.min(w - 1, x))];
            }
            for (int x = 0; x < w; x++) {
                tmp[row + x] = (int) (sum / (radius * 2 + 1));
                int outX = Math.max(0, Math.min(w - 1, x - radius));
                int inX = Math.max(0, Math.min(w - 1, x + radius + 1));
                sum += alpha[row + inX] - alpha[row + outX];
            }
        }
        int[] out = new int[w * h];
        for (int x = 0; x < w; x++) {
            long sum = 0;
            for (int y = -radius; y <= radius; y++) {
                sum += tmp[Math.max(0, Math.min(h - 1, y)) * w + x];
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (int) (sum / (radius * 2 + 1));
                int outY = Math.max(0, Math.min(h - 1, y - radius));
                int inY = Math.max(0, Math.min(h - 1, y + radius + 1));
                sum += tmp[inY * w + x] - tmp[outY * w + x];
            }
        }
        return out;
    }

    private static int lumOf(int p) {
        return ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                + (p & 0xFF) * 28) >> 8);
    }

    private static int chromaOf(int p) {
        int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    /** 175 하단피부 임계(%). 170 지표미달 기준과 같다. */
    public static final double LOWER_SKIN_LIMIT = 12.0;

    /**
     * 175 하단 원본 복원: 하단피부%가 임계를 넘으면 허리 아래
     * (턱+0.38~, 하단피부 측정 구간 시작) 중앙 몸통을 원본 픽셀로
     * 되돌린다. 174는 지표미달 표시만 되고 핫팬츠·다리 생성이
     * 그대로 나갔다. 상단·옆 경계는 feather해 이음매를 줄인다.
     * 반환: alpha 0.5 이상으로 복원된 픽셀 수.
     */
    public static long restoreLowerZone(int[] srcPx, int[] outPx, int w, int h,
                                        float jawY, float faceCx, float faceW) {
        if (srcPx == null || outPx == null || w <= 0 || h <= 0
                || srcPx.length != w * h || outPx.length != w * h
                || faceW <= 0.02f) return 0;
        float top = jawY + 0.38f;
        if (top >= 1f) return 0;
        float halfW = 1.10f * faceW;
        long restored = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < top) continue;
            float aY = Math.min(1f, (ny - top) / 0.03f);
            for (int x = 0; x < w; x++) {
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - faceCx);
                if (adx > halfW) continue;
                float aX = Math.min(1f,
                        (halfW - adx) / Math.max(0.01f, 0.15f * faceW));
                float alpha = Math.min(aY, aX);
                if (alpha <= 0f) continue;
                int i = y * w + x;
                outPx[i] = blend(outPx[i], srcPx[i], alpha);
                if (alpha >= 0.5f) restored++;
            }
        }
        return restored;
    }


    /** 186: 휘도 배열 박스 블러(국소 평균). 질감 보존 재색칠용. */
    static int[] blurLuminance(int[] px, int w, int h, int radius) {
        int[] lum = new int[w * h];
        for (int i = 0; i < px.length; i++) lum[i] = lumOf(px[i]);
        if (radius <= 0) return lum;
        int[] tmp = new int[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w; long sum = 0;
            for (int x = -radius; x <= radius; x++)
                sum += lum[row + Math.max(0, Math.min(w - 1, x))];
            for (int x = 0; x < w; x++) {
                tmp[row + x] = (int) (sum / (radius * 2 + 1));
                sum += lum[row + Math.max(0, Math.min(w - 1, x + radius + 1))]
                        - lum[row + Math.max(0, Math.min(w - 1, x - radius))];
            }
        }
        int[] out = new int[w * h];
        for (int x = 0; x < w; x++) {
            long sum = 0;
            for (int y = -radius; y <= radius; y++)
                sum += tmp[Math.max(0, Math.min(h - 1, y)) * w + x];
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (int) (sum / (radius * 2 + 1));
                sum += tmp[Math.max(0, Math.min(h - 1, y + radius + 1)) * w + x]
                        - tmp[Math.max(0, Math.min(h - 1, y - radius)) * w + x];
            }
        }
        return out;
    }

    /** 186 질감 보존 목표 휘도: 국소 평균은 목표 쪽으로 압축하고
     *  고주파 질감(휘도-국소평균)은 1.15배로 그대로 실어 주름·천
     *  질감이 평면 패치로 지워지지 않게 한다. */
    public static int texturePreservingLum186(int lum, int localMean,
                                              int target) {
        float detail = Math.max(-42f, Math.min(42f,
                (lum - localMean) * 1.15f));
        float base = target + Math.max(-14f, Math.min(14f,
                (localMean - 72) * 0.18f));
        return Math.max(58, Math.min(196, Math.round(base + detail)));
    }

    /**
     * 176 상단 검은 영역 강제 회색화. 175는 프롬프트·neg에 회색
     * 셔츠·불투명·시스루 차단이 다 있었는데도 상단이 검은 브라형+
     * 레이스 시스루 소매로 나왔다. 토큰을 더 얹는 대신 생성 뒤
     * 상단 몸통 구역의 검은 비피부 픽셀을 결정적으로 회색 셔츠
     * 천으로 되칠한다. 반소매 끝 아래 옆쪽 검은 소매는 피부로
     * 되칠해 소매 길이를 끊는다.
     * 보호: 생성 마스크 밖, 옷 마스크 밖, 머리카락(3px 팽창),
     * 피부, 가슴골 중심 그림자, 앞 이중트림선·단추 열은 건드리지
     * 않는다. 구역 검은 비율이 18% 미만이면 정상 판으로 보고
     * 아무것도 칠하지 않는다(그림자 평탄화 방지).
     * 반환 {회색칠px, 피부칠px, 검은비율×10, 구역px}.
     */
    public static long[] repaintUpperDark(int[] px, int[] maskPx,
                                          int[] clothesPx, int[] hairPx,
                                          int w, int h, float cx, float jawY,
                                          float faceW, int clothColor,
                                          int skinColor, boolean shortSleeves) {
        return repaintUpperDark(px, maskPx, clothesPx, hairPx, w, h, cx,
                jawY, faceW, clothColor, skinColor, shortSleeves, false);
    }

    /**
     * 181: fallback 구도 상단 가드. 180은 추정 옷 마스크 위에서
     * alpha0.78~0.94 평면 회색을 한 번에 덮어 네모 패치가 됐고
     * (회색16275), 소매 아래 피부 칠(3244)이 원본 팔·컵 자리까지
     * 닿았다. fallback에서는 alpha를 0.52로 제한하고 휘도 보존
     * tint(0.82~1.18)로 음영을 살리며, 후보 경계를 페더링하고,
     * 소매 아래 피부 칠은 하지 않는다(전완·컵 원본 유지 우선).
     */
    public static long[] repaintUpperDark(int[] px, int[] maskPx,
                                          int[] clothesPx, int[] hairPx,
                                          int w, int h, float cx, float jawY,
                                          float faceW, int clothColor,
                                          int skinColor, boolean shortSleeves,
                                          boolean fallback181) {
        long[] counts = new long[4];
        if (px == null || maskPx == null || w <= 0 || h <= 0
                || px.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f) return counts;
        if (clothesPx != null && clothesPx.length != w * h) clothesPx = null;
        int[] hairAlpha = (hairPx != null && hairPx.length == w * h)
                ? boxBlurAlphaValues(hairPx, w, h, 3) : null;
        float faceH = faceW * w / (float) h;
        float apexY = jawY + 1.15f * faceH;
        // 1차: 구역 검은 비율 측정.
        long zone = 0, dark = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < jawY + 0.05f * faceH || ny > jawY + 2.30f * faceH) continue;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float adx = Math.abs((x + 0.5f) / w - cx);
                if (adx > 1.25f * faceW) continue;
                if (!maskOpen(maskPx[i])) continue;
                if (clothesPx != null && !maskOpen(clothesPx[i])) continue;
                if (hairAlpha != null && hairAlpha[i] > 0) continue;
                if (isSkinLikePixel(px[i])) continue;
                zone++;
                if (lumOf(px[i]) < 92 && chromaOf(px[i]) < 48) dark++;
            }
        }
        counts[3] = zone;
        counts[2] = zone == 0 ? 0 : Math.round(dark * 1000.0 / zone);
        if (zone == 0 || dark * 100 < zone * 18) return counts;
        // 185: 184 정상 구도에서도 페더 없이 alpha0.78~0.94 평면
        // 회색 75815px가 옷 질감을 덮었다. 전 구도 경계 페더.
        int[] candAlpha181 = null;
        if (true) {
            int[] candMask = new int[w * h];
            for (int y = 0; y < h; y++) {
                float ny = (y + 0.5f) / h;
                if (ny < jawY + 0.05f * faceH
                        || ny > jawY + 2.30f * faceH) continue;
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    float adx = Math.abs((x + 0.5f) / w - cx);
                    if (adx > 1.25f * faceW) continue;
                    if (!maskOpen(maskPx[i])) continue;
                    if (clothesPx != null && !maskOpen(clothesPx[i])) continue;
                    if (hairAlpha != null && hairAlpha[i] > 0) continue;
                    if (isSkinLikePixel(px[i])) continue;
                    if (lumOf(px[i]) < 118 && chromaOf(px[i]) < 56) {
                        candMask[i] = 0xFFFFFFFF;
                    }
                }
            }
            candAlpha181 = boxBlurAlphaValues(candMask, w, h,
                    Math.max(8, Math.round(w / 64f)));
        }
        // 186: 국소 평균 휘도(질감 보존 재색칠 기준).
        int[] localMean186 = blurLuminance(px, w, h,
                Math.max(6, Math.round(w / 96f)));
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < jawY + 0.05f * faceH || ny > jawY + 2.30f * faceH) continue;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float adx = Math.abs((x + 0.5f) / w - cx);
                if (adx > 1.25f * faceW) continue;
                if (!maskOpen(maskPx[i])) continue;
                if (clothesPx != null && !maskOpen(clothesPx[i])) continue;
                if (hairPx != null && hairPx.length == w * h
                        && maskOpen(hairPx[i])) continue;
                // 181: 실제 머리카락 픽셀은 fallback에서도 절대 칠하지
                // 않고, 팽창 구간만 alpha 감산으로 부드럽게 한다.
                if (fallback181 && hairPx != null
                        && hairPx.length == w * h
                        && maskOpen(hairPx[i])) continue;
                if (isSkinLikePixel(px[i])) continue;
                int lum = lumOf(px[i]);
                if (lum >= 118 || chromaOf(px[i]) >= 56) continue;
                // 가슴골 중심 그림자와 앞 트림선·단추 열은 남긴다.
                // 181 피클: fallback에서는 하드 스킵 대신 가중치 0.35.
                boolean prot181 = (ny <= apexY && adx <= 0.06f * faceW)
                        || (ny >= apexY - 0.10f * faceH
                                && adx <= 0.035f * faceW);
                float trim1 = Math.abs(adx - 0.070f * faceW);
                float trim2 = Math.abs(adx - 0.112f * faceW);
                if (ny >= apexY - 0.10f * faceH
                        && (trim1 <= 0.018f * faceW
                        || trim2 <= 0.018f * faceW)) prot181 = true;
                // 185: 보호 띠도 하드 스킵 대신 가중치로 부드럽게
                // 186: 하드 후보 경계 대신 휘도 연속 가중치.
                // 검을수록 강하게, 118에 가까울수록 0으로 사라져
                // 네모 경계 단차가 생기지 않는다.
                float alpha = 0.97f * (1f - smoothstep(72f, 118f, lum));
                if (true) {
                    if (candAlpha181 != null) {
                        float edgeA = smoothstep(0.10f, 0.95f,
                                candAlpha181[i] / 255f);
                        alpha *= 0.35f + 0.65f * edgeA;
                    }
                    if (hairAlpha != null) {
                        alpha *= 1f - hairAlpha[i] / 255f;
                    }
                    if (prot181) alpha *= 0.35f;
                    float zoneEdge = (1.25f * faceW - adx)
                            / Math.max(0.01f, 0.15f * faceW);
                    alpha *= Math.max(0f, Math.min(1f, zoneEdge));
                    if (alpha <= 0.01f) continue;
                }
                boolean sleeveSkin = shortSleeves && !fallback181
                        && adx > 0.78f * faceW
                        && ny > jawY + 1.05f * faceH;
                if (sleeveSkin) {
                    int skinLum = texturePreservingLum186(lum,
                            localMean186[i], lumOf(skinColor));
                    float sk = skinLum / (float) Math.max(1, lumOf(skinColor));
                    px[i] = blend(px[i], rgb(
                            Math.min(255, Math.round(((skinColor >> 16) & 0xFF) * sk)),
                            Math.min(255, Math.round(((skinColor >> 8) & 0xFF) * sk)),
                            Math.min(255, Math.round((skinColor & 0xFF) * sk))), alpha);
                    counts[1]++;
                } else {
                    if (true) {
                        // 186: 평면 목표 칠 대신 질감 보존 재색칠.
                        int next = texturePreservingLum186(lum,
                                localMean186[i], 152);
                        px[i] = blend(px[i],
                                rgb(next, next + 2, next + 4), alpha);
                    } else {
                        px[i] = blend(px[i],
                                tintCompressed(px[i], clothColor), alpha);
                    }
                    counts[0]++;
                }
            }
        }
        return counts;
    }

    /**
     * 181: fallback 구도 소품·손·전완 원본 복원. 추정 사다리꼴은
     * 컵·손·원본 팔까지 옷으로 포함해, 180에서 컵이 흰 덩어리로
     * 바뀌었다. 마스크 안쪽 옆 구역(adx>=0.28얼굴폭, 턱+0.45얼굴높이
     * 아래)에서 원본이 피부이거나 고채도(커피·배경색)인 픽셀은
     * 소품·팔로 보고 페더링해 원본으로 되돌린다. 회색 옷·검은
     * 레이스(저채도)는 건드리지 않는다. 복원 픽셀 수 반환.
     */
    public static long restoreProps181(int[] srcPx, int[] outPx,
                                       int[] maskPx, int w, int h,
                                       float cx, float jawY, float faceW) {
        if (srcPx == null || outPx == null || maskPx == null
                || w <= 0 || h <= 0 || srcPx.length != w * h
                || outPx.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f) return 0;
        float faceH = faceW * w / (float) h;
        int[] candMask = new int[w * h];
        long cand = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < jawY + 0.45f * faceH) continue;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float adx = Math.abs((x + 0.5f) / w - cx);
                if (adx < 0.28f * faceW || adx > 1.45f * faceW) continue;
                if (!maskOpen(maskPx[i])) continue;
                int p = srcPx[i];
                boolean prop = isSkinLikePixel(p)
                        || (chromaOf(p) >= 42 && lumOf(p) < 175);
                if (!prop) continue;
                candMask[i] = 0xFFFFFFFF;
                cand++;
            }
        }
        if (cand == 0) return 0;
        int[] candAlpha = boxBlurAlphaValues(candMask, w, h,
                Math.max(4, Math.round(w / 128f)));
        long restored = 0;
        for (int i = 0; i < w * h; i++) {
            if (candMask[i] == 0) continue;
            float alpha = 0.35f + 0.65f
                    * smoothstep(0f, 0.80f, candAlpha[i] / 255f);
            if (outPx[i] == srcPx[i]) continue;
            outPx[i] = blend(outPx[i], srcPx[i], alpha);
            if (alpha >= 0.5f) restored++;
        }
        return restored;
    }

    /** 182: fallback 프롬프트에서 맨팔 유도 문구를 뺀다. */
    public static String prompt182(String prompt, boolean fallback) {
        if (!fallback || prompt == null) return prompt;
        // 183 피클: bare forearms를 지우면 반소매 의도가 사라져
        // 검은 긴소매가 남을 수 있다. 소매 아래 맨팔로 바꿔 끼운다.
        return prompt.replaceAll("(?i)bare forearms\\b",
                        "bare lower arms below short sleeves")
                .replaceAll("(?i)bare arms\\b",
                        "bare lower arms below short sleeves")
                .replaceAll("(,\\s*)+", ", ").replaceAll("^,\\s*|,\\s*$", "").trim(); // 185 이중 쉼표 정리
    }

    /** 182: fallback 네거티브에 없는 팔짱 생성 차단을 앞세운다. */
    public static String negative182(String negative, boolean fallback) {
        if (!fallback) return negative;
        String add = "crossed arms, folded arms, arms crossed over chest";
        if (negative == null || negative.trim().isEmpty()) return add;
        if (negative.toLowerCase(java.util.Locale.ROOT)
                .contains("crossed arms")) return negative;
        return add + ", " + negative;
    }

    /** 177 밝은 회색 셔츠 목표 중앙휘도. 흰색으로 보이지 않되
     *  짙은 회색/남색으로 떨어지지 않는 구간(138~150)의 가운데다. */
    public static final int LIGHT_GRAY_TARGET_LUM = 145;

    /**
     * 177 흰 셔츠 되돌리기. 176은 gray 프롬프트·white shirt neg·
     * 스캐폴드 채움 #808488(휘도 약 131)에도 옷 중앙휘도 162의
     * 거의 흰 셔츠가 나왔다. 생성 모델이 밝은 조명·흰 단추·레이스
     * 맥락으로 회색을 흰색 쪽으로 끌어올린 판이라 토큰을 더 얹지
     * 않고, 생성 뒤 옷 마스크 안 저채도 셔츠 픽셀의 중앙휘도를 재서
     * 155 이상이면 음영(휘도 편차)을 0.78배로 보존하며 목표 145로
     * 결정적으로 내린다. 정상 밝은 회색(138~150)은 건드리지 않는다.
     * 보호: 생성/옷 마스크 밖, 머리카락 3px 팽창, 피부, 검은 트림선,
     * 단추 열, V 경계 레이스 띠, 가슴골 중심. 컵·배경은 옷 마스크와
     * 채도 조건에서 빠진다.
     * 반환 {칠한px, 전중앙휘도, 후중앙휘도, 전흰색비율×10,
     * 후흰색비율×10, 후보px}. 흰색비율은 후보 중 휘도 158 이상 비율.
     */
    public static long[] repaintWhiteShirtToLightGray(
            int[] px, int[] maskPx, int[] clothesPx, int[] hairPx,
            int w, int h, float cx, float jawY, float faceW) {
        long[] counts = new long[9];
        if (px == null || maskPx == null || w <= 0 || h <= 0
                || px.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f) return counts;
        if (clothesPx != null && clothesPx.length != w * h) clothesPx = null;
        final int[] fClothes = clothesPx;
        int[] hairAlpha = (hairPx != null && hairPx.length == w * h)
                ? boxBlurAlphaValues(hairPx, w, h, 3) : null;
        float faceH = faceW * w / (float) h;
        float apexY = jawY + 1.15f * faceH;
        java.util.function.IntPredicate candidate = i -> {
            int x = i % w;
            int y = i / w;
            float nx = (x + 0.5f) / w;
            float ny = (y + 0.5f) / h;
            float adx = Math.abs(nx - cx);
            if (ny < jawY + 0.05f * faceH || adx > (fClothes != null ? 1.75f : 1.30f) * faceW) { // 183: 소매 끝 얼룩까지 후보 편입
                return false;
            }
            // 179 피클 권장: 후보 행에 상의 하한을 둔다. 턱+0.38
            // 아래(하단피부 측정·하반신 구간)의 연청 하의까지
            // 탈색·압축하지 않게 제외한다.
            if (ny >= jawY + (fClothes != null ? 0.55f : 0.38f)) return false; // 183: 옷 마스크 안 소매 하단 얼룩 포함
            if (!maskOpen(maskPx[i])) return false;
            if (fClothes != null && !maskOpen(fClothes[i])) return false;
            if (isSkinLikePixel(px[i])) return false;
            int lum = lumOf(px[i]);
            // 179: 연파랑 셔츠는 채도가 38을 넘어 후보에서 빠지거나,
            // 후보여도 휘도만 줄고 파랑 비율이 그대로 남아 파랗게
            // 보였다(177). 옷 마스크가 있을 때만 파랑 우세 픽셀을
            // 후보에 넣어 회색으로 중화한다(배경·컵은 옷 마스크 밖).
            boolean blueDom = (px[i] & 0xFF) > ((px[i] >> 16) & 0xFF) + 8
                    && (px[i] & 0xFF) >= ((px[i] >> 8) & 0xFF);
            if (lum < 70 || lum > 252) return false;
            // 183: 소매 연파랑 패치는 채도가 64를 넘어 후보에서
            // 빠져 얼룩으로 남았다(182). 옷 마스크 안 파랑 우세는
            // 채도 96까지 중화 후보에 넣는다(배경·컵은 마스크 밖).
            // 185 피클: 청바지(chroma80) 탈색 방지 — 고채도 파랑은 상단 소매 구간만.
            if (chromaOf(px[i]) >= 64 && ny >= jawY + 0.45f) return false;
            if (chromaOf(px[i]) >= 38
                    && !(blueDom && fClothes != null
                            && chromaOf(px[i]) < 96)) return false;
            return true;
        };
        int[] hist = new int[256];
        long cand = 0;
        long white = 0;
        long blue = 0;
        java.util.List<Integer> candIdx = new java.util.ArrayList<>();
        for (int i = 0; i < px.length; i++) {
            if (!candidate.test(i)) continue;
            int lum = lumOf(px[i]);
            hist[lum]++;
            cand++;
            candIdx.add(i);
            if (lum >= 158) white++;
            if ((px[i] & 0xFF) > ((px[i] >> 16) & 0xFF) + 10) blue++;
        }
        counts[5] = cand;
        if (cand < Math.max(200, w * h / 200)) return counts;
        int median = 0;
        long acc = 0;
        for (int lum = 0; lum < 256; lum++) {
            acc += hist[lum];
            if (acc >= cand / 2) { median = lum; break; }
        }
        counts[1] = median;
        counts[2] = median;
        counts[3] = Math.round(white * 1000.0 / cand);
        counts[4] = counts[3];
        counts[6] = Math.round(blue * 1000.0 / cand);
        counts[7] = counts[6];
        // 179: 흰 셔츠뿐 아니라 파랑 우세 셔츠(파랑비율 20%+)도
        // 중화 대상이다. 정상 회색(중앙 138~150·파랑 낮음)은 그대로.
        boolean whiteShirt = median >= 155 && white * 100 >= cand * 35;
        boolean blueShirt = blue * 100 >= cand * 20 && median >= 118;
        // 185: 184는 중앙117·흰23.5%라 미발동해 흰 소매 커프가 남았다.
        // 흰 패치가 15% 이상이면 밝은 픽셀만 음영보존 회색화한다.
        boolean whitePatch185 = white * 100 >= cand * 15 && median >= 105;
        if (!whiteShirt && !blueShirt && !whitePatch185) return counts;
        int target = (whiteShirt || whitePatch185) ? LIGHT_GRAY_TARGET_LUM
                : Math.max(140, Math.min(148, median));
        // 180: 후보 마스크 경계 알파 램프. 후보/비후보 경계에서
        // 회색이 네모 패치로 딱 잘려 보이던 것을 페더링한다.
        int[] candMask = new int[w * h];
        for (int i : candIdx) candMask[i] = 0xFFFFFFFF;
        int featherR = Math.max(5, Math.round(w / 128f)); // 183 경계 흰 잔류 축소
        int[] candAlpha = boxBlurAlphaValues(candMask, w, h, featherR);
        int[] localMean186 = blurLuminance(px, w, h,
                Math.max(6, Math.round(w / 96f)));
        int[] afterHist = new int[256];
        long afterWhite = 0;
        long afterBlue = 0;
        long painted = 0;
        for (int i : candIdx) {
            int lum = lumOf(px[i]);
            if (whitePatch185 && !whiteShirt && !blueShirt && lum < 160) {
                int al = lumOf(px[i]); afterHist[al]++;
                if (al >= 158) afterWhite++;
                continue;
            }
            // 179: 밝은 얼룩 구간은 강하게 압축해 흰색비율을
            // 20% 안팎까지 내리고, 어두운 음영은 완만하게 둔다.
            float dev = lum - median;
            // 186: upperGuard 뒤 재평탄화 방지 — 고주파 질감은
            // 그대로 싣고 저주파 밝기만 목표 쪽으로 압축한다.
            float detail186 = Math.max(-40f, Math.min(40f,
                    (lum - localMean186[i]) * 1.10f));
            int next = Math.round(target + detail186
                    + dev * (dev > 0 ? 0.22f : 0.45f));
            // 흰 얼룩 상한: 목표+9를 넘는 밝은 구간은 얼룩으로 보고
            // 눌러 흰색비율을 낮춘다(음영 하단은 그대로 둔다).
            // 180 피클: 하드 클램프 대신 소프트 니로 하이라이트 보존.
            int cap = target + 16; // 186 질감 하이라이트 보존
            if (next > cap) next = cap + Math.round((next - cap) * 0.08f);
            next = Math.max(58, Math.min(178, next));
            float scale = lum <= 0 ? 1f : next / (float) lum;
            int r = Math.min(255, Math.round(((px[i] >> 16) & 0xFF) * scale));
            int g = Math.min(255, Math.round(((px[i] >> 8) & 0xFF) * scale));
            int b = Math.min(255, Math.round((px[i] & 0xFF) * scale));
            // 파랑 우세면 회색으로 강하게, 아니면 중간 정도로 중화.
            float desat = b > r + 8 ? 0.90f : 0.50f; // 183 연파랑 중화 강화
            r = Math.round(r * (1f - desat) + next * desat);
            g = Math.round(g * (1f - desat) + next * desat);
            b = Math.round(b * (1f - desat) + next * desat);
            int after = rgb(r, g, b);
            // 경계 근처는 원본과 섞어 램프를 만든다(내부는 1.0).
            float edgeA = 0.45f + 0.55f * smoothstep(0f, 0.60f, candAlpha[i] / 255f); // 183 경계 흰 잔류 축소
            // 보호 띠(트림·단추·레이스·가슴골)는 가중치 0.35,
            // 머리카락은 alpha만큼 감산해 하드 경계를 없앤다.
            {
                int x = i % w; int y = i / w;
                float nx = (x + 0.5f) / w; float ny = (y + 0.5f) / h;
                float adx = Math.abs(nx - cx);
                boolean prot = false;
                if (ny >= apexY - 0.10f * faceH
                        && (adx <= 0.040f * faceW
                            || Math.abs(adx - 0.070f * faceW) <= 0.020f * faceW
                            || Math.abs(adx - 0.112f * faceW) <= 0.020f * faceW)) prot = true;
                if (ny >= jawY && ny <= apexY) {
                    float t = (ny - jawY) / Math.max(0.0001f, apexY - jawY);
                    float half = 0.34f * faceW * (1f - t);
                    if (Math.abs(adx - half) <= 0.040f * faceW
                            || adx <= 0.035f * faceW) prot = true;
                }
                if (prot) edgeA *= 0.55f; // 185 피클: 보호 띠 과칠 완화
                if (hairAlpha != null) {
                    edgeA *= 1f - hairAlpha[i] / 255f;
                }
            }
            if (edgeA < 0.999f) after = blend(px[i], after, edgeA);
            int afterLum = lumOf(after);
            afterHist[afterLum]++;
            if (afterLum >= 158) afterWhite++;
            if (b > r + 10) afterBlue++;
            if (after == px[i]) continue;
            px[i] = after;
            painted++;
        }
        counts[8] = target;
        int afterMedian = LIGHT_GRAY_TARGET_LUM;
        acc = 0;
        for (int lum = 0; lum < 256; lum++) {
            acc += afterHist[lum];
            if (acc >= cand / 2) { afterMedian = lum; break; }
        }
        counts[0] = painted;
        counts[2] = afterMedian;
        counts[4] = Math.round(afterWhite * 1000.0 / cand);
        counts[7] = Math.round(afterBlue * 1000.0 / cand);
        return counts;
    }

    /**
     * 176 턱선 블렌딩 계수. 합성 뒤 턱 위 원본 100% 복원이 턱선
     * 가로 직선에서 알파를 0→100%로 점프시켜 가슴 수평 사각
     * 경계를 만들었다. 턱 위는 그대로 원본, 턱 아래 ramp 구간에서
     * 생성 결과로 smoothstep으로 넘어간다. 반환은 생성 결과 가중치.
     */
    public static float jawBlendFactor(float ny, float jawY, float ramp) {
        if (ramp <= 0f) return ny < jawY ? 0f : 1f;
        return smoothstep(jawY, jawY + ramp, ny);
    }

    /**
     * 176 pass2 띠 하단 곡선 램프. 띠 하단 가로 직선 램프는
     * 가슴에 수평 절단선을 남겼다. 하단 경계를 중심에서 가장자리로
     * 갈수록 위로 휘게 하고 ramp 구간 smoothstep으로 눅인다.
     * 마스크 알파(최대 채널)에 배율을 곱한다. 바꾼 픽셀 수 반환.
     */
    public static long applyCurvedBandRamp(int[] maskPx, int w, int h,
                                           int bottomY, int cxPx,
                                           int halfBottomPx, int rampPx) {
        if (maskPx == null || w <= 0 || h <= 0 || maskPx.length != w * h
                || rampPx < 2) return 0;
        long changed = 0;
        int topY = Math.max(0, bottomY - rampPx * 3 / 2 - 1);
        int botY = Math.min(h, bottomY + 1);
        for (int y = topY; y < botY; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int v = Math.max((maskPx[i] >> 16) & 0xFF,
                        Math.max((maskPx[i] >> 8) & 0xFF, maskPx[i] & 0xFF));
                if (v == 0) continue;
                float adx = halfBottomPx <= 0 ? 0f
                        : Math.min(1f, Math.abs(x - cxPx) / (float) halfBottomPx);
                float edgeY = bottomY - rampPx * 0.45f * adx * adx;
                float scale = 1f - smoothstep(edgeY - rampPx, edgeY, y + 0.5f);
                if (scale >= 0.999f) continue;
                int nv = Math.round(v * scale);
                maskPx[i] = rgb(nv, nv, nv);
                changed++;
            }
        }
        return changed;
    }

    private static int blend(int base, int target, float alpha) {
        float a = Math.max(0f, Math.min(1f, alpha));
        int r = Math.round(((base >> 16) & 0xFF) * (1f - a)
                + ((target >> 16) & 0xFF) * a);
        int g = Math.round(((base >> 8) & 0xFF) * (1f - a)
                + ((target >> 8) & 0xFF) * a);
        int b = Math.round((base & 0xFF) * (1f - a) + (target & 0xFF) * a);
        return rgb(r, g, b);
    }

    /**
     * 173 디테일 마감(172 오작동 수정): 172 실기기에서 마감 줄이
     * 머리카락 하이라이트·어깨·배경까지 바코드 점선으로 그어졌다.
     * 원인은 허용 조건(lum 40~222·채도<55)이 머리카락 밝은 부분과
     * 배경을 통과시킨 것, 중심 좌표계 혼동, 단추 탐지 실패 시
     * 가짜 단추를 찍은 것이다. 173은 보수적으로 간다:
     * - 옷 색 중앙 휘도를 먼저 재고 그 범위(±55) 안 픽셀만 칠한다.
     *   머리카락(어두움)·배경(채도)·피부(피부색)는 범위 밖이다.
     * - 세그 옷 마스크/머리카락 마스크가 있으면 그 안/밖을 강제한다.
     * - 단추 덩어리를 실제로 탐지했을 때만 중심을 잡고, 못 찾으면
     *   트림·단추 마감을 건너뛴다(가짜 디테일 금지).
     * - 줄 연속성이 낮으면(칠할 수 있는 행 비율<55%) 그 줄을
     *   통째로 건너뛰어 점선·바코드를 만들지 않는다.
     * - alpha를 낮추고 경계를 feather해 연속선으로 입힌다.
     * 177: 단추 탐지가 2개 미만이어도 얼굴 기하 중심(단추 1개면
     * 그 x와 기하를 섞음)으로 트림·단추를 칠하고, 소매 밴드를 못
     * 찾아도 스캐폴드와 같은 소매 끝 기하 구간에 3줄을 칠한다.
     * 칠하기는 여전히 옷 마스크·머리카락 밖·피부 아님·옷 휘도
     * 범위 안 픽셀만이라 172 바코드는 재발하지 않는다.
     * 반환 {트림px, 단추px, 소매줄px, 레이스px, 중심이동px,
     * 건너뜀코드, 옷중앙휘도, 중심출처, 소매출처, 레이스행}.
     * 건너뜀: 1=옷색표본부족 2=중심폴백사용 4=트림연속성부족
     * 8=소매칠실패 16=레이스경계부족(비트합).
     * 중심출처: 1=단추탐지 2=기하 3=단추1개+기하.
     * 소매출처: 1=밴드탐지 2=기하 3=혼합.
     */
    public static long[] finishDetails(int[] px, int[] maskPx, int w, int h,
                                       float cx, float jawY, float faceW,
                                       boolean trim, boolean whiteButtons,
                                       boolean cuffStripes, boolean lace) {
        return finishDetails(px, maskPx, null, null, w, h, cx, jawY, faceW,
                trim, whiteButtons, cuffStripes, lace);
    }

    public static long[] finishDetails(int[] px, int[] maskPx,
                                       int[] clothesPx, int[] hairPx,
                                       int w, int h,
                                       float cx, float jawY, float faceW,
                                       boolean trim, boolean whiteButtons,
                                       boolean cuffStripes, boolean lace) {
        return finishDetails(px, maskPx, clothesPx, hairPx, w, h, cx,
                jawY, faceW, trim, whiteButtons, cuffStripes, lace, false);
    }

    /** 181 피클: fallback 레이스만 alpha0.50·darken0.55로 소폭 강화. */
    public static long[] finishDetails(int[] px, int[] maskPx,
                                       int[] clothesPx, int[] hairPx,
                                       int w, int h,
                                       float cx, float jawY, float faceW,
                                       boolean trim, boolean whiteButtons,
                                       boolean cuffStripes, boolean lace,
                                       boolean fallback181) {
        long[] counts = new long[14];
        counts[11] = Math.round(FINISH180_TRIM_ALPHA * 100);
        counts[12] = Math.round(FINISH180_CUFF_ALPHA * 100);
        counts[13] = FINISH180_LACE_WIDTH;
        if (px == null || maskPx == null || w <= 0 || h <= 0
                || px.length != w * h || maskPx.length != w * h
                || faceW <= 0.02f || faceW > 0.80f
                || cx < 0f || cx > 1f || jawY < -0.10f || jawY > 0.85f) {
            counts[5] = 1;
            return counts;
        }
        if (clothesPx != null && clothesPx.length != w * h) clothesPx = null;
        if (hairPx != null && hairPx.length != w * h) hairPx = null;
        float faceH = faceW * w / (float) h;
        float apexY = jawY + 1.15f * faceH;
        int trimColor = rgb(36, 36, 40);

        // 옷 색 중앙 휘도: 턱 아래 마스크 안 저채도·비피부 픽셀.
        int[] hist = new int[256];
        long sample = 0;
        int ySample0 = Math.max(0, Math.round((jawY + 0.30f * faceH) * h));
        for (int y = ySample0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!maskOpen(maskPx[i]) || isSkinLikePixel(px[i])) continue;
                if (hairPx != null && maskOpen(hairPx[i])) continue;
                int lum = lumOf(px[i]);
                if (lum < 70 || lum > 218 || chromaOf(px[i]) >= 40) continue;
                hist[lum]++;
                sample++;
            }
        }
        if (sample < Math.max(200, w * h / 200)) {
            counts[5] = 1;
            return counts;
        }
        int clothLum = 128;
        long acc = 0;
        for (int lum = 0; lum < 256; lum++) {
            acc += hist[lum];
            if (acc >= sample / 2) { clothLum = lum; break; }
        }
        counts[6] = clothLum;
        final int lumLo = Math.max(48, clothLum - 72); // 186 어두운 잔류에서도 트림 연속성 확보
        final int lumHi = Math.min(216, clothLum + 55);
        final int[] fClothes = clothesPx;
        final int[] fHair = hairPx;
        // 180: 머리카락 마스크 경계 잔털까지 보호(소매줄이 머리카락에
        // 닿아 보이던 문제). 2px 팽창 구간은 칠하지 않는다.
        final int[] hairDil = (hairPx != null)
                ? boxBlurAlphaValues(hairPx, w, h, 2) : null;
        // 칠할 수 있는 옷 픽셀인가. 확실하지 않으면 칠하지 않는다.
        java.util.function.IntPredicate paintable = i -> {
            if (!maskOpen(maskPx[i])) return false;
            if (hairDil != null && hairDil[i] > 0) return false;
            if (fClothes != null && !maskOpen(fClothes[i])) return false;
            if (isSkinLikePixel(px[i])) return false;
            int lum = lumOf(px[i]);
            return lum >= lumLo && lum <= lumHi && chromaOf(px[i]) < 38;
        };

        // 185 피클: 목 회색 점은 8이웃 조건이라 5px 이상 점 중심이 남았다.
        // 저채도 회색 연결 영역(최대 300px)을 통째로 주변 피부 중앙값으로 채운다.
        // 옷 마스크 안(단추·칼라)과 머리카락은 제외한다.
        {
            int ny0 = Math.max(1, Math.round((jawY + 0.02f * faceH) * h));
            int ny1 = Math.min(h - 2, Math.round(apexY * h));
            int nx0 = Math.max(1, Math.round((cx - 0.45f * faceW) * w));
            int nx1 = Math.min(w - 2, Math.round((cx + 0.45f * faceW) * w));
            int[] src = px.clone();
            boolean[] seenDot = new boolean[w * h];
            java.util.function.IntPredicate dotPx = i -> {
                if (isSkinLikePixel(src[i])) return false;
                if (fHair != null && maskOpen(fHair[i])) return false;
                if (fClothes != null && maskOpen(fClothes[i])) return false;
                if (chromaOf(src[i]) >= 30) return false;
                int lum = lumOf(src[i]);
                return lum >= 70 && lum <= 200;
            };
            for (int y = ny0; y <= ny1; y++) {
                for (int x = nx0; x <= nx1; x++) {
                    int startI = y * w + x;
                    if (seenDot[startI] || !dotPx.test(startI)) continue;
                    java.util.List<Integer> comp = new java.util.ArrayList<>();
                    java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
                    queue.add(startI); seenDot[startI] = true;
                    long sr = 0, sg = 0, sb = 0; int skinNb = 0;
                    while (!queue.isEmpty() && comp.size() <= 300) {
                        int i = queue.poll(); comp.add(i);
                        int ix = i % w, iy = i / w;
                        int[] nb = {i - 1, i + 1, i - w, i + w};
                        for (int n : nb) {
                            if (n < 0 || n >= w * h) continue;
                            if (isSkinLikePixel(src[n])) {
                                skinNb++; sr += (src[n] >> 16) & 0xFF;
                                sg += (src[n] >> 8) & 0xFF; sb += src[n] & 0xFF;
                            } else if (!seenDot[n] && dotPx.test(n)
                                    && ix >= nx0 && ix <= nx1 && iy >= ny0 && iy <= ny1) {
                                seenDot[n] = true; queue.add(n);
                            }
                        }
                    }
                    if (comp.size() <= 300 && skinNb >= 4) {
                        int fill = rgb(Math.round(sr / (float) skinNb),
                                Math.round(sg / (float) skinNb),
                                Math.round(sb / (float) skinNb));
                        for (int i : comp) px[i] = fill;
                    }
                }
            }
        }

        // 175: 셔츠 하단 = 중심 띠에서 옷/생성 마스크가 있는 마지막 행.
        // 174는 트림 연속성 분모가 이미지 바닥까지라 하반신 생성 구간
        // 때문에 연속성 55%를 못 넘겨 트림이 통째로 건너뛰어졌다
        // (건너뜀 4). 단추 탐지도 셔츠 구간 안에서만 한다.
        int shirtBottom = h;
        {
            int bx0 = Math.max(0, Math.round((cx - 0.20f * faceW) * w));
            int bx1 = Math.min(w - 1, Math.round((cx + 0.20f * faceW) * w));
            int lastRow = -1;
            for (int y = 0; y < h; y++) {
                int open = 0;
                for (int x = bx0; x <= bx1; x++) {
                    int i = y * w + x;
                    boolean o = fClothes != null ? maskOpen(fClothes[i])
                            : maskOpen(maskPx[i]);
                    if (o) open++;
                }
                if (open >= Math.max(3, (bx1 - bx0 + 1) / 4)) lastRow = y;
            }
            if (lastRow > 0) shirtBottom = Math.min(h, lastRow + 1);
        }

        // 단추 덩어리 탐지: 꼭짓점 아래, 중심 ±0.10w 안 어두운 덩어리.
        // 머리카락 열은 세로로 길게 이어져 덩어리 높이 조건에서 탈락한다.
        // 176: 흰 단추가 실제로 보이는 판(175)에서는 어두운 덩어리가
        // 없어 중심을 못 잡고 트림·단추 마감이 통째로 건너뛰어졌다
        // (건너뜀 2). 옷 휘도보다 충분히 밝은 흰 덩어리도 단추로
        // 탐지한다. 같은 종류끼리만 flood해 셔츠 천으로 번지지 않는다.
        final int brightBtnLum = Math.max(195, clothLum + 60);
        int yBtn0 = Math.max(0, Math.round(apexY * h));
        int xLo = Math.max(0, Math.round((cx - 0.10f) * w));
        int xHi = Math.min(w - 1, Math.round((cx + 0.10f) * w));
        java.util.List<int[]> blobs = new java.util.ArrayList<>();
        boolean[] seen = new boolean[w * h];
        int maxBlobW = Math.max(10, Math.round(w * 0.035f));
        int maxBlobH = Math.max(10, Math.round(h * 0.035f));
        for (int y = yBtn0; y < shirtBottom; y++) {
            for (int x = xLo; x <= xHi; x++) {
                int i = y * w + x;
                if (seen[i] || !maskOpen(maskPx[i])) continue;
                if (fHair != null && maskOpen(fHair[i])) continue;
                boolean seedDark = lumOf(px[i]) < 85
                        && chromaOf(px[i]) < 45 && !isSkinLikePixel(px[i]);
                boolean seedBright = lumOf(px[i]) >= brightBtnLum
                        && chromaOf(px[i]) < 32 && !isSkinLikePixel(px[i]);
                if (!seedDark && !seedBright) continue;
                // flood fill
                java.util.ArrayDeque<Integer> stack =
                        new java.util.ArrayDeque<>();
                stack.push(i);
                seen[i] = true;
                int minX = x, maxX = x, minY = y, maxY = y, area = 0;
                long sumX = 0, sumY = 0;
                while (!stack.isEmpty()) {
                    int cur = stack.pop();
                    int curX = cur % w, curY = cur / w;
                    area++;
                    sumX += curX;
                    sumY += curY;
                    minX = Math.min(minX, curX);
                    maxX = Math.max(maxX, curX);
                    minY = Math.min(minY, curY);
                    maxY = Math.max(maxY, curY);
                    int[] nb = {cur - 1, cur + 1, cur - w, cur + w};
                    for (int n : nb) {
                        if (n < 0 || n >= w * h || seen[n]) continue;
                        int nx = n % w, ny = n / w;
                        if (nx < xLo || nx > xHi || ny < yBtn0) continue;
                        if (Math.abs(nx - curX) + Math.abs(ny - curY) != 1) {
                            continue;
                        }
                        if (!maskOpen(maskPx[n])) continue;
                        if (fHair != null && maskOpen(fHair[n])) continue;
                        boolean nDark = lumOf(px[n]) < 85
                                && chromaOf(px[n]) < 45
                                && !isSkinLikePixel(px[n]);
                        boolean nBright = lumOf(px[n]) >= brightBtnLum
                                && chromaOf(px[n]) < 32
                                && !isSkinLikePixel(px[n]);
                        if (seedDark ? !nDark : !nBright) continue;
                        seen[n] = true;
                        stack.push(n);
                    }
                }
                int bw = maxX - minX + 1, bh = maxY - minY + 1;
                if (area >= 12 && bw >= 4 && bh >= 4
                        && bw <= maxBlobW && bh <= maxBlobH
                        && area >= bw * bh * 0.35f) {
                    blobs.add(new int[]{Math.round(sumX / (float) area),
                            Math.round(sumY / (float) area),
                            Math.max(bw, bh)});
                }
            }
        }
        // 같은 열에 정렬된 덩어리만 단추로 인정한다.
        int centerPx = Math.round(cx * w);
        java.util.List<int[]> buttons = new java.util.ArrayList<>();
        if (!blobs.isEmpty()) {
            int[] xs = blobs.stream().mapToInt(b -> b[0]).sorted().toArray();
            int medX = xs[xs.length / 2];
            for (int[] b : blobs) {
                if (Math.abs(b[0] - medX) <= Math.max(4, w * 0.012f)) {
                    buttons.add(b);
                }
            }
            if (buttons.size() >= 2) centerPx = medX;
        }
        // 177: 단추 2개 탐지를 중심의 전제로 삼으면 흰 셔츠 위
        // 흰/회색 단추 판에서 매번 트림·단추가 통째로 사라진다
        // (176 건너뜀 10). 얼굴 기하 중심을 기본으로 쓰고, 단추가
        // 2개 이상 잡히면 그 열로, 1개면 그 x와 기하를 섞어 보정한다.
        boolean centerKnown = true;
        counts[7] = 2; // 기하 중심
        if (buttons.size() >= 2) {
            counts[7] = 1;
            // 179: 탐지 중심이 기하 중심에서 72px나 벗어나 트림이
            // 컵 쪽으로 침범했다(177). 탐지 중심은 기하 중심
            // ±3%폭 안에서만 인정하고, 넘으면 제한해 보정한다.
            int geomPx = Math.round(cx * w);
            int limit = Math.max(10, Math.round(w * 0.030f));
            if (Math.abs(centerPx - geomPx) > limit) {
                centerPx = geomPx + (centerPx > geomPx ? limit : -limit);
                counts[10] = 1; // 중심제한 적용
                counts[7] = 3;
            }
        } else if (buttons.size() == 1
                && Math.abs(buttons.get(0)[0] - centerPx) <= w * 0.08f) {
            centerPx = Math.round(buttons.get(0)[0] * 0.65f
                    + centerPx * 0.35f);
            counts[7] = 3;
        }
        // 183: 중심폴백(단추<2)에서는 얼굴 중심이 몸통 중심과
        // 어긋나 트림이 단추 열과 따로 놀았다(182). 옷 마스크
        // 몸통 중심을 재서 기하 중심과 섞는다(±6%폭 안만).
        if (buttons.size() < 2) {
            long sumX = 0; long cntX = 0;
            int ty0 = Math.max(0, Math.round(apexY * h));
            for (int y = ty0; y < shirtBottom; y += 2) {
                int rowMin = -1, rowMax = -1;
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    boolean o = fClothes != null ? maskOpen(fClothes[i])
                            : maskOpen(maskPx[i]);
                    if (!o || isSkinLikePixel(px[i])) continue;
                    if (rowMin < 0) rowMin = x;
                    rowMax = x;
                }
                if (rowMin >= 0 && rowMax - rowMin > w * 0.15f) {
                    sumX += (rowMin + rowMax) / 2;
                    cntX++;
                }
            }
            if (cntX >= 8) {
                int torsoPx = Math.round(sumX / (float) cntX);
                int geomPx = Math.round(cx * w);
                if (Math.abs(torsoPx - geomPx) <= w * 0.06f) {
                    centerPx = Math.round(torsoPx * 0.65f
                            + geomPx * 0.35f);
                }
            }
        }
        counts[4] = centerPx - Math.round(cx * w);
        if ((trim || whiteButtons) && counts[7] != 1) counts[5] |= 2;

        // 앞 이중트림: 단추 중심 양옆, V 꼭짓점 아래 플래킷 전체 길이.
        if (trim && centerKnown) {
            float off1 = 0.070f * faceW * w;
            float off2 = 0.112f * faceW * w;
            float half = Math.max(0.6f, w * 0.0012f); // 180 피클 얇은 이중선
            int y0 = Math.max(0, Math.round((apexY - 0.10f * faceH) * h));
            for (float off : new float[]{-off2, -off1, off1, off2}) {
                int xc = Math.round(centerPx + off);
                // 연속성: 칠할 수 있는 행 비율이 낮으면 줄을 건너뛴다.
                int okRows = 0;
                for (int y = y0; y < shirtBottom; y++) {
                    if (xc >= 0 && xc < w && paintable.test(y * w + xc)) {
                        okRows++;
                    }
                }
                int rows = Math.max(0, shirtBottom - y0);
                if (rows <= 0 || okRows < rows * 0.30f) {
                    counts[5] |= 4;
                    continue;
                }
                // 연속성 55% 이상이면 전체 길이, 미만이면 머리카락·컵에
                // 끊긴 구간을 빼고 긴 연속 구간만 칠한다(점선 방지).
                boolean fullLine = okRows >= rows * 0.55f;
                if (!fullLine) counts[5] |= 4;
                int minRun = Math.max(14, Math.round(rows * 0.10f));
                int runStart = -1;
                for (int y = y0; y <= shirtBottom; y++) {
                    boolean ok = y < shirtBottom && xc >= 0 && xc < w
                            && paintable.test(y * w + xc);
                    if (ok && runStart < 0) runStart = y;
                    if ((!ok || y == shirtBottom) && runStart >= 0) {
                        int runEnd = y;
                        if (fullLine || runEnd - runStart >= minRun) {
                            for (int yy = runStart; yy < runEnd; yy++) {
                                for (int x = xc - 1; x <= xc + 1; x++) {
                                    if (x < 0 || x >= w) continue;
                                    int i = yy * w + x;
                                    if (!paintable.test(i)) continue;
                                    float d = Math.abs(
                                            x - (centerPx + off));
                                    float alpha = d <= half
                                            ? FINISH180_TRIM_ALPHA
                                            : d <= half + 1f ? 0.20f : 0.08f;
                                    px[i] = blend(px[i],
                                            darken(px[i], 0.62f), alpha); // 185 트림 막대 방지
                                    counts[0]++;
                                }
                            }
                        }
                        runStart = -1;
                    }
                }
            }
        }

        // 흰 단추: 탐지된 덩어리를 재색하고, 탐지가 2개 미만이면
        // 플래킷 기하 간격으로 단추를 찍는다. 중심 픽셀이 옷이
        // 아니면(컵·손·피부) 그 단추는 건너뛴다.
        if (whiteButtons && centerKnown) {
            int btnColor = rgb(242, 242, 239);
            int ringColor = rgb(118, 118, 116);
            // 179: 탐지된 흰 점이 흩어져 단추 열로 안 읽혔다(177).
            // 중심선 일정 간격 단추 열을 항상 만들고, 중심에서 먼
            // 탐지 덩어리는 칠하지 않는다.
            java.util.List<int[]> paintButtons =
                    new java.util.ArrayList<>();
            for (int[] b : buttons) {
                if (Math.abs(b[0] - centerPx) <= Math.max(8, w * 0.02f)) {
                    paintButtons.add(new int[]{centerPx, b[1], b[2]});
                }
            }
            {

                float stepPx = 0.20f * faceH * h;
                float firstY = (apexY + 0.14f * faceH) * h;
                int synthR = Math.max(2, Math.round(w * 0.0055f)); // 180 피클 작게
                for (float yy = firstY; yy < shirtBottom - synthR;
                     yy += Math.max(18f, stepPx)) {
                    int by = Math.round(yy);
                    boolean overlap = false;
                    for (int[] b : paintButtons) {
                        if (Math.abs(b[1] - by) < stepPx * 0.45f) {
                            overlap = true;
                            break;
                        }
                    }
                    if (overlap) continue;
                    if (centerPx < 0 || centerPx >= w || by < 0 || by >= h) {
                        continue;
                    }
                    int ci = by * w + centerPx;
                    boolean centerOk = paintable.test(ci)
                            || (maskOpen(maskPx[ci])
                                    && (fClothes == null
                                            || maskOpen(fClothes[ci]))
                                    && (fHair == null
                                            || !maskOpen(fHair[ci]))
                                    && !isSkinLikePixel(px[ci])
                                    && chromaOf(px[ci]) < 42
                                    && lumOf(px[ci]) >= lumLo - 25);
                    if (!centerOk) continue;
                    paintButtons.add(new int[]{centerPx, by, synthR * 2});
                }
            }
            for (int[] b : paintButtons) {
                int rPx = Math.max(2, Math.min(Math.round(w * 0.0075f), Math.round(b[2] * 0.50f)));
                for (int y = b[1] - rPx - 2; y <= b[1] + rPx + 2; y++) {
                    if (y < 0 || y >= h) continue;
                    for (int x = b[0] - rPx - 2; x <= b[0] + rPx + 2; x++) {
                        if (x < 0 || x >= w) continue;
                        double d = Math.hypot(x - b[0], y - b[1]);
                        if (d > rPx + 1.5) continue;
                        int i = y * w + x;
                        if (!maskOpen(maskPx[i])) continue;
                        if (fHair != null && maskOpen(fHair[i])) continue;
                        if (isSkinLikePixel(px[i])) continue;
                        boolean dark = lumOf(px[i]) < 110
                                && chromaOf(px[i]) < 50;
                        // 176: 이미 흰 단추 픽셀은 옷 휘도 범위 밖이라
                        // paintable이 아니지만 단추 재색 대상이다.
                        boolean brightBtn = lumOf(px[i]) >= brightBtnLum
                                && chromaOf(px[i]) < 32;
                        if (!dark && !brightBtn && !paintable.test(i)) continue;
                        if (d <= rPx) {
                            // 180: 중심 밝고 가장자리 어두운 음영으로
                            // 흰 원 도장이 아니라 실제 단추처럼.
                            float t = rPx <= 0 ? 0f : (float) (d / rPx);
                            int btnLum = Math.min(226, clothLum + 74);
                            int shade = Math.round(btnLum - 58 * t * t);
                            int bc = rgb(shade, shade, shade - 3);
                            float feather = 1f - smoothstep(
                                    rPx - 1f, rPx + 0.5f, (float) d);
                            px[i] = blend(px[i], bc,
                                    FINISH180_BUTTON_ALPHA
                                            * Math.max(0.25f, feather));
                        } else {
                            px[i] = blend(px[i],
                                    darken(px[i], 0.72f), 0.32f);
                        }
                        counts[1]++;
                    }
                }
            }
        }

        // 소매 끝 검정 3줄: 실제 소매 밴드(옷 픽셀 연속 구간)를 찾고
        // 그 아래쪽 끝에만 줄을 입힌다. 밴드를 못 찾으면 건너뛴다.
        if (cuffStripes) {
            int yTop = Math.max(0, Math.round((jawY + 0.25f * faceH) * h));
            // 176: 소매 끝 탐색을 jaw+1.60×얼굴높이까지 넓힌다.
            // 얼굴이 작게 잡힌 판에서는 반소매 끝이 1.30 밖에 있었다.
            int yBot = Math.min(h - 1,
                    Math.round((jawY + 1.60f * faceH) * h));
            boolean cuffDetected = false;
            boolean cuffGeometry = false;
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                int sx0 = Math.round((cx + sgn * faceW * 0.55f) * w);
                int sx1 = Math.round((cx + sgn * faceW * 1.45f) * w);
                int xa = Math.max(0, Math.min(sx0, sx1));
                int xb = Math.min(w - 1, Math.max(sx0, sx1));
                if (xb - xa < w * 0.06f) { counts[5] |= 8; continue; }
                // 행별 옷 픽셀 비율과 피부 비율
                float[] clothFrac = new float[yBot - yTop + 1];
                float[] skinFrac = new float[yBot - yTop + 1];
                for (int y = yTop; y <= yBot; y++) {
                    int cloth = 0, skin = 0;
                    for (int x = xa; x <= xb; x++) {
                        int i = y * w + x;
                        // 176: 검은 레이스 소매는 옷 휘도 범위 밖이라
                        // paintable만 세면 소매 밴드 자체를 못 찾았다
                        // (175 건너뜀 8). 밴드 탐지는 마스크·옷 마스크
                        // 안 검은 천까지 세고, 실제 칠하기는 paintable만.
                        boolean darkCloth = maskOpen(maskPx[i])
                                && (fClothes == null || maskOpen(fClothes[i]))
                                && (fHair == null || !maskOpen(fHair[i]))
                                && !isSkinLikePixel(px[i])
                                && lumOf(px[i]) < lumHi
                                && chromaOf(px[i]) < 48;
                        if (paintable.test(i) || darkCloth) cloth++;
                        else if (isSkinLikePixel(px[i])) skin++;
                    }
                    clothFrac[y - yTop] = cloth / (float) (xb - xa + 1);
                    skinFrac[y - yTop] = skin / (float) (xb - xa + 1);
                }
                // 소매 끝 = 옷 비율이 높다가 피부로 떨어지는 마지막 경계
                int cuffEdge = -1;
                for (int y = yBot; y > yTop + 4; y--) {
                    float above = clothFrac[y - 3 - yTop];
                    float belowSkin = skinFrac[Math.min(yBot, y + 3) - yTop];
                    float belowCloth = clothFrac[Math.min(yBot, y + 3) - yTop];
                    // 183: 182는 소매 끝 경계를 못 찾아 3줄이 0이었다.
                    // 문턱을 낮추되 칠하기는 paintable 연속 구간만.
                    if (above >= 0.32f && belowCloth < 0.38f
                            && belowSkin >= 0.12f) {
                        cuffEdge = y;
                        break;
                    }
                }
                // 177: 밴드 경계를 못 찾아도 스캐폴드 씨앗과 같은
                // 소매 끝 기하 구간(jaw+0.68~0.95×얼굴높이)에 칠한다.
                // 실제 칠하기는 paintable 연속 구간만이라 피부·배경·
                // 머리카락·컵에는 줄이 생기지 않는다.
                // 180 피클: 기하 폴백은 아예 끈다. 밴드 미탐지면
                // 잘못 그은 막대보다 건너뜀이 낫다.
                boolean geometryBand = false;
                if (cuffEdge < 0) {
                    // 183: 탐지 실패 시 소매 끝 기하 구간 하단에
                    // 얇게만 긋는다. 179 막대와 달리 alpha를 낮추고
                    // paintable 연속 구간 안에서만 칠한다.
                    cuffEdge = Math.min(yBot,
                            Math.round((jawY + 0.95f * faceH) * h));
                    geometryBand = true;
                    cuffGeometry = true;
                } else {
                    cuffDetected = true;
                }
                float bandH = 0.12f * faceH * h; // 180 얇은 밴드
                int bandTop = Math.max(yTop, Math.round(cuffEdge - bandH));
                long beforeSide = counts[2];
                for (int y = bandTop; y <= cuffEdge; y++) {
                    float rel = (y - bandTop) / Math.max(1f, bandH);
                    float frac = rel * 3f - (float) Math.floor(rel * 3f);
                    if (frac >= 0.30f) continue; // 180 줄 점유율 하향
                    // 연속 옷 구간(run) 안에서만 칠한다.
                    int runStart = -1;
                    for (int x = xa; x <= xb + 1; x++) {
                        boolean ok = x <= xb && paintable.test(y * w + x);
                        if (ok && runStart < 0) runStart = x;
                        if (!ok && runStart >= 0) {
                            if (x - runStart >= Math.max(14, w * 0.030f)) {
                                for (int px2 = runStart + 4; px2 < x - 4;
                                     px2++) {
                                    int i = y * w + px2;
                                    px[i] = blend(px[i],
                                            darken(px[i], 0.45f),
                                            geometryBand
                                                    ? FINISH180_CUFF_GEOM_ALPHA
                                                    : FINISH180_CUFF_ALPHA);
                                    counts[2]++;
                                }
                            }
                            runStart = -1;
                        }
                    }
                }
                if (counts[2] == beforeSide) counts[5] |= 8;
            }
            counts[8] = cuffDetected && cuffGeometry ? 3
                    : cuffDetected ? 1 : cuffGeometry ? 2 : 0;
            if (counts[2] > 0) counts[5] &= ~8L;
        }

        // 레이스 테두리: V 경계에서 피부→옷 전환이 실제로 있는 행에만
        // 옷 쪽 4px을 칠한다. 176은 옷휘도+42 밝은색을 alpha 0.42로
        // 얹어 773px을 칠하고도 흰 셔츠 위에서 보이지 않았다. 177은
        // 경계 첫 줄을 어두운 레이스 실, 다음 줄들을 밝은 레이스로
        // 번갈아 칠해 회색 셔츠·피부 양쪽에서 목선만 보이게 한다.
        // 소매에는 칠하지 않는다.
        if (lace) {
            int laceDark = rgb(48, 44, 52);
            int laceLight = rgb(236, 230, 236);
            int y0 = Math.max(0, Math.round((jawY + 0.18f * faceH) * h));
            int y1 = Math.min(h - 1, Math.round(apexY * h));
            int edgeRows = 0;
            java.util.List<int[]> edgePts = new java.util.ArrayList<>();
            for (int y = y0; y <= y1; y++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int start = Math.round(cx * w);
                    int limit = Math.round((cx + sgn * faceW * 0.55f) * w);
                    int edge = -1;
                    boolean sawSkin = false;
                    for (int x = start; sgn > 0 ? x <= limit : x >= limit;
                         x += sgn) {
                        if (x < 0 || x >= w) break;
                        int i = y * w + x;
                        if (isSkinLikePixel(px[i])) { sawSkin = true; continue; }
                        if (sawSkin && paintable.test(i)) { edge = x; break; }
                        if (sawSkin && lumOf(px[i]) < 85
                                && chromaOf(px[i]) < 45
                                && maskOpen(maskPx[i])
                                && (fClothes == null || maskOpen(fClothes[i]))
                                && (fHair == null || !maskOpen(fHair[i]))) {
                            edge = x; break; // 이미 생긴 어두운 레이스 실
                        }
                        if (sawSkin && lumOf(px[i]) < lumLo) break; // 머리카락
                    }
                    if (edge >= 0) {
                        edgeRows++;
                        edgePts.add(new int[]{edge, y, sgn});
                    }
                }
            }
            int rows = Math.max(1, (y1 - y0 + 1) * 2);
            if (edgeRows < rows * 0.35f) { // 183 기하 보완 적극
                // 기하 V 경계 보완: 안쪽이 피부이고 바깥쪽이 옷인
                // 행만 추가한다. 경계가 어긋난 행은 칠하지 않는다.
                java.util.Set<Long> have = new java.util.HashSet<>();
                for (int[] p : edgePts) have.add(((long) p[1] << 2)
                        + (p[2] > 0 ? 1 : 0));
                for (int y = y0; y <= y1; y++) {
                    float ny = (y + 0.5f) / h;
                    float t = (ny - jawY)
                            / Math.max(0.0001f, apexY - jawY);
                    float half = 0.34f * faceW * (1f - t);
                    for (int sgn = -1; sgn <= 1; sgn += 2) {
                        long key = ((long) y << 2) + (sgn > 0 ? 1 : 0);
                        if (have.contains(key)) continue;
                        int edge = Math.round((cx + sgn * half) * w);
                        int inside = edge - sgn * Math.max(2, w / 160);
                        if (edge < 0 || edge >= w || inside < 0
                                || inside >= w) continue;
                        // 185 피클: 밝은 회색 옷을 피부로 오인해 목선 아닌 곳에
                        // 레이스를 그리지 않게 피부 판정만 인정한다.
                        boolean insideSkin = isSkinLikePixel(px[y * w + inside]);
                        if (insideSkin
                                && paintable.test(y * w + edge)) {
                            edgePts.add(new int[]{edge, y, sgn});
                            edgeRows++;
                        }
                    }
                }
            }
            // 180 피클: 변별 x=a+b*y 최소제곱 직선 피팅, ±2px 넘는
            // 행은 버리고 칠하기도 피팅 x로 한다.
            {
                java.util.List<int[]> fitted = new java.util.ArrayList<>();
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    double n = 0, sy = 0, sx = 0, syy = 0, sxy = 0;
                    for (int[] pt : edgePts) {
                        if (pt[2] != sgn) continue;
                        n++; sy += pt[1]; sx += pt[0];
                        syy += (double) pt[1] * pt[1];
                        sxy += (double) pt[1] * pt[0];
                    }
                    if (n < 4) continue;
                    double den = n * syy - sy * sy;
                    double b = den == 0 ? 0 : (n * sxy - sy * sx) / den;
                    double a0 = (sx - b * sy) / n;
                    for (int[] pt : edgePts) {
                        if (pt[2] != sgn) continue;
                        int fx = (int) Math.round(a0 + b * pt[1]);
                        if (Math.abs(pt[0] - fx) > 2) continue;
                        fitted.add(new int[]{fx, pt[1], sgn});
                    }
                }
                if (!fitted.isEmpty()) {
                    edgePts = fitted;
                    edgeRows = fitted.size();
                }
            }
            counts[9] = edgeRows;
            if (edgeRows < Math.max(10, rows * 0.10f)) { // 183: 182 레이스행43으로 통째로 건너뜀
                counts[5] |= 16;
            } else {
                for (int[] p : edgePts) {
                    // 179: 641px을 칠하고도 안 보였다(177). 폭을
                    // 6px로 넓히고 대비를 키워 목선만 읽히게 한다.
                    for (int k = 0; k < FINISH180_LACE_WIDTH; k++) {
                        int x = p[0] + p[2] * k;
                        if (x < 0 || x >= w) continue;
                        int i = p[1] * w + x;
                        boolean laceOk = paintable.test(i)
                                || (maskOpen(maskPx[i])
                                        && (fClothes == null
                                                || maskOpen(fClothes[i]))
                                        && (fHair == null
                                                || !maskOpen(fHair[i]))
                                        && !isSkinLikePixel(px[i])
                                        && chromaOf(px[i]) < 48
                                        && lumOf(px[i]) >= lumLo - 30
                                        && lumOf(px[i]) <= lumHi + 30);
                        if (!laceOk) continue;
                        // 180 피클: 번갈기 제거, 같은 톤 연속선.
                        if (clothLum >= 110) {
                            px[i] = blend(px[i], darken(px[i],
                                    fallback181 ? 0.55f : 0.62f),
                                    fallback181 ? 0.50f : 0.42f);
                        } else {
                            int v = Math.min(255, lumOf(px[i]) + 42);
                            px[i] = blend(px[i], rgb(v, v, v),
                                    fallback181 ? 0.50f : 0.42f);
                        }
                        counts[3]++;
                    }
                }
                if (counts[3] == 0) counts[5] |= 16;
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
