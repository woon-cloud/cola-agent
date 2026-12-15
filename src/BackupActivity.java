package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;

public final class BackupActivity extends Activity {
    private static final int REQUEST_EXPORT = 101;
    private static final int REQUEST_IMPORT = 102;

    private AgentDb db;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(UiTheme.BG);

        TextView title = new TextView(this);
        title.setText("백업·휴대폰 이전");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView body = new TextView(this);
        body.setText("대화, 기억, 작업, 승인 기록, 학습 내용, 미니앱과 데이터, 결과물 파일, 호출명, 아바타, 건의를 하나의 파일로 옮깁니다.\n\n" +
                "백업 파일에는 개인 데이터가 들어 있으므로 다른 사람에게 보내지 말고 안전하게 보관하세요. " +
                "두뇌·이미지 모델은 크기가 커서 백업에 넣지 않으며, 새 휴대폰에서 다시 받아야 합니다. " +
                "비밀번호 암호화 백업은 아직 준비 중입니다.");
        body.setTextSize(15);
        body.setTextColor(Color.rgb(209, 213, 219));
        body.setPadding(0, dp(10), 0, dp(16));
        root.addView(body);

        root.addView(button("백업 파일 만들기", v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "personal-agent-backup.json");
            startActivityForResult(intent, REQUEST_EXPORT);
        }));
        root.addView(button("백업 파일 불러오기", v -> {
            new AlertDialog.Builder(this)
                    .setTitle("현재 데이터를 바꿀까요?")
                    .setMessage("불러오면 이 휴대폰의 현재 에이전트 데이터가 백업 내용으로 교체됩니다.")
                    .setPositiveButton("불러오기", (dialog, which) -> {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/json");
                        startActivityForResult(intent, REQUEST_IMPORT);
                    })
                    .setNegativeButton("취소", null)
                    .show();
        }));

        TextView note = new TextView(this);
        note.setText("\n새 휴대폰에서는 앱을 먼저 설치한 뒤 이 화면에서 백업 파일을 불러오면 됩니다. " +
                "접근성·알림·배터리 같은 Android 권한은 보안상 새 휴대폰에서 다시 켜야 합니다.");
        note.setTextColor(UiTheme.MUTED);
        root.addView(note);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setBackgroundColor(UiTheme.BG);
        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        // 백업/불러오기는 UI 스레드에서 하지 않는다.
        new Thread(() -> {
            try {
                if (requestCode == REQUEST_EXPORT) {
                    exportBackup(uri);
                    runOnUiThread(() -> Toast.makeText(this, "백업 파일을 만들었어요.", Toast.LENGTH_LONG).show());
                } else if (requestCode == REQUEST_IMPORT) {
                    JSONObject backup = readBackup(uri);
                    String preview = validateAndPreview(backup);
                    runOnUiThread(() -> new AlertDialog.Builder(this)
                            .setTitle("이 백업을 불러올까요?")
                            .setMessage(preview + "\n\n불러오기 전에 현재 데이터를 자동 안전백업하고, 실패하면 되돌립니다.")
                            .setPositiveButton("불러오기", (d, w) -> importWithSafety(backup))
                            .setNegativeButton("취소", null).show());
                }
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "실패했어요. 파일과 저장공간을 확인해 주세요." : e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void importWithSafety(JSONObject backup) {
        new Thread(() -> {
            File safety = new File(getFilesDir(), "backup-safety.json");
            try {
                JSONObject current = buildBackupJson();
                try (OutputStream out = new FileOutputStream(safety)) {
                    out.write(current.toString().getBytes(StandardCharsets.UTF_8));
                }
                importBackupJson(backup);
                runOnUiThread(() -> Toast.makeText(this,
                        "이전이 완료됐어요. 두뇌·이미지 모델은 설정에서 다시 받아 주세요.",
                        Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                boolean restored = false;
                try {
                    if (safety.exists()) {
                        String text = new String(java.nio.file.Files.readAllBytes(safety.toPath()),
                                StandardCharsets.UTF_8);
                        importBackupJson(new JSONObject(text));
                        restored = true;
                    }
                } catch (Exception ignored) {}
                String msg = restored ? "불러오기에 실패해서 이전 데이터로 되돌렸어요."
                        : "불러오기에 실패했어요. 안전백업 파일이 남아 있어요.";
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void exportBackup(Uri uri) throws Exception {
        JSONObject backup = buildBackupJson();
        try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) throw new IllegalStateException("파일을 열 수 없어요.");
            output.write(backup.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        db.audit("backup_exported", "");
    }

    private JSONObject buildBackupJson() throws Exception {
        JSONObject backup = new JSONObject();
        backup.put("format", "personal-agent-backup");
        backup.put("version", 2);
        backup.put("created_at", System.currentTimeMillis());
        backup.put("tables", db.exportJson());
        backup.put("model_note", "두뇌·이미지 모델은 백업에 포함되지 않으며 새 휴대폰에서 다시 받아야 합니다.");

        JSONObject preferences = new JSONObject();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String lk = entry.getKey().toLowerCase();
            if (lk.contains("token") || lk.contains("api_key") || lk.contains("apikey")) continue;
            Object value = entry.getValue();
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                preferences.put(entry.getKey(), value);
            } else if (value instanceof java.util.Set) {
                // 우편함 확인·답장 기록 같은 집합도 이전한다(토큰·키는 secrets에 있어 제외).
                org.json.JSONArray array = new org.json.JSONArray();
                for (Object item : (java.util.Set<?>) value) array.put(String.valueOf(item));
                preferences.put(entry.getKey(), array);
            }
        }
        backup.put("preferences", preferences);

        File avatar = new File(getFilesDir(), "agent_avatar");
        if (avatar.exists()) {
            try (InputStream input = new FileInputStream(avatar)) {
                byte[] bytes = input.readAllBytes();
                backup.put("avatar_base64", Base64.encodeToString(bytes, Base64.NO_WRAP));
            }
        }

        File voiceSample = new File(getFilesDir(), "voice_sample.m4a");
        if (prefs.getBoolean("voice_sample_backup", false) && voiceSample.exists()) {
            try (InputStream input = new FileInputStream(voiceSample)) {
                backup.put("voice_sample_base64",
                        Base64.encodeToString(input.readAllBytes(), Base64.NO_WRAP));
            }
        }

        // 미니앱 큰 파일(카톡 통합본·캡처 등)도 휴대폰 이전에 포함한다.
        java.io.File miniDir = new java.io.File(getFilesDir(), "miniapp_files");
        if (miniDir.exists()) {
            JSONObject files = new JSONObject();
            collectFiles(miniDir, miniDir, files);
            backup.put("miniapp_files", files);
        }

        // 결과물 폴더도 포함한다.
        File workDir = new File(getFilesDir(), "work_results");
        if (workDir.exists()) {
            JSONObject files = new JSONObject();
            collectFiles(workDir, workDir, files);
            backup.put("work_results", files);
        }
        JSONObject tables = backup.getJSONObject("tables");
        JSONObject counts = new JSONObject();
        Iterator<String> tableKeys = tables.keys();
        while (tableKeys.hasNext()) {
            String key = tableKeys.next();
            org.json.JSONArray rows = tables.optJSONArray(key);
            counts.put(key, rows == null ? 0 : rows.length());
        }
        backup.put("counts", counts);
        backup.put("checksum", checksum(backup));
        return backup;
    }

    private String checksum(JSONObject backup) throws Exception {
        String material = backup.optJSONObject("tables") + "|" + backup.optJSONObject("preferences")
                + "|" + backup.optJSONObject("counts");
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(material.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    private JSONObject readBackup(Uri uri) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (InputStream input = getContentResolver().openInputStream(uri);
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) builder.append(line).append('\n');
        }
        JSONObject backup = new JSONObject(builder.toString());
        if (!"personal-agent-backup".equals(backup.optString("format"))) {
            throw new IllegalArgumentException("콜라 백업 파일이 아니에요.");
        }
        return backup;
    }

    private String validateAndPreview(JSONObject backup) throws Exception {
        int version = backup.optInt("version", 0);
        if (version < 1 || version > 2) throw new IllegalArgumentException("지원하지 않는 백업 버전이에요.");
        JSONObject tables = backup.optJSONObject("tables");
        if (tables == null) throw new IllegalArgumentException("백업 표 데이터가 없어요.");
        String savedChecksum = backup.optString("checksum", "");
        if (version >= 2) {
            if (savedChecksum.isEmpty() || !savedChecksum.equals(checksum(backup))) {
                throw new IllegalArgumentException("백업 체크섬이 맞지 않아 불러오지 않았어요.");
            }
            JSONObject counts = backup.optJSONObject("counts");
            if (counts == null) throw new IllegalArgumentException("백업 개수 정보가 없어요.");
            Iterator<String> keys = counts.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                org.json.JSONArray rows = tables.optJSONArray(key);
                if ((rows == null ? 0 : rows.length()) != counts.optInt(key, -1)) {
                    throw new IllegalArgumentException("백업 행 수가 맞지 않아 불러오지 않았어요.");
                }
            }
        }
        int memories = tables.optJSONArray("memories") == null ? 0 : tables.optJSONArray("memories").length();
        int messages = tables.optJSONArray("messages") == null ? 0 : tables.optJSONArray("messages").length();
        int miniApps = tables.optJSONArray("mini_apps") == null ? 0 : tables.optJSONArray("mini_apps").length();
        int knowledge = tables.optJSONArray("knowledge") == null ? 0 : tables.optJSONArray("knowledge").length();
        if (memories == 0 && db.tableCount("memories") > 0) {
            throw new IllegalArgumentException("빈 백업이라 현재 기억을 지우지 않았어요.");
        }
        return "기억 " + memories + "개 · 대화 " + messages + "개 · 미니앱 " + miniApps
                + "개 · 학습 " + knowledge + "개가 들어 있어요.";
    }

    private void importBackupJson(JSONObject backup) throws Exception {
        validateAndPreview(backup);
        db.importJson(backup.getJSONObject("tables"));

        JSONObject preferences = backup.optJSONObject("preferences");
        if (preferences != null) {
            SharedPreferences.Editor editor = prefs.edit().clear();
            Iterator<String> keys = preferences.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = preferences.get(key);
                if (value instanceof org.json.JSONArray) {
                    java.util.Set<String> set = new java.util.HashSet<>();
                    org.json.JSONArray array = (org.json.JSONArray) value;
                    for (int i = 0; i < array.length(); i++) set.add(array.optString(i));
                    editor.putStringSet(key, set);
                } else if (value instanceof String) editor.putString(key, (String) value);
                else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) {
                    // 원래 Long이던 키가 JSON에서 Int로 줄어도 타입을 지킨다.
                    if (key.endsWith("_version") || key.endsWith("_at") || key.endsWith("_ms"))
                        editor.putLong(key, ((Integer) value).longValue());
                    else editor.putInt(key, (Integer) value);
                }
                else if (value instanceof Long) editor.putLong(key, (Long) value);
                else if (value instanceof Number) editor.putFloat(key, ((Number) value).floatValue());
            }
            editor.apply();
        }

        String voiceBase64 = backup.optString("voice_sample_base64", "");
        if (!voiceBase64.isEmpty()) {
            byte[] bytes = Base64.decode(voiceBase64, Base64.DEFAULT);
            try (OutputStream output = new FileOutputStream(new File(getFilesDir(), "voice_sample.m4a"))) {
                output.write(bytes);
            }
        }

        JSONObject miniFiles = backup.optJSONObject("miniapp_files");
        if (miniFiles != null) {
            java.io.File miniDir = new java.io.File(getFilesDir(), "miniapp_files");
            java.util.Iterator<String> paths = miniFiles.keys();
            while (paths.hasNext()) {
                String path = paths.next();
                if (path.contains("..")) continue;
                java.io.File target = new java.io.File(miniDir, path);
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
                try (FileOutputStream output = new FileOutputStream(target)) {
                    output.write(Base64.decode(miniFiles.optString(path, ""), Base64.DEFAULT));
                }
            }
        }

        JSONObject workFiles = backup.optJSONObject("work_results");
        if (workFiles != null) {
            File workDir = new File(getFilesDir(), "work_results");
            Iterator<String> paths = workFiles.keys();
            while (paths.hasNext()) {
                String path = paths.next();
                if (path.contains("..")) continue;
                File target = new File(workDir, path);
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
                try (FileOutputStream output = new FileOutputStream(target)) {
                    output.write(Base64.decode(workFiles.optString(path, ""), Base64.DEFAULT));
                }
            }
        }

        String avatarBase64 = backup.optString("avatar_base64", "");
        if (!avatarBase64.isEmpty()) {
            byte[] bytes = Base64.decode(avatarBase64, Base64.DEFAULT);
            try (OutputStream output = new FileOutputStream(new File(getFilesDir(), "agent_avatar"))) {
                output.write(bytes);
            }
        }
    }

    private void collectFiles(java.io.File root, java.io.File dir, JSONObject out) throws Exception {
        java.io.File[] children = dir.listFiles();
        if (children == null) return;
        for (java.io.File child : children) {
            if (child.isDirectory()) {
                collectFiles(root, child, out);
            } else {
                String path = root.toURI().relativize(child.toURI()).getPath();
                try (InputStream input = new FileInputStream(child)) {
                    out.put(path, Base64.encodeToString(input.readAllBytes(), Base64.NO_WRAP));
                }
            }
        }
    }

    private Button button(String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        UiTheme.secondary(button);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(8), 0, 0);
        button.setLayoutParams(params);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
