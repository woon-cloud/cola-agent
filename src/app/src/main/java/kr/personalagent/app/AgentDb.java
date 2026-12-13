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

    public List<String> recentMessages(int limit) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "messages", new String[]{"role", "body"}, null, null, null, null,
                "id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                result.add(0, cursor.getString(0) + ": " + cursor.getString(1));
            }
        }
        return result;
    }

    public long addMemory(String body, String source) {
        ContentValues values = new ContentValues();
        values.put("body", body);
        values.put("source", source);
        values.put("created_at", System.currentTimeMillis());
        long id = getWritableDatabase().insert("memories", null, values);
        audit("memory_saved", body);
        return id;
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
                result.add(cursor.getString(0) + "\n출처: " + cursor.getString(1) +
                        "\n" + cursor.getString(2));
            }
        }
        return result;
    }

    public void audit(String event, String detail) {
        ContentValues values = new ContentValues();
        values.put("event", event);
        values.put("detail", detail);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("audit", null, values);
    }

    private static final String[] BACKUP_TABLES = {
            "messages", "memories", "tasks", "approvals", "audit",
            "notifications", "screen_events", "mini_apps", "mini_app_data", "knowledge"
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
