package kr.personalagent.app;
import java.nio.file.*;
/** 178: "참고 옷처럼 입기" 버튼. 승운님 2026-12-18 06:49 지시.
 * Synthetic/code checks only; not generation quality or device pass. */
public class Gate178Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}

    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path src=Paths.get(base,"app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(Paths.get(base,"app/build.gradle.kts"));
        check("version 178",gradle.contains("versionCode = 178")&&gradle.contains("versionName = \"0.11.3\""));

        // (1) decide branches
        check("decide start",RefWear.decide(true,true,false)==RefWear.START);
        check("decide need source",RefWear.decide(false,true,false)==RefWear.NEED_SOURCE);
        check("decide need example",RefWear.decide(true,false,false)==RefWear.NEED_EXAMPLE);
        check("decide need both -> source first",RefWear.decide(false,false,false)==RefWear.NEED_SOURCE);
        check("decide running blocks duplicate",RefWear.decide(true,true,true)==RefWear.ALREADY_RUNNING);
        check("msg source",RefWear.messageFor(RefWear.NEED_SOURCE).equals("먼저 바꿀 사진을 넣어주세요."));
        check("msg example",RefWear.messageFor(RefWear.NEED_EXAMPLE).equals("참고 옷 사진을 넣어주세요."));
        check("msg running",RefWear.messageFor(RefWear.ALREADY_RUNNING).contains("이미 다른 이미지 작업"));

        // (2) instruction merge
        check("merge empty = base",RefWear.mergeInstruction("").equals(RefWear.BASE_INSTRUCTION));
        check("merge null = base",RefWear.mergeInstruction(null).equals(RefWear.BASE_INSTRUCTION));
        String merged=RefWear.mergeInstruction("소매는 조금 더 짧게");
        check("merge keeps user text",merged.contains("소매는 조금 더 짧게")&&merged.startsWith(RefWear.BASE_INSTRUCTION));
        check("merge no duplicate",RefWear.mergeInstruction(RefWear.BASE_INSTRUCTION).equals(RefWear.BASE_INSTRUCTION));
        check("base keeps face/bg",RefWear.BASE_INSTRUCTION.contains("얼굴·머리카락·배경·소품은 그대로"));

        // (3) diagnostic line
        String diag=RefWear.diagnostic(true,true,"light gray shirt, short sleeves");
        check("diag refButton on",diag.contains("refButton178=on"));
        check("diag refMode on",diag.contains("refMode=on"));
        check("diag attrs kept",diag.contains("refAttrs=light_gray_shirt,_short_sleeves"));
        check("diag off",RefWear.diagnostic(false,false,"").contains("refButton178=off"));

        // (4) deterministic reference mode in translator
        String example="light gray shirt, short sleeves, deep plunging V-neckline, "
                +"visible cleavage, black stripe trim, black stripe cuff trim, white buttons";
        ImagePromptTranslator.Result forced=ImagePromptTranslator.translate(
                null,RefWear.mergeInstruction(""),true,
                ImagePromptTranslator.STYLE_PROMPTS[0],example,true);
        System.out.println("forced prompt=["+forced.englishPrompt+"] neg=["+forced.negativePrompt+"]");
        check("forced referenceAsIs",forced.referenceAsIs);
        check("forced exampleApplied",forced.exampleApplied);
        String p=forced.englishPrompt.toLowerCase(java.util.Locale.ROOT);
        check("prompt gray shirt",p.contains("gray")&&p.contains("shirt"));
        check("prompt short sleeves",p.contains("short sleeves"));
        check("prompt deep V kept",p.contains("deep")&&p.contains("v-neckline"));
        check("prompt trim kept",p.contains("trim"));
        check("prompt white buttons kept",p.contains("white buttons"));
        check("prompt not white shirt",!p.contains("white shirt"));
        check("prompt not long sleeves",!p.contains("long sleeves"));
        check("neg budget",ImagePromptTranslator.estimateTokens(forced.negativePrompt)<=76);
        // classification-proof: non-clothing text + force still reference mode
        ImagePromptTranslator.Result forced2=ImagePromptTranslator.translate(
                null,"배경 바꿔줘",true,ImagePromptTranslator.STYLE_PROMPTS[0],example,true);
        check("force beats classification",forced2.referenceAsIs);
        ImagePromptTranslator.Result unforced=ImagePromptTranslator.translate(
                null,"배경 바꿔줘",true,ImagePromptTranslator.STYLE_PROMPTS[0],example,false);
        check("unforced bg text not ref",!unforced.referenceAsIs);

        // (5) wiring in sources
        String ai=Files.readString(src.resolve("ImageAiActivity.java"));
        String pe=Files.readString(src.resolve("PhotoEditActivity.java"));
        String jobs=Files.readString(src.resolve("ImageJobs.java"));
        String engine=Files.readString(src.resolve("ImageEngine.java"));
        String tr=Files.readString(src.resolve("ImagePromptTranslator.java"));
        check("ai button label",ai.contains("RefWear.BUTTON_LABEL")&&ai.contains("wearReference()"));
        check("ai missing -> pickers",ai.contains("RefWear.NEED_SOURCE) pickPhoto()")
                &&ai.contains("RefWear.NEED_EXAMPLE) pickExample()"));
        check("ai duplicate guard",ai.contains("busy || ImageJobs.isRunning() || ImageEngine.isGenerating()"));
        check("ai passes refButton",ai.contains("refButton);")&&ai.contains("generate(true)"));
        check("photoedit button",pe.contains("RefWear.BUTTON_LABEL")&&pe.contains("wearReference()"));
        check("photoedit missing -> pickers",pe.contains("RefWear.NEED_SOURCE) pickPhoto()")
                &&pe.contains("RefWear.NEED_EXAMPLE) pickExample()"));
        check("jobs force translate",jobs.contains("exampleDesc, refButton)")
                &&jobs.contains("ImageEngine.lastRefButton178 = refButton"));
        check("jobs duplicate start null",jobs.contains("if (isRunning() || ImageEngine.isGenerating()) return null;"));
        check("engine diag refButton",engine.contains("RefWear.diagnostic(lastRefButton178"));
        check("translator force param",tr.contains("boolean forceReference"));
        check("177 colorGuard kept",engine.contains("colorGuard177"));
        check("177 record copy kept",ai.contains("기록 복사")&&ai.contains("copyRecord()"));
        check("176 upperGuard kept",engine.contains("upperGuard176"));
        check("175 lowerGuard kept",engine.contains("lowerGuard175"));

        System.out.println("Gate178 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
