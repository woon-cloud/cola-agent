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
        // 176(피클 비차단): 옛 clamp는 jaw가 낮으면 cap이 1을 넘어
        // 마지막 min(1f)가 floor보다 먼저 걸리는 등 실제로는 무효였다.
        // cap/floor를 먼저 프레임 안으로 접어 clamp가 항상 유효하게 한다.
        float cap = Math.min(1f, jawY + 0.34f);
        float floor = Math.min(cap, jawY + 0.18f);
        float fromClothes = clothesBottomY + 0.05f;
        return Math.min(cap, Math.max(floor, fromClothes));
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

    /**
     * 181: 가로 피부 run 보호(182에서 전제 정정). 중심 bodySkin은 기존
     * lateral 예외(adx>0.30faceW)에 안 걸려 추정 마스크와 쐐기가
     * 삼켰다(180 neckSkin5.6·컵/전완 붕괴). 가로 연속 run이
     * 0.35×얼굴폭 이상인 bodySkin을 armCross로 본다.
     */
    public static boolean[] armCrossMask(boolean[] bodySkin, int w, int h,
                                         float faceWfrac) {
        boolean[] out = new boolean[w * h];
        if (bodySkin == null || bodySkin.length != w * h
                || faceWfrac <= 0f) return out;
        int minRun = Math.max(8, Math.round(0.35f * faceWfrac * w));
        for (int y = 0; y < h; y++) {
            int run = 0;
            for (int x = 0; x <= w; x++) {
                boolean on = x < w && bodySkin[y * w + x];
                if (on) { run++; continue; }
                if (run >= minRun) {
                    for (int k = x - run; k < x; k++) out[y * w + k] = true;
                }
                run = 0;
            }
        }
        return out;
    }

    /**
     * 181: fallback에서 armCross와 목 띠 bodySkin을 생성
     * 마스크와 옷 마스크 양쪽에서 제외한다. 목 띠는 neckSkin
     * 측정 구간(adxFace0.45~0.90, jaw~jaw+0.20)과 같은 구간이며
     * 실제 옷 픽셀은 지킨다. 제외한 픽셀 수 반환.
     */
    public static long protectFallback181(boolean[] chosen,
                                          boolean[] effectiveClothes,
                                          boolean[] bodySkin,
                                          boolean[] clothes,
                                          int w, int h, float cx,
                                          float faceWfrac, float jawY) {
        if (chosen == null || bodySkin == null || chosen.length != w * h
                || bodySkin.length != w * h || faceWfrac <= 0f) return 0;
        boolean[] armCross = armCrossMask(bodySkin, w, h, faceWfrac);
        long removed = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!bodySkin[i]) continue;
                float adxFace = Math.abs((x + 0.5f) / w - cx) / faceWfrac;
                boolean neckBand = ny >= jawY && ny <= jawY + 0.20f
                        && adxFace >= 0.45f && adxFace <= 0.90f
                        && (clothes == null || !clothes[i]);
                if (!armCross[i] && !neckBand) continue;
                if (chosen[i]) { chosen[i] = false; removed++; }
                if (effectiveClothes != null
                        && effectiveClothes.length == w * h) {
                    effectiveClothes[i] = false;
                }
            }
        }
        return removed;
    }

    /**
     * 182 정정: 원본은 팔짱이 아니라 셀카로 한쪽 팔을 뻗고 다른
     * 손에 컵을 든 구도였다. 180 팔짱은 생성 붕괴다. armCross
     * 가로 run만 지키면 원본 팔·손 피부 일부가 추정 마스크에 남아
     * 모델이 없는 팔을 새로 그릴 수 있다. fallback에서는 중앙
     * 가슴 코어(|dx|<=0.30faceW, jaw~jaw+0.22) 밖 bodySkin을
     * 전부 생성/옷 마스크에서 제외해 원본 팔 자세·손·목·어깨
     * 피부를 그대로 둔다. 제외 픽셀 수 반환.
     */
    public static long protectFallback182(boolean[] chosen,
                                          boolean[] effectiveClothes,
                                          boolean[] bodySkin,
                                          int w, int h, float cx,
                                          float faceWfrac, float jawY) {
        if (chosen == null || bodySkin == null || chosen.length != w * h
                || bodySkin.length != w * h || faceWfrac <= 0f) return 0;
        long removed = 0;
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!bodySkin[i]) continue;
                float adxFace = Math.abs((x + 0.5f) / w - cx) / faceWfrac;
                boolean chestCore = adxFace <= 0.30f
                        && ny >= jawY && ny <= jawY + 0.22f;
                if (chestCore) continue;
                if (chosen[i]) { chosen[i] = false; removed++; }
                if (effectiveClothes != null
                        && effectiveClothes.length == w * h) {
                    effectiveClothes[i] = false;
                }
            }
        }
        return removed;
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
        // 176: 175 실기기 상단 검은 브라형+레이스 소매의 구조 원인.
        // 추정 사다리꼴 상단 반폭 0.55×얼굴폭은 어깨·소매 캡
        // (약 0.8~1.0×얼굴폭)보다 좁아 어깨·소매가 생성 마스크 밖에
        // 남았고, 원본 검은 긴소매가 그대로 복원됐다. 상단을 어깨
        // 폭까지 넓히되 얼굴·머리카락·옆쪽 팔 피부 보호는 그대로다.
        float halfTop = Math.min(0.48f, 0.92f * faceW);
        float halfBottom = Math.min(0.48f, 1.18f * faceW);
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
                float shoulderY = top + 0.10f * Math.max(0f, adx / faceW - 0.45f);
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
