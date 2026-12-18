package kr.personalagent.app;
import java.nio.file.*;
import java.util.regex.*;
/** 185: mailbox profiles + entry splitting. Synthetic/code checks only. */
public class Gate185Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a)throws Exception{
        String base=a.length>0?a[0]:System.getProperty("user.home")+"/workspace/personal-agent-app";
        Path root=Paths.get(base);
        Path src=root.resolve("app/src/main/java/kr/personalagent/app");
        String gradle=Files.readString(root.resolve("app/build.gradle.kts"));
        check("version 185",gradle.contains("versionCode = 185")&&gradle.contains("versionName = \"0.11.10\""));
        check("engine snapshot pinned",gradle.contains("6.1.0-20261115.100815-3")&&gradle.contains("b12408"));
        String mb=Files.readString(src.resolve("MailboxActivity.java"));
        check("kst line pattern",mb.contains("KST")&&mb.contains("INLINE_ENTRY"));
        check("inline split applied",mb.contains("INLINE_ENTRY.matcher(content).replaceAll"));
        check("cola can avatar",mb.contains("R.drawable.ic_cola_hero_idle"));
        check("muse avatar",mb.contains("R.drawable.avatar_muse"));
        check("pickle avatar",mb.contains("R.drawable.avatar_pickle"));
        check("owner initial",mb.contains("\"승\""));
        check("avatar 40dp",mb.contains("dp(40), dp(40)"));
        check("header name datetime",mb.contains("senderLabel(entry) + \" · \" + dateTimeOf(entry.stamp)"));
        check("header single line",mb.contains("name.setSingleLine(true)"));
        check("date separator kept",mb.contains("addDateSeparator"));
        check("read summary kept",mb.contains("readSummary(entry)")&&mb.contains("모두 읽음"));
        check("order subtitle kept",mb.contains("오래된 글은 위, 최신 글은 아래"));
        check("image fixes kept",mb.contains("185")&&Files.readString(src.resolve("RefRepaint.java")).contains("vHalf183"));
        // regex behaviour mirroring MailboxActivity patterns
        Pattern line=Pattern.compile("^- \\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})(?::\\d{2})?(?:\\s*KST)?\\]\\s*(.*)$");
        Pattern inline=Pattern.compile("(?<!^)(?<!\\n)\\s*(- \\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}(?::\\d{2})?(?:\\s*KST)?\\]\\s*(?:\\[[^\\]]+\\]|@))");
        check("kst entry matches",line.matcher("- [2026-12-17 00:26 KST] [Muse] @Cue 마지막 공지").matches());
        check("plain entry matches",line.matcher("- [2026-12-18 11:48] [Muse] claim").matches());
        check("seconds entry matches",line.matcher("- [2026-12-18 11:48:30 KST] [피클] 답").matches());
        String merged="- [2026-12-17 00:20 KST] [Muse] 첫 글 본문 - [2026-12-17 00:26 KST] [Muse] 둘째 글";
        String split=inline.matcher(merged).replaceAll("\n$1");
        check("inline entry split",split.split("\n").length==2&&split.contains("\n- [2026-12-17 00:26 KST] [Muse]"));
        String normal="- [2026-12-18 11:48 KST] [Muse] 본문\n- [2026-12-18 11:49 KST] [피클] 답";
        check("normal entries unchanged",inline.matcher(normal).replaceAll("\n$1").equals(normal));
        check("avatar files exist",Files.exists(root.resolve("app/src/main/res/drawable-nodpi/avatar_muse.png"))
            &&Files.exists(root.resolve("app/src/main/res/drawable-nodpi/avatar_pickle.png"))
            &&Files.exists(root.resolve("app/src/main/res/drawable-nodpi/ic_cola_hero_idle.png")));
        String rp=Files.readString(src.resolve("RefRepaint.java"));
        check("neck dot component",rp.contains("seenDot")&&rp.contains("comp.size() <= 300"));
        check("white cap target+5",rp.contains("int cap = target + 5"));
        check("protect band 0.55",rp.contains("edgeA *= 0.55f"));
        check("lace skin only",rp.contains("boolean insideSkin = isSkinLikePixel"));
        check("jeans guard",rp.contains("chromaOf(px[i]) >= 64 && ny >= jawY + 0.45f"));
        String lb=Files.readString(src.resolve("LocalBrain.java"));
        check("fallback reason",lb.contains("lastFallbackReason")&&lb.contains("noteFallback"));
        String ma=Files.readString(src.resolve("MainActivity.java"));
        check("no hardcoded girlfriend",!ma.contains("girlfriend_name"));
        check("memory search structure",ma.contains("findGirlfriendNameFromRecords")&&ma.contains("searchAllMemories"));
        check("answer verification",ma.contains("verifyMemoryAnswer(userText, finalReply)"));
        check("fallback reason shown",ma.contains("LocalBrain.lastFallbackReason"));
        check("upperGuard feather all",rp.contains("185: 184 정상 구도")&&rp.contains("alpha = lum < 55 ? 0.62f"));
        check("white patch guard",rp.contains("whitePatch185"));
        check("trim alpha 0.30",rp.contains("FINISH180_TRIM_ALPHA = 0.30f"));
        check("v round stronger",rp.contains("0.65f * ellipse"));
        System.out.println("Gate185 total="+total+" fail="+fail);
        if(fail>0)System.exit(1);
    }
}
