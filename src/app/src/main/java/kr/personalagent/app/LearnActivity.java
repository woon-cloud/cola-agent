package kr.personalagent.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LearnActivity extends Activity {
    private static final int REQUEST_PICK_DOCUMENT = 71;
    private AgentDb db;
    private EditText input;
    private TextView status;
    private LinearLayout listBox;
    private TextView learnCount;
    private Button appLearnButton;
    private LinearLayout workBox;
    private TextView workText;
    private boolean inForeground;
    private boolean learningApp;
    private long workStartMs;
    private String workLabel = "";
    private final Handler workHandler = new Handler(Looper.getMainLooper());
    private Runnable workTicker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        BuiltInKnowledge.ensureSeeded(db);
        buildUi();
        handleSharedIntent(getIntent());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
    }

    @Override
    protected void onPause() {
        inForeground = false;
        super.onPause();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        UiInsets.apply(root, 18, 24, 18, 16);
        root.setBackgroundColor(UiTheme.CHAT_BG);
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        TextView title = new TextView(this);
        title.setText("학습");
        UiTheme.warmTitle(title);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("링크·문서·앱 화면을 보여주면 배워서 기억해요.");
        UiTheme.warmSubtitle(subtitle);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        // 링크 학습 카드: 입력 + [학습] + [주소 열기]
        LinearLayout linkCard = new LinearLayout(this);
        linkCard.setOrientation(LinearLayout.VERTICAL);
        linkCard.setBackground(UiTheme.warmCardBg(this));
        linkCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        root.addView(linkCard);

        input = new EditText(this);
        input.setHint("유튜브·사이트 주소를 붙여넣으세요");
        input.setTextSize(14);
        input.setMinLines(1);
        input.setMaxLines(3);
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(500)});
        UiTheme.warmInput(input);
        linkCard.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setOrientation(LinearLayout.HORIZONTAL);
        linkRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        linkRow.setPadding(0, dp(8), 0, 0);
        Button learnLink = new Button(this);
        learnLink.setText("링크로 배우기");
        UiTheme.warmSecondary(learnLink);
        learnLink.setTextSize(14);
        learnLink.setOnClickListener(v -> learnFromInput());
        linkRow.addView(learnLink, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button openLink = new Button(this);
        openLink.setText("주소 열기");
        openLink.setAllCaps(false);
        openLink.setTextSize(13);
        openLink.setTextColor(UiTheme.CHAT_MUTED);
        openLink.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        openLink.setPadding(dp(10), 0, 0, 0);
        openLink.setStateListAnimator(null);
        openLink.setOnClickListener(v -> openInput());
        linkRow.addView(openLink, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        linkCard.addView(linkRow);

        // 앱·문서 학습 두 버튼
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, dp(10), 0, 0);
        appLearnButton = new Button(this);
        appLearnButton.setText("어플 학습");
        UiTheme.warmSecondary(appLearnButton);
        appLearnButton.setTextSize(14);
        appLearnButton.setOnClickListener(v -> learnCurrentScreen());
        actionRow.addView(appLearnButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button docButton = new Button(this);
        docButton.setText("문서 학습");
        UiTheme.warmSecondary(docButton);
        docButton.setTextSize(14);
        docButton.setOnClickListener(v -> pickDocument());
        LinearLayout.LayoutParams docParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        docParams.leftMargin = dp(8);
        actionRow.addView(docButton, docParams);
        root.addView(actionRow);

        workBox = new LinearLayout(this);
        workBox.setOrientation(LinearLayout.VERTICAL);
        workBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        workBox.setBackground(UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 14));
        workBox.setVisibility(View.GONE);
        workText = new TextView(this);
        workText.setTextColor(UiTheme.CHAT_TEXT);
        workText.setTextSize(13);
        workBox.addView(workText);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(UiTheme.CHAT_ACCENT));
        workBox.addView(progress);
        LinearLayout.LayoutParams workParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        workParams.setMargins(0, dp(10), 0, 0);
        root.addView(workBox, workParams);

        status = new TextView(this);
        status.setPadding(0, dp(10), 0, dp(4));
        status.setTextColor(UiTheme.CHAT_MUTED);
        status.setTextSize(13);
        status.setLineSpacing(0, 1.3f);
        root.addView(status);

        LinearLayout sectionRow = new LinearLayout(this);
        sectionRow.setOrientation(LinearLayout.HORIZONTAL);
        sectionRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        sectionRow.setPadding(dp(2), dp(10), dp(2), dp(8));
        TextView section = new TextView(this);
        section.setText("배운 것");
        UiTheme.warmSection(section);
        sectionRow.addView(section, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        learnCount = new TextView(this);
        learnCount.setTextSize(12);
        learnCount.setTextColor(UiTheme.CHAT_FAINT);
        sectionRow.addView(learnCount);
        root.addView(sectionRow);

        ScrollView listScroll = new ScrollView(this);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);
        root.addView(listScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void pickDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/plain", "text/markdown", "text/x-markdown", "application/json"});
        try {
            startActivityForResult(intent, REQUEST_PICK_DOCUMENT);
        } catch (Exception e) {
            Toast.makeText(this, "문서를 고를 수 있는 앱이 없어요.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_DOCUMENT || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String fileName = documentName(uri);
        long workId = WorkCards.create(db, fileName + " 문서 학습", "문서를 읽고 있어요.");
        status.setText(fileName + " 문서를 학습하고 있어요…");
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String text = readDocument(uri);
                if (text.trim().isEmpty()) throw new IllegalStateException("문서 내용이 비어 있어요.");
                java.util.List<String[]> sections = splitDocument(fileName, text);
                // 같은 파일 재학습은 옛 항목을 파일 단위로 교체한다.
                db.deleteKnowledgeBySourcePrefix("document:" + fileName + ":");
                for (int i = 0; i < sections.size(); i++) {
                    String[] section = sections.get(i);
                    db.upsertKnowledge(section[0],
                            "document:" + fileName + ":" + i, section[1]);
                }
                java.io.File saved = WorkCards.saveResultFile(this, fileName, text);
                String done = fileName + " 문서 학습 완료 — " + sections.size()
                        + "개 항목으로 나눠 기억했어요.";
                WorkCards.addEvent(db, workId, "문서를 읽었어요");
                WorkCards.update(db, workId, "완료", "문서 학습이 끝났어요.", done, saved);
                db.addMessage("agent", done);
                runOnUiThread(() -> {
                    status.setText(done);
                    refresh();
                    if (!inForeground) NotificationHelper.showResult(this, "콜라 문서 학습 완료", done);
                });
            } catch (Throwable e) {
                String done = "문서 학습에 실패했어요. 파일 형식을 확인해 주세요.";
                WorkCards.update(db, workId, "실패", done, "", null);
                db.addMessage("agent", done);
                runOnUiThread(() -> {
                    status.setText(done);
                    refresh();
                    if (!inForeground) NotificationHelper.showResult(this, "콜라 문서 학습 실패", done);
                });
            }
        });
    }

    private String documentName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(
                uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name.trim();
            }
        } catch (Exception ignored) {}
        return "문서";
    }

    private String readDocument(Uri uri) throws Exception {
        StringBuilder out = new StringBuilder();
        try (java.io.InputStream input = getContentResolver().openInputStream(uri);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(input, StandardCharsets.UTF_8))) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) > 0) {
                out.append(buffer, 0, read);
                if (out.length() > 300000) break;
            }
        }
        return out.toString();
    }

    private java.util.List<String[]> splitDocument(String fileName, String text) {
        java.util.List<String[]> sections = new java.util.ArrayList<>();
        String baseTitle = fileName.replaceAll("\\.(md|markdown|txt|json)$", "");
        String currentTitle = baseTitle;
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            boolean heading = trimmed.matches("^#{1,3}\\s+.+");
            if (heading && current.length() > 0) {
                addDocumentSection(sections, currentTitle, current.toString());
                current.setLength(0);
            }
            if (heading) {
                currentTitle = trimmed.replaceAll("^#{1,3}\\s+", "").trim();
            } else {
                current.append(line).append("\n");
                if (current.length() >= 3500) {
                    addDocumentSection(sections, currentTitle, current.toString());
                    current.setLength(0);
                }
            }
        }
        if (current.length() > 0 || sections.isEmpty()) {
            addDocumentSection(sections, currentTitle, current.toString());
        }
        return sections;
    }

    private void addDocumentSection(java.util.List<String[]> sections, String title, String body) {
        String cleaned = body == null ? "" : body.trim();
        if (cleaned.isEmpty()) return;
        sections.add(new String[]{title, cap(cleaned, 5000)});
    }

    private void handleSharedIntent(Intent intent) {
        if (intent == null) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text != null && !text.trim().isEmpty()) input.setText(text.trim());
    }

    private void openInput() {
        String value = input.getText().toString().trim();
        String url = extractUrl(value);
        if (url == null) {
            Toast.makeText(this, "열 수 있는 주소가 없어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    private void learnFromInput() {
        String value = input.getText().toString().trim();
        if (value.isEmpty()) return;
        String url = extractUrl(value);
        if (url == null) {
            saveKnowledge("사용자 교육", "직접 입력", value);
            return;
        }

        status.setText("자료를 읽고 있어요…");
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                LearnedSource source = fetchSource(url);
                runOnUiThread(() -> summarizeAndSave(source));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    status.setText("자료를 읽지 못했어요. 주소나 연결을 확인해 주세요.");
                    Toast.makeText(this, "링크를 저장만 할게요. 영상·사이트를 열어 직접 확인해 주세요.", Toast.LENGTH_LONG).show();
                    saveKnowledge("확인 필요한 자료", url, "자동으로 읽지 못해 링크만 저장했습니다.");
                });
            }
        });
    }

    private LearnedSource fetchSource(String url) throws Exception {
        if (isYouTube(url)) {
            String oembedUrl = "https://www.youtube.com/oembed?url=" +
                    URLEncoder.encode(url, StandardCharsets.UTF_8.name()) + "&format=json";
            JSONObject object = new JSONObject(httpGet(oembedUrl));
            String title = object.optString("title", "유튜브 영상");
            String author = object.optString("author_name", "");
            String captions = fetchYouTubeCaptions(url);
            String body = "채널: " + author + "\n" +
                    (captions.isEmpty()
                            ? "자막을 자동으로 가져오지 못했습니다. 영상 제목과 링크를 기준으로 학습합니다."
                            : "자막:\n" + captions);
            return new LearnedSource(title, url, body);
        }

        String html = httpGet(url);
        String title = extractTitle(html);
        String text = htmlToText(html);
        if (text.length() > 12000) text = text.substring(0, 12000);
        return new LearnedSource(title.isEmpty() ? url : title, url, text);
    }

    private String fetchYouTubeCaptions(String url) {
        try {
            String html = httpGet(url);
            Matcher matcher = Pattern.compile("\"captionTracks\":\\[\\{\"baseUrl\":\"([^\"]+)\"")
                    .matcher(html);
            if (!matcher.find()) return "";
            String captionUrl = matcher.group(1)
                    .replace("\\u0026", "&")
                    .replace("\\/", "/");
            String xml = httpGet(captionUrl);
            String text = htmlToText(xml);
            if (text.length() > 12000) text = text.substring(0, 12000);
            return text;
        } catch (Exception e) {
            return "";
        }
    }

    private void summarizeAndSave(LearnedSource source) {
        status.setText("핵심을 정리하고 있어요…");
        long workId = WorkCards.create(db, source.title + " 학습", "자료를 읽고 핵심을 정리하고 있어요.");
        String prompt = "다음 자료를 개인 에이전트 교육용으로 한국어로 요약하라. " +
                "핵심 절차, 주의점, 공식 출처 여부, 나중에 적용할 행동을 구분하라. 자료에 없는 내용은 만들지 마라.\n\n" +
                "제목: " + source.title + "\n출처: " + source.url + "\n\n" + cap(source.body, 7000);
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String result = null;
                if (!ServerBrain.isSensitive(source.body) && ServerBrain.anyConnected(this)) {
                    ServerBrain.Result server = ServerBrain.generateAnalysisChain(this, prompt);
                    if (server != null) result = server.text;
                }
                if ((result == null || result.trim().isEmpty()) && LocalBrain.ready(this)) {
                    result = LocalBrain.generateAnalysis(this,
                            prompt.substring(0, Math.min(prompt.length(), 3500)));
                }
                if (result == null || result.trim().isEmpty()) {
                    throw new IllegalStateException("사용할 두뇌가 없어요");
                }
                String summary = cleanAnalysis(result);
                db.upsertKnowledge(source.title, source.url, summary);
                java.io.File file = WorkCards.saveResultFile(this, source.title + " 학습 정리", summary);
                String done = source.title + " 학습 완료 — 핵심을 정리해 기억했어요.";
                WorkCards.update(db, workId, "완료", "학습이 끝났어요.", done, file);
                db.addMessage("agent", done);
                runOnUiThread(() -> {
                    status.setText(done);
                    refresh();
                    if (!inForeground) NotificationHelper.showResult(this, "콜라 학습 완료", done);
                });
            } catch (Throwable e) {
                String fallback = "요약은 못 했지만 원문 일부를 저장합니다.\n"
                        + cap(source.body, 1500);
                db.upsertKnowledge(source.title, source.url, fallback);
                String done = source.title + " 요약에 실패해서 원문 일부만 저장했어요.";
                WorkCards.update(db, workId, "실패", done, "", null);
                db.addMessage("agent", done);
                runOnUiThread(() -> {
                    status.setText(done);
                    refresh();
                    if (!inForeground) NotificationHelper.showResult(this, "콜라 학습 일부 저장", done);
                });
            }
        });
    }

    private void learnCurrentScreen() {
        if (learningApp) return;
        if (!AgentAccessibilityService.isRunning()) {
            Toast.makeText(this, "설정에서 콜라 앱 제어를 켜 주세요.", Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        String pkg = AgentAccessibilityService.latestOtherAppPackage();
        String snapshot = AgentAccessibilityService.latestOtherAppSnapshot();
        if (pkg == null || pkg.isEmpty() || snapshot == null || snapshot.trim().isEmpty()) {
            status.setText("먼저 배울 앱을 열어 화면을 띄운 뒤 돌아와 눌러주세요.");
            Toast.makeText(this, "먼저 배울 앱을 열어 화면을 띄운 뒤 돌아와 눌러주세요.", Toast.LENGTH_LONG).show();
            AgentAccessibilityService.globalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
            return;
        }
        String label = appLabel(pkg);
        String body = snapshot;
        int nl = body.indexOf('\n');
        if (nl >= 0) body = body.substring(nl + 1); // 첫 줄 패키지명 제거
        final String screenBody = body.trim();
        learningApp = true;
        appLearnButton.setEnabled(false);
        final long workId = WorkCards.create(db, label + " 어플 학습", "화면 구조를 분석하고 있어요.");
        showWorkProgress(label + " 앱 구조 분석 중");
        status.setText(label + " 화면 구조를 분석하고 있어요…");
        Executors.newSingleThreadExecutor().execute(() -> {
            String source = "app:" + pkg;
            String[] existingRow = db.findKnowledgeBySource(source);
            String existing = existingRow == null ? "" : existingRow[2];
            String legacy = db.legacyAppKnowledge(label);
            if (existingRow != null || !legacy.isEmpty()) {
                WorkCards.addEvent(db, workId, "기억을 읽었어요");
            }
            if (!legacy.isEmpty()) {
                existing = existing.isEmpty() ? legacy : existing + "\n[예전 화면 기록]\n" + legacy;
            }
            try {
                AnalysisResult result = analyzeApp(label, pkg, screenBody, existing);
                String summary = cleanAnalysis(result.text);
                validateAnalysis(summary, screenBody);
                db.upsertKnowledge(label + " 앱 지식", source, summary);
                db.deleteLegacyAppKnowledge(label);
                java.io.File resultFile = WorkCards.saveResultFile(
                        LearnActivity.this, label + " 학습 정리", summary);
                WorkCards.update(db, workId, "완료", "앱 구조 학습이 끝났어요.",
                        oneLineSummary(summary, label), resultFile);
                String oneLine = oneLineSummary(summary, label);
                String done = label + " 학습 완료 — " + oneLine
                        + "\n다음 화면도 배우려면 다른 화면을 띄우고 다시 눌러주세요.";
                db.addMessage("agent", done);
                runOnUiThread(() -> finishAppLearning(done, true));
            } catch (Throwable e) {
                String fallback = mergeFallback(existing, screenBody);
                db.upsertKnowledge(label + " 앱 지식", source, fallback);
                db.deleteLegacyAppKnowledge(label);
                WorkCards.update(db, workId, "실패", "분석에 실패해서 화면 구조 일부만 저장했어요.",
                        "다시 학습하면 분석을 재시도해요.", null);
                String done = label + " 분석에 실패해서 화면 구조 일부만 저장했어요. "
                        + "서버 두뇌 연결이나 폰 두뇌 상태를 확인한 뒤 다시 눌러주세요.";
                db.addMessage("agent", done);
                runOnUiThread(() -> finishAppLearning(done, false));
            }
        });
    }

    private AnalysisResult analyzeApp(String label, String pkg, String screenBody,
                                      String existing) throws Exception {
        String mode = getSharedPreferences("owner", MODE_PRIVATE).getString("brain_mode", "auto");
        boolean phoneOnly = "phone".equals(mode) || "fast".equals(mode) || "big".equals(mode);
        boolean serverOnly = "server".equals(mode);
        boolean sensitive = ServerBrain.isSensitive(screenBody);
        if (!phoneOnly && !sensitive && ServerBrain.anyConnected(this)) {
            runOnUiThread(() -> setWorkLabel(label + " 앱 구조 분석 중 (서버 두뇌)"));
            ServerBrain.Result result = ServerBrain.generateAnalysisChain(
                    this, appAnalysisPrompt(label, pkg, screenBody, existing, 5200, 5200));
            if (result != null && result.text != null && !result.text.trim().isEmpty()) {
                return new AnalysisResult(result.text, result.label);
            }
            if (serverOnly) throw new IllegalStateException("서버 두뇌 분석 실패");
        }
        if (LocalBrain.ready(this)) {
            runOnUiThread(() -> setWorkLabel(label + " 앱 구조 분석 중 (폰 두뇌)"));
            String out = LocalBrain.generateAnalysis(
                    this, appAnalysisPrompt(label, pkg, screenBody, existing, 1500, 1500));
            if (out != null && !out.trim().isEmpty()) {
                return new AnalysisResult(out, LocalBrain.activeBrainLabel);
            }
        }
        throw new IllegalStateException("사용할 두뇌가 없어요");
    }

    private String appAnalysisPrompt(String label, String pkg, String screenBody,
                                     String existing, int existingCap, int screenCap) {
        String old = existing == null || existing.trim().isEmpty()
                ? "아직 없음" : cap(existing.trim(), existingCap);
        return "다음은 Android 앱의 접근성 노드 트리 구조와 화면 글자다. 소스 코드가 아니라 화면 구조를 파악해, "
                + "콜라가 나중에 이 앱을 조작할 때 쓸 앱 단위 지식을 만들어라.\n"
                + "기존 앱 지식이 있으면 새 화면을 병합해 하나의 앱 지식으로 누적하라. 같은 화면·버튼은 중복하지 말고, "
                + "바뀐 내용은 최신 화면 기준으로 고쳐라. 여러 화면이 있으면 화면 지도에 모두 남겨라.\n"
                + "반드시 아래 형식으로만 한국어로 써라. 원문 글자를 길게 복사하지 마라.\n\n"
                + "한줄 요약: 앱 이름과 현재 화면, 핵심 구조를 한 문장으로\n"
                + "앱 정체: 이 앱이 무슨 앱인지와 주요 목적\n"
                + "화면 구조 지도:\n"
                + "- 화면 이름: 상단 바(...), 본문(...), 하단(...)처럼 위치와 계층으로 설명\n"
                + "주요 버튼·메뉴:\n"
                + "- 이름(위치): 무엇을 하는지. 확실하지 않으면 추정이라고 표시\n"
                + "가능한 작업과 순서:\n"
                + "- 작업 이름: 1단계 → 2단계 → 3단계\n"
                + "조작 주의점:\n"
                + "- 결제·전송·삭제·발행·로그인·인증 등 승인이나 직접 확인이 필요한 지점\n\n"
                + "앱 이름: " + label + "\n패키지: " + pkg + "\n\n"
                + "[기존 앱 지식]\n" + old + "\n\n"
                + "[새로 본 화면 구조와 글자]\n" + cap(screenBody, screenCap);
    }

    private String cleanAnalysis(String text) {
        if (text == null) return "";
        String cleaned = text.replaceAll("(?s)<think>.*?</think>", "")
                .replace("<think>", "").replace("</think>", "")
                .replace("**", "").replace("__", "").replace("`", "")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .trim();
        String[] lines = cleaned.split("\n");
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            String low = trimmed.toLowerCase();
            if (low.startsWith("thinking process") || low.startsWith("analyze the request")
                    || low.startsWith("role:") || low.startsWith("tone:")
                    || low.startsWith("constraints:")) continue;
            if (out.length() > 0) out.append("\n");
            out.append(line.trim());
        }
        return out.toString().trim();
    }

    private void validateAnalysis(String summary, String screenBody) throws Exception {
        if (summary == null || summary.length() < 120) {
            throw new IllegalStateException("분석 결과가 너무 짧아요");
        }
        int sections = 0;
        for (String section : new String[]{"한줄 요약", "앱 정체", "화면 구조 지도",
                "주요 버튼", "가능한 작업", "조작 주의점"}) {
            if (summary.contains(section)) sections++;
        }
        if (sections < 4) throw new IllegalStateException("분석 형식이 맞지 않아요");
        // 원문을 거의 그대로 복사한 결과는 학습으로 보지 않는다.
        String compactSummary = summary.replaceAll("\\s+", "");
        String compactScreen = screenBody.replaceAll("\\s+", "");
        if (compactScreen.length() > 300 && compactSummary.contains(
                compactScreen.substring(0, Math.min(300, compactScreen.length())))) {
            throw new IllegalStateException("원문 복사에 가까워요");
        }
    }

    private String mergeFallback(String existing, String screenBody) {
        String part = "[분석 실패로 저장한 화면 구조 일부]\n" + cap(screenBody, 1600);
        if (existing == null || existing.trim().isEmpty()) return part;
        if (existing.contains(cap(screenBody, 300))) return cap(existing.trim(), 7000);
        return cap(existing.trim() + "\n\n" + part, 7000);
    }

    private String oneLineSummary(String summary, String label) {
        for (String line : summary.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("한줄 요약:")) {
                String value = trimmed.substring("한줄 요약:".length()).trim();
                if (!value.isEmpty()) return cap(value, 180);
            }
        }
        for (String line : summary.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) return cap(trimmed, 180);
        }
        return label + " 화면 구조를 배웠어요.";
    }

    private String cap(String text, int max) {
        if (text == null) return "";
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    private void showWorkProgress(String label) {
        workLabel = label;
        workStartMs = System.currentTimeMillis();
        workBox.setVisibility(View.VISIBLE);
        updateWorkText();
        if (workTicker != null) workHandler.removeCallbacks(workTicker);
        workTicker = new Runnable() {
            @Override public void run() {
                if (!learningApp) return;
                updateWorkText();
                workHandler.postDelayed(this, 1000);
            }
        };
        workHandler.postDelayed(workTicker, 1000);
    }

    private void setWorkLabel(String label) {
        workLabel = label;
        updateWorkText();
    }

    private void updateWorkText() {
        if (workText == null || workBox.getVisibility() != View.VISIBLE) return;
        long sec = Math.max(0, (System.currentTimeMillis() - workStartMs) / 1000);
        long remain = 45 - sec;
        String tail = remain > 0 ? "약 " + remain + "초 뒤 종료" : "조금 더 걸려요";
        String body = "작업 " + sec + "초 · " + tail;
        workText.setText("💻 " + workLabel + " · " + body);
        NotificationHelper.showWork(this, "💻 " + workLabel, body, workStartMs, -1);
    }

    private void finishAppLearning(String message, boolean success) {
        learningApp = false;
        appLearnButton.setEnabled(true);
        if (workTicker != null) workHandler.removeCallbacks(workTicker);
        workBox.setVisibility(View.GONE);
        NotificationHelper.clearWork(this);
        status.setText(message);
        refresh();
        if (!inForeground) {
            NotificationHelper.showResult(this,
                    success ? "콜라 어플 학습 완료" : "콜라 어플 학습 일부 저장",
                    message.length() > 160 ? message.substring(0, 160) : message);
        }
    }

    private static final class AnalysisResult {
        final String text;
        final String label;
        AnalysisResult(String text, String label) {
            this.text = text;
            this.label = label;
        }
    }

    private String appLabel(String pkg) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (label != null && !label.toString().trim().isEmpty()) return label.toString().trim();
        } catch (Exception ignored) {}
        return pkg;
    }

    private void saveKnowledge(String title, String source, String summary) {
        db.addKnowledge(title, source, summary);
        db.addMessage("agent", "배웠어요: " + title);
        status.setText("학습 완료: " + title);
        refresh();
    }

    /**
     * 배운 것 목록. 우편함 내부 기록(mailbox:*)·인수인계 같은 내부 출처는 여기 보이지 않는다
     * (2026-12-15 승운님 지적: "출처: mailbox:pickle:…"가 날것으로 보이던 문제).
     */
    private void refresh() {
        if (db == null || listBox == null) return;
        List<String[]> items = db.recentLearnedItems(30);
        listBox.removeAllViews();
        if (learnCount != null) {
            learnCount.setText(items.isEmpty() ? "" : items.size() + "개");
        }
        if (items.isEmpty()) {
            listBox.addView(learnEmptyCard());
            return;
        }
        for (String[] item : items) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(8);
            listBox.addView(learnCard(item), params);
        }
    }

    /** 배운 것 한 줄 카드: 제목 + 어디서 배웠는지(사람이 읽는 말) + 요약 2줄. */
    private View learnCard(String[] item) {
        String title = item[0];
        String source = item[1];
        String summary = item[2];
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.warmCardBg(this));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(15);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(UiTheme.CHAT_TEXT);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = new TextView(this);
        badge.setText(sourceLabel(source));
        badge.setTextSize(10);
        badge.setTextColor(UiTheme.SAGE_INK);
        badge.setBackground(UiTheme.rounded(this, UiTheme.SAGE_SOFT, 999));
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.leftMargin = dp(8);
        head.addView(badge, badgeParams);
        card.addView(head);

        String shown = summary.replaceAll("(?m)^출처:.*$\n?", "").trim();
        if (!shown.isEmpty()) {
            TextView body = new TextView(this);
            body.setText(shown.length() > 220 ? shown.substring(0, 220) + "…" : shown);
            body.setTextSize(12);
            body.setTextColor(UiTheme.CHAT_MUTED);
            body.setLineSpacing(0, 1.3f);
            body.setMaxLines(3);
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.setPadding(0, dp(5), 0, 0);
            card.addView(body);
        }
        return card;
    }

    /** 출처를 사용자가 읽는 말로. 내부 키(app:·document:·URL)를 그대로 노출하지 않는다. */
    private String sourceLabel(String source) {
        if (source == null || source.isEmpty()) return "직접 입력";
        if (source.startsWith("app:")) return "앱 화면";
        if (source.startsWith("document:")) return "문서";
        if (source.startsWith("http")) return "링크";
        if (source.contains("피클") || source.startsWith("handover")) return "피클 인수인계";
        return "학습";
    }

    private View learnEmptyCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(android.view.Gravity.CENTER);
        card.setBackground(UiTheme.warmCardBg(this));
        card.setPadding(dp(20), dp(26), dp(20), dp(26));
        TextView title = new TextView(this);
        title.setText("아직 배운 게 없어요");
        title.setTextSize(15);
        title.setTextColor(UiTheme.CHAT_TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(android.view.Gravity.CENTER);
        card.addView(title);
        TextView body = new TextView(this);
        body.setText("위에서 링크·문서·앱 화면을 보여주면\n콜라가 배워서 여기에 쌓아둘게요.");
        body.setTextSize(12);
        body.setTextColor(UiTheme.CHAT_MUTED);
        body.setGravity(android.view.Gravity.CENTER);
        body.setLineSpacing(0, 1.4f);
        body.setPadding(0, dp(6), 0, 0);
        card.addView(body);
        return card;
    }

    private String httpGet(String urlText) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) PersonalAgent/0.1");
        connection.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.8");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
                if (builder.length() > 500000) break;
            }
            return builder.toString();
        } finally {
            connection.disconnect();
        }
    }

    private boolean isYouTube(String url) {
        return url.contains("youtube.com/") || url.contains("youtu.be/");
    }

    private String extractUrl(String value) {
        Matcher matcher = Pattern.compile("https?://[^\\s]+").matcher(value);
        return matcher.find() ? matcher.group() : null;
    }

    private String extractTitle(String html) {
        Matcher matcher = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        if (!matcher.find()) return "";
        return Html.fromHtml(matcher.group(1), Html.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    private String htmlToText(String html) {
        String cleaned = html
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?is)<[^>]+>", " ");
        return Html.fromHtml(cleaned, Html.FROM_HTML_MODE_LEGACY)
                .toString()
                .replaceAll("\\s+", " ")
                .trim();
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        return row;
    }

    private Button button(String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        UiTheme.secondary(button);
        button.setTextSize(15);
        button.setOnClickListener(listener);
        button.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class LearnedSource {
        final String title;
        final String url;
        final String body;

        LearnedSource(String title, String url, String body) {
            this.title = title;
            this.url = url;
            this.body = body;
        }
    }
}
