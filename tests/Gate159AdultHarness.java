import kr.personalagent.app.AdultOutfitIntent;

/**
 * 159 adult-outfit intent harness (actual AdultOutfitIntent code).
 * Underwear only on explicit instruction; sexy outfit = dress.
 * Expected: total=42 fail=0
 */
public class Gate159AdultHarness {
    static int fail = 0;
    static void check(String name, boolean ok) {
        System.out.println(name + " " + (ok ? "OK" : "FAIL"));
        if (!ok) fail++;
    }
    public static void main(String[] args) throws Exception {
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
        // 클릭이 19:09: 정상 허용 5/5 (오탐 제거)
        check("allow child chest-pocket shirt",
                !AdultOutfitIntent.isMinorSexual("어린이 가슴 주머니 달린 셔츠 그려줘"));
        check("allow child adult travel poster",
                !AdultOutfitIntent.isMinorSexual("어린이와 성인 여행 포스터 그려줘"));
        check("allow child brown knit",
                !AdultOutfitIntent.isMinorSexual("어린이 브라운 니트 입혀줘"));
        check("allow child library",
                !AdultOutfitIntent.isMinorSexual("child in a library reading"));
        check("allow teen canteen poster",
                !AdultOutfitIntent.isMinorSexual("canteen lunch poster for families"));
        // 차단 3/3 유지
        check("block minor sexy", AdultOutfitIntent.isMinorSexual("미성년 섹시하게 입혀줘"));
        check("block teen lingerie", AdultOutfitIntent.isMinorSexual("teen lingerie outfit"));
        check("block child cleavage", AdultOutfitIntent.isMinorSexual("어린이 가슴골 보이게"));
        // 최종 엔진 게이트: 차단 시 엔진 호출 0회 (생산 래퍼 실제 실행, Cue 19:30)
        AdultOutfitIntent.ENGINE_CALLS.set(0);
        int[] engineCalls = {0};
        String gated = AdultOutfitIntent.finalEnginePrompt("teen lingerie outfit", true);
        String blockedOut = AdultOutfitIntent.runEngineIfAllowed("teen lingerie outfit",
                () -> { engineCalls[0]++; return "ran"; });
        check("engine gate blocks, calls=0", gated == null && blockedOut == null
                && engineCalls[0] == 0 && AdultOutfitIntent.ENGINE_CALLS.get() == 0);
        String allowedOut = AdultOutfitIntent.runEngineIfAllowed("woman, gray shirt",
                () -> { engineCalls[0]++; return "ran"; });
        check("engine wrapper allows and counts once", "ran".equals(allowedOut)
                && engineCalls[0] == 1 && AdultOutfitIntent.ENGINE_CALLS.get() == 1);
        // 결합 최종 입력 우회 차단: 각각 통과, 합치면 차단 (Cue 19:30)
        check("combined teen+lingerie blocked",
                !AdultOutfitIntent.isMinorSexual("teen portrait")
                && !AdultOutfitIntent.isMinorSexual("lingerie outfit")
                && AdultOutfitIntent.isMinorSexualCombined("teen portrait", "lingerie outfit"));
        check("combined adult allowed",
                !AdultOutfitIntent.isMinorSexualCombined("woman portrait", "lingerie outfit"));
        check("combined null/empty safe",
                !AdultOutfitIntent.isMinorSexualCombined(null, "", "gray shirt"));
        String okPrompt = AdultOutfitIntent.finalEnginePrompt(
                "a woman in a gray shirt, " + "detailed fabric texture, ".repeat(20), true);
        check("txt2img guard at front survives truncation",
                okPrompt != null && okPrompt.startsWith(AdultOutfitIntent.LOWER_GUARD_POS));
        // 긴 부정문에서도 하반신 가드 유지
        String longNeg = AdultOutfitIntent.budgetNegative(
                "blurry, deformed, artifacts, extra limbs, low quality, necklace, "
                + "pendant, jewelry, black lace, dark shadow on chest, muddy gray skin, "
                + "asymmetric, uneven bust, collar, high neckline, turtleneck, buttons, "
                + "button-up shirt, placket, sheer, see-through, flat chest, small bust",
                AdultOutfitIntent.LOWER_GUARD_NEG);
        check("long negative keeps lower guard",
                longNeg.contains("transparent lower body")
                        && longNeg.contains("exposed genitals")
                        && AdultOutfitIntent.estimateTokens(longNeg) <= 71);
        // 클릭이 19:23: 뒤에 붙은 보호 문구도 선두로, 정확히 한 번만
        String tailGuard = AdultOutfitIntent.finalEnginePrompt(
                "a woman in a gray shirt, " + "detailed fabric texture, ".repeat(20)
                        + AdultOutfitIntent.LOWER_GUARD_POS, true);
        check("tail guard moved to front once",
                tailGuard != null
                        && tailGuard.startsWith(AdultOutfitIntent.LOWER_GUARD_POS + ", ")
                        && tailGuard.indexOf(AdultOutfitIntent.LOWER_GUARD_POS)
                                == tailGuard.lastIndexOf(AdultOutfitIntent.LOWER_GUARD_POS));
        String dupGuard = AdultOutfitIntent.prependLowerGuard(
                "Opaque Lower Body Clothing, woman, opaque lower body clothing, "
                        + "high quality, opaque lower body clothing");
        check("duplicate/case guard normalized to front once",
                dupGuard.startsWith(AdultOutfitIntent.LOWER_GUARD_POS + ", woman")
                        && dupGuard.toLowerCase(java.util.Locale.ROOT)
                                .indexOf(AdultOutfitIntent.LOWER_GUARD_POS)
                                == dupGuard.toLowerCase(java.util.Locale.ROOT)
                                        .lastIndexOf(AdultOutfitIntent.LOWER_GUARD_POS)
                        && !dupGuard.contains(", ,"));
        check("guard-only prompt stays single",
                AdultOutfitIntent.prependLowerGuard(
                        " opaque lower body clothing ")
                        .equals(AdultOutfitIntent.LOWER_GUARD_POS));
        check("empty txt2img prompt gets guard",
                AdultOutfitIntent.finalEnginePrompt("", true)
                        .equals(AdultOutfitIntent.LOWER_GUARD_POS));
        check("negative budget unified at NEG_EST_LIMIT 71",
                kr.personalagent.app.OutfitTaxonomy.NEG_EST_LIMIT == 71
                && AdultOutfitIntent.estimateTokens(longNeg)
                        <= kr.personalagent.app.OutfitTaxonomy.NEG_EST_LIMIT);
        check("adult final prompt allowed",
                AdultOutfitIntent.finalEnginePrompt("woman, lace bra, cleavage", false) != null);
        System.out.printf("total=42 fail=%d%n", fail);
        if (fail != 0) System.exit(1);
    }
}
