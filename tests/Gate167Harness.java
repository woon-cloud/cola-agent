package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
/** 167: 실사 인페인팅 교체 + 일반 생성 목적별 분리.
 *  Synthetic/code checks only; not generation quality, not device proof. */
public class Gate167Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a) throws Exception {
        String base=a.length>0?a[0]:"src";
        Map<String,String> files=new TreeMap<>();
        try (java.util.stream.Stream<Path> walk=Files.walk(Paths.get(base))) {
            for (Path pth:(Iterable<Path>)walk.filter(pth->pth.toString().endsWith(".java"))::iterator) {
                files.put(pth.getFileName().toString(), Files.readString(pth));
            }
        }
        String img=files.getOrDefault("ImageEngine.java","");
        String jobs=files.getOrDefault("ImageJobs.java","");
        String ai=files.getOrDefault("ImageAiActivity.java","");
        String admin=files.getOrDefault("AdminActivity.java","");

        // 목적별 선택
        check("modelForPurpose", img.contains("return inpaint ? MODEL_INPAINT : MODEL_GENERAL;"));
        check("MODEL_GENERAL id", img.contains("MODEL_GENERAL = \"general\""));
        check("readyFor purpose", img.contains("public static boolean readyFor(Context context, boolean inpaint)"));
        check("downloadFor purpose", img.contains("public static void downloadFor(Context context, boolean inpaint,"));
        check("generate uses general", img.contains("ensureNativeFor(context, false)"));
        check("inpaint uses inpaint", img.contains("ensureNativeFor(context, true)"));
        check("jobs purpose split", jobs.contains("readyFor") || jobs.contains("recordHasSource"));
        // 인페인팅 메타 확정값
        check("inpaint bytes", img.contains("2136906350L"));
        check("inpaint sha pin", img.contains("d939cbdbce19a9d8837794acd06ef8db1ad4a2f2bcf1418432d897eac98f1afd"));
        check("inpaint url", img.contains("SG161222/Realistic_Vision_V6.0_B1_noVAE/resolve/main/"));
        check("inpaint credit", img.contains("SG161222") && img.contains("OpenRAIL-M"));
        check("inpaint nineChannel", img.contains("d939cbdb") && img.contains(", true)"));
        // 일반 메타 확정값
        check("general bytes", img.contains("1570410496L"));
        check("general sha pin", img.contains("04b3a83ff7511dca57e4733d7093f3f5eefd6dc88b1b44ed97279119ccecfa26"));
        check("general url pinned", img.contains("81bf97de0845f1373bf99b7d9b541642deac3dab"));
        check("general file", img.contains("realisticVisionV60B1_v51HyperVAE-Q4_0.gguf"));
        check("no placeholder bytes", !img.contains("1540000000L"));
        // 옛 모델 폴백
        check("legacy fallback file", img.contains("LEGACY_INPAINT_FILE = \"sd15-inpainting-q4_0.gguf\""));
        check("legacy only check", img.contains("public static boolean legacyInpaintOnly(Context context)"));
        check("ready includes legacy", img.contains("if (inpaint && legacyInpaintOnly(context)) return true;"));
        check("download targets new file", img.contains("File target = modelFileFor(context, modelForPurpose(inpaint));"));
        check("ui legacy upgrade banner", ai.contains("legacyInpaintOnly"));
        check("admin two models", admin.contains("인페인팅") && admin.contains("일반"));
        // sha 검증 경로
        check("sha verify on download", img.contains("verifySha256IfPinned(out, metaFor(modelForPurpose(inpaint)))"));
        System.out.println("Gate167 total="+total+" fail="+fail);
        if (fail>0) System.exit(1);
    }
}
