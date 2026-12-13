package kr.personalagent.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 사진 AI 변환 화면. 단순 보정 버튼 없이 AI 변환 중심으로 구성한다. */
public final class PhotoEditActivity extends Activity {
    private static final int REQUEST_PICK_PHOTO = 77;
    private static final int REQUEST_CAMERA = 78;

    private ImageView preview;
    private TextView statusView;
    private TextView strengthLabel;
    private EditText promptView;
    private SeekBar strengthBar;
    private Button convertButton;
    private Bitmap current;
    private String selectedStyle = "anime";
    private volatile boolean busy = false;
    private AgentDb db;
    private Button cancelButton;
    private android.widget.ProgressBar busyBar;
    private final java.util.Map<String, Button> styleButtons = new java.util.HashMap<>();
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile int generationId = 0;
    private volatile int cancelledId = -1;
    private volatile long generationStartMs = 0L;
    private volatile String stepText = "";
    private volatile boolean watchdogShown = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        buildUi();
        String style = getIntent() == null ? null : getIntent().getStringExtra("style");
        if (style != null) selectedStyle = style;
        refreshStyleButtons();
        refreshStatus();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(16, 17, 20));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("사진 AI 변환");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("사진을 고르고 스타일을 누르면 휴대폰 안에서 AI가 바꿔줘요. 사진은 서버로 보내지 않아요.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.rgb(180, 186, 196));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.rgb(32, 34, 40));
        preview.setMinimumHeight(dp(260));
        root.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        LinearLayout pickRow = row();
        pickRow.addView(button("사진 선택", v -> pickPhoto()));
        pickRow.addView(button("촬영하기", v -> takePhoto()));
        root.addView(pickRow);

        TextView styleLabel = label("AI 스타일");
        root.addView(styleLabel);
        LinearLayout styleRow1 = row();
        styleRow1.addView(styleButton("애니메이션풍", "anime"));
        styleRow1.addView(styleButton("일러스트풍", "illustration"));
        root.addView(styleRow1);
        LinearLayout styleRow2 = row();
        styleRow2.addView(styleButton("수채화풍", "watercolor"));
        styleRow2.addView(styleButton("실사 보정", "photo"));
        root.addView(styleRow2);

        promptView = new EditText(this);
        promptView.setHint("추가 설명 (선택, 영어가 더 잘 먹혀요) 예: smiling, cherry blossom background");
        promptView.setTextColor(Color.WHITE);
        promptView.setHintTextColor(Color.rgb(120, 126, 138));
        promptView.setBackgroundColor(Color.rgb(32, 34, 40));
        promptView.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams promptParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        promptParams.setMargins(0, dp(12), 0, 0);
        promptView.setLayoutParams(promptParams);
        root.addView(promptView);

        strengthLabel = label("변환 강도 55% (높을수록 원본에서 멀어져요)");
        root.addView(strengthLabel);
        strengthBar = new SeekBar(this);
        strengthBar.setMax(90);
        strengthBar.setProgress(50);
        strengthBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                strengthLabel.setText("변환 강도 " + (progress + 5) + "% (높을수록 원본에서 멀어져요)");
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        root.addView(strengthBar);

        convertButton = new Button(this);
        convertButton.setText("AI로 변환하기");
        convertButton.setAllCaps(false);
        convertButton.setTextSize(17);
        convertButton.setOnClickListener(v -> convert());
        LinearLayout.LayoutParams convertParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        convertParams.setMargins(0, dp(14), 0, 0);
        convertButton.setLayoutParams(convertParams);
        root.addView(convertButton);

        busyBar = new android.widget.ProgressBar(this);
        busyBar.setIndeterminate(true);
        busyBar.setVisibility(android.view.View.GONE);
        root.addView(busyBar);

        cancelButton = new Button(this);
        cancelButton.setText("변환 취소");
        cancelButton.setAllCaps(false);
        cancelButton.setVisibility(android.view.View.GONE);
        cancelButton.setOnClickListener(v -> cancelGeneration());
        root.addView(cancelButton);

        statusView = new TextView(this);
        statusView.setTextColor(Color.rgb(147, 197, 253));
        statusView.setPadding(0, dp(12), 0, 0);
        root.addView(statusView);

        LinearLayout smallRow = row();
        smallRow.addView(button("회전", v -> rotate()));
        smallRow.addView(button("정사각형", v -> cropSquare()));
        smallRow.addView(button("저장·공유", v -> saveAndShare()));
        root.addView(smallRow);

        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.rgb(190, 196, 208));
        view.setPadding(0, dp(16), 0, dp(4));
        return view;
    }

    private Button styleButton(String text, String style) {
        Button button = button(text, v -> {
            selectedStyle = style;
            refreshStyleButtons();
            statusView.setText(text + " 스타일을 골랐어요. AI로 변환하기를 눌러주세요.");
        });
        styleButtons.put(style, button);
        return button;
    }

    private void refreshStyleButtons() {
        java.util.Map<String, String> labels = new java.util.HashMap<>();
        labels.put("anime", "애니메이션풍");
        labels.put("illustration", "일러스트풍");
        labels.put("watercolor", "수채화풍");
        labels.put("photo", "실사 보정");
        for (java.util.Map.Entry<String, Button> entry : styleButtons.entrySet()) {
            boolean selected = entry.getKey().equals(selectedStyle);
            entry.getValue().setText((selected ? "✓ " : "") + labels.get(entry.getKey()));
            entry.getValue().setBackgroundColor(selected
                    ? Color.rgb(37, 99, 235) : Color.rgb(55, 58, 66));
            entry.getValue().setTextColor(Color.WHITE);
        }
    }

    private void refreshStatus() {
        if (statusView == null) return;
        if (!ImageEngine.ready(this)) {
            statusView.setText("이미지 모델이 아직 없어요. 변환을 누르면 받는 화면으로 안내할게요. (약 651MB, 한 번만 받아요)");
        } else if (current == null) {
            statusView.setText("사진을 선택하거나 촬영해 주세요.");
        } else {
            statusView.setText("준비됐어요. 스타일을 고르고 AI로 변환하기를 눌러주세요.");
        }
    }

    private void pickPhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(intent, REQUEST_PICK_PHOTO);
    }

    private void takePhoto() {
        try {
            startActivityForResult(new Intent(MediaStore.ACTION_IMAGE_CAPTURE), REQUEST_CAMERA);
        } catch (Exception e) {
            Toast.makeText(this, "카메라를 열지 못했어요.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        try {
            Bitmap bitmap = null;
            if (requestCode == REQUEST_PICK_PHOTO && data.getData() != null) {
                bitmap = decodeDownsampled(data.getData());
            } else if (requestCode == REQUEST_CAMERA && data.getExtras() != null) {
                Object extra = data.getExtras().get("data");
                if (extra instanceof Bitmap) bitmap = (Bitmap) extra;
            }
            if (bitmap == null) throw new IllegalStateException("사진을 읽을 수 없어요.");
            current = scaleDown(bitmap, 1600);
            preview.setImageBitmap(current);
            refreshStatus();
        } catch (Exception e) {
            Toast.makeText(this, "사진을 열지 못했어요. 다른 사진으로 다시 시도해 주세요.", Toast.LENGTH_LONG).show();
        }
    }


    /** 큰 사진을 통째로 메모리에 올리지 않고 1600px 이하로 줄여 읽는다. */
    private Bitmap decodeDownsampled(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int sample = 1;
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        while (largest / (sample * 2) >= 1600) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(input, null, options);
        }
    }

    private Bitmap scaleDown(Bitmap bitmap, int maxSize) {
        int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (largest <= maxSize) return bitmap;
        float ratio = (float) maxSize / largest;
        return Bitmap.createScaledBitmap(bitmap,
                Math.round(bitmap.getWidth() * ratio), Math.round(bitmap.getHeight() * ratio), true);
    }

    private void convert() {
        if (busy) return;
        if (ImageEngine.isGenerating()) {
            statusView.setText("이전 변환이 아직 엔진에서 끝나지 않았어요. 잠시 뒤 다시 눌러주세요.");
            return;
        }
        if (!requirePhoto()) return;
        if (!ImageEngine.ready(this)) {
            Toast.makeText(this, "먼저 이미지 모델을 받아주세요.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, ImageAiActivity.class));
            return;
        }
        String extra = promptView.getText().toString().trim();
        String prompt = ImageEngine.stylePrompt(selectedStyle)
                + (extra.isEmpty() ? "" : ", " + extra);
        float strength = (strengthBar.getProgress() + 5) / 100f;
        Bitmap source = current;
        final int id = ++generationId;
        busy = true;
        watchdogShown = false;
        stepText = "";
        generationStartMs = System.currentTimeMillis();
        convertButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        statusView.setText("AI 변환을 시작했어요…");
        startTicker(id);
        new Thread(() -> {
            try {
                Bitmap result = ImageEngine.img2img(this, source, prompt, strength,
                        (step, total) -> stepText = step + "/" + total);
                long seconds = Math.max(1L, (System.currentTimeMillis() - generationStartMs) / 1000L);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (cancelledId == id) {
                        finishGeneration(id, "취소해서 결과를 버렸어요. 다시 변환할 수 있어요.");
                        return;
                    }
                    current = result;
                    preview.setImageBitmap(result);
                    db.audit("photo_ai_converted", selectedStyle);
                    finishGeneration(id, "변환 완성했어요. " + seconds
                            + "초 걸렸어요. 저장·공유로 갤러리에 남길 수 있어요.");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> finishGeneration(id, cancelledId == id
                        ? "취소했어요. 다시 변환할 수 있어요."
                        : "변환하지 못했어요. 강도를 낮추거나 잠시 뒤 다시 눌러주세요."));
            }
        }, "cola-photo-convert").start();
    }

    private void startTicker(int id) {
        ticker.removeCallbacksAndMessages(null);
        ticker.postDelayed(new Runnable() {
            @Override public void run() {
                if (!busy || generationId != id || isFinishing() || isDestroyed()) return;
                long elapsed = (System.currentTimeMillis() - generationStartMs) / 1000L;
                if (elapsed > ImageEngine.GENERATION_TIMEOUT_SECONDS && !watchdogShown) {
                    watchdogShown = true;
                    ImageEngine.cancelGeneration();
                    busy = false;
                    convertButton.setEnabled(true);
                    cancelButton.setVisibility(android.view.View.GONE);
                    busyBar.setVisibility(android.view.View.GONE);
                    statusView.setText("너무 오래 걸려서 중단 요청을 보냈어요. 엔진이 멈추면 다시 변환할 수 있어요. "
                            + "계속 이러면 콜라를 껐다 켜주세요.");
                    return;
                }
                String step = stepText.isEmpty() ? "" : " · " + stepText;
                statusView.setText("AI 변환 중이에요… " + elapsed + "초" + step
                        + "\n처음에는 모델을 불러오느라 조금 걸려요. 화면은 그대로 쓸 수 있어요.");
                ticker.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private void finishGeneration(int id, String message) {
        if (generationId == id) {
            busy = false;
            ticker.removeCallbacksAndMessages(null);
            convertButton.setEnabled(true);
            cancelButton.setVisibility(android.view.View.GONE);
            busyBar.setVisibility(android.view.View.GONE);
        }
        statusView.setText(message);
    }

    private void cancelGeneration() {
        if (!busy) return;
        cancelledId = generationId;
        ImageEngine.cancelGeneration();
        statusView.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
    }

    @Override
    protected void onDestroy() {
        ticker.removeCallbacksAndMessages(null);
        super.onDestroy();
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
        current = Bitmap.createBitmap(current,
                (current.getWidth() - size) / 2, (current.getHeight() - size) / 2, size, size);
        preview.setImageBitmap(current);
    }

    private void saveAndShare() {
        if (!requirePhoto()) return;
        try {
            String name = "cola-photo-" + System.currentTimeMillis() + ".jpg";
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
            db.audit("photo_saved", name);
            Intent share = new Intent(Intent.ACTION_SEND)
                    .setType("image/jpeg")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "사진 공유"));
            Toast.makeText(this, "갤러리 Pictures/콜라에 저장했어요.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.", Toast.LENGTH_LONG).show();
        }
    }

    private boolean requirePhoto() {
        if (current != null) return true;
        Toast.makeText(this, "먼저 사진을 선택하거나 촬영해 주세요.", Toast.LENGTH_SHORT).show();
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
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(3), 0, dp(3), 0);
        button.setLayoutParams(params);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
