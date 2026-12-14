package kr.personalagent.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** 콜라 자기 로그 확인 화면. 개인정보·토큰은 가려서 보여준다. */
public class LogActivity extends Activity {
    private TextView bodyView;
    private AgentDb db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(18, 18, 20));
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("콜라 로그");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("최근 작업 기록이에요. 개인정보와 토큰은 가려서 보여줘요.");
        subtitle.setTextColor(Color.rgb(170, 170, 175));
        subtitle.setTextSize(13);
        root.addView(subtitle);

        Button refresh = new Button(this);
        refresh.setText("새로고침");
        refresh.setOnClickListener(v -> reload());
        root.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        bodyView = new TextView(this);
        bodyView.setTextColor(Color.rgb(230, 230, 235));
        bodyView.setTextSize(13);
        bodyView.setTextIsSelectable(true);
        scroll.addView(bodyView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        UiInsets.apply(root, 16, 16, 16, 16);
        reload();
    }

    private void reload() {
        List<String> lines = db.recentAuditLines(100, "");
        bodyView.setText(lines.isEmpty() ? "최근 로그가 없어요."
                : String.join("\n\n", lines));
    }
}
