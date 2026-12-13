package kr.personalagent.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 콜라 디자인 시스템. 어두운 배경에 절제된 콜라 레드 포인트,
 * 표면 색 단계, 16~24dp 라운드, 얇은 테두리로 전 화면을 통일한다.
 */
public final class UiTheme {
    private UiTheme() {}

    public static final int BG = Color.rgb(15, 15, 18);
    public static final int SURFACE = Color.rgb(27, 28, 34);
    public static final int SURFACE_2 = Color.rgb(35, 37, 45);
    public static final int SURFACE_3 = Color.rgb(44, 47, 57);
    public static final int BORDER = Color.rgb(52, 55, 66);
    public static final int TEXT = Color.rgb(244, 242, 239);
    public static final int MUTED = Color.rgb(167, 171, 182);
    public static final int FAINT = Color.rgb(126, 131, 144);
    public static final int ACCENT = Color.rgb(216, 72, 79);       // 절제된 콜라 레드
    public static final int ACCENT_SOFT = Color.rgb(74, 38, 43);
    public static final int WARM = Color.rgb(245, 231, 200);       // 내 말풍선 크림
    public static final int WARM_TEXT = Color.rgb(38, 32, 24);
    public static final int SUCCESS = Color.rgb(126, 200, 160);

    public static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context context, int color, int radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(context, radiusDp));
        return bg;
    }

    public static GradientDrawable card(Context context) {
        GradientDrawable bg = rounded(context, SURFACE, 20);
        bg.setStroke(dp(context, 1), BORDER);
        return bg;
    }

    public static GradientDrawable inputBg(Context context) {
        GradientDrawable bg = rounded(context, SURFACE, 18);
        bg.setStroke(dp(context, 1), BORDER);
        return bg;
    }

    /** 주요 행동 버튼: 콜라 레드 알약형. */
    public static void primary(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(16);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setBackground(rounded(context, ACCENT, 18));
        button.setPadding(dp(context, 16), dp(context, 13), dp(context, 16), dp(context, 13));
        button.setElevation(dp(context, 2));
        button.setStateListAnimator(null);
    }

    /** 보조 버튼: 표면색 카드형 + 얇은 테두리. */
    public static void secondary(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextColor(TEXT);
        button.setTextSize(15);
        GradientDrawable bg = rounded(context, SURFACE_2, 18);
        bg.setStroke(dp(context, 1), BORDER);
        button.setBackground(bg);
        button.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        button.setElevation(0);
        button.setStateListAnimator(null);
    }

    /** 예시·선택 칩: 알약형. */
    public static void chip(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextColor(MUTED);
        button.setTextSize(13);
        GradientDrawable bg = rounded(context, SURFACE, 999);
        bg.setStroke(dp(context, 1), BORDER);
        button.setBackground(bg);
        button.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        button.setElevation(0);
        button.setStateListAnimator(null);
    }

    /** 선택된 칩/버튼: 쨍한 파랑 대신 절제된 레드 소프트 + 체크는 호출 쪽에서 붙인다. */
    public static void selected(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        GradientDrawable bg = rounded(context, ACCENT_SOFT, 999);
        bg.setStroke(dp(context, 1), ACCENT);
        button.setBackground(bg);
        button.setElevation(0);
        button.setStateListAnimator(null);
    }

    public static void input(EditText edit) {
        Context context = edit.getContext();
        edit.setTextColor(TEXT);
        edit.setHintTextColor(FAINT);
        edit.setBackground(inputBg(context));
        edit.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));
    }

    public static void title(TextView view) {
        view.setTextColor(TEXT);
        view.setTextSize(27);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(-0.01f);
    }

    public static void subtitle(TextView view) {
        view.setTextColor(MUTED);
        view.setTextSize(14);
        view.setLineSpacing(0, 1.3f);
    }

    public static void section(TextView view) {
        view.setTextColor(FAINT);
        view.setTextSize(13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(0.04f);
    }

    public static void seekBar(SeekBar bar) {
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE_3));
    }

    /** 미리보기 이미지 모서리를 둥글게 자른다. */
    public static void roundedClip(View view, int radiusDp) {
        final int radius = dp(view.getContext(), radiusDp);
        view.setClipToOutline(true);
        view.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
    }
}
