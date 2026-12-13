package kr.personalagent.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.Html;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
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
    private AgentDb db;
    private NanoAgent nanoAgent;
    private EditText input;
    private TextView status;
    private ListView listView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        nanoAgent = new NanoAgent(this);
        buildUi();
        handleSharedIntent(getIntent());
        refresh();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(52), dp(18), dp(32));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("둘러보기");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("영상, 사이트, 어플을 보여주면 배워요.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        input = new EditText(this);
        input.setHint("유튜브·사이트 주소 붙여넣기");
        input.setMinLines(2);
        root.addView(input);

        LinearLayout row1 = row();
        row1.addView(button("영상 학습", v -> learnFromInput()));
        row1.addView(button("사이트 학습", v -> learnFromInput()));
        root.addView(row1);

        LinearLayout row2 = row();
        row2.addView(button("어플 학습", v -> learnCurrentScreen()));
        row2.addView(button("열어보기", v -> openInput()));
        root.addView(row2);

        status = new TextView(this);
        status.setPadding(0, dp(12), 0, dp(8));
        status.setTextColor(Color.rgb(30, 64, 175));
        root.addView(status);

        listView = new ListView(this);
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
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
                    status.setText("자료를 읽지 못했어요: " + e.getMessage());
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
        String prompt = "다음 자료를 개인 에이전트 교육용으로 한국어로 요약하라. " +
                "핵심 절차, 주의점, 공식 출처 여부, 나중에 적용할 행동을 구분하라. 자료에 없는 내용은 만들지 마라.\n\n" +
                "제목: " + source.title + "\n출처: " + source.url + "\n\n" + source.body;
        nanoAgent.generate(prompt, new NanoAgent.Callback() {
            @Override
            public void onResult(String result) {
                saveKnowledge(source.title, source.url, result);
            }

            @Override
            public void onError(String message) {
                String fallback = source.body.length() > 1500
                        ? source.body.substring(0, 1500) + "…"
                        : source.body;
                saveKnowledge(source.title, source.url,
                        "모델 요약 실패(" + message + "). 원문 일부를 저장합니다.\n" + fallback);
            }
        });
    }

    private void learnCurrentScreen() {
        if (!AgentAccessibilityService.isRunning()) {
            Toast.makeText(this, "설정에서 콜라 앱 제어를 켜 주세요.", Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        String snapshot = AgentAccessibilityService.latestSnapshot();
        saveKnowledge("어플 학습", "접근성 화면 읽기", snapshot);
    }

    private void saveKnowledge(String title, String source, String summary) {
        db.addKnowledge(title, source, summary);
        db.addMessage("agent", "배웠어요: " + title);
        status.setText("학습 완료: " + title);
        refresh();
    }

    private void refresh() {
        if (db == null || listView == null) return;
        List<String> items = db.recentKnowledge(50);
        if (items.isEmpty()) items.add("아직 배운 게 없어요.");
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items));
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
        button.setTextColor(Color.WHITE);
        button.setTextSize(16);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.rgb(38, 41, 49));
        bg.setCornerRadius(dp(18));
        button.setBackground(bg);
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
