package kr.personalagent.app;

/**
 * 참고 옷 사진 → 옷 속성(성별 힌트·종류·넥라인·소매·하의·기장·재질·패턴·색) 추출(초안).
 *
 * 폰 안에서만 계산한다(외부 전송 없음). 두 단계로 쓴다.
 *
 *  A단계(있으면 최우선): AutoSegmentation.Result의 clothesMask·faceBox·jaw를 받는다.
 *     MediaPipe selfie multiclass가 옷/얼굴/머리 마스크를 이미 만들어 두므로 좌표가 정확하다.
 *  B단계(폴백): 마스크가 없거나 실패하면 픽셀만으로 배경·피부·옷을 나눈다.
 *     지금 ExampleClothing.designPhrases가 하는 일을 넓힌 것이고 정확도는 A보다 낮다.
 *
 * 핵심 발상은 "목선 곡선"이다. 어깨선 아래에서 열마다 '옷이 처음 나타나는 y'를 모으면
 * V(가운데만 깊다)·스퀘어(가운데가 평평한 단)·라운드(완만한 곡선)·하이넥(어깨선 바로 아래)·
 * 튜브톱(가슴 위 전체가 피부)·오프숄더(양쪽 어깨가 피부)가 모양으로 갈린다.
 * 기존 코드의 띠 평균 방식은 상반신 클로즈업에서 무너졌는데(116), 곡선은 그 경우에도 남는다.
 *
 * 주의: 여기 임계값은 합성 도형으로 배관을 확인한 값이다. 실제 사진 보정은
 * 폰에서 [옷 분석] 진단 카드로 사진별 속성을 찍어 승운님이 보고 고치는 절차가 필요하다.
 * 개인 사진은 테스트에 쓰지 않는다.
 */
public final class OutfitAnalyzer {
    private OutfitAnalyzer() {}

    // ── 입력 ────────────────────────────────────────────────────────
    public static final class Input {
        public int[] px;          // ARGB, 행 우선
        public int w, h;
        public byte[] cloth;      // 옵션: 0=아님, 255=옷 (mw*mh)
        public int mw, mh;
        public float[] faceBox;   // 옵션: {x, y, w, h} 0~1
        public float jawY;        // 옵션: 0~1

        public Input(int[] px, int w, int h) { this.px = px; this.w = w; this.h = h; }

        public Input withMask(byte[] cloth, int mw, int mh) {
            this.cloth = cloth; this.mw = mw; this.mh = mh; return this;
        }

        public Input withFace(float[] faceBox, float jawY) {
            this.faceBox = faceBox; this.jawY = jawY; return this;
        }
    }

    // ── 출력 ────────────────────────────────────────────────────────
    public static final class Attrs {
        public String genderHint = "";      // "F" | "M" | ""
        public String top = "unknown";      // dress/blouse/shirt/knit/suit/coat/hoodie/pajama/top
        public String neck = "unknown";     // deep_v/v/square/round/high/tube/halter/off_shoulder/one_shoulder
        public float neckDepth = 0f;        // 어깨선 대비 파인 깊이(0~1)
        public String sleeve = "unknown";   // long/short/sleeveless
        public String bottom = "unknown";   // skirt/pants/none
        public String length = "unknown";   // mini/midi/maxi/top
        public String[] materials = new String[0];
        public String[] patterns = new String[0];
        public String color = "";
        public float confNeck = 0f, confSleeve = 0f, confBottom = 0f, confGender = 0f;
        public float sleeveUpper = 0f, sleeveLower = 0f; // 진단용 비율
        public String diag = "";
        /** 163: 크롭 강등(conf 전부 0.3 이하) 여부. 진단용. */
        public boolean demoted = false;
        /** 164: 플래킷 양옆 세로 두 줄 점수(0~1)와 중심 오프셋(폭 비율). 진단용. */
        public double stripeScore = 0;
        public double stripeOffset = 0;
        /** 168: 소매 끝 검정 줄무늬 점수(0~1)와 흰 단추 검출 개수. 진단용. */
        public double cuffStripeScore = 0;
        public int whiteButtonCount = 0;
        /** 169: V 아래 레이스 브라 가장자리 점수(0~1). 진단용. */
        public double laceBraScore = 0;
        /** 172: 옷 밝기 상위 분위 휘도. 색 상향 판정 진단용. */
        public int brightLum = 0;

        /** 프롬프트에 붙일 영어 특징. null/빈 문자열이면 아무것도 못 뽑은 것. */
        public String toEnglish() {
            StringBuilder sb = new StringBuilder();
            // 154(피클 02:36): 분석기 색(clothColor)이 프롬프트에 아예 안 들어가
            // 회색 참고옷이 룩 기본색(cream)으로 바뀌던 경로를 닫는다. 색이 맨 앞이다.
            if (color != null && !color.trim().isEmpty()) add(sb, color.trim());
            // 크롭 강등(conf 전부 0.3)이면 재질·종류는 단정하지 않는다.
            // 168: 단, 줄무늬·흰 단추 패턴은 좌표계가 아니라 픽셀 증거라
            // 강등에서도 방출한다. 167 stripeTok=0의 한 갈래가 여기서
            // 검출된 패턴까지 버려진 것이었다.
            boolean demoted = confNeck <= 0.3f && confSleeve <= 0.3f && confBottom <= 0.3f;
            this.demoted = demoted;
            if (demoted) {
                for (String pat : patterns) {
                    if (pat.contains("stripe") || pat.contains("white buttons")
                            || pat.contains("lace bra")) {
                        add(sb, pat);
                    }
                }
                return sb.toString();
            }
            for (String m : materials) add(sb, m);
            for (String p : patterns) add(sb, p);
            // 154: 저신뢰 속성은 화면 진단에만 남기고 프롬프트에는 넣지 않는다.
            // 얼굴 없는 상반신 크롭에서 high/long/skirt/maxi를 단정해 참고옷이
            // 통째로 다른 옷으로 바뀌던 사고를 막는다.
            if (!"unknown".equals(neck) && confNeck >= 0.55f) add(sb, neckPhrase(neck, neckDepth));
            if (confSleeve >= 0.50f) {
                if ("long".equals(sleeve)) add(sb, "long sleeves");
                else if ("sleeveless".equals(sleeve)) add(sb, "sleeveless");
                else if ("short".equals(sleeve)) add(sb, "short sleeves");
            }
            if (confBottom >= 0.50f) {
                if ("skirt".equals(bottom)) add(sb, "skirt");
                else if ("pants".equals(bottom)) add(sb, "pants");
                if ("mini".equals(length)) add(sb, "mini length");
                else if ("maxi".equals(length)) add(sb, "maxi length");
            }
            // 154: dress는 하의가 실제로 관측됐을 때만. shirt/knit top 등 상의
            // 명사는 참고옷 garment로 프롬프트에 닿아야 하므로 그대로 낸다.
            if (!"unknown".equals(top)
                    && (!top.contains("dress") || confBottom >= 0.50f)) add(sb, top);
            return sb.toString();
        }

        /** 화면 표시용 한국어. */
        public String toKorean() {
            StringBuilder sb = new StringBuilder();
            if (!color.isEmpty()) sb.append(colorKo(color)).append(" ");
            if (!"unknown".equals(top)) sb.append(topKo(top));
            if (!"unknown".equals(neck)) sb.append(" · ").append(neckKo(neck));
            if (!"unknown".equals(sleeve)) sb.append(" · ").append(sleeveKo(sleeve));
            if (!"unknown".equals(bottom)) sb.append(" · ").append(bottomKo(bottom));
            if (!"unknown".equals(length)) sb.append(" · ").append(lengthKo(length));
            for (String m : materials) sb.append(" · ").append(matKo(m));
            for (String p : patterns) sb.append(" · ").append(patKo(p));
            if (genderHint.equals("F")) sb.append(" · 여성 추정");
            if (genderHint.equals("M")) sb.append(" · 남성 추정");
            return sb.toString().trim();
        }

        private static void add(StringBuilder sb, String s) {
            if (s == null || s.trim().isEmpty()) return;
            if (sb.indexOf(s) >= 0) return;
            if (sb.length() > 0) sb.append(", ");
            sb.append(s);
        }
    }

    // ── 분석 ────────────────────────────────────────────────────────
    /**
     * 진입점. 휴대폰 스크린샷(상하단 UI 여백·상태바·네비바)이면 그 띠를 잘라내고
     * 가운데 인물/옷 영역만 분석한다. 130 실기기에서 다크모드 블로그 캡처의
     * 검은 UI를 검은 긴소매 옷으로 읽은 사고를 막는 단계다.
     */
    public static Attrs analyze(Input in) {
        Attrs a = new Attrs();
        if (in == null || in.px == null || in.w < 32 || in.h < 32) return a;
        int[] crop = screenCrop(in.px, in.w, in.h);
        if (crop == null) return analyzeCore(in, a);

        int cx = crop[0], cy = crop[1], cw = crop[2], ch = crop[3];
        int[] cpx = new int[cw * ch];
        for (int y = 0; y < ch; y++) {
            System.arraycopy(in.px, (cy + y) * in.w + cx, cpx, y * cw, cw);
        }
        Input cropped = new Input(cpx, cw, ch);
        if (in.cloth != null && in.mw > 0 && in.mh > 0) {
            int mx0 = Math.round(cx * in.mw / (float) in.w);
            int my0 = Math.round(cy * in.mh / (float) in.h);
            int mx1 = Math.max(mx0 + 1, Math.round((cx + cw) * in.mw / (float) in.w));
            int my1 = Math.max(my0 + 1, Math.round((cy + ch) * in.mh / (float) in.h));
            int nmw = mx1 - mx0, nmh = my1 - my0;
            byte[] m = new byte[nmw * nmh];
            for (int y = 0; y < nmh; y++) {
                for (int x = 0; x < nmw; x++) {
                    m[y * nmw + x] = in.cloth[Math.min(in.mh - 1, my0 + y) * in.mw
                            + Math.min(in.mw - 1, mx0 + x)];
                }
            }
            cropped.withMask(m, nmw, nmh);
        }
        if (in.faceBox != null) {
            float fx = (in.faceBox[0] * in.w - cx) / (float) cw;
            float fy = (in.faceBox[1] * in.h - cy) / (float) ch;
            float fw = in.faceBox[2] * in.w / (float) cw;
            float fh = in.faceBox[3] * in.h / (float) ch;
            cropped.withFace(new float[]{fx, fy, fw, fh}, (in.jawY * in.h - cy) / (float) ch);
        }
        a = analyzeCore(cropped, a);
        a.diag = String.format(java.util.Locale.US, "crop=상%d%%·하%d%% · ",
                Math.round(cy * 100f / in.h), Math.round((in.h - cy - ch) * 100f / in.h))
                + a.diag;
        return a;
    }

    private static Attrs analyzeCore(Input in, Attrs a) {
        int w = in.w, h = in.h;
        boolean[] cloth = clothMask(in);
        boolean[] skin = skinMask(in.px, w, h);
        boolean[] bg = backgroundMask(in.px, w, h);

        boolean faceGuessed = in.faceBox == null;
        float[] face = in.faceBox != null ? in.faceBox : guessFace(in.px, w, h, skin);
        if (face == null) return a;
        float faceBottom = face[1] + face[3];

        // 몸 중심과 어깨선
        float cx = bodyCenter(cloth, w, h, face);
        int shoulderY = shoulderY(cloth, skin, w, h, face, cx);
        float shoulderW = shoulderWidth(cloth, skin, w, h, shoulderY, cx);

        // 넥라인 곡선
        float[] curve = neckCurve(cloth, w, h, cx, shoulderW, shoulderY);
        classifyNeck(a, curve, cloth, skin, w, h, cx, shoulderW, shoulderY);

        // 소매·하의·기장
        String[] sleeve = classifySleeve(a, cloth, w, h, cx, shoulderW, shoulderY);
        a.sleeve = sleeve[0];
        a.confSleeve = Float.parseFloat(sleeve[1]);
        // 154: 얼굴을 못 찾고 피부 덩어리로 추정한 경우(상반신 크롭) 어깨선이
        // 가슴 아래로 내려가면 넥·소매 좌표계 자체가 틀어진다. 단정하지 않는다.
        if (faceGuessed && (shoulderY > h * 0.42f || shoulderW < face[2] * w * 1.7f)) {
            a.neck = "unknown"; a.confNeck = 0.3f; a.neckDepth = 0f;
            a.sleeve = "unknown"; a.confSleeve = 0.3f;
        }
        String[] bottom = classifyBottom(cloth, skin, w, h, cx, shoulderW);
        a.bottom = bottom[0];
        a.confBottom = Float.parseFloat(bottom[1]);
        a.length = classifyLength(cloth, w, h, cx, shoulderW, shoulderY);
        // 154: 좌표계가 틀어진 크롭에서는 하의·기장도 단정하지 않는다(팔이 다리로 오판).
        if (faceGuessed && a.confNeck <= 0.3f) {
            a.bottom = "unknown"; a.confBottom = 0.3f; a.length = "unknown";
        }

        // 색·재질·패턴은 옷 픽셀에서만
        int[] rgb = clothColor(in.px, w, h, cloth, bg);
        a.color = colorName(rgb[0], rgb[1], rgb[2]);
        // 171: 어두운 사진의 밝은 회색 셔츠는 최빈 버킷이 그림자·검정
        // 트림에 끌려 dark gray가 되고, 그 문구+채움(#606468)이 결과를
        // 남색/검회색으로 만들었다(170). 옷 픽셀 밝기 상위 분위(검정
        // 트림·흰 단추 제외)가 밝으면 light gray로 올린다.
        // 172: 171 실기기에서도 상향이 발동하지 않았다(colorFrom=dark
        // gray, scaffoldFill=#606468). 어두운 실내 사진의 밝은 회색은
        // 72분위가 138에 못 미친다. 65분위·문턱 120으로 현실화하되,
        // 진짜 짙은 회색(65분위 ~105)은 올리지 않는다. 결과 색은
        // 171에서 이미 밝았으므로 채움은 오히려 살짝 낮춰 흰셔츠화를
        // 막는다(RefRepaint light 172→164).
        a.brightLum = clothBrightLum(in.px, w, h, cloth, bg);
        if ("dark gray".equals(a.color) && a.brightLum >= 120) {
            a.color = "light gray";
        }
        a.materials = materials(in.px, w, h, cloth, bg);
        a.patterns = patterns(in.px, w, h, cloth, bg);
        // 164 피클: 플래킷 양옆 세로 두 줄(검정 줄무늬 트림) 검출.
        // 일반 줄무늬(patterns의 교차 검출)는 두 줄뿐인 트림을 못 잡아
        // 163에서 stripe 토큰이 소실됐다. 검은 옷에서는 줄이 안 보이므로
        // 색이 black이면 방출하지 않고 점수만 진단에 남긴다.
        float stripeY0 = Math.min(0.80f, shoulderY / (float) h + 0.06f);
        float stripeY1 = Math.min(0.90f, stripeY0 + 0.42f);
        double[] stripe = placketStripe(in.px, w, h, cloth, bg, cx, stripeY0, stripeY1);
        a.stripeScore = stripe[0];
        a.stripeOffset = stripe[1];
        // 168: 소매 끝 줄무늬·흰 단추도 따로 검출한다. 검출기가 아예
        // 없어서 토큰이 나올 길이 없었다(167 stripeTok=0과 같은 구조).
        a.cuffStripeScore = cuffStripe(in.px, w, h, cloth, bg, cx,
                shoulderW, shoulderY);
        a.whiteButtonCount = whiteButtons(in.px, w, h, cloth, bg, cx,
                shoulderY);
        // 169: 트림 신호가 있으면 일반 striped/plaid pattern을 버린다.
        // 168 example의 striped_pattern이 옷 전체 핀스트라이프를 만들었다.
        // 트림은 앞단추 양쪽 이중선일 뿐 옷 전체 무늬가 아니다.
        boolean trimSignal = stripe[0] >= 0.55 || a.cuffStripeScore >= 0.50;
        if (trimSignal) {
            java.util.List<String> kept = new java.util.ArrayList<>();
            for (String pat : a.patterns) {
                if (!pat.contains("striped pattern")
                        && !pat.contains("plaid pattern")) kept.add(pat);
            }
            a.patterns = kept.toArray(new String[0]);
        }
        // 169: 레이스 브라 가장자리 검출(V 아래 밝은 레이스 띠).
        a.laceBraScore = laceBraEdge(in.px, w, h, cloth, bg, skin, cx,
                shoulderY);
        if (!"black".equals(a.color)
                && (stripe[0] >= 0.55 || a.cuffStripeScore >= 0.42
                        || a.whiteButtonCount >= 2
                        || a.laceBraScore >= 0.42)) {
            java.util.List<String> pats = new java.util.ArrayList<>(
                    java.util.Arrays.asList(a.patterns));
            if (stripe[0] >= 0.55) add(pats, "black stripe trim");
            if (a.cuffStripeScore >= 0.42) add(pats, "black stripe cuff trim");
            if (a.whiteButtonCount >= 2) add(pats, "white buttons");
            if (a.laceBraScore >= 0.42) add(pats, "lace bra");
            a.patterns = pats.toArray(new String[0]);
        }

        a.top = guessTop(a);
        a.genderHint = guessGender(a, in.px, w, h, cloth, skin, face, cx, shoulderW, shoulderY);
        a.confGender = a.genderHint.isEmpty() ? 0.2f : 0.55f;
        long clothN = 0, bgN = 0;
        for (int i = 0; i < cloth.length; i++) { if (cloth[i]) clothN++; if (bg[i]) bgN++; }
        a.diag = String.format(java.util.Locale.US,
                "shoulderY=%.2f cx=%.2f shoulderW=%.2f faceW=%.2f neckDepth=%.2f"
                        + " faceGuess=%d cloth%%=%.1f bg%%=%.1f confN=%.2f confS=%.2f confB=%.2f sleeveR=%.2f/%.2f"
                        + " stripeScore=%.2f stripeOff=%.3f cuffStripe=%.2f whiteBtn=%d laceBra=%.2f brightLum=%d",
                shoulderY / (float) h, cx, shoulderW / (float) w, face[2],
                a.neckDepth, faceGuessed ? 1 : 0,
                clothN * 100.0 / cloth.length, bgN * 100.0 / bg.length,
                a.confNeck, a.confSleeve, a.confBottom, a.sleeveUpper, a.sleeveLower,
                a.stripeScore, a.stripeOffset, a.cuffStripeScore,
                a.whiteButtonCount, a.laceBraScore, a.brightLum);
        return a;
    }

    /**
     * 스크린샷 상하단 UI 띠를 찾아 {x, y, w, h}로 돌려준다. 없으면 null.
 *
     * 판정(모두 만족해야 자른다 — 사진의 단색 배경을 잘못 자르지 않게):
     *  1) 그 띠가 가로로 균일하다(행 밝기 표준편차 < 12, 색도 거의 같다)
     *  2) 띠 안쪽 경계에 또렷한 가로 경계가 있다(행 평균 밝기 차 > 22)
     *  3) 띠가 아주 어둡다(lum<75) — 다크모드 UI. 밝은 띠는 스튜디오 흰 배경과 구분이 안 돼 자르지 않는다
     *  4) 띠 높이가 전체의 4~30%
     *  5) 안쪽 경계가 화면 폭 85%에 걸친 직선이다(사람이 경계를 가로지르면 직선이 끊긴다)
     */
    public static int[] screenCrop(int[] px, int w, int h) {
        if (px == null || w < 32 || h < 32) return null;
        int top = uniformBand(px, w, h, true);
        int bottom = uniformBand(px, w, h, false);
        if (top == 0 && bottom == 0) return null;
        int y0 = top, y1 = h - bottom;
        if (y1 - y0 < h * 0.40f) return null;   // 너무 많이 잘리면 스크린샷이 아니다
        return new int[]{0, y0, w, y1 - y0};
    }

    private static int uniformBand(int[] px, int w, int h, boolean fromTop) {
        int maxBand = Math.round(h * 0.30f);
        int band = 0;
        int r0 = -1, g0 = -1, b0 = -1;
        int bandLum = 0;
        for (int k = 0; k < maxBand; k++) {
            int y = fromTop ? k : h - 1 - k;
            double mean = 0;
            int rSum = 0, gSum = 0, bSum = 0;
            int near = 0;
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                mean += lum;
                rSum += r; gSum += g; bSum += b;
                if (band > 0 && Math.abs(lum - bandLum) <= 26) near++;
            }
            mean /= w;
            int rm = rSum / w, gm = gSum / w, bm = bSum / w;
            // 띠 색 비교는 '띠 색에 가까운 픽셀'만으로 한다(아이콘·글자가 섞여도 색이 흔들리지 않게).
            if (band > 0) {
                long nr = 0, ng = 0, nb = 0;
                int cnt = 0;
                for (int x = 0; x < w; x++) {
                    int p = px[y * w + x];
                    int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                    int lum = (r * 77 + g * 151 + b * 28) >> 8;
                    if (Math.abs(lum - bandLum) > 26) continue;
                    nr += r; ng += g; nb += b; cnt++;
                }
                if (cnt > 0) { rm = (int) (nr / cnt); gm = (int) (ng / cnt); bm = (int) (nb / cnt); }
            }
            if (band == 0) {
                // 밝은 띠는 자르지 않는다: 스튜디오 흰 배경·흰 페이지와 구분이 안 되고,
                // 밝은 UI 바는 페이지와 같은 색이라 잘라도 이득이 없다. 다크 UI만 자른다.
                if (mean > 75) return 0;
                double mean2 = 0;
                for (int x = 0; x < w; x++) {
                    int p = px[y * w + x];
                    int lum = ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8);
                    mean2 += lum * lum;
                }
                mean2 /= w;
                if (Math.sqrt(Math.max(0, mean2 - mean * mean)) > 12) return 0;
                r0 = rm; g0 = gm; b0 = bm; bandLum = (int) mean; band = 1;
                continue;
            }
            // 같은 띠: 대부분이 띠 색이면 계속(상태바 글자·아이콘은 26 밝기 안쪽이어도 허용)
            double frac = near / (double) w;
            boolean sameColor = Math.abs(rm - r0) < 18 && Math.abs(gm - g0) < 18 && Math.abs(bm - b0) < 18;
            if (frac > 0.72 && sameColor) { band++; continue; }
            // 안쪽 경계가 화면 폭 전체에 걸친 직선이어야 한다(사람이 경계를 가로지르면 끊긴다).
            int boundary = fromTop ? band : h - band;
            boolean fullSeam = fullWidthSeam(px, w, h, boundary);
            int minBand = Math.max(4, Math.round(h * 0.04f));
            if (band >= minBand && fullSeam) return band;
            return 0;
        }
        return 0;
    }

    /** boundary 줄 바로 위/아래 행의 밝기 차가 화면 폭 85%에서 20 이상인가. */
    private static boolean fullWidthSeam(int[] px, int w, int h, int boundary) {
        if (boundary < 1 || boundary >= h - 1) return false;
        int cols = 0;
        for (int x = 0; x < w; x++) {
            int p1 = px[(boundary - 1) * w + x], p2 = px[boundary * w + x];
            int l1 = ((((p1 >> 16) & 0xFF) * 77 + ((p1 >> 8) & 0xFF) * 151 + (p1 & 0xFF) * 28) >> 8);
            int l2 = ((((p2 >> 16) & 0xFF) * 77 + ((p2 >> 8) & 0xFF) * 151 + (p2 & 0xFF) * 28) >> 8);
            if (Math.abs(l1 - l2) > 20) cols++;
        }
        return cols >= w * 0.85;
    }

    // ── 마스크 ──────────────────────────────────────────────────────
    private static boolean[] clothMask(Input in) {
        int w = in.w, h = in.h;
        boolean[] out = new boolean[w * h];
        if (in.cloth != null && in.mw > 0 && in.mh > 0) {
            for (int y = 0; y < h; y++) {
                int my = Math.min(in.mh - 1, y * in.mh / h);
                for (int x = 0; x < w; x++) {
                    int mx = Math.min(in.mw - 1, x * in.mw / w);
                    out[y * w + x] = (in.cloth[my * in.mw + mx] & 0xFF) > 127;
                }
            }
            return out;
        }
        boolean[] skin = skinMask(in.px, w, h);
        boolean[] bg = backgroundMask(in.px, w, h);
        for (int i = 0; i < out.length; i++) out[i] = !skin[i] && !bg[i];
        return out;
    }

    /**
     * 피부 판정. 크림·아이보리 옷(r-g≈10)이 피부로 새는 것을 막으려고
     * 적색-녹색 차(r-g>14)와 적색-청색 차(r-b>32)를 요구한다.
     * 실제 피부는 보통 r-g 20~50, r-b 45~90이다.
     */
    static boolean isSkin(int p) {
        int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
        return r > 80 && r > g && g >= b - 4 && (r - b) > 32 && (r - g) > 14 && (r - g) < 95;
    }

    private static boolean[] skinMask(int[] px, int w, int h) {
        boolean[] out = new boolean[w * h];
        for (int i = 0; i < out.length; i++) out[i] = isSkin(px[i]);
        return out;
    }

    /**
     * 배경 = 테두리에서 이어진, 테두리 색과 비슷한 픽셀.
     * 색만 비교하면 흰 셔츠·아이보리 옷이 밝은 벽과 같은 색으로 판정돼 옷이 통째로 사라진다.
     * 테두리와 '이어져 있는지'를 보면 옷 안쪽의 밝은 색은 배경이 아니게 된다.
     */
    /**
     * 배경 = 테두리에서 이어진, 테두리 평균색과 비슷한 픽셀.
     * 154: 레터박스 검은 띠는 평균색에 섞여 배경에서 탈락하고 옷으로 잡혔다.
     * 그렇다고 테두리 색 클러스터를 전부 배경으로 보면 화면 아래까지 이어진
     * 옷이 배경에 먹힌다(합성 검증에서 cloth% 34→3). 그래서 균일하게 어두운
     * 상하좌우 띠만 따로 배경으로 표시하고 나머지는 종전 방식을 유지한다.
     */
    static boolean[] backgroundMask(int[] px, int w, int h) {
        // 154: 레터박스 검은 띠가 테두리 평균색을 끌어내려 실제 배경이
        // similar에서 탈락하고 옆띠 배경이 전부 '옷'으로 세어졌다(합성 검증).
        // 균일한 어두운 띠 행/열은 평균에서 뺀다.
        boolean[] darkRow = new boolean[h];
        boolean[] darkCol = new boolean[w];
        for (int y = 0; y < h; y++) darkRow[y] = darkUniformRow(px, w, y);
        for (int x = 0; x < w; x++) darkCol[x] = darkUniformCol(px, w, h, x);
        long br = 0, bgc = 0, bb = 0;
        int n = 0;
        for (int x = 0; x < w; x++) {
            if (darkCol[x]) continue;
            for (int y : new int[]{0, h - 1}) {
                if (darkRow[y]) continue;
                int p = px[y * w + x];
                br += (p >> 16) & 0xFF; bgc += (p >> 8) & 0xFF; bb += p & 0xFF; n++;
            }
        }
        for (int y = 0; y < h; y++) {
            if (darkRow[y]) continue;
            for (int x : new int[]{0, w - 1}) {
                if (darkCol[x]) continue;
                int p = px[y * w + x];
                br += (p >> 16) & 0xFF; bgc += (p >> 8) & 0xFF; bb += p & 0xFF; n++;
            }
        }
        boolean[] out = new boolean[w * h];
        if (n == 0) return out;
        final int r0 = (int) (br / n), g0 = (int) (bgc / n), b0 = (int) (bb / n);
        boolean[] similar = new boolean[w * h];
        for (int i = 0; i < similar.length; i++) {
            int p = px[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            similar[i] = Math.abs(r - r0) + Math.abs(g - g0) + Math.abs(b - b0) < 70;
        }
        int[] stack = new int[w * h];
        int sp = 0;
        for (int x = 0; x < w; x++) {
            for (int y : new int[]{0, h - 1}) {
                int i = y * w + x;
                if (similar[i] && !out[i]) { out[i] = true; stack[sp++] = i; }
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x : new int[]{0, w - 1}) {
                int i = y * w + x;
                if (similar[i] && !out[i]) { out[i] = true; stack[sp++] = i; }
            }
        }
        while (sp > 0) {
            int i = stack[--sp];
            int x = i % w, y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? -1 : k == 1 ? 1 : 0);
                int ny = y + (k == 2 ? -1 : k == 3 ? 1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (out[j] || !similar[j]) continue;
                out[j] = true;
                stack[sp++] = j;
            }
        }
        // 레터박스/필러: 가장자리부터 이어지는 균일한 어두운 띠만 배경으로 추가.
        for (int y = 0; y < h && darkUniformRow(px, w, y); y++)
            for (int x = 0; x < w; x++) out[y * w + x] = true;
        for (int y = h - 1; y >= 0 && darkUniformRow(px, w, y); y--)
            for (int x = 0; x < w; x++) out[y * w + x] = true;
        for (int x = 0; x < w && darkUniformCol(px, w, h, x); x++)
            for (int y = 0; y < h; y++) out[y * w + x] = true;
        for (int x = w - 1; x >= 0 && darkUniformCol(px, w, h, x); x--)
            for (int y = 0; y < h; y++) out[y * w + x] = true;
        return out;
    }

    private static boolean darkUniformRow(int[] px, int w, int y) {
        int dark = 0;
        for (int x = 0; x < w; x++) {
            int p = px[y * w + x];
            int lum = ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8);
            if (lum < 60) dark++;
        }
        return dark >= w * 0.90;
    }

    private static boolean darkUniformCol(int[] px, int w, int h, int x) {
        int dark = 0;
        for (int y = 0; y < h; y++) {
            int p = px[y * w + x];
            int lum = ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8);
            if (lum < 60) dark++;
        }
        return dark >= h * 0.90;
    }

    // ── 얼굴·어깨 ───────────────────────────────────────────────────
    /**
     * 얼굴 상자를 못 받았을 때의 추정: 첫 피부 줄에서 아래로 0.16h 구간의
     * '가운데 피부 띠 폭' 중앙값을 얼굴폭으로 본다. 전체 피부 bbox를 쓰면
     * 팔·몸통까지 포함돼 얼굴폭이 어깨폭만 해지고 어깨선을 못 찾는다.
     */
    private static float[] guessFace(int[] px, int w, int h, boolean[] skin) {
        int first = -1;
        for (int y = 0; y < (int) (h * 0.40f) && first < 0; y++) {
            for (int x = 0; x < w; x++) {
                if (skin[y * w + x]) { first = y; break; }
            }
        }
        if (first < 0) return null;
        int cx = w / 2;
        float bestX = cx;
        java.util.List<Integer> widths = new java.util.ArrayList<>();
        int yEnd = Math.min(h - 1, first + Math.round(h * 0.16f));
        for (int y = first; y <= yEnd; y += 2) {
            int left = -1, right = -1;
            for (int x = 0; x < w; x++) {
                if (!skin[y * w + x]) continue;
                if (left < 0) left = x;
                right = x;
            }
            if (right <= left) continue;
            widths.add(right - left + 1);
            if (bestX == cx) bestX = (left + right) / 2f;
        }
        if (widths.isEmpty()) return null;
        java.util.Collections.sort(widths);
        float faceW = widths.get(widths.size() / 2);
        return new float[]{(bestX - faceW / 2f) / w, first / (float) h, faceW / w, 0.16f};
    }

    private static float bodyCenter(boolean[] cloth, int w, int h, float[] face) {
        double sum = 0, cnt = 0;
        for (int y = (int) (h * 0.38f); y < (int) (h * 0.85f); y++) {
            for (int x = 0; x < w; x++) {
                if (cloth[y * w + x]) { sum += x; cnt++; }
            }
        }
        if (cnt < 50) return face[0] + face[2] / 2f;
        return (float) (sum / cnt) / w;
    }

    /** 얼굴 아래에서 '사람 폭'이 얼굴폭의 1.6배를 넘는 첫 줄을 어깨선으로 본다. */
    private static int shoulderY(boolean[] cloth, boolean[] skin, int w, int h,
                                 float[] face, float cx) {
        int faceBottom = (int) ((face[1] + face[3]) * h);
        float faceW = Math.max(8f, face[2] * w);
        for (int y = Math.max(0, faceBottom - (int) (h * 0.02f)); y < (int) (h * 0.75f); y++) {
            int left = -1, right = -1;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!cloth[i] && !skin[i]) continue;
                if (left < 0) left = x;
                right = x;
            }
            if (left < 0 || right < 0) continue;
            if (right - left > faceW * 1.6f) return y;
        }
        return (int) (h * 0.40f);
    }

    private static float shoulderWidth(boolean[] cloth, boolean[] skin, int w, int h,
                                       int shoulderY, float cx) {
        int left = -1, right = -1;
        for (int y = shoulderY; y < Math.min(h, shoulderY + h / 20 + 2); y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!cloth[i] && !skin[i]) continue;
                if (left < 0 || x < left) left = x;
                if (right < 0 || x > right) right = x;
            }
        }
        if (right <= left) return w * 0.5f;
        return Math.max(10f, right - left);
    }

    // ── 넥라인 ──────────────────────────────────────────────────────
    /**
     * 어깨선 아래에서 열마다 '처음 옷이 나오는 y'를 모은 곡선.
     * 반환: u=-0.5..0.5(어깨폭 기준) 11칸의 yTop(정규화 0~1). 옷이 안 나오면 1.
     */
    private static float[] neckCurve(boolean[] cloth, int w, int h, float cx,
                                     float shoulderW, int shoulderY) {
        float[] curve = new float[11];
        int cxPx = Math.round(cx * w);
        int halfPx = Math.round(shoulderW * 0.30f);
        for (int k = 0; k < 11; k++) {
            float u = (k - 5) / 10f;            // -0.5 ~ 0.5
            int x = cxPx + Math.round(u * 2f * halfPx);
            if (x < 0 || x >= w) { curve[k] = 1f; continue; }
            float found = 1f;
            int yStart = Math.max(0, shoulderY - 2);
            int yEnd = Math.min(h - 1, shoulderY + Math.round(h * 0.38f));
            for (int y = yStart; y <= yEnd; y++) {
                if (cloth[y * w + x]) { found = (y - shoulderY) / (float) h; break; }
            }
            curve[k] = found;
        }
        return curve;
    }

    private static void classifyNeck(Attrs a, float[] curve, boolean[] cloth, boolean[] skin,
                                     int w, int h, float cx, float shoulderW, int shoulderY) {
        // 149: 중앙 세로줄(플래킷·스트라이프)이 옷으로 잡히면 깊은 V도 하이넥이 됐다.
        // 중앙 3열 중 가장 깊이 파인 열을 중심 깊이로 본다.
        float center = Math.max(curve[5], Math.max(curve[4], curve[6]));
        float side = (curve[1] + curve[9]) / 2f;
        float spread = 0f;
        for (int k = 3; k <= 7; k++) spread = Math.max(spread, Math.abs(curve[k] - center));
        a.neckDepth = center > 0.95f ? 1f : clamp01((center - side) / 0.20f);

        float shoulderSkin = shoulderSkinRatio(skin, w, h, cx, shoulderW, shoulderY);
        // 홀터: 어깨는 드러났는데 목 아래 좁은 띠(끈)만 옷이고, 그 양옆은 피부다.
        boolean narrowCenterBand = strapWithBareFlanks(cloth, skin, w, h, cx, shoulderW, shoulderY);
        float armCloth = armBandClothRatio(cloth, w, h, cx, shoulderW, shoulderY);

        if (shoulderSkin > 0.40f) {
            // 어깨가 드러난 계열: 팔 윗부분에 옷이 있으면 오프숄더, 없으면 튜브톱
            if (narrowCenterBand) { a.neck = "halter"; a.confNeck = 0.6f; }
            else if (armCloth > 0.35f) { a.neck = "off_shoulder"; a.confNeck = 0.6f; }
            else { a.neck = "tube"; a.confNeck = 0.55f; }
            return;
        }
        if (center - side > 0.10f) { a.neck = "deep_v"; a.confNeck = 0.65f; return; }
        if (center - side > 0.045f) { a.neck = "v"; a.confNeck = 0.6f; return; }
        if (center < 0.035f) { a.neck = "high"; a.confNeck = 0.6f; return; }
        if (spread < 0.03f) { a.neck = "square"; a.confNeck = 0.5f; return; }
        a.neck = "round";
        a.confNeck = 0.45f;
    }

    /**
     * 목 아래 좁은 세로 띠만 옷이고(|dx|<=0.05*어깨폭) 그 양옆(|dx| 0.10~0.20*어깨폭)이 피부인가.
     * 홀터넥의 서명. 하이넥 셔츠는 양옆도 옷이라 false, 튜브톱은 띠가 없어 false.
     */
    private static boolean strapWithBareFlanks(boolean[] cloth, boolean[] skin, int w, int h,
                                               float cx, float shoulderW, int shoulderY) {
        int cxPx = Math.round(cx * w);
        int strapHalf = Math.max(1, Math.round(shoulderW * 0.05f));
        int flank0 = Math.round(shoulderW * 0.10f), flank1 = Math.round(shoulderW * 0.20f);
        int y0 = Math.max(0, shoulderY - Math.round(h * 0.02f));
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.03f));
        long strap = 0, strapN = 0, flankSkin = 0, flankN = 0;
        for (int y = y0; y <= y1; y++) {
            for (int dx = -strapHalf; dx <= strapHalf; dx++) {
                int x = cxPx + dx;
                if (x < 0 || x >= w) continue;
                strapN++;
                if (cloth[y * w + x]) strap++;
            }
            for (int dx = flank0; dx <= flank1; dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    flankN++;
                    if (skin[y * w + x]) flankSkin++;
                }
            }
        }
        if (strapN == 0 || flankN == 0) return false;
        return (double) strap / strapN > 0.55 && (double) flankSkin / flankN > 0.45;
    }

    /** 팔 윗부분(|u| 0.8~1.1)에서 옷이 차지하는 비율. 오프숄더(소매 있음)와 튜브톱 구분용. */
    private static float armBandClothRatio(boolean[] cloth, int w, int h, float cx,
                                           float shoulderW, int shoulderY) {
        int cxPx = Math.round(cx * w);
        int half = Math.round(shoulderW / 2f);
        long hit = 0, n = 0;
        int y0 = Math.min(h - 1, shoulderY + Math.round(h * 0.10f));
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.26f));
        for (int y = y0; y <= y1; y += 2) {
            for (int dx = Math.round(half * 0.80f); dx <= Math.round(half * 1.10f); dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    n++;
                    if (cloth[y * w + x]) hit++;
                }
            }
        }
        return n == 0 ? 0f : (float) hit / n;
    }

    private static float shoulderSkinRatio(boolean[] skin, int w, int h, float cx,
                                          float shoulderW, int shoulderY) {
        int cxPx = Math.round(cx * w);
        int half = Math.round(shoulderW / 2f);
        long hit = 0, n = 0;
        for (int y = Math.max(0, shoulderY - 2); y < Math.min(h, shoulderY + Math.max(3, h / 60)); y++) {
            for (int dx = Math.round(half * 0.45f); dx < Math.round(half * 0.95f); dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    n++;
                    if (skin[y * w + x]) hit++;
                }
            }
        }
        return n == 0 ? 0f : (float) hit / n;
    }

    // ── 소매 ────────────────────────────────────────────────────────
    private static String[] classifySleeve(Attrs a, boolean[] cloth, int w, int h, float cx,
                                         float shoulderW, int shoulderY) {
        int cxPx = Math.round(cx * w);
        int half = Math.round(shoulderW / 2f);
        long hit = 0, n = 0;
        int y0 = Math.min(h - 1, shoulderY + Math.round(h * 0.10f));
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.30f));
        for (int y = y0; y <= y1; y += 2) {
            for (int dx = Math.round(half * 0.80f); dx <= Math.round(half * 1.05f); dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    n++;
                    if (cloth[y * w + x]) hit++;
                }
            }
        }
        if (n == 0) return new String[]{"unknown", "0.3"};
        double r = (double) hit / n;
        // 149: 반소매도 어깨 띠는 옷이라 긴소매로 오판됐다. 아래쪽 팔 띠까지 옷일 때만 긴소매.
        long hit2 = 0, n2 = 0;
        int y2a = Math.min(h - 1, shoulderY + Math.round(h * 0.30f));
        int y2b = Math.min(h - 1, shoulderY + Math.round(h * 0.44f));
        for (int y = y2a; y <= y2b; y += 2) {
            for (int dx = Math.round(half * 0.85f); dx <= Math.round(half * 1.10f); dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    n2++; if (cloth[y * w + x]) hit2++;
                }
            }
        }
        double r2 = n2 == 0 ? 0 : (double) hit2 / n2;
        a.sleeveUpper = (float) r; a.sleeveLower = (float) r2;
        if (r > 0.55 && r2 > 0.45) return new String[]{"long", "0.65"};
        // 위팔은 옷인데 아래팔이 비면 반소매가 확실하다. 위팔마저 애매하면 저신뢰.
        if (r > 0.30 && r2 < 0.25) return new String[]{"short", "0.65"};
        if (r > 0.18 && r2 < 0.10) return new String[]{"short", "0.60"};
        if (r > 0.22) return new String[]{"short", "0.45"};
        return new String[]{"sleeveless", r < 0.10 ? "0.6" : "0.45"};
    }

    // ── 하의·기장 ───────────────────────────────────────────────────
    /** {bottom, confidence}. 가운데가 피부인데 양옆이 옷이면 바지(가랑이), 이어지면 치마/원피스. */
    private static String[] classifyBottom(boolean[] cloth, boolean[] skin, int w, int h,
                                           float cx, float shoulderW) {
        int cxPx = Math.round(cx * w);
        int half = Math.round(shoulderW / 4f);
        // A: 엉덩이 높이(0.60~0.72) 가운데가 옷인가 → 하의/원피스가 있는가
        long aCloth = 0, aN = 0;
        for (int y = (int) (h * 0.60f); y < (int) (h * 0.72f); y += 2) {
            for (int dx = -Math.max(2, half / 5); dx <= Math.max(2, half / 5); dx++) {
                int x = cxPx + dx;
                if (x < 0 || x >= w) continue;
                aN++;
                if (cloth[y * w + x]) aCloth++;
            }
        }
        // B: 다리 높이(0.78~0.92) 가운데 피부 + 양옆 옷 → 바지
        long bCenterCloth = 0, bCenterN = 0, bSideCloth = 0, bSideN = 0;
        for (int y = (int) (h * 0.78f); y < (int) (h * 0.92f); y += 2) {
            for (int dx = 0; dx <= Math.max(2, half / 6); dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    bCenterN++;
                    if (cloth[y * w + x]) bCenterCloth++;
                }
            }
            for (int dx = Math.max(3, half / 3); dx <= half; dx++) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int x = cxPx + sgn * dx;
                    if (x < 0 || x >= w) continue;
                    bSideN++;
                    if (cloth[y * w + x]) bSideCloth++;
                }
            }
        }
        // 154: 옷이 화면 맨 아래까지 이어지면 상반신 크롭이라 치마/맥시를 알 수 없다.
        long botCloth = 0, botN = 0;
        for (int y = Math.max(0, h - 3); y < h; y++) {
            for (int dx = -Math.max(2, half / 5); dx <= Math.max(2, half / 5); dx++) {
                int x = cxPx + dx;
                if (x < 0 || x >= w) continue;
                botN++; if (cloth[y * w + x]) botCloth++;
            }
        }
        if (botN > 0 && (double) botCloth / botN > 0.5) return new String[]{"unknown", "0.3"};
        double aRatio = aN == 0 ? 0 : (double) aCloth / aN;
        double centerNotCloth = bCenterN == 0 ? 0 : 1.0 - ((double) bCenterCloth / bCenterN);
        double sideCloth = bSideN == 0 ? 0 : (double) bSideCloth / bSideN;
        if (aRatio < 0.15) return new String[]{"none", "0.4"};
        // 바지는 다리 사이에 옷이 없다(피부 또는 배경). 치마는 그 높이까지 옷이 이어진다.
        if (centerNotCloth > 0.35 && sideCloth > 0.30) return new String[]{"pants", "0.6"};
        // 149: 다리 높이까지 옷이 끊김 없이 이어지면 크롭 사진일 수 있어 치마로 단정하지 않는다.
        if (centerNotCloth < 0.10) return new String[]{"unknown", "0.35"};
        return new String[]{"skirt", "0.55"};
    }

    private static String classifyLength(boolean[] cloth, int w, int h, float cx,
                                         float shoulderW, int shoulderY) {
        int cxPx = Math.round(cx * w);
        int half = Math.round(shoulderW / 6f);
        int hem = -1;
        for (int y = h - 1; y > shoulderY; y--) {
            int hit = 0, n = 0;
            for (int dx = -half; dx <= half; dx++) {
                int x = cxPx + dx;
                if (x < 0 || x >= w) continue;
                n++;
                if (cloth[y * w + x]) hit++;
            }
            if (n > 0 && hit > n * 0.5) { hem = y; break; }
        }
        if (hem < 0) return "unknown";
        // 149: 옷단이 화면 맨 아래까지 이어지면 상반신 크롭이라 기장을 알 수 없다(맥시 오판 방지).
        if (hem >= h - 3) return "unknown";
        float r = hem / (float) h;
        if (r < 0.55f) return "top";
        if (r < 0.72f) return "mini";
        if (r < 0.88f) return "midi";
        return "maxi";
    }

    // ── 색·재질·패턴 ────────────────────────────────────────────────
    private static int[] clothColor(int[] px, int w, int h, boolean[] cloth, boolean[] bg) {
        java.util.Map<Integer, long[]> buckets = new java.util.HashMap<>();
        for (int y = (int) (h * 0.30f); y < (int) (h * 0.85f); y += 2) {
            for (int x = 0; x < w; x += 2) {
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                int key = ((r >> 5) << 6) | ((g >> 5) << 3) | (b >> 5);
                long[] acc = buckets.computeIfAbsent(key, k -> new long[4]);
                acc[0]++; acc[1] += r; acc[2] += g; acc[3] += b;
            }
        }
        long[] best = null;
        for (long[] acc : buckets.values()) if (best == null || acc[0] > best[0]) best = acc;
        if (best == null || best[0] == 0) return new int[]{0, 0, 0};
        return new int[]{(int) (best[1] / best[0]), (int) (best[2] / best[0]), (int) (best[3] / best[0])};
    }

    /** 171/172: 옷 픽셀(무채색, 검정 트림·흰 단추 제외) 밝기 65분위.
     *  레터박스 검은 띠는 backgroundMask가 bg로 빼고, lum<55도 제외해
     *  검은 띠·트림이 분위를 끌어내리지 않는다. */
    static int clothBrightLum(int[] px, int w, int h, boolean[] cloth, boolean[] bg) {
        int[] hist = new int[256];
        long n = 0;
        for (int y = (int) (h * 0.20f); y < (int) (h * 0.90f); y += 2) {
            for (int x = 0; x < w; x += 2) {
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                if (chroma > 34 || lum < 55 || lum > 205) continue;
                hist[lum]++; n++;
            }
        }
        if (n < 100) return 0;
        long target = (long) (n * 0.65);
        long acc = 0;
        for (int lum = 0; lum < 256; lum++) {
            acc += hist[lum];
            if (acc >= target) return lum;
        }
        return 255;
    }

    /**
     * 재질은 밝기·색 분산·주기로만 추정한다(외부 모델 없음).
     *  knit : 세로 리브 주기(3~12px)가 보인다
     *  satin: 매끈한 큰 면 + 좁은 하이라이트
     *  sequin: 작은 하이라이트가 촘촘히
     *  lace : 어두운 바탕 + 고주파 요철
     *  tweed: 색 분산이 크고 밝기 중간
     *  sheer: 옷 안쪽에 피부색이 섞인다
     */
    static String[] materials(int[] px, int w, int h, boolean[] cloth, boolean[] bg) {
        double sum = 0, sum2 = 0, sumChroma = 0;
        long n = 0, hi = 0, localHigh = 0, localN = 0, skinInside = 0;
        for (int y = (int) (h * 0.32f); y < (int) (h * 0.85f); y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                sum += lum; sum2 += lum * lum;
                sumChroma += Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                n++;
                if (lum > 205) hi++;
                if (isSkin(p)) skinInside++;
                int q1 = px[i - 1], q2 = px[i + 1];
                int l1 = (((q1 >> 16) & 0xFF) * 77 + ((q1 >> 8) & 0xFF) * 151 + (q1 & 0xFF) * 28) >> 8;
                int l2 = (((q2 >> 16) & 0xFF) * 77 + ((q2 >> 8) & 0xFF) * 151 + (q2 & 0xFF) * 28) >> 8;
                localN++;
                if (lum - (l1 + l2) / 2 > 35) localHigh++;
            }
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        if (n < 200) return new String[0];
        double mean = sum / n;
        double var = sum2 / n - mean * mean;
        double sd = Math.sqrt(Math.max(0, var));
        double chroma = sumChroma / n;
        double hiRatio = (double) hi / n;
        double speckRatio = (double) localHigh / localN;
        double skinInsideRatio = (double) skinInside / n;
        double rib = ribScore(px, w, h, cloth, bg);

        if (rib > 0.72) out.add("knit"); // 154: 세로 트림/줄무늬를 골지로 오판하던 임계값 상향
        if (hiRatio > 0.06 && sd < 55 && rib < 0.72) out.add("satin");
        if (speckRatio > 0.05) add(out, "sequin");
        if (mean < 120 && sd > 24 && speckRatio > 0.02 && rib < 0.5) add(out, "lace");
        if (chroma > 42 && sd > 30) add(out, "tweed");
        if (skinInsideRatio > 0.25 && mean > 60) add(out, "sheer");
        return out.toArray(new String[0]);
    }

    /** 세로 리브(골지 니트) 주기 점수. 0~1. */
    private static double ribScore(int[] px, int w, int h, boolean[] cloth, boolean[] bg) {
        int y0 = (int) (h * 0.40f), y1 = (int) (h * 0.75f);
        double[] col = new double[w];
        int[] cnt = new int[w];
        for (int y = y0; y < y1; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                col[x] += ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8);
                cnt[x]++;
            }
        }
        int first = -1, last = -1;
        for (int x = 0; x < w; x++) {
            if (cnt[x] > 0) { col[x] /= cnt[x]; if (first < 0) first = x; last = x; }
        }
        if (last - first < 20) return 0;
        double best = 0;
        for (int lag = 3; lag <= 12; lag++) {
            double s = 0; int n = 0;
            for (int x = first; x + lag <= last; x++) {
                if (cnt[x] == 0 || cnt[x + lag] == 0) continue;
                s += Math.abs(col[x] - col[x + lag]);
                n++;
            }
            if (n < 10) continue;
            double mean = 0;
            for (int x = first; x <= last; x++) if (cnt[x] > 0) mean += col[x];
            mean /= Math.max(1, n);
            best = Math.max(best, Math.min(1.0, (s / n) / Math.max(6.0, mean * 0.12)));
        }
        return best;
    }

    /**
     * 164 플래킷 양옆 세로 두 줄(어두운 띠) 검출(순수 함수).
     * 168 재작성: 167에서 검정 이중 트림이 있는데도 stripeTok=0이었다.
     * 옛 검출기의 실패 갈래를 하나씩 닫는다.
     *  ① 중심 cx가 실제 플래킷과 어긋나면 양쪽 대칭 검사가 무너진다
     *     → 중심 이동(-0.03~+0.03폭)까지 함께 탐색한다.
     *  ② 이중 줄은 얇은 선 두 개라 띠 평균 휘도가 희석된다
     *     → 띠 창 안에서 가장 어두운 열을 본다.
     *  ③ 깊은 V 위쪽 구간은 중앙이 피부라 옷 행 비율(coverage)이
     *     떨어져 통째로 0이 됐다 → 구간 시작점을 밀어 가며 재고,
     *     coverage 하한을 0.55→0.35로 낮추되 hit 행 수 하한을 둔다.
     *  ④ dark gray 옷(휘도 85~110)과 검정 트림의 차이는 25 문턱에
     *     걸렸다 → 차이 문턱 18, 띠 절대 휘도 <105.
     * 반환 {점수 0~1, 오프셋(폭 비율), 왼쪽 점수, 오른쪽 점수}.
     */
    static double[] placketStripe(int[] px, int w, int h, boolean[] cloth,
                                  boolean[] bg, float cx, float y0, float y1) {
        double[] none = new double[]{0, 0, 0, 0};
        if (px == null || cloth == null || bg == null || w < 40 || h < 40
                || px.length != w * h || cloth.length != w * h || bg.length != w * h
                || y1 <= y0) return none;
        int row0 = Math.max(0, Math.round(y0 * h));
        int row1 = Math.min(h - 1, Math.round(y1 * h));
        if (row1 - row0 < 12) return none;
        int bandHalf = Math.max(1, Math.round(w * 0.006f));
        int flankOff = Math.max(3, Math.round(w * 0.028f));
        double best = 0, bestOff = 0, bestL = 0, bestR = 0;
        // 구간 시작 밀기: V 아래 구간만으로 재는 경우를 포함한다.
        for (float startFrac : new float[]{0f, 0.25f, 0.5f}) {
            int r0 = row0 + Math.round((row1 - row0) * startFrac);
            if (row1 - r0 < 12) continue;
            for (float shift = -0.03f; shift <= 0.031f; shift += 0.01f) {
                int cxPx = Math.round((cx + shift) * w);
                for (float off = 0.016f; off <= 0.111f; off += 0.004f) {
                    int d = Math.round(off * w);
                    double left = stripeSideScore(px, w, cloth, bg, cxPx - d,
                            bandHalf, flankOff, r0, row1);
                    if (left <= best) continue; // min(left,right)는 left를 못 넘는다
                    double right = stripeSideScore(px, w, cloth, bg, cxPx + d,
                            bandHalf, flankOff, r0, row1);
                    double score = Math.min(left, right);
                    if (score > best) {
                        best = score; bestOff = off; bestL = left; bestR = right;
                    }
                }
            }
        }
        return new double[]{best, bestOff, bestL, bestR};
    }

    /** 한쪽 띠 점수: 옷 행 중 띠가 어둡고 양옆보다 확실히 어두운 행 비율. */
    private static double stripeSideScore(int[] px, int w, boolean[] cloth,
                                          boolean[] bg, int bandCx, int bandHalf,
                                          int flankOff, int row0, int row1) {
        int hit = 0, tot = 0;
        for (int y = row0; y <= row1; y++) {
            // 168: 이중 얇은 줄은 평균이 희석되므로 창 안 가장 어두운 열.
            double band = darkestColumnLum(px, w, cloth, bg, bandCx,
                    bandHalf * 2, y);
            if (band < 0) continue; // 옷 픽셀이 아닌 행은 세지 않는다
            double flankL = columnLum(px, w, cloth, bg, bandCx - flankOff, bandHalf, y);
            double flankR = columnLum(px, w, cloth, bg, bandCx + flankOff, bandHalf, y);
            double flank = Math.max(flankL, flankR);
            if (flank < 0) continue;
            tot++;
            // 검정 띠: 절대적으로 어둡고 주변 옷보다 확실히 어둡다.
            if (band < 105 && flank - band >= 18) hit++;
        }
        if (tot < 10 || hit < 8) return 0;
        // 구간 대부분이 옷이어야 한다(머리카락·배경 띠 오인 방지).
        // 168: V 피부 구간이 섞이면 0.55를 못 넘겨 통째로 버려졌다.
        double coverage = tot / (double) (row1 - row0 + 1);
        if (coverage < 0.35) return 0;
        return hit / (double) tot;
    }

    /** 열 구간 평균 휘도. 옷·비배경 픽셀이 없으면 -1. */
    private static double columnLum(int[] px, int w, boolean[] cloth,
                                    boolean[] bg, int cxPx, int half, int y) {
        double sum = 0;
        int n = 0;
        for (int x = cxPx - half; x <= cxPx + half; x++) {
            if (x < 0 || x >= w) continue;
            int i = y * w + x;
            if (!cloth[i] || bg[i]) continue;
            int p = px[i];
            sum += ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                    + (p & 0xFF) * 28) >> 8);
            n++;
        }
        return n == 0 ? -1 : sum / n;
    }

    /** 168: 창 안에서 가장 어두운 열(±1px 평균)의 휘도. 없으면 -1. */
    private static double darkestColumnLum(int[] px, int w, boolean[] cloth,
                                           boolean[] bg, int cxPx, int half,
                                           int y) {
        double best = -1;
        for (int x = cxPx - half; x <= cxPx + half; x++) {
            double lum = columnLum(px, w, cloth, bg, x, 1, y);
            if (lum >= 0 && (best < 0 || lum < best)) best = lum;
        }
        return best;
    }

    /**
     * 171 소매 끝 검정 줄무늬 검출(순수 함수) 전역 탐색판.
     * 168~170은 어깨폭·어깨Y 추정 구역만 봐서, 얼굴 없는 상반신
     * 크롭(플래킷이 중심에서 벗어나고 소매가 화면 끝에 붙은 참고옷)
     * 에서 구역이 소매를 빗나가 cuff=0이 반복됐다. 이제 좌표 가정을
     * 버리고 화면 전체에서 "가로로 길게 이어지는 얇은 검정 띠"를
     * 찾는다: 행마다 검정(lum<72) 연속 구간 최장 길이를 재고, 그
     * 구간이 폭 10% 이상이며 위아래 이웃 행이 회색 옷(85~200)이면
     * 줄 행으로 본다. 얇은 줄이 2개 이상, 간격이 일정하게 반복되면
     * 소매줄이다. 세로 트림선은 가로 길이가 짧아 걸리지 않는다.
     */
    static double cuffStripe(int[] px, int w, int h, boolean[] cloth,
                             boolean[] bg, float cx, float shoulderW,
                             int shoulderY) {
        if (px == null || cloth == null || bg == null || w < 40 || h < 40
                || px.length != w * h) return 0;
        // 행별: 검정 최장 연속 구간과 그 구간 평균 휘도, 회색 옷 비율
        int[] runLen = new int[h];
        int[] runX0 = new int[h];
        double[] grayFrac = new double[h];
        for (int y = 0; y < h; y++) {
            int best = 0, bestX0 = 0, cur = 0, curX0 = 0, gray = 0, tot = 0;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (bg[i]) { cur = 0; continue; }
                int p = px[i];
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                int lum = (r * 77 + g * 151 + b * 28) >> 8;
                int chroma = Math.max(r, Math.max(g, b))
                        - Math.min(r, Math.min(g, b));
                tot++;
                if (lum >= 85 && lum <= 205 && chroma < 40) gray++;
                if (lum < 72 && chroma < 46) {
                    if (cur == 0) curX0 = x;
                    cur++;
                    if (cur > best) { best = cur; bestX0 = curX0; }
                } else if (cur > 0 && x - curX0 - cur > 2) {
                    cur = 0; // 2px 이하 틈은 줄 안쪽 요철로 이어 본다
                }
            }
            runLen[y] = best; runX0[y] = bestX0;
            grayFrac[y] = tot == 0 ? 0 : gray / (double) tot;
        }
        int minRun = Math.max(16, Math.round(w * 0.10f));
        int maxBandH = Math.max(4, Math.round(h * 0.045f));
        // 줄 띠 그룹화
        java.util.List<int[]> bands = new java.util.ArrayList<>();
        int y = 0;
        while (y < h) {
            if (runLen[y] < minRun) { y++; continue; }
            int y0 = y;
            while (y < h && runLen[y] >= minRun) y++;
            int y1 = y - 1;
            if (y1 - y0 + 1 <= maxBandH) bands.add(new int[]{y0, y1, runX0[y0], runLen[y0]});
        }
        // x 구간이 겹치고 세로 간격이 좁은 띠 쌍/삼중을 찾는다
        double bestScore = 0;
        for (int a = 0; a < bands.size(); a++) {
            int cnt = 1;
            for (int b = a + 1; b < bands.size(); b++) {
                int gap = bands.get(b)[0] - bands.get(b - 1)[1];
                if (gap < 2 || gap > Math.max(10, h * 0.07f)) break;
                int overlap = Math.min(bands.get(a)[2] + bands.get(a)[3],
                        bands.get(b)[2] + bands.get(b)[3])
                        - Math.max(bands.get(a)[2], bands.get(b)[2]);
                if (overlap < minRun * 0.5) break;
                // 줄 사이 행이 회색 옷이어야 한다(검정 덩어리 아님)
                int mid = (bands.get(b - 1)[1] + bands.get(b)[0]) / 2;
                if (grayFrac[mid] < 0.18) break;
                cnt++;
                if (cnt >= 2) {
                    bestScore = Math.max(bestScore,
                            Math.min(1.0, 0.55 + 0.16 * cnt));
                }
            }
        }
        if (bestScore > 0) return bestScore;
        // 폴백: 옛 어깨 구역 방식(합성·정상 구도 유지)
        if (shoulderW < 20f) return 0;
        int cxPx = Math.round(cx * w);
        int y0 = Math.max(0, shoulderY + Math.round(h * 0.04f));
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.34f));
        if (y1 - y0 < 16) return 0;
        double left = 0, right = 0;
        for (float scale : new float[]{1.0f, 1.45f, 1.9f}) {
            left = Math.max(left, cuffSideScore(px, w, cloth, bg, cxPx, -1,
                    shoulderW * scale, y0, y1));
            right = Math.max(right, cuffSideScore(px, w, cloth, bg, cxPx, 1,
                    shoulderW * scale, y0, y1));
        }
        return Math.max(left, right);
    }

    private static double cuffSideScore(int[] px, int w, boolean[] cloth,
                                        boolean[] bg, int cxPx, int sign,
                                        float shoulderW, int y0, int y1) {
        int x0 = cxPx + sign * Math.round(shoulderW * 0.34f);
        int x1 = cxPx + sign * Math.round(shoulderW * 0.62f);
        int lo = Math.min(x0, x1), hi = Math.max(x0, x1);
        java.util.List<Double> rows = new java.util.ArrayList<>();
        for (int y = y0; y <= y1; y++) {
            double sum = 0;
            int n = 0;
            for (int x = lo; x <= hi; x++) {
                if (x < 0 || x >= w) continue;
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                sum += ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151
                        + (p & 0xFF) * 28) >> 8);
                n++;
            }
            if (n >= Math.max(4, (hi - lo + 1) / 3)) rows.add(sum / n);
        }
        if (rows.size() < 16) return 0;
        double[] sorted = rows.stream().mapToDouble(Double::doubleValue)
                .sorted().toArray();
        double median = sorted[sorted.length / 2];
        if (median < 70) return 0;
        int bands = 0, darkRows = 0;
        boolean inBand = false;
        for (double lum : rows) {
            boolean dark = lum < median - 20 && lum < 118;
            if (dark) {
                darkRows++;
                if (!inBand) { bands++; inBand = true; }
            } else {
                inBand = false;
            }
        }
        if (bands < 2) return 0;
        double frac = darkRows / (double) rows.size();
        if (frac > 0.55) return 0;
        return Math.min(1.0, 0.45 + 0.18 * bands + frac);
    }

    /**
     * 168 흰 단추 검출(순수 함수). 중심 플래킷 열(±0.012폭)에서
     * 밝고 무채색인 덩어리가 세로로 3개 이상 반복되면 단추로 본다.
     * 중심 이동(±0.02폭)도 함께 본다. 반환 검출 개수(최대값).
     */
    static int whiteButtons(int[] px, int w, int h, boolean[] cloth,
                            boolean[] bg, float cx, int shoulderY) {
        if (px == null || cloth == null || bg == null || w < 40 || h < 40
                || px.length != w * h) return 0;
        int y0 = Math.max(0, shoulderY + Math.round(h * 0.10f));
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.62f));
        if (y1 - y0 < 24) return 0;
        int half = Math.max(1, Math.round(w * 0.012f));
        int best = 0;
        for (float shift = -0.045f; shift <= 0.046f; shift += 0.01f) {
            int cxPx = Math.round((cx + shift) * w);
            int clusters = 0, run = 0, gap = 0;
            for (int y = y0; y <= y1; y++) {
                boolean bright = false;
                for (int x = cxPx - half; x <= cxPx + half && !bright; x++) {
                    if (x < 0 || x >= w) continue;
                    int i = y * w + x;
                    if (bg[i]) continue;
                    int p = px[i];
                    int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                    int lum = (r * 77 + g * 151 + b * 28) >> 8;
                    int chroma = Math.max(r, Math.max(g, b))
                            - Math.min(r, Math.min(g, b));
                    // 흰 단추: 밝고 무채색. 피부(채도 있음)와 구분한다.
                    if (lum > 148 && chroma < 34) bright = true; // 169: 어두운 사진 흰 단추
                }
                if (bright) {
                    run++;
                    gap = 0;
                } else {
                    if (run >= 2 && run <= Math.max(4, h / 40)) clusters++;
                    run = 0;
                    gap++;
                }
            }
            if (run >= 2 && run <= Math.max(4, h / 40)) clusters++;
            best = Math.max(best, clusters);
        }
        return best;
    }

    /**
     * 171 레이스 브라 가장자리 검출(순수 함수) 전역 창 탐색판.
     * 169~170은 중심 cx±4.5% 열만 봐서, 플래킷·V가 중심에서 벗어난
     * 상반신 크롭 참고옷에서 레이스를 통째로 놓쳤다(lace=0 반복).
     * 이제 폭 11% 창을 화면 전체로 밀며, 창 안에서 피부 구간 아래에
     * 밝고 무채색이며 요철(밝기 분산)이 있는 띠가 이어지는지 본다.
     * 회색 셔츠 평면은 분산이 낮아 걸리지 않고, 흰 단추는 폭이 좁아
     * 띠 비율을 못 채운다.
     */
    static double laceBraEdge(int[] px, int w, int h, boolean[] cloth,
                              boolean[] bg, boolean[] skin, float cx,
                              int shoulderY) {
        if (px == null || w < 40 || h < 40 || px.length != w * h) return 0;
        int winW = Math.max(18, Math.round(w * 0.11f));
        int stepX = Math.max(6, Math.round(w * 0.025f));
        int y0 = Math.max(0, Math.round(h * 0.06f));
        int y1 = Math.min(h - 1, Math.round(h * 0.78f));
        double best = 0;
        for (int wx = 0; wx + winW <= w; wx += stepX) {
            int skinRows = 0, laceRows = 0;
            boolean seenSkin = false;
            int sinceSkin = 999;
            for (int y = y0; y <= y1; y++) {
                int skinN = 0, laceN = 0, n = 0;
                double sum = 0, sum2 = 0;
                for (int x = wx; x < wx + winW; x++) {
                    int i = y * w + x;
                    if (bg[i]) continue;
                    n++;
                    if (skin[i]) skinN++;
                    int p = px[i];
                    int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                    int lum = (r * 77 + g * 151 + b * 28) >> 8;
                    int chroma = Math.max(r, Math.max(g, b))
                            - Math.min(r, Math.min(g, b));
                    sum += lum; sum2 += lum * lum;
                    // 밝은 레이스: 셔츠 회색보다 밝고 무채색, 피부 아님.
                    // 172: 어두운 사진 레이스는 휘도 130 안팎이라 148
                    // 문턱에서 통째로 탈락했다(laceBraTok=0 반복).
                    // 평면 셔츠 오인은 요철(sd) 조건이 막는다.
                    if (lum > 126 && chroma < 52 && !skin[i]) laceN++;
                }
                if (n < 8) continue;
                double mean = sum / n;
                double sd = Math.sqrt(Math.max(0, sum2 / n - mean * mean));
                // 172: V 피부는 창(폭 11%)의 절반을 채우지 못해
                // skinN*2>=n(과반) 조건이 사실상 도달 불가였다.
                // 피부 25% 이상이면 피부 행으로 본다.
                if (skinN * 4 >= n) {
                    skinRows++; seenSkin = true; sinceSkin = 0;
                } else {
                    sinceSkin++;
                    // 피부 바로 아래(간격 12%h 이내)의 요철 밝은 띠만
                    if (seenSkin && sinceSkin <= Math.max(6, h * 0.12f)
                            && laceN * 4 >= n && sd > 14) laceRows++;
                }
            }
            if (skinRows >= 3 && laceRows >= 2) {
                best = Math.max(best, Math.min(1.0, 0.50 + 0.11 * laceRows));
            }
        }
        return best;
    }

    static String[] patterns(int[] px, int w, int h, boolean[] cloth, boolean[] bg) {
        int y0 = (int) (h * 0.32f), y1 = (int) (h * 0.80f);
        double[] rowMean = new double[h];
        double[] colMean = new double[w];
        int[] rowN = new int[h], colN = new int[w];
        long blobs = 0, n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!cloth[i] || bg[i]) continue;
                int p = px[i];
                int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8;
                rowMean[y] += lum; rowN[y]++;
                colMean[x] += lum; colN[x]++;
                n++;
            }
        }
        for (int y = y0; y < y1; y++) if (rowN[y] > 0) rowMean[y] /= rowN[y];
        for (int x = 0; x < w; x++) if (colN[x] > 0) colMean[x] /= colN[x];
        // 154: 평균제곱이 아니라 분산을 쓴다(밝은 옷 전체가 줄무늬로 잡히던 문제).
        double rowAvg = 0, colAvg = 0; int rowCnt = 0, colCnt = 0;
        for (int y = y0; y < y1; y++) if (rowN[y] > 0) { rowAvg += rowMean[y]; rowCnt++; }
        for (int x = 0; x < w; x++) if (colN[x] > 0) { colAvg += colMean[x]; colCnt++; }
        rowAvg /= Math.max(1, rowCnt); colAvg /= Math.max(1, colCnt);
        double rowVar = 0, colVar = 0;
        for (int y = y0; y < y1; y++) if (rowN[y] > 0) rowVar += (rowMean[y] - rowAvg) * (rowMean[y] - rowAvg);
        for (int x = 0; x < w; x++) if (colN[x] > 0) colVar += (colMean[x] - colAvg) * (colMean[x] - colAvg);
        rowVar /= Math.max(1, rowCnt);
        colVar /= Math.max(1, colCnt);
        java.util.List<String> out = new java.util.ArrayList<>();
        if (n < 300) return new String[0];
        // 154: V넥·트림 한 줄도 열 분산은 크다. 평균을 오가는 교차가 반복될 때만 줄무늬다.
        int rowCross = 0, colCross = 0; int prev = 0;
        for (int y = y0; y < y1; y++) {
            if (rowN[y] == 0) continue;
            int sign = rowMean[y] > rowAvg ? 1 : -1;
            if (prev != 0 && sign != prev) rowCross++;
            prev = sign;
        }
        prev = 0;
        for (int x = 0; x < w; x++) {
            if (colN[x] == 0) continue;
            int sign = colMean[x] > colAvg ? 1 : -1;
            if (prev != 0 && sign != prev) colCross++;
            prev = sign;
        }
        boolean stripeRow = rowVar > 350 && rowVar > colVar * 2.2 && rowCross >= 6;
        boolean stripeCol = colVar > 350 && colVar > rowVar * 2.2 && colCross >= 6;
        if (stripeRow || stripeCol) add(out, "striped pattern");
        if (rowVar > colVar * 1.2 && colVar > rowVar * 0.8 && rowVar > 100) add(out, "plaid pattern");
        // polka(도트)는 점 덩어리 세기가 아직 없다 → README '남은 일'에 적어 두었다.
        return out.toArray(new String[0]);
    }

    // ── 종류·성별 ───────────────────────────────────────────────────
    private static String guessTop(Attrs a) {
        boolean suit = "high".equals(a.neck) && "pants".equals(a.bottom) && "long".equals(a.sleeve);
        if (suit) return "shirt";
        // 154: 하의·기장이 저신뢰/불명이면 원피스로 단정하지 않는다.
        // 기장만으로 dress를 내던 경로도 confBottom 게이트를 같이 건다.
        if (a.confBottom >= 0.5f && ("skirt".equals(a.bottom)
                || "mini".equals(a.length) || "midi".equals(a.length)
                || "maxi".equals(a.length))) {
            if ("off_shoulder".equals(a.neck) && has(a.materials, "knit")) return "knit dress";
            if ("deep_v".equals(a.neck) || "v".equals(a.neck)) return "dress";
            if ("high".equals(a.neck) && "long".equals(a.sleeve)) return "dress";
            return "dress";
        }
        if (has(a.materials, "knit")) return "knit top";
        if ("high".equals(a.neck)) return "shirt";
        return "top";
    }

    /**
     * 성별 힌트는 '약한 제안'이다. 실제 분기는 화면 선택이 우선한다.
     * F: 치마/원피스, 넥라인 깊이, 긴 머리
     * M: 넥타이(목 아래 좁은 세로 어두운 띠), 라펠(어깨→가슴 대각선), 어깨폭/얼굴폭 비
     */
    private static String guessGender(Attrs a, int[] px, int w, int h, boolean[] cloth,
                                      boolean[] skin, float[] face, float cx,
                                      float shoulderW, int shoulderY) {
        int tie = tieScore(px, w, h, cloth, cx, shoulderY, h);
        boolean skirtOrDress = "skirt".equals(a.bottom) || "dress".equals(a.top)
                || "knit dress".equals(a.top);
        boolean maleish = "pants".equals(a.bottom) && "high".equals(a.neck)
                && "long".equals(a.sleeve) && a.neckDepth < 0.10f;
        if (tie > 45 || maleish) return "M";
        if (skirtOrDress || a.neckDepth > 0.35f) return "F";
        return "";
    }

    /**
     * 넥타이 점수(%): 가운데가 어둡고 바로 옆(±0.03w)이 밝은 셔츠인 줄의 비율.
     * '가운데가 어둡다'만 보면 검은 원피스·검은 니트가 전부 넥타이가 된다.
     */
    private static int tieScore(int[] px, int w, int h, boolean[] cloth, float cx,
                                int shoulderY, int imgH) {
        int cxPx = Math.round(cx * w);
        int halfBand = Math.max(1, Math.round(w * 0.012f));
        int flankOff = Math.max(3, Math.round(w * 0.030f));
        int y0 = shoulderY + Math.round(h * 0.03f);
        int y1 = Math.min(h - 1, shoulderY + Math.round(h * 0.20f));
        int tieRows = 0, totRows = 0;
        for (int y = y0; y <= y1; y++) {
            totRows++;
            int dark = 0, light = 0;
            for (int dx = -halfBand; dx <= halfBand; dx++) {
                int x = cxPx + dx;
                if (x < 0 || x >= w) continue;
                int p = px[y * w + x];
                int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8;
                if (lum < 95) dark++;
            }
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                int x = cxPx + sgn * flankOff;
                if (x < 0 || x >= w) continue;
                int p = px[y * w + x];
                int lum = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 151 + (p & 0xFF) * 28) >> 8;
                if (lum > 150) light++;
            }
            if (dark >= halfBand && light >= 1) tieRows++;
        }
        return totRows == 0 ? 0 : (tieRows * 100 / totRows);
    }

    // ── 작은 도우미 ─────────────────────────────────────────────────
    private static boolean has(String[] arr, String v) {
        for (String s : arr) if (s.equals(v)) return true;
        return false;
    }

    private static void add(java.util.List<String> list, String v) {
        if (!list.contains(v)) list.add(v);
    }

    private static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    static String neckPhrase(String neck, float depth) {
        switch (neck) {
            case "deep_v": return depth > 0.5f ? "deep plunging V-neckline" : "V-neckline";
            case "v": return "V-neckline";
            case "square": return "square neckline";
            case "round": return "round neckline";
            case "high": return "high neckline";
            case "tube": return "strapless";
            case "halter": return "halter neck";
            case "off_shoulder": return "off-shoulder";
            case "one_shoulder": return "one-shoulder";
            default: return "";
        }
    }

    static String colorName(int r, int g, int b) {
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        if (max < 45) return "black";
        if (min > 205) return "white";
        if (max - min < 26) return max > 150 ? "light gray" : "dark gray";
        if (r >= g && g >= b && r > 195 && g > 175 && b > 140 && (r - b) < 65) return "ivory";
        if (r >= g && r >= b) {
            if (g > b + 45 && r - g < 70) return "orange";
            if (b > g + 18 && r > 170) return "pink"; // 154: 연분홍이 red로 가던 경계
            return "red";
        }
        if (g >= r && g >= b) return "green";
        if (b >= r && b >= g) return r > g + 30 ? "purple" : "navy blue";
        return "colorful";
    }

    static String colorKo(String en) {
        switch (en) {
            case "black": return "검정";
            case "white": return "흰색";
            case "light gray": return "밝은 회색";
            case "dark gray": return "짙은 회색";
            case "red": return "빨강";
            case "pink": return "분홍";
            case "navy blue": return "남색";
            case "purple": return "보라";
            case "green": return "초록";
            case "orange": return "주황";
            default: return en;
        }
    }

    static String neckKo(String v) {
        switch (v) {
            case "deep_v": return "깊은 V넥";
            case "v": return "V넥";
            case "square": return "스퀘어넥";
            case "round": return "라운드넥";
            case "high": return "하이넥/카라";
            case "tube": return "튜브톱";
            case "halter": return "홀터넥";
            case "off_shoulder": return "오프숄더";
            case "one_shoulder": return "원숄더";
            default: return v;
        }
    }

    static String sleeveKo(String v) {
        switch (v) {
            case "long": return "긴소매";
            case "short": return "반소매";
            case "sleeveless": return "민소매";
            default: return v;
        }
    }

    static String bottomKo(String v) {
        switch (v) {
            case "skirt": return "치마";
            case "pants": return "바지";
            case "none": return "상의만";
            default: return v;
        }
    }

    static String lengthKo(String v) {
        switch (v) {
            case "mini": return "미니";
            case "midi": return "미디";
            case "maxi": return "맥시";
            case "top": return "상의 길이";
            default: return v;
        }
    }

    static String topKo(String v) {
        switch (v) {
            case "dress": return "원피스";
            case "knit dress": return "니트 원피스";
            case "knit top": return "니트 상의";
            case "shirt": return "셔츠";
            case "top": return "상의";
            case "suit": return "정장";
            default: return v;
        }
    }

    static String matKo(String v) {
        switch (v) {
            case "lace": return "레이스";
            case "knit": return "니트(골지)";
            case "satin": return "새틴 광";
            case "sequin": return "시퀸/글리터";
            case "tweed": return "트위드";
            case "sheer": return "시스루";
            default: return v;
        }
    }

    static String patKo(String v) {
        if (v.contains("stripe")) return "줄무늬";
        if (v.contains("plaid")) return "체크";
        if (v.contains("polka")) return "도트";
        if (v.contains("floral")) return "꽃무늬";
        return v;
    }
}
