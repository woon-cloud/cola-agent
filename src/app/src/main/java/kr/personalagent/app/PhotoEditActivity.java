package kr.personalagent.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public final class PhotoEditActivity extends Activity {
    private static final int REQUEST_PICK_PHOTO = 77;

    private ImageView preview;
    private Bitmap current;
    private AgentDb db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(52), dp(18), dp(32));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("사진 수정");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("밝기·대비·채도·흑백·회전·자르기를 휴대폰 안에서 처리합니다.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.WHITE);
        root.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout row1 = row();
        row1.addView(button("사진 선택", v -> pickPhoto()));
        row1.addView(button("밝게", v -> applyColor(1f, 1f, 1f, 18f)));
        row1.addView(button("어둡게", v -> applyColor(1f, 1f, 1f, -18f)));
        root.addView(row1);

        LinearLayout row2 = row();
        row2.addView(button("선명하게", v -> applyColor(1.18f, 1.25f, 1f, 0f)));
        row2.addView(button("흑백", v -> applyColor(1f, 0f, 1f, 0f)));
        row2.addView(button("따뜻하게", v -> applyWarm()));
        root.addView(row2);

        LinearLayout row3 = row();
        row3.addView(button("회전", v -> rotate()));
        row3.addView(button("정사각형", v -> cropSquare()));
        row3.addView(button("저장·공유", v -> saveAndShare()));
        root.addView(row3);

        setContentView(root);
    }

    private void pickPhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(intent, REQUEST_PICK_PHOTO);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_PHOTO || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream input = getContentResolver().openInputStream(data.getData())) {
            Bitmap bitmap = BitmapFactory.decodeStream(input);
            if (bitmap == null) throw new IllegalStateException("사진을 읽을 수 없어요.");
            current = scaleDown(bitmap, 2400);
            preview.setImageBitmap(current);
        } catch (Exception e) {
            Toast.makeText(this, "사진 열기 실패: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Bitmap scaleDown(Bitmap bitmap, int maxSize) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int largest = Math.max(width, height);
        if (largest <= maxSize) return bitmap;
        float ratio = (float) maxSize / largest;
        return Bitmap.createScaledBitmap(bitmap, Math.round(width * ratio), Math.round(height * ratio), true);
    }

    private void applyColor(float contrast, float saturation, float alpha, float brightness) {
        if (!requirePhoto()) return;
        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(saturation);
        float translate = (-0.5f * contrast + 0.5f) * 255f + brightness;
        ColorMatrix contrastMatrix = new ColorMatrix(new float[]{
                contrast, 0, 0, 0, translate,
                0, contrast, 0, 0, translate,
                0, 0, contrast, 0, translate,
                0, 0, 0, alpha, 0
        });
        matrix.postConcat(contrastMatrix);
        current = applyMatrix(matrix);
        preview.setImageBitmap(current);
    }

    private void applyWarm() {
        if (!requirePhoto()) return;
        ColorMatrix matrix = new ColorMatrix(new float[]{
                1.08f, 0, 0, 0, 8,
                0, 1.02f, 0, 0, 2,
                0, 0, 0.92f, 0, -6,
                0, 0, 0, 1, 0
        });
        current = applyMatrix(matrix);
        preview.setImageBitmap(current);
    }

    private Bitmap applyMatrix(ColorMatrix matrix) {
        Bitmap output = Bitmap.createBitmap(current.getWidth(), current.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        canvas.drawBitmap(current, 0, 0, paint);
        return output;
    }

    private void rotate() {
        if (!requirePhoto()) return;
        Matrix matrix = new Matrix();
        matrix.postRotate(90);
        current = Bitmap.createBitmap(current, 0, 0, current.getWidth(), current.getHeight(), matrix, true);
        preview.setImageBitmap(current);
    }

    private void cropSquare() {
        if (!requirePhoto()) return;
        int size = Math.min(current.getWidth(), current.getHeight());
        int x = (current.getWidth() - size) / 2;
        int y = (current.getHeight() - size) / 2;
        current = Bitmap.createBitmap(current, x, y, size, size);
        preview.setImageBitmap(current);
    }

    private void saveAndShare() {
        if (!requirePhoto()) return;
        try {
            String name = "agent-photo-" + System.currentTimeMillis() + ".jpg";
            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/콜라");
                uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException("저장 위치를 만들 수 없어요.");
                try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                    if (output == null || !current.compress(Bitmap.CompressFormat.JPEG, 92, output)) {
                        throw new IllegalStateException("사진 저장에 실패했어요.");
                    }
                }
            } else {
                File file = new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), name);
                try (OutputStream output = new FileOutputStream(file)) {
                    current.compress(Bitmap.CompressFormat.JPEG, 92, output);
                }
                uri = Uri.fromFile(file);
            }
            db.audit("photo_edited", name);
            Intent share = new Intent(Intent.ACTION_SEND)
                    .setType("image/jpeg")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "수정 사진 공유"));
            Toast.makeText(this, "사진을 저장했어요.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "저장 실패: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private boolean requirePhoto() {
        if (current != null) return true;
        Toast.makeText(this, "먼저 사진을 선택해 주세요.", Toast.LENGTH_SHORT).show();
        return false;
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
