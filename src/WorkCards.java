package kr.personalagent.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 채팅 안에 표시되는 백그라운드 작업 카드. messages 테이블에 role=work로 저장한다. */
public final class WorkCards {
    private WorkCards() {}

    private static boolean recoveryDone = false;

    /**
     * 이 프로세스에서 만든 카드. 다른 스레드가 서비스를 띄울 때 도는
     * recoverInterrupted가 실제로 돌고 있는 작업을 중단됨으로 마감하지 않게 한다.
     */
    private static final java.util.Set<Long> LIVE =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /**
     * 앱이 꺼지거나 LMK에 잘린 뒤 다시 시작하면, 남아 있던 진행 중·대기 중 카드를
     * 경과 시간만 늘어나게 두지 않고 중단됨으로 마감한다.
     * 같은 프로세스 안에서는 한 번만 실행해 실제로 도는 작업을 건드리지 않는다.
     */
    public static synchronized int recoverInterrupted(AgentDb db) {
        if (recoveryDone || db == null) return 0;
        recoveryDone = true;
        int recovered = 0;
        for (String[] item : db.workMessages()) {
            try {
                JSONObject card = new JSONObject(item[1]);
                String status = card.optString("status", "");
                if (!"진행 중".equals(status) && !"대기 중".equals(status)) continue;
                long id = Long.parseLong(item[0]);
                if (LIVE.contains(id)) continue;
                card.put("status", "중단됨");
                card.put("detail", "앱이 꺼져 중단됐어요.");
                card.put("summary", "답이 나가지 않았어요. 다시 말해 주시면 새로 시작할게요.");
                card.put("endedAt", System.currentTimeMillis());
                db.updateMessage(id, card.toString());
                recovered++;
            } catch (Exception ignored) {}
        }
        return recovered;
    }

    public static boolean isTerminal(String status) {
        return "완료".equals(status) || "실패".equals(status) || "답변 완료".equals(status)
                || "취소".equals(status) || "취소됨".equals(status) || "중단됨".equals(status)
                || "확인 필요".equals(status)
                || "건의".equals(status);
    }

    public static boolean isActive(String status) {
        return "진행 중".equals(status) || "대기 중".equals(status);
    }


    public static long create(AgentDb db, String title, String detail) {
        JSONObject card = new JSONObject();
        try {
            card.put("title", title == null || title.trim().isEmpty() ? "작업 중" : title.trim());
            card.put("status", "진행 중");
            card.put("detail", detail == null ? "" : detail);
            card.put("summary", "");
            card.put("events", new JSONArray());
            card.put("startedAt", System.currentTimeMillis());
            card.put("endedAt", 0);
            card.put("fileName", "");
            card.put("filePath", "");
            card.put("brain", "");
            card.put("plan", "");
            card.put("actualWork", false);
            card.put("toolCount", 0);
            card.put("verifiedCount", 0);
            card.put("attempts", new JSONArray());
        } catch (Exception ignored) {}
        long cardId = db.addMessage("work", card.toString());
        if (cardId > 0) LIVE.add(cardId);
        return cardId;
    }

    public static JSONObject read(AgentDb db, long id) {
        for (String[] item : db.recentChatItems(500)) {
            if (Long.parseLong(item[0]) == id && "work".equals(item[1])) {
                try { return new JSONObject(item[2]); } catch (Exception ignored) {}
            }
        }
        return new JSONObject();
    }

    /**
     * 125: 중단된 카드를 **같은 행에서** 처음부터 다시 시작할 때.
     * startedAt을 새로 잡아 "30분 지남"처럼 보이지 않게 하고, summary·endedAt을 비운다.
     */
    public static void restart(AgentDb db, long id, String detail) {
        if (db == null || id <= 0) return;
        JSONObject card = read(db, id);
        try {
            card.put("status", "진행 중");
            card.put("detail", detail == null ? "다시 시작했어요." : detail);
            card.put("summary", "");
            card.put("startedAt", System.currentTimeMillis());
            card.put("endedAt", 0);
        } catch (Exception ignored) {}
        LIVE.add(id);
        db.updateMessage(id, card.toString());
    }

    public static void update(AgentDb db, long id, String status, String detail,
                              String summary, File file) {
        JSONObject card = read(db, id);
        try {
            if (status != null) card.put("status", status);
            if (detail != null) card.put("detail", detail);
            if (summary != null) card.put("summary", summary);
            if (file != null) {
                card.put("fileName", file.getName());
                card.put("filePath", file.getAbsolutePath());
            }
            if (isTerminal(status)) {
                card.put("endedAt", System.currentTimeMillis());
            }
        } catch (Exception ignored) {}
        if (isTerminal(status)) LIVE.remove(id);
        db.updateMessage(id, card.toString());
    }

    /** 187: 진행 표시용 시도 기록. actualWork를 올리지 않는다. */
    public static void markToolAttempt(AgentDb db, long id, String toolName) {
        if (id <= 0) return;
        JSONObject card = read(db, id);
        try {
            if (toolName != null && !toolName.trim().isEmpty()) card.put("lastTool", toolName.trim());
        } catch (Exception ignored) {}
        db.updateMessage(id, card.toString());
    }

    /**
     * 구형 오버로드. evidence가 없으므로 검증 성공으로 집계하지 않고
     * 시도 기록만 남긴다(191 GPT 검토 필수수정 2).
     */
    public static void recordToolResult(AgentDb db, long id, ToolLoop187.Result r) {
        recordToolResult(db, id, r, null, null);
    }

    /**
     * 191 A단계: StepVerdict와 경험 식별자를 함께 기록한다.
     * attempts JSON에 필드만 추가하므로 기존 카드와 호환된다(없는 필드는 기본값).
     * evidence는 실제 실행 결과 근거만 들어가며, 근거 없는 VERIFIED는 세지 않는다.
     */
    public static void recordToolResult(AgentDb db, long id, Verifier.StepVerdict v) {
        if (v == null) return;
        recordToolResult(db, id, v.toResult(), v, v.ids);
    }

    private static void recordToolResult(AgentDb db, long id, ToolLoop187.Result r,
                                         Verifier.StepVerdict v, ExperienceIds ids) {
        if (id <= 0 || r == null) return;
        JSONObject card = read(db, id);
        try {
            JSONArray attempts = card.optJSONArray("attempts");
            if (attempts == null) attempts = new JSONArray();
            JSONObject a = new JSONObject();
            a.put("tool", r.tool); a.put("signature", r.signature);
            // 191 GPT 검토 필수수정 2: StepVerdict(evidence) 없는 구형 호출은
            // r.verified()여도 검증 성공으로 기록·집계하지 않는다.
            boolean countedVerified = v != null && v.verified();
            a.put("risk", r.risk.name());
            a.put("status", r.verified() && !countedVerified
                    ? ToolLoop187.Status.UNVERIFIED.name() : r.status.name());
            a.put("failure", r.failure.name()); a.put("retryable", r.retryable);
            a.put("at", System.currentTimeMillis());
            if (ids != null) {
                a.put("taskId", ids.taskId);
                a.put("planId", ids.planId);
                a.put("planVersion", ids.planVersion);
                a.put("stepId", ids.stepId);
                a.put("attemptNo", ids.attemptNo);
                a.put("toolVersion", ids.toolVersion);
                a.put("modelId", ids.modelId);
                a.put("modelVersion", ids.modelVersion);
                a.put("idempotencyKey", ids.idempotencyKey(r.signature));
            }
            if (v != null) {
                a.put("evidence", v.evidence);
                a.put("verifyMethod", v.verifyMethod.name());
                a.put("verifiedAt", v.verifiedAt);
                a.put("sideEffects", v.sideEffects);
            }
            attempts.put(a);
            while (attempts.length() > 32) attempts.remove(0);
            card.put("attempts", attempts);
            card.put("toolCount", card.optInt("toolCount", 0) + 1);
            if (r.verified()) {
                // evidence 있는 StepVerdict로 확인된 경우에만 실제 작업으로 센다.
                if (countedVerified) {
                    card.put("actualWork", true);
                    card.put("verifiedCount", card.optInt("verifiedCount", 0) + 1);
                }
            }
            if (r.tool != null && !r.tool.trim().isEmpty()) card.put("lastTool", r.tool.trim());
        } catch (Exception ignored) {}
        db.updateMessage(id, card.toString());
    }

    /**
     * 옛 호출 호환. 191부터 실제 실행 결과 근거가 없으므로 검증 완료로
     * 세지 않고 시도 기록만 남긴다. 진행 표시는 markToolAttempt를 쓴다.
     */
    public static void markToolExecuted(AgentDb db, long id, String toolName) {
        recordToolResult(db, id, Verifier.verify(null, toolName, "", "", ""));
    }

    public static boolean hasActualWork(AgentDb db, long id) {
        if (id <= 0) return false;
        JSONObject card = read(db, id);
        if (!card.optString("filePath", "").isEmpty()) return true;
        JSONArray attempts = card.optJSONArray("attempts");
        if (attempts != null && attempts.length() > 0) {
            return card.optInt("verifiedCount", 0) > 0;
        }
        // 187 이전 카드 호환
        return card.optBoolean("actualWork", false) || card.optInt("toolCount", 0) > 0;
    }

    public static boolean hasUnverifiedAttempts(AgentDb db, long id) {
        if (id <= 0) return false;
        JSONObject card = read(db, id);
        JSONArray attempts = card.optJSONArray("attempts");
        return attempts != null && attempts.length() > 0
                && card.optInt("verifiedCount", 0) == 0;
    }

    public static void setBrain(AgentDb db, long id, String brain) {
        if (id <= 0 || brain == null || brain.trim().isEmpty()) return;
        JSONObject card = read(db, id);
        if (brain.equals(card.optString("brain", ""))) return;
        try { card.put("brain", brain); } catch (Exception ignored) {}
        db.updateMessage(id, card.toString());
    }

    public static void setPlan(AgentDb db, long id, String plan) {
        if (id <= 0 || plan == null || plan.trim().isEmpty()) return;
        JSONObject card = read(db, id);
        try { card.put("plan", plan.trim()); } catch (Exception ignored) {}
        db.updateMessage(id, card.toString());
    }

    public static void addEvent(AgentDb db, long id, String event) {
        if (id <= 0 || event == null || event.trim().isEmpty()) return;
        JSONObject card = read(db, id);
        try {
            JSONArray events = card.optJSONArray("events");
            if (events == null) events = new JSONArray();
            for (int i = 0; i < events.length(); i++) {
                if (event.equals(events.optString(i))) return;
            }
            events.put(event);
            while (events.length() > 8) events.remove(0);
            card.put("events", events);
            card.put("detail", event);
        } catch (Exception ignored) {}
        db.updateMessage(id, card.toString());
    }

    public static File saveResultFile(Context context, String title, String content) {
        try {
            File dir = new File(context.getFilesDir(), "work_results");
            if (!dir.exists()) dir.mkdirs();
            String safe = (title == null ? "작업 결과" : title)
                    .replaceAll("[^가-힣a-zA-Z0-9 _-]", "").trim();
            if (safe.isEmpty()) safe = "작업 결과";
            if (safe.length() > 36) safe = safe.substring(0, 36).trim();
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.KOREA).format(new Date());
            File file = new File(dir, safe + "-" + stamp + ".md");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
            return file;
        } catch (Exception e) {
            return null;
        }
    }
}
