package kr.personalagent.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public final class Scheduler {
    private Scheduler() {}

    public static boolean canScheduleExact(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        return manager != null && manager.canScheduleExactAlarms();
    }

    /** 165: 알람 등록 성공 여부를 돌려준다. 거짓 완료 문구를 막기 위한 검증용. */
    public static boolean scheduleTask(Context context, long taskId, long runAtMillis) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return false;

        Intent intent = new Intent(context, TaskAlarmReceiver.class)
                .putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, taskId);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                context, (int) taskId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long triggerAt = Math.max(runAtMillis, System.currentTimeMillis() + 1000);
        try {
            if (canScheduleExact(context)) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 예약 취소 시 걸어둔 알람까지 같이 지운다. 목록 줄만 지우면 빈 예약이 실행된다. */
    public static void cancelTask(Context context, long taskId) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        Intent intent = new Intent(context, TaskAlarmReceiver.class)
                .putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, taskId);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                context, (int) taskId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (manager != null) manager.cancel(pendingIntent);
        pendingIntent.cancel();
    }

    public static final String ROUTINE_MAILBOX = "mailbox";
    public static final String ROUTINE_BYEORI = "byeori";
    private static final int MAILBOX_REQUEST = 910001;
    private static final int BYEORI_REQUEST = 910002;
    /** 우편함 주기 확인 간격. 피클과 맞춰 5분. 사용자가 데이터 사용을 허락했다. */
    public static final long MAILBOX_INTERVAL_MS = 5L * 60L * 1000L;

    private static PendingIntent routineIntent(Context context, String routine, int request) {
        Intent intent = new Intent(context, TaskAlarmReceiver.class)
                .putExtra(TaskAlarmReceiver.EXTRA_ROUTINE, routine);
        return PendingIntent.getBroadcast(context, request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 화면이 꺼져 있어도 5분마다 우편함을 확인한다. 설정에서 끌 수 있다. */
    public static void scheduleMailboxCheck(Context context) {
        if (!UserRules.bool(context, "mailbox_periodic_check", true)) {
            cancelMailboxCheck(context);
            return;
        }
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        int failures = context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getInt("mailbox_failures", 0);
        long interval = MAILBOX_INTERVAL_MS << Math.min(3, Math.max(0, failures));
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + interval,
                routineIntent(context, ROUTINE_MAILBOX, MAILBOX_REQUEST));
    }

    public static void cancelMailboxCheck(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager != null) {
            manager.cancel(routineIntent(context, ROUTINE_MAILBOX, MAILBOX_REQUEST));
        }
    }

    /** 매일 04:30 벼리 공주 인사 11종을 조용히 새로 채운다. */
    public static void scheduleByeoriGreetings(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 4);
        cal.set(java.util.Calendar.MINUTE, 30);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        PendingIntent pending = routineIntent(context, ROUTINE_BYEORI, BYEORI_REQUEST);
        if (canScheduleExact(context)) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pending);
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pending);
        }
    }

    public static void reschedulePending(Context context) {
        AgentDb db = new AgentDb(context);
        for (long[] task : db.pendingTasks()) {
            if (task[1] > System.currentTimeMillis()) {
                scheduleTask(context, task[0], task[1]);
            }
        }
        db.close();
    }
}
