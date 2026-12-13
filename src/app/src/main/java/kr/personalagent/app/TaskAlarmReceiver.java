package kr.personalagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public final class TaskAlarmReceiver extends BroadcastReceiver {
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String EXTRA_ROUTINE = "routine";

    @Override
    public void onReceive(Context context, Intent intent) {
        long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
        String routine = intent.getStringExtra(EXTRA_ROUTINE);
        Intent service = new Intent(context, AgentForegroundService.class)
                .putExtra(AgentForegroundService.EXTRA_TASK_ID, taskId);
        if (Scheduler.ROUTINE_MAILBOX.equals(routine)) {
            service.setAction(AgentForegroundService.ACTION_MAILBOX_CHECK);
        } else if (Scheduler.ROUTINE_BYEORI.equals(routine)) {
            service.setAction(AgentForegroundService.ACTION_BYEORI_GREETINGS);
        } else {
            service.setAction(AgentForegroundService.ACTION_RUN_TASK);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service);
        } else {
            context.startService(service);
        }
    }
}
