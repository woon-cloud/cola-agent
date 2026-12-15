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

        // 설치가 끝났으니(성공/실패 모두) '설치 중' 억제를 푼다.
        // STATUS_PENDING_USER_ACTION은 위에서 이미 return했으므로 여기 오지 않는다.
        context.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                .remove("update_installing_version")
                .remove("update_installing_at").apply();

        if (status == PackageInstaller.STATUS_SUCCESS) {
            db.audit("update_install_success", "");
            // 같은 설치 완료가 여러 번 와도 한 줄 알약 하나로만 남긴다.
            android.content.SharedPreferences prefs =
                    context.getSharedPreferences("owner", Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            if (now - prefs.getLong("last_install_success_notice", 0) > 10 * 60 * 1000L) {
                prefs.edit().putLong("last_install_success_notice", now).apply();
                db.addMessage("system", "업데이트 설치 완료 · 기억과 작업은 그대로예요");
                NotificationHelper.showResult(context, "업데이트 완료", "새 버전 설치가 끝났어요.");
            }
        } else {
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String korean;
            switch (status) {
                case PackageInstaller.STATUS_FAILURE_BLOCKED: korean = "설치가 차단됐어요"; break;
                case PackageInstaller.STATUS_FAILURE_ABORTED: korean = "설치가 취소됐어요"; break;
                case PackageInstaller.STATUS_FAILURE_INVALID: korean = "APK가 올바르지 않아요"; break;
                case PackageInstaller.STATUS_FAILURE_CONFLICT: korean = "기존 앱과 충돌해요"; break;
                case PackageInstaller.STATUS_FAILURE_STORAGE: korean = "저장공간이 부족해요"; break;
                case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: korean = "기기와 맞지 않아요"; break;
                case PackageInstaller.STATUS_FAILURE_TIMEOUT: korean = "설치 시간이 초과됐어요"; break;
                default: korean = "설치를 완료하지 못했어요"; break;
            }
            String detail = korean + (message == null ? " (상태 " + status + ")" : " (" + message + ")");
            db.audit("update_install_failed", detail);
            db.addMessage("system", "업데이트 실패 · " + detail);
            NotificationHelper.showResult(context, "업데이트 실패", detail);
        }
        db.close();
    }
}
