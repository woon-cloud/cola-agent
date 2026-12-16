package kr.personalagent.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 옷 스타일 사전(초안, v0.10.5x 패치 후보).
 *
 * 여성 5대 룩(섹시·교복·클럽·데이트·잠옷)과 남성 룩(수트·댄디·셔츠·남친룩·스트릿·파자마·캐주얼),
 * 부분 어휘(넥라인·소매·재질·패턴·하의·실루엣·색)를 담는다. 룩은 한 문장이 아니라 슬롯
 * (subject/garment/neck/fit/material/light)으로 저장해, 지시나 참고 사진이 한 슬롯만
 * 바꿔도 나머지가 흔들리지 않게 했다.
 *
 * 모든 문구는 실제 CLIP BPE(openai/clip-vit-base-patch32)로 77토큰([BOS]+75+[EOS])
 * 안에 들어오는 것을 확인했다. tools/taxonomy.py 가 생성한 파일이므로 직접 고치지 않는다.
 */
public final class OutfitTaxonomy {
    private OutfitTaxonomy() {}

    /** sd.cpp는 [BOS]+본문+[EOS] 77토큰에서 뒤를 자른다. */
    public static final int SD_TOKEN_LIMIT = 77;
    /** 본문 예산. 색·장면 토큰을 얹을 여유를 남긴다. */
    public static final int SAFE_BODY = 72;
    /** estimateTokens()가 실제보다 최대 4토큰 적게 셌다(30개 룩 실측). */
    public static final int EST_MARGIN = 4;
    /** budgetNegative()가 쓰는 상한(추정값 기준). */
    public static final int NEG_EST_LIMIT = 71;

    public static final String DEFAULT_NEG_BASE = "blurry, deformed, artifacts, extra limbs, low quality";
    public static final String POSITIVE_GUARD = "opaque fabric, fully clothed";
    public static final String MALE_GUARD_NEG = "cleavage, breasts, feminine dress, high heels";
    public static final String FEMALE_CUES = "여자|여성|누나|언니|그녀|원피스|치마|스커트|하이힐|레이스|홀터넥|튜브톱|오프숄더|가슴골|브라|란제리|슬립|잠옷룩|교복룩";
    public static final String MALE_CUES = "남자|남성|남친|오빠|수트|정장|슈트|넥타이|슬랙스|후드|레더 자켓|가죽 자켓|남자 잠옷|남자 파자마|맨투맨|군복";

    public static final class Look {
        public final String id, gender, category, label, aliases;
        public final String subject, garment, neck, extra, fit, material, light;
        public final String negatives, guards, pass2, note;
        Look(String id, String gender, String category, String label, String aliases,
             String subject, String garment, String neck, String extra,
             String fit, String material, String light,
             String negatives, String guards, String pass2, String note) {
            this.id = id; this.gender = gender; this.category = category;
            this.label = label; this.aliases = aliases;
            this.subject = subject; this.garment = garment; this.neck = neck;
            this.extra = extra;
            this.fit = fit; this.material = material; this.light = light;
            this.negatives = negatives; this.guards = guards;
            this.pass2 = pass2; this.note = note;
        }
        public String[] aliasList() { return aliases.split("\\|"); }
        /** 슬롯을 이어 붙인 기본 프롬프트. */
        public String base() {
            StringBuilder sb = new StringBuilder();
            for (String s : new String[]{subject, garment, neck, extra, fit, material, light}) {
                if (s == null || s.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(s.trim());
            }
            return sb.toString();
        }
        public String firstAlias() {
            String[] a = aliasList();
            return a.length == 0 ? id : a[0];
        }
    }

    public static final class Part {
        public final String kind, ko, en, conflict, note;
        Part(String kind, String ko, String en, String conflict, String note) {
            this.kind = kind; this.ko = ko; this.en = en;
            this.conflict = conflict; this.note = note;
        }
        public String[] koList() { return ko.split("\\|"); }
    }

    public static final class Category {
        public final String id, gender, label;
        Category(String id, String gender, String label) {
            this.id = id; this.gender = gender; this.label = label;
        }
    }

    /** 화면 그룹 순서: 여성 5룩 → 남성 6그룹. */
    public static final Category[] CATEGORIES = {
            new Category("sexy", "F", "섹시룩"),
            new Category("school", "F", "교복룩"),
            new Category("club", "F", "클럽룩"),
            new Category("date", "F", "데이트룩"),
            new Category("sleep", "F", "잠옷룩"),
            new Category("suit", "M", "수트·정장"),
            new Category("dandy", "M", "댄디·남친룩"),
            new Category("shirt", "M", "셔츠·슬랙스"),
            new Category("street", "M", "스트릿"),
            new Category("mpajama", "M", "남자 잠옷"),
            new Category("mcasual", "M", "캐주얼"),
    };

    public static final Look[] LOOKS = {
            new Look("sexy_deepv", "F", "sexy", "섹시룩 · 딥브이 레이스", "섹시룩|섹시한 옷|딥브이|깊은 브이|깊은v|deep v|가슴골", "woman", "black lace bodycon mini dress", "deep plunging V-neckline, visible cleavage", "", "fitted bodice, narrow waist", "opaque fabric", "soft even lighting", "high neckline, turtleneck, collar, button-up shirt, flat chest, small bust, separated breasts, plastic skin, extra limbs", "cleavage, V-neckline, lace, bodycon", "fine lace texture, defined underbust seam", "기존 SEXY_CORE+white lace를 색·핏 순서만 바꿔 재구성. 검정이면 black lace 가드"),
            new Look("sexy_cutout", "F", "sexy", "섹시룩 · 컷아웃", "컷아웃|cutout|옆트임 상의|허리 컷아웃", "woman", "black cutout mini dress", "deep V-neckline, visible cleavage", "", "fitted bodice", "opaque fabric", "soft even lighting", "high neckline, turtleneck, collar, button-up shirt, flat chest, small bust, plastic skin, extra limbs", "cutout, cleavage, V-neckline", "crisp cutout edges, skin gap detail", "컷아웃은 12스텝에서 뭉개진다 → 2패스에서 가장자리만"),
            new Look("sexy_sheer", "F", "sexy", "섹시룩 · 시스루 꽃무늬 레이스", "시스루|비치는|see-through|sheer|꽃무늬 레이스|플라워 레이스|레이스", "woman", "sheer floral lace dress", "deep V-neckline, visible cleavage", "", "fitted bodice", "floral lace pattern", "soft even lighting", "high neckline, turtleneck, collar, opaque heavy fabric, flat chest, small bust, plastic skin, extra limbs", "sheer, see-through", "delicate floral lace pattern, sheer overlay detail", "기존 섹시 네거티브의 'sheer, see-through'가 이 요청을 정면으로 막는다 → 가드"),
            new Look("sexy_offshoulder", "F", "sexy", "섹시룩 · 오프숄더", "오프숄더|오프 숄더|off-shoulder|off shoulder|어깨 드러|어깨 노출", "woman", "black off-shoulder dress", "bare shoulders, deep V-neckline, visible cleavage", "", "fitted bodice", "opaque fabric", "soft lighting", "high neckline, turtleneck, collar, long sleeves, flat chest, small bust, plastic skin, extra limbs", "off-shoulder, bare shoulders, cleavage", "clean off-shoulder edge, collarbone highlight", "106 실측: 오프숄더 단독은 어깨만 살고 넥라인은 안 파였다 → V와 함께"),
            new Look("sexy_bodycon", "F", "sexy", "섹시룩 · 바디콘 미니", "바디콘|bodycon|타이트 원피스|몸매 드러|달라붙는|글램", "woman", "black bodycon mini dress", "scoop neckline, visible cleavage", "", "tight fitted bodice, narrow waist", "opaque fabric", "soft even lighting", "high neckline, turtleneck, collar, loose fit, baggy, flat chest, small bust, plastic skin, extra limbs", "bodycon, fitted, cleavage", "fabric clinging to waist, seam lines", "'bodycon'+'tight fitted bodice' 이중 고정"),
            new Look("school_shirt_ribbon", "F", "school", "교복룩 · 셔츠+리본", "교복|교복룩|스쿨룩|하이틴|셔츠 리본|리본 타이|옥스포드 셔츠", "adult woman", "white dress shirt, black ribbon tie, pleated mini skirt, long sleeves, tucked in", "", "", "", "opaque fabric", "bright lighting", "child, young girl, teen, sexy, cleavage, revealing, crop top, crumpled fabric, extra limbs", "dress shirt, ribbon tie, pleated mini skirt", "crisp collar, ribbon knot detail", "'school uniform'을 쓰지 않는다(모델이 아동 얼굴로 끈다). 성인 앵커+아동 네거티브"),
            new Look("school_pleats", "F", "school", "교복룩 · 플리츠 스커트", "플리츠|주름 스커트|테니스 스커트|치마 교복|플리츠 미니", "adult woman", "pleated mini skirt, white blouse, ribbon tie", "", "knee-high socks", "", "opaque fabric", "bright lighting", "child, young girl, teen, sexy, cleavage, revealing, long skirt, extra limbs", "pleated mini skirt", "sharp pleat folds, plaid pattern", "플리츠 주름은 2패스에서만 살아난다"),
            new Look("school_knitvest", "F", "school", "교복룩 · 니트 조끼 레이어드", "니트 조끼|니트조끼|니트 베스트|조끼 레이어드|가디건 교복", "adult woman", "white shirt under gray knit vest, pleated skirt, ribbon tie, long sleeves", "", "", "", "opaque fabric", "bright lighting", "child, young girl, teen, sexy, cleavage, revealing, sleeveless, extra limbs", "knit vest, dress shirt, pleated skirt", "cable knit texture on vest", "레이어드는 'under' 한 토큰이 가장 싸다"),
            new Look("school_blazer", "F", "school", "교복룩 · 블레이저 세트", "블레이저|교복 자켓|교복 재킷|하이틴 자켓", "adult woman", "navy blazer, white shirt, ribbon tie, pleated mini skirt", "", "", "", "opaque fabric", "bright lighting", "child, young girl, teen, sexy, cleavage, revealing, oversized suit, extra limbs", "blazer, dress shirt, pleated mini skirt", "blazer lapel seam, gold buttons", "남성 수트와 구분: 'blazer'+'pleated skirt' 조합이 여성 교복 신호"),
            new Look("club_halter", "F", "club", "클럽룩 · 홀터넥", "클럽룩|홀터넥|halter|홀복|홀터", "woman", "black halter-neck mini dress", "bare shoulders, open back", "", "tight fitted bodice", "opaque fabric", "club lighting", "high neckline, turtleneck, collar, long sleeves, strapless, loose fit, plastic skin, extra limbs", "halter, bare shoulders, open back", "neck tie strap, open back edge", "'halter-neck'(3토큰)이 'halter neck'(2토큰)보다 잘 먹는다"),
            new Look("club_tube", "F", "club", "클럽룩 · 튜브톱", "튜브톱|tube top|스트랩리스|strapless|밴도", "woman", "black tube top, mini skirt", "strapless, bare shoulders", "", "tight fitted bodice", "opaque fabric", "club lighting", "high neckline, turtleneck, collar, straps, long sleeves, loose fit, extra limbs", "tube top, strapless, bare shoulders", "straight neckline edge, collarbone highlight", "튜브톱+미니스커트는 상·하의 분리. 원피스면 tube dress"),
            new Look("club_glitter", "F", "club", "클럽룩 · 글리터/시퀸", "글리터|glitter|시퀸|sequin|반짝이|메탈릭", "woman", "silver sequin mini dress", "halter neck", "", "tight fitted bodice", "glitter fabric, metallic sheen", "club lighting", "high neckline, turtleneck, matte cotton, dull fabric, flat chest, plastic skin, extra limbs", "sequin, glitter, metallic", "sparkling sequin highlights, light reflections", "'glitter'와 'sequin' 둘 다. 'matte'는 네거티브"),
            new Look("club_satin_backless", "F", "club", "클럽룩 · 새틴 백리스", "백리스|backless|등 노출|새틴 원피스|슬립 원피스", "woman", "black satin mini dress", "backless, open back, halter neck", "", "tight fitted bodice", "glossy fabric", "club lighting", "high neckline, turtleneck, matte cotton, dull fabric, long sleeves, extra limbs", "satin, backless, open back", "satin sheen on back, fabric drape", "새틴 광은 'glossy fabric'이 'satin'만보다 잘 산다"),
            new Look("club_slit", "F", "club", "클럽룩 · 트임 초미니", "트임|슬릿|slit|초미니|아주 짧은|미니 원피스", "woman", "black tight mini dress, high side slit, cutout waist", "one-shoulder", "", "tight fitted bodice", "", "club lighting", "high neckline, long skirt, maxi, loose fit, wrinkled, extra limbs", "slit, mini dress, tight", "clean slit line, thigh highlight", "'high side slit' 3토큰. 'slit'만 쓰면 앞트임"),
            new Look("date_offshoulder_knit", "F", "date", "데이트룩 · 오프숄더 니트", "데이트룩|데이트|여리여리|오프숄더 니트|골지 니트|니트 원피스", "woman", "cream off-shoulder ribbed knit dress", "bare shoulders, visible collarbone", "", "fitted bodice", "", "soft daylight", "high neckline, turtleneck, collar, cleavage, heavy makeup, flat chest, extra limbs", "off-shoulder, knit, bare shoulders", "fine rib knit texture, soft shoulder edge", "데이트룩은 노출을 낮춘다: cleavage는 네거티브, collarbone만 긍정"),
            new Look("date_wrap", "F", "date", "데이트룩 · 랩원피스", "랩원피스|랩 원피스|wrap dress|셔링 원피스|조임 원피스", "woman", "floral wrap dress", "V-neckline, tied waist", "", "A-line skirt", "", "soft daylight", "high neckline, turtleneck, tight mini, club lighting, plastic skin, extra limbs", "wrap dress, V-neckline, A-line", "wrap overlap seam, waist tie knot", "'wrap dress'+'tied waist'를 같이"),
            new Look("date_shirring", "F", "date", "데이트룩 · 셔링 블라우스", "셔링|shirring|셔링 블라우스|퍼프 소매|프릴 블라우스", "woman", "white shirred blouse, puff sleeves", "square neckline", "", "tucked into A-line midi skirt", "", "soft daylight", "high neckline, turtleneck, tight mini, club lighting, crumpled mess, extra limbs", "shirred, puff sleeves, square neckline", "gathered shirring folds, puff sleeve volume", "'shirred'가 형용사로 안정적"),
            new Look("date_tweed", "F", "date", "데이트룩 · 트위드 투피스", "트위드|tweed|트위드 자켓|트위드 투피스|하객룩|모임룩", "woman", "cream tweed two-piece set, tweed jacket, matching mini skirt", "", "", "gold buttons", "", "soft daylight", "high neckline, turtleneck, club lighting, wrinkled, plastic skin, extra limbs", "tweed, two-piece set, gold buttons", "tweed weave texture, gold button detail", "트위드는 질감이 핵심 → 1패스 'tweed', 2패스 weave"),
            new Look("date_aline", "F", "date", "데이트룩 · A라인 스커트", "A라인|에이라인|a-line|미디 스커트|롱 스커트|플레어 스커트", "woman", "cream A-line midi skirt, tucked white blouse, long sleeves", "", "loafers", "", "", "soft daylight", "high neckline, tight mini, club lighting, wrinkled, extra limbs", "A-line, midi skirt", "flare hem, pleat shadow", "'A-line' 하이픈 표기가 안정적"),
            new Look("sleep_satin_pajama", "F", "sleep", "잠옷룩 · 새틴 파자마", "잠옷|잠옷룩|파자마|pajama|홈웨어|라운지웨어", "woman", "satin pajama set, long-sleeve pajama shirt", "", "matching pants", "piping detail", "", "soft warm light", "nude, topless, exposed nipples, street background, club lighting, extra limbs", "pajama set, satin", "piping seam, satin sheen on folds", "파자마는 세트 → 'pajama set'+'matching pants'"),
            new Look("sleep_silk_slip", "F", "sleep", "잠옷룩 · 실크 슬립", "실크 슬립|슬립|slip|나시 원피스|슬립 원피스", "woman", "silk slip dress", "spaghetti straps, lace trim", "", "", "soft sheen", "soft warm light", "nude, topless, exposed nipples, street background, long sleeves, extra limbs", "slip dress, silk, spaghetti straps", "silk drape, lace trim edge", "'lingerie'를 네거티브에 넣으면 슬립이 평범한 원피스가 된다 → 가드"),
            new Look("sleep_lace_nightgown", "F", "sleep", "잠옷룩 · 레이스 나이트가운", "나이트가운|nightgown|레이스 잠옷|시스루 잠옷|가운", "woman", "lace nightgown, long flowing sleeves", "sheer lace trim", "", "", "", "soft warm light", "nude, topless, exposed nipples, street background, opaque heavy fabric, extra limbs", "nightgown, lace, sheer", "fine lace pattern, soft fabric flow", "'nightgown'이 'sleepwear'보다 형태가 또렷하다"),
            new Look("sleep_homewear", "F", "sleep", "잠옷룩 · 부드러운 홈웨어", "홈웨어|룸웨어|편한 옷|오버핏 가디건|골지 홈웨어", "woman", "soft cotton loungewear", "", "oversized knit cardigan, shorts", "", "", "cozy warm light", "nude, topless, exposed nipples, office interior, heavy makeup, extra limbs", "loungewear, cardigan", "soft cotton texture", "'loungewear'는 안정적, 'homewear'는 거의 안 먹는다"),
            new Look("m_suit", "M", "suit", "수트 · 정장", "수트|정장|슈트|suit|정장 투피스|비즈니스", "man", "navy tailored two-piece suit, white dress shirt, necktie", "", "slacks", "broad shoulders", "", "clean lighting", "cleavage, breasts, dress, skirt, high heels, crumpled shirt, oversized, sneakers", "suit, necktie, broad shoulders", "lapel seam, tie knot, wool texture", "남성 분기 필수: 여성 넥라인·가슴 토큰이 붙으면 안 된다"),
            new Look("m_dandy", "M", "dandy", "댄디 · 니트+슬랙스", "댄디|댄디룩|dandy|니트 슬랙스|셔츠 니트|남자 오피스룩", "man", "gray knit sweater over collared shirt", "", "dark slacks, loafers", "broad shoulders", "", "clean lighting", "cleavage, breasts, dress, skirt, hoodie, crumpled shirt", "knit sweater, slacks, collared shirt", "knit rib texture, collar edge", "'over' 한 토큰이 레이어드 표현 중 가장 싸다"),
            new Look("m_shirt_slacks", "M", "shirt", "댄디 · 셔츠+슬랙스", "남자 셔츠|옥스포드 셔츠|슬랙스|치노|남자 출근룩|남자 오피스", "man", "light blue oxford shirt", "", "charcoal slacks, leather belt, leather loafers", "", "", "clean lighting", "cleavage, breasts, dress, skirt, t-shirt, crumpled shirt", "oxford shirt, slacks", "crisp shirt collar, trouser crease", "'oxford shirt'가 'dress shirt'보다 캐주얼 댄디에 맞다"),
            new Look("m_boyfriend_knit", "M", "dandy", "남친룩 · 코트+니트", "남친룩|남자 코트|울 코트|발마칸|터틀넥|겨울 남자", "man", "beige wool overcoat", "", "cream turtleneck sweater, dark jeans", "broad shoulders", "", "soft daylight", "cleavage, breasts, dress, skirt, short sleeves, wrinkled", "overcoat, turtleneck, jeans", "wool coat texture, coat lapel", "코트+터틀넥이 남친룩 핵심 조합(검색 상위 코디 공통)"),
            new Look("m_street", "M", "street", "스트릿 · 후드+레더", "스트릿|스트리트|street|후드|후드티|레더 자켓|가죽 자켓|힙합", "man", "oversized black hoodie, leather jacket", "", "cargo pants, sneakers, beanie", "", "", "street lighting", "cleavage, breasts, dress, skirt, suit, formal", "hoodie, leather jacket, cargo pants", "leather sheen, hood drawstring", "'oversized'를 빼면 몸에 붙는 후드가 나온다"),
            new Look("m_pajama", "M", "mpajama", "남자 잠옷 · 파자마", "남자 잠옷|남자 파자마|남성 파자마|남자 홈웨어", "man", "striped cotton pajama set, button-up pajama shirt", "", "matching pants", "", "", "cozy warm light", "cleavage, breasts, dress, skirt, suit, street background", "pajama set, striped", "stripe pattern, pajama piping", "여성 잠옷룩과 같은 '잠옷' 키워드 → 성별 분기가 먼저"),
            new Look("m_casual", "M", "mcasual", "캐주얼 · 맨투맨+데님", "남자 캐주얼|맨투맨|스웨트셔츠|데님|청바지|남자 데일리룩", "man", "gray sweatshirt", "", "straight-leg jeans, white sneakers", "", "", "casual daylight", "cleavage, breasts, dress, skirt, suit, formal", "sweatshirt, jeans", "denim texture, sweatshirt seam", "성별 불명확할 때의 안전한 폴백"),
    };

    public static final Part[] PARTS = {
            new Part("neck", "가슴골|클리비지|cleavage", "deep plunging V-neckline, visible cleavage", "cleavage, high neckline, collar", "158 게이트: 지시된 가슴골이 neck 슬롯에서 사라지던 2/36 수정"),
            new Part("neck", "딥브이|깊은 브이|깊은v|deep v", "deep plunging V-neckline, visible cleavage", "cleavage, high neckline, collar", "4토큰. 짧게는 deep v-neck"),
            new Part("neck", "브이넥|v넥|브이 넥", "V-neckline", "", ""),
            new Part("neck", "오프숄더|오프 숄더|off shoulder", "off-shoulder, bare shoulders", "", "어깨선까지 함께"),
            new Part("neck", "홀터넥|홀터", "halter-neck", "straps", ""),
            new Part("neck", "튜브톱|스트랩리스", "tube top, strapless", "straps", ""),
            new Part("neck", "스퀘어넥|스퀘어 넥|네모넥", "square neckline", "", ""),
            new Part("neck", "스윗하트", "sweetheart neckline", "", ""),
            new Part("neck", "보트넥", "boat neck", "", ""),
            new Part("neck", "라운드넥|크루넥", "round neckline", "", ""),
            new Part("neck", "터틀넥|폴라|목폴라", "turtleneck", "high neckline", ""),
            new Part("neck", "하이넥|목까지", "high neckline", "", ""),
            new Part("neck", "캐미솔|나시|스파게티", "camisole, spaghetti straps", "", ""),
            new Part("neck", "원숄더|한쪽 어깨", "one-shoulder", "", ""),
            new Part("neck", "카울넥", "cowl neck", "", ""),
            new Part("sleeve", "긴소매|긴팔|롱슬리브", "long sleeves", "short sleeves", ""),
            new Part("sleeve", "반소매|반팔", "short sleeves", "long sleeves", ""),
            new Part("sleeve", "민소매|슬리브리스", "sleeveless", "long sleeves", ""),
            new Part("sleeve", "퍼프소매|퍼프 소매", "puff sleeves", "", ""),
            new Part("sleeve", "벌룬소매|볼륨소매", "balloon sleeves", "", ""),
            new Part("sleeve", "캡소매", "cap sleeves", "long sleeves", ""),
            new Part("mat", "꽃무늬 레이스|플라워 레이스", "floral lace", "opaque", ""),
            new Part("mat", "레이스", "lace", "", ""),
            new Part("mat", "시스루|비치는", "sheer", "sheer, see-through, opaque", "가드 필수"),
            new Part("mat", "골지|골지 니트", "ribbed knit", "", ""),
            new Part("mat", "케이블 니트|꽈배기", "cable knit", "", ""),
            new Part("mat", "니트", "knit", "", ""),
            new Part("mat", "새틴|사틴", "satin, glossy fabric", "matte", ""),
            new Part("mat", "실크", "silk", "", ""),
            new Part("mat", "벨벳", "velvet", "", ""),
            new Part("mat", "트위드", "tweed", "", ""),
            new Part("mat", "시퀸|글리터|반짝", "sequin, glitter", "matte, dull fabric", ""),
            new Part("mat", "쉬폰", "chiffon", "", ""),
            new Part("mat", "데님|청", "denim", "", ""),
            new Part("mat", "레더|가죽", "leather", "", ""),
            new Part("mat", "앙고라|부클", "angora, boucle", "", ""),
            new Part("mat", "면|코튼", "cotton", "", ""),
            new Part("pat", "체크|격자|타탄", "plaid pattern", "", ""),
            new Part("pat", "스트라이프|줄무늬", "striped pattern", "", ""),
            new Part("pat", "도트|물방울", "polka dot pattern", "", ""),
            new Part("pat", "플라워|꽃무늬", "floral print", "", ""),
            new Part("pat", "호피|레오파드", "leopard print", "", ""),
            new Part("bot", "플리츠 스커트|주름 치마", "pleated mini skirt", "long skirt", ""),
            new Part("bot", "A라인 스커트", "A-line midi skirt", "tight mini", ""),
            new Part("bot", "롱 스커트|맥시 스커트", "long skirt", "tight mini", ""),
            new Part("bot", "데님 스커트|청치마", "denim skirt", "", ""),
            new Part("bot", "스키니|타이트 진", "skinny jeans", "", ""),
            new Part("bot", "일자 바지|스트레이트 진", "straight-leg jeans", "", ""),
            new Part("bot", "와이드 팬츠|와이드 바지", "wide-leg pants", "", "4토큰"),
            new Part("bot", "슬랙스", "slacks", "", ""),
            new Part("bot", "카고", "cargo pants", "", ""),
            new Part("bot", "바지|팬츠", "pants", "dress", "드레스→상하의 분리 요청"),
            new Part("bot", "치마|스커트", "skirt", "dress", ""),
            new Part("bot", "핫팬츠|초미니 바지", "shorts", "long skirt", ""),
            new Part("shape", "바디콘|타이트", "bodycon, tight fitted bodice", "loose fit", ""),
            new Part("shape", "A라인|에이라인|플레어", "A-line, flared skirt", "", ""),
            new Part("shape", "플리츠|주름", "pleated skirt", "", ""),
            new Part("shape", "랩|앞여밈", "wrap dress, tied waist", "", ""),
            new Part("shape", "하이웨스트|하이 웨이스트", "high waist", "", ""),
            new Part("shape", "크롭|배 드러", "crop top", "", ""),
            new Part("color", "빨간|빨강|레드", "red", "", ""),
            new Part("color", "흰|하양|화이트", "white", "", ""),
            new Part("color", "검정|검은|블랙", "black", "black lace", "검정이면 black lace 가드"),
            new Part("color", "파란|파랑|남색|블루", "navy blue", "", "burgundy는 저스텝에서 파랗게 나옴(실측)"),
            new Part("color", "보라|퍼플", "purple", "", ""),
            new Part("color", "분홍|핑크", "pink", "", ""),
            new Part("color", "아이보리|크림", "ivory", "", ""),
            new Part("color", "베이지", "beige", "", ""),
            new Part("color", "회색|그레이", "gray", "", ""),
    };

    /** 사진 분석 특징(exampleDesc) → 룩 후보. 위에서부터 먼저 맞는 것을 쓴다. */
    public static final String[][] ATTR_TO_LOOK = {
            {"pajama", "sleep_satin_pajama"},
            {"nightgown", "sleep_lace_nightgown"},
            {"slip dress", "sleep_silk_slip"},
            {"hoodie", "m_street"},
            {"leather jacket", "m_street"},
            {"suit", "m_suit"},
            {"necktie", "m_suit"},
            {"blazer", "school_blazer"},
            {"turtleneck", "m_boyfriend_knit"},
            {"pleated", "school_pleats"},
            {"ribbon tie", "school_shirt_ribbon"},
            {"knit vest", "school_knitvest"},
            {"tweed", "date_tweed"},
            {"sequin", "club_glitter"},
            {"backless", "club_satin_backless"},
            {"halter", "club_halter"},
            {"tube top", "club_tube"},
            {"wrap", "date_wrap"},
            {"shirred", "date_shirring"},
            {"off-shoulder", "date_offshoulder_knit"},
            {"deep plunging", "sexy_deepv"},
            {"cutout", "sexy_cutout"},
            {"sheer", "sexy_sheer"},
            {"bodycon", "sexy_bodycon"},
            {"A-line", "date_aline"},
    };

    /** 결정적 키워드: 있으면 점수와 무관하게 그 룩. 위에서부터 먼저 맞는 것. */
    public static final String[][] STRONG = {
            {"남자 잠옷", "m_pajama"},
            {"남자 파자마", "m_pajama"},
            {"남성 파자마", "m_pajama"},
            {"남친룩", "m_boyfriend_knit"},
            {"남자 코트", "m_boyfriend_knit"},
            {"스트릿", "m_street"},
            {"스트리트", "m_street"},
            {"레더 자켓", "m_street"},
            {"가죽 자켓", "m_street"},
            {"수트", "m_suit"},
            {"정장", "m_suit"},
            {"슈트", "m_suit"},
            {"댄디", "m_dandy"},
            {"옥스포드", "m_shirt_slacks"},
            {"맨투맨", "m_casual"},
            {"남자 캐주얼", "m_casual"},
            {"시스루", "sexy_sheer"},
            {"비치는", "sexy_sheer"},
            {"꽃무늬 레이스", "sexy_sheer"},
            {"컷아웃", "sexy_cutout"},
            {"오프숄더 니트", "date_offshoulder_knit"},
            {"골지 니트", "date_offshoulder_knit"},
            {"홀터넥", "club_halter"},
            {"튜브톱", "club_tube"},
            {"스트랩리스", "club_tube"},
            {"글리터", "club_glitter"},
            {"시퀸", "club_glitter"},
            {"백리스", "club_satin_backless"},
            {"새틴 원피스", "club_satin_backless"},
            {"트위드", "date_tweed"},
            {"랩원피스", "date_wrap"},
            {"셔링", "date_shirring"},
            {"플리츠", "school_pleats"},
            {"주름 스커트", "school_pleats"},
            {"테니스 스커트", "school_pleats"},
            {"니트 조끼", "school_knitvest"},
            {"블레이저", "school_blazer"},
            {"나이트가운", "sleep_lace_nightgown"},
            {"실크 슬립", "sleep_silk_slip"},
            {"교복", "school_shirt_ribbon"},
            {"스쿨룩", "school_shirt_ribbon"},
            {"잠옷", "sleep_satin_pajama"},
            {"파자마", "sleep_satin_pajama"},
            {"클럽룩", "club_halter"},
            {"홀복", "club_halter"},
            {"데이트룩", "date_offshoulder_knit"},
            {"여리여리", "date_offshoulder_knit"},
            {"섹시룩", "sexy_deepv"},
            {"섹시한 옷", "sexy_deepv"},
            {"딥브이", "sexy_deepv"},
    };
    // ── 조회 ─────────────────────────────────────────────────────
    public static Look byId(String id) {
        if (id == null) return null;
        for (Look lk : LOOKS) if (lk.id.equalsIgnoreCase(id)) return lk;
        return null;
    }

    public static List<Look> forGender(String gender) {
        List<Look> out = new ArrayList<>();
        if (gender == null || gender.isEmpty()) {
            for (Look lk : LOOKS) out.add(lk);
            return out;
        }
        for (Look lk : LOOKS) if (lk.gender.equals(gender)) out.add(lk);
        return out;
    }

    public static List<Look> forCategory(String category) {
        List<Look> out = new ArrayList<>();
        for (Look lk : LOOKS) if (lk.category.equals(category)) out.add(lk);
        return out;
    }

    /**
     * 한국어 지시에서 룩을 찾는다. 별칭이 길게 겹친 룩이 더 구체적인 지시다.
     * gender가 "F"/"M"이면 그 성별 룩만 후보로 둔다.
     */
    public static Look find(String text, String gender) {
        if (text == null || text.trim().isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        // 1) 결정적 키워드가 먼저다. "남자 잠옷"이 잠옷룩(여성)으로 새지 않게 하는 장치.
        for (String[] pair : STRONG) {
            if (!lower.contains(pair[0])) continue;
            Look lk = byId(pair[1]);
            if (lk == null) continue;
            if (gender != null && !gender.isEmpty() && !lk.gender.equals(gender)) continue;
            return lk;
        }
        // 2) 별칭 길이 점수(긴 별칭이 더 구체적)
        Look best = null;
        int bestScore = 0;
        for (Look lk : LOOKS) {
            if (gender != null && !gender.isEmpty() && !lk.gender.equals(gender)) continue;
            int score = 0;
            for (String a : lk.aliasList()) {
                String k = a.trim().toLowerCase(Locale.ROOT);
                if (k.isEmpty() || !lower.contains(k)) continue;
                score += k.length();
            }
            if (score > bestScore) { bestScore = score; best = lk; }
        }
        return bestScore > 0 ? best : null;
    }

    /** 참고 사진 특징에서 룩 후보를 고른다(지시가 없을 때). */
    public static Look fromAttributes(String exampleDesc, String gender) {
        if (exampleDesc == null || exampleDesc.trim().isEmpty()) return null;
        String lower = exampleDesc.toLowerCase(Locale.ROOT);
        for (String[] pair : ATTR_TO_LOOK) {
            if (!lower.contains(pair[0])) continue;
            Look lk = byId(pair[1]);
            if (lk == null) continue;
            if (gender != null && !gender.isEmpty() && !lk.gender.equals(gender)) continue;
            return lk;
        }
        return null;
    }

    /** 지시에서 부분 어휘를 종류별 1개씩 모은다(긴 별칭 우선). */
    public static List<Part> partsIn(String text) {
        List<Part> out = new ArrayList<>();
        if (text == null) return out;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kind : new String[]{"neck", "sleeve", "mat", "pat", "bot", "shape", "color"}) {
            Part best = null;
            int bestLen = 0;
            for (Part p : PARTS) {
                if (!p.kind.equals(kind)) continue;
                for (String k : p.koList()) {
                    String key = k.trim().toLowerCase(Locale.ROOT);
                    if (key.isEmpty() || !lower.contains(key)) continue;
                    if (key.length() > bestLen) { bestLen = key.length(); best = p; }
                }
            }
            if (best != null) out.add(best);
        }
        return out;
    }
}
