package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AlarmManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.ViewGroup;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class AdminActivity extends Activity {
    private TextView statusView;
    private SharedPreferences prefs;
    private boolean unlocked;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        unlocked = true;
        buildUi();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (unlocked) refresh();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("설정");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("콜라가 일하려면 이 정도만 켜주세요.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusView.setBackgroundColor(Color.rgb(32, 34, 40));
        statusView.setTextColor(Color.WHITE);
        root.addView(statusView);

        addGroup(root, "권한");
        addButton(root, "앱 제어 켜기", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        addButton(root, "알림 읽기 켜기", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        addGroup(root, "두뇌");
        boolean brainReady = LocalBrain.ready9(this);
        boolean brainDownloading = LocalBrain.downloading;
        Button brainButton = addButton(root, brainReady ? "새 두뇌 준비됨 ✓ (최신)" : brainDownloading ? "새 두뇌 받는 중…" : "새 두뇌 받기 (약 5.7GB · Wi-Fi/데이터 모두 가능)", v -> {
            if (LocalBrain.ready9(this)) { Toast.makeText(this, "이미 최신 두뇌예요.", Toast.LENGTH_SHORT).show(); return; }
            if (LocalBrain.downloading) { Toast.makeText(this, "이미 받는 중이에요.", Toast.LENGTH_SHORT).show(); return; }
            Toast.makeText(this, "두뇌 다운로드 시작했어요. 다른 앱 써도 계속 받아요.", Toast.LENGTH_LONG).show();
            android.content.Intent i = new android.content.Intent(this, AgentForegroundService.class);
            i.setAction(AgentForegroundService.ACTION_DOWNLOAD_BRAIN);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        });
        if (brainReady || brainDownloading) {
            brainButton.setEnabled(false);
            brainButton.setAlpha(0.55f);
        }
        addButton(root, "항상 깨어 있기 켜기", v -> {
            try {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        android.content.SharedPreferences ownerPrefs = getSharedPreferences("owner", MODE_PRIVATE);
        String[] modeNames = {"자동 (Groq→Gemini→폰)", "폰 두뇌만", "서버 두뇌만", "빠른 두뇌만 (4B)", "큰 두뇌만 (9B)"};
        String[] modeValues = {"auto", "phone", "server", "fast", "big"};
        int modeIdx = java.util.Arrays.asList(modeValues).indexOf(ownerPrefs.getString("brain_mode", "auto"));
        if (modeIdx < 0) modeIdx = 0;
        final int[] curMode = {modeIdx};
        Button modeButton = addButton(root, "두뇌 모드: " + modeNames[curMode[0]], v -> {
            curMode[0] = (curMode[0] + 1) % modeValues.length;
            ownerPrefs.edit().putString("brain_mode", modeValues[curMode[0]]).apply();
            ((Button) v).setText("두뇌 모드: " + modeNames[curMode[0]]);
            Toast.makeText(this, "두뇌 모드: " + modeNames[curMode[0]], Toast.LENGTH_SHORT).show();
        });
        addButton(root, ServerBrain.groqConnected(this) ? "서버 두뇌 (Groq) 연결됨 ✓ (키 바꾸기)" : "서버 두뇌 (Groq) 연결하기", v -> showKeyDialog(true));
        addButton(root, ServerBrain.geminiConnected(this) ? "서버 두뇌 (Gemini) 연결됨 ✓ (키 바꾸기)" : "서버 두뇌 (Gemini) 연결하기", v -> showKeyDialog(false));
        TextView privacy = new TextView(this);
        privacy.setText("Groq는 내용을 학습에 쓰지 않아요. Gemini 무료는 내용이 구글 제품 개선에 쓰일 수 있어요. 민감한 내용은 폰 두뇌로 답해요.");
        privacy.setTextSize(12);
        privacy.setTextColor(Color.rgb(156, 163, 175));
        privacy.setPadding(dp(4), dp(8), dp(4), 0);
        root.addView(privacy);
        addGroup(root, "연결");
        addButton(root, SuggestionSync.connected(this) ? "건의 연결됨 ✓ (토큰 바꾸기)" : "건의 연결하기", v -> showTokenDialog());
        addGroup(root, "기능");
        addButton(root, "콜라 목소리·답변 읽어주기", v -> startActivity(new Intent(this, VoiceSettingsActivity.class)));
        addButton(root, "이미지 AI (그림 만들기)", v -> startActivity(new Intent(this, ImageAiActivity.class)));
        addButton(root, "사진 수정", v -> startActivity(new Intent(this, PhotoEditActivity.class)));
        addButton(root, "보조 앱", v -> startActivity(new Intent(this, HelperAppsActivity.class)));
        addGroup(root, "데이터");
        addButton(root, "백업·휴대폰 이전", v -> startActivity(new Intent(this, BackupActivity.class)));
        addButton(root, "업데이트 설치 허용", v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });


        scroll.setBackgroundColor(Color.rgb(16, 17, 20));
        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void showKeyDialog(boolean groq) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint(groq ? "Groq API 키 붙여넣기" : "Gemini API 키 붙여넣기");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle(groq ? "서버 두뇌 (Groq) 연결하기" : "서버 두뇌 (Gemini) 연결하기")
                .setMessage(groq
                        ? "Groq 무료 API 키를 한 번만 넣어주세요. 키는 이 휴대폰 안에만 저장되고 백업에도 안 들어가요. Groq는 내용을 학습에 쓰지 않아요."
                        : "Gemini 무료 API 키를 한 번만 넣어주세요. 키는 이 휴대폰 안에만 저장되고 백업에도 안 들어가요. Gemini 무료는 보낸 내용이 구글 제품 개선에 쓰일 수 있어요.")
                .setView(input)
                .setPositiveButton("연결", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    if (groq) ServerBrain.saveGroqKey(this, value);
                    else ServerBrain.saveGeminiKey(this, value);
                    Toast.makeText(this, "서버 두뇌 연결됐어요.", Toast.LENGTH_SHORT).show();
                    buildUi();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showTokenDialog() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("GitHub 토큰 붙여넣기");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("건의 연결하기")
                .setMessage("콜라에서 건의하면 Muse에게 자동으로 전달돼요. 본인 GitHub 토큰을 한 번만 넣어주세요. 토큰은 이 휴대폰 안에만 저장돼요.")
                .setView(input)
                .setPositiveButton("연결", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    SuggestionSync.saveToken(this, value);
                    Toast.makeText(this, "건의 연결됐어요.", Toast.LENGTH_SHORT).show();
                    buildUi();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showModeSwitcher() {
        String[] modes = {"일반", "관리자", "성인", "티켓팅", "학습", "업무", "수익창출"};
        new AlertDialog.Builder(this)
                .setTitle("모드 전환")
                .setItems(modes, (dialog, which) -> {
                    String mode = modes[which];
                    if ("성인".equals(mode)) {
                        new AlertDialog.Builder(this)
                                .setTitle("성인 모드")
                                .setMessage("본인이 19세 이상이며, 합법적인 성인 관련 작업에만 사용한다는 것을 확인합니다. " +
                                        "연령 인증 우회나 불법 콘텐츠에는 사용할 수 없습니다.")
                                .setPositiveButton("본인 확인하고 전환", (d, w) -> setMode(mode))
                                .setNegativeButton("취소", null)
                                .show();
                    } else {
                        setMode(mode);
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void setMode(String mode) {
        prefs.edit()
                .putString("agent_mode", mode)
                .putBoolean("adult_confirmed", "성인".equals(mode))
                .apply();
        new AgentDb(this).audit("mode_changed", mode);
        Toast.makeText(this, mode + " 모드로 전환했어요.", Toast.LENGTH_SHORT).show();
        buildUi();
        refresh();
    }

    private void refresh() {
        if (statusView == null) return;
        PowerManager power = getSystemService(PowerManager.class);
        AlarmManager alarm = getSystemService(AlarmManager.class);
        boolean battery = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        boolean exactAlarm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                (alarm != null && alarm.canScheduleExactAlarms());
        boolean overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        boolean install = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                getPackageManager().canRequestPackageInstalls();

        statusView.setText(
                "앱 제어  " + onOff(AgentAccessibilityService.isRunning()) + "\n" +
                "알림 읽기  " + onOff(isNotificationListenerEnabled()) + "\n" +
                "항상 깨어 있기  " + onOff(battery) + "\n" +
                "업데이트 설치  " + onOff(install) + "\n" +
                "서버 두뇌 Groq  " + (ServerBrain.groqConnected(this) ? "연결됨" : "안 됨") + "\n" +
                "서버 두뇌 Gemini  " + (ServerBrain.geminiConnected(this) ? "연결됨" : "안 됨") + "\n" +
                "건의 연결  " + (SuggestionSync.connected(this) ? "연결됨" : "안 됨") + "\n" +
                "정확한 알람  " + onOff(exactAlarm) + "\n" +
                "두뇌 모드  " + prefs.getString("brain_mode", "auto") + "\n" +
                "폰 두뇌  " + (LocalBrain.ready9(this) ? "큰 두뇌 준비됨" : LocalBrain.ready4(this) ? "빠른 두뇌 준비됨" : "준비 안 됨"));
    }

    private boolean isNotificationListenerEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (enabled == null) return false;
        ComponentName component = new ComponentName(this, AgentNotificationListener.class);
        return enabled.contains(component.flattenToString()) || enabled.contains(getPackageName());
    }

    private String onOff(boolean value) {
        return value ? "켜짐" : "꺼짐";
    }

    private void addGroup(LinearLayout root, String label) {
        TextView group = new TextView(this);
        group.setText(label);
        group.setTextSize(14);
        group.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        group.setTextColor(Color.rgb(147, 197, 253));
        group.setPadding(dp(4), dp(22), dp(4), dp(2));
        root.addView(group);
    }

    private Button addButton(LinearLayout root, String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(17);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.rgb(38, 41, 49));
        bg.setCornerRadius(dp(20));
        button.setBackground(bg);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(8), 0, 0);
        root.addView(button, params);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
