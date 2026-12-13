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

        if (intent != null && ACTION_RUN_TASK.equals(intent.getAction())) {
            long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
            runTask(taskId);
        }
        return START_STICKY;
    }

    private void runTask(long taskId) {
        acquireLocks();
        AgentDb db = new AgentDb(this);
        String task = taskId > 0 ? db.taskTitle(taskId) : "예약 작업";
        if (taskId > 0) db.updateTaskStatus(taskId, "running");

        // v0.1 proves the screen-off wake-up path. The background local-model
        // runtime will replace this placeholder execution step.
        String result = "화면이 꺼진 상태에서도 예약 작업이 실행됐어요. 현재 연결: " +
                NetworkStatus.label(this) + "\n" + task;
        db.addMessage("agent", result);
        db.audit("background_task_executed", task);
        if (taskId > 0) db.updateTaskStatus(taskId, "completed");
        db.close();

        NotificationHelper.showResult(this, "에이전트 작업 완료", result);
        releaseLocks();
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
