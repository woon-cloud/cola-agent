package kr.personalagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 128(0.10.53): 중단 알림의 [다시 시작] 버튼과 본문 탭을 받는다.
 *
 * 승운님 요청("중지 창은 재시작 버튼도 옆에 있으면 좋겠네")대로, 앱을 먼저 열지 않아도
 * ImageResume에 남겨 둔 요청(원본·마스크·지시·옵션)을 그대로 다시 돌린다.
 * 알림을 누른 직후에는 앱이 잠깐 백그라운드 실행 예외를 받으므로, 그 사이에
 * 포그라운드 서비스(진행 알림)를 다시 올릴 수 있다.
 */
public final class ImageNoticeReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ImageNotices.ACTION_RESUME.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        long cardId = intent.getLongExtra(ImageNotices.EXTRA_CARD_ID, -1L);
        // 누른 순간 중단 알림은 닫는다. 다시 돌리다 또 멈추면 그때 새 중단 알림이 뜬다.
        ImageNotices.clear(app);
        if (cardId <= 0) return;
        // 사진 읽기·엔진 준비는 스레드에서 하고, 진행 상황은 진행 알림(2003)으로 다시 보인다.
        ImageResume.resumeAsync(app, cardId);
    }
}
