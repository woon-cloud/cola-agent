package kr.personalagent.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Muse·피클·콜라·Cue·클릭이 우편함 전용 대화 화면.
 * 사용자와의 메인 채팅과 분리해, 비서끼리 나눈 대화를 시간순 말풍선으로 보여준다.
 * 승운님이 보낸 글은 전송 완료를 기다리지 않고 말풍선으로 먼저 표시한다(낙관적 전송).
 * 첨부 사진은 공개 GitHub 우편함에 절대 올리지 않는다: 폰 내부 저장소에만
 * EXIF를 제거해 보관하고, 우편함 글에는 설명·숫자 표기만 남긴다.
 */
public final class MailboxActivity extends Activity {
    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView statusView;
    private EditText ownerInput;
    private Button ownerSend;
    private boolean refreshing;
    /** 전송 중·실패·방금 전송 완료(원격 확인 전)인 승운님 말풍선. */
    private final List<Entry> pendingEntries = new ArrayList<>();
    /** 읽음 확인: 비서 -> 그 시각까지 읽었다는 기록(우편함 [읽음] 줄). */
    private final java.util.Map<String, String> readUpTo = new java.util.HashMap<>();
    private int nextSeq = 1;
    private long nextLocalId = 1L;
    // 첨부 대기 사진(폰 내부 저장소에만 있음). 보내면 소유권이 해당 말풍선으로 넘어간다.
    private LinearLayout pendingPhotoRow;
    private ImageView pendingPhotoThumb;
    private TextView pendingPhotoLabel;
    private File pendingPhotoFile;
    private int pendingPhotoWidth;
    private int pendingPhotoHeight;
    /** 정규화 본문 → 폰 안에 보관된 사진 파일명. 새로고침·재실행 뒤에도 썸네일을 잇는다. */
    private Map<String, String> photoByBody = new HashMap<>();
    private final Map<String, Bitmap> thumbCache = new HashMap<>();

    private static final int REQUEST_PICK_PHOTO = 7101;
    private static final String PHOTO_DIR = "mailbox_photos";
    private static final String PREF_PENDING_PHOTO = "mailbox_pending_photo";
    private static final String PREF_PHOTO_LOG = "mailbox_photo_log";
    private static final String PREF_PENDING_ENTRIES = "mailbox_pending_entries";
    private long lastRefreshAt;
    private List<Entry> allEntries = new ArrayList<>();
    private int visibleLimit = PAGE;
    private SharedPreferences prefs;

    /** 한 번에 그리는 말풍선 수. 전체를 다 그리면 대화가 쌓일수록 화면이 버벅인다. */
    private static final int PAGE = 80;

    private static final class Entry {
        static final int STATE_SENT = 0;
        static final int STATE_SENDING = 1;
        static final int STATE_FAILED = 2;

        final String sender; // "Muse" | "cola" | "pickle" | "cue" | "clicki" | "owner"
        final String stamp;
        final String body;
        final String brain;
        // 아래는 승운님이 이 화면에서 보낸 낙관적 말풍선에만 쓴다.
        int state = STATE_SENT;
        long localId;
        String rawText = "";   // 재시도용 원문(호출 기본값은 전송 쪽이 붙인다)
        String photoFile = ""; // 폰 내부 저장소의 사진 파일명(없으면 빈 문자열)
        String failReason = "";
        boolean restored; // 앱 재실행으로 복원된 말풍선(원격 확인되면 치운다)
        int seq; // 같은 시각 글의 안정 정렬용(파일에 적힌 순서)

        Entry(String sender, String stamp, String body, String brain) {
            this.sender = sender;
            this.stamp = stamp;
            this.body = body;
            this.brain = brain == null ? "" : brain;
        }
    }

    // 185: "[2026-12-17 00:26 KST]"처럼 KST가 붙은 항목도 별도 글로 끊는다.
    // 예전 정규식은 KST 항목을 못 읽어 앞 글 말풍선에 그대로 합쳐졌다(184 실기기 캡처).
    private static final Pattern LINE = Pattern.compile(
            "^- \\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})(?::\\d{2})?(?:\\s*KST)?\\]\\s*(.*)$");
    private static final Pattern INLINE_ENTRY = Pattern.compile(
            "(?<!^)(?<!\\n)\\s*(- \\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}(?::\\d{2})?(?:\\s*KST)?\\]\\s*(?:\\[[^\\]]+\\]|@))");

    /**
     * 125: 우편함 [읽음] 표기. 글 본문 맨 앞에만 오는 게 아니라 끝에 붙어 오기도 하고
     * ("… 확인했어 [읽음] 2026-12-15 17:20"), 그때마다 본문에 글자로 남아 있었다.
     * 어디에 있든 시각만 뽑아 읽음 계산에 쓰고 화면 본문에서는 지운다.
     */
    private static final Pattern READ_TAG = Pattern.compile(
            "\\[읽음\\]\\s*(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})");
    private static final Pattern READ_TAG_TEXT = Pattern.compile(
            "\\[읽음\\]\\s*\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        buildUi();
        restorePendingEntries();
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
        root.setBackgroundColor(UiTheme.CHAT_BG);
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(
                0);
        root.setPadding(dp(14), dp(12), dp(14), dp(12));

        // 제목: 💌 이모지 대신 콜라 원형 아이콘 + "비서 단톡방".
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView titleIcon = new ImageView(this);
        titleIcon.setImageResource(R.drawable.ic_cola_hero_idle);
        titleIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        UiTheme.roundedClip(titleIcon, 99);
        titleRow.addView(titleIcon, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView title = new TextView(this);
        title.setText("비서 단톡방");
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(UiTheme.CHAT_TEXT);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.leftMargin = dp(8);
        titleRow.addView(title, titleParams);
        root.addView(titleRow);

        TextView subtitle = new TextView(this);
        subtitle.setText("오래된 글은 위, 최신 글은 아래예요. 말풍선마다 누가 언제 보냈는지 적혀 있어요.");
        subtitle.setTextSize(13);
        subtitle.setTextColor(UiTheme.CHAT_MUTED);
        subtitle.setLineSpacing(0, 1.3f);
        subtitle.setPadding(0, dp(2), 0, dp(8));
        root.addView(subtitle);

        Button refresh = new Button(this);
        refresh.setText("새 대화 확인하기");
        UiTheme.warmSecondary(refresh);
        refresh.setOnClickListener(v -> refreshMailbox());
        root.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        statusView = new TextView(this);
        statusView.setTextColor(UiTheme.CHAT_FAINT);
        statusView.setTextSize(12);
        statusView.setPadding(0, dp(4), 0, dp(2));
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
        publicWarn.setText("공개 저장소에 올라가요. 개인정보·토큰·키는 넣지 마세요. (500자)");
        publicWarn.setTextSize(11);
        publicWarn.setTextColor(UiTheme.CHAT_FAINT);
        publicWarn.setPadding(0, dp(8), 0, 0);
        root.addView(publicWarn);

        pendingPhotoRow = new LinearLayout(this);
        pendingPhotoRow.setOrientation(LinearLayout.HORIZONTAL);
        pendingPhotoRow.setGravity(Gravity.CENTER_VERTICAL);
        pendingPhotoRow.setPadding(0, dp(8), 0, 0);
        pendingPhotoRow.setVisibility(View.GONE);
        pendingPhotoThumb = new ImageView(this);
        pendingPhotoThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        UiTheme.roundedClip(pendingPhotoThumb, 10);
        pendingPhotoRow.addView(pendingPhotoThumb,
                new LinearLayout.LayoutParams(dp(56), dp(56)));
        pendingPhotoLabel = new TextView(this);
        pendingPhotoLabel.setTextSize(12);
        pendingPhotoLabel.setTextColor(UiTheme.CHAT_MUTED);
        pendingPhotoLabel.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams pendingLabelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pendingLabelParams.leftMargin = dp(10);
        pendingPhotoRow.addView(pendingPhotoLabel, pendingLabelParams);
        Button pendingPhotoRemove = new Button(this);
        pendingPhotoRemove.setText("빼기");
        UiTheme.warmSecondary(pendingPhotoRemove);
        pendingPhotoRemove.setOnClickListener(v -> {
            removePendingPhoto(true);
            statusView.setText("첨부 사진을 뺐어요. 폰 안 사본도 지웠어요.");
        });
        pendingPhotoRow.addView(pendingPhotoRemove, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(pendingPhotoRow);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.BOTTOM);
        inputRow.setPadding(0, dp(8), 0, 0);
        ownerInput = new EditText(this);
        ownerInput.setHint("비서들에게 요청하기 (@피클처럼 한 명만 부를 수도 있어요)");
        ownerInput.setTextSize(15);
        ownerInput.setSingleLine(false);
        ownerInput.setMaxLines(3);
        ownerInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(500)});
        UiTheme.warmInput(ownerInput);
        ownerInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        inputRow.addView(ownerInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // 우측 열: 보내기 버튼 아래에 사진 버튼을 컴팩트하게 둔다(승운님 지시).
        // 입력칸이 왼쪽 폭을 다 쓰게 해 글 공간을 해치지 않는다.
        // 121: WRAP_CONTENT 열이라 버튼 폭이 짜부라져 "보\n.."처럼 깨지던 문제를
        // 열 폭을 고정(78dp)하고 버튼을 singleLine·좌우 패딩 6dp로 바꿔 한 줄로 만든다.
        LinearLayout rightColumn = new LinearLayout(this);
        rightColumn.setOrientation(LinearLayout.VERTICAL);
        rightColumn.setGravity(Gravity.BOTTOM | Gravity.END);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                dp(78), ViewGroup.LayoutParams.WRAP_CONTENT);
        rightParams.leftMargin = dp(8);
        ownerSend = new Button(this);
        ownerSend.setText("보내기");
        UiTheme.primary(ownerSend);
        ownerSend.setTextSize(14);
        ownerSend.setSingleLine(true);
        ownerSend.setHorizontallyScrolling(true);
        ownerSend.setAllCaps(false);
        ownerSend.setPadding(dp(6), dp(10), dp(6), dp(10));
        ownerSend.setMinWidth(0);
        ownerSend.setMinimumWidth(0);
        rightColumn.addView(ownerSend, new LinearLayout.LayoutParams(
                dp(78), ViewGroup.LayoutParams.WRAP_CONTENT));
        ownerSend.setOnClickListener(v -> sendOwnerMessage());
        Button photoButton = new Button(this);
        photoButton.setText("사진");
        UiTheme.warmSecondary(photoButton);
        photoButton.setTextSize(13);
        photoButton.setPadding(0, 0, 0, 0);
        photoButton.setMinHeight(dp(40));
        photoButton.setMinimumHeight(dp(40));
        photoButton.setMinWidth(0);
        photoButton.setMinimumWidth(0);
        photoButton.setOnClickListener(v -> confirmAttachPhoto());
        LinearLayout.LayoutParams photoParams = new LinearLayout.LayoutParams(
                dp(78), dp(38));
        photoParams.topMargin = dp(6);
        photoParams.gravity = Gravity.END;
        rightColumn.addView(photoButton, photoParams);
        inputRow.addView(rightColumn, rightParams);
        root.addView(inputRow);
        if (!SuggestionSync.connected(this)) {
            statusView.setText("건의 연결이 안 돼 있어 아직 보낼 수 없어요. 설정에서 연결하면 여기서 바로 요청하실 수 있어요.");
        }

        UiInsets.apply(root, 18, 24, 18, 12);
        setContentView(root);
        restorePendingPhoto();
    }

    /**
     * 보내자마자 입력칸을 비우고 말풍선을 먼저 띄운다(낙관적 전송).
     * 전송 상태는 말풍선에 표시하고, 실패하면 말풍선에서 바로 다시 시도할 수 있다.
     * 민감정보·길이 검사는 말풍선을 띄우기 전에 끝내, 걸리면 입력 내용을 그대로 둔다.
     */
    private void sendOwnerMessage() {
        String text = ownerInput.getText() == null ? ""
                : ownerInput.getText().toString().replaceAll("\\s+", " ").trim();
        boolean hasPhoto = pendingPhotoFile != null && pendingPhotoFile.exists();
        if (text.isEmpty() && !hasPhoto) {
            statusView.setText("보낼 내용을 먼저 적어주세요.");
            return;
        }
        if (!SuggestionSync.connected(this)) {
            statusView.setText("건의 연결이 안 돼 있어 보낼 수 없어요. 설정에서 연결한 뒤 다시 눌러주세요. 적은 글은 그대로 뒀어요.");
            return;
        }
        // 사진 자체는 올리지 않는다. 우편함 글에는 설명·숫자 표기만 붙는다.
        String note = hasPhoto ? photoNote() : "";
        String combined = text.isEmpty() ? note
                : note.isEmpty() ? text : text + " " + note;
        if (combined.length() > 500) {
            statusView.setText("사진 표기까지 합쳐 500자까지만 보낼 수 있어요. 조금 줄여주세요. 적은 글은 그대로 뒀어요.");
            return;
        }
        String blocked = SuggestionSync.sensitiveBlockReason(combined);
        if (blocked != null) {
            statusView.setText(blocked + " 형태가 있어 공개 우편함에 올리지 않았어요. 빼고 다시 보내주세요. 적은 글은 그대로 뒀어요.");
            return;
        }
        Entry entry = new Entry("owner",
                new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(new Date()),
                displayBody(combined), "");
        entry.localId = nextLocalId++;
        entry.state = Entry.STATE_SENDING;
        entry.rawText = combined;
        if (hasPhoto) {
            entry.photoFile = pendingPhotoFile.getName();
            // 새로고침·재실행 뒤에도 원격 글과 썸네일을 잇도록 본문 기준으로 기록한다.
            savePhotoLog(entry.body, entry.photoFile);
            clearPendingPhotoState();
        }
        pendingEntries.add(entry);
        ownerInput.setText("");
        renderEntries(true);
        statusView.setText("우편함에 올리고 있어요… 말풍선에 바로 표시했어요.");
        dispatchSend(entry);
    }

    /** 원격에 올라갈 모습(호출 기본값 포함)을 미리 만들어 중복 판정이 맞게 한다. */
    private String displayBody(String combined) {
        return MailboxSender.displayBody(combined);
    }

    private void dispatchSend(Entry entry) {
        entry.state = Entry.STATE_SENDING;
        entry.failReason = "";
        savePendingEntries();
        try {
            SuggestionSync.sendMailboxFromOwner(this, entry.rawText, (ok, reason) ->
                    runOnUiThread(() -> {
                        if (ok) {
                            entry.state = Entry.STATE_SENT;
                            savePendingEntries();
                            renderEntries(true);
                            // 원격 글을 받아오면 낙관적 말풍선은 중복 제거로 사라진다.
                            refreshMailbox();
                            statusView.setText("올렸어요. 비서들이 다음 확인 때 보고 답할게요.");
                        } else {
                            entry.state = Entry.STATE_FAILED;
                            entry.failReason = reason == null ? "" : reason;
                            savePendingEntries();
                            renderEntries(false);
                            statusView.setText("못 올렸어요. 말풍선의 다시 시도를 눌러주세요.");
                        }
                    }));
        } catch (Throwable e) {
            entry.state = Entry.STATE_FAILED;
            entry.failReason = "못 올렸어요. 연결을 확인하고 다시 눌러주세요.";
            savePendingEntries();
            renderEntries(false);
        }
    }

    /** 실패한 말풍선을 이 화면에서만 지운다(원격에는 올라간 적이 없다). 사진 사본도 함께 지운다. */
    private void removeFailedEntry(Entry entry) {
        pendingEntries.remove(entry);
        savePendingEntries();
        if (!entry.photoFile.isEmpty()) removePhotoForBody(entry.body);
        renderEntries(false);
        statusView.setText("보내지 못한 말풍선을 지웠어요.");
    }

    private void refreshMailbox() {
        if (refreshing) return;
        refreshing = true;
        lastRefreshAt = System.currentTimeMillis();
        statusView.setText("우편함을 확인하고 있어요…");
        // 다섯 파일을 병렬로 받는다. 순차로 받으면 파일이 커질수록 대기가 쌓인다.
        String[] contents = new String[5];
        java.util.concurrent.atomic.AtomicInteger remaining =
                new java.util.concurrent.atomic.AtomicInteger(5);
        SuggestionSync.TextCallback done = text -> {
            // 마지막 콜백(배경 스레드)에서 파싱·정렬·중복 제거까지 끝낸다.
            if (remaining.decrementAndGet() != 0) return;
            List<Entry> entries = parseAll(contents[0], contents[1], contents[2], contents[3],
                    contents[4]);
            runOnUiThread(() -> {
                refreshing = false;
                allEntries = entries;
                pruneConfirmedPending(entries);
                visibleLimit = PAGE;
                renderEntries(true);
            });
        };
        SuggestionSync.fetchReplies(this, text -> { contents[0] = text; done.onDone(text); });
        SuggestionSync.fetchMailbox(this, text -> { contents[1] = text; done.onDone(text); });
        SuggestionSync.fetchPickle(this, text -> { contents[2] = text; done.onDone(text); });
        SuggestionSync.fetchCue(this, text -> { contents[3] = text; done.onDone(text); });
        SuggestionSync.fetchClicki(this, text -> { contents[4] = text; done.onDone(text); });
    }

    private List<Entry> parseAll(String claudeContent, String colaContent,
                                 String pickleContent, String cueContent,
                                 String clickiContent) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addParsed(entries, seen, claudeContent, "Muse");
        addParsed(entries, seen, colaContent, "cola");
        addParsed(entries, seen, pickleContent, "pickleFile");
        addParsed(entries, seen, cueContent, "cueFile");
        addParsed(entries, seen, clickiContent, "clickiFile");
        addLocalSent(entries, seen);
        applyReadFromPosts(entries);
        markColaRead(entries);
        entries.sort(Comparator.comparing((Entry e) -> e.stamp).thenComparingInt(e -> e.seq));
        return entries;
    }

    /**
     * 125: 어떤 비서가 T 시각에 우편함에 글을 올렸다면 T까지의 글은 이미 읽은 것으로 본다.
     * [읽음] 태그를 남기지 않는 비서가 있어 안 읽은 숫자가 영원히 줄지 않던 문제를 고친다.
     */
    private void applyReadFromPosts(List<Entry> entries) {
        Map<String, String> latestPost = new HashMap<>();
        for (Entry entry : entries) {
            if (entry.stamp == null || entry.stamp.isEmpty()) continue;
            if ("owner".equals(entry.sender) || entry.state != Entry.STATE_SENT) continue;
            String prev = latestPost.get(entry.sender);
            if (prev == null || entry.stamp.compareTo(prev) > 0) latestPost.put(entry.sender, entry.stamp);
        }
        for (Map.Entry<String, String> item : latestPost.entrySet()) {
            String prev = readUpTo.get(item.getKey());
            if (prev == null || item.getValue().compareTo(prev) > 0) {
                readUpTo.put(item.getKey(), item.getValue());
            }
        }
    }

    /**
     * 125: 승운님이 이 화면(폰 콜라가 우편함을 동기화한 상태)을 열었으면 콜라는 지금까지
     * 올라온 글을 다 본 것으로 본다. 콜라가 남기는 [읽음] 기록과 별개로, 화면에서 보이는
     * 콜라의 안 읽은 숫자가 0으로 줄어들게 한다.
     */
    private void markColaRead(List<Entry> entries) {
        String latest = prefs.getString("mailbox_cola_read_upto", "");
        for (Entry entry : entries) {
            if (entry.stamp != null && entry.stamp.compareTo(latest) > 0) latest = entry.stamp;
        }
        if (latest.isEmpty()) return;
        String prev = readUpTo.get("cola");
        if (prev != null && prev.compareTo(latest) >= 0) return;
        readUpTo.put("cola", latest);
        prefs.edit().putString("mailbox_cola_read_upto", latest).apply();
    }

    /** 원격에서 확인된 낙관적 말풍선은 치운다. 전송 중·실패한 것은 그대로 둔다. */
    private void pruneConfirmedPending(List<Entry> remote) {
        if (pendingEntries.isEmpty()) return;
        Set<String> ownerBodies = new HashSet<>();
        for (Entry entry : remote) {
            if ("owner".equals(entry.sender)) {
                ownerBodies.add(MailboxSender.normalizeBody(entry.body));
            }
        }
        pendingEntries.removeIf(entry -> (entry.state == Entry.STATE_SENT || entry.restored)
                && ownerBodies.contains(MailboxSender.normalizeBody(entry.body)));
        savePendingEntries();
    }

    private void renderEntries(boolean scrollDown) {
        photoByBody = loadPhotoLog();
        // 원격 기록에 낙관적 말풍선(전송 중·실패·확인 전)을 합쳐 보여준다.
        List<Entry> entries = new ArrayList<>(allEntries);
        Set<String> ownerBodies = new HashSet<>();
        for (Entry entry : allEntries) {
            if ("owner".equals(entry.sender)) {
                ownerBodies.add(MailboxSender.normalizeBody(entry.body));
            }
        }
        for (Entry entry : pendingEntries) {
            if ((entry.state == Entry.STATE_SENT || entry.restored)
                    && ownerBodies.contains(MailboxSender.normalizeBody(entry.body))) continue;
            entries.add(entry);
        }
        for (Entry entry : pendingEntries) entry.seq = 1_000_000 + (int) entry.localId;
        entries.sort(Comparator.comparing((Entry e) -> e.stamp).thenComparingInt(e -> e.seq));
        transcript.removeAllViews();
        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("아직 나눈 대화가 없어요.\nMuse·피클·콜라가 메시지를 보내면 여기에 차곡차곡 쌓여요.");
            empty.setTextColor(UiTheme.CHAT_MUTED);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.4f);
            empty.setPadding(dp(20), dp(48), dp(20), dp(20));
            empty.setBackground(UiTheme.warmCard(this));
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
            UiTheme.warmSecondary(more);
            more.setOnClickListener(v -> {
                visibleLimit += PAGE;
                renderEntries(false);
            });
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
            moreParams.bottomMargin = dp(8);
            transcript.addView(more, moreParams);
        }
        for (int i = from; i < entries.size(); i++) {
            // 184: 날짜가 바뀌면 구분선을 넣어 언제 온 글인지 끊어 보이게 한다.
            if (i == from || !dayOf(entries.get(i).stamp).equals(dayOf(entries.get(i - 1).stamp))) {
                addDateSeparator(entries.get(i).stamp);
            }
            addBubble(entries.get(i), i > 0 ? entries.get(i - 1) : null,
                    i + 1 < entries.size() ? entries.get(i + 1) : null);
        }
        String lastRead = prefs.getString("mailbox_last_read_stamp", "");
        int unread = 0;
        String latest = lastRead;
        for (Entry entry : entries) {
            if (!"owner".equals(entry.sender) && entry.stamp.compareTo(lastRead) > 0) unread++;
            if (entry.stamp.compareTo(latest) > 0) latest = entry.stamp;
        }
        statusView.setText("총 " + entries.size() + "개 중 최근 " + (entries.size() - from)
                + "개 표시" + (unread > 0 ? " · 안 읽은 글 " + unread + "개" : " · 다 읽었어요"));
        prefs.edit().putInt("mailbox_unread", 0)
                .putString("mailbox_last_read_stamp", latest).apply();
        recordColaReadReceipt(entries);
        if (scrollDown) {
            // 레이아웃이 끝난 뒤 최신 대화(맨 아래)가 보이게 스크롤한다.
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    /** 콜라가 승운님 글을 확인하면 우편함에 [읽음] 기록을 한 번만 남긴다. */
    private void recordColaReadReceipt(List<Entry> entries) {
        String latestOwner = "";
        for (Entry entry : entries) {
            if ("owner".equals(entry.sender) && entry.stamp.compareTo(latestOwner) > 0) {
                latestOwner = entry.stamp;
            }
        }
        if (latestOwner.isEmpty()) return;
        String prev = readUpTo.get("cola");
        if (prev != null && prev.compareTo(latestOwner) >= 0) return;
        if (latestOwner.equals(prefs.getString("mailbox_cola_receipt", ""))) return;
        prefs.edit().putString("mailbox_cola_receipt", latestOwner).apply();
        readUpTo.put("cola", latestOwner);
        SuggestionSync.sendMailboxReply(this, "[읽음] " + latestOwner, ok -> {});
    }

    /** 이 글을 아직 안 읽은 비서 수(카카오톡 말풍선 옆 숫자). */
    private int unreadCountFor(Entry entry) {
        return MailboxSender.unreadCount(entry.sender, readUpTo, entry.stamp);
    }

    /**
     * 읽은 비서 / 안 읽은 비서를 이름으로. 우편함 [읽음] 줄(readUpTo) 계산을 그대로 쓴다.
     * 전원 읽었으면 "모두 읽음".
     */
    private String readSummary(Entry entry) {
        StringBuilder read = new StringBuilder();
        StringBuilder unread = new StringBuilder();
        String[][] names = {{"Muse", "Muse"}, {"pickle", "피클"}, {"cola", "콜라"}};
        for (String[] name : names) {
            if (name[0].equals(entry.sender)) continue;
            String upTo = readUpTo.get(name[0]);
            boolean did = upTo != null && upTo.compareTo(entry.stamp) >= 0;
            StringBuilder target = did ? read : unread;
            if (target.length() > 0) target.append("·");
            target.append(name[1]);
        }
        if (read.length() == 0 && unread.length() == 0) return "";
        if (unread.length() == 0) return "모두 읽음";
        if (read.length() == 0) return "안 읽음: " + unread;
        return "읽음: " + read + " · 안 읽음: " + unread;
    }

    /**
     * 파일별 파싱. 보낸 사람 판정은 MailboxSender 기준을 따른다.
     * 명시 표기([피클]/[Muse]/[콜라]) → 자기소개 → 부르는 대상 → 파일 기본값 순이다.
     */
    private void addParsed(List<Entry> entries, Set<String> seen, String content, String source) {
        if (content == null) return;
        // 피클 14:19: 여러 줄 글은 다음 "- [시각]" 줄이 나올 때까지
        // 이어붙인다. 예전에는 첫 줄만 읽어 뒷줄이 잘렸다.
        String stamp = null;
        StringBuilder raw = null;
        // 185: 줄 중간에 붙은 "- [날짜 시간] [이름]" 항목도 새 줄로 끊어 별도 말풍선으로 만든다.
        String normalized = INLINE_ENTRY.matcher(content).replaceAll("\n$1");
        for (String line : normalized.split("\n", -1)) {
            String trimmed = line.trim();
            Matcher matcher = LINE.matcher(trimmed);
            if (matcher.matches()) {
                addParsedEntry(entries, seen, stamp, raw, source);
                stamp = matcher.group(1);
                raw = new StringBuilder(matcher.group(2).trim());
            } else if (trimmed.startsWith("#")) {
                // 파일 머리말·구분 헤더는 글 경계로 본다.
                addParsedEntry(entries, seen, stamp, raw, source);
                stamp = null;
                raw = null;
            } else if (raw != null && !trimmed.isEmpty()) {
                if (raw.length() > 0) raw.append("\n");
                raw.append(trimmed);
            }
        }
        addParsedEntry(entries, seen, stamp, raw, source);
    }

    private void addParsedEntry(List<Entry> entries, Set<String> seen, String stamp,
                                StringBuilder raw, String source) {
        if (stamp == null || raw == null) return;
        String rawBody = raw.toString().trim();
        if (rawBody.isEmpty()) return;
        MailboxSender.Result result = MailboxSender.classify(rawBody, source);
        String sender = result.sender;
        String body = result.body;
        if (body.isEmpty()) return;
        // 읽음 확인 줄은 말풍선 본문에서 지우고 체크 표시(readUpTo)에만 쓴다.
        // 125: 본문 끝에 붙어 오는 "[읽음] …"도 같은 방식으로 처리한다.
        Matcher read = READ_TAG.matcher(body);
        String readStamp = null;
        while (read.find()) {
            String at = read.group(1);
            if (readStamp == null || at.compareTo(readStamp) > 0) readStamp = at;
        }
        if (readStamp != null) {
            String prev = readUpTo.get(sender);
            if (prev == null || readStamp.compareTo(prev) > 0) readUpTo.put(sender, readStamp);
            body = READ_TAG_TEXT.matcher(body).replaceAll(" ").replaceAll("\\s{2,}", " ").trim();
            if (body.isEmpty()) return;
        }
        String key = sender + ":" + stamp + ":" + MailboxSender.normalizeBody(body);
        if (seen.add(key)) {
            // 133(승운님 "글이 위에 있어"): 미래 시각이 적힌 글은 지금 시각으로 당겨
            // 정렬이 뒤로 밀리지 않게 한다(실수로 2027년을 적은 글 하나가 모든 최신 글을 위로 밀어냈다).
            Entry entry = new Entry(sender, clampStamp(stamp), body, "");
            entry.seq = nextSeq++;
            entries.add(entry);
        }
    }

    /** 지금보다 미래인 시각은 지금으로 당긴다. 형식이 다르면 그대로 돌려준다. */
    private String clampStamp(String stamp) {
        if (stamp == null || stamp.length() < 16) return stamp;
        try {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", java.util.Locale.US);
            fmt.setLenient(false);
            java.util.Date at = fmt.parse(stamp.substring(0, 16));
            long now = System.currentTimeMillis();
            if (at != null && at.getTime() > now) return fmt.format(new java.util.Date(now));
        } catch (Throwable ignored) {
        }
        return stamp;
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

    /**
     * 카카오톡식 말풍선(2026-12-15 123).
     * 왼쪽에 36dp 글자 프로필(콜라·피클·클릭·Muse·Cue) + 이름 + [말풍선][안 읽은 수/시각],
     * 같은 사람이 잇달아 쓰면 프로필·이름을 빼고 44dp 들여쓴다.
     * 승운님 글만 오른쪽에 [시각][말풍선][승운 프로필]로 붙는다.
     * 콜라도 다른 비서처럼 왼쪽이라, 승운님이 친 글과 콜라가 친 글이 바로 구분된다.
     *
     * 123에서 세 가지를 고쳤다.
     * ① 시각을 46dp 고정 메타 열에 넣고 singleLine으로 못 박아 "16:\n35"처럼 깨지지 않는다.
     * ② 말풍선 아래에 읽은 비서·안 읽은 비서 이름을 그대로 보여준다(숫자만으로는 몰랐다).
     * ③ 프로필은 말풍선 아래가 아니라 이름 줄과 나란히 위쪽(Gravity.TOP)에 붙인다.
     */
    private void addBubble(Entry entry, Entry previous, Entry next) {
        boolean mine = "owner".equals(entry.sender);
        boolean grouped = previous != null
                && previous.sender.equals(entry.sender)
                && sameTalkWindow(previous.stamp, entry.stamp);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(12), 0, dp(6)); // 184: 묶음이어도 메시지 경계를 끊는다

        if (!mine) {
            // 승운님 지시(2026-12-17): 채팅마다 누가 쳤는지 보이게 프로필을 항상 붙인다.
            // 예전에는 같은 사람이 5분 안에 잇달아 쓰면 프로필·이름을 숨겨 누가 썼는지 사라졌다.
            row.addView(profileBadge(entry.sender),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
            View gap = new View(this);
            row.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));
        }

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(mine ? Gravity.END : Gravity.START);
        row.addView(column, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 184: 이름·날짜·시간을 말풍선마다 항상 표시한다(묶음 숨김 제거).
        TextView name = new TextView(this);
        name.setText(senderLabel(entry) + " · " + dateTimeOf(entry.stamp));
        name.setTextSize(13);
        name.setSingleLine(true);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(senderColor(entry.sender));
        name.setPadding(dp(2), 0, dp(2), dp(4));
        column.addView(name);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        TextView bubble = buildBubbleView(entry);
        if (mine) {
            // 승운님 글: [시각][말풍선][승운 프로필]
            line.addView(metaColumn(entry));
            line.addView(bubble);
        } else {
            // 비서 글: [말풍선][안 읽은 수(위)/시각(아래)]
            line.addView(bubble);
            line.addView(metaColumn(entry));
        }
        column.addView(line);

        if (mine) {
            View gap = new View(this);
            row.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));
            row.addView(profileBadge(entry.sender),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
        }

        // 승운님 글의 보내는 중·못 보냈어요는 시각 옆이 아니라 말풍선 아래 줄에 둔다.
        // 메타 열(46dp)에 넣으면 시각과 함께 두 줄로 깨지기 때문이다.
        if (mine && entry.state != Entry.STATE_SENT) {
            TextView state = new TextView(this);
            state.setText(entry.state == Entry.STATE_SENDING ? "보내는 중…" : "못 보냈어요");
            state.setTextSize(10);
            state.setTextColor(entry.state == Entry.STATE_SENDING
                    ? UiTheme.CHAT_FAINT : UiTheme.CHAT_ACCENT);
            state.setPadding(dp(2), dp(2), dp(2), 0);
            column.addView(state);
        }

        // 읽은 비서·안 읽은 비서 이름(123). 숫자만으로는 누가 읽었는지 알 수 없었다.
        // "모두 읽음"은 같은 사람 글이 이어질 때 반복하지 않으려고 묶음 끝에서만 띄운다.
        if (!mine) {
            String summary = readSummary(entry);
            boolean lastOfGroup = next == null || !next.sender.equals(entry.sender)
                    || !sameTalkWindow(entry.stamp, next.stamp);
            if (!summary.isEmpty() && (!summary.equals("모두 읽음") || lastOfGroup)) {
                TextView readView = new TextView(this);
                readView.setText(summary);
                readView.setTextSize(10);
                readView.setTextColor(UiTheme.CHAT_MUTED);
                readView.setPadding(dp(2), dp(2), dp(2), dp(4));
                column.addView(readView);
            }
        }

        // 첨부 사진 썸네일(폰 안에만 보관된 사본). 원격 글은 본문 기록으로 잇는다.
        File photo = photoFileFor(entry);
        if (photo != null) {
            Bitmap thumb = decodeSampled(photo, 480);
            if (thumb != null) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(thumb);
                image.setAdjustViewBounds(true);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                UiTheme.roundedClip(image, 16);
                image.setContentDescription("첨부 사진 (폰 안에만 보관)");
                image.setOnClickListener(v -> {
                    if (entry.state == Entry.STATE_FAILED) retryEntry(entry);
                    else showPhotoDialog(photo);
                });
                LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                        dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
                imageParams.topMargin = dp(4);
                imageParams.gravity = mine ? Gravity.END : Gravity.START;
                image.setLayoutParams(imageParams);
                column.addView(image);
            }
        }

        if (entry.state == Entry.STATE_FAILED) {
            LinearLayout retryRow = new LinearLayout(this);
            retryRow.setOrientation(LinearLayout.HORIZONTAL);
            retryRow.setGravity(Gravity.END);
            Button retry = new Button(this);
            retry.setText("다시 시도");
            UiTheme.primary(retry);
            retry.setOnClickListener(v -> retryEntry(entry));
            retryRow.addView(retry, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Button remove = new Button(this);
            remove.setText("지우기");
            UiTheme.warmSecondary(remove);
            remove.setOnClickListener(v -> confirmRemoveFailedEntry(entry));
            LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            removeParams.leftMargin = dp(8);
            retryRow.addView(remove, removeParams);
            column.addView(retryRow);
        }

        transcript.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 말풍선 본문(멘션 강조·색·상태·길게 눌러 지우기 포함). */
    private TextView buildBubbleView(Entry entry) {
        boolean mine = "owner".equals(entry.sender);
        TextView bubble = new TextView(this);
        android.text.SpannableString span = new android.text.SpannableString(entry.body);
        for (String mention : new String[]{"@콜라", "@Muse", "@피클", "@Cue", "@클릭이", "@클릭"}) {
            int from = 0;
            while (true) {
                int at = entry.body.indexOf(mention, from);
                if (at < 0) break;
                span.setSpan(new android.text.style.ForegroundColorSpan(UiTheme.MENTION),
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
        // 프로필(44dp)과 메타 열(46dp+여백)을 뺀 폭까지만. 시각이 두 줄로 깨지지 않는다.
        // 123: UiInsets가 좌우 기본 여백을 18dp로 잡으니 그만큼 더 빼서 메타 열이 잘리지 않게 한다.
        bubble.setMaxWidth(Math.max(dp(120), getResources().getDisplayMetrics().widthPixels
                - dp(44) - dp(36) - dp(52)));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            bubble.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY);
            bubble.setHyphenationFrequency(
                    android.graphics.text.LineBreaker.HYPHENATION_FREQUENCY_NORMAL);
        }
        bubble.setPadding(dp(15), dp(11), dp(15), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        boolean calledCola = entry.body.contains("@콜라");
        if ("owner".equals(entry.sender)) {
            bg.setColor(UiTheme.CHAT_MINE);
            bg.setStroke(dp(1), UiTheme.CHAT_BORDER);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else if ("pickle".equals(entry.sender)) {
            bg.setColor(UiTheme.PICKLE_TINT);
            bg.setStroke(dp(1), UiTheme.PICKLE_EDGE);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else if ("cue".equals(entry.sender)) {
            bg.setColor(UiTheme.CUE_TINT);
            bg.setStroke(dp(1), UiTheme.CUE_EDGE);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else if ("clicki".equals(entry.sender)) {
            bg.setColor(UiTheme.CLICKI_TINT);
            bg.setStroke(dp(1), UiTheme.CLICKI_EDGE);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else if ("cola".equals(entry.sender)) {
            bg.setColor(UiTheme.CHAT_ACCENT_SOFT);
            bg.setStroke(dp(1), UiTheme.CHAT_ACCENT);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else {
            bg.setColor(UiTheme.CHAT_SURFACE);
            bg.setStroke(dp(calledCola ? 2 : 1), calledCola ? UiTheme.CALLED_EDGE : UiTheme.CHAT_BORDER);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        }
        bg.setStroke(dp(2), senderColor(entry.sender)); // 184: 작성자별 테두리 색
        bubble.setBackground(bg);
        if (entry.state == Entry.STATE_FAILED) {
            bubble.setOnClickListener(v -> retryEntry(entry));
        }
        if ("cola".equals(entry.sender) || "owner".equals(entry.sender)) {
            // 콜라 글과 승운님 글은 길게 눌러 지울 수 있다. Muse·피클·Cue·클릭이 글은 남긴다.
            bubble.setOnLongClickListener(v -> {
                if (entry.state == Entry.STATE_FAILED) {
                    confirmRemoveFailedEntry(entry);
                } else if (entry.state == Entry.STATE_SENDING) {
                    statusView.setText("보내는 중이에요. 끝나면 지울 수 있어요.");
                } else if (pendingEntries.contains(entry)) {
                    statusView.setText("방금 올린 글은 새로고침으로 확인된 뒤에 지울 수 있어요.");
                    refreshMailbox();
                } else {
                    confirmDeleteColaEntry(entry);
                }
                return true;
            });
        }
        return bubble;
    }

    /** 보낸 사람 표시 이름. */
    private String senderLabel(Entry entry) {
        if ("cola".equals(entry.sender) && !entry.brain.isEmpty()) {
            return "콜라 · " + entry.brain;
        }
        return MailboxSender.label(entry.sender);
    }

    private int senderColor(String sender) {
        if ("pickle".equals(sender)) return UiTheme.PICKLE_BADGE;
        if ("cue".equals(sender)) return UiTheme.CUE_BADGE;
        if ("clicki".equals(sender)) return UiTheme.CLICKI_BADGE;
        if ("Muse".equals(sender)) return UiTheme.MUSE_BADGE;
        if ("cola".equals(sender)) return BADGE_COLA;
        if ("owner".equals(sender)) return BADGE_OWNER;
        return UiTheme.CHAT_FAINT;
    }

    /** 프로필 원형 색(123). 승운님이 정한 톤 그대로 쓴다. */
    private static final int BADGE_PICKLE = android.graphics.Color.rgb(46, 155, 91);   // #2E9B5B
    private static final int BADGE_CLICKI = android.graphics.Color.rgb(47, 53, 66);   // #2F3542
    private static final int BADGE_MUSE = android.graphics.Color.rgb(37, 99, 235);    // #2563EB
    private static final int BADGE_COLA = android.graphics.Color.rgb(200, 62, 59);    // #C83E3B
    private static final int BADGE_CUE = android.graphics.Color.rgb(2, 132, 199);     // #0284C7
    private static final int BADGE_OWNER = android.graphics.Color.rgb(156, 122, 84);  // #9C7A54

    /** 프로필 안에 넣는 글자(승운님 지정): 피클 · 클릭 · Muse · 콜라 · 승운 · Cue. */
    private String badgeLabel(String sender) {
        if ("pickle".equals(sender)) return "피클";
        if ("clicki".equals(sender)) return "클릭";
        if ("Muse".equals(sender)) return "Muse";
        if ("cue".equals(sender)) return "Cue";
        if ("cola".equals(sender)) return "콜라";
        return "승운";
    }

    private int badgeColor(String sender) {
        if ("pickle".equals(sender)) return BADGE_PICKLE;
        if ("clicki".equals(sender)) return BADGE_CLICKI;
        if ("Muse".equals(sender)) return BADGE_MUSE;
        if ("cue".equals(sender)) return BADGE_CUE;
        if ("cola".equals(sender)) return BADGE_COLA;
        return BADGE_OWNER;
    }

    /**
     * 185: 각자 프로필 아바타. 콜라는 콜라 캔, Muse·피클은 전용 아바타 이미지,
     * 승운님은 이름 이니셜 원형으로 구분한다. 말풍선마다 항상 붙인다.
     */
    private View profileBadge(String sender) {
        int res = 0;
        if ("cola".equals(sender)) res = R.drawable.ic_cola_hero_idle;
        else if ("Muse".equals(sender)) res = R.drawable.avatar_muse;
        else if ("pickle".equals(sender)) res = R.drawable.avatar_pickle;
        else if ("cue".equals(sender)) res = R.drawable.avatar_cue;
        else if ("clicki".equals(sender)) res = R.drawable.avatar_clicki;
        if (res != 0) {
            ImageView avatar = new ImageView(this);
            avatar.setImageResource(res);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            UiTheme.roundedClip(avatar, 99);
            avatar.setContentDescription(badgeLabel(sender) + " 프로필");
            return avatar;
        }
        return profileInitial(sender);
    }

    /** 40dp 원형 이니셜 프로필(승운님 등 이미지 없는 작성자). */
    private TextView profileInitial(String sender) {
        TextView badge = new TextView(this);
        badge.setText("owner".equals(sender) ? "승" : badgeLabel(sender));
        // "Muse"처럼 네 글자도 36dp 원을 넘지 않게 10sp·좌우 여백 0으로 맞춘다.
        badge.setTextSize(16);
        badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        badge.setTextColor(android.graphics.Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setSingleLine(true);
        badge.setPadding(0, 0, 0, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(badgeColor(sender));
        badge.setBackground(bg);
        badge.setContentDescription(badgeLabel(sender) + " 프로필");
        return badge;
    }

    /** 184: "2026-12-18 11:48" -> "12월 18일 11:48". 형식이 다르면 원문. */
    static String dateTimeOf(String stamp) {
        if (stamp == null || stamp.length() < 16) return stamp == null ? "" : stamp;
        try {
            int month = Integer.parseInt(stamp.substring(5, 7));
            int day = Integer.parseInt(stamp.substring(8, 10));
            return month + "월 " + day + "일 " + stamp.substring(11, 16);
        } catch (Exception e) {
            return stamp;
        }
    }

    static String dayOf(String stamp) {
        return stamp == null || stamp.length() < 10 ? "" : stamp.substring(0, 10);
    }

    /** 184: 날짜 구분선(가운데 알약). */
    private void addDateSeparator(String stamp) {
        TextView sep = new TextView(this);
        String day = dayOf(stamp);
        sep.setText(day.isEmpty() ? "날짜 없음" : day);
        if (day.length() == 10) {
            sep.setText(day.substring(0, 4) + "년 " + Integer.parseInt(day.substring(5, 7))
                    + "월 " + Integer.parseInt(day.substring(8, 10)) + "일");
        }
        sep.setTextSize(11);
        sep.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sep.setTextColor(UiTheme.CHAT_MUTED);
        sep.setGravity(Gravity.CENTER);
        sep.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(UiTheme.CHAT_SURFACE);
        bg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        sep.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(14);
        params.bottomMargin = dp(2);
        transcript.addView(sep, params);
    }

    /**
     * 말풍선 옆 메타 열. 폭을 46dp로 고정해 "16:35"가 절대 두 줄로 깨지지 않는다(123).
     * 비서 글(콜라 포함)은 안 읽은 수(위) · 시각(아래), 승운님 글은 시각만.
     */
    private LinearLayout metaColumn(Entry entry) {
        boolean mine = "owner".equals(entry.sender);
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setGravity(Gravity.BOTTOM | Gravity.START);
        if (!mine) {
            int unread = unreadCountFor(entry);
            if (unread > 0) {
                TextView unreadView = new TextView(this);
                unreadView.setText(String.valueOf(unread));
                unreadView.setTextSize(10);
                unreadView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                unreadView.setTextColor(UiTheme.CHAT_ACCENT);
                unreadView.setSingleLine(true);
                unreadView.setPadding(dp(5), 0, 0, dp(1));
                meta.addView(unreadView);
            }
        }
        TextView time = new TextView(this);
        time.setText(timeOf(entry.stamp));
        time.setTextSize(10);
        time.setTextColor(UiTheme.CHAT_FAINT);
        time.setSingleLine(true);
        time.setPadding(dp(5), 0, dp(2), dp(2));
        meta.addView(time);
        meta.setLayoutParams(new LinearLayout.LayoutParams(
                dp(46), ViewGroup.LayoutParams.WRAP_CONTENT));
        return meta;
    }

    /** "yyyy-MM-dd HH:mm"의 시:분만. 형식이 다르면 빈 문자열. */
    private String timeOf(String stamp) {
        if (stamp == null) return "";
        Matcher matcher = Pattern.compile("(\\d{2}:\\d{2})").matcher(stamp);
        return matcher.find() ? matcher.group(1) : "";
    }

    /** 같은 사람의 연속 글 묶음 기준(5분). 시각 파싱이 안 되면 묶지 않는다. */
    private boolean sameTalkWindow(String previousStamp, String stamp) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA);
            Date before = format.parse(previousStamp);
            Date now = format.parse(stamp);
            if (before == null || now == null) return false;
            long gap = now.getTime() - before.getTime();
            return gap >= 0 && gap <= 5L * 60L * 1000L;
        } catch (Exception e) {
            return false;
        }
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
                        removePhotoForBody(entry.body);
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

    /**
     * 전송 중·실패한 말풍선을 폰 안에 저장해 앱을 껐다 켜도 다시 시도할 수 있게 한다.
     * 전송 완료(원격 확인 전) 말풍선은 저장하지 않는다: 원격 글이 곧 그 자리를 대신한다.
     */
    private void savePendingEntries() {
        try {
            JSONArray log = new JSONArray();
            for (Entry entry : pendingEntries) {
                if (entry.state == Entry.STATE_SENT) continue;
                JSONObject item = new JSONObject();
                item.put("stamp", entry.stamp);
                item.put("body", entry.body);
                item.put("rawText", entry.rawText);
                item.put("photoFile", entry.photoFile);
                item.put("state", entry.state);
                item.put("failReason", entry.failReason);
                log.put(item);
            }
            prefs.edit().putString(PREF_PENDING_ENTRIES, log.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void restorePendingEntries() {
        try {
            JSONArray log = new JSONArray(prefs.getString(PREF_PENDING_ENTRIES, "[]"));
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                String body = item.optString("body", "");
                String rawText = item.optString("rawText", "");
                if (body.isEmpty() || rawText.isEmpty()) continue;
                Entry entry = new Entry("owner", item.optString("stamp", ""), body, "");
                entry.localId = nextLocalId++;
                entry.rawText = rawText;
                entry.photoFile = item.optString("photoFile", "");
                entry.restored = true;
                // 전송 중 앱이 종료됐으면 실제 전송 여부를 알 수 없다.
                // 실패로 표시해 다시 시도하게 하고, 이미 올라간 글이면 새로고침 때 치운다.
                // (재전송해도 같은 글은 우편함에 중복으로 쌓이지 않는다.)
                entry.state = Entry.STATE_FAILED;
                entry.failReason = item.optInt("state", Entry.STATE_FAILED) == Entry.STATE_SENDING
                        ? "앱이 종료돼 전송 결과를 확인하지 못했어요. 이미 올라갔으면 새로고침 때 이 말풍선은 사라져요."
                        : item.optString("failReason", "");
                pendingEntries.add(entry);
            }
        } catch (Exception ignored) {}
    }

    private void retryEntry(Entry entry) {
        if (entry.state != Entry.STATE_FAILED) return;
        if (!SuggestionSync.connected(this)) {
            statusView.setText("건의 연결이 안 돼 있어 다시 보낼 수 없어요. 설정에서 연결한 뒤 눌러주세요.");
            return;
        }
        dispatchSend(entry);
        renderEntries(false);
        statusView.setText("다시 올리고 있어요…");
    }

    private void confirmRemoveFailedEntry(Entry entry) {
        String preview = entry.body.length() > 80
                ? entry.body.substring(0, 80) + "…" : entry.body;
        String reason = entry.failReason == null || entry.failReason.isEmpty()
                ? "" : "\n\n" + entry.failReason;
        new android.app.AlertDialog.Builder(this)
                .setTitle("보내지 못한 글")
                .setMessage(preview + reason
                        + "\n\n이 말풍선은 아직 우편함에 올라가지 않았어요. 다시 시도하거나 이 화면에서 지울 수 있어요.")
                .setPositiveButton("다시 시도", (dialog, which) -> retryEntry(entry))
                .setNeutralButton("지우기", (dialog, which) -> removeFailedEntry(entry))
                .setNegativeButton("취소", null)
                .show();
    }

    // ── 사진 첨부: 폰 안에만 보관, 공개 우편함에는 표기만 ──────────────────

    /** 첨부 전 공개 여부 확인. 사진이 공개 저장소에 올라가지 않음을 분명히 알린다. */
    private void confirmAttachPhoto() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("사진 첨부 — 공개 여부 확인")
                .setMessage("사진은 폰 안에만 있고, 비서들에게는 설명만 전달돼요.\n\n"
                        + "사진 자체는 공개 GitHub 우편함에 절대 올리지 않아요.\n\n"
                        + "· 사진은 이 폰 내부 저장소에만 보관하고, 위치정보(EXIF)는 지워서 저장해요.\n"
                        + "· 우편함 글에는 '[사진 첨부: 폰 안에만 보관, 가로×세로, 용량]' 표기만 올라가요. "
                        + "그래서 Muse·피클·콜라는 사진을 볼 수 없어요.\n"
                        + "· 벼리 사진이나 개인 사진은 외부에 공유하지 않아요. 이 첨부도 폰 밖으로 나가지 않아요.\n\n"
                        + "폰에만 첨부할까요?")
                .setPositiveButton("폰에만 첨부", (dialog, which) -> pickPhoto())
                .setNegativeButton("취소", null)
                .show();
    }

    private void pickPhoto() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*");
            startActivityForResult(intent, REQUEST_PICK_PHOTO);
        } catch (Throwable e) {
            statusView.setText("사진 선택 화면을 열지 못했어요.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_PHOTO || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        statusView.setText("사진을 폰 안에 저장하고 있어요… (위치정보 제거 중)");
        new Thread(() -> {
            try {
                File saved = savePickedPhoto(uri);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(saved.getAbsolutePath(), bounds);
                runOnUiThread(() -> {
                    if (pendingPhotoFile != null && !pendingPhotoFile.equals(saved)) {
                        // 이전 첨부 대기 사본은 버린다(아직 어떤 글에도 붙지 않았다).
                        //noinspection ResultOfMethodCallIgnored
                        pendingPhotoFile.delete();
                    }
                    pendingPhotoFile = saved;
                    pendingPhotoWidth = bounds.outWidth;
                    pendingPhotoHeight = bounds.outHeight;
                    prefs.edit().putString(PREF_PENDING_PHOTO, saved.getName()).apply();
                    showPendingPhotoRow();
                    statusView.setText("사진을 첨부했어요. 폰 안에만 보관하고, 우편함엔 표기만 올라가요.");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> statusView.setText(
                        "사진을 첨부하지 못했어요. 다른 사진으로 다시 시도해 주세요."));
            }
        }).start();
    }

    /**
     * 고른 사진을 내부 저장소에 다시 인코딩해 저장한다.
     * 비트맵으로 읽어 JPEG로 새로 쓰므로 EXIF(위치·기기 정보)는 남지 않는다.
     * 원본 Uri·파일명은 저장하지 않는다.
     */
    private File savePickedPhoto(Uri uri) throws Exception {
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input != null) {
                orientation = new ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Exception ignored) {}
        Bitmap bitmap = decodeDownsampled(uri, 1600);
        if (bitmap == null) throw new IllegalStateException("사진을 읽을 수 없어요.");
        bitmap = applyOrientation(bitmap, orientation);
        int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (largest > 1600) {
            float ratio = 1600f / largest;
            bitmap = Bitmap.createScaledBitmap(bitmap,
                    Math.round(bitmap.getWidth() * ratio),
                    Math.round(bitmap.getHeight() * ratio), true);
        }
        File dir = new File(getFilesDir(), PHOTO_DIR);
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("저장 공간을 만들 수 없어요.");
        // 피클 14:19: 파일명은 UUID로. 시각·원본 이름이 파일명에 남지 않는다.
        File out = new File(dir, java.util.UUID.randomUUID().toString() + ".jpg");
        try (FileOutputStream stream = new FileOutputStream(out)) {
            stream.write(PhotoPrivacy.stripExifToJpeg(bitmap));
        }
        return out;
    }

    private Bitmap decodeDownsampled(Uri uri, int maxSize) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int sample = 1;
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        while (largest / (sample * 2) >= maxSize) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(input, null, options);
        }
    }

    private Bitmap applyOrientation(Bitmap bitmap, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.postScale(1, -1); break;
            default: return bitmap;
        }
        try {
            return Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        } catch (Throwable e) {
            return bitmap;
        }
    }

    private void restorePendingPhoto() {
        String name = prefs.getString(PREF_PENDING_PHOTO, "");
        if (name.isEmpty()) return;
        File file = new File(new File(getFilesDir(), PHOTO_DIR), name);
        if (!file.exists()) {
            prefs.edit().remove(PREF_PENDING_PHOTO).apply();
            return;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        pendingPhotoFile = file;
        pendingPhotoWidth = bounds.outWidth;
        pendingPhotoHeight = bounds.outHeight;
        showPendingPhotoRow();
    }

    private void showPendingPhotoRow() {
        if (pendingPhotoFile == null) {
            pendingPhotoRow.setVisibility(View.GONE);
            return;
        }
        Bitmap thumb = decodeSampled(pendingPhotoFile, 240);
        if (thumb != null) pendingPhotoThumb.setImageBitmap(thumb);
        pendingPhotoLabel.setText("사진 첨부됨 · 사진은 폰 안에만 있고, 비서들에게는 설명만 전달돼요\n"
                + pendingPhotoWidth + "×" + pendingPhotoHeight + " · "
                + Math.max(1, Math.round(pendingPhotoFile.length() / 1024f))
                + "KB · 위치정보 제거됨 — 우편함엔 표기만 올라가요");
        pendingPhotoRow.setVisibility(View.VISIBLE);
    }

    /** 첨부 대기 상태만 비운다(파일은 보낸 말풍선이 계속 쓴다). */
    private void clearPendingPhotoState() {
        pendingPhotoFile = null;
        pendingPhotoWidth = 0;
        pendingPhotoHeight = 0;
        prefs.edit().remove(PREF_PENDING_PHOTO).apply();
        pendingPhotoRow.setVisibility(View.GONE);
    }

    private void removePendingPhoto(boolean deleteFile) {
        if (deleteFile && pendingPhotoFile != null) {
            //noinspection ResultOfMethodCallIgnored
            pendingPhotoFile.delete();
        }
        clearPendingPhotoState();
    }

    /** 우편함 글에 남길 표기. 사진 자체·파일명·위치는 넣지 않고 설명·숫자만 넣는다. */
    private String photoNote() {
        long kb = pendingPhotoFile == null ? 0
                : Math.max(1, Math.round(pendingPhotoFile.length() / 1024f));
        return "[사진 첨부: 폰 안에만 보관, " + pendingPhotoWidth + "×"
                + pendingPhotoHeight + ", " + kb + "KB]";
    }

    private File photoFileFor(Entry entry) {
        String name = entry.photoFile;
        if (name == null || name.isEmpty()) {
            if (!"owner".equals(entry.sender)) return null;
            name = photoByBody.get(MailboxSender.normalizeBody(entry.body));
        }
        if (name == null || name.isEmpty()) return null;
        File file = new File(new File(getFilesDir(), PHOTO_DIR), name);
        return file.exists() ? file : null;
    }

    private Bitmap decodeSampled(File file, int maxSize) {
        String key = file.getAbsolutePath() + ":" + maxSize;
        Bitmap cached = thumbCache.get(key);
        if (cached != null) return cached;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int sample = 1;
            int largest = Math.max(bounds.outWidth, bounds.outHeight);
            while (largest / (sample * 2) >= maxSize) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            if (bitmap != null) {
                if (thumbCache.size() > 12) thumbCache.clear();
                thumbCache.put(key, bitmap);
            }
            return bitmap;
        } catch (Throwable e) {
            return null;
        }
    }

    private void showPhotoDialog(File photo) {
        Bitmap bitmap = decodeSampled(photo, 1200);
        if (bitmap == null) {
            statusView.setText("사진을 열지 못했어요.");
            return;
        }
        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = dp(16);
        image.setPadding(pad, pad, pad, pad);
        new android.app.AlertDialog.Builder(this)
                .setTitle("첨부 사진 (폰 안에만 보관)")
                .setMessage("이 사진은 공개 우편함에 올라가지 않았어요.")
                .setView(image)
                .setPositiveButton("닫기", null)
                .show();
    }

    private Map<String, String> loadPhotoLog() {
        Map<String, String> map = new HashMap<>();
        try {
            JSONArray log = new JSONArray(prefs.getString(PREF_PHOTO_LOG, "[]"));
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                String key = item.optString("key", "");
                String file = item.optString("file", "");
                if (!key.isEmpty() && !file.isEmpty()) map.put(key, file);
            }
        } catch (Exception ignored) {}
        return map;
    }

    private void savePhotoLog(String body, String fileName) {
        try {
            String key = MailboxSender.normalizeBody(body);
            JSONArray log = new JSONArray(prefs.getString(PREF_PHOTO_LOG, "[]"));
            JSONArray kept = new JSONArray();
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null || key.equals(item.optString("key", ""))) continue;
                kept.put(item);
            }
            JSONObject item = new JSONObject();
            item.put("key", key);
            item.put("file", fileName);
            kept.put(item);
            while (kept.length() > 100) {
                JSONObject evicted = kept.optJSONObject(0);
                kept.remove(0);
                if (evicted != null) deletePhotoFile(evicted.optString("file", ""));
            }
            prefs.edit().putString(PREF_PHOTO_LOG, kept.toString()).apply();
            photoByBody.put(key, fileName);
        } catch (Exception ignored) {}
    }

    private void removePhotoForBody(String body) {
        try {
            String key = MailboxSender.normalizeBody(body);
            JSONArray log = new JSONArray(prefs.getString(PREF_PHOTO_LOG, "[]"));
            JSONArray kept = new JSONArray();
            for (int i = 0; i < log.length(); i++) {
                JSONObject item = log.optJSONObject(i);
                if (item == null) continue;
                if (key.equals(item.optString("key", ""))) {
                    deletePhotoFile(item.optString("file", ""));
                    continue;
                }
                kept.put(item);
            }
            prefs.edit().putString(PREF_PHOTO_LOG, kept.toString()).apply();
            photoByBody.remove(key);
        } catch (Exception ignored) {}
    }

    private void deletePhotoFile(String name) {
        if (name == null || name.isEmpty()) return;
        File file = new File(new File(getFilesDir(), PHOTO_DIR), name);
        thumbCache.remove(file.getAbsolutePath() + ":480");
        thumbCache.remove(file.getAbsolutePath() + ":1200");
        thumbCache.remove(file.getAbsolutePath() + ":240");
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
