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
    private Button copyDiagButton;
    private Bitmap lastBitmap;
    private Bitmap inputBitmap;
    private MaskEditorView inputView;
    private LinearLayout editModeRow;
    private boolean serverMode = false;
    private Button phoneModeButton;
    private Button serverModeButton;
    private TextView strengthLabel;
    private SeekBar strengthBar;
    private TextView instructionLabel;
    private TextView englishPromptView;
    private Button removePhotoButton;
    private LinearLayout strengthSection;
    private boolean keepFace = true;
    private final java.util.List<Button> faceButtons = new java.util.ArrayList<>();
    private static final int REQUEST_PICK_PHOTO = 91;
    private static final int REQUEST_CAMERA = 92;
    private static final int REQUEST_PICK_EXAMPLE = 93;
    private Bitmap exampleBitmap;
    private ImageView examplePreview;
    private TextView exampleStatus;
    private File lastFile;
    private volatile boolean busy = false;
    private ScrollView scrollView;
    private TextView progressText;
    private ProgressBar busyBar;
    private Button cancelButton;
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile int generationId = 0;
    private volatile int cancelledId = -1;
    private volatile long generationStartMs = 0L;
    private volatile String stepText = "";
    private volatile String currentGenerationId = "";
    /** v0.10.28(103): 화면이 보고 있는 이미지 작업(레지스트리). 화면을 나가도 계속 된다. */
    private ImageJobs.Job job;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        String initial = getIntent() == null ? null : getIntent().getStringExtra("prompt");
        if (initial != null && !initial.trim().isEmpty()) promptView.setText(initial.trim());
        refreshModeUi();
        refreshStatus();
        String crashNotice = ImageEngine.checkPreviousCrash(this);
        if (crashNotice != null) showProgress(crashNotice);
        // v0.10.28(103): 돌고 있는 작업이나 방금 끝난 결과를 화면에 복원한다.
        resumeJob();
        // 사진 화면 진입 시 이미지 모델을 미리 열어 생성 시작 로드를 줄인다.
        ImageEngine.preloadAsync(this);
    }

    /** 화면을 나갔다 다시 들어와도 진행 n/12·취소·결과가 그대로 보이게 복원한다. */
    private void resumeJob() {
        ImageJobs.Job active = ImageJobs.runningFor(ImageJobs.KIND_IMAGE);
        if (active != null) {
            job = active;
            if (inputBitmap == null) {
                Bitmap source = ImageJobs.loadBitmap(active.sourcePath, 1600);
                if (source != null) {
                    inputBitmap = source;
                    inputView.setPhoto(source);
                }
            }
            bindRunning();
            showProgress("돌고 있는 이미지 작업이에요. 진행 상황은 아래에 표시돼요.");
            return;
        }
        ImageJobs.Job last = ImageJobs.lastFor(this, ImageJobs.KIND_IMAGE);
        if (last == null || last.endedAt <= 0L) return;
        if (ImageJobs.STATUS_DONE.equals(last.status) && lastBitmap == null) {
            Bitmap result = ImageJobs.loadBitmap(last.resultPath, 1600);
            if (result != null) {
                lastBitmap = result;
                lastFile = new java.io.File(last.resultPath);
                showResult(result);
                resultView.setVisibility(android.view.View.VISIBLE);
                saveButton.setVisibility(android.view.View.VISIBLE);
                shareButton.setVisibility(android.view.View.VISIBLE);
                showProgress("지난 이미지 작업 결과예요.\n" + last.message);
                return;
            }
        }
        if (!ImageJobs.STATUS_DONE.equals(last.status)) {
            showProgress(last.message);
        }
    }

    // 111(피클): shortLine 400자 자르기가 진단 뒷부분을 먹었다. 결과·오류
    // 카드는 자르지 않는다.

    private void bindRunning() {
        busy = true;
        generateButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        startTicker(0);
    }

    /** 127: 이미지 AI 화면을 다크 카드 단위로 묶는다. */
    private LinearLayout sectionCard(LinearLayout root, String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(UiTheme.card(this));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(14), 0, 0);
        card.setLayoutParams(params);
        TextView head = new TextView(this);
        head.setText(title);
        head.setTextColor(UiTheme.TEXT);
        head.setTextSize(16);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(0, 0, 0, dp(8));
        card.addView(head);
        root.addView(card);
        return card;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(40));
        root.setBackgroundColor(UiTheme.BG);

        TextView title = new TextView(this);
        title.setText("이미지 AI");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextColor(UiTheme.TEXT);
        statusView.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusView.setBackground(UiTheme.card(this)); statusView.setLineSpacing(0, 1.25f);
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

        downloadButton = addButton(root, "이미지 모델 받기", v -> downloadModel());

        LinearLayout promptCard = sectionCard(root, "말로 지시하기");
        instructionLabel = new TextView(this);
        instructionLabel.setTextColor(Color.WHITE);
        instructionLabel.setTextSize(18);
        instructionLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        instructionLabel.setPadding(0, 0, 0, dp(6));
        promptCard.addView(instructionLabel);

        promptView = new EditText(this);
        promptView.setTextColor(Color.WHITE);
        promptView.setTextSize(17);
        promptView.setHintTextColor(UiTheme.FAINT);
        UiTheme.input(promptView);
        promptView.setPadding(dp(14), dp(14), dp(14), dp(14));
        promptView.setMinLines(3);
        promptView.setGravity(android.view.Gravity.TOP);
        promptCard.addView(promptView);

        englishPromptView = new TextView(this);
        englishPromptView.setTextColor(UiTheme.FAINT);
        englishPromptView.setTextSize(12);
        englishPromptView.setPadding(0, dp(6), 0, 0);
        englishPromptView.setVisibility(android.view.View.GONE);
        promptCard.addView(englishPromptView);

        // 113: 참고 옷 사진칸. PhotoEditActivity에만 있어 이 화면에선 안 보였다.
        // 지시 입력칸 바로 아래에 바로 보이게 표시한다. 사진은 폰 안에만 보관한다.
        LinearLayout photoCard = sectionCard(root, "사진 (선택)");
        TextView exampleLabel = new TextView(this);
        exampleLabel.setText("참고 옷 사진 (선택)");
        exampleLabel.setTextColor(Color.WHITE);
        exampleLabel.setTextSize(15);
        exampleLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        exampleLabel.setPadding(0, dp(4), 0, dp(4));
        photoCard.addView(exampleLabel);
        examplePreview = new ImageView(this);
        examplePreview.setAdjustViewBounds(true);
        examplePreview.setMaxHeight(dp(160));
        examplePreview.setVisibility(android.view.View.GONE);
        photoCard.addView(examplePreview);
        exampleStatus = new TextView(this);
        exampleStatus.setTextColor(UiTheme.FAINT);
        exampleStatus.setTextSize(12);
        exampleStatus.setText("첨부하면 참고 옷의 색을 참고해 비슷한 색으로 바꿔요. 참고 사진은 폰 안에만 두고 밖으로 올리지 않아요.");
        photoCard.addView(exampleStatus);
        LinearLayout exampleRow = new LinearLayout(this);
        exampleRow.setOrientation(LinearLayout.HORIZONTAL);
        exampleRow.addView(rowButton("참고 옷 사진 첨부", v -> pickExample()));
        exampleRow.addView(rowButton("참고 지우기", v -> clearExample()));
        photoCard.addView(exampleRow);
        restoreExample();

        TextView photoLabel = new TextView(this);
        photoLabel.setText("실제 사진을 넣으면 얼굴·옷 영역을 자동으로 인식해 수정해요. 사진 없이 그림만 그릴 수도 있어요.");
        photoLabel.setPadding(0, dp(12), 0, 0);
        photoLabel.setTextColor(UiTheme.MUTED);
        photoCard.addView(photoLabel);

        inputView = new MaskEditorView(this);
        inputView.setBackground(UiTheme.card(this)); UiTheme.roundedClip(inputView, 20);
        inputView.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.setMargins(0, dp(10), 0, 0);
        inputView.setLayoutParams(inputParams);
        photoCard.addView(inputView);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        pickRow.addView(rowButton("사진 선택", v -> pickPhoto()));
        pickRow.addView(rowButton("촬영하기", v -> takePhoto()));
        removePhotoButton = rowButton("사진 빼기", v -> removePhoto());
        removePhotoButton.setVisibility(android.view.View.GONE);
        pickRow.addView(removePhotoButton);
        photoCard.addView(pickRow);



        LinearLayout optionCard = sectionCard(root, "수정 옵션");
        editModeRow = new LinearLayout(this);
        editModeRow.setOrientation(LinearLayout.HORIZONTAL);
        phoneModeButton = rowButton("폰에서 수정 (무료)", v -> setServerMode(false));
        // 유료 서버 편집은 사용자가 안 한다고 해 기본 화면에서 숨긴다.
        serverModeButton = rowButton("서버 편집 (유료·숨김)", v -> setServerMode(true));
        serverModeButton.setVisibility(android.view.View.GONE);
        editModeRow.addView(phoneModeButton);
        editModeRow.setVisibility(android.view.View.GONE);
        optionCard.addView(editModeRow);

        strengthSection = new LinearLayout(this);
        strengthSection.setOrientation(LinearLayout.VERTICAL);
        strengthLabel = new TextView(this);
        strengthLabel.setTextColor(UiTheme.MUTED);
        strengthLabel.setPadding(0, dp(14), 0, dp(4));
        strengthSection.addView(strengthLabel);
        strengthBar = new SeekBar(this);
        strengthBar.setMax(100);
        strengthBar.setProgress(95); // 기본 강도 95%: 75%에서는 원본 옷으로 복원됐다
        strengthBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                refreshStrengthLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        strengthSection.addView(strengthBar);
        optionCard.addView(strengthSection);
        refreshStrengthLabel();


        // 113: 옷 스타일 선택 UI 제거(승운님 지시). 기본 깊은 V넥 레이스 경로 고정, 얼굴 선택만 유지.
        keepFace = getSharedPreferences("photo_edit", MODE_PRIVATE).getBoolean("keepFace", true);
        TextView faceLabel = new TextView(this);
        faceLabel.setText("얼굴");
        faceLabel.setTextColor(UiTheme.MUTED);
        faceLabel.setPadding(0, dp(10), 0, dp(4));
        optionCard.addView(faceLabel);
        LinearLayout faceRow = new LinearLayout(this);
        faceRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] faceLabels = {"얼굴 그대로", "얼굴도 바꾸기"};
        for (int i = 0; i < faceLabels.length; i++) {
            final boolean keep = i == 0;
            Button b = new Button(this);
            b.setText(faceLabels[i]);
            b.setAllCaps(false);
            b.setOnClickListener(v -> {
                keepFace = keep;
                getSharedPreferences("photo_edit", MODE_PRIVATE).edit()
                        .putBoolean("keepFace", keep).apply();
                refreshFaceButtons();
            });
            faceButtons.add(b);
            faceRow.addView(b);
        }
        optionCard.addView(faceRow);
        refreshFaceButtons();

        LinearLayout resultCard = sectionCard(root, "결과");
        generateButton = addButton(resultCard, "말한 대로 그려주기", v -> generate());

        progressText = new TextView(this);
        progressText.setTextColor(Color.rgb(232, 197, 150));
        progressText.setTextSize(15);
        progressText.setPadding(0, dp(12), 0, 0);
        progressText.setVisibility(android.view.View.GONE);
        resultCard.addView(progressText);

        busyBar = new ProgressBar(this);
        busyBar.setIndeterminate(true);
        busyBar.setVisibility(android.view.View.GONE);
        resultCard.addView(busyBar);

        cancelButton = addButton(resultCard, "취소하기", v -> cancelGeneration());
        cancelButton.setVisibility(android.view.View.GONE);

        resultView = new ImageView(this);
        resultView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // 배경을 투명하게 둬 미리보기 자체에서 검은 띠가 생기지 않게 한다.
        resultView.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        UiTheme.roundedClip(resultView, 20);
        resultView.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        imageParams.setMargins(0, dp(14), 0, 0);
        resultView.setLayoutParams(imageParams);
        resultCard.addView(resultView);

        saveButton = addButton(resultCard, "갤러리에 저장", v -> saveToGallery());
        shareButton = addButton(resultCard, "공유하기", v -> share());
        copyDiagButton = addButton(resultCard, "진단 복사", v -> {
            android.content.ClipboardManager clipboard =
                    getSystemService(android.content.ClipboardManager.class);
            if (clipboard != null && progressText != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        "콜라 진단", progressText.getText()));
                android.widget.Toast.makeText(this, "진단을 복사했어요.",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        copyDiagButton.setVisibility(android.view.View.GONE);
        saveButton.setVisibility(android.view.View.GONE);
        shareButton.setVisibility(android.view.View.GONE);

        TextView note = new TextView(this);
        note.setText("사진 수정은 무료로 휴대폰 안에서만 처리해요.");
        note.setTextColor(UiTheme.FAINT);
        note.setTextSize(12);
        note.setPadding(0, dp(12), 0, 0);
        resultCard.addView(note);

        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void refreshStatus() {
        boolean ready = ImageEngine.ready(this);
        long have = ImageEngine.downloadedBytes(this);
        if (ready) {
            statusView.setText("준비됐어요. 사진을 넣고 말로 지시하거나, 그림을 그려달라고 해주세요.");
            downloadButton.setVisibility(android.view.View.GONE);
        } else {
            StatFs stat = new StatFs(getFilesDir().getAbsolutePath());
            long freeGb = stat.getAvailableBytes() / (1024L * 1024L * 1024L);
            statusView.setText("사진 수정 전용 모델이 아직 없어요. 약 "
                    + mb(ImageEngine.selectedModelBytes(this)) + "를 한 번만 받으면 돼요.\n"
                    + (have > 0 ? "받는 중이거나 끊겼어요. " + mb(have) + " / "
                            + mb(ImageEngine.selectedModelBytes(this)) + "\n" : "")
                    + "연결: " + NetworkStatus.label(this) + "\n"
                    + "남은 저장공간: 약 " + freeGb + "GB");
            downloadButton.setVisibility(android.view.View.VISIBLE);
            downloadButton.setText(have > 0 ? "모델 이어받기"
                    : "이미지 모델 받기 (약 " + mb(ImageEngine.selectedModelBytes(this)) + ")");
        }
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
            showProgress("이전 작업이 아직 엔진에서 끝나지 않았어요. 잠시 뒤 다시 눌러주세요.");
            return;
        }
        String instruction = promptView.getText().toString().trim();
        boolean hasPhoto = inputBitmap != null;
        if (hasPhoto && !ImageEngine.img2imgSupported()) {
            showProgress(ImageEngine.IMG2IMG_UNSUPPORTED_MESSAGE);
            return;
        }
        if (instruction.isEmpty()) {
            showProgress(hasPhoto
                    ? "이 사진을 어떻게 바꿀까요? 예: 배경을 바닷가로 바꿔줘, 웃는 표정으로 바꿔줘"
                    : "무엇을 그려드릴까요? 예: 창가에 앉은 귀여운 고양이");
            Toast.makeText(this, hasPhoto ? "사진을 어떻게 바꿀지 적어주세요."
                    : "무엇을 그릴지 적어주세요.", Toast.LENGTH_SHORT).show();
            promptView.requestFocus();
            return;
        }
        if (hasPhoto && serverMode) {
            confirmServerEdit(instruction);
            return;
        }
        if (!ImageEngine.ready(this)) {
            showProgress("먼저 이미지 모델을 받아주세요. 위쪽 받기 버튼을 눌러주세요.");
            Toast.makeText(this, "먼저 이미지 모델을 받아주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        final Bitmap source = inputBitmap;
        final float strength = strengthBar.getProgress() / 100f;
        Bitmap mask = source != null && inputView.userEditedMask()
                ? inputView.maskBitmap() : null;
        englishPromptView.setVisibility(android.view.View.GONE);
        job = ImageJobs.start(this, ImageJobs.KIND_IMAGE, source, mask, inputView.userEditedMask(),
                instruction, 0, keepFace, strength,
                exampleBitmap == null ? "" : ExampleClothing.describe(exampleBitmap));
        if (job == null) {
            showProgress("이미 다른 이미지 작업이 돌고 있어요. 그 작업이 끝난 뒤에 다시 눌러주세요.");
            return;
        }
        // v0.10.28(103): 생성은 ImageJobs(프로세스 공용)에서 돈다.
        // 화면을 나갔다 들어와도 n/12·취소·결과가 그대로 남고, 채팅은 이 상태로 즉답한다.
        showProgress(hasPhoto ? "지시대로 사진 수정을 시작했어요…" : "말한 대로 그림 만들기를 시작했어요…");
        scrollView.post(() -> scrollView.fullScroll(android.view.View.FOCUS_DOWN));
        bindRunning();
    }


    /** 결과 비율대로 높이를 맞춰 위아래 검은 띠가 생기지 않게 보여준다. */
    private void showResult(Bitmap bitmap) {
        bitmap = ImageEngine.trimBlackBorders(bitmap);
        resultView.setImageBitmap(bitmap);
        int width = getResources().getDisplayMetrics().widthPixels - dp(36);
        // 높이 상한·하한 없이 사진 비율 그대로. 그래야 위아래 검은 띠가 없다.
        int height = Math.max(1,
                width * bitmap.getHeight() / Math.max(1, bitmap.getWidth()));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        params.setMargins(0, dp(14), 0, 0);
        resultView.setLayoutParams(params);
    }

    private void applyAutoMask() {
        if (inputBitmap == null) return;
        String instruction = promptView.getText().toString().trim();
        Bitmap source = inputBitmap;
        new Thread(() -> {
            try {
                Bitmap mask = ImageEngine.autoMask(this, source, instruction);
                runOnUiThread(() -> {
                    inputView.setMask(mask);
                    inputView.setEraseMode(false);
                    inputView.setEditingEnabled(false);
                    setStatus("자동 인식으로 바꿀 영역을 잡았어요. 지시만 하면 돼요.");
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus(e.getMessage()));
            }
        }, "cola-auto-seg").start();
    }

    private void setServerMode(boolean server) {
        serverMode = server;
        setStatus(server
                ? "서버 편집이에요. 동의한 비민감 사진만 EXIF를 지우고 Gemini로 보내요. "
                        + "품질은 피클 수준에 가깝지만 유료 프로젝트 키가 필요할 수 있어요."
                : "폰에서 수정해요. 사진이 휴대폰 밖으로 나가지 않아요. 민감 사진은 이쪽으로 해주세요.");
    }

    private boolean maskIsEmpty(Bitmap mask) {
        int w = mask.getWidth(), h = mask.getHeight();
        for (int y = 0; y < h; y += Math.max(1, h / 40)) {
            for (int x = 0; x < w; x += Math.max(1, w / 40)) {
                if (((mask.getPixel(x, y) >> 16) & 0xFF) > 32) return false;
            }
        }
        return true;
    }

    /** 서버 편집 동의 카드. 동의해야만 EXIF 제거 후 전송한다. */
    private void confirmServerEdit(String instruction) {
        if (PhotoPrivacy.isSensitive(instruction)) {
            showProgress("민감한 사진으로 보여 서버로 보내지 않았어요. 폰에서 수정으로 해주세요.");
            return;
        }
        if (!ServerImageEdit.keyReady(this)) {
            showProgress("서버 편집에는 Gemini 키가 필요해요. 설정에서 본인 계정 키를 넣어주세요. "
                    + "Gemini 이미지 모델은 무료 등급이 없어 유료 프로젝트 키가 필요할 수 있어요.");
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("서버로 보내서 편집할까요?")
                .setMessage("이 사진을 EXIF(위치·기기 정보)를 지운 뒤 Gemini 서버로 보내 편집해요.\n"
                        + "민감한 사진은 보내지 마세요. 얼굴·배경을 그대로 두는 품질은 서버가 훨씬 좋아요.")
                .setPositiveButton("동의하고 보내기", (dialog, which) -> runServerEdit(instruction))
                .setNegativeButton("취소", null)
                .show();
    }

    private void runServerEdit(String instruction) {
        if (busy || inputBitmap == null) return;
        final Bitmap source = inputBitmap;
        final int id = ++generationId;
        busy = true;
        generationStartMs = System.currentTimeMillis();
        generateButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        showProgress("서버 편집을 시작했어요…");
        currentGenerationId = "img-" + System.currentTimeMillis() + "-" + id;
        startTicker(id);
        new Thread(() -> {
            try {
                Bitmap bitmap = ServerImageEdit.edit(this, source, instruction);
                long seconds = Math.max(1L, (System.currentTimeMillis() - generationStartMs) / 1000L);
                if (cancelledId == id) {
                    ImageResultCards.cancelled(this, currentGenerationId, -1L,
                            "사진 수정", ImageEngine.lastDiagnostic);
                } else {
                    java.io.File saved = ImageResultCards.saveResultBitmap(
                            this, currentGenerationId, bitmap);
                    ImageResultCards.complete(this, currentGenerationId, -1L,
                            "사진 수정",
                            "완성했어요. " + seconds + "초 걸렸어요."
                                    + (ImageEngine.lastDiagnostic.isEmpty() ? ""
                                            : "\n" + ImageEngine.lastDiagnostic), saved);
                }
                if (cancelledId == id) {
                    runOnUiThread(() -> finishGeneration(id, "취소해서 결과를 버렸어요."));
                    return;
                }
                lastBitmap = bitmap;
                lastFile = saveTemp(bitmap);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showResult(bitmap);
                    resultView.setVisibility(android.view.View.VISIBLE);
                    saveButton.setVisibility(android.view.View.VISIBLE);
                    shareButton.setVisibility(android.view.View.VISIBLE);
                    finishGeneration(id, "서버 편집 완성했어요. " + seconds
                            + "초 걸렸어요. 아래에서 저장하거나 공유할 수 있어요.");
                });
            } catch (Throwable e) {
                String reason = e.getMessage() == null ? "" : e.getMessage();
                runOnUiThread(() -> finishGeneration(id, reason));
            }
        }, "cola-server-image-edit").start();
    }

    private void showProgress(String text) {
        if (progressText == null) return;
        progressText.setText(text);
        progressText.setVisibility(android.view.View.VISIBLE);
        if (copyDiagButton != null) {
            boolean hasDiag = text != null && (text.contains("clothInMask")
                    || text.contains("wedgeW") || text.contains("chestDark"));
            copyDiagButton.setVisibility(hasDiag
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        setStatus(text);
    }

    private void startImageKeepAlive() {
        // 진행 알림 즉시 표시 + Foreground Service가 그 알림으로 유지된다.
        AgentForegroundService.startImageJob(this, currentGenerationId,
                "💻 사진 수정 중", 12);
    }

    private void stopImageKeepAlive() {
        AgentForegroundService.stopImageJob(this, currentGenerationId);
    }

    private void startTicker(int id) {
        ticker.removeCallbacksAndMessages(null);
        ticker.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                ImageJobs.Job active = job;
                if (active != null) {
                    if (active.running) {
                        showJobProgress(active);
                        ticker.postDelayed(this, 1000L);
                    } else {
                        applyFinished(active);
                    }
                    return;
                }
                if (!busy || generationId != id) return;
                // 서버 편집 경로: UI 시계와 엔진 시계를 하나로 모은다.
                long elapsed = ImageEngine.isGenerating()
                        ? ImageEngine.generationElapsedSeconds()
                        : (System.currentTimeMillis() - generationStartMs) / 1000L;
                String phase = ImageEngine.generationPhaseLabel();
                String step = (phase.isEmpty() ? "" : " · " + phase + " 단계")
                        + (stepText.isEmpty() ? "" : " · " + stepText);
                long eta = ImageEngine.estimatedSeconds(ImageAiActivity.this);
                long remaining = ImageEngine.estimatedRemainingSeconds();
                String etaText = remaining >= 0L ? "약 " + remaining + "초 남음"
                        : "약 " + eta + "초 예상";
                progressText.setText("작업 중이에요… " + elapsed + "초 경과 · " + etaText + step
                        + "\n완성도를 위해 오래 걸려도 진행 중이면 계속해요. 취소 버튼으로 언제든 멈출 수 있어요.");
                progressText.setVisibility(android.view.View.VISIBLE);
                ticker.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private void showJobProgress(ImageJobs.Job active) {
        long elapsed = ImageEngine.isGenerating()
                ? ImageEngine.generationElapsedSeconds() : active.elapsedSeconds();
        String phase = ImageEngine.generationPhaseLabel();
        String stepInfo = ImageEngine.progressText();
        if (stepInfo.isEmpty()) stepInfo = active.stepText;
        String step = (phase.isEmpty() ? "" : " · " + phase + " 단계")
                + (stepInfo.isEmpty() ? "" : " · " + stepInfo);
        long remain = ImageEngine.remainingSecondsEstimate();
        progressText.setText("작업 중이에요… " + elapsed + "초 경과" + step
                + (remain > 0 ? " · 남은 약 " + remain + "초" : "")
                + (remain > 0
                        ? "\n진행이 보이는 동안은 끝까지 기다려 주세요. 취소 버튼으로 언제든 멈출 수 있어요."
                        : "\n처음에는 모델을 불러오고 3스텝을 지나야 남은 시간이 잡혀요. 취소 버튼으로 언제든 멈출 수 있어요."));
        progressText.setVisibility(android.view.View.VISIBLE);
        if (englishPromptView.getVisibility() != android.view.View.VISIBLE
                && active.englishPrompt != null && !active.englishPrompt.isEmpty()) {
            englishPromptView.setText("그림 설명: " + active.englishPrompt);
            englishPromptView.setVisibility(android.view.View.VISIBLE);
        }
    }

    private void applyFinished(ImageJobs.Job finished) {
        ticker.removeCallbacksAndMessages(null);
        busy = false;
        generateButton.setEnabled(ImageEngine.ready(this));
        cancelButton.setVisibility(android.view.View.GONE);
        busyBar.setVisibility(android.view.View.GONE);
        if (ImageJobs.STATUS_DONE.equals(finished.status)) {
            Bitmap result = ImageJobs.loadBitmap(finished.resultPath, 1600);
            if (result != null) {
                lastBitmap = result;
                lastFile = new java.io.File(finished.resultPath);
                showResult(result);
                resultView.setVisibility(android.view.View.VISIBLE);
                saveButton.setVisibility(android.view.View.VISIBLE);
                shareButton.setVisibility(android.view.View.VISIBLE);
            }
        }
        showProgress(finished.message);
        job = null;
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
        ImageJobs.Job active = job;
        if (active != null) {
            ImageJobs.cancel(this, active.cardId);
            progressText.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
            progressText.setVisibility(android.view.View.VISIBLE);
            return;
        }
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
        UiTheme.secondary(button);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(3), dp(8), dp(3), 0);
        button.setLayoutParams(params);
        return button;
    }

    /** 사진 유무에 따라 지시 안내·예시·버튼 문구를 바꾼다. */
    private void refreshModeUi() {
        boolean hasPhoto = inputBitmap != null;
        instructionLabel.setText(hasPhoto ? "이 사진을 어떻게 바꿀까요?" : "무엇을 그려드릴까요?");
        promptView.setHint(hasPhoto
                ? "예: 배경을 바닷가로 바꿔줘 / 웃는 표정으로 바꿔줘 / 옆 사람 지워줘"
                : "예: 창가에 앉은 귀여운 고양이 / 노을 지는 바닷가 마을");
        generateButton.setText(hasPhoto ? "지시대로 사진 수정하기" : "말한 대로 그려주기");
        strengthSection.setVisibility(hasPhoto ? android.view.View.VISIBLE : android.view.View.GONE);
        editModeRow.setVisibility(hasPhoto ? android.view.View.VISIBLE : android.view.View.GONE);
        removePhotoButton.setVisibility(hasPhoto ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private void refreshStrengthLabel() {
        strengthLabel.setText("바꾸는 정도 " + strengthBar.getProgress() + "%"
                + "\n빨간 영역만 바뀌고 나머지는 원본 픽셀 그대로예요. 정도를 높이면 영역 안이 더 크게 바뀌어요.");
    }

    private void removePhoto() {
        inputBitmap = null;
        inputView.setPhoto(null);
        inputView.setVisibility(android.view.View.GONE);
        refreshModeUi();
        setStatus("사진을 뺐어요. 말한 내용을 그림으로 그려줄게요.");
    }

    private void pickExample() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(intent, REQUEST_PICK_EXAMPLE);
    }

    private void restoreExample() {
        exampleBitmap = ExampleClothing.load(this);
        refreshExampleUi();
    }

    private void clearExample() {
        exampleBitmap = null;
        ExampleClothing.clear(this);
        refreshExampleUi();
        Toast.makeText(this, "참고 옷 사진을 지웠어요.", Toast.LENGTH_SHORT).show();
    }

    private void refreshExampleUi() {
        if (examplePreview == null) return;
        if (exampleBitmap != null) {
            examplePreview.setImageBitmap(exampleBitmap);
            examplePreview.setVisibility(android.view.View.VISIBLE);
            String desc = ExampleClothing.describe(exampleBitmap);
            exampleStatus.setText(desc.isEmpty()
                    ? "참고 옷 사진이 첨부돼 있어요. 폰 안에만 보관해요."
                    : "참고 옷 사진이 첨부돼 있어요. 색 참고: " + desc + " (폰 안에만 보관해요)");
        } else {
            examplePreview.setImageBitmap(null);
            examplePreview.setVisibility(android.view.View.GONE);
            exampleStatus.setText("첨부하면 참고 옷의 색을 참고해 비슷한 색으로 바꿔요. 참고 사진은 폰 안에만 두고 밖으로 올리지 않아요.");
        }
    }

    private Bitmap scaleDown(Bitmap bitmap, int maxSize) {
        int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (largest <= maxSize) return bitmap;
        float ratio = (float) maxSize / largest;
        return Bitmap.createScaledBitmap(bitmap,
                Math.round(bitmap.getWidth() * ratio), Math.round(bitmap.getHeight() * ratio), true);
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
            if (requestCode == REQUEST_PICK_EXAMPLE && data.getData() != null) {
                Bitmap picked = decodeDownsampled(data.getData());
                if (picked == null) throw new IllegalStateException("사진을 읽을 수 없어요.");
                exampleBitmap = scaleDown(picked, 1024);
                ExampleClothing.save(this, exampleBitmap);
                refreshExampleUi();
                Toast.makeText(this, "참고 옷 사진을 첨부했어요. 폰 안에만 보관해요.", Toast.LENGTH_SHORT).show();
                return;
            } else if (requestCode == REQUEST_PICK_PHOTO && data.getData() != null) {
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
            inputView.setPhoto(bitmap);
            applyAutoMask();
            inputView.setVisibility(android.view.View.VISIBLE);
            refreshModeUi();
            setStatus("사진을 넣었어요. 어떻게 바꿀지 말로 적어주세요.");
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
        if (text.contains("그려주기") || text.contains("수정하기") || text.contains("모델 받기")) {
            UiTheme.primary(button);
        } else {
            UiTheme.secondary(button);
        }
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

    private void refreshFaceButtons() {
        for (int i = 0; i < faceButtons.size(); i++) {
            boolean sel = (i == 0) == keepFace;
            if (sel) UiTheme.selected(faceButtons.get(i));
            else UiTheme.chip(faceButtons.get(i));
            faceButtons.get(i).setTextSize(13);
        }
    }
}
