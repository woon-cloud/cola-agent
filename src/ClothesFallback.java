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
        boolean[] out = new boolean[w * h];
        if (w <= 0 || h <= 0 || faceW <= 0f) return out;
        float top = jawY + 0.02f;
        if (top >= 0.98f) return out;
        float halfTop = Math.min(0.48f, 0.55f * faceW);
        float halfBottom = Math.min(0.48f, 1.05f * faceW);
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            if (ny < top) continue;
            float t = Math.min(1f, (ny - top) / Math.max(0.01f, 1f - top));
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
