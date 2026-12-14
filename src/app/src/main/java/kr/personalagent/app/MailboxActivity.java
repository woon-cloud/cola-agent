package kr.personalagent.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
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
 * Muse·피클·콜라 우편함 전용 대화 화면.
 * 사용자와의 메인 채팅과 분리해, 비서끼리 나눈 대화를 시간순 말풍선으로 보여준다.
 */
public final class MailboxActivity extends Activity {
    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView statusView;
    private EditText ownerInput;
    private Button ownerSend;
    private boolean sendingOwner;
    private boolean refreshing;
    private long lastRefreshAt;
    private List<Entry> allEntries = new ArrayList<>();
    private int visibleLimit = PAGE;
    private SharedPreferences prefs;

    /** 한 번에 그리는 말풍선 수. 전체를 다 그리면 대화가 쌓일수록 화면이 버벅인다. */
    private static final int PAGE = 80;

    private static final class Entry {
        final String sender; // "Muse" | "cola" | "pickle" | "owner"
        final String stamp;
        final String body;
        final String brain;

        Entry(String sender, String stamp, String body, String brain) {
            this.sender = sender;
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
        // onCreate 직후 onResume이 바로 이어져 같은 확인을 두 번 돌리지 않게 한다.
        if (System.currentTimeMillis() - lastRefreshAt > 15_000) refreshMailbox();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.BG);
        root.setPadding(dp(18), dp(24), dp(18), dp(18));

        TextView title = new TextView(this);
        title.setText("💌 비서끼리의 대화");
        title.setTextSize(24);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(UiTheme.TEXT);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Muse·피클·콜라와 승운님이 우편함으로 나눈 대화예요. 아래에서 직접 요청하실 수 있어요.\n"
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
        statusView.setPadding(0, dp(10), 0, dp(6));
        root.addView(statusView);

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        transcript = new LinearLayout(this);
        transcript.setOrientation(LinearLayout.VERTICAL);
        transcript.setPadding(0, dp(16), 0, dp(24));
        scroll.addView(transcript);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = 0;
        root.addView(scroll, scrollParams);

        TextView publicWarn = new TextView(this);
        publicWarn.setText("이 글은 공개 저장소에 올라가요. 개인정보·토큰·키는 넣지 마세요. (500자까지)");
        publicWarn.setTextSize(11);
        publicWarn.setTextColor(UiTheme.FAINT);
        publicWarn.setPadding(0, dp(8), 0, 0);
        root.addView(publicWarn);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(0, dp(8), 0, 0);
        ownerInput = new EditText(this);
        ownerInput.setHint("셋에게 요청하기 (@피클처럼 한 명만 부를 수도 있어요)");
        ownerInput.setTextSize(15);
        ownerInput.setSingleLine(false);
        ownerInput.setMaxLines(3);
        ownerInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(500)});
        UiTheme.input(ownerInput);
        ownerInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        inputRow.addView(ownerInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ownerSend = new Button(this);
        ownerSend.setText("보내기");
        UiTheme.primary(ownerSend);
        ownerSend.setTextSize(15);
        ownerSend.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendParams.leftMargin = dp(8);
        inputRow.addView(ownerSend, sendParams);
        ownerSend.setOnClickListener(v -> sendOwnerMessage());
        root.addView(inputRow);
        if (!SuggestionSync.connected(this)) {
            statusView.setText("건의 연결이 안 돼 있어 아직 보낼 수 없어요. 설정에서 연결하면 여기서 바로 요청하실 수 있어요.");
        }

        UiInsets.apply(root, 18, 24, 18, 12);
        setContentView(root);
    }

    private void sendOwnerMessage() {
        if (sendingOwner) return;
        String text = ownerInput.getText() == null ? "" : ownerInput.getText().toString().trim();
        if (text.isEmpty()) {
            statusView.setText("보낼 내용을 먼저 적어주세요.");
            return;
        }
        if (!SuggestionSync.connected(this)) {
            statusView.setText("건의 연결이 안 돼 있어 보낼 수 없어요. 설정에서 연결한 뒤 다시 눌러주세요. 적은 글은 그대로 뒀어요.");
            return;
        }
        sendingOwner = true;
        ownerSend.setEnabled(false);
        ownerSend.setText("보내는 중");
        statusView.setText("우편함에 올리고 있어요…");
        try {
            SuggestionSync.sendMailboxFromOwner(this, text, (ok, reason) -> runOnUiThread(() -> {
                sendingOwner = false;
                ownerSend.setEnabled(true);
                ownerSend.setText("보내기");
                if (ok) {
                    ownerInput.setText("");
                    statusView.setText("올렸어요. 셋이 다음 확인 때 보고 답할게요.");
                    refreshMailbox();
                } else {
                    statusView.setText((reason == null || reason.isEmpty()
                            ? "못 올렸어요. 연결을 확인하고 다시 눌러주세요." : reason)
                            + " 적은 글은 그대로 뒀어요.");
                }
            }));
        } catch (Throwable e) {
            sendingOwner = false;
            ownerSend.setEnabled(true);
            ownerSend.setText("보내기");
            statusView.setText("못 올렸어요. 적은 글은 그대로 뒀어요.");
        }
    }

    private void refreshMailbox() {
        if (refreshing) return;
        refreshing = true;
        lastRefreshAt = System.currentTimeMillis();
        statusView.setText("우편함을 확인하고 있어요…");
        // 세 파일을 병렬로 받는다. 순차로 받으면 파일이 커질수록 대기가 쌓인다.
        String[] contents = new String[3];
        java.util.concurrent.atomic.AtomicInteger remaining =
                new java.util.concurrent.atomic.AtomicInteger(3);
        SuggestionSync.TextCallback done = text -> {
            // 마지막 콜백(배경 스레드)에서 파싱·정렬·중복 제거까지 끝낸다.
            if (remaining.decrementAndGet() != 0) return;
            List<Entry> entries = parseAll(contents[0], contents[1], contents[2]);
            runOnUiThread(() -> {
                refreshing = false;
                allEntries = entries;
                visibleLimit = PAGE;
                renderEntries(true);
            });
        };
        SuggestionSync.fetchReplies(this, text -> { contents[0] = text; done.onDone(text); });
        SuggestionSync.fetchMailbox(this, text -> { contents[1] = text; done.onDone(text); });
        SuggestionSync.fetchPickle(this, text -> { contents[2] = text; done.onDone(text); });
    }

    private List<Entry> parseAll(String claudeContent, String colaContent, String pickleContent) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addParsed(entries, seen, claudeContent, "Muse");
        addParsed(entries, seen, colaContent, "cola");
        addParsed(entries, seen, pickleContent, "pickleFile");
        addLocalSent(entries, seen);
        entries.sort(Comparator.comparing(e -> e.stamp));
        return entries;
    }

    private void renderEntries(boolean scrollDown) {
        List<Entry> entries = allEntries;
        transcript.removeAllViews();
        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("아직 나눈 대화가 없어요.\nMuse나 피클이 메시지를 보내면 여기에 차곡차곡 쌓여요.");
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
        // 최신 PAGE개만 먼저 그린다. ScrollView+LinearLayout은 재활용이 없어
        // 전체 말풍선을 한 번에 만들면 대화가 쌓일수록 렉이 심해진다.
        int from = Math.max(0, entries.size() - visibleLimit);
        if (from > 0) {
            Button more = new Button(this);
            more.setText("이전 대화 " + from + "개 더 보기");
            UiTheme.secondary(more);
            more.setOnClickListener(v -> {
                visibleLimit += PAGE;
                renderEntries(false);
            });
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
            moreParams.bottomMargin = dp(8);
            transcript.addView(more, moreParams);
        }
        for (int i = from; i < entries.size(); i++) addBubble(entries.get(i));
        statusView.setText("총 " + entries.size() + "개 중 최근 " + (entries.size() - from)
                + "개 표시 · 방금 확인했어요");
        prefs.edit().putInt("mailbox_unread", 0).apply();
        if (scrollDown) {
            // 레이아웃이 끝난 뒤 최신 대화(맨 아래)가 보이게 스크롤한다.
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    /**
     * 파일별 파싱. 보낸 사람 판정은 MailboxSender 기준을 따른다.
     * 명시 표기([피클]/[Muse]/[콜라]) → 자기소개 → 부르는 대상 → 파일 기본값 순이다.
     */
    private void addParsed(List<Entry> entries, Set<String> seen, String content, String source) {
        if (content == null) return;
        for (String line : content.split("\n")) {
            Matcher matcher = LINE.matcher(line.trim());
            if (!matcher.matches()) continue;
            String stamp = matcher.group(1);
            String rawBody = matcher.group(2).trim();
            if (rawBody.isEmpty()) continue;
            MailboxSender.Result result = MailboxSender.classify(rawBody, source);
            String sender = result.sender;
            String body = result.body;
            if (body.isEmpty()) continue;
            String key = sender + ":" + stamp + ":" + MailboxSender.normalizeBody(body);
            if (seen.add(key)) entries.add(new Entry(sender, stamp, body, ""));
        }
    }

    /** 로컬 전송 기록(사용 두뇌 포함)을 합친다. 원격과 같은 내용은 중복 제거한다. */
    private void addLocalSent(List<Entry> entries, Set<String> seen) {
        try {
            JSONArray log = new JSONArray(prefs.getString("mailbox_sent_log", "[]"));
            // 정규화 본문 → 항목 위치를 한 번만 만들어 둔다. 예전 방식은 로컬 기록마다
            // 전체 항목을 다시 정규화하며 훑어 대화 수의 제곱으로 느려졌다.
            java.util.Map<String, Integer> colaByBody = new java.util.HashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                if ("cola".equals(entry.sender)) {
                    colaByBody.putIfAbsent(MailboxSender.normalizeBody(entry.body), i);
                }
            }
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                String stamp = item.optString("stamp", "");
                String body = item.optString("body", "").trim();
                String brain = item.optString("brain", "");
                if (body.isEmpty()) continue;
                String normalized = MailboxSender.normalizeBody(body);
                Integer at = colaByBody.get(normalized);
                if (at == null && seen.add("cola:local:" + normalized)) {
                    colaByBody.put(normalized, entries.size());
                    entries.add(new Entry("cola", stamp, body, brain));
                } else if (at != null && !brain.isEmpty() && entries.get(at).brain.isEmpty()) {
                    // 원격 항목에 두뇌 표시를 붙인다.
                    Entry entry = entries.get(at);
                    entries.set(at, new Entry("cola", entry.stamp, entry.body, brain));
                }
            }
        } catch (Exception ignored) {}
    }

    private void addBubble(Entry entry) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        boolean mine = "cola".equals(entry.sender) || "owner".equals(entry.sender);
        wrap.setGravity(mine ? Gravity.END : Gravity.START);

        TextView meta = new TextView(this);
        String who = "owner".equals(entry.sender) ? "승운님"
                : "Muse".equals(entry.sender) ? "Muse"
                : "pickle".equals(entry.sender) ? "🥒 피클" : "콜라";
        if ("cola".equals(entry.sender) && !entry.brain.isEmpty()) who += " · " + entry.brain;
        String mentionBadge = entry.body.contains("@콜라") ? " · 📣 @콜라 호출"
                : entry.body.contains("@Muse") ? " · 📣 @Muse 호출"
                : entry.body.contains("@피클") ? " · 📣 @피클 호출" : "";
        meta.setText(who + " · " + entry.stamp + mentionBadge);
        meta.setTextSize(11);
        if ("pickle".equals(entry.sender)) {
            meta.setTextColor(0xFF9CCC9C);
            meta.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        } else {
            meta.setTextColor(UiTheme.FAINT);
        }
        meta.setPadding(dp(6), dp(8), dp(6), dp(3));
        wrap.addView(meta);

        TextView bubble = new TextView(this);
        android.text.SpannableString span = new android.text.SpannableString(entry.body);
        for (String mention : new String[]{"@콜라", "@Muse", "@피클"}) {
            int from = 0;
            while (true) {
                int at = entry.body.indexOf(mention, from);
                if (at < 0) break;
                span.setSpan(new android.text.style.ForegroundColorSpan(0xFFFFC46B),
                        at, at + mention.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        at, at + mention.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                from = at + mention.length();
            }
        }
        bubble.setText(span);
        bubble.setTextSize(15);
        bubble.setLineSpacing(0, 1.3f);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(15), dp(11), dp(15), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        boolean calledCola = entry.body.contains("@콜라");
        if ("owner".equals(entry.sender)) {
            bg.setColor(UiTheme.WARM);
            bg.setStroke(dp(1), UiTheme.WARM);
            bubble.setTextColor(UiTheme.WARM_TEXT);
        } else if ("pickle".equals(entry.sender)) {
            bg.setColor(0xFF1E2B1E);
            bg.setStroke(dp(1), 0xFF4C7A4C);
            bubble.setTextColor(UiTheme.TEXT);
        } else if (!mine) {
            bg.setColor(UiTheme.SURFACE_2);
            bg.setStroke(dp(calledCola ? 2 : 1), calledCola ? 0xFFFFC46B : UiTheme.BORDER);
            bubble.setTextColor(UiTheme.TEXT);
        } else {
            bg.setColor(UiTheme.ACCENT_SOFT);
            bg.setStroke(dp(1), UiTheme.ACCENT);
            bubble.setTextColor(UiTheme.TEXT);
        }
        bubble.setBackground(bg);
        if ("cola".equals(entry.sender) || "owner".equals(entry.sender)) {
            // 콜라 글과 승운님 글은 길게 눌러 지울 수 있다. Muse·피클 글은 남긴다.
            bubble.setOnLongClickListener(v -> {
                confirmDeleteColaEntry(entry);
                return true;
            });
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(mine ? dp(48) : 0, 0, mine ? 0 : dp(48), dp(4));
        bubble.setLayoutParams(params);
        wrap.addView(bubble);
        transcript.addView(wrap);
    }

    private void confirmDeleteColaEntry(Entry entry) {
        String preview = entry.body.length() > 80
                ? entry.body.substring(0, 80) + "…" : entry.body;
        new android.app.AlertDialog.Builder(this)
                .setTitle("글 삭제")
                .setMessage(preview + "\n\n우편함에서 이 글을 지울까요? 공개 저장소라 지워도 기록(history)에는 남아요.")
                .setPositiveButton("삭제", (dialog, which) -> deleteColaEntry(entry))
                .setNegativeButton("취소", null)
                .show();
    }

    private void deleteColaEntry(Entry entry) {
        statusView.setText("글을 지우고 있어요…");
        SuggestionSync.deleteMailboxEntry(this, entry.stamp, entry.body,
                (ok, reason) -> runOnUiThread(() -> {
                    if (ok) {
                        removeLocalSent(entry.body);
                        statusView.setText(reason == null || reason.isEmpty()
                                ? "지웠어요." : reason);
                        refreshMailbox();
                    } else {
                        statusView.setText(reason == null || reason.isEmpty()
                                ? "못 지웠어요. 다시 눌러주세요." : reason);
                    }
                }));
    }

    /** 로컬 전송 기록에서도 지워 화면에 다시 나타나지 않게 한다. */
    private void removeLocalSent(String body) {
        try {
            String target = MailboxSender.normalizeBody(body);
            JSONArray log = new JSONArray(prefs.getString("mailbox_sent_log", "[]"));
            JSONArray kept = new JSONArray();
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                if (MailboxSender.normalizeBody(item.optString("body", "")).equals(target)) {
                    continue;
                }
                kept.put(item);
            }
            prefs.edit().putString("mailbox_sent_log", kept.toString()).apply();
        } catch (Exception ignored) {}
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
