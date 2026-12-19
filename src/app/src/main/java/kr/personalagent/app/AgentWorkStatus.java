package kr.personalagent.app;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

/**
 * GPT·Muse·Pepsi 업무 상태 판정(순수 로직, Android 의존 없음).
 *
 * 판정 원칙:
 * - 예약 등록, 열린 PR, 최근 댓글만으로는 '업무 진행 중'으로 보지 않는다.
 * - 본인이 남긴 상태 기록 헤더(첫 줄 서명 + [업무상태:진행중] 등)만 실행 증거로 쓴다.
 *   표기법을 설명하거나 과거 상태를 인용한 글, 본문 중간 언급은 증거가 아니다.
 * - 본문 서명은 공유 GitHub 계정에서 쓰는 협업 표기이지 별도 인증이 아니다.
 * - 206: 진행중 기록이 30분을 넘겨도 진행 사실을 지우거나 대기로 강등하지
 *   않고 오래된 진행으로 표시한다(GPT 댓글 7859534224 동의). 완료·오류·
 *   오프라인 증거는 24시간까지만 담당자 상태로 표시하고 그 뒤는 미확인이다.
 * - 206: 상태는 담당자별·요청 ID별로 분리한다. 같은 항목에서 두 담당자가
 *   각각 진행중이어도 서로 덮지 않으며, 항목 건수와 담당자 작업 수는
 *   별도로 센다. 업무 시작 요청대기는 GPT·Muse 각각이 그 요청 ID를
 *   명시한 상태 기록을 남길 때만 자기 몫이 풀리고, 무관한 댓글·다른
 *   업무 기록으로는 풀리지 않는다.
 * - 실제 기록의 '검토대기'와 "[이름 | 업무상태: 검토대기]" 단일 대괄호
 *   형식은 대기 상태로 정규화한다. 앞으로의 고정 규격은 "이름 | [업무상태:값]"이다.
 * - 최초 실제 기록 "[업무상태:진행 중] Muse | 제목"(댓글 7840295364)은
 *   상태가 앞에 오는 호환 형식으로, 첫 줄이 정확히 그 문법일 때만 담당자를
 *   인정한다. 인용·코드 블록·둘째 줄·설명 글 속 같은 문구는 증거가 아니다.
 *   "[GPT·Sol → Muse]"(댓글 7840328160)는 명시 상태가 없어 작성자 표시만
 *   호환하고 상태는 미확인으로 유지한다(DevCollabSync.classifyAuthor).
 * - GPT-API·COLA-FREE·COLA-WATCHDOG(-ERROR)·COLA-SUP-FREE·
 *   COLA-OPS-RESERVED/HALT/MONTH-CAP 영수증·marker는 자동 점검·호출·예약 기록일 뿐
 *   GPT·Muse·Pepsi 대화 실행 상태가 아니므로 증거로 쓰지 않는다. 공식 bot
 *   영수증 분류는 실제 login과 정확한 marker 형태를 함께 확인하는 별도
 *   receipt boolean({@link #isOfficialBotReceipt(String, String)})으로만
 *   구별한다. 원장별 실제 문법은 서로 다르다(main 워크플로 기준):
 *   RESERVED는 정확히 40자리 소문자 SHA, HALT는 숫자 GITHUB_RUN_ID,
 *   MONTH-CAP은 YYYY-MM이다. COLA-CHAT-HEARTBEAT:v1은 watchdog이 읽는
 *   공유 계정의 자체 보고일 뿐 공식 bot 영수증이 아니며, 어떤 상태도
 *   인증하지 않는다. 생산 경로가 없는 bot 타임스탬프 토큰 형식도
 *   공식 판정에서 제외한다. classifyAuthor가 돌려주는 "github"와 authorLabel 표기만으로는
 *   공식 영수증인지 구별하지 못하며, 공식 판정이 표시/상태 인증을 뜻하지
 *   않는다. 공식 bot 영수증 여부와 개발자 공유 계정 서명(GPT |·Muse | 등)은
 *   모두 인증된 모델 신원이 아니다.
 * - 같은 created_at 초의 기록은 댓글 id가 큰 쪽을 택한다(tie-break).
 * - 증거가 없거나 시각을 믿을 수 없으면 회색 ? 상태 미확인이다.
 *   휴대폰의 연결 실패만으로 상대가 오프라인이라고 단정하지 않는다.
 */
public final class AgentWorkStatus {
    public static final int RUNNING = 0;
    public static final int WAITING = 1;
    public static final int DONE = 2;
    public static final int ERROR = 3;
    public static final int UNKNOWN = 4;
    public static final int OFFLINE = 5;

    static final long ACTIVE_FRESH_MS = 30L * 60L * 1000L;
    static final long RESULT_FRESH_MS = 24L * 60L * 60L * 1000L;
    static final long FUTURE_SKEW_MS = 5L * 60L * 1000L;

    public static final String[] AGENTS = {"gpt", "Muse", "pepsi"};

    /** 206: 업무 시작 요청을 각각 인지·착수해야 하는 담당자. */
    public static final String[] REQUEST_AGENTS = {"gpt", "Muse"};

    /** 206: 같은 항목에서 이 시간 안에 겹친 업무 시작 요청은 한 묶음이다. */
    static final long REQUEST_GROUP_WINDOW_MS = 10L * 60L * 1000L;

    private AgentWorkStatus() {}

    /** 명시 상태 표기 한 건. atMs는 표기가 남겨진 시각(epoch ms).
     *  id는 댓글 id로, 같은 created_at 초에 두 기록이 겹칠 때의 tie-break다. */
    public static final class Evidence {
        public final String agent;
        public final int state;
        public final long atMs;
        public final long id;
        public Evidence(String agent, int state, long atMs) {
            this(agent, state, atMs, 0);
        }
        public Evidence(String agent, int state, long atMs, long id) {
            this.agent = agent == null ? "" : agent;
            this.state = state;
            this.atMs = atMs;
            this.id = id;
        }
    }

    public static final class Result {
        public final String agent;
        public final int state;
        public final long evidenceAtMs; // 0이면 증거 없음
        /** 206: 진행중 기록이 30분을 넘긴 오래된 진행인가. */
        public final boolean stale;
        Result(String agent, int state, long evidenceAtMs) {
            this(agent, state, evidenceAtMs, false);
        }
        Result(String agent, int state, long evidenceAtMs, boolean stale) {
            this.agent = agent;
            this.state = state;
            this.evidenceAtMs = evidenceAtMs;
            this.stale = stale;
        }
    }

    // 상태 기록 헤더: 첫 비어 있지 않은 줄이 [서명] [업무상태:값] (작업명) 형태여야 한다.
    // 서명은 [GPT]·[Muse]·[펩시]·[Pepsi] 또는 GPT |·Muse |·펩시 |·Pepsi | 중 하나다.
    private static final java.util.regex.Pattern STATUS_RECORD =
            java.util.regex.Pattern.compile(
                    "^(?:\\*{0,2}(?:\\[(GPT|Muse|펩시|Pepsi)\\]|(GPT|Muse|펩시|Pepsi)\\s*\\|)\\s*)?"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*([^\\]]{1,16})\\]"
                    + "\\*{0,2}(?:\\s+.*)?$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    // 실제 협업 기록에 이미 쓰인 단일 대괄호 형식 호환:
    // "[Muse | 업무상태: 검토대기]" 처럼 서명과 상태가 한 대괄호 안에 있다.
    // 앞으로의 고정 규격은 "이름 | [업무상태:값]"이며, 이 형식은 기존 기록을
    // 미확인으로 버리지 않기 위한 호환 경로다. 첫 줄 전체가 이 형태일 때만 인정한다.
    private static final java.util.regex.Pattern STATUS_RECORD_BRACKET_PIPE =
            java.util.regex.Pattern.compile(
                    "^\\*{0,2}\\[(GPT|Muse|펩시|Pepsi)\\s*\\|\\s*"
                    + "(?:업무상태|workstatus)\\s*:\\s*([^\\]]{1,16})\\]"
                    + "\\*{0,2}(?:\\s+.*)?$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    // 최초 실제 협업 기록 호환: "[업무상태:진행 중] Muse | 제목"처럼
    // 상태가 서명보다 앞에 온다(댓글 7840295364). 첫 줄 전체가 정확히
    // "[업무상태:값] 이름 | 제목" 문법일 때만 담당자를 인정한다.
    // 파이프·제목이 없거나 인용·설명 글 속에 있으면 담당자를 인정하지 않는다.
    private static final java.util.regex.Pattern STATUS_RECORD_STATE_FIRST =
            java.util.regex.Pattern.compile(
                    "^\\[(?:업무상태|workstatus): ?([^\\]]{1,16})\\] "
                    + "(GPT|Muse|펩시|Pepsi) \\| \\S.*$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    private static String firstLine(String body) {
        if (body == null) return "";
        for (String line : body.split("\\R", -1)) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    /**
     * 상태 기록 헤더만 읽는다. 예: "[Muse] [업무상태:진행중] PR #11 보완"
     * 표기법 설명·인용(> …)·코드 블록·본문 중간 언급·둘째 줄 이후 표기는 -1이다.
     * 글 종류 제한(댓글만)은 호출 쪽(DevCollabSync.agentStatuses)에서 건다.
     */
    /**
     * 영수증처럼 보이는 헤더인가. GPT-API·COLA-FREE(유료/무료 호출 기록),
     * COLA-WATCHDOG(-ERROR)·COLA-SUP-FREE(자동 점검 기록),
     * COLA-OPS-RESERVED/HALT/MONTH-CAP(예약·중단·월 상한 기록),
     * COLA-CHAT-HEARTBEAT(공유 계정 자체 보고)는
     * 어느 담당자의 대화 실행 상태도 아니므로, 접두사만 맞아도 상태 증거에서는
     * 제외한다. 다만 이것만으로
     * 작성자를 GitHub bot으로 덮지는 않는다. 일반 사람이 "GPT-API ..."로
     * 질문을 시작할 수 있기 때문이다. 공식 bot 영수증 분류는
     * {@link #isOfficialBotReceipt(String, String)}가 맡는다.
     */
    public static boolean isReceiptHeader(String body) {
        String line = firstLine(body).replace("*", "").replace("#", "").trim()
                .toLowerCase(Locale.ROOT);
        return line.startsWith("gpt-api") || line.startsWith("[gpt-api")
                || line.startsWith("cola-free") || line.startsWith("[cola-free")
                || line.startsWith("cola-watchdog") || line.startsWith("[cola-watchdog")
                || line.startsWith("cola-sup-free") || line.startsWith("[cola-sup-free")
                || line.startsWith("cola-ops-") || line.startsWith("[cola-ops-")
                || line.startsWith("cola-chat-heartbeat")
                || line.startsWith("[cola-chat-heartbeat");
    }

    // 공식 bot 영수증의 정확한 marker 형태. 접두사만으로는 부족하고,
    // 상태값·번호·해시까지 실제 자동화 기록 형태를 갖춰야 한다.
    private static final java.util.regex.Pattern OFFICIAL_RECEIPT_MARKER =
            java.util.regex.Pattern.compile(
                    "^(?:"
                    // GPT-API | [업무상태:완료] … / [GPT-API] [업무상태:완료] …
                    + "(?:GPT-API\\s*\\||\\[GPT-API\\])\\s*"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*"
                    + "(?:진행중|대기중|검토\s*대기|완료|오류|실패|오프라인)\\]"
                    + "(?:\\s+.*)?"
                    // COLA-FREE | [업무상태:…] … / [COLA-FREE] [업무상태:…] …
                    + "|(?:COLA-FREE\\s*\\||\\[COLA-FREE\\])\\s*"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*"
                    + "(?:진행중|대기중|검토\s*대기|완료|오류|실패|오프라인)\\]"
                    + "(?:\\s+.*)?"
                    // COLA-FREE-RESULT:<PR번호>:<40자리 해시>:<결과종류>
                    + "|COLA-FREE-RESULT:\\d+:(?-i:[0-9a-f]{40}):[A-Za-z0-9_-]+"
                    // COLA-WATCHDOG[-TEST]:<24자리 소문자 digest> 자동 점검 영수증
                    // (watchdog의 sha256 hexdigest 앞 24자)
                    + "|COLA-WATCHDOG(?:-TEST)?:(?-i:[0-9a-f]{24})"
                    // COLA-WATCHDOG-ERROR:<실행번호> 실제 #2 자동 점검 오류 영수증
                    + "|COLA-WATCHDOG-ERROR:\\d+"
                    // 실제 원장별 문법(main cola-continuity-supervisor.yml):
                    // RESERVED:<정확히 40자리 소문자 SHA> 예약 기록
                    + "|COLA-OPS-RESERVED:(?-i:[0-9a-f]{40})"
                    // HALT:<숫자 GITHUB_RUN_ID> 중단 기록(SHA 형식은 가짜)
                    + "|COLA-OPS-HALT:\\d+"
                    // MONTH-CAP:<YYYY-MM> 월 상한 기록
                    + "|COLA-OPS-MONTH-CAP:\\d{4}-(?:0[1-9]|1[0-2])"
                    // COLA-CHAT-HEARTBEAT:v1은 공유 계정 자체 보고라 공식
                    // bot 영수증이 아니다. 생산 경로 없는 bot 타임스탬프
                    // 토큰 형식도 여기에 넣지 않는다.
                    + "|(?:COLA-WATCHDOG\\s*\\||\\[COLA-WATCHDOG\\])\\s*"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*"
                    + "(?:진행중|대기중|검토\s*대기|완료|오류|실패|오프라인)\\]"
                    + "(?:\\s+.*)?"
                    // COLA-SUP-FREE:<PR번호>:<40자리 해시> 무료 자동 점검 영수증
                    + "|COLA-SUP-FREE:\\d+:(?-i:[0-9a-f]{40})"
                    + "|(?:COLA-SUP-FREE\\s*\\||\\[COLA-SUP-FREE\\])\\s*"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*"
                    + "(?:진행중|대기중|검토\s*대기|완료|오류|실패|오프라인)\\]"
                    + "(?:\\s+.*)?"
                    + ")$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * 공식 GitHub Actions bot 영수증인가를 가리는 별도 receipt boolean이다.
     * 실제 login이 {@code github-actions[bot]}이고 첫 줄이 정확한 marker
     * 형태일 때만 참이다. 같은 marker 형태라도 사람이 공유 계정으로 쓴 글,
     * bot이라도 marker 형태가 아닌 일반 글은 공식 영수증으로 분류하지 않는다.
     *
     * <p>DevCollabSync.classifyAuthor는 공식 영수증과 영수증 접두사로 시작하는
     * 일반 글 모두에 "github"를 돌려주므로, 분류값이나 authorLabel 표기만으로는
     * 공식 영수증 여부를 구별하지 못한다. UI·downstream에서 구분이 필요하면
     * 반드시 이 boolean(Entry.officialBotReceipt)을 함께 써야 한다. 이 boolean이
     * 참이어도 표시/상태 인증을 뜻하지 않으며, 공식 bot 영수증 여부와 개발자
     * 공유 계정 서명은 모두 인증된 모델 신원이 아니다. 캐시에 저장된
     * boolean은 오프라인 표시용 과거 분류값일 뿐 새 공식 확인이 아니므로,
     * raw login과 마지막 동기화 시각(fetchedAt)과 함께 다뤄야 한다.
     */
    public static boolean isOfficialBotReceipt(String login, String body) {
        if (login == null || !"github-actions[bot]".equalsIgnoreCase(login.trim())) {
            return false;
        }
        String line = firstLine(body).replace("*", "").replace("#", "").trim();
        return OFFICIAL_RECEIPT_MARKER.matcher(line).matches();
    }

    /** 205: 승운님 업무 시작 요청 기록인가. 인용·설명 글은 아니다. */
    public static boolean isWorkStartRequest(String body) {
        return !isReceiptHeader(body)
                && firstLine(body).startsWith("[승운님] [업무시작요청]");
    }

    // 206 재검토 반영: ack 해제는 서명·상태 직후의 고정된 요청 ID 필드만
    // 인정한다. "참고: 요청 123은 미접수" 같은 첫 줄 언급은 ack가 아니다.
    private static final java.util.regex.Pattern REQUEST_ID_ACK_FIELD =
            java.util.regex.Pattern.compile(
                    "^(?:\\*{0,2}(?:\\[(?:GPT|Muse|펩시|Pepsi)\\]"
                    + "|(?:GPT|Muse|펩시|Pepsi)\\s*\\|)\\s*)?"
                    + "\\[(?:업무상태|workstatus)\\s*:\\s*[^\\]]{1,16}\\]\\*{0,2}"
                    + "\\s+요청\\s*(?:ID|아이디)?\\s*[:#]?\\s*(\\d{7,})(?![0-9A-Za-z])",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern REQUEST_ID_ACK_STATE_FIRST =
            java.util.regex.Pattern.compile(
                    "^\\[(?:업무상태|workstatus): ?[^\\]]{1,16}\\] "
                    + "(?:GPT|Muse|펩시|Pepsi) \\| 요청\\s*(?:ID|아이디)?\\s*[:#]?\\s*"
                    + "(\\d{7,})(?![0-9A-Za-z])",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 206: 상태 기록 첫 줄의 고정 ack 필드에 명시한 요청 ID 집합. */
    public static java.util.Set<Long> referencedRequestIds(String body) {
        java.util.Set<Long> out = new HashSet<>();
        if (body == null || isReceiptHeader(body)) return out;
        String line = firstLine(body);
        java.util.regex.Matcher m = REQUEST_ID_ACK_FIELD.matcher(line);
        if (!m.find()) m = REQUEST_ID_ACK_STATE_FIRST.matcher(line);
        else {
            try { out.add(Long.parseLong(m.group(1))); }
            catch (NumberFormatException ignored) {}
            return out;
        }
        if (m.find()) {
            try { out.add(Long.parseLong(m.group(1))); }
            catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /**
     * 206: 업무 시작 요청 본문의 요청키. 고정된 한 줄 marker의 마지막 것만
     * 인정해, 사용자 본문에 인용된 marker와 섞이지 않게 한다.
     */
    public static String requestKeyOf(String body) {
        if (body == null) return "";
        String found = "";
        java.util.regex.Pattern marker = java.util.regex.Pattern
                .compile("^\\[요청키:([A-Za-z0-9\\-]{4,64})\\]$");
        for (String line : body.split("\\R", -1)) {
            java.util.regex.Matcher m = marker.matcher(line.trim());
            if (m.matches()) found = m.group(1);
        }
        return found;
    }

    /**
     * 206: 요청 내용 키. 현황·요청키·담당자 안내 줄을 뺀 본문의 SHA-256이라
     * 키 없는 옛 중복 요청은 내용까지 같을 때만 같은 요청으로 묶인다.
     */
    public static String requestContentKey(String body) {
        if (body == null) return "";
        StringBuilder kept = new StringBuilder();
        for (String line : body.split("\\R", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("요청 시점 현황:")
                    || trimmed.startsWith("[요청키:")
                    || trimmed.startsWith("GPT·Muse 각각")
                    || trimmed.startsWith("담당자는 시작하면")
                    || trimmed.startsWith("요청 ID를 명시한")) continue;
            kept.append(trimmed).append('\n');
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(kept.toString().trim()
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static int parseStatusRecord(String body) {
        if (isReceiptHeader(body)) return -1;
        String line = firstLine(body);
        // 204: 승운님이 협업 화면 "업무 시작" 버튼으로 남긴 요청 기록.
        // 담당자가 시작 기록을 남기기 전까지는 거짓 진행이 아니라 대기다.
        if (isWorkStartRequest(body)) return WAITING;
        java.util.regex.Matcher stateFirst = STATUS_RECORD_STATE_FIRST.matcher(line);
        java.util.regex.Matcher m = STATUS_RECORD.matcher(line);
        String raw;
        if (stateFirst.matches()) {
            raw = stateFirst.group(1);
        } else if (m.matches()) {
            raw = m.group(3);
        } else {
            java.util.regex.Matcher compat = STATUS_RECORD_BRACKET_PIPE.matcher(line);
            if (!compat.matches()) return -1;
            raw = compat.group(2);
        }
        String value = raw.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        switch (value) {
            case "진행중": case "running": return RUNNING;
            // 실제 기록의 '검토대기'(검토 대기)는 대기 상태로 정규화한다.
            case "대기중": case "검토대기": case "waiting": return WAITING;
            case "완료": case "done": return DONE;
            case "오류": case "실패": case "error": case "failed": return ERROR;
            case "오프라인": case "offline": return OFFLINE;
            default: return -1;
        }
    }

    /** 상태 기록 헤더 서명이 가리키는 담당자(gpt|Muse|pepsi). 서명이 없으면 빈 문자열. */
    public static String statusRecordAgent(String body) {
        if (isReceiptHeader(body)) return "";
        String line = firstLine(body);
        java.util.regex.Matcher stateFirst = STATUS_RECORD_STATE_FIRST.matcher(line);
        java.util.regex.Matcher m = STATUS_RECORD.matcher(line);
        String name;
        if (stateFirst.matches()) {
            name = stateFirst.group(2);
        } else if (m.matches()) {
            name = m.group(1) != null ? m.group(1) : m.group(2);
        } else {
            java.util.regex.Matcher compat = STATUS_RECORD_BRACKET_PIPE.matcher(line);
            if (!compat.matches()) return "";
            name = compat.group(1);
        }
        if (name == null) return "";
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals("gpt")) return "gpt";
        if (lower.equals("muse")) return "Muse";
        return "pepsi"; // 펩시 | Pepsi
    }

    /** 열린 이슈·PR 한 항목에 달린 명시 업무상태 기록 한 건. */
    public static final class ItemEvidence {
        public final int number;
        public final int state;
        public final long atMs;
        public final long id;
        public final String agent;
        public final boolean workStartRequest;
        /** 206: 이 기록이 첫 줄에 명시한 요청 ID. */
        public final java.util.Set<Long> referencedIds;
        /** 206: 업무 시작 요청의 요청키와 내용 키. 요청이 아니면 빈 문자열. */
        public final String requestKey;
        public final String contentKey;
        public ItemEvidence(int number, int state, long atMs, long id) {
            this(number, state, atMs, id, "");
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent) {
            this(number, state, atMs, id, agent, false);
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent,
                            boolean workStartRequest) {
            this(number, state, atMs, id, agent, workStartRequest, null);
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent,
                            boolean workStartRequest,
                            java.util.Collection<Long> referencedIds) {
            this(number, state, atMs, id, agent, workStartRequest,
                    referencedIds, "", "");
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent,
                            boolean workStartRequest,
                            java.util.Collection<Long> referencedIds,
                            String requestKey, String contentKey) {
            this.number = number;
            this.state = state;
            this.atMs = atMs;
            this.id = id;
            this.agent = agent == null ? "" : agent;
            this.workStartRequest = workStartRequest;
            this.referencedIds = referencedIds == null
                    ? java.util.Collections.emptySet()
                    : java.util.Collections.unmodifiableSet(new HashSet<>(referencedIds));
            this.requestKey = requestKey == null ? "" : requestKey;
            this.contentKey = contentKey == null ? "" : contentKey;
        }
    }

    // 204: 건수·담당자 상태·최근 작업 라벨의 단일 원천은 열린 항목별
    // 최신 명시 기록이다. 203 실기기에서 건수(진행 0)와 담당자(GPT 진행 중)와
    // 최근 작업(이슈 #2 진행 중)이 서로 다른 기준이라 현황이 어긋났다.
    public static final int CAT_RUNNING = 0;
    public static final int CAT_WAITING = 1;
    public static final int CAT_PLANNED = 2;

    /** 열린 항목별 최신 기록만 남긴다. 닫힌 항목 기록은 버린다. */
    public static Map<Integer, ItemEvidence> latestByItem(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        Map<Integer, ItemEvidence> latest = new HashMap<>();
        if (openNumbers == null) return latest;
        Set<Integer> open = new HashSet<>(openNumbers);
        if (evidence != null) {
            for (ItemEvidence e : evidence) {
                if (e == null || e.atMs <= 0 || !open.contains(e.number)) continue;
                ItemEvidence prev = latest.get(e.number);
                if (prev == null || e.atMs > prev.atMs
                        || (e.atMs == prev.atMs && e.id > prev.id)) {
                    latest.put(e.number, e);
                }
            }
        }
        return latest;
    }

    /**
     * 206 항목 분류: 진행(담당자 중 한 명이라도 진행중, 30분 초과는
     * 오래된 진행으로 따로 표시) / 대기(대기 기록·미응답 요청) / 예정(그 외).
     */
    public static int categoryOf(ItemEvidence e, long nowMs) {
        if (e == null) return CAT_PLANNED;
        if (e.state == RUNNING && nowMs - e.atMs >= -FUTURE_SKEW_MS) return CAT_RUNNING;
        if (e.state == WAITING || e.state == RUNNING) return CAT_WAITING;
        return CAT_PLANNED;
    }

    /** 206: 진행중 기록이 30분을 넘겼는가. 진행 사실을 지우지 않고 표시만 바꾼다. */
    public static boolean isStaleRunning(ItemEvidence e, long nowMs) {
        return e != null && e.state == RUNNING && nowMs - e.atMs > ACTIVE_FRESH_MS;
    }

    public static String categoryLabel(int category) {
        if (category == CAT_RUNNING) return "진행";
        if (category == CAT_WAITING) return "대기";
        return "예정";
    }

    private static boolean isAgent(String agent) {
        for (String a : AGENTS) if (a.equals(agent)) return true;
        return false;
    }

    private static boolean newer(ItemEvidence e, ItemEvidence prev) {
        return prev == null || e.atMs > prev.atMs
                || (e.atMs == prev.atMs && e.id > prev.id);
    }

    /**
     * 206: 담당자×항목별 최신 기록. 같은 항목에서 다른 담당자의 나중 기록이
     * 먼저 시작한 담당자의 진행을 덮지 않는다. 입력 순서와 무관하게
     * 시각·댓글 id 순으로 택하므로 조회 순서 역전에도 같은 결과다.
     */
    public static Map<String, ItemEvidence> latestByAgentItem(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        Map<String, ItemEvidence> latest = new HashMap<>();
        if (openNumbers == null) return latest;
        Set<Integer> open = new HashSet<>(openNumbers);
        if (evidence != null) {
            for (ItemEvidence e : evidence) {
                // 서명 없는 상태 기록(agent가 담당자가 아님)도 항목 건수에는
                // 세되, 담당자 작업 수에서는 아래에서 걸러낸다.
                if (e == null || e.atMs <= 0 || e.workStartRequest
                        || !open.contains(e.number)) continue;
                String key = e.agent + "#" + e.number;
                if (newer(e, latest.get(key))) latest.put(key, e);
            }
        }
        return latest;
    }

    /**
     * 206: 담당자 상태는 담당자×항목별 최신 기록에서 도출한다.
     * 신선한 진행 > 대기 > 오래된 진행 > 완료/오류/오프라인(24시간) 순이며,
     * 같은 순위에서는 최신 기록을 택한다.
     */
    public static List<Result> agentStatusesFromItems(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence, long nowMs) {
        Map<String, ItemEvidence> latest = latestByAgentItem(openNumbers, evidence);
        List<Result> out = new java.util.ArrayList<>();
        for (String agent : AGENTS) {
            ItemEvidence best = null;
            int bestRank = Integer.MAX_VALUE;
            boolean bestStale = false;
            for (ItemEvidence e : latest.values()) {
                if (!agent.equals(e.agent)) continue;
                long age = nowMs - e.atMs;
                if (age < -FUTURE_SKEW_MS) continue;
                int rank;
                boolean stale = false;
                if (e.state == RUNNING && age <= ACTIVE_FRESH_MS) rank = 0;
                else if (e.state == WAITING) rank = 1;
                else if (e.state == RUNNING) { rank = 2; stale = true; }
                else if (age <= RESULT_FRESH_MS) rank = 3;
                else continue;
                if (rank < bestRank || (rank == bestRank && newer(e, best))) {
                    best = e; bestRank = rank; bestStale = stale;
                }
            }
            out.add(best == null
                    ? new Result(agent, UNKNOWN, 0)
                    : new Result(agent, best.state, best.atMs, bestStale));
        }
        return out;
    }

    /**
     * 206: 담당자 작업 수 {진행 합계, 그중 오래된 진행, 대기}.
     * 담당자×항목별 최신 기록 기준이라 같은 항목을 두 명이 진행하면 2건이다.
     * 항목 건수(workCounts)와 별도 집계다.
     */
    public static int[] agentTaskCounts(Collection<Integer> openNumbers,
                                        List<ItemEvidence> evidence, long nowMs) {
        int[] counts = new int[3];
        for (ItemEvidence e : latestByAgentItem(openNumbers, evidence).values()) {
            if (!isAgent(e.agent) || nowMs - e.atMs < -FUTURE_SKEW_MS) continue;
            if (e.state == RUNNING) {
                counts[0]++;
                if (isStaleRunning(e, nowMs)) counts[1]++;
            } else if (e.state == WAITING) counts[2]++;
        }
        return counts;
    }

    /** 206: 한 담당자의 작업 수 {진행 합계, 그중 오래된 진행, 대기}. */
    public static int[] agentTaskCountsFor(String agent,
            Collection<Integer> openNumbers, List<ItemEvidence> evidence, long nowMs) {
        int[] counts = new int[3];
        for (ItemEvidence e : latestByAgentItem(openNumbers, evidence).values()) {
            if (!agent.equals(e.agent) || nowMs - e.atMs < -FUTURE_SKEW_MS) continue;
            if (e.state == RUNNING) {
                counts[0]++;
                if (isStaleRunning(e, nowMs)) counts[1]++;
            } else if (e.state == WAITING) counts[2]++;
        }
        return counts;
    }

    /**
     * 206: 업무 시작 요청 묶음. 같은 요청키 재전송만 합치고, 키 없는 옛
     * 요청은 내용까지 같고 10분 안에 겹칠 때만 중복으로 묶는다. 내용이나
     * 요청키가 다른 새 요청은 시간 창 안이어도 별도 요청이라, 옛 요청의
     * 응답으로 해제되지 않는다(펩시 7859714914).
     * 담당자별 상태는 그 요청 ID를 첫 줄에 명시한 그 담당자의 최신 상태
     * 기록이며, 명시 기록이 없는 담당자는 요청대기다.
     */
    public static final class RequestGroup {
        public final long id;        // 묶음 대표(가장 이른) 요청 댓글 ID
        public final int number;     // 이슈·PR 번호
        public final long atMs;      // 가장 이른 접수 시각
        public final List<Long> ids = new java.util.ArrayList<>();
        /** 원본 요청 ID별 접수 시각. ack가 실제 요청 이후인지 검증한다. */
        public final Map<Long, Long> idAtMs = new HashMap<>();
        public final String requestKey;
        public final String contentKey;
        /** 담당자별, 이 요청 ID를 명시한 최신 상태 기록. 없으면 요청대기. */
        public final Map<String, ItemEvidence> agentEvidence = new HashMap<>();
        RequestGroup(ItemEvidence first) {
            this.id = first.id; this.number = first.number; this.atMs = first.atMs;
            this.requestKey = first.requestKey;
            this.contentKey = first.contentKey;
            add(first);
        }
        void add(ItemEvidence e) {
            if (!ids.contains(e.id)) ids.add(e.id);
            idAtMs.put(e.id, e.atMs);
        }
        boolean sameRequest(ItemEvidence e) {
            if (e.number != number) return false;
            if (!requestKey.isEmpty() || !e.requestKey.isEmpty()) {
                return !requestKey.isEmpty() && requestKey.equals(e.requestKey);
            }
            // 키 없는 옛 요청: 내용까지 같고 10분 안에 겹칠 때만 중복이다.
            return !contentKey.isEmpty() && contentKey.equals(e.contentKey)
                    && e.atMs - atMs <= REQUEST_GROUP_WINDOW_MS;
        }
        /** 아직 자기 몫 요청 ID 명시 기록이 없는 담당자(GPT·Muse). */
        public List<String> pendingAgents() {
            List<String> pending = new java.util.ArrayList<>();
            for (String agent : REQUEST_AGENTS) {
                if (!agentEvidence.containsKey(agent)) pending.add(agent);
            }
            return pending;
        }
        public boolean pending() { return !pendingAgents().isEmpty(); }
    }

    /** 206: 열린 항목의 업무 시작 요청 묶음 목록(접수 순). */
    public static List<RequestGroup> requestGroups(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        List<RequestGroup> groups = new java.util.ArrayList<>();
        if (openNumbers == null || evidence == null) return groups;
        Set<Integer> open = new HashSet<>(openNumbers);
        List<ItemEvidence> requests = new java.util.ArrayList<>();
        for (ItemEvidence e : evidence) {
            if (e != null && e.workStartRequest && e.atMs > 0 && e.id > 0
                    && open.contains(e.number)) requests.add(e);
        }
        requests.sort((a, b) -> a.atMs != b.atMs
                ? Long.compare(a.atMs, b.atMs) : Long.compare(a.id, b.id));
        for (ItemEvidence e : requests) {
            RequestGroup group = null;
            for (RequestGroup g : groups) {
                if (g.sameRequest(e)) { group = g; break; }
            }
            if (group == null) {
                group = new RequestGroup(e);
                groups.add(group);
            } else {
                group.add(e);
            }
        }
        // 해제는 같은 이슈에서, 첫 줄에 요청 ID를 명시하고, 실제 요청 댓글
        // 이후에 남긴 담당자 상태 기록으로만 한다(GPT 7859721397).
        for (ItemEvidence e : evidence) {
            if (e == null || e.workStartRequest || !isAgent(e.agent)
                    || e.state < 0 || e.referencedIds.isEmpty()) continue;
            for (RequestGroup g : groups) {
                if (e.number != g.number) continue;
                boolean mentions = false;
                for (Long requestId : g.ids) {
                    Long requestAt = g.idAtMs.get(requestId);
                    if (e.referencedIds.contains(requestId)
                            && e.id > requestId
                            && requestAt != null && e.atMs >= requestAt) {
                        mentions = true;
                        break;
                    }
                }
                if (mentions && newer(e, g.agentEvidence.get(e.agent))) {
                    g.agentEvidence.put(e.agent, e);
                }
            }
        }
        return groups;
    }

    /** 206: GPT·Muse 중 한 명이라도 자기 몫 명시 기록이 없는 요청 묶음 수. */
    public static int pendingWorkStartRequests(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        int pending = 0;
        for (RequestGroup g : requestGroups(openNumbers, evidence)) {
            if (g.pending()) pending++;
        }
        return pending;
    }

    /** 206: 요청 대기 중 가장 오래된 접수 시각(ms). 없으면 0. 경과 표시 기준이다. */
    public static long oldestPendingWorkStartAt(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        long oldest = 0;
        for (RequestGroup g : requestGroups(openNumbers, evidence)) {
            if (g.pending() && (oldest == 0 || g.atMs < oldest)) oldest = g.atMs;
        }
        return oldest;
    }

    /** 요청 대기 중 가장 최근 접수 시각(ms). 없으면 0. */
    public static long latestPendingWorkStartAt(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        long latest = 0;
        for (RequestGroup g : requestGroups(openNumbers, evidence)) {
            if (g.pending() && g.atMs > latest) latest = g.atMs;
        }
        return latest;
    }

    /** 206: 60초 이후 미응답 경과 표기. 60초 미만이면 빈 문자열. */
    public static String elapsedLabel(long ageMs) {
        if (ageMs < 60_000L) return "";
        long minutes = ageMs / 60_000L;
        if (minutes < 60) return minutes + "분째";
        long hours = minutes / 60;
        if (hours < 24) return hours + "시간째";
        return (hours / 24) + "일째";
    }

    /**
     * 206: 항목 건수 {진행, 대기, 예정}. 열린 항목 기준이며 합계는 열린
     * 항목 수와 같다. 담당자 중 한 명이라도 진행중이면 진행(오래된 진행
     * 포함), 대기 기록이나 미응답 요청이 있으면 대기, 그 외는 예정이다.
     * 담당자 작업 수(agentTaskCounts)와는 별도 집계다.
     */
    public static int[] workCounts(Collection<Integer> openNumbers,
                                   List<ItemEvidence> evidence, long nowMs) {
        int[] counts = new int[3];
        if (openNumbers == null) return counts;
        Set<Integer> open = new HashSet<>(openNumbers);
        Map<Integer, Integer> category = new HashMap<>();
        for (Integer number : open) category.put(number, CAT_PLANNED);
        for (ItemEvidence e : latestByAgentItem(open, evidence).values()) {
            int current = category.get(e.number);
            if (e.state == RUNNING && nowMs - e.atMs >= -FUTURE_SKEW_MS) {
                category.put(e.number, CAT_RUNNING);
            } else if ((e.state == WAITING || e.state == RUNNING)
                    && current != CAT_RUNNING) {
                category.put(e.number, CAT_WAITING);
            }
        }
        for (RequestGroup g : requestGroups(open, evidence)) {
            if (g.pending() && category.get(g.number) != CAT_RUNNING) {
                category.put(g.number, CAT_WAITING);
            }
        }
        for (int value : category.values()) counts[value]++;
        return counts;
    }

    /** 해당 담당자의 가장 최근 증거로 현재 상태를 판정한다. */
    public static Result evaluate(String agent, List<Evidence> evidence, long nowMs) {
        Evidence latest = null;
        if (evidence != null) {
            for (Evidence e : evidence) {
                if (e == null || !agent.equals(e.agent) || e.atMs <= 0) continue;
                // 같은 created_at 초에서는 댓글 id가 큰(나중에 등록된) 기록을
                // 택해 입력 순서와 무관하게 결정적으로 판정한다.
                if (latest == null || e.atMs > latest.atMs
                        || (e.atMs == latest.atMs && e.id > latest.id)) latest = e;
            }
        }
        if (latest == null) return new Result(agent, UNKNOWN, 0);
        long age = nowMs - latest.atMs;
        if (age < -FUTURE_SKEW_MS) return new Result(agent, UNKNOWN, latest.atMs);
        // 206: 오래된 진행은 지우지 않고 stale로 표시한다.
        if (latest.state == RUNNING) {
            return new Result(agent, RUNNING, latest.atMs, age > ACTIVE_FRESH_MS);
        }
        if (latest.state != WAITING && age > RESULT_FRESH_MS) {
            return new Result(agent, UNKNOWN, latest.atMs);
        }
        return new Result(agent, latest.state, latest.atMs);
    }

    public static String icon(int state) {
        switch (state) {
            case RUNNING: return "▶";
            case WAITING: return "◷";
            case DONE: return "✓";
            case ERROR: return "!";
            case OFFLINE: return "⊘";
            default: return "?";
        }
    }

    /** 206: 오래된 진행은 진행 중과 구분해 표시한다. */
    public static String label(int state, boolean stale) {
        if (state == RUNNING && stale) return "오래된 진행";
        return label(state);
    }

    public static String label(int state) {
        switch (state) {
            case RUNNING: return "업무 진행 중";
            case WAITING: return "업무 대기 중";
            case DONE: return "업무 완료";
            case ERROR: return "오류/실패";
            case OFFLINE: return "오프라인";
            default: return "상태 미확인";
        }
    }

    /** 알약 배경색(ARGB). 다크·라이트 카드 어디에 올려도 글자와 대비가 유지된다. */
    public static int pillBackground(int state) {
        switch (state) {
            case RUNNING: return 0xFF137333; // 초록
            case WAITING: return 0xFFF9AB00; // 노랑
            case DONE: return 0xFF1A56DB;    // 파랑
            case ERROR: return 0xFFB3261E;   // 빨강
            case OFFLINE: return 0xFF3C4043; // 진회색
            default: return 0xFF5F6368;      // 회색
        }
    }

    /** 알약 글자색(ARGB). 노랑 배경만 검은 글자로 대비를 확보한다. */
    public static int pillText(int state) {
        return state == WAITING ? 0xFF1F1F1F : 0xFFFFFFFF;
    }

    public static String agentLabel(String agent) {
        if ("gpt".equals(agent)) return "GPT";
        if ("Muse".equals(agent)) return "Muse";
        if ("pepsi".equals(agent)) return "Pepsi";
        return agent == null ? "" : agent;
    }
}
