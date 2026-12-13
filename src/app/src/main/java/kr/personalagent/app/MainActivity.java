package kr.personalagent.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQUEST_PICK_AVATAR = 42;

    private AgentDb db;
    private NanoAgent nanoAgent;
    private UpdateManager updateManager;
    private TextView titleView;
    private ImageView avatarView;
    private android.widget.ProgressBar workBar;
    private TextView workText;
    private long workStartMs;
    private TextView statusView;
    private LinearLayout transcriptView;
    private ScrollView transcriptScroll;
    private EditText inputView;
    private SharedPreferences prefs;
    private int lastTranscriptHash = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        nanoAgent = new NanoAgent(this);
        updateManager = new UpdateManager(this);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        NotificationHelper.ensureChannels(this);
        requestNotificationPermission();
        buildUi();
        refresh();
        if (prefs.getString("owner_name", "").trim().isEmpty()) {
            showOnboarding();
        }
        nanoAgent.checkAndDownload(new NanoAgent.Callback() {
            @Override public void onResult(String text) { refresh(); }
            @Override public void onError(String message) { refresh(); }
        });
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                nanoAgent.checkAndDownload(new NanoAgent.Callback() {
                    @Override public void onResult(String text) { refresh(); }
                    @Override public void onError(String message) { refresh(); }
                });
                refresh();
                if (!"사용 가능".equals(NanoAgent.downloadState)) {
                    new Handler(Looper.getMainLooper()).postDelayed(this, 5000);
                }
            }
        }, 5000);
        autoCheckUpdates();
        SelfImprovement.runDailyCheck(this);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        if (prefs != null) autoCheckUpdates();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 17, 20));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(8));
        Button menu = roundButton("☰", Color.rgb(35, 37, 43), Color.WHITE);
        menu.setOnClickListener(v -> showMainMenu());
        header.addView(menu, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        avatarView = new ImageView(this);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarView.setClipToOutline(true);
        avatarView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        avatarView.setImageResource(R.drawable.ic_launcher);
        avatarView.setOnClickListener(v -> {
            v.animate().scaleX(1.25f).scaleY(1.25f).rotation(8f).setDuration(160)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(220).start())
                    .start();
            showIdentitySettings();
        });
        android.animation.ObjectAnimator bob = android.animation.ObjectAnimator.ofFloat(avatarView, "translationY", 0f, -6f, 0f);
        bob.setDuration(1800);
        bob.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        bob.start();
        android.animation.ObjectAnimator sway = android.animation.ObjectAnimator.ofFloat(avatarView, "rotation", -2f, 2f, -2f);
        sway.setDuration(2600);
        sway.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        sway.start();
        center.addView(avatarView, new LinearLayout.LayoutParams(dp(46), dp(46)));
        titleView = new TextView(this);
        titleView.setText("콜라"); titleView.setTextSize(15); titleView.setTextColor(Color.WHITE);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); titleView.setGravity(Gravity.CENTER);
        center.addView(titleView);
        statusView = new TextView(this);
        statusView.setTextSize(10); statusView.setTextColor(Color.rgb(156, 163, 175)); statusView.setGravity(Gravity.CENTER);
        center.addView(statusView);
        header.addView(center, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button invite = button("초대");
        invite.setTextColor(Color.WHITE); invite.setTextSize(14);
        GradientDrawable inviteBg = new GradientDrawable();
        inviteBg.setColor(Color.rgb(35, 37, 43)); inviteBg.setCornerRadius(dp(26)); invite.setBackground(inviteBg);
        invite.setOnClickListener(v -> Toast.makeText(this, "깨끗한 APK를 나눠 주면 각자 자기 휴대폰에서 개인화할 수 있어요.", Toast.LENGTH_LONG).show());
        header.addView(invite, new LinearLayout.LayoutParams(dp(72), dp(52)));
        root.addView(header, matchWrap());
        workBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        workBar.setIndeterminate(true);
        workBar.setVisibility(View.GONE);
        root.addView(workBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
        workText = new TextView(this);
        workText.setTextColor(Color.rgb(253, 224, 171));
        workText.setTextSize(12);
        workText.setGravity(Gravity.CENTER);
        workText.setPadding(0, dp(4), 0, dp(4));
        workText.setVisibility(View.GONE);
        root.addView(workText);
        transcriptScroll = new ScrollView(this);
        transcriptView = new LinearLayout(this);
        transcriptView.setOrientation(LinearLayout.VERTICAL);
        transcriptView.setPadding(dp(14), dp(10), dp(14), dp(14));
        transcriptScroll.addView(transcriptView);
        root.addView(transcriptScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL); inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(Color.rgb(35, 37, 43)); rowBg.setCornerRadius(dp(32)); inputRow.setBackground(rowBg);
        Button plus = button("+"); plus.setTextSize(26); plus.setTextColor(Color.WHITE); plus.setBackgroundColor(Color.TRANSPARENT);
        plus.setOnClickListener(v -> showMainMenu());
        inputRow.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(48)));
        inputView = new EditText(this);
        inputView.setHint("메시지 보내기"); inputView.setHintTextColor(Color.rgb(156, 163, 175));
        inputView.setTextColor(Color.WHITE); inputView.setTextSize(16); inputView.setBackgroundColor(Color.TRANSPARENT);
        inputView.setSingleLine(false); inputView.setMinLines(1); inputView.setMaxLines(4);
        inputView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        inputRow.addView(inputView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button mic = button("🎙"); mic.setTextSize(18); mic.setBackgroundColor(Color.TRANSPARENT);
        mic.setOnClickListener(v -> Toast.makeText(this, "음성 입력은 다음 버전에서 연결할게요.", Toast.LENGTH_SHORT).show());
        inputRow.addView(mic, new LinearLayout.LayoutParams(dp(44), dp(48)));
        Button send = roundButton("↑", Color.WHITE, Color.BLACK); send.setTextSize(22);
        send.setOnClickListener(v -> sendMessage());
        inputRow.addView(send, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout inputWrap = new LinearLayout(this);
        inputWrap.setPadding(dp(12), dp(6), dp(12), dp(8)); inputWrap.addView(inputRow, matchWrap());
        root.addView(inputWrap, matchWrap());
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL); nav.setPadding(dp(8), dp(4), dp(8), dp(18)); nav.setBackgroundColor(Color.rgb(16, 17, 20));
        nav.addView(navItem("💬\n채팅", true, v -> refresh()));
        nav.addView(navItem("✚\n미니앱", false, v -> startActivity(new Intent(this, MiniAppsActivity.class))));
        nav.addView(navItem("🧭\n학습", false, v -> startActivity(new Intent(this, LearnActivity.class))));
        nav.addView(navItem("⚙\n설정", false, v -> startActivity(new Intent(this, AdminActivity.class))));
        root.addView(nav, matchWrap());
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int ime = 0; int navInset = 0; int status = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
                navInset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                status = insets.getInsets(WindowInsets.Type.statusBars()).top;
            } else {
                navInset = insets.getSystemWindowInsetBottom();
                status = insets.getSystemWindowInsetTop();
            }
            v.setPadding(0, status, 0, Math.max(ime, navInset));
            if (transcriptScroll != null) {
                transcriptScroll.postDelayed(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()), 80);
                transcriptScroll.postDelayed(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()), 300);
            }
            return insets;
        });
        setContentView(root);
        root.requestApplyInsets();
    }

    private Button roundButton(String text, int bgColor, int textColor) {
        Button b = button(text); b.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL); bg.setColor(bgColor); b.setBackground(bg);
        return b;
    }

    private Button navItem(String text, boolean active, View.OnClickListener listener) {
        Button b = button(text); b.setTextSize(11);
        b.setTextColor(active ? Color.WHITE : Color.rgb(107, 114, 128));
        b.setBackgroundColor(Color.TRANSPARENT); b.setOnClickListener(listener);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(54), 1f));
        return b;
    }

    private Button chip(String text, View.OnClickListener listener) {
        Button b = button(text);
        b.setTextSize(13);
        b.setTextColor(Color.rgb(55, 65, 81));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), Color.rgb(229, 231, 235));
        b.setBackground(bg);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        params.setMargins(0, 0, dp(8), 0);
        b.setLayoutParams(params);
        return b;
    }

    private void showMainMenu() {
        android.app.Dialog dialog = new android.app.Dialog(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(22), dp(54), dp(22), dp(30));
        sheet.setBackgroundColor(Color.rgb(18, 19, 23));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(prefs.getString("agent_name", "콜라"));
        name.setTextColor(Color.WHITE);
        name.setTextSize(30);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView search = new TextView(this);
        search.setText("⌕");
        search.setTextColor(Color.WHITE);
        search.setTextSize(28);
        header.addView(search);
        sheet.addView(header);
        TextView section = new TextView(this);
        section.setText("탭");
        section.setTextColor(Color.rgb(156, 163, 175));
        section.setTextSize(14);
        section.setPadding(0, dp(26), 0, dp(8));
        sheet.addView(section);
        String[][] items = {
                {"💬", "기본 채팅"},
                {"🧭", "둘러보기"},
                {"👥", "연락처"},
                {"🗂", "보관함"},
                {"👤", "나의 콜라"},
                {"✚", "새 미니앱 만들기"},
                {"⬆", "업데이트"},
                {"✎", "건의"}
        };
        for (int i = 0; i < items.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(13), dp(16), dp(13));
            if (i == 0) {
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setColor(Color.rgb(52, 55, 63));
                rowBg.setCornerRadius(dp(28));
                row.setBackground(rowBg);
            }
            TextView icon = new TextView(this);
            icon.setText(items[i][0]);
            icon.setTextSize(20);
            row.addView(icon, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView title = new TextView(this);
            title.setText(items[i][1]);
            title.setTextColor(i == 5 ? Color.rgb(170, 176, 188) : Color.WHITE);
            title.setTextSize(19);
            row.addView(title);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                switch (which) {
                    case 0: refresh(); break;
                    case 1: startActivity(new Intent(this, LearnActivity.class)); break;
                    case 2: startActivity(new Intent(this, AppControlActivity.class)); break;
                    case 3: startActivity(new Intent(this, BackupActivity.class)); break;
                    case 4: startActivity(new Intent(this, AdminActivity.class)); break;
                    case 5: startActivity(new Intent(this, MiniAppsActivity.class)); break;
                    case 6: showUpdateMenu(); break;
                    case 7: showSuggestions(); break;
                }
            });
            sheet.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        View divider = new View(this);
        divider.setBackgroundColor(Color.rgb(55, 58, 66));
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        divParams.setMargins(0, dp(18), 0, dp(18));
        sheet.addView(divider, divParams);
        TextView recentTitle = new TextView(this);
        recentTitle.setText("추가 대화");
        recentTitle.setTextColor(Color.rgb(156, 163, 175));
        recentTitle.setTextSize(14);
        sheet.addView(recentTitle);
        java.util.List<String> recent = db.recentMessages(8);
        for (String message : recent) {
            TextView item = new TextView(this);
            String text = message.replaceFirst("^(owner|agent): ", "");
            if (text.length() > 28) text = text.substring(0, 28) + "…";
            item.setText("💬  " + text);
            item.setTextColor(Color.WHITE);
            item.setTextSize(16);
            item.setPadding(dp(4), dp(12), dp(4), dp(12));
            item.setOnClickListener(v -> { dialog.dismiss(); refresh(); });
            sheet.addView(item);
        }
        scroll.addView(sheet);
        dialog.setContentView(scroll);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.rgb(18, 19, 23)));
            window.setGravity(Gravity.START);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
            window.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    private void showWorkProgress(String label) {
        workStartMs = System.currentTimeMillis();
        if (workBar != null) workBar.setVisibility(View.VISIBLE);
        if (workText != null) {
            workText.setVisibility(View.VISIBLE);
            workText.setText("💻 " + label + " · 0초 · 보통 10초 안에 끝나요");
        }
        android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (workText == null || workText.getVisibility() != View.VISIBLE) return;
                long sec = (System.currentTimeMillis() - workStartMs) / 1000;
                String elapsed = sec >= 3600 ? (sec / 3600) + "시간 " + ((sec % 3600) / 60) + "분" : sec >= 60 ? (sec / 60) + "분 " + (sec % 60) + "초" : sec + "초";
                workText.setText("💻 " + label + " · " + elapsed + " 지남 · 보통 10초 안에 끝나요");
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void hideWorkProgress() {
        if (workBar != null) workBar.setVisibility(View.GONE);
        if (workText != null) workText.setVisibility(View.GONE);
    }

    private void sendMessage() {
        String text = inputView.getText().toString().trim();
        if (text.isEmpty()) return;
        inputView.setText("");
        inputView.requestFocus();
        android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (imm != null) imm.showSoftInput(inputView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        db.addMessage("owner", text);

        if (text.startsWith("기억해")) {
            String memory = text.replaceFirst("^기억해[, ]*", "").trim();
            if (!memory.isEmpty()) db.addMemory(memory, "owner_chat");
        }

        String local = localAnswer(text);
        if (local != null) {
            db.addMessage("agent", local);
            refresh();
            return;
        }
        refresh();
        statusView.setText("💻 노트북으로 작업 중…");
        showWorkProgress("답변 만드는 중");

        String prompt = buildPrompt(text);
        nanoAgent.generate(prompt, new NanoAgent.Callback() {
            @Override
            public void onResult(String result) {
                hideWorkProgress();
                db.addMessage("agent", result.replace("주인님, ", "").replace("주인님", "승운님"));
                refresh();
            }

            @Override
            public void onError(String message) {
                hideWorkProgress();
                String fallback = "아직 모델 준비 중이에요. " + message + "\nWi-Fi에 연결하고 충전하면서 잠시 기다려 주세요. 준비되면 바로 대답할게요.";
                List<String> recent = db.recentMessages(1);
                if (recent.isEmpty() || !recent.get(0).equals("agent: " + fallback)) {
                    db.addMessage("agent", fallback);
                }
                refresh();
            }
        });
    }

    private String localAnswer(String text) {
        String owner = prefs.getString("owner_name", "").trim();
        String agent = prefs.getString("agent_name", "콜라").trim();
        if (text.contains("내가 누군지") || text.contains("내 이름") || text.contains("나는 누구")) {
            return owner.isEmpty()
                    ? "아직 주인 이름을 저장하지 않았어요. 오른쪽 위 메뉴에서 개인화를 먼저 해주세요."
                    : "네, 알아요. " + owner + "님이에요. 저는 " + agent + "이고, 이 휴대폰 안에서 " + owner + "님을 위해 일해요.";
        }
        if (text.contains("너는 누구") || text.contains("네 이름") || text.contains("니 이름")) {
            return "저는 " + agent + "예요. " + (owner.isEmpty() ? "주인" : owner + "님") + " 전용 개인 에이전트입니다.";
        }
        if (text.startsWith("건의") || text.contains("기능 추가해") || text.contains("기능 넣어") || text.contains("이렇게 바꿔줘") || text.contains("수정해줘") || text.contains("고쳐줘") || text.contains("바꿔줘")) {
            String old = prefs.getString("suggestions", "");
            String updated = old.isEmpty() ? "- " + text : old + "\n- " + text;
            prefs.edit().putString("suggestions", updated).apply();
            db.audit("suggestion_added", text);
            return "기록했어요. 다음 업데이트에 반영할게요.";
        }
        if (text.contains("다운") && (text.contains("끝") || text.contains("언제") || text.contains("됐"))) {
            if ("사용 가능".equals(NanoAgent.downloadState)) return "네, 다운로드 끝났어요. 이제 바로 대답할 수 있어요.";
            return "아직 다운로드 중이에요. 위쪽 상태 표시에서 진행 상황을 확인할 수 있어요. Wi-Fi와 충전을 유지해 주세요.";
        }
        if (text.equals("안녕") || text.startsWith("안녕하세요") || text.startsWith("하이")) {
            return "안녕하세요" + (owner.isEmpty() ? "" : ", " + owner + "님") + ". 무엇을 해드릴까요?";
        }
        if (text.startsWith("기억해")) {
            return "기억했어요.";
        }
        return null;
    }

    private String buildPrompt(String userText) {
        String owner = prefs.getString("owner_name", "주인");
        String preference = prefs.getString("owner_preference", "");
        List<String> memories = db.recentMemories(12);
        List<String> messages = db.recentMessages(10);

        StringBuilder prompt = new StringBuilder();
        prompt.append("너는 이 휴대폰 주인만을 위해 일하는 개인 에이전트다. 한국어로 친구처럼 자연스럽게, 3문장 이내로 짧게 답하라.\n");
        prompt.append("마크다운 기호(**, #, - 목록)를 쓰지 마라. 주인님이라고 부르지 말고 이름이나 님으로 불러라.\n");
        prompt.append("모델 다운로드는 이미 끝났고 너는 지금 정상 작동 중이다. 다운로드나 알림 확인을 주인에게 시키지 마라.\n");
        prompt.append("너의 호출명: ").append(prefs.getString("agent_name", "콜라")).append("\n");
        prompt.append("현재 모드: ").append(prefs.getString("agent_mode", "일반")).append("\n");
        prompt.append("주인 이름: ").append(owner).append("\n");
        if (!preference.isEmpty()) prompt.append("주인 선호: ").append(preference).append("\n");
        prompt.append("중요한 행동은 실행 전에 승인을 받아야 한다. 조건부 사전 승인이 명확할 때만 자동 실행할 수 있다.\n");
        prompt.append("아직 실제 도구 실행 결과가 없으면 실행했다고 거짓말하지 말고, 필요한 도구와 승인 여부를 밝혀라.\n");
        prompt.append("너는 피클과 Muse처럼 일하는 에이전트다. 피클은 전화·예약·주문을 대신 처리하고, Muse는 앱과 문서를 만들고 기억한다. 너도 말만 하지 말고 할 수 있는 일은 바로 하겠다고 하고, 못 하는 일은 솔직히 말하라.\n");
        prompt.append("같은 말을 반복하지 마라. 이미 말한 내용을 다시 묻지 마라. '시작할까요?'라고 되묻지 말고 바로 시작하라.\n");
        prompt.append("어려운 말과 긴 설명을 쓰지 마라. 쉬운 말로 짧게 답하라.\n\n");
        if (!memories.isEmpty()) {
            prompt.append("[기억]\n");
            for (String memory : memories) prompt.append("- ").append(memory).append("\n");
            prompt.append("\n");
        }
        if (!messages.isEmpty()) {
            prompt.append("[최근 대화]\n");
            for (String message : messages) prompt.append(message).append("\n");
            prompt.append("\n");
        }
        prompt.append("[현재 요청]\n").append(userText);
        return prompt.toString();
    }

    private void checkModel() {
        statusView.setText("Gemini Nano 상태 확인 중…");
        nanoAgent.checkAndDownload(new NanoAgent.Callback() {
            @Override public void onResult(String text) {
                Toast.makeText(MainActivity.this, text, Toast.LENGTH_LONG).show();
                refresh();
            }
            @Override public void onError(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    private void scheduleScreenOffTest() {
        long runAt = System.currentTimeMillis() + 60_000;
        long taskId = db.addTask(
                "화면 꺼짐 자동 실행 테스트",
                "데이터가 켜진 상태에서 화면을 꺼도 예약 작업이 실행되는지 확인",
                runAt);
        Scheduler.scheduleTask(this, taskId, runAt);
        db.addMessage("agent", "1분 뒤 실행되도록 예약했어요. 지금 화면을 꺼 보세요. 실행되면 알림이 옵니다.");
        refresh();
    }

    private void createApprovalTest() {
        long approvalId = db.addApproval(
                "테스트 행동",
                "이것은 승인 흐름 테스트입니다. 승인해도 실제 결제·예약·전송은 하지 않습니다.");
        NotificationHelper.showApproval(this, approvalId, "테스트 행동",
                "승인 또는 거절을 선택해 보세요. 실제 외부 행동은 없습니다.");
        db.addMessage("agent", "승인 요청 알림을 보냈어요. 알림에서 승인 또는 거절을 눌러 보세요.");
        refresh();
    }

    private void showCurrentScreen() {
        String snapshot = AgentAccessibilityService.isRunning()
                ? AgentAccessibilityService.latestSnapshot()
                : "접근성 서비스가 꺼져 있어요. ‘권한 설정’에서 ‘콜라 앱 제어’를 켜 주세요.";
        new AlertDialog.Builder(this)
                .setTitle("현재 화면")
                .setMessage(snapshot)
                .setPositiveButton("확인", null)
                .show();
    }

    private void showPermissionSettings() {
        String[] items = {
                "배터리 최적화 제외", "정확한 알람 허용", "접근성: 다른 앱 읽고 조작",
                "알림 읽기", "앱 알림", "Wi-Fi 절전·자동 전환", "에이전트 서비스 시작"
        };
        new AlertDialog.Builder(this)
                .setTitle("권한과 자동 실행 설정")
                .setItems(items, (dialog, which) -> openPermission(which))
                .setNegativeButton("닫기", null)
                .show();
    }

    private void openPermission(int which) {
        try {
            switch (which) {
                case 0:
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                .setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } else {
                        Toast.makeText(this, "이미 배터리 최적화에서 제외돼 있어요.", Toast.LENGTH_SHORT).show();
                    }
                    break;
                case 1:
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                .setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    }
                    break;
                case 2:
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    break;
                case 3:
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    break;
                case 4:
                    Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(intent);
                    break;
                case 5:
                    Toast.makeText(this, "Wi-Fi 절전 모드를 끄고, 약한 Wi-Fi에서는 모바일 데이터로 전환되게 설정해 주세요.", Toast.LENGTH_LONG).show();
                    startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                    break;
                case 6:
                    Intent service = new Intent(this, AgentForegroundService.class);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
                    else startService(service);
                    Toast.makeText(this, "에이전트 서비스를 시작했어요.", Toast.LENGTH_SHORT).show();
                    break;
            }
        } catch (Exception e) {
            Toast.makeText(this, "설정 화면을 열지 못했어요: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showOnboarding() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), 0);

        EditText name = new EditText(this);
        name.setHint("내 이름 또는 불러 줄 호칭");
        name.setText(prefs.getString("owner_name", ""));
        layout.addView(name);

        EditText agentName = new EditText(this);
        agentName.setHint("에이전트 호출명 예: 뮤즈, 피클, 비서");
        agentName.setText(prefs.getString("agent_name", "콜라"));
        layout.addView(agentName);

        EditText preference = new EditText(this);
        preference.setHint("선호도 예: 중요한 건 먼저 묻고, 짧게 보고해줘");
        preference.setMinLines(2);
        preference.setText(prefs.getString("owner_preference", ""));
        layout.addView(preference);

        new AlertDialog.Builder(this)
                .setTitle("이 휴대폰에서 개인화")
                .setMessage("입력한 내용은 이 앱 안에만 저장됩니다. 공유용 APK에는 포함되지 않습니다.")
                .setView(layout)
                .setPositiveButton("저장", (dialog, which) -> {
                    String chosenAgentName = agentName.getText().toString().trim();
                    prefs.edit()
                            .putString("owner_name", name.getText().toString().trim())
                            .putString("agent_name", chosenAgentName.isEmpty() ? "콜라" : chosenAgentName)
                            .putString("owner_preference", preference.getText().toString().trim())
                            .apply();
                    if (db.recentMessages(1).isEmpty()) {
                        db.addMessage("agent", "안녕하세요. 저는 이 휴대폰 안에서 일하는 개인 에이전트예요. 먼저 ‘모델 확인’과 ‘권한 설정’을 눌러 주세요.");
                    }
                    refresh();
                })
                .setNegativeButton("나중에", null)
                .show();
    }

    private void showUpdateMenu() {
        new AlertDialog.Builder(this)
                .setTitle("자체 업그레이드 · 현재 " + updateManager.currentVersionName())
                .setItems(new String[]{"지금 업데이트 확인", "업데이트 주소 설정", "설치 허용 설정"}, (dialog, which) -> {
                    if (which == 0) checkUpdates(true);
                    else if (which == 1) showUpdateUrlDialog();
                    else openInstallPermissionSettings();
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void autoCheckUpdates() {
        String url = prefs.getString("update_manifest_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim();
        long lastCheck = prefs.getLong("last_update_check", 0);
        if (url.isEmpty()) return;
        checkUpdates(false);
    }

    private void checkUpdates(boolean manual) {
        String url = prefs.getString("update_manifest_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim();
        if (url.isEmpty()) {
            if (manual) showUpdateUrlDialog();
            return;
        }
        prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply();
        if (manual) statusView.setText("업데이트 확인 중…");
        updateManager.check(url, new UpdateManager.Callback() {
            @Override
            public void onUpdate(UpdateManager.UpdateInfo info) {
                String message = "새 버전 " + info.versionName + "이 있어요.\n" + info.notes;
                if (prefs.getLong("notified_update_version", 0) != info.versionCode) {
                    prefs.edit().putLong("notified_update_version", info.versionCode).apply();
                    db.addMessage("agent", message);
                }
                NotificationHelper.showResult(MainActivity.this, "새 버전이 있어요", message);
                refresh();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("업데이트 " + info.versionName)
                        .setMessage(info.notes.isEmpty() ? "지금 내려받아 설치할까요?" : info.notes)
                        .setPositiveButton("업데이트", (dialog, which) -> downloadUpdate(info))
                        .setNegativeButton("나중에", null)
                        .show();
            }

            @Override
            public void onNoUpdate(String message) {
                if (manual) Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }

            @Override
            public void onError(String message) {
                hideWorkProgress();
                if (manual) Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    private void downloadUpdate(UpdateManager.UpdateInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "먼저 이 앱의 설치 허용을 켜 주세요.", Toast.LENGTH_LONG).show();
            openInstallPermissionSettings();
            return;
        }
        statusView.setText("💻 새 버전 받는 중…");
        updateManager.downloadAndInstall(info, new UpdateManager.InstallCallback() {
            @Override public void onStarted(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
            @Override public void onError(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    private void showUpdateUrlDialog() {
        EditText input = new EditText(this);
        input.setHint("https://.../update.json");
        input.setText(prefs.getString("update_manifest_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json"));
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("업데이트 주소")
                .setMessage("새 APK 정보가 담긴 update.json 주소를 입력하세요. 데이터가 켜져 있으면 하루 한 번 자동 확인합니다.")
                .setView(input)
                .setPositiveButton("저장하고 확인", (dialog, which) -> {
                    prefs.edit()
                            .putString("update_manifest_url", input.getText().toString().trim())
                            .putLong("last_update_check", 0)
                            .apply();
                    checkUpdates(true);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }
    }

    private void showSuggestions() {
        String suggestions = prefs.getString("suggestions", "");
        new AlertDialog.Builder(this)
                .setTitle("건의 기록")
                .setMessage(suggestions.isEmpty() ? "아직 기록된 건의가 없어요." : suggestions)
                .setPositiveButton("건의 추가", (dialog, which) -> addSuggestion())
                .setNeutralButton("공유", (dialog, which) -> {
                    if (!suggestions.isEmpty()) {
                        Intent share = new Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "콜라 건의")
                                .putExtra(Intent.EXTRA_TEXT, suggestions);
                        startActivity(Intent.createChooser(share, "건의 공유"));
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void addSuggestion() {
        EditText input = new EditText(this);
        input.setHint("바꾸고 싶은 점이나 새 기능을 적어 주세요");
        input.setMinLines(3);
        new AlertDialog.Builder(this)
                .setTitle("건의 추가")
                .setView(input)
                .setPositiveButton("저장", (dialog, which) -> {
                    String text = input.getText().toString().trim();
                    if (text.isEmpty()) return;
                    String old = prefs.getString("suggestions", "");
                    String updated = old.isEmpty() ? "- " + text : old + "\n- " + text;
                    prefs.edit().putString("suggestions", updated).apply();
                    db.audit("suggestion_added", text);
                    Toast.makeText(this, "건의를 기록했어요.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showIdentitySettings() {
        new AlertDialog.Builder(this)
                .setTitle("이름과 아바타")
                .setItems(new String[]{"호출명 바꾸기", "아바타 이미지 선택", "기본 아바타로 되돌리기"}, (dialog, which) -> {
                    if (which == 0) {
                        EditText input = new EditText(this);
                        input.setHint("호출명");
                        input.setText(prefs.getString("agent_name", "콜라"));
                        new AlertDialog.Builder(this)
                                .setTitle("호출명 바꾸기")
                                .setView(input)
                                .setPositiveButton("저장", (d, w) -> {
                                    String value = input.getText().toString().trim();
                                    prefs.edit().putString("agent_name",
                                            value.isEmpty() ? "콜라" : value).apply();
                                    refresh();
                                })
                                .setNegativeButton("취소", null)
                                .show();
                    } else if (which == 1) {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("image/*");
                        startActivityForResult(intent, REQUEST_PICK_AVATAR);
                    } else {
                        File avatar = avatarFile();
                        if (avatar.exists()) avatar.delete();
                        refresh();
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private File avatarFile() {
        return new File(getFilesDir(), "agent_avatar");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_AVATAR || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        try (InputStream input = getContentResolver().openInputStream(data.getData());
             FileOutputStream output = new FileOutputStream(avatarFile())) {
            if (input == null) throw new IllegalStateException("이미지를 열 수 없어요.");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            db.audit("avatar_changed", "");
            refresh();
        } catch (Exception e) {
            Toast.makeText(this, "아바타 저장 실패: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        if (db == null || transcriptView == null) return;
        if (titleView != null) titleView.setText(prefs.getString("agent_name", "콜라"));
        if (avatarView != null) {
            File avatar = avatarFile();
            if (avatar.exists()) {
                android.graphics.Bitmap bitmap = BitmapFactory.decodeFile(avatar.getAbsolutePath());
                if (bitmap != null) avatarView.setImageBitmap(bitmap);
                else avatarView.setImageResource(R.drawable.ic_launcher);
            } else {
                avatarView.setImageResource(R.drawable.ic_launcher);
            }
        }
        String mode = prefs.getString("agent_mode", "일반");
        String accessibility = AgentAccessibilityService.isRunning() ? "앱 제어 켜짐" : "앱 제어 꺼짐";
        String dl = "";
        if (NanoAgent.downloadTotal > 0 && NanoAgent.downloadDone < NanoAgent.downloadTotal) {
            long elapsed = NanoAgent.downloadStartedAt > 0
                    ? (System.currentTimeMillis() - NanoAgent.downloadStartedAt) / 1000 : 0;
            String eta = "계산 중";
            if (NanoAgent.bytesPerSecond > 0) {
                long remain = (long) ((NanoAgent.downloadTotal - NanoAgent.downloadDone) / NanoAgent.bytesPerSecond);
                eta = "약 " + (remain / 60) + "분 " + (remain % 60) + "초 남음";
            }
            dl = " · 모델 " + (NanoAgent.downloadDone * 100 / NanoAgent.downloadTotal) + "% ("
                    + (NanoAgent.downloadDone / 1048576) + "/" + (NanoAgent.downloadTotal / 1048576) + "MB)"
                    + " · " + (elapsed / 60) + "분 " + (elapsed % 60) + "초 경과 · " + eta;
        } else if (!NanoAgent.downloadState.isEmpty()) {
            dl = " · 모델 " + NanoAgent.downloadState;
            if ("다운로드 중".equals(NanoAgent.downloadState)) {
                long elapsed = NanoAgent.downloadStartedAt > 0
                        ? (System.currentTimeMillis() - NanoAgent.downloadStartedAt) / 1000 : 0;
                dl += " · " + (elapsed / 60) + "분 " + (elapsed % 60) + "초 경과";
            }
        }
        statusView.setText(accessibility + dl);

        List<String> messages = db.recentMessages(60);
        int hash = messages.hashCode();
        if (hash == lastTranscriptHash && transcriptView.getChildCount() > 0) return;
        lastTranscriptHash = hash;
        transcriptView.removeAllViews();
        if (messages.isEmpty()) {
            addBubble(false, "안녕하세요. 무엇을 해드릴까요?");
        } else {
            for (String message : messages) {
                if (message.startsWith("owner: ")) addBubble(true, message.substring(7));
                else if (message.startsWith("agent: ")) {
                    String text = message.substring(7);
                    if (text.startsWith("스스로 점검해서")) {
                        text = "스스로 점검해서 업데이트를 건의했어요.\n오른쪽 위 메뉴의 ‘건의 기록’에서 확인할 수 있어요.";
                    }
                    addBubble(false, text);
                } else addBubble(false, message);
            }
        }
        transcriptScroll.post(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()));
    }

    private void addBubble(boolean mine, String text) {
        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(16);
        bubble.setLineSpacing(0, 1.2f);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(22));
        if (mine) {
            bg.setColor(Color.rgb(255, 243, 196));
            bubble.setTextColor(Color.rgb(17, 24, 39));
        } else {
            bg.setColor(Color.rgb(38, 41, 48));
            bubble.setTextColor(Color.WHITE);
        }
        bubble.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(mine ? dp(56) : 0, 0, mine ? 0 : dp(56), dp(10));
        params.gravity = mine ? Gravity.END : Gravity.START;
        bubble.setLayoutParams(params);
        transcriptView.addView(bubble);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 10);
        }
    }

    private LinearLayout buttonRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        return row;
    }

    private Button actionButton(String text, View.OnClickListener listener) {
        Button button = button(text);
        button.setOnClickListener(listener);
        button.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return button;
    }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        return button;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
