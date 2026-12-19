package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 193: 기존 공개 우편함을 대체한 GPT·Muse 개발 협업 화면.
 * 비공개 cola-agent-dev의 실제 이슈·PR·댓글·리뷰를 시간순으로 보여주고,
 * 화면이 열려 있는 동안 30초마다 ETag 조건부 요청으로 새 글을 확인한다.
 * 작업 진행·리뷰·자동 검토 상태는 상단 카드에 함께 표시한다.
 */
public final class MailboxActivity extends Activity {
    private static final long POLL_MS = 30_000L;
    private static final int PAGE = 80;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView statusView;
    private TextView workTitle;
    private TextView workStatusView;
    private LinearLayout agentStatusBox;
    private Button workToggleButton;
    private Button connectButton;
    private EditText ownerInput;
    private Button ownerSend;
    private Button workStartButton;
    private boolean startingWork;
    // 206: 요청 댓글 ID를 보관한다. 앱 재시작 후에도 접수·대기 상태가 이어지고,
    // 서버 스냅샷이 옛 캐시라 요청이 안 보여도 로컬 표시가 사라지지 않는다.
    private long localWorkRequestId;
    private long localWorkRequestAt;
    private int localWorkRequestIssue;
    private String pendingWorkRequestKey = "";
    private String pendingWorkRequestDigest = "";
    private static final String WORK_PREFS = "owner";
    private static final String WORK_ID_KEY = "dev_work_request_id";
    private static final String WORK_AT_KEY = "dev_work_request_at";
    private static final String WORK_ISSUE_KEY = "dev_work_request_issue";
    private static final String WORK_KEY_KEY = "dev_work_request_key";
    private static final String WORK_DIGEST_KEY = "dev_work_request_digest";
    // 206: 요청대기가 2시간을 넘기면 다시 요청할 수 있게 버튼만 풀어준다.
    private static final long WORK_BUTTON_HOLD_MS = 2L * 60L * 60L * 1000L;
    private final Runnable fastRefresh = () -> refresh(false);
    // 206: 60초 이후 미응답 경과가 화면에서 실제로 늘어나게 15초마다 한 줄만 갱신한다.
    private final Runnable elapsedTick = new Runnable() {
        @Override public void run() {
            updateWorkStatus();
            handler.postDelayed(this, 15_000L);
        }
    };
    private DevCollabSync.Snapshot snapshot;
    private boolean refreshing;
    private boolean firstRender = true;
    // 202: 기본 접힘은 한 줄 요약+버튼만. 상태·안내문·작업 목록은 펼칠 때만 보인다.
    // 201 실기기에서 접힌 상태에도 상태 3줄과 안내문이 남아 톡이 가려졌다.
    private boolean workExpanded;
    private int visibleLimit = PAGE;
    private String lastError = "";

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refresh(false);
            handler.postDelayed(this, POLL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        loadLocalWorkRequest();
        snapshot = DevCollabSync.loadCached(this);
        render(true);
        if (getIntent() != null && getIntent().getBooleanExtra("open_dev_connect", false)) {
            showConnectDialog();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(poll);
        handler.removeCallbacks(elapsedTick);
        refresh(false);
        handler.postDelayed(poll, POLL_MS);
        handler.postDelayed(elapsedTick, 15_000L);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(poll);
        handler.removeCallbacks(fastRefresh);
        handler.removeCallbacks(elapsedTick);
        super.onPause();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.CHAT_BG);
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        root.setPadding(dp(14), dp(8), dp(14), dp(8));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView titleIcon = new ImageView(this);
        titleIcon.setImageResource(R.drawable.ic_cola_hero_idle);
        titleIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        UiTheme.roundedClip(titleIcon, 99);
        titleRow.addView(titleIcon, new LinearLayout.LayoutParams(dp(28), dp(28)));

        TextView title = new TextView(this);
        title.setText("GPT·Muse 협업");
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(UiTheme.CHAT_TEXT);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(8);
        titleRow.addView(title, titleParams);

        connectButton = new Button(this);
        connectButton.setText(DevCollabSync.connected(this) ? "연결 바꾸기" : "연결하기");
        styleCollabButton(connectButton, 13);
        connectButton.setOnClickListener(v -> showConnectDialog());
        titleRow.addView(connectButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        root.addView(titleRow);

        TextView subtitle = new TextView(this);
        subtitle.setText("비공개 개발 저장소의 실제 대화 · 30초마다 새 글 확인");
        subtitle.setTextSize(12);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitle.setTextColor(UiTheme.CHAT_MUTED);
        subtitle.setPadding(0, dp(2), 0, dp(6));
        root.addView(subtitle);

        // 196: '접기/자세히'가 글자만이라 버튼으로 안 보인다는 실기기 피드백.
        // 작업 카드 헤더에 테두리·배경 있는 실제 Button을 따로 표기한다.
        LinearLayout workCard = new LinearLayout(this);
        workCard.setOrientation(LinearLayout.VERTICAL);
        workCard.setPadding(dp(12), dp(6), dp(12), dp(6));
        workCard.setBackground(UiTheme.warmCard(this));

        LinearLayout workHeader = new LinearLayout(this);
        workHeader.setOrientation(LinearLayout.HORIZONTAL);
        workHeader.setGravity(Gravity.CENTER_VERTICAL);
        workTitle = new TextView(this);
        workTitle.setText("작업 진행");
        workTitle.setTextSize(13);
        workTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        workTitle.setTextColor(UiTheme.CHAT_TEXT);
        workTitle.setSingleLine(true);
        workTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        workTitle.setIncludeFontPadding(false);
        // 202: 큰 글꼴에서도 한 줄 요약이 버튼을 밀어내거나 잘리지 않게 자동 축소한다.
        workTitle.setAutoSizeTextTypeUniformWithConfiguration(
                9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        workHeader.addView(workTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        workToggleButton = new Button(this);
        workToggleButton.setText("자세히 보기 ▾");
        styleWorkToggleButton(workToggleButton);
        workToggleButton.setContentDescription("작업 진행 자세히 보기");
        workToggleButton.setOnClickListener(v -> {
            workExpanded = !workExpanded;
            updateWorkStatus();
        });
        workHeader.addView(workToggleButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        workCard.addView(workHeader);

        // GPT·Muse·Pepsi 업무 상태: 색상만으로 구분하지 않게 아이콘+한글 상태명을
        // 함께 표시한다. 증거가 없으면 상태 미확인으로 정직하게 보인다.
        agentStatusBox = new LinearLayout(this);
        agentStatusBox.setOrientation(LinearLayout.VERTICAL);
        agentStatusBox.setPadding(0, dp(6), 0, dp(2));
        agentStatusBox.setVisibility(View.GONE);
        workCard.addView(agentStatusBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        workStatusView = new TextView(this);
        workStatusView.setTextSize(13);
        workStatusView.setTextColor(UiTheme.CHAT_TEXT);
        workStatusView.setLineSpacing(0, 1.35f);
        workStatusView.setPadding(0, dp(4), 0, 0);
        workStatusView.setVisibility(View.GONE);
        workCard.addView(workStatusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(workCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, dp(6), 0, 0);
        // 204: 업무 시작 버튼. 누르면 실제 요청이 이슈에 전송·기록된다.
        // 접힌 한 줄 요약은 그대로 두고 같은 높이 행에 넣어 톡을 더 가리지 않는다.
        workStartButton = new Button(this);
        workStartButton.setText("업무 시작");
        UiTheme.primary(workStartButton);
        workStartButton.setTextSize(14);
        workStartButton.setSingleLine(true);
        workStartButton.setAllCaps(false);
        workStartButton.setGravity(Gravity.CENTER);
        workStartButton.setIncludeFontPadding(false);
        workStartButton.setPadding(dp(6), 0, dp(6), 0);
        workStartButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        workStartButton.setAutoSizeTextTypeUniformWithConfiguration(
                9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        workStartButton.setMinHeight(dp(48));
        workStartButton.setContentDescription("업무 시작 요청 보내기");
        workStartButton.setOnClickListener(v -> startWork());
        actionRow.addView(workStartButton, new LinearLayout.LayoutParams(0, dp(48), 1.1f));
        Button refresh = new Button(this);
        refresh.setText("지금 확인하기");
        styleCollabButton(refresh, 14);
        refresh.setOnClickListener(v -> refresh(true));
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        refreshParams.leftMargin = dp(8);
        actionRow.addView(refresh, refreshParams);
        Button openGithub = new Button(this);
        openGithub.setText("GitHub에서 열기");
        styleCollabButton(openGithub, 14);
        openGithub.setOnClickListener(v -> openUrl(
                "https://github.com/woon-cloud/cola-agent-dev/issues"));
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        openParams.leftMargin = dp(8);
        actionRow.addView(openGithub, openParams);
        root.addView(actionRow);

        statusView = new TextView(this);
        statusView.setTextColor(UiTheme.CHAT_FAINT);
        statusView.setTextSize(12);
        statusView.setLineSpacing(0, 1.3f);
        statusView.setPadding(0, dp(5), 0, dp(2));
        statusView.setSingleLine(true);
        statusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(statusView);

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        transcript = new LinearLayout(this);
        transcript.setOrientation(LinearLayout.VERTICAL);
        transcript.setPadding(0, dp(10), 0, dp(24));
        scroll.addView(transcript);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 194: 경고 한 줄은 입력칸 위 공간을 차지해 뺐다. 민감정보는 전송 전에 차단한다.
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.BOTTOM);
        inputRow.setPadding(0, dp(7), 0, 0);
        ownerInput = new EditText(this);
        ownerInput.setHint("GPT·Muse에게 요청하기");
        ownerInput.setTextSize(15);
        ownerInput.setSingleLine(false);
        ownerInput.setMaxLines(3);
        ownerInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(4000)});
        UiTheme.warmInput(ownerInput);
        ownerInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        inputRow.addView(ownerInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ownerSend = new Button(this);
        ownerSend.setText("보내기");
        UiTheme.primary(ownerSend);
        ownerSend.setTextSize(14);
        ownerSend.setSingleLine(true);
        ownerSend.setAllCaps(false);
        ownerSend.setGravity(Gravity.CENTER);
        ownerSend.setIncludeFontPadding(false);
        ownerSend.setPadding(dp(10), 0, dp(10), 0);
        ownerSend.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ownerSend.setAutoSizeTextTypeUniformWithConfiguration(
                9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        ownerSend.setMinHeight(dp(52));
        ownerSend.setOnClickListener(v -> sendOwnerMessage());
        ownerSend.setMinWidth(dp(78));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(52));
        sendParams.leftMargin = dp(8);
        inputRow.addView(ownerSend, sendParams);
        root.addView(inputRow);

        UiInsets.apply(root, 18, 24, 18, 12);
        setContentView(root);
    }

    // 195: warmSecondary의 위아래 패딩(12dp씩)이 고정 높이 버튼에서 글자를 잘라
    // 패딩을 없애고 높이를 48dp로 확보해 글자가 온전히 보이게 한다.
    private void styleCollabButton(Button button, float textSp) {
        UiTheme.warmSecondary(button);
        button.setTextSize(textSp);
        button.setSingleLine(true);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // 197: 큰 글꼴·좁은 화면에서 글자가 잘리지 않게 자동 축소(최소 9sp, 그래도 넘치면 말줄임).
        button.setAutoSizeTextTypeUniformWithConfiguration(
                9, (int) textSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setMinHeight(dp(48));
    }

    // 196: 카드 바탕과 구분되는 알약 버튼(진한 표면 + 강조 테두리·글자)으로 표기한다.
    private void styleWorkToggleButton(Button button) {
        styleCollabButton(button, 13);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setTextColor(UiTheme.CHAT_ACCENT);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(UiTheme.CHAT_SURFACE_2);
        bg.setStroke(dp(1), UiTheme.CHAT_ACCENT);
        button.setBackground(bg);
        button.setMinWidth(dp(112));
        button.setMinHeight(dp(44));
    }

    private void showConnectDialog() {
        EditText input = new EditText(this);
        input.setHint("cola-agent-dev 전용 토큰 붙여넣기");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        UiTheme.warmInput(input);
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        new AlertDialog.Builder(this)
                .setTitle("개발 협업 연결하기")
                .setMessage("GitHub에서 cola-agent-dev 저장소만 선택한 전용 토큰을 넣어주세요.\n\n"
                        + "필요 권한: Issues·Pull requests 읽기/쓰기, Actions 읽기\n"
                        + "기존 cola-agent 토큰은 바꾸지 않아요. 토큰은 이 휴대폰 안에만 저장되고 화면에 다시 보이지 않아요.")
                .setView(input)
                .setPositiveButton("연결", (dialog, which) -> {
                    String value = input.getText() == null ? "" : input.getText().toString().trim();
                    if (value.isEmpty()) {
                        statusView.setText("토큰을 먼저 넣어주세요.");
                        return;
                    }
                    DevCollabSync.saveToken(this, value);
                    connectButton.setText("연결 바꾸기");
                    statusView.setText("연결을 확인하고 있어요…");
                    refresh(true);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void refresh(boolean manual) {
        if (refreshing) return;
        refreshing = true;
        if (manual || snapshot == null) statusView.setText("GitHub 협업 대화를 확인하고 있어요…");
        DevCollabSync.fetch(this, (next, error) -> runOnUiThread(() -> {
            refreshing = false;
            lastError = error == null ? "" : error;
            if (next != null) {
                boolean changed = snapshot == null
                        || !next.latestActivityAt.equals(snapshot.latestActivityAt)
                        || next.entries.size() != snapshot.entries.size();
                boolean nearBottom = isNearBottom();
                snapshot = next;
                // 206: 보관한 요청 ID가 GPT·Muse 모두의 명시 기록으로 풀렸을
                // 때만 로컬 보관을 지운다. 무관한 새 글·옛 캐시로는 안 지운다.
                if (localWorkRequestId > 0) {
                    AgentWorkStatus.RequestGroup group =
                            next.requestGroupForId(localWorkRequestId);
                    if (group != null && !group.pending()) clearLocalWorkRequest();
                }
                render(firstRender || (changed && nearBottom));
            } else {
                render(firstRender);
            }
            firstRender = false;
        }));
    }

    private boolean isNearBottom() {
        if (scroll == null || scroll.getChildCount() == 0) return true;
        View child = scroll.getChildAt(0);
        return scroll.getScrollY() + scroll.getHeight() >= child.getHeight() - dp(220);
    }

    private void render(boolean scrollDown) {
        transcript.removeAllViews();
        connectButton.setText(DevCollabSync.connected(this) ? "연결 바꾸기" : "연결하기");
        if (snapshot == null || snapshot.entries.isEmpty()) {
            updateWorkStatus();
            TextView empty = new TextView(this);
            empty.setText(DevCollabSync.connected(this)
                    ? "아직 표시할 협업 대화가 없어요.\n새 글이 올라오면 자동으로 여기에 나타나요."
                    : "먼저 오른쪽 위 연결하기를 눌러\ncola-agent-dev 전용 토큰을 넣어주세요.");
            empty.setTextColor(UiTheme.CHAT_MUTED);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.4f);
            empty.setPadding(dp(20), dp(42), dp(20), dp(42));
            empty.setBackground(UiTheme.warmCard(this));
            transcript.addView(empty);
            statusView.setText(lastError.isEmpty()
                    ? "기존 우편함 대신 이 화면에서 확인해요." : lastError);
            return;
        }

        updateWorkStatus();
        List<DevCollabSync.Entry> entries = new ArrayList<>(snapshot.entries);
        int from = Math.max(0, entries.size() - visibleLimit);
        if (from > 0) {
            Button more = new Button(this);
            more.setText("이전 대화 " + from + "개 더 보기");
            styleCollabButton(more, 14);
            more.setOnClickListener(v -> {
                visibleLimit += PAGE;
                render(false);
            });
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            moreParams.bottomMargin = dp(6);
            transcript.addView(more, moreParams);
        }
        String previousDay = "";
        for (int i = from; i < entries.size(); i++) {
            DevCollabSync.Entry entry = entries.get(i);
            String day = DevCollabSync.dayKst(entry.createdAt);
            if (!day.equals(previousDay)) {
                addDateSeparator(day);
                previousDay = day;
            }
            addBubble(entry);
        }
        String checked = snapshot.fetchedAt.isEmpty() ? ""
                : " · 마지막 확인 " + DevCollabSync.formatKst(snapshot.fetchedAt);
        statusView.setText("총 " + entries.size() + "개 중 최근 " + (entries.size() - from)
                + "개 표시" + checked
                + (snapshot.fromCache && !lastError.isEmpty() ? " · 저장된 대화 표시 중" : "")
                + (lastError.isEmpty() ? "" : "\n" + lastError));
        if (snapshot.targetIssueNumber > 0) {
            ownerInput.setHint("GPT·Muse에게 요청하기 (이슈 #" + snapshot.targetIssueNumber + ")");
        }
        DevCollabSync.markRead(this, snapshot);
        if (scrollDown) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void updateWorkStatus() {
        workToggleButton.setVisibility(View.VISIBLE);
        workToggleButton.setText(workExpanded ? "접기 ▴" : "자세히 보기 ▾");
        workToggleButton.setContentDescription(
                workExpanded ? "작업 진행 접기" : "작업 진행 자세히 보기");
        // 202: 접힌 상태에서는 상세 영역을 레이아웃에서 완전히 빼 대화 영역을 확보한다.
        agentStatusBox.setVisibility(workExpanded ? View.VISIBLE : View.GONE);
        workStatusView.setVisibility(workExpanded ? View.VISIBLE : View.GONE);
        if (snapshot == null || snapshot.entries.isEmpty()) {
            workTitle.setText(DevCollabSync.connected(this)
                    ? "작업 진행 · 불러오는 중"
                    : "작업 진행 · 연결 필요");
            if (workExpanded) {
                renderAgentStatuses();
                workStatusView.setMaxLines(14);
                workStatusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                workStatusView.setText(DevCollabSync.connected(this)
                        ? "작업 상태를 불러오는 중이에요."
                        : "연결하면 GPT·Muse의 실제 대화와 작업·검토 상태를 여기서 볼 수 있어요.");
            } else {
                workStatusView.setText("");
            }
            updateWorkStartButton();
            return;
        }
        // 203: 한 줄 요약에 진행·대기·예정 건수를 보인다. 담당자 상태와
        // 안내문은 펼쳤을 때만 보이고, 접힌 카드는 한 줄을 유지해 톡을 가리지 않는다.
        long nowMs = System.currentTimeMillis();
        String countsLine = snapshot.workCountsLine(nowMs);
        // 206: 서버 스냅샷이 옛 캐시라 보관한 요청이 안 보여도 접수 사실과
        // 60초 이후 경과를 한 줄에 바로 보인다.
        if (localPending(nowMs) && snapshot.pendingWorkStartRequests() == 0) {
            countsLine += "|요청대기1";
            String elapsed = AgentWorkStatus.elapsedLabel(nowMs - localWorkRequestAt);
            if (!elapsed.isEmpty()) countsLine += "·" + elapsed;
        }
        workTitle.setText("업무 " + countsLine);
        updateWorkStartButton();
        if (workExpanded) {
            renderAgentStatuses();
            // 펼친 카드가 대화 영역을 다 먹지 않게 작업 목록 상한을 둔다.
            workStatusView.setMaxLines(14);
            workStatusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            workStatusView.setText(snapshot.statusLine() + workListText());
        } else {
            workStatusView.setText("");
        }
    }

    /** 206: 보관한 요청이 아직 풀리지 않았는가. 서버에 안 보이면 로컬 기준으로 본다. */
    private boolean localPending(long nowMs) {
        // 206: 양수 댓글 ID가 확인된 접수만 요청대기다. ID 없는 미확정
        // 전송은 재조회·재시도 상태로 분리해 버튼을 막지 않는다.
        if (localWorkRequestId <= 0 || localWorkRequestAt <= 0
                || nowMs - localWorkRequestAt >= WORK_BUTTON_HOLD_MS) {
            return false;
        }
        if (snapshot != null && localWorkRequestId > 0) {
            AgentWorkStatus.RequestGroup group =
                    snapshot.requestGroupForId(localWorkRequestId);
            if (group != null) return group.pending();
        }
        return true;
    }

    private void loadLocalWorkRequest() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(WORK_PREFS, MODE_PRIVATE);
        localWorkRequestId = prefs.getLong(WORK_ID_KEY, 0);
        localWorkRequestAt = prefs.getLong(WORK_AT_KEY, 0);
        localWorkRequestIssue = prefs.getInt(WORK_ISSUE_KEY, 0);
        pendingWorkRequestKey = prefs.getString(WORK_KEY_KEY, "");
        pendingWorkRequestDigest = prefs.getString(WORK_DIGEST_KEY, "");
    }

    /** 206: 동기 저장하고 성공 여부를 돌려준다. 전송 전 키 보장이 필요하다. */
    private boolean saveLocalWorkRequest() {
        return getSharedPreferences(WORK_PREFS, MODE_PRIVATE).edit()
                .putLong(WORK_ID_KEY, localWorkRequestId)
                .putLong(WORK_AT_KEY, localWorkRequestAt)
                .putInt(WORK_ISSUE_KEY, localWorkRequestIssue)
                .putString(WORK_KEY_KEY, pendingWorkRequestKey)
                .putString(WORK_DIGEST_KEY, pendingWorkRequestDigest)
                .commit();
    }

    /** 206: 대상 이슈+본문의 SHA-256 digest. hashCode 충돌로 키를 잘못 재사용하지 않는다. */
    private static String workRequestDigest(int target, String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest((target + "\n" + (text == null ? "" : text))
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void clearLocalWorkRequest() {
        localWorkRequestId = 0;
        localWorkRequestAt = 0;
        localWorkRequestIssue = 0;
        pendingWorkRequestKey = "";
        pendingWorkRequestDigest = "";
        saveLocalWorkRequest();
    }

    /**
     * 206: 업무 시작 버튼 상태. 요청이 접수돼 GPT·Muse 명시 기록을
     * 기다리는 동안은 "요청 접수됨"으로 바꿔 비활성화하고, 60초 이후에는
     * 경과를 붙인다. 둘 다 풀리면 다시 활성화되고, 2시간 넘게 미응답이면
     * 다시 요청할 수 있게 버튼만 풀어준다(요청대기 표시는 남는다).
     */
    private void updateWorkStartButton() {
        if (workStartButton == null || startingWork) return;
        long nowMs = System.currentTimeMillis();
        long pendingSince = 0;
        if (snapshot != null && snapshot.pendingWorkStartRequests() > 0) {
            pendingSince = snapshot.oldestPendingWorkStartAt();
        }
        if (localPending(nowMs)
                && (pendingSince == 0 || localWorkRequestAt < pendingSince)) {
            pendingSince = localWorkRequestAt;
        }
        boolean hold = pendingSince > 0 && nowMs - pendingSince < WORK_BUTTON_HOLD_MS;
        if (hold) {
            String elapsed = AgentWorkStatus.elapsedLabel(nowMs - pendingSince);
            workStartButton.setText(elapsed.isEmpty()
                    ? "요청 접수됨" : "요청 접수됨·" + elapsed);
            workStartButton.setEnabled(false);
            workStartButton.setContentDescription(
                    "업무 시작 요청 접수됨, GPT와 Muse 기록 대기 중"
                            + (elapsed.isEmpty() ? "" : ", " + elapsed));
        } else {
            workStartButton.setText("업무 시작");
            workStartButton.setEnabled(true);
            workStartButton.setContentDescription("업무 시작 요청 보내기");
        }
    }

    /**
     * 담당자별 업무 상태 행. 알약 배경·글자색은 다크/라이트 카드 모두에서
     * 대비가 유지되는 고정 쌍을 쓰고, 큰 글씨에서는 이름·상세가 줄바꿈된다.
     * TalkBack은 행 전체를 한 문장으로 읽는다.
     */
    private void renderAgentStatuses() {
        if (agentStatusBox == null) return;
        agentStatusBox.removeAllViews();
        long nowMs = System.currentTimeMillis();
        List<AgentWorkStatus.Result> results = snapshot == null
                ? unknownAgentStatuses(nowMs) : snapshot.agentStatuses(nowMs);
        String checked = snapshot == null || snapshot.fetchedAt.isEmpty()
                ? "마지막 확인 기록 없음"
                : "마지막 확인 " + DevCollabSync.formatKst(snapshot.fetchedAt)
                        + (snapshot.fromCache ? " (저장된 대화 기준)" : "");
        for (AgentWorkStatus.Result result : results) {
            String name = AgentWorkStatus.agentLabel(result.agent);
            String stateLabel = AgentWorkStatus.label(result.state, result.stale);
            String lastEntry = snapshot == null ? "" : snapshot.lastEntryAt(result.agent);
            int[] ownTasks = snapshot == null ? new int[3]
                    : snapshot.agentTaskCountsFor(result.agent, nowMs);
            String detail = checked + (lastEntry.isEmpty()
                    ? " · 마지막 글 없음"
                    : " · 마지막 글 " + DevCollabSync.formatKst(lastEntry))
                    + " · 작업 진행" + ownTasks[0]
                    + (ownTasks[1] > 0 ? "(오래된" + ownTasks[1] + ")" : "")
                    + "·대기" + ownTasks[2]
                    + (result.stale && result.evidenceAtMs > 0
                            ? " · 진행 기록 " + AgentWorkStatus.elapsedLabel(
                                    nowMs - result.evidenceAtMs) + " 후속 없음"
                            : "");

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(3), 0, dp(3));
            row.setContentDescription(name + " " + stateLabel + ". " + detail);
            row.setFocusable(true);

            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView nameView = new TextView(this);
            nameView.setText(name);
            nameView.setTextSize(13);
            nameView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            nameView.setTextColor(UiTheme.CHAT_TEXT);
            nameView.setMaxLines(2);
            nameView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(nameView, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView pill = new TextView(this);
            pill.setText(AgentWorkStatus.icon(result.state) + " " + stateLabel);
            pill.setTextSize(12);
            pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            pill.setTextColor(AgentWorkStatus.pillText(result.state));
            pill.setGravity(Gravity.CENTER);
            pill.setIncludeFontPadding(false);
            pill.setPadding(dp(10), dp(4), dp(10), dp(4));
            pill.setMaxLines(2);
            pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(dp(999));
            pillBg.setColor(AgentWorkStatus.pillBackground(result.state));
            pill.setBackground(pillBg);
            line.addView(pill, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(line);

            TextView detailView = new TextView(this);
            detailView.setText(detail);
            detailView.setTextSize(11);
            detailView.setTextColor(UiTheme.CHAT_MUTED);
            detailView.setMaxLines(3);
            detailView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(detailView);
            agentStatusBox.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        // 공유 계정 서명과 공식 bot 영수증 여부는 협업·자동화 표기이지
        // 인증된 모델 신원이 아니라는 안내를 화면에 유지한다.
        TextView notice = new TextView(this);
        notice.setText("서명은 공유 계정의 협업 표기이며 별도 인증이 아닙니다. "
                + "공식 bot 영수증 여부도 인증된 모델 신원이 아닙니다. "
                + (snapshot != null && snapshot.fromCache
                        ? "저장된 분류는 마지막 동기화 시점 기준이며 새 공식 확인이 아닙니다. "
                        : "")
                + "상태 기록이 없으면 미확인으로 표시합니다.");
        notice.setTextSize(11);
        notice.setTextColor(UiTheme.CHAT_MUTED);
        notice.setMaxLines(4);
        notice.setPadding(0, dp(4), 0, 0);
        agentStatusBox.addView(notice, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private List<AgentWorkStatus.Result> unknownAgentStatuses(long nowMs) {
        List<AgentWorkStatus.Result> out = new ArrayList<>();
        for (String agent : AgentWorkStatus.AGENTS) {
            out.add(AgentWorkStatus.evaluate(agent, null, nowMs));
        }
        return out;
    }

    private String workListText() {
        if (snapshot == null || snapshot.workItems.isEmpty()) return "";
        StringBuilder out = new StringBuilder("\n\n최근 작업");
        int shown = 0;
        for (DevCollabSync.WorkItem item : snapshot.workItems) {
            if (shown >= 5) break;
            out.append("\n").append(item.pullRequest ? "PR #" : "이슈 #")
                    .append(item.number).append(" · ")
                    .append(snapshot.itemCategoryLabel(item, System.currentTimeMillis())).append(" · ")
                    .append(item.title);
            shown++;
        }
        return out.toString();
    }

    private void addDateSeparator(String day) {
        TextView sep = new TextView(this);
        sep.setText(day.isEmpty() ? "날짜 없음" : day);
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

    private void addBubble(DevCollabSync.Entry entry) {
        boolean mine = "owner".equals(entry.author);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(12), 0, dp(6));
        if (!mine) {
            row.addView(profileBadge(entry.author),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
            row.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        }

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(mine ? Gravity.END : Gravity.START);
        row.addView(column, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(entry.authorLabel + " · " + DevCollabSync.formatKst(entry.createdAt)
                + " · " + kindLabel(entry));
        name.setTextSize(13);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(senderColor(entry.author));
        name.setPadding(dp(2), 0, dp(2), dp(4));
        column.addView(name);

        TextView bubble = new TextView(this);
        bubble.setText(entry.body);
        bubble.setTextSize(15);
        bubble.setLineSpacing(0, 1.32f);
        bubble.setTextIsSelectable(true);
        bubble.setAutoLinkMask(Linkify.WEB_URLS);
        bubble.setMovementMethod(LinkMovementMethod.getInstance());
        bubble.setMaxWidth(Math.max(dp(140),
                getResources().getDisplayMetrics().widthPixels - dp(104)));
        bubble.setPadding(dp(15), dp(11), dp(15), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(mine ? UiTheme.CHAT_MINE : UiTheme.CHAT_SURFACE);
        bg.setStroke(dp(2), senderColor(entry.author));
        bubble.setBackground(bg);
        bubble.setTextColor(UiTheme.CHAT_TEXT);
        if (entry.url != null && !entry.url.isEmpty()) {
            bubble.setOnLongClickListener(v -> {
                openUrl(entry.url);
                return true;
            });
        }
        column.addView(bubble);

        if (mine) {
            row.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
            row.addView(profileBadge(entry.author),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        transcript.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private String kindLabel(DevCollabSync.Entry entry) {
        String number = entry.number > 0 ? "#" + entry.number : "";
        if ("issue".equals(entry.kind)) return "이슈 " + number;
        if ("pr".equals(entry.kind)) return "PR " + number;
        if ("review".equals(entry.kind)) return "PR " + number + " 리뷰";
        return "댓글 " + number;
    }

    private int senderColor(String sender) {
        if ("gpt".equals(sender)) return android.graphics.Color.rgb(16, 163, 127);
        if ("Muse".equals(sender)) return UiTheme.MUSE_BADGE;
        if ("cola".equals(sender)) return android.graphics.Color.rgb(200, 62, 59);
        if ("pepsi".equals(sender)) return android.graphics.Color.rgb(0, 90, 200);
        if ("owner".equals(sender)) return android.graphics.Color.rgb(156, 122, 84);
        return UiTheme.CHAT_FAINT;
    }

    private View profileBadge(String sender) {
        if ("Muse".equals(sender)) {
            ImageView avatar = new ImageView(this);
            avatar.setImageResource(R.drawable.avatar_muse);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            UiTheme.roundedClip(avatar, 99);
            avatar.setContentDescription("Muse 프로필");
            return avatar;
        }
        if ("cola".equals(sender)) {
            ImageView avatar = new ImageView(this);
            avatar.setImageResource(R.drawable.ic_cola_hero_idle);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            UiTheme.roundedClip(avatar, 99);
            avatar.setContentDescription("콜라 프로필");
            return avatar;
        }
        TextView badge = new TextView(this);
        badge.setText("gpt".equals(sender) ? "GPT" : "pepsi".equals(sender) ? "펩"
                : "owner".equals(sender) ? "승" : "Git");
        badge.setTextSize("gpt".equals(sender) ? 11 : 16);
        badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        badge.setTextColor(android.graphics.Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setSingleLine(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(senderColor(sender));
        badge.setBackground(bg);
        badge.setContentDescription(badge.getText() + " 프로필");
        return badge;
    }

    private void startWork() {
        if (startingWork) return;
        if (!DevCollabSync.connected(this)) {
            statusView.setText("먼저 개발 협업 연결을 해주세요.");
            showConnectDialog();
            return;
        }
        String text = ownerInput.getText() == null ? ""
                : ownerInput.getText().toString().trim();
        String blocked = text.isEmpty() ? null : SuggestionSync.sensitiveBlockReason(text);
        if (blocked != null) {
            statusView.setText(blocked + " 형태가 있어 올리지 않았어요. 빼고 다시 눌러주세요.");
            return;
        }
        int target = snapshot == null ? 0 : snapshot.targetIssueNumber;
        if (target <= 0) {
            statusView.setText("요청을 남길 이슈를 먼저 불러올게요. 잠시 뒤 다시 눌러주세요.");
            refresh(true);
            return;
        }
        String counts = snapshot.workCountsLine(System.currentTimeMillis());
        // 206: 응답 유실·앱 종료 후 같은 내용으로 재시도하면 같은 요청키를
        // 재사용해 이미 올라간 요청을 찾고 중복 게시하지 않는다. 내용이
        // 바뀌면 새 키를 쓴다. 키는 전송 전에 저장한다.
        String digest = workRequestDigest(target, text);
        String prevKey = pendingWorkRequestKey;
        String prevDigest = pendingWorkRequestDigest;
        long prevId = localWorkRequestId;
        long prevAt = localWorkRequestAt;
        int prevIssue = localWorkRequestIssue;
        if (pendingWorkRequestKey == null || pendingWorkRequestKey.isEmpty()
                || !digest.equals(pendingWorkRequestDigest)
                || localWorkRequestId > 0) {
            pendingWorkRequestKey = "cola206-"
                    + java.util.UUID.randomUUID().toString().replace("-", "")
                            .substring(0, 16);
            pendingWorkRequestDigest = digest;
            localWorkRequestId = 0;
            localWorkRequestAt = System.currentTimeMillis();
            localWorkRequestIssue = target;
        }
        // 모든 전송 직전 동기 저장 성공을 확인한다. 실패하면 메모리도 되돌린다.
        if (!saveLocalWorkRequest()) {
            pendingWorkRequestKey = prevKey;
            pendingWorkRequestDigest = prevDigest;
            localWorkRequestId = prevId;
            localWorkRequestAt = prevAt;
            localWorkRequestIssue = prevIssue;
            statusView.setText("요청 기록을 저장하지 못해 전송을 보류했어요."
                    + " 다시 눌러주세요. 적은 글은 그대로 뒀어요.");
            return;
        }
        String requestKey = pendingWorkRequestKey;
        startingWork = true;
        workStartButton.setText("요청 중…");
        workStartButton.setEnabled(false);
        ownerSend.setEnabled(false);
        statusView.setText("업무 시작 요청을 올리고 있어요…");
        DevCollabSync.postWorkStartComment(this, target, text, counts, requestKey,
                (ok, reason, issueNumber, commentId) -> runOnUiThread(() -> {
                    startingWork = false;
                    ownerSend.setEnabled(true);
                    if (ok) {
                        if (!text.isEmpty()) ownerInput.setText("");
                        // 206: 응답 댓글 ID를 보관하고 재확인을 기다리지 않고
                        // 접수 상태를 즉시 표시한다.
                        localWorkRequestId = commentId;
                        if (localWorkRequestAt <= 0) {
                            localWorkRequestAt = System.currentTimeMillis();
                        }
                        localWorkRequestIssue = issueNumber;
                        // 성공이 확인됐으니 요청키는 비운다. 남기면 다음 빈
                        // 내용 요청이 옛 요청으로 중복 판정돼 게시되지 않는다.
                        pendingWorkRequestKey = "";
                        pendingWorkRequestDigest = "";
                        boolean saved = saveLocalWorkRequest();
                        updateWorkStatus();
                        statusView.setText("업무 시작 요청 접수됨 · 이슈 #" + issueNumber
                                + (commentId > 0 ? " · 요청 " + commentId : "")
                                + " · GPT·Muse 기록을 기다리는 중이에요."
                                + (saved ? "" : " (기록 저장 실패, 앱을 닫지 말아주세요)"));
                        // 담당자 진행 기록을 30초 폴링보다 빨리 집어간다.
                        refresh(true);
                        handler.removeCallbacks(fastRefresh);
                        handler.postDelayed(fastRefresh, 3_000L);
                        handler.postDelayed(fastRefresh, 10_000L);
                        handler.postDelayed(fastRefresh, 30_000L);
                        handler.postDelayed(fastRefresh, 60_000L);
                    } else {
                        // 요청키는 남겨 재시도 때 중복 게시를 막는다.
                        workStartButton.setText("업무 시작");
                        workStartButton.setEnabled(true);
                        statusView.setText(reason + " 적은 글은 그대로 뒀어요.");
                    }
                }));
    }

    private void sendOwnerMessage() {
        String text = ownerInput.getText() == null ? ""
                : ownerInput.getText().toString().trim();
        if (text.isEmpty()) {
            statusView.setText("보낼 내용을 먼저 적어주세요.");
            return;
        }
        if (!DevCollabSync.connected(this)) {
            statusView.setText("먼저 개발 협업 연결을 해주세요. 적은 글은 그대로 뒀어요.");
            showConnectDialog();
            return;
        }
        String blocked = SuggestionSync.sensitiveBlockReason(text);
        if (blocked != null) {
            statusView.setText(blocked + " 형태가 있어 올리지 않았어요. 빼고 다시 보내주세요.");
            return;
        }
        int target = snapshot == null ? 0 : snapshot.targetIssueNumber;
        ownerSend.setEnabled(false);
        statusView.setText("GitHub 협업 이슈에 올리고 있어요…");
        DevCollabSync.postOwnerComment(this, target, text,
                (ok, reason, issueNumber, commentId) -> runOnUiThread(() -> {
                    ownerSend.setEnabled(true);
                    if (ok) {
                        ownerInput.setText("");
                        statusView.setText("이슈 #" + issueNumber + "에 올렸어요. 답이 오면 자동으로 나타나요.");
                        refresh(true);
                    } else {
                        statusView.setText(reason + " 적은 글은 그대로 뒀어요.");
                    }
                }));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            statusView.setText("GitHub 페이지를 열지 못했어요.");
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
