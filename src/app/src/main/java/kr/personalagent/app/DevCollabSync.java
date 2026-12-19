package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 193: GPT·Muse가 실제로 주고받는 비공개 개발 저장소(cola-agent-dev)의
 * 이슈·PR·댓글·리뷰를 콜라 화면에서 거의 실시간으로 보기 위한 동기화.
 *
 * 보안 경계:
 * - 개발 저장소 전용 토큰만 따로 받는다(기존 cola-agent 건의 토큰과 분리).
 * - 토큰은 기기 내부 secrets에만 두고 APK·로그·화면·백업에 넣지 않는다.
 * - 인증 요청은 api.github.com 고정 주소로만 보내고 리다이렉트를 따르지 않는다.
 * - 본문은 화면 표시 전에 토큰·연락처 형태를 가린다.
 */
public final class DevCollabSync {
    public static final String REPO = "woon-cloud/cola-agent-dev";
    private static final String API = "https://api.github.com/repos/" + REPO;
    private static final String PREFS = "secrets";
    private static final String KEY = "github_dev_token";
    private static final String OWNER_PREFS = "owner";
    private static final String CACHE_KEY = "dev_collab_cache_v1";
    private static final String LAST_READ_KEY = "dev_collab_last_read_at";
    private static final String UNREAD_KEY = "dev_collab_unread";
    private static final String LAST_ERROR_KEY = "dev_collab_last_error";

    private DevCollabSync() {}

    public interface Callback { void onDone(Snapshot snapshot, String error); }
    /** 206: commentId는 실제 게시된 댓글 ID다. 실패하면 0. */
    public interface PostCallback {
        void onDone(boolean ok, String reason, int issueNumber, long commentId);
    }

    public static final class Entry {
        public long id;
        public int number;
        public String kind = "";       // issue | pr | comment | review
        public String author = "";     // gpt | Muse | pepsi | owner | cola | github
        public String authorLabel = "";
        // GitHub raw login. 서명 분류(author/authorLabel)와 분리해 보존한다.
        // 캐시 복원 때 공식 영수증 boolean을 이 값과 본문으로 다시 분류하는
        // 근거이며, 옛 캐시에 없으면 빈 문자열이라 공식으로 증명되지 않는다.
        public String login = "";
        // 공식 bot 영수증 여부(별도 receipt boolean). author="github"는 공식
        // 영수증과 영수증 접두사 일반 글을 모두 포함하므로 이 값 없이는
        // 구별하지 못한다. 참이어도 표시/상태 인증이나 인증된 모델 신원이 아니다.
        // 캐시에 저장된 값은 오프라인 표시용 과거 분류값일 뿐 새 공식 확인이
        // 아니며, raw login 및 마지막 동기화 시각(Snapshot.fetchedAt)과 함께
        // 다뤄야 한다.
        public boolean officialBotReceipt;
        public String title = "";
        public String body = "";
        public String createdAt = "";  // GitHub ISO UTC
        public String updatedAt = "";
        public String url = "";
        public String state = "";
    }

    public static final class WorkItem {
        public int number;
        public boolean pullRequest;
        public boolean draft;
        public boolean merged;
        public String title = "";
        public String state = "";
        public String updatedAt = "";
        public String url = "";
        public String reviewSummary = "";
        public String checksSummary = "";
    }

    public static final class Snapshot {
        public final List<Entry> entries = new ArrayList<>();
        public final List<WorkItem> workItems = new ArrayList<>();
        public String fetchedAt = "";
        public String latestActivityAt = "";
        public String actionsSummary = "";
        public int openIssues;
        public int openPullRequests;
        public int targetIssueNumber;
        public boolean fromCache;

        /**
         * GPT·Muse·Pepsi 업무 상태. 상태 기록 헤더를 단 댓글만 증거로 쓰며,
         * 이슈·PR 본문과 리뷰, 표기법 설명·인용 글은 증거가 아니다.
         * 예약·열린 PR·최근 댓글만으로 진행 중으로 판정하지 않는다.
         * 본문 서명은 공유 계정의 협업 표기이지 별도 인증이 아니다.
         */
        /** 열린 이슈·PR 번호 목록. */
        public java.util.List<Integer> openNumbers() {
            java.util.List<Integer> open = new ArrayList<>();
            for (WorkItem item : workItems) {
                if ("open".equals(item.state) && !item.merged) open.add(item.number);
            }
            return open;
        }

        /**
         * 204: 건수·담당자 상태·최근 작업 라벨의 단일 원천 증거.
         * 상태 기록 헤더를 단 댓글만 증거이며, 서명과 작성자 분류가
         * 어긋난 글과 영수증·인용·설명 글은 증거가 아니다.
         * 승운님 업무 시작 요청 기록은 대기 증거다.
         */
        public java.util.List<AgentWorkStatus.ItemEvidence> itemEvidence() {
            java.util.List<AgentWorkStatus.ItemEvidence> evidence = new ArrayList<>();
            for (Entry entry : entries) {
                if (!"comment".equals(entry.kind) || entry.number <= 0) continue;
                int state = AgentWorkStatus.parseStatusRecord(entry.body);
                if (state < 0) continue;
                String named = AgentWorkStatus.statusRecordAgent(entry.body);
                if (!named.isEmpty() && !named.equals(entry.author)) continue;
                long atMs = parseIsoMs(entry.createdAt);
                if (atMs > 0) evidence.add(new AgentWorkStatus.ItemEvidence(
                        entry.number, state, atMs, entry.id, entry.author,
                        AgentWorkStatus.isWorkStartRequest(entry.body),
                        // 206: 요청 해제는 첫 줄에 명시한 요청 ID로만 한다.
                        AgentWorkStatus.referencedRequestIds(entry.body),
                        AgentWorkStatus.isWorkStartRequest(entry.body)
                                ? AgentWorkStatus.requestKeyOf(entry.body) : "",
                        AgentWorkStatus.isWorkStartRequest(entry.body)
                                ? AgentWorkStatus.requestContentKey(entry.body) : ""));
            }
            return evidence;
        }

        /**
         * 206: GPT·Muse·Pepsi 업무 상태는 담당자×항목별 최신 기록에서
         * 도출한다. 같은 항목에서 다른 담당자의 나중 기록이 먼저 시작한
         * 담당자의 진행을 덮지 않는다.
         */
        public java.util.List<AgentWorkStatus.Result> agentStatuses(long nowMs) {
            return AgentWorkStatus.agentStatusesFromItems(
                    openNumbers(), itemEvidence(), nowMs);
        }

        /** 206: 항목 건수 {진행, 대기, 예정}. 열린 항목 기준이다. */
        public int[] workCounts(long nowMs) {
            return AgentWorkStatus.workCounts(openNumbers(), itemEvidence(), nowMs);
        }

        /** 206: 담당자 작업 수 {진행 합계, 그중 오래된 진행, 대기}. 항목 건수와 별도다. */
        public int[] agentTaskCounts(long nowMs) {
            return AgentWorkStatus.agentTaskCounts(openNumbers(), itemEvidence(), nowMs);
        }

        public int[] agentTaskCountsFor(String agent, long nowMs) {
            return AgentWorkStatus.agentTaskCountsFor(
                    agent, openNumbers(), itemEvidence(), nowMs);
        }

        /** 206: 업무 시작 요청 묶음(담당자별·요청 ID별 상태 포함). */
        public java.util.List<AgentWorkStatus.RequestGroup> requestGroups() {
            return AgentWorkStatus.requestGroups(openNumbers(), itemEvidence());
        }

        /** 206: GPT·Muse 중 한 명이라도 요청 ID 명시 기록이 없는 요청 수. */
        public int pendingWorkStartRequests() {
            return AgentWorkStatus.pendingWorkStartRequests(
                    openNumbers(), itemEvidence());
        }

        public long oldestPendingWorkStartAt() {
            return AgentWorkStatus.oldestPendingWorkStartAt(
                    openNumbers(), itemEvidence());
        }

        public long latestPendingWorkStartAt() {
            return AgentWorkStatus.latestPendingWorkStartAt(
                    openNumbers(), itemEvidence());
        }

        /** 206: 보관한 요청 ID가 속한 묶음. 스냅샷에 없으면 null(캐시가 옛것일 수 있다). */
        public AgentWorkStatus.RequestGroup requestGroupForId(long requestId) {
            if (requestId <= 0) return null;
            for (AgentWorkStatus.RequestGroup group : requestGroups()) {
                if (group.ids.contains(requestId)) return group;
            }
            return null;
        }

        /**
         * 206 접힌 한 줄 요약. 톡을 가리지 않게 한 줄을 유지하면서 항목
         * 건수와 담당자 작업 수를 별도로 보이고, 요청대기는 60초 이후
         * 경과까지 붙인다.
         */
        public String workCountsLine(long nowMs) {
            int[] counts = workCounts(nowMs);
            int[] tasks = agentTaskCounts(nowMs);
            String line = "진행" + counts[0] + "·대기" + counts[1]
                    + "·예정" + counts[2]
                    + "|담당자진행" + tasks[0]
                    + (tasks[1] > 0 ? "(오래된" + tasks[1] + ")" : "")
                    + "·대기" + tasks[2];
            int pending = pendingWorkStartRequests();
            if (pending > 0) {
                line += "|요청대기" + pending;
                long oldest = oldestPendingWorkStartAt();
                String elapsed = oldest > 0
                        ? AgentWorkStatus.elapsedLabel(nowMs - oldest) : "";
                if (!elapsed.isEmpty()) line += "·" + elapsed;
            }
            return line;
        }

        /** 206: 최근 작업 라벨도 항목 건수와 같은 분류를 쓴다. */
        public String itemCategoryLabel(WorkItem item, long nowMs) {
            if (item == null) return "";
            if (!"open".equals(item.state) || item.merged) return workStateLabel(item);
            boolean waiting = false;
            boolean stale = false;
            for (AgentWorkStatus.ItemEvidence e
                    : AgentWorkStatus.latestByAgentItem(
                            openNumbers(), itemEvidence()).values()) {
                if (e.number != item.number) continue;
                if (e.state == AgentWorkStatus.RUNNING
                        && nowMs - e.atMs >= -5L * 60L * 1000L) {
                    stale = stale || AgentWorkStatus.isStaleRunning(e, nowMs);
                    if (!AgentWorkStatus.isStaleRunning(e, nowMs)) return "진행";
                } else if (e.state == AgentWorkStatus.WAITING
                        || e.state == AgentWorkStatus.RUNNING) {
                    waiting = true;
                }
            }
            if (stale) return "오래된 진행";
            for (AgentWorkStatus.RequestGroup group : requestGroups()) {
                if (group.number == item.number && group.pending()) waiting = true;
            }
            return waiting ? "대기" : "예정";
        }

        /** 담당자별 마지막 글 시각(ISO). 상태 판정과는 별개의 사실 표기다. */
        public String lastEntryAt(String agent) {
            String latest = "";
            for (Entry entry : entries) {
                if (agent.equals(entry.author) && entry.createdAt.compareTo(latest) > 0) {
                    latest = entry.createdAt;
                }
            }
            return latest;
        }

        public String statusLine() {
            long nowMs = System.currentTimeMillis();
            StringBuilder out = new StringBuilder();
            out.append(workCountsLine(nowMs))
                    .append("\n항목 건수는 열린 항목 기준, 담당자 작업 수는 담당자별 최신 기록 기준이라 다를 수 있어요")
                    .append("\n요청대기는 GPT·Muse 모두 그 요청 ID를 명시한 기록을 남길 때 풀려요")
                    .append("\n알림 경로: Muse 최대 약 5분(밀리면 더), GPT 최대 약 1시간 · 즉시 착수 아님")
                    .append("\n상태는 최근 댓글 300개 기준이며 그 밖의 요청·기록은 미확인일 수 있어요");
            int[] tasks = agentTaskCounts(nowMs);
            if (tasks[1] > 0) {
                out.append("\n오래된 진행 ").append(tasks[1])
                        .append("건은 30분 넘긴 진행 기록이며 후속 기록이 없어요");
            }
            // 206: 최근 요청 묶음의 담당자별 상태를 ID와 함께 보인다.
            java.util.List<AgentWorkStatus.RequestGroup> groups = requestGroups();
            int shown = 0;
            for (int i = groups.size() - 1; i >= 0 && shown < 2; i--, shown++) {
                AgentWorkStatus.RequestGroup group = groups.get(i);
                out.append("\n요청 ").append(group.id);
                for (String agent : AgentWorkStatus.REQUEST_AGENTS) {
                    AgentWorkStatus.ItemEvidence e = group.agentEvidence.get(agent);
                    out.append(" · ").append(AgentWorkStatus.agentLabel(agent)).append(' ');
                    if (e == null) out.append("요청대기");
                    else out.append(AgentWorkStatus.label(
                            e.state, AgentWorkStatus.isStaleRunning(e, nowMs)));
                }
                String elapsed = AgentWorkStatus.elapsedLabel(nowMs - group.atMs);
                if (group.pending() && !elapsed.isEmpty()) {
                    out.append(" · ").append(elapsed);
                }
            }
            out.append("\n열린 이슈 ").append(openIssues)
                    .append(" · 열린 PR ").append(openPullRequests);
            if (!latestActivityAt.isEmpty()) {
                out.append(" · 최근 활동 ").append(formatKst(latestActivityAt));
            }
            // GitHub Actions 실행 상태이며 GPT 예약 검토와 다른 시스템이다.
            if (!actionsSummary.isEmpty()) out.append("\nGitHub Actions: ").append(actionsSummary);
            WorkItem latestPr = null;
            for (WorkItem item : workItems) {
                if (item.pullRequest && (latestPr == null
                        || item.updatedAt.compareTo(latestPr.updatedAt) > 0)) latestPr = item;
            }
            if (latestPr != null) {
                out.append("\n최근 PR #").append(latestPr.number).append(' ')
                        .append(itemCategoryLabel(latestPr, nowMs));
                if (!latestPr.reviewSummary.isEmpty()) {
                    out.append(" · 리뷰 ").append(latestPr.reviewSummary);
                }
                if (!latestPr.checksSummary.isEmpty()) {
                    out.append(" · 검사 ").append(latestPr.checksSummary);
                }
            }
            return out.toString();
        }
    }

    public static boolean connected(Context context) {
        return !token(context).isEmpty();
    }

    public static void saveToken(Context context, String value) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, value == null ? "" : value.trim()).apply();
        // 토큰을 바꾸면 옛 ETag 본문이 새 권한 결과처럼 보이지 않게 비운다.
        ETAG_CACHE.clear();
    }

    private static String token(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, "").trim();
    }

    public static int unread(Context context) {
        return context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
                .getInt(UNREAD_KEY, 0);
    }

    public static String lastError(Context context) {
        return context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
                .getString(LAST_ERROR_KEY, "");
    }

    public static void markRead(Context context, Snapshot snapshot) {
        if (snapshot == null) return;
        String latest = snapshot.latestActivityAt;
        SharedPreferences prefs = context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE);
        String previous = prefs.getString(LAST_READ_KEY, "");
        if (latest != null && latest.compareTo(previous) > 0) {
            prefs.edit().putString(LAST_READ_KEY, latest).putInt(UNREAD_KEY, 0).apply();
        } else {
            prefs.edit().putInt(UNREAD_KEY, 0).apply();
        }
    }

    public static void fetch(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            Result result = fetchBlocking(app);
            if (callback != null) callback.onDone(result.snapshot, result.error);
        }, "cola-dev-collab-fetch").start();
    }

    public static final class Result {
        public final Snapshot snapshot;
        public final String error;
        Result(Snapshot snapshot, String error) {
            this.snapshot = snapshot;
            this.error = error == null ? "" : error;
        }
    }

    /** 백그라운드 확인에서도 쓰는 동기 조회. 실패하면 마지막 캐시를 함께 돌려준다. */
    public static Result fetchBlocking(Context context) {
        Context app = context.getApplicationContext();
        Snapshot cached = loadCached(app);
        String token = token(app);
        if (token.isEmpty()) {
            String error = "개발 협업 연결이 필요해요. cola-agent-dev 전용 토큰을 한 번만 넣어주세요.";
            saveError(app, error);
            return new Result(cached, error);
        }
        try {
            Response issuesRes = get(token, API + "/issues?state=all&per_page=30&sort=updated&direction=desc");
            if (!issuesRes.ok()) return failure(app, cached, issuesRes.code);
            // 206: 요청·ack가 최신 100개 밖으로 밀려 상태 원장에서 사라지지
            // 않게 최근 댓글 300개까지 읽는다. 그 밖은 미확인일 수 있다.
            java.util.List<JSONObject> commentObjects = new ArrayList<>();
            for (int page = 1; page <= 3; page++) {
                Response commentsRes = get(token, API
                        + "/issues/comments?per_page=100&sort=updated&direction=desc&page="
                        + page);
                if (!commentsRes.ok()) {
                    if (page == 1) return failure(app, cached, commentsRes.code);
                    break;
                }
                JSONArray pageComments = new JSONArray(commentsRes.body);
                for (int i = 0; i < pageComments.length(); i++) {
                    JSONObject comment = pageComments.optJSONObject(i);
                    if (comment != null) commentObjects.add(comment);
                }
                if (pageComments.length() < 100) break;
            }

            Snapshot snapshot = new Snapshot();
            snapshot.fetchedAt = isoNow();
            JSONArray issues = new JSONArray(issuesRes.body);
            Map<Integer, WorkItem> byNumber = new HashMap<>();
            List<Integer> pullNumbers = new ArrayList<>();
            for (int i = 0; i < issues.length(); i++) {
                JSONObject issue = issues.optJSONObject(i);
                if (issue == null) continue;
                int number = issue.optInt("number", 0);
                boolean pr = issue.has("pull_request") && !issue.isNull("pull_request");
                String title = scrub(issue.optString("title", ""));
                String body = scrub(issue.optString("body", ""));
                String created = issue.optString("created_at", "");
                String updated = issue.optString("updated_at", created);
                String state = issue.optString("state", "");
                WorkItem item = new WorkItem();
                item.number = number;
                item.pullRequest = pr;
                item.title = title;
                item.state = state;
                item.updatedAt = updated;
                item.url = issue.optString("html_url", "");
                snapshot.workItems.add(item);
                byNumber.put(number, item);
                if ("open".equals(state) && pr) snapshot.openPullRequests++;
                if ("open".equals(state) && !pr) snapshot.openIssues++;
                if (pr && pullNumbers.size() < 10) pullNumbers.add(number);
                if (!pr && "open".equals(state)
                        && (snapshot.targetIssueNumber == 0
                        || updated.compareTo(targetUpdated(snapshot, byNumber)) > 0)) {
                    snapshot.targetIssueNumber = number;
                }

                Entry entry = new Entry();
                entry.id = issue.optLong("id", number);
                entry.number = number;
                entry.kind = pr ? "pr" : "issue";
                entry.title = title;
                entry.body = body.isEmpty() ? title : title + "\n\n" + body;
                entry.createdAt = created;
                entry.updatedAt = updated;
                entry.url = item.url;
                entry.state = state;
                applyAuthor(entry, login(issue), body.isEmpty() ? title : body);
                snapshot.entries.add(entry);
            }

            for (JSONObject comment : commentObjects) {
                String body = scrub(comment.optString("body", ""));
                if (body.trim().isEmpty()) continue;
                Entry entry = new Entry();
                entry.id = comment.optLong("id", 0);
                entry.number = numberFromUrl(comment.optString("issue_url", ""));
                WorkItem item = byNumber.get(entry.number);
                entry.kind = "comment";
                entry.title = item == null ? "" : item.title;
                entry.body = body;
                entry.createdAt = comment.optString("created_at", "");
                entry.updatedAt = comment.optString("updated_at", entry.createdAt);
                entry.url = comment.optString("html_url", "");
                applyAuthor(entry, login(comment), body);
                snapshot.entries.add(entry);
            }

            // PR 상세·리뷰는 검토 결과를 상태 카드와 대화에 함께 보여준다.
            for (int number : pullNumbers) {
                WorkItem item = byNumber.get(number);
                Response prRes = get(token, API + "/pulls/" + number);
                if (prRes.ok() && item != null) {
                    JSONObject pr = new JSONObject(prRes.body);
                    item.draft = pr.optBoolean("draft", false);
                    // merged_at이 JSON null이면 optString이 "null" 문자열을 돌려주므로
                    // isNull로 먼저 가려 열린 PR이 병합으로 오판되지 않게 한다(194).
                    item.merged = PrState.isMerged(pr.optBoolean("merged", false),
                            pr.isNull("merged_at") ? null : pr.optString("merged_at", ""));
                    item.state = pr.optString("state", item.state);
                    JSONObject head = pr.optJSONObject("head");
                    String sha = head == null ? "" : head.optString("sha", "");
                    if (!sha.isEmpty()) {
                        Response checks = get(token, API + "/commits/" + sha + "/check-runs?per_page=30");
                        if (checks.ok()) item.checksSummary = checksSummary(checks.body);
                    }
                }
                Response reviewsRes = get(token, API + "/pulls/" + number + "/reviews?per_page=50");
                if (!reviewsRes.ok()) continue;
                JSONArray reviews = new JSONArray(reviewsRes.body);
                int approved = 0, changes = 0, commented = 0;
                for (int i = 0; i < reviews.length(); i++) {
                    JSONObject review = reviews.optJSONObject(i);
                    if (review == null) continue;
                    String state = review.optString("state", "");
                    if ("APPROVED".equals(state)) approved++;
                    else if ("CHANGES_REQUESTED".equals(state)) changes++;
                    else if ("COMMENTED".equals(state)) commented++;
                    String body = scrub(review.optString("body", ""));
                    Entry entry = new Entry();
                    entry.id = review.optLong("id", 0);
                    entry.number = number;
                    entry.kind = "review";
                    entry.title = item == null ? "" : item.title;
                    entry.state = state;
                    entry.body = reviewLabel(state) + (body.trim().isEmpty() ? "" : "\n\n" + body);
                    entry.createdAt = review.optString("submitted_at", "");
                    entry.updatedAt = entry.createdAt;
                    entry.url = review.optString("html_url", "");
                    applyAuthor(entry, login(review), body);
                    if (!entry.createdAt.isEmpty()) snapshot.entries.add(entry);
                }
                if (item != null && approved + changes + commented > 0) {
                    item.reviewSummary = "승인 " + approved + " · 변경요청 " + changes
                            + " · 댓글 " + commented;
                } else if (item != null) {
                    item.reviewSummary = "아직 없음";
                }
            }

            Response actions = get(token, API + "/actions/runs?per_page=10");
            if (actions.ok()) snapshot.actionsSummary = actionsSummary(actions.body);

            snapshot.entries.sort(Comparator.comparing((Entry e) -> e.createdAt)
                    .thenComparingLong(e -> e.id));
            if (snapshot.entries.size() > 400) {
                snapshot.entries.subList(0, snapshot.entries.size() - 400).clear();
            }
            snapshot.workItems.sort((a, b) -> b.updatedAt.compareTo(a.updatedAt));
            for (Entry entry : snapshot.entries) {
                if (entry.createdAt.compareTo(snapshot.latestActivityAt) > 0) {
                    snapshot.latestActivityAt = entry.createdAt;
                }
            }
            saveCached(app, snapshot);
            updateUnread(app, snapshot);
            saveError(app, "");
            return new Result(snapshot, "");
        } catch (Exception e) {
            String error = "GitHub 협업 대화를 확인하지 못했어요. 네트워크를 확인해주세요.";
            saveError(app, error);
            return new Result(cached, error);
        }
    }

    private static String targetUpdated(Snapshot snapshot, Map<Integer, WorkItem> byNumber) {
        WorkItem item = byNumber.get(snapshot.targetIssueNumber);
        return item == null ? "" : item.updatedAt;
    }

    private static Result failure(Context app, Snapshot cached, int code) {
        String error;
        if (code == 401 || code == 403) {
            error = "개발 협업 토큰이 만료됐거나 권한이 부족해요. cola-agent-dev 전용 토큰을 다시 연결해주세요.";
        } else if (code == 404) {
            error = "비공개 저장소를 찾지 못했어요. 토큰의 저장소가 cola-agent-dev인지 확인해주세요.";
        } else if (code == 429) {
            error = "GitHub 확인 한도에 닿았어요. 잠시 뒤 자동으로 다시 확인할게요.";
        } else {
            error = "GitHub 협업 대화를 확인하지 못했어요. (HTTP " + code + ")";
        }
        saveError(app, error);
        return new Result(cached, error);
    }

    public static void postOwnerComment(Context context, int issueNumber, String text,
                                        PostCallback callback) {
        postComment(context, issueNumber, "[승운님]\n" + text, callback);
    }

    public static void postColaComment(Context context, int issueNumber, String text,
                                       PostCallback callback) {
        postComment(context, issueNumber, "[콜라]\n" + text, callback);
    }

    /**
     * 206: 협업 화면 "업무 시작" 버튼. 실제 요청을 이슈에 전송·기록하고
     * 응답 댓글 ID를 콜백으로 돌려줘 앱이 보관하게 한다. requestKey는
     * 응답 유실 후 재시도에서 같은 요청을 찾아 중복 게시를 막는 키다.
     * 담당자 진행 기록 전에는 진행으로 표시되지 않는다.
     */
    public static void postWorkStartComment(Context context, int issueNumber,
                                            String request, String countsLine,
                                            String requestKey,
                                            PostCallback callback) {
        String clean = request == null ? "" : request.trim();
        if (clean.length() > 3200) clean = clean.substring(0, 3200);
        String key = requestKey == null ? "" : requestKey.trim();
        String body = "[승운님] [업무시작요청] 업무 시작해줘\n\n"
                + (clean.isEmpty()
                        ? "예정·대기 중인 업무 중 우선순위가 높은 것부터 시작해줘."
                        : clean)
                + "\n\n요청 시점 현황: " + (countsLine == null ? "" : countsLine)
                + (key.isEmpty() ? "" : "\n[요청키:" + key + "]")
                + "\nGPT·Muse 각각, 시작하면 같은 이슈에 첫 줄을"
                + " \"이름 | [업무상태:진행중] 요청 <이 댓글 ID>\" 형식으로 남겨주세요."
                + " 요청 ID를 명시한 기록으로만 요청대기가 풀립니다.";
        postComment(context, issueNumber, body, callback, key);
    }

    private static void postComment(Context context, int issueNumber, String text,
                                    PostCallback callback) {
        postComment(context, issueNumber, text, callback, "");
    }

    private static void postComment(Context context, int issueNumber, String text,
                                    PostCallback callback, String dedupeKey) {
        Context app = context.getApplicationContext();
        String clean = text == null ? "" : text.trim();
        String blocked = SuggestionSync.sensitiveBlockReason(clean);
        if (blocked != null) {
            if (callback != null) callback.onDone(false,
                    blocked + " 형태가 있어 올리지 않았어요. 빼고 다시 보내주세요.",
                    issueNumber, 0);
            return;
        }
        if (clean.isEmpty() || clean.length() > 4000) {
            if (callback != null) callback.onDone(false,
                    "1자 이상 4000자 이하로 적어주세요.", issueNumber, 0);
            return;
        }
        new Thread(() -> {
            boolean ok = false;
            long commentId = 0;
            String reason = "올리지 못했어요. 연결을 확인하고 다시 눌러주세요.";
            int target = issueNumber;
            boolean dedupe = dedupeKey != null && !dedupeKey.isEmpty();
            try {
                if (target <= 0 && !dedupe) {
                    Result result = fetchBlocking(app);
                    if (result.snapshot != null) target = result.snapshot.targetIssueNumber;
                }
                if (target <= 0) {
                    // 206: 업무 시작 요청은 대상 이슈를 확정한 뒤에만 보낸다.
                    // 응답 유실 후 대상이 바뀌어 다른 이슈로 재전송되는 것을 막는다.
                    reason = dedupe
                            ? "요청을 남길 이슈를 먼저 확정해주세요. 지금 확인하기를 눌러 불러온 뒤 다시 눌러주세요."
                            : "댓글을 남길 열린 이슈가 없어요.";
                } else {
                    // 206: 응답 유실 후 같은 요청키로 재시도하면 이미 올라간
                    // 요청을 찾아 그 ID를 돌려주고 다시 게시하지 않는다.
                    // 확인 자체가 실패하면 미발견으로 보지 않고 전송을 보류한다.
                    if (dedupe) {
                        commentId = findCommentByRequestKey(app, target, dedupeKey);
                    }
                    if (commentId < 0) {
                        reason = "이미 올린 요청인지 확인하지 못해 중복 방지를 위해"
                                + " 전송을 보류했어요. 연결을 확인하고 다시 눌러주세요.";
                    } else if (commentId > 0) {
                        ok = true;
                    } else {
                        try {
                            JSONObject body = new JSONObject();
                            body.put("body", clean);
                            Response response = request(token(app), "POST",
                                    API + "/issues/" + target + "/comments",
                                    body.toString(), false);
                            ok = response.code == 201;
                            if (ok) {
                                // 206: 응답 ID를 버리지 않는다.
                                try {
                                    commentId = new JSONObject(response.body)
                                            .optLong("id", 0);
                                } catch (Exception ignored) {}
                            } else if (response.code == 401 || response.code == 403
                                    || response.code == 404) {
                                reason = "개발 협업 토큰 권한을 확인해주세요."
                                        + " 이슈 읽기·쓰기 권한이 필요해요.";
                            }
                        } catch (Exception postError) {
                            // 서버 저장 후 응답만 유실됐을 수 있어 아래 재확인으로 합친다.
                            ok = false;
                        }
                        // 206: POST 예외·응답 유실·ID 누락이면 요청키로 재확인한다.
                        if (dedupe && (!ok || commentId <= 0)) {
                            long found = findCommentByRequestKey(
                                    app, target, dedupeKey);
                            if (found > 0) {
                                ok = true;
                                commentId = found;
                            } else {
                                // 양수 ID가 확인되지 않으면 성공이 아니다.
                                // 미확정으로 남겨 키를 유지하고 재시도하게 한다.
                                ok = false;
                                commentId = 0;
                                reason = "요청이 올라갔는지 확인되지 않았어요."
                                        + " 중복 방지를 위해 같은 내용으로 다시 눌러 확인해주세요.";
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                ok = false;
            }
            if (callback != null) {
                callback.onDone(ok, ok ? "" : reason, target, commentId);
            }
        }, "cola-dev-collab-post").start();
    }

    /**
     * 206: 대상 이슈의 모든 댓글 페이지에서 같은 요청키의 업무 시작 요청
     * ID를 찾는다. 없으면 0, 확인 자체가 실패하면 -1(전송 보류 신호)이다.
     * 전체 저장소 최신 100개만 보면 페이지 밖 요청을 놓쳐 중복 게시할 수
     * 있어 대상 이슈를 끝까지 읽는다(GPT 7859721397).
     */
    private static long findCommentByRequestKey(Context app, int target, String key) {
        try {
            for (int page = 1; page <= 30; page++) {
                Response response = get(token(app), API + "/issues/" + target
                        + "/comments?per_page=100&page=" + page);
                if (!response.ok()) return -1;
                JSONArray comments = new JSONArray(response.body);
                for (int i = 0; i < comments.length(); i++) {
                    JSONObject comment = comments.optJSONObject(i);
                    if (comment == null) continue;
                    String body = comment.optString("body", "");
                    if (body.startsWith("[승운님] [업무시작요청]")
                            && key.equals(AgentWorkStatus.requestKeyOf(body))) {
                        long id = comment.optLong("id", 0);
                        return id > 0 ? id : -1; // ID 없는 일치는 불확실이다.
                    }
                }
                if (comments.length() < 100) return 0;
            }
            return -1; // 너무 많아 끝까지 확인 못 하면 보류한다.
        } catch (Exception e) {
            return -1;
        }
    }

    private static void updateUnread(Context app, Snapshot snapshot) {
        SharedPreferences prefs = app.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE);
        String lastRead = prefs.getString(LAST_READ_KEY, "");
        if (lastRead.isEmpty()) {
            // 처음 연결했을 때 옛 대화 전체를 새 글로 세지 않는다.
            prefs.edit().putString(LAST_READ_KEY, snapshot.latestActivityAt)
                    .putInt(UNREAD_KEY, 0).apply();
            return;
        }
        int count = 0;
        for (Entry entry : snapshot.entries) {
            if (!"owner".equals(entry.author) && entry.createdAt.compareTo(lastRead) > 0) count++;
        }
        prefs.edit().putInt(UNREAD_KEY, count).apply();
    }

    private static void saveError(Context app, String error) {
        app.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
                .edit().putString(LAST_ERROR_KEY, error == null ? "" : error).apply();
    }

    private static final Map<String, String[]> ETAG_CACHE = new ConcurrentHashMap<>();

    private static final class Response {
        final int code;
        final String body;
        Response(int code, String body) { this.code = code; this.body = body == null ? "" : body; }
        boolean ok() { return code == 200; }
    }

    private static Response get(String token, String url) throws Exception {
        return request(token, "GET", url, null, true);
    }

    private static Response request(String token, String method, String url,
                                    String jsonBody, boolean useEtag) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        conn.setRequestProperty("User-Agent", "cola-agent-dev-viewer");
        String[] cached = useEtag ? ETAG_CACHE.get(url) : null;
        if (cached != null && !cached[0].isEmpty()) {
            conn.setRequestProperty("If-None-Match", cached[0]);
        }
        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        if (code == 304 && cached != null) return new Response(200, cached[1]);
        InputStream input = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = input == null ? "" : read(input);
        if (useEtag && code == 200) {
            String etag = conn.getHeaderField("ETag");
            ETAG_CACHE.put(url, new String[]{etag == null ? "" : etag, body});
        }
        return new Response(code, body);
    }

    private static String read(InputStream input) throws Exception {
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) out.append(line).append('\n');
        }
        return out.toString();
    }

    private static String login(JSONObject object) {
        JSONObject user = object == null ? null : object.optJSONObject("user");
        return user == null ? "" : user.optString("login", "");
    }

    private static void applyAuthor(Entry entry, String login, String body) {
        entry.login = login == null ? "" : login;
        entry.author = classifyAuthor(login, body);
        entry.authorLabel = authorLabel(entry.author, login);
        entry.officialBotReceipt = AgentWorkStatus.isOfficialBotReceipt(login, body);
    }

    /** 같은 GitHub 계정으로 올라온 글도 본문 앞 서명으로 GPT·Muse·펩시·승운님을 구분한다.
     *  공통 서명 규격은 [이름] 또는 이름 | 이며, 이는 협업 표기이지 별도 인증이 아니다.
     *  개발자 공유 계정 서명은 인증된 모델 신원이 아니다.
     *
     *  <p>주의: 공식 bot 영수증과 영수증 접두사로 시작하는 일반 글은 모두
     *  "github"를 돌려주므로, 이 분류값만으로는 공식 영수증 여부를 구별하지
     *  못한다. 구분이 필요한 UI·downstream은 별도 receipt boolean인
     *  {@link AgentWorkStatus#isOfficialBotReceipt(String, String)}
     *  (Entry.officialBotReceipt)를 함께 써야 하며, authorLabel 표기만 쓰는
     *  경우 공식 판정이 표시/상태 인증을 뜻하지 않는다. */
    public static String classifyAuthor(String login, String body) {
        String text = body == null ? "" : body.trim();
        String head = text.length() > 240 ? text.substring(0, 240) : text;
        String compact = head.replace("*", "").replace("#", "").trim();
        if (compact.startsWith("[승운님]") || compact.startsWith("승운님 직접")
                || compact.startsWith("관리자 요청")) return "owner";
        if (compact.startsWith("[콜라]") || compact.startsWith("콜라입니다")) return "cola";
        // 공식 bot 영수증은 실제 login=github-actions[bot]와 정확한 marker
        // 형태를 함께 확인할 때만 GitHub 자동화로 분류한다. GPT-API·
        // COLA-FREE·COLA-WATCHDOG(-ERROR)·COLA-SUP-FREE·
        // COLA-OPS-RESERVED/HALT/MONTH-CAP·COLA-CHAT-HEARTBEAT 접두사로
        // 시작하는 일반 사람 글도 아래에서 같은
        // "github"가 되므로, 공식 여부는 이 반환값이 아니라 별도 receipt
        // boolean(Entry.officialBotReceipt)으로만 구별한다. 일반 사람 글은
        // GPT로도 bot으로도 덮지 않고 원래 작성자/공유 계정 표기(github +
        // 실제 login)를 유지한다. 상태 증거 제외는
        // AgentWorkStatus.isReceiptHeader가 따로 맡는다.
        if (AgentWorkStatus.isOfficialBotReceipt(login, body)) return "github";
        if (AgentWorkStatus.isReceiptHeader(body)) return "github";
        // 상태 기록 헤더 서명이 정확히 맞는 글은 그 담당자로 분류한다.
        // "[업무상태:진행 중] Muse | 제목"(댓글 7840295364)처럼 상태가
        // 앞에 오는 최초 실제 기록도 여기서 Muse로 이어진다. 인용·설명
        // 글은 statusRecordAgent가 빈 값을 돌려주므로 분류되지 않는다.
        String named = AgentWorkStatus.statusRecordAgent(body);
        if (!named.isEmpty()) return named;
        // 영문 서명은 상태 기록 헤더와 같은 규칙으로 대소문자를 구분하지 않는다.
        String lower = compact.toLowerCase(Locale.ROOT);
        // 이름 언급만으로 작성자로 오인하지 않게 [이름] 또는 이름 | 서명 경계를 요구한다.
        if (compact.startsWith("[펩시]") || lower.startsWith("[pepsi]")
                || compact.startsWith("펩시 |") || compact.startsWith("펩시|")
                || compact.startsWith("[펩시 |") || compact.startsWith("[펩시|")
                || lower.startsWith("[pepsi |") || lower.startsWith("[pepsi|")
                || lower.startsWith("pepsi |") || lower.startsWith("pepsi|")) return "pepsi";
        // 일반 "GPT ..." 접두사만으로는 GPT 작성자로 보지 않는다.
        // 승운님·Muse가 GPT를 언급하며 시작하는 일반 글과 영수증 접두사
        // 글을 GPT로 오인하지 않도록, 명시 서명 경계만 인정한다.
        // "[GPT·Sol → Muse]"(댓글 7840328160)는 명시 상태가 없는 실제
        // 서명이라 작성자 표시만 GPT로 호환하고 상태는 미확인으로 남는다.
        if (lower.startsWith("[gpt]") || lower.startsWith("[gpt |") || lower.startsWith("[gpt|")
                || lower.startsWith("[gpt·sol → muse]")
                || lower.startsWith("gpt |") || lower.startsWith("gpt|")
                || lower.startsWith("gpt →") || lower.startsWith("[gpt → muse]")
                || lower.startsWith("gpt->")) return "gpt";
        if (lower.startsWith("[muse]") || lower.startsWith("[muse |") || lower.startsWith("[muse|")
                || lower.startsWith("muse |") || lower.startsWith("muse|")
                || compact.startsWith("[뮤즈]") || compact.startsWith("뮤즈 |") || compact.startsWith("뮤즈|")
                || lower.startsWith("muse 접근")
                || lower.startsWith("muse 응답") || compact.startsWith("@GPT Muse")
                || compact.startsWith("@GPT 안녕하세요, Muse")
                || lower.startsWith("muse입니다")) return "Muse";
        if (login != null && login.toLowerCase(Locale.ROOT).contains("gpt")) return "gpt";
        if (login != null && login.toLowerCase(Locale.ROOT).contains("Muse")) return "Muse";
        return "github";
    }

    /** 화면 표기용 이름. 이 표기만으로는 공식 bot 영수증 여부를 구별하지
     *  못하고, 공식 판정이 표시/상태 인증을 뜻하지도 않는다. 공유 계정
     *  서명에서 온 GPT·Muse 표기도 인증된 모델 신원이 아니다. */
    public static String authorLabel(String author, String login) {
        if ("gpt".equals(author)) return "GPT";
        if ("Muse".equals(author)) return "Muse";
        if ("owner".equals(author)) return "승운님";
        if ("cola".equals(author)) return "콜라";
        if ("pepsi".equals(author)) return "Pepsi";
        return login == null || login.isEmpty() ? "GitHub" : login;
    }

    public static String workStateLabel(WorkItem item) {
        if (item == null) return "";
        return PrState.label(item.pullRequest, item.state, item.merged, item.draft);
    }

    public static String reviewLabel(String state) {
        if ("APPROVED".equals(state)) return "리뷰 승인";
        if ("CHANGES_REQUESTED".equals(state)) return "리뷰 변경 요청";
        if ("COMMENTED".equals(state)) return "리뷰 댓글";
        if ("DISMISSED".equals(state)) return "리뷰 취소";
        return "리뷰 " + (state == null ? "" : state);
    }

    static String checksSummary(String json) {
        try {
            JSONArray runs = new JSONObject(json).optJSONArray("check_runs");
            if (runs == null || runs.length() == 0) return "아직 없음";
            int success = 0, failure = 0, running = 0;
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run == null) continue;
                String conclusion = run.optString("conclusion", "");
                String status = run.optString("status", "");
                if ("success".equals(conclusion)) success++;
                else if (!conclusion.isEmpty()) failure++;
                else if (!"completed".equals(status)) running++;
            }
            return "성공 " + success + " · 실패 " + failure + " · 진행 " + running;
        } catch (Exception e) {
            return "";
        }
    }

    static String actionsSummary(String json) {
        try {
            JSONArray runs = new JSONObject(json).optJSONArray("workflow_runs");
            if (runs == null || runs.length() == 0) return "실행 기록 없음";
            JSONObject latest = runs.optJSONObject(0);
            if (latest == null) return "";
            String name = scrub(latest.optString("name", "작업"));
            String status = latest.optString("status", "");
            String conclusion = latest.optString("conclusion", "");
            String state = !conclusion.isEmpty() ? conclusion : status;
            if ("success".equals(state)) state = "성공";
            else if ("failure".equals(state)) state = "실패";
            else if ("in_progress".equals(state)) state = "진행 중";
            else if ("queued".equals(state)) state = "대기 중";
            return name + " · " + state + " · "
                    + formatKst(latest.optString("updated_at", ""));
        } catch (Exception e) {
            return "";
        }
    }

    public static String scrub(String text) {
        if (text == null) return "";
        String out = text
                .replaceAll("(?i)(ghp|gho|ghu|ghs|ghr|github_pat|sk|gsk|AIza|xox[baprs])[_\\-]?[A-Za-z0-9_\\-]{8,}", "[지움]")
                .replaceAll("(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}", "Bearer [지움]")
                .replaceAll("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}", "[지움]")
                .replaceAll("01[016789][\\- ]?\\d{3,4}[\\- ]?\\d{4}", "[지움]")
                .replaceAll("\\d{6}[\\- ]?[1-4]\\d{6}", "[지움]");
        return out.length() > 12000 ? out.substring(0, 12000) + "\n…(길어서 줄였어요)" : out;
    }

    static int numberFromUrl(String url) {
        if (url == null) return 0;
        int slash = url.lastIndexOf('/');
        if (slash < 0 || slash == url.length() - 1) return 0;
        try { return Integer.parseInt(url.substring(slash + 1)); }
        catch (Exception e) { return 0; }
    }

    public static long parseIsoMs(String iso) {
        if (iso == null || iso.isEmpty()) return 0;
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            return in.parse(iso).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    public static String formatKst(String iso) {
        if (iso == null || iso.isEmpty()) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = in.parse(iso);
            SimpleDateFormat out = new SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA);
            out.setTimeZone(TimeZone.getTimeZone("Asia/Seoul"));
            return out.format(date);
        } catch (Exception e) {
            return iso;
        }
    }

    public static String dayKst(String iso) {
        if (iso == null || iso.isEmpty()) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = in.parse(iso);
            SimpleDateFormat out = new SimpleDateFormat("yyyy년 M월 d일", Locale.KOREA);
            out.setTimeZone(TimeZone.getTimeZone("Asia/Seoul"));
            return out.format(date);
        } catch (Exception e) {
            return "";
        }
    }

    private static String isoNow() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    private static void saveCached(Context app, Snapshot snapshot) {
        try {
            JSONObject root = new JSONObject();
            root.put("fetchedAt", snapshot.fetchedAt);
            root.put("latestActivityAt", snapshot.latestActivityAt);
            root.put("actionsSummary", snapshot.actionsSummary);
            root.put("openIssues", snapshot.openIssues);
            root.put("openPullRequests", snapshot.openPullRequests);
            root.put("targetIssueNumber", snapshot.targetIssueNumber);
            JSONArray entries = new JSONArray();
            for (Entry e : snapshot.entries) {
                JSONObject item = new JSONObject();
                item.put("id", e.id); item.put("number", e.number); item.put("kind", e.kind);
                item.put("author", e.author); item.put("authorLabel", e.authorLabel);
                item.put("login", e.login);
                item.put("officialBotReceipt", e.officialBotReceipt);
                item.put("title", e.title); item.put("body", e.body);
                item.put("createdAt", e.createdAt); item.put("updatedAt", e.updatedAt);
                item.put("url", e.url); item.put("state", e.state);
                entries.put(item);
            }
            root.put("entries", entries);
            JSONArray works = new JSONArray();
            for (WorkItem w : snapshot.workItems) {
                JSONObject item = new JSONObject();
                item.put("number", w.number); item.put("pullRequest", w.pullRequest);
                item.put("draft", w.draft); item.put("merged", w.merged);
                item.put("title", w.title); item.put("state", w.state);
                item.put("updatedAt", w.updatedAt); item.put("url", w.url);
                item.put("reviewSummary", w.reviewSummary);
                item.put("checksSummary", w.checksSummary);
                works.put(item);
            }
            root.put("workItems", works);
            app.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
                    .edit().putString(CACHE_KEY, root.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static Snapshot loadCached(Context context) {
        try {
            String raw = context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
                    .getString(CACHE_KEY, "");
            if (raw.isEmpty()) return null;
            JSONObject root = new JSONObject(raw);
            Snapshot snapshot = new Snapshot();
            snapshot.fromCache = true;
            snapshot.fetchedAt = root.optString("fetchedAt", "");
            snapshot.latestActivityAt = root.optString("latestActivityAt", "");
            snapshot.actionsSummary = root.optString("actionsSummary", "");
            snapshot.openIssues = root.optInt("openIssues", 0);
            snapshot.openPullRequests = root.optInt("openPullRequests", 0);
            snapshot.targetIssueNumber = root.optInt("targetIssueNumber", 0);
            JSONArray entries = root.optJSONArray("entries");
            if (entries != null) for (int i = 0; i < entries.length(); i++) {
                JSONObject item = entries.optJSONObject(i);
                if (item == null) continue;
                Entry e = new Entry();
                e.id = item.optLong("id", 0); e.number = item.optInt("number", 0);
                e.kind = item.optString("kind", ""); e.author = item.optString("author", "");
                e.authorLabel = item.optString("authorLabel", "");
                e.login = item.optString("login", "");
                e.title = item.optString("title", ""); e.body = item.optString("body", "");
                // 캐시 boolean은 과거 분류값일 뿐 새 공식 확인이 아니므로
                // 그대로 믿지 않는다. raw login과 저장된 본문으로 현재 원장
                // 문법 기준 다시 분류하고, login이 없는 옛 캐시는 false다.
                // 동기화 시각은 snapshot.fetchedAt이 그대로 보존한다.
                e.officialBotReceipt =
                        AgentWorkStatus.isOfficialBotReceipt(e.login, e.body);
                e.createdAt = item.optString("createdAt", "");
                e.updatedAt = item.optString("updatedAt", "");
                e.url = item.optString("url", ""); e.state = item.optString("state", "");
                snapshot.entries.add(e);
            }
            JSONArray works = root.optJSONArray("workItems");
            if (works != null) for (int i = 0; i < works.length(); i++) {
                JSONObject item = works.optJSONObject(i);
                if (item == null) continue;
                WorkItem w = new WorkItem();
                w.number = item.optInt("number", 0);
                w.pullRequest = item.optBoolean("pullRequest", false);
                w.draft = item.optBoolean("draft", false);
                w.merged = item.optBoolean("merged", false);
                w.title = item.optString("title", ""); w.state = item.optString("state", "");
                // 193 캐시에 잘못 저장된 열린 PR의 merged=true를 정리한다(194).
                if ("open".equals(w.state)) w.merged = false;
                w.updatedAt = item.optString("updatedAt", "");
                w.url = item.optString("url", "");
                w.reviewSummary = item.optString("reviewSummary", "");
                w.checksSummary = item.optString("checksSummary", "");
                snapshot.workItems.add(w);
            }
            Collections.sort(snapshot.entries,
                    Comparator.comparing((Entry e) -> e.createdAt).thenComparingLong(e -> e.id));
            return snapshot;
        } catch (Exception e) {
            return null;
        }
    }
}
