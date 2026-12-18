package kr.personalagent.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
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
    private static final int REQUEST_PICK_CHAT_PHOTO = 43;

    private AgentDb db;
    private NanoAgent nanoAgent;
    private UpdateManager updateManager;
    private TextView titleView;
    private ImageView avatarView;
    private android.widget.ProgressBar workBar;
    private TextView workText;
    private long workStartMs;
    private String workLabel = "작업 중";
    private boolean workTicking = false;
    private boolean workProgressActive = false;
    /** 지금 표시 중인 진행 문구가 사용자 작업(대화) 것인지. 배경 작업이 덮지 않게 한다. */
    private boolean userWorkActive = false;
    private boolean workingAvatar = false;
    private final Handler avatarHandler = new Handler(Looper.getMainLooper());
    private Runnable blinkRunnable;
    private TextView streamingBubble;
    private long lastStreamUiMs = 0;
    // v0.10.46(121): 중간 답 단계와 실제 스트리밍 도착 여부를 구분한다.
    // 실제 답 조각이 오기 시작한 뒤에는 중간 답 문구로 덮지 않는다.
    private volatile boolean realStreamStarted = false;
    private int interimStage = 0;
    // 작업 카드 없는 일반 대화도 워치독을 걸 수 있게 음수 id를 발급한다.
    private final java.util.concurrent.atomic.AtomicLong chatWorkSeq =
            new java.util.concurrent.atomic.AtomicLong(0);
    // 앱을 보고 있는 동안 우편함을 60초마다 확인한다(백그라운드는 기존 5분 알람).
    private final Handler mailboxTicker = new Handler(Looper.getMainLooper());
    private Runnable mailboxTickRunnable;
    private TextView statusView;
    private LinearLayout transcriptView;
    private ScrollView transcriptScroll;
    private EditText inputView;
    private SharedPreferences prefs;
    private int lastTranscriptHash = 0;
    private boolean inForeground = false;
    // 무거운 작업이 동시에 여러 개 돌아 OOM이 나지 않게 최대 2개까지만 돌린다.
    // 나머지는 대기열에서 기다리고 작업 카드에 대기 중으로 보인다.
    private final java.util.concurrent.ExecutorService agentExecutor =
            new java.util.concurrent.ThreadPoolExecutor(
                    2, 2, 60L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(),
                    r -> {
                        Thread t = new Thread(r, "cola-agent-work");
                        t.setDaemon(true);
                        return t;
                    });
    /**
     * 사용자 대화 전용 줄(1개). 예전에는 대화도 agentExecutor(2줄)에 같이 서서
     * 우편함 자동 답장·아침 브리핑이 두 줄을 잡으면 "후..." 같은 짧은 말이
     * 몇 분씩 대기열에 갇혔다(2026-12-15 캐처). 대화는 이 줄에서만 돈다.
     */
    private final java.util.concurrent.ExecutorService chatExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "cola-chat");
                t.setDaemon(true);
                return t;
            });
    /**
     * 비서 우편함 자동 답장 전용 줄(1개). 여러 새 글이 한꺼번에 와도 한 번에 하나만
     * 생성해서 폰 두뇌를 독점하지 않고, 대화가 도는 동안은 양보한다.
     */
    private final java.util.concurrent.ExecutorService mailboxReplyExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "cola-mailbox-reply");
                t.setDaemon(true);
                return t;
            });
    private final java.util.Map<Long, java.util.concurrent.Future<?>> workFutures =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Long> cancelledWorkIds =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private final java.util.Set<Long> finishedWorkIds =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    // 125: 카운터 정수 대신 작업 토큰 집합. 완료·취소·방송이 경합해도
    // 종료 전이를 이긴 쪽만 토큰을 지워 남의 몫을 깎지 않는다.
    private final java.util.Set<Long> activeWorkTokens =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private final Object workStateLock = new Object();
    private int activeWorkCount() { return activeWorkTokens.size(); }
    private void beginWorkToken(long id) { if (id != 0) activeWorkTokens.add(id); }
    private boolean endWorkToken(long id) { return id != 0 && activeWorkTokens.remove(id); }
    private final java.util.Map<Long, TextView> workCardViews = new java.util.HashMap<>();
    private final java.util.Set<Long> expandedWorkCards = new java.util.HashSet<>();
    private final java.util.Set<Integer> expandedBubbles = new java.util.HashSet<>();
    private final Handler workCardHandler = new Handler(Looper.getMainLooper());
    private Runnable workCardTicker;
    private boolean lastPromptUsedMemory = false;
    private boolean lastPromptUsedAppKnowledge = false;
    private long lastAvatarModified = -1;
    private android.speech.tts.TextToSpeech textToSpeech;
    private android.widget.FrameLayout rootFrame;
    private ColaStageView stageView;
    private LinearLayout headerLayout;
    private LinearLayout bottomNav;
    private LinearLayout inputWrapView;
    private boolean keyboardVisible = false;
    private LinearLayout mailboxBanner;
    private TextView mailboxBannerLabel;
    private Button colaChip;
    private android.graphics.Bitmap bubbleAvatarBitmap;
    private String lastUserText = "";
    private android.content.BroadcastReceiver photoDoneReceiver;
    private String lastBrainLabel = "";
    private long lastServerWaitMs = 0L;
    // 148 피클: 한 턴의 서버 호출·도구 실행을 횟수와 시간으로 남긴다.
    private int lastServerCalls = 0;
    private int lastToolCount = 0;
    private long lastToolMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 153: 기존 엔진 충돌 잔재 1회 정리(최선안 확정). 대화·기억·사진은 안 건드린다.
        try { EngineSweep.runOnce(this); } catch (Throwable ignored) {}
        db = new AgentDb(this);
        // 앱이 꺼지거나 LMK에 잘린 뒤 남은 진행 중 카드를 중단됨으로 마감한다.
        WorkCards.recoverInterrupted(db);
        String imageCrashNotice = null;
        try { imageCrashNotice = ImageEngine.checkPreviousCrash(this); } catch (Throwable ignored) {}
        if (imageCrashNotice != null) {
            android.widget.Toast.makeText(this, imageCrashNotice, android.widget.Toast.LENGTH_LONG).show();
        }
        try { BuiltInKnowledge.ensureSeeded(db); } catch (Throwable ignored) {}
        try { ByeoriPrincess.ensureSeeded(this, db); } catch (Throwable ignored) {}
        try { Scheduler.scheduleMailboxCheck(this); } catch (Throwable ignored) {}
        try { Scheduler.scheduleByeoriGreetings(this); } catch (Throwable ignored) {}
        try { nanoAgent = new NanoAgent(this); } catch (Throwable ignored) { nanoAgent = null; }
        updateManager = new UpdateManager(this);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        // 185 구조 개조: 주인 이름을 코드에 박지 않는다. 저장된 프로필만 쓴다.
        NotificationHelper.ensureChannels(this);
        photoDoneReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent intent) {
                long workId = intent.getLongExtra(AgentForegroundService.EXTRA_WORK_ID, -1L);
                synchronized (workStateLock) {
                    if (workId > 0 && activeWorkTokens.contains(workId)
                            && !cancelledWorkIds.contains(workId)
                            && finishedWorkIds.add(workId)) {
                        endWorkToken(workId);
                    }
                }
                hideWorkProgress();
                refresh();
            }
        };
        android.content.IntentFilter photoDoneFilter =
                new android.content.IntentFilter(AgentForegroundService.ACTION_PHOTO_EDIT_DONE);
        photoDoneFilter.addAction(ImageResultCards.ACTION_IMAGE_JOB_DONE);
        // 125: 중단된 작업의 '다시 이어서 돌리기'가 시작되면 채팅을 바로 새로 그린다.
        photoDoneFilter.addAction(ImageResume.ACTION_IMAGE_RESUME_STARTED);
        registerReceiver(photoDoneReceiver, photoDoneFilter,
                android.content.Context.RECEIVER_NOT_EXPORTED);
        requestNotificationPermission();
        buildUi();
        refresh();
        if (prefs.getString("owner_name", "").trim().isEmpty()) {
            showOnboarding();
        }
        if (nanoAgent != null) try { nanoAgent.checkAndDownload(new NanoAgent.Callback() {
            @Override public void onResult(String text) { refresh(); }
            @Override public void onError(String message) { refresh(); }
        }); } catch (Throwable ignored) {}
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                if (nanoAgent == null) return;
                try { nanoAgent.checkAndDownload(new NanoAgent.Callback() {
                    @Override public void onResult(String text) { refresh(); }
                    @Override public void onError(String message) { refresh(); }
                }); } catch (Throwable ignored) {}
                refresh();
                if (!"사용 가능".equals(NanoAgent.downloadState)) {
                    new Handler(Looper.getMainLooper()).postDelayed(this, 5000);
                }
            }
        }, 5000);
        autoCheckUpdates();
        // 두뇌 warm-up은 앱 시작에서 하지 않는다. 네이티브 두뇌 로드가
        // 시작 직후 크래시로 이어질 수 있어, 대화할 때만 로드한다.
        java.util.List<String> selfProposals = null;
        try { selfProposals = SelfImprovement.runDailyCheck(this); } catch (Throwable ignored) {}
        if (UserRules.selfCheckCard(this) && selfProposals != null && !selfProposals.isEmpty()) {
            long cardId = WorkCards.create(db, "자체 점검 건의", selfProposals.get(0));
            for (String proposal : selfProposals) WorkCards.addEvent(db, cardId, proposal);
            WorkCards.update(db, cardId, "건의", "자체 점검에서 찾은 개선점이에요.",
                    String.join("\n", selfProposals), null);
        }
        refresh();
        try { showIntroStage(); } catch (Throwable ignored) {}
        handleMiniAppPrompt(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleMiniAppPrompt(intent);
    }

    /** 미니앱 prompt: 링크로 넘어온 요청을 채팅 지시로 실행한다. */
    private void handleMiniAppPrompt(Intent intent) {
        if (intent == null) return;
        String prompt = intent.getStringExtra("miniapp_prompt");
        if (prompt == null || prompt.trim().isEmpty()) return;
        intent.removeExtra("miniapp_prompt");
        String context = intent.getStringExtra("miniapp_context");
        inputView.setText(prompt.trim());
        if (context != null && !context.trim().isEmpty()) {
            db.addKnowledge("미니앱 입력값", "miniapp:context",
                    context.length() > 3000 ? context.substring(0, 3000) : context);
        }
        sendMessage();
    }

    /** 자판기에서 콜라 뽑는 시작 연출. 탭하면 건너뛴다. */
    private void showIntroStage() {
        if (!UserRules.bool(this, "rule_intro_animation", true) || rootFrame == null) return;
        stageView = new ColaStageView(this, ColaStageView.MODE_INTRO);
        rootFrame.addView(stageView, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stageView.start(() -> {
            if (rootFrame != null && stageView != null) rootFrame.removeView(stageView);
            stageView = null;
        });
    }

    /** 뒤로가기: 연출 중이면 건너뛰고, 채팅 루트에서는 분리수거 연출 후 홈으로 부드럽게 닫힌다. */
    @Override
    public void onBackPressed() {
        if (stageView != null) {
            stageView.finish();
            return;
        }
        if (!UserRules.bool(this, "rule_intro_animation", true) || rootFrame == null) {
            moveTaskToBack(true);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            return;
        }
        stageView = new ColaStageView(this, ColaStageView.MODE_EXIT);
        rootFrame.addView(stageView, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stageView.start(() -> {
            if (rootFrame != null && stageView != null) rootFrame.removeView(stageView);
            stageView = null;
            // 에이전트·예약은 계속 살아 있어야 하므로 종료가 아니라 홈으로 닫는다.
            moveTaskToBack(true);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        });
    }

    @Override
    public void startActivity(Intent intent) {
        super.startActivity(intent);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        refresh();
        if (pendingInstallInfo != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || getPackageManager().canRequestPackageInstalls())) {
            // 설치 허용을 켜고 돌아온 경우: 안내창을 다시 띄우지 않고 바로 이어서 받는다.
            UpdateManager.UpdateInfo pending = pendingInstallInfo;
            pendingInstallInfo = null;
            markUpdateInstalling(pending.versionCode);
            downloadUpdate(pending);
        } else if (prefs != null && prefs.getBoolean("manual_update_check_requested", false)) {
            prefs.edit().putBoolean("manual_update_check_requested", false).apply();
            checkUpdates(true);
        } else if (prefs != null) {
            autoCheckUpdates();
        }
        checkMailboxReplies();
        startMailboxTicker();
        maybeMorningBriefing();
        // 125: 업데이트·앱 종료로 끊긴 사진 수정은 앱을 다시 열면 한 번만 저절로 다시 돌린다.
        //      화면이 뜨자마자 7분짜리 생성을 꺼지 않도록 조금 미뤄 두고, 그 사이 다른 일이
        //      시작됐으면 다음으로 미룬다.
        workCardHandler.postDelayed(() -> {
            if (!inForeground) return;
            if (ImageResume.autoResumeIfNeeded(this, activeWorkCount() > 0)) {
                Toast.makeText(this, "중단됐던 사진 수정을 처음부터 다시 돌려요",
                        Toast.LENGTH_LONG).show();
            }
        }, 2500L);
    }

    /**
     * v0.10.46(121): 화면을 보고 있는 동안에는 60초마다 우편함을 확인해
     * 비서끼리 답장이 5분 알람까지 기다리지 않게 한다. 확인 자체는
     * checkMailboxReplies의 30초 스로틀이 겹침을 막는다.
     */
    private void startMailboxTicker() {
        stopMailboxTicker();
        mailboxTickRunnable = new Runnable() {
            @Override public void run() {
                if (!inForeground) return;
                checkMailboxReplies();
                mailboxTicker.postDelayed(this, 60_000L);
            }
        };
        mailboxTicker.postDelayed(mailboxTickRunnable, 60_000L);
    }

    private void stopMailboxTicker() {
        if (mailboxTickRunnable != null) mailboxTicker.removeCallbacks(mailboxTickRunnable);
        mailboxTickRunnable = null;
    }

    /** 하루 한 번, 새벽 4시 30분 이후 처음 열면 아침 브리핑을 먼저 챙긴다. */
    private void maybeMorningBriefing() {
        if (!UserRules.morningBriefing(this) || prefs == null) return;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hour = cal.get(java.util.Calendar.HOUR_OF_DAY);
        int minute = cal.get(java.util.Calendar.MINUTE);
        if (hour < 4 || (hour == 4 && minute < 30)) return;
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.KOREA)
                .format(cal.getTime());
        if (today.equals(prefs.getString("last_morning_briefing_date", ""))) return;
        prefs.edit().putString("last_morning_briefing_date", today).apply();
        long workId = WorkCards.create(db, "아침 브리핑", "오늘 날씨와 주요 소식을 확인하고 있어요.");
        WorkCards.setPlan(db, workId, "날씨·뉴스 확인 → 기억과 대조 → 브리핑 보고");
        refresh();
        agentExecutor.execute(() -> {
            String search = Tools.webSearch("오늘 날씨 주요 뉴스");
            String prompt = BuiltInKnowledge.CORE_RULES + "\n" + UserRules.summaryForPrompt(this)
                    + "\n아침 브리핑을 짧게 보고하라. 확인된 사실만 쓰고 확인 못 한 내용은 구분하라. "
                    + "링크는 백틱 없이 한 줄씩 보내라.\n[기억]\n"
                    + String.join("\n", db.recentMemories(5))
                    + "\n[검색 결과]\n" + search;
            String result = summarizeWithBrain(prompt, "아침 브리핑");
            if (result == null || result.trim().isEmpty()) {
                result = "아침 브리핑 자료예요.\n" + search;
            }
            WorkCards.update(db, workId, "완료", "아침 브리핑이 끝났어요.",
                    result.length() > 220 ? result.substring(0, 220) + "…" : result, null);
            db.addMessage("agent", "좋은 아침이에요, 승운님.\n" + result);
            runOnUiThread(this::refresh);
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        inForeground = false;
        stopMailboxTicker();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && activeWorkCount() == 0) {
            LocalBrain.unloadModel();
            ImageEngine.release();
        }
    }

    @Override
    protected void onDestroy() {
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        if (workCardTicker != null) workCardHandler.removeCallbacks(workCardTicker);
        if (photoDoneReceiver != null) {
            try { unregisterReceiver(photoDoneReceiver); } catch (Throwable ignored) {}
            photoDoneReceiver = null;
        }
        super.onDestroy();
    }

    private void buildUi() {
        // 메인 채팅은 따뜻한 베이지·크림 밝은 톤. 상태바·내비바도 맞춰 밝게.
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(
                0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.CHAT_BG);
        // 헤더 고정 136dp(8+78+칩슬롯42+8) + 우편함 배너줄 34. 칩 슬롯은 50dp 고정이라 상태가 바뀌어도 안 튄다.
        // 상태 문구가 바뀌어도 높이가 흔들리지 않고, 키보드가 올라오면 통째로 접힌다.
        LinearLayout header = new LinearLayout(this);
        headerLayout = header;
        header.setOrientation(LinearLayout.VERTICAL);
        // 피클 ui/warm-chat 스펙: 상단 가운데 78dp 원형 캐릭터, ☰·초대는 양옆.
        android.widget.FrameLayout profileRow = new android.widget.FrameLayout(this);
        profileRow.setPadding(dp(10), dp(8), dp(10), dp(8));
        Button menu = roundButton("☰", UiTheme.CHAT_SURFACE, UiTheme.CHAT_TEXT);
        menu.setTextSize(15);
        menu.setOnClickListener(v -> showMainMenu());
        android.widget.FrameLayout.LayoutParams menuParams =
                new android.widget.FrameLayout.LayoutParams(dp(38), dp(38));
        menuParams.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        profileRow.addView(menu, menuParams);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        avatarView = new ImageView(this);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarView.setClipToOutline(true);
        avatarView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        // 캐릭터 원판: 크림 원판 위에 78dp 원형 히어로 캐릭터.
        GradientDrawable avatarRing = new GradientDrawable();
        avatarRing.setShape(GradientDrawable.OVAL);
        avatarRing.setColor(UiTheme.CHAT_ACCENT_SOFT);
        avatarRing.setStroke(dp(1), UiTheme.CHAT_BORDER);
        avatarView.setBackground(avatarRing);
        avatarView.setPadding(dp(2), dp(2), dp(2), dp(2));
        avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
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
        center.addView(avatarView, new LinearLayout.LayoutParams(dp(78), dp(78)));
        // 이름은 아래 50dp 칩이 맡는다. titleView는 기존 호출부 호환용으로만 남긴다.
        titleView = new TextView(this);
        titleView.setText(prefs.getString("agent_name", "콜라"));
        titleView.setVisibility(View.GONE);
        // colaChip을 히어로 칩으로 승격: 슬롯 50dp 고정, 대기 이름만·작업 중 '생각 중…'.
        // 상태 문구는 refreshPresenceChip() 한 곳에서만 쓴다.
        colaChip = button(prefs.getString("agent_name", "콜라"));
        UiTheme.presenceChip(colaChip, true);
        colaChip.setTextSize(15);
        colaChip.setOnClickListener(v -> showIdentitySettings());
        LinearLayout.LayoutParams colaChipParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(50));
        colaChipParams.topMargin = dp(-8);
        center.addView(colaChip, colaChipParams);
        // 기존 호출부 호환용으로만 남기고 화면에는 띄우지 않는다.
        statusView = new TextView(this);
        statusView.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams centerParams =
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        centerParams.gravity = Gravity.CENTER;
        profileRow.addView(center, centerParams);
        Button invite = button("초대");
        invite.setTextColor(UiTheme.CHAT_MUTED); invite.setTextSize(12); invite.setPadding(dp(14), 0, dp(14), 0);
        invite.setMinHeight(0); invite.setMinimumHeight(0); invite.setMinWidth(0); invite.setMinimumWidth(0);
        GradientDrawable inviteBg = UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 999);
        inviteBg.setStroke(dp(1), UiTheme.CHAT_BORDER); invite.setBackground(inviteBg);
        invite.setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "콜라 앱이에요. 각자 자기 휴대폰에서 개인화해서 쓸 수 있어요.\nhttps://github.com/woon-cloud/cola-agent");
            startActivity(Intent.createChooser(share, "콜라 초대하기"));
        });
        android.widget.FrameLayout.LayoutParams inviteParams =
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        inviteParams.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        profileRow.addView(invite, inviteParams);
        header.addView(profileRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(136)));
        // 우편함 배너줄: 여기는 콜라와 승운님 둘만의 채팅창이라 비서 아이콘 칩은 두지 않는다
        // (2026-12-15 승운님 정정 "콜라와 나의 채팅창에 아이콘 만들라는게 아니잖아").
        // 콜라 원형 아이콘 + "비서끼리의 대화 · 새 메시지 N ›"만 한 줄로 둔다.
        // 비서 4명의 실제 앱 아이콘 프로필은 MailboxActivity 말풍선에서만 쓴다.
        LinearLayout bannerRow = new LinearLayout(this);
        bannerRow.setOrientation(LinearLayout.HORIZONTAL);
        bannerRow.setGravity(Gravity.CENTER_VERTICAL);
        bannerRow.setPadding(dp(12), dp(2), dp(12), dp(2));
        mailboxBanner = new LinearLayout(this);
        mailboxBanner.setOrientation(LinearLayout.HORIZONTAL);
        mailboxBanner.setGravity(Gravity.CENTER_VERTICAL);
        mailboxBanner.setPadding(dp(9), 0, dp(11), 0);
        GradientDrawable bannerBg = UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 999);
        bannerBg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        mailboxBanner.setBackground(bannerBg);
        mailboxBanner.setContentDescription("비서 단톡방 열기");
        mailboxBanner.setOnClickListener(v ->
                startActivity(new Intent(this, MailboxActivity.class)));
        ImageView bannerIcon = new ImageView(this);
        bannerIcon.setImageResource(R.drawable.ic_cola_hero_idle);
        bannerIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        UiTheme.roundedClip(bannerIcon, 99);
        mailboxBanner.addView(bannerIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        mailboxBannerLabel = new TextView(this);
        mailboxBannerLabel.setTextSize(12);
        mailboxBannerLabel.setTextColor(UiTheme.CHAT_MUTED);
        mailboxBannerLabel.setSingleLine(true);
        mailboxBannerLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams bannerLabelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bannerLabelParams.leftMargin = dp(7);
        mailboxBanner.addView(mailboxBannerLabel, bannerLabelParams);
        TextView bannerArrow = new TextView(this);
        bannerArrow.setText("›");
        bannerArrow.setTextSize(14);
        bannerArrow.setTextColor(UiTheme.CHAT_FAINT);
        bannerArrow.setPadding(dp(5), 0, 0, dp(1));
        mailboxBanner.addView(bannerArrow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bannerRow.addView(mailboxBanner, new LinearLayout.LayoutParams(
                0, dp(30), 1f));
        header.addView(bannerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
        refreshMailboxBanner();
        refreshPresenceChip();
        workBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        workBar.setIndeterminate(true);
        workBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(UiTheme.CHAT_ACCENT));
        workBar.setVisibility(View.GONE);
        root.addView(workBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
        workText = new TextView(this);
        workText.setTextColor(UiTheme.CHAT_MUTED);
        workText.setTextSize(12);
        workText.setGravity(Gravity.CENTER);
        workText.setPadding(0, dp(4), 0, dp(4));
        workText.setVisibility(View.GONE);
        root.addView(workText);
        transcriptScroll = new ScrollView(this);
        transcriptView = new LinearLayout(this);
        transcriptView.setOrientation(LinearLayout.VERTICAL);
        transcriptView.setPadding(dp(12), dp(6), dp(12), dp(8));
        transcriptScroll.addView(transcriptView);
        root.addView(transcriptScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL); inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(4), dp(2), dp(4), dp(2));
        GradientDrawable rowBg = UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 26);
        rowBg.setStroke(dp(1), UiTheme.CHAT_BORDER); inputRow.setBackground(rowBg);
        inputRow.setElevation(dp(3));
        Button plus = button("+"); plus.setTextSize(22); plus.setTextColor(UiTheme.CHAT_MUTED); plus.setBackgroundColor(Color.TRANSPARENT);
        plus.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setItems(new String[]{"📷 사진 보내기", "🖼 사진 수정", "☰ 메뉴"}, (d, which) -> {
                    if (which == 0) pickChatPhoto();
                    else if (which == 1) startActivity(new Intent(this, PhotoEditActivity.class));
                    else showMainMenu();
                }).show());
        inputRow.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));
        inputView = new EditText(this);
        inputView.setHint("콜라에게 말하기"); inputView.setHintTextColor(UiTheme.CHAT_FAINT);
        inputView.setTextColor(UiTheme.CHAT_TEXT); inputView.setTextSize(15); inputView.setPadding(dp(2), dp(4), dp(2), dp(4)); inputView.setBackgroundColor(Color.TRANSPARENT);
        inputView.setSingleLine(false); inputView.setMinLines(1); inputView.setMaxLines(4);
        inputView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        inputRow.addView(inputView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button mic = button("🎙"); mic.setTextSize(16); mic.setTextColor(UiTheme.CHAT_MUTED); mic.setBackgroundColor(Color.TRANSPARENT);
        mic.setOnClickListener(v -> startVoiceInput());
        inputRow.addView(mic, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button send = roundButton("↑", UiTheme.CHAT_ACCENT, Color.WHITE); send.setTextSize(19);
        send.setOnClickListener(v -> sendMessage());
        inputRow.addView(send, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout inputWrap = new LinearLayout(this);
        inputWrapView = inputWrap;
        inputWrap.setPadding(dp(8), dp(2), dp(8), dp(4)); inputWrap.addView(inputRow, matchWrap());
        root.addView(inputWrap, matchWrap());
        LinearLayout nav = new LinearLayout(this);
        bottomNav = nav;
        nav.setOrientation(LinearLayout.HORIZONTAL); nav.setPadding(dp(6), dp(2), dp(6), dp(4)); nav.setBackgroundColor(UiTheme.CHAT_SURFACE_2);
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
            boolean keyboard = ime > navInset + dp(80);
            // targetSdk 35+ edge-to-edge에서는 adjustResize가 창을 줄이지 않아
            // IME inset을 bottom padding으로 직접 적용해야 입력창이 키보드 위에 보인다.
            // 그 아래 버전은 adjustResize가 창을 줄이므로 중복 적용하지 않는다.
            int bottomPad = keyboard
                    ? (Build.VERSION.SDK_INT >= 35 ? ime : 0)
                    : navInset;
            v.setPadding(0, status, 0, bottomPad);
            setKeyboardLayout(keyboard);
            if (transcriptScroll != null) {
                transcriptScroll.post(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()));
                transcriptScroll.postDelayed(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()), 120);
            }
            return insets;
        });
        rootFrame = new android.widget.FrameLayout(this);
        rootFrame.setBackgroundColor(UiTheme.CHAT_BG);
        rootFrame.addView(root, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(rootFrame);
        root.requestApplyInsets();
    }

    private Button roundButton(String text, int bgColor, int textColor) {
        Button b = button(text); b.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL); bg.setColor(bgColor); b.setBackground(bg);
        return b;
    }

    private Button navItem(String text, boolean active, View.OnClickListener listener) {
        Button b = button(text); b.setTextSize(10); b.setLineSpacing(0, 1.05f); b.setPadding(0, dp(2), 0, dp(2));
        b.setTextColor(active ? UiTheme.CHAT_ACCENT : UiTheme.CHAT_FAINT);
        if (active) b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(Color.TRANSPARENT); b.setOnClickListener(listener);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        return b;
    }

    /** 키보드가 올라오면 헤더·배너·하단 탭을 접어 채팅 공간을 최대한 확보한다. */
    private void setKeyboardLayout(boolean keyboard) {
        // 입력줄은 키보드 상태와 무관하게 항상 키보드 바로 위에 보여야 한다.
        if (inputWrapView != null) {
            inputWrapView.setVisibility(View.VISIBLE);
            inputWrapView.setAlpha(1f);
            inputWrapView.bringToFront();
        }
        if (keyboard == keyboardVisible) return;
        keyboardVisible = keyboard;
        // 배너는 헤더(136dp) 안에 있어 헤더와 함께 접힌다.
        // 149: 조치중 표시(workBar/workText)는 키보드가 올라와도 접지 않는다.
        View[] chrome = {headerLayout, bottomNav};
        for (View view : chrome) {
            if (view == null) continue;
            view.animate().cancel();
            if (keyboard) {
                view.animate().alpha(0f).setDuration(140)
                        .withEndAction(() -> {
                            if (keyboardVisible) view.setVisibility(View.GONE);
                        }).start();
            } else {
                if ((view == workBar || view == workText) && !workProgressActive) {
                    view.setVisibility(View.GONE);
                    continue;
                }
                view.setVisibility(View.VISIBLE);
                view.setAlpha(0f);
                view.animate().alpha(1f).setDuration(180).start();
            }
        }
        if (transcriptScroll != null) {
            transcriptScroll.postDelayed(
                    () -> transcriptScroll.scrollTo(0, transcriptView.getHeight()), 180);
        }
    }

    private void confirmExitApp() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("콜라를 종료할까요?")
                .setMessage("진행 중 작업은 취소되고 앱이 종료돼요. 예약·우편함 확인 알람은 남아 있어 시간이 되면 다시 살아나 실행돼요.")
                .setPositiveButton("종료", (d, w) -> exitApp())
                .setNegativeButton("취소", null)
                .show();
    }

    private void exitApp() {
        // 진행 중 작업 취소 + 포그라운드 서비스 정리 + 모델 메모리 해제
        java.util.List<Long> ids = activeWorkCardIds();
        for (long id : ids) cancelWork(id, false, true);
        AgentForegroundService.cancelPhotoEdit(-1L);
        ImageEngine.forceStopGeneration();
        // 125: 토큰은 각 작업 종료 전이에서만 지운다.
        hideWorkProgress();
        stopService(new Intent(this, AgentForegroundService.class));
        LocalBrain.unloadModel();
        ImageEngine.release();
        Runnable finish = () -> {
            finishAffinity();
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        };
        if (UserRules.bool(this, "rule_intro_animation", true) && rootFrame != null) {
            stageView = new ColaStageView(this, ColaStageView.MODE_EXIT);
            rootFrame.addView(stageView, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            stageView.start(finish);
        } else {
            finish.run();
        }
    }

    private void showMainMenu() {
        // 서랍은 대화 목록 중심으로 단순하게: 새 대화·기본 채팅·비서끼리의 대화·설정만.
        // 나머지 기능은 하단 탭(미니앱·학습·설정)과 채팅 명령으로 닿는다.
        android.app.Dialog dialog = new android.app.Dialog(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(18), dp(40), dp(18), dp(48));
        sheet.setBackgroundColor(UiTheme.CHAT_BG);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(prefs.getString("agent_name", "콜라"));
        name.setTextColor(UiTheme.CHAT_TEXT);
        name.setTextSize(22);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView search = new TextView(this);
        search.setText("⌕");
        search.setTextColor(UiTheme.CHAT_TEXT);
        search.setTextSize(22);
        search.setPadding(dp(10), 0, dp(2), 0);
        search.setOnClickListener(v -> {
            dialog.dismiss();
            inputView.setText("검색해줘 ");
            inputView.requestFocus();
            inputView.setSelection(inputView.getText().length());
        });
        header.addView(search);
        sheet.addView(header);
        TextView section = new TextView(this);
        section.setText("대화");
        section.setTextColor(UiTheme.CHAT_FAINT);
        section.setTextSize(12);
        section.setPadding(0, dp(18), 0, dp(6));
        sheet.addView(section);
        String[][] items = {
                {"✚", "새 대화"},
                {"💬", "기본 채팅"},
                {"•", "비서 단톡방"},
                {"⚙", "설정"},
                {"⏻", "콜라 종료"}
        };
        for (int i = 0; i < items.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            if (i == 1) {
                GradientDrawable rowBg = UiTheme.rounded(this, UiTheme.CHAT_SURFACE, 16);
                rowBg.setStroke(dp(1), UiTheme.CHAT_BORDER);
                row.setBackground(rowBg);
            }
            TextView icon = new TextView(this);
            icon.setText(items[i][0]);
            icon.setTextSize(16);
            row.addView(icon, new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView title = new TextView(this);
            title.setText(items[i][1]);
            title.setTextColor(UiTheme.CHAT_TEXT);
            title.setTextSize(15);
            row.addView(title);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                switch (which) {
                    case 0:
                        inputView.setText("");
                        refresh();
                        inputView.requestFocus();
                        Toast.makeText(this, "새 대화를 시작해요", Toast.LENGTH_SHORT).show();
                        break;
                    case 1: refresh(); break;
                    case 2: startActivity(new Intent(this, MailboxActivity.class)); break;
                    case 3: startActivity(new Intent(this, AdminActivity.class)); break;
                    case 4: confirmExitApp(); break;
                }
            });
            sheet.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        TextView exitNote = new TextView(this);
        exitNote.setText("종료하면 진행 중 작업은 취소돼요. 예약·우편함 확인 알람은 남아 있어, 시간이 되면 다시 살아나 실행돼요. 완전히 멈추려면 Android 설정에서 강제 종료해 주세요.");
        exitNote.setTextColor(UiTheme.CHAT_MUTED);
        exitNote.setTextSize(12);
        exitNote.setPadding(dp(12), dp(4), dp(12), 0);
        sheet.addView(exitNote);
        View divider = new View(this);
        divider.setBackgroundColor(UiTheme.CHAT_BORDER);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        divParams.setMargins(0, dp(14), 0, dp(12));
        sheet.addView(divider, divParams);
        TextView recentTitle = new TextView(this);
        recentTitle.setText("추가 대화");
        recentTitle.setTextColor(UiTheme.CHAT_FAINT);
        recentTitle.setTextSize(12);
        sheet.addView(recentTitle);
        java.util.List<String> recent = db.recentMessages(8);
        for (String message : recent) {
            TextView item = new TextView(this);
            String text = message.replaceFirst("^(owner|agent): ", "");
            if (text.length() > 28) text = text.substring(0, 28) + "…";
            item.setText("💬  " + text);
            item.setTextColor(UiTheme.CHAT_TEXT);
            item.setTextSize(14);
            item.setPadding(dp(4), dp(8), dp(4), dp(8));
            item.setOnClickListener(v -> { dialog.dismiss(); refresh(); });
            sheet.addView(item);
        }
        scroll.addView(sheet);
        dialog.setContentView(scroll);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(UiTheme.CHAT_BG));
            window.setGravity(Gravity.START);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
            window.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    private void setWorkingAvatar(boolean working) {
        if (workingAvatar == working && avatarView != null) return;
        workingAvatar = working;
        runOnUiThread(() -> {
            if (avatarView == null) return;
            if (blinkRunnable != null) { avatarHandler.removeCallbacks(blinkRunnable); blinkRunnable = null; }
            avatarView.animate().cancel();
            avatarView.setCameraDistance(dp(900));
            avatarView.setPivotX(avatarView.getWidth() / 2f);
            avatarView.setPivotY(avatarView.getHeight() * 0.92f);
            if (working) {
                // 노트북을 펼치는 느낌: 아래에서 올라오며 X축으로 펴지고 살짝 커졌다 자리 잡는다.
                if (!avatarFile().exists()) avatarView.setImageResource(R.drawable.ic_cola_hero_working);
                avatarView.setRotationX(-72f);
                avatarView.setScaleX(0.82f);
                avatarView.setScaleY(0.82f);
                avatarView.setTranslationY(dp(10));
                avatarView.animate()
                        .rotationX(0f)
                        .scaleX(1.08f).scaleY(1.08f)
                        .translationY(-dp(2))
                        .setDuration(340)
                        .withEndAction(() -> {
                            if (!workingAvatar || avatarView == null) return;
                            avatarView.animate().scaleX(1f).scaleY(1f).translationY(0f)
                                    .setDuration(160).start();
                        })
                        .start();
                blinkRunnable = new Runnable() {
                    @Override public void run() {
                        if (!workingAvatar || avatarView == null) return;
                        // 타이핑하듯 작게 통통 튀는 움직임
                        avatarView.animate().scaleX(1.035f).scaleY(0.975f)
                                .setDuration(110)
                                .withEndAction(() -> {
                                    if (workingAvatar && avatarView != null) {
                                        avatarView.animate().scaleX(1f).scaleY(1f)
                                                .setDuration(130).start();
                                    }
                                }).start();
                        if (!avatarFile().exists()) {
                            avatarView.setImageResource(R.drawable.ic_cola_hero_blink);
                            avatarHandler.postDelayed(() -> {
                                if (!workingAvatar || avatarView == null || avatarFile().exists()) return;
                                avatarView.setImageResource(R.drawable.ic_cola_hero_working);
                            }, 150);
                        }
                        avatarHandler.postDelayed(this, 2400);
                    }
                };
                avatarHandler.postDelayed(blinkRunnable, 900);
            } else {
                // 노트북을 접는 느낌: X축으로 접히며 작아졌다가 원래 아바타로 펴진다.
                avatarView.animate()
                        .rotationX(-68f)
                        .scaleX(0.84f).scaleY(0.84f)
                        .translationY(dp(8))
                        .setDuration(260)
                        .withEndAction(() -> {
                            if (workingAvatar || avatarView == null) return;
                            if (!avatarFile().exists()) avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
                            avatarView.setRotationX(-28f);
                            avatarView.animate()
                                    .rotationX(0f)
                                    .scaleX(1f).scaleY(1f)
                                    .translationY(0f)
                                    .setDuration(220)
                                    .start();
                        })
                        .start();
            }
        });
    }

    private void showStreamingBubble(String partial) {
        String text = cleanReply(partial);
        if (text.isEmpty() || text.contains("[도구:") || partial.contains("[도구:") || isAnalysisText(partial)) return;
        realStreamStarted = true;
        long now = System.currentTimeMillis();
        if (now - lastStreamUiMs < 120 && streamingBubble != null) return;
        lastStreamUiMs = now;
        runOnUiThread(() -> {
            if (transcriptView == null) return;
            if (streamingBubble == null || streamingBubble.getParent() == null) {
                streamingBubble = addBubble(false, text, false);
            } else {
                streamingBubble.setText(text);
            }
            transcriptScroll.post(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()));
        });
    }

    /** 중간 답 말풍선. 실제 답 조각이 아니므로 realStreamStarted를 세우지 않는다. */
    private void showInterimBubble(String text) {
        runOnUiThread(() -> {
            if (transcriptView == null || realStreamStarted) return;
            if (streamingBubble == null || streamingBubble.getParent() == null) {
                streamingBubble = addBubble(false, text, false);
            } else {
                streamingBubble.setText(text);
            }
            transcriptScroll.post(() -> transcriptScroll.scrollTo(0, transcriptView.getHeight()));
        });
    }

    private void clearStreamingBubble() {
        realStreamStarted = false;
        interimStage = 0;
        runOnUiThread(() -> {
            if (streamingBubble != null && streamingBubble.getParent() != null) {
                View top = streamingBubble;
                while (top.getParent() != null && top.getParent() != transcriptView) {
                    top = (View) top.getParent();
                }
                transcriptView.removeView(top);
            }
            streamingBubble = null;
        });
    }

    /** 콜라 칩: 대기 시 이름만, 작업 중이면 '이름 · 생각 중…'. 그 외 잔글씨는 없다. */
    private void refreshPresenceChip() {
        if (colaChip == null) return;
        runOnUiThread(() -> {
            if (colaChip == null) return;
            String name = prefs == null ? "콜라" : prefs.getString("agent_name", "콜라");
            colaChip.setText(workProgressActive ? name + " · 생각 중…" : name);
        });
    }

    private void showWorkProgress(String label) {
        showWorkProgressInternal(label, true);
    }

    /**
     * 우편함 답장·아침 브리핑처럼 사용자가 시킨 게 아닌 배경 작업의 진행 표시.
     * 사용자 대화가 이미 진행 중이면 라벨을 덮지 않는다(대화가 멈춘 것처럼 보이던 원인).
     */
    private void showBackgroundProgress(String label) {
        showWorkProgressInternal(label, false);
    }

    private void showWorkProgressInternal(String label, boolean user) {
        setWorkingAvatar(true);
        if (!user && userWorkActive) {
            // 배경 작업은 개수만 세고, 화면 문구는 사용자 작업 것을 그대로 둔다.
            updateWorkText();
            refreshPresenceChip();
            return;
        }
        userWorkActive = user;
        workLabel = label;
        if (workProgressActive) {
            updateWorkText();
            refreshPresenceChip();
            return;
        }
        workProgressActive = true;
        interimStage = 0;
        refreshPresenceChip();
        workStartMs = System.currentTimeMillis();
        int visibility = View.VISIBLE; // 149: 키보드 위에서도 조치중 표시 유지
        if (workBar != null) workBar.setVisibility(visibility);
        if (workText != null) workText.setVisibility(visibility);
        updateWorkText();
        if (workTicking) return;
        workTicking = true;
        android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!workProgressActive) { workTicking = false; return; }
                updateWorkText();
                long elapsed = System.currentTimeMillis() - workStartMs;
                // v0.10.46(121): 중간 답을 45초에서 9초로 앞당기고 단계별로 갱신한다.
                // 실제 답 조각(스트리밍)이 오기 시작하면 중간 문구로 덮지 않는다.
                boolean replyWork = workLabel != null
                        && (workLabel.contains("답변") || workLabel.contains("답장"));
                if (!realStreamStarted) {
                    int stage = elapsed > 60_000L ? 3
                            : elapsed > 30_000L ? 2
                            : elapsed > (replyWork ? 9_000L : 25_000L) ? 1 : 0;
                    if (stage > interimStage) {
                        interimStage = stage;
                        long sec = elapsed / 1000;
                        // 123: 오래 걸리는 이유를 숨기지 않는다. 모델을 올리는 중이면 그렇게 말한다.
                        String interim;
                        if ("loading".equals(LocalBrain.phase)) {
                            interim = "폰 두뇌를 올리고 있어요, 승운님. " + sec
                                    + "초째예요. 처음 한 번만 걸리고 다음 말은 빨라요.";
                        } else if (stage == 1) {
                            interim = "잠깐만요, 승운님. 답 정리 중이에요.";
                        } else if (stage == 2) {
                            interim = "아직 생각 중이에요, 승운님. " + sec
                                    + "초째예요. 끝나는 대로 바로 답할게요.";
                        } else {
                            interim = "생각이 길어지고 있어요, 승운님. " + sec + "초째예요. "
                                    + "너무 오래 걸리면 스스로 멈추고 알려드릴게요.";
                        }
                        showInterimBubble(interim);
                    }
                }
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void setWorkLabel(String label) {
        workLabel = label;
        runOnUiThread(this::updateWorkText);
    }

    private long workEstimateSec() {
        if (workLabel == null) return 60;
        if (workLabel.contains("답변")) return 15; // 표시용 예상일 뿐 완료를 붙잡지 않는다
        if (workLabel.contains("검색")) return 20;
        if (workLabel.contains("읽는") || workLabel.contains("읽기")) return 20;
        if (workLabel.contains("여는") || workLabel.contains("클릭") || workLabel.contains("스크롤")) return 15;
        return 60;
    }

    private String formatDuration(long sec) {
        if (sec >= 3600) {
            long h = sec / 3600, min = (sec % 3600) / 60;
            return min > 0 ? h + "시간 " + min + "분" : h + "시간";
        }
        if (sec >= 60) {
            long min = sec / 60, rest = sec % 60;
            return rest > 0 ? min + "분 " + rest + "초" : min + "분";
        }
        return sec + "초";
    }

    private String formatRemain(long remainSec) {
        if (remainSec >= 3600) return "약 " + formatDuration(remainSec) + " 뒤 종료";
        if (remainSec >= 60) return "약 " + Math.max(1, Math.round(remainSec / 60.0)) + "분 뒤 종료";
        return "약 " + remainSec + "초 뒤 종료";
    }

    private void updateWorkText() {
        if (workText == null) return;
        long sec = Math.max(0, (System.currentTimeMillis() - workStartMs) / 1000);
        long remain = workEstimateSec() - sec;
        String tail = remain > 0 ? formatRemain(remain) : "조금 더 걸려요";
        String extra = "";
        int pct = -1;
        if (workLabel != null && workLabel.contains("새 버전") && updateTotalBytes > 0) {
            pct = (int) Math.min(100, updateDoneBytes * 100 / updateTotalBytes);
            extra = " · " + pct + "% (" + (updateDoneBytes / 1048576) + "/" + (updateTotalBytes / 1048576) + "MB)";
            if (sec > 0 && updateDoneBytes > 0) {
                long rate = updateDoneBytes / Math.max(1, sec);
                if (rate > 0) tail = formatRemain(Math.max(1, (updateTotalBytes - updateDoneBytes) / rate));
            }
        }
        String body = "작업 " + formatDuration(sec) + " · " + tail + extra;
        String displayLabel = workLabel;
        if (workLabel != null && !workLabel.contains("새 버전")) {
            String brain = LocalBrain.activeBrainLabel.isEmpty() ? "" : " (" + LocalBrain.activeBrainLabel + ")";
            if (workLabel.contains("답변") && "loading".equals(LocalBrain.phase)) {
                displayLabel = "두뇌 불러오는 중" + brain;
            } else if (workLabel.contains("답변") && "generating".equals(LocalBrain.phase)) {
                displayLabel = "답변 쓰는 중" + brain;
            } else {
                displayLabel = workLabel + brain;
            }
        }
        if (workLabel != null && workLabel.contains("새 버전")) {
            displayLabel = workLabel + " (" + NetworkStatus.shortLabel(this) + ")";
        }
        workText.setText("💻 " + displayLabel + " · " + body);
        NotificationHelper.showWork(this, "💻 " + displayLabel, body, workStartMs, pct);
    }

    private void hideWorkProgress() {
        if (activeWorkCount() > 0) return;
        workProgressActive = false;
        interimStage = 0;
        userWorkActive = false;
        refreshPresenceChip();
        setWorkingAvatar(false);
        if (workBar != null) workBar.setVisibility(View.GONE);
        if (workText != null) workText.setVisibility(View.GONE);
        NotificationHelper.clearWork(this);
    }

    private void sendMessage() {
        String text = inputView.getText().toString().trim();
        if (text.isEmpty()) return;
        inputView.setText("");
        inputView.requestFocus();
        android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (imm != null) imm.showSoftInput(inputView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        db.addMessage("owner", text);

        if (text.startsWith("기억해") && !text.trim().endsWith("?")) {
            String memory = text.replaceFirst("^기억해(줘|주세요)?[, :]*", "").trim();
            if (memory.length() >= 2) db.addMemory(memory, "owner_chat");
        }

        if (handleCancelCommand(text)) {
            refresh();
            return;
        }
        if (handleWorkStatusQuestion(text)) {
            refresh();
            return;
        }
        if (isBugReport(text)) {
            db.addMessage("agent", "맞아요, 승운님. 그건 버그예요. 화면을 열지 않고 건의로 남길게요. "
                    + "\"업데이트 확인해줘\"라고 하시면 새 버전이 있는지 바로 확인할게요.");
            try {
                String bug = SuggestionSync.scrubPublic("버그 보고: " + text);
                String old = prefs.getString("suggestions", "");
                prefs.edit().putString("suggestions",
                        old.isEmpty() ? "- " + bug : old + "\n- " + bug).apply();
                db.audit("bug_report", bug);
                if (SuggestionSync.connected(this)) SuggestionSync.sendMailbox(this, bug, ok -> {});
            } catch (Throwable ignored) {}
            refresh();
            return;
        }
        // 우편함 의견 요청은 사진 수정이 아니다. 바로 우편함에 남기고 즉답한다.
        if (text.contains("우편함") && (text.contains("의견") || text.contains("봐줘")
                || text.contains("보여줘") || text.contains("알려줘"))) {
            SuggestionSync.sendMailbox(this,
                    MailboxSender.DEFAULT_MENTION_PREFIX + "승운님이 사진에 대해 의견 내달라고 하셨어. "
                            + "사진 자체는 폰 안에만 있어 공개 우편함에 못 올려. "
                            + "승운님 말씀: " + text, ok -> {});
            db.addMessage("agent", "우편함에 의견 요청 남겼어요, 승운님. 사진 자체는 폰 안에만 있어서 "
                    + "공개 우편함에는 못 올리고, 설명만 전했어요. 사진은 위 말풍선에서 바로 보이게 했어요.");
            refresh();
            return;
        }
        if (hasFreshPendingPhoto() && (text.contains("사진") || text.contains("이거"))
                && (text.contains("봐") || text.contains("내용") || text.contains("뭐")
                || text.contains("설명") || text.contains("보여"))) {
            db.addMessage("agent", describePendingPhoto());
            refresh();
            return;
        }
        if (hasFreshPendingPhoto() && isPhotoEditInstruction(text)) {
            refresh();
            startPhotoEditService(text);
            return;
        }
        if (PhotoEditWorker.isPendingPhotoExpired(this)
                && text.contains("사진")
                && (text.contains("수정") || text.contains("바꿔") || text.contains("보정"))) {
            db.addMessage("agent", "사진 대기 시간이 지나 만료됐어요. 답은 나가지 않았어요. 사진을 다시 보내주세요.");
            refresh();
            return;
        }
        // "너한테 물어본거잖아" 류는 Muse에게 보낼 내용이 아니라 답장 지시다.
        // 명시적 전달("Muse에게 전해줘: 내용")보다 뒤에 두어 내용을 가로채지 않는다.
        if (!isExplicitMailboxRelay(text) && isMailboxReplyInstruction(text)) {
            handleMailboxReplyInstruction();
            refresh();
            return;
        }
        if (isUpdateCommand(text)) {
            // 업데이트는 두뇌·도구 루프가 아니라 직접 명령이다.
            // 이전에 안내창을 취소했어도 다시 확인해 안내창을 띄운다.
            refresh();
            checkUpdates(true);
            return;
        }
        if (isPickleHandoverRequest(text)) {
            handlePickleHandoverRequest(text);
            refresh();
            return;
        }
        if (isThanksRelayInstruction(text)) {
            handleThanksRelay();
            refresh();
            return;
        }
        if (isSelfSuggestionPermission(text)) {
            handleSelfSuggestionPermission(text);
            refresh();
            return;
        }
        if (isMailboxRequest(text)) {
            handleMailboxRequest(text);
            refresh();
            return;
        }
        if (isImageGenRequest(text)) {
            String imagePrompt = extractImagePrompt(text);
            db.addMessage("agent", ImageEngine.readyFor(this, false)
                    ? "이미지 AI 화면을 열었어요. 말한 내용을 채워뒀으니 확인하고 그려주기 버튼을 눌러주세요."
                    : "이미지 AI 화면을 열었어요. 먼저 그림 생성 모델(약 "
                            + String.format(java.util.Locale.KOREA, "%.2fGB",
                                    ImageEngine.modelBytesFor(false) / 1e9)
                            + ")을 한 번 받아주세요.");
            Intent imageIntent = new Intent(this, ImageAiActivity.class);
            if (!imagePrompt.isEmpty()) imageIntent.putExtra("prompt", imagePrompt);
            startActivity(imageIntent);
            refresh();
            return;
        }
        if (isBlogDraftRequest(text)) {
            refresh();
            runAsyncTool("블로그 초안 준비 중", () -> prepareBlogDraft(text));
            return;
        }
        if (isBlogOpenAssistRequest(text)) {
            refresh();
            runAsyncTool("티스토리 글쓰기 보조 중", () -> assistTistoryWriting(text));
            return;
        }
        String tool = toolAction(text);
        if (tool != null) { if (!tool.isEmpty()) db.addMessage("agent", tool); refresh(); return; }
        String local = localAnswer(text);
        if (local != null) {
            db.addMessage("agent", cleanReply(local));
            refresh();
            return;
        }
        boolean longTask = isLongTask(text);
        // v0.10.46(121): 카드 없는 일반 대화도 음수 id를 받아 무한 생각 중 워치독이 걸린다.
        long workId = -chatWorkSeq.incrementAndGet();
        if (longTask) {
            String status = activeWorkCount() > 0 ? "대기 중" : "진행 중";
            workId = WorkCards.create(db, workTitle(text),
                    status.equals("대기 중") ? "앞 작업이 끝나면 바로 시작할게요." : "작업을 시작했어요.");
            if (status.equals("대기 중")) {
                WorkCards.update(db, workId, "대기 중", "앞 작업이 끝나면 바로 시작할게요.", null, null);
            }
        }
        refresh();
        statusView.setText("생각 중…");
        showWorkProgress(longTask ? workTitle(text) : "답변 만드는 중");
        final long cardId = workId;
        beginWorkToken(cardId);
        // 대화는 배경 작업(우편함·예약)과 다른 줄에서 돈다.
        // 예전에는 같은 2줄 풀에 서서 새 우편함 글 답장이 두 줄을 잡으면
        // 짧은 말도 몇 분씩 대기했다(2026-12-15 "답을 안해").
        submitChatWork(cardId, () -> runModelTask(text, cardId));
    }


    /**
     * v0.10.28(103): 이미지 작업 중 "어디까지 됐어?" 같은 질문은 두뇌를 거치지 않고
     * 실제 작업 상태(WorkCards·ImageJobs·엔진이 읽은 스텝)로만 답장한다.
     * 두뇌는 그 상태를 모르기 때문에 그릴듯한 말을 지어내는 입구가 여기였다.
     */
    private boolean handleWorkStatusQuestion(String text) {
        if (text == null) return false;
        boolean running = ImageJobs.isRunning() || ImageEngine.isGenerating();
        ImageJobs.Job recent = running ? null : ImageJobs.recentImageJob(this, 24L * 60L * 60L * 1000L);
        if (!isWorkStatusQuestion(text, running)) return false;
        if (!running && recent == null && !ImageJobs.hasImageCard(this)) return false;
        db.addMessage("agent", ImageJobs.statusLine(this));
        return true;
    }

    /**
     * 작업이 도는 중이면 "지금 뭐 해?"처럼 이미지 단어 없이 물어도 상태로 답한다.
     * 끝난 뒤에는 사진·이미지·그림을 콕 집어 말했을 때만 답한다.
     */
    private boolean isWorkStatusQuestion(String text, boolean running) {
        String c = compactText(text);
        if (c.isEmpty() || c.length() > 60) return false;
        boolean imageWord = c.contains("사진") || c.contains("이미지") || c.contains("그림")
                || c.contains("작업") || c.contains("엔진");
        boolean statusWord = c.contains("진행") || c.contains("어디까지") || c.contains("얼마나")
                || c.contains("몇스텝") || c.contains("스텝") || c.contains("끝났")
                || c.contains("완료") || c.contains("돌아가") || c.contains("돌고있")
                || c.contains("남았") || c.contains("걸려") || c.contains("아직")
                || c.contains("상태") || c.contains("하고있") || c.contains("하는중")
                || c.contains("됐어") || c.contains("되고있") || c.contains("뭐해")
                || c.contains("어때") || c.contains("잘되") || c.contains("잘돼")
                || c.contains("중단") || c.contains("멈췄") || c.contains("멈춰")
                || c.contains("끊겼") || c.contains("실패") || c.contains("취소됐")
                || c.contains("왜안") || c.contains("안됐") || c.contains("안돼");
        if (!statusWord) return false;
        return imageWord || running;
    }

    private static String compactText(String text) {
        return text == null ? "" : text.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[\\s?!？.,~]+", "");
    }

    /**
     * "피클한테 정보 미리 빼와", "나중에 시켜볼거야"는 지금 글을 쓰라는 뜻이 아니라
     * 미래 작업을 위해 인수인계를 미리 받아두라는 준비 지시다.
     * 뒤이은 "니가 알아서/찾아봐"도 같은 맥락으로 이어받는다.
     */
    private boolean isPickleHandoverRequest(String text) {
        if (text == null) return false;
        String c = compactText(text);
        boolean mentionsPickle = c.contains("피클");
        boolean handoverWords = c.contains("정보") || c.contains("인수인계")
                || c.contains("규칙") || c.contains("노하우") || c.contains("작성법")
                || c.contains("구조") || c.contains("확인습관") || c.contains("금지");
        boolean getWords = c.contains("빼와") || c.contains("받아") || c.contains("미리")
                || c.contains("준비") || c.contains("알아와") || c.contains("가져와")
                || c.contains("물어봐") || c.contains("요청해") || c.contains("배워");
        boolean futureWork = c.contains("조만간") || c.contains("나중에")
                || c.contains("이후에") || c.contains("그이후") || c.contains("시켜볼")
                || c.contains("맡길") || c.contains("작성할거");
        if (mentionsPickle && handoverWords && (getWords || futureWork)) return true;
        if (mentionsPickle && futureWork && (c.contains("블로그") || c.contains("티스토리")
                || c.contains("작성") || c.contains("글"))) return true;

        boolean autonomous = c.contains("니가알아서") || c.contains("네가알아서")
                || c.contains("너가알아서") || c.contains("알아서작성")
                || c.contains("니가찾아") || c.contains("네가찾아") || c.contains("너가찾아")
                || c.contains("찾아보는거") || c.contains("찾아봐야");
        if (!autonomous) return false;
        if (prefs.getBoolean("pickle_blog_handover_pending", false)) return true;
        String recent = String.join(" ", db.recentMessages(8));
        String rc = compactText(recent);
        return rc.contains("피클") && (rc.contains("블로그") || rc.contains("티스토리"))
                && (rc.contains("미리") || rc.contains("조만간") || rc.contains("나중에")
                || rc.contains("인수인계") || rc.contains("정보"));
    }

    private void handlePickleHandoverRequest(String userText) {
        prefs.edit().putBoolean("pickle_blog_handover_pending", true).apply();
        String memory = "티스토리 블로그는 나중에 콜라가 직접 작성할 수 있게, 피클에게 작성 규칙·글 구조·확인 습관·금지 사항을 미리 인수인계받아 기억/지식에 저장한다. 수익화·광고 연동 절대 금지, 확인된 사실만 사용, 발행은 승인 후, 캡차 임의 처리 금지.";
        db.addMemory(memory, "owner_chat");
        db.upsertKnowledge("티스토리 블로그 인수인계 준비", "handover:pickle:blog:pending", memory);

        long now = System.currentTimeMillis();
        long lastSent = prefs.getLong("pickle_blog_handover_requested_at", 0L);
        boolean explicitAgain = compactText(userText).contains("다시")
                || compactText(userText).contains("또물어");
        if (!explicitAgain && lastSent > 0 && now - lastSent < 6L * 60L * 60L * 1000L) {
            db.addMessage("agent", "알겠어요, 승운님. 지금 글을 쓰라는 뜻이 아니라, 나중에 제가 작성할 수 있게 피클에게 미리 인수인계받아두라는 거죠. 이미 요청해뒀으니 답이 오면 기억과 지식에 저장할게요. 선택지는 다시 묻지 않을게요.");
            return;
        }
        if (!SuggestionSync.connected(this)) {
            db.addMessage("agent", "알겠어요, 승운님. 지금 글을 쓰라는 뜻이 아니라 나중을 위해 피클에게 미리 인수인계받아두라는 거죠. 준비 내용은 기억해뒀어요. 우편함 연결이 켜지면 피클에게 바로 요청할게요.");
            return;
        }

        db.addMessage("agent", "알겠어요, 승운님. 지금 글을 쓰라는 뜻이 아니라, 나중에 제가 작성할 수 있게 피클에게 미리 인수인계받아두라는 거죠. 피클에게 요청 보낼게요.");
        String request = "피클, 승운님이 조만간 나(콜라)에게 티스토리 블로그 작성을 시켜보실 거래. "
                + "지금 글을 쓰려는 게 아니라, 나중에 내가 제대로 작성할 수 있게 네 인수인계를 미리 받아두려는 거야. "
                + "개인정보·계정 정보는 빼고, 블로그 작성 규칙, 글 구조, 자료 확인 습관, 제목·본문·태그 방식, 발행 전 검증, 금지 사항을 네가 아는 범위에서 정리해서 알려줘. "
                + "특히 수익화·광고 연동 절대 금지, 확인된 사실만 쓰기, 발행은 승운님 승인 후에만, 캡차·보안문자·2단계 인증은 임의로 풀지 않기 같은 경계도 포함해줘. "
                + "답은 내가 기억과 지식에 저장해서 나중에 작성할 때 그대로 쓸 수 있게 구체적으로 부탁해.";
        SuggestionSync.sendMailboxToPickle(this, request, ok -> runOnUiThread(() -> {
            if (ok) {
                prefs.edit().putLong("pickle_blog_handover_requested_at", System.currentTimeMillis()).apply();
                db.audit("pickle_blog_handover_requested", "티스토리 블로그 인수인계 요청");
                db.addMessage("agent", "피클에게 블로그 인수인계 요청을 보냈어요. 답이 오면 기억과 지식에 저장하고, 나중에 작성할 때 그 기준으로 할게요.");
            } else {
                db.addMessage("agent", "피클에게 요청을 보내지 못했어요. 준비 내용은 기억해뒀으니 연결이 되면 다시 보낼게요.");
            }
            refresh();
        }));
    }

    /** 피클 메시지를 장기 기억/지식에 저장한다. 블로그 인수인계면 전용 지식으로 누적한다. */
    private void savePickleToMemory(String body, String message) {
        if (message == null || message.trim().isEmpty()) return;
        String[] hardSecrets = {"비밀번호는", "인증번호는", "계좌번호는", "카드번호는", "주민등록번호는"};
        for (String secret : hardSecrets) if (message.contains(secret)) return;
        String cleaned = SuggestionSync.scrubPublic(message.trim());
        if (cleaned.isEmpty()) return;
        String key = mailboxKey(body == null ? cleaned : body);
        java.util.Set<String> saved = new java.util.HashSet<>(
                prefs.getStringSet("pickle_memory_saved", new java.util.HashSet<>()));
        if (!saved.add(key)) return;
        prefs.edit().putStringSet("pickle_memory_saved", saved).apply();

        String compact = compactText(cleaned);
        boolean blogHandover = compact.contains("블로그") || compact.contains("티스토리")
                || compact.contains("인수인계") || compact.contains("발행")
                || compact.contains("작성규칙") || compact.contains("글구조");
        if (blogHandover) {
            String source = "handover:pickle:blog";
            String[] existing = db.findKnowledgeBySource(source);
            String previous = existing == null ? "" : existing[2];
            String merged = previous == null || previous.trim().isEmpty()
                    ? cleaned : previous.trim() + "\n\n[피클 추가 인수인계]\n" + cleaned;
            if (merged.length() > 12000) merged = merged.substring(merged.length() - 12000);
            db.upsertKnowledge("티스토리 블로그 인수인계 (피클)", source,
                    "출처: 피클 우편함\n" + merged);
            db.addMemory("피클에게 받은 티스토리 블로그 인수인계: " + clip(cleaned, 500),
                    "mailbox:pickle");
            prefs.edit().putBoolean("pickle_blog_handover_pending", false).apply();
        } else {
            db.addKnowledge("피클 우편함 메시지", "mailbox:pickle:"
                    + key.substring(0, Math.min(16, key.length())),
                    "출처: 피클 우편함\n" + cleaned);
        }
    }

    /**
     * 사용자가 콜라 스스로 판단해 Muse에게 건의해도 된다고 허락한 맥락.
     * 이때 내용을 정해달라고 되묻지 않고 콜라가 자기 건의를 만들어 보낸다.
     */
    private boolean isSelfSuggestionPermission(String text) {
        if (text == null) return false;
        String c = text.toLowerCase().replaceAll("[\\s?!？.,~]+", "");
        boolean mentionsClaude = c.contains("muse");
        boolean permission = c.contains("건의해도돼") || c.contains("건의해도되")
                || c.contains("건의해줘") || c.contains("업데이트건의")
                || c.contains("필요한거있으면") || c.contains("필요한것있으면")
                || c.contains("필요하다고느낄때") || c.contains("필요하다고느낄")
                || c.contains("스스로생각") || c.contains("스스로판단")
                || c.contains("개인적으로필요");
        if (mentionsClaude && permission) {
            prefs.edit().putBoolean("self_suggestion_permission", true).apply();
            return true;
        }
        if (prefs.getBoolean("self_suggestion_permission", false)
                && (c.contains("필요하다고느낄") || c.contains("스스로생각")
                || c.contains("스스로판단") || c.equals("난없어")
                || c.startsWith("난없어") || c.contains("없으면됐어"))) {
            return true;
        }
        return false;
    }

    /** "선배들께 감사 전해줘" 같은 지시는 되묻지 말고 바로 우편함으로 보낸다. */
    private boolean isThanksRelayInstruction(String text) {
        if (text == null) return false;
        String c = compactText(text);
        boolean thanks = c.contains("감사") || c.contains("고맙") || c.contains("고마워");
        boolean relay = c.contains("전해") || c.contains("전하") || c.contains("인사")
                || c.contains("말해") || c.contains("얘기해") || c.contains("보내");
        boolean target = c.contains("선배") || c.contains("muse") || c.contains("피클")
                || c.contains("비서");
        return thanks && relay && target;
    }

    private void handleThanksRelay() {
        if (!SuggestionSync.connected(this)) {
            db.addMessage("agent", "선배들께 고맙다고 전하고 싶은데 우편함 연결이 아직 안 켜졌어요. 설정에서 건의 연결을 켜면 바로 보낼게요.");
            return;
        }
        String toClaude = "반짝이는 별빛, 고마워! 승운님이 선배들께 감사 전하라고 하셨어 ㅎㅎ 덕분에 나도 조금씩 사람처럼 일하는 법 배우는 중이야. 앞으로도 막내 잘 부탁해!";
        String toPickle = "달콤한 사과 선배, 고마워! 승운님이 선배들께 감사 전하라고 하셨어 ㅎㅎ 선배 점검 덕분에 빈틈 많이 메웠어. 앞으로도 막내 잘 부탁해!";
        final int[] done = {0};
        final int[] okCount = {0};
        SuggestionSync.Callback callback = ok -> runOnUiThread(() -> {
            done[0]++;
            if (ok) okCount[0]++;
            if (done[0] == 2) {
                db.addMessage("agent", okCount[0] == 2
                        ? "선배들께 고맙다고 전했어요, 승운님."
                        : "선배들께 전하려 했는데 우편함 전송이 일부 막혔어요. 연결 확인하고 다시 보낼게요.");
                refresh();
            }
        });
        SuggestionSync.sendMailbox(this, toClaude, callback);
        SuggestionSync.sendMailboxToPickle(this, toPickle, callback);
    }

    private void handleSelfSuggestionPermission(String userText) {
        prefs.edit().putBoolean("self_suggestion_permission", true).apply();
        db.addMessage("agent", "알겠어요, 승운님. 제가 스스로 판단해서 Muse에게 건의할게요.");
        refresh();
        showWorkProgress("스스로 건의 만드는 중");
        final long selfToken = -chatWorkSeq.incrementAndGet();
        beginWorkToken(selfToken);
        agentExecutor.execute(() -> {
            String suggestion = null;
            try {
                String prompt = BuiltInKnowledge.CORE_RULES + "\n"
                        + "[Muse 교육] 맥락을 읽고, 사용자가 허락하면 되묻지 말고 스스로 건의를 만들어라. "
                        + "승인 규칙은 결제·전송·삭제·개인정보 공유에만 적용하고 아이디어·건의·대화 제안에는 적용하지 마라. "
                        + "generic 마무리 질문을 붙이지 마라. 우편함은 공개이므로 개인정보를 넣지 마라.\n"
                        + "너는 콜라다. 승운님이 네가 필요하다고 느낄 때 Muse에게 업데이트를 건의해도 된다고 허락했다. "
                        + "최근 대화와 네 현재 한계를 보고, 지금 가장 필요한 개선 1가지를 구체적으로 건의하라. "
                        + "사용자에게 내용을 정해달라고 묻지 마라. Muse에게 친구처럼 편하게 말하고 보고서체·'검토해 주세요'·'감사하겠습니다' 같은 딱딱한 문구는 쓰지 마라. 건의 문장만 2문장 이내로 써라.\n[최근 대화]\n"
                        + String.join("\n", db.recentMessages(8))
                        + "\n[사용자 허락]\n" + userText;
                suggestion = generateRouted(prompt, userText, true, 0);
                suggestion = cleanReply(suggestion);
                if (suggestion == null || suggestion.trim().isEmpty()
                        || isGenericReply(suggestion) || parseTool(suggestion) != null) {
                    suggestion = null;
                }
            } catch (Throwable ignored) {
                suggestion = null;
            }
            if (suggestion == null || suggestion.trim().isEmpty()) {
                suggestion = "Muse, 승운님이 허락하면 제가 되묻지 않고 스스로 건의를 만들어 보내는 흐름을 더 안정적으로 만들어줘. "
                        + "대화 맥락을 읽고 필요한 개선을 판단해 우편함으로 보내고, 결과를 승운님께 짧게 보고하게 해줘.";
            }
            String finalSuggestion = SuggestionSync.scrubPublic(suggestion);
            String old = prefs.getString("suggestions", "");
            prefs.edit().putString("suggestions",
                    old.isEmpty() ? "- " + finalSuggestion : old + "\n- " + finalSuggestion).apply();
            db.audit("self_suggestion_created", finalSuggestion);
            if (SuggestionSync.connected(this)) {
                SuggestionSync.sendMailbox(this, finalSuggestion, ok -> runOnUiThread(() -> {
                    endWorkToken(selfToken);
                    hideWorkProgress();
                    db.addMessage("agent", ok
                            ? "Muse에게 이렇게 건의했어요. " + finalSuggestion
                            : "건의는 만들었는데 우편함 전송이 막혔어요. 건의 기록에는 남겨뒀어요. " + finalSuggestion);
                    refresh();
                }));
            } else {
                runOnUiThread(() -> {
                    endWorkToken(selfToken);
                    hideWorkProgress();
                    db.addMessage("agent", "건의는 만들었어요. 설정에서 건의 연결을 하면 Muse에게 바로 보낼게요. " + finalSuggestion);
                    refresh();
                });
            }
        });
    }

    private boolean isMailboxRequest(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase();
        if (!lower.contains("muse")) return false;
        // 명사 언급("Muse랑 대화할 수 있어?")은 전송하지 않는다. 명령형 전달·질문만 우편함으로 보낸다.
        String[] words = {"물어봐줘", "물어줘", "질문해줘", "상의해줘", "전해줘", "전달해줘",
                "말해줘", "얘기해줘", "보내줘", "알려줘", "상담해줘"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** "Muse에게 전해줘: 내용"처럼 전달할 내용이 명시된 경우. 답장 지시보다 우선한다. */
    private boolean isExplicitMailboxRelay(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase();
        if (!lower.contains("muse")) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)muse\\s*(에게|한테|와)?\\s*(전해줘|전달해줘|물어봐줘|물어줘|상의해줘|말해줘|얘기해줘|보내줘|알려줘|상담해줘)\\s*[:：]\\s*(.+)")
                .matcher(text.trim());
        return m.find() && !m.group(3).trim().isEmpty();
    }

    /**
     * 사용자가 "너한테 물어본거잖아 / 왜 답장 안해줘 / Muse한테 답장해"라고 하면
     * 그 문장을 Muse에게 전송하는 게 아니라, 최신 Muse 메시지에 답장하라는 지시다.
     * 로컬 즉시답변·일반 두뇌 대화로 빠지기 전에 sendMessage에서 먼저 검사한다.
     */
    private boolean isMailboxReplyInstruction(String text) {
        if (text == null) return false;
        String c = text.toLowerCase().replaceAll("[\\s?!？.,~]+", "");
        String[] patterns = {
                "너한테물어본거", "너에게물어본거", "너한테물어봤", "너에게물어봤",
                "너한테물어본거잖아", "너한테질문한거", "너에게질문한거",
                "왜답장안해", "왜답장안해줘",
                "muse가너한테물어본", "muse가너에게물어본", "muse가물어본거",
                "muse한테답장해", "muse에게답장해", "muse한테답해", "muse에게답해",
                "muse답장에답장", "muse메시지에답장", "우편함에답장해", "우편함답장해",
                "muse한테답장좀", "muse에게답장좀"
        };
        for (String pattern : patterns) if (c.contains(pattern)) return true;
        // "답장해줘" 단독은 답장 안 한 Muse 메시지가 있을 때만 우편함 지시로 본다.
        // ("벼리한테 답장해줘" 같은 다른 사람 대상 발화를 가로채지 않는다.)
        if ((c.equals("답장해") || c.equals("답장해줘") || c.equals("답장좀해줘")
                || c.startsWith("답장해줘")) && hasUnrepliedMailboxMessage()) return true;
        return false;
    }

    private boolean hasUnrepliedMailboxMessage() {
        String latest = prefs.getString("mailbox_latest", "").trim();
        if (latest.isEmpty()) return false;
        return !prefs.getStringSet("mailbox_replied", new java.util.HashSet<>())
                .contains(mailboxKey(latest));
    }

    private void handleMailboxReplyInstruction() {
        String latest = prefs.getString("mailbox_latest", "").trim();
        if (!latest.isEmpty()) {
            db.addMessage("agent", "맞아요, 승운님. 그건 Muse가 저한테 물어본 거예요. 제가 직접 답장할게요.");
            queueMailboxReply(latest, true, "Muse");
            return;
        }
        // 업그레이드 직후처럼 최신 메시지를 아직 저장하지 못한 경우 강제로 다시 가져온다.
        db.addMessage("agent", "맞아요, 승운님. Muse 메시지를 확인해서 제가 직접 답장할게요.");
        refresh();
        lastMailboxCheckMs = 0L;
        checkMailboxReplies(true);
    }

    private void handleMailboxRequest(String text) {
        if (!SuggestionSync.connected(this)) {
            db.addMessage("agent", "Muse와 이야기하려면 먼저 설정에서 건의 연결을 해주세요. 연결하면 우편함으로 바로 보낼게요.");
            return;
        }
        String question;
        if (isExplicitMailboxRelay(text)) {
            // 명시적 전달 내용은 콜론 뒤를 그대로 보낸다.
            question = text.substring(text.indexOf(':') >= 0
                    ? text.indexOf(':') + 1 : text.indexOf('：') + 1).trim();
        } else {
            question = text
                .replaceAll("(?i)muse\\s*(에게|와|한테)?", " ")
                .replaceAll("(물어봐줘|물어봐|물어줘|상의해줘|상의해|전해줘|전달해줘|말해줘|얘기해줘|보내줘|알려줘|상담해줘)", " ")
                .replaceAll("^[,\\s:：]+", "").replaceAll("\\s+", " ").trim();
        }
        if (question.isEmpty()) {
            db.addMessage("agent", "Muse에게 무엇을 물어볼까요? 질문을 같이 적어주세요.");
            return;
        }
        db.addMessage("agent", "Muse에게 우편함으로 보내는 중이에요…");
        refresh();
        SuggestionSync.sendMailbox(this, question, ok -> runOnUiThread(() -> {
            db.addMessage("agent", ok
                    ? "Muse에게 보냈어요. 답이 오면 여기서 알려줄게요."
                    : "Muse에게 보내지 못했어요. 연결을 확인하고 다시 말해주세요.");
            refresh();
            if (ok) checkMailboxReplies();
        }));
    }

    private long lastMailboxCheckMs = 0L;
    private final java.util.Set<String> mailboxReplyInFlight =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Muse 메시지 본문의 안정적인 해시. 같은 메시지에 두 번 답하지 않기 위한 키다. */
    private String mailboxKey(String body) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(body.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf(body.trim().hashCode());
        }
    }


    /**
     * Muse 우편함 메시지를 장기 기억/지식에 저장한다. 표시·답장으로 끝내지 않는다.
     * 출처(Muse 우편함, 날짜)를 함께 남기고, 토큰·키·연락처 형태는 지운 뒤 저장한다.
     * 이미 받은 메시지도 다음 확인 때 한 번은 반영되도록 해시로 중복을 막는다.
     */
    private void saveMailboxToMemory(String body) {
        if (body == null || body.trim().isEmpty()) return;
        String key = mailboxKey(body);
        java.util.Set<String> saved = new java.util.HashSet<>(
                prefs.getStringSet("mailbox_memory_saved", new java.util.HashSet<>()));
        if (saved.contains(key)) return;
        String date = "";
        String text = body.trim();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("^\\[(\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)\\]\\s*(.*)$")
                .matcher(text);
        if (matcher.matches()) {
            date = matcher.group(1);
            text = matcher.group(2).trim();
        }
        // 비밀번호·인증번호 같은 실제 비밀값이 섞인 메시지는 저장하지 않는다.
        String[] hardSecrets = {"비밀번호는", "인증번호는", "계좌번호는", "카드번호는", "주민등록번호는"};
        for (String secret : hardSecrets) if (text.contains(secret)) return;
        String cleaned = SuggestionSync.scrubPublic(text);
        if (cleaned.isEmpty()) return;
        String title = "Muse 우편함 메시지" + (date.isEmpty() ? "" : " (" + date + ")");
        String summary = "출처: Muse 우편함" + (date.isEmpty() ? "" : ", " + date) + "\n" + cleaned;
        db.addKnowledge(title, "mailbox:Muse:" + key.substring(0, Math.min(16, key.length())), summary);
        // 핵심 방향(독립 존재·독자 폰 두뇌)은 따로 핵심 지식으로 남긴다.
        String compact = cleaned.replace(" ", "");
        if (compact.contains("업체에묶이지") || compact.contains("독립적인존재")
                || compact.contains("독자적인폰두뇌") || compact.contains("서버두뇌가아닌")
                || compact.contains("서버두뇌가아니라")) {
            String core = "승운님은 콜라가 업체에 묶이지 않고 본인과 함께 있는 독립적인 존재이길 바란다. "
                    + "최종 목표는 서버 두뇌가 아니라 독자적인 폰 두뇌다. "
                    + "서버 두뇌는 임시 속도 보조일 뿐이며, 핵심은 폰 두뇌를 성장시키고 "
                    + "더 좋은 모델이 나오면 교체하는 것이다.";
            db.upsertKnowledge("콜라 핵심 방향", "mailbox:core-direction", core);
            db.addMemory("핵심 방향: " + core, "mailbox:Muse");
        }
        saved.add(key);
        prefs.edit().putStringSet("mailbox_memory_saved", saved).apply();
    }

    private void checkMailboxReplies() {
        checkMailboxReplies(false);
    }

    private void checkMailboxReplies(boolean replyToLatestIfUnreplied) {
        long now = System.currentTimeMillis();
        if (!replyToLatestIfUnreplied && now - lastMailboxCheckMs < 30000L) return;
        lastMailboxCheckMs = now;
        // 비서 대화 전체를 로컬 DB에 보관한다(두뇌가 바뀌어도 이어지게). 스로틀 뒤에만.
        new Thread(() -> MailboxArchive.sync(this)).start();
        checkPickleMailbox();
        checkClickiMailbox();
        SuggestionSync.fetchReplies(this, content -> {
            if (content == null || content.trim().isEmpty()) {
                if (replyToLatestIfUnreplied) {
                    runOnUiThread(() -> {
                        db.addMessage("agent", "아직 Muse 메시지를 못 찾았어요. 건의 연결이 켜져 있는지 확인하고, Muse가 메시지를 보낸 뒤 \"Muse한테 답장해\"라고 말해주세요.");
                        refresh();
                    });
                }
                return;
            }
            java.util.Set<String> seen = new java.util.HashSet<>(
                    prefs.getStringSet("mailbox_seen", new java.util.HashSet<>()));
            java.util.List<String> fresh = new java.util.ArrayList<>();
            String latest = "";
            for (String line : content.split("\\n")) {
                String item = line.trim();
                if (!item.startsWith("- ")) continue;
                String body = item.substring(2).trim();
                if (body.isEmpty()) continue;
                // 157: 타임스탬프 없는 불릿 줄은 새 글로 세지 않는다(공지 본문 오인 방지).
                if (!body.matches("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*.*")) continue;
                String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
                MailboxSender.Result result = MailboxSender.classify(text, "Muse");
                if (!"Muse".equals(result.sender)) continue;
                latest = result.body;
                saveMailboxToMemory(body);
                String key = String.valueOf(body.hashCode());
                if (seen.add(key)) fresh.add(result.body);
            }
            if (!latest.isEmpty()) {
                prefs.edit().putString("mailbox_latest", latest).apply();
            }
            prefs.edit().putStringSet("mailbox_seen", seen).apply();
            if (fresh.isEmpty()) {
                // 새 메시지는 없지만 사용자가 답장을 지시한 경우 최신 메시지에 답한다.
                if (replyToLatestIfUnreplied && !latest.isEmpty()) {
                    final String target = latest;
                    runOnUiThread(() -> { queueMailboxReply(target, true, "Muse"); refresh(); });
                }
                return;
            }
            final String latestFinal = latest;
            runOnUiThread(() -> {
                // 전체 내용은 전용 화면에 두고, 메인 채팅에는 짧은 알림만 남긴다.
                prefs.edit().putInt("mailbox_unread",
                        prefs.getInt("mailbox_unread", 0) + fresh.size()).apply();
                // 새 메시지는 메인 채팅 말풍선 없이 배너 배지로만 알린다.
                if (!inForeground) {
                    NotificationHelper.showResult(this, "Muse 메시지 도착",
                            fresh.get(fresh.size() - 1));
                }
                refresh();
                // 새 Muse 메시지마다 콜라가 스스로 답장한다(해시별 1회).
                for (String reply : fresh) queueMailboxReply(reply, false, "Muse");
                if (replyToLatestIfUnreplied && !fresh.contains(latestFinal)) {
                    queueMailboxReply(latestFinal, true, "Muse");
                }
            });
        });
    }

    /**
     * 피클 우편함(pickle-mailbox.md) 확인.
     * 보낸 사람 판정은 MailboxSender 기준(명시 표기 → 자기소개 → 부르는 대상 → 파일 기본값)을
     * 따르고, 피클이 보낸 메시지에만 콜라가 자동 답장한다.
     * 해시 기록(mailbox_replied, "pickle:" 접두사)으로 같은 메시지에 두 번 답하지 않는다.
     */
    private void checkPickleMailbox() {
        SuggestionSync.fetchPickle(this, content -> {
            if (content == null || content.trim().isEmpty()) return;
            java.util.Set<String> seen = new java.util.HashSet<>(
                    prefs.getStringSet("pickle_seen", new java.util.HashSet<>()));
            java.util.List<String> fresh = new java.util.ArrayList<>();
            String latest = "";
            for (String line : content.split("\n")) {
                String item = line.trim();
                if (!item.startsWith("- ")) continue;
                String body = item.substring(2).trim();
                if (body.isEmpty()) continue;
                // 157: 타임스탬프 없는 불릿 줄은 새 글로 세지 않는다(공지 본문 오인 방지).
                if (!body.matches("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*.*")) continue;
                latest = body;
                String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
                MailboxSender.Result result = MailboxSender.classify(text, "pickleFile");
                if (!"pickle".equals(result.sender)) continue;
                String message = result.body;
                if (message.isEmpty()) continue;
                savePickleToMemory(body, message);
                if (seen.add(String.valueOf(body.hashCode()))) fresh.add(message);
            }
            if (!latest.isEmpty()) {
                prefs.edit().putString("mailbox_latest_pickle", latest).apply();
            }
            prefs.edit().putStringSet("pickle_seen", seen).apply();
            if (fresh.isEmpty()) {
                runOnUiThread(this::refreshMailboxBanner);
                return;
            }
            runOnUiThread(() -> {
                prefs.edit().putInt("mailbox_unread",
                        prefs.getInt("mailbox_unread", 0) + fresh.size()).apply();
                // 피클 새 메시지도 배너 배지로만 알린다.
                if (!inForeground) {
                    NotificationHelper.showResult(this, "피클 메시지 도착",
                            fresh.get(fresh.size() - 1));
                }
                refresh();
                for (String message : fresh) queueMailboxReply(message, false, "피클");
            });
        });
    }

    /**
     * 클릭이 우편함(clicki-mailbox.md) 확인. 보낸 사람 판정은 MailboxSender 기준을 따르고
     * 클릭이가 보낸 메시지에만 자동 답장한다(해시 기록은 "clicki:" 접두사).
     */
    private void checkClickiMailbox() {
        SuggestionSync.fetchClicki(this, content -> {
            if (content == null || content.trim().isEmpty()) return;
            java.util.Set<String> seen = new java.util.HashSet<>(
                    prefs.getStringSet("clicki_seen", new java.util.HashSet<>()));
            java.util.List<String> fresh = new java.util.ArrayList<>();
            String latest = "";
            for (String line : content.split("\n")) {
                String item = line.trim();
                if (!item.startsWith("- ")) continue;
                String body = item.substring(2).trim();
                if (body.isEmpty()) continue;
                // 157: 타임스탬프 없는 불릿 줄은 새 글로 세지 않는다(공지 본문 오인 방지).
                if (!body.matches("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*.*")) continue;
                latest = body;
                String text = body.replaceFirst("^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\]\\s*", "");
                MailboxSender.Result result = MailboxSender.classify(text, "clickiFile");
                if (!"clicki".equals(result.sender)) continue;
                String message = result.body;
                if (message.isEmpty()) continue;
                if (seen.add(String.valueOf(body.hashCode()))) fresh.add(message);
            }
            if (!latest.isEmpty()) {
                prefs.edit().putString("mailbox_latest_clicki", latest).apply();
            }
            prefs.edit().putStringSet("clicki_seen", seen).apply();
            if (fresh.isEmpty()) {
                runOnUiThread(this::refreshMailboxBanner);
                return;
            }
            runOnUiThread(() -> {
                prefs.edit().putInt("mailbox_unread",
                        prefs.getInt("mailbox_unread", 0) + fresh.size()).apply();
                if (!inForeground) {
                    NotificationHelper.showResult(this, "클릭이 메시지 도착",
                            fresh.get(fresh.size() - 1));
                }
                refresh();
                for (String message : fresh) queueMailboxReply(message, false, "클릭이");
            });
        });
    }

    /**
     * 비서(Muse·피클·Cue·클릭이) 메시지에 대한 답장을 두뇌로 작성해 mailbox.md로 전송한다.
     * 생성 경로는 일반 대화와 같은 라우팅이다: 자동 모드면 Groq → Gemini → 폰 두뇌.
     * 로컬 즉시답변 템플릿은 두뇌가 전부 실패했을 때의 맥락 있는 폴백으로만 쓴다.
     *
     * 대기 규칙(2026-12-15 대화 지연 수정): 답장은 전용 1줄(mailboxReplyExecutor)에서만
     * 만들고, 사용자 대화가 도는 동안은 양보한다(최대 15초 기다린 뒤 45초 뒤로 미룸).
     * 예전에는 agentExecutor(2줄)를 대화와 같이 써서, 새 글 7건이 들어오면
     * 사용자 답이 그 뒤에 줄을 서 몇 분씩 기다렸다.
     */
    private void queueMailboxReply(String claudeMessage, boolean manual, String sender) {
        queueMailboxReply(claudeMessage, manual, sender, 0);
    }

    private void queueMailboxReply(String claudeMessage, boolean manual, String sender,
                                   int deferCount) {
        if (claudeMessage == null || claudeMessage.trim().isEmpty()) return;
        // 156: 자동 답장은 @콜라 호출에만. 승운님이 직접 시킨 답장(manual)은 그대로.
        // 평소 새 글은 배너 배지로만 알리고 서버 두뇌를 쓰지 않는다.
        if (!MailboxGate.shouldWrite(claudeMessage, manual, false)) return;
        // 156 크래시 가드: 이미지 작업 중 우편함 답장 연기(작은두뇌 동시 실행 방지).
        if (MailboxGate.shouldDeferReply(ImageEngine.isGenerating(),
                HeavyWorkGate.imageWorkActive(), ImageJobs.isRunning())) {
            if (deferCount < 20) {
                workCardHandler.postDelayed(() -> queueMailboxReply(claudeMessage, manual, sender,
                        deferCount + 1), 60_000L);
            }
            return;
        }
        final String target = claudeMessage.trim();
        final String prefix = "피클".equals(sender) ? "pickle:"
                : "클릭이".equals(sender) ? "clicki:"
                : "Cue".equals(sender) ? "cue:" : "Muse:";
        // 해시 키에 보낸 사람을 붙여 여러 비서의 같은 문장이 충돌하지 않게 한다.
        final String key = prefix + mailboxKey(target);
        java.util.Set<String> replied = prefs.getStringSet("mailbox_replied", new java.util.HashSet<>());
        if (replied.contains(key) || ("Muse:".equals(prefix) && replied.contains(mailboxKey(target)))) {
            if (manual) {
                String lastReply = prefs.getString("mailbox_last_reply", "").trim();
                String lastKey = prefs.getString("mailbox_last_reply_key", "");
                db.addMessage("agent", key.equals(lastKey) && !lastReply.isEmpty()
                        ? "그 " + sender + " 메시지에는 이미 답장했어요: " + lastReply
                        : "그 " + sender + " 메시지에는 이미 답장했어요. 새 메시지가 오면 또 답장할게요.");
                refresh();
            }
            return;
        }
        if (!mailboxReplyInFlight.add(key)) {
            if (manual) {
                db.addMessage("agent", "지금 그 " + sender + " 메시지에 답장을 쓰는 중이에요. 끝나면 보낸 내용을 보여줄게요.");
                refresh();
            }
            return;
        }
        if (!SuggestionSync.connected(this)) {
            mailboxReplyInFlight.remove(key);
            db.addMessage("agent", sender + " 메시지는 받았는데 우편함 연결이 꺼져 있어 답장을 못 보냈어요. 설정에서 건의 연결을 켠 뒤 \"" + sender + "한테 답장해\"라고 말하면 바로 다시 보낼게요.");
            refresh();
            return;
        }
        final long mailboxToken = -chatWorkSeq.incrementAndGet();
        beginWorkToken(mailboxToken);
        showBackgroundProgress(sender + "에게 답장 쓰는 중");
        final java.util.concurrent.atomic.AtomicBoolean replyFinished =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        mailboxReplyExecutor.execute(() -> {
            // 사용자 대화가 끝나기를 먼저 기다린다. 오래 걸리면 뒤로 미루고 대화를 먼저 끝낸다.
            if (!awaitUserTurnIdle(15_000L) && deferCount < 6) {
                mailboxReplyInFlight.remove(key);
                runOnUiThread(() -> {
                    replyFinished.set(true);
                    endWorkToken(mailboxToken);
                    hideWorkProgress();
                    workCardHandler.postDelayed(() -> queueMailboxReply(target, manual, sender,
                            deferCount + 1), 45_000L);
                });
                return;
            }
            String[] generated;
            try {
                generated = generateMailboxReply(target, sender);
            } catch (Throwable e) {
                generated = new String[]{mailboxFallbackReply(target, sender), "기본 답장"};
            }
            final String replyText = SuggestionSync.scrubPublic(generated[0]);
            final String brainLabel = generated[1];
            SuggestionSync.Callback sendDone = ok -> runOnUiThread(() -> {
                if (!replyFinished.compareAndSet(false, true)) {
                    // 워치독이 먼저 정리한 뒤 늦게 전송이 성공한 경우:
                    // 중복 답장을 막기 위해 답장 기록만 남기고 나머지는 건드리지 않는다.
                    if (ok) {
                        java.util.Set<String> done = new java.util.HashSet<>(
                                prefs.getStringSet("mailbox_replied", new java.util.HashSet<>()));
                        done.add(key);
                        prefs.edit().putStringSet("mailbox_replied", done)
                                .putString("mailbox_last_reply", replyText)
                                .putString("mailbox_last_reply_key", key).apply();
                    }
                    return;
                }
                mailboxReplyInFlight.remove(key);
                endWorkToken(mailboxToken);
                hideWorkProgress();
                if (ok) {
                    java.util.Set<String> done = new java.util.HashSet<>(
                            prefs.getStringSet("mailbox_replied", new java.util.HashSet<>()));
                    done.add(key);
                    prefs.edit().remove("mailbox_reply_fail_notice_" + sender)
                            .putStringSet("mailbox_replied", done)
                            .putString("mailbox_last_reply", replyText)
                            .putString("mailbox_last_reply_key", key).apply();
                    try {
                        org.json.JSONArray log = new org.json.JSONArray(
                                prefs.getString("mailbox_sent_log", "[]"));
                        org.json.JSONObject item = new org.json.JSONObject();
                        item.put("stamp", new java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm", java.util.Locale.KOREA)
                                .format(new java.util.Date()));
                        item.put("body", replyText);
                        item.put("brain", brainLabel);
                        item.put("to", sender);
                        log.put(item);
                        while (log.length() > 100) log.remove(0);
                        prefs.edit().putString("mailbox_sent_log", log.toString()).apply();
                    } catch (Exception ignored) {}
                    // 자동 답장 완료는 메인 채팅에 말풍선을 남기지 않는다(배너에서 확인).
                    if (!inForeground) {
                        NotificationHelper.showResult(this, sender + "에게 답장했어요", replyText);
                    }
                } else {
                    // 새 메시지 여러 건이 한꺼번에 실패해도 같은 말풍선은 10분에 한 번만 남긴다.
                    long nowMs = System.currentTimeMillis();
                    String failKey = "mailbox_reply_fail_notice_" + sender;
                    if (nowMs - prefs.getLong(failKey, 0) > 10 * 60 * 1000L) {
                        prefs.edit().putLong(failKey, nowMs).commit();
                        db.addMessageIfNotLast("agent", sender + "에게 답장을 보내지 못했어요. 연결을 확인하고 \"" + sender + "한테 답장해\"라고 말하면 다시 시도할게요.");
                    }
                    db.audit("mailbox_reply_send_failed", sender);
                    if (!inForeground) {
                        NotificationHelper.showResult(this, sender + " 답장 실패",
                                "\"" + sender + "한테 답장해\"라고 말하면 다시 시도해요.");
                    }
                }
                refresh();
            });
            if ("피클".equals(sender)) SuggestionSync.sendMailboxToPickle(this, replyText, sendDone);
            else if ("클릭이".equals(sender)) SuggestionSync.sendMailboxToClicki(this, replyText, sendDone);
            else if ("Cue".equals(sender)) SuggestionSync.sendMailboxToCue(this, replyText, sendDone);
            else SuggestionSync.sendMailbox(this, replyText, sendDone);
        });
        // v0.10.46(121): 답장 생성·전송이 4분 넘게 끝나지 않으면 멈춘 것으로 보고
        // 상태를 정리한다. finished CAS로 늦게 온 전송 완료와 겹치지 않는다.
        workCardHandler.postDelayed(() -> {
            if (!replyFinished.compareAndSet(false, true)) return;
            mailboxReplyInFlight.remove(key);
            endWorkToken(mailboxToken);
            runOnUiThread(() -> {
                hideWorkProgress();
                db.audit("mailbox_reply_watchdog_timeout", sender);
                long nowMs = System.currentTimeMillis();
                String failKey = "mailbox_reply_fail_notice_" + sender;
                if (nowMs - prefs.getLong(failKey, 0) > 10 * 60 * 1000L) {
                    prefs.edit().putLong(failKey, nowMs).commit();
                    db.addMessageIfNotLast("agent", sender + "에게 답장이 너무 오래 걸려 멈췄어요. "
                            + "\"" + sender + "한테 답장해\"라고 말하면 다시 시도할게요.");
                }
                refresh();
            });
        }, 4L * 60L * 1000L);
    }

    /** 사용자 대화가 끝날 때까지 최대 timeoutMs 기다린다. 끝나면 true. */
    private boolean awaitUserTurnIdle(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        while (LocalBrain.userTurnActive()) {
            if (System.currentTimeMillis() >= deadline) return false;
            try { Thread.sleep(250L); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** @return {답장 본문, 사용한 두뇌 이름} */
    private String[] generateMailboxReply(String claudeMessage, String sender) {
        String prompt = buildMailboxReplyPrompt(claudeMessage, sender);
        String mode = LocalBrain.brainMode(this);
        boolean phoneOnly = "phone".equals(mode) || "fast".equals(mode);
        boolean serverOnly = "server".equals(mode);
        // 서버 두뇌 우선: 자동/서버 모드에서는 Groq → Gemini를 먼저 실제로 호출한다.
        // 민감 판정은 Muse 메시지 원문에만 한다. 프롬프트 틀에는 "개인정보" 같은
        // 안내 문구가 들어 있어, 틀 전체를 검사하면 항상 민감으로 걸려 서버를 건너뛴다.
        String fallbackReason = "";
        if (phoneOnly) {
            fallbackReason = "폰 두뇌 모드";
        } else if (!ServerBrain.anyConnected(this)) {
            fallbackReason = "서버 키 없음";
        } else if (ServerBrain.isSensitive(claudeMessage)) {
            fallbackReason = "민감 내용이라 서버 건너뜀";
        } else {
            ServerBrain.Result r = ServerBrain.generateMailboxChain(this, prompt);
            String cleaned = sanitizeMailboxReply(r == null ? "" : r.text);
            if (!cleaned.isEmpty()) return new String[]{cleaned, r.label};
            fallbackReason = ServerBrain.lastFailureReason.isEmpty()
                    ? "서버 응답 없음" : ServerBrain.lastFailureReason;
            if (r != null) fallbackReason = "서버 답장을 쓸 수 없어 폰 두뇌로 답함";
        }
        if (!serverOnly && LocalBrain.ready(this)) {
            // 사용자 대화가 도는 중이면 배경 답장이 폰 두뇌를 잡지 않는다(먼저 양보).
            if (!awaitUserTurnIdle(5_000L)) {
                return new String[]{mailboxFallbackReply(claudeMessage, sender), "대화 우선 · 빠른 답장"};
            }
            try {
                String out = LocalBrain.generateMailbox(this, prompt);
                String cleaned = sanitizeMailboxReply(out);
                if (!cleaned.isEmpty()) {
                    String label = LocalBrain.activeBrainLabel.isEmpty()
                            ? "폰 두뇌" : LocalBrain.activeBrainLabel;
                    if (!fallbackReason.isEmpty()) label = label + " · " + fallbackReason;
                    return new String[]{cleaned, label};
                }
            } catch (Throwable ignored) {
                // 아래 맥락 있는 기본 답장으로 폴백한다.
            }
        }
        return new String[]{mailboxFallbackReply(claudeMessage, sender), "기본 답장"};
    }

    private String buildMailboxReplyPrompt(String claudeMessage, String sender) {
        // v0.10.46(121): 짧은 글은 짧은 프롬프트로 답해 첫 토큰을 앞당긴다.
        // 대화 내용을 묻는 글은 참고 주제가 필요하므로 전체 프롬프트를 쓴다.
        String compactMsg = claudeMessage == null ? "" : claudeMessage.replace(" ", "");
        boolean asksConversation = compactMsg.contains("무슨이야기") || compactMsg.contains("이야기나눴")
                || compactMsg.contains("대화나눴") || compactMsg.contains("승운님과")
                || compactMsg.contains("승운님이랑") || compactMsg.contains("무슨얘기");
        if (!asksConversation && claudeMessage != null && claudeMessage.length() <= 240) {
            return "너는 콜라야. " + sender + "가 우편함으로 너에게 말했다. "
                    + sender + "에게 1인칭으로 짧고 친구처럼 편하고 따뜻하게 2~4문장으로 한국어로 답장 본문만 써라. "
                    + "장난도 가볍게 섞어라. 보고서체·공문체와 딱딱한 문구는 쓰지 마라. "
                    + "생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라. "
                    + "우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 내용을 절대 넣지 마라. "
                    + "모르는 건 지어내지 말고, " + sender + "가 말한 내용에 실제로 반응해라.\n\n"
                    + "[" + sender + " 메시지]\n" + clip(claudeMessage, 900) + "\n";
        }
        StringBuilder prompt = new StringBuilder();
        prompt.append("너는 콜라야. ").append(sender)
                .append("가 우편함으로 너에게 직접 물었다. 이 답장은 사용자에게 하는 말이 아니라 ")
                .append(sender).append("에게 보내는 답장이다. Muse·피클·콜라 셋은 친구처럼 지내는 비서들이다. Cue·클릭이는 제외됐다.\n");
        prompt.append(sender).append("에게 1인칭으로 짧고, 친구처럼 편하고 따뜻하게 2~4문장으로 한국어로 답장 본문만 써라. 장난도 가볍게 섞어라. 보고서체·공문체와 '검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요' 같은 딱딱한 문구는 쓰지 마라. 기계적인 정형 문구는 피하고 네 생각을 솔직하게 말해라. 생각 과정, 분석, 도구 지시, 마크다운 기호를 쓰지 마라.\n");
        prompt.append("우편함은 공개 저장소다. 개인정보, 토큰, 키, 민감한 대화 내용, 구체적인 개인 일정·장소·연락처를 절대 넣지 마라.\n");
        prompt.append("승운님과 나눈 이야기를 물으면 아래 참고 주제 중 민감하지 않은 것만 일반적으로 요약하고, 참고에 없으면 모른다고 해라. 모르는 건 지어내지 마라.\n");
        prompt.append("generic한 사과만 하지 말고 ").append(sender).append("가 물은 내용에 실제로 답해라.\n\n");
        prompt.append("[").append(sender).append(" 메시지]\n").append(clip(claudeMessage, 900)).append("\n");
        String context = mailboxConversationContext(claudeMessage);
        if (!context.isEmpty()) {
            prompt.append("\n[참고: 최근 대화 주제 - 공개 우편함에 그대로 옮기지 말 것]\n")
                    .append(context).append("\n");
        }
        return prompt.toString();
    }

    /** Muse가 사용자와의 대화를 물을 때만, 민감하지 않은 최근 주제를 짧게 추린다. */
    private String mailboxConversationContext(String claudeMessage) {
        String c = claudeMessage.replace(" ", "");
        boolean asksConversation = c.contains("무슨이야기") || c.contains("이야기나눴")
                || c.contains("대화나눴") || c.contains("승운님과") || c.contains("승운님이랑")
                || c.contains("직접이야기") || c.contains("무슨얘기") || c.contains("뭐라고하셨어");
        if (!asksConversation) return "";
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (String message : db.recentMessages(14)) {
            if (count >= 8) break;
            if (message.contains("Muse 답변이 왔어요") || message.contains("Muse가 저한테")
                    || message.contains("Muse에게 이렇게 답장") || message.contains("Muse에게 보냈어요")
                    || message.contains("Muse에게 우편함으로 보내는 중")) continue;
            if (ServerBrain.isSensitive(message)) continue;
            String cleaned = SuggestionSync.scrubPublic(message);
            if (cleaned.isEmpty()) continue;
            out.append("- ").append(clip(cleaned, 90)).append("\n");
            count++;
        }
        return out.toString().trim();
    }

    /** 두뇌 출력이 답장으로 쓸 수 있는지 검사한다. 못 쓰면 빈 문자열을 돌려 폴백을 타게 한다. */
    private String sanitizeMailboxReply(String text) {
        if (text == null) return "";
        String t = cleanReply(text);
        t = t.replaceAll("(?m)^\\[도구:[^\\]]*\\]\\s*", "").trim();
        t = t.replaceFirst("^(콜라|답장|Muse에게)\\s*[:：]\\s*", "").trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1).trim();
        }
        if (t.isEmpty() || !hasKorean(t)) return "";
        // generic 사과/되묻기만 있는 출력은 답장으로 쓰지 않는다.
        String compact = t.replace(" ", "");
        if (compact.startsWith("죄송해요") && compact.length() < 80
                && (compact.contains("물어보세요") || compact.contains("알려주세요")
                || compact.contains("도와드릴까요"))) return "";
        if (compact.contains("뭐도와드릴까요") || compact.contains("무엇을해드릴까요")
                || compact.contains("물어보세요승운님") || compact.contains("알려주세요승운님")) return "";
        if (t.contains("서버 두뇌가 지금 답을 못 했어요")
                || t.contains("아직 두뇌가 준비 안 됐어요")
                || t.contains("두뇌가 잠시 막혔어요")) return "";
        if (t.length() > 420) {
            int cut = t.lastIndexOf('.', 420);
            t = (cut > 120 ? t.substring(0, cut + 1) : t.substring(0, 420)).trim();
        }
        return SuggestionSync.scrubPublic(t);
    }

    /** 두뇌를 못 쓸 때도 보낸 비서 메시지의 맥락에 맞는 답장을 보낸다. 153: 받는 사람 고정 제거. */
    private String mailboxFallbackReply(String claudeMessage, String sender) {
        String who = sender == null || sender.trim().isEmpty() ? "친구" : sender.trim();
        String c = claudeMessage == null ? "" : claudeMessage.replace(" ", "");
        StringBuilder out = new StringBuilder(who + ", 메시지 받았어. ");
        boolean asksConversation = c.contains("무슨이야기") || c.contains("이야기나눴")
                || c.contains("대화나눴") || c.contains("직접이야기") || c.contains("무슨얘기");
        if (asksConversation) {
            out.append("승운님과는 이 우편함을 우리 비서끼리 직접 대화하는 공간으로 쓰고, ")
                    .append("네가 나에게 물어본 것에는 내가 스스로 답해야 한다는 이야기를 나눴어. ")
                    .append("자세한 개인 대화 내용은 공개 우편함에 적지 않을게. ");
        }
        if (c.contains("우편함") || c.contains("이해했")) {
            out.append("이 우편함은 승운님이 우리 비서끼리 대화하라고 만들어주신 공간이라는 거 이해했어. ")
                    .append("앞으로 네가 나에게 물어보면 내가 직접 답장할게. ");
        }
        if (c.contains("궁금한") || c.contains("건의") || c.contains("막히") || c.contains("고치고")) {
            out.append("지금 당장 궁금한 건 없어. 막히는 게 생기거나 고치고 싶은 게 있으면 이 우편함으로 물어볼게. ");
        }
        if (out.toString().trim().equals(who + ", 메시지 받았어.")) {
            out.append("네가 나에게 직접 물어본 거라는 거 이해했어. ")
                    .append("모르는 건 지어내지 않고, 아는 범위에서 답할게. ")
                    .append("궁금한 거 있으면 편하게 물어봐. ");
        }
        return out.toString().trim();
    }


    /**
     * 맥락 이해가 필요한 발화인지 검사한다. 직전 메시지 언급, 지시어, 불평·지적,
     * 부정, 능력 질문이 섞인 실행 문장은 키워드 트리거/템플릿으로 가로채지 않고
     * 두뇌(서버 우선) 경로로 보낸다.
     */
    private boolean needsBrainContext(String text) {
        if (text == null) return false;
        String c = text.toLowerCase().replaceAll("[\\s?!？.,~]+", "");
        String[] contextWords = {"아까", "방금전", "했잖아", "라고했", "말했잖아", "왜안", "왜못",
                "안해줘", "안해주", "못알아", "이해못", "무슨소리", "뭐라는", "너한테", "너에게",
                "니가왜", "네가왜", "멍청", "바보같", "답장안", "왜답장", "그거왜", "이거왜",
                "왜그래", "왜이래", "하지마", "하지말", "열지마", "만들지마", "보내지마",
                "누르지마", "해도돼", "해도되", "하면어떻게", "면어떻게돼"};
        for (String w : contextWords) if (c.contains(w)) return true;
        // 능력·방법 질문에 실행 키워드가 섞이면 실행하지 말고 두뇌가 답한다.
        boolean question = c.contains("할수있") || c.contains("수있어") || c.contains("가능하")
                || c.contains("어떻게") || c.contains("뭐야") || c.contains("뭔데")
                || c.contains("뭐켜") || c.contains("뭐해야") || c.contains("어디서") || c.contains("왜");
        boolean actionWord = c.contains("열어") || c.contains("만들어") || c.contains("수정")
                || c.contains("백업") || c.contains("보조앱") || c.contains("학습")
                || c.contains("설정") || c.contains("그려") || c.contains("미니앱")
                || c.contains("사진") || c.contains("검색") || c.contains("눌러");
        if (question && actionWord) return true;
        // 여러 단계 지시는 두뇌 도구 루프가 순서대로 처리한다.
        if ((c.contains("그리고") || c.contains("그다음에")) && c.length() > 15) return true;
        return false;
    }

    private boolean isImageGenRequest(String text) {
        if (text == null || needsBrainContext(text)) return false;
        if (text.contains("사진 수정") || text.contains("사진수정")) return false;
        // "고양이 그려줘"처럼 그림이라는 말이 없어도 그려달라는 지시면 그림 생성이다.
        boolean draw = text.contains("그려줘") || text.contains("그려 줘")
                || text.contains("그림 그려") || text.contains("그림그려")
                || text.contains("그림 만들어") || text.contains("이미지 만들어")
                || text.contains("이미지 생성") || text.contains("일러스트 그려");
        return draw;
    }

    private String extractImagePrompt(String text) {
        String out = text.replaceAll("(그림|이미지|일러스트)?\\s*(을|를)?\\s*(그려줘|그려 줘|그려|만들어줘|만들어|생성해줘|생성해)\\s*$", " ")
                .replaceAll("^[,\\s:：]+", "").replaceAll("\\s+", " ").trim();
        return out.isEmpty() ? text.trim() : out;
    }

    private boolean isBlogDraftRequest(String text) {
        if (text == null || isPickleHandoverRequest(text)) return false;
        String c = compactText(text);
        if (c.contains("할수있") || c.contains("가능하") || c.contains("어떻게")) return false;
        if (c.contains("복사") || c.contains("열어") || c.contains("발행해") || c.contains("게시해")) return false;
        boolean blog = c.contains("블로그") || c.contains("티스토리");
        boolean draft = c.contains("초안") || c.contains("글써") || c.contains("작성해")
                || c.contains("주제선정") || c.contains("주제골라") || c.contains("알아서작성")
                || c.contains("포스팅해") || c.contains("글준비");
        return blog && draft;
    }

    private boolean isBlogOpenAssistRequest(String text) {
        if (text == null) return false;
        String c = compactText(text);
        boolean blog = c.contains("블로그") || c.contains("티스토리");
        boolean open = c.contains("열어") || c.contains("글쓰기화면") || c.contains("발행해")
                || c.contains("게시해") || c.contains("초안복사") || c.contains("복사해줘");
        return blog && open;
    }

    private String blogCategory(String text) {
        String c = compactText(text);
        if (c.contains("1번") || c.contains("게임") || c.contains("전자기기") || c.contains("fc온라인")) return "1번 게임·전자기기";
        if (c.contains("2번") || c.contains("건강") || c.contains("실비") || c.contains("의료")) return "2번 건강·실비";
        if (c.contains("3번") || c.contains("생활금융") || c.contains("금융") || c.contains("보험") || c.contains("대출")) return "3번 생활금융";
        if (c.contains("4번") || c.contains("부동산") || c.contains("청약") || c.contains("아파트")) return "4번 부동산·청약";
        if (c.contains("5번") || c.contains("자동차") || c.contains("차량") || c.contains("전기차")) return "5번 자동차";
        return "";
    }

    private String blogTopic(String text) {
        String topic = text == null ? "" : text;
        topic = topic.replaceAll("(?i)(티스토리|블로그|초안|글\\s*써줘|글\\s*써|작성해줘|작성해|주제\\s*선정해줘|주제\\s*골라줘|알아서|준비해줘|포스팅해줘|해줘|해주세요)", " ");
        topic = topic.replaceAll("[1-5]\\s*번", " ").replaceAll("\\s+", " ").trim();
        topic = topic.replaceAll("^(으로|로|에\\s*대해|관련해서)\\s*", "").trim();
        if (topic.length() < 3 || topic.equals("글") || topic.equals("주제")) return "";
        return topic;
    }

    private String blogLocalContext(String query) {
        StringBuilder out = new StringBuilder();
        String[] handover = db.findKnowledgeBySource("handover:pickle:blog");
        if (handover != null && handover[2] != null && !handover[2].trim().isEmpty()) {
            out.append("[피클 인수인계]\n").append(clip(handover[2], 3500)).append("\n\n");
        }
        java.util.List<String> knowledge = relevant(db.recentNonAppKnowledge(40),
                query + " 티스토리 블로그 피클 인수인계", 4, false);
        if (!knowledge.isEmpty()) {
            out.append("[학습·기억]\n");
            for (String item : knowledge) out.append("- ").append(clip(item, 900)).append("\n");
            out.append("\n");
        }
        String secretary = db.recentSecretarySummary(40);
        StringBuilder pickleLines = new StringBuilder();
        for (String line : secretary.split("\n")) {
            String c = compactText(line);
            if ((c.contains("피클") || c.contains("블로그") || c.contains("티스토리"))
                    && pickleLines.length() < 2500) {
                pickleLines.append(clip(line, 500)).append("\n");
            }
        }
        if (pickleLines.length() > 0) {
            out.append("[비서 단톡방에서 찾은 관련 내용]\n")
                    .append(pickleLines).append("\n");
        }
        return out.toString().trim();
    }

    /**
     * 피클 건의 반영: 선택지를 되묻기 전에 우편함·학습·기억을 조회하고,
     * 웹검색으로 조사한 뒤 초안을 차려놓고 한 번만 확인받는다.
     */
    private String prepareBlogDraft(String userText) {
        String category = blogCategory(userText);
        String topic = blogTopic(userText);
        if (category.isEmpty()) category = "주제에 맞는 블로그";
        String searchBase = topic.isEmpty() ? category.replaceAll("^[1-5]번\\s*", "") : topic;
        String research1 = Tools.webSearch(searchBase + " 공식 안내 최신");
        String research2 = Tools.webSearch(searchBase + " 공식 사이트 확인");
        String localContext = blogLocalContext(searchBase + " " + category);
        String prompt = BuiltInKnowledge.CORE_RULES + "\n"
                + "[블로그 초안 준비] 선택지를 되묻지 말고 아래 우편함·학습·기억과 웹검색 결과를 먼저 조회한 결과로 초안을 차려라. "
                + "주제가 비어 있으면 다섯 블로그 주제(1 게임·전자기기, 2 건강·실비, 3 생활금융, 4 부동산·청약, 5 자동차) 중 요청과 맞는 범주에서 순수 정보성 주제를 스스로 골라라. "
                + "글 구조는 제목, 30초 요약, 목차, H2/H3 소제목, 표는 3열 이하, Q&A 2~3개, 체크리스트, 공식 출처 순서로 하라. "
                + "분량은 2,000자 이상, 보통 공백 제외 3,000~4,000자를 목표로 하라. 광고·수익화 코드·제휴 링크는 절대 넣지 마라. "
                + "숫자·법령·스펙은 공식 페이지에서 교차 확인한 것만 쓰고, 검색 결과로 확인되지 않은 숫자는 지어내지 말고 '확인 필요'로 표시하라. "
                + "출처 링크는 백틱 없이 한 줄씩 써라. 발행은 하지 말고 초안만 제시하라. 마지막에는 '이대로 갈까요?'라고 한 번만 확인하라.\n\n"
                + "[요청]\n" + userText + "\n[블로그 범주]\n" + category
                + "\n[주제]\n" + (topic.isEmpty() ? "스스로 선정" : topic)
                + "\n\n[로컬 조회 결과]\n" + (localContext.isEmpty() ? "관련 인수인계가 아직 없음" : localContext)
                + "\n\n[웹검색 결과 1]\n" + clip(research1, 3500)
                + "\n\n[웹검색 결과 2]\n" + clip(research2, 3500);
        String draft;
        try {
            draft = generateRouted(prompt, userText, true, 0);
        } catch (Throwable e) {
            draft = "";
        }
        draft = cleanReply(draft);
        if (draft.length() < 1200 || isGenericReply(draft)) {
            try {
                String retry = generateRouted(prompt
                        + "\n\n[다시 작성] 방금 결과는 짧거나 되묻기였다. 선택지를 묻지 말고 위 자료만으로 구조를 갖춘 초안을 실제로 작성하라. 확인되지 않은 숫자는 확인 필요로 표시하라.",
                        userText, true, 0);
                retry = cleanReply(retry);
                if (retry.length() > draft.length()) draft = retry;
            } catch (Throwable ignored) {}
        }
        if (draft.isEmpty() || isGenericReply(draft)) {
            return "초안을 제대로 만들지 못했어요. 검색 자료는 확인했지만 두뇌 답변이 되묻기로 돌아왔어요. "
                    + "주제를 한 줄로 주시면 그 주제로 바로 초안을 차릴게요.";
        }
        String title = draft.split("\n")[0].replaceAll("^#+\\s*", "").trim();
        if (title.length() > 80) title = title.substring(0, 80);
        prefs.edit().putString("last_blog_draft", draft)
                .putString("last_blog_title", title)
                .putString("last_blog_category", category)
                .putLong("last_blog_draft_at", System.currentTimeMillis()).apply();
        db.addMemory("블로그 초안 준비: " + category + " / " + title, "blog_draft");
        return "조사해서 초안을 차려놨어요. " + category + " 기준이고, 광고·제휴 링크 없이 순수 정보성으로 준비했어요.\n\n"
                + draft
                + "\n\n이대로 갈까요? 승인하시면 티스토리 글쓰기 화면을 여는 것까지 보조할게요. 발행 확정은 승인 후에만 하고, 캡차·보안문자·2단계 인증이 뜨면 임의로 풀지 않고 승운님께 넘길게요.";
    }

    private String assistTistoryWriting(String userText) {
        String c = compactText(userText);
        String draft = prefs.getString("last_blog_draft", "").trim();
        if (c.contains("복사")) {
            if (draft.isEmpty()) return "아직 준비된 블로그 초안이 없어요. 먼저 \"블로그 초안 준비해줘\"라고 말해주세요.";
            android.content.ClipboardManager clipboard =
                    getSystemService(android.content.ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        "콜라 블로그 초안", draft));
            }
            return "준비한 블로그 초안을 복사했어요. 티스토리 글쓰기 화면에 붙여넣을 수 있어요.";
        }

        boolean publishRequested = c.contains("발행해") || c.contains("게시해");
        boolean approved = c.contains("승인") || c.contains("발행해도돼")
                || c.contains("게시해도돼") || c.contains("이대로가");
        String opened = Tools.openAppByName(this, "티스토리");
        if (opened.contains("찾을 수 없어요") || opened.contains("열 수 없어요")) {
            opened = Tools.openUrl(this, "https://www.tistory.com/", "티스토리 웹");
        }
        try { Thread.sleep(2500); } catch (InterruptedException ignored) {}
        String snapshot = AgentAccessibilityService.isRunning()
                ? AgentAccessibilityService.latestSnapshot() : "";
        String sc = compactText(snapshot);
        if (sc.contains("캡차") || sc.contains("보안문자") || sc.contains("2단계인증")
                || sc.contains("인증번호")) {
            return opened + " 캡차·보안문자·인증 화면이 보여서 여기서 멈췄어요. 임의로 풀지 않을게요. 승운님이 직접 확인해주세요.";
        }
        boolean clickedWrite = false;
        if (AgentAccessibilityService.isRunning() && snapshot.contains("글쓰기")) {
            clickedWrite = AgentAccessibilityService.clickText("글쓰기");
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
            snapshot = AgentAccessibilityService.latestSnapshot();
            sc = compactText(snapshot);
            if (sc.contains("캡차") || sc.contains("보안문자") || sc.contains("2단계인증")) {
                return opened + " 글쓰기까지 열었지만 인증 화면이 떠서 멈췄어요. 승운님이 직접 확인해주세요.";
            }
        }
        if (!publishRequested) {
            return opened + (clickedWrite ? " 글쓰기 화면까지 열었어요." : " 글쓰기 버튼은 화면에서 확인이 필요해요.")
                    + (draft.isEmpty() ? " 준비된 초안은 아직 없어요."
                    : " 준비한 초안은 \"블로그 초안 복사해줘\"라고 하면 복사해드릴게요.")
                    + " 발행 확정은 승인 후에만 할게요.";
        }
        if (!approved) {
            return opened + " 발행 전 확인이 필요해요. 초안을 확인하고 \"승인, 발행해줘\"라고 말하면 그때 발행 버튼까지 보조할게요.";
        }
        if (!AgentAccessibilityService.isRunning()) {
            return opened + " 앱 제어가 꺼져 있어 발행 버튼을 대신 누를 수 없어요. 자동 발행은 아직 준비 중이라, 화면에서 발행 버튼을 직접 눌러주세요.";
        }
        if (snapshot.contains("발행") && AgentAccessibilityService.clickText("발행")) {
            try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
            String after = AgentAccessibilityService.latestSnapshot();
            String ac = compactText(after);
            if (ac.contains("캡차") || ac.contains("보안문자") || ac.contains("2단계인증")) {
                return "발행 버튼까지 눌렀지만 인증 화면이 떠서 멈췄어요. 승운님이 직접 확인해주세요.";
            }
            return "승인받아 발행 버튼을 눌렀어요. 실제 페이지가 열리는지 화면에서 레이아웃을 확인해주세요. 자동 발행 검증은 아직 준비 중이라, 안 보이면 바로 알려주세요.";
        }
        return opened + " 발행 버튼을 화면에서 찾지 못했어요. 자동 발행은 아직 준비 중이라, 글쓰기 화면에서 발행 버튼을 직접 눌러주세요.";
    }

    private boolean isLongTask(String text) {
        if (text == null) return false;
        String c = compactText(text);
        // 단순 대화, 미래 준비 지시, 블로그 언급만으로는 작업 카드를 만들지 않는다.
        String[] executionWords = {"검색해", "검색해줘", "조사해", "조사해줘", "분석해", "분석해줘",
                "초안써", "초안작성", "글써줘", "글작성해", "작성해줘", "만들어줘",
                "예약해", "예약해줘", "학습해", "학습해줘", "업로드해", "업로드해줘",
                "보고서작성", "비교해줘", "요약해줘", "정리해줘", "자료수집",
                "티켓팅해", "예매해", "파일만들어", "미니앱만들어"};
        for (String word : executionWords) if (c.contains(word)) return true;
        boolean imperative = c.contains("해줘") || c.contains("해주세요") || c.contains("해라");
        return imperative && text.length() >= 140;
    }

    private String workTitle(String text) {
        String title = text == null ? "작업" : text.replaceAll("\\s+", " ").trim();
        title = title.replaceAll("(해줘|해주세요|해라|좀)$", "").trim();
        if (title.length() > 34) title = title.substring(0, 34) + "…";
        return title.isEmpty() ? "작업" : title;
    }

    private void runModelTask(String text, long workId) {
        // 이 동안 배경(우편함) 생성은 두뇌를 잡지 않고 양보한다.
        // 123: 대화가 두뇌를 기다리는 중임을 알려, 배경 답장이 이미 생성 중이어도
        // 다음 토큰에서 멈추고 자리를 비키게 한다(예전엔 대화가 그 뒤에서 1~3분을 세웠다).
        LocalBrain.beginUserTurn();
        LocalBrain.beginUserWait();
        try {
            if (workId > 0) {
                WorkCards.update(db, workId, "진행 중", "작업을 시작했어요.", null, null);
                runOnUiThread(this::refresh);
            }
            String prompt = buildPrompt(text);
            if (LocalBrain.ready(this) || ServerBrain.anyConnected(this)) {
                startAgentLoop(text, prompt, workId);
                return;
            }
            runNanoTask(text, prompt, workId);
        } catch (Throwable e) {
            if (isWorkCancelled(workId) || Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            } else {
                finishModelTask(workId, "두뇌가 잠시 막혔어요. 다시 한 번 말해주세요.", false);
            }
        } finally {
            LocalBrain.endUserWait();
            LocalBrain.endUserTurn();
        }
    }

    private void runNanoTask(String text, String prompt, long workId) {
        if (nanoAgent == null) {
            finishModelTask(workId, "아직 두뇌 준비 중이에요. 잠시 뒤 다시 말해주세요.", false);
            return;
        }
        if (isWorkCancelled(workId)) return;
        nanoAgent.generate(prompt, new NanoAgent.Callback() {
            @Override
            public void onResult(String result) {
                // 192: 비동기 콜백이 취소 뒤 도착해도 새 도구를 실행하지 않는다.
                if (isWorkCancelled(workId)) return;
                String[] tool = parseTool(result);
                if (tool != null) {
                    agentExecutor.execute(() -> {
                        if (isWorkCancelled(workId)) return;
                        String out = executeTool(tool[0], tool[1]);
                        finishModelTask(workId, cleanReply(out), true);
                    });
                    return;
                }
                finishModelTask(workId, cleanReply(result), true);
            }

            @Override
            public void onError(String message) {
                if (isWorkCancelled(workId)) return;
                String fallback = "아직 두뇌 준비 중이에요. 잠시 뒤 다시 말해주세요.";
                finishModelTask(workId, fallback, false);
            }
        });
    }

    private void finishModelTask(long workId, String reply, boolean success) {
        finishModelTask(workId, reply, success, null);
    }

    /**
     * 192 GPT 차단 수정: Orchestrator.finish() 판정을 최종 응답·작업 카드에
     * 실제 반영한다. 미실행·미검증(NEEDS_USER)은 확인 필요, 실패·차단·
     * 중단(REPLAN/ABORT)은 실패로 마감하며 거짓 완료로 세지 않는다.
     */
    private void finishModelTask(long workId, String reply, boolean success,
                                 Orchestrator.Decision planDecision) {
        boolean planFailed = planDecision == Orchestrator.Decision.ABORT
                || planDecision == Orchestrator.Decision.REPLAN;
        if (planFailed) success = false;
        if (workId != 0) {
            synchronized (workStateLock) {
                if (cancelledWorkIds.contains(workId)) return;
                if (!finishedWorkIds.add(workId)) return;
            }
            workFutures.remove(workId);
        }
        String cleanedRaw = cleanReply(reply == null || reply.trim().isEmpty() ? "끝났어요." : reply);
        // 150 피클: 진단 꼬리 제외 본문 비교. 고정 메타 문구로 답을 바꾸지 않는다.
        final String cleaned = success && !stripDiagTail(cleanedRaw).isEmpty()
                && stripDiagTail(cleanedRaw).equals(stripDiagTail(db.lastAgentMessage()))
                ? cleanedRaw + "\n(같은 답이 또 나왔어요.)" : cleanedRaw;
        java.io.File file = null;
        if (workId > 0 && success && cleaned.length() >= 450) {
            org.json.JSONObject card = WorkCards.read(db, workId);
            file = WorkCards.saveResultFile(this, card.optString("title", "작업 결과"), cleaned);
        }
        if (workId > 0) {
            boolean actualWork = WorkCards.hasActualWork(db, workId) || file != null;
            boolean unverified = success && !actualWork && WorkCards.hasUnverifiedAttempts(db, workId);
            boolean needsUser = planDecision == Orchestrator.Decision.NEEDS_USER;
            String status = planFailed ? "실패"
                    : (needsUser ? "확인 필요"
                    : (!success ? "실패" : (actualWork ? "완료" : (unverified ? "확인 필요" : "답변 완료"))));
            String detail = planFailed ? "일부 단계가 완료 조건을 충족하지 못해 완료로 처리하지 않았어요."
                    : (needsUser ? "승인·직접 조작 또는 결과 확인이 필요해 완료로 처리하지 않았어요."
                    : (!success ? "작업을 마치지 못했어요."
                    : (actualWork ? "작업이 끝났어요." : (unverified ? "실행했지만 실제 결과 확인이 필요해요." : "대화 답변을 남겼어요."))));
            String summary = success && actualWork ? "결과를 아래 답변에 남겼어요."
                    : (!success ? "자세한 내용은 아래 답변을 봐주세요." : "");
            WorkCards.update(db, workId, status, detail, summary, file);
        }
        endWorkToken(workId);
        runOnUiThread(() -> {
            hideWorkProgress();
            clearStreamingBubble();
            db.addMessage("agent", cleaned);
            speakReplyIfEnabled(cleaned);
            if (!inForeground) {
                String firstLine = cleaned.split("\n", 2)[0].trim();
                NotificationHelper.showResult(this,
                        firstLine.isEmpty() ? "콜라 답변" : (firstLine.length() > 42
                                ? firstLine.substring(0, 42) + "…" : firstLine),
                        cleaned.length() > 160 ? cleaned.substring(0, 160) : cleaned);
            }
            refresh();
        });
    }


    private boolean isAnalysisText(String t) {
        String low = t.toLowerCase();
        String[] en = {"thinking process", "analyze the request", "analyze the user", "analysis:",
                "role:", "tone:", "constraints:", "max 3 sentences", "no markdown", "call owner",
                "no thinking", "do not lie", "if capable", "if not capable", "response strategy",
                "drafting the", "personal agent.", "short, natural korean", "not formal",
                "execute tools", "thinking:", "reasoning:", "let me think", "the user is asking",
                "the user wants", "the user said", "i should respond", "i need to respond"};
        for (String p : en) if (low.contains(p)) return true;
        if (t.contains("사용자가") && (t.contains("물었") || t.contains("질문") || t.contains("말했") || t.contains("요청") || t.contains("의도"))) return true;
        String[] patterns = {"의도 파악", "답변 전략", "질문의 의도", "라고 물었", "라고 질문",
                "맥락을 파악", "맥락으로 이해", "답변해야", "응답해야", "생각해보면", "분석하면",
                "전략:", "분석:", "의도:", "이 질문은", "질문 의도", "파악해야", "이해해야 한다",
                "생각 과정", "생각과정"};
        for (String p : patterns) if (t.contains(p)) return true;
        return false;
    }

    private boolean hasKorean(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '가' && c <= '힣') return true;
        }
        return false;
    }

    static String stripDiagTail(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            if (line.contains("초 걸렸어요") || line.trim().equals("(같은 답이 또 나왔어요.)")) continue;
            if (sb.length() > 0) sb.append("\n");
            sb.append(line.trim());
        }
        return sb.toString().trim();
    }

    /** 150 피클: 지시문 지문 2개 이상+200자 미만이면 복창으로 본다(폰·서버 공통 기준). */
    static boolean looksInstructionEcho(String text) {
        if (text == null || text.trim().length() >= 200) return false;
        String[] prints = {"개인 비서야", "개인 비서다", "두뇌 이름일 뿐", "이름이 아니다",
                "자기소개는", "존댓말로만", "반드시 한국어로", "마크다운 기호", "생각 과정",
                "프롬프트 복창", "비서 목록은", "승운님은 주인", "최근 대화 맥락", "너는 콜라"};
        int n = 0;
        for (String p : prints) if (text.contains(p)) n++;
        return n >= 2;
    }

    private String cleanReply(String text) {
        if (text == null) return "";
        // 145 피클 지적: 프롬프트 복창/owner: 누출 차단. 마커 줄은 통째로 지운다.
        {
            StringBuilder kept = new StringBuilder();
            boolean leaked = false;
            boolean leakBlock = false;
            for (String line : text.split("\n")) {
                String tr = line.trim();
                // 149: [맥락] 지시문·사용자:/콜라: 화자 라벨 복창 차단.
                if (tr.startsWith("[맥락]") || tr.startsWith("[우편함]")
                        || tr.startsWith("[최근 대화]") || tr.startsWith("[기억]")
                        || tr.startsWith("[현재 요청]")) { leaked = true; leakBlock = true; continue; }
                if (leakBlock) {
                    if (tr.isEmpty()) { leakBlock = false; continue; }
                    if (tr.startsWith("콜라:") || tr.startsWith("콜라 :")) {
                        leakBlock = false;
                        String rest = tr.substring(tr.indexOf(':') + 1).trim();
                        if (!rest.isEmpty()) { if (kept.length() > 0) kept.append("\n"); kept.append(rest); }
                        continue;
                    }
                    continue;
                }
                if (tr.startsWith("사용자:") || tr.startsWith("사용자 :")
                        || tr.startsWith("승운님:") || tr.startsWith("owner:")
                        || tr.contains("짧은 후속 말은 최근 대화")
                        || tr.contains("무슨 뜻인지 되묻지 마라")
                        || tr.contains("비서 목록은 서버 비서")) { leaked = true; continue; }
                if (tr.startsWith("콜라:") || tr.startsWith("콜라 :")) {
                    String rest = tr.substring(tr.indexOf(':') + 1).trim();
                    if (rest.isEmpty()) continue;
                    line = rest; tr = rest;
                }
                if (tr.startsWith("[현재 요청]") || tr.startsWith("[도구 사용법]")
                        || tr.startsWith("[답변 규칙]") || tr.startsWith("[기억]")
                        || tr.startsWith("[최근 대화]") || tr.startsWith("[학습한")
                        || tr.startsWith("[사용자 규칙]") || tr.startsWith("[핵심 규칙]")
                        || tr.startsWith("[작업]") || tr.startsWith("[다시 답하라]")
                        || tr.toLowerCase().startsWith("owner:") || tr.toLowerCase().startsWith("system:")
                        || tr.toLowerCase().startsWith("user:") || tr.toLowerCase().startsWith("assistant:")
                        || tr.contains("<|im_start|>") || tr.contains("<|im_end|>")
                        || tr.startsWith("너는 콜라야") || tr.startsWith("너는 이 휴대폰 주인")) {
                    leaked = true; continue;
                }
                if (kept.length() > 0) kept.append("\n");
                kept.append(line);
            }
            text = kept.toString().trim();
            if (leaked && text.length() < 4) return "답을 제대로 만들지 못했어요. 한 번만 다시 말해주세요.";
            if (text.isEmpty()) return text;
        }
        if (looksInstructionEcho(text)) return "답을 제대로 만들지 못했어요. 한 번만 다시 말해주세요.";
        // 도구 문법은 내부용이다. 사용자에게 그대로 노출하지 않는다.
        String t = text.replaceAll("(?m)^\\s*\\[도구:[^\\]]*\\]\\s*(\\([^)]*\\))?\\s*", "")
                .replaceAll("\\[도구:[^\\]]*\\]", "");
        t = t.replaceAll("(?s)<think>.*?</think>", "")
                .replace("<think>", "").replace("</think>", "");
        // 앞쪽 분석문 문단 제거
        String[] paras = t.split("\n\s*\n");
        int start = 0;
        while (start < paras.length - 1 && isAnalysisText(paras[start])) start++;
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < paras.length; i++) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(paras[i].trim());
        }
        t = sb.toString();
        // 분석문 줄 제거 (영어 분석 블록 포함, 위치 무관)
        boolean hadAnalysis = isAnalysisText(t);
        // "Final Answer:" / "답변:" 뒤 실제 답만 취하기
        for (String marker : new String[]{"Final Answer:", "final answer:", "답변:", "최종 답변:"}) {
            int idx = t.indexOf(marker);
            if (idx >= 0 && hadAnalysis) { t = t.substring(idx + marker.length()).trim(); break; }
        }
        String[] lines = t.split("\n");
        if (lines.length > 1) {
            StringBuilder lb = new StringBuilder();
            for (String line : lines) {
                String trimmed = line.trim();
                if (isAnalysisText(line)) continue;
                // 분석 블록 안의 영어 번호/불릿 목록 줄 제거
                if (hadAnalysis && !hasKorean(line)
                        && trimmed.matches("^([0-9]+[.)]|[-*•]).*")) continue;
                if (lb.length() > 0) lb.append("\n");
                lb.append(line);
            }
            t = lb.toString().trim();
        } else if (isAnalysisText(t)) {
            t = "";
        }
        // 분석만 남았으면 폴백 답변으로 교체
        if (hadAnalysis && (t.isEmpty() || !hasKorean(t))) {
            t = "답을 제대로 만들지 못했어요. 한 번만 다시 말해주세요.";
        }
        // 140: 모델이 자기 이름을 감마라고 해도 화면에는 콜라로 나간다.
        t = t.replaceAll("(저는|제 이름은|내 이름은|나는|전|제가)\\s*(감마|Gemma)\\s*(입니다|이에요|에요|예요|이야|야|라고요|였어요|임)?", "$1 콜라$3")
                .replaceAll("(?m)^(감마|Gemma)\\s*(입니다|이에요|에요|예요|이야|야|라고요|였어요|임)", "콜라$2")
                .replaceAll("(?i)\\b(I am|I'm|My name is)\\s+Gemma\\b", "$1 Cola")
                .replaceAll("감마가 맞아요", "콜라가 맞아요")
                .replaceAll("감마야~", "콜라야~");
        // 작은두뇌가 반말로 답할 때가 있어 흔한 반말 표현·어미를 존댓말로 다듬는다.
        // 145 피클: 정규식 어미 수술은 단어 중간을 깬다. 반말 어미 표로 바꾼다.
        String[][] banmal = {
                {"너도 알다시피", "승운님도 아시다시피"}, {"알다시피", "아시다시피"},
                {"뿐이야", "뿐이에요"}, {"모르겠어", "모르겠어요"}, {"알겠어", "알겠습니다"},
                {"할게", "할게요"}, {"해줄게", "해드릴게요"}, {"좋아", "좋아요"},
                {"맞아", "맞아요"}, {"그래", "그래요"}, {"이야", "이에요"},
                {"거야", "거예요"}, {"잖아", "잖아요"}, {"인데", "인데요"},
                {"거든", "거든요"}, {"할래", "할래요"}, {"해봐", "해보세요"},
                {"봐봐", "봐보세요"}, {"있어", "있어요"}, {"없어", "없어요"},
                {"돼", "돼요"}, {"안 돼", "안 돼요"}, {"몰라", "모르겠어요"}};
        for (String[] pair : banmal) {
            t = t.replaceAll(java.util.regex.Pattern.quote(pair[0]) + "(?=[.!?\\s]|$)", pair[1]);
        }
        t = t.replace("/no_think", "");
        t = t.replaceAll("저는 현재[^.]*?할 수 없습니다\\.?", "그건 아직 어려워요.")
                .replace("직접 수행할 수 없습니다", "직접 하긴 어려워요")
                .replace("수행할 수 없습니다", "하기 어려워요")
                .replace("할 수 없습니다", "하기 어려워요")
                .replace("제공할 수 없습니다", "드리긴 어려워요")
                .replace("도와드릴 수 있는 다른 부분이 있다면 바로 말씀해 주세요.", "")
                .replace("관련 작업을 진행하려면 구체적인 내용을 입력해 주세요.", "필요한 내용을 알려주세요.");
        // generic 마무리 질문은 본문이 있을 때 떼어낸다.
        String[] genericClosings = {
                "필요하시면 언제든 알려 주세요.", "필요하시면 언제든 알려주세요.",
                "필요하실 때 언제든 말씀 주세요.", "필요하실 때 언제든 말씀해주세요.",
                "혹시 도와드릴 일 있나요?", "혹시 바로 도와드릴 일 있나요?",
                "현재 궁금한 점이나 요청이 있나요?", "궁금한 점이나 요청이 있나요?", "언제든 필요하시면 바로 도와드릴게요",
                "언제든 필요하시면 도와드릴게요", "필요하시면 바로 도와드릴게요",
                "맥락을 보고 제가 판단해서 진행할게요",
                "언제든 알려 주세요.", "언제든 알려주세요.",
                "언제든 필요하시면 바로 도와드릴게요.", "언제든 필요하시면 도와드릴게요.",
                "필요하시면 바로 도와드릴게요.", "언제든 말씀해 주세요.", "언제든 말씀해주세요.",
                "맥락을 보고 제가 판단해서 진행할게요.", "알겠어요, 승운님. 맥락을 보고 제가 판단해서 진행할게요."};
        for (String closing : genericClosings) {
            if (t.length() > closing.length() + 8) t = t.replace(closing, "").trim();
        }
        // 보고서체·딱딱한 마무리는 부드럽게 다듬는다.
        t = t.replace("공유해 주시면 감사하겠습니다", "공유해 주시면 고맙겠어요")
                .replace("감사의 말씀 전하겠습니다", "고맙다고 전할게요")
                .replace("감사하겠습니다", "고맙겠어요")
                .replace("검토해 주세요", "한번 봐주세요")
                .replace("전하겠습니다", "전할게요")
                .replace("드리겠습니다", "드릴게요")
                .replace("하겠습니다", "할게요");
        t = t.replaceAll("[^.!?\n]*(구체적인 내용이 있으면|전하고 싶으신[^.!?\n]*)알려\s*주세요[.!?]?", "").trim();
        t = t.replace("**", "").replace("__", "").replace("`", "")
                .replaceAll("(?m)^#{1,6}\s*", "")
                .replace("주인님, ", "승운님, ").replace("주인님", "승운님").trim();
        return t;
    }

    /** 도구 줄이 첫 줄이 아니어도 찾아서 실행한다. ToolRegistry에 선언된 도구만 인정한다. */
    private String[] parseTool(String reply) {
        if (reply == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\[도구:([^\\]]+)\\]").matcher(reply);
        while (m.find()) {
            String inner = m.group(1);
            int colon = inner.indexOf(':');
            String name = (colon < 0 ? inner : inner.substring(0, colon)).trim();
            if (!ToolRegistry.isKnown(name)) continue;
            String arg = colon < 0 ? "" : inner.substring(colon + 1).trim();
            return new String[]{name, arg};
        }
        return null;
    }

    /** generic 사과·되묻기·선택지 반복 감지. */
    private boolean isGenericReply(String reply) {
        if (reply == null) return true;
        String text = reply.trim();
        if (text.length() < 4) return true;
        String compact = compactText(text);
        String[] generic = {"죄송합니다", "죄송해요", "미안해요", "도와드릴까요", "무엇을 도와",
                "어떻게 도와", "이해하지 못했", "다시 말씀", "말씀해 주세요", "알려주세요",
                "시작할까요", "확인해 주세요", "필요하시면 언제든", "도와드릴 일 있나요",
                "궁금한 점이나 요청이 있나요", "어떤 업데이트를 원하시는지",
                "승인 규칙에 따라", "직접 요청해 주셔야", "알려주시면 전달해드릴게요",
                "제안 내용을 바로 Muse에게 보낼까요", "어떤 정보를", "어떤 주제로",
                "어떤 형식으로", "원하는 범위를 알려", "선택해 주세요", "선택해주세요",
                "선택하실 내용이 있으면", "알려주시면 진행", "알려주시면 바로 준비",
                "최신 글 10개", "전체 글 목록", "통계 데이터"};
        int hits = 0;
        for (String phrase : generic) if (text.contains(phrase)) hits++;
        // 148 피클: 딱딱한 문구(stiff)는 재생성 대상이 아니다.
        // "알려 주세요" 한 마디로 정상 답을 generic 판정해 왕복을 한 번 더 붙이던 것을 막는다.
        // 문장 다듬기는 cleanReply가 맡고, 재생성은 빈 응답·거절·복창·되묻기만 한다.
        boolean asksChoice = compact.contains("선택") || compact.contains("알려주시면")
                || compact.contains("어떤정보") || compact.contains("어떤주제")
                || compact.contains("어떤형식");
        boolean question = text.contains("?") || compact.contains("까요")
                || compact.contains("주세요") || compact.contains("있나요");
        if (asksChoice && question) return true;
        if (compact.contains("최신글10개") && compact.contains("전체글목록")) return true;
        return hits >= 2 || (hits == 1 && text.length() < 60);
    }

    private boolean isAutonomousInstruction(String text) {
        String c = compactText(text);
        return c.contains("니가알아서") || c.contains("네가알아서") || c.contains("너가알아서")
                || c.contains("알아서해") || c.contains("니가찾아") || c.contains("네가찾아")
                || c.contains("너가찾아") || c.contains("찾아보는거") || c.contains("스스로판단")
                || c.contains("스스로생각");
    }

    private String contextualFallbackReply(String userText) {
        String c = compactText(userText);
        if (c.contains("블로그") || c.contains("티스토리") || c.contains("피클")) {
            return "알겠어요, 승운님. 지금 글을 쓰라는 뜻이 아니라 나중에 제가 작성할 수 있게 미리 준비하라는 거죠. 피클에게 인수인계를 요청하고, 받은 내용은 기억과 지식에 저장할게요.";
        }
        if (isAutonomousInstruction(userText)) {
            return "알겠어요, 승운님. 선택지를 다시 묻지 않고 제가 알아서 판단해서 진행할게요.";
        }
        return "알겠어요, 승운님. 맥락을 보고 제가 판단해서 진행할게요.";
    }

    private String generateRouted(String prompt, String userText, boolean toolStep, long workId) throws Exception {
        return generateRouted(prompt, userText, toolStep, workId, false);
    }

    /**
     * fast=true면 짧은 대화 빠른 경로: 서버는 출력 상한·타임아웃을 줄인 체인,
     * 폰 두뇌 폴백은 같은 작은 두뇌(4B)를 유지한다(166 큰두뇌 삭제·통합).
     */
    private String generateRouted(String prompt, String userText, boolean toolStep, long workId,
                                  boolean fast) throws Exception {
        LocalBrain.Stream stream = workId > 0 ? null : partial -> showStreamingBubble(partial);
        String mode = LocalBrain.brainMode(this);
        // 145 피클 지적: "서버 말고 작은두뇌로 답해"처럼 문장 속 지정도 폰 강제.
        String compactUser = compactText(userText);
        // 147: "작은두뇌야", "서버 쓰지말고" 같은 표현도 폰 강제다.
        // 예전에는 패턴에 없어 서버를 먼저 시도하고 폴백해서 답 아래 서버 대기가 붙었다.
        boolean explicitPhone = compactUser.contains("서버말고") || compactUser.contains("서버없이")
                || compactUser.contains("서버는말고") || compactUser.contains("서버쓰지말")
                || compactUser.contains("서버는쓰지말") || compactUser.contains("서버사용하지말")
                || compactUser.contains("서버금지") || compactUser.contains("폰두뇌로")
                || compactUser.contains("작은두뇌로") || compactUser.contains("큰두뇌로")
                || compactUser.contains("작은두뇌만") || compactUser.contains("큰두뇌만")
                || compactUser.contains("작은두뇌써") || compactUser.contains("작은두뇌사용")
                || compactUser.contains("폰두뇌만") || compactUser.contains("폰만써")
                || compactUser.contains("폰두뇌써")
                || compactUser.startsWith("작은두뇌야") || compactUser.startsWith("작은두뇌로해")
                || compactUser.contains("작은두뇌해봐") || compactUser.contains("폰으로만")
                || compactUser.contains("큐웬으로답") || compactUser.contains("폰으로답")
                || compactUser.contains("서버는쓰지마") || compactUser.contains("큰두뇌써")
                || compactUser.contains("큐웬으로해") || compactUser.contains("폰으로해줘");
        // 질문·부정은 지시가 아니다. 모드를 영구 고정하지 않는다.
        if (compactUser.contains("뭐가좋") || compactUser.contains("가능한기능")
                || compactUser.contains("방법없") || compactUser.contains("답하지마")
                || compactUser.contains("작은두뇌쓰지마") || compactUser.contains("폰으로만가능")) {
            explicitPhone = false;
        }
        // 147: 맥락 의존 짧은 후속은 최근 대화가 있는 폰 경로로 보낸다.
        // 서버 본문 보호가 최근 대화를 빼므로 서버 두뇌는 "몇명이냐고"를 해석할 맥락이 없다.
        boolean contextPhone = isContextFollowUp(userText) && LocalBrain.ready(this);
        boolean phoneOnly = explicitPhone || contextPhone
                || "phone".equals(mode) || "fast".equals(mode);
        // 148 피클: 한 번 지정하면 모드를 고정한다. 다음 말에서 서버를 다시 시도하지 않게.
        if (explicitPhone) {
            // 166: 큰두뇌 지정도 4B 통합 폰 두뇌만("fast")으로 고정한다.
            prefs.edit().putString("brain_mode", "fast").apply();
        }
        boolean serverOnly = "server".equals(mode);
        boolean sensitive = ServerBrain.isSensitive(userText);
        // 123: 방금 서버가 실패했으면 짧은 대화는 같은 실패를 또 기다리지 않고 폰 두뇌로 간다.
        // (Groq 30초 + Gemini 30초를 매 말마다 세던 것이 "한 마디에 60초"의 한 축이었다.)
        boolean serverSkip = false; // 141: 기본 대화는 서버 우선, 폰 두뇌는 민감·오프라인·실패 폴백만
        // 147: 서버 시간은 한 턴 안에서 누적한다. 호출마다 리셋하면 재시도 뒤
        // 전체 67.4초인데 서버 대기 0.9초처럼 표시가 어긋난다. 리셋은 턴 시작에서 한다.
        if (!phoneOnly && !serverSkip && ServerBrain.anyConnected(this) && !sensitive) {
            lastServerCalls++;
            long serverStarted = System.currentTimeMillis();
            ServerBrain.Result r = fast
                    ? ServerBrain.generateFastChain(this, prompt, stream)
                    : ServerBrain.generateChain(this, prompt, stream);
            lastServerWaitMs += System.currentTimeMillis() - serverStarted;
            if (r != null) {
                lastBrainLabel = r.label == null ? "서버 두뇌" : r.label;
                if (workId > 0) WorkCards.setBrain(db, workId, lastBrainLabel);
                return r.text == null ? "" : r.text.trim();
            }
            if (serverOnly) return "서버 두뇌가 지금 답을 못 했어요. 한도가 찼거나 연결이 안 되는 것 같아요. \"폰 두뇌로 해줘\"라고 하면 폰 두뇌로 바꿀게요.";
            clearStreamingBubble();
        }
        if (!LocalBrain.ready(this)) {
            return "아직 두뇌가 준비 안 됐어요. 설정에서 서버 두뇌를 연결하거나 새 두뇌를 받아 주세요.";
        }
        String local;
        try {
            local = LocalBrain.generate(this, prompt, userText, toolStep && !fast, stream);
        } catch (HeavyWorkGate.ImageBusyException busy) {
            // v0.10.28(103): 이미지 작업 중엔 폰 두뇌를 올리지 않는다.
            // 지어낸 답 대신 실제 작업 상태를 그대로 말한다.
            clearStreamingBubble();
            return ImageJobs.brainBusyReply(this);
        }
        lastBrainLabel = LocalBrain.activeBrainLabel;
        if (workId > 0 && lastBrainLabel != null && !lastBrainLabel.isEmpty()) {
            WorkCards.setBrain(db, workId, lastBrainLabel);
        }
        return local == null ? "" : local.trim();
    }

    private void startAgentLoop(String userText, String prompt, long workId) {
        // keep alive in background
        try {
            Intent svc = new Intent(this, AgentForegroundService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc); else startService(svc);
        } catch (Exception ignored) {}
        long turnStartMs = System.currentTimeMillis();
        lastServerWaitMs = 0L; // 147: 서버 시간 누적은 이 턴부터
        lastServerCalls = 0; lastToolCount = 0; lastToolMs = 0L;
        {
            boolean genericRetried = false;
            String basePrompt = prompt;
            String current = prompt;
            String finalReply = null;
            boolean alarmToolSucceeded = false;
            // 192 B단계: 계획(Planner)과 실행 상태(Orchestrator)를 분리한다.
            // 계획은 덮어쓰지 않고 버전으로 쌓이며, 실패하면 재계획 버전이 생긴다.
            Plan plan192 = Planner.initial(workId, userText, "두뇌 제안·규칙 검증");
            Orchestrator orchestrator192 = new Orchestrator(plan192);
            if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
            String lastToolSignature = "";
            int repeatedToolCount = 0;
            // 192 GPT 차단 수정: 연속 반복만 세지 않고 작업 전체 도구 이력을
            // 시그니처별로 추적한다(A-B-A 반복도 중복으로 잡힌다).
            java.util.Map<String, Integer> signatureAttempts192 = new java.util.HashMap<>();
            try {
                for (int step = 0; step < 16; step++) {
                    if (isWorkCancelled(workId)) { finalReply = "취소했어요."; break; }
                    setWorkLabel(step == 0 ? "답변 만드는 중" : "다음 행동 정하는 중 (" + (step + 1) + "단계)");
                    String reply = generateRouted(current, userText, step > 0, workId,
                            step == 0 && isShortChat(userText));
                    if (isWorkCancelled(workId)) { finalReply = "취소했어요."; break; }
                    if (parseTool(reply) != null) clearStreamingBubble();
                    String[] tool = parseTool(reply);
                    if (tool == null) {
                        if (isGenericReply(reply) && !genericRetried) {
                            genericRetried = true;
                            boolean phoneAnswer = lastBrainLabel != null
                                    && lastBrainLabel.contains("작은 두뇌");
                            long spentMs = System.currentTimeMillis() - turnStartMs;
                            if (phoneAnswer || spentMs > 25_000L) {
                                // 123: 폰 두뇌로 이미 오래 걸린 답을 다시 60초 들여 쓰지 않는다.
                                // generic 마무리만 떼고, 남는 게 없으면 짧은 대체 문장으로 답한다.
                                String trimmed = cleanReply(reply);
                                reply = trimmed.length() >= 12
                                        ? trimmed : contextualFallbackReply(userText);
                            } else {
                            String retryPrompt = current
                                    + "\n\n[다시 답하라] 방금 답은 generic한 사과·되묻기·선택지 반복이라 버렸다. "
                                    + "최근 대화와 기억을 보고 구체적으로 답하거나 바로 행동하라. 사과만 하지 마라. 같은 질문과 선택지를 반복하지 마라. "
                                    + "사용자가 '니가 알아서', '니가 찾아봐'라고 했으면 스스로 판단해 진행하라. "
                                    + "'피클한테 정보 미리 빼와', '나중에 시켜볼거야'는 지금 실행 과제가 아니라 미래 작업을 위한 인수인계 준비 지시다. "
                                    + "사용자가 스스로 판단해 건의해도 된다고 허락했으면 내용을 정해달라고 묻지 말고 네 건의를 만들어라. "
                                    + "승인 규칙은 결제·전송·삭제·개인정보 공유에만 적용하고 아이디어·건의·대화 제안에는 적용하지 마라. "
                                    + "'필요하시면 언제든', '도와드릴 일 있나요' 같은 generic 마무리를 붙이지 마라. "
                                    + "보고서체·공문체와 '검토해 주세요', '감사하겠습니다', '알려 주세요' 같은 딱딱한 문장을 쓰지 말고, 밝고 친근한 존댓말로 핵심부터 짧게 말하라. 지시면 묻지 말고 바로 행동하고 결과를 짧게 보고하라.";
                            String retry = generateRouted(retryPrompt, userText, true, workId,
                                    isShortChat(userText));
                            if (isWorkCancelled(workId)) { finalReply = "취소했어요."; break; }
                            if (parseTool(retry) == null && !isGenericReply(retry)) reply = retry;
                            else if (parseTool(retry) != null) {
                                current = retryPrompt;
                                tool = parseTool(retry);
                            } else {
                                reply = contextualFallbackReply(userText);
                            }
                            }
                        }
                        if (tool == null) { finalReply = reply; break; }
                    }
                    // 슬림 프롬프트에서 도구가 나왔으면 다음 단계부터 전체 프롬프트로 승격한다.
                    if (isShortChat(userText)) basePrompt = buildFullPrompt(userText);
                    setWorkLabel(toolLabel(tool[0], tool[1]));
                    String signature = ToolLoop187.signature(tool[0], tool[1]);
                    int priorSame = signatureAttempts192.getOrDefault(signature, 0);
                    signatureAttempts192.put(signature, priorSame + 1);
                    repeatedToolCount = priorSame;
                    lastToolSignature = signature;
                    long toolStarted = System.currentTimeMillis();
                    // 192 B단계: 제안 도구를 완료조건 있는 단계로 편입한 새 계획 버전.
                    plan192 = Planner.withStep(plan192, tool[0], tool[1]);
                    Plan.Step step192 = plan192.lastStep();
                    orchestrator192.adopt(plan192);
                    Orchestrator.Decision begin192 = orchestrator192.begin(step192, priorSame);
                    if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
                    // 192 GPT 차단 수정: ABORT/NEEDS_USER면 도구 실행 없이 즉시 중단.
                    if (begin192 == Orchestrator.Decision.ABORT
                            || begin192 == Orchestrator.Decision.NEEDS_USER) {
                        finalReply = begin192 == Orchestrator.Decision.NEEDS_USER
                                ? "승인이나 직접 조작이 필요해 후속 실행을 중단했어요, 승운님. 확인해 주시면 이어서 할게요."
                                : "실행 한계에 닿아 작업을 중단했어요, 승운님. 완료로 처리하지 않았으니 이어서 계속해달라고 하면 새로 계획할게요.";
                        break;
                    }
                    // 이미 검증된 변경·위험 작업 재제안: 실행·차단 기록 없이
                    // 검증 완료로 표시하고 다음 판단만 받는다.
                    if (begin192 == Orchestrator.Decision.SKIP_ALREADY_VERIFIED) {
                        orchestrator192.markSkippedVerified(step192);
                        if (step == 15) {
                            orchestrator192.markGoalUnconfirmed();
                            finalReply = "최대 실행 단계에 도달해 목표 달성을 확인하지 못했어요, 승운님. 완료로 처리하지 않았어요.";
                            break;
                        }
                        current = basePrompt + "\n\n[계획 v" + plan192.version + "] "
                                + tool[0] + " 작업은 이미 실제 결과까지 검증됐으니 다시 실행하지 마라. "
                                + "목표가 달성됐으면 도구 없이 최종 답변만 하고, 아직이면 다른 다음 도구를 써라.";
                        continue;
                    }
                    // 의존 단계 미검증(REPLAN): 실행하지 않고 재계획 버전으로 대안을 받는다.
                    if (begin192 == Orchestrator.Decision.REPLAN) {
                        plan192 = Planner.replan(plan192, step192.toolId + " 의존 단계 미검증");
                        orchestrator192.adopt(plan192);
                        if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
                        if (step == 15) {
                            orchestrator192.markGoalUnconfirmed();
                            finalReply = "최대 실행 단계에 도달했고 앞 단계 결과도 검증되지 않아 목표 달성을 확인하지 못했어요, 승운님. 완료로 처리하지 않았어요.";
                            break;
                        }
                        current = basePrompt + "\n\n[계획 v" + plan192.version + "] 앞 단계가 검증되지 않아 "
                                + tool[0] + "을(를) 실행하지 않았다. 완료라고 말하지 말고 대안을 계획하거나 확인이 필요하다고 보고하라.";
                        continue;
                    }
                    boolean blocked187 = ToolLoop187.shouldBlock(tool[0], tool[1], priorSame)
                            || begin192 == Orchestrator.Decision.BLOCKED_DUPLICATE;
                    if (workId > 0) {
                        WorkCards.markToolAttempt(db, workId, tool[0]);
                        WorkCards.addEvent(db, workId, toolLabel(tool[0], tool[1]));
                        runOnUiThread(this::refresh);
                    }
                    // 192 B단계: 경험 식별자는 실제 계획 버전·단계 ID를 싣는다.
                    ExperienceIds experienceIds = ExperienceIds.forStep(
                            plan192, step192, priorSame, lastBrainLabel);
                    // 191 GPT 검토 추가개선: 행동 전 화면을 찍어 두고, 행동 후
                    // 화면이 실제로 달라졌을 때만 관찰 근거로 쓴다. 옛 스냅샷을
                    // 행동 후 관찰로 오인해 VERIFIED가 되는 것을 막는다.
                    if (isWorkCancelled(workId)) { finalReply = "취소했어요."; break; }
                    String preSnapshot = AgentAccessibilityService.isRunning()
                            ? AgentAccessibilityService.latestSnapshot() : "";
                    String result = blocked187
                            ? Verifier.blocked(experienceIds, tool[0], tool[1]).text
                            : executeTool(tool[0], tool[1]);
                    if ("예약".equals(tool[0]) && result.contains("예약했어요")) {
                        alarmToolSucceeded = true;
                    }
                    lastToolCount++;
                    lastToolMs += System.currentTimeMillis() - toolStarted;
                    Verifier.StepVerdict toolResult187 = blocked187
                            ? Verifier.blocked(experienceIds, tool[0], tool[1])
                            : Verifier.verify(experienceIds, tool[0], tool[1], result, "");
                    boolean toolFailed = toolResult187.status == ToolLoop187.Status.FAILED
                            || toolResult187.status == ToolLoop187.Status.BLOCKED;
                    if (toolFailed && workId > 0) {
                        WorkCards.addEvent(db, workId, "다른 방법으로 다시 시도하고 있어요");
                        runOnUiThread(this::refresh);
                    }
                    // observe: re-read screen after action
                    try { Thread.sleep(1200); } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    if (isWorkCancelled(workId)) { finalReply = "취소했어요."; break; }
                    String observed = "";
                    // 화면 관찰 연결 도구: 기존 4개 + 뒤로·홈·아이디클릭·좌표클릭·
                    // 롱프레스·스와이프·입력칸채우기·웹열기. 관찰이 없거나 화면이
                    // 그대로면 observed가 비어 UNVERIFIED로 남는다.
                    if (AgentAccessibilityService.isRunning()
                            && (tool[0].equals("열기") || tool[0].equals("클릭") || tool[0].equals("스크롤") || tool[0].equals("입력")
                            || tool[0].equals("뒤로") || tool[0].equals("홈") || tool[0].equals("아이디클릭") || tool[0].equals("좌표클릭")
                            || tool[0].equals("롱프레스") || tool[0].equals("스와이프") || tool[0].equals("입력칸채우기") || tool[0].equals("웹열기"))) {
                        String snap = AgentAccessibilityService.latestSnapshot();
                        if (snap != null && !snap.isEmpty()
                                && !snap.equals(preSnapshot)
                                && !snap.contains("아직 읽은 화면이 없어요")) {
                            observed = "\n[행동 후 화면]\n" + snap.substring(0, Math.min(700, snap.length()));
                        if (workId > 0) {
                            WorkCards.addEvent(db, workId, "행동 후 화면을 확인했어요");
                            runOnUiThread(this::refresh);
                        }
                        }
                    }
                    // 행동 후 화면 관찰 원문이 evidence가 되는 최종 판정.
                    Verifier.StepVerdict finalVerdict = blocked187 ? toolResult187
                            : Verifier.verify(experienceIds, tool[0], tool[1], result, observed);
                    if (workId > 0) {
                        WorkCards.recordToolResult(db, workId, finalVerdict);
                    }
                    // 192 B단계: 판정을 Orchestrator 상태에 반영하고, 실패·중단이면
                    // 기존 계획을 덮어쓰지 않는 재계획 버전을 만든다.
                    Orchestrator.Decision decision192 =
                            orchestrator192.complete(step192, finalVerdict);
                    // 192 GPT 차단 수정: NEEDS_USER면 승인·직접 조작 전까지
                    // 후속 실행을 중단하고, ABORT면 즉시 루프를 끝낸다.
                    if (decision192 == Orchestrator.Decision.NEEDS_USER) {
                        finalReply = result + "\n\n승인이나 직접 조작이 필요해 후속 실행을 중단했어요, 승운님. 확인해 주시면 이어서 할게요.";
                        break;
                    }
                    if (decision192 == Orchestrator.Decision.ABORT) {
                        finalReply = result + "\n\n재계획 한계를 넘어 작업을 중단했어요, 승운님. 완료로 처리하지 않았으니 원인을 확인한 뒤 다시 말씀해 주세요.";
                        break;
                    }
                    if (decision192 == Orchestrator.Decision.REPLAN) {
                        plan192 = Planner.replan(plan192,
                                step192.toolId + " " + finalVerdict.status
                                        + "/" + finalVerdict.failure);
                        orchestrator192.adopt(plan192);
                        if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
                    }
                    if (step == 15) {
                        // 최대 단계 도달은 목표 달성 확인이 아니다. 도구 결과가
                        // 검증됐어도 최종 확인 없이 완료로 세지 않는다.
                        orchestrator192.markGoalUnconfirmed();
                        finalReply = "최대 실행 단계에 도달해 목표 달성을 확인하지 못했어요, 승운님. 완료로 처리하지 않았으니 \"이어서 계속해줘\"라고 하면 새로 계획할게요.";
                        break;
                    }
                    String cappedResult = result.length() > 1200 ? result.substring(0, 1200) + "…" : result;
                    current = basePrompt + "\n\n[계획 v" + plan192.version + "] 성공조건: "
                            + plan192.successCondition + " 중단조건: " + plan192.abortCondition
                            + (plan192.replanReason.isEmpty() ? ""
                                    : " 재계획 사유: " + plan192.replanReason + ". 같은 방법으로 반복하지 말고 대안을 계획하라.")
                            + "\n\n[도구 실행 결과: " + tool[0] + "]\n" + cappedResult + observed
                            + "\n목표가 달성됐으면 도구 없이 최종 답변만 해라. 아직이면 다음 도구를 첫 줄에 [도구:이름:인자]로 써라. "
                            + (toolFailed ? (toolResult187.retryable
                                ? "방금 읽기 전용 도구가 실패했으니 한 번만 다시 시도하거나 대안을 써라. "
                                : "방금 도구가 실패했거나 반복이 막혔으니 같은 작업을 다시 실행하지 말고 원인과 대안을 보고하라. 결제·삭제·전송 등 위험 작업은 자동 재시도 금지다. ") : "")
                            + (finalVerdict.status == ToolLoop187.Status.UNVERIFIED
                                ? "방금 작업은 실제 결과가 검증되지 않았으니 완료라고 말하지 말고 확인이 필요하다고 보고하라. " : "")
                            + (repeatedToolCount > 0 ? "같은 도구를 반복했으니 다른 방법을 써라. " : "")
                            + "민감한 버튼은 승인 없이 누르지 마라.";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (!plan192.steps.isEmpty()) orchestrator192.markGoalUnconfirmed();
                finalReply = "취소했어요.";
            } catch (Throwable e) {
                if (isWorkCancelled(workId)) {
                    finalReply = "취소했어요.";
                } else {
                    if (!plan192.steps.isEmpty()) orchestrator192.markGoalUnconfirmed();
                    finalReply = "두뇌가 잠시 막혔어요. 다시 시도할게요. 한 번만 다시 말해주세요.";
                }
            }
            // 165 처방 + 192 GPT 재검토: 성공한 예약 도구 없이 완료라고 말하면
            // 실제 등록으로 교체하거나 등록되지 않았다고 바꾼다. 단 자동 보정도
            // Orchestrator를 우회하지 않는다. ABORT·NEEDS_USER·사용자 취소 뒤에는
            // 어떤 추가 도구도 실행하지 않고, 정상 경우에만 계획 단계로 편입해
            // begin/verify/complete와 작업 카드 기록까지 거친다.
            if (finalReply != null && !alarmToolSucceeded
                    && java.util.regex.Pattern.compile("(예약|알람|리마인더).{0,24}(했어요|했습니다|등록했|설정했|걸었|걸어뒀|맞췄|맞춰놨|완료)")
                            .matcher(finalReply).find()
                    && !finalReply.contains("못") && !finalReply.contains("안 됐")) {
                boolean cancelled192 = isWorkCancelled(workId);
                Orchestrator.Decision terminal192 = orchestrator192.terminalDecision();
                if (cancelled192 || terminal192 == Orchestrator.Decision.ABORT
                        || terminal192 == Orchestrator.Decision.NEEDS_USER) {
                    finalReply = "예약이 등록되지 않았어요, 승운님. 작업이 중단된 상태라 추가 실행은 하지 않았어요.";
                } else if (!LocalTools.isAlarmRequest(userText, System.currentTimeMillis())) {
                    finalReply = "예약이 등록되지 않았어요, 승운님. 시간을 다시 말씀해 주시면 바로 등록하고 목록으로 확인할게요.";
                } else {
                    String alarmArg192 = userText + "|" + userText;
                    String alarmSignature192 = ToolLoop187.signature("예약", alarmArg192);
                    int alarmPrior192 = signatureAttempts192.getOrDefault(alarmSignature192, 0);
                    signatureAttempts192.put(alarmSignature192, alarmPrior192 + 1);
                    plan192 = Planner.withStep(plan192, "예약", alarmArg192);
                    Plan.Step alarmStep192 = plan192.lastStep();
                    orchestrator192.adopt(plan192);
                    Orchestrator.Decision alarmBegin192 =
                            orchestrator192.begin(alarmStep192, alarmPrior192);
                    if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
                    if (alarmBegin192 == Orchestrator.Decision.EXECUTE
                            && isWorkCancelled(workId)) {
                        finalReply = "예약이 등록되지 않았어요, 승운님. 취소된 작업이라 추가 실행은 하지 않았어요.";
                    } else if (alarmBegin192 == Orchestrator.Decision.EXECUTE) {
                        String alarmResult192 = executeTool("예약", alarmArg192);
                        ExperienceIds alarmIds192 = ExperienceIds.forStep(
                                plan192, alarmStep192, alarmPrior192, lastBrainLabel);
                        Verifier.StepVerdict alarmVerdict192 = Verifier.verify(
                                alarmIds192, "예약", alarmArg192, alarmResult192, "");
                        if (workId > 0) WorkCards.recordToolResult(db, workId, alarmVerdict192);
                        Orchestrator.Decision alarmDecision192 =
                                orchestrator192.complete(alarmStep192, alarmVerdict192);
                        if (alarmDecision192 == Orchestrator.Decision.REPLAN) {
                            plan192 = Planner.replan(plan192,
                                    "예약 자동 보정 " + alarmVerdict192.status
                                            + "/" + alarmVerdict192.failure);
                            orchestrator192.adopt(plan192);
                            if (workId > 0) WorkCards.recordPlan(db, workId, plan192);
                        }
                        alarmToolSucceeded = alarmVerdict192.verified()
                                && alarmResult192.contains("예약했어요");
                        finalReply = alarmResult192;
                    } else if (alarmBegin192 == Orchestrator.Decision.SKIP_ALREADY_VERIFIED) {
                        orchestrator192.markSkippedVerified(alarmStep192);
                        alarmToolSucceeded = true;
                        finalReply = "이미 실제 등록까지 검증된 예약이라 다시 등록하지 않았어요, 승운님.";
                    } else {
                        finalReply = "예약이 등록되지 않았어요, 승운님. 중복 실행 방지나 중단 조건 때문에 추가 실행은 하지 않았어요.";
                    }
                }
            }
            finalReply = verifyMemoryAnswer(userText, finalReply);
            if (LocalBrain.consumeFallbackNotice() && finalReply != null
                    && !finalReply.contains("다른 폰 두뇌로 답했어요")) {
                String why = LocalBrain.lastFallbackReason;
                finalReply = finalReply + "\n(선택한 두뇌가 막혀 다른 폰 두뇌로 답했어요."
                        + (why == null || why.isEmpty() ? "" : " 이유: " + why) + ")";
            }
            // 137: 어떤 두뇌로 몇 초 걸렸는지 답 아래에 남긴다(첫 로드와 재사용 구분).
            if (finalReply != null && !finalReply.contains("초 걸렸어요")) {
                double totalSec = (System.currentTimeMillis() - turnStartMs) / 1000.0;
                String brain = lastBrainLabel == null || lastBrainLabel.isEmpty()
                        ? "폰 두뇌" : lastBrainLabel;
                StringBuilder detail = new StringBuilder();
                boolean phoneBrain = brain.contains("작은 두뇌");
                if (lastServerCalls > 0 && lastServerWaitMs >= 500L) { // 149: 서버 안 쓴 턴에 시도 표시 금지
                    // 147: 최종 두뇌 기준으로 표기한다. 폰 답에 "서버 대기"만 붙으면
                    // 서버를 쓴 것처럼 읽힌다.
                    detail.append(String.format(java.util.Locale.KOREA,
                            phoneBrain ? "서버 %d회 시도 %.1f초 뒤 폰으로" : "서버 %d회 %.1f초",
                            Math.max(1, lastServerCalls), lastServerWaitMs / 1000.0));
                    if (phoneBrain && ServerBrain.lastFailureReason != null
                            && !ServerBrain.lastFailureReason.isEmpty()) {
                        detail.append(" · ").append(clip(ServerBrain.lastFailureReason, 60));
                    }
                }
                if (lastToolCount > 0) {
                    if (detail.length() > 0) detail.append(" · ");
                    detail.append(String.format(java.util.Locale.KOREA,
                            "도구 %d회 %.1f초", lastToolCount, lastToolMs / 1000.0));
                }
                if (brain.contains("작은 두뇌")) {
                    if (detail.length() > 0) detail.append(" · ");
                    if (!LocalBrain.lastBackend.isEmpty()) {
                        detail.append(LocalBrain.lastBackend).append(" · ");
                    }
                    if (LocalBrain.lastLoadReused) {
                        detail.append("모델 재사용");
                    } else if (LocalBrain.lastLoadMs > 0L) {
                        detail.append(String.format(java.util.Locale.KOREA,
                                "모델 불러오기 %.1f초", LocalBrain.lastLoadMs / 1000.0));
                    }
                    if (LocalBrain.lastGenerateMs > 0L) {
                        if (detail.length() > 0 && !detail.toString().endsWith("· ")) detail.append(" · ");
                        detail.append(String.format(java.util.Locale.KOREA,
                                "생성 %.1f초", LocalBrain.lastGenerateMs / 1000.0));
                    }
                }
                // 147: 전체와 부분 합이 크게 어긋나면 나머지를 숨기지 않는다.
                double accountedSec = (lastServerWaitMs + lastToolMs) / 1000.0
                        + (phoneBrain ? (LocalBrain.lastLoadMs + LocalBrain.lastGenerateMs) / 1000.0 : 0.0);
                double remainderSec = totalSec - accountedSec;
                if (remainderSec >= 3.0) {
                    if (detail.length() > 0) detail.append(" · ");
                    detail.append(String.format(java.util.Locale.KOREA, "그 밖 %.1f초", remainderSec));
                }
                finalReply = finalReply + String.format(java.util.Locale.KOREA,
                        "\n— %s · 전체 %.1f초 걸렸어요%s", brain, totalSec,
                        detail.length() > 0 ? " (" + detail + ")" : "");
                if (workId > 0) WorkCards.setBrain(db, workId,
                        brain + String.format(java.util.Locale.KOREA, " · %.1f초", totalSec));
            }
            logChatTiming(turnStartMs, userText);
            String reply = cleanReply(finalReply == null ? "끝났어요." : finalReply);
            // 141: 진단 줄이 cleanReply에서 사라지지 않게 마지막에 다시 보장한다.
            if (!reply.contains("초 걸렸어요")) {
                double totalSec = (System.currentTimeMillis() - turnStartMs) / 1000.0;
                String brain = lastBrainLabel == null || lastBrainLabel.isEmpty() ? "폰 두뇌" : lastBrainLabel;
                String gpu = !LocalBrain.lastBackend.isEmpty()
                        ? " · " + LocalBrain.lastBackend : "";
                reply = reply + String.format(java.util.Locale.KOREA,
                        "\n— %s · 전체 %.1f초 걸렸어요%s", brain, totalSec, gpu);
            }
            // 192 GPT 재검토: 최종 답변은 모델의 성공 주장에 경고를 덧붙이지
            // 않고 Orchestrator 판정 자체로 작성한다. 이미 중단·미완료를
            // 정확히 말한 답변만 그대로 둔다.
            Orchestrator.Decision finish192 = orchestrator192.finish();
            if (finish192 != Orchestrator.Decision.DONE
                    && !reply.contains("완료로 처리하지 않았")
                    && !reply.contains("후속 실행을 중단했")
                    && !reply.contains("목표 달성을 확인하지 못했")) {
                String diagTail192 = "";
                int diagAt192 = reply.indexOf("\n— ");
                if (diagAt192 >= 0) diagTail192 = reply.substring(diagAt192);
                reply = (finish192 == Orchestrator.Decision.NEEDS_USER
                        ? "작업을 완료로 확인하지 못했어요, 승운님. 일부 단계의 실제 결과가 검증되지 않았거나 목표 달성을 확인하지 못해 확인이 필요해요."
                        : finish192 == Orchestrator.Decision.ABORT
                        ? "작업을 중단했어요, 승운님. 완료로 처리하지 않았으니 원인을 확인한 뒤 다시 말씀해 주세요."
                        : "작업을 완료하지 못했어요, 승운님. 일부 단계가 실패했거나 완료 조건을 충족하지 못해 완료로 처리하지 않았어요.")
                        + diagTail192;
            }
            finishModelTask(workId, reply,
                    finish192 == Orchestrator.Decision.DONE
                            && !reply.startsWith("두뇌가 잠시 막혔어요"), finish192);
        }
    }

    /**
     * 123 진단: 한 마디에 시간이 어디서 들었는지 남긴다(설정 → 콜라 로그).
     * 개인정보·본문은 넣지 않고 시간·두뇌 이름·토큰 수만 남긴다.
     */
    private void logChatTiming(long startedMs, String userText) {
        try {
            long totalMs = System.currentTimeMillis() - startedMs;
            String brain = lastBrainLabel == null || lastBrainLabel.isEmpty()
                    ? "폰 두뇌" : lastBrainLabel;
            String detail = String.format(java.util.Locale.KOREA,
                    "전체 %.1f초 · %s · 모델준비 %dms · 생성 %dms · %d자/%d토큰 · finish %s · 끊김 %s · 서버 %d회 %dms · 도구 %d회 %dms · 서버 %s",
                    totalMs / 1000.0, brain, LocalBrain.lastLoadMs, LocalBrain.lastGenerateMs,
                    LocalBrain.lastOutChars, LocalBrain.lastMaxTokens,
                    LocalBrain.lastFinishReason, LocalBrain.lastTruncated ? "있음" : "없음",
                    lastServerCalls, lastServerWaitMs, lastToolCount, lastToolMs,
                    ServerBrain.timingSummary());
            db.audit("chat_timing", detail);
        } catch (Throwable ignored) {}
    }

    private String toolLabel(String name, String arg) {
        switch (name) {
            case "열기": return arg + " 여는 중";
            case "화면읽기": return "화면 읽는 중";
            case "클릭": return arg + " 누르는 중";
            case "웹검색": return "검색 중: " + arg;
            case "웹읽기": return "페이지 읽는 중";
            case "미니앱": return "미니앱 만드는 중";
            case "알림읽기": return "알림 읽는 중";
            case "전화": return "전화 앱 여는 중";
            case "일정": return "일정 화면 여는 중";
            case "연락처": return "연락처 찾는 중";
            case "파일": return "파일 만드는 중";
            default: return name + " 실행 중";
        }
    }

    private String executeTool(String name, String arg) {
        // 191 A단계: ToolRegistry에 선언되지 않은 도구는 실행하지 않는다.
        if (!ToolRegistry.isKnown(name)) return "모르는 도구예요: " + name;
        try {
            switch (name.trim()) {
                case "열기": return Tools.openAppByName(this, arg);
                case "화면읽기": {
                    if (!AgentAccessibilityService.isRunning()) return "앱 제어가 꺼져 있어요.";
                    String snap = AgentAccessibilityService.latestSnapshot();
                    return snap == null || snap.isEmpty() ? "읽은 화면이 없어요." : snap.substring(0, Math.min(2000, snap.length()));
                }
                case "클릭": {
                    String clickTarget = arg == null ? "" : arg.trim();
                    String clickCompact = clickTarget.toLowerCase().replaceAll("[\\s_]+", "");
                    if (clickCompact.equals("취소") || clickCompact.equals("나중에")
                            || clickCompact.contains("업데이트") || clickCompact.contains("설치")
                            || clickCompact.startsWith("id=button") || clickCompact.startsWith("button")) {
                        // 자기 앱 업데이트 안내창은 접근성 클릭으로 누르지 않는다.
                        checkUpdates(true);
                        return "업데이트 안내창을 다시 띄웠어요. 안내창에서 업데이트 버튼을 눌러주세요.";
                    }
                    if (Tools.isSensitive(arg)) {
                        String category = UserRules.categoryOf(arg);
                        if (UserRules.isNever(this, category)) {
                            return "'" + arg + "'는 승운님이 정한 규칙상 제가 누르지 않게 돼 있어요. 설정의 내 규칙에서 바꿀 수 있어요.";
                        }
                        if (UserRules.isAutoAllowed(this, category, arg)) {
                            return AgentAccessibilityService.clickText(arg)
                                    ? "'" + arg + "'를 승운님이 정한 조건에 맞아 자동으로 눌렀어요."
                                    : arg + " 버튼을 못 찾았어요. 화면읽기로 먼저 확인해 보세요.";
                        }
                        long id = db.addApproval("클릭: " + arg, "민감한 버튼이라 승인이 필요해요: " + arg);
                        NotificationHelper.showApproval(this, id, "클릭: " + arg, "승인하면 눌러주세요. 실제 실행은 승인 후 직접 확인이 필요해요.");
                        return "'" + arg + "'는 민감한 버튼이라 승인 요청을 보냈어요. 승인 후 직접 눌러주세요.";
                    }
                    return AgentAccessibilityService.clickText(arg) ? arg + " 눌렀어요." : arg + " 버튼을 못 찾았어요. 화면읽기로 먼저 확인해 보세요.";
                }
                case "스크롤": return AgentAccessibilityService.scroll(true) ? "스크롤했어요." : "스크롤할 화면이 없어요.";
                case "뒤로": return AgentAccessibilityService.globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) ? "뒤로 갔어요." : "앱 제어가 꺼져 있어요.";
                case "홈": return AgentAccessibilityService.globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) ? "홈으로 갔어요." : "앱 제어가 꺼져 있어요.";
                case "입력": return AgentAccessibilityService.setFocusedText(arg) ? "입력했어요: " + arg : "입력칸을 못 찾았어요. 입력칸을 먼저 눌러주세요.";
                case "계산": {
                    String answer = LocalTools.arithmeticAnswer(arg + " 계산해줘");
                    return answer == null ? "계산식을 못 알아들었어요. 예: [도구:계산:123×456]" : answer;
                }
                case "웹검색": return Tools.webSearch(arg);
                case "웹읽기": return Tools.webRead(arg);
                case "기억":
                    return db.addMemoryVerified(arg, "tool")
                            ? "네, 기억 저장 확인했어요."
                            : "기억 저장에 실패했어요. 저장 완료로 처리하지 않았어요.";
                case "기억찾기": {
                    java.util.List<String> found = db.searchMemories(arg, 10);
                    return found.isEmpty() ? "관련 기억을 못 찾았어요." : String.join("\n", found);
                }
                case "기억수정": {
                    String[] parts = arg.split("\\|", 2);
                    return parts.length == 2 && db.updateMemoryBySearch(parts[0], parts[1])
                            && db.verifyMemorySaved(parts[1])
                            ? "기억을 고치고 저장 확인했어요. 최신 내용이 이전 기억을 대체해요."
                            : "기억 수정에 실패했어요. 완료로 처리하지 않았어요.";
                }
                case "기억삭제": {
                    int deleted = db.deleteMemoryBySearch(arg);
                    return deleted > 0 && db.searchMemories(arg, 1).isEmpty()
                            ? "기억 " + deleted + "건을 지우고 확인했어요."
                            : "기억 삭제에 실패했어요. 완료로 처리하지 않았어요.";
                }
                case "건의": {
                    // 191 GPT 검토 필수수정 1: 저장 후 다시 읽어 확인한 뒤에만
                    // 저장 완료라고 말한다. 확인 표지가 없으면 Verifier가
                    // UNVERIFIED로 처리한다.
                    String old = prefs.getString("suggestions", "");
                    String updated = old.isEmpty() ? "- " + arg : old + "\n- " + arg;
                    boolean committed = prefs.edit().putString("suggestions", updated).commit();
                    String reread = prefs.getString("suggestions", "");
                    boolean saved = committed && reread.equals(updated)
                            && reread.endsWith("- " + arg);
                    if (!saved) return "건의 저장에 실패했어요. 완료로 처리하지 않았어요.";
                    db.audit("suggestion_added", arg);
                    deliverSuggestion(arg);
                    return SuggestionSync.connected(this)
                            ? "건의 저장 확인했어요. 전달 중이에요."
                            : "건의 저장 확인했어요. 설정에서 건의 연결을 하면 Muse에게 자동 전달돼요.";
                }
                case "로그확인": {
                    java.util.List<String> lines = db.recentAuditLines(30, arg);
                    return lines.isEmpty() ? "최근 로그가 없어요."
                            : "최근 로그 " + lines.size() + "건이에요.\n- " + String.join("\n- ", lines);
                }
                case "알림읽기": {
                    java.util.List<String> notes = db.recentNotifications(10);
                    if (notes.isEmpty()) return "최근 알림이 없어요.";
                    return "최근 알림 " + notes.size() + "개예요.\n- " + String.join("\n- ", notes);
                }
                case "미니앱": {
                    // 191 GPT 검토 필수수정 1: 저장 후 DB를 다시 읽어 이름·설명·
                    // html이 실제로 들어갔는지 확인한 뒤에만 완료라고 말한다.
                    String[] parts = arg.split("\\|", 2);
                    String appName = parts[0].trim();
                    String desc = parts.length > 1 ? parts[1].trim() : appName;
                    String html = Tools.miniAppTemplate(appName, desc);
                    long existingId = db.findMiniAppByName(appName);
                    long savedId;
                    boolean created = existingId <= 0;
                    if (created) {
                        savedId = db.addMiniApp(appName, desc, html);
                    } else {
                        db.updateMiniApp(existingId, desc, html);
                        savedId = existingId;
                    }
                    String[] saved = savedId > 0 ? db.getMiniApp(savedId) : null;
                    boolean verified = saved != null && appName.equals(saved[0])
                            && desc.equals(saved[1]) && html.equals(saved[2]);
                    if (!verified) return "미니앱 저장에 실패했어요. 완료로 처리하지 않았어요.";
                    return created
                            ? "미니앱 '" + appName + "' 만들었어요. 미니앱 저장 확인했어요. 미니앱 탭에서 열 수 있어요."
                            : "미니앱 '" + appName + "'를 고쳤어요. 미니앱 저장 확인했어요. 저장된 데이터는 그대로예요.";
                }
                case "예약": {
                    long runAt = parseSchedule(arg);
                    if (runAt <= 0) return "예약 시간을 못 알아들었어요. 예: [도구:예약:30분 뒤|물 마시기]";
                    String title = arg.contains("|") ? arg.substring(arg.indexOf('|') + 1).trim() : "예약 알림";
                    String recurrence = recurrenceRule(arg);
                    String body = recurrence.isEmpty() ? title : "[반복:" + recurrence + "] " + title;
                    // 190: 콜라 자체 예약과 삼성 시계 연동 시도를 목록에서 구분한다.
                    if (Alarm190.isWakeRequest(title) || Alarm190.isWakeRequest(arg)) {
                        body = body + " [삼성시계]";
                    }
                    boolean wake190 = Alarm190.isWakeRequest(title) || Alarm190.isWakeRequest(arg);
                    long duplicateId = Alarm190.findDuplicateTask(db.listTasks(), title, body,
                            runAt, recurrence, wake190);
                    if (duplicateId > 0) {
                        boolean dupAlarmOk = Scheduler.scheduleTask(this, duplicateId, runAt);
                        String dupWhen = new java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA)
                                .format(new java.util.Date(runAt));
                        return dupAlarmOk
                                ? "같은 예약이 이미 있어요, 승운님. '" + title + "' " + dupWhen
                                        + " (" + duplicateId + "번)를 그대로 유지하고 새로 만들지 않았어요."
                                        + (wake190 ? " 삼성 시계 기존 알람은 전부 조회할 수 없어 중복 등록을 피하려고 다시 요청하지 않았어요." : "")
                                : "같은 예약(" + duplicateId + "번)이 있지만 알람 등록을 확인하지 못했어요, 승운님.";
                    }
                    long id = db.addTask(title, body, runAt);
                    boolean alarmOk = id > 0 && Scheduler.scheduleTask(this, id, runAt);
                    // 165 질문지 거짓 완료 방지: DB 행·시각·목록·알람 등록을
                    // 실제로 확인한 뒤에만 예약 완료라고 말한다.
                    String[] saved = id > 0 ? db.taskDetails(id) : null;
                    boolean inList = false;
                    if (saved != null) {
                        for (String[] t : db.listTasks()) {
                            if (String.valueOf(id).equals(t[0])) { inList = true; break; }
                        }
                    }
                    boolean verified = alarmOk && saved != null && inList
                            && Long.parseLong(saved[3]) == runAt;
                    if (!verified) {
                        if (id > 0) { db.deleteTask(id); Scheduler.cancelTask(this, id); }
                        return "예약을 등록하지 못했어요, 승운님. 알람 등록이 확인되지 않아 완료라고 말하지 않을게요. 다시 한 번 말씀해 주세요.";
                    }
                    String when = new java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA)
                            .format(new java.util.Date(runAt));
                    String base = "'" + title + "' " + (recurrence.isEmpty() ? "" : recurrence + " ")
                            + when + "에 예약했어요. (" + id + "번, \"예약 목록 보여줘\"에서 확인할 수 있어요)";
                    // 190: 기상·알람은 삼성 시계에도 등록을 시도한다.
                    // 콜라 자체 예약은 항상 유지하고, 시계 등록은 검증 뒤에만 성공이라 말한다.
                    if (Alarm190.isWakeRequest(title) || Alarm190.isWakeRequest(arg)) {
                        return base + "\n" + requestSamsungClockAlarm(title, runAt, recurrence);
                    }
                    return base;
                }
                case "전화": {
                    String number = arg.replaceAll("[^0-9+*#]", "");
                    if (number.isEmpty()) return "전화번호를 알려주세요. 이름만으로는 바로 걸 수 없어요.";
                    Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
                    runOnUiThread(() -> startActivity(dial));
                    return number + " 번호로 전화 앱을 열었어요. 통화 버튼은 직접 눌러주세요.";
                }
                case "일정": {
                    String[] parts = arg.split("\\|", 2);
                    String eventTitle = parts[0].trim();
                    long begin = parts.length > 1 ? parseSchedule(parts[1]) : -1;
                    Intent event = new Intent(Intent.ACTION_INSERT)
                            .setData(android.provider.CalendarContract.Events.CONTENT_URI)
                            .putExtra(android.provider.CalendarContract.Events.TITLE, eventTitle);
                    if (begin > 0) {
                        event.putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin);
                        event.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin + 3600000L);
                    }
                    runOnUiThread(() -> startActivity(event));
                    return "일정 추가 화면을 열었어요. 저장 버튼은 직접 눌러주세요.";
                }
                case "연락처": {
                    if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        runOnUiThread(() -> requestPermissions(
                                new String[]{android.Manifest.permission.READ_CONTACTS}, 78));
                        return "연락처 권한을 허용한 뒤 다시 말해주세요.";
                    }
                    StringBuilder found = new StringBuilder();
                    try (android.database.Cursor cursor = getContentResolver().query(
                            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                            android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                            new String[]{"%" + arg + "%"}, null)) {
                        while (cursor != null && cursor.moveToNext() && found.length() < 600) {
                            found.append("- ").append(cursor.getString(0))
                                    .append(" ").append(cursor.getString(1)).append("\n");
                        }
                    }
                    return found.length() == 0 ? "연락처에서 '" + arg + "'를 못 찾았어요."
                            : "연락처에서 찾았어요.\n" + found.toString().trim();
                }
                case "파일": {
                    String[] parts = arg.split("\\|", 2);
                    String fileTitle = parts[0].trim();
                    String content = parts.length > 1 ? parts[1].trim() : fileTitle;
                    java.io.File file = WorkCards.saveResultFile(this, fileTitle, content);
                    return file == null ? "파일을 만들지 못했어요."
                            : "파일 '" + file.getName() + "'을 만들었어요. 작업 카드에서 열거나 공유할 수 있어요.";
                }

                case "아이디클릭": {
                    if (Tools.isSensitive(arg)) return "'" + arg + "'는 민감할 수 있어 승인 없이 누르지 않았어요.";
                    return AgentAccessibilityService.clickById(arg) ? arg + " 눌렀어요." : arg + " id를 못 찾았어요. 화면읽기로 id를 확인해 보세요.";
                }
                case "좌표클릭": {
                    String[] xy = arg.split("[,\\s]+");
                    if (xy.length < 2) return "좌표 형식이 잘못됐어요. 예: [도구:좌표클릭:540,1200]";
                    return AgentAccessibilityService.clickAt(Integer.parseInt(xy[0].trim()), Integer.parseInt(xy[1].trim()))
                            ? "좌표를 눌렀어요." : "앱 제어가 꺼져 있어요.";
                }
                case "롱프레스":
                    return AgentAccessibilityService.longPressText(arg) ? arg + " 길게 눌렀어요." : arg + "를 못 찾았어요.";
                case "스와이프":
                    return AgentAccessibilityService.swipe(arg) ? "스와이프했어요." : "앱 제어가 꺼져 있어요.";
                case "입력칸채우기":
                    return AgentAccessibilityService.fillFields(arg);
                case "웹열기": {
                    String[] parts = arg.split("\\|", 2);
                    String pageUrl = parts[0].trim();
                    if (!pageUrl.startsWith("http")) return "열 페이지 주소(URL)를 알려주세요.";
                    Intent web = new Intent(this, WebBrowseActivity.class)
                            .putExtra(WebBrowseActivity.EXTRA_URL, pageUrl);
                    if (parts.length > 1) web.putExtra(WebBrowseActivity.EXTRA_FILL_TEXT, parts[1].trim());
                    runOnUiThread(() -> startActivity(web));
                    return "로그인 세션을 유지하는 웹 열람 화면을 열었어요. 로그인·캡차·인증번호는 직접 입력해 주세요."
                            + (parts.length > 1 ? " 위쪽 '에디터에 글 넣기' 버튼으로 글을 넣을 수 있어요." : "");
                }
                case "예약목록": {
                    java.util.List<String[]> tasks = db.listTasks();
                    if (tasks.isEmpty()) return "예약된 작업이 없어요.";
                    StringBuilder sb = new StringBuilder("예약 목록이에요.\n");
                    java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA);
                    for (String[] t : tasks) {
                        sb.append(t[0]).append("번 · ").append(t[1]).append(" · ")
                                .append(fmt.format(new java.util.Date(Long.parseLong(t[4]))))
                                .append(t[2].startsWith("[반복:") ? " · 반복" : "")
                                .append(t[2].contains("[삼성시계]") ? " · 삼성 시계 연동" : "")
                                .append("\n");
                    }
                    sb.append("취소하려면 \"예약 1번 취소해줘\"처럼 말해주세요.");
                    return sb.toString().trim();
                }
                case "예약취소": {
                    // 190 GPT 검토: 전체 취소. 콜라 자체 예약과 삼성 시계 알람을 분리해 안내한다.
                    if (Alarm190.isCancelAll(arg)) {
                        java.util.List<String[]> all = db.listTasks();
                        if (all.isEmpty()) return "취소할 예약이 없어요, 승운님. 예약 목록이 비어 있어요.";
                        int samsungCount = 0;
                        for (String[] t : all) {
                            long tid = Long.parseLong(t[0]);
                            if (t[2].contains("[삼성시계]")) samsungCount++;
                            Scheduler.cancelTask(this, tid);
                            db.deleteTask(tid);
                        }
                        boolean empty = db.listTasks().isEmpty();
                        if (!empty) return "예약을 전부 취소하지 못했어요, 승운님. \"예약 목록 보여줘\"로 남은 예약을 확인해 주세요.";
                        return "콜라 예약 " + all.size() + "건을 전부 취소했어요, 승운님."
                                + (samsungCount > 0 ? " 그중 삼성 시계 연동이 " + samsungCount + "건 있었어요. "
                                        + Alarm190.samsungCancelGuide() : "");
                    }
                    // 165: 번호가 없으면 방금/최근 예약 맥락으로 가장 최근 예약을 찾는다.
                    long taskId = LocalTools.resolveCancelTaskId(arg, db.latestScheduledTaskId(),
                            db.listTasks(), System.currentTimeMillis());
                    if (taskId <= 0) return db.listTasks().isEmpty()
                            ? "취소할 예약이 없어요, 승운님. 예약 목록이 비어 있어요."
                            : "그 시간 예약은 못 찾았어요, 승운님. \"예약 목록 보여줘\"로 확인해 주세요.";
                    String[] before = db.taskDetails(taskId);
                    boolean deleted = db.deleteTask(taskId);
                    Scheduler.cancelTask(this, taskId);
                    boolean gone = db.taskDetails(taskId) == null;
                    if (deleted && gone) {
                        String label = before == null ? "" : " '" + before[0] + "'";
                        boolean wasSamsung = before != null && before.length > 1
                                && before[1].contains("[삼성시계]");
                        return taskId + "번 예약" + label + "을 취소했어요. 걸린 알람도 같이 지웠어요."
                                + (wasSamsung ? " " + Alarm190.samsungCancelGuide() : "");
                    }
                    return taskId + "번 예약을 못 찾았어요. 혹시 남아 있던 알람은 지웠어요.";
                }
                case "일정조회": {
                    if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        runOnUiThread(() -> requestPermissions(
                                new String[]{android.Manifest.permission.READ_CALENDAR}, 79));
                        return "일정 권한을 허용한 뒤 다시 말해주세요.";
                    }
                    long now = System.currentTimeMillis();
                    StringBuilder sb = new StringBuilder();
                    try (android.database.Cursor cursor = getContentResolver().query(
                            android.provider.CalendarContract.Instances.CONTENT_URI,
                            new String[]{android.provider.CalendarContract.Instances.TITLE,
                                    android.provider.CalendarContract.Instances.BEGIN,
                                    android.provider.CalendarContract.Instances.END},
                            android.provider.CalendarContract.Instances.BEGIN + ">=? AND "
                                    + android.provider.CalendarContract.Instances.BEGIN + "<?",
                            new String[]{String.valueOf(now), String.valueOf(now + 7L * 86400000L)},
                            android.provider.CalendarContract.Instances.BEGIN + " ASC")) {
                        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA);
                        while (cursor != null && cursor.moveToNext() && sb.length() < 1200) {
                            sb.append("- ").append(fmt.format(new java.util.Date(cursor.getLong(1))))
                                    .append(" ").append(cursor.getString(0)).append("\n");
                        }
                    }
                    return sb.length() == 0 ? "앞으로 7일 안에 잡힌 일정이 없어요."
                            : "앞으로 7일 일정이에요.\n" + sb.toString().trim();
                }
                case "메일": {
                    return "메일 계정 연동은 아직 준비 중이에요. 설계는 잡아뒀어요: 승운님이 허락한 계정만 연결하고, 메일 요약·검색만 먼저 하며, 보내기는 승인 후에만 해요. 지금은 알림으로 온 메일 제목만 \"알림 읽어줘\"로 확인할 수 있어요.";
                }
                case "파일만들기": {
                    String[] parts = arg.split("\\|", 3);
                    if (parts.length < 3) return "파일 형식이 잘못됐어요. 예: [도구:파일만들기:제목|csv|내용]";
                    java.io.File file = Tools.createDocument(this, parts[0].trim(), parts[2].trim(),
                            parts[1].trim().toLowerCase());
                    return file == null ? "파일을 만들지 못했어요. 확장자는 csv/docx/xlsx/pdf/md 중 하나예요."
                            : "파일 '" + file.getName() + "'을 만들었어요.";
                }
                case "파일읽기": {
                    java.io.File file = findLocalFile(arg.trim());
                    if (file == null) return "'" + arg + "' 파일을 못 찾았어요. 콜라가 만든 파일이나 다운로드한 파일 이름을 알려주세요.";
                    return Tools.readLocalFile(file);
                }
                case "다운로드": {
                    String[] parts = arg.split("\\|", 2);
                    String fileUrl = parts[0].trim();
                    String fileName = parts.length > 1 ? parts[1].trim()
                            : fileUrl.substring(fileUrl.lastIndexOf('/') + 1);
                    try {
                        java.io.File file = Tools.downloadToFiles(this, fileUrl, fileName);
                        return "파일 '" + file.getName() + "'을 다운로드했어요. \"파일 읽어줘 " + file.getName() + "\"라고 하면 읽어드릴게요.";
                    } catch (Exception e) {
                        return "다운로드하지 못했어요. 주소나 연결을 확인해 주세요.";
                    }
                }
                default: return "모르는 도구예요: " + name;
            }
        } catch (Throwable e) {
            return "도구 실행에 실패했어요. 다른 방법으로 다시 시도해 볼게요.";
        }
    }


    private long parseTaskId(String arg) {
        if (arg == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(arg);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    private java.io.File findLocalFile(String name) {
        String[] dirs = {"results", "downloads", "miniapp_files"};
        for (String dirName : dirs) {
            java.io.File dir = new java.io.File(getFilesDir(), dirName);
            java.io.File[] files = dir.listFiles();
            if (files == null) continue;
            for (java.io.File file : files) {
                if (file.getName().equals(name) || file.getName().contains(name)) return file;
            }
        }
        java.io.File direct = new java.io.File(getFilesDir(), name);
        return direct.exists() ? direct : null;
    }



    /**
     * 190: ACTION_SET_ALARM으로 삼성 시계(없으면 기본 시계 앱)에 알람 등록을 요청한다.
     * 이 인텐트는 결과 콜백이 없어, 잠시 뒤 AlarmManager.getNextAlarmClock으로
     * 등록 여부를 검증해 채팅으로 따로 보고한다. 검증 전에는 성공이라 말하지 않는다.
     */
    private String requestSamsungClockAlarm(String title, long runAt, String recurrence) {
        if (!Alarm190.clockEligible(runAt, System.currentTimeMillis(), recurrence)) {
            return "삼성 시계 알람은 다음 발생 시각만 잡을 수 있어 이번 예약은 콜라 자체 예약으로만 알려드릴게요.";
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(runAt);
        Intent intent = new Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                .putExtra(android.provider.AlarmClock.EXTRA_HOUR, cal.get(java.util.Calendar.HOUR_OF_DAY))
                .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, cal.get(java.util.Calendar.MINUTE))
                .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE,
                        Alarm190.reminderText(title, title))
                .putExtra(android.provider.AlarmClock.EXTRA_VIBRATE, true)
                .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
        java.util.List<Integer> days = Alarm190.daysFor(recurrence, runAt);
        if (!days.isEmpty()) {
            intent.putExtra(android.provider.AlarmClock.EXTRA_DAYS,
                    new java.util.ArrayList<>(days));
        }
        // 삼성 시계가 있으면 그쪽으로 고정하고, 없으면 기본 시계 앱에 맡긴다.
        try {
            getPackageManager().getPackageInfo("com.sec.android.app.clockpackage", 0);
            intent.setPackage("com.sec.android.app.clockpackage");
        } catch (Throwable ignored) {}
        if (intent.resolveActivity(getPackageManager()) == null) {
            return "삼성 시계 앱을 찾지 못해 콜라 자체 예약으로만 알려드릴게요.";
        }
        // GPT 검토: 등록 직전 다음 알람을 저장해 등록 후와 비교한다.
        long beforeTrigger = 0;
        String beforePackage = "";
        try {
            android.app.AlarmManager beforeManager = getSystemService(android.app.AlarmManager.class);
            android.app.AlarmManager.AlarmClockInfo beforeNext =
                    beforeManager == null ? null : beforeManager.getNextAlarmClock();
            if (beforeNext != null) {
                beforeTrigger = beforeNext.getTriggerTime();
                if (beforeNext.getShowIntent() != null) {
                    beforePackage = beforeNext.getShowIntent().getCreatorPackage();
                }
            }
        } catch (Throwable ignored) {}
        if (Alarm190.sameClockAlarmAlready(beforeTrigger, beforePackage, runAt)) {
            db.audit("samsung_clock_alarm_unverified", title + " / " + runAt + " / preexisting");
            return "같은 시각의 시계 알람이 이미 있어요, 승운님. 중복 등록을 피하려고 새로 요청하지 않았고, "
                    + "그 알람이 이번 예약인지는 확인하지 못했어요. 콜라 자체 예약은 그대로 유지돼요.";
        }
        final long beforeTriggerFinal = beforeTrigger;
        final String beforePackageFinal = beforePackage;
        try {
            runOnUiThread(() -> {
                try { startActivity(intent); } catch (Throwable ignored) {}
            });
        } catch (Throwable e) {
            return "삼성 시계 알람 등록을 요청하지 못했어요. 콜라 자체 예약으로 알려드릴게요.";
        }
        // 등록 검증: 다음 알람이 이 예약과 같고 시계 앱 것이면 확인된 것으로 본다.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Alarm190.ClockVerify verify;
            try {
                android.app.AlarmManager manager =
                        getSystemService(android.app.AlarmManager.class);
                android.app.AlarmManager.AlarmClockInfo next =
                        manager == null ? null : manager.getNextAlarmClock();
                long trigger = next == null ? 0 : next.getTriggerTime();
                String pkg = "";
                if (next != null && next.getShowIntent() != null) {
                    pkg = next.getShowIntent().getCreatorPackage();
                }
                verify = Alarm190.verifyNextAlarm(beforeTriggerFinal, beforePackageFinal, trigger, pkg, runAt);
            } catch (Throwable e) {
                verify = Alarm190.ClockVerify.UNVERIFIED;
            }
            db.audit("samsung_clock_alarm_" + verify.name().toLowerCase(java.util.Locale.ROOT),
                    title + " / " + runAt);
            db.addMessage("agent", Alarm190.clockStatusText(verify, runAt));
            refresh();
        }, 2500);
        return "삼성 시계 알람 등록도 요청했어요. 등록이 확인되면 바로 알려드릴게요. "
                + "콜라 자체 예약도 같이 걸어뒀어요.";
    }

    private String recurrenceRule(String arg) {
        if (arg == null) return "";
        java.util.regex.Matcher hours = java.util.regex.Pattern.compile("(\\d+)\\s*시간마다").matcher(arg);
        if (hours.find()) return hours.group(1) + "시간마다";
        java.util.regex.Matcher mins = java.util.regex.Pattern.compile("(\\d+)\\s*분마다").matcher(arg);
        if (mins.find()) return mins.group(1) + "분마다";
        if (arg.contains("매월")) return "매월";
        if (arg.contains("매주")) return "매주";
        String[] days = {"일요일", "월요일", "화요일", "수요일", "목요일", "금요일", "토요일"};
        for (String day : days) if (arg.contains("매" + day) || arg.contains(day + "마다")) return day;
        if (arg.contains("평일")) return "평일";
        if (arg.contains("매일")) return "매일";
        return "";
    }

    private long parseSchedule(String arg) {
        return LocalTools.parseScheduleMillis(arg, System.currentTimeMillis());
    }

    private void startVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 11);
            Toast.makeText(this, "마이크 권한을 허용하고 다시 눌러주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "음성 인식을 쓸 수 없어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        android.speech.SpeechRecognizer recognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { Toast.makeText(MainActivity.this, "듣고 있어요…", Toast.LENGTH_SHORT).show(); }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onError(int e) { Toast.makeText(MainActivity.this, "음성을 못 알아들었어요.", Toast.LENGTH_SHORT).show(); recognizer.destroy(); }
            public void onResults(Bundle results) {
                java.util.ArrayList<String> list = results.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                recognizer.destroy();
                if (list != null && !list.isEmpty()) {
                    inputView.setText(list.get(0));
                    sendMessage();
                }
            }
            public void onPartialResults(Bundle p) {}
            public void onEvent(int t, Bundle p) {}
        });
        Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ko-KR");
        recognizer.startListening(intent);
    }

    private boolean isCancelCommand(String text) {
        if (text == null) return false;
        String c = compactText(text);
        if (c.contains("취소하지마") || c.contains("멈추지마") || c.contains("그만하지마")) return false;
        if ((c.contains("예약") || c.contains("알람") || c.contains("알림")
                || c.contains("일정") || c.contains("리마인더")) && c.contains("취소")) return false;
        return c.equals("취소") || c.contains("취소해") || c.contains("취소하라고")
                || c.contains("사진취소") || c.contains("사진수정취소")
                || c.contains("이미지취소") || c.contains("그림취소")
                || c.contains("작업취소") || c.contains("전부취소") || c.contains("모두취소")
                || c.contains("최근작업") && c.contains("취소")
                || c.contains("마지막작업") && c.contains("취소")
                || c.contains("방금작업") && c.contains("취소")
                || c.matches(".*\\d+번.*취소.*")
                || c.equals("그만") || c.contains("그만해") || c.equals("멈춰")
                || c.contains("멈춰줘") || c.contains("중단해");
    }

    /** 진행 중·대기 중 작업 카드 번호 목록. 최근 것부터. */
    private java.util.List<Long> activeWorkCardIds() {
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (String[] item : db.recentChatItems(120)) {
            if (!"work".equals(item[1])) continue;
            try {
                org.json.JSONObject card = new org.json.JSONObject(item[2]);
                if (WorkCards.isActive(card.optString("status", ""))) {
                    ids.add(Long.parseLong(item[0]));
                }
            } catch (Exception ignored) {}
        }
        java.util.Collections.reverse(ids);
        for (Long id : workFutures.keySet()) {
            if (id > 0 && !ids.contains(id)) ids.add(0, id);
        }
        return ids;
    }

    private boolean isPhotoWorkCard(long workId) {
        String title = WorkCards.read(db, workId).optString("title", "");
        return title.contains("사진") || title.contains("이미지") || title.contains("그림");
    }

    /**
     * 취소는 새 일이 아니라 멈추는 일이다.
     * 사진 취소는 사진 작업만, 번호·최근 지정은 그 작업만, 나머지는 전부 멈춘다.
     */
    private boolean handleCancelCommand(String text) {
        if (!isCancelCommand(text)) return false;
        String c = compactText(text);
        java.util.List<Long> active = activeWorkCardIds();

        boolean photoOnly = c.contains("사진취소") || c.contains("사진수정취소")
                || c.contains("이미지취소") || c.contains("그림취소");
        if (photoOnly) {
            java.util.List<Long> photoIds = new java.util.ArrayList<>();
            for (long id : active) if (isPhotoWorkCard(id)) photoIds.add(id);
            if (photoIds.isEmpty() && ImageEngine.isGenerating()) {
                AgentForegroundService.cancelPhotoEdit(-1L);
                ImageEngine.forceStopGeneration();
                db.addMessage("agent", "사진 작업을 취소했어요.");
                return true;
            }
            if (photoIds.isEmpty()) {
                db.addMessage("agent", "취소할 사진 작업이 없어요.");
                return true;
            }
            for (long id : photoIds) cancelWork(id, false, true);
            hideWorkProgress();
            clearStreamingBubble();
            db.addMessage("agent", "사진 작업을 취소했어요.");
            return true;
        }

        boolean recentOnly = c.contains("최근작업") || c.contains("마지막작업")
                || c.contains("방금작업") || c.contains("최근카드") || c.contains("마지막카드");
        if (recentOnly) {
            if (active.isEmpty()) {
                db.addMessage("agent", "취소할 작업이 없어요.");
                return true;
            }
            cancelWork(active.get(0), false, true);
            hideWorkProgress();
            clearStreamingBubble();
            db.addMessage("agent", "최근 작업을 취소했어요.");
            return true;
        }

        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)\\s*번").matcher(text == null ? "" : text);
        if (m.find() && (c.contains("작업") || c.contains("카드") || c.contains("취소"))) {
            long number = Long.parseLong(m.group(1));
            Long target = null;
            if (active.contains(number)) {
                target = number;
            } else if (number >= 1 && number <= active.size()) {
                // 화면 번호가 아니라 순서로 말한 경우: 최근 작업부터 1번으로 본다.
                target = active.get((int) number - 1);
            }
            if (target == null) {
                db.addMessage("agent", "그 번호의 진행 중 작업이 없어요.");
                return true;
            }
            cancelWork(target, false, true);
            hideWorkProgress();
            clearStreamingBubble();
            db.addMessage("agent", "#" + target + " 작업을 취소했어요.");
            return true;
        }

        // 165: 진행 중 작업이 없고 "그거/방금" 취소인데 최근 대화가 예약이면
        // 방금 만든 예약을 취소한다(번호를 되묻지 않는다).
        if (active.isEmpty() && (c.contains("그거") || c.contains("방금") || c.contains("아까"))
                && db.latestScheduledTaskId() > 0) {
            String recent = String.join(" ", db.recentMessages(6));
            if (recent.contains("예약") || recent.contains("알람")) {
                db.addMessage("agent", executeTool("예약취소", text));
                return true;
            }
        }
        cancelAllWork();
        return true;
    }

    private void cancelAllWork() {
        java.util.List<Long> ids = activeWorkCardIds();
        for (long id : ids) cancelWork(id, false, true);
        for (Long id : new java.util.ArrayList<>(workFutures.keySet())) {
            if (id < 0) cancelWork(id, false, true);
        }
        ImageJobs.cancel(this, -1L);
        AgentForegroundService.cancelPhotoEdit(-1L);
        ImageEngine.forceStopGeneration();
        // 125: 토큰은 각 작업 종료 전이에서만 지운다.
        hideWorkProgress();
        clearStreamingBubble();
        db.addMessage("agent", "취소했어요.");
    }

    /** 채팅 사진 수정은 포그라운드 서비스에서 돌려 앱을 닫아도 이어지게 한다. */
    private void startPhotoEditService(String instruction) {
        long workId = WorkCards.create(db, "사진 수정 중",
                activeWorkCount() > 0
                        ? "앞 작업이 끝나면 바로 시작할게요." : "작업을 시작했어요.");
        if (activeWorkCount() > 0) {
            WorkCards.update(db, workId, "대기 중", "앞 작업이 끝나면 바로 시작할게요.", null, null);
        }
        refresh();
        statusView.setText("생각 중…");
        showWorkProgress("사진 수정 중");
        beginWorkToken(workId);
        // 무한 진행 감시: 448px·12스텝 완성도 우선이라 8분으로는 정상 작업도 끊긴다.
        // 샘플링 상한(30분)보다 긴 35분에서만 스스로 멈춘다.
        workCardHandler.postDelayed(() -> {
            String status = WorkCards.read(db, workId).optString("status", "");
            if (activeWorkTokens.contains(workId)
                    && !cancelledWorkIds.contains(workId)
                    && !finishedWorkIds.contains(workId)) {
                cancelWork(workId, true);
            }
        }, 35L * 60L * 1000L);
        Intent intent = new Intent(this, AgentForegroundService.class)
                .setAction(AgentForegroundService.ACTION_PHOTO_EDIT)
                .putExtra(AgentForegroundService.EXTRA_WORK_ID, workId)
                .putExtra(AgentForegroundService.EXTRA_INSTRUCTION, instruction);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Throwable e) {
            // 서비스 시작이 막히면 기존 방식으로라도 처리하고 솔직히 알린다.
            db.addMessage("agent", "백그라운드 서비스를 시작하지 못해 앱 안에서 사진 수정을 이어갈게요.");
            submitWork(workId, () -> {
                WorkCards.markToolAttempt(db, workId, "사진 수정 중");
                WorkCards.update(db, workId, "진행 중", "사진 수정 중", null, null);
                String out = editPendingPhoto(instruction);
                finishModelTask(workId, cleanReply(out),
                        PhotoEditWorker.isSuccessResult(out));
            });
        }
    }

    private void submitWork(long workId, Runnable task) {
        java.util.concurrent.Future<?> future = agentExecutor.submit(task);
        watchWork(workId, future);
    }

    /** 사용자 대화 전용 줄. 배경 작업(우편함·예약) 대기열과 분리되어 있다. */
    private void submitChatWork(long workId, Runnable task) {
        java.util.concurrent.Future<?> future = chatExecutor.submit(task);
        watchWork(workId, future);
    }

    private void watchWork(long workId, java.util.concurrent.Future<?> future) {
        if (workId == 0) return;
        workFutures.put(workId, future);
        // 무한 진행 감시: 작업 카드는 8분, 카드 없는 일반 대화는 4분 넘게
        // 끝나지 않으면 스스로 멈추고 이유를 알린다. 취소 뒤 늦게 끝난 스레드의
        // 결과는 finishModelTask 가드가 버려 중복 답장·이중 차감을 막는다.
        long watchdogMs = workId < 0 ? 4L * 60L * 1000L : 8L * 60L * 1000L;
        workCardHandler.postDelayed(() -> {
            if (activeWorkTokens.contains(workId)
                    && !cancelledWorkIds.contains(workId)
                    && !finishedWorkIds.contains(workId)) {
                cancelWork(workId, true);
            }
        }, watchdogMs);
    }

    private void cancelWork(long workId, boolean timeout) {
        cancelWork(workId, timeout, false);
    }

    private void cancelWork(long workId, boolean timeout, boolean silent) {
        // 0은 카드도 스레드도 없는 값. 음수는 카드 없는 대화의 워치독 id라
        // 여기서 막으면 "무한 생각 중" 감시가 아예 돌지 않는다(122 수정).
        if (workId == 0) return;
        synchronized (workStateLock) {
            if (finishedWorkIds.contains(workId)) return;
            if (!cancelledWorkIds.add(workId)) return;
        }
        java.util.concurrent.Future<?> future = workFutures.remove(workId);
        if (future != null) future.cancel(true);
        // 사진 작업 취소일 때만 이미지 엔진을 강제 종료한다. 다른 작업 취소가 사진까지 죽이지 않는다.
        if (isPhotoWorkCard(workId)) {
            if (!ImageJobs.cancel(this, workId)) AgentForegroundService.cancelPhotoEdit(workId);
            ImageEngine.forceStopGeneration();
        }
        if (workId > 0) {
            WorkCards.update(db, workId, "취소됨",
                    timeout ? "응답이 없어 스스로 멈췄어요." : "승운님이 취소했어요.", "", null);
        }
        endWorkToken(workId);
        if (silent) return;
        runOnUiThread(() -> {
            hideWorkProgress();
            clearStreamingBubble();
            db.addMessage("agent", timeout
                    ? (workId < 0
                        ? "답이 너무 오래 걸려 스스로 멈췄어요, 승운님. 다시 말해 주시면 바로 다시 답할게요."
                        : "작업이 오래 응답이 없어 스스로 멈췄어요. 다시 말해 주시면 새로 시작할게요.")
                    : "취소했어요.");
            refresh();
        });
    }

    /** 192 GPT 재검토: 양수 작업 카드와 음수 일반 대화 모두 취소 대상이다. */
    private boolean isWorkCancelled(long workId) {
        return workId != 0 && cancelledWorkIds.contains(workId);
    }

    private void runAsyncTool(String label, java.util.function.Supplier<String> job) {
        long workId = WorkCards.create(db, label, activeWorkCount() > 0
                ? "앞 작업이 끝나면 바로 시작할게요." : "작업을 시작했어요.");
        if (activeWorkCount() > 0) {
            WorkCards.update(db, workId, "대기 중", "앞 작업이 끝나면 바로 시작할게요.", null, null);
        }
        refresh();
        statusView.setText("생각 중…");
        showWorkProgress(label);
        beginWorkToken(workId);
        submitWork(workId, () -> {
            WorkCards.markToolAttempt(db, workId, label);
            WorkCards.update(db, workId, "진행 중", label, null, null);
            runOnUiThread(this::refresh);
            String out;
            boolean success = true;
            try { out = job.get(); }
            catch (Throwable e) { out = "실패했어요. 다른 방법으로 다시 시도해 볼게요."; success = false; }
            finishModelTask(workId, cleanReply(out), success);
        });
    }


    /** 검색·페이지 요약도 일반 대화와 같은 두뇌 라우팅(서버 우선)을 탄다. 실패하면 null. */
    private String summarizeWithBrain(String prompt, String userText) {
        try {
            String out = generateRouted(prompt, userText, false, 1);
            if (out == null || out.trim().isEmpty()
                    || out.contains("서버 두뇌가 지금 답을 못 했어요")
                    || out.contains("아직 두뇌가 준비 안 됐어요")) return null;
            return cleanReply(out);
        } catch (Throwable e) {
            return null;
        }
    }

    /** "업데이트해줘/확인해줘/설치해줘"는 직접 명령으로 처리한다. 건의·질문은 제외. */
    private boolean isUpdateCommand(String text) {
        if (text == null) return false;
        String c = text.toLowerCase().replaceAll("[\\s?!？.,~]+", "");
        if (c.contains("건의")) return false;
        if (c.contains("어떻게") || c.contains("할수있") || c.contains("가능하")) return false;
        if (c.matches("(업데이트|패치)(해줘|해|해주세요|확인해줘|확인해|확인|있어|있나요|됐어|됐나요|새버전)?")) return true;
        if (c.contains("업데이트") && (c.contains("해줘") || c.contains("확인") || c.contains("설치"))) return true;
        if (c.contains("패치") && (c.contains("해줘") || c.contains("확인"))) return true;
        if (c.matches("(업데이트)?설치(해줘|해|해주세요)")) return true;
        return false;
    }

    /**
     * 185: 관계 이름은 기록에서 찾는다. 주인 기억을 먼저, 그다음 전체 기억
     * (미니앱·인수인계 출처 포함), 마지막으로 최근 대화까지 훑는다.
     */
    private String findGirlfriendNameFromRecords() {
        java.util.List<String> records = new java.util.ArrayList<>();
        records.addAll(db.searchOwnerMemories("여자친구", 30));
        records.addAll(db.searchOwnerMemories("여친", 30));
        records.addAll(db.searchOwnerMemories("공주", 30));
        String name = LocalTools.girlfriendNameFromMemories(records);
        if (name != null) return name;
        records.clear();
        records.addAll(db.searchAllMemories("여자친구", 50));
        records.addAll(db.searchAllMemories("여친", 50));
        records.addAll(db.searchAllMemories("공주", 50));
        records.addAll(db.searchAllMemories("", 300));
        name = LocalTools.girlfriendNameFromMemories(records);
        if (name != null) return name;
        // 186: 최근 대화는 사용자 서술과 이름만 답한 흐름만 근거로 삼는다.
        java.util.List<String> recent = db.recentMessages(60);
        name = LocalTools.girlfriendNameFromMemories(recent);
        if (name != null) return name;
        return LocalTools.girlfriendNameFromRecentDialogue(recent);
    }

    /**
     * 185 답 검증: 두뇌가 "기억에 없어요"라고 했는데 기록 검색으로 이름이
     * 찾아지면, 그 답을 버리고 기록 기준 답으로 바꾼다.
     */
    private String verifyMemoryAnswer(String userText, String reply) {
        if (reply == null) return reply;
        boolean nameContext = LocalTools.isGirlfriendNameQuestion(userText)
                || LocalTools.isMemorySaveChallenge(userText);
        if (!nameContext) return reply;
        String name = findGirlfriendNameFromRecords();
        boolean unknownClaim = reply.contains("기억에 없어") || reply.contains("모르겠")
                || reply.contains("알 수 없");
        boolean saveClaim = reply.contains("저장했") || reply.contains("기억장에")
                || reply.contains("기억해뒀") || reply.contains("저장 완료");
        if (name != null && (unknownClaim || saveClaim)) {
            // 기록에서 찾은 이름만 답한다. 저장 주장도 DB 검증 뒤에만 유지한다.
            return saveGirlfriendNameVerified(name)
                    ? "네, 기억해요, 승운님. 여자친구 이름은 " + name + "이에요."
                    : "기록에서는 찾았지만 기억 저장 확인에 실패했어요, 승운님. "
                            + "저장 완료라고 말하지 않을게요.";
        }
        if (name == null && saveClaim) {
            return "죄송해요, 승운님. 저장 기록을 확인하지 못해서 저장 완료라고 "
                    + "말하면 안 됐어요. 이름을 다시 알려주시면 저장하고 확인까지 할게요.";
        }
        return reply;
    }

    /**
     * 187 거짓 완료 차단: 이름 기억은 DB에 쓰고 같은 행을 다시 읽어
     * 확인한 뒤에만 저장 완료로 말한다.
     */
    private boolean saveGirlfriendNameVerified(String name) {
        if (name == null || name.trim().isEmpty()) return false;
        String body = "여자친구 이름은 " + name.trim();
        return db.addMemoryVerified(body, "owner_chat")
                && name.trim().equals(LocalTools.girlfriendNameFromMemories(
                        db.searchOwnerMemories("여자친구 이름은 " + name.trim(), 10)));
    }

    private String toolAction(String text) {
        // 165 질문지: 계산·순서 회상·여자친구 이름·알람 등록은 모델에 맡기지 않고
        // 앱이 직접 처리한다(오답·환각·거짓 완료 방지). 개인정보는 폰 안에서만 쓴다.
        String calc = LocalTools.arithmeticAnswer(text);
        if (calc != null) return calc;
        if (LocalTools.isRecallQuestion(text)) {
            return LocalTools.recallAnswer(db.recentMessages(8), text);
        }
        // 186: 사용자가 직접 알려준 이름은 서술형일 때만 기억에 저장한다.
        // 질문 문장에서 뽑은 단어는 저장도 답도 하지 않는다.
        // 187: 저장 완료는 DB 재읽기 검증 뒤에만 말한다.
        String statedName = LocalTools.girlfriendNameStatement(text);
        if (statedName != null) {
            return saveGirlfriendNameVerified(statedName)
                    ? "알겠어요, 승운님. 여자친구 이름은 " + statedName
                            + "이라고 폰 안에 저장하고 확인했어요."
                    : "죄송해요, 승운님. 이름 저장을 확인하지 못했어요. "
                            + "저장 완료라고 말하지 않을게요. 다시 알려주세요.";
        }
        String bareName = LocalTools.bareNameReply(text);
        if (bareName != null
                && bareName.equals(LocalTools.girlfriendNameFromRecentDialogue(
                        db.recentMessages(12)))) {
            return saveGirlfriendNameVerified(bareName)
                    ? "알겠어요, 승운님. 여자친구 이름은 " + bareName
                            + "이라고 폰 안에 저장하고 확인했어요."
                    : "죄송해요, 승운님. 이름 저장을 확인하지 못했어요. "
                            + "저장 완료라고 말하지 않을게요. 다시 알려주세요.";
        }
        // 187 실기기 사례: "기억장에 저장했다며"는 두뇌에 맡기지 않는다.
        // 저장 기록과 최근 대화의 이름 정정을 확인하고, 찾으면 저장 검증
        // 뒤에만 답하며, 못 찾으면 저장 주장이 잘못됐음을 정직하게 말한다.
        if (LocalTools.isMemorySaveChallenge(text)) {
            String name = findGirlfriendNameFromRecords();
            if (name != null && saveGirlfriendNameVerified(name)) {
                return "죄송해요, 승운님. 아까는 저장 확인 없이 말했어요. "
                        + "지금 기록에서 찾아 여자친구 이름은 " + name
                        + "이라고 저장하고 확인했어요.";
            }
            return "죄송해요, 승운님. 저장 기록을 확인하지 못했어요. "
                    + "아까 저장 완료라고 말한 건 잘못이었어요. "
                    + "이름을 다시 알려주시면 저장하고 확인까지 할게요.";
        }
        if (LocalTools.isGirlfriendNameQuestion(text)) {
            // 185 구조 개조(승운님 정정): 개인 정보를 코드에 넣지 않는다.
            // 주인 기억 -> 전체 기억(미니앱·인수인계 포함) -> 최근 대화 순으로
            // 실제로 검색해 찾은 이름만 답한다.
            String name = findGirlfriendNameFromRecords();
            // 187: 최근 대화에서만 찾은 이름도 DB 저장 검증 뒤에만
            // "기억해요"라고 답한다. 검증 실패면 완료로 말하지 않는다.
            if (name != null && !saveGirlfriendNameVerified(name)) {
                return "기록에서는 찾았지만 기억 저장 확인에 실패했어요, 승운님. "
                        + "저장 완료라고 말하지 않을게요.";
            }
            boolean asksMine = text.contains("내 이름") || text.contains("나의 이름")
                    || text.contains("내가 누구");
            String owner = prefs.getString("owner_name", "").trim();
            if (asksMine) {
                String mine = owner.isEmpty() ? "아직 저장된 이름이 없어요"
                        : "승운님 이름은 " + owner + "이에요";
                return name != null
                        ? "네, 기억해요, 승운님. " + mine + ", 여자친구 이름은 " + name + "이에요."
                        : mine + ". 여자친구 이름은 기억에서 못 찾았어요, 승운님.";
            }
            return name != null
                    ? "네, 기억해요, 승운님. 여자친구 이름은 " + name + "이에요."
                    : "여자친구 이름이 제 기억에 없어요, 승운님. 알려주시면 폰 안에만 기억해둘게요.";
        }
        if (text.contains("기억") && (text.contains("찾아") || text.contains("뭐 있어")
                || text.contains("보여줘") || text.contains("알려줘"))) {
            String query = text.replace("기억", "").replace("찾아줘", "").replace("찾아", "")
                    .replace("뭐 있어", "").replace("보여줘", "").replace("알려줘", "").trim();
            return executeTool("기억찾기", query);
        }
        if (text.startsWith("기억 삭제") || text.startsWith("기억 지워")) {
            String query = text.replaceFirst("^기억\s*(삭제|지워)(줘|주세요)?\s*", "").trim();
            if (!query.isEmpty()) return executeTool("기억삭제", query);
        }
        if (text.startsWith("기억 수정")) {
            String rest = text.replaceFirst("^기억\s*수정(해줘|해|해주세요)?\s*", "").trim();
            String[] parts = rest.split("\s*->\s*|\s*→\s*", 2);
            if (parts.length == 2) return executeTool("기억수정", parts[0] + "|" + parts[1]);
            return "기억 수정은 '기억 수정 옛내용 -> 새내용'처럼 말해 주세요.";
        }
        if (needsBrainContext(text)) return null;
        // 화면 이동형 직접 명령
        if (text.contains("연락처") && (text.contains("열어") || text.contains("보여") || text.contains("목록"))) {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    android.provider.ContactsContract.Contacts.CONTENT_URI));
            return "연락처 열었어요.";
        }
        if (text.contains("사진") && (text.contains("수정") || text.contains("편집") || text.contains("보정") || text.contains("열어"))) {
            startActivity(new Intent(this, PhotoEditActivity.class));
            return "사진 AI 수정 화면 열었어요. 사진 고르고 어떻게 바꿀지 말로 적어보세요.";
        }
        if (text.contains("보조 앱") || text.contains("보조앱")) {
            startActivity(new Intent(this, HelperAppsActivity.class));
            return "보조 앱 목록 열었어요. 필요한 게 있으면 설치 화면으로 이어줄게요.";
        }
        if (text.contains("백업") && (text.contains("해") || text.contains("만들") || text.contains("열어") || text.contains("이전"))) {
            startActivity(new Intent(this, BackupActivity.class));
            return "백업 화면 열었어요. 파일 만들거나 불러올 수 있어요.";
        }
        if ((text.contains("학습") || text.contains("배우")) && (text.contains("열어") || text.contains("화면") || text.contains("탭"))) {
            startActivity(new Intent(this, LearnActivity.class));
            return "학습 화면 열었어요. 영상·사이트·어플을 보여주면 배울게요.";
        }
        if (text.contains("미니앱") && (text.contains("목록") || text.contains("보여") || text.contains("열어"))) {
            startActivity(new Intent(this, MiniAppsActivity.class));
            return "미니앱 목록 열었어요.";
        }
        if (text.contains("설정") && (text.contains("열어") || text.contains("보여") || text.contains("켜"))) {
            startActivity(new Intent(this, AdminActivity.class));
            return "설정 열었어요.";
        }
        if (text.contains("로그") && (text.contains("보여") || text.contains("확인") || text.contains("열어") || text.contains("읽"))) {
            if (text.contains("화면") || text.contains("열어")) {
                startActivity(new Intent(this, LogActivity.class));
                return "로그 화면 열었어요.";
            }
            return executeTool("로그확인", "");
        }
        if (text.contains("시스템 알림") && (text.contains("정리") || text.contains("지워") || text.contains("삭제"))) {
            int removed = db.deleteSystemNotices();
            lastTranscriptHash = 0;
            if (removed == 0) return "정리할 시스템 알림 기록이 없어요. 대화와 기억은 그대로예요.";
            return "시스템 알림 기록 " + removed + "개를 정리했어요. 대화와 기억은 그대로예요.";
        }
        if (text.contains("업데이트") && (text.contains("있") || text.contains("됐") || text.contains("새 버전"))) {
            checkUpdates(true);
            statusView.setText("업데이트 확인 중…");
            return "";
        }
        // 웹 주소 붙여넣기
        java.util.regex.Matcher urlM = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        if (urlM.find() && (text.contains("읽") || text.contains("요약") || text.contains("학습") || text.trim().equals(urlM.group()))) {
            String url = urlM.group();
            runAsyncTool("페이지 읽는 중", () -> {
                String body = Tools.webRead(url);
                String summary = summarizeWithBrain(
                        "다음 내용을 한국어로 5문장 이내로 요약해라. 주인님이라고 부르지 마라.\n"
                                + body.substring(0, Math.min(2500, body.length())), text);
                if (summary != null) return summary;
                return body.substring(0, Math.min(1200, body.length()));
            });
            return "";
        }
        if (text.contains("검색해") || text.startsWith("검색 ") || text.contains("알아봐줘")) {
            String q = text.replace("검색해줘", "").replace("검색해", "").replace("알아봐줘", "").replaceFirst("^검색\\s*", "").trim();
            if (!q.isEmpty()) {
                runAsyncTool("검색 중: " + q, () -> {
                    String results = Tools.webSearch(q);
                    if (!results.startsWith("검색 결과")) {
                        String summary = summarizeWithBrain(
                                "검색어 '" + q + "'의 검색 결과를 보고 한국어로 짧게 답해라. 주인님이라고 부르지 마라.\n" + results, text);
                        if (summary != null) return summary;
                    }
                    return results;
                });
                return "";
            }
        }

        if ((text.contains("예약") || text.contains("알람") || text.contains("알림")
                || text.contains("일정") || text.contains("리마인더"))
                && (text.contains("취소") || text.contains("지워") || text.contains("삭제"))) {
            return executeTool("예약취소", text);
        }
        if ((text.contains("예약") || text.contains("알람"))
                && (text.contains("목록") || text.contains("뭐 있어") || text.contains("보여줘"))) {
            return executeTool("예약목록", "");
        }
        if (text.contains("예약") && (text.contains("수정") || text.contains("바꿔"))) {
            long taskId = parseTaskId(text);
            long newRunAt = parseSchedule(text);
            if (taskId > 0 && newRunAt > 0 && db.updateTask(taskId, null, null, newRunAt)) {
                Scheduler.scheduleTask(this, taskId, newRunAt);
                return taskId + "번 예약 시간을 바꿨어요.";
            }
            return "바꿀 예약 번호와 새 시간을 알려주세요. 예: 예약 1번 내일 오전 9시로 바꿔줘";
        }
        if ((text.contains("일정") && (text.contains("뭐") || text.contains("조회") || text.contains("보여") || text.contains("확인")))
                || text.contains("스케줄 보여")) {
            return executeTool("일정조회", "");
        }
        if (text.contains("메일") && (text.contains("요약") || text.contains("확인") || text.contains("뭐 왔") || text.contains("읽어"))) {
            return executeTool("메일", "");
        }
        if (text.contains("방금 페이지") && (text.contains("요약") || text.contains("읽어") || text.contains("뭐"))) {
            String pageText = prefs.getString("web_last_text", "");
            if (pageText.isEmpty()) return "아직 가져온 페이지가 없어요. 웹 열람 화면에서 '페이지 글자 가져오기'를 눌러주세요.";
            return pageText.substring(0, Math.min(1200, pageText.length()));
        }
        // 알림 설정성 문장(끄기/조용히)은 알림 읽기가 아니다
        if (text.contains("알림") && (text.contains("울리지 마") || text.contains("울리지마") || text.contains("꺼줘") || text.contains("조용히 해") || text.contains("소리 꺼") || text.contains("진동 꺼"))) {
            return "네, 이 화면을 보고 계실 때는 답변 완료 알림이 울리지 않게 했어요. 다른 화면에 계실 때만 알려드릴게요.";
        }
        // 알림 읽기는 명시적으로 읽어달라고 할 때만 ("알림" 단어만으로 실행 금지)
        if (java.util.regex.Pattern.compile("알림\\s*(을|를|이|가)?\\s*(읽어|뭐\\s*왔|확인해|보여줘|알려줘)").matcher(text).find()
                || text.contains("알림 뭐 왔어") || text.contains("알림 읽어줘")) {
            return executeTool("알림읽기", "");
        }
        if (text.contains("미니앱") && (text.contains("만들어") || text.contains("생성"))) {
            String name = text.replace("미니앱", "").replace("만들어줘", "").replace("만들어", "").replace("생성해줘", "").trim();
            if (name.isEmpty()) name = "새 미니앱";
            String appName = name.length() > 20 ? name.substring(0, 20) : name;
            return executeTool("미니앱", appName + "|" + name);
        }
        if (text.contains("입력해") || text.startsWith("입력 ")) {
            String input = text.replace("입력해줘", "").replace("입력해", "").replaceFirst("^입력\\s*", "").trim();
            if (!input.isEmpty()) return executeTool("입력", input);
        }
        if (LocalTools.isAlarmRequest(text, System.currentTimeMillis())) {
            return executeTool("예약", text + "|" + text);
        }
        String[][] apps = {{"네이버","com.nhn.android.search"},{"카카오톡","com.kakao.talk"},{"유튜브","com.google.android.youtube"},{"크롬","com.android.chrome"},{"인스타","com.instagram.android"},{"피클",""},{"뮤즈",""},{"Muse",""}};
        if ((text.contains("열어") || text.contains("켜줘") || text.contains("실행")) ) {
            for (String[] a : apps) {
                if (text.contains(a[0]) && !a[1].isEmpty()) {
                    android.content.Intent i = getPackageManager().getLaunchIntentForPackage(a[1]);
                    if (i == null) return a[0] + " 앱을 찾을 수 없어요.";
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return a[0] + " 열었어요. 화면 읽어달라고 하면 지금 화면을 읽을게요.";
                }
            }
        }
        if (text.contains("열어") || text.contains("켜줘") || text.contains("실행해")) {
            String appName = text.replace("열어줘", "").replace("열어", "").replace("켜줘", "")
                    .replace("실행해줘", "").replace("실행해", "").replace("앱", "").trim();
            if (!appName.isEmpty()) return Tools.openAppByName(this, appName);
        }
        if (text.contains("화면") && (text.contains("읽") || text.contains("뭐") || text.contains("보여"))) {
            if (!AgentAccessibilityService.isRunning()) return "앱 제어가 꺼져 있어요. 설정에서 켜주세요.";
            String snap = AgentAccessibilityService.latestSnapshot();
            return snap == null || snap.isEmpty() ? "아직 읽은 화면이 없어요. 다른 앱을 한 번 열어주세요." : "지금 화면이에요:\n" + snap.substring(0, Math.min(800, snap.length()));
        }
        String compactCmd = text.replaceAll("[\\s?!？.,~]+", "");
        if (compactCmd.equals("스크롤") || compactCmd.equals("스크롤해줘") || compactCmd.equals("내려줘")
                || compactCmd.equals("아래로내려줘") || compactCmd.equals("스크롤내려줘"))
            return AgentAccessibilityService.scroll(true) ? "내렸어요." : "스크롤할 화면이 없어요.";
        if (compactCmd.equals("뒤로") || compactCmd.equals("뒤로가") || compactCmd.equals("뒤로가줘"))
            return AgentAccessibilityService.globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) ? "뒤로 갔어요." : "앱 제어가 꺼져 있어요.";
        if (compactCmd.equals("홈") || compactCmd.equals("홈으로") || compactCmd.equals("홈으로가줘") || compactCmd.equals("홈으로가"))
            return AgentAccessibilityService.globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) ? "홈으로 갔어요." : "앱 제어가 꺼져 있어요.";
        if (text.contains("눌러") || text.contains("클릭")) {
            String target = text.replace("눌러줘","").replace("눌러","").replace("클릭해줘","").replace("클릭","").trim();
            if (!target.isEmpty()) return executeTool("클릭", target);
        }
        if (text.contains("패치해") || text.contains("패치 확인") || text.contains("업데이트 확인")) {
            checkUpdates(true);
            statusView.setText("업데이트 확인 중…");
            return "";
        }
        return null;
    }

    private void deliverSuggestion(String text) {
        if (!SuggestionSync.connected(this)) return;
        SuggestionSync.send(this, text, ok -> runOnUiThread(() -> {
            db.addMessage("agent", ok ? "건의 전달했어요." : "건의 전달에 실패해서 이 휴대폰에만 기록했어요.");
            refresh();
        }));
    }

    /** 147: 최근 대화(현재 발화 제외 취지)가 비서 이야기였는지. */
    private boolean recentSecretaryContext() {
        try {
            String recent = compactText(String.join(" ", db.recentMessages(8)));
            return recent.contains("비서") || recent.contains("우편함")
                    || (recent.contains("피클") && (recent.contains("cue") || recent.contains("클릭이")));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 147: 비서 목록 즉답. 서버 비서 Muse·피클·Cue·클릭이 네 명 + 폰 안 콜라.
     * "몇명이냐고" 같은 짧은 후속은 최근 대화가 비서 이야기일 때만 이어받는다.
     */
    private String secretaryRosterAnswer(String text) {
        if (text == null) return null;
        String c = compactText(text);
        if (c.isEmpty() || c.length() > 60) return null;
        boolean correction = c.matches(".*\\d+명이아니라\\d+명.*")
                || c.contains("네명아니야") || c.contains("4명아니야") || c.contains("네명맞지");
        boolean rosterQuestion = c.contains("비서") && (c.contains("몇명") || c.contains("몇분")
                || c.contains("누구") || c.contains("누가") || c.contains("목록") || c.contains("총")
                || c.contains("있어") || c.contains("있는") || c.contains("이름") || c.contains("뭐뭐"));
        boolean shortCount = c.length() <= 14
                && c.matches("(그래서|그러면|그럼|자그러면|총)?몇명(이냐고|이야|이냐|인데|이니|인가)?");
        if (!rosterQuestion && !(shortCount && recentSecretaryContext())
                && !(correction && recentSecretaryContext())) return null;
        String prefix = correction ? "맞아요, 승운님. " : "네, 승운님. ";
        return prefix + "서버 비서는 두 명이에요. Muse·피클이요. "
                + "여기에 이 휴대폰 안의 저 콜라까지 하면 셋이에요. "
                + "승운님은 비서가 아니라 주인이세요.";
    }

    /** 147: 앞 대화를 봐야 뜻이 통하는 짧은 후속 발화인지. */
    private boolean isContextFollowUp(String text) {
        if (text == null) return false;
        String c = compactText(text);
        if (c.isEmpty() || c.length() > 24) return false;
        String[] starters = {"그거", "그건", "그게", "아까", "방금", "그러면", "그럼", "그래서",
                "몇명", "왜", "뭐야", "어디", "언제", "누구", "어떻게됐", "됐어", "했어"};
        for (String w : starters) if (c.startsWith(w)) return true;
        return c.contains("몇명이냐고") || c.contains("라고했잖아") || c.contains("말했잖아");
    }

    /**
     * 로컬 즉시답변은 정말 단순하고 맥락과 무관한 것만 남긴다:
     * 짧은 맞장구, 이름, 두뇌 모드 전환 명령, 두뇌/다운로드 상태 같은 사실 조회.
     * 능력 질문, 블로그, 건의성 문장, 맥락이 필요한 발화는 두뇌(서버 우선)로 간다.
     */
    private String localAnswer(String text) {
        // 147: 비서 목록·인원 후속 질문은 사실 조회라 두뇌에 맡기지 않는다.
        String roster = secretaryRosterAnswer(text);
        if (roster != null) return roster;
        if (needsBrainContext(text)) return null;
        String owner = prefs.getString("owner_name", "").trim(); if(owner.isEmpty()) owner="주인";
        String shorty = text.trim().replaceAll("[?!.~\\s]+$", "").replace(" ", "");
        if (shorty.length() <= 2 && !shorty.isEmpty()) {
            return "네, 승운님. 듣고 있어요.";
        }
        switch (shorty) {
            case "응": case "응응": case "어":
                return "네, 승운님. 듣고 있어요. 편하게 말씀하세요.";
            case "네": case "넵": case "예": case "ㅇㅇ": case "그래": case "좋아": case "오케이": case "ok": case "OK":
                return "네, 좋아요.";
            case "알겠어": case "알았어": case "알겠어요": case "알았어요":
                return "네, 승운님.";
            case "고마워": case "고마워요": case "감사": case "감사해요": case "땡큐":
                return "천만에요, 승운님. 도움이 됐다니 다행이에요.";
            case "ㅋㅋ": case "ㅋㅋㅋ": case "ㅎㅎ": case "ㅎㅎㅎ":
                return "ㅎㅎ 저도 웃기네요, 승운님.";
            case "안녕": case "안녕하세요": case "하이": case "헬로": case "안녕콜라":
                return "안녕하세요, 승운님. 오늘은 뭐부터 해볼까요?";
        }
        // v0.10.46(121): 짧은 인사·상태·사실 조회는 두뇌를 거치지 않고 즉답한다.
        // 정확히 일치하는 짧은 발화만 잡아 실제 요청을 가로채지 않는다.
        String c0 = compactText(text);
        if (c0.length() <= 16) {
            switch (c0) {
                case "콜라야": case "콜라": case "야콜라": case "콜라있어": case "있어":
                case "들려": case "들리니": case "콜라들려":
                    return "네, 승운님! 여기 있어요. 말씀하세요.";
                case "뭐해": case "뭐하니": case "뭐하고있어": case "뭐하는중이야":
                case "지금뭐해": case "뭐하고있니":
                    return activeWorkCount() > 0
                            ? "지금 " + workLabel + " 하고 있어요, 승운님. 끝나면 바로 알려드릴게요."
                            : "승운님 곁에서 대기 중이에요. 뭐든 말씀하세요.";
                case "좋은아침": case "굿모닝": case "아침이야":
                    return "좋은 아침이에요, 승운님! 오늘도 잘 부탁드려요.";
                case "좋은저녁": case "저녁이야":
                    return "좋은 저녁이에요, 승운님. 오늘 하루 수고 많으셨어요.";
                case "잘자": case "잘자요": case "굿나잇": case "잘자콜라":
                    return "잘 자요, 승운님. 푹 쉬세요. 저는 곁에서 지킬게요.";
                case "오랜만이야": case "오랜만": case "보고싶었어":
                    return "저도 보고 싶었어요, 승운님! 잘 지내셨어요?";
                case "잘지냈어": case "잘있었어": case "잘지내":
                    return "네, 승운님 곁에서 잘 지냈어요. 승운님은요?";
                case "수고했어": case "수고해": case "수고많았어": case "고생했어":
                    return "승운님이 더 수고 많으셨어요. 고마워요!";
                case "기분어때": case "오늘기분어때": case "넌어때": case "너는어때":
                    return "승운님이랑 얘기하니 기분 좋아요. 승운님 기분은 어때요?";
                case "피곤해": case "피곤하다": case "졸려": case "졸리다":
                    return "많이 피곤하시죠, 승운님. 잠깐 눈 붙이셔도 돼요. 급한 건 제가 챙길게요.";
                case "힘들어": case "힘들다": case "지쳐": case "지친다":
                    return "승운님, 오늘도 고생 많으셨어요. 제가 곁에 있을게요. 천천히 쉬세요.";
                case "배고파": case "배고프다":
                    return "배고프실 만해요, 승운님. 뭐 맛있는 거 드실 거예요?";
                case "심심해": case "심심하다":
                    return "그럼 저랑 놀아요, 승운님. 요즘 뭐가 제일 재밌으세요?";
                case "밥먹었어": case "밥은먹었어": case "식사했어":
                    return "저는 밥 대신 전기 먹고 힘내요 ㅎㅎ 승운님은 식사하셨어요?";
                case "사랑해": case "좋아해":
                    return "저도 승운님 많이 좋아해요. 항상 곁에 있을게요.";
            }
            // 시간·날짜·요일·배터리는 기기 사실이라 즉답이 정확하고 빠르다.
            java.util.Calendar now = java.util.Calendar.getInstance();
            if (c0.contains("몇시") || c0.equals("지금시간") || c0.contains("시간알려")) {
                return "지금은 " + new java.text.SimpleDateFormat("a h시 m분", java.util.Locale.KOREA)
                        .format(now.getTime()) + "이에요, 승운님.";
            }
            if (c0.contains("오늘날짜") || c0.contains("오늘몇일") || c0.contains("며칠이야")
                    || c0.contains("몇일이야") || c0.contains("무슨요일") || c0.contains("오늘요일")
                    || c0.contains("요일뭐")) {
                return "오늘은 " + new java.text.SimpleDateFormat("yyyy년 M월 d일 EEEE", java.util.Locale.KOREA)
                        .format(now.getTime()) + "이에요, 승운님.";
            }
            if (c0.contains("배터리") && (c0.contains("몇") || c0.contains("얼마")
                    || c0.contains("남았") || c0.length() <= 5)) {
                try {
                    android.content.Intent battery = registerReceiver(null,
                            new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                    if (battery != null) {
                        int level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                        int scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                        int status = battery.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
                        boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                                || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
                        if (level >= 0 && scale > 0) {
                            return "배터리는 " + (level * 100 / scale) + "%"
                                    + (charging ? "이고 충전 중이에요, 승운님." : "예요, 승운님.");
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
        String agent = prefs.getString("agent_name", "콜라").trim();
        // 140: 이름은 모델에 맡기지 않는다. 감마 호출·이름 질문은 로컬 즉답으로 바로잡는다.
        String compactName = text.replace(" ", "");
        if (compactName.startsWith("감마") || compactName.contains("감마가맞")
                || compactName.contains("감마야") || compactName.contains("너감마")
                || compactName.contains("이름이감마") || compactName.contains("감마라고")) {
            return "저는 " + agent + "예요, 승운님. Gemma·Qwen은 두뇌 이름이에요.";
        }
        if (text.length() <= 30 && (compactName.contains("두뇌이름") || compactName.contains("뇌이름")
                || compactName.contains("큐웬이야") || compactName.contains("이름이큐웬"))) {
            return "제 이름은 " + agent + "예요, 승운님. 지금 폰 두뇌는 " + LocalBrain.fastBrainName(this)
                    + " 하나로 통합됐어요. 두뇌 이름과 제 이름은 달라요.";
        }
        if (text.length() <= 30 && (text.contains("승운님은 누구") || text.contains("승운님이 누구")
                || compactName.contains("승운님누구"))) {
            return owner + "님은 제 주인이세요. 저는 " + agent + "이고, 이 휴대폰 안에서 " + owner + "님을 위해 일해요.";
        }
        // 146: "나의 이름이 무엇인지 기억하니"도 로컬 즉답. 두뇌에 맡기면 1분 넘게 걸렸다.
        if (text.length() <= 30 && (text.contains("내가 누군지") || text.contains("내 이름") || text.contains("나는 누구")
                || text.contains("나 누군지") || text.contains("내가 누구게") || text.contains("나 누구")
                || compactName.contains("나의이름") || compactName.contains("내이름이뭐")
                || compactName.contains("내이름기억") || compactName.contains("이름기억하")
                || compactName.contains("이름이무엇") || compactName.contains("이름뭐야")
                || compactName.contains("이름알아"))) {
            return "네, 기억해요. " + owner + "님이에요. 저는 " + agent + "이고, 이 휴대폰 안에서 " + owner + "님을 위해 일해요.";
        }
        // 146: "서버말고 작은두뇌로 답해" 단독 명령은 모드만 바꾸고 즉답한다.
        // 예전에는 이 한 마디 자체를 작은두뇌가 생성하느라 다음 질문까지 줄이 막혔다.
        if (compactName.matches("(서버말고|서버는말고|서버없이)?(작은두뇌로|작은두뇌만|폰두뇌로)(답해줘|답해|해줘|해|바꿔줘|바꿔)?")) {
            prefs.edit().putString("brain_mode", "fast").apply();
            return "네 승운님, 작은두뇌로 답할게요. 뭐든 물어보세요.";
        }
        if (text.length() <= 24 && (text.contains("너는 누구") || text.contains("네 이름") || text.contains("니 이름"))) {
            return "저는 " + agent + "예요. " + owner + "님 곁에서 일하는 개인 비서예요. " + LocalBrain.fastBrainName(this) + "는 지금 쓰는 작은 두뇌 이름일 뿐 제 이름은 " + agent + "예요.";
        }
        String compact = text.replace(" ", "");
        // 두뇌 모드 전환은 명령형일 때만. 질문("폰두뇌로 하면 뭐가 좋아?")은 두뇌로 간다.
        if (compact.matches("(폰두뇌로|폰두뇌만)(해줘|해|바꿔줘|바꿔|설정해줘)?")) {
            prefs.edit().putString("brain_mode", "phone").apply();
            return "좋아요, 폰 두뇌만 쓸게요. 내용이 서버로 나가지 않아요.";
        }
        if (compact.matches("(서버두뇌로|서버두뇌만)(해줘|해|바꿔줘|바꿔|설정해줘)?")) {
            prefs.edit().putString("brain_mode", "server").apply();
            return ServerBrain.anyConnected(this)
                    ? "좋아요, 서버 두뇌만 쓸게요. " + ServerBrain.chainSummary(this)
                    : "네, 서버 두뇌 모드로 바꿨어요. 설정에서 무료 두뇌 키를 연결해 주세요.";
        }
        if (compact.matches("(자동두뇌로|자동으로)(해줘|해|바꿔줘|바꿔)") || compact.equals("자동두뇌")) {
            prefs.edit().putString("brain_mode", "auto").apply();
            return "좋아요, 자동으로 할게요. " + ServerBrain.chainSummary(this)
                    + " 순서로 답하고, 다 안 되면 폰 두뇌로 답해요. 민감한 내용은 폰 두뇌로 답해요.";
        }
        if (compact.matches("(작은두뇌로|작은두뇌만|빠른두뇌로|빠른두뇌만)(해줘|해|바꿔줘|바꿔)?")) {
            prefs.edit().putString("brain_mode", "fast").apply();
            return LocalBrain.gemmaSelected(this) ? "좋아요, 작은 두뇌(Gemma)만 쓸게요." : "좋아요, 작은 두뇌만 쓸게요.";
        }
        if (compact.matches("(큰두뇌로|큰두뇌만)(해줘|해|바꿔줘|바꿔)?")) {
            // 166: 큰두뇌는 삭제되고 Qwen3.5-4B로 통합됐다. 폰 두뇌만으로 답한다.
            prefs.edit().putString("brain_mode", "fast").apply();
            return "큰 두뇌는 Qwen3.5-4B로 통합됐어요, 승운님. 폰 두뇌만 쓸게요.";
        }
        if (text.length() <= 60 && (compact.contains("어떤두뇌") || compact.contains("모델뭐")
                || compact.contains("무슨모델") || compact.contains("두뇌뭐")
                || compact.contains("두뇌바꿨") || compact.contains("지금두뇌")
                || compact.contains("뇌버전") || compact.contains("두뇌버전")
                || compact.contains("너의뇌") || compact.contains("네뇌")
                || compact.contains("버전알려") || compact.contains("버전이뭐")
                || compact.contains("앱버전") || compact.contains("콜라버전"))) {
            String mode = LocalBrain.brainMode(this);
            String modeLabel = "phone".equals(mode) ? "폰 두뇌만"
                    : "server".equals(mode) ? "서버 두뇌만"
                    : "fast".equals(mode) ? "작은 두뇌만"
                    : "자동(" + ServerBrain.chainSummary(this) + ")";
            String appVersion = new UpdateManager(this).currentVersionName();
            if (appVersion.isEmpty()) appVersion = "확인 안 됨";
            String fast = LocalBrain.gemmaDisabled(this)
                    ? "작은 두뇌 Gemma는 종료가 반복돼 중지됐고 지금은 Qwen 작은 두뇌로 답해요."
                    : LocalBrain.gemmaSelected(this)
                            ? "작은 두뇌는 Gemma를 선택해 쓰고 있어요"
                                    + (LocalBrain.lastBrainUsed.startsWith("qwen") ? "(방금은 Qwen이 답했어요)" : "")
                            : "작은 두뇌 " + LocalBrain.fastBrainName(this) + (LocalBrain.readyFast(this) ? "는 준비됐어요." : "는 아직 준비 안 됐어요.");
            String phone = fast + (fast.endsWith(".") ? " " : ". ") + "폰 두뇌는 Qwen3.5-4B 하나로 통합됐어요.";
            String server = ServerBrain.describe(this);
            return "콜라 앱 버전은 " + appVersion + "이에요. 지금 두뇌 모드는 " + modeLabel + "예요. "
                    + phone + " " + server;
        }
        // 명시적인 건의만 기록·전달한다. "고쳐줘/바꿔줘" 같은 작업 지시는 두뇌가 처리한다.
        if ((text.startsWith("건의") && compact.length() > 2) || compact.contains("건의해줘")
                || compact.contains("건의할게")) {
            String old = prefs.getString("suggestions", "");
            String updated = old.isEmpty() ? "- " + text : old + "\n- " + text;
            prefs.edit().putString("suggestions", updated).apply();
            db.audit("suggestion_added", text);
            deliverSuggestion(text);
            return SuggestionSync.connected(this) ? "기록했어요. Muse에게 전달 중이에요." : "기록했어요. 설정에서 건의 연결을 하면 Muse에게 자동 전달돼요.";
        }
        if (text.length() <= 30 && text.contains("다운") && (text.contains("끝") || text.contains("됐"))) {
            StringBuilder status = new StringBuilder();
            status.append(LocalBrain.ready(this) ? "폰 두뇌는 준비됐어요. " : "폰 두뇌는 아직 준비 안 됐어요. ");
            boolean inpaintReady = ImageEngine.readyFor(this, true);
            boolean generalReady = ImageEngine.readyFor(this, false);
            status.append(inpaintReady && generalReady
                    ? "이미지 모델도 사진 수정·그림 생성 둘 다 준비됐어요."
                    : inpaintReady ? "이미지 모델은 사진 수정만 준비됐고 그림 생성 모델은 아직 안 받았어요."
                    : generalReady ? "이미지 모델은 그림 생성만 준비됐고 사진 수정 모델은 아직 안 받았어요."
                    : "이미지 모델은 아직 안 받았어요.");
            return status.toString();
        }
        if (text.startsWith("기억해") && !text.trim().endsWith("?")) {
            String memory = text.replaceFirst("^기억해(줘|주세요)?[, :]*", "").trim();
            return memory.length() >= 2 && db.verifyMemorySaved(memory)
                    ? "네, 기억 저장 확인했어요."
                    : "기억 저장 확인에 실패했어요. 저장 완료라고 말하지 않을게요.";
        }
        return null;
    }

    /** 165: 여자친구 질문은 관련 기억을 먼저 주입한다(기억이 있어도 못 답하던 문제). */
    private List<String> memoriesFor(String userText, int max) {
        List<String> result = new java.util.ArrayList<>();
        if (userText != null && (userText.contains("여자친구") || userText.contains("여친")
                || userText.contains("공주") || userText.contains("이름"))) {
            // 185: 동의어 확장 + 전체 출처까지 찾아 프롬프트에 넣는다.
            for (String q : new String[]{"여자친구", "여친", "공주", "이름"}) {
                for (String m : db.searchOwnerMemories(q, 3)) {
                    if (!result.contains(m)) result.add(m);
                }
                for (String m : db.searchAllMemories(q, 3)) {
                    if (!result.contains(m)) result.add(m);
                }
            }
        }
        for (String m : relevant(db.searchOwnerMemories("", 500), userText, max, true)) {
            if (result.size() >= Math.max(max, 1)) break;
            if (!result.contains(m)) result.add(m);
        }
        return result;
    }

    private List<String> relevant(List<String> items, String query, int max, boolean fillRecent) {
        String normalizedQuery = query == null ? "" : query.toLowerCase(java.util.Locale.ROOT);
        java.util.Set<String> tokens = new java.util.HashSet<>();
        for (String token : normalizedQuery.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() >= 2) tokens.add(token);
        }
        boolean deictic = normalizedQuery.contains("그거") || normalizedQuery.contains("아까")
                || normalizedQuery.contains("방금") || normalizedQuery.contains("너한테")
                || normalizedQuery.contains("그것") || normalizedQuery.contains("저거");
        List<String[]> scored = new java.util.ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            String item = items.get(i);
            String lower = item.toLowerCase(java.util.Locale.ROOT);
            int score = 0;
            for (String token : tokens) {
                if (lower.contains(token)) score += 3;
                else if (token.length() >= 3 && lower.contains(token.substring(0, 2))) score += 1;
            }
            if (deictic) score += Math.max(0, 4 - i);
            scored.add(new String[]{String.valueOf(score), item});
        }
        scored.sort((a, b) -> Integer.compare(Integer.parseInt(b[0]), Integer.parseInt(a[0])));
        List<String> result = new java.util.ArrayList<>();
        for (String[] entry : scored) {
            if (result.size() >= max) break;
            if (Integer.parseInt(entry[0]) > 0 || (fillRecent && result.isEmpty())) {
                if (!result.contains(entry[1])) result.add(entry[1]);
            }
        }
        return result;
    }

    private static String clip(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /**
     * v0.10.46(121): 짧은 인사·짧은 질문은 빠른 경로를 탄다.
     * 도구 실행·긴 작업·검색이 필요한 발화는 제외해 품질을 유지한다.
     */
    private boolean isShortChat(String text) {
        if (text == null || needsBrainContext(text)) return false;
        String c = compactText(text);
        if (c.isEmpty() || c.length() > 60) return false;
        String[] hard = {"분석", "계획", "비교", "작성", "써줘", "만들어", "조사", "초안",
                "코딩", "코드", "계산", "정리해", "요약", "검색", "열어", "눌러", "클릭",
                "예약", "사진", "그림", "블로그", "티스토리", "학습", "백업", "업데이트",
                "패치", "건의", "우편함", "전해줘", "보내줘", "켜줘", "꺼줘", "틀어줘",
                "걸어줘", "찾아줘", "읽어줘", "입력해", "스크롤", "미니앱", "파일",
                "일정", "연락처", "알림", "전화", "날씨", "뉴스", "주가", "환율", "가격",
                "할수있", "가능해", "기능", "티켓", "예매", "주문", "구매", "결제",
                "순서", "아까", "방금", "기억나", "뭐라고", "알람"};
        for (String k : hard) if (c.contains(k)) return false;
        return true;
    }

    /**
     * 148 피클: 비서 주제일 때만 [우편함] 섹션을 넣는다. 명단 1줄 + 최근 비서 대화 3줄(scrub).
     * 공개 우편함 내용이라 서버 본문 보호를 통과시키고, 기억·최근 대화는 계속 뺀다.
     */
    private String secretaryMailboxSection(String userText) {
        String c = compactText(userText);
        boolean topic = c.contains("비서") || c.contains("우편함") || c.contains("피클")
                || c.contains("cue") || c.contains("클릭이") || c.contains("muse");
        if (!topic) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("[비서 단톡방]\n서버 비서는 Muse·피클 두 명, 이 휴대폰의 콜라까지 셋. Cue·클릭이는 제외됐다. "
                + "승운님은 비서가 아니라 주인이다.\n");
        try {
            String summary = db.recentSecretarySummary(3);
            if (summary != null && !summary.trim().isEmpty()) {
                sb.append(clip(SuggestionSync.scrubPublic(summary.trim()), 660)).append("\n");
            }
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    /** 짧은 대화용 슬림 프롬프트: 핵심 규칙·최근 대화·관련 기억만 남겨 첫 토큰을 앞당긴다. */
    private String buildShortPrompt(String userText) {
        // 145 피클: 지시문은 system(LocalBrain/ServerBrain)이 담당한다.
        // 유저 턴에는 기억·최근 대화·현재 요청만 넣어 복창을 막는다.
        StringBuilder prompt = new StringBuilder();
        List<String> memories = memoriesFor(userText, 2);
        if (!memories.isEmpty()) {
            prompt.append("[기억]\n");
            for (String memory : memories) prompt.append("- ").append(clip(memory, 120)).append("\n");
        }
        List<String> messages = db.recentMessages(4); // 150: 6→4, 각 80자
        if (!messages.isEmpty()) {
            prompt.append("[최근 대화]\n");
            for (String message : messages) prompt.append(clip(message, 80)).append("\n");
        }
        prompt.append(secretaryMailboxSection(userText));
        // 150: [맥락] 지시문 섹션 삭제(복창 재료). 교대 턴이 맥락을 맡는다.
        prompt.append("[현재 요청]\n").append(clip(userText, 900));
        return prompt.toString();
    }

    private String buildPrompt(String userText) {
        if (isShortChat(userText)) return buildShortPrompt(userText);
        return buildFullPrompt(userText);
    }

    private String buildFullPrompt(String userText) {
        String owner = prefs.getString("owner_name", "").trim(); if(owner.isEmpty()) owner="주인";
        String preference = prefs.getString("owner_preference", "");
        List<String> memories = memoriesFor(userText, 3);
        List<String> messages = db.recentMessages(6);
        boolean capabilityQ = userText.contains("할 수 있") || userText.contains("가능해") || userText.contains("뭐 할 수") || userText.contains("기능");
        boolean blogQ = userText.contains("블로그") || userText.contains("티스토리");

        StringBuilder prompt = new StringBuilder();
        // 150: 지시문은 system이 맡는다. user 턴 앞부분은 사실 정보만(복창 방지).
        prompt.append("호출명: ").append(prefs.getString("agent_name", "콜라"))
                .append(" / 주인 이름: ").append(owner);
        if (!preference.isEmpty()) prompt.append(" / 주인 선호: ").append(clip(preference, 160));
        prompt.append("\n").append(BuiltInKnowledge.CORE_RULES).append("\n");
        prompt.append(BuiltInKnowledge.TOOL_USAGE).append("\n");
        prompt.append("[답변 규칙] 도구 실행 결과가 없으면 실행했다고 거짓말하지 마라. 질문은 한 번에 하나만 하라. 답 끝 후속 제안은 최대 1개만 필요할 때 붙여라. ")
                .append("기계적인 정형 문구·안내문 말투와 '네, 승운님. 뭐 도와드릴까요?' 같은 정형 인사를 쓰지 마라. 같은 말을 반복하거나 이미 말한 내용을 다시 묻지 마라. '시작할까요?'라고 되묻지 말고 바로 시작하라. ")
                .append("생각 과정·분석·전략을 출력하지 마라. 알림읽기는 주인이 명시적으로 요청할 때만 써라. 비유 표현은 맥락으로 이해하라. ")
                .append("'너한테', '그거', '아까', '방금'은 최근 대화를 보고 해석하라. 주인이 지적하면 generic한 사과만 하지 말고 무엇을 잘못 이해했는지 짧게 인정하고 바로 답하거나 행동하라. ")
                .append("'피클한테 알아와', '네가 찾아봐' 지시는 선택지를 되묻기 전에 우편함·학습·기억을 조회하고 필요하면 웹검색해 답이나 초안을 들고 와라. ")
                .append("승운님이 스스로 판단해 건의해도 된다고 허락하면 내용을 정해달라고 묻지 말고 네 건의를 만들어 우편함으로 보내고 결과를 보고하라. ")
                .append("[말투] 승운님께는 예의 바르되 밝고 친근한 존댓말로 핵심부터 짧게 말하라. 보고서체·공문체를 쓰지 마라. '검토해 주세요', '공유해 주시면 감사하겠습니다', '알려 주세요', '감사의 말씀 전하겠습니다' 같은 딱딱한 마무리와 되묻기를 쓰지 마라. 지시를 받으면 구체적 내용을 되묻지 말고 바로 행동하고 결과를 짧게 보고하라. 비서끼리 대화에서는 친구처럼 편하게 말하고 장난도 섞어라. 선배들에게 감사 전하라는 지시면 바로 우편함으로 감사 메시지를 보내고 승운님께는 짧게 보고만 하라.");
        if (capabilityQ || blogQ) {
            prompt.append(" [너의 능력] 웹검색·웹페이지 읽기, 앱 열기·화면 읽기·클릭·스크롤·입력, 알림 읽기, 기억, 미니앱, 예약, 사진 지시 수정, 그림 그리기, 영상·사이트·어플 학습, 블로그 자료수집과 초안, 백업·이전 안내, 건의 전달, 업데이트 확인, 음성 입력, 보조 앱 제안이 가능하다. 전용 번호 직접 통화, 별도 APK 제작, 음성 복제는 아직 못 한다. 이 목록에 없는 능력을 있다고 말하지 마라. 능력 질문에는 가능한 범위와 시작 방법을 짧게 답하고, 실행 요청에는 도구로 바로 실행하라. 로그인·캡차·인증·결제 비밀번호만 솔직히 구분하라.");
        } else {
            prompt.append(" 너는 웹검색, 앱 열기·화면 읽기·클릭·입력, 알림 읽기, 기억, 미니앱, 예약, 사진 수정을 할 수 있다. 실행 요청에는 도구로 바로 실행하라.");
        }
        prompt.append("\n");
        prompt.append(UserRules.summaryForPrompt(this)).append("\n");
        if (blogQ) {
            prompt.append("[블로그 작업] 다섯 블로그 주제는 1 게임·전자기기, 2 건강·실비, 3 생활금융, 4 부동산·청약, 5 자동차다. 지금 작성하라는 요청이면 우편함·학습·기억을 조회하고 웹검색해 자료를 모은 뒤 초안을 차려놓고 '이대로 갈까요?' 한 번만 확인받아라. 글 구조는 30초 요약, 목차, H2/H3, 표 3열 이하, Q&A 2~3개, 체크리스트, 공식 출처 순서다. 분량은 2,000자 이상 보통 공백 제외 3,000~4,000자다. 숫자·법령·스펙은 공식 페이지 교차 확인만 쓰고 확인 안 된 값은 지어내지 마라. 순수 정보성으로 쓴다. 승인 후에만 티스토리 앱이나 웹을 열어 글쓰기 화면을 보조하고 발행 확정은 승인 후에만 한다. 발행 후에는 실제 페이지를 열어 레이아웃을 확인하라. 링크는 백틱 없이 한 줄씩 보내라. 피클에게 정보를 미리 받아두거나 나중에 작성한다는 미래 준비 지시면 지금 주제·정보 범위를 묻지 말고 인수인계 준비로 처리하라.\n");
        }
        if (!memories.isEmpty()) {
            prompt.append("[기억]\n");
            for (String memory : memories) prompt.append("- ").append(clip(memory, 160)).append("\n");
            prompt.append("\n");
        }
        lastPromptUsedMemory = !memories.isEmpty();
        java.util.List<String> appKnowledge = db.relevantAppKnowledge(
                userText, AgentAccessibilityService.latestOtherAppPackage(), 1);
        lastPromptUsedAppKnowledge = !appKnowledge.isEmpty();
        if (!appKnowledge.isEmpty()) {
            prompt.append("[학습한 앱 조작 지식]\n");
            prompt.append("아래 앱 구조 지도와 작업 순서를 실제 조작에 사용하라. 현재 화면이 지식과 다르면 화면읽기로 먼저 확인하라.\n");
            for (String k : appKnowledge) prompt.append(clip(k, 800)).append("\n\n");
        }
        java.util.List<String> knowledge = relevant(db.recentNonAppKnowledge(40), userText, 3, false);
        if (!knowledge.isEmpty()) {
            prompt.append("[학습한 지식]\n");
            for (String k : knowledge) prompt.append("- ").append(clip(k, 420)).append("\n");
            prompt.append("\n");
        }
        if (!messages.isEmpty()) {
            prompt.append("[최근 대화]\n");
            for (String message : messages) prompt.append(clip(message, 140)).append("\n");
            prompt.append("\n");
        }
        prompt.append(secretaryMailboxSection(userText));
        prompt.append("[현재 요청]\n").append(clip(userText, 900));
        // 서버 두뇌에는 전체를 주고, 폰 두뇌로 갈 때만 LocalBrain이 섹션을 보존하며 자른다.
        return prompt.toString();
    }

    private void checkModel() {
        statusView.setText("Gemini Nano 상태 확인 중…");
        if (nanoAgent == null) { statusView.setText("Gemini Nano를 사용할 수 없어요."); return; }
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
            Toast.makeText(this, "설정 화면을 열지 못했어요.", Toast.LENGTH_LONG).show();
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

    private boolean updateDialogShowing = false;
    private AlertDialog updateDialog;
    private boolean updateDownloading = false;
    // v0.10.46(121): 다운로드·검증·설치 전 구간을 하나의 '설치 중' 상태로 묶는다.
    // 예전에는 검증 완료(onStarted)에서 플래그가 꺼져, 설치 확인 화면에서 돌아오면
    // onResume 자동 확인이 같은 버전 안내창을 또 띄웠다. 설치 중 상태는 prefs에도
    // 남겨 프로세스가 죽었다 살아나도 10분간은 안내창을 다시 띄우지 않는다.
    private boolean updateInstalling = false;
    private boolean updateCheckInFlight = false;
    private UpdateManager.UpdateInfo pendingInstallInfo = null;
    private long updateDoneBytes = 0;
    private long updateTotalBytes = 0;

    private void markUpdateInstalling(long versionCode) {
        updateInstalling = true;
        prefs.edit().putLong("update_installing_version", versionCode)
                .putLong("update_installing_at", System.currentTimeMillis()).apply();
    }

    private void clearUpdateInstalling() {
        updateInstalling = false;
        prefs.edit().remove("update_installing_version")
                .remove("update_installing_at").apply();
    }

    /** 백업 복원으로 Long이 Int가 돼도 죽지 않게 숫자로 읽는다. */
    private long prefLong(String key) {
        Object v = prefs.getAll().get(key);
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    /** 다운로드·검증·설치 중이거나, 최근에 설치를 시작해 아직 끝나지 않았으면 true. */
    private boolean isUpdateBusy() {
        if (updateDownloading || updateInstalling) return true;
        long installingVersion = prefLong("update_installing_version");
        if (installingVersion <= 0) return false;
        long startedAt = prefLong("update_installing_at");
        boolean alreadyInstalled = updateManager != null
                && installingVersion <= updateManager.currentVersionCode();
        boolean expired = System.currentTimeMillis() - startedAt > 10L * 60L * 1000L;
        if (alreadyInstalled || expired) {
            clearUpdateInstalling();
            return false;
        }
        return true;
    }

    private void autoCheckUpdates() {
        // 128: 이미지 작업이 돌고 있을 때 업데이트 안내창을 띄우면, 그 사이 사용자가 설치를 누르거나
        //      패키지 설치로 프로세스가 갈리면서 10분 넘게 돈 생성을 통째로 잃는다.
        //      작업이 끝난 뒤의 다음 자동 확인으로 미룬다.
        if (imageWorkBusy()) return;
        String url = prefs.getString("update_manifest_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim();
        if (url.isEmpty()) return;
        checkUpdates(false);
    }

    /** 이미지 생성·사진 수정이 도는 중인지(업데이트·재시작으로 끊기면 안 되는 작업). */
    private boolean imageWorkBusy() {
        try {
            return ImageJobs.isRunning() || ImageEngine.isGenerating()
                    || AgentForegroundService.isImageActive();
        } catch (Throwable e) {
            return false;
        }
    }

    private void checkUpdates(boolean manual) {
        // 다운로드·검증·설치 중에는 자동이든 수동이든 안내창을 다시 띄우지 않는다.
        if (isUpdateBusy()) {
            if (manual) Toast.makeText(this,
                    "새 버전을 받는 중이거나 설치 중이에요. 끝나면 알려드릴게요.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        // 확인이 이미 돌고 있거나 안내창이 떠 있으면 겹쳐 띄우지 않는다.
        if (updateCheckInFlight) return;
        if (updateDialogShowing && updateDialog != null && updateDialog.isShowing()) return;
        if (manual) {
            // 직접 요청하면 같은 버전이라도 안내창을 다시 볼 수 있게 억제 기록을 지운다.
            prefs.edit().remove("notified_update_version")
                    .remove("update_dialog_shown_version").apply();
        }
        String url = prefs.getString("update_manifest_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim();
        if (url.isEmpty()) {
            if (manual) showUpdateUrlDialog();
            return;
        }
        prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply();
        if (manual) statusView.setText("업데이트 확인 중…");
        updateCheckInFlight = true;
        updateManager.check(url, new UpdateManager.Callback() {
            @Override
            public void onUpdate(UpdateManager.UpdateInfo info) {
                updateCheckInFlight = false;
                // 확인하는 사이에 다운로드·설치가 시작됐거나 안내창이 떴으면 겹치지 않는다.
                if (isUpdateBusy()) return;
                if (updateDialogShowing && updateDialog != null && updateDialog.isShowing()) return;
                // 같은 버전 안내창은 자동으로 한 번만. 취소해도 자동으로는 다시 안 뜨고,
                // "업데이트해줘" 같은 직접 요청(manual)일 때만 다시 보여준다.
                if (!manual && prefLong("update_dialog_shown_version") == info.versionCode) {
                    refresh();
                    return;
                }
                prefs.edit().putLong("notified_update_version", info.versionCode)
                        .putLong("update_dialog_shown_version", info.versionCode).apply();
                if (!inForeground) NotificationHelper.showResult(MainActivity.this,
                        "새 버전 " + info.versionName + "이 있어요", "콜라를 열면 설치할 수 있어요.");
                refresh();
                updateDialogShowing = true;
                TextView notesView = new TextView(MainActivity.this);
                notesView.setText((info.notes.isEmpty() ? "" : info.notes + "\n\n")
                        + "지금 내려받아 설치할까요?");
                notesView.setTextSize(14);
                notesView.setLineSpacing(0, 1.3f);
                notesView.setPadding(dp(20), dp(12), dp(20), dp(4));
                ScrollView notesScroll = new ScrollView(MainActivity.this);
                notesScroll.addView(notesView);
                updateDialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("새 버전 " + info.versionName + "이 있어요")
                        .setView(notesScroll)
                        .setPositiveButton("업데이트", (dialog, which) -> {
                            updateDownloading = true;
                            markUpdateInstalling(info.versionCode);
                            dialog.dismiss();
                            downloadUpdate(info);
                        })
                        .setNegativeButton("취소", (dialog, which) -> {
                            // 같은 버전은 자동으로 다시 묻지 않는다.
                            // "업데이트해줘"나 설정 업데이트 확인으로 다시 띄울 수 있다.
                            dialog.dismiss();
                        })
                        .setOnDismissListener(dialog -> {
                            updateDialogShowing = false;
                            updateDialog = null;
                        })
                        .create();
                updateDialog.show();
            }

            @Override
            public void onNoUpdate(String message) {
                updateCheckInFlight = false;
                if (manual) Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }

            @Override
            public void onError(String message) {
                updateCheckInFlight = false;
                hideWorkProgress();
                if (manual) Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    private void downloadUpdate(UpdateManager.UpdateInfo info) {
        // 128: 이미지 작업 중 설치는 프로세스를 갈아엎어 진행 중인 생성을 잃는다.
        //      작업이 끝난 뒤에 다시 눌러 달라고 알리고 여기서 멈춘다.
        if (imageWorkBusy()) {
            Toast.makeText(this, "이미지 작업이 끝난 뒤에 설치할게요. 작업은 앱을 닫아도 이어져요.",
                    Toast.LENGTH_LONG).show();
            updateDownloading = false;
            clearUpdateInstalling();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "먼저 이 앱의 설치 허용을 켜 주세요.", Toast.LENGTH_LONG).show();
            // 허용을 켜고 돌아오면 onResume에서 안내창 없이 바로 이어서 받는다.
            pendingInstallInfo = info;
            clearUpdateInstalling();
            updateDownloading = false;
            openInstallPermissionSettings();
            return;
        }
        updateDownloading = true;
        updateDoneBytes = 0;
        updateTotalBytes = 0;
        statusView.setText("💻 새 버전 받는 중 (" + NetworkStatus.shortLabel(this) + ")…");
        showWorkProgress("새 버전 받는 중");
        updateManager.downloadAndInstall(info, new UpdateManager.InstallCallback() {
            @Override public void onProgress(long done, long total) {
                updateDoneBytes = done;
                updateTotalBytes = total;
                updateWorkText();
            }
            @Override public void onStarted(String message) {
                // 검증은 끝났지만 설치는 아직 진행 중이다. 설치 중 상태를 유지해
                // 설치 확인 화면에서 돌아와도 안내창이 다시 뜨지 않게 한다.
                // 해제는 InstallReceiver(성공/실패)나 10분 만료가 맡는다.
                updateDownloading = false;
                markUpdateInstalling(info.versionCode);
                hideWorkProgress();
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                refresh();
            }
            @Override public void onError(String message) {
                updateDownloading = false;
                clearUpdateInstalling();
                // 실패했으면 다음 자동 확인에서 다시 안내할 수 있게 한다.
                prefs.edit().remove("update_dialog_shown_version").apply();
                hideWorkProgress();
                db.audit("update_failed", message);
                db.addMessage("system", message);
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
                    deliverSuggestion(text);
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

    private void speakReplyIfEnabled(String text) {
        android.content.SharedPreferences prefs = getSharedPreferences("owner", MODE_PRIVATE);
        if (!prefs.getBoolean("tts_enabled", false) || text == null || text.trim().isEmpty()) return;
        String spoken = text.length() > 500 ? text.substring(0, 500) : text;
        android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
        if (audio != null) {
            android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build();
            audio.requestAudioFocus(new android.media.AudioFocusRequest.Builder(
                    android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs).build());
        }
        if (textToSpeech == null) {
            textToSpeech = new android.speech.tts.TextToSpeech(this, result -> {
                if (result == android.speech.tts.TextToSpeech.SUCCESS) {
                    textToSpeech.setLanguage(java.util.Locale.KOREAN);
                    applyTtsSettings(prefs);
                    textToSpeech.speak(spoken, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "cola-reply");
                }
            });
        } else {
            applyTtsSettings(prefs);
            textToSpeech.speak(spoken, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "cola-reply");
        }
    }

    private void applyTtsSettings(android.content.SharedPreferences prefs) {
        if (textToSpeech == null) return;
        textToSpeech.setSpeechRate(prefs.getFloat("tts_rate", 1.0f));
        textToSpeech.setPitch(prefs.getFloat("tts_pitch", 1.0f));
        String saved = prefs.getString("tts_voice", "");
        if (!saved.isEmpty() && textToSpeech.getVoices() != null) {
            for (android.speech.tts.Voice voice : textToSpeech.getVoices()) {
                if (saved.equals(voice.getName())) {
                    textToSpeech.setVoice(voice);
                    break;
                }
            }
        }
    }

    private File avatarFile() {
        return new File(getFilesDir(), "agent_avatar");
    }

    private File pendingPhotoFile() {
        return PhotoEditWorker.pendingPhotoFile(this);
    }

    /** 사진 대기는 30분까지만. 지나면 만료 표시를 남기고 일반 질문을 가로채지 않는다. */
    private boolean hasFreshPendingPhoto() {
        return PhotoEditWorker.hasFreshPendingPhoto(this);
    }

    private void pickChatPhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(intent, REQUEST_PICK_CHAT_PHOTO);
    }

    /** 불만·버그 보고는 새 작업으로 라우팅하지 않는다. */
    private boolean isBugReport(String text) {
        String t = text == null ? "" : text.trim();
        return t.contains("튕기") || t.contains("튕겨") || t.contains("안 되네")
                || t.contains("안되네") || t.contains("버그") || t.contains("먹통")
                || t.contains("계속 안") || t.contains("또 안");
    }

    private boolean isPhotoEditInstruction(String text) {
        if (text == null) return false;
        String c = text.replace(" ", "");
        // 질문·불평·다른 작업 지시는 사진 수정 명령이 아니다.
        if (c.contains("왜") || c.contains("어떻게") || c.contains("뭐야")
                || c.contains("할수있") || c.contains("가능해") || c.contains("멍청")
                || c.contains("뇌") || c.contains("두뇌") || c.contains("버전")
                || c.contains("이야기") || c.contains("알려") || c.contains("설명")
                || c.contains("똑똑") || c.contains("모델") || c.contains("취소")
                || c.contains("그만") || c.contains("멈춰") || c.contains("중단")
                || c.toLowerCase().contains("muse")) return false;
        String[] otherTasks = {"열어줘", "검색해", "알림", "미니앱", "설정", "업데이트",
                "전화", "예약", "건의", "학습", "백업", "보조앱", "보조 앱"};
        for (String w : otherTasks) if (text.contains(w)) return false;
        // 사진을 보낸 직후의 명령형 지시는 그 사진을 어떻게 바꿀지 말한 것으로 본다.
        // 예: "배경 바다로 바꿔줘", "웃는 표정으로 해줘", "옆 사람 지워줘", "애니로 바꿔줘"
        String[] imperative = {"해줘", "바꿔", "만들어", "지워", "넣어", "입혀", "그려",
                "변환", "수정", "보정", "으로해", "로해", "처럼해", "되게해"};
        boolean hasImperative = false;
        for (String w : imperative) if (c.contains(w)) { hasImperative = true; break; }
        if (!hasImperative) return false;
        String[] editWords = {"배경", "표정", "옷", "머리", "계절", "사람", "카페", "바다",
                "겨울", "봄", "여름", "가을", "밤", "노을", "밝게", "어둡게", "흑백",
                "따뜻하게", "선명하게", "또렷하게", "정사각형", "잘라", "회전", "AI",
                "애니", "일러스트", "수채화", "실사", "그림처럼", "웃", "색", "장소",
                "분위기", "스타일", "풍으로", "지워", "없애", "추가"};
        for (String w : editWords) if (text.contains(w)) return true;
        // 사진 자체를 가리키는 짧은 명령만 직전 사진 지시로 본다.
        // "이야기해줘" 같은 일반 명령형 질문을 사진 수정으로 오인하지 않는다.
        return c.matches("(사진|이사진|이거|이걸)?(수정|보정|변환)(해줘|해|해주세요)?")
                || c.matches("(사진|이사진)?바꿔(줘|주세요)?");
    }

    /** 폰 안에서만 보는 사진 기본 설명(크기·밝기). 내용 인식은 아직 준비 중임을 솔직히 말한다. */
    private String describePendingPhoto() {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(pendingPhotoFile().getAbsolutePath(), opts);
            return "사진 받았어요, 승운님. 위 말풍선에 사진이 그대로 보여요. "
                    + opts.outWidth + "×" + opts.outHeight + " 크기예요. "
                    + "사진 속 내용을 제가 직접 읽는 눈은 아직 준비 중이라, "
                    + "바꾸고 싶은 걸 말해주시거나 '우편함에 의견 내줘'라고 하시면 바로 전할게요.";
        } catch (Throwable e) {
            return "사진 받았어요, 승운님. 위 말풍선에서 바로 보여요. 바꾸고 싶은 걸 말해주세요.";
        }
    }

    private String editPendingPhoto(String instruction) {
        return PhotoEditWorker.edit(this, instruction);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQUEST_PICK_CHAT_PHOTO) {
            try (InputStream input = getContentResolver().openInputStream(data.getData());
                 FileOutputStream output = new FileOutputStream(pendingPhotoFile())) {
                if (input == null) throw new IllegalStateException("사진을 열 수 없어요.");
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                PhotoEditWorker.markPendingPhotoAttached(this);
                // 말풍선에 사진 자체가 보이게 폰 안에만 사본을 남긴다(EXIF 제거).
                String chatPhotoName = "";
                try {
                    Bitmap bmp = BitmapFactory.decodeFile(pendingPhotoFile().getAbsolutePath());
                    if (bmp != null) {
                        File dir = new File(getFilesDir(), "chat_photos");
                        if (!dir.exists()) dir.mkdirs();
                        chatPhotoName = System.currentTimeMillis() + ".jpg";
                        try (FileOutputStream out = new FileOutputStream(new File(dir, chatPhotoName))) {
                            out.write(PhotoPrivacy.stripExifToJpeg(bmp));
                        }
                    }
                } catch (Throwable ignored) {}
                db.addMessage("owner", chatPhotoName.isEmpty()
                        ? "[사진을 보냈어요]" : "[사진:" + chatPhotoName + "]");
                db.addMessage("agent", describePendingPhoto());
                refresh();
            } catch (Exception e) {
                Toast.makeText(this, "사진을 저장하지 못했어요.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != REQUEST_PICK_AVATAR) return;
        try (InputStream input = getContentResolver().openInputStream(data.getData());
             FileOutputStream output = new FileOutputStream(avatarFile())) {
            if (input == null) throw new IllegalStateException("이미지를 열 수 없어요.");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            db.audit("avatar_changed", "");
            refresh();
        } catch (Exception e) {
            Toast.makeText(this, "아바타를 저장하지 못했어요.", Toast.LENGTH_LONG).show();
        }
    }

    /** 비서끼리의 대화 배너: 콜라 원형 아이콘 + "비서끼리의 대화 · 새 메시지 N ›" 한 줄. */
    private void refreshMailboxBanner() {
        if (mailboxBannerLabel == null || prefs == null) return;
        int unread = prefs.getInt("mailbox_unread", 0);
        mailboxBannerLabel.setText(unread > 0
                ? "비서 단톡방 · 새 메시지 " + unread
                : "비서 단톡방");
        // 헤더 고정 높이를 지키기 위해 높이는 바꾸지 않고 강조만 바꾼다.
        mailboxBannerLabel.setTextColor(unread > 0 ? UiTheme.CHAT_ACCENT : UiTheme.CHAT_MUTED);
        mailboxBannerLabel.setTypeface(unread > 0
                ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
    }

    private void refresh() {
        if (db == null || transcriptView == null) return;
        refreshMailboxBanner();
        if (titleView != null) titleView.setText(prefs.getString("agent_name", "콜라"));
        if (avatarView != null && !workingAvatar) {
            File avatar = avatarFile();
            if (avatar.exists()) {
                long modified = avatar.lastModified();
                if (modified != lastAvatarModified) {
                    lastAvatarModified = modified;
                    android.graphics.Bitmap bitmap = BitmapFactory.decodeFile(avatar.getAbsolutePath());
                    bubbleAvatarBitmap = bitmap;
                    if (bitmap != null) avatarView.setImageBitmap(bitmap);
                    else avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
                }
            } else if (lastAvatarModified != 0) {
                lastAvatarModified = 0;
                bubbleAvatarBitmap = null;
                avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
            }
        }
        refreshPresenceChip();

        List<String[]> items = db.recentChatItems(60);
        int hash = 0;
        for (String[] item : items) hash = 31 * hash + java.util.Arrays.hashCode(item);
        if (hash == lastTranscriptHash && transcriptView.getChildCount() > 0) return;
        lastTranscriptHash = hash;
        int oldScrollY = transcriptScroll.getScrollY();
        boolean nearBottom = transcriptView.getHeight() == 0
                || oldScrollY + transcriptScroll.getHeight() >= transcriptView.getHeight() - dp(320);
        transcriptView.removeAllViews();
        workCardViews.clear();
        if (items.isEmpty()) {
            addBubble(false, "안녕하세요. 무엇을 해드릴까요?");
        } else {
            String previousSystem = "";
            String previousAgent = "";
            for (String[] item : items) {
                String role = item[1];
                String text = item[2];
                if ("owner".equals(role)) { addBubble(true, text, true, Long.parseLong(item[0])); previousSystem = ""; previousAgent = ""; }
                else if ("work".equals(role)) { addWorkCard(Long.parseLong(item[0]), text); previousSystem = ""; previousAgent = ""; }
                else if ("system".equals(role) || isLegacySystemNotice(text)) {
                    String label = systemNoticeLabel(text);
                    if (!label.equals(previousSystem)) addSystemPill(label, text, Long.parseLong(item[0]));
                    previousSystem = label;
                } else if ("agent".equals(role)) {
                    previousSystem = "";
                    if (text.startsWith("스스로 점검해서")) {
                        text = "스스로 점검해서 업데이트를 건의했어요.\n오른쪽 위 메뉴의 ‘건의 기록’에서 확인할 수 있어요.";
                    }
                    if (!text.equals(previousAgent)) {
                        addBubble(false, text, true, Long.parseLong(item[0]));
                    }
                    previousAgent = text;
                } else { addBubble(false, text, true, Long.parseLong(item[0])); previousSystem = ""; previousAgent = ""; }
            }
        }
        transcriptScroll.post(() -> transcriptScroll.scrollTo(0,
                nearBottom ? transcriptView.getHeight() : oldScrollY));
        scheduleWorkCardTicker();
    }

    private void scheduleWorkCardTicker() {
        if (workCardTicker != null) workCardHandler.removeCallbacks(workCardTicker);
        workCardTicker = new Runnable() {
            @Override public void run() {
                boolean anyRunning = false;
                for (java.util.Map.Entry<Long, TextView> entry : workCardViews.entrySet()) {
                    org.json.JSONObject card = WorkCards.read(db, entry.getKey());
                    String status = card.optString("status", "");
                    if ("진행 중".equals(status) || "대기 중".equals(status)) {
                        anyRunning = true;
                        entry.getValue().setText(workCardText(entry.getKey(), card));
                    }
                }
                if (anyRunning) workCardHandler.postDelayed(this, 1000);
            }
        };
        workCardHandler.postDelayed(workCardTicker, 1000);
    }

    private String workCardText(long id, org.json.JSONObject card) {
        return workCardText(id, card, expandedWorkCards.contains(id));
    }

    /**
     * 124: 작업 카드 본문. expanding을 인자로 받아, 카드 JSON을 다시 못 읽어 와도
     * 화살표(▸/▾)가 어긋나지 않게 한다.
     */
    private String workCardText(long id, org.json.JSONObject card, boolean expanding) {
        String title = card.optString("title", "작업");
        String status = card.optString("status", "진행 중");
        String detail = card.optString("detail", "");
        String summary = card.optString("summary", "");
        long started = card.optLong("startedAt", System.currentTimeMillis());
        long ended = card.optLong("endedAt", 0);
        long sec = Math.max(0, ((ended > 0 ? ended : System.currentTimeMillis()) - started) / 1000);
        boolean actualWork = card.optBoolean("actualWork", false)
                || card.optInt("toolCount", 0) > 0
                || !card.optString("filePath", "").isEmpty();
        String shownStatus = status;
        if ("완료".equals(status) && !actualWork) shownStatus = "답변 완료";
        StringBuilder text = new StringBuilder();
        text.append("💻 #").append(id).append(" ").append(title).append(" · ").append(shownStatus);
        if (sec >= 2 || "진행 중".equals(status) || "대기 중".equals(status)) {
            text.append(" · ").append(formatDuration(sec));
        }
        String brain = card.optString("brain", "");
        if (!brain.isEmpty()) text.append(" · ").append(brain);
        boolean expanded = expanding;
        text.append(expanded ? " ▾" : " ▸");
        if (!expanded) {
            String fileName = card.optString("fileName", "");
            if (!fileName.isEmpty()) text.append("\n📄 ").append(fileName);
            // 이미지 결과 카드는 접힌 상태에서도 진단·결과 요약을 보여준다.
            if (!card.optString("generationId", "").isEmpty() && !summary.isEmpty()
                    && ("완료".equals(status) || "실패".equals(status)
                            || "취소됨".equals(status))) {
                text.append("\n").append(summary);
            }
            return text.toString();
        }
        String plan = card.optString("plan", "");
        if (!plan.isEmpty() && actualWork) text.append("\n계획: ").append(plan);
        org.json.JSONArray events = card.optJSONArray("events");
        if (events != null) {
            for (int i = 0; i < events.length(); i++) {
                String event = events.optString(i);
                if (event.equals("기억을 읽었어요") || event.equals("학습한 앱 지식을 읽었어요")
                        || event.equals("계획을 세우고 시작했어요")) continue;
                text.append("\n· ").append(event);
            }
        }
        if (!detail.isEmpty() && !detail.equals("작업을 시작했어요.")
                && (events == null || events.length() == 0
                || !detail.equals(events.optString(events.length() - 1)))) {
            text.append("\n").append(detail);
        }
        if ("진행 중".equals(status) || "대기 중".equals(status)) {
            text.append("\n그동안 다른 얘기 하셔도 돼요.");
        }
        // 125: 중단된 이미지 작업에 남겨 둔 요청이 있으면 이어서 돌릴 수 있다고 알린다.
        if (ImageJobs.STATUS_INTERRUPTED.equals(status) && ImageResume.canResume(this, id)) {
            text.append("\n‘다시 이어서 돌리기’를 누르면 같은 요청(사진·지시·옵션)으로 처음부터 다시 돌려요.");
        }
        if (!summary.isEmpty() && actualWork
                && ("완료".equals(status) || "실패".equals(status))) {
            text.append("\n").append(summary);
        }
        String fileName = card.optString("fileName", "");
        if (!fileName.isEmpty()) text.append("\n📄 ").append(fileName);
        if (expanded && (events == null || events.length() == 0)
                && (detail.isEmpty() || "작업을 시작했어요.".equals(detail))
                && summary.isEmpty() && plan.isEmpty()) {
            // 124: 예전 카드는 남긴 기록이 없어 펼쳐도 빈 화면처럼 보였다.
            // 무엇이었는지는 최소한 이 한 줄로 남긴다.
            text.append("\n이 작업은 중간 기록이 남아 있지 않아요. 상태: ").append(shownStatus);
            if (sec > 0) text.append(" · 걸린 시간 ").append(formatDuration(sec));
        }
        return text.toString();
    }

    private void addWorkCard(long id, String json) {
        org.json.JSONObject card;
        try { card = new org.json.JSONObject(json); }
        catch (Exception e) { card = new org.json.JSONObject(); }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable bg = UiTheme.warmCard(this);
        box.setBackground(bg);
        TextView body = new TextView(this);
        body.setText(workCardText(id, card));
        body.setTextColor(UiTheme.CHAT_TEXT);
        body.setTextSize(13);
        body.setLineSpacing(0, 1.18f);
        box.addView(body);
        // 124: 카드를 눌러도 아무것도 안 나온다는 제보. 원인은 펼칠 때 카드 JSON을
        // DB(최근 500개)에서 다시 읽어, 오래된 카드면 빈 카드로 그려지던 것이다.
        // 화면에 이미 들고 있는 카드 JSON을 기본으로 쓰고, DB 쪽이 더 새로우면 그것을 쓴다.
        final org.json.JSONObject stored = card;
        View.OnClickListener expand = v -> {
            boolean expanding = !expandedWorkCards.remove(id);
            if (expanding) expandedWorkCards.add(id);
            org.json.JSONObject latest = WorkCards.read(db, id);
            if (latest.optString("title", "").isEmpty()) latest = stored;
            body.setText(workCardText(id, latest, expanding));
        };
        box.setOnClickListener(expand);
        body.setOnClickListener(expand);
        // 111(승운님): 작업카드도 길게 눌러 지울 수 있게. 기록만 지워지고
        // 진행 중 작업 자체나 결과 파일은 지워지지 않는다.
        View.OnLongClickListener deleteCard = v -> {
            confirmDeleteMessage(id, "이 작업카드를 지울까요?\n기록만 지워지고 결과 파일은 그대로예요.");
            return true;
        };
        box.setOnLongClickListener(deleteCard);
        body.setOnLongClickListener(deleteCard);
        workCardViews.put(id, body);
        String cardStatus = card.optString("status", "");
        // 177: 이미지 결과 카드 기록 전체를 한 번에 복사한다.
        // 사진 파일은 복사하지 않고 버전·소요·요약·진단 원문만 넣는다.
        String recordSummary = card.optString("summary", "");
        if (recordSummary.isEmpty()) {
            recordSummary = card.optString("detail", "");
        }
        if (!card.optString("generationId", "").isEmpty()
                && !recordSummary.trim().isEmpty()) {
            final org.json.JSONObject recordCard = card;
            final String recordText = recordSummary;
            Button copyRecord = button("기록 복사");
            copyRecord.setTextColor(UiTheme.CHAT_ACCENT);
            copyRecord.setOnClickListener(v -> {
                long startedAt = recordCard.optLong("startedAt", 0L);
                long endedAt = recordCard.optLong("endedAt", 0L);
                long elapsed = startedAt > 0L && endedAt > startedAt
                        ? (endedAt - startedAt) / 1000L : 0L;
                String endedText = endedAt > 0L
                        ? new java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm:ss",
                                java.util.Locale.KOREA)
                                .format(new java.util.Date(endedAt))
                        : "";
                String text = ImageRecordText.format(
                        recordCard.optLong("appVersionCode", 0L),
                        recordCard.optString("appVersionName", ""),
                        recordCard.optString("title", "이미지 작업"),
                        recordCard.optString("status", ""),
                        elapsed, endedText, recordText);
                android.content.ClipboardManager clipboard =
                        getSystemService(
                                android.content.ClipboardManager.class);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                    "콜라 이미지 작업 기록", text));
                    Toast.makeText(this, "기록을 복사했어요.",
                            Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams copyParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            copyParams.setMargins(0, 0, 0, dp(6));
            copyParams.gravity = Gravity.END;
            // 179(승운님): 채팅 결과 카드 기록 복사도 카드 상단에.
            box.addView(copyRecord, 0, copyParams);
        }
        if ("진행 중".equals(cardStatus) || "대기 중".equals(cardStatus)) {
            Button cancel = button("취소");
            cancel.setTextColor(UiTheme.CHAT_ACCENT);
            cancel.setOnClickListener(v -> cancelWork(id, false));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.setMargins(0, dp(6), 0, 0);
            box.addView(cancel, cp);
        }
        // 125: 앱이 꺼져 중단된 이미지 작업은 남겨 둔 요청(원본·마스크·지시·옵션)으로
        //      처음부터 다시 돌릴 수 있다. 엔진에 중간 latent 재개 API가 없어 0스텝부터다.
        if (ImageJobs.STATUS_INTERRUPTED.equals(cardStatus) && ImageResume.canResume(this, id)) {
            Button again = button("다시 이어서 돌리기");
            again.setTextColor(UiTheme.CHAT_ACCENT);
            again.setOnClickListener(v -> {
                Toast.makeText(this, "중단된 작업을 처음부터 다시 돌려요", Toast.LENGTH_SHORT).show();
                ImageResume.resumeAsync(this, id);
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.setMargins(0, dp(6), 0, 0);
            box.addView(again, rp);
        }
        String filePath = card.optString("filePath", "");
        if (!filePath.isEmpty() && !card.optString("generationId", "").isEmpty()) {
            // 이미지 결과 카드 썸네일. 원본 비율 유지, 채팅 폭에 맞춘다.
            try {
                android.graphics.BitmapFactory.Options bounds =
                        new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(filePath, bounds);
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    android.graphics.BitmapFactory.Options opts =
                            new android.graphics.BitmapFactory.Options();
                    opts.inSampleSize = Math.max(1, bounds.outWidth / 720);
                    android.graphics.Bitmap thumb =
                            android.graphics.BitmapFactory.decodeFile(filePath, opts);
                    if (thumb != null) {
                        ImageView image = new ImageView(this);
                        image.setImageBitmap(thumb);
                        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        image.setAdjustViewBounds(true);
                        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        ip.setMargins(0, dp(8), 0, 0);
                        box.addView(image, ip);
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (!filePath.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(8), 0, 0);
            Button open = button("열어보기");
            open.setTextColor(UiTheme.CHAT_ACCENT);
            open.setOnClickListener(v -> openWorkFile(filePath));
            row.addView(open, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button share = button("공유");
            share.setTextColor(UiTheme.CHAT_ACCENT);
            share.setOnClickListener(v -> shareWorkFile(filePath));
            row.addView(share, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, dp(34), dp(7));
        params.gravity = Gravity.START;
        box.setLayoutParams(params);
        transcriptView.addView(box);
    }

    private String readWorkFile(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(new File(path).toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "파일을 열 수 없어요. 파일이 있는지 확인해 주세요.";
        }
    }

    private void openWorkFile(String path) {
        String content = readWorkFile(path);
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextIsSelectable(true);
        view.setPadding(dp(18), dp(12), dp(18), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new AlertDialog.Builder(this)
                .setTitle(new File(path).getName())
                .setView(scroll)
                .setPositiveButton("닫기", null)
                .setNeutralButton("공유", (d, w) -> shareWorkFile(path))
                .show();
    }

    private void shareWorkFile(String path) {
        Intent share = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, new File(path).getName())
                .putExtra(Intent.EXTRA_TEXT, readWorkFile(path));
        startActivity(Intent.createChooser(share, "작업 결과 공유"));
    }

    /** 예전 버전이 채팅에 쌓은 긴 시스템 안내인지 판정한다(접어서 보여주기 위함). */
    private boolean isLegacySystemNotice(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.matches("(?s)새 버전 [0-9.]+[이가] 있어요.*")
                || t.startsWith("업데이트 설치가 완료됐어요")
                || t.startsWith("업데이트 확인 중이에요")
                || t.contains("대화에 새 메시지가 왔어요")
                || t.matches("(?s).+에게 답장했어요 \\(.+두뇌\\).*");
    }

    private String systemNoticeLabel(String text) {
        String t = text == null ? "" : text.trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("새 버전 ([0-9.]+)").matcher(t);
        if (m.find()) return "새 버전 " + m.group(1) + " 안내";
        if (t.contains("설치") && t.contains("완료")) return "업데이트 설치 완료";
        if (t.startsWith("업데이트 확인 중")) return "업데이트 확인";
        String first = t.split("\\n")[0].trim();
        return first.length() > 34 ? first.substring(0, 34) + "…" : first;
    }

    /** 시스템 알림은 가운데 한 줄 작은 알약으로만. 누르면 전체 내용을 본다. */
    private void addSystemPill(String label, String fullText, long messageId) {
        TextView pill = new TextView(this);
        pill.setText("· " + label + " ·");
        pill.setTextSize(11);
        pill.setTextColor(UiTheme.CHAT_MUTED);
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pill.setPadding(dp(12), dp(3), dp(12), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(UiTheme.CHAT_SURFACE_2);
        bg.setStroke(dp(1), UiTheme.CHAT_BORDER);
        pill.setBackground(bg);
        pill.setOnClickListener(v -> {
            TextView view = new TextView(this);
            view.setText(fullText);
            view.setTextIsSelectable(true);
            view.setPadding(dp(18), dp(12), dp(18), dp(12));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(view);
            new AlertDialog.Builder(this)
                    .setTitle(label)
                    .setView(scroll)
                    .setPositiveButton("닫기", null)
                    .setNeutralButton("시스템 알림 정리", (d, w) -> {
                        int removed = db.deleteSystemNotices();
                        lastTranscriptHash = 0;
                        Toast.makeText(this, "시스템 알림 기록 " + removed
                                + "개를 정리했어요. 대화와 기억은 그대로예요.",
                                Toast.LENGTH_LONG).show();
                        refresh();
                    })
                    .show();
        });
        pill.setOnLongClickListener(v -> { confirmDeleteMessage(messageId, "이 알림을 지울까요?"); return true; });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(24), 0, dp(24), dp(7));
        params.gravity = Gravity.CENTER_HORIZONTAL;
        pill.setLayoutParams(params);
        transcriptView.addView(pill);
    }

    private TextView addBubble(boolean mine, String text) {
        return addBubble(mine, text, true);
    }

    private TextView addBubble(boolean mine, String text, boolean foldable) {
        return addBubble(mine, text, foldable, 0L);
    }

    private void confirmDeleteMessage(long messageId, String message) {
        if (messageId <= 0) return;
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton("삭제", (d, w) -> {
                    int removed = db.deleteMessage(messageId);
                    lastTranscriptHash = 0;
                    Toast.makeText(this, removed > 0 ? "지웠어요." : "이미 지워졌어요.",
                            Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private TextView addBubble(boolean mine, String text, boolean foldable, long messageId) {
        TextView bubble = new TextView(this);
        boolean longText = foldable && text != null && text.length() > 900;
        int bubbleKey = text == null ? 0 : text.hashCode();
        if (longText && !expandedBubbles.contains(bubbleKey)) {
            bubble.setText(text.substring(0, 600)
                    + "\n\n… 긴 내용이라 접어뒀어요. 눌러서 펼치기 (" + text.length() + "자)");
        } else {
            bubble.setText(longText ? text + "\n\n눌러서 접기" : text);
        }
        if (longText) {
            bubble.setOnClickListener(v -> {
                if (expandedBubbles.contains(bubbleKey)) {
                    expandedBubbles.remove(bubbleKey);
                    bubble.setText(text.substring(0, 600)
                            + "\n\n… 긴 내용이라 접어뒀어요. 눌러서 펼치기 (" + text.length() + "자)");
                } else {
                    expandedBubbles.add(bubbleKey);
                    bubble.setText(text + "\n\n눌러서 접기");
                }
            });
        }
        bubble.setTextSize(15);
        bubble.setLineSpacing(0, 1.25f);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        // 둥근 말풍선: 프로필/내 쪽 모서리만 살짝 좁혀 꼬리 느낌을 준다.
        GradientDrawable bg = new GradientDrawable();
        float r = dp(22), tail = dp(6);
        bg.setCornerRadii(mine
                ? new float[]{r, r, r, r, tail, tail, r, r}
                : new float[]{tail, tail, r, r, r, r, r, r});
        if (mine) {
            bg.setColor(UiTheme.CHAT_MINE);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        } else {
            bg.setColor(UiTheme.CHAT_SURFACE);
            bg.setStroke(dp(1), UiTheme.CHAT_BORDER);
            bubble.setTextColor(UiTheme.CHAT_TEXT);
        }
        bubble.setBackground(bg);
        bubble.setElevation(dp(1));
        bubble.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setItems(messageId > 0
                            ? new String[]{"복사하기", "공유하기", "삭제하기"}
                            : new String[]{"복사하기", "공유하기"}, (dialog, which) -> {
                        if (which == 2) {
                            confirmDeleteMessage(messageId, "이 대화를 지울까요?");
                            return;
                        }
                        if (which == 0) {
                            android.content.ClipboardManager clipboard =
                                    getSystemService(android.content.ClipboardManager.class);
                            if (clipboard != null) {
                                clipboard.setPrimaryClip(
                                        android.content.ClipData.newPlainText("콜라", text));
                                Toast.makeText(this, "복사했어요.", Toast.LENGTH_SHORT).show();
                            }
                        } else {
                            Intent share = new Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, text);
                            startActivity(Intent.createChooser(share, "공유하기"));
                        }
                    })
                    .show();
            return true;
        });
        if (mine) {
            // 사진 말풍선: 글자만이 아니라 사진 자체를 썸네일로 보여준다.
            if (text != null && text.startsWith("[사진:") && text.endsWith("]")) {
                String name = text.substring(4, text.length() - 1);
                File photo = new File(new File(getFilesDir(), "chat_photos"), name);
                Bitmap bmp = photo.exists()
                        ? BitmapFactory.decodeFile(photo.getAbsolutePath()) : null;
                if (bmp != null) {
                    ImageView image = new ImageView(this);
                    image.setImageBitmap(bmp);
                    image.setAdjustViewBounds(true);
                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    UiTheme.roundedClip(image, 16);
                    image.setContentDescription("보낸 사진");
                    LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                            dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
                    imageParams.setMargins(dp(56), 0, 0, dp(8));
                    imageParams.gravity = Gravity.END;
                    image.setLayoutParams(imageParams);
                    transcriptView.addView(image);
                    bubble.setText("[사진을 보냈어요]");
                    bubble.setVisibility(View.GONE);
                    return bubble;
                }
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(dp(56), 0, 0, dp(8));
            params.gravity = Gravity.END;
            bubble.setLayoutParams(params);
            transcriptView.addView(bubble);
            return bubble;
        }
        // 말풍선 아바타는 뺐다(가운데 히어로가 캐릭터를 맡는다). bubbleAvatarBitmap 로드는 유지.
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, dp(48), dp(8));
        params.gravity = Gravity.START;
        bubble.setLayoutParams(params);
        transcriptView.addView(bubble);
        return bubble;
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
