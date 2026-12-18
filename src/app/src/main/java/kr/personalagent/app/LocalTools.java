package kr.personalagent.app;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 165: 질문지 실패를 모델 운에 맡기지 않는 결정적 로컬 도구.
 * 계산·예약 시간 해석·취소 대상·순서 회상·여자친구 이름 추출·긴 답 판정을
 * 순수 함수로 분리해 하네스로 숫자를 낼 수 있게 한다(Android 의존 없음).
 */
final class LocalTools {
    private LocalTools() {}

    private static String compact(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s?!？.,~]+", "");
    }

    // ── 계산 ──────────────────────────────────────────────────────────
    /**
     * "123×456", "123 곱하기 456은 얼마야", "(3+4)*5 계산해줘"를 로컬로 정확히 계산한다.
     * 계산 질문이 아니면 null. 0으로 나누면 실패 문구를 돌려준다(지어내지 않음).
     */
    static String arithmeticAnswer(String text) {
        if (text == null) return null;
        String expr = extractExpression(text);
        if (expr == null) return null;
        try {
            double value = new ExprParser(expr).parse();
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                return "그 계산은 답이 하나로 정해지지 않아요, 승운님.";
            }
            return expr.replace("*", "×").replace("/", "÷")
                    + " = " + formatNumber(value) + "이에요, 승운님.";
        } catch (ArithmeticException e) {
            return "0으로는 나눌 수 없어요, 승운님.";
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String formatNumber(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        String s = String.format(Locale.US, "%.10f", value);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    private static String extractExpression(String text) {
        // 날짜·전화번호 모양은 계산식이 아니다(피클 프로브 오탐).
        if (Pattern.compile("\\d{4}-\\d{2}-\\d{2}").matcher(text).find()
                || Pattern.compile("\\d{2,4}-\\d{3,4}-\\d{4}").matcher(text).find()) {
            return null;
        }
        String t = text.replace(",", "").replace("\u2212", "-")
                .replace("곱하기", "*").replace("나누기", "/")
                .replace("더하기", "+").replace("빼기", "-")
                .replace("×", "*").replace("✕", "*").replace("x", "*")
                .replace("÷", "/");
        // 숫자·연산자·괄호·소수점으로만 이뤄진 가장 긴 덩어리를 식으로 본다.
        Matcher m = Pattern.compile("[-+(0-9][0-9+\\-*/(). ]*[0-9)]").matcher(t);
        String best = null;
        while (m.find()) {
            String candidate = m.group().replace(" ", "");
            if (candidate.matches(".*[+\\-*/].*")
                    && (best == null || candidate.length() > best.length())) {
                best = candidate;
            }
        }
        if (best == null) return null;
        String c = compact(text);
        boolean asksCalc = c.contains("계산") || c.contains("얼마") || c.contains("뭐야")
                || c.contains("뭔데") || c.contains("답") || text.contains("=")
                || text.contains("?") || c.length() <= best.length() + 4;
        return asksCalc ? best : null;
    }

    /** 사칙연산·괄호·단항 마이너스 재귀 하강 파서. */
    private static final class ExprParser {
        private final String s;
        private int pos;
        ExprParser(String s) { this.s = s; }
        double parse() {
            double v = expr();
            if (pos != s.length()) throw new IllegalArgumentException("trailing");
            return v;
        }
        private double expr() {
            double v = term();
            while (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                char op = s.charAt(pos++);
                double rhs = term();
                v = op == '+' ? v + rhs : v - rhs;
            }
            return v;
        }
        private double term() {
            double v = factor();
            while (pos < s.length() && (s.charAt(pos) == '*' || s.charAt(pos) == '/')) {
                char op = s.charAt(pos++);
                double rhs = factor();
                if (op == '/') {
                    if (rhs == 0) throw new ArithmeticException("div0");
                    v /= rhs;
                } else {
                    v *= rhs;
                }
            }
            return v;
        }
        private double factor() {
            if (pos >= s.length()) throw new IllegalArgumentException("eof");
            char ch = s.charAt(pos);
            if (ch == '-') { pos++; return -factor(); }
            if (ch == '+') { pos++; return factor(); }
            if (ch == '(') {
                pos++;
                double v = expr();
                if (pos >= s.length() || s.charAt(pos) != ')') {
                    throw new IllegalArgumentException("paren");
                }
                pos++;
                return v;
            }
            int start = pos;
            while (pos < s.length()
                    && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
            if (start == pos) throw new IllegalArgumentException("number");
            return Double.parseDouble(s.substring(start, pos));
        }
    }

    // ── 예약 시간 ─────────────────────────────────────────────────────
    /**
     * 예약 시각 해석. "내일 7시"는 오늘 7시가 아직 안 지났어도 내일이다
     * (164까지는 오늘로 잡혀 날짜가 어긋날 수 있었다).
     */
    static long parseScheduleMillis(String arg, long nowMillis) {
        if (arg == null) return -1L;
        arg = normalizeKoreanClock(arg);
        try {
            Matcher clock = Pattern
                    .compile("(오전|오후|아침|저녁|밤)?\\s*(\\d{1,2})\\s*시\\s*(\\d{1,2})?\\s*분?")
                    .matcher(arg);
            if (clock.find()) {
                int hour = Integer.parseInt(clock.group(2));
                int min = clock.group(3) == null ? 0 : Integer.parseInt(clock.group(3));
                if (hour > 23 || min > 59) return -1L;
                String period = clock.group(1);
                if (("오후".equals(period) || "저녁".equals(period) || "밤".equals(period))
                        && hour < 12) hour += 12;
                if ("오전".equals(period) && hour == 12) hour = 0;
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(nowMillis);
                cal.set(Calendar.HOUR_OF_DAY, hour);
                cal.set(Calendar.MINUTE, min);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                if (arg.contains("모레")) {
                    cal.add(Calendar.DAY_OF_YEAR, 2);
                } else if (arg.contains("내일")) {
                    cal.add(Calendar.DAY_OF_YEAR, 1);
                } else if (!arg.contains("오늘")
                        && cal.getTimeInMillis() <= nowMillis) {
                    cal.add(Calendar.DAY_OF_YEAR, 1);
                }
                if (arg.contains("평일")) {
                    while (cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY
                            || cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
                        cal.add(Calendar.DAY_OF_YEAR, 1);
                    }
                }
                return cal.getTimeInMillis() > nowMillis ? cal.getTimeInMillis() : -1L;
            }
            Matcher every = Pattern.compile("(\\d+)\\s*(시간|분)마다").matcher(arg);
            if (every.find()) {
                long unit = "시간".equals(every.group(2)) ? 3600000L : 60000L;
                return nowMillis + Long.parseLong(every.group(1)) * unit;
            }
            Matcher m = Pattern.compile("(\\d+)\\s*시간\\s*(뒤|후)").matcher(arg);
            if (m.find()) return nowMillis + Long.parseLong(m.group(1)) * 3600000L;
            m = Pattern.compile("(\\d+)\\s*분\\s*(뒤|후)").matcher(arg);
            if (m.find()) return nowMillis + Long.parseLong(m.group(1)) * 60000L;
            m = Pattern.compile("(\\d+)\\s*시간").matcher(arg);
            if (m.find() && (arg.contains("뒤") || arg.contains("후") || arg.contains("|"))) {
                return nowMillis + Long.parseLong(m.group(1)) * 3600000L;
            }
            m = Pattern.compile("(\\d+)\\s*분").matcher(arg);
            if (m.find() && (arg.contains("뒤") || arg.contains("후") || arg.contains("|"))) {
                return nowMillis + Long.parseLong(m.group(1)) * 60000L;
            }
        } catch (Exception ignored) {}
        return -1L;
    }

    /** "일곱 시 반" 같은 한글 수사·반을 숫자로 바꾼다(피클 처방). */
    private static String normalizeKoreanClock(String arg) {
        String[][] hours = {{"열두", "12"}, {"열한", "11"}, {"열", "10"}, {"아홉", "9"},
                {"여덟", "8"}, {"일곱", "7"}, {"여섯", "6"}, {"다섯", "5"}, {"네", "4"},
                {"세", "3"}, {"두", "2"}, {"한", "1"}};
        String out = arg;
        for (String[] h : hours) {
            out = out.replaceAll(h[0] + "\\s*시", h[1] + "시");
        }
        out = out.replaceAll("(\\d{1,2})\\s*시\\s*반", "$1시 30분");
        return out;
    }

    /** 알람·예약 등록 지시인지. 목록·취소·수정·능력 질문은 등록이 아니다. */
    static boolean isAlarmRequest(String text, long nowMillis) {
        if (text == null) return false;
        String c = compact(text);
        if (c.contains("목록") || c.contains("취소") || c.contains("지워")
                || c.contains("삭제") || c.contains("수정") || c.contains("바꿔")
                || c.contains("할수있") || c.contains("가능하") || c.contains("어떻게")
                || c.contains("방법")) {
            return false;
        }
        boolean intent = c.contains("알람") || c.contains("예약") || c.contains("깨워")
                || c.contains("알려줘") || c.contains("맞춰줘") || c.contains("걸어줘")
                || c.contains("등록해") || c.contains("매일") || c.contains("평일")
                || c.contains("브리핑") || c.contains("루틴");
        return intent && parseScheduleMillis(text, nowMillis) > 0;
    }

    // ── 취소 대상 ─────────────────────────────────────────────────────
    /**
     * 취소할 예약 id. "N번"이 있으면 그 번호, 없으면 방금/최근/그거 맥락으로
     * 가장 최근에 만든 예약(latestTaskId)을 고른다. 없으면 -1.
     */
    static long resolveCancelTaskId(String arg, long latestTaskId) {
        return resolveCancelTaskId(arg, latestTaskId, null, System.currentTimeMillis());
    }

    /**
     * 시간·날짜가 지정된 취소는 예약 목록의 run_at과 맞춰 고른다(피클 처방).
     * tasks 원소는 AgentDb.listTasks() 형식 {id,title,body,status,run_at}.
     * 시간 지정이 있는데 맞는 예약이 없으면 -1(엉뚱한 최신 예약을 지우지 않음).
     */
    static long resolveCancelTaskId(String arg, long latestTaskId,
                                    List<String[]> tasks, long nowMillis) {
        if (arg != null) {
            Matcher numbered = Pattern.compile("(\\d+)\\s*번").matcher(arg);
            if (numbered.find()) return Long.parseLong(numbered.group(1));
            String normalized = normalizeKoreanClock(arg);
            Matcher clock = Pattern.compile("(오전|오후|아침|저녁|밤)?\\s*(\\d{1,2})\\s*시\\s*(\\d{1,2})?\\s*분?")
                    .matcher(normalized);
            boolean hasClock = clock.find();
            boolean hasDay = normalized.contains("내일") || normalized.contains("모레")
                    || normalized.contains("오늘");
            if ((hasClock || hasDay) && tasks != null && !tasks.isEmpty()) {
                int hour = -1, min = -1;
                if (hasClock) {
                    hour = Integer.parseInt(clock.group(2));
                    min = clock.group(3) == null ? 0 : Integer.parseInt(clock.group(3));
                    String period = clock.group(1);
                    if (("오후".equals(period) || "저녁".equals(period) || "밤".equals(period))
                            && hour < 12) hour += 12;
                    if ("오전".equals(period) && hour == 12) hour = 0;
                }
                Calendar day = Calendar.getInstance();
                day.setTimeInMillis(nowMillis);
                if (normalized.contains("모레")) day.add(Calendar.DAY_OF_YEAR, 2);
                else if (normalized.contains("내일")) day.add(Calendar.DAY_OF_YEAR, 1);
                long matched = -1L;
                int matches = 0;
                for (String[] task : tasks) {
                    try {
                        Calendar run = Calendar.getInstance();
                        run.setTimeInMillis(Long.parseLong(task[4]));
                        boolean timeOk = !hasClock
                                || (run.get(Calendar.HOUR_OF_DAY) == hour
                                    && run.get(Calendar.MINUTE) == min);
                        boolean dayOk = !hasDay
                                || (run.get(Calendar.YEAR) == day.get(Calendar.YEAR)
                                    && run.get(Calendar.DAY_OF_YEAR)
                                       == day.get(Calendar.DAY_OF_YEAR));
                        if (timeOk && dayOk) {
                            matches++;
                            matched = Long.parseLong(task[0]);
                        }
                    } catch (Exception ignored) {}
                }
                if (matches == 1) return matched;
                if (matches > 1) {
                    // 같은 시각이 여럿이면 방금/최근 맥락일 때만 최신을 고른다.
                    String c = compact(arg);
                    if (c.contains("방금") || c.contains("최근") || c.contains("마지막")) {
                        return latestTaskId;
                    }
                    return -1L;
                }
                return -1L;
            }
        }
        return latestTaskId;
    }

    // ── 순서 회상 ─────────────────────────────────────────────────────
    static boolean isRecallQuestion(String text) {
        if (text == null) return false;
        String c = compact(text);
        return (c.contains("순서") && (c.contains("말") || c.contains("얘기") || c.contains("대화")))
                || c.contains("뭐라고했") || c.contains("뭐라했")
                || c.contains("아까뭐") || c.contains("방금뭐")
                || c.contains("무슨말했") || c.contains("무슨얘기했");
    }

    /**
     * 최근 대화 실제 발언만 순서대로 돌려준다. 마지막 줄이 지금 질문이면 뺀다.
     * 기록이 없으면 없다고 말한다(환각 금지).
     */
    static String recallAnswer(List<String> recentMessages, String currentQuestion) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (recentMessages != null) {
            for (String line : recentMessages) {
                if (line == null || line.trim().isEmpty()) continue;
                lines.add(line.trim());
            }
        }
        if (!lines.isEmpty() && currentQuestion != null) {
            String last = lines.get(lines.size() - 1);
            String body = last.contains(":") ? last.substring(last.indexOf(':') + 1).trim() : last;
            if (body.equals(currentQuestion.trim())) lines.remove(lines.size() - 1);
        }
        if (lines.isEmpty()) {
            return "최근 대화 기록에서 찾을 수 없어요, 승운님. 지어내지 않을게요.";
        }
        int from = Math.max(0, lines.size() - 6);
        StringBuilder sb = new StringBuilder("최근 대화 순서예요, 승운님.\n");
        for (int i = from; i < lines.size(); i++) {
            sb.append(i - from + 1).append(". ").append(lines.get(i)).append("\n");
        }
        return sb.toString().trim();
    }

    // ── 여자친구 이름 ─────────────────────────────────────────────────
    static boolean isGirlfriendNameQuestion(String text) {
        if (text == null) return false;
        String c = compact(text);
        boolean who = c.contains("여자친구") || c.contains("여친")
                || c.contains("공주") || c.contains("그녀");
        boolean asks = c.contains("이름") || c.contains("누구") || c.contains("기억");
        return who && asks;
    }

    /**
     * 기억 목록에서 여자친구 이름을 뽑는다. 폰 안 기억만 쓰고,
     * 못 찾으면 null(호출 쪽이 없다고 정직하게 답한다).
     */
    static String girlfriendNameFromMemories(List<String> memories) {
        if (memories == null) return null;
        // 이름 신호가 있는 형태만 받는다. "여자친구는 항상 예뻐"의 항상/매일을
        // 이름으로 오인하지 않고, "…테스트야"의 야를 이름에 붙이지 않는다(피클 프로브).
        Pattern[] patterns = {
                Pattern.compile("여자친구(?:의?\\s*이름)(?:은|는|이|가)?\\s*[:：]?\\s*([가-힣]{2,4}?)(?:이야|야|이다|입니다|이에요|예요|님)?(?:\\.|,|\\s|$)"),
                Pattern.compile("여친(?:의?\\s*이름)(?:은|는|이|가)?\\s*[:：]?\\s*([가-힣]{2,4}?)(?:이야|야|이다|입니다|이에요|예요|님)?(?:\\.|,|\\s|$)"),
                Pattern.compile("([가-힣]{2,4}?)(?:은|는|이|가)\\s*(?:내\\s*)?여자친구"),
                // 185: 문구 형태가 달라도 찾게 일반 패턴을 넓힌다(정보 주입 아님).
                Pattern.compile("여자친구\\s*(?:이름)?\\s*[:：]\\s*([가-힣]{2,4})"),
                Pattern.compile("([가-힣]{2,4})\\s*공주(?:님)?(?:에게|한테|의|를|가|는|$)"),
                Pattern.compile("내\\s*공주\\s*(?:이름은|이름이)?\\s*([가-힣]{2,4})"),
                Pattern.compile("여자친구(?:는|가)?\\s+([가-힣]{2,4})(?:이야|야|이다|입니다|이에요|예요)"),
        };
        java.util.Set<String> stop = new java.util.HashSet<>(java.util.Arrays.asList(
                "이름", "누구", "기억", "승운", "콜라", "공주", "사랑", "사람",
                "항상", "매일", "아침", "운동", "예뻐", "오늘", "내일"));
        for (String memory : memories) {
            if (memory == null) continue;
            for (Pattern p : patterns) {
                Matcher m = p.matcher(memory);
                if (m.find()) {
                    String name = m.group(1);
                    if (name != null && !stop.contains(name)) return name;
                }
            }
        }
        return null;
    }

    // ── 긴 답 ─────────────────────────────────────────────────────────
    static boolean wantsLongAnswer(String text) {
        if (text == null) return false;
        String c = compact(text);
        String[] marks = {"길게", "자세히", "상세히", "설명해", "설명해줘", "문장", "줄로",
                "이어서", "계속해", "전부말", "다말해", "풀어서"};
        for (String mark : marks) if (c.contains(mark)) return true;
        return false;
    }

    /** 끊긴 답을 마지막 문장부호 뒤에서 자르고 …를 붙인다(피클 처방). */
    static String trimToLastSentence(String text) {
        if (text == null) return "";
        String t = text.trim();
        int cut = -1;
        String[] endings = {".", "!", "?", "요.", "다.", "죠.", "까.", "네."};
        for (String ending : endings) {
            int idx = t.lastIndexOf(ending);
            if (idx >= 0) cut = Math.max(cut, idx + ending.length());
        }
        if (cut <= 0 || cut >= t.length()) return t;
        return t.substring(0, cut).trim() + " …";
    }

    /** 문장 중간에서 끊긴 답인지. 조사·연결어미·쉼표로 끝나면 끊김으로 본다. */
    static boolean looksTruncated(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.length() < 20) return false;
        char last = t.charAt(t.length() - 1);
        if (last == '.' || last == '!' || last == '?' || last == '…' || last == '"'
                || last == ')' || last == '요' || last == '다' || last == '죠'
                || last == '까' || last == '네' || last == '군') {
            return false;
        }
        String[] tails = {"은", "는", "이", "가", "을", "를", "에", "에서", "으로", "로",
                "와", "과", "도", "하고", "하며", "면서", "지만", "는데", "니까", "아서",
                "어서", "여서", "거나", "든지", "라서", "이고", "이며", ",", "、"};
        for (String tail : tails) if (t.endsWith(tail)) return true;
        return false;
    }
}
