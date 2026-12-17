package kr.personalagent.app;

/**
 * 174: 얼굴 클로즈업 구도에서 옷 세그 비율이 작아(2.7%) 시작 전에
 * 중단되던 문제. 옷을 전혀 못 찾은 극단에서만 중단하고, 작게라도
 * 찾으면 얼굴 아래 몸통 영역을 추정해 진행한다. 순수 클래스라
 * 합성 하네스로 검증할 수 있다.
 */
public final class ClothesFallback {
    /** 이 미만이면 옷을 전혀 못 찾은 것으로 보고 중단한다. */
    public static final float ABORT_PCT = 0.05f;
    /** 기존 게이트 문턱. 이 미만이면 추정 폴백으로 진행한다. */
    public static final float FALLBACK_PCT = 3.0f;

    private ClothesFallback() {}

    public static boolean shouldAbort(float clothesPct) {
        return clothesPct < ABORT_PCT;
    }

    public static boolean isFallback(float clothesPct) {
        return clothesPct >= ABORT_PCT && clothesPct < FALLBACK_PCT;
    }

    /**
     * 175: 추정 몸통 하단(트림 좌표 비율). 174 실기기에서 추정
     * 사다리꼴이 이미지 바닥까지 내려가 하반신·핫팬츠·다리까지
     * 생성됐다(하단피부 53.1). 원래 옷 세그가 있던 범위 근처로
     * 제한하되, 세그가 바닥까지 닿아 있어도 턱+0.34(하단피부
     * 측정 구간 턱+0.38보다 위)를 넘지 않는다. 얼굴 클로즈업에서는
     * 보이는 몸통까지만 추정한다.
     */
    public static float estimateBottom(float jawY, float clothesBottomY) {
        float cap = jawY + 0.34f;
        float floor = jawY + 0.18f;
        float fromClothes = clothesBottomY + 0.05f;
        float bottom = Math.min(cap, Math.max(floor, fromClothes));
        return Math.max(jawY + 0.05f, Math.min(1f, bottom));
    }

    /**
     * 얼굴 아래 몸통 추정 마스크(트림 좌표 비율 입력).
     * 턱 아래에서 어깨선 곡선을 따라 넓어지는 사다리꼴이며,
     * 얼굴·머리카락 보호 픽셀과 옆쪽 팔 피부는 절대 포함하지 않는다.
     * 중앙 가슴 피부(|dx|<=0.30×얼굴폭)는 쐐기와 같은 기준으로 연다.
     */
    public static boolean[] estimate(int w, int h, float faceCx, float faceW,
                                     float jawY, boolean[] faceProtected,
                                     boolean[] hairProtected,
                                     boolean[] armProtected,
                                     boolean[] bodySkin) {
        return estimate(w, h, faceCx, faceW, jawY, 1f, faceProtected,
                hairProtected, armProtected, bodySkin);
    }

    /** 175: bottomY 아래로는 추정하지 않는다(하반신 생성 방지). */
    public static boolean[] estimate(int w, int h, float faceCx, float faceW,
                                     float jawY, float bottomY,
                                     boolean[] faceProtected,
                                     boolean[] hairProtected,
                                     boolean[] armProtected,
                                     boolean[] bodySkin) {
        boolean[] out = new boolean[w * h];
        if (w <= 0 || h <= 0 || faceW <= 0f) return out;
        float top = jawY + 0.02f;
        float bottom = Math.max(top, Math.min(1f, bottomY));
        if (top >= 0.98f || bottom <= top) return out;
        float halfTop = Math.min(0.48f, 0.55f * faceW);
        float halfBottom = Math.min(0.48f, 1.05f * faceW);
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < top || ny > bottom) continue;
            float t = Math.min(1f, (ny - top) / Math.max(0.01f, bottom - top));
            float half = halfTop + (halfBottom - halfTop) * t;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float nx = (x + 0.5f) / w;
                float adx = Math.abs(nx - faceCx);
                if (adx > half) continue;
                // 어깨선: 중심에서 멀수록 시작 높이가 내려간다(목·어깨 곡선).
                float shoulderY = top + 0.16f * Math.max(0f, adx / faceW - 0.30f);
                if (ny < shoulderY) continue;
                if (faceProtected[i] || hairProtected[i]) continue;
                boolean lateralArmSkin = bodySkin[i] && adx > 0.30f * faceW;
                if (lateralArmSkin) continue;
                if (armProtected[i] && adx > 0.30f * faceW) continue;
                out[i] = true;
            }
        }
        return out;
    }
}
