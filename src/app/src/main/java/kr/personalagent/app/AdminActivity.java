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

    private void showAdminGate() {
        String savedHash = prefs.getString("admin_pin_hash", "");
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint(savedHash.isEmpty() ? "관리자 PIN 설정 (6자리 이상)" : "관리자 PIN");
        new AlertDialog.Builder(this)
                .setTitle(savedHash.isEmpty() ? "관리자모드 주인 설정" : "관리자모드 잠금")
                .setMessage(savedHash.isEmpty()
                        ? "이 휴대폰의 관리자 PIN을 정하세요. 다른 사람에게 앱을 나눠 줄 때는 관리자모드가 기본으로 잠긴 상태여야 합니다."
                        : "관리자 PIN을 입력해야 권한 설정을 열 수 있습니다.")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton(savedHash.isEmpty() ? "설정" : "열기", (dialog, which) -> {
                    String pin = input.getText().toString().trim();
                    if (savedHash.isEmpty()) {
                        if (pin.length() < 6) {
                            Toast.makeText(this, "PIN은 6자리 이상으로 정해 주세요.", Toast.LENGTH_LONG).show();
                            finish();
                            return;
                        }
                        prefs.edit()
                                .putString("admin_pin_hash", hashPin(pin))
                                .putBoolean("admin_enabled", true)
                                .apply();
                        unlocked = true;
                        buildUi();
                        refresh();
                    } else if (savedHash.equals(hashPin(pin))) {
                        unlocked = true;
                        buildUi();
                        refresh();
                    } else {
                        Toast.makeText(this, "관리자 PIN이 맞지 않아요.", Toast.LENGTH_LONG).show();
                        finish();
                    }
                })
                .setNegativeButton("취소", (dialog, which) -> finish())
                .show();
    }

    private String hashPin(String pin) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(("personal-agent-admin:" + pin).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : hash) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception e) {
            return "";
        }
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
        root.setPadding(dp(18), dp(52), dp(18), dp(18));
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

        addButton(root, "앱 제어 켜기", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        addButton(root, "알림 읽기 켜기", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        addButton(root, "업데이트 설치 허용", v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });


        scroll.addView(root);
        setContentView(scroll);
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
                "업데이트 설치  " + onOff(install));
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

    private void addButton(LinearLayout root, String text, android.view.View.OnClickListener listener) {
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
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
