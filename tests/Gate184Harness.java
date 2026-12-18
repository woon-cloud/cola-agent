package kr.personalagent.app;
import java.nio.file.*;
import java.util.zip.*;
/** 184: 183 image fixes + engine snapshot update. Synthetic/code checks only. */
public class Gate184Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path root=Paths.get(base);
        Path src=root.resolve("app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(root.resolve("app/build.gradle.kts"));
        check("version 184",gradle.contains("versionCode = 184")&&gradle.contains("versionName = \"0.11.9\""));
        check("engine snapshot dep",gradle.contains("llama-android:6.1.0-SNAPSHOT"));
        check("snapshot disclosed in gradle",gradle.contains("b12408"));
        String lb=Files.readString(src.resolve("LocalBrain.java"));
        check("engine label snapshot",lb.contains("ENGINE184_LABEL")&&lb.contains("6.1.0-SNAPSHOT")&&lb.contains("b12408")&&lb.contains("스냅샷"));
        check("engine crash guard",lb.contains("engine184.trying")&&lb.contains("engine184_disabled")&&lb.contains("checkEngine184Crash"));
        check("engine marker cleared on load",lb.contains("clearEngine184Trying(c)"));
        check("backend diagnostic has engine",lb.contains("엔진184 "));
        check("qwen4 kept",lb.contains("brain_qwen4.gguf")&&lb.contains("Qwen3.5-4B"));
        // snapshot AAR present with arm64 natives + classes; old AAR retained for rollback
        Path snap=root.resolve("manual-deps/llama-android-6.1.0-SNAPSHOT.aar");
        Path old=root.resolve("manual-deps/llama-android-6.0.0.aar");
        check("snapshot aar exists",Files.exists(snap)&&Files.size(snap)>30000000L);
        check("old engine aar retained",Files.exists(old)&&Files.size(old)>30000000L);
        boolean hasJllama=false,hasCpu=false,hasClasses=false;
        try(ZipFile z=new ZipFile(snap.toFile())){
            java.util.Enumeration<? extends ZipEntry> e=z.entries();
            while(e.hasMoreElements()){String n=e.nextElement().getName();
                if(n.equals("jni/arm64-v8a/libjllama.so"))hasJllama=true;
                if(n.equals("jni/arm64-v8a/libggml-cpu-android_armv9.0_1.so"))hasCpu=true;
                if(n.equals("classes.jar"))hasClasses=true;}
        }
        check("snapshot arm64 jllama",hasJllama);
        check("snapshot arm64 cpu variant",hasCpu);
        check("snapshot classes",hasClasses);
        String deps=Files.readString(root.resolve("manual-deps.txt"));
        check("deps use snapshot",deps.contains("llama-android-6.1.0-SNAPSHOT.aar")&&!deps.contains("llama-android-6.0.0.aar"));
        // 183 image fixes retained
        check("vHalf183 kept",Math.abs(RefRepaint.vHalf183(0.17f,0f)-0.17f)<0.001f&&RefRepaint.vHalf183(0.17f,1f)==0f);
        String rp=Files.readString(src.resolve("RefRepaint.java"));
        check("colorGuard183 kept",rp.contains("colorGuard")||rp.contains("repaintWhiteShirtToLightGray"));
        check("bare lower arms kept",RefRepaint.prompt182("gray short sleeves, bare forearms",true).contains("bare lower arms below short sleeves"));
        check("ref button kept",Files.readString(src.resolve("RefWear.java")).contains("refButton178"));
        check("record copy top kept",Files.readString(src.resolve("ImageAiActivity.java")).contains("resultCopyRow.addView(copyDiagButton,"));
        String eng=Files.readString(src.resolve("ImageEngine.java"));
        check("image engine untouched path",eng.contains("propGuard181")&&eng.contains("Realistic Vision"));
        String mb=Files.readString(src.resolve("MailboxActivity.java"));
        check("mailbox header name+datetime",mb.contains("senderLabel(entry) + \" · \" + dateTimeOf(entry.stamp)"));
        check("mailbox date separator",mb.contains("addDateSeparator")&&mb.contains("dayOf(entries.get(i).stamp)"));
        check("mailbox order subtitle",mb.contains("오래된 글은 위, 최신 글은 아래"));
        check("mailbox row spacing",mb.contains("row.setPadding(0, dp(12), 0, dp(6))"));
        check("mailbox sender border",mb.contains("bg.setStroke(dp(2), senderColor(entry.sender))"));
        check("mailbox read summary kept",mb.contains("readSummary(entry)")&&mb.contains("모두 읽음"));
        check("mailbox long text selectable",mb.contains("bubble.setTextIsSelectable(true)"));
        System.out.println("Gate184 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
