package kr.personalagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

public final class InstallReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS = "kr.personalagent.app.INSTALL_STATUS";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        AgentDb db = new AgentDb(context);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm;
            if (Build.VERSION.SDK_INT >= 33) {
                confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            db.audit("update_install_confirmation_required", "");
            db.close();
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
            }
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            db.audit("update_install_success", "");
            db.addMessage("agent", "업데이트 설치가 완료됐어요. 기존 기억과 작업은 그대로 유지됩니다.");
            NotificationHelper.showResult(context, "업데이트 완료", "새 버전 설치가 끝났어요.");
        } else {
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            db.audit("update_install_failed", message == null ? String.valueOf(status) : message);
            NotificationHelper.showResult(context, "업데이트 실패",
                    message == null ? "설치를 완료하지 못했어요." : message);
        }
        db.close();
    }
}
