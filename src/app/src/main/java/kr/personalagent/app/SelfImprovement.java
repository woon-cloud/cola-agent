package kr.personalagent.app;

import android.app.AlarmManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

public final class SelfImprovement {
    private SelfImprovement() {}

    public static List<String> runDailyCheck(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long last = prefs.getLong("last_self_check_at", 0L);
        if (now - last < 20L * 60L * 60L * 1000L) return new ArrayList<>();
        prefs.edit().putLong("last_self_check_at", now).apply();

        List<String> proposals = new ArrayList<>();
        if (!AgentAccessibilityService.isRunning()) {
            proposals.add("다른 앱을 직접 처리하려면 접근성 권한을 켜는 업데이트·설정을 건의합니다.");
        }
        if (!isNotificationListenerEnabled(context)) {
            proposals.add("알림을 읽고 답장하려면 알림 접근 권한을 켜는 것을 건의합니다.");
        }
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power != null && !power.isIgnoringBatteryOptimizations(context.getPackageName())) {
            proposals.add("화면 꺼짐 상태에서도 안정적으로 일하려면 배터리 최적화 제외를 건의합니다.");
        }
        AlarmManager alarm = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarm != null && !alarm.canScheduleExactAlarms()) {
            proposals.add("예약·티켓팅 시각을 정확히 맞추려면 정확한 알람 허용을 건의합니다.");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            proposals.add("다른 앱 위에서 승인·진행 상태를 보여주려면 오버레이 권한을 건의합니다.");
        }
        if (prefs.getString("update_url", "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json").trim().isEmpty()) {
            proposals.add("자체 업그레이드 주소를 설정하면 새 버전을 스스로 확인하고 건의할 수 있습니다.");
        }
        if (!LocalBrain.ready(context)) {
            proposals.add("새 두뇌가 아직 준비 안 됐어요. 설정에서 두뇌를 받아주세요.");
        }
        AgentDb db = new AgentDb(context);
        if (db.recentKnowledge(1).isEmpty()) {
            proposals.add("자주 쓰는 앱·공식 사이트·교육 영상을 학습하면 처리 성공률을 높일 수 있습니다.");
        }
        if (db.listMiniApps().isEmpty()) {
            proposals.add("반복 작업을 미니앱으로 만들면 다음부터 더 빠르고 안정적으로 처리할 수 있습니다.");
        }
        if (!isInstalled(context, "moe.shizuku.privileged.api")) {
            proposals.add("고급 앱 제어가 필요해지면 Shizuku 같은 보조 앱 설치를 검토할 수 있습니다. 대체 경로는 접근성만 사용하는 방식입니다.");
        }

        String existing = prefs.getString("suggestions", "");
        StringBuilder updated = new StringBuilder(existing);
        List<String> added = new ArrayList<>();
        for (String proposal : proposals) {
            String line = "[자동 건의] " + proposal;
            if (!existing.contains(proposal)) {
                if (updated.length() > 0) updated.append("\n");
                updated.append(line);
                added.add(proposal);
            }
        }
        if (!added.isEmpty()) {
            prefs.edit().putString("suggestions", updated.toString()).apply();
            String message = "스스로 점검해서 업데이트를 건의해요.\n- " + String.join("\n- ", added);
            db.addMessage("agent", message);
            db.audit("self_improvement_proposals", String.join(" | ", added));
            NotificationHelper.showResult(context, "에이전트 자동 건의", message);
        }
        return added;
    }

    private static boolean isNotificationListenerEnabled(Context context) {
        String enabled = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (enabled == null) return false;
        ComponentName component = new ComponentName(context, AgentNotificationListener.class);
        return enabled.contains(component.flattenToString()) || enabled.contains(context.getPackageName());
    }

    private static boolean isInstalled(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
