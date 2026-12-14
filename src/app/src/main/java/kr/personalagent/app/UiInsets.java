package kr.personalagent.app;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ScrollView;

/** 시스템 바(상태바·내비게이션 바)와 겹치지 않게 화면 여백을 통일한다. */
final class UiInsets {
    private UiInsets() {}

    /** 스크롤 화면: 하단 내비게이션 바만큼 여백을 더하고, 내용 끝까지 스크롤되게 한다. */
    static void applyScroll(ScrollView scroll) {
        scroll.setFillViewport(true);
        // 하단 버튼이 내비게이션 바에 가리지 않게 스크롤 영역 자체를 시스템 바 안쪽으로 줄인다.
        scroll.setClipToPadding(true);
        apply(scroll, 0, 0, 0, 0);
    }

    /** 일반 화면: 기본 여백에 시스템 바 높이를 더한다. */
    static void apply(View view, int leftDp, int topDp, int rightDp, int bottomDp) {
        float density = view.getResources().getDisplayMetrics().density;
        int left = Math.round(leftDp * density);
        int top = Math.round(topDp * density);
        int right = Math.round(rightDp * density);
        int bottom = Math.round(bottomDp * density);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            int statusTop;
            int navBottom;
            if (Build.VERSION.SDK_INT >= 30) {
                statusTop = insets.getInsets(WindowInsets.Type.statusBars()).top;
                navBottom = Math.max(
                        insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                        insets.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                statusTop = insets.getSystemWindowInsetTop();
                navBottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left, top + statusTop, right, bottom + navBottom);
            return insets;
        });
        view.requestApplyInsets();
    }
}
