package kr.personalagent.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public final class AgentDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "personal_agent.db";
    private static final int DB_VERSION = 1;

    public AgentDb(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, body TEXT NOT NULL, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE memories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, body TEXT NOT NULL, source TEXT, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE tasks (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, body TEXT, status TEXT NOT NULL, " +
                "run_at INTEGER, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE approvals (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, body TEXT NOT NULL, status TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, decided_at INTEGER)");
        db.execSQL("CREATE TABLE audit (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, event TEXT NOT NULL, detail TEXT, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE notifications (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, package_name TEXT, title TEXT, body TEXT, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE screen_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, package_name TEXT, summary TEXT, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE mini_apps (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, description TEXT, html TEXT NOT NULL, " +
                "version INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE mini_app_data (" +
                "mini_app_id INTEGER NOT NULL, key TEXT NOT NULL, value TEXT, PRIMARY KEY(mini_app_id, key))");
        db.execSQL("CREATE TABLE knowledge (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, source TEXT, summary TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)");
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        // 비서끼리의 대화 전체 기록. 두뇌(서버/폰/업체)가 바뀌어도 폰에 남는다.
        db.execSQL("CREATE TABLE IF NOT EXISTS secretary_messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, sender TEXT NOT NULL, recipient TEXT, "
                + "body TEXT NOT NULL, brain TEXT, stamp TEXT, hash TEXT UNIQUE, "
                + "created_at INTEGER NOT NULL)");
    }

    /** 비서 대화 한 건을 로컬 DB에 저장한다. 같은 메시지는 해시로 한 번만. */
    public void saveSecretaryMessage(String sender, String recipient, String body,
                                     String brain, String stamp) {
        if (body == null || body.trim().isEmpty()) return;
        String clean = SuggestionSync.scrubPublic(body);
        if (clean.isEmpty()) return;
        // 중복 판정 정규화: 수신·두뇌 표기를 떼고 보낸 사람 표기를 통일한다.
        // 로컬 전송 기록과 원격 mailbox.md 기록이 같은 메시지로 판정돼 한 번만 저장된다.
        String normalized = MailboxSender.normalizeBody(clean);
        String senderKey = sender == null ? "" : sender.trim();
        if ("cola".equals(senderKey)) senderKey = "콜라";
        if ("pickle".equals(senderKey)) senderKey = "피클";
        // 이미 저장된 중복(정규화 전 해시로 들어간 것 포함)을 정리한다.
        try (Cursor existing = getReadableDatabase().query("secretary_messages",
                new String[]{"id", "sender", "body", "brain"}, null, null, null, null, "id ASC")) {
            boolean kept = false;
            while (existing.moveToNext()) {
                String oldSender = existing.getString(1);
                if ("cola".equals(oldSender)) oldSender = "콜라";
                if ("pickle".equals(oldSender)) oldSender = "피클";
                if (!senderKey.equals(oldSender)) continue;
                if (!normalized.equals(MailboxSender.normalizeBody(existing.getString(2)))) continue;
                if (!kept) {
                    kept = true;
                    String oldBrain = existing.getString(3);
                    if ((oldBrain == null || oldBrain.isEmpty()) && brain != null && !brain.isEmpty()) {
                        ContentValues brainValues = new ContentValues();
                        brainValues.put("brain", brain);
                        getWritableDatabase().update("secretary_messages", brainValues,
                                "id=?", new String[]{String.valueOf(existing.getLong(0))});
                    }
                } else {
                    getWritableDatabase().delete("secretary_messages", "id=?",
                            new String[]{String.valueOf(existing.getLong(0))});
                }
            }
            if (kept) return;
        } catch (Exception ignored) {}
        String hash;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(
                    (senderKey + "|" + normalized)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            hash = hex.toString();
        } catch (Exception e) {
            hash = String.valueOf((senderKey + normalized).hashCode());
        }
        ContentValues values = new ContentValues();
        values.put("sender", sender);
        values.put("recipient", recipient == null ? "" : recipient);
        values.put("body", clean);
        values.put("brain", brain == null ? "" : brain);
        values.put("stamp", stamp == null ? "" : stamp);
        values.put("hash", hash);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(
                "secretary_messages", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    /** 최근 비서 대화 요약(지식·프롬프트용). */
    public String recentSecretarySummary(int limit) {
        StringBuilder out = new StringBuilder();
        try (Cursor cursor = getReadableDatabase().query(
                "secretary_messages", new String[]{"sender", "stamp", "body"},
                null, null, null, null, "id DESC", String.valueOf(limit))) {
            java.util.List<String> lines = new ArrayList<>();
            while (cursor.moveToNext()) {
                lines.add(0, "[" + cursor.getString(1) + "] " + cursor.getString(0)
                        + ": " + cursor.getString(2));
            }
            for (String line : lines) out.append(line).append("\n");
        } catch (Exception ignored) {}
        return out.toString().trim();
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v0.1: future migrations must preserve the owner's local data.
    }

    public long addMessage(String role, String body) {
        ContentValues values = new ContentValues();
        values.put("role", role);
        values.put("body", body);
        values.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("messages", null, values);
    }

    /** 마지막 행과 같은 role·body면 넣지 않는다(실패 말풍선 중복 방지). 넣었으면 true. */
    public boolean addMessageIfNotLast(String role, String body) {
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"role", "body"}, null, null, null, null, "id DESC", "1")) {
            if (cursor.moveToFirst()
                    && role.equals(cursor.getString(0)) && body.equals(cursor.getString(1))) {
                return false;
            }
        }
        addMessage(role, body);
        return true;
    }

    public List<String> recentMessages(int limit) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"role", "body"}, "role NOT IN ('work','system')", null, null, null,
                "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                // 145 피클: owner:/agent: 라벨을 모델이 흉내 내지 않게 한국어로 바꾼다.
                String role = cursor.getString(0);
                String label = "owner".equals(role) ? "사용자" : "agent".equals(role) ? "콜라" : role;
                String body = cursor.getString(1);
                if (body == null || body.trim().isEmpty()) continue;
                // 진단 줄(초 걸렸어요)을 프롬프트에 넣으면 모델이 베낀다. 컷한다.
                StringBuilder clean = new StringBuilder();
                for (String line : body.split("\n")) {
                    if (line.contains("초 걸렸어요")) continue;
                    if (clean.length() > 0) clean.append(" ");
                    clean.append(line.trim());
                }
                if (clean.length() == 0) continue;
                result.add(0, label + ": " + clean);
            }
        }
        return result;
    }

    /** 채팅 화면용 최근 항목. 작업 카드(role=work)도 포함한다. */
    public List<String[]> recentChatItems(int limit) {
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"id", "role", "body", "created_at"},
                null, null, null, null, "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                result.add(0, new String[]{
                        String.valueOf(cursor.getLong(0)),
                        cursor.getString(1),
                        cursor.getString(2),
                        String.valueOf(cursor.getLong(3))});
            }
        }
        return result;
    }

    private static final String SYSTEM_NOTICE_WHERE =
            "role='system' OR (role='agent' AND ("
                    + "body LIKE '새 버전 %이 있어요%' OR body LIKE '새 버전 %가 있어요%' "
                    + "OR body LIKE '업데이트 설치가 완료됐어요%' "
                    + "OR body LIKE '업데이트 확인 중이에요%' "
                    + "OR body LIKE '%대화에 새 메시지가 왔어요%' "
                    + "OR body LIKE '%에게 답장했어요 (%'))";

    /** 정리 전에 지울 시스템 알림 기록 개수. */
    public int countSystemNotices() {
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"COUNT(*)"}, SYSTEM_NOTICE_WHERE, null, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** 시스템 알림 기록만 정리한다. 사용자 대화·기억은 건드리지 않는다. */
    public int deleteSystemNotices() {
        return getWritableDatabase().delete("messages", SYSTEM_NOTICE_WHERE, null);
    }

    /** 작업 카드 전체. 앱 재시작 복구에서 중단된 카드를 마감할 때 쓴다. */
    public List<String[]> workMessages() {
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"id", "body"}, "role='work'", null, null, null, "id ASC")) {
            while (cursor.moveToNext()) {
                result.add(new String[]{String.valueOf(cursor.getLong(0)), cursor.getString(1)});
            }
        } catch (Exception ignored) {}
        return result;
    }

    /** 메인 채팅 말풍선·작업카드 한 건 삭제(111, 승운님 요청). */
    public int deleteMessage(long id) {
        return getWritableDatabase().delete("messages", "id=?",
                new String[]{String.valueOf(id)});
    }

    public void updateMessage(long id, String body) {
        ContentValues values = new ContentValues();
        values.put("body", body);
        getWritableDatabase().update("messages", values, "id=?",
                new String[]{String.valueOf(id)});
    }

    public long addMemory(String body, String source) {
        if (body == null || body.trim().isEmpty()) return -1;
        // 중복 병합: 같은 내용이 이미 있으면 새로 쌓지 않는다.
        String normalized = body.replaceAll("\\s+", "");
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"id", "body"}, null, null, null, null, "id DESC", "200")) {
            while (cursor.moveToNext()) {
                String existing = cursor.getString(1);
                if (existing != null && existing.replaceAll("\\s+", "").equals(normalized)) {
                    return cursor.getLong(0);
                }
            }
        } catch (Exception ignored) {}
        ContentValues values = new ContentValues();
        values.put("body", body);
        values.put("source", source);
        values.put("created_at", System.currentTimeMillis());
        long id = getWritableDatabase().insert("memories", null, values);
        if (id > 0) audit("memory_saved", body);
        return id;
    }

    /**
     * 187 거짓 완료 차단: 저장했다고 말하기 전에 같은 기억 행을 DB에서
     * 다시 읽어 확인한다. insert 반환값만으로 완료를 말하지 않는다.
     */
    public boolean verifyMemorySaved(String body) {
        if (body == null || body.trim().isEmpty()) return false;
        String normalized = body.replaceAll("\\s+", "");
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"body"}, null, null, null, null, "id DESC", "500")) {
            while (cursor.moveToNext()) {
                String existing = cursor.getString(0);
                if (existing != null
                        && existing.replaceAll("\\s+", "").equals(normalized)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** 187: 저장 + 재읽기 검증까지 끝난 경우에만 true. */
    public boolean addMemoryVerified(String body, String source) {
        return addMemory(body, source) > 0 && verifyMemorySaved(body);
    }

    public List<String> recentMemories(int limit) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"body"}, null, null, null, null,
                "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    /** 기억을 내용으로 찾는다. 최근순. */
    public List<String> searchMemories(String query, int limit) {
        List<String> result = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        String selection = q.isEmpty() ? null : "body LIKE ?";
        String[] args = q.isEmpty() ? null : new String[]{"%" + q + "%"};
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"body", "source"}, selection, args, null, null,
                "id DESC", String.valueOf(Math.max(1, limit)))) {
            while (cursor.moveToNext() && result.size() < limit) {
                String body = cursor.getString(0);
                String source = cursor.getString(1);
                if (body != null) result.add("owner_correction".equals(source)
                        ? "[최신·이전 기억 대체] " + body : body);
            }
        } catch (Exception ignored) {}
        return result;
    }

    /**
     * 165 피클 처방: 대화 프롬프트용 기억. 우편함·인수인계·미니앱 출처의
     * 학습문이 최신 기억 자리를 차지해 회상 환각·이름 미답변을 만들던 것을 막는다.
     */
    public List<String> searchOwnerMemories(String query, int limit) {
        List<String> result = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        String selection = "(source IS NULL OR (source NOT LIKE 'mailbox:%'"
                + " AND source NOT LIKE 'handover:%' AND source NOT LIKE 'miniapp:%'))"
                + (q.isEmpty() ? "" : " AND body LIKE ?");
        String[] args = q.isEmpty() ? null : new String[]{"%" + q + "%"};
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"body", "source"}, selection, args, null, null,
                "id DESC", String.valueOf(Math.max(1, limit)))) {
            while (cursor.moveToNext() && result.size() < limit) {
                String body = cursor.getString(0);
                String source = cursor.getString(1);
                if (body != null) result.add("owner_correction".equals(source)
                        ? "[최신·이전 기억 대체] " + body : body);
            }
        } catch (Exception ignored) {}
        return result;
    }

    /**
     * 185 구조 개조: 사실 질문용 전체 기억 검색. searchOwnerMemories는
     * 우편함·인수인계·미니앱 출처를 빼서, 그쪽에만 적힌 사실(이름 등)을
     * 영원히 못 찾았다. 사실 질문은 출처를 가리지 않고 찾되, 호출 쪽이
     * 주인 기억을 먼저 본다.
     */
    public List<String> searchAllMemories(String query, int limit) {
        return searchMemories(query, limit);
    }

    /** 기억 수정: oldText를 포함하는 가장 최근 기억을 newText로 바꾼다. */
    public boolean updateMemoryBySearch(String oldText, String newText) {
        if (oldText == null || oldText.trim().isEmpty()
                || newText == null || newText.trim().isEmpty()) return false;
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"id", "body"}, null, null, null, null, "id DESC", null)) {
            while (cursor.moveToNext()) {
                String body = cursor.getString(1);
                if (body != null && body.contains(oldText.trim())) {
                    ContentValues values = new ContentValues();
                    values.put("body", newText.trim());
                    values.put("source", "owner_correction");
                    values.put("created_at", System.currentTimeMillis());
                    getWritableDatabase().update("memories", values, "id=?",
                            new String[]{String.valueOf(cursor.getLong(0))});
                    audit("memory_corrected", oldText + " -> " + newText);
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** 기억 삭제: text를 포함하는 기억을 지운다. 지운 개수 반환. */
    public int deleteMemoryBySearch(String text) {
        if (text == null || text.trim().isEmpty()) return 0;
        int deleted = 0;
        try (Cursor cursor = getReadableDatabase().query(
                "memories", new String[]{"id", "body"}, null, null, null, null, "id DESC", null)) {
            while (cursor.moveToNext()) {
                String body = cursor.getString(1);
                if (body != null && body.contains(text.trim())) {
                    deleted += getWritableDatabase().delete("memories", "id=?",
                            new String[]{String.valueOf(cursor.getLong(0))});
                }
            }
        } catch (Exception ignored) {}
        if (deleted > 0) audit("memory_deleted", text);
        return deleted;
    }

    /** 이름이 같은 미니앱 id. 없으면 -1. */
    public long findMiniAppByName(String name) {
        if (name == null) return -1;
        try (Cursor cursor = getReadableDatabase().query(
                "mini_apps", new String[]{"id"}, "name=?",
                new String[]{name.trim()}, null, null, "updated_at DESC", "1")) {
            if (cursor.moveToFirst()) return cursor.getLong(0);
        } catch (Exception ignored) {}
        return -1;
    }

    /** 미니앱 수정: html/설명을 바꾸고 버전을 올린다. 데이터(mini_app_data)는 유지. */
    public int updateMiniApp(long id, String description, String html) {
        int version = 1;
        try (Cursor cursor = getReadableDatabase().query(
                "mini_apps", new String[]{"version"}, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) version = cursor.getInt(0) + 1;
        } catch (Exception ignored) {}
        ContentValues values = new ContentValues();
        if (description != null) values.put("description", description);
        if (html != null) values.put("html", html);
        values.put("version", version);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("mini_apps", values, "id=?",
                new String[]{String.valueOf(id)});
        audit("mini_app_updated", "id=" + id + " v" + version);
        return version;
    }

    /** 미니앱 데이터 키 목록. localStorage 키 구조 확인용. */
    public List<String> miniAppDataKeys(long miniAppId) {
        List<String> keys = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "mini_app_data", new String[]{"key"}, "mini_app_id=?",
                new String[]{String.valueOf(miniAppId)}, null, null, "key ASC")) {
            while (cursor.moveToNext()) keys.add(cursor.getString(0));
        } catch (Exception ignored) {}
        return keys;
    }

    public void deleteMiniAppData(long miniAppId, String key) {
        getWritableDatabase().delete("mini_app_data", "mini_app_id=? AND key=?",
                new String[]{String.valueOf(miniAppId), key});
    }

    public long addTask(String title, String body, long runAt) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("title", title);
        values.put("body", body);
        values.put("status", "scheduled");
        values.put("run_at", runAt);
        values.put("created_at", now);
        values.put("updated_at", now);
        long id = getWritableDatabase().insert("tasks", null, values);
        audit("task_created", title + " / " + body);
        return id;
    }

    public String[] taskDetails(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "tasks", new String[]{"title", "body", "status", "run_at"}, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                return new String[]{cursor.getString(0),
                        cursor.getString(1) == null ? "" : cursor.getString(1),
                        cursor.getString(2),
                        cursor.isNull(3) ? "0" : String.valueOf(cursor.getLong(3))};
            }
        }
        return null;
    }

    public void rescheduleTask(long id, long runAt) {
        ContentValues values = new ContentValues();
        values.put("status", "scheduled");
        values.put("run_at", runAt);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", values, "id=?", new String[]{String.valueOf(id)});
        audit("task_rescheduled", "taskId=" + id + " runAt=" + runAt);
    }

    public String lastAgentMessage() {
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"body"}, "role='agent'", null, null, null,
                "id DESC", "1")) {
            if (cursor.moveToFirst()) return cursor.getString(0);
        }
        return "";
    }

    public void updateTaskStatus(long id, String status) {
        ContentValues values = new ContentValues();
        values.put("status", status);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", values, "id=?", new String[]{String.valueOf(id)});
        audit("task_" + status, "taskId=" + id);
    }

    public String taskTitle(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "tasks", new String[]{"title", "body"}, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                String body = cursor.getString(1);
                return cursor.getString(0) + (body == null || body.isEmpty() ? "" : "\n" + body);
            }
        }
        return "예약 작업";
    }

    public List<long[]> pendingTasks() {
        List<long[]> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "tasks", new String[]{"id", "run_at"}, "status=? AND run_at IS NOT NULL",
                new String[]{"scheduled"}, null, null, "run_at ASC")) {
            while (cursor.moveToNext()) {
                result.add(new long[]{cursor.getLong(0), cursor.getLong(1)});
            }
        }
        return result;
    }


    public java.util.List<String[]> listTasks() {
        java.util.List<String[]> result = new java.util.ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "tasks", new String[]{"id", "title", "body", "status", "run_at"},
                "status IN ('scheduled','running')", null, null, null, "run_at ASC")) {
            while (cursor.moveToNext()) {
                result.add(new String[]{String.valueOf(cursor.getLong(0)), cursor.getString(1),
                        cursor.getString(2) == null ? "" : cursor.getString(2),
                        cursor.getString(3), String.valueOf(cursor.getLong(4))});
            }
        } catch (Exception ignored) {}
        return result;
    }

    /** 165: 가장 최근에 만든 예약 id. "방금 예약한 거 취소" 맥락 연결용. 없으면 -1. */
    public long latestScheduledTaskId() {
        try (Cursor cursor = getReadableDatabase().query(
                "tasks", new String[]{"id"}, "status IN ('scheduled','running')",
                null, null, null, "id DESC", "1")) {
            if (cursor.moveToFirst()) return cursor.getLong(0);
        } catch (Exception ignored) {}
        return -1L;
    }

    public boolean deleteTask(long id) {
        int rows = getWritableDatabase().delete("tasks", "id=?", new String[]{String.valueOf(id)});
        if (rows > 0) audit("task_deleted", "taskId=" + id);
        return rows > 0;
    }

    public boolean updateTask(long id, String title, String body, long runAt) {
        ContentValues values = new ContentValues();
        if (title != null && !title.isEmpty()) values.put("title", title);
        if (body != null && !body.isEmpty()) values.put("body", body);
        if (runAt > 0) values.put("run_at", runAt);
        values.put("status", "scheduled");
        values.put("updated_at", System.currentTimeMillis());
        int rows = getWritableDatabase().update("tasks", values, "id=?", new String[]{String.valueOf(id)});
        if (rows > 0) audit("task_updated", "taskId=" + id);
        return rows > 0;
    }

    public long addApproval(String title, String body) {
        ContentValues values = new ContentValues();
        values.put("title", title);
        values.put("body", body);
        values.put("status", "pending");
        values.put("created_at", System.currentTimeMillis());
        long id = getWritableDatabase().insert("approvals", null, values);
        audit("approval_requested", title + " / " + body);
        return id;
    }

    public void decideApproval(long id, boolean approved) {
        ContentValues values = new ContentValues();
        values.put("status", approved ? "approved" : "rejected");
        values.put("decided_at", System.currentTimeMillis());
        getWritableDatabase().update("approvals", values, "id=?", new String[]{String.valueOf(id)});
        audit(approved ? "approval_approved" : "approval_rejected", "approvalId=" + id);
    }

    public void addNotification(String packageName, String title, String body) {
        ContentValues values = new ContentValues();
        values.put("package_name", packageName);
        values.put("title", title);
        values.put("body", body);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("notifications", null, values);
    }

    public java.util.List<String> recentNotifications(int limit) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().query("notifications",
                new String[]{"package_name", "title", "body"}, null, null, null, null, "id DESC", String.valueOf(limit * 6))) {
            while (c.moveToNext() && out.size() < limit) {
                String pkg = c.isNull(0) ? "" : c.getString(0);
                // 자기 앱(콜라)과 시스템 알림은 제외
                if (pkg.equals("kr.personalagent.app") || pkg.equals("android")
                        || pkg.equals("com.android.systemui")) continue;
                String title = c.isNull(1) ? "" : c.getString(1).trim();
                String body = c.isNull(2) ? "" : c.getString(2).trim();
                if (title.contains("스크린샷") || body.contains("스크린샷 저장")
                        || body.contains("스크린샷을 보려면")) continue;
                String key = title + "|" + body;
                if (!seen.add(key)) continue; // 중복 제거
                if (body.length() > 80) body = body.substring(0, 80) + "…";
                out.add((title.isEmpty() ? pkg : title) + (body.isEmpty() ? "" : ": " + body));
            }
        } catch (Exception ignored) {}
        return out; // 최신순, 최대 limit개
    }

    public void addScreenEvent(String packageName, String summary) {
        ContentValues values = new ContentValues();
        values.put("package_name", packageName);
        values.put("summary", summary);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("screen_events", null, values);
    }

    public long addMiniApp(String name, String description, String html) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("description", description);
        values.put("html", html);
        values.put("version", 1);
        values.put("created_at", now);
        values.put("updated_at", now);
        long id = getWritableDatabase().insert("mini_apps", null, values);
        audit("mini_app_created", name);
        return id;
    }

    public List<String[]> listMiniApps() {
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "mini_apps", new String[]{"id", "name", "description", "version"},
                null, null, null, null, "updated_at DESC")) {
            while (cursor.moveToNext()) {
                result.add(new String[]{
                        String.valueOf(cursor.getLong(0)),
                        cursor.getString(1),
                        cursor.getString(2) == null ? "" : cursor.getString(2),
                        String.valueOf(cursor.getInt(3))
                });
            }
        }
        return result;
    }

    public String[] getMiniApp(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "mini_apps", new String[]{"name", "description", "html"},
                "id=?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                return new String[]{cursor.getString(0), cursor.getString(1), cursor.getString(2)};
            }
        }
        return null;
    }

    public void deleteMiniApp(long id) {
        getWritableDatabase().delete("mini_app_data", "mini_app_id=?", new String[]{String.valueOf(id)});
        getWritableDatabase().delete("mini_apps", "id=?", new String[]{String.valueOf(id)});
        audit("mini_app_deleted", "id=" + id);
    }

    public void saveMiniAppData(long miniAppId, String key, String value) {
        ContentValues values = new ContentValues();
        values.put("mini_app_id", miniAppId);
        values.put("key", key);
        values.put("value", value);
        getWritableDatabase().insertWithOnConflict(
                "mini_app_data", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public String loadMiniAppData(long miniAppId, String key) {
        try (Cursor cursor = getReadableDatabase().query(
                "mini_app_data", new String[]{"value"},
                "mini_app_id=? AND key=?",
                new String[]{String.valueOf(miniAppId), key}, null, null, null)) {
            if (cursor.moveToFirst()) return cursor.getString(0);
        }
        return "";
    }

    public long addKnowledge(String title, String source, String summary) {
        ContentValues values = new ContentValues();
        values.put("title", title);
        values.put("source", source);
        values.put("summary", summary);
        values.put("created_at", System.currentTimeMillis());
        long id = getWritableDatabase().insert("knowledge", null, values);
        addMemory("학습: " + title + " - " + summary, source);
        audit("knowledge_saved", title + " / " + source);
        return id;
    }

    public List<String> recentKnowledge(int limit) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"title", "source", "summary"},
                null, null, null, null, "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                String title = cursor.getString(0);
                String source = cursor.getString(1);
                String summary = cursor.getString(2);
                if (source != null && source.startsWith("app:")) {
                    // 앱 지식은 패키지명 대신 분석 요약을 보여준다.
                    String shown = summary.length() > 1200
                            ? summary.substring(0, 1200) + "…" : summary;
                    result.add(title + "\n" + shown);
                } else {
                    result.add(title + "\n출처: " + source + "\n" + summary);
                }
            }
        }
        return result;
    }

    /**
     * 학습 탭에 보여 줄 지식만 최근순으로 돌려준다({title, source, summary}).
     * 우편함·인수인계 같은 내부 기록(mailbox:*·handover:*)은 두뇌 참고용으로만 남기고
     * 사용자 학습 목록에는 내보내지 않는다2026-12-15 승운님 지적: "출처: mailbox:pickle:…"가
     * 날것으로 보이던 문제). 앱 학습(app:)은 포함한다.
     */
    public List<String[]> recentLearnedItems(int limit) {
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"title", "source", "summary"},
                "source IS NULL OR (source NOT LIKE 'mailbox:%' "
                        + "AND source NOT LIKE 'handover:%' AND source NOT LIKE 'miniapp:%')",
                null, null, null, "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                String title = cursor.getString(0);
                String source = cursor.getString(1) == null ? "" : cursor.getString(1);
                String summary = cursor.getString(2) == null ? "" : cursor.getString(2);
                if (title == null || title.trim().isEmpty()) continue;
                result.add(new String[]{title.trim(), source, summary.trim()});
            }
        }
        return result;
    }

    /** 앱 지식이 아닌 일반 학습 지식만 최근순으로 돌려준다. */
    public List<String> recentNonAppKnowledge(int limit) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"title", "source", "summary"},
                "source IS NULL OR source NOT LIKE 'app:%'", null, null, null,
                "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0) + "\n출처: " + cursor.getString(1) +
                        "\n" + cursor.getString(2));
            }
        }
        return result;
    }

    /** source가 정확히 일치하는 지식 한 건. 없으면 null. */
    public String[] findKnowledgeBySource(String source) {
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"title", "source", "summary"},
                "source=?", new String[]{source}, null, null, "id DESC", "1")) {
            if (cursor.moveToFirst()) {
                return new String[]{cursor.getString(0), cursor.getString(1), cursor.getString(2)};
            }
        }
        return null;
    }

    /**
     * 같은 source의 지식을 하나로 누적·교체한다. 앱 학습처럼 여러 화면을
     * 하나의 앱 지식으로 병합할 때 쓴다. 기억 테이블에 매번 중복 저장하지 않는다.
     */
    public void upsertKnowledge(String title, String source, String summary) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("title", title);
        values.put("source", source);
        values.put("summary", summary);
        values.put("created_at", System.currentTimeMillis());
        int updated = db.update("knowledge", values, "source=?", new String[]{source});
        if (updated == 0) db.insert("knowledge", null, values);
        // 같은 source의 옛 중복 행이 있으면 가장 최근 한 건만 남긴다.
        db.execSQL("DELETE FROM knowledge WHERE source=? AND id NOT IN " +
                "(SELECT MAX(id) FROM knowledge WHERE source=?)", new String[]{source, source});
        audit("knowledge_upserted", title + " / " + source);
    }

    /** 예전 방식(화면 원문 저장)으로 쌓인 같은 앱 지식을 찾아 병합 재료로 쓴다. */
    public String legacyAppKnowledge(String label) {
        StringBuilder out = new StringBuilder();
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"summary"},
                "source=? OR title=?", new String[]{label, label + " 화면"},
                null, null, "id ASC")) {
            while (cursor.moveToNext()) {
                String summary = cursor.getString(0);
                if (summary == null || summary.trim().isEmpty()) continue;
                if (out.length() > 0) out.append("\n");
                out.append(summary.trim());
                if (out.length() > 6000) break;
            }
        }
        return out.toString();
    }

    /** 병합이 끝난 뒤 예전 화면별 원문 지식을 정리한다. */
    public void deleteLegacyAppKnowledge(String label) {
        getWritableDatabase().delete("knowledge", "source=? OR title=?",
                new String[]{label, label + " 화면"});
    }

    /**
     * 현재 요청과 관련된 앱 조작 지식을 찾는다.
     * 앱 이름·버튼 이름이 요청에 들어 있거나, 최근에 본 앱을 조작하라는 요청이면 포함한다.
     */
    public List<String> relevantAppKnowledge(String query, String latestPackage, int limit) {
        List<String[]> rows = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        String q = query == null ? "" : query;
        boolean operation = containsAny(q, new String[]{
                "열어", "눌러", "클릭", "스크롤", "입력", "보내", "찾아", "이동", "화면",
                "버튼", "메뉴", "탭", "예약", "주문", "검색", "게시", "업로드", "조작", "해줘"});
        try (Cursor cursor = getReadableDatabase().query(
                "knowledge", new String[]{"title", "source", "summary"},
                "source LIKE 'app:%'", null, null, null, "id DESC")) {
            while (cursor.moveToNext()) {
                String title = cursor.getString(0);
                String source = cursor.getString(1);
                String summary = cursor.getString(2);
                String pkg = source.substring(4);
                String label = title.replace(" 앱 지식", "").replace(" 화면", "").trim();
                int score = 0;
                if (!label.isEmpty() && q.contains(label)) score += 10;
                if (q.contains(pkg)) score += 10;
                if (operation && pkg.equals(latestPackage)) score += 6;
                String[] words = q.replaceAll("[^가-힣a-zA-Z0-9 ]", " ").split("\\s+");
                for (String word : words) {
                    if (word.length() >= 2 && summary.contains(word)) score++;
                }
                if (score > 0) {
                    rows.add(new String[]{title, summary});
                    scores.add(score);
                }
            }
        }
        List<String> out = new ArrayList<>();
        while (!rows.isEmpty() && out.size() < limit) {
            int best = 0;
            for (int i = 1; i < scores.size(); i++) {
                if (scores.get(i) > scores.get(best)) best = i;
            }
            String[] row = rows.remove(best);
            scores.remove(best);
            String summary = row[1];
            if (summary.length() > 2600) summary = summary.substring(0, 2600) + "…";
            out.add(row[0] + "\n" + summary);
        }
        return out;
    }

    private static boolean containsAny(String text, String[] words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** 오래된 운영 기록을 정리해 DB가 계속 커지지 않게 한다. 사용자 대화·기억은 지우지 않는다. */
    public void pruneOldRecords() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            long now = System.currentTimeMillis();
            db.delete("screen_events", "created_at < ?", new String[]{String.valueOf(now - 7L*24*3600*1000)});
            db.delete("notifications", "created_at < ?", new String[]{String.valueOf(now - 14L*24*3600*1000)});
            db.delete("audit", "created_at < ?", new String[]{String.valueOf(now - 30L*24*3600*1000)});
            db.execSQL("DELETE FROM screen_events WHERE id NOT IN (SELECT id FROM screen_events ORDER BY id DESC LIMIT 500)");
            db.execSQL("DELETE FROM audit WHERE id NOT IN (SELECT id FROM audit ORDER BY id DESC LIMIT 2000)");
            db.execSQL("DELETE FROM notifications WHERE id NOT IN (SELECT id FROM notifications ORDER BY id DESC LIMIT 500)");
            // 끝난 작업 카드는 30일 뒤 정리한다(사용자·에이전트 대화는 유지).
            db.delete("messages", "role='work' AND created_at < ?",
                    new String[]{String.valueOf(now - 30L*24*3600*1000)});
        } catch (Exception ignored) {}
    }

    public int deleteKnowledgeBySourcePrefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) return 0;
        return getWritableDatabase().delete("knowledge", "source LIKE ?",
                new String[]{prefix + "%"});
    }

    public long tableCount(String table) { return count(table); }

    /** 로그에 개인정보·토큰·키가 남지 않게 가린다. */
    public static String maskSensitive(String text) {
        if (text == null) return "";
        String masked = text;
        masked = masked.replaceAll("(?i)(api[_-]?key|token|secret|password|authorization|bearer)\\s*[:=]?\\s*\\S+", "$1=[가림]");
        masked = masked.replaceAll("gh[pousr]_[A-Za-z0-9_]{20,}", "[토큰 가림]");
        masked = masked.replaceAll("sk-[A-Za-z0-9_-]{16,}", "[키 가림]");
        masked = masked.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[이메일 가림]");
        masked = masked.replaceAll("\\b\\d{6}[- ]?\\d{7}\\b", "[번호 가림]");
        masked = masked.replaceAll("\\b01[0-9][- ]?\\d{3,4}[- ]?\\d{4}\\b", "[전화번호 가림]");
        return masked.length() > 500 ? masked.substring(0, 500) + "…" : masked;
    }

    /** 최근 로그를 사람이 읽는 줄 목록으로 돌려준다. 콜라 자기 로그 확인용. */
    public java.util.List<String> recentAuditLines(int limit, String filter) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        String sql = "SELECT event, detail, created_at FROM audit";
        String[] args = null;
        if (filter != null && !filter.trim().isEmpty()) {
            sql += " WHERE event LIKE ? OR detail LIKE ?";
            String like = "%" + filter.trim() + "%";
            args = new String[]{like, like};
        }
        sql += " ORDER BY id DESC LIMIT " + Math.max(1, Math.min(200, limit));
        java.text.SimpleDateFormat format =
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.KOREA);
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                String when = format.format(new java.util.Date(cursor.getLong(2)));
                String detail = maskSensitive(cursor.getString(1));
                lines.add(when + " " + cursor.getString(0)
                        + (detail.isEmpty() ? "" : " · " + detail));
            }
        }
        return lines;
    }

    public void audit(String event, String detail) {
        ContentValues values = new ContentValues();
        values.put("event", event);
        values.put("detail", maskSensitive(detail));
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("audit", null, values);
    }

    private static final String[] BACKUP_TABLES = {
            "messages", "memories", "tasks", "approvals", "audit",
            "notifications", "screen_events", "mini_apps", "mini_app_data", "knowledge",
            "secretary_messages"
    };

    public JSONObject exportJson() throws Exception {
        JSONObject tables = new JSONObject();
        SQLiteDatabase db = getReadableDatabase();
        for (String table : BACKUP_TABLES) {
            JSONArray rows = new JSONArray();
            try (Cursor cursor = db.rawQuery("SELECT * FROM " + table, null)) {
                while (cursor.moveToNext()) {
                    JSONObject row = new JSONObject();
                    for (int i = 0; i < cursor.getColumnCount(); i++) {
                        String column = cursor.getColumnName(i);
                        if (cursor.isNull(i)) {
                            row.put(column, JSONObject.NULL);
                        } else if (cursor.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
                            row.put(column, cursor.getLong(i));
                        } else if (cursor.getType(i) == Cursor.FIELD_TYPE_FLOAT) {
                            row.put(column, cursor.getDouble(i));
                        } else {
                            row.put(column, cursor.getString(i));
                        }
                    }
                    rows.put(row);
                }
            }
            tables.put(table, rows);
        }
        return tables;
    }

    public void importJson(JSONObject tables) throws Exception {
        if (tables == null) throw new IllegalArgumentException("백업 표 데이터가 없어요.");
        for (String table : BACKUP_TABLES) {
            Object rows = tables.opt(table);
            if (rows != null && !(rows instanceof JSONArray)) {
                throw new IllegalArgumentException("백업 형식이 올바르지 않아요: " + table);
            }
        }
        JSONArray memories = tables.optJSONArray("memories");
        JSONArray messages = tables.optJSONArray("messages");
        if ((memories == null || memories.length() == 0) && count("memories") > 0) {
            throw new IllegalArgumentException("빈 백업이라 현재 기억을 지우지 않았어요.");
        }
        if ((messages == null || messages.length() == 0) && count("messages") > 0
                && (memories == null || memories.length() == 0)) {
            throw new IllegalArgumentException("빈 백업이라 불러오지 않았어요.");
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String table : BACKUP_TABLES) {
                db.delete(table, null, null);
                JSONArray rows = tables.optJSONArray(table);
                if (rows == null) continue;
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    ContentValues values = new ContentValues();
                    Iterator<String> keys = row.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        Object value = row.get(key);
                        if (value == JSONObject.NULL) {
                            values.putNull(key);
                        } else if (value instanceof Number) {
                            // IDs and timestamps are integers in this schema.
                            if (value instanceof Double || value instanceof Float) {
                                values.put(key, ((Number) value).doubleValue());
                            } else {
                                values.put(key, ((Number) value).longValue());
                            }
                        } else {
                            values.put(key, String.valueOf(value));
                        }
                    }
                    db.insertOrThrow(table, null, values);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        audit("backup_imported", "");
    }

    public String summary() {
        return "대화 " + count("messages") + "개 · 기억 " + count("memories") +
                "개 · 작업 " + count("tasks") + "개 · 승인 " + count("approvals") + "건";
    }

    private long count(String table) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM " + table, null)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }
}
