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

    public static void scheduleTask(Context context, long taskId, long runAtMillis) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;

        Intent intent = new Intent(context, TaskAlarmReceiver.class)
                .putExtra(TaskAlarmReceiver.EXTRA_TASK_ID, taskId);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                context, (int) taskId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long triggerAt = Math.max(runAtMillis, System.currentTimeMillis() + 1000);
        if (canScheduleExact(context)) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
        }
    }

    public static final String ROUTINE_MAILBOX = "mailbox";
    public static final String ROUTINE_BYEORI = "byeori";
    private static final int MAILBOX_REQUEST = 910001;
    private static final int BYEORI_REQUEST = 910002;
    /** 우편함 주기 확인 간격. 데이터·배터리를 아끼면서 수시 대화가 되게 30분. */
    public static final long MAILBOX_INTERVAL_MS = 30L * 60L * 1000L;

    private static PendingIntent routineIntent(Context context, String routine, int request) {
        Intent intent = new Intent(context, TaskAlarmReceiver.class)
                .putExtra(TaskAlarmReceiver.EXTRA_ROUTINE, routine);
        return PendingIntent.getBroadcast(context, request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 화면이 꺼져 있어도 30분마다 우편함을 확인한다. 설정에서 끌 수 있다. */
    public static void scheduleMailboxCheck(Context context) {
        if (!UserRules.bool(context, "mailbox_periodic_check", true)) {
            cancelMailboxCheck(context);
            return;
        }
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + MAILBOX_INTERVAL_MS,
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
