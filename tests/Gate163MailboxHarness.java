import java.lang.reflect.Method;

/** 비서 단톡방: 말풍선마다 작성자 이름이 붙는지(판정+표시 이름) 검증. */
public class Gate163MailboxHarness {
    static int total = 0, fail = 0;
    static Method classify, label;

    static void checkEq(String name, Object got, Object want) {
        total++;
        if (want == null ? got != null : !want.equals(got)) {
            fail++;
            System.out.println("FAIL " + name + " got=" + got + " want=" + want);
        }
    }

    static void checkTrue(String name, boolean ok) {
        total++;
        if (!ok) { fail++; System.out.println("FAIL " + name); }
    }

    static String readSource(String file) throws Exception {
        String[] roots = {System.getProperty("user.dir") + "/../personal-agent-app",
                System.getProperty("user.home") + "/workspace/personal-agent-app"};
        for (String root : roots) {
            java.io.File f = new java.io.File(root,
                    "app/src/main/java/kr/personalagent/app/" + file);
            if (f.isFile()) return new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        throw new java.io.FileNotFoundException(file);
    }

    static void check(String name, String raw, String source, String wantSender, String wantLabel) {
        total++;
        try {
            Object r = classify.invoke(null, raw, source);
            java.lang.reflect.Field f = r.getClass().getDeclaredField("sender");
            f.setAccessible(true);
            String sender = (String) f.get(r);
            String got = (String) label.invoke(null, sender);
            if (!wantSender.equals(sender) || !wantLabel.equals(got)) {
                fail++;
                System.out.println("FAIL " + name + " sender=" + sender + " label=" + got
                        + " want=" + wantSender + "/" + wantLabel);
            }
        } catch (Exception e) {
            fail++;
            System.out.println("FAIL " + name + " " + e);
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> ms = Class.forName("kr.personalagent.app.MailboxSender");
        classify = ms.getDeclaredMethod("classify", String.class, String.class);
        classify.setAccessible(true);
        label = ms.getDeclaredMethod("label", String.class);
        label.setAccessible(true);

        check("claude-tag", "[Muse] 162 공유 완료", "pickleFile", "Muse", "Muse");
        check("pickle-tag", "[피클] 재검증 이상 없음", "pickleFile", "pickle", "피클");
        check("pickle-default", "숫자 재현했어", "pickleFile", "pickle", "피클");
        check("cola-default", "확인했어요", "cola", "cola", "콜라");
        check("cola-tag", "[콜라] 답장", "Muse", "cola", "콜라");
        check("owner-tag", "[사용자] @피클 봐줘", "pickleFile", "owner", "승운님");
        check("owner-tag2", "[승운님] 확인", "Muse", "owner", "승운님");
        check("cue-old", "[Cue] 옛 글", "cueFile", "cue", "Cue");
        check("cue-default-old", "옛 검증 글", "cueFile", "cue", "Cue");
        check("clicki-old", "[클릭이] 옛 글", "clickiFile", "clicki", "클릭이");
        check("clicki-default-old", "옛 글", "clickiFile", "clicki", "클릭이");
        check("claude-in-pickle", "피클, 숫자 고마워", "pickleFile", "Muse", "Muse");
        check("pickle-calls-claude", "Muse, 재검증 끝났어", "pickleFile", "pickle", "피클");
        // 연속 글 묶음 숨김은 화면 코드에서 제거됨: 이름 표시는 senderLabel이 항상 호출된다.

        // 163 결함 수정(피클 01:21): 기본 멘션·명단·unread는 Muse·피클·콜라 셋만.
        Method displayBody = ms.getDeclaredMethod("displayBody", String.class);
        displayBody.setAccessible(true);
        Method ownerBody = ms.getDeclaredMethod("ownerBody", String.class);
        ownerBody.setAccessible(true);
        Method unread = ms.getDeclaredMethod("unreadCount", String.class,
                java.util.Map.class, String.class);
        unread.setAccessible(true);
        java.lang.reflect.Field prefixF = ms.getDeclaredField("DEFAULT_MENTION_PREFIX");
        prefixF.setAccessible(true);
        String prefix = (String) prefixF.get(null);
        java.lang.reflect.Field membersF = ms.getDeclaredField("MEMBERS");
        membersF.setAccessible(true);
        String[] members = (String[]) membersF.get(null);

        checkEq("mention-prefix", prefix, "@Muse @피클 @콜라 ");
        checkTrue("mention-prefix-no-excluded",
                !prefix.contains("@Cue") && !prefix.contains("@클릭이"));
        checkEq("members-list", String.join(",", members), "Muse,pickle,cola");
        checkEq("displayBody-no-mention", displayBody.invoke(null, "안녕"),
                "@Muse @피클 @콜라 안녕");
        checkEq("displayBody-has-mention", displayBody.invoke(null, "@피클 봐줘"),
                "@피클 봐줘");
        checkEq("displayBody-cue-only", displayBody.invoke(null, "@Cue 봐줘"),
                "@Muse @피클 @콜라 @Cue 봐줘");
        checkEq("ownerBody-no-mention", ownerBody.invoke(null, "안녕"),
                "[사용자] @Muse @피클 @콜라 안녕");
        checkEq("ownerBody-matches-displayBody", ownerBody.invoke(null, "확인 부탁해"),
                "[사용자] " + displayBody.invoke(null, "확인 부탁해"));

        String stamp = "2026-12-17 01:21";
        java.util.Map<String, String> none = new java.util.HashMap<>();
        java.util.Map<String, String> twoRead = new java.util.HashMap<>();
        twoRead.put("Muse", stamp); twoRead.put("pickle", stamp);
        java.util.Map<String, String> allRead = new java.util.HashMap<>(twoRead);
        allRead.put("cola", stamp);
        checkEq("unread-owner-none", unread.invoke(null, "owner", none, stamp), 3);
        checkEq("unread-owner-two-read", unread.invoke(null, "owner", twoRead, stamp), 1);
        checkEq("unread-cola-sender", unread.invoke(null, "cola", none, stamp), 2);
        checkEq("unread-claude-all-read", unread.invoke(null, "Muse", allRead, stamp), 0);
        checkEq("unread-cue-old-sender", unread.invoke(null, "cue", none, stamp), 3);

        // 명단 프롬프트·호출 지점이 다섯으로 되돌아가지 않았는지 소스에서 확인.
        checkTrue("src-suggestion-sync", !readSource("SuggestionSync.java")
                .contains("@Muse @피클 @콜라 @Cue @클릭이"));
        checkTrue("src-builtin-knowledge", readSource("BuiltInKnowledge.java")
                .contains("서버 비서 Muse·피클 두 명에 이 휴대폰의 콜라를 더한 셋"));
        checkTrue("src-server-brain", readSource("ServerBrain.java")
                .contains("서버 비서 Muse·피클 두 명에 이 휴대폰의 콜라를 더한 셋"));
        String worker = readSource("MailboxWorker.java");
        checkTrue("src-mailbox-worker", !worker.contains("Muse·피클·Cue·클릭이")
                && !worker.contains("Muse·피클·콜라·Cue·클릭이 다섯"));
        checkTrue("src-mailbox-activity-photo", readSource("MailboxActivity.java")
                .contains("Muse·피클·콜라는 사진을 볼 수 없어요"));
        checkTrue("src-main-activity-photo", !readSource("MainActivity.java")
                .contains("@Muse @피클 @Cue @클릭이"));
        System.out.println("Gate163Mailbox total=" + total + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
