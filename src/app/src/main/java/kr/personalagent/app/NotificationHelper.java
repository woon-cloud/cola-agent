package kr.personalagent.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public final class NotificationHelper {
    public static final String CHANNEL_AGENT = "agent";
    public static final String CHANNEL_SILENT = "agent_silent";
    public static final String CHANNEL_APPROVAL = "approval";
    public static final int NOTIFICATION_SERVICE = 1001;

    private NotificationHelper() {}

    public static void ensureChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL_AGENT, "에이전트 작업", NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel silent = new NotificationChannel(
                CHANNEL_SILENT, "작업 진행 (무음)", NotificationManager.IMPORTANCE_LOW);
        silent.setDescription("다운로드·작업 진행 상황. 소리와 진동 없이 표시만 합니다.");
        silent.enableVibration(false);
        silent.setSound(null, null);
        manager.createNotificationChannel(silent);
        NotificationChannel approval = new NotificationChannel(
                CHANNEL_APPROVAL, "승인 요청", NotificationManager.IMPORTANCE_HIGH);
        approval.setDescription("중요한 행동을 실행하기 전에 주인의 승인을 요청합니다.");
        manager.createNotificationChannel(approval);
    }

    public static Notification serviceNotification(Context context, String text) {
        ensureChannels(context);
        PendingIntent open = PendingIntent.getActivity(
                context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, CHANNEL_SILENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("콜라 실행 중")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    public static void showResult(Context context, String title, String body) {
        ensureChannels(context);
        PendingIntent open = PendingIntent.getActivity(
                context, 1, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, CHANNEL_AGENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(2000, notification);
    }

    public static void showWork(Context context, String title, String body, long startMs) {
        ensureChannels(context);
        PendingIntent open = PendingIntent.getActivity(context, 2, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, CHANNEL_SILENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setUsesChronometer(true)
                .setWhen(startMs)
                .setProgress(0, 0, true)
                .build();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(2001, notification);
    }

    public static void showWork(Context context, String title, String body, long startMs, int pct) {
        ensureChannels(context);
        PendingIntent open = PendingIntent.getActivity(context, 2, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(context, CHANNEL_SILENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setUsesChronometer(true)
                .setWhen(startMs);
        if (pct >= 0) b.setProgress(100, Math.min(100, pct), false);
        else b.setProgress(0, 0, true);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(2001, b.build());
    }

    public static void showProgressSilent(Context context, String title, String body, int pct) {
        ensureChannels(context);
        PendingIntent open = PendingIntent.getActivity(context, 3, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, CHANNEL_SILENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, Math.max(0, Math.min(100, pct)), false)
                .build();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(2002, notification);
    }

    public static void clearProgressSilent(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(2002);
    }

    public static void clearWork(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(2001);
    }

    public static void showApproval(Context context, long approvalId, String title, String body) {
        ensureChannels(context);
        PendingIntent approve = approvalIntent(context, approvalId, true);
        PendingIntent reject = approvalIntent(context, approvalId, false);
        PendingIntent open = PendingIntent.getActivity(
                context, (int) approvalId, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(context, CHANNEL_APPROVAL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("승인이 필요해요: " + title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "승인", approve).build())
                .addAction(new Notification.Action.Builder(null, "거절", reject).build())
                .build();

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(3000 + (int) approvalId, notification);
    }

    private static PendingIntent approvalIntent(Context context, long approvalId, boolean approved) {
        Intent intent = new Intent(context, ApprovalReceiver.class)
                .setAction(approved ? ApprovalReceiver.ACTION_APPROVE : ApprovalReceiver.ACTION_REJECT)
                .putExtra(ApprovalReceiver.EXTRA_APPROVAL_ID, approvalId);
        return PendingIntent.getBroadcast(
                context, (int) (approvalId * 2 + (approved ? 1 : 0)), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
