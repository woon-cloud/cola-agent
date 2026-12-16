package kr.personalagent.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 159 경계 사례(클릭이): 손목 띠 옷 비율.
 *
 * 위치만으로 초록을 제외하면 바깥 녹색 소매가 배경처럼 빠지고 안쪽
 * 녹색 배경이 옷처럼 남는다. 그래서 같은 높이 띠의 양쪽 먼 바깥
 * (|dx|>0.44)에서 배경 기준색(중앙값)을 재고, 그 색과 가까운 픽셀만
 * 배경으로 제외한다. 회색 배경도 같은 방식으로 제외된다.
 *
 * 남은 한계(색만으로 구분 불가): 배경과 같은 색의 소매는 배경으로
 * 빠질 수 있고, 안쪽 회색 배경은 회색 셔츠를 지키기 위해 옷으로
 * 센다. 합성 하네스가 이 한계를 숫자로 고정한다.
 */
public final class WristClothRatio {
    private WristClothRatio() {
    }

    private static boolean skin(int r, int g, int b) {
        return r > g && g > b && r - b >= 25 && r - b <= 130 && r >= 90;
    }

    private static int median(List<Integer> values) {
        if (values.isEmpty()) return -1;
        Collections.sort(values);
        return values.get(values.size() / 2);
    }

    /** side: -1 왼쪽, +1 오른쪽. 배경 기준색 {r,g,b} 또는 null. */
    private static int[] backgroundRef(int[] px, int w, int h,
                                       float fcx, float jaw, int side) {
        List<Integer> rs = new ArrayList<>();
        List<Integer> gs = new ArrayList<>();
        List<Integer> bs = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            float ny = (float) y / h;
            if (ny < jaw + 0.24f || ny > jaw + 0.40f) continue;
            for (int x = 0; x < w; x++) {
                float dx = (float) x / w - fcx;
                if (Math.abs(dx) <= 0.44f || (side < 0) != (dx < 0)) continue;
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                if (skin(r, g, b)) continue;
                rs.add(r);
                gs.add(g);
                bs.add(b);
            }
        }
        if (rs.size() < 8) return null;
        return new int[]{median(rs), median(gs), median(bs)};
    }

    public static float ratio(int[] px, int w, int h, float fcx, float jaw) {
        if (px == null || w <= 0 || h <= 0 || px.length < w * h) return 0.45f;
        int[] bgLeft = backgroundRef(px, w, h, fcx, jaw, -1);
        int[] bgRight = backgroundRef(px, w, h, fcx, jaw, 1);
        long total = 0, cloth = 0;
        for (int y = 0; y < h; y++) {
            float ny = (float) y / h;
            if (ny < jaw + 0.24f || ny > jaw + 0.40f) continue;
            for (int x = 0; x < w; x++) {
                float dx = (float) x / w - fcx;
                float adx = Math.abs(dx);
                if (adx < 0.24f || adx > 0.40f) continue;
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                if (skin(r, g, b)) {
                    total++;
                    continue;
                }
                boolean green = g > r + 12 && g > b + 8;
                int[] bg = dx < 0 ? bgLeft : bgRight;
                boolean bgLike = false;
                if (bg != null) {
                    int dr = r - bg[0], dg = g - bg[1], db = b - bg[2];
                    bgLike = dr * dr + dg * dg + db * db <= 36 * 36;
                }
                // 배경색과 같으면 제외하되, 안쪽 회색은 회색 셔츠일 수
                // 있어 옷으로 센다(안쪽 초록 배경은 제외).
                if (bgLike && (adx > 0.32f || green)) continue;
                // 배경 기준을 못 잰 경우의 옛 규칙: 바깥 초록만 제외.
                if (bg == null && green && adx > 0.32f) continue;
                total++;
                cloth++;
            }
        }
        return total == 0 ? 0.45f : (float) cloth / total;
    }
}
