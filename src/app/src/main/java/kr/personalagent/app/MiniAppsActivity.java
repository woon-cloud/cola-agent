package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class MiniAppsActivity extends Activity {
    private AgentDb db;
    private LinearLayout listBox;
    private List<String[]> miniApps = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        ByeoriPrincess.ensureSeeded(db);
        buildUi();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.CHAT_BG);
        // 121: 미니앱 탭도 메인 채팅과 같은 크림 톤. 상태바·내비바도 밝게.
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        UiInsets.apply(root, 0, 0, 0, 0);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(18), dp(18), dp(18));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("미니앱");
        UiTheme.warmTitle(title);
        title.setTextSize(22);
        heading.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText("말로 설명하면 콜라가 작은 앱을 만들어요.");
        subtitle.setTextSize(13);
        subtitle.setTextColor(UiTheme.CHAT_MUTED);
        subtitle.setPadding(0, dp(3), dp(10), 0);
        heading.addView(subtitle);
        header.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button create = new Button(this);
        create.setText("+ 만들기");
        create.setAllCaps(false);
        create.setTextSize(13);
        create.setTextColor(UiTheme.CHAT_TEXT);
        android.graphics.drawable.GradientDrawable createBg =
                UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 999);
        createBg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        create.setBackground(createBg);
        create.setPadding(dp(14), dp(7), dp(14), dp(7));
        create.setStateListAnimator(null);
        create.setOnClickListener(v -> showCreateDialog());
        header.addView(create, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        content.addView(header);

        TextView section = new TextView(this);
        section.setText("내 미니앱");
        UiTheme.warmSection(section);
        section.setPadding(dp(2), dp(20), 0, dp(10));
        content.addView(section);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(6), 0, dp(6), dp(4));
        nav.setBackgroundColor(UiTheme.CHAT_SURFACE_2);
        nav.addView(navItem("💬\n채팅", false, v -> {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            finish();
        }));
        nav.addView(navItem("✚\n미니앱", true, v -> refresh()));
        nav.addView(navItem("🧭\n학습", false,
                v -> startActivity(new Intent(this, LearnActivity.class))));
        nav.addView(navItem("⚙\n설정", false,
                v -> startActivity(new Intent(this, AdminActivity.class))));
        root.addView(nav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private Button navItem(String text, boolean active, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(10);
        b.setLineSpacing(0, 1.05f);
        b.setPadding(0, dp(2), 0, dp(2));
        b.setTextColor(active ? UiTheme.CHAT_ACCENT : UiTheme.CHAT_FAINT);
        if (active) b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setStateListAnimator(null);
        b.setOnClickListener(listener);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        return b;
    }

    private void refresh() {
        if (db == null || listBox == null) return;
        miniApps = db.listMiniApps();
        listBox.removeAllViews();
        if (miniApps.isEmpty()) {
            listBox.addView(emptyCard());
            return;
        }
        for (int i = 0; i < miniApps.size(); i++) {
            final int position = i;
            View card = miniAppCard(miniApps.get(i));
            card.setOnClickListener(v -> openMiniApp(position));
            card.setOnLongClickListener(v -> {
                showMiniAppActions(position);
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            listBox.addView(card, lp);
        }
    }

    private View miniAppCard(String[] app) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiTheme.warmCard(this));
        card.setPadding(dp(14), dp(14), dp(12), dp(14));
        card.setClickable(true);
        card.setFocusable(true);

        TextView icon = new TextView(this);
        icon.setText(iconFor(app[1]));
        icon.setTextSize(23);
        icon.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable iconBg =
                UiTheme.rounded(this, UiTheme.CHAT_SURFACE_2, 16);
        iconBg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        icon.setBackground(iconBg);
        card.addView(icon, new LinearLayout.LayoutParams(dp(50), dp(50)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(13), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(app[1]);
        name.setTextSize(16);
        name.setTextColor(UiTheme.CHAT_TEXT);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView description = new TextView(this);
        description.setText(app[2] == null || app[2].trim().isEmpty()
                ? "눌러서 열어보세요." : app[2].trim());
        description.setTextSize(13);
        description.setTextColor(UiTheme.CHAT_MUTED);
        description.setSingleLine(true);
        description.setEllipsize(TextUtils.TruncateAt.END);
        description.setPadding(0, dp(3), 0, 0);
        texts.addView(description);
        card.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView version = new TextView(this);
        version.setText("v" + app[3]);
        version.setTextSize(11);
        version.setTextColor(UiTheme.CHAT_FAINT);
        version.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable versionBg =
                UiTheme.rounded(this, UiTheme.CHAT_SURFACE_2, 999);
        versionBg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        version.setBackground(versionBg);
        version.setPadding(dp(8), dp(3), dp(8), dp(3));
        card.addView(version);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(24);
        arrow.setTextColor(UiTheme.CHAT_FAINT);
        arrow.setGravity(Gravity.CENTER);
        arrow.setPadding(dp(7), 0, 0, dp(2));
        card.addView(arrow);
        return card;
    }

    private View emptyCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(UiTheme.warmCardBg(this));
        card.setPadding(dp(20), dp(28), dp(20), dp(28));
        TextView icon = new TextView(this);
        icon.setText("🧩");
        icon.setTextSize(30);
        icon.setGravity(Gravity.CENTER);
        card.addView(icon);
        TextView title = new TextView(this);
        title.setText("아직 미니앱이 없어요");
        title.setTextSize(16);
        title.setTextColor(UiTheme.CHAT_TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(10), 0, 0);
        card.addView(title);
        TextView body = new TextView(this);
        body.setText("위 ‘+ 만들기’를 누르거나 채팅에서 말로 설명해 보세요.");
        body.setTextSize(13);
        body.setTextColor(UiTheme.CHAT_MUTED);
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, dp(5), 0, 0);
        card.addView(body);
        card.setOnClickListener(v -> showCreateDialog());
        return card;
    }

    private String iconFor(String name) {
        String n = name == null ? "" : name;
        if (n.contains("벼리") || n.contains("공주")) return "👑";
        if (n.contains("운동")) return "💪";
        if (n.contains("물")) return "💧";
        if (n.contains("돈") || n.contains("가계") || n.contains("지출")) return "💰";
        if (n.contains("일정") || n.contains("달력")) return "📅";
        if (n.contains("기록") || n.contains("메모") || n.contains("일기")) return "📝";
        if (n.contains("사진") || n.contains("그림")) return "🎨";
        if (n.contains("음악")) return "🎵";
        return "🧩";
    }

    private void showCreateDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), 0);

        EditText name = new EditText(this);
        name.setHint("미니앱 이름 예: 물 마시기 기록");
        UiTheme.warmInput(name);
        layout.addView(name);

        EditText description = new EditText(this);
        description.setHint("무엇을 하는 앱인지 설명해 주세요");
        description.setMinLines(3);
        UiTheme.warmInput(description);
        layout.addView(description);

        new AlertDialog.Builder(this)
                .setTitle("미니앱 만들기")
                .setView(layout)
                .setPositiveButton("만들기", (dialog, which) -> {
                    String appName = name.getText().toString().trim();
                    String appDescription = description.getText().toString().trim();
                    if (appName.isEmpty()) appName = "새 미니앱";
                    if (appDescription.isEmpty()) appDescription = appName;
                    createMiniApp(appName, appDescription);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void createMiniApp(String name, String description) {
        Toast.makeText(this, "미니앱을 만들고 있어요…", Toast.LENGTH_SHORT).show();
        NotificationHelper.showWork(this, "💻 " + name + " 미니앱 만드는 중",
                "미니앱을 만들고 있어요 · 그동안 다른 얘기 하셔도 돼요", System.currentTimeMillis());
        long workId = WorkCards.create(db, name + " 미니앱 만들기", "미니앱을 만들고 있어요.");
        String prompt = "다음 미니앱을 단일 HTML 파일로 만들어라. 설명 없이 HTML 코드만 출력하라.\n" +
                "이름: " + name + "\n설명: " + description + "\n" +
                "조건: 모바일 화면, 한국어, 외부 파일과 외부 이미지 금지, CSS와 JavaScript는 파일 안에 포함.\n" +
                "데이터 저장이 필요하면 AgentBridge.save(key, value), AgentBridge.load(key)를 사용하라.\n" +
                "알림은 AgentBridge.notify(title, body), 승인 요청은 AgentBridge.requestApproval(title, body)를 사용하라.";
        new Thread(() -> {
            String html = null;
            String fallbackReason = "";
            try {
                if (ServerBrain.anyConnected(this)) {
                    ServerBrain.Result result = ServerBrain.generateAnalysisChain(this, prompt);
                    if (result != null) html = extractHtml(result.text);
                }
                if (html == null && LocalBrain.ready(this)) {
                    html = extractHtml(LocalBrain.generateAnalysis(this, prompt));
                }
            } catch (Throwable e) {
                fallbackReason = "두뇌가 응답하지 않았어요";
            }
            boolean template = html == null;
            if (template) html = templateHtml(name, description);
            long id = db.addMiniApp(name, description, html);
            String done = template
                    ? "모델 생성 대신 기본 템플릿으로 미니앱 '" + name + "'을 만들었어요."
                    : "미니앱 '" + name + "'을 만들었어요.";
            WorkCards.update(db, workId, "완료", "미니앱 만들기가 끝났어요.", done, null);
            NotificationHelper.clearWork(this);
            db.addMessage("agent", done);
            runOnUiThread(() -> {
                refresh();
                openMiniAppById(id);
            });
        }).start();
    }

    private String extractHtml(String text) {
        if (text == null) return null;
        String cleaned = text.replace("```html", "").replace("```", "").trim();
        int start = cleaned.toLowerCase().indexOf("<!doctype");
        if (start < 0) start = cleaned.toLowerCase().indexOf("<html");
        if (start < 0) return null;
        return cleaned.substring(start);
    }

    private String templateHtml(String name, String description) {
        String safeName = escapeHtml(name);
        String safeDescription = escapeHtml(description);
        return "<!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                "<style>body{font-family:sans-serif;margin:0;padding:24px;background:#f7f7f2;color:#111827}" +
                ".card{background:white;border-radius:20px;padding:22px;box-shadow:0 8px 30px rgba(0,0,0,.08)}" +
                "button{width:100%;padding:16px;border:0;border-radius:14px;background:#2563eb;color:white;font-size:18px}" +
                "textarea{width:100%;min-height:130px;box-sizing:border-box;padding:14px;border:1px solid #d1d5db;border-radius:14px;font-size:16px}" +
                "</style></head><body><div class=\"card\"><h1>" + safeName + "</h1><p>" + safeDescription + "</p>" +
                "<p>기록 횟수: <strong id=\"count\">0</strong></p>" +
                "<textarea id=\"memo\" placeholder=\"여기에 기록하세요\"></textarea><br><br>" +
                "<button onclick=\"save()\">저장</button></div>" +
                "<script>let count=parseInt(AgentBridge.load('count')||'0');" +
                "document.getElementById('count').textContent=count;" +
                "document.getElementById('memo').value=AgentBridge.load('memo')||'';" +
                "function save(){count++;AgentBridge.save('count',String(count));" +
                "AgentBridge.save('memo',document.getElementById('memo').value);" +
                "document.getElementById('count').textContent=count;AgentBridge.toast('저장했어요');}" +
                "</script></body></html>";
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private void openMiniApp(int position) {
        if (miniApps.isEmpty() || position >= miniApps.size()) return;
        openMiniAppById(Long.parseLong(miniApps.get(position)[0]));
    }

    private void openMiniAppById(long id) {
        Intent intent = new Intent(this, MiniAppWebActivity.class)
                .putExtra(MiniAppWebActivity.EXTRA_MINI_APP_ID, id);
        startActivity(intent);
    }

    private void showMiniAppActions(int position) {
        if (miniApps.isEmpty() || position >= miniApps.size()) return;
        String[] app = miniApps.get(position);
        long id = Long.parseLong(app[0]);
        new AlertDialog.Builder(this)
                .setTitle(app[1])
                .setItems(new String[]{"열기", "HTML 공유", "삭제"}, (dialog, which) -> {
                    if (which == 0) {
                        openMiniAppById(id);
                    } else if (which == 1) {
                        String[] full = db.getMiniApp(id);
                        if (full != null) {
                            Intent share = new Intent(Intent.ACTION_SEND)
                                    .setType("text/html")
                                    .putExtra(Intent.EXTRA_SUBJECT, full[0])
                                    .putExtra(Intent.EXTRA_TEXT, full[2]);
                            startActivity(Intent.createChooser(share, "미니앱 HTML 공유"));
                        }
                    } else {
                        db.deleteMiniApp(id);
                        refresh();
                    }
                })
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
