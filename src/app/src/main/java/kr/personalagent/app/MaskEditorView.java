package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * 사진 위에 바꿀 영역(마스크)을 칠하거나 지우는 편집 뷰.
 * 흰색 마스크 영역만 AI가 다시 그리고, 나머지는 원본 픽셀이 그대로 남는다.
 * 화면에는 마스크를 반투명 빨강으로 보여준다.
 */
public final class MaskEditorView extends View {
    private Bitmap photo;
    private Bitmap mask; // 사진과 같은 해상도, 흰색=바꿀 영역
    private Canvas maskCanvas;
    private boolean eraseMode = false;
    /** 기본은 자동 인식만. 직접 칠하기는 고급 옵션에서만 켠다. */
    private boolean editingEnabled = false;
    private boolean userEdited = false;
    private float brushDp = 36f;
    private float lastX = -1f, lastY = -1f;
    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    // 마스크 흰색(255)만 반투명 빨강, 검정(0)은 완전 투명으로 바꾸는 페인트.
    // 마스크는 흰색=255 / 검정=0 이고 둘 다 Alpha=255라서, DST_IN으로는 검정까지
    // 통과해 사진 전체가 빨갛게 덮였다. R 채널을 Alpha로 옮겨 흰 영역만 칠한다.
    private final Paint maskTintPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint brushPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public MaskEditorView(Context context) {
        super(context);
        ColorMatrix tint = new ColorMatrix(new float[] {
                0f, 0f, 0f, 0f, 255f,   // R = 255 고정
                0f, 0f, 0f, 0f, 60f,    // G = 60 고정
                0f, 0f, 0f, 0f, 80f,    // B = 80 고정
                0.47f, 0f, 0f, 0f, 0f   // A = R x 0.47 (흰색 120, 검정 0)
        });
        maskTintPaint.setColorFilter(new ColorMatrixColorFilter(tint));
        brushPaint.setStyle(Paint.Style.STROKE);
        brushPaint.setStrokeCap(Paint.Cap.ROUND);
        brushPaint.setStrokeJoin(Paint.Join.ROUND);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.WHITE);
        ringPaint.setStrokeWidth(2f);
    }

    public void setPhoto(Bitmap bitmap) {
        // 원본에 박힌 검은 띠는 미리보기에서도 잘라 보여준다.
        photo = bitmap == null ? null : ImageEngine.trimBlackBorders(bitmap);
        userEdited = false;
        if (bitmap == null) {
            mask = null;
            maskCanvas = null;
        } else {
            mask = Bitmap.createBitmap(photo.getWidth(), photo.getHeight(),
                    Bitmap.Config.ARGB_8888);
            maskCanvas = new Canvas(mask);
            maskCanvas.drawColor(Color.BLACK);
        }
        requestLayout();
        invalidate();
    }

    public Bitmap photo() { return photo; }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (photo == null || width <= 0) {
            int fallback = (int) (260 * getResources().getDisplayMetrics().density);
            setMeasuredDimension(width, fallback);
            return;
        }
        // 사진 비율대로 높이를 잡아 위아래 빈 띠 없이 보여준다.
        // 상한을 두면 fit-center에서 빈 띠가 생기므로 비율 그대로 쓴다.
        int height = width * photo.getHeight() / Math.max(1, photo.getWidth());
        setMeasuredDimension(width, Math.max(1, height));
    }

    public void setMask(Bitmap newMask) {
        if (photo == null || newMask == null) return;
        mask = Bitmap.createScaledBitmap(newMask, photo.getWidth(), photo.getHeight(), true)
                .copy(Bitmap.Config.ARGB_8888, true);
        maskCanvas = new Canvas(mask);
        userEdited = false;
        invalidate();
    }

    public Bitmap maskBitmap() { return mask; }

    /** 직접 칠하거나 지운 마스크인지. 자동 마스크는 지시 입력 후 다시 계산한다. */
    public boolean userEditedMask() { return userEdited; }

    public void clearMask() {
        if (maskCanvas != null) maskCanvas.drawColor(Color.BLACK);
        userEdited = false;
        invalidate();
    }

    public void setEraseMode(boolean erase) { eraseMode = erase; }
    public void setEditingEnabled(boolean enabled) { editingEnabled = enabled; invalidate(); }
    public boolean editingEnabled() { return editingEnabled; }
    public boolean eraseMode() { return eraseMode; }
    public void setBrushDp(float dp) { brushDp = dp; }

    /** 사진이 화면에 그려지는 영역(fit-center). */
    private RectF photoRect() {
        if (photo == null) return new RectF(0, 0, getWidth(), getHeight());
        float scale = Math.min((float) getWidth() / photo.getWidth(),
                (float) getHeight() / photo.getHeight());
        float w = photo.getWidth() * scale;
        float h = photo.getHeight() * scale;
        float x = (getWidth() - w) / 2f;
        float y = (getHeight() - h) / 2f;
        return new RectF(x, y, x + w, y + h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (photo == null) return;
        RectF rect = photoRect();
        canvas.drawBitmap(photo, null, rect, photoPaint);
        if (mask != null && editingEnabled) {
            // 마스크 흰색 영역만 반투명 빨강으로 겹쳐 보여준다. saveLayer가 필요 없어
            // 편집 중에도 매 프레임 빠르게 그려진다.
            canvas.drawBitmap(mask, null, rect, maskTintPaint);
        }
        if (lastX >= 0) {
            float r = brushRadiusView();
            canvas.drawCircle(lastX, lastY, r, ringPaint);
        }
    }

    private float brushRadiusView() {
        return brushDp * getResources().getDisplayMetrics().density / 2f;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!editingEnabled || photo == null || maskCanvas == null) return false;
        RectF rect = photoRect();
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                lastX = x; lastY = y;
                paintAt(rect, x, y, x, y);
                return true;
            case MotionEvent.ACTION_MOVE:
                paintAt(rect, lastX, lastY, x, y);
                lastX = x; lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                lastX = -1f; lastY = -1f;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void paintAt(RectF rect, float fromX, float fromY, float toX, float toY) {
        userEdited = true;
        float scaleX = photo.getWidth() / rect.width();
        float scaleY = photo.getHeight() / rect.height();
        float fx = (fromX - rect.left) * scaleX;
        float fy = (fromY - rect.top) * scaleY;
        float tx = (toX - rect.left) * scaleX;
        float ty = (toY - rect.top) * scaleY;
        brushPaint.setColor(eraseMode ? Color.BLACK : Color.WHITE);
        brushPaint.setStrokeWidth(brushRadiusView() * 2f * scaleX);
        maskCanvas.drawLine(fx, fy, tx, ty, brushPaint);
        // 점 찍기도 되게 원도 그린다.
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(eraseMode ? Color.BLACK : Color.WHITE);
        maskCanvas.drawCircle(tx, ty, brushRadiusView() * scaleX, dot);
        invalidate();
    }
}
