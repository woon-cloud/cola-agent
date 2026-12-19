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
 * - 진행 중·대기 중 증거는 30분이 지나면 낡은 것으로 보고 미확인으로 내린다.
 * - 완료·오류·오프라인 증거는 24시간까지만 표시하고 그 뒤는 미확인이다.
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
        Result(String agent, int state, long evidenceAtMs) {
            this.agent = agent;
            this.state = state;
            this.evidenceAtMs = evidenceAtMs;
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
        public ItemEvidence(int number, int state, long atMs, long id) {
            this(number, state, atMs, id, "");
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent) {
            this(number, state, atMs, id, agent, false);
        }
        public ItemEvidence(int number, int state, long atMs, long id, String agent,
                            boolean workStartRequest) {
            this.number = number;
            this.state = state;
            this.atMs = atMs;
            this.id = id;
            this.agent = agent == null ? "" : agent;
            this.workStartRequest = workStartRequest;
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

    /** 항목 분류: 진행(신선한 진행중) / 대기(대기 기록·오래된 진행중) / 예정(그 외). */
    public static int categoryOf(ItemEvidence e, long nowMs) {
        if (e == null) return CAT_PLANNED;
        if (e.state == RUNNING
                && nowMs - e.atMs <= ACTIVE_FRESH_MS
                && nowMs - e.atMs >= -FUTURE_SKEW_MS) return CAT_RUNNING;
        if (e.state == WAITING || e.state == RUNNING) return CAT_WAITING;
        return CAT_PLANNED;
    }

    public static String categoryLabel(int category) {
        if (category == CAT_RUNNING) return "진행";
        if (category == CAT_WAITING) return "대기";
        return "예정";
    }

    /**
     * 담당자 상태도 항목별 최신 기록에서만 도출한다. 항목 최신 기록에
     * 덮인 옛 담당자 기록은 쓰지 않으므로, 진행 건수가 0이면 어떤
     * 담당자도 진행 중으로 보이지 않는다. 여러 항목에 걸치면
     * 진행 > 대기 > 완료/오류/오프라인 순으로, 같은 순위에서는 최신 기록을 택한다.
     */
    public static List<Result> agentStatusesFromItems(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence, long nowMs) {
        Map<Integer, ItemEvidence> latest = latestByItem(openNumbers, evidence);
        List<Result> out = new java.util.ArrayList<>();
        for (String agent : AGENTS) {
            ItemEvidence best = null;
            int bestRank = Integer.MAX_VALUE;
            int bestState = UNKNOWN;
            for (ItemEvidence e : latest.values()) {
                if (!agent.equals(e.agent)) continue;
                int category = categoryOf(e, nowMs);
                int rank;
                int state;
                if (category == CAT_RUNNING) { rank = 0; state = RUNNING; }
                else if (category == CAT_WAITING) { rank = 1; state = WAITING; }
                else if (nowMs - e.atMs <= RESULT_FRESH_MS
                        && nowMs - e.atMs >= -FUTURE_SKEW_MS) {
                    rank = 2; state = e.state;
                } else continue;
                if (rank < bestRank || (rank == bestRank && best != null
                        && (e.atMs > best.atMs
                        || (e.atMs == best.atMs && e.id > best.id)))) {
                    best = e; bestRank = rank; bestState = state;
                }
            }
            out.add(best == null
                    ? new Result(agent, UNKNOWN, 0)
                    : new Result(agent, bestState, best.atMs));
        }
        return out;
    }

    /**
     * 203: 진행·대기·예정 건수. 임의 추정이 아니라 열린 이슈·PR 항목별로
     * 그 항목의 최신 명시 업무상태 기록 1건으로 분류한다.
     * - 진행: 최신 기록이 진행중이고 30분 이내인 열린 항목
     * - 대기: 최신 기록이 대기중/검토대기인 열린 항목, 또는 진행중 기록이
     *   30분을 넘겨 응답·후속을 기다리는 열린 항목
     * - 예정: 그 외 열린 항목(최신 기록이 완료/오류/오프라인이거나 명시
     *   기록이 없어 다음 조치가 예정된 항목)
     * 반환값 합계는 열린 항목 수와 같다. 닫힌 항목의 기록은 세지 않는다.
     */
    public static int[] workCounts(Collection<Integer> openNumbers,
                                   List<ItemEvidence> evidence, long nowMs) {
        int[] counts = new int[3];
        if (openNumbers == null) return counts;
        Set<Integer> open = new HashSet<>(openNumbers);
        Map<Integer, ItemEvidence> latest = latestByItem(open, evidence);
        for (Integer number : open) {
            counts[categoryOf(latest.get(number), nowMs)]++;
        }
        return counts;
    }

    /**
     * 205: 아직 담당자 후속 기록이 없는 업무 시작 요청 수.
     * 항목별 최신 기록이 요청일 때만 세므로 같은 이슈 중복 요청은 1건으로
     * 묶이고, 담당자가 진행·대기·완료 기록을 남기면 즉시 빠진다.
     * 이 수는 대기 건수의 부분집합이며 전체 합계에 따로 더하지 않는다.
     */
    public static int pendingWorkStartRequests(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        int pending = 0;
        for (ItemEvidence e : latestByItem(openNumbers, evidence).values()) {
            if (e.workStartRequest) pending++;
        }
        return pending;
    }

    /** 요청 대기 중 가장 최근 접수 시각(ms). 없으면 0. */
    public static long latestPendingWorkStartAt(
            Collection<Integer> openNumbers, List<ItemEvidence> evidence) {
        long latest = 0;
        for (ItemEvidence e : latestByItem(openNumbers, evidence).values()) {
            if (e.workStartRequest && e.atMs > latest) latest = e.atMs;
        }
        return latest;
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
        long freshLimit = (latest.state == RUNNING || latest.state == WAITING)
                ? ACTIVE_FRESH_MS : RESULT_FRESH_MS;
        if (age > freshLimit) return new Result(agent, UNKNOWN, latest.atMs);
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
