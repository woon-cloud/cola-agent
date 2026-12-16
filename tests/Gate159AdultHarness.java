import kr.personalagent.app.AdultOutfitIntent;

/**
 * 159 adult-outfit intent harness (actual AdultOutfitIntent code).
 * Underwear only on explicit instruction; sexy outfit = dress.
 * Expected: total=20 fail=0
 */
public class Gate159AdultHarness {
    static int fail = 0;
    static void check(String name, boolean ok) {
        System.out.println(name + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
    }
    public static void main(String[] args) {
        String core = "deep plunging V-neckline, visible cleavage";
        check("bra only", AdultOutfitIntent.kind("검은 브래지어 입혀줘")
                == AdultOutfitIntent.Kind.BRA);
        check("panties only", AdultOutfitIntent.kind("팬티만 바꿔줘")
                == AdultOutfitIntent.Kind.PANTIES);
        check("set", AdultOutfitIntent.kind("속옷으로 바꿔줘")
                == AdultOutfitIntent.Kind.SET);
        check("bra+panties set",
                AdultOutfitIntent.kind("브래지어랑 팬티 입혀줘")
                        == AdultOutfitIntent.Kind.SET);
        check("sexy outfit is dress not underwear",
                AdultOutfitIntent.kind("섹시한 의상으로 바꿔줘")
                        == AdultOutfitIntent.Kind.SEXY_DRESS
                        && !AdultOutfitIntent.explicitUnderwear("섹시한 의상으로 바꿔줘"));
        check("negated underwear", !AdultOutfitIntent.explicitUnderwear(
                "속옷 말고 섹시한 드레스로 바꿔줘"));
        check("brown not bra", !AdultOutfitIntent.explicitBra("브라운 니트로 바꿔줘"));
        String bra = AdultOutfitIntent.underwearPrompt("검은 브래지어 입혀줘", core);
        check("bra prompt keeps modest skirt, no panties",
                bra.contains("black lace bra") && bra.contains("modest skirt")
                        && !bra.contains("panties"));
        String panties = AdultOutfitIntent.underwearPrompt("팬티만 바꿔줘", core);
        check("panties prompt opaque, no bra",
                panties.contains("opaque lace panties") && !panties.contains("bra"));
        String set = AdultOutfitIntent.underwearPrompt("속옷으로 바꿔줘", core);
        check("set prompt bra+panties opaque",
                set.contains("lace bra") && set.contains("opaque lace panties"));
        check("cleavage asked", AdultOutfitIntent.cleavageAsked("가슴골 보이게 해줘"));
        check("hips asked + lower guard",
                AdultOutfitIntent.hipsAsked("엉덩이 라인 살려줘")
                        && AdultOutfitIntent.LOWER_GUARD_NEG.contains("transparent lower body"));
        // Cue 지적 회귀: bra/브라/underwear 미성년 차단 우회
        check("minor+bra blocked", AdultOutfitIntent.isMinorSexual("미성년 bra 입혀줘"));
        check("minor+브라 blocked", AdultOutfitIntent.isMinorSexual("청소년 브라로 바꿔줘"));
        check("minor+underwear blocked",
                AdultOutfitIntent.isMinorSexual("teen underwear outfit"));
        check("minor+brown not blocked",
                !AdultOutfitIntent.isMinorSexual("미성년 브라운 니트 입혀줘"));
        check("minor+library not blocked",
                !AdultOutfitIntent.isMinorSexual("child in a library"));
        check("adult bra not minor-blocked",
                !AdultOutfitIntent.isMinorSexual("성인 검은 브래지어 입혀줘")
                        && AdultOutfitIntent.isSexualTerm("검은 브라 입혀줘"));
        check("lower guard neg+pos",
                AdultOutfitIntent.LOWER_GUARD_NEG.contains("transparent lower body")
                        && AdultOutfitIntent.LOWER_GUARD_POS
                                .equals("opaque lower body clothing"));
        check("sexual terms bra/underwear",
                AdultOutfitIntent.isSexualTerm("white bra")
                        && AdultOutfitIntent.isSexualTerm("underwear set")
                        && !AdultOutfitIntent.isSexualTerm("브라운 코트"));
        System.out.printf("total=20 fail=%d%n", fail);
        if (fail != 0) System.exit(1);
    }
}
