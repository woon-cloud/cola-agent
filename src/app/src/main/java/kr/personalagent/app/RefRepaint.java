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

    /** 프롬프트 옷 색 → 중화 채움색(RGB packed). 색을 못 찾으면 중간 회색. */
    public static int fillColorFor(String prompt) {
        String color = RefDeepVPass.garmentColor(
                prompt == null ? "" : prompt.toLowerCase(Locale.ROOT));
        switch (color) {
            case "light gray": return rgb(178, 182, 186);
            case "dark gray": return rgb(96, 100, 104);
            case "medium gray": return rgb(158, 162, 166);
            case "charcoal": return rgb(110, 114, 118);
            case "gray": return rgb(150, 154, 158);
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
            default: return rgb(160, 160, 160);
        }
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * init 픽셀 배열에서 마스크(최대 채널>32) 안쪽만 채움색으로 바꾼다.
     * 바꾼 픽셀 수를 돌려준다. 배열 길이가 다르면 아무것도 하지 않는다.
     */
    public static long neutralize(int[] initPx, int[] maskPx, int fillColor) {
        if (initPx == null || maskPx == null || initPx.length != maskPx.length) return 0;
        long changed = 0;
        for (int i = 0; i < initPx.length; i++) {
            int v = Math.max((maskPx[i] >> 16) & 0xFF,
                    Math.max((maskPx[i] >> 8) & 0xFF, maskPx[i] & 0xFF));
            if (v > 32) {
                initPx[i] = fillColor;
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
}
