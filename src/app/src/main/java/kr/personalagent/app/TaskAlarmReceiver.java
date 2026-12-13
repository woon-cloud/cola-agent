package kr.personalagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public final class TaskAlarmReceiver extends BroadcastReceiver {
    public static final String EXTRA_TASK_ID = "task_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
        Intent service = new Intent(context, AgentForegroundService.class)
                .setAction(AgentForegroundService.ACTION_RUN_TASK)
                .putExtra(AgentForegroundService.EXTRA_TASK_ID, taskId);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service);
        } else {
            context.startService(service);
        }
    }
}
