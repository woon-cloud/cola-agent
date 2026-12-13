package kr.personalagent.app;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public final class AgentNotificationListener extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getPackageName().equals(getPackageName())) return;
        Bundle extras = sbn.getNotification().extras;
        String title = charSequence(extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = charSequence(extras.getCharSequence(Notification.EXTRA_TEXT));
        if (title.isEmpty() && body.isEmpty()) return;

        AgentDb db = new AgentDb(this);
        db.addNotification(sbn.getPackageName(), title, body);
        db.close();
    }

    private static String charSequence(CharSequence value) {
        return value == null ? "" : value.toString();
    }
}
