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

    // --- 메인 채팅 전용 따뜻한 베이지·크림 팔레트 ---
    // 다른 화면은 기존 다크 테마를 유지하고, 메인 채팅방만 이 팔레트를 쓴다.
    public static final int CHAT_BG = Color.rgb(247, 240, 228);        // 베이지 배경
    public static final int CHAT_SURFACE = Color.rgb(255, 253, 248);   // 크림 카드·상대 말풍선
    public static final int CHAT_SURFACE_2 = Color.rgb(243, 233, 214); // 한 단계 진한 베이지
    public static final int CHAT_BORDER = Color.rgb(227, 213, 190);
    public static final int CHAT_TEXT = Color.rgb(59, 49, 40);         // 따뜻한 먹색
    public static final int CHAT_MUTED = Color.rgb(138, 122, 102);
    public static final int CHAT_FAINT = Color.rgb(179, 162, 138);
    public static final int CHAT_MINE = Color.rgb(246, 220, 170);      // 내 말풍선 앰버 크림
    public static final int CHAT_ACCENT = Color.rgb(201, 79, 79);      // 부드럽게 낮춘 콜라 레드
    public static final int CHAT_ACCENT_SOFT = Color.rgb(250, 232, 218);

    // --- 우편함·설정 화면 보낸사람 색(크림 대비). 하드코딩 대신 여기서만 쓴다 ---
    public static final int PICKLE_TINT = Color.rgb(234, 243, 228);
    public static final int PICKLE_BORDER = Color.rgb(76, 122, 76);
    public static final int CUE_TINT = Color.rgb(226, 240, 240);
    public static final int CUE_BORDER = Color.rgb(62, 124, 134);
    // 클릭이(2026-12-15 합류): 연보라(피클 초록·Cue 청록과 구분)
    public static final int CLICKI_TINT = Color.rgb(238, 231, 250);
    public static final int CLICKI_BORDER = Color.rgb(122, 92, 180);
    public static final int MENTION = Color.rgb(183, 121, 31);
    public static final int COLA_CALL = Color.rgb(217, 164, 65);
    public static final int PICKLE_EDGE = PICKLE_BORDER;
    public static final int CUE_EDGE = CUE_BORDER;
    public static final int CLICKI_EDGE = CLICKI_BORDER;
    public static final int CALLED_EDGE = COLA_CALL;
    public static final int ERROR_INK = Color.rgb(192, 57, 43);
    public static final int FAILED_TEXT = ERROR_INK;
    // 카톡식 프로필 배지(피클·Muse·Cue·클릭이)
    public static final int PICKLE_BADGE = Color.rgb(95, 139, 87);
    public static final int MUSE_BADGE = Color.rgb(122, 104, 166);
    public static final int CUE_BADGE = Color.rgb(79, 134, 153);
    public static final int CLICKI_BADGE = Color.rgb(133, 102, 190);

    // --- 설정 화면 크림 톤(추가) ---
    public static final int SAGE = Color.rgb(124, 154, 122);           // 스위치 ON
    public static final int SAGE_SOFT = Color.rgb(232, 239, 230);
    public static final int SAGE_INK = Color.rgb(76, 107, 78);
    public static final int WARM_RED_SOFT = Color.rgb(251, 231, 226);
    public static final int WARM_RED_INK = Color.rgb(166, 72, 63);
    public static final int SWITCH_OFF = Color.rgb(220, 203, 176);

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

    /** 메인 채팅 카드: 크림 표면 + 베이지 테두리, 큰 라운드. */
    public static GradientDrawable warmCard(Context context) {
        GradientDrawable bg = rounded(context, CHAT_SURFACE, 20);
        bg.setStroke(dp(context, 1), CHAT_BORDER);
        return bg;
    }

    /** 비서 존재감 칩(높이 36dp는 호출 쪽에서 고정). 활성=콜라, 비활성=피클·Muse·Cue·클릭이. */
    public static void presenceChip(Button button, boolean active) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        button.setTextColor(active ? CHAT_ACCENT : CHAT_MUTED);
        GradientDrawable bg = rounded(context, active ? CHAT_ACCENT_SOFT : CHAT_SURFACE, 999);
        bg.setStroke(dp(context, 1), active ? CHAT_ACCENT : CHAT_BORDER);
        button.setBackground(bg);
        button.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setElevation(0);
        button.setStateListAnimator(null);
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
        button.setTextSize(12);
        GradientDrawable bg = rounded(context, SURFACE, 999);
        bg.setStroke(dp(context, 1), BORDER);
        button.setBackground(bg);
        button.setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5));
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

    /** 밝은 톤 보조 버튼(비서 대화 화면 등 크림 배경용). */
    public static void warmSecondary(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextColor(CHAT_TEXT);
        button.setTextSize(15);
        GradientDrawable bg = rounded(context, CHAT_SURFACE, 18);
        bg.setStroke(dp(context, 1), CHAT_BORDER);
        button.setBackground(bg);
        button.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        button.setElevation(0);
        button.setStateListAnimator(null);
    }

    /** 밝은 톤 입력칸. */
    public static void warmInput(EditText edit) {
        Context context = edit.getContext();
        edit.setTextColor(CHAT_TEXT);
        edit.setHintTextColor(CHAT_FAINT);
        GradientDrawable bg = rounded(context, CHAT_SURFACE, 18);
        bg.setStroke(dp(context, 1), CHAT_BORDER);
        edit.setBackground(bg);
        edit.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));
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

    /** 설정 화면 제목(크림 틀). */
    public static void warmTitle(TextView view) {
        view.setTextColor(CHAT_TEXT);
        view.setTextSize(27);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(-0.01f);
    }

    /** 설정 화면 부제(크림 틀). */
    public static void warmSubtitle(TextView view) {
        view.setTextColor(CHAT_MUTED);
        view.setTextSize(14);
        view.setLineSpacing(0, 1.3f);
    }

    /** 설정 화면 섹션 라벨(크림 틀). */
    public static void warmSection(TextView view) {
        view.setTextColor(CHAT_MUTED);
        view.setTextSize(12);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(0.06f);
    }

    /** 설정 화면 카드 바탕: 크림 표면 + 베이지 테두리. */
    public static GradientDrawable warmCardBg(Context context) {
        GradientDrawable bg = rounded(context, CHAT_SURFACE, 20);
        bg.setStroke(dp(context, 1), CHAT_BORDER);
        return bg;
    }

    /** 설정 스위치: 켜짐=세이지, 꺼짐=베이지. 붉은색은 경고에만 쓴다. */
    public static void tintSwitch(android.widget.Switch toggle) {
        Context context = toggle.getContext();
        toggle.setShowText(false);
        toggle.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        toggle.setTrackTintList(new ColorStateList(
                new int[][] { { android.R.attr.state_checked }, {} },
                new int[] { SAGE, SWITCH_OFF }));
        toggle.setMinWidth(dp(context, 42));
        toggle.setMinHeight(dp(context, 30));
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
