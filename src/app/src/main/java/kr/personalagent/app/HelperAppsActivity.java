package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class HelperAppsActivity extends Activity {
    private static final class HelperApp {
        final String name;
        final String purpose;
        final String packageName;
        final String fallback;
        final String caution;

        HelperApp(String name, String purpose, String packageName, String fallback, String caution) {
            this.name = name;
            this.purpose = purpose;
            this.packageName = packageName;
            this.fallback = fallback;
            this.caution = caution;
        }
    }

    private final List<HelperApp> helpers = new ArrayList<>();
    private AgentDb db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        loadCatalog();
        buildUi();
    }

    private void loadCatalog() {
        helpers.add(new HelperApp(
                "Local Dream", "무료 온디바이스 이미지 AI (사진 AI화·그림 생성)",
                "io.github.xororz.localdream",
                "SDAI 또는 내장 색감 보정",
                "모델 다운로드가 수 GB입니다. Wi-Fi에서 받으세요."));
        helpers.add(new HelperApp(
                "Shizuku", "루팅 없이 ADB 수준의 고급 앱 제어",
                "moe.shizuku.privileged.api",
                "접근성 서비스만 사용하거나 무선 디버깅으로 다시 연결",
                "권한이 강하므로 꼭 필요할 때만 켜세요."));
        helpers.add(new HelperApp(
                "Termux", "휴대폰 안 로컬 도구·스크립트 실행",
                "com.termux",
                "미니앱과 내장 도구로 대체",
                "명령 실행 권한이 강하므로 에이전트 실행 기록을 확인하세요."));
        helpers.add(new HelperApp(
                "Tasker", "센서·상태 기반 자동화 보완",
                "net.dinglisch.android.taskerm",
                "Automate, MacroDroid 또는 내장 스케줄러",
                "유료일 수 있고 설정이 복잡합니다."));
        helpers.add(new HelperApp(
                "Automate", "흐름도 방식 자동화 보완",
                "com.llamalab.automate",
                "Tasker, MacroDroid 또는 내장 스케줄러",
                "접근성 권한 범위를 확인하세요."));
        helpers.add(new HelperApp(
                "MacroDroid", "간단한 조건 자동화 보완",
                "com.arlosoft.macrodroid",
                "Automate, Tasker 또는 내장 스케줄러",
                "무료 범위와 광고 정책을 확인하세요."));
        helpers.add(new HelperApp(
                "LocalSend", "같은 네트워크에서 파일·미니앱 공유",
                "org.localsend.localsend_app",
                "Android 공유 메뉴, Syncthing, USB",
                "공유할 파일에 개인 데이터가 없는지 확인하세요."));
        helpers.add(new HelperApp(
                "Syncthing-Fork", "기기 간 폴더 동기화",
                "com.github.catfriend1.syncthingandroid",
                "LocalSend, 공유 메뉴, USB",
                "동기화 폴더 범위를 좁게 정하세요."));
        helpers.add(new HelperApp(
                "MLC Chat", "오픈 로컬 모델 실행 실험",
                "ai.mlc.mlcchat",
                "내장 로컬 모델 런타임 또는 Gemini Nano 포그라운드 사용",
                "모델 파일 용량과 발열을 확인하세요."));
        helpers.add(new HelperApp(
                "Firefox", "Chrome·삼성 인터넷이 막힐 때 대체 브라우저",
                "org.mozilla.firefox",
                "Chrome, 삼성 인터넷 또는 실제 서비스 앱",
                "로그인 정보는 브라우저마다 따로 관리됩니다."));
        helpers.add(new HelperApp(
                "Chrome", "웹 작업용 기본 브라우저",
                "com.android.chrome",
                "삼성 인터넷, Firefox 또는 실제 서비스 앱",
                "네이버·카카오톡은 실제 앱 사용을 우선합니다."));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(52), dp(18), dp(32));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("보조 앱");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("더 좋은 방법이 있을 때만 제안합니다. 앱이 망하면 대체 경로도 함께 안내합니다.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        List<String> labels = new ArrayList<>();
        for (HelperApp helper : helpers) {
            labels.add(helper.name + (isInstalled(helper.packageName) ? " · 설치됨" : " · 미설치") +
                    "\n" + helper.purpose + "\n대체: " + helper.fallback);
        }

        ListView list = new ListView(this);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
        list.setOnItemClickListener((parent, view, position, id) -> showHelper(helpers.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void showHelper(HelperApp helper) {
        boolean installed = isInstalled(helper.packageName);
        String message = helper.purpose + "\n\n상태: " + (installed ? "설치됨" : "미설치") +
                "\n대체 경로: " + helper.fallback +
                "\n주의: " + helper.caution;
        new AlertDialog.Builder(this)
                .setTitle(helper.name)
                .setMessage(message)
                .setPositiveButton(installed ? "열기" : "설치 화면 열기", (dialog, which) -> {
                    db.audit(installed ? "helper_app_opened" : "helper_app_install_requested", helper.name);
                    if (installed) openApp(helper.packageName);
                    else openStore(helper.packageName);
                })
                .setNeutralButton("대체 앱 기록", (dialog, which) -> {
                    db.addMessage("agent", helper.name + "이(가) 작동하지 않으면 대체 경로는 " +
                            helper.fallback + "입니다.");
                    Toast.makeText(this, "대체 경로를 대화에 기록했어요.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private boolean isInstalled(String packageName) {
        try {
            getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openApp(String packageName) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, "앱을 열 수 없어요. 대체 경로를 확인해 주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        startActivity(intent);
    }

    private void openStore(String packageName) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + packageName)));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + packageName)));
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
