package kr.personalagent.app;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 설정 화면. 118에서 31개 알약 나열을 크림 톤 카드 4개로 정리했다.
 * 설계·수치: ui/warm-chat design/warm-chat/settings_spec.md (118 상의 문서)
 *
 * 원칙
 * - 기능은 하나도 지우지 않는다(버튼 31개 + 안내문 2개 그대로).
 * - 상단 상태 박스 10줄과 아래 버튼이 같은 값을 두 번 보여주던 8건은 칩 3개 + '나머지 7개 보기'로 한 번만.
 * - '켜짐'은 세이지 스위치, 붉은색은 승운님이 조치해야 할 것에만.
 * - 키·토큰·로그·알림정리·백업 같은 개발자용은 '고급 · 개발자 설정' 한 줄로 접는다.
 */
public final class AdminActivity extends Activity {
    private SharedPreferences prefs;
    private boolean unlocked;

    // ① 상태 요약
    private TextView chipApp;
    private TextView chipNoti;
    private TextView chipBrain;
    private TextView chipCaption;
    private LinearLayout statusGrid;
    private static final String[] STATUS_LABELS = {"서버 두뇌", "서버 두뇌 순서", "폰 두뇌"};
    private final TextView[] gridValues = new TextView[STATUS_LABELS.length];
    private TextView toggleGridText;

    // ③ 내 규칙
    private TextView approvalSub;
    private LinearLayout approvalRows;
    private final TextView[] approvalValues = new TextView[UserRules.CATEGORIES.length];
    private TextView conditionValue;

    // ④ 고급
    private LinearLayout advancedBody;
    private TextView advancedToggle;
    private TextView brainDownloadValue;
    private TextView gemmaDownloadValue;
    private TextView smallDownloadValue;
    private TextView brainModeValue;
    // 129: 서버 두뇌를 제공자 목록으로 그린다(예전 groqValue·geminiValue 두 줄 대신).
    private final java.util.Map<String, TextView> providerRows = new java.util.HashMap<>();
    private TextView chainValue;
    private TextView roleValue;
    private TextView suggestionValue;
    private TextView batteryValue;
    private TextView installValue;
    private TextView exactAlarmValue;
    private android.widget.Button brainButton;

    // 132: 업데이트 버튼 상태(최신이면 비활성, 새 버전 있을 때만 활성)
    private LinearLayout updateRow;
    private TextView updateTitle;
    private TextView updateSub;
    private TextView updateChevron;
    private boolean updateCheckInFlight;
    private long lastUpdateButtonCheck;

    private boolean advancedOpen;
    private boolean approvalOpen;
    private boolean statusOpen;

    private static final String PREF_ADVANCED_OPEN = "settings_advanced_open";
    private static final String PREF_APPROVAL_OPEN = "settings_approval_open";
    private static final String PREF_STATUS_OPEN = "settings_status_open";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        unlocked = true;
        // 크림 화면 위에서 상태바·내비바가 검게 남지 않게 밝게 바꾼다(다른 화면은 어두운 톤 그대로).
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(
                0);
        // 126: 고급 카드는 화면에 들어올 때마다 **항상 접힌 채로** 시작한다.
        // 저장된 펼침 상태를 되살리면 첫 화면에 '자유 의상 모드' 같은 민감한 항목이
        // 그대로 드러나 승운님이 민망하다고 하셨다(125 실기기 확인).
        advancedOpen = false;
        approvalOpen = prefs.getBoolean(PREF_APPROVAL_OPEN, false);
        statusOpen = prefs.getBoolean(PREF_STATUS_OPEN, false);
        buildUi();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (unlocked) refresh();
        if (updateRow != null) checkUpdateButton(false);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(26), dp(16), dp(120));
        root.setBackgroundColor(UiTheme.CHAT_BG);

        TextView title = new TextView(this);
        title.setText("설정");
        UiTheme.warmTitle(title);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("규칙은 승운님이 정해요. 자주 쓰는 것만 앞에 두었어요.");
        UiTheme.warmSubtitle(subtitle);
        subtitle.setPadding(0, dp(4), 0, dp(10));
        root.addView(subtitle);

        buildSummaryCard(root);
        sectionLabel(root, "기능 바로가기");
        buildFeatureCard(root);
        sectionLabel(root, "내 규칙 · 자동화");
        buildRulesCard(root);
        buildAdvancedCard(root);

        scroll.setBackgroundColor(UiTheme.CHAT_BG);
        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    // ── ① 상태 요약 카드 ────────────────────────────────────────────────
    private void buildSummaryCard(LinearLayout root) {
        LinearLayout card = card(root);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(dp(12), dp(12), dp(12), dp(4));
        chipApp = stateChip();
        chipApp.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        chipNoti = stateChip();
        chipNoti.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        chipBrain = stateChip();
        chipBrain.setOnClickListener(v -> {
            if (!advancedOpen) toggleAdvanced();
        });
        LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                0, dp(30), 1f);
        chipParams.setMargins(dp(3), 0, dp(3), 0);
        chipRow.addView(chipApp, chipParams);
        chipRow.addView(chipNoti, chipParams);
        chipRow.addView(chipBrain, chipParams);
        card.addView(chipRow);

        chipCaption = new TextView(this);
        chipCaption.setTextSize(11.5f);
        chipCaption.setTextColor(UiTheme.CHAT_MUTED);
        chipCaption.setPadding(dp(16), dp(2), dp(16), dp(10));
        card.addView(chipCaption);

        TextView more = new TextView(this);
        more.setText("나머지 상태 " + STATUS_LABELS.length + "개 보기");
        more.setTextSize(12.5f);
        more.setTextColor(UiTheme.CHAT_MUTED);
        more.setPadding(dp(16), dp(10), dp(16), dp(12));
        more.setBackground(null);
        more.setOnClickListener(v -> {
            statusOpen = !statusOpen;
            prefs.edit().putBoolean(PREF_STATUS_OPEN, statusOpen).apply();
            applyStatusOpen();
        });
        toggleGridText = more;
        card.addView(divider());
        card.addView(more);

        statusGrid = new LinearLayout(this);
        statusGrid.setOrientation(LinearLayout.VERTICAL);
        statusGrid.setPadding(dp(16), dp(2), dp(16), dp(12));
        statusGrid.setVisibility(statusOpen ? View.VISIBLE : View.GONE);
        card.addView(statusGrid);
    }

    private TextView stateChip() {
        TextView chip = new TextView(this);
        chip.setTextSize(11.5f);
        chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(dp(8), 0, dp(8), 0);
        return chip;
    }

    private void styleChip(TextView chip, String label, boolean on) {
        boolean needAction = !on;
        GradientDrawable bg = UiTheme.rounded(this, needAction ? UiTheme.WARM_RED_SOFT : UiTheme.SAGE_SOFT, 999);
        if (needAction) bg.setStroke(dp(1), UiTheme.CHAT_ACCENT);
        chip.setBackground(bg);
        chip.setTextColor(needAction ? UiTheme.WARM_RED_INK : UiTheme.SAGE_INK);
        chip.setText(needAction ? label + " · 켜기" : label);
        chip.setContentDescription(label + ", " + (on ? "켜짐" : "꺼짐") + ", 버튼");
    }

    private void applyStatusOpen() {
        if (statusGrid == null) return;
        statusGrid.setVisibility(statusOpen ? View.VISIBLE : View.GONE);
        if (toggleGridText != null) {
            toggleGridText.setText(statusOpen ? "나머지 상태 접기" : "나머지 상태 " + STATUS_LABELS.length + "개 보기");
        }
        if (statusOpen) fillStatusGrid();
    }

    private void fillStatusGrid() {
        // 138 피클 정리: 아래 조작 행과 겹치는 상태는 빼고 두뇌 상태만 남긴다.
        String[] labels = STATUS_LABELS;
        String[] values = statusValues();
        if (gridValues[0] == null) {
            statusGrid.removeAllViews();
            for (int i = 0; i < labels.length; i += 2) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(4), 0, dp(4));
                for (int j = i; j < i + 2 && j < labels.length; j++) {
                    LinearLayout cell = new LinearLayout(this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    TextView label = new TextView(this);
                    label.setText(labels[j]);
                    label.setTextSize(11);
                    label.setTextColor(UiTheme.CHAT_MUTED);
                    cell.addView(label);
                    TextView value = new TextView(this);
                    value.setTextSize(12);
                    value.setTextColor(UiTheme.CHAT_TEXT);
                    value.setSingleLine(true);
                    value.setEllipsize(TextUtils.TruncateAt.END);
                    cell.addView(value);
                    gridValues[j] = value;
                    row.addView(cell, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }
                statusGrid.addView(row);
            }
        }
        for (int i = 0; i < gridValues.length; i++) {
            if (gridValues[i] != null) gridValues[i].setText(values[i]);
        }
    }

    private String[] statusValues() {
        return new String[]{
                ServerBrain.statusSummary(this),
                ServerBrain.chainSummary(this),
                LocalBrain.ready9(this) ? "큰 두뇌 준비됨" : LocalBrain.readyFast(this) ? "빠른 두뇌 " + LocalBrain.fastBrainName(this) + " 준비됨" : "준비 안 됨"};
    }

    // ── ② 기능 바로가기 ─────────────────────────────────────────────────
    private void buildFeatureCard(LinearLayout root) {
        LinearLayout card = card(root);
        // 123: 승운님이 '업데이트가 어디 있냐'고 하셨다. 고급 접힘 안에 두지 않고 맨 위에 둔다.
        // 132: 최신 버전이면 비활성으로 두고, 새 버전이 있을 때만 눌리게 한다.
        //      설정에 들어올 때 자동으로 확인해 상태를 반영한다.
        updateRow = navRow(card, "업데이트", "지금 버전 " + appVersionName() + " · 확인 중…", null,
                this::onUpdateButtonClicked);
        LinearLayout updateColumn = (LinearLayout) updateRow.getChildAt(0);
        updateTitle = (TextView) updateColumn.getChildAt(0);
        updateSub = (TextView) updateColumn.getChildAt(1);
        updateChevron = (TextView) updateRow.getChildAt(updateRow.getChildCount() - 1);
        setUpdateButtonState(false, "지금 버전 " + appVersionName() + " · 확인 중…");
        checkUpdateButton(false);
        navRow(card, "음성 · 답변 읽어주기", "목소리 고르기 · 말로 답 듣기", null,
                () -> startActivity(new Intent(this, VoiceSettingsActivity.class)));
        navRow(card, "이미지 AI", "그림 그리기 · 사진 수정", null,
                () -> startActivity(new Intent(this, ImageAiActivity.class)));
        navRow(card, "사진 수정", "말로 지시해서 그 부분만 고치기", null,
                () -> startActivity(new Intent(this, PhotoEditActivity.class)));
        navRow(card, "보조 앱", "콜라가 쓸 앱 연결", null,
                () -> startActivity(new Intent(this, HelperAppsActivity.class)));
    }


    private void setUpdateButtonState(boolean enabled, String sub) {
        if (updateRow == null) return;
        updateRow.setEnabled(enabled);
        updateRow.setClickable(enabled);
        updateRow.setAlpha(enabled ? 1f : 0.45f);
        if (updateSub != null) updateSub.setText(sub);
        if (updateChevron != null) updateChevron.setVisibility(enabled ? View.VISIBLE : View.INVISIBLE);
        updateRow.setContentDescription("업데이트, " + sub + (enabled ? ", 버튼" : ", 비활성"));
    }

    private void onUpdateButtonClicked() {
        // 확인 실패 상태에서는 다시 확인만 하고, 새 버전이 확인됐을 때만 설치 흐름으로 간다.
        if (updateSub != null && updateSub.getText().toString().contains("확인 못 했어요")) {
            setUpdateButtonState(false, "지금 버전 " + appVersionName() + " · 확인 중…");
            checkUpdateButton(true);
            return;
        }
        prefs.edit().putBoolean("manual_update_check_requested", true).apply();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private void checkUpdateButton(boolean force) {
        if (updateRow == null || updateCheckInFlight) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastUpdateButtonCheck < 60_000L) return;
        lastUpdateButtonCheck = now;
        String url = prefs.getString("update_manifest_url",
                "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim();
        if (url.isEmpty()) {
            setUpdateButtonState(false, "지금 버전 " + appVersionName() + " · 최신 버전이에요");
            return;
        }
        updateCheckInFlight = true;
        new UpdateManager(this).check(url, new UpdateManager.Callback() {
            @Override public void onUpdate(UpdateManager.UpdateInfo info) {
                updateCheckInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                setUpdateButtonState(true,
                        "새 버전 " + info.versionName + " 있어요 · 눌러서 업데이트");
            }
            @Override public void onNoUpdate(String message) {
                updateCheckInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                setUpdateButtonState(false,
                        "지금 버전 " + appVersionName() + " · 최신 버전이에요");
            }
            @Override public void onError(String message) {
                updateCheckInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                // 최신인지 알 수 없을 때만 다시 확인용으로 열어 둔다.
                setUpdateButtonState(true,
                        "지금 버전 " + appVersionName() + " · 확인 못 했어요 · 눌러서 다시 확인");
            }
        });
    }

    // ── ③ 내 규칙 · 자동화 ─────────────────────────────────────────────
    private void buildRulesCard(LinearLayout root) {
        LinearLayout card = card(root);

        // (a) 실행 전에 묻기 — 접힘 1행, 펼치면 4행
        LinearLayout approvalHead = navRow(card, "실행 전에 묻기", "", null, this::toggleApproval);
        approvalSub = (TextView) ((ViewGroup) approvalHead.getChildAt(0)).getChildAt(1);
        approvalRows = new LinearLayout(this);
        approvalRows.setOrientation(LinearLayout.VERTICAL);
        card.addView(approvalRows);
        for (int i = 0; i < UserRules.CATEGORIES.length; i++) {
            final String category = UserRules.CATEGORIES[i];
            final String label = UserRules.CATEGORY_LABELS[i];
            final int index = i;
            approvalValues[i] = navRowValue(approvalRows, label, () -> {
                String next = UserRules.nextApprovalMode(UserRules.approvalMode(this, category));
                UserRules.setApprovalMode(this, category, next);
                Toast.makeText(this, label + " 규칙: " + UserRules.approvalModeLabel(next),
                        Toast.LENGTH_SHORT).show();
                refresh();
            });
        }
        applyApprovalOpen();

        card.addView(divider());
        // (b) 조건부 자동 실행
        conditionValue = navRowValue(card, "조건부 자동 실행", this::showAutoConditionsDialog);
        card.addView(divider());

        // (c) 자동 스위치 — 138: 실제로 동작하지 않던 껍데기 토글 2개는 뺐다.
        groupCaption(card, "자동");
        switchRow(card, "아침 브리핑 먼저 챙기기", null, "rule_morning_briefing", true, null);
        switchRow(card, "비서끼리 대화 주기 확인 (5분마다)", null, "mailbox_periodic_check", true,
                (button, on) -> {
                    if (on) Scheduler.scheduleMailboxCheck(this);
                    else Scheduler.cancelMailboxCheck(this);
                });
        switchRow(card, "자체 점검 건의를 카드로 보여주기", null, "rule_self_check_card", true, null);

        // (d) 사진 — '자유 의상 모드'는 고급 카드로 옮겼다(123: 첫 화면에 민망하게 노출되던 문제).
        card.addView(divider());
        groupCaption(card, "사진");
        switchRow(card, "서버 사진 편집 동의", null,
                "server_photo_edit_consent", false, (button, on) -> {
                    UserRules.setServerPhotoEditConsent(this, on);
                    Toast.makeText(this, on
                                    ? "서버 사진 편집에 동의했어요. 성인·민감 사진은 그래도 폰 안에서만 처리해요."
                                    : "서버 사진 편집 동의를 껐어요. 사진은 폰 안에서만 처리해요.",
                            Toast.LENGTH_LONG).show();
                    refresh();
                });

        // 138: 모드 2행은 UI에서 제거한다. 함수와 저장값은 초대 기능 때 되살릴 수 있게 남긴다.
        // (e) 노트
        TextView rulesNote = new TextView(this);
        rulesNote.setText("승인 규칙·조건부 자동 실행·기억 보관은 승운님이 정해요. "
                + "비밀번호·인증번호·카드 정보는 직접 입력하시고, 캡차는 콜라가 임의로 풀지 않아요.");
        rulesNote.setTextSize(11);
        rulesNote.setTextColor(UiTheme.CHAT_FAINT);
        rulesNote.setLineSpacing(0, 1.3f);
        rulesNote.setPadding(dp(16), dp(8), dp(16), dp(12));
        card.addView(rulesNote);
    }

    private void toggleApproval() {
        approvalOpen = !approvalOpen;
        prefs.edit().putBoolean(PREF_APPROVAL_OPEN, approvalOpen).apply();
        applyApprovalOpen();
    }

    private void applyApprovalOpen() {
        if (approvalRows == null) return;
        approvalRows.setVisibility(approvalOpen ? View.VISIBLE : View.GONE);
    }

    // ── ④ 고급 · 개발자 설정 ───────────────────────────────────────────
    private void buildAdvancedCard(LinearLayout root) {
        LinearLayout card = card(root);

        advancedToggle = new TextView(this);
        advancedToggle.setTextSize(15);
        advancedToggle.setTextColor(UiTheme.CHAT_TEXT);
        advancedToggle.setSingleLine(true);
        advancedToggle.setEllipsize(TextUtils.TruncateAt.END);
        advancedToggle.setPadding(dp(16), dp(14), dp(16), dp(14));
        advancedToggle.setBackgroundResource(selectable());
        advancedToggle.setOnClickListener(v -> toggleAdvanced());
        card.addView(advancedToggle);

        advancedBody = new LinearLayout(this);
        advancedBody.setOrientation(LinearLayout.VERTICAL);
        advancedBody.setVisibility(advancedOpen ? View.VISIBLE : View.GONE);
        card.addView(advancedBody);

        groupCaption(advancedBody, "두뇌");
        brainDownloadValue = navRowValue(advancedBody, "큰 두뇌 받기", () -> {
            if (LocalBrain.ready9(this)) {
                Toast.makeText(this, "이미 최신 두뇌예요.", Toast.LENGTH_SHORT).show();
                return;
            }
            if (LocalBrain.downloading) {
                Toast.makeText(this, "이미 받는 중이에요.", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, "두뇌 다운로드 시작했어요. 다른 앱 써도 계속 받아요.",
                    Toast.LENGTH_LONG).show();
            android.content.Intent i = new android.content.Intent(this, AgentForegroundService.class);
            i.setAction(AgentForegroundService.ACTION_DOWNLOAD_BRAIN);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        });
        gemmaDownloadValue = navRowValue(advancedBody, "빠른 두뇌 Gemma 받기", () -> {
            if (LocalBrain.downloading) {
                new AlertDialog.Builder(this).setTitle("두뇌 받는 중")
                        .setMessage("진행률은 상단바 알림에서 볼 수 있어요. 취소해도 받은 만큼은 남아서 다시 누르면 이어받아요.")
                        .setPositiveButton("취소하기", (d, w) -> {
                            LocalBrain.cancelDownload();
                            Toast.makeText(this, "취소했어요. 다시 누르면 이어받아요.", Toast.LENGTH_LONG).show();
                        })
                        .setNegativeButton("계속 받기", null).show();
                return;
            }
            if (LocalBrain.readyGemma(this) && LocalBrain.gemmaDisabled(this)) {
                new AlertDialog.Builder(this).setTitle("Gemma 중지됨")
                        .setMessage("Gemma를 올리다 앱이 두 번 종료돼서 Qwen으로 내려뒀어요. 파일이 손상됐을 수 있어요. 다시 시도하면 Gemma로 바꾸고, 또 종료되면 자동으로 Qwen으로 돌아와요.")
                        .setPositiveButton("다시 시도", (d, w) -> {
                            LocalBrain.setGemmaSelected(this, true);
                            Toast.makeText(this, "빠른 두뇌를 Gemma로 다시 바꿨어요.", Toast.LENGTH_LONG).show();
                            refresh();
                        })
                        .setNegativeButton("Qwen 그대로", null).show();
                return;
            }
            if (LocalBrain.readyGemma(this)) {
                boolean using = LocalBrain.gemmaSelected(this);
                new AlertDialog.Builder(this).setTitle("빠른 두뇌 선택")
                        .setMessage(using
                                ? "지금 빠른 두뇌는 Gemma예요. 느리거나 뜨거우면 Qwen으로 되돌릴 수 있어요. Gemma가 실패하면 Qwen으로 폴백해요."
                                : "Gemma가 준비됐어요. 지금은 Qwen 빠른 두뇌를 쓰고 있어요. 직접 선택할 때만 Gemma로 바뀌고, 실패하면 Qwen으로 폴백해요.")
                        .setPositiveButton(using ? "Qwen으로 되돌리기" : "Gemma로 바꾸기", (d, w) -> {
                            LocalBrain.setGemmaSelected(this, !using);
                            Toast.makeText(this, using ? "빠른 두뇌를 Qwen으로 되돌렸어요."
                                    : "빠른 두뇌를 Gemma로 바꿨어요. 실패하면 Qwen으로 폴백해요.",
                                    Toast.LENGTH_LONG).show();
                            refresh();
                        })
                        .setNegativeButton("그대로 두기", null).show();
                return;
            }
            // 136 Cue 조건: 받기 전에 크기와 저장공간을 알리고 확인받는다.
            long free = getFilesDir().getUsableSpace();
            double needGb = LocalBrain.GEMMA_BYTES / 1_000_000_000.0;
            double freeGb = free / 1_000_000_000.0;
            long part = LocalBrain.gemmaPartBytes(this);
            boolean enough = free > (LocalBrain.GEMMA_BYTES - part) + 500_000_000L;
            new AlertDialog.Builder(this).setTitle("Gemma 빠른 두뇌 받기")
                    .setMessage(String.format(java.util.Locale.KOREA,
                            "파일 약 %.1fGB, 지금 남은 공간 약 %.1fGB예요. 다 받아도 자동으로 바뀌지 않고, 설정에서 직접 선택할 때만 Gemma를 써요. 선택 전에는 Qwen 그대로예요. 진행률은 상단바에서 보고, 취소·이어받기도 돼요.%s",
                            needGb, freeGb, enough ? (part > 0
                                    ? "\n\n이미 " + (part * 100 / LocalBrain.GEMMA_BYTES)
                                            + "% 받아둔 게 있어 그만큼 이어받아요. 업데이트해도 지워지지 않아요."
                                    : "")
                                    : "\n\n공간이 부족해 지금은 받을 수 없어요."))
                    .setPositiveButton(enough ? "받기" : "확인", (d, w) -> {
                        if (!enough) return;
                        Toast.makeText(this, "Gemma 받기 시작했어요. 다른 앱 써도 계속 받아요.",
                                Toast.LENGTH_LONG).show();
                        android.content.Intent i = new android.content.Intent(this, AgentForegroundService.class);
                        i.setAction(AgentForegroundService.ACTION_DOWNLOAD_GEMMA);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                    })
                    .setNegativeButton("취소", null).show();
        });
        smallDownloadValue = navRowValue(advancedBody, "작은 두뇌 Kanana-2-3B 받기", () -> {
            if (LocalBrain.readyKanana(this)) {
                Toast.makeText(this, "작은 두뇌는 이미 Kanana-2-3B예요. Qwen 폴백과 큰 두뇌 9B는 그대로예요. Powered by Kanana", Toast.LENGTH_LONG).show();
                return;
            }
            if (LocalBrain.downloading) {
                new AlertDialog.Builder(this).setTitle("두뇌 받는 중")
                        .setMessage("진행률은 상단바에서 볼 수 있어요. 취소해도 이어받을 수 있어요.")
                        .setPositiveButton("취소하기", (d, w) -> LocalBrain.cancelDownload())
                        .setNegativeButton("계속 받기", null).show();
                return;
            }
            long free = getFilesDir().getUsableSpace();
            long part = LocalBrain.kananaPartBytes(this);
            boolean enough = free > (LocalBrain.KANANA_BYTES - part) + 500_000_000L;
            new AlertDialog.Builder(this).setTitle("작은 두뇌 바꾸기")
                    .setMessage(String.format(java.util.Locale.KOREA,
                            "Kanana-2-3B 약 2.2GB를 받아 해시 검증 후 작은두뇌로 써요(Powered by Kanana, 개인 사용). Qwen3.5-2B는 폴백으로 유지돼요. 지금 남은 공간 약 %.1fGB예요. 실패하면 기존 두뇌 그대로예요.%s",
                            free / 1e9, enough ? "" : "\n\n공간이 부족해요."))
                    .setPositiveButton(enough ? "받기" : "확인", (d, w) -> {
                        if (!enough) return;
                        android.content.Intent i = new android.content.Intent(this, AgentForegroundService.class);
                        i.setAction(AgentForegroundService.ACTION_DOWNLOAD_SMALL);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                    })
                    .setNegativeButton("취소", null).show();
        });
        navRowValue(advancedBody, "새 이미지 엔진 받기 (Klein 시험)", () -> {
            if (KleinEngine.downloading) {
                new AlertDialog.Builder(this).setTitle("새 이미지 엔진 받는 중")
                        .setMessage("진행률은 상단바 알림에서 볼 수 있어요. 취소해도 받은 만큼은 남아서 다시 누르면 이어받아요.")
                        .setPositiveButton("취소하기", (d, w) -> { KleinEngine.cancelDownload();
                            Toast.makeText(this, "취소했어요. 다시 누르면 이어받아요.", Toast.LENGTH_LONG).show(); })
                        .setNegativeButton("계속 받기", null).show();
                return;
            }
            if (KleinEngine.ready(this)) {
                Toast.makeText(this, KleinEngine.loadLibrary(this)
                        ? "새 이미지 엔진이 준비됐어요. 기존 엔진도 그대로 있어요."
                        : "파일은 있는데 엔진 로드에 실패했어요: " + KleinEngine.lastLoadError + " 기존 엔진은 그대로예요.", Toast.LENGTH_LONG).show();
                return;
            }
            long free = getFilesDir().getUsableSpace();
            long have = KleinEngine.downloadedBytes(this);
            boolean enough = free > (KleinEngine.TOTAL_BYTES - have) + 500_000_000L;
            new AlertDialog.Builder(this).setTitle("새 이미지 엔진 받기")
                    .setMessage(String.format(java.util.Locale.KOREA,
                            "엔진 약 63MB와 모델 세트 합쳐 약 %.1fGB예요. 지금 남은 공간 약 %.1fGB, 이미 받은 건 약 %.1fGB예요. 이어받기와 해시 검증을 하고, 실패해도 기존 이미지 엔진은 그대로예요.%s",
                            KleinEngine.TOTAL_BYTES / 1e9, free / 1e9, have / 1e9,
                            enough ? "" : "\n\n공간이 부족해 지금은 받을 수 없어요."))
                    .setPositiveButton(enough ? "받기" : "확인", (d, w) -> {
                        if (!enough) return;
                        Toast.makeText(this, "새 이미지 엔진 받기 시작했어요. 다른 앱 써도 계속 받아요.", Toast.LENGTH_LONG).show();
                        android.content.Intent i = new android.content.Intent(this, AgentForegroundService.class);
                        i.setAction(AgentForegroundService.ACTION_DOWNLOAD_KLEIN);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                    })
                    .setNegativeButton("취소", null).show();
        });
        brainButton = null;
        brainModeValue = navRowValue(advancedBody, "두뇌 모드", () -> {
            String[] modeValues = {"auto", "phone", "server", "fast", "big"};
            int idx = java.util.Arrays.asList(modeValues)
                    .indexOf(prefs.getString("brain_mode", "auto"));
            String next = modeValues[(idx < 0 ? 0 : idx + 1) % modeValues.length];
            prefs.edit().putString("brain_mode", next).apply();
            Toast.makeText(this, "두뇌 모드: " + brainModeLabel(next), Toast.LENGTH_SHORT).show();
            refresh();
        });
        // 129: 무료 서버 두뇌를 여러 개 붙일 수 있게 제공자마다 한 줄.
        // 한도가 찬 두뇌는 스스로 쉬고 다음 두뇌로 넘어가므로, 승운님은 키만 넣으면 된다.
        providerRows.clear();
        for (ServerBrain.Provider p : ServerBrain.providers()) {
            final ServerBrain.Provider provider = p;
            TextView value = navRowValue(advancedBody, ServerBrain.displayLabel(this, p),
                    () -> showProviderDialog(provider));
            providerRows.put(p.id, value);
        }
        chainValue = navRowValue(advancedBody, "두뇌 순서", this::showChainDialog);
        roleValue = navRowValue(advancedBody, "두뇌 용도", this::showRoleDialog);

        TextView privacy = new TextView(this);
        privacy.setText("한도가 찬 두뇌는 잠시 쉬고 다음 두뇌로 넘어가요. 키는 이 휴대폰 안에만 저장되고 백업에도 안 들어가요. "
                + "'키 없이 바로'는 프롬프트가 기록될 수 있어 기본은 꺼져 있어요. 민감한 내용은 폰 두뇌로 답해요.");
        privacy.setTextSize(11);
        privacy.setTextColor(UiTheme.CHAT_FAINT);
        privacy.setLineSpacing(0, 1.3f);
        privacy.setPadding(dp(16), dp(2), dp(16), dp(10));
        advancedBody.addView(privacy);

        groupCaption(advancedBody, "연결 · 권한");
        suggestionValue = navRowValue(advancedBody, "건의 연결", this::showTokenDialog);
        batteryValue = navRowValue(advancedBody, "항상 깨어 있기", () -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        installValue = navRowValue(advancedBody, "업데이트 설치 허용", () ->
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()))));
        exactAlarmValue = navRowValuePlain(advancedBody, "정확한 알람");

        groupCaption(advancedBody, "진단 · 데이터");
        navRowValue(advancedBody, "콜라 로그 확인",
                () -> startActivity(new Intent(this, LogActivity.class)));
        navRowValue(advancedBody, "시스템 알림 기록 정리", () -> {
            AgentDb countDb = new AgentDb(this);
            int count = countDb.countSystemNotices();
            countDb.close();
            if (count == 0) {
                Toast.makeText(this, "정리할 시스템 알림 기록이 없어요.", Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("시스템 알림 기록 정리")
                    .setMessage("시스템 알림 기록 " + count + "개를 지울까요? 대화와 기억은 그대로예요.")
                    .setPositiveButton("정리", (dialog, which) -> {
                        AgentDb db = new AgentDb(this);
                        int removed = db.deleteSystemNotices();
                        db.close();
                        Toast.makeText(this, "시스템 알림 기록 " + removed
                                + "개를 정리했어요. 대화와 기억은 그대로예요.", Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("취소", null)
                    .show();
        });
        navRowValue(advancedBody, "백업 · 휴대폰 이전",
                () -> startActivity(new Intent(this, BackupActivity.class)));

        // 126: 자유 의상 모드는 고급 카드 **맨 끝**으로 내린다. 고급을 펼쳐도 바로
        // 눈에 띄지 않고, 첫 화면(기능 바로가기·내 규칙)에는 절대 나오지 않는다.
        advancedBody.addView(divider());
        groupCaption(advancedBody, "의상 · 민감");
        switchRow(advancedBody, "자유 의상 모드", "폰 안에서만 처리",
                "adult_photo_allowed", false, (button, on) -> {
                    UserRules.setAdultPhotoAllowed(this, on);
                    ((Switch) button).setChecked(on);
                    Toast.makeText(this, on
                                    ? "자유 의상 모드를 켰어요. 사진과 지시는 휴대폰 안에서만 처리해요."
                                    : "자유 의상 모드를 껐어요.", Toast.LENGTH_LONG).show();
                });

        applyAdvancedOpen();
    }

    private void toggleAdvanced() {
        advancedOpen = !advancedOpen;
        prefs.edit().putBoolean(PREF_ADVANCED_OPEN, advancedOpen).apply();
        applyAdvancedOpen();
    }

    private void applyAdvancedOpen() {
        if (advancedBody == null) return;
        advancedBody.setVisibility(advancedOpen ? View.VISIBLE : View.GONE);
        if (advancedToggle != null) {
            advancedToggle.setText(advancedOpen ? "고급 · 개발자 설정  ▴" : "고급 · 개발자 설정  ▸");
            advancedToggle.setContentDescription("고급 개발자 설정, " + (advancedOpen ? "펼침" : "접힘"));
        }
    }

    // ── 값 갱신 ────────────────────────────────────────────────────────
    private void refresh() {
        if (chipApp == null) return;
        boolean ax = AgentAccessibilityService.isRunning();
        boolean nl = isNotificationListenerEnabled();
        boolean brain = LocalBrain.ready9(this) || LocalBrain.readyFast(this)
                || ServerBrain.anyConnected(this);
        styleChip(chipApp, "앱 제어", ax);
        styleChip(chipNoti, "알림 읽기", nl);
        styleChip(chipBrain, "두뇌", brain);
        int off = (ax ? 0 : 1) + (nl ? 0 : 1) + (brain ? 0 : 1);
        if (chipCaption != null) {
            chipCaption.setText(off == 0
                    ? "모두 켜져 있어요 · 눌러서 설정으로 이동"
                    : off + "개가 꺼져 있어요 — 눌러서 켜기");
            chipCaption.setTextColor(off == 0 ? UiTheme.CHAT_MUTED : UiTheme.CHAT_ACCENT);
        }
        if (statusGrid != null && statusGrid.getVisibility() == View.VISIBLE) fillStatusGrid();

        if (approvalSub != null) {
            int ask = 0;
            StringBuilder other = new StringBuilder();
            for (int i = 0; i < UserRules.CATEGORIES.length; i++) {
                String mode = UserRules.approvalMode(this, UserRules.CATEGORIES[i]);
                if (UserRules.ASK.equals(mode)) ask++;
                else other.append(UserRules.CATEGORY_LABELS[i]).append(": ")
                        .append(UserRules.approvalModeLabel(mode)).append(" · ");
            }
            if (ask == UserRules.CATEGORIES.length) {
                approvalSub.setText("결제·예약 · 전송·발행 · 삭제 · 개인정보 4개 모두");
                approvalSub.setTextColor(UiTheme.CHAT_MUTED);
            } else {
                String tail = other.toString();
                if (tail.endsWith(" · ")) tail = tail.substring(0, tail.length() - 3);
                approvalSub.setText(tail);
                approvalSub.setTextColor(UiTheme.CHAT_ACCENT);
            }
            for (int i = 0; i < approvalValues.length; i++) {
                if (approvalValues[i] != null) {
                    approvalValues[i].setText(UserRules.approvalModeLabel(
                            UserRules.approvalMode(this, UserRules.CATEGORIES[i])));
                }
            }
        }
        if (conditionValue != null) {
            String cond = UserRules.autoConditions(this);
            conditionValue.setText(cond == null || cond.trim().isEmpty()
                    ? "조건 없음" : TextUtils.ellipsize(cond, conditionValue.getPaint(), dp(120),
                    TextUtils.TruncateAt.END).toString());
        }

        if (brainDownloadValue != null) {
            brainDownloadValue.setText(LocalBrain.ready9(this) ? "준비됨 ✓ 최신"
                    : LocalBrain.downloading ? "받는 중…" : "약 5.7GB");
        }
        if (gemmaDownloadValue != null) {
            gemmaDownloadValue.setText(LocalBrain.gemmaDisabled(this) ? "Gemma 중지됨 · 눌러서 다시 시도"
                    : LocalBrain.gemmaSelected(this)
                            ? (("qwen4".equals(LocalBrain.lastBrainUsed) || "qwen2".equals(LocalBrain.lastBrainUsed))
                                    ? "Gemma 선택됨 · Qwen이 답하는 중" : "사용 중 ✓ Gemma")
                    : LocalBrain.readyGemma(this) ? "준비됨 · 눌러서 선택 (지금 Qwen)"
                    : LocalBrain.downloading ? "받는 중… 눌러서 취소"
                    : LocalBrain.gemmaPartBytes(this) > 0
                            ? "이어받기 · " + (LocalBrain.gemmaPartBytes(this) * 100 / LocalBrain.GEMMA_BYTES) + "% 받음"
                            : "약 5.0GB");
        }
        if (smallDownloadValue != null) {
            smallDownloadValue.setText(LocalBrain.readyKanana(this) ? "사용 중 ✓ Kanana-2-3B"
                    : LocalBrain.downloading ? "받는 중… 눌러서 취소"
                    : LocalBrain.kananaPartBytes(this) > 0
                            ? "이어받기 · " + (LocalBrain.kananaPartBytes(this) * 100 / LocalBrain.KANANA_BYTES) + "% 받음"
                            : "약 2.2GB · 한국어·도구호출");
        }
        if (brainModeValue != null) {
            brainModeValue.setText(brainModeLabel(prefs.getString("brain_mode", "auto")));
        }
        for (ServerBrain.Provider p : ServerBrain.providers()) {
            TextView row = providerRows.get(p.id);
            if (row != null) row.setText(ServerBrain.rowStatus(this, p));
        }
        if (chainValue != null) chainValue.setText(ServerBrain.chainSummary(this));
        if (roleValue != null) roleValue.setText(ServerBrain.roleSummary(this));
        if (suggestionValue != null) {
            suggestionValue.setText(SuggestionSync.connected(this) ? "연결됨" : "연결하기");
        }
        PowerManager power = getSystemService(PowerManager.class);
        AlarmManager alarm = getSystemService(AlarmManager.class);
        if (batteryValue != null) {
            batteryValue.setText(onOff(power != null
                    && power.isIgnoringBatteryOptimizations(getPackageName())));
        }
        if (installValue != null) {
            installValue.setText(onOff(Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || getPackageManager().canRequestPackageInstalls()));
        }
        if (exactAlarmValue != null) {
            exactAlarmValue.setText(onOff(Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || (alarm != null && alarm.canScheduleExactAlarms())));
        }
    }

    // ── 서버 두뇌 연결(129: 제공자 공통) ─────────────────────────────
    private void showProviderDialog(ServerBrain.Provider p) {
        if (p.keyless) { showKeylessDialog(p); return; }
        if ("custom".equals(p.id)) { showCustomDialog(p); return; }
        showKeyDialog(p);
    }

    /**
     * 138: 키 입력칸에 삼성 패스·Android 자동완성이 끼지 않게 한다.
     * 비밀번호 variation으로 분류하면 로그인 정보 저장 창이 떠서, 가림은
     * PasswordTransformationMethod로만 하고 입력 종류는 일반 텍스트로 둔다.
     */
    private void noAutofill(EditText input) {
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTransformationMethod(
                android.text.method.PasswordTransformationMethod.getInstance());
        input.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            input.setAutofillHints((String[]) null);
        }
    }

    /** 키를 붙여넣는 화면. Cloudflare도 기존 방식대로 한 칸에 계정ID:토큰을 받는다. */
    private void showKeyDialog(ServerBrain.Provider p) {
        String name = ServerBrain.displayLabel(this, p);
        boolean cloudflare = "cloudflare".equals(p.id);
        boolean linked = ServerBrain.connected(this, p);
        EditText input = new EditText(this);
        input.setHint(cloudflare
                ? (linked ? "계정ID:토큰 (비워두면 기존 연결 유지)" : "계정ID:토큰 붙여넣기")
                : name + " API 키 붙여넣기");
        noAutofill(input);
        UiTheme.warmInput(input);
        String preview = ServerBrain.savedPreview(this, p);
        String message = (cloudflare
                ? "한 칸에 계정ID:토큰 형식으로 붙여넣어 주세요. 계정ID는 이메일이 아니라 "
                        + "Cloudflare 화면의 Account ID(32자리)예요."
                : p.note)
                + (preview.isEmpty() ? "" : "\n\n" + preview)
                + "\n\n키는 이 휴대폰 안에만 저장되고 백업에도 안 들어가요."
                + (p.signup == null || p.signup.isEmpty() ? ""
                : "\n\n키 발급: " + p.signup);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(name + (linked ? " 다시 연결" : " 연결하기"))
                .setMessage(message)
                .setView(input)
                .setPositiveButton("연결", null)
                .setNegativeButton("취소", (dialog, which) -> input.setText(""));
        if (linked || !preview.isEmpty()) {
            builder.setNeutralButton("연결 해제", (dialog, which) -> {
                input.setText("");
                ServerBrain.clearKey(this, p);
                Toast.makeText(this, name + " 연결을 해제했어요.", Toast.LENGTH_SHORT).show();
                refresh();
            });
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String value = input.getText().toString().trim();
                    if (cloudflare) {
                        String result = ServerBrain.saveCloudflare(this, value);
                        switch (result) {
                            case "ok":
                                input.setText("");
                                dialog.dismiss();
                                Toast.makeText(this, "Cloudflare 저장했어요. 인증 확인 중이에요…",
                                        Toast.LENGTH_SHORT).show();
                                refresh();
                                verifyProviderAsync(p, "Cloudflare");
                                break;
                            case "existing":
                                input.setText("");
                                dialog.dismiss();
                                Toast.makeText(this, "기존 Cloudflare 연결을 그대로 두고 인증을 확인할게요.",
                                        Toast.LENGTH_SHORT).show();
                                refresh();
                                verifyProviderAsync(p, "Cloudflare");
                                break;
                            case "email":
                                Toast.makeText(this, "계정ID 자리에 이메일이 들어갔어요. Account ID(32자리):토큰으로 넣어 주세요. 기존 연결값은 그대로예요.",
                                        Toast.LENGTH_LONG).show();
                                input.requestFocus();
                                input.selectAll();
                                break;
                            case "token":
                                Toast.makeText(this, "토큰이 필요해요. 계정ID:토큰 형식으로 넣어 주세요. 기존 연결값은 그대로예요.",
                                        Toast.LENGTH_LONG).show();
                                input.requestFocus();
                                input.selectAll();
                                break;
                            default:
                                Toast.makeText(this, "계정ID 형식을 확인해 주세요. Cloudflare 화면의 Account ID(32자리):토큰이에요. 기존 연결값은 그대로예요.",
                                        Toast.LENGTH_LONG).show();
                                input.requestFocus();
                                input.selectAll();
                                break;
                        }
                        return;
                    }
                    if (value.isEmpty()) {
                        Toast.makeText(this, "붙여넣은 값이 없어요. " + name + " API 키를 붙여넣어 주세요.",
                                Toast.LENGTH_LONG).show();
                        input.requestFocus();
                        return;
                    }
                    boolean ok = ServerBrain.saveKey(this, p, value);
                    if (!ok) {
                        Toast.makeText(this, name + " 키 형식을 확인해 주세요. 기존 연결값은 그대로예요.",
                                Toast.LENGTH_LONG).show();
                        input.requestFocus();
                        input.selectAll();
                        refresh();
                        return;
                    }
                    input.setText("");
                    dialog.dismiss();
                    Toast.makeText(this, name + " 저장했어요. 인증 확인 중이에요…",
                            Toast.LENGTH_SHORT).show();
                    refresh();
                    verifyProviderAsync(p, name);
                }));
        dialog.show();
    }

    /** 137: 저장 직후 백그라운드 최소 호출로 인증을 확인해 결과를 알린다. */
    private void verifyProviderAsync(ServerBrain.Provider p, String name) {
        new Thread(() -> {
            String state = ServerBrain.verify(this, p);
            runOnUiThread(() -> {
                String msg;
                switch (state) {
                    case "ok":
                        msg = name + " 연결됨 ✓ 확인됐어요. 이제 두뇌 순서대로 써요.";
                        break;
                    case "auth":
                        msg = name + " 저장됨 · 인증 실패예요. 키(토큰)를 확인해 주세요.";
                        break;
                    case "config":
                        msg = name + " 저장됨 · 형식 확인이 필요해요. 주소·모델·계정ID를 봐주세요.";
                        break;
                    case "rate":
                        msg = name + " 저장됐어요. 한도 때문에 인증 확인은 못 했어요.";
                        break;
                    default:
                        msg = name + " 저장됐어요. 네트워크 때문에 인증 확인은 못 했어요.";
                        break;
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    /** 키 없이 쓰는 두뇌. 기본은 꺼져 있고, 켜는 순간 무엇이 나가는지 분명히 적는다. */
    private void showKeylessDialog(ServerBrain.Provider p) {
        boolean on = ServerBrain.keylessEnabled(this, p);
        new AlertDialog.Builder(this)
                .setTitle("키 없이 바로 쓰기")
                .setMessage("계정·키 없이 무료 모델을 쓰는 길이에요. 시간당 200회 정도 되고, 한도가 차면 자동으로 다음 두뇌로 넘어가요.\n\n"
                        + "대신 이 경로는 프롬프트가 기록·개선에 쓰일 수 있어요. 개인적인 내용은 보내지 않는 게 좋아요. "
                        + "민감한 내용은 지금도 폰 두뇌로 답해요.")
                .setPositiveButton(on ? "끄기" : "켜기", (dialog, which) -> {
                    ServerBrain.setKeylessEnabled(this, p, !on);
                    Toast.makeText(this, on ? "껐어요. 직접 넣은 키만 써요." : "켰어요. 맨 뒤 순서로 써요.",
                            Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    /** 직접 입력: OpenAI 호환 주소·모델·키를 한 번에 받는다(다른 무료 서비스도 이걸로 붙는다). */
    private void showCustomDialog(ServerBrain.Provider p) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        EditText label = new EditText(this);
        label.setHint("이름 (예: OpenRouter 2번)");
        label.setText(ServerBrain.customLabel(this));
        EditText base = new EditText(this);
        base.setHint("주소 (예: https://openrouter.ai/api/v1)");
        // 136: 저장 위치(secrets)와 같은 곳에서 읽는다. 예전에는 owner를 읽어 늘 비어 보였다.
        base.setText(ServerBrain.customBaseUrl(this));
        EditText model = new EditText(this);
        model.setHint("모델 이름 (예: google/gemma-4-31b-it:free)");
        model.setText(ServerBrain.customModel(this));
        EditText key = new EditText(this);
        key.setHint(ServerBrain.connected(this, p) ? "API 키 (비워두면 기존 키 유지)" : "API 키");
        noAutofill(key);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        for (EditText e : new EditText[]{label, base, model, key}) {
            e.setSingleLine(true);
            e.setSaveEnabled(false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
                e.setAutofillHints((String[]) null);
            }
            UiTheme.warmInput(e);
            box.addView(e);
        }
        new AlertDialog.Builder(this)
                .setTitle("직접 입력 (OpenAI 호환)")
                .setMessage("Chat Completions를 쓰는 서비스면 무엇이든 붙어요. 같은 서비스를 한 번 더 넣어 "
                        + "대화용·우편함용 키를 따로 쓸 수도 있어요(무료 한도가 두 배가 돼요).")
                .setView(box)
                .setPositiveButton("저장", (dialog, which) -> {
                    boolean ok = ServerBrain.saveCustom(this, label.getText().toString(),
                            base.getText().toString(), model.getText().toString(),
                            key.getText().toString());
                    Toast.makeText(this, ok ? "저장했어요. 인증 확인 중이에요…"
                                    : "주소(https://…), 모델 이름, API 키가 모두 필요해요.",
                            Toast.LENGTH_LONG).show();
                    refresh();
                    if (ok) verifyProviderAsync(p, ServerBrain.displayLabel(this, p));
                })
                .setNeutralButton("지우기", (dialog, which) -> {
                    ServerBrain.clearCustom(this);
                    Toast.makeText(this, "지웠어요.", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    /** 두뇌 순서: 누른 두뇌를 맨 앞으로 올린다(앞에 있는 것부터 쓴다). */
    private void showChainDialog() {
        java.util.List<ServerBrain.Provider> order = ServerBrain.chainOrder(this);
        String[] items = new String[order.size()];
        for (int i = 0; i < order.size(); i++) {
            ServerBrain.Provider p = order.get(i);
            items[i] = (i + 1) + ". " + ServerBrain.displayLabel(this, p)
                    + (ServerBrain.connected(this, p) ? "" : " · 연결 안 됨");
        }
        new AlertDialog.Builder(this)
                .setTitle("두뇌 순서 — 누르면 맨 앞으로")
                .setItems(items, (dialog, which) -> {
                    ServerBrain.Provider p = order.get(which);
                    ServerBrain.promote(this, p.id);
                    Toast.makeText(this, ServerBrain.displayLabel(this, p) + "를 맨 앞으로 올렸어요.",
                            Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    /** 두뇌 용도: 둘 다 → 대화만 → 우편함만 순서로 바뀐다. */
    private void showRoleDialog() {
        java.util.List<ServerBrain.Provider> linked = new java.util.ArrayList<>();
        for (ServerBrain.Provider p : ServerBrain.chainOrder(this)) {
            if (ServerBrain.connected(this, p)) linked.add(p);
        }
        if (linked.isEmpty()) {
            Toast.makeText(this, "먼저 두뇌 키를 연결해 주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = new String[linked.size()];
        for (int i = 0; i < linked.size(); i++) {
            ServerBrain.Provider p = linked.get(i);
            items[i] = ServerBrain.displayLabel(this, p) + " · "
                    + ServerBrain.roleLabel(ServerBrain.role(this, p));
        }
        new AlertDialog.Builder(this)
                .setTitle("두뇌 용도 — 누를 때마다 바뀜")
                .setItems(items, (dialog, which) -> {
                    ServerBrain.Provider p = linked.get(which);
                    String next = ServerBrain.nextRole(ServerBrain.role(this, p));
                    ServerBrain.setRole(this, p, next);
                    Toast.makeText(this, ServerBrain.displayLabel(this, p) + ": "
                            + ServerBrain.roleLabel(next), Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void showTokenDialog() {
        EditText input = new EditText(this);
        input.setHint("GitHub 토큰 붙여넣기");
        noAutofill(input);
        UiTheme.warmInput(input);
        new AlertDialog.Builder(this)
                .setTitle("건의 연결하기")
                .setMessage("콜라에서 건의하면 Muse에게 자동으로 전달돼요. 본인 GitHub 토큰을 한 번만 넣어주세요. 토큰은 이 휴대폰 안에만 저장돼요.")
                .setView(input)
                .setPositiveButton("연결", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    SuggestionSync.saveToken(this, value);
                    Toast.makeText(this, "건의 연결됐어요.", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showAutoConditionsDialog() {
        EditText input = new EditText(this);
        input.setHint("예: 티스토리, 임시저장 (쉼표로 구분, 모두 들어 있을 때만 자동)");
        input.setText(UserRules.autoConditions(this));
        input.setMinLines(2);
        UiTheme.warmInput(input);
        new AlertDialog.Builder(this)
                .setTitle("조건부 자동 실행 조건")
                .setMessage("승인 규칙이 '조건 맞으면 자동'인 행동은, 여기 적은 조건이 실행 내용에 모두 들어 있을 때만 자동으로 해요. 비워두면 자동 실행하지 않고 물어봐요.")
                .setView(input)
                .setPositiveButton("저장", (dialog, which) -> {
                    UserRules.setAutoConditions(this, input.getText().toString());
                    Toast.makeText(this, "자동 실행 조건을 저장했어요.", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ── 행·카드 헬퍼 ───────────────────────────────────────────────────
    private LinearLayout card(LinearLayout root) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackground(UiTheme.warmCardBg(this));
        container.setElevation(dp(1));
        container.setClipToOutline(true);
        container.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        root.addView(container, lp);
        return container;
    }

    private void sectionLabel(LinearLayout root, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        UiTheme.warmSection(label);
        label.setPadding(dp(4), dp(16), dp(4), dp(6));
        root.addView(label);
    }

    /** 지금 설치된 앱 버전(예: 0.10.48). 못 읽으면 빈 문자열. */
    private String appVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable e) {
            return "";
        }
    }

    private void groupCaption(LinearLayout card, String text) {
        TextView caption = new TextView(this);
        caption.setText(text);
        caption.setTextSize(10.5f);
        caption.setTextColor(UiTheme.CHAT_FAINT);
        caption.setLetterSpacing(0.06f);
        caption.setPadding(dp(16), dp(12), dp(16), dp(2));
        card.addView(caption);
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(UiTheme.CHAT_BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(dp(16), dp(6), dp(16), dp(2));
        line.setLayoutParams(lp);
        return line;
    }

    /** 이동 행: 라벨(+부제) + 오른쪽 값 + › */
    private LinearLayout navRow(LinearLayout card, String label, String sub, String value,
                                Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(sub == null ? 47 : 56));
        row.setPadding(dp(16), dp(8), dp(14), dp(8));
        row.setBackgroundResource(selectable());

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextSize(15);
        title.setTextColor(UiTheme.CHAT_TEXT);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(title);
        if (sub != null) {
            TextView subtitle = new TextView(this);
            subtitle.setText(sub);
            subtitle.setTextSize(11.5f);
            subtitle.setTextColor(UiTheme.CHAT_MUTED);
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(subtitle);
        }
        row.addView(column, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (value != null) {
            TextView valueView = new TextView(this);
            valueView.setText(value);
            valueView.setTextSize(12);
            valueView.setTextColor(UiTheme.CHAT_MUTED);
            valueView.setMaxLines(1);
            valueView.setEllipsize(TextUtils.TruncateAt.END);
            valueView.setPadding(dp(8), 0, dp(6), 0);
            row.addView(valueView);
        }
        TextView chevron = new TextView(this);
        chevron.setText("›");
        chevron.setTextSize(17);
        chevron.setTextColor(UiTheme.CHAT_FAINT);
        row.addView(chevron);
        row.setOnClickListener(v -> onClick.run());
        row.setContentDescription(label + (sub == null ? "" : ", " + sub) + ", 버튼");
        card.addView(row);
        return row;
    }

    /** 표시 전용 행(누를 곳 없음). */
    private TextView navRowPlain(LinearLayout card, String label) {
        return navRowValuePlain(card, label);
    }

    private TextView navRowValuePlain(LinearLayout card, String label) {
        LinearLayout row = (LinearLayout) navRow(card, label, null, null, () -> { });
        row.setBackground(null);
        TextView value = new TextView(this);
        value.setTextSize(12);
        value.setTextColor(UiTheme.CHAT_MUTED);
        value.setPadding(dp(8), 0, dp(2), 0);
        // 마지막 꺾쇠(›) 앞에 값을 끼운다.
        row.removeViewAt(row.getChildCount() - 1);
        row.addView(value, row.getChildCount());
        return value;
    }

    /** 이동 행을 만들어 오른쪽 값 TextView를 돌려준다(값만 갱신할 때 쓴다). */
    private TextView navRowValue(LinearLayout card, String label, Runnable onClick) {
        LinearLayout row = (LinearLayout) navRow(card, label, null, "", onClick);
        TextView value = (TextView) row.getChildAt(row.getChildCount() - 2);
        return value;
    }

    /** 스위치 행: 행 전체를 눌러도 토글. 저장 키는 117과 동일. */
    private Switch switchRow(LinearLayout card, String label, String sub, String key,
                             boolean fallback, android.widget.CompoundButton.OnCheckedChangeListener extra) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(sub == null ? 47 : 56));
        row.setPadding(dp(16), dp(8), dp(12), dp(8));
        row.setBackgroundResource(selectable());

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextSize(15);
        title.setTextColor(UiTheme.CHAT_TEXT);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(title);
        if (sub != null) {
            TextView subtitle = new TextView(this);
            subtitle.setText(sub);
            subtitle.setTextSize(11.5f);
            subtitle.setTextColor(UiTheme.CHAT_MUTED);
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(subtitle);
        }
        row.addView(column, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch toggle = new Switch(this);
        UiTheme.tintSwitch(toggle);
        // 키 종류에 따라 저장 함수가 다르다(사진 2개는 UserRules 전용 setter).
        final boolean photoKey = "adult_photo_allowed".equals(key)
                || "server_photo_edit_consent".equals(key);
        if (photoKey) {
            toggle.setChecked("adult_photo_allowed".equals(key)
                    ? UserRules.adultPhotoAllowed(this) : UserRules.serverPhotoEditConsent(this));
        } else {
            toggle.setChecked(UserRules.bool(this, key, fallback));
        }
        toggle.setContentDescription(label);
        toggle.setOnCheckedChangeListener((button, on) -> {
            if ("adult_photo_allowed".equals(key)) UserRules.setAdultPhotoAllowed(this, on);
            else if ("server_photo_edit_consent".equals(key)) UserRules.setServerPhotoEditConsent(this, on);
            else UserRules.setBool(this, key, on);
            if (extra != null) extra.onCheckedChanged(button, on);
        });
        row.addView(toggle);
        row.setOnClickListener(v -> toggle.toggle());
        card.addView(row);
        return toggle;
    }

    private int selectable() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private boolean isNotificationListenerEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        if (enabled == null) return false;
        ComponentName component = new ComponentName(this, AgentNotificationListener.class);
        return enabled.contains(component.flattenToString()) || enabled.contains(getPackageName());
    }

    private String onOff(boolean value) {
        return value ? "켜짐" : "꺼짐";
    }

    private String brainModeLabel(String mode) {
        if ("phone".equals(mode)) return "폰 두뇌만";
        if ("server".equals(mode)) return "서버 두뇌만";
        if ("fast".equals(mode)) return "빠른 두뇌만";
        if ("big".equals(mode)) return "큰 두뇌만";
        // 129: 제공자가 늘어 이름을 다 적으면 줄을 넘치므로 개수로 짧게.
        int linked = ServerBrain.connectedCount(this);
        return linked == 0 ? "자동 (폰 두뇌)" : "자동 (서버 " + linked + "개 → 폰)";
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
