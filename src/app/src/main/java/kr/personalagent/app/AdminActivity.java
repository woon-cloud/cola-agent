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
        root.setBackgroundColor(UiTheme.BG);

        TextView title = new TextView(this);
        title.setText("설정");
        UiTheme.title(title);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("제한과 규칙은 업체가 아니라 승운님이 정해요. 콜라가 일하려면 이 정도만 켜주세요.");
        UiTheme.subtitle(subtitle);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setPadding(dp(16), dp(14), dp(16), dp(14));
        statusView.setBackground(UiTheme.card(this));
        statusView.setTextColor(UiTheme.TEXT);
        statusView.setLineSpacing(0, 1.35f);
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
        addButton(root, "이미지 AI (사진 수정·그림 그리기)", v -> startActivity(new Intent(this, ImageAiActivity.class)));
        addButton(root, "사진 수정", v -> startActivity(new Intent(this, PhotoEditActivity.class)));
        addButton(root, "보조 앱", v -> startActivity(new Intent(this, HelperAppsActivity.class)));
        addGroup(root, "내 규칙");
        TextView rulesNote = new TextView(this);
        rulesNote.setText("승인 규칙·조건부 자동 실행·기억 보관·모드는 승운님이 정해요. "
                + "비밀번호·인증번호·카드 정보는 직접 입력하시고, 캡차는 콜라가 임의로 풀지 않아요.");
        rulesNote.setTextSize(12);
        rulesNote.setTextColor(UiTheme.MUTED);
        rulesNote.setLineSpacing(0, 1.3f);
        rulesNote.setPadding(dp(4), dp(6), dp(4), dp(2));
        root.addView(rulesNote);
        for (int i = 0; i < UserRules.CATEGORIES.length; i++) {
            final String category = UserRules.CATEGORIES[i];
            final String label = UserRules.CATEGORY_LABELS[i];
            addButton(root, label + ": " + UserRules.approvalModeLabel(UserRules.approvalMode(this, category)), v -> {
                String next = UserRules.nextApprovalMode(UserRules.approvalMode(this, category));
                UserRules.setApprovalMode(this, category, next);
                ((Button) v).setText(label + ": " + UserRules.approvalModeLabel(next));
                Toast.makeText(this, label + " 규칙: " + UserRules.approvalModeLabel(next), Toast.LENGTH_SHORT).show();
            });
        }
        addButton(root, "조건부 자동 실행 조건 정하기", v -> showAutoConditionsDialog());
        addToggleButton(root, "대화에서 기억 자동 추출", "rule_memory_auto_extract", true);
        addToggleButton(root, "아침 브리핑 먼저 챙기기", "rule_morning_briefing", true);
        addToggleButton(root, "비서끼리 대화 주기 확인 (5분마다)", "mailbox_periodic_check", true)
                .setOnClickListener(v -> {
                    boolean next = !UserRules.bool(this, "mailbox_periodic_check", true);
                    UserRules.setBool(this, "mailbox_periodic_check", next);
                    ((Button) v).setText("비서끼리 대화 주기 확인 (5분마다): " + (next ? "켜짐 ✓" : "꺼짐"));
                    if (next) Scheduler.scheduleMailboxCheck(this);
                    else Scheduler.cancelMailboxCheck(this);
                });
        addToggleButton(root, "후속 제안·빠른 답장 칩", "rule_followup_suggest", true);
        addToggleButton(root, "자체 점검 건의를 카드로 보여주기", "rule_self_check_card", true);
        addButton(root, "모드 전환: " + UserRules.agentMode(this), v -> showModeSwitcher());
        addButton(root, "성인 사진 수정: " + (UserRules.adultPhotoAllowed(this) ? "허용 (내 규칙)" : "차단 (내 규칙)"), v -> {
            boolean next = !UserRules.adultPhotoAllowed(this);
            UserRules.setAdultPhotoAllowed(this, next);
            ((Button) v).setText("성인 사진 수정: " + (next ? "허용 (내 규칙)" : "차단 (내 규칙)"));
            Toast.makeText(this, next
                    ? "성인 사진 수정을 허용했어요. 사진과 지시는 휴대폰 안에서만 처리해요."
                    : "성인 사진 수정을 차단했어요.", Toast.LENGTH_LONG).show();
        });
        addButton(root, "서버 사진 편집 동의: " + (UserRules.serverPhotoEditConsent(this) ? "동의함 (비민감 사진만·EXIF 제거)" : "동의 안 함 (폰 안에서만)"), v -> {
            boolean next = !UserRules.serverPhotoEditConsent(this);
            UserRules.setServerPhotoEditConsent(this, next);
            ((Button) v).setText("서버 사진 편집 동의: " + (next ? "동의함 (비민감 사진만·EXIF 제거)" : "동의 안 함 (폰 안에서만)"));
            Toast.makeText(this, next
                    ? "서버 사진 편집에 동의했어요. 성인·민감 사진은 그래도 폰 안에서만 처리해요."
                    : "서버 사진 편집 동의를 껐어요. 사진은 폰 안에서만 처리해요.", Toast.LENGTH_LONG).show();
        });
        addButton(root, "콜라 로그 확인", v -> startActivity(new Intent(this, LogActivity.class)));
        addButton(root, "사용자 모드 지시 적기", v -> showCustomModeDialog());
        addGroup(root, "데이터");
        addButton(root, "업데이트 확인", v -> {
            prefs.edit().putBoolean("manual_update_check_requested", true).apply();
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        });
        addButton(root, "시스템 알림 기록 정리", v -> {
            AgentDb db = new AgentDb(this);
            int removed = db.deleteSystemNotices();
            db.close();
            Toast.makeText(this, "시스템 알림 기록 " + removed
                    + "개를 정리했어요. 대화와 기억은 그대로예요.", Toast.LENGTH_LONG).show();
        });
        addButton(root, "백업·휴대폰 이전", v -> startActivity(new Intent(this, BackupActivity.class)));
        addButton(root, "업데이트 설치 허용", v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });


        scroll.setBackgroundColor(UiTheme.BG);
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
        String[] modes = {"일반", "관리자", "성인", "티켓팅", "학습", "업무", "블로그", "사용자 지정"};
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
        UiTheme.section(group);
        group.setPadding(dp(4), dp(26), dp(4), dp(2));
        root.addView(group);
    }

    private Button addButton(LinearLayout root, String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        UiTheme.secondary(button);
        button.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(8), 0, 0);
        root.addView(button, params);
        return button;
    }

    private Button addToggleButton(LinearLayout root, String label, String key, boolean fallback) {
        boolean on = UserRules.bool(this, key, fallback);
        Button button = addButton(root, label + ": " + (on ? "켜짐 ✓" : "꺼짐"), v -> {
            boolean next = !UserRules.bool(this, key, fallback);
            UserRules.setBool(this, key, next);
            ((Button) v).setText(label + ": " + (next ? "켜짐 ✓" : "꺼짐"));
            if (next) UiTheme.selected((Button) v); else UiTheme.secondary((Button) v);
            ((Button) v).setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        });
        if (on) UiTheme.selected(button);
        button.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        return button;
    }

    private void showAutoConditionsDialog() {
        EditText input = new EditText(this);
        input.setHint("예: 티스토리, 임시저장 (쉼표로 구분, 모두 들어 있을 때만 자동)");
        input.setText(UserRules.autoConditions(this));
        input.setMinLines(2);
        UiTheme.input(input);
        new AlertDialog.Builder(this)
                .setTitle("조건부 자동 실행 조건")
                .setMessage("승인 규칙이 '조건 맞으면 자동'인 행동은, 여기 적은 조건이 실행 내용에 모두 들어 있을 때만 자동으로 해요. 비워두면 자동 실행하지 않고 물어봐요.")
                .setView(input)
                .setPositiveButton("저장", (dialog, which) -> {
                    UserRules.setAutoConditions(this, input.getText().toString());
                    Toast.makeText(this, "자동 실행 조건을 저장했어요.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showCustomModeDialog() {
        EditText input = new EditText(this);
        input.setHint("예: 업무 모드에서는 짧고 정확하게, 블로그 모드에서는 자료수집부터");
        input.setText(UserRules.customModeInstruction(this));
        input.setMinLines(3);
        UiTheme.input(input);
        new AlertDialog.Builder(this)
                .setTitle("사용자 모드 지시")
                .setMessage("콜라가 답변과 작업에서 따를 승운님만의 지시예요. 휴대폰 안에만 저장돼요.")
                .setView(input)
                .setPositiveButton("저장", (dialog, which) -> {
                    UserRules.setCustomModeInstruction(this, input.getText().toString());
                    Toast.makeText(this, "모드 지시를 저장했어요.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
