package kr.personalagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Scheduler.reschedulePending(context);
        Scheduler.scheduleMailboxCheck(context);
        Scheduler.scheduleByeoriGreetings(context);
        AgentDb db = new AgentDb(context);
        db.audit("boot_reschedule", intent == null ? "" : intent.getAction());
        db.close();
    }
}
