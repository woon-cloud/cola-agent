package kr.personalagent.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Muse↔콜라 우편함 전용 대화 화면.
 * 사용자와의 메인 채팅과 분리해, 비서끼리 나눈 대화를 시간순 말풍선으로 보여준다.
 */
public final class MailboxActivity extends Activity {
    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView statusView;
    private SharedPreferences prefs;

    private static final class Entry {
        final boolean fromClaude;
        final String stamp;
        final String body;
        final String brain;

        Entry(boolean fromClaude, String stamp, String body, String brain) {
            this.fromClaude = fromClaude;
            this.stamp = stamp;
            this.body = body;
            this.brain = brain == null ? "" : brain;
        }
    }

    private static final Pattern LINE = Pattern.compile("^- \\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})\\]\\s*(.*)$");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        buildUi();
        refreshMailbox();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshMailbox();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.BG);
        root.setPadding(dp(18), dp(24), dp(18), dp(18));

        TextView title = new TextView(this);
        title.setText("💌 Muse와 콜라의 대화");
        title.setTextSize(24);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(UiTheme.TEXT);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("비서끼리 우편함으로 나눈 대화예요. 승운님과의 대화와 따로 모아 뒀어요.\n"
                + "공개 우편함이라 개인정보·토큰·키는 넣지 않아요.");
        subtitle.setTextSize(13);
        subtitle.setTextColor(UiTheme.MUTED);
        subtitle.setLineSpacing(0, 1.3f);
        subtitle.setPadding(0, dp(6), 0, dp(12));
        root.addView(subtitle);

        Button refresh = new Button(this);
        refresh.setText("새 대화 확인하기");
        UiTheme.secondary(refresh);
        refresh.setOnClickListener(v -> refreshMailbox());
        root.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        statusView = new TextView(this);
        statusView.setTextColor(UiTheme.FAINT);
        statusView.setTextSize(12);
        statusView.setPadding(0, dp(10), 0, dp(4));
        root.addView(statusView);

        scroll = new ScrollView(this);
        transcript = new LinearLayout(this);
        transcript.setOrientation(LinearLayout.VERTICAL);
        transcript.setPadding(0, dp(6), 0, dp(24));
        scroll.addView(transcript);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        UiInsets.apply(root, 18, 24, 18, 18);
        setContentView(root);
    }

    private void refreshMailbox() {
        statusView.setText("우편함을 확인하고 있어요…");
        SuggestionSync.fetchReplies(this, claudeContent ->
                SuggestionSync.fetchMailbox(this, colaContent ->
                        runOnUiThread(() -> render(claudeContent, colaContent))));
    }

    private void render(String claudeContent, String colaContent) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addParsed(entries, seen, claudeContent, true);
        addParsed(entries, seen, colaContent, false);
        addLocalSent(entries, seen);
        entries.sort(Comparator.comparing(e -> e.stamp));

        transcript.removeAllViews();
        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("아직 나눈 대화가 없어요.\nMuse가 메시지를 보내면 여기에 차곡차곡 쌓여요.");
            empty.setTextColor(UiTheme.MUTED);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.4f);
            empty.setPadding(dp(20), dp(48), dp(20), dp(20));
            empty.setBackground(UiTheme.card(this));
            transcript.addView(empty);
            statusView.setText("새 대화가 오면 메인 채팅 위 배너로 알려드릴게요.");
            return;
        }
        for (Entry entry : entries) addBubble(entry);
        statusView.setText("총 " + entries.size() + "개의 대화 · 방금 확인했어요");
        prefs.edit().putInt("mailbox_unread", 0).apply();
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addParsed(List<Entry> entries, Set<String> seen, String content, boolean fromClaude) {
        if (content == null) return;
        for (String line : content.split("\n")) {
            Matcher matcher = LINE.matcher(line.trim());
            if (!matcher.matches()) continue;
            String stamp = matcher.group(1);
            String body = matcher.group(2).trim();
            if (body.isEmpty()) continue;
            String key = (fromClaude ? "Muse:" : "cola:") + stamp + ":" + body;
            if (seen.add(key)) entries.add(new Entry(fromClaude, stamp, body, ""));
        }
    }

    /** 로컬 전송 기록(사용 두뇌 포함)을 합친다. 원격과 같은 내용은 중복 제거한다. */
    private void addLocalSent(List<Entry> entries, Set<String> seen) {
        try {
            JSONArray log = new JSONArray(prefs.getString("mailbox_sent_log", "[]"));
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                String stamp = item.optString("stamp", "");
                String body = item.optString("body", "").trim();
                String brain = item.optString("brain", "");
                if (body.isEmpty()) continue;
                boolean duplicate = false;
                for (Entry entry : entries) {
                    if (!entry.fromClaude && entry.body.equals(body)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate && seen.add("cola:local:" + stamp + ":" + body)) {
                    entries.add(new Entry(false, stamp, body, brain));
                } else if (!brain.isEmpty()) {
                    // 원격 항목에 두뇌 표시를 붙인다.
                    for (int j = 0; j < entries.size(); j++) {
                        Entry entry = entries.get(j);
                        if (!entry.fromClaude && entry.body.equals(body) && entry.brain.isEmpty()) {
                            entries.set(j, new Entry(false, entry.stamp, entry.body, brain));
                            break;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void addBubble(Entry entry) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(entry.fromClaude ? Gravity.START : Gravity.END);

        TextView meta = new TextView(this);
        String who = entry.fromClaude ? "Muse" : "콜라";
        if (!entry.fromClaude && !entry.brain.isEmpty()) who += " · " + entry.brain;
        meta.setText(who + " · " + entry.stamp);
        meta.setTextSize(11);
        meta.setTextColor(UiTheme.FAINT);
        meta.setPadding(dp(6), dp(8), dp(6), dp(3));
        wrap.addView(meta);

        TextView bubble = new TextView(this);
        bubble.setText(entry.body);
        bubble.setTextSize(15);
        bubble.setLineSpacing(0, 1.3f);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(15), dp(11), dp(15), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        if (entry.fromClaude) {
            bg.setColor(UiTheme.SURFACE_2);
            bg.setStroke(dp(1), UiTheme.BORDER);
            bubble.setTextColor(UiTheme.TEXT);
        } else {
            bg.setColor(UiTheme.ACCENT_SOFT);
            bg.setStroke(dp(1), UiTheme.ACCENT);
            bubble.setTextColor(UiTheme.TEXT);
        }
        bubble.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(entry.fromClaude ? 0 : dp(48), 0, entry.fromClaude ? dp(48) : 0, dp(4));
        bubble.setLayoutParams(params);
        wrap.addView(bubble);
        transcript.addView(wrap);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
