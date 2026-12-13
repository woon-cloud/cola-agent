package kr.personalagent.app;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class AppControlActivity extends Activity {
    private AgentDb db;
    private TextView snapshotView;
    private EditText targetInput;
    private EditText textInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        buildUi();
        refreshSnapshot();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSnapshot();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(18));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("다른 앱 처리");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("실제 앱을 열고 화면을 읽어 클릭·스크롤·입력합니다. 결제·전송·삭제는 승인 후에만 진행합니다.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        LinearLayout apps1 = row();
        apps1.addView(button("네이버 열기", v -> openPackage("com.nhn.android.search")));
        apps1.addView(button("카카오톡 열기", v -> openPackage("com.kakao.talk")));
        apps1.addView(button("유튜브 열기", v -> openPackage("com.google.android.youtube")));
        root.addView(apps1);

        LinearLayout apps2 = row();
        apps2.addView(button("Chrome 열기", v -> openPackage("com.android.chrome")));
        apps2.addView(button("티켓팅 준비", v -> showTicketingGuide()));
        apps2.addView(button("화면 새로고침", v -> refreshSnapshot()));
        root.addView(apps2);

        targetInput = new EditText(this);
        targetInput.setHint("클릭할 글자 예: 예매하기, 다음, 확인");
        root.addView(targetInput);

        LinearLayout actions1 = row();
        actions1.addView(button("글자 클릭", v -> clickTarget()));
        actions1.addView(button("아래로 스크롤", v -> actionResult(AgentAccessibilityService.scroll(true))));
        actions1.addView(button("위로 스크롤", v -> actionResult(AgentAccessibilityService.scroll(false))));
        root.addView(actions1);

        textInput = new EditText(this);
        textInput.setHint("현재 입력칸에 넣을 글자");
        root.addView(textInput);

        LinearLayout actions2 = row();
        actions2.addView(button("글자 입력", v -> actionResult(
                AgentAccessibilityService.setFocusedText(textInput.getText().toString()))));
        actions2.addView(button("뒤로", v -> actionResult(
                AgentAccessibilityService.globalAction(AccessibilityService.GLOBAL_ACTION_BACK))));
        actions2.addView(button("홈", v -> actionResult(
                AgentAccessibilityService.globalAction(AccessibilityService.GLOBAL_ACTION_HOME))));
        root.addView(actions2);

        snapshotView = new TextView(this);
        snapshotView.setTextIsSelectable(true);
        snapshotView.setPadding(0, dp(16), 0, 0);
        root.addView(snapshotView);

        scroll.addView(root);
        setContentView(scroll);
    }

    private void openPackage(String packageName) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, "앱이 설치돼 있지 않거나 열 수 없어요.", Toast.LENGTH_LONG).show();
            return;
        }
        db.audit("app_opened", packageName);
        startActivity(intent);
    }

    private void clickTarget() {
        String target = targetInput.getText().toString().trim();
        if (target.isEmpty()) return;
        if (isSensitiveAction(target)) {
            long approvalId = db.addApproval("다른 앱 행동: " + target,
                    "‘" + target + "’ 클릭은 중요한 행동일 수 있어 승인이 필요합니다.");
            NotificationHelper.showApproval(this, approvalId, "다른 앱 행동", target);
            Toast.makeText(this, "승인 요청을 보냈어요. 승인 전에는 클릭하지 않습니다.", Toast.LENGTH_LONG).show();
            return;
        }
        actionResult(AgentAccessibilityService.clickText(target));
    }

    private boolean isSensitiveAction(String target) {
        String[] words = {"결제", "구매", "예매 완료", "예약 확정", "전송", "보내기", "삭제", "취소 확정", "송금", "이체"};
        for (String word : words) if (target.contains(word)) return true;
        return false;
    }

    private void showTicketingGuide() {
        String guide = "티켓팅 흐름\n\n" +
                "1. 공식 앱·공식 예매처를 엽니다.\n" +
                "2. 공연·경기, 날짜, 좌석, 가격 상한을 미리 정합니다.\n" +
                "3. 오픈 시각에 맞춰 화면을 확인하고 좌석 선택까지 진행합니다.\n" +
                "4. 조건부 사전 승인이 있으면 정한 범위 안에서만 진행합니다.\n" +
                "5. 결제 비밀번호·생체인증·CAPTCHA는 직접 처리합니다.\n" +
                "6. 대기열 우회나 비정상 매크로 방식은 사용하지 않습니다.\n\n" +
                "경쟁이 치열한 티켓은 성공을 보장할 수 없습니다.";
        db.addKnowledge("티켓팅 기본 흐름", "콜라", guide);
        new AlertDialog.Builder(this)
                .setTitle("티켓팅 준비")
                .setMessage(guide)
                .setPositiveButton("승인 조건 기록", (dialog, which) -> {
                    long approvalId = db.addApproval("티켓팅 조건부 승인",
                            "날짜·좌석·가격 상한을 정한 뒤 승인해 주세요.");
                    NotificationHelper.showApproval(this, approvalId, "티켓팅 조건부 승인",
                            "조건을 확인한 뒤 승인해 주세요.");
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void actionResult(boolean success) {
        Toast.makeText(this, success ? "실행했어요." : "실행하지 못했어요. 접근성 서비스와 현재 화면을 확인해 주세요.",
                Toast.LENGTH_SHORT).show();
        refreshSnapshot();
    }

    private void refreshSnapshot() {
        if (snapshotView == null) return;
        snapshotView.setText(AgentAccessibilityService.isRunning()
                ? "현재 화면\n\n" + AgentAccessibilityService.latestSnapshot()
                : "접근성 서비스가 꺼져 있어요. 메인 화면의 ‘권한 설정’에서 ‘콜라 앱 제어’를 켜 주세요.");
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        return row;
    }

    private Button button(String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        button.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
