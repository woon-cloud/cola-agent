package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
/** 166: 큰두뇌 Qwen3.5-9B 삭제·Qwen3.5-4B 통합.
 *  Synthetic/code checks only; not generation quality, not device proof.
 *  남은 "큰두뇌" 문자열은 주석·통합 안내·옛 명령 인식·마이그레이션뿐이어야 한다. */
public class Gate166Harness {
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
        StringBuilder all=new StringBuilder();
        for (String s:files.values()) all.append(s).append("\n");
        String src=all.toString();
        String local=files.getOrDefault("LocalBrain.java","");
        String admin=files.getOrDefault("AdminActivity.java","");
        String main=files.getOrDefault("MainActivity.java","");
        String sweep=files.getOrDefault("EngineSweep.java","");
        String afs=files.getOrDefault("AgentForegroundService.java","");

        // 9B 모델·받기 경로 제거
        check("no 9B model url", !src.contains("Qwen3.5-9B"));
        check("no ready9", !src.contains("ready9"));
        check("no qwen9 label", !src.contains("qwen9"));
        check("no chooseBig", !src.contains("chooseBig"));
        check("no downloadBigBrain", !src.contains("downloadBigBrain"));
        check("no ACTION_DOWNLOAD_BRAIN", !src.contains("ACTION_DOWNLOAD_BRAIN"));
        check("no LocalBrain.download( 9B path", !src.contains("LocalBrain.download("));
        check("brain9 only in sweep", countFiles(files,"brain9.gguf")==1
                && sweep.contains("\"brain9.gguf\"") && sweep.contains("\"brain9.gguf.part\""));
        // 후보 통일: 4B 먼저, Gemma 선택 시, 2B/옛4B 폴백
        check("candidates unified 4B first", local.contains(
            "if (readyQwen4(c)) candidates.add(qwen4File(c));\n        if (!forceQwen4 && gemmaSelected(c)) candidates.add(gemmaFile(c));\n        if (readySmall(c) || readyLegacy4(c)) candidates.add(fallbackFile(c));"));
        check("ready is fast only", local.contains(
            "public static boolean ready(Context c) { return readyFast(c); }"));
        check("2B fallback kept", local.contains("readySmall") && local.contains("SMALL_URL"));
        check("server brains untouched marker", files.containsKey("ServerBrain.java"));
        // 모드: big 제거·옛 값 정규화/이관
        check("brainMode big->fast", local.contains("return \"big\".equals(mode) ? \"fast\" : mode;"));
        check("admin mode 4 choices", admin.contains(
            "String[] modeValues = {\"auto\", \"phone\", \"server\", \"fast\"};"));
        check("admin no big label", !admin.contains("큰 두뇌만") && !admin.contains("큰두뇌 받기"));
        check("sweep migrates big->fast", sweep.contains(
            "if (\"big\".equals(prefs.getString(\"brain_mode\", \"\")))")
            && sweep.contains("putString(\"brain_mode\", \"fast\")"));
        check("no big phoneOnly branch", !src.contains("|| \"big\".equals(mode)"));
        check("mode readers normalized", main.contains("LocalBrain.brainMode(this)")
            && files.getOrDefault("MailboxWorker.java","").contains("LocalBrain.brainMode(app)")
            && files.getOrDefault("LearnActivity.java","").contains("LocalBrain.brainMode(this)"));
        // EngineSweep 166: 대체 4B 준비 후에만 삭제
        check("sweep 166 gate", sweep.contains("engine_sweep_166_done")
            && sweep.contains("boolean replacementReady = LocalBrain.readyQwen4(c) || LocalBrain.readyLegacy4(c);")
            && sweep.contains("166 큰두뇌 정리 보류"));
        check("sweep 165 kept", sweep.contains("engine_sweep_165_done")
            && sweep.contains("brain_kanana.gguf"));
        // 문구: 통합 안내, 옛 큰두뇌 명령은 fast로
        check("big command unified answer", main.contains(
            "큰 두뇌는 Qwen3.5-4B로 통합됐어요, 승운님. 폰 두뇌만 쓸게요."));
        check("status unified answer", main.contains("폰 두뇌는 Qwen3.5-4B 하나로 통합됐어요."));
        check("admin summary small only", admin.contains("작은두뇌 Qwen3.5-4B 사용 중")
            && !admin.contains("큰두뇌 준비됨") && !admin.contains("5.7GB"));
        check("afs notice unified", afs.contains("폰 두뇌가 Qwen3.5-4B로 통합됐어요."));
        check("builtin knowledge unified", files.getOrDefault("BuiltInKnowledge.java","")
            .contains("폰 두뇌는 Qwen3.5-4B 하나로 통합돼"));
        check("no big brain label classify", !main.contains("contains(\"큰 두뇌\")"));
        System.out.println("Gate166 total="+total+" fail="+fail);
        if(fail>0) System.exit(1);
    }
    static int countFiles(Map<String,String> files,String needle){
        int n=0; for (String s:files.values()) if (s.contains(needle)) n++; return n;
    }
}
