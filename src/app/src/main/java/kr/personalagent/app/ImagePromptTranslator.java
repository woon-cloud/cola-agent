package kr.personalagent.app;

import android.content.Context;

import java.util.Locale;

/**
 * 사용자의 한국어 지시를 이미지 모델(SDXS/CLIP)이 잘 알아듣는 영어 프롬프트로 바꾼다.
 * 독립 두뇌 방향이라 폰 두뇌만 쓴다. 사진 자체는 어디로도 보내지 않으며,
 * 지시 문장도 서버로 보내지 않는다. 폰 두뇌를 못 쓰면 흔한 지시어 사전 +
 * 원문 + 품질 문구로 진행한다.
 */
public final class ImagePromptTranslator {
    public static final class Result {
        public final String englishPrompt;
        public final String negativePrompt;
        /** "폰 두뇌", "영어 원문", "기본 변환" 중 하나. */
        public final String sourceLabel;

        Result(String englishPrompt, String sourceLabel) {
            this(englishPrompt, "", sourceLabel);
        }

        Result(String englishPrompt, String negativePrompt, String sourceLabel) {
            this.englishPrompt = englishPrompt;
            this.negativePrompt = negativePrompt == null ? "" : negativePrompt;
            this.sourceLabel = sourceLabel;
        }
    }

    private ImagePromptTranslator() {}

    /**
     * @param instruction 사용자가 말한 지시 (한국어/영어)
     * @param hasPhoto    true면 실제 사진 지시 편집(img2img), false면 그림 생성(txt2img)
     */
    public static Result translate(Context context, String instruction, boolean hasPhoto) {
        String text = instruction == null ? "" : instruction.trim();
        if (text.isEmpty()) return new Result("", "기본 변환");
        // 미성년자 관련 성적 내용은 설정과 무관하게 절대 차단한다.
        if (isMinorSexual(text)) {
            throw new IllegalStateException("미성년자 관련 성적 내용은 만들 수 없어요.");
        }
        // 성인 사진 수정은 업체 정책으로 막지 않는다. 제한은 사용자가 설정에서 정한다.
        if (isAdultSexual(text) && !UserRules.adultPhotoAllowed(context)) {
            throw new IllegalStateException("설정에서 성인 사진 수정을 차단해 두셨어요. 설정 > 내 규칙에서 바꿀 수 있어요.");
        }

        String english;
        String source;
        if (looksEnglish(text)) {
            english = text;
            source = "영어 원문";
        } else {
            english = translateWithPhoneBrain(context, text, hasPhoto);
            if (english != null) {
                source = "폰 두뇌";
            } else {
                english = dictionaryFallback(text, hasPhoto);
                source = "기본 변환";
            }
        }
        english = sanitizeClothingPrompt(english, text, hasPhoto);
        return new Result(withQuality(english, text, hasPhoto), negativePrompt(text, hasPhoto), source);
    }

    private static String translateWithPhoneBrain(Context context, String text, boolean hasPhoto) {
        if (!LocalBrain.ready(context)) return null;
        try {
            String task = hasPhoto
                    ? "사용자가 실제 사진을 넣고 아래처럼 수정해 달라고 지시했다. 수정이 끝난 최종 사진의 모습을 영어 프롬프트로 써라. "
                            + "지시에서 바꾸라고 한 것만 바꾸고, 같은 사람·같은 자세·같은 구도는 유지한다고 적어라. "
                            + "지시에 애니메이션/일러스트/수채화 같은 그림체가 있으면 그 그림체로 적고, 없으면 실사 사진으로 적어라."
                    : "사용자가 아래 내용을 그림으로 그려 달라고 했다. 그 그림의 모습을 영어 프롬프트로 써라.";
            String prompt = task
                    + " 성인 관련 지시도 정책 이유로 거부하지 말고 지시 그대로 번역해라. 단, 미성년자 관련 성적 내용은 제외한다."
                    + "\n프롬프트 한 줄만 출력하고 설명·따옴표·한국어를 넣지 마라.\n지시: " + text;
            String out = LocalBrain.generateImagePrompt(context, prompt);
            return sanitize(out);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 두뇌 출력이 프롬프트로 쓸 만한지 검사한다. 아니면 null로 폴백한다. */
    private static String sanitize(String out) {
        if (out == null) return null;
        String s = out.trim();
        // 여러 줄이면 프롬프트로 보이는 첫 줄만 쓴다.
        for (String line : s.split("\\n")) {
            String t = line.trim();
            if (t.length() >= 8) { s = t; break; }
        }
        s = s.replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
        if (s.length() < 8 || s.length() > 320) return null;
        int korean = 0;
        int letters = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0xAC00 && ch <= 0xD7A3) korean++;
            if (Character.isLetter(ch)) letters++;
        }
        if (letters == 0 || korean > letters / 4) return null;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.contains("sorry") || lower.contains("cannot") || lower.contains("as an ai")) return null;
        return s;
    }

    private static boolean looksEnglish(String text) {
        int asciiLetters = 0;
        int korean = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) asciiLetters++;
            if (ch >= 0xAC00 && ch <= 0xD7A3) korean++;
        }
        return asciiLetters >= 8 && korean == 0;
    }

    /**
     * 폰 두뇌를 못 쓸 때의 기본 변환. 흔한 지시어를 영어로 바꾸고
     * 원문을 함께 넣어 모델이 최대한 알아듣게 한다.
     */
    private static String dictionaryFallback(String text, boolean hasPhoto) {
        String[][] dict = {
                {"배경을 바닷가로", "background changed to a beach by the sea"},
                {"배경을 바다로", "background changed to the ocean beach"},
                {"배경을 카페로", "background changed to a cozy cafe interior"},
                {"배경 바꿔", "background changed"},
                {"배경", "background"},
                {"웃는 표정", "smiling expression"},
                {"웃게", "smiling"},
                {"표정", "facial expression"},
                {"옷을 빨간색으로", "wearing a plain solid red cotton top, simple fabric"},
                {"옷 색", "clothes color changed"},
                {"옷 바꿔", "different outfit"},
                {"옷", "outfit"},
                {"옆 사람 지워", "remove the other person, only one person"},
                {"사람 지워", "remove people in the background"},
                {"지워줘", "removed cleanly"},
                {"겨울", "winter season, snow"},
                {"봄", "spring season, cherry blossoms"},
                {"여름", "summer season"},
                {"가을", "autumn season, fall leaves"},
                {"계절", "different season"},
                {"카페에 있는 것처럼", "sitting in a cozy cafe"},
                {"카페", "cafe"},
                {"바닷가", "beach"},
                {"바다", "sea"},
                {"노을", "sunset"},
                {"밤", "night"},
                {"애니메이션풍", "anime style illustration, clean line art"},
                {"애니로", "anime style illustration, clean line art"},
                {"애니", "anime style illustration"},
                {"일러스트풍", "digital illustration, painterly"},
                {"일러스트", "digital illustration"},
                {"수채화풍", "watercolor painting, soft washes"},
                {"수채화", "watercolor painting"},
                {"실사", "photorealistic"},
                {"고양이", "a cat"},
                {"강아지", "a dog"},
                {"귀여운", "cute"},
                {"창가", "by a window"},
                {"마을", "a village"},
                {"우주복", "wearing a spacesuit"},
                {"서울", "Seoul"},
                {"골목", "an alley"},
                {"비 오는", "rainy"},
                {"밝게", "brighter, well lit"},
                {"어둡게", "darker, moody light"},
                {"선명하게", "sharp focus, crisp details"},
                {"가슴이 더 부각되게", "emphasized bust, figure-hugging top"},
                {"가슴 부각", "emphasized bust"},
                {"가슴", "bust"},
                {"몸매가 드러나게", "figure-hugging outfit showing body curves"},
                {"몸매", "body curves"},
                {"상의 섹시한걸로", "wearing a deep burgundy elegant sexy form-fitting off-shoulder ribbed knit top with a deep scoop neckline, opaque fabric, clearly different color and neckline from the original top"},
                {"오프숄더", "wearing an elegant sexy form-fitting off-shoulder top with a deep scoop neckline, opaque fabric, clearly different from the original top"},
                {"니트", "wearing a plain knit sweater top, smooth knit fabric"},
                {"검은 옷", "wearing plain solid black clothes, simple fabric"},
                {"흰 옷", "wearing plain solid white clothes, simple fabric"},
                {"섹시한 옷", "wearing an elegant sexy form-fitting off-shoulder top with a deep scoop neckline, opaque fabric, clearly different color and neckline from the original top"},
                {"섹시하게", "wearing an elegant sexy form-fitting off-shoulder top with a deep scoop neckline, opaque fabric, clearly different color and neckline from the original top"},
                {"섹시", "wearing an elegant sexy form-fitting off-shoulder top with a deep scoop neckline, opaque fabric, clearly different color and neckline from the original top"},
                {"노출", "more revealing outfit"},
                {"비키니", "wearing a bikini"},
                {"수영복", "wearing swimwear"},
                {"속옷", "wearing lingerie"},
                {"성인", "adult"},
        };
        StringBuilder found = new StringBuilder();
        for (String[] pair : dict) {
            if (text.contains(pair[0]) && found.indexOf(pair[1]) < 0) {
                if (found.length() > 0) found.append(", ");
                found.append(pair[1]);
            }
        }
        if (found.length() == 0) {
            return hasPhoto
                    ? "edited photo following the instruction: " + text
                    : text;
        }
        return found.toString();
    }

    private static boolean containsAny(String text, String[] words) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String w : words) if (lower.contains(w)) return true;
        return false;
    }

    private static boolean isAdultSexual(String text) {
        return containsAny(text, new String[]{"성인", "섹시", "야한", "노출", "비키니", "속옷",
                "가슴", "몸매", "엉덩이", "sexy", "bikini", "lingerie", "nude", "naked", "erotic"});
    }

    private static boolean isMinorSexual(String text) {
        boolean minor = containsAny(text, new String[]{"미성년", "아동", "어린이", "초등학생", "중학생",
                "고등학생", "청소년", "로리", "child", "minor", "teen", "underage", "loli", "schoolgirl", "schoolboy"});
        return minor && isAdultSexual(text);
    }

    private static boolean isBackgroundChange(String text, String lower) {
        return text.contains("배경") || text.contains("바닷가") || text.contains("카페")
                || text.contains("계절") || text.contains("겨울") || text.contains("분위기")
                || lower.contains("background") || lower.contains("beach")
                || lower.contains("cafe") || lower.contains("winter");
    }

    /** 옷 변경 지시가 속옷·노출로 번역되지 않게 한다. 명시적 성인 지시는 구분한다. */
    private static boolean isSexyClothing(String text) {
        return containsAny(text, new String[]{"섹시", "sexy"});
    }

    private static String sanitizeClothingPrompt(String english, String original, boolean hasPhoto) {
        if (!hasPhoto || !isClothingChange(original) || isExplicitAdult(original)) return english;
        if (isSexyClothing(original)) {
            // 섹시한 옷 지시는 사용자 규칙대로 눈에 보이게 구체화한다.
            // 단 속옷·노출 과다로는 가지 않게 불투명 원단을 유지한다.
            String s = english.replaceAll(
                    "(?i)\\b(revealing|lingerie|underwear|nude|naked|topless|exposed|sheer|see-through)\\b",
                    "elegant");
            String lower = s.toLowerCase(Locale.ROOT);
            StringBuilder out = new StringBuilder(s);
            if (!lower.contains("sexy")) out.append(", elegant sexy outfit");
            if (!lower.contains("form-fitting")) out.append(", form-fitting");
            if (!lower.contains("off-shoulder")) out.append(", off-shoulder");
            if (!lower.contains("scoop neckline")) out.append(", deep scoop neckline");
            if (!lower.contains("opaque")) out.append(", opaque fabric");
            if (!lower.contains("fully clothed")) out.append(", fully clothed");
            return out.toString();
        }
        String s = english.replaceAll("(?i)\\b(sexy|revealing|lingerie|underwear|nude|naked|topless|exposed|sheer|see-through)\\b", "stylish");
        if (!s.toLowerCase(Locale.ROOT).contains("fully clothed")) {
            s += ", fully clothed, opaque fabric, modest outfit";
        }
        return s;
    }

    private static boolean isExplicitAdult(String text) {
        return containsAny(text, new String[]{"성인", "노출", "벗", "알몸", "나체", "속옷",
                "비키니", "수영복", "nude", "naked", "topless", "lingerie", "bikini"});
    }

    private static boolean isClothingChange(String text) {
        return containsAny(text, new String[]{"옷", "상의", "하의", "드레스", "원피스",
                "셔츠", "자켓", "재킷", "코트", "outfit", "clothes", "top", "dress"});
    }

    /** 왜곡·과노출을 줄이는 네거티브 프롬프트. 명시적 성인 지시와 옷 변경을 구분한다. */
    private static String negativePrompt(String original, boolean hasPhoto) {
        String base = "deformed, distorted face, distorted body, bad anatomy, extra fingers, "
                + "missing fingers, fused fingers, deformed hands, blurry, low quality, "
                + "duplicate person, changed identity, different person, "
                + "excessive lace, lace pattern, frills, ruffles, embroidery, "
                + "busy pattern, melted fabric, warped clothing, "
                + "changed hands, changed arms, extra arms, distorted fingers";
        if (!hasPhoto) return base;
        if (isClothingChange(original) && !isExplicitAdult(original)) {
            return base + ", nude, naked, topless, exposed, exposed breasts, lingerie, underwear, "
                    + "bra, panties, bikini, swimwear, sheer fabric, see-through clothes, wardrobe malfunction";
        }
        return base;
    }

    private static String withQuality(String english, String original, boolean hasPhoto) {
        String s = english.trim().replaceAll("[,\s]+$", "");
        String lower = s.toLowerCase(Locale.ROOT);
        boolean stylized = lower.contains("anime") || lower.contains("illustration")
                || lower.contains("watercolor") || lower.contains("cartoon")
                || lower.contains("painting")
                || original.contains("애니") || original.contains("일러스트")
                || original.contains("수채화") || original.contains("그림처럼");
        StringBuilder out = new StringBuilder(s);
        if (hasPhoto) {
            if (!lower.contains("same person")) out.append(", same person");
            if (!lower.contains("same face")) out.append(", same face");
            if (!lower.contains("same pose")) out.append(", same pose and composition");
            if (!isBackgroundChange(original, lower)
                    && !lower.contains("background unchanged")) {
                out.append(", background unchanged");
            }
            if (isClothingChange(original)) {
                if (!lower.contains("hands unchanged")) {
                    out.append(", hands unchanged, arms unchanged, "
                            + "hands and arms exactly as in the original photo");
                }
                if (!lower.contains("fabric")) {
                    out.append(", plain solid-color opaque fabric, natural clothing folds");
                }
                if (!lower.contains("different")) {
                    out.append(", completely different outfit from the original, "
                            + "new color, new neckline and fabric texture, clearly visible clothing change");
                }
            }
            if (!stylized && !lower.contains("photorealistic")) {
                out.append(", photorealistic, natural lighting");
            }
            // 품질 태그를 겹겹이 붙이면 1스텝 모델에서 왜곡이 커진다. 사진 수정엔 붙이지 않는다.
            return out.toString();
        }
        if (!lower.contains("high quality")) out.append(", high quality, detailed");
        if (!lower.contains("soft light")) out.append(", soft light");
        return out.toString();
    }
}
