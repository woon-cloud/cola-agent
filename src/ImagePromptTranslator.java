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
        /** "폰 두뇌", "영어 원문", "기본 변환", "옷 사전" 중 하나. */
        public final String sourceLabel;
        /** 133: 룩별 2패스(디테일) 프롬프트. 비어 있으면 2패스를 하지 않는다. */
        public String pass2 = "";
        /** 133: 고른 룩 id(진단·화면 표시용). */
        public String lookId = "";
        /** 133: 판정된 성별 "F"|"M"|"". */
        public String gender = "";
        /** 133: 참고 옷 특징을 이미 프롬프트에 반영했는지(ImageJobs가 중복 적용하지 않게). */
        public boolean exampleApplied = false;
        /** 156: 의도 플래그. pass2 게이트는 옷 단어가 아니라 이 값으로 건다(피클 14:09). */
        public boolean sexyRequested = false;
        public boolean referenceAsIs = false;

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
    /** 옷 스타일 선택지(사진 수정 화면). 기본값은 깊은 V넥 레이스. */
    public static final String[] STYLE_LABELS = {"깊은 V넥 레이스", "오프숄더 니트", "홀터넥", "클럽룩"};
    // v0.10.25 피클 ⑥: 색 미지정 시 밝은 색 기본(검은 옷은 원본과 구분이 안 돼
    // 안 바뀐 것처럼 보였다), 프롬프트는 12~14토큰으로 축소.
    // 107(피클): sexy를 맨 앞에 두면 모델이 속옷 쪽으로 끌려간다. 의상 명사를
    // 앞에 두고, 볼륨은 fitted bodice·full bust·hourglass waist로 표현한다.
    // 114(피클 검산): 112가 검고 비치는 레이스가 된 주범은 네거티브가 CLIP
    // 77토큰을 넘어(106토큰) 어둠 가드(dark shadow/muddy/black fabric)가 통째로
    // 잘린 것 + huge breasts 문맥이다(genΔ상 61.8→41.3, cleavDip 0.89).
    // 111 문구(white/ivory lace·visible cleavage·natural drape)를 복원하고
    // 크기·모임만 very large full breasts+breasts pressed together로 얹는다.
    // 네거티브는 budgetNegative로 76토큰 예산 안에서만 조립한다.
    /**
     * 116: 섹시 의상 핵심 문구. 참고 사진 추정(example=black_long_sleeves처럼
     * 깊은 V를 놓치는 경우)과 무관하게, 섹시 의상 지시거나 참고 사진이
     * 깊은 V로 판정되면 이 문구가 프롬프트 맨 앞에 항상 들어간다.
     * 목표 모양: 과장된 거대 볼륨이 아니라 한국 C컵 수준의 자연스럽고
     * 큰 볼륨, 둥글고 부드러운 자연 곡선, 중앙으로 모인 가슴골.
     * 그래서 huge/very large 같은 과장 표현은 쓰지 않고 large full로 둔다.
     * 실존 인물 이름은 넣지 않는다.
     */
    public static final String SEXY_CORE =
            "deep plunging V-neckline, visible cleavage gathered at center, "
                    + "large full breasts, round soft natural curves, "
                    + "breasts pressed together";
    public static final String[] STYLE_PROMPTS = {
            SEXY_CORE + ", white lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric",
            SEXY_CORE + ", white off-shoulder fitted ribbed knit dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric",
            SEXY_CORE + ", pink halter-neck dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque fabric",
            SEXY_CORE + ", red club dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque fabric"};

    public static Result translate(Context context, String instruction, boolean hasPhoto) {
        return translate(context, instruction, hasPhoto, null);
    }

    public static Result translate(Context context, String instruction, boolean hasPhoto,
                                   String stylePrompt) {
        return translate(context, instruction, hasPhoto, stylePrompt, "");
    }

    public static Result translate(Context context, String instruction, boolean hasPhoto,
                                   String stylePrompt, String exampleDesc) {
        return translate(context, instruction, hasPhoto, stylePrompt, exampleDesc, false);
    }

    /** 178: 버튼 실행이면 텍스트 분류와 무관하게 참고옷 모드를 결정적으로 켠다. */
    public static Result translate(Context context, String instruction, boolean hasPhoto,
                                   String stylePrompt, String exampleDesc,
                                   boolean forceReference) {
        String text = instruction == null ? "" : instruction.trim();
        if (text.isEmpty()) return new Result("", "기본 변환");
        // 미성년자 관련 성적 내용은 설정과 무관하게 절대 차단한다.
        if (isMinorSexual(text)) {
            throw new IllegalStateException("미성년자 관련 성적 내용은 만들 수 없어요.");
        }
        // 성인 사진 수정은 업체 정책으로 막지 않는다. 제한은 사용자가 설정에서 정한다.
        if (isAdultSexual(text) && !UserRules.adultPhotoAllowed(context)) {
            throw new IllegalStateException("설정에서 자유 의상 모드를 꺼 두셨어요. 설정 > 고급 · 개발자 설정 맨 아래에서 바꿀 수 있어요.");
        }

        // 133: 옷 변경이면 30종 남녀 룩 사전(OutfitPrompt)이 먼저 판단한다.
        //      - 교복·클럽·데이트·잠옷·남성 룩은 여기서 바로 조립한다(성별 분기·네거티브 가드·2패스).
        //      - 섹시룩은 130에서 실기기로 검증된 기존 경로(SEXY_CORE·넥라인 쐐기 2패스)를 그대로 쓴다.
        //        지금 잘 도는 경로를 사전 값으로 갈아치우면 재질·넥라인이 다시 흔들리기 때문이다.
        //      - 속옷 명시·성인 노출 지시는 종전 전용 경로를 유지한다.
        OutfitPrompt.Result outfit = outfitFor(text, exampleDesc, hasPhoto, forceReference);
        // 154: 참고옷이 셔츠/니트 상의라 기본룩을 금지한 경우 lookId가 비어 있어도
        // 참고 garment로 조립된 프롬프트를 버리지 않는다(버리면 사전 경로로 새어
        // 참고옷이 통째로 사라진다).
        // 155: 분석기 top이 generic "top"이면 refGarment 게이트를 못 통과해
        // 기본 스타일(깊은V 레이스 긴소매 원피스)로 떨어지던 구멍을 닫는다.
        // 참고옷 그대로 지시에서는 룩이 비어도 참고 조립 프롬프트를 쓴다.
        boolean refMode = (forceReference && exampleDesc != null && !exampleDesc.trim().isEmpty())
                || isReferenceAsIs(text, exampleDesc);
        boolean refGarment = outfit != null && outfit.lookId.isEmpty()
                && exampleDesc != null && !exampleDesc.trim().isEmpty()
                && (outfit.positive.contains("shirt") || outfit.positive.contains("blouse")
                        || outfit.positive.contains("knit top")
                        || outfit.positive.contains(" top")
                        || RefDeepVPass.isShortSleeves(outfit.positive));
        // 156: 참고 모드에서는 참고 유래 sexy_ 룩을 차단한다. lookId가 sexy_deepv면
        // refGarment 분기가 평가되지 않아 사전 경로(셔츠 11토큰)로 못 가던 구멍이다.
        boolean refSexyBlocked = refMode && outfit != null && isSexyLook(outfit.lookId);
        // 피클 16:41: 참고 없는 "흰 셔츠에 깊은 V로 가슴골"은 lookId가
        // sexy_라 사전 경로를 못 타고 기존 섹시 경로에서 white lace
        // long-sleeve dress가 됐다. 셔츠/블라우스 명시 지시는 사전 조립
        // (셔츠 보존 분기)을 쓴다.
        boolean shirtAsked = (text.contains("셔츠") || text.contains("블라우스"))
                && !text.contains("원피스") && !text.contains("드레스");
        if (outfit != null && (!outfit.lookId.isEmpty() || refGarment || refMode || shirtAsked)
                && (!isSexyLook(outfit.lookId) || refSexyBlocked || shirtAsked)) {
            String positive = outfit.positive;
            String lookId = outfit.lookId;
            String pass2 = hasPhoto ? detailPassPrompt(outfit.positive, outfit.pass2, outfit.lookId) : "";
            // 157: 참고 모드 최종 가드 + 의도 플래그를 조기반환에도 세운다.
            // 플래그가 비면 ImageEngine pass2 게이트가 이전 판 값을 본다.
            if (refMode) {
                String exLow = exampleDesc == null ? "" : exampleDesc.toLowerCase(Locale.ROOT);
                boolean refTop = RefDeepVPass.isReferenceTop(exLow);
                // 163 진단 원문: example=dark_gray_long_sleeves로 오분류돼
                // 프롬프트가 "person, dark gray different outfit, long sleeves"
                // 11토큰만 들어가고 pass2 게이트(deepV/cleav/top 전부 0)가
                // 통째로 닫혔다. 참고 모드인데 옷 명사가 하나도 없으면
                // 분석 오분류로 보고 셔츠 폴백을 켠다. 분류가 프롬프트를
                // 덮지 않게, generic 판정만으로는 긴소매를 확정하지 않는다.
                // 163: isReferenceTop은 long sleeves도 상의로 보지만,
                // generic 폴백은 옷 명사 부재 기준을 따로 유지한다.
                // 안 그러면 dark_gray_long_sleeves에서 폴백이 꺼진다.
                boolean genericFallback = !exLow.contains("shirt")
                        && !exLow.contains("blouse")
                        && !exLow.matches("(?s).*\\btop\\b.*")
                        && !exLow.contains("dress") && !exLow.contains("skirt")
                        && !exLow.contains("pants") && !exLow.contains("knit")
                        && !exLow.contains("sweater") && !exLow.contains("jacket")
                        && !exLow.contains("coat") && !exLow.contains("hoodie")
                        && !exLow.contains("suit") && !exLow.contains("lingerie")
                        && !exLow.contains("bikini");
                if (refTop || genericFallback) {
                    positive = positive
                            .replaceAll("(?i),?\\s*(sheer floral lace fabric|lace fabric|lace trim[^,]*)", "")
                            .replaceAll("(?i)\\blace\\b\\s*", "")
                            .replaceAll("(?i)long sheer lace sleeves|long lace sleeves|long sleeves",
                                    // 161 피클 21:50: 긴소매 참고옷의 long sleeves를
                                    // 지우면 반소매로 바뀐다. 참고 소매 그대로 유지.
                                    RefDeepVPass.isShortSleeves(exLow) ? "short sleeves"
                                            : exLow.contains("long sleeves") ? "long sleeves" : "")
                            .replaceAll("(?i)\\bdress\\b", exLow.contains("shirt") ? "shirt" : "top")
                            .replaceAll("(?i),?\\s*(pleated skirt|fitted mini skirt|skirt)", "")
                            .replaceAll(",\\s*,", ",").replaceAll("^[,\\s]+", "").trim();
                    if (isSexyLook(lookId)) lookId = "";
                    pass2 = "";
                    // 158: 157 실기기에서 회색 반소매 셔츠가 짙은 녹색 긴소매로
                    // 밀리고 가슴골도 없었다. 색·맨팔·깊은 V를 프롬프트 앞쪽
                    // 토큰으로 반복해 SD1.5 편향과 배경 녹색 맥락을 이긴다.
                    // 160: 핵심 토큰을 뒤에 붙이면 CLIP 뒤쪽에서 약해진다.
                    // 참고 깊은V 셔츠 목표를 프롬프트 맨 앞에 둔다.
                    // 162: 161 실기기에서 검은 긴소매 오프숄더로 재생성됐다.
                    // 원인: 디테일 앞토큰 9개 뒤에야 옷 명사(person, gray
                    // shirt)가 나와 추정 64토큰 중 명사가 40번째쯤이었고,
                    // thin lace edge·bare forearms가 오프숄더 archetype을
                    // 끌었다. 참고 깊은V 상의는 옷 명사를 맨 앞에 둔 짧은
                    // 프롬프트로 다시 조립한다(추정 40토큰 안팎).
                    if (exLow.contains("deep plunging") || genericFallback) {
                        String refColor = RefDeepVPass.garmentColor(exLow);
                        // 163 피클: dark gray가 회색 분기에서 빠져 black
                        // 네거티브까지 탈락했다. 회색 가족 전체를 한 분기로.
                        // 164: 단, dark gray를 medium gray로 강등하지 않는다.
                        // 163 실기기에서 강등+밝은 채움이 흰 셔츠를 만들었다.
                        // 분석기가 낸 명도를 그대로 맨 앞에 둔다.
                        boolean refGray = RefDeepVPass.isGrayFamily(refColor);
                        // 173: 172에서 light gray 3회 반복이 흰 셔츠를
                        // 만들었다(neg white shirt에도). 프롬프트 색은
                        // gray로 낮춰 참고옷 밝은 회색 수준에 맞춘다.
                        String promptColor = "light gray".equals(refColor)
                                ? "gray" : refColor;
                        String colorWord = refGray
                                ? (promptColor.isEmpty() ? "gray" : promptColor) + " cotton"
                                : refColor.isEmpty() ? (genericFallback ? "medium gray cotton" : "")
                                : refColor;
                        boolean refShort = RefDeepVPass.isShortSleeves(exLow)
                                || genericFallback;
                        boolean refLong = !refShort && exLow.contains("long sleeves");
                        String noun = exLow.contains("blouse") ? "blouse"
                                : (exLow.contains("shirt") || genericFallback)
                                ? "button shirt" : "top";
                        StringBuilder compact = new StringBuilder();
                        if (!colorWord.isEmpty()) compact.append(colorWord).append(' ');
                        compact.append(noun);
                        if (refShort) {
                            // 171: 소매 색도 참고 명도 그대로(light gray면 소매도 light gray).
                            compact.append(", ").append(promptColor.isEmpty() ? "gray" : promptColor)
                                    .append(" short sleeves");
                        } else if (refLong) {
                            compact.append(", long sleeves, shoulder seam on shoulders, shirt over shoulders");
                        } else {
                            compact.append(", shoulder seam on shoulders, shirt over shoulders");
                        }
                        // 164 피클: white buttons는 목표가 흰색일 때만.
                        // 회색 목표에서 white 토큰이 흰 셔츠로 끌었다(163).
                        compact.append(", open collar");
                        // 168: 분석기가 흰 단추를 검출했으면 회색 목표에서도
                        // white buttons를 낸다. 164에서 흰 셔츠 우려로 막았지만
                        // 참고옷 실제 디테일이고, 색은 맨 앞 dark gray와
                        // uniform 문구가 고정한다. 신호 없으면 지어내지 않는다.
                        // 172: 흰 단추 신호가 있는데도 검정 단추로
                        // 재생성됐다. large로 키워 단추 색을 못 박는다.
                        compact.append(("white".equals(refColor)
                                || exLow.contains("white buttons"))
                                ? ", large white buttons" : ", buttons");
                        // 168 색 통일: 한 가지 색 천임을 반복해 얼룩을 막는다.
                        // 170: 트림이 있어도 색 통일 문구를 유지한다.
                        // 169에서 이 문구가 빠져 베이지로 밀렸다.
                        if (!refColor.isEmpty()) {
                            compact.append(", uniform opaque ").append(promptColor)
                                    .append(" fabric, long hem");
                        }
                        if (refShort) {
                            // 168: 소매줄 신호가 있으면 아래 cuff 문구가
                            // 커프스를 겸하므로 중복 문구를 빼 토큰 예산을 지킨다.
                            if (!exLow.contains("cuff")) {
                                compact.append(", short sleeve cuffs");
                            }
                            // 164 피클: 반소매 참고면 1패스에도 맨팔을 명시.
                            // 168: bare arms/forearms 중복을 하나로 줄인다
                            // (디테일 토큰이 늘며 추정 82토큰으로 77을 넘었다).
                            compact.append(", bare forearms");
                        }
                        // 164: example에 stripe 신호가 없으면 지어내지 않는다.
                        // 163에서 줄무늬 토큰이 소실됐는데, 분석기가 stripe를
                        // 낸 판과 번역기가 지어낸 판을 구분할 수 없었다.
                        // 분석기(ExampleClothing)가 stripe를 내면 그대로 실린다.
                        if (exLow.contains("stripe")) {
                            // 169: 트림 위치를 앞단추 양쪽으로 못 박고
                            // 나머지 천은 무늬 없는 단색임을 명시한다.
                            compact.append(exLow.contains("gray stripe")
                                    ? ", two gray trim lines on placket only, solid plain fabric"
                                    : ", two black trim lines on placket only, solid plain fabric");
                        }
                        // 171: 소매줄은 트림 신호와 독립으로 낸다(한쪽만
                        // 검출돼도 토큰이 사라지지 않게).
                        if (exLow.contains("cuff")) {
                            compact.append(
                                    ", cuffs, three black stripes, gray gaps");
                        }
                        compact.append(", deep plunging V-neckline, visible cleavage");
                        // 162 피클: lace bra 참고의 레이스 축을 지우면
                        // pass2까지 레이스가 소실된다. 짧은 구로 복원.
                        // 168: plain "lace" 재질 신호와 lace trim 표기도
                        // 레이스 신호로 본다. 167은 분석기 lace가 여기
                        // 조건에 걸리지 않아 토큰이 사라졌다.
                        if (exLow.contains("lace bra")
                                || exLow.contains("lace trim")) {
                            compact.append(
                                    ", narrow lace edge only along neckline");
                        } else if (exLow.contains("stripe")
                                && exLow.contains("cuff")) {
                            // 172 폴백: 레이스 검출이 0이어도 깊은V+
                            // 이중트림+소매줄 조합은 참고옷의 레이스
                            // 브라가 V에 드러나는 형태라 테두리를 넣는다.
                            compact.append(
                                    ", narrow lace edge only along neckline");
                        } else if (genericFallback || exLow.contains("lace")) {
                            compact.append(", narrow lace edge only along neckline");
                        }
                        positive = compact.toString();
                    }
                }
            }
            // 159 재검증(클릭이): 1패스 positive에 레이스 브라를 넣었으면
            // 기존 네거티브의 black lace가 그 톤을 약하게 하지 않게 뺀다.
            String outfitNegative = outfit.negative;
            if (((refMode && positive.toLowerCase(Locale.ROOT).contains("deep plunging"))
                    || positive.toLowerCase(Locale.ROOT).contains("lace bra")
                    || positive.toLowerCase(Locale.ROOT).contains("thin lace")
                    || positive.toLowerCase(Locale.ROOT).contains("lace edge")
                    || positive.toLowerCase(Locale.ROOT).contains("lace neckline"))
                    && outfitNegative != null) {
                // 161: refTopMode 네거티브 첫 chunk "lace"가 positive lace bra와
                // 정면 충돌했다. black lace만이 아니라 lace 단독도 뺀다.
                outfitNegative = outfitNegative
                        .replaceAll("(?i)(^|,)\\s*lace\\s*(,|$)", "$1")
                        .replaceAll("(?i),?\\s*black lace\\b", "")
                        .replaceAll(",\\s*,", ",").replaceAll("^[,\\s]+", "").trim();
            }
            // Cue 지적: 텍스트-이미지 경로에서 하반신 불투명 가드가 빠졌다.
            // 네거티브에는 항상 넣고, txt2img(네이티브가 네거티브를 못 받음)는
            // 긍정문에도 opaque lower body clothing을 붙인다.
            if (!hasPhoto) {
                positive = AdultOutfitIntent.prependLowerGuard(positive);
            }
            // 161: 회색 참고옷이 남색/초록으로 밀린 방향만 옷 한정으로 막는다.
            String neg161 = outfitNegative == null ? "" : outfitNegative;
            // 162: 161 네거티브에는 black shirt/black sleeves/off-shoulder가
            // 아예 없어 검은 오프숄더 재생성을 막지 못했다. 회색 참고옷이면
            // 그 방향을 네거티브 맨 앞(하반신 가드 다음)에 둔다.
            if (refMode && RefDeepVPass.isGrayFamily(positive)
                    && !neg161.contains("white shirt")) {
                // 164 피클: 회색 목표면 흰 셔츠·연파랑 방향을 막고
                // (163 흰 긴소매 셔츠 실패), navy sleeves/green shirt는 뺀다.
                // 168: dark clothing은 dark gray 긍정과 충돌해 뺐다.
                // 검정 트림 신호가 있으면 black fabric/sleeves가 트림까지
                // 눌러서 옷 전체 검정 방향만 막고, 얼룩은 patchy로 막는다.
                // 168델타 P0③: 검정 네거티브는 '옷 전체 검정'만 막는다.
                // black shirt/fabric/sleeves가 검정 이중 줄무늬 트림까지
                // 눌렀다. 트림은 positive가 유지한다.
                neg161 = (RefDeepVPass.isShortSleeves(positive) ? "long sleeves, " : "")
                        // 172: 흰 단추 목표인데 검정 단추로 나왔다.
                        + (positive.toLowerCase(Locale.ROOT)
                                .contains("white buttons")
                                ? "black buttons, " : "")
                        // 175: 상의 시스루/레이스 차단. 174는 하반신
                        // 시스루 neg만 있어 lace 토큰이 상의 전체
                        // 레이스로 번졌다.
                        // 176(피클 비차단+175 판정): pinstripes/dress를
                        // 되살리고 black bra/lace sleeves를 넣는다.
                        // striped fabric은 positive three black stripes와
                        // 충돌해 빼고, 예산은 beige/crop 중복을 줄여 맞춘다.
                        + "sheer top, see-through top, lace top, lace sleeves, "
                        + "black bra, bare midriff, white shirt, "
                        + "navy shirt, all-black shirt, black sleeves, "
                        + "black shoulders, pinstripes, dress, off-shoulder"
                        + (neg161.isEmpty() ? "" : ", " + neg161);
            } else if (refMode && RefDeepVPass.isShortSleeves(positive)
                    && !neg161.contains("off-shoulder")) {
                neg161 = "off-shoulder, strapless, one shoulder"
                        + (neg161.isEmpty() ? "" : ", " + neg161);
            }
            Result r = new Result(positive,
                    budgetNegative(neg161, AdultOutfitIntent.LOWER_GUARD_NEG),
                    "옷 사전");
            r.lookId = lookId;
            ImageEngine.lastLookId = lookId;
            r.gender = outfit.gender;
            r.pass2 = pass2;
            r.exampleApplied = true;   // 참고 옷 특징은 조립기가 슬롯에 이미 넣었다
            r.referenceAsIs = refMode;
            r.sexyRequested = !refMode && isSexyClothing(text);
            ImageEngine.lastSexyRequested = r.sexyRequested;
            ImageEngine.lastReferenceAsIs = r.referenceAsIs;
            return r;
        }

        String english;
        String source;
        if (hasPhoto && stylePrompt != null && !stylePrompt.trim().isEmpty()
                && isClothingChange(text)) {
            // 옷 스타일을 고른 경우 프롬프트가 이미 정해져 있다. 폰 두뇌(Qwen)를
            // 불러 번역하면 로드·해제만으로 수십 초~수 분이 들고 메모리도 흔들려
            // 생성까지 늦어졌다. 사전 변환+선택 스타일로 바로 간다.
            english = dictionaryFallback(text, hasPhoto);
            source = "기본 변환";
        } else if (looksEnglish(text)) {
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
        boolean exampleDeepV = exampleDesc != null
                && exampleDesc.toLowerCase(Locale.ROOT).contains("deep plunging");
        english = sanitizeClothingPrompt(english, text, hasPhoto, stylePrompt, exampleDeepV,
                exampleDesc);
        Result out = new Result(withQuality(english, text, hasPhoto, exampleDeepV),
                negativePrompt(text, hasPhoto, exampleDesc), source);
        out.referenceAsIs = (forceReference && exampleDesc != null && !exampleDesc.trim().isEmpty())
                || isReferenceAsIs(text, exampleDesc);
        out.sexyRequested = !out.referenceAsIs && isSexyClothing(text);
        ImageEngine.lastSexyRequested = out.sexyRequested;
        ImageEngine.lastReferenceAsIs = out.referenceAsIs;
        return out;
    }

    /**
     * 133: 옷 변경 지시·참고 옷을 룩 사전 조립기에 넘긴다.
     * 옷과 무관한 지시(배경·표정)와 속옷 명시·성인 노출 지시는 넘기지 않는다(종전 경로 유지).
     */
    private static OutfitPrompt.Result outfitFor(String text, String exampleDesc, boolean hasPhoto,
                                                 boolean forceReference) {
        // 옷 지시일 때만 사전 조립기를 쓴다. "배경 바꿔"·"웃는 표정"에 참고 옷 사진이
        // 붙어 있어도 옷 프롬프트로 갈아치우면 안 되기 때문이다.
        String t = text == null ? "" : text.trim();
        // 178: 버튼 실행은 옷 변경 지시로 확정한다. 분류가 빗나가도 참고옷을 버리지 않는다.
        if (!forceReference && !t.isEmpty() && !isClothingChange(t)) return null;
        if (!isClothingChange(t) && (exampleDesc == null || exampleDesc.trim().isEmpty())) {
            return null;
        }
        if (isExplicitLingerie(text) || isExplicitAdult(text)) return null;
        OutfitPrompt.Request req = new OutfitPrompt.Request();
        req.instruction = text == null ? "" : text;
        req.exampleDesc = exampleDesc == null ? "" : exampleDesc.trim();
        // 149: 섹시/깊은V 지시인데 참고옷 오분석(하이넥·맥시)이 프롬프트를 반대로 끌었다.
        // 지시가 우선이라 충돌 속성만 참고 설명에서 뺀다(색·재질은 유지).
        if (isSexyClothing(t)) {
            req.exampleDesc = req.exampleDesc.replaceAll(
                    "(?i),?\\s*(high neckline|collar|turtleneck|maxi length|midi length|skirt|knit)\\b", "")
                    .replaceAll("^,\\s*", "").trim();
            if (!req.exampleDesc.toLowerCase(Locale.ROOT).contains("deep plunging")) {
                req.exampleDesc = (req.exampleDesc.isEmpty() ? "" : req.exampleDesc + ", ")
                        + "deep plunging V-neckline, visible cleavage";
            }
        }
        // 155: 참고옷 그대로 지시인데 exampleDesc에 deep plunging이 섞이면
        // (분석기 deep_v 오판/레거시 designPhrases) SEXY_CORE와 cleavage
        // pass2가 붙어 셔츠가 레이스 원피스로 바뀌었다(154 실기기 확정).
        // 참고 모드에서는 넥라인을 V-neckline까지만 남기고 cleavage를 뺀다.
        // 157(승운님 캡처 방향): 참고옷 그대로여도 참고옷 자체의 깊은 V·가슴골은
        // 반영한다. 강등하면 단정한 일반 셔츠로 닫혀 참고옷과 달라진다.
        // 레이스·원피스·긴소매 변환 차단은 OutfitPrompt 참고 상의 가드가 맡는다.
        req.referenceAsIs = forceReference || isReferenceAsIs(t, req.exampleDesc);
        req.gender = "";              // 화면 토글 없이 지시 문구·참고 옷 분석으로만 판단한다
        req.lookId = null;
        req.hasPhoto = hasPhoto;
        req.negativeSupported = hasPhoto;   // txt2img는 네거티브를 못 받는다
        req.detailPass = hasPhoto;
        try {
            return OutfitPrompt.build(req);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean isSexyLook(String lookId) {
        return lookId != null && lookId.startsWith("sexy_");
    }

    /**
     * 133: 룩별 2패스(디테일) 프롬프트를 만든다.
     * 넥라인 띠 마스크(턱 아래~가슴 위)에 한 번 더 그리므로, 그 띠에서 의미가 있는
     * 상체 디테일(칼라·타이·라펠·골지·트위드 짜임·시퀸·오프숄더 어깨선)만 쓴다.
     * 플리츠 주름·슬릿·하의처럼 띠 밖 디테일은 1패스에만 맡긴다(시간·메모리 절약).
     */
    private static final String[] UPPER_DETAIL_LOOKS = {
            "date_offshoulder_knit", "club_halter", "club_satin_backless", "club_glitter",
            "school_shirt_ribbon", "school_knitvest", "school_blazer", "date_tweed",
            "m_suit", "m_dandy", "m_boyfriend_knit"};

    private static String detailPassPrompt(String positive, String pass2, String lookId) {
        if (positive == null || positive.trim().isEmpty()) return "";
        if (pass2 == null || pass2.trim().isEmpty()) return "";
        boolean upper = false;
        for (String id : UPPER_DETAIL_LOOKS) if (id.equals(lookId)) upper = true;
        if (!upper) return "";
        // 앞 세 조각(주제·의상·넥라인)만 이어받고 디테일 문구를 붙인다. 2패스는 짧아야 한다.
        String[] parts = positive.split(",");
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < parts.length && i < 3; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            if (head.length() > 0) head.append(", ");
            head.append(p);
        }
        if (head.length() == 0) return "";
        String out = head + ", " + pass2.trim();
        if (estimateTokens(out) > 40) out = parts[0].trim() + ", " + pass2.trim();
        return out;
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
                {"가슴이 작아", "large full breasts, round soft natural curves, breasts pressed together, narrow waist, tight fitted bodice"},
                {"가슴 작", "large full breasts, round soft natural curves, breasts pressed together, narrow waist, tight fitted bodice"},
                {"가슴이 더 부각되게", "large full breasts, round soft natural curves, breasts pressed together, narrow waist, tight fitted bodice, figure-hugging dress"},
                {"가슴 부각", "large full breasts, round soft natural curves, breasts pressed together, narrow waist, tight fitted bodice"},
                {"가슴골", "visible cleavage, breasts pressed together"},
                {"가슴 크게", "large full breasts, round soft natural curves, breasts pressed together, narrow waist, tight fitted bodice"},
                {"가슴", "bust"},
                {"몸매가 드러나게", "figure-hugging outfit showing body curves"},
                {"몸매", "body curves"},
                {"상의 섹시한걸로", SEXY_CORE + ", white lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric"},
                {"오프숄더", SEXY_CORE + ", white off-shoulder lace dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric"},
                {"니트", "wearing a plain knit sweater top, smooth knit fabric"},
                {"검은 옷", "wearing plain solid black clothes, simple fabric"},
                {"흰 옷", "wearing plain solid white clothes, simple fabric"},
                {"섹시한 옷", SEXY_CORE + ", white lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric"},
                {"섹시하게", SEXY_CORE + ", white lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric"},
                {"섹시", SEXY_CORE + ", white lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque white fabric"},
                {"의상", "different outfit"},
                {"노출", "more revealing outfit"},
                {"비키니", "wearing a bikini"},
                {"수영복", "wearing swimwear"},
                {"속옷", SEXY_CORE + ", wearing white lace lingerie, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin"},
                {"란제리", SEXY_CORE + ", wearing white lace lingerie, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin"},
                {"브래지어", "wearing a white lace bra, visible cleavage gathered at center, large full breasts, round soft natural curves, breasts pressed together"},
                {"브라", "wearing a white lace bra, visible cleavage gathered at center, large full breasts, round soft natural curves, breasts pressed together"},
                {"팬티", "wearing white opaque lace panties, curvy hips, round buttocks, narrow waist"},
                {"엉덩이", AdultOutfitIntent.HIPS_PHRASE},
                {"성인", "adult"},
        };
        StringBuilder found = new StringBuilder();
        for (String[] pair : dict) {
            // "속옷 말고"처럼 부정된 속옷 단어는 사전 변환에서도 넣지 않는다.
            if (isLingerieTerm(pair[0]) && !isExplicitLingerie(text)) continue;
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
        // Cue 지적: bra/브라/underwear 누락으로 미성년 차단 우회 가능.
        // 순수 클래스 AdultOutfitIntent로 모아 하네스가 실제 코드를 검증한다.
        return AdultOutfitIntent.isSexualTerm(text);
    }

    private static boolean isMinorSexual(String text) {
        return AdultOutfitIntent.isMinorSexual(text);
    }

    private static boolean isBackgroundChange(String text, String lower) {
        return text.contains("배경") || text.contains("바닷가") || text.contains("카페")
                || text.contains("계절") || text.contains("겨울") || text.contains("분위기")
                || lower.contains("background") || lower.contains("beach")
                || lower.contains("cafe") || lower.contains("winter");
    }

    /** 옷 변경 지시가 속옷·노출로 번역되지 않게 한다. 명시적 성인 지시는 구분한다. */
    private static boolean isSexyClothing(String text) {
        return containsAny(text, new String[]{"섹시", "sexy", "가슴골", "클리비지", "cleavage", "plunging",
                "가슴", "볼륨", "크게", "bust"});
    }

    /**
     * 155: 참고옷 그대로 입혀 달라는 지시인지. 섹시·속옷 명시가 있으면 아니고,
     * 참고 설명이 있으면서 지시가 참고옷을 가리키거나 옷 변경 일반 지시면 참이다.
     * 이 모드에서는 SEXY_CORE·기본 스타일·cleavage pass2를 붙이지 않는다.
     */
    static boolean isReferenceAsIs(String text, String exampleDesc) {
        if (exampleDesc == null || exampleDesc.trim().isEmpty()) return false;
        String t = text == null ? "" : text.trim();
        if (isSexyClothing(t) || isExplicitLingerie(t) || isExplicitAdult(t)) return false;
        if (containsAny(t, new String[]{"참고", "그대로", "같은 옷", "이 옷", "입혀", "입어"})) {
            return true;
        }
        // 특정 룩 이름 없이 옷만 바꿔 달라는 일반 지시 + 참고옷이면 참고가 목표다.
        return isClothingChange(t) && OutfitTaxonomy.find(t, "") == null;
    }

    private static String sanitizeClothingPrompt(String english, String original,
                                                 boolean hasPhoto, String stylePrompt,
                                                 boolean exampleDeepV, String exampleDesc) {
        if (!hasPhoto) return english;
        // 107(승운님 선택): 속옷으로 해달라고 명시하면 그때만 속옷 프롬프트로 간다.
        // 의상 지시면 아래 분기에서 속옷 방지 네거티브가 붙는다.
        if (isExplicitLingerie(original)) return explicitLingerieOutfit(original);
        if (!isClothingChange(original) || isExplicitAdult(original)) return english;
        // 116: 참고 옷이 깊은 V로 판정됐으면 "이 옷 입혀줘"처럼 섹시 단어가
        // 없어도 핵심 문구(SEXY_CORE)가 항상 들어간다. 단정하게 해달라는
        // 지시가 명시되면 그쪽을 따른다.
        boolean modestAsked = containsAny(original,
                new String[]{"단정", "얌전", "modest", "high neckline"});
        if (isSexyClothing(original)
                || (exampleDeepV && !modestAsked && !isReferenceAsIs(original, exampleDesc))) {
            // 두뇌가 "A sexy woman in a elegant outfit"처럼 흐리게 번역하면 저스텝 모델에서는
            // 옷이 거의 안 바뀌었다. 색을 안 정했으면 눈에 확실히 띄는 옷을 콕 집어 준다.
            return explicitSexyOutfit(original, stylePrompt, exampleDesc);
        }
        // 130: 참고 옷이 시스루 레이스면 'sheer'를 stylish로 바꾸면 재질이 사라진다
        //      (그 단어는 노출이 아니라 참고 옷의 재질이다). 그래서 시스루 참고 옷일
        //      때만 sheer/see-through를 치환 대상에서 빼고, 레이스 토큰을 덧붙인다.
        Fabric ref = fabricOf(exampleDesc);
        String pattern = ref.sheer
                ? "(?i)\\b(sexy|revealing|lingerie|underwear|nude|naked|topless|exposed)\\b"
                : "(?i)\\b(sexy|revealing|lingerie|underwear|nude|naked|topless|exposed|sheer|see-through)\\b";
        String s = english.replaceAll(pattern, "stylish");
        if (ref.textured() && !s.toLowerCase(Locale.ROOT).contains("lace")
                && estimateTokens(s) <= 62) {
            s = s + ", " + (ref.sheer ? "sheer floral lace fabric" : "lace fabric");
        }
        if (AdultOutfitIntent.hipsAsked(original)
                && !s.toLowerCase(Locale.ROOT).contains("buttocks")) {
            s += ", " + AdultOutfitIntent.HIPS_PHRASE;
        }
        if (!s.toLowerCase(Locale.ROOT).contains("fully clothed")) {
            s += ", fully clothed";
        }
        return s;
    }

    /**
     * "섹시한 옷 입어줘"·"상의 섹시한걸로"처럼 색을 안 정한 지시에
     * 저스텝 모델에서도 확실히 바뀌는 옷을 지정한다. burgundy는 저스텝에서
     * 파랗게 나와서 쓰지 않는다. 토큰은 15개 안쪽으로 유지한다.
     */
    private static String explicitSexyOutfit(String original, String stylePrompt,
                                             String exampleDesc) {
        // 130: 참고 옷이 시스루 레이스면 그 옷이 목표다. 127까지는 스타일 선택지
        //      기본값(깊은 V넥 레이스 = STYLE_PROMPTS[0])이 참고 옷 프롬프트를
        //      통째로 덮어써서 레이스 질감이 빠지고 어깨에만 패치처럼 붙었다
        //      (127 진단 example=black_long_sleeves). 그래서 기본 스타일일 때만
        //      참고 옷 재질로 프롬프트를 만든다. 다른 스타일을 골랐으면 종전대로.
        Fabric ref = fabricOf(exampleDesc);
        if (ref.textured() && isDefaultStyle(stylePrompt)) {
            String refColor = referenceColor(exampleDesc);
            String refPicked = instructionColor(original);
            String color = refPicked != null ? refPicked
                    : (refColor.isEmpty() ? "white" : refColor);
            // CLIP 예산: sd.cpp는 본문 76토큰에서 뒤를 자른다. 127에서 잘 돌던
            // 프롬프트가 추정 65였으니, 그보다 5 남짓 위인 70까지 핵심 뒤 문구를 더한다.
            // 넘으면 뒤 문구부터 빠진다(넥라인·재질은 절대 안 빠진다).
            // 하의(스커트)는 참고 사진에 잡혔거나, 지시에 하의·치마가 있을 때만 넣는다.
            // 상반신만 잘린 참고 사진에 없는 하의를 지어내면 마스크 안 허리께에
            // 엉뚱한 옷단이 생긴다.
            boolean withSkirt = ref.skirt
                    || containsAny(original, new String[]{"하의", "스커트", "치마", "skirt"});
            String head = SEXY_CORE + ", " + fabricOutfit(ref, color, withSkirt);
            StringBuilder withTail = new StringBuilder(head);
            for (String tail : new String[]{", bright even lighting, softly lit skin",
                    ", narrow waist"}) {
                if (estimateTokens(withTail + tail) <= 70) withTail.append(tail);
            }
            return withTail.toString();
        }
        if (stylePrompt != null && !stylePrompt.trim().isEmpty()) {
            // ⑥ 토큰 예산: 뒤에 different outfit/opaque fabric를 붙이지 않는다.
            return stylePrompt.trim();
        }
        String color = instructionColor(original);
        // ⑥ 색 미지정 시 밝은 색(white) 기본, 12~14토큰 유지.
        if (containsAny(original, new String[]{"오프숄더", "오프 숄더", "off-shoulder", "off shoulder"})) {
            return SEXY_CORE + ", "
                    + (color == null ? "white" : color)
                    + " off-shoulder lace dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque fabric";
        }
        // 107: 속옷을 연상시키는 단어들은 모델을 속옷으로 끌고 가고 가슴이
        // 작고 부자연스럽게 나왔다(106 실기기). 의상 명사(dress)를 앞에 두고
        // 볼륨은 사이즈 표기 없이 자연스러운 비율로 표현한다.
        return SEXY_CORE + ", "
                + (color == null ? "white" : color)
                + " lace long-sleeve dress, tight fitted bodice, defined underbust, narrow waist, bright even lighting, softly lit skin, opaque fabric";
    }

    /** 지시문에 적힌 옷 색. 없으면 null. */
    private static String instructionColor(String original) {
        if (containsAny(original, new String[]{"빨간", "빨강", "레드", "red"})) return "red";
        if (containsAny(original, new String[]{"흰", "하양", "화이트", "white"})) return "white";
        if (containsAny(original, new String[]{"검정", "검은", "블랙", "black"})) return "black";
        if (containsAny(original, new String[]{"파란", "파랑", "남색", "블루", "blue"})) return "navy blue";
        if (containsAny(original, new String[]{"보라", "퍼플", "purple"})) return "purple";
        if (containsAny(original, new String[]{"분홍", "핑크", "pink"})) return "pink";
        return null;
    }

    private static boolean isLingerieTerm(String word) {
        return word.equals("속옷") || word.equals("브라") || word.equals("브래지어")
                || word.equals("팬티") || word.equals("란제리");
    }

    /**
     * 속옷을 명시적으로 지시했는지. "속옷 말고/아니야/빼고/안 입은"처럼
     * 부정어가 붙으면 명시 지시가 아니다(107, 피클 부정어 처리).
     */
    public static boolean isExplicitLingerie(String text) {
        return AdultOutfitIntent.explicitUnderwear(text);
    }

    /** 속옷 명시 지시일 때만 쓰는 프롬프트. 색 미지정이면 흰색 기본. */
    private static String explicitLingerieOutfit(String original) {
        return AdultOutfitIntent.underwearPrompt(original, SEXY_CORE);
    }

    private static boolean isExplicitAdult(String text) {
        if (isExplicitLingerie(text)) return true;
        return containsAny(text, new String[]{"성인", "노출", "벗", "알몸", "나체",
                "비키니", "수영복", "nude", "naked", "topless", "bikini"});
    }

    private static boolean isClothingChange(String text) {
        // 133: 30종 룩 사전의 별칭(교복·클럽·데이트·잠옷·수트·슬랙스·트위드·홀터 등)도
        // 옷 변경으로 본다. 예전 목록에는 '옷·상의·드레스'만 있어서 "교복으로 바꿔줘"가
        // 옷 변경으로 잡히지 않고 폰 두뇌 번역으로 새었다.
        return containsAny(text, new String[]{"옷", "상의", "하의", "의상", "차림", "드레스", "원피스",
                "셔츠", "자켓", "재킷", "코트", "섹시", "가슴", "가슴골", "넥라인", "오프숄더",
                "속옷", "브라", "브래지어", "팬티", "란제리", "엉덩이", "입혀", "입어",
                "참고 옷", "같은 옷", "이 옷", "outfit", "clothes", "top", "dress",
                "sexy", "cleavage", "neckline", "off-shoulder", "panties", "hips"})
                || OutfitTaxonomy.find(text, "") != null;
    }

    /**
     * CLIP 토큰 수 추정. sd.cpp는 [BOS]+본문76+[EOS]로 뒤를 조용히 자른다.
     * 112 네거티브가 106토큰이라 어둠 가드가 통째로 잘린 게 실패 원인이었다.
     * 정확한 BPE 카운트는 아니고 ±몇 토큰 오차의 예산 가드용 추정이다.
     */
    public static int estimateTokens(String s) {
        return AdultOutfitIntent.estimateTokens(s);
    }

    /**
     * 114(피클): 네거티브를 우선순위 순서로 조립해 76토큰 예산 안에서만 붙인다.
     * 순서가 곧 우선순위다. 예산을 넘으면 뒤쪽(덜 중요한 것)부터 빠진다.
     */
    public static String budgetNegative(String... phrases) {
        return AdultOutfitIntent.budgetNegative(phrases);
    }

    /** 왜곡·과노출을 줄이는 네거티브 프롬프트. 명시적 성인 지시와 옷 변경을 구분한다. */
    private static String negativePrompt(String original, boolean hasPhoto, String exampleDesc) {
        String base = "blurry, deformed, artifacts, extra limbs, low quality"
                + (original != null && (original.contains("목걸이")
                        || original.toLowerCase(Locale.ROOT).contains("necklace"))
                        ? "" : ", necklace, pendant, jewelry"); // 154 목걸이 임의 생성 금지
        // Cue 지적: 텍스트-이미지 경로도 하반신 불투명 네거티브를 적용한다.
        if (!hasPhoto) return budgetNegative(base, AdultOutfitIntent.LOWER_GUARD_NEG);
        // 115: 참고 옷 사진이 검은색이면 그 색이 지시된 것이다. 114에서는
        // example=black 프리픽스와 white 프롬프트, black lace 네거티브가
        // 서로 충돌해 genΔ상이 61.8→33.2로 떨어지고 넥라인이 얕아졌다.
        boolean blackAsked = containsAny(original,
                new String[]{"검정", "검은", "블랙", "black"})
                || (exampleDesc != null && exampleDesc.toLowerCase(Locale.ROOT).startsWith("black"));
        if (isExplicitLingerie(original)) {
            // 속옷 명시 지시면 속옷 방지 네거티브를 빼고 어둠·형태만 막는다.
            // 검은색을 지시한 경우에만 어둠 가드를 뺀다.
            return budgetNegative(base,
                    blackAsked ? "" : "black lace",
                    blackAsked ? "" : "dark shadow on chest",
                    "muddy gray skin",
                    "buttons", "button-up shirt", "placket",
                    "flat chest", "small bust", "modest bust",
                    "separated breasts", "wide gap",
                    "plastic", "exposed nipples",
                    AdultOutfitIntent.LOWER_GUARD_NEG);
        }
        boolean exampleDeepV = exampleDesc != null
                && exampleDesc.toLowerCase(Locale.ROOT).contains("deep plunging");
        if ((isSexyClothing(original)
                || (exampleDeepV && !isReferenceAsIs(original, exampleDesc)))
                && isClothingChange(original)
                && !isExplicitAdult(original)) {
            // 130: 참고 옷이 시스루 레이스인데 네거티브에 sheer/see-through를 그대로
            // 두면 1패스·2패스 모두 레이스를 매끈한 검은 천으로 덮어 버린다
            // (127 실기기: 어깨는 레이스, 중앙 V넥만 매끈한 검은 천). 그래서 시스루
            // 참고 옷일 때만 두 토큰을 빼고 대신 '매끈한 천'을 네거티브로 민다.
            // 노출 방지는 'exposed nipples'와 긍정문의 'opaque lining'이 맡는다.
            Fabric ref = fabricOf(exampleDesc);
            return budgetNegative(base,
                    blackAsked ? "" : "black lace",
                    blackAsked ? "" : "dark shadow on chest",
                    "muddy gray skin",
                    "asymmetric, uneven bust",
                    "collar", "high neckline", "turtleneck",
                    "buttons", "button-up shirt", "placket",
                    ref.sheer ? "" : "sheer",
                    ref.sheer ? "" : "see-through",
                    ref.textured() ? "smooth plain fabric, flat matte cotton" : "",
                    ref.sheer ? "lingerie" : "bra, lingerie, panties",
                    "flat chest", "small bust", "modest bust",
                    "separated breasts", "wide gap",
                    "plastic", "exposed nipples",
                    AdultOutfitIntent.LOWER_GUARD_NEG);
        }
        if (isClothingChange(original) && !isExplicitAdult(original)) {
            return budgetNegative(base,
                    "nude, naked, underwear, bra, panties, exposed nipples, topless",
                    AdultOutfitIntent.LOWER_GUARD_NEG);
        }
        return budgetNegative(base, AdultOutfitIntent.LOWER_GUARD_NEG);
    }

    /**
     * 130: 참고 옷의 재질·디테일 토큰. 참고 옷 설명(ExampleClothing.describe)과
     * 1패스 프롬프트 어느 쪽을 넣어도 같은 결과가 나오게 키워드로만 판정한다.
     * (2패스가 1패스 프롬프트에서 재질을 그대로 이어받는 데 쓴다.)
     */
    public static final class Fabric {
        public final boolean lace;
        public final boolean sheer;
        public final boolean trim;
        public final boolean sleeves;
        public final boolean skirt;

        Fabric(boolean lace, boolean sheer, boolean trim, boolean sleeves, boolean skirt) {
            this.lace = lace;
            this.sheer = sheer;
            this.trim = trim;
            this.sleeves = sleeves;
            this.skirt = skirt;
        }

        public boolean textured() { return lace || sheer; }
    }

    private static final Fabric NO_FABRIC = new Fabric(false, false, false, false, false);

    /** 설명·프롬프트에서 참고 옷 재질 토큰을 읽는다. */
    public static Fabric fabricOf(String text) {
        if (text == null || text.trim().isEmpty()) return NO_FABRIC;
        String t = text.toLowerCase(Locale.ROOT);
        boolean sheer = t.contains("sheer") || t.contains("openwork")
                || t.contains("see-through") || t.contains("시스루");
        boolean lace = t.contains("lace") || t.contains("레이스") || sheer;
        // trim은 'lace trim'(참고 옷에서 뽑은 테두리 토큰)일 때만 참이다.
        // 예전 스타일 프롬프트에도 v-neckline은 있으므로 v-neck로 판정하면
        // 참고 옷이 없을 때까지 2패스 재질 경로로 넘어간다.
        boolean trim = t.contains("trim") || t.contains("테두리");
        boolean sleeves = t.contains("sleeve") || t.contains("소매");
        boolean skirt = t.contains("skirt") || t.contains("스커트");
        return new Fabric(lace, sheer, trim, sleeves, skirt);
    }

    /**
     * 참고 옷 재질을 프롬프트 한 덩어리로 만든다.
     * 시스루 레이스는 안감을 함께 적는다. 안감 문구가 없으면 모델이 레이스를
     * 살색 위에 그려 노출로 기울거나, 반대로 매끈한 천으로 덮어 버린다(127).
     */
    public static String fabricOutfit(Fabric f, String color, boolean withSkirt) {
        StringBuilder o = new StringBuilder();
        o.append(color).append(f.sheer ? " sheer floral lace top" : " lace top");
        if (f.trim) o.append(", lace trim V-neckline");
        if (f.sleeves) o.append(f.sheer ? ", long sheer lace sleeves" : ", long lace sleeves");
        o.append(", tight fitted bodice");
        if (f.textured()) o.append(", opaque ").append(color).append(" lining");
        // 하의는 맨 뒤에 둔다. CLIP은 앞 토큰을 먼저 읽으므로 상의(넥라인·어깨)
        // 가중치를 깎지 않으면서 실루엣만 거든다. 넣을지는 호출부가 정한다
        // (참고 사진에 하의가 잡혔거나, 지시에 하의·치마가 있을 때만).
        if (withSkirt) o.append(", fitted ").append(color).append(" mini skirt");
        return o.toString();
    }

    /** 참고 옷 설명 맨 앞의 색(describe()는 색으로 시작한다). 없으면 빈 문자열. */
    public static String referenceColor(String exampleDesc) {
        if (exampleDesc == null || exampleDesc.trim().isEmpty()) return "";
        String ex = exampleDesc.trim().toLowerCase(Locale.ROOT);
        // 154(피클): "dark gray ..."를 첫 낱말 "dark"로 자르던 것을 두 낱말 색으로 고친다.
        for (String c : new String[]{"dark gray", "light gray", "navy blue", "light blue"}) {
            if (ex.startsWith(c) || ex.contains(", " + c)) return c;
        }
        String first = ex.split("[ ,]")[0];
        if (first.isEmpty() || !first.matches("[a-z]+")) return "";
        return first.equals("colorful") ? "" : first;
    }

    /** 스타일 선택지 기본값(깊은 V넥 레이스)인지. 참고 옷이 있으면 기본값은 무시한다. */
    private static boolean isDefaultStyle(String stylePrompt) {
        return stylePrompt == null || stylePrompt.trim().isEmpty()
                || stylePrompt.trim().equals(STYLE_PROMPTS[0]);
    }

    /**
     * 115: 참고 옷 사진을 프롬프트에 반영한다. 색 프리픽스를 앞에 붙이면
     * (114) white 프롬프트·네거티브와 충돌해 넥라인이 눌렸다. 대신
     * 디자인(깊은 V넥·레이스·긴 소매)을 넥라인 문구 쪽에 우선 넣고,
     * 색은 기존 색 단어를 참고 색으로 교체만 한다.
     */
    public static String applyExample(String prompt, String exampleDesc) {
        if (prompt == null || exampleDesc == null || exampleDesc.trim().isEmpty()) return prompt;
        String ex = exampleDesc.trim().toLowerCase(Locale.ROOT);
        String color = referenceColor(exampleDesc);
        String out = prompt;
        // 116: 예전에는 프롬프트에 cleavage가 이미 있을 때만 깊은 V를
        // 붙여서, 참고 판정이 맞아도 일반 옷 프롬프트면 넥라인이 안 들어갔다.
        // 참고가 깊은 V면 핵심 문구 전체를 맨 앞에 보장한다.
        // 155: 참고옷이 상의/셔츠/반소매면 deep plunging 오판이 있어도
        // SEXY_CORE를 붙이지 않는다(154 실기기: 회색 반팔 셔츠→레이스 원피스).
        boolean refTop = RefDeepVPass.isReferenceTop(ex);
        if (ex.contains("deep plunging") && !refTop) {
            out = ensureSexyCore(out);
        }
        if (!color.isEmpty() && !color.equals("white")) {
            out = out.replaceAll("(?i)\\bivory\\b", color)
                     .replaceAll("(?i)\\bcream\\b", color)
                     .replaceAll("(?i)\\bwhite\\b", color);
        }
        Fabric ref = fabricOf(exampleDesc);
        String lower = out.toLowerCase(Locale.ROOT);
        // 157: 참고 상의에서는 legacy sheer/lace를 프롬프트에 덧붙이지 않는다.
        if (!refTop && ref.textured() && !lower.contains("lace") && estimateTokens(out) <= 66) {
            out = out + ", " + (ref.sheer ? "sheer floral lace fabric" : "lace fabric");
            lower = out.toLowerCase(Locale.ROOT);
        }
        if (!refTop && ref.trim && !lower.contains("trim") && estimateTokens(out) <= 68) {
            out = out + ", lace trim along the V-neckline";
            lower = out.toLowerCase(Locale.ROOT);
        }
        if (ref.sleeves && !lower.contains("sleeve") && estimateTokens(out) <= 68) {
            // 154: 반소매 참고옷을 long sleeves로 늘리지 않는다.
            if (RefDeepVPass.isShortSleeves(ex)) out = out + ", short sleeves";
            else if (ex.contains("sleeveless")) out = out + ", sleeveless";
            else out = out + (ref.sheer ? ", long sheer lace sleeves" : ", long sleeves");
        }
        // 164 피클: 반소매 참고면 1패스 프롬프트에도 맨팔을 명시한다.
        if (RefDeepVPass.isShortSleeves(ex)
                && !out.toLowerCase(Locale.ROOT).contains("bare arms")
                && estimateTokens(out) <= 68) {
            out = out + ", bare arms, bare forearms";
        }
        return out;
    }

    /**
     * 프롬프트 맨 앞에 SEXY_CORE가 온전히 있게 보장한다. 부분 문구만 있으면
     * 그 조각들을 걷어내고 핵심 문구를 한 번만 앞에 붙인다(중복 토큰 방지).
     */
    public static String ensureSexyCore(String prompt) {
        if (prompt == null || prompt.trim().isEmpty()) return SEXY_CORE;
        String lower = prompt.toLowerCase(Locale.ROOT);
        if (lower.contains("deep plunging") && lower.contains("gathered at center")
                && lower.contains("pressed together")
                && lower.contains("round soft natural curves")) {
            return prompt;
        }
        String cleaned = prompt
                .replaceAll("(?i)deep plunging V-neckline,?\\s*", "")
                .replaceAll("(?i)visible cleavage( gathered at center)?,?\\s*", "")
                .replaceAll("(?i)(very )?large full breasts,?\\s*", "")
                .replaceAll("(?i)round soft natural curves,?\\s*", "")
                .replaceAll("(?i)breasts pressed together,?\\s*", "")
                .replaceAll("(?i)different outfit,?\\s*", "")
                .replaceAll("^[,\\s]+", "")
                .trim();
        return cleaned.isEmpty() ? SEXY_CORE : SEXY_CORE + ", " + cleaned;
    }

    private static String withQuality(String english, String original, boolean hasPhoto,
                                      boolean exampleDeepV) {
        String s = english.trim().replaceAll("[,\s]+$", "");
        String lower = s.toLowerCase(Locale.ROOT);
        boolean stylized = lower.contains("anime") || lower.contains("illustration")
                || lower.contains("watercolor") || lower.contains("cartoon")
                || lower.contains("painting")
                || original.contains("애니") || original.contains("일러스트")
                || original.contains("수채화") || original.contains("그림처럼");
        StringBuilder out = new StringBuilder(s);
        if (hasPhoto) {
            // ⑥ 섹시 의상은 12~14토큰 프롬프트 그대로 쓴다. 품질 문구를
            // 뒤에 붙이면 토큰이 늘어 의상 키워드가 밀린다.
            if (((isSexyClothing(original) || exampleDeepV) && isClothingChange(original))
                    || isExplicitLingerie(original)) {
                return s;
            }
            // 마스크 합성이 마스크 밖 픽셀(얼굴·손·배경)을 원본 그대로 보존하므로
            // 그 보장을 문장으로 다시 늘어놓지 않는다. CLIP 77토큰 앞부분에
            // 바꿀 의상 키워드가 온전히 들어가야 저스텝 모델도 읽는다.
            if (isClothingChange(original) && !lower.contains("different")) {
                out.append(", different outfit");
            }
            if (!stylized && !lower.contains("photorealistic")) {
                out.append(", photorealistic, natural lighting");
            }
            return out.toString();
        }
        if (!lower.contains("high quality")) out.append(", high quality, detailed");
        if (!lower.contains("soft light")) out.append(", soft light");
        // 클릭이 19:23: 일반 txt2img 경로도 보호 문구를 뒤가 아니라 선두에
        // 정확히 한 번만 둔다(긴 입력 뒤쪽 절단 방지).
        return AdultOutfitIntent.prependLowerGuard(out.toString());
    }
}
