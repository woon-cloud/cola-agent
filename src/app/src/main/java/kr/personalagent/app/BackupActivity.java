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
        body.setText("대화, 기억, 작업, 승인 기록, 학습 내용, 미니앱과 데이터, 호출명, 아바타, 건의를 하나의 파일로 옮깁니다.\n\n" +
                "백업 파일에는 개인 데이터가 들어 있으므로 다른 사람에게 보내지 말고 안전하게 보관하세요.");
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
        try {
            if (requestCode == REQUEST_EXPORT) {
                exportBackup(uri);
                Toast.makeText(this, "백업 파일을 만들었어요.", Toast.LENGTH_LONG).show();
            } else if (requestCode == REQUEST_IMPORT) {
                importBackup(uri);
                Toast.makeText(this, "이전이 완료됐어요. 앱을 다시 열어 확인해 주세요.", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "실패했어요. 파일과 저장공간을 확인해 주세요.", Toast.LENGTH_LONG).show();
        }
    }

    private void exportBackup(Uri uri) throws Exception {
        JSONObject backup = new JSONObject();
        backup.put("format", "personal-agent-backup");
        backup.put("version", 1);
        backup.put("created_at", System.currentTimeMillis());
        backup.put("tables", db.exportJson());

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

        try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) throw new IllegalStateException("파일을 열 수 없어요.");
            output.write(backup.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        db.audit("backup_exported", "");
    }

    private void importBackup(Uri uri) throws Exception {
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
                else if (value instanceof Integer) editor.putInt(key, (Integer) value);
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
