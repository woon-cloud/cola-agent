package kr.personalagent.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 의류 지시 → SD1.5 프롬프트 조립기(초안).
 *
 * ImagePromptTranslator 안에 흩어져 있던 규칙(색·오프숄더·blackAsked·속옷 예외·
 * 토큰 예산)을 의류 전용으로 모으고, OutfitTaxonomy의 슬롯 사전을 근거로 쓴다.
 *
 * 설계 원칙
 *  1) 성별이 먼저다. 남성/불명 확정이면 여성 넥라인·가슴 토큰을 절대 넣지 않는다.
 *  2) 룩은 슬롯(subject/garment/neck/fit/material/light)으로 조립한다. 지시가
 *     한 부분만 바꾸면 그 슬롯만 갈아 끼운다.
 *  3) 네거티브는 "이 룩의 신호를 막는 문구"를 지운 뒤(base + 룩 네거티브) 예산
 *     안에서 자른다. 시스루를 요청했는데 네거티브에 sheer가 남는 사고를 막는다.
 *  4) txt2img 경로는 네이티브가 네거티브를 받지 못한다(NativeSd.nativeTxt2Img).
 *     그래서 새 그림 경로는 긍정 가드(opaque fabric, fully clothed)로 대신하고
 *     네거티브는 빈 문자열로 돌려준다.
 *
 * 실제 CLIP BPE 토큰 수는 tools/clip_tok.py로 검증했고, 이 클래스의 estimate()는
 * ImagePromptTranslator.estimateTokens()와 같은 식(길이/4.3)을 쓴다. 30개 룩 실측에서
 * 이 추정은 실제보다 최대 4토큰 적었다(EST_MARGIN).
 */
public final class OutfitPrompt {
    private OutfitPrompt() {}

    public static final class Request {
        public String instruction = "";        // 사용자 한국어 지시
        public String exampleDesc = "";        // OutfitAnalyzer/ExampleClothing 특징(영어)
        public String gender = "";             // "F" | "M" | ""
        public String lookId = null;           // 화면에서 고른 룩(최우선)
        public boolean hasPhoto = true;        // 인페인팅이면 true
        public boolean negativeSupported = true; // txt2img는 false
        public boolean detailPass = false;     // 2패스(디테일) 쓸지
        public boolean explicitLingerie = false;
    }

    public static final class Result {
        public String positive = "";
        public String negative = "";
        public String pass2 = "";
        public String lookId = "";
        public String lookLabel = "";
        public String gender = "";
        public String sourceLabel = "";        // "지시" | "참고 옷" | "기본"
        public final List<String> dropped = new ArrayList<>();
        public String note = "";
    }

    // ── 진입점 ───────────────────────────────────────────────────────
    public static Result build(Request req) {
        Result out = new Result();
        if (req == null) return out;
        String text = req.instruction == null ? "" : req.instruction.trim();
        String example = req.exampleDesc == null ? "" : req.exampleDesc.trim().replace('_', ' '); // 154: 진단형 dark_gray 표기도 색으로 읽는다

        String gender = resolveGender(req, text, example);
        out.gender = gender;

        OutfitTaxonomy.Look look = selectLook(req, text, example, gender);
        if (look != null) {
            out.lookId = look.id;
            out.lookLabel = look.label;
        }

        Map<String, String> seg = new LinkedHashMap<>();
        if (look != null) {
            seg.put("subject", look.subject);
            seg.put("garment", look.garment);
            seg.put("neck", look.neck);
            seg.put("extra", look.extra);
            seg.put("fit", look.fit);
            seg.put("material", look.material);
            seg.put("light", look.light);
            out.sourceLabel = text.isEmpty() ? "참고 옷" : "지시";
        } else {
            // 사전에 없는 지시: 성별에 맞는 최소 앵커만 두고 원문을 쓰지 않는다
            // (한국어가 CLIP에 들어가면 토큰만 먹고 아무것도 안 만든다).
            seg.put("subject", "M".equals(gender) ? "man" : ("F".equals(gender) ? "woman" : "person"));
            seg.put("garment", "different outfit");
            out.sourceLabel = "기본";
        }

        // 1) 참고 옷 특징을 슬롯에 반영. 149 피클: 룩이 잡히면 참고옷이 프롬프트에
        //    아예 안 닿던 것을 고친다. 지시 부분 어휘(2단계)가 뒤에서 덮으므로 지시가 우선이다.
        if (!example.isEmpty()) {
            applyExampleToSlots(seg, example, text);
        }
        // 2) 지시의 부분 어휘를 슬롯에 반영
        List<OutfitTaxonomy.Part> parts = OutfitTaxonomy.partsIn(text);
        List<String> guardRemovals = new ArrayList<>();
        for (OutfitTaxonomy.Part p : parts) {
            applyPart(seg, p, guardRemovals, text);
        }
        // 154: 지시가 셔츠/블라우스면 기본룩 원피스를 이긴다(셔츠 남성큐 제거와 한 묶음).
        if ((text.contains("셔츠") || text.contains("블라우스"))
                && !text.contains("원피스") && !text.contains("드레스")) {
            String g = seg.get("garment") == null ? "" : seg.get("garment").toLowerCase(Locale.ROOT);
            if (g.contains("dress") || g.contains("different outfit") || g.contains("sweatshirt")) {
                seg.put("garment", text.contains("블라우스") ? "blouse" : "shirt");
                seg.remove("neck"); seg.remove("fit");
                if (seg.get("material") != null && seg.get("material").contains("knit")) seg.remove("material");
                out.lookId = ""; out.lookLabel = ""; out.sourceLabel = "지시";
                look = null;
            }
        }
        // 3) 색: 지시 > 참고 옷
        String color = colorFrom(seg.get("garment"), parts, example);
        if (color != null) seg.put("garment", setColor(seg.get("garment"), color));

        // 4) 새 그림(txt2img)은 전신이 보여야 옷이 읽힌다.
        if (!req.hasPhoto) seg.put("framing", "full body, standing");

        // 5) 예산 맞추기: 우선순위 낮은 슬롯부터 뺀다.
        trim(seg, out.dropped, OutfitTaxonomy.SAFE_BODY - OutfitTaxonomy.EST_MARGIN);

        out.positive = compact(join(seg));
        // 6) 성별·경로별 가드
        if ("M".equals(gender)) {
            out.positive = compact(stripFemaleTokens(out.positive));
        }
        if (!req.hasPhoto && !isSheer(seg, text)) {
            out.positive = appendToken(out.positive, OutfitTaxonomy.POSITIVE_GUARD,
                    OutfitTaxonomy.SAFE_BODY - OutfitTaxonomy.EST_MARGIN);
        }

        // 7) 네거티브
        if (req.negativeSupported && req.hasPhoto) {
            out.negative = negative(look, gender, parts, guardRemovals, seg, text, out.dropped);
        } else {
            out.negative = "";
            out.note = req.hasPhoto ? "" : "새 그림 경로는 네거티브를 받지 못해 긍정 가드로 대신함";
        }

        // 8) 2패스(디테일) 문구
        if (req.detailPass && look != null) {
            out.pass2 = look.pass2 == null ? "" : look.pass2;
        }
        return out;
    }

    // ── 성별 ─────────────────────────────────────────────────────────
    /**
     * 성별은 사진만으로 믿을 수 없다(어깨폭·가슴선은 옷과 구도에 눌린다).
     * 그래서 우선순위가 명확하다:
     *   화면 선택 > 지시 문구 > 참고 옷 분석 > 불명("").
     * 불명이면 여성 전용 토큰(cleavage 등)을 쓰지 않는다.
     */
    public static String resolveGender(Request req, String text, String example) {
        if (req.lookId != null) {
            OutfitTaxonomy.Look lk = OutfitTaxonomy.byId(req.lookId);
            if (lk != null) return lk.gender;
        }
        if (req.gender != null && !req.gender.isEmpty()) return req.gender;
        String g = genderFromText(text);
        if (!g.isEmpty()) return g;
        // 참고 옷 특징에는 성별 신호가 약하게 들어온다(analyzer가 male/female 힌트를 붙인다).
        String lower = example == null ? "" : example.toLowerCase(Locale.ROOT);
        // 149 피클: "female figure" 안에 "male figure"가 부분일치해 여성 참고옷이 남성으로 판정됐다.
        if (lower.contains("female figure") || lower.contains("skirt") || lower.contains("dress")) return "F";
        if (lower.matches("(?s).*\\bmale figure\\b.*") || lower.contains("neckties") || lower.contains("lapel")) return "M";
        return "";
    }

    /** 지시 문구만으로 성별을 정한다. 여성/남성 신호가 둘 다 있으면 불명. */
    public static String genderFromText(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(Locale.ROOT);
        boolean f = containsAny(lower, OutfitTaxonomy.FEMALE_CUES.split("\\|"));
        boolean m = containsAny(lower, OutfitTaxonomy.MALE_CUES.split("\\|"));
        if (f && !m) return "F";
        if (m && !f) return "M";
        if (f && m) {
            // "남자 잠옷"처럼 남성 지시가 더 구체적이면 남성
            return lower.contains("남자") || lower.contains("남성") ? "M" : "F";
        }
        return "";
    }

    // ── 룩 선택 ──────────────────────────────────────────────────────
    public static OutfitTaxonomy.Look selectLook(Request req, String text, String example, String gender) {
        if (req.lookId != null) {
            OutfitTaxonomy.Look lk = OutfitTaxonomy.byId(req.lookId);
            if (lk != null) return lk;
        }
        String g = gender == null ? "" : gender;
        OutfitTaxonomy.Look byText = OutfitTaxonomy.find(text, g);
        if (byText != null) return byText;
        OutfitTaxonomy.Look byAttr = OutfitTaxonomy.fromAttributes(example, g);
        if (byAttr != null) return byAttr;
        // 154(피클 02:36 다섯 번째 원인): 참고옷이 셔츠/니트 상의인데 룩 사전이
        // garment 명사를 버리고 여성 기본룩(니트 원피스)으로 갈아타던 구조를 막는다.
        // 참고 상의가 있고 하의·원피스 관측이 없으면 기본룩을 쓰지 않고
        // applyExampleToSlots가 참고 garment를 직접 슬롯에 넣는다.
        String ex = example == null ? "" : example.toLowerCase(Locale.ROOT);
        boolean refTop = ex.contains("shirt") || ex.contains("blouse")
                || ex.contains("knit top") || ex.matches("(?s).*\\btop\\b.*");
        boolean refBottomOrDress = ex.contains("skirt") || ex.contains("pants")
                || ex.contains("dress") || ex.contains("jeans");
        if (refTop && !refBottomOrDress) return null;
        // 성별만 정해졌고 룩이 없으면 안전한 기본값
        if ("M".equals(g)) return OutfitTaxonomy.byId("m_casual");
        if ("F".equals(g)) return OutfitTaxonomy.byId("date_offshoulder_knit");
        return null;
    }

    // ── 슬롯 반영 ────────────────────────────────────────────────────
    private static void applyExampleToSlots(Map<String, String> seg, String example, String instruction) {
        // 151 최종점검: 섹시/깊은V 지시인데 참고옷 오분석(하이넥)이 넥라인을 덮던 버그.
        boolean sexyCue = instruction != null && (instruction.contains("섹시") || instruction.contains("깊은")
                || instruction.contains("가슴골") || instruction.toLowerCase(Locale.ROOT).contains("deep v"));
        String ex = example.toLowerCase(Locale.ROOT);
        if (ex.contains("deep plunging")) seg.put("neck", "deep plunging V-neckline, visible cleavage");
        else if (ex.contains("v-neck")) seg.put("neck", "V-neckline");
        else if (ex.contains("off-shoulder")) seg.put("neck", "bare shoulders");
        else if (ex.contains("halter")) seg.put("neck", "halter neck, bare shoulders");
        else if (ex.contains("tube") || ex.contains("strapless")) seg.put("neck", "strapless, bare shoulders");
        else if (ex.contains("square")) seg.put("neck", "square neckline");
        else if ((ex.contains("high neckline") || ex.contains("collar")) && !sexyCue) seg.put("neck", "high neckline");
        // 154: 참고 garment 명사가 룩 garment보다 우선한다(셔츠→원피스 교체 금지).
        String garment = seg.get("garment") == null ? "" : seg.get("garment");
        String gLow = garment.toLowerCase(Locale.ROOT);
        if ((ex.contains("shirt") || ex.contains("blouse") || ex.contains("knit top"))
                && (gLow.contains("dress") || gLow.contains("sweatshirt")
                        || gLow.contains("different outfit"))) {
            String noun = ex.contains("blouse") ? "blouse"
                    : (ex.contains("knit top") ? "knit top" : "shirt");
            seg.put("garment", noun);
            seg.remove("neck"); seg.remove("fit"); seg.remove("material");
            if (ex.contains("knit")) seg.put("material", "knit");
        }
        if (ex.contains("long sleeves")) seg.put("garment", append(stripSleeveWords(seg.get("garment")), "long sleeves"));
        else if (ex.contains("short sleeves")) seg.put("garment", append(stripSleeveWords(seg.get("garment")), "short sleeves"));
        else if (ex.contains("sleeveless")) seg.put("garment", stripSleeveWords(seg.get("garment")) + ", sleeveless");
        if (ex.contains("pleated")) seg.put("extra", append(seg.get("extra"), "pleated skirt"));
        else if (ex.contains("pants") || ex.contains("slacks") || ex.contains("jeans")) {
            seg.put("extra", append(seg.get("extra"), "pants"));
        }
        if (ex.contains("lace")) seg.put("material", "lace");
        else if (ex.contains("knit")) seg.put("material", "knit");
        else if (ex.contains("satin")) seg.put("material", "satin, glossy fabric");
        else if (ex.contains("tweed")) seg.put("material", "tweed");
        else if (ex.contains("sequin")) seg.put("material", "sequin, glitter");
    }

    /**
     * 지시의 부분 어휘 한 개를 슬롯에 반영한다.
     * @param removals 이 룩의 네거티브에서 지워야 할 문구가 쌓인다(예: 시스루 요청 → sheer 제거)
     */
    private static void applyPart(Map<String, String> seg, OutfitTaxonomy.Part p,
                                  List<String> removals, String text) {
        if (p == null) return;
        if (!p.conflict.trim().isEmpty()) {
            for (String c : p.conflict.split(",")) {
                String t = c.trim();
                if (!t.isEmpty()) removals.add(t.toLowerCase(Locale.ROOT));
            }
        }
        switch (p.kind) {
            case "neck":
                seg.put("neck", p.en);
                break;
            case "sleeve":
                // 소매 단어는 garment·neck·extra 어디에 있어도 하나만 남긴다.
                for (String k : new String[]{"garment", "neck", "extra"}) {
                    if (seg.get(k) != null) seg.put(k, stripSleeveWords(seg.get(k)));
                    if (seg.get(k) != null && seg.get(k).trim().isEmpty()) seg.remove(k);
                }
                seg.put("garment", append(seg.get("garment"), p.en));
                break;
            case "mat":
                seg.put("material", p.en);
                break;
            case "pat":
                seg.put("garment", append(seg.get("garment"), p.en));
                break;
            case "bot":
                seg.put("garment", append(seg.get("garment"), p.en));
                if (text != null && (text.contains("바지") || text.contains("치마"))
                        && seg.get("garment").toLowerCase(Locale.ROOT).contains("dress")) {
                    removals.add("dress");   // 드레스→상하의 분리 요청
                }
                break;
            case "shape":
                seg.put("garment", append(seg.get("garment"), p.en));
                break;
            case "color":
                seg.put("color", p.en);
                break;
            default:
                break;
        }
    }

    // ── 색 ──────────────────────────────────────────────────────────
    // 154: 두 낱말 색(dark gray 등)을 앞에 둬야 "dark gray"가 gray로 잘리지 않는다.
    private static final String[] COLORS = {"dark gray", "light gray", "navy blue", "light blue",
            "black", "white", "ivory", "cream", "beige", "gray", "charcoal", "burgundy",
            "brown", "navy", "red", "pink", "purple", "silver", "blue", "green", "orange"};

    private static String colorFrom(String garment, List<OutfitTaxonomy.Part> parts, String example) {
        for (OutfitTaxonomy.Part p : parts) if ("color".equals(p.kind)) return p.en;
        // 154(피클): startsWith("gray")는 "dark gray ..."에서 null이라 룩 기본색이
        // 그대로 갔다. 색 토큰을 어디에 있든 낱말 경계로 찾는다.
        String ex = example == null ? "" : example.toLowerCase(Locale.ROOT);
        for (String c : COLORS) {
            if (ex.matches("(?s).*\\b" + c.replace(" ", "\\s+") + "\\b.*")) return c;
        }
        return null;
    }

    /** 옷 문구의 색 단어만 갈아 끼운다. 색이 없으면 앞에 붙인다.
     *  133: 대표 의상(첫 조각)만 바꿔색을 본다. "navy two-piece suit, white dress shirt"에서
     *  참고 옷 색이 navy인데 셔츠까지 navy로 칠하면 흰 셔츠·타이 대비가 사라져 수트가 뭉개졌다. */
    static String setColor(String garment, String color) {
        if (garment == null || garment.trim().isEmpty()) return color;
        if (color == null || color.trim().isEmpty()) return garment;
        String head = garment.trim();
        String tail = "";
        int comma = head.indexOf(',');
        if (comma > 0) { tail = head.substring(comma); head = head.substring(0, comma); }
        String lowerHead = head.toLowerCase(Locale.ROOT);
        for (String c : COLORS) {
            if (c.equals(color)) continue;
            int at = lowerHead.indexOf(c);
            if (at >= 0 && (at == 0 || lowerHead.charAt(at - 1) == ' ')) {
                return head.substring(0, at) + color + head.substring(at + c.length()) + tail;
            }
        }
        if (lowerHead.contains(color)) return garment;
        String first = color.split(" ")[0];
        if (lowerHead.contains(first)) return garment;
        return color + " " + head + tail;
    }

    // ── 네거티브 ────────────────────────────────────────────────────
    static String negative(OutfitTaxonomy.Look look, String gender, List<OutfitTaxonomy.Part> parts,
                           List<String> removals, Map<String, String> seg, String text,
                           List<String> dropped) {
        List<String> chunks = new ArrayList<>();
        // 154: 목걸이 임의 생성 금지(네거티브 예산 29/71로 자리 있음).
        // 지시에 목걸이가 명시된 경우만 빼지 않는다.
        if (text == null || !(text.contains("목걸이") || text.toLowerCase(Locale.ROOT).contains("necklace"))) {
            chunks.add("necklace"); chunks.add("pendant"); chunks.add("jewelry");
        }
        for (String c : OutfitTaxonomy.DEFAULT_NEG_BASE.split(",")) {
            String t = c.trim();
            if (!t.isEmpty()) chunks.add(t);
        }
        if (look != null && look.negatives != null && !look.negatives.trim().isEmpty()) {
            for (String c : look.negatives.split(",")) {
                String t = c.trim();
                if (!t.isEmpty()) chunks.add(t);
            }
        }
        if ("M".equals(gender)) {
            for (String c : OutfitTaxonomy.MALE_GUARD_NEG.split(",")) {
                String t = c.trim();
                if (!t.isEmpty()) chunks.add(t);
            }
        }
        // 이번 요청이 쓰는 신호를 막는 문구는 지운다(가드).
        if (look != null) {
            for (String g : look.guards.split(",")) {
                String t = g.trim().toLowerCase(Locale.ROOT);
                if (!t.isEmpty()) removals.add(t);
            }
        }
        String positiveLower = join(seg).toLowerCase(Locale.ROOT);
        List<String> kept = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String c : chunks) {
            String t = c.trim();
            if (t.isEmpty()) continue;
            if (seen.contains(t.toLowerCase(Locale.ROOT))) continue;   // base/룩/성별 중복 제거
            seen.add(t.toLowerCase(Locale.ROOT));
            String low = t.toLowerCase(Locale.ROOT);
            boolean blocked = false;
            for (String r : removals) {
                if (!r.isEmpty() && (low.equals(r) || low.contains(r) || r.contains(low))) {
                    blocked = true;
                    break;
                }
            }
            // 네거티브 문구가 이번 긍정 프롬프트의 핵심 단어를 직접 막으면 뺀다.
            if (!blocked && positiveLower.contains(" " + low + " ")) blocked = true;
            if (!blocked) kept.add(t);
        }
        // 추정 토큰 상한(EST_LIMIT)까지 앞에서부터 채운다. 뒤가 덜 중요하다.
        StringBuilder out = new StringBuilder();
        for (String t : kept) {
            String candidate = out.length() == 0 ? t : out + ", " + t;
            if (estimate(candidate) > OutfitTaxonomy.NEG_EST_LIMIT) {
                if (dropped != null) dropped.add("neg:" + t);
                continue;
            }
            out.setLength(0);
            out.append(candidate);
        }
        return out.toString();
    }

    // ── 유틸 ────────────────────────────────────────────────────────
    /** ImagePromptTranslator.estimateTokens()와 같은 식(±4토큰 오차). */
    static int estimate(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return Math.max(1, Math.round(s.trim().length() / 4.3f));
    }

    private static void trim(Map<String, String> seg, List<String> dropped, int budget) {
        String[] order = {"light", "material", "fit", "framing", "neck", "extra"};
        for (String key : order) {
            if (estimate(join(seg)) <= budget) return;
            String v = seg.get(key);
            if (v == null || v.trim().isEmpty()) continue;
            int comma = v.lastIndexOf(',');
            if (comma > 0) {
                seg.put(key, v.substring(0, comma).trim());
                dropped.add(key + ":" + v.substring(comma + 1).trim());
            } else {
                seg.remove(key);
                dropped.add(key + ":" + v.trim());
            }
            // 뺀 뒤에도 넘으면 같은 키를 한 번 더(조각 단위로) 줄인다.
            while (estimate(join(seg)) > budget && seg.get(key) != null
                    && seg.get(key).contains(",")) {
                String cur = seg.get(key);
                seg.put(key, cur.substring(0, cur.lastIndexOf(',')).trim());
            }
        }
    }

    private static String join(Map<String, String> seg) {
        StringBuilder sb = new StringBuilder();
        for (String key : new String[]{"subject", "garment", "neck", "extra", "fit", "material", "light", "framing"}) {
            String v = seg.get(key);
            if (v == null || v.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(v.trim());
        }
        return sb.toString();
    }

    /**
     * 조각 단위로 합친다. 이미 있는 낱말(off-shoulder, knit …)은 다시 넣지 않는다.
     * 12스텝 모델에서 같은 토큰을 두 번 쓰면 그만큼 다른 지시가 밀린다.
     */
    /**
     * 같은 신호를 두 번 쓰지 않는다. "cream off-shoulder ribbed knit dress, off-shoulder"처럼
     * 슬롯이 겹치면 뒤 조각을 버린다. 12스텝 모델은 중복 토큰만큼 다른 지시를 못 읽는다.
     */
    static String compact(String prompt) {
        if (prompt == null) return "";
        List<String> kept = new ArrayList<>();
        String acc = "";
        for (String piece : prompt.split(",")) {
            String p = piece.trim();
            if (p.isEmpty()) continue;
            String low = p.toLowerCase(Locale.ROOT);
            if (!acc.isEmpty() && acc.contains(low)) continue;
            boolean everyWordSeen = true;
            for (String word : low.split(" ")) {
                if (word.isEmpty()) continue;
                if (!acc.contains(word)) { everyWordSeen = false; break; }
            }
            if (!acc.isEmpty() && everyWordSeen) continue;
            kept.add(p);
            acc = acc.isEmpty() ? low : acc + ", " + low;
        }
        return String.join(", ", kept);
    }

    private static String append(String base, String add) {
        if (base == null || base.trim().isEmpty()) return add == null ? "" : add.trim();
        if (add == null || add.trim().isEmpty()) return base.trim();
        StringBuilder out = new StringBuilder(base.trim());
        String lowBase = base.toLowerCase(Locale.ROOT);
        for (String piece : add.split(",")) {
            String p = piece.trim();
            if (p.isEmpty()) continue;
            String lowP = p.toLowerCase(Locale.ROOT);
            if (lowBase.contains(lowP)) continue;
            // 한 낱말씩도 확인한다("knit dress" 뒤에 "knit"을 또 넣지 않는다).
            boolean everyWordSeen = true;
            for (String word : lowP.split(" ")) {
                if (word.isEmpty()) continue;
                if (!lowBase.contains(word)) { everyWordSeen = false; break; }
            }
            if (everyWordSeen) continue;
            out.append(", ").append(p);
            lowBase = out.toString().toLowerCase(Locale.ROOT);
        }
        return out.toString();
    }

    private static String appendToken(String base, String add, int budget) {
        if (estimate(base) + estimate(add) > budget) return base;
        return append(base, add);
    }

    private static String stripSleeveWords(String garment) {
        if (garment == null) return "";
        return garment.replaceAll("(?i),?\\s*(long sleeves|short sleeves|sleeveless|cap sleeves)", "").trim();
    }

    /** 남성 분기에서 여성 전용 토큰을 걷어낸다(방어적 이중 확인). */
    static String stripFemaleTokens(String positive) {
        if (positive == null) return "";
        String out = positive
                .replaceAll("(?i)visible cleavage,?\\s*", "")
                .replaceAll("(?i)deep plunging V-neckline,?\\s*", "")
                .replaceAll("(?i)large full breasts,?\\s*", "")
                .replaceAll("(?i)breasts pressed together,?\\s*", "")
                .replaceAll("(?i)round soft natural curves,?\\s*", "")
                .replaceAll("(?i)visible collarbone,?\\s*", "")
                .replaceAll("(?i)halter neck,?\\s*", "")
                .replaceAll("(?i)tube top,?\\s*", "")
                .replaceAll("(?i)strapless,?\\s*", "")
                .replaceAll("^[,\\s]+", "")
                .replaceAll(",\\s*,", ",");
        return out;
    }

    private static boolean isSheer(Map<String, String> seg, String text) {
        String all = (join(seg) + " " + text).toLowerCase(Locale.ROOT);
        return all.contains("sheer") || all.contains("see-through") || all.contains("시스루");
    }

    private static boolean containsAny(String haystack, String[] needles) {
        for (String n : needles) {
            String k = n.trim().toLowerCase(Locale.ROOT);
            if (!k.isEmpty() && haystack.contains(k)) return true;
        }
        return false;
    }

    // ── 자기 점검(개발용) ────────────────────────────────────────────
    public static void main(String[] args) {
        Request r = new Request();
        r.instruction = args.length > 0 ? args[0] : "교복룩으로 바꿔줘";
        r.gender = args.length > 1 ? args[1] : "";
        Result res = build(r);
        System.out.println("positive: " + res.positive);
        System.out.println("negative: " + res.negative);
        System.out.println("pass2   : " + res.pass2);
    }
}
