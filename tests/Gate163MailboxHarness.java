import java.lang.reflect.Method;

/** 비서 단톡방: 말풍선마다 작성자 이름이 붙는지(판정+표시 이름) 검증. */
public class Gate163MailboxHarness {
    static int total = 0, fail = 0;
    static Method classify, label;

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
        System.out.println("Gate163Mailbox total=" + total + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
