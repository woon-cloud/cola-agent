package kr.personalagent.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * 앱 시작·종료 연출.
 * 시작: 자판기에서 콜라 캔이 뽑혀 떨어지고 콜라 아바타가 등장한다.
 * 종료: 콜라 캔이 분리수거 쓰레기통으로 들어간다.
 * 특정 브랜드 로고는 쓰지 않고 코드 드로잉으로만 표현한다.
 * 길이는 1초 안팎이며 탭하면 건너뛴다.
 */
public final class ColaStageView extends View {
    public static final int MODE_INTRO = 0;
    public static final int MODE_EXIT = 1;

    private final int mode;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Bitmap avatar;
    private float progress = 0f;
    private ValueAnimator animator;
    private Runnable onDone;
    private boolean finished = false;

    public ColaStageView(Context context, int mode) {
        super(context);
        this.mode = mode;
        setBackgroundColor(UiTheme.BG);
        Bitmap decoded = null;
        try {
            decoded = BitmapFactory.decodeResource(getResources(), R.drawable.ic_launcher);
        } catch (Throwable ignored) {}
        avatar = decoded;
        setOnClickListener(v -> finish());
    }

    public void start(Runnable onDone) {
        this.onDone = onDone;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(mode == MODE_INTRO ? 1050L : 850L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                finish();
            }
        });
        animator.start();
    }

    public void finish() {
        if (finished) return;
        finished = true;
        if (animator != null) animator.cancel();
        Runnable done = onDone;
        onDone = null;
        if (done != null) done.run();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            finish();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private float segment(float from, float to) {
        return clamp01((progress - from) / (to - from));
    }

    private void roundRect(Canvas canvas, float left, float top, float right, float bottom,
                           float radius, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRoundRect(new RectF(left, top, right, bottom), radius, radius, paint);
    }

    private void strokeRoundRect(Canvas canvas, float left, float top, float right, float bottom,
                                 float radius, int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        canvas.drawRoundRect(new RectF(left, top, right, bottom), radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** 콜라 캔 하나를 그린다. 브랜드 로고 없이 레드 캔 + 크림 물결 + 거품 점. */
    private void drawCan(Canvas canvas, float cx, float cy, float w, float h, float rotation) {
        canvas.save();
        canvas.rotate(rotation, cx, cy);
        float left = cx - w / 2f;
        float top = cy - h / 2f;
        roundRect(canvas, left, top, left + w, top + h, dp(7), UiTheme.ACCENT);
        // 캔 윗면
        roundRect(canvas, left + dp(3), top + dp(2), left + w - dp(3), top + dp(9), dp(4),
                Color.rgb(210, 213, 219));
        // 크림 물결 띠
        paint.setColor(UiTheme.WARM);
        android.graphics.Path wave = new android.graphics.Path();
        wave.moveTo(left, cy + h * 0.08f);
        wave.quadTo(cx - w * 0.25f, cy - h * 0.10f, cx, cy + h * 0.04f);
        wave.quadTo(cx + w * 0.25f, cy + h * 0.18f, left + w, cy);
        wave.lineTo(left + w, cy + h * 0.20f);
        wave.quadTo(cx + w * 0.25f, cy + h * 0.34f, cx, cy + h * 0.20f);
        wave.quadTo(cx - w * 0.25f, cy + h * 0.06f, left, cy + h * 0.24f);
        wave.close();
        canvas.save();
        canvas.clipRect(left, top, left + w, top + h);
        canvas.drawPath(wave, paint);
        // 거품 점
        paint.setColor(Color.argb(200, 255, 255, 255));
        canvas.drawCircle(cx - w * 0.22f, cy - h * 0.22f, dp(3), paint);
        canvas.drawCircle(cx + w * 0.10f, cy - h * 0.30f, dp(2.2f), paint);
        canvas.drawCircle(cx + w * 0.26f, cy - h * 0.16f, dp(2.6f), paint);
        canvas.restore();
        canvas.restore();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        if (mode == MODE_INTRO) drawIntro(canvas, w, h, cx);
        else drawExit(canvas, w, h, cx);
    }

    private void drawIntro(Canvas canvas, float w, float h, float cx) {
        float machineW = Math.min(dp(230), w * 0.62f);
        float machineH = machineW * 1.55f;
        float left = cx - machineW / 2f;
        float top = h * 0.30f - machineH / 2f;
        float appear = segment(0f, 0.25f);
        canvas.save();
        canvas.translate(0, (1f - appear) * dp(24));
        paint.setAlpha((int) (255 * appear));
        // 자판기 본체
        roundRect(canvas, left, top, left + machineW, top + machineH, dp(22), UiTheme.SURFACE_2);
        strokeRoundRect(canvas, left, top, left + machineW, top + machineH, dp(22),
                UiTheme.BORDER, dp(1.2f));
        // 상단 레드 띠
        roundRect(canvas, left + dp(14), top + dp(14), left + machineW - dp(14), top + dp(40),
                dp(12), UiTheme.ACCENT);
        paint.setColor(Color.WHITE);
        paint.setTextSize(dp(15));
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("콜 라", cx, top + dp(33), paint);
        // 유리 진열창
        float glassLeft = left + dp(16);
        float glassTop = top + dp(54);
        float glassRight = left + machineW - dp(64);
        float glassBottom = top + machineH - dp(92);
        roundRect(canvas, glassLeft, glassTop, glassRight, glassBottom, dp(14),
                Color.rgb(18, 20, 26));
        strokeRoundRect(canvas, glassLeft, glassTop, glassRight, glassBottom, dp(14),
                UiTheme.BORDER, dp(1));
        // 진열된 캔들
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                float canCx = glassLeft + (glassRight - glassLeft) * (col + 0.5f) / 3f;
                float canCy = glassTop + (glassBottom - glassTop) * (row + 0.5f) / 3f;
                if (row == 2 && col == 1 && progress > 0.35f) continue; // 뽑힌 자리
                drawCan(canvas, canCx, canCy, dp(24), dp(38), 0f);
            }
        }
        // 오른쪽 버튼 패널
        float panelX = left + machineW - dp(42);
        for (int i = 0; i < 3; i++) {
            paint.setColor(i == 1 && progress > 0.22f ? UiTheme.ACCENT : UiTheme.SURFACE_3);
            canvas.drawCircle(panelX, glassTop + dp(28) + i * dp(34), dp(9), paint);
        }
        roundRect(canvas, panelX - dp(13), glassBottom - dp(34), panelX + dp(13),
                glassBottom - dp(8), dp(7), Color.rgb(18, 20, 26));
        // 배출구
        float slotTop = top + machineH - dp(78);
        roundRect(canvas, left + dp(16), slotTop, left + machineW - dp(16),
                top + machineH - dp(16), dp(14), Color.rgb(14, 15, 19));
        strokeRoundRect(canvas, left + dp(16), slotTop, left + machineW - dp(16),
                top + machineH - dp(16), dp(14), UiTheme.BORDER, dp(1));
        canvas.restore();
        paint.setAlpha(255);

        // 뽑혀 떨어지는 캔: 배출구에서 아래로 떨어져 통통 튄다.
        float drop = segment(0.35f, 0.72f);
        if (drop > 0f) {
            float startY = slotTop + dp(30);
            float endY = top + machineH + dp(52);
            float bounce = drop < 0.75f
                    ? drop * drop
                    : 1f - (float) Math.sin((drop - 0.75f) / 0.25f * Math.PI) * 0.08f;
            float canY = startY + (endY - startY) * Math.min(1f, bounce);
            drawCan(canvas, cx, canY, dp(42), dp(64), (1f - drop) * 14f);
        }

        // 아바타 등장
        float avatarIn = segment(0.62f, 1f);
        if (avatarIn > 0f && avatar != null) {
            float size = dp(76) * (0.7f + 0.3f * avatarIn);
            float avatarCy = top + machineH + dp(118);
            paint.setAlpha((int) (255 * avatarIn));
            RectF dst = new RectF(cx - size / 2f, avatarCy - size / 2f,
                    cx + size / 2f, avatarCy + size / 2f);
            canvas.save();
            android.graphics.Path circle = new android.graphics.Path();
            circle.addCircle(cx, avatarCy, size / 2f, android.graphics.Path.Direction.CW);
            canvas.clipPath(circle);
            canvas.drawBitmap(avatar, null, dst, paint);
            canvas.restore();
            paint.setAlpha(255);
            paint.setColor(UiTheme.TEXT);
            paint.setTextSize(dp(20));
            paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setAlpha((int) (255 * avatarIn));
            canvas.drawText("콜라", cx, avatarCy + size / 2f + dp(30), paint);
            paint.setAlpha(255);
        }
        drawProgress(canvas, w, h);
    }

    private void drawExit(Canvas canvas, float w, float h, float cx) {
        float binW = Math.min(dp(170), w * 0.48f);
        float binH = binW * 1.18f;
        float binLeft = cx - binW / 2f;
        float binTop = h * 0.52f;
        // 분리수거 쓰레기통
        roundRect(canvas, binLeft, binTop, binLeft + binW, binTop + binH, dp(18),
                Color.rgb(38, 64, 52));
        strokeRoundRect(canvas, binLeft, binTop, binLeft + binW, binTop + binH, dp(18),
                Color.rgb(74, 120, 96), dp(1.2f));
        // 투입구
        roundRect(canvas, binLeft + dp(18), binTop + dp(16), binLeft + binW - dp(18),
                binTop + dp(42), dp(12), Color.rgb(16, 26, 21));
        // 재활용 표시
        paint.setColor(Color.rgb(167, 220, 190));
        paint.setTextSize(dp(34));
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("♻", cx, binTop + binH * 0.62f, paint);
        paint.setTextSize(dp(15));
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        canvas.drawText("분리수거", cx, binTop + binH * 0.62f + dp(30), paint);
        paint.setTypeface(android.graphics.Typeface.DEFAULT);

        // 캔이 포물선으로 날아가 투입구로 들어간다.
        float fly = segment(0.05f, 0.78f);
        if (fly < 1f) {
            float startX = cx - w * 0.30f;
            float startY = h * 0.30f;
            float endX = cx;
            float endY = binTop + dp(26);
            float x = startX + (endX - startX) * fly;
            float y = startY + (endY - startY) * fly
                    - (float) Math.sin(fly * Math.PI) * dp(90);
            float scale = 1f - fly * 0.45f;
            drawCan(canvas, x, y, dp(42) * scale, dp(64) * scale, fly * 320f);
        } else {
            // 들어간 뒤 통이 살짝 흔들린다.
            float settle = segment(0.78f, 1f);
            paint.setColor(UiTheme.MUTED);
            paint.setTextSize(dp(15));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setAlpha((int) (255 * settle));
            canvas.drawText("다음에 또 만나요", cx, binTop + binH + dp(38), paint);
            paint.setAlpha(255);
        }
        drawProgress(canvas, w, h);
    }

    private void drawProgress(Canvas canvas, float w, float h) {
        float barW = Math.min(dp(160), w * 0.42f);
        float left = (w - barW) / 2f;
        float top = h - dp(64);
        roundRect(canvas, left, top, left + barW, top + dp(4), dp(2), UiTheme.SURFACE_3);
        roundRect(canvas, left, top, left + barW * progress, top + dp(4), dp(2), UiTheme.ACCENT);
        paint.setColor(UiTheme.FAINT);
        paint.setTextSize(dp(12));
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("탭하면 건너뛰기", w / 2f, top + dp(24), paint);
    }
}
