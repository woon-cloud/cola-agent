package kr.personalagent.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * 128(0.10.53): 이미지 작업이 끝나거나 멈춘 **뒤에도** 상단바·잠금화면에 남는 결과 알림.
 *
 * 진행 알림(2003)은 포그라운드 서비스 알림이라 작업이 끝나는 순간 함께 사라진다. 승운님 요청
 * ("작업 완료되거나 중지되어도 이렇게 뜨게 해줄래")에 따라 끝난 사실을 별도 ID로 남긴다.
 *  - 완료 2004: ✅ 이미지 수정 완료 / 수정한 사진이 준비됐어요 · 눌러서 확인하기
 *  - 중단 2005: ⚠️ 이미지 수정 중단됨 / 이유 요약 · 눌러서 다시 이어 돌리기 + [다시 시작] 버튼
 *
 * 중단 알림의 [다시 시작]은 앱을 열지 않고도 ImageResume에 남은 요청을 바로 다시 돌린다
 * (ImageNoticeReceiver가 받는다). 사용자가 직접 멈춘 작업은 재개 버튼 없이 짧게만 알린다.
 */
public final class ImageNotices {
    /** 완료 결과 알림. 진행 알림(2003)과 다른 ID라 서로 지우지 않는다. */
    public static final int ID_DONE = 2004;
    /** 중단·취소 알림. 한 번에 하나만 남기려고 중단과 취소가 같은 ID를 쓴다. */
    public static final int ID_STOPPED = 2005;

    public static final String TITLE_DONE = "✅ 이미지 수정 완료";
    public static final String BODY_DONE = "수정한 사진이 준비됐어요 · 눌러서 확인하기";
    public static final String TITLE_STOPPED = "⚠️ 이미지 수정 중단됨";
    public static final String TITLE_CANCELLED = "⏹ 이미지 수정 취소됨";

    /** 알림의 [다시 시작]·본문 탭 → ImageNoticeReceiver. */
    public static final String ACTION_RESUME = "kr.personalagent.app.NOTIFY_RESUME_IMAGE";
    public static final String EXTRA_CARD_ID = "card_id";

    private ImageNotices() {}

    /** 완료: 수정한 사진이 준비됐다는 알림. 누르면 앱이 열린다. */
    public static void done(Context context) {
        NotificationHelper.ensureChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        Notification notification = new Notification.Builder(context, NotificationHelper.CHANNEL_AGENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(TITLE_DONE)
                .setContentText(BODY_DONE)
                .setStyle(new Notification.BigTextStyle().bigText(BODY_DONE))
                .setContentIntent(openIntent(context, 5))
                .setOngoing(false)
                .setAutoCancel(true)
                .build();
        try {
            manager.notify(ID_DONE, notification);
        } catch (Throwable ignored) {}
    }

    /**
     * 중단·실패: 이유 요약과 함께 남기고, 남겨 둔 요청이 있으면 [다시 시작] 버튼을 단다.
     *
     * @param reason    짧은 이유(shortReason으로 다듬은 값)
     * @param cardId    다시 돌릴 작업 카드 번호(없으면 0)
     * @param canResume 알림에서 바로 다시 돌릴 수 있는지
     */
    public static void stopped(Context context, String reason, long cardId, boolean canResume) {
        NotificationHelper.ensureChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        boolean retry = canResume && cardId > 0;
        String detail = reason == null || reason.trim().isEmpty()
                ? "작업이 끝까지 가지 못했어요" : reason.trim();
        String body = detail + (retry ? " · 눌러서 다시 이어 돌리기" : " · 눌러서 확인하기");
        Notification.Builder builder = new Notification.Builder(
                context, NotificationHelper.CHANNEL_AGENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(TITLE_STOPPED)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(retry ? resumeIntent(context, cardId, 0) : openIntent(context, 6))
                .setOngoing(false)
                .setAutoCancel(true);
        if (retry) {
            builder.addAction(new Notification.Action.Builder(
                    null, "다시 시작", resumeIntent(context, cardId, 1)).build());
        }
        try {
            manager.notify(ID_STOPPED, builder.build());
        } catch (Throwable ignored) {}
    }

    /** 사용자가 직접 멈춘 작업: 재개 버튼 없이 짧게만 남긴다. */
    public static void cancelled(Context context) {
        NotificationHelper.ensureChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        String body = "요청을 멈췄어요 · 눌러서 확인하기";
        Notification notification = new Notification.Builder(context, NotificationHelper.CHANNEL_AGENT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(TITLE_CANCELLED)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openIntent(context, 7))
                .setOngoing(false)
                .setAutoCancel(true)
                .build();
        try {
            manager.notify(ID_STOPPED, notification);
        } catch (Throwable ignored) {}
    }

    /** 새 작업을 시작하거나 다시 돌릴 때 지난 결과·중단 알림을 정리한다. */
    public static void clear(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        try {
            manager.cancel(ID_DONE);
            manager.cancel(ID_STOPPED);
        } catch (Throwable ignored) {}
    }

    /** 긴 진단문에서 알림 한 줄에 맞는 이유만 뽑는다. */
    public static String shortReason(String message) {
        if (message == null) return "";
        String flat = message.replace("\n", " ").replace("\r", " ").trim();
        while (flat.contains("  ")) flat = flat.replace("  ", " ");
        if (flat.isEmpty()) return "";
        String lower = flat.toLowerCase();
        if (flat.contains("메모리") || lower.contains("outofmemory") || lower.contains(" oom")) {
            return "메모리 부족";
        }
        if (flat.contains("시간 초과") || flat.contains("멈춘 것 같아")) return "시간 초과";
        if (flat.contains("취소")) return "사용자가 멈춤";
        if (flat.contains("모델") && (flat.contains("없") || flat.contains("받아")
                || flat.contains("준비"))) {
            return "이미지 모델 준비 안 됨";
        }
        if (flat.contains("앱이 꺼") || flat.contains("프로세스")) return "앱이 종료됨";
        if (flat.length() > 60) return flat.substring(0, 60).trim() + "…";
        return flat;
    }

    private static PendingIntent openIntent(Context context, int requestCode) {
        Intent intent = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** [다시 시작]·본문 탭 → ImageNoticeReceiver. 카드 번호별로 PendingIntent를 구분한다. */
    private static PendingIntent resumeIntent(Context context, long cardId, int slot) {
        Intent intent = new Intent(context, ImageNoticeReceiver.class)
                .setAction(ACTION_RESUME)
                .putExtra(EXTRA_CARD_ID, cardId);
        int requestCode = (int) (Math.floorMod(cardId, 100000L)) * 2 + slot;
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
