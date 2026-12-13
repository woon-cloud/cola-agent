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
