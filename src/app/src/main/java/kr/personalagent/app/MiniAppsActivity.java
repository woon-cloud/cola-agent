package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class MiniAppsActivity extends Activity {
    private AgentDb db;
    private NanoAgent nanoAgent;
    private ListView listView;
    private List<String[]> miniApps = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        ByeoriPrincess.ensureSeeded(db);
        nanoAgent = new NanoAgent(this);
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
        UiInsets.apply(root, 18, 28, 18, 32);
        root.setBackgroundColor(UiTheme.BG);

        TextView title = new TextView(this);
        title.setText("미니앱");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("말로 설명하면 에이전트가 이 앱 안에서 실행되는 작은 앱을 만듭니다.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(UiTheme.MUTED);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        Button create = new Button(this);
        create.setText("새 미니앱 만들기");
        UiTheme.primary(create);
        create.setOnClickListener(v -> showCreateDialog());
        root.addView(create);

        listView = new ListView(this);
        listView.setOnItemClickListener((parent, view, position, id) -> openMiniApp(position));
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            showMiniAppActions(position);
            return true;
        });
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void refresh() {
        if (db == null || listView == null) return;
        miniApps = db.listMiniApps();
        List<String> labels = new ArrayList<>();
        if (miniApps.isEmpty()) {
            labels.add("아직 미니앱이 없어요.\n‘새 미니앱 만들기’를 눌러 보세요.");
        } else {
            for (String[] app : miniApps) {
                labels.add(app[1] + "  ·  v" + app[3] + "\n" + app[2]);
            }
        }
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
    }

    private void showCreateDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), 0);

        EditText name = new EditText(this);
        name.setHint("미니앱 이름 예: 물 마시기 기록");
        layout.addView(name);

        EditText description = new EditText(this);
        description.setHint("무엇을 하는 앱인지 설명해 주세요");
        description.setMinLines(3);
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
