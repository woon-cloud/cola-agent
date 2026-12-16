package kr.personalagent.app;
import java.nio.file.*;
import java.util.*;
/** 165: Kanana 제거+Qwen3.5-4B 작은두뇌 기본, 질문지 실패 앱 쪽 수정.
 *  Synthetic/code checks only; not generation quality, not device proof. */
public class Gate165Harness {
    static int fail=0,total=0;
    static void check(String n,boolean ok){total++;System.out.println(n+" "+(ok?"OK":"FAIL"));if(!ok)fail++;}
    public static void main(String[] a) throws Exception {
        // ④ 계산 로컬 도구
        check("calc 123x456=56088", "123×456 = 56088이에요, 승운님.".equals(LocalTools.arithmeticAnswer("123×456은 얼마야?")));
        check("calc korean mul", LocalTools.arithmeticAnswer("123 곱하기 456 계산해줘").contains("56088"));
        check("calc paren", LocalTools.arithmeticAnswer("(3+4)*5 계산해줘").contains("= 35"));
        check("calc div", LocalTools.arithmeticAnswer("10 나누기 4 얼마야").contains("= 2.5"));
        check("calc div0 honest", LocalTools.arithmeticAnswer("10/0 계산해줘").contains("나눌 수 없어요"));
        check("calc non-question null", LocalTools.arithmeticAnswer("내일 7시에 알람 맞춰줘")==null);
        // ② 알람 시간 해석: 내일은 오늘 7시가 안 지났어도 내일
        Calendar cal=Calendar.getInstance(); cal.set(2026,11,17,6,0,0); cal.set(Calendar.MILLISECOND,0);
        long now=cal.getTimeInMillis();
        long tomorrow7=LocalTools.parseScheduleMillis("내일 7시에 알람 맞춰줘",now);
        Calendar t=Calendar.getInstance(); t.setTimeInMillis(tomorrow7);
        check("alarm tomorrow 7am date", t.get(Calendar.DAY_OF_MONTH)==18 && t.get(Calendar.HOUR_OF_DAY)==7);
        long today7=LocalTools.parseScheduleMillis("오늘 7시에 알람 맞춰줘",now);
        t.setTimeInMillis(today7);
        check("alarm today 7am date", t.get(Calendar.DAY_OF_MONTH)==17 && t.get(Calendar.HOUR_OF_DAY)==7);
        check("alarm request detected", LocalTools.isAlarmRequest("내일 7시에 알람 맞춰줘",now));
        check("alarm request wake", LocalTools.isAlarmRequest("내일 오전 7시에 깨워줘",now));
        check("alarm list not register", !LocalTools.isAlarmRequest("예약 목록 보여줘",now));
        check("alarm cancel not register", !LocalTools.isAlarmRequest("방금 예약 취소해줘",now));
        check("alarm 30min tool arg", LocalTools.parseScheduleMillis("30분 뒤|물 마시기",now)==now+1800000L);
        check("alarm bare tool arg", LocalTools.parseScheduleMillis("30분|물 마시기",now)==now+1800000L);
        // ③ 취소 맥락
        check("cancel latest context", LocalTools.resolveCancelTaskId("방금 예약한 거 취소해줘",42)==42);
        check("cancel numbered", LocalTools.resolveCancelTaskId("예약 7번 취소해줘",42)==7);
        check("cancel none", LocalTools.resolveCancelTaskId("그거 취소해줘",-1)==-1);
        // ⑤ 순서 회상: 실제 발언만
        List<String> recent=Arrays.asList("사용자: 첫째 말","콜라: 둘째 답","사용자: 아까 뭐라고 했는지 순서대로 말해줘");
        String recall=LocalTools.recallAnswer(recent,"아까 뭐라고 했는지 순서대로 말해줘");
        check("recall actual lines", recall.contains("1. 사용자: 첫째 말")&&recall.contains("2. 콜라: 둘째 답"));
        check("recall drops question", !recall.contains("순서대로 말해줘"));
        check("recall empty honest", LocalTools.recallAnswer(new ArrayList<>(),"순서대로 말해줘").contains("지어내지"));
        check("recall question detected", LocalTools.isRecallQuestion("아까 뭐라고 했는지 순서대로 말해줘"));
        // ⑥ 여자친구 이름: 기억에서만 추출(시험용 가짜 이름 사용, 실명 아님)
        check("gf question detected", LocalTools.isGirlfriendNameQuestion("여자친구 이름 기억해?"));
        check("gf name from memory", "테스트".equals(LocalTools.girlfriendNameFromMemories(
            Arrays.asList("여자친구 이름은 테스트이다"))));
        check("gf name reverse pattern", "테스트".equals(LocalTools.girlfriendNameFromMemories(
            Arrays.asList("테스트는 내 여자친구다"))));
        check("gf name missing null", LocalTools.girlfriendNameFromMemories(
            Arrays.asList("블로그 수익화 금지"))==null);
        // ① 긴 답
        check("long answer detected", LocalTools.wantsLongAnswer("길게 자세히 설명해줘"));
        check("truncated tail particle", LocalTools.looksTruncated("이것은 충분히 긴 답변이고 마지막이 조사에서 끊긴 상태로 끝나는 문장이고"));
        check("not truncated polite end", !LocalTools.looksTruncated("이것은 충분히 긴 답변이고 마지막이 정중하게 끝나는 문장이에요"));
        check("not truncated period", !LocalTools.looksTruncated("이것은 충분히 긴 답변이고 마침표로 끝나는 문장입니다."));
        // ① Kanana 잔재: 소스 검사(사용자 노출 문구·상수·시험 플래그)
        String base=a.length>0?a[0]:"src";
        StringBuilder all=new StringBuilder();
        try (java.util.stream.Stream<Path> walk=Files.walk(Paths.get(base))) {
            for (Path pth:(Iterable<Path>)walk.filter(pth->pth.toString().endsWith(".java"))::iterator) {
                all.append(Files.readString(pth)).append("\n");
            }
        }
        String src=all.toString();
        check("no Powered by Kanana", !src.contains("Powered by Kanana"));
        check("no KANANA constants", !src.contains("KANANA_URL")&&!src.contains("readyKanana"));
        check("no qwen4 trial flag use", !src.contains("qwen4Trial(")&&!src.contains("setQwen4Trial"));
        check("qwen4 default label", src.contains("작은두뇌 Qwen3.5-4B 사용 중"));
        check("kanana sweep 165", src.contains("engine_sweep_165_done")&&src.contains("brain_kanana.gguf"));
        check("alarm verified before done", src.contains("알람 등록이 확인되지 않아 완료라고 말하지 않을게요"));
        check("long token 384", src.contains("wantsLongAnswer(userText) ? 384"));
        // 피클 처방 추가 케이스
        long korean7=LocalTools.parseScheduleMillis("내일 일곱 시에 알람 맞춰줘",now);
        t.setTimeInMillis(korean7);
        check("alarm korean hour", t.get(Calendar.DAY_OF_MONTH)==18&&t.get(Calendar.HOUR_OF_DAY)==7);
        long half7=LocalTools.parseScheduleMillis("내일 7시 반에 깨워줘",now);
        t.setTimeInMillis(half7);
        check("alarm half hour", t.get(Calendar.HOUR_OF_DAY)==7&&t.get(Calendar.MINUTE)==30);
        check("calc precedence", LocalTools.arithmeticAnswer("2+3*4 계산해줘").contains("= 14"));
        check("calc tool registered", src.contains("\"계산\"")&&src.contains("계산(식)"));
        check("owner memory filter", src.contains("searchOwnerMemories")&&src.contains("mailbox:%"));
        check("false completion guard", src.contains("alarmToolSucceeded"));
        check("alarm cancel not work cancel", src.contains("c.contains(\"리마인더\")")&&src.contains("c.contains(\"알림\")"));
        // 피클 차단 결함 5건 회귀 케이스
        check("calc date rejected", LocalTools.arithmeticAnswer("오늘 2026-12-17 날짜 맞아?")==null);
        check("calc phone rejected", LocalTools.arithmeticAnswer("010-1234-5678 계산해줘")==null);
        check("calc negative", LocalTools.arithmeticAnswer("-5+3 얼마야").contains("= -2"));
        check("calc unicode minus", LocalTools.arithmeticAnswer("\u22125+3 얼마야").contains("= -2"));
        check("gf ya tail stripped", "테스트".equals(LocalTools.girlfriendNameFromMemories(
            Arrays.asList("여자친구 이름은 테스트야"))));
        check("gf adverb not name", LocalTools.girlfriendNameFromMemories(
            Arrays.asList("여자친구는 항상 예뻐"))==null);
        check("gf daily not name", LocalTools.girlfriendNameFromMemories(
            Arrays.asList("여자친구는 매일 아침 운동해"))==null);
        Calendar runCal=Calendar.getInstance(); runCal.set(2026,11,18,7,0,0); runCal.set(Calendar.MILLISECOND,0);
        Calendar runCal2=Calendar.getInstance(); runCal2.set(2026,11,18,9,0,0); runCal2.set(Calendar.MILLISECOND,0);
        List<String[]> tasks=Arrays.asList(
            new String[]{"11","아침 알람","","scheduled",String.valueOf(runCal.getTimeInMillis())},
            new String[]{"12","회의","","scheduled",String.valueOf(runCal2.getTimeInMillis())});
        check("cancel time match", LocalTools.resolveCancelTaskId("내일 7시 알람 취소해줘",12,tasks,now)==11);
        check("cancel time no match", LocalTools.resolveCancelTaskId("내일 8시 알람 취소해줘",12,tasks,now)==-1);
        check("trim last sentence", LocalTools.trimToLastSentence("첫 문장이에요. 둘째는 중간에서 끊긴 상태로 그").equals("첫 문장이에요. …"));
        check("alarm howto not register", !LocalTools.isAlarmRequest("내일 7시 알람 맞추는 방법 알려줘",now));
        check("known tools calc both", src.split("KNOWN_TOOLS")[1].contains("\"계산\"")
            && src.split("KNOWN_TOOLS")[2].contains("\"계산\""));
        check("finish reason recorded", src.contains("lastFinishReason")&&src.contains("getFinishReason")
            &&src.contains("MAX_TOKENS")&&src.contains("completeWithStats"));
        System.out.println("Gate165 total="+total+" fail="+fail);
        if(fail>0) System.exit(1);
    }
}
