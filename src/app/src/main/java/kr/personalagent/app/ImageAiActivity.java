package kr.personalagent.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Locale;

public final class ImageAiActivity extends Activity {
    private TextView statusView;
    private ProgressBar progressBar;
    private EditText promptView;
    private ImageView resultView;
    private Button downloadButton;
    private Button generateButton;
    private Button saveButton;
    private Button shareButton;
    private Bitmap lastBitmap;
    private Bitmap inputBitmap;
    private ImageView inputView;
    private TextView strengthLabel;
    private SeekBar strengthBar;
    private String selectedStyle = "anime";
    private static final int REQUEST_PICK_PHOTO = 91;
    private static final int REQUEST_CAMERA = 92;
    private File lastFile;
    private volatile boolean busy = false;
    private ScrollView scrollView;
    private TextView progressText;
    private ProgressBar busyBar;
    private Button cancelButton;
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
        buildUi();
        String initial = getIntent() == null ? null : getIntent().getStringExtra("prompt");
        if (initial != null && !initial.trim().isEmpty()) promptView.setText(initial.trim());
        refreshStatus();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("이미지 AI");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextColor(Color.rgb(220, 224, 232));
        statusView.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusView.setBackgroundColor(Color.rgb(32, 34, 40));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.setMargins(0, dp(12), 0, 0);
        statusView.setLayoutParams(statusParams);
        root.addView(statusView);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.setMargins(0, dp(10), 0, 0);
        progressBar.setLayoutParams(progressParams);
        root.addView(progressBar);

        downloadButton = addButton(root, "이미지 모델 받기 (약 651MB)", v -> downloadModel());

        TextView photoLabel = new TextView(this);
        photoLabel.setText("\n사진을 넣으면 그 사진을 AI로 바꿔줘요. 사진 없이 설명만으로 새로 만들 수도 있어요.");
        photoLabel.setTextColor(Color.rgb(190, 196, 208));
        root.addView(photoLabel);

        inputView = new ImageView(this);
        inputView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        inputView.setBackgroundColor(Color.rgb(32, 34, 40));
        inputView.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        inputParams.setMargins(0, dp(10), 0, 0);
        inputView.setLayoutParams(inputParams);
        root.addView(inputView);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        pickRow.addView(rowButton("사진 선택", v -> pickPhoto()));
        pickRow.addView(rowButton("촬영하기", v -> takePhoto()));
        root.addView(pickRow);

        LinearLayout styleRow = new LinearLayout(this);
        styleRow.setOrientation(LinearLayout.HORIZONTAL);
        styleRow.addView(styleButton("anime", "애니메이션풍"));
        styleRow.addView(styleButton("illustration", "일러스트풍"));
        root.addView(styleRow);
        LinearLayout styleRow2 = new LinearLayout(this);
        styleRow2.setOrientation(LinearLayout.HORIZONTAL);
        styleRow2.addView(styleButton("watercolor", "수채화풍"));
        styleRow2.addView(styleButton("photo", "실사 보정"));
        root.addView(styleRow2);
        refreshStyleButtons();

        strengthLabel = new TextView(this);
        strengthLabel.setText("변환 강도 55% (높을수록 원본에서 멀어져요)");
        strengthLabel.setTextColor(Color.rgb(190, 196, 208));
        strengthLabel.setPadding(0, dp(14), 0, dp(4));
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

        TextView promptLabel = new TextView(this);
        promptLabel.setText("\n만들 그림을 적어주세요. 영어로 적으면 더 잘 알아들어요.\n예: a cute cat sitting by a window, soft light");
        promptLabel.setTextColor(Color.rgb(190, 196, 208));
        root.addView(promptLabel);

        promptView = new EditText(this);
        promptView.setHint("그림 설명");
        promptView.setTextColor(Color.WHITE);
        promptView.setHintTextColor(Color.rgb(120, 126, 138));
        promptView.setBackgroundColor(Color.rgb(32, 34, 40));
        promptView.setPadding(dp(12), dp(12), dp(12), dp(12));
        promptView.setMinLines(2);
        root.addView(promptView);

        generateButton = addButton(root, "그림 만들기 / 사진 AI 변환", v -> generate());

        progressText = new TextView(this);
        progressText.setTextColor(Color.rgb(147, 197, 253));
        progressText.setTextSize(15);
        progressText.setPadding(0, dp(12), 0, 0);
        progressText.setVisibility(android.view.View.GONE);
        root.addView(progressText);

        busyBar = new ProgressBar(this);
        busyBar.setIndeterminate(true);
        busyBar.setVisibility(android.view.View.GONE);
        root.addView(busyBar);

        cancelButton = addButton(root, "변환 취소", v -> cancelGeneration());
        cancelButton.setVisibility(android.view.View.GONE);

        resultView = new ImageView(this);
        resultView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        resultView.setBackgroundColor(Color.rgb(32, 34, 40));
        resultView.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        imageParams.setMargins(0, dp(14), 0, 0);
        resultView.setLayoutParams(imageParams);
        root.addView(resultView);

        saveButton = addButton(root, "갤러리에 저장", v -> saveToGallery());
        shareButton = addButton(root, "공유하기", v -> share());
        saveButton.setVisibility(android.view.View.GONE);
        shareButton.setVisibility(android.view.View.GONE);

        addButton(root, "사진 수정 열기", v ->
                startActivity(new Intent(this, PhotoEditActivity.class)));
        addButton(root, "보조 앱 전체 보기", v ->
                startActivity(new Intent(this, HelperAppsActivity.class)));

        TextView note = new TextView(this);
        note.setText("\n엔진은 콜라 안에 들어 있어요(stable-diffusion.cpp). 모델은 APK에 넣지 않고 여기서 한 번만 받아요. "
                + "그림은 휴대폰 안에서만 만들어지고 서버로 보내지 않아요.\n"
                + "사진을 넣고 스타일을 고르면 그 사진을 AI로 바꿔줘요.");
        note.setTextColor(Color.rgb(156, 163, 175));
        root.addView(note);

        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void refreshStatus() {
        boolean ready = ImageEngine.ready(this);
        long have = ImageEngine.downloadedBytes(this);
        StatFs stat = new StatFs(getFilesDir().getAbsolutePath());
        long freeGb = stat.getAvailableBytes() / (1024L * 1024L * 1024L);
        String text = "모델: " + ImageEngine.MODEL_NAME + "\n"
                + "상태: " + (ready ? "준비됨. 바로 그림을 만들 수 있어요."
                        : have > 0 ? "받는 중이거나 끊겼어요. " + mb(have) + " / " + mb(ImageEngine.MODEL_BYTES)
                        : "아직 안 받았어요. 약 651MB예요.") + "\n"
                + "연결: " + NetworkStatus.label(this) + "\n"
                + "남은 저장공간: 약 " + freeGb + "GB\n"
                + "휴대폰 칩: " + Build.SOC_MODEL;
        statusView.setText(text);
        downloadButton.setText(ready ? "모델 다시 받기" : have > 0 ? "모델 이어받기" : "이미지 모델 받기 (약 651MB)");
        generateButton.setEnabled(ready && !busy);
    }

    private String mb(long bytes) {
        return String.format(Locale.KOREA, "%.0fMB", bytes / 1048576.0);
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText(text));
    }

    private void downloadModel() {
        if (busy) return;
        busy = true;
        downloadButton.setEnabled(false);
        progressBar.setVisibility(android.view.View.VISIBLE);
        progressBar.setProgress(0);
        String via = NetworkStatus.viaLabel(this);
        setStatus("모델을 " + via + " 받는 중이에요…");
        new Thread(() -> {
            try {
                ImageEngine.download(this, (done, total, eta) -> runOnUiThread(() -> {
                    progressBar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
                    String etaText = eta > 0 ? " · 약 " + eta + "초 남음" : "";
                    statusView.setText("모델 받는 중 (" + NetworkStatus.shortLabel(this) + ")\n"
                            + mb(done) + " / " + mb(total) + etaText);
                }));
                runOnUiThread(() -> {
                    progressBar.setVisibility(android.view.View.GONE);
                    Toast.makeText(this, "이미지 모델 준비됐어요.", Toast.LENGTH_LONG).show();
                    refreshStatus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressBar.setVisibility(android.view.View.GONE);
                    statusView.setText("모델 받기가 끊겼어요. 다시 누르면 이어받아요.\n연결: "
                            + NetworkStatus.label(this));
                    refreshStatus();
                });
            } finally {
                busy = false;
                runOnUiThread(() -> downloadButton.setEnabled(true));
            }
        }).start();
    }

    private void generate() {
        if (busy) return;
        if (ImageEngine.isGenerating()) {
            showProgress("이전 변환이 아직 엔진에서 끝나지 않았어요. 잠시 뒤 다시 눌러주세요.");
            return;
        }
        String prompt = promptView.getText().toString().trim();
        boolean hasPhoto = inputBitmap != null;
        if (hasPhoto) {
            prompt = ImageEngine.stylePrompt(selectedStyle)
                    + (prompt.isEmpty() ? "" : ", " + prompt);
        } else if (prompt.isEmpty()) {
            // 설명이 비어 있어도 먹통처럼 보이지 않게 기본 설명으로 진행한다.
            prompt = ImageEngine.stylePrompt(selectedStyle) + ", a beautiful scene, soft light";
            Toast.makeText(this, "설명이 비어 있어 기본 설명으로 만들게요.", Toast.LENGTH_SHORT).show();
        }
        if (!ImageEngine.ready(this)) {
            showProgress("먼저 이미지 모델을 받아주세요. 위쪽 받기 버튼을 눌러주세요.");
            Toast.makeText(this, "먼저 이미지 모델을 받아주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        final String finalPrompt = prompt;
        final Bitmap source = inputBitmap;
        final float strength = (strengthBar.getProgress() + 5) / 100f;
        final int id = ++generationId;
        busy = true;
        watchdogShown = false;
        stepText = "";
        generationStartMs = System.currentTimeMillis();
        generateButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        showProgress(hasPhoto ? "사진 AI 변환을 시작했어요…" : "그림 만들기를 시작했어요…");
        scrollView.post(() -> scrollView.fullScroll(android.view.View.FOCUS_DOWN));
        startTicker(id);
        new Thread(() -> {
            try {
                Bitmap bitmap = source != null
                        ? ImageEngine.img2img(this, source, finalPrompt, strength,
                                (step, total) -> stepText = step + "/" + total)
                        : ImageEngine.generate(this, finalPrompt,
                                (step, total) -> stepText = step + "/" + total);
                long seconds = Math.max(1L, (System.currentTimeMillis() - generationStartMs) / 1000L);
                if (cancelledId == id) {
                    runOnUiThread(() -> finishGeneration(id,
                            "취소해서 결과를 버렸어요. 다시 만들 수 있어요."));
                    return;
                }
                lastBitmap = bitmap;
                lastFile = saveTemp(bitmap);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    resultView.setImageBitmap(bitmap);
                    resultView.setVisibility(android.view.View.VISIBLE);
                    saveButton.setVisibility(android.view.View.VISIBLE);
                    shareButton.setVisibility(android.view.View.VISIBLE);
                    finishGeneration(id, "완성했어요. " + seconds + "초 걸렸어요. 아래에서 저장하거나 공유할 수 있어요.");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> finishGeneration(id, cancelledId == id
                        ? "취소했어요. 다시 만들 수 있어요."
                        : "만들지 못했어요. 강도를 낮추거나 잠시 뒤 다시 눌러주세요. 계속 안 되면 모델을 다시 받아주세요."));
            }
        }, "cola-image-generate").start();
    }

    private void showProgress(String text) {
        if (progressText == null) return;
        progressText.setText(text);
        progressText.setVisibility(android.view.View.VISIBLE);
        setStatus(text);
    }

    private void startTicker(int id) {
        ticker.removeCallbacksAndMessages(null);
        ticker.postDelayed(new Runnable() {
            @Override public void run() {
                if (!busy || generationId != id || isFinishing() || isDestroyed()) return;
                long elapsed = (System.currentTimeMillis() - generationStartMs) / 1000L;
                String step = stepText.isEmpty() ? "" : " · " + stepText;
                if (elapsed > ImageEngine.GENERATION_TIMEOUT_SECONDS && !watchdogShown) {
                    watchdogShown = true;
                    ImageEngine.cancelGeneration();
                    busy = false;
                    generateButton.setEnabled(true);
                    cancelButton.setVisibility(android.view.View.GONE);
                    busyBar.setVisibility(android.view.View.GONE);
                    showProgress("너무 오래 걸려서 중단 요청을 보냈어요. 엔진이 멈추면 다시 만들 수 있어요. "
                            + "계속 이러면 콜라를 껐다 켜주세요.");
                    return;
                }
                progressText.setText("변환 중이에요… " + elapsed + "초" + step
                        + "\n처음에는 모델을 불러오느라 조금 걸려요. 화면은 그대로 쓸 수 있어요.");
                progressText.setVisibility(android.view.View.VISIBLE);
                ticker.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private void finishGeneration(int id, String message) {
        if (generationId == id) {
            busy = false;
            ticker.removeCallbacksAndMessages(null);
            generateButton.setEnabled(ImageEngine.ready(this));
            cancelButton.setVisibility(android.view.View.GONE);
            busyBar.setVisibility(android.view.View.GONE);
        }
        showProgress(message);
    }

    private void cancelGeneration() {
        if (!busy) return;
        cancelledId = generationId;
        ImageEngine.cancelGeneration();
        progressText.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
        progressText.setVisibility(android.view.View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        ticker.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private File saveTemp(Bitmap bitmap) throws Exception {
        File dir = new File(getCacheDir(), "generated");
        if (!dir.exists()) dir.mkdirs();
        File file = new File(dir, "cola-image-" + System.currentTimeMillis() + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        return file;
    }

    private void saveToGallery() {
        if (lastBitmap == null) return;
        new Thread(() -> {
            boolean ok = false;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME,
                        "cola-" + System.currentTimeMillis() + ".png");
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/Cola");
                Uri uri = getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        ok = out != null && lastBitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                }
            } catch (Exception ignored) {
                ok = false;
            }
            boolean result = ok;
            runOnUiThread(() -> Toast.makeText(this,
                    result ? "갤러리 Pictures/Cola에 저장했어요." : "저장하지 못했어요.",
                    Toast.LENGTH_LONG).show());
        }).start();
    }

    private void share() {
        if (lastFile == null || !lastFile.exists()) return;
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", lastFile);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/png");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "그림 공유"));
        } catch (Exception e) {
            Toast.makeText(this, "공유하지 못했어요.", Toast.LENGTH_SHORT).show();
        }
    }


    private Button rowButton(String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(3), dp(8), dp(3), 0);
        button.setLayoutParams(params);
        return button;
    }

    private Button styleButton(String style, String label) {
        Button button = rowButton(label, v -> selectStyle(style, label));
        styleButtons.put(style, button);
        return button;
    }

    private void selectStyle(String style, String label) {
        selectedStyle = style;
        refreshStyleButtons();
        setStatus(label + " 스타일을 골랐어요. 사진을 넣고 변환해 보세요.");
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
            int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
            if (largest > 1600) {
                float ratio = 1600f / largest;
                bitmap = Bitmap.createScaledBitmap(bitmap,
                        Math.round(bitmap.getWidth() * ratio),
                        Math.round(bitmap.getHeight() * ratio), true);
            }
            inputBitmap = bitmap;
            inputView.setImageBitmap(bitmap);
            inputView.setVisibility(android.view.View.VISIBLE);
            setStatus("사진을 넣었어요. 스타일과 강도를 고르고 변환해 보세요.");
        } catch (Exception e) {
            Toast.makeText(this, "사진을 열지 못했어요. 다른 사진으로 다시 시도해 주세요.", Toast.LENGTH_LONG).show();
        }
    }


    /** 큰 사진을 통째로 메모리에 올리지 않고 1600px 이하로 줄여 읽는다. */
    private Bitmap decodeDownsampled(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int sample = 1;
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        while (largest / (sample * 2) >= 1600) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(input, null, options);
        }
    }

    private Button addButton(LinearLayout root, String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(10), 0, 0);
        button.setLayoutParams(params);
        root.addView(button);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
