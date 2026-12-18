package kr.personalagent.app;

/**
 * 198: 이미지 후처리 단계별 진단 계측(순수 함수).
 *
 * GPT 의견(cola-agent-dev 이슈 #5)으로, 생성 모델·seed·마스크·
 * 프롬프트를 고정하고 같은 중간 결과를 재사용해 scaffoldFill →
 * upperGuard176 → colorGuard177 → finish173 각 단계 전후를
 * 기기 내부에서만 비교한다. 중간 이미지는 어디에도 보내지 않고
 * 기록 복사에는 이 클래스가 만든 숫자만 남는다.
 *
 * 마스크 규약은 RefRepaint.maskOpen과 같다: RGB 최대값 > 32면
 * 편집 구역, 1..32는 경계 페더 구간으로 따로 센다.
 */
public final class PostDiag198 {
    private PostDiag198() {}

    public static final class Metrics {
        public long changed;
        public double changedPct;
        public long outsideChanged;
        public long featherChanged;
        public double edgeJumpBefore;
        public double edgeJumpAfter;
        public double flatBeforePct;
        public double flatAfterPct;
        public double lumCorr;
        public double meanAbsLumDiff;
    }

    static int maskValue(int pixel) {
        return Math.max((pixel >> 16) & 0xFF,
                Math.max((pixel >> 8) & 0xFF, pixel & 0xFF));
    }

    static boolean maskOpen(int pixel) {
        return maskValue(pixel) > 32;
    }

    static int lum(int pixel) {
        int r = (pixel >> 16) & 0xFF;
        int g = (pixel >> 8) & 0xFF;
        int b = pixel & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    /**
     * 단계 전후 픽셀 비교. 배열이 없거나 크기가 다르면 null.
     * 평탄 비율은 마스크 안 픽셀 중 오른쪽·아래 이웃과의 휘도차가
     * 모두 2 이하인 비율이다(평면 패치 탐지용).
     */
    public static Metrics compare(int[] before, int[] after, int[] mask,
                                  int w, int h) {
        if (before == null || after == null || mask == null
                || w <= 0 || h <= 0) return null;
        int n = w * h;
        if (before.length < n || after.length < n || mask.length < n) {
            return null;
        }
        Metrics m = new Metrics();
        long maskCount = 0;
        long flatBefore = 0, flatAfter = 0, flatBase = 0;
        double sumB = 0, sumA = 0, sumBB = 0, sumAA = 0, sumBA = 0;
        double absDiff = 0;
        double edgeB = 0, edgeA = 0;
        long edgePairs = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                boolean open = maskOpen(mask[i]);
                if ((before[i] & 0xFFFFFF) != (after[i] & 0xFFFFFF)) {
                    m.changed++;
                    if (!open) {
                        if (maskValue(mask[i]) > 0) m.featherChanged++;
                        else m.outsideChanged++;
                    }
                }
                if (open) {
                    maskCount++;
                    int lb = lum(before[i]);
                    int la = lum(after[i]);
                    sumB += lb; sumA += la;
                    sumBB += (double) lb * lb;
                    sumAA += (double) la * la;
                    sumBA += (double) lb * la;
                    absDiff += Math.abs(la - lb);
                    if (x + 1 < w && y + 1 < h) {
                        flatBase++;
                        if (Math.abs(lum(before[i + 1]) - lb) <= 2
                                && Math.abs(lum(before[i + w]) - lb) <= 2) {
                            flatBefore++;
                        }
                        if (Math.abs(lum(after[i + 1]) - la) <= 2
                                && Math.abs(lum(after[i + w]) - la) <= 2) {
                            flatAfter++;
                        }
                    }
                }
                // 마스크 경계를 넘는 이웃 쌍의 휘도 점프(경계 불연속).
                if (x + 1 < w && open != maskOpen(mask[i + 1])) {
                    edgeB += Math.abs(lum(before[i]) - lum(before[i + 1]));
                    edgeA += Math.abs(lum(after[i]) - lum(after[i + 1]));
                    edgePairs++;
                }
                if (y + 1 < h && open != maskOpen(mask[i + w])) {
                    edgeB += Math.abs(lum(before[i]) - lum(before[i + w]));
                    edgeA += Math.abs(lum(after[i]) - lum(after[i + w]));
                    edgePairs++;
                }
            }
        }
        m.changedPct = m.changed * 100.0 / Math.max(1, n);
        m.edgeJumpBefore = edgePairs == 0 ? 0 : edgeB / edgePairs;
        m.edgeJumpAfter = edgePairs == 0 ? 0 : edgeA / edgePairs;
        m.flatBeforePct = flatBase == 0 ? 0
                : flatBefore * 100.0 / flatBase;
        m.flatAfterPct = flatBase == 0 ? 0
                : flatAfter * 100.0 / flatBase;
        m.meanAbsLumDiff = maskCount == 0 ? 0 : absDiff / maskCount;
        if (maskCount > 1) {
            double cov = sumBA - sumB * sumA / maskCount;
            double varB = sumBB - sumB * sumB / maskCount;
            double varA = sumAA - sumA * sumA / maskCount;
            m.lumCorr = (varB <= 0 || varA <= 0) ? 1.0
                    : cov / Math.sqrt(varB * varA);
        } else {
            m.lumCorr = 1.0;
        }
        return m;
    }

    /** 단계 한 줄 표기. 평탄 비율이 늘면 경고 표시를 붙인다. */
    public static String format(String stage, Metrics m, long ms) {
        if (m == null) return stage + "[측정불가·" + ms + "ms]";
        return String.format(java.util.Locale.US,
                "%s[변경%d(%.1f%%)·마스크밖%d·페더%d·경계점프%.1f→%.1f"
                        + "·평탄%.1f→%.1f%%%s·명암상관%.3f·휘도차%.1f·%dms]",
                stage, m.changed, m.changedPct, m.outsideChanged,
                m.featherChanged, m.edgeJumpBefore, m.edgeJumpAfter,
                m.flatBeforePct, m.flatAfterPct,
                m.flatAfterPct > m.flatBeforePct + 1.0 ? "·평탄증가⚠" : "",
                m.lumCorr, m.meanAbsLumDiff, ms);
    }
}
