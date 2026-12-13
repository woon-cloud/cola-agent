package kr.personalagent.app;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ApprovalReceiver extends BroadcastReceiver {
    public static final String ACTION_APPROVE = "kr.personalagent.app.APPROVE";
    public static final String ACTION_REJECT = "kr.personalagent.app.REJECT";
    public static final String EXTRA_APPROVAL_ID = "approval_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        long approvalId = intent.getLongExtra(EXTRA_APPROVAL_ID, -1);
        boolean approved = ACTION_APPROVE.equals(intent.getAction());
        if (approvalId > 0) {
            AgentDb db = new AgentDb(context);
            db.decideApproval(approvalId, approved);
            db.addMessage("agent", approved
                    ? "승인했어요. 승인된 범위 안에서만 실행할게요."
                    : "거절했어요. 해당 행동은 실행하지 않을게요.");
            db.close();
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(3000 + (int) approvalId);
        NotificationHelper.showResult(
                context,
                approved ? "승인 완료" : "거절 완료",
                approved ? "승인된 행동을 이어서 처리할 수 있어요." : "행동을 취소했어요.");
    }
}
