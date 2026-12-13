package kr.personalagent.app;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public final class AgentForegroundService extends Service {
    public static final String ACTION_RUN_TASK = "kr.personalagent.app.RUN_TASK";
    public static final String ACTION_DOWNLOAD_BRAIN = "kr.personalagent.app.DOWNLOAD_BRAIN";
    public static final String ACTION_MAILBOX_CHECK = "kr.personalagent.app.MAILBOX_CHECK";
    public static final String ACTION_BYEORI_GREETINGS = "kr.personalagent.app.BYEORI_GREETINGS";
    public static final String EXTRA_TASK_ID = "task_id";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String text = "예약 작업과 조건 감시를 준비하고 있어요.";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this, text),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(
                    NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this, text));
        }

        if (intent != null && ACTION_DOWNLOAD_BRAIN.equals(intent.getAction())) {
            downloadBrain();
        }
        if (intent != null && ACTION_RUN_TASK.equals(intent.getAction())) {
            long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
            runTask(taskId);
        }
        if (intent != null && ACTION_MAILBOX_CHECK.equals(intent.getAction())) {
            runMailboxCheck(startId);
        }
        if (intent != null && ACTION_BYEORI_GREETINGS.equals(intent.getAction())) {
            runByeoriGreetings(startId);
        }
        return START_STICKY;
    }

    /** 비서끼리 수시 대화: 조용히 우편함을 확인하고 자동 답장한 뒤 다음 확인을 예약한다. */
    private void runMailboxCheck(int startId) {
        acquireLocks();
        new Thread(() -> {
            try {
                MailboxWorker.checkAndReply(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleMailboxCheck(this);
                releaseLocks();
                stopSelf(startId);
            }
        }).start();
    }

    /** 매일 04:30 벼리 공주 인사 갱신. 알림 없이 조용히 채우고 다음 날을 예약한다. */
    private void runByeoriGreetings(int startId) {
        acquireLocks();
        new Thread(() -> {
            try {
                ByeoriPrincess.refreshDailyGreetings(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleByeoriGreetings(this);
                releaseLocks();
                stopSelf(startId);
            }
        }).start();
    }

    private void downloadBrain() {
        acquireLocks();
        new Thread(() -> {
            try {
                final int[] lastPct = {-1};
                final String[] lastVia = {""};
                final long startMs = System.currentTimeMillis();
                final long[] startDone = {-1};
                LocalBrain.download(this, (done, total) -> {
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    String via = NetworkStatus.viaLabel(this);
                    if (pct == lastPct[0] && via.equals(lastVia[0])) return;
                    lastPct[0] = pct;
                    lastVia[0] = via;
                    if (startDone[0] < 0) startDone[0] = done;
                    long elapsedSec = Math.max(1, (System.currentTimeMillis() - startMs) / 1000);
                    long speed = (done - startDone[0]) / elapsedSec;
                    String remain = speed > 0 ? " · 약 " + Math.max(1, (total - done) / speed / 60) + "분 남음" : "";
                    NotificationHelper.showProgressSilent(this, "두뇌 받는 중 " + pct + "%",
                            (done / 1048576) + "/" + (total / 1048576) + "MB" + remain + " · " + via + " 받는 중", pct);
                });
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "새 두뇌 준비 완료", "콜라가 새 두뇌로 답해요.");
            } catch (Exception e) {
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "두뇌 다운로드 실패", "연결을 확인하고 다시 받아 주세요.");
            } finally { releaseLocks(); }
        }).start();
    }

    private void runTask(long taskId) {
        acquireLocks();
        new Thread(() -> {
            AgentDb db = new AgentDb(this);
            BuiltInKnowledge.ensureSeeded(db);
            String[] details = taskId > 0 ? db.taskDetails(taskId) : null;
            String title = details == null ? "예약 작업" : details[0];
            String body = details == null ? title : details[1];
            long runAt = details == null ? System.currentTimeMillis() : Long.parseLong(details[3]);
            if (taskId > 0) db.updateTaskStatus(taskId, "running");
            NotificationHelper.showWork(this, "💻 " + title,
                    "예약 작업을 실행하고 있어요 · 그동안 다른 얘기 하셔도 돼요", System.currentTimeMillis());
            long workId = WorkCards.create(db, title, "예약 작업을 실행하고 있어요.");
            String result;
            boolean success = true;
            try {
                result = executeRoutine(db, title, body, workId);
            } catch (Throwable e) {
                success = false;
                result = title + " 작업을 마치지 못했어요. 다시 시도해 주세요.";
            }
            java.io.File file = success && result.length() >= 450
                    ? WorkCards.saveResultFile(this, title, result) : null;
            WorkCards.update(db, workId, success ? "완료" : "실패",
                    success ? "예약 작업이 끝났어요." : "예약 작업을 마치지 못했어요.",
                    result.length() > 220 ? result.substring(0, 220) + "…" : result, file);
            NotificationHelper.clearWork(this);
            db.addMessage("agent", result);
            db.audit("background_task_executed", title);
            if (taskId > 0) {
                long next = nextRunAt(body, runAt);
                if (next > 0) {
                    db.rescheduleTask(taskId, next);
                    Scheduler.scheduleTask(this, taskId, next);
                } else {
                    db.updateTaskStatus(taskId, success ? "completed" : "failed");
                }
            }
            db.close();
            NotificationHelper.showResult(this, "콜라 작업 완료",
                    result.length() > 160 ? result.substring(0, 160) : result);
            releaseLocks();
        }).start();
    }

    private String executeRoutine(AgentDb db, String title, String body, long workId) throws Exception {
        String task = body.replaceFirst("^\\[반복:(매일|평일)\\]\\s*", "").trim();
        boolean briefing = containsAny(task, new String[]{
                "브리핑", "날씨", "뉴스", "검색", "조사", "정리", "요약", "공지", "시세", "쿠폰"});
        if (!briefing) {
            return "예약 알림이에요: " + task;
        }
        String query = task;
        if (task.contains("브리핑") && !task.contains("날씨") && !task.contains("뉴스")) {
            query = "오늘 날씨 주요 뉴스";
        }
        WorkCards.addEvent(db, workId, "자료를 확인하고 있어요");
        String search = Tools.webSearch(query);
        String memories = String.join("\n", db.recentMemories(5));
        String prompt = BuiltInKnowledge.CORE_RULES + "\n\n"
                + "예약 작업을 지금 실행하라. 확인된 사실만 쓰고, 확인 못 한 내용은 확인 못 했다고 구분하라. "
                + "링크는 백틱 없이 한 줄씩 보내라. 결과부터 짧고 구체적으로 보고하라.\n\n"
                + "[작업]\n" + task + "\n\n[기억]\n" + memories
                + "\n\n[검색 결과]\n" + search;
        if (!ServerBrain.isSensitive(task) && ServerBrain.anyConnected(this)) {
            ServerBrain.Result result = ServerBrain.generateAnalysisChain(this, prompt);
            if (result != null && !result.text.trim().isEmpty()) return result.text.trim();
        }
        if (LocalBrain.ready(this)) {
            return LocalBrain.generateAnalysis(this, prompt).trim();
        }
        return task + " 자료예요.\n" + search;
    }

    private long nextRunAt(String body, long previousRunAt) {
        boolean daily = body != null && body.startsWith("[반복:매일]");
        boolean weekday = body != null && body.startsWith("[반복:평일]");
        if (!daily && !weekday) return -1;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(Math.max(previousRunAt, System.currentTimeMillis()));
        do {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        } while (weekday && (cal.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SATURDAY
                || cal.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY));
        return cal.getTimeInMillis();
    }

    private boolean containsAny(String text, String[] words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private void acquireLocks() {
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager != null && (wakeLock == null || !wakeLock.isHeld())) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "PersonalAgent:TaskWakeLock");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(10 * 60 * 1000L);
        }

        WifiManager wifiManager = getSystemService(WifiManager.class);
        if (wifiManager != null && (wifiLock == null || !wifiLock.isHeld())) {
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wifiManager.createWifiLock(mode, "PersonalAgent:TaskWifiLock");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
