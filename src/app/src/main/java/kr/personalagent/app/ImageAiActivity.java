package kr.personalagent.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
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

/**
 * 이미지 AI 화면.
 * 128(0.10.53): 승운님 캡처 지적(색이 안 맞고 구성이 산만함)으로 다크 카드 톤 + 카드 3장으로 재구성.
 *  (팔레트는 127 Muse 배포 UiTheme를 그대로 쓰고, ImageEngine 생성 로직은 한 줄도 안 건드린다.)
 *  - 카드 1: 바꿀 사진 · 참고 옷 사진(썸네일 + 칩)
 *  - 카드 2: 어떻게 바꿀까요? 입력칸 + 옵션 + 실행 버튼 + ▸ 생성 프롬프트 보기(접힘)
 *  - 카드 3: 결과(나왔을 때만)
 * 기능(얼굴 유지, 사진 없이 그림 생성, 참고 옷 첨부/지우기, 진행·완료·재개, 서버 편집 숨김)은 그대로.
 * ImageEngine·PhotoEdit*·PhotoEditWorker 생성 로직은 이 판에서 한 줄도 건드리지 않았다.
 */
public final class ImageAiActivity extends Activity {
    private TextView statusView;
    private ProgressBar progressBar;
    private EditText promptView;
    private ImageView resultView;
    private Button downloadButton;
    private Button generateButton;
    private Button refWearButton;
    private Button saveButton;
    private Button shareButton;
    private Button copyDiagButton;
    private Button copyRecordButton;
    /** 177: 복사할 전체 기록(버전·소요·결과·진단 원문). */
    private volatile String lastRecordText = "";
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

    // 127 구성 정리용 뷰
    private ImageView photoPreview;
    private TextView photoEmptyHint;
    private TextView promptToggle;
    private LinearLayout resultCard;
    private TextView strengthHint;
    private boolean promptOpen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        String initial = getIntent() == null ? null : getIntent().getStringExtra("prompt");
        if (initial != null && !initial.trim().isEmpty()) promptView.setText(initial.trim());
        refreshModeUi();
        refreshStatus();
        String crashNotice = ImageEngine.checkPreviousCrash(this);
        if (crashNotice != null) showNotice(crashNotice);
        // v0.10.28(103): 돌고 있는 작업이나 방금 끝난 결과를 화면에 복원한다.
        resumeJob();
        // 사진 화면 진입 시 이미지 모델을 미리 열어 생성 시작 로드를 줄인다.
        // 167: 지금 목적(사진 있으면 수정, 없으면 그림 생성) 모델을 미리 연다.
        ImageEngine.preloadAsyncFor(this, inputBitmap != null);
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
                    refreshPhotoUi();
                }
            }
            bindRunning();
            showNotice("돌고 있는 이미지 작업이에요. 진행 상황은 아래에 표시돼요.");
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
                showResultCard(true);
                setRecordText(recordForJob(last));
                showNotice("지난 이미지 작업 결과예요.\n" + last.message);
                return;
            }
        }
        if (!ImageJobs.STATUS_DONE.equals(last.status)) {
            setRecordText(recordForJob(last));
            showNotice(last.message);
        }
    }

    // 111(피클): shortLine 400자 자르기가 진단 뒷부분을 먹었다. 결과·오류
    // 카드는 자르지 않는다.

    private void bindRunning() {
        busy = true;
        generateButton.setEnabled(false);
        cancelButton.setVisibility(View.VISIBLE);
        busyBar.setVisibility(View.VISIBLE);
        startTicker(0);
    }

    private void buildUi() {
        // 127 Muse 배포 팔레트 그대로: 상태바·내비바를 채팅 배경색으로 두고 아이콘은 흰색.
        getWindow().setStatusBarColor(UiTheme.CHAT_BG);
        getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        scroll.setBackgroundColor(UiTheme.CHAT_BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(120));
        root.setBackgroundColor(UiTheme.CHAT_BG);

        TextView title = new TextView(this);
        title.setText("이미지 AI");
        UiTheme.warmTitle(title);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("사진을 넣고 말로 지시하면 알아서 고쳐요. 사진은 폰 안에만 머물러요.");
        UiTheme.warmSubtitle(subtitle);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        // ── 슬림 상태 배너: 할 말이 있을 때만(모델 안내·오류·결과 알림) ──
        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setTextColor(UiTheme.CHAT_MUTED);
        statusView.setLineSpacing(0, 1.22f);
        statusView.setBackground(UiTheme.warmCardBg(this));
        statusView.setPadding(dp(14), dp(10), dp(14), dp(10));
        statusView.setVisibility(View.GONE);
        // 177: 기록은 길게 눌러 선택할 수도 있고, 아래 버튼으로
        // 화면 밖 진단까지 전체를 한 번에 복사할 수 있다.
        statusView.setTextIsSelectable(true);
        statusView.setOnLongClickListener(v -> {
            copyRecord();
            return true;
        });
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.bottomMargin = dp(10);
        // 179(승운님): 기록 복사는 진단 카드 상단에 둔다. 진단이
        // 길어도 스크롤하지 않고 바로 누를 수 있어야 한다.
        LinearLayout recordRow = new LinearLayout(this);
        recordRow.setOrientation(LinearLayout.HORIZONTAL);
        recordRow.setGravity(Gravity.END);
        copyRecordButton = new Button(this);
        copyRecordButton.setText("기록 복사");
        warmPill(copyRecordButton, false);
        copyRecordButton.setOnClickListener(v -> copyRecord());
        copyRecordButton.setVisibility(View.GONE);
        recordRow.addView(copyRecordButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams recordParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        recordParams.bottomMargin = dp(6);
        root.addView(recordRow, recordParams);
        root.addView(statusView, statusParams);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressTintList(ColorStateList.valueOf(UiTheme.CHAT_ACCENT));
        progressBar.setBackgroundTintList(ColorStateList.valueOf(UiTheme.SURFACE_3));
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.bottomMargin = dp(10);
        root.addView(progressBar, progressParams);

        downloadButton = fullButton(root, "이미지 모델 받기", v -> downloadModel(), true);
        LinearLayout.LayoutParams downloadParams = (LinearLayout.LayoutParams)
                downloadButton.getLayoutParams();
        downloadParams.setMargins(0, 0, 0, dp(10));
        downloadButton.setLayoutParams(downloadParams);
        downloadButton.setVisibility(View.GONE);

        // ── 카드 1: 바꿀 사진 · 참고 옷 사진 ────────────────────────────
        LinearLayout photoCard = card(root);
        cardLabel(photoCard, "바꿀 사진");

        photoPreview = new ImageView(this);
        photoPreview.setAdjustViewBounds(true);
        photoPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photoPreview.setMaxHeight(dp(196));
        photoPreview.setVisibility(View.GONE);
        UiTheme.roundedClip(photoPreview, 16);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewParams.setMargins(dp(16), dp(6), dp(16), 0);
        photoCard.addView(photoPreview, previewParams);

        photoEmptyHint = new TextView(this);
        photoEmptyHint.setText("아직 고른 사진이 없어요. 아래에서 사진을 고르거나 찍어 주세요.");
        photoEmptyHint.setTextSize(13);
        photoEmptyHint.setTextColor(UiTheme.CHAT_FAINT);
        photoEmptyHint.setLineSpacing(0, 1.2f);
        photoEmptyHint.setPadding(dp(16), dp(8), dp(16), dp(2));
        photoCard.addView(photoEmptyHint);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        pickRow.setPadding(dp(13), dp(6), dp(13), dp(10));
        pickRow.addView(rowChip("사진 선택", v -> pickPhoto()));
        pickRow.addView(rowChip("촬영하기", v -> takePhoto()));
        removePhotoButton = rowChip("사진 빼기", v -> removePhoto());
        removePhotoButton.setVisibility(View.GONE);
        pickRow.addView(removePhotoButton);
        photoCard.addView(pickRow);

        photoCard.addView(divider());

        cardLabel(photoCard, "참고 옷 사진 (선택)");
        examplePreview = new ImageView(this);
        examplePreview.setAdjustViewBounds(true);
        examplePreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        examplePreview.setMaxHeight(dp(120));
        examplePreview.setVisibility(View.GONE);
        UiTheme.roundedClip(examplePreview, 14);
        LinearLayout.LayoutParams examplePreviewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        examplePreviewParams.setMargins(dp(16), dp(4), dp(16), 0);
        photoCard.addView(examplePreview, examplePreviewParams);

        exampleStatus = new TextView(this);
        exampleStatus.setTextColor(UiTheme.CHAT_MUTED);
        exampleStatus.setTextSize(12);
        exampleStatus.setLineSpacing(0, 1.2f);
        exampleStatus.setText("첨부하면 참고 옷의 색을 비슷하게 맞춰요. 참고 사진도 폰 안에만 둬요.");
        exampleStatus.setPadding(dp(16), dp(6), dp(16), dp(2));
        photoCard.addView(exampleStatus);

        LinearLayout exampleRow = new LinearLayout(this);
        exampleRow.setOrientation(LinearLayout.HORIZONTAL);
        exampleRow.setPadding(dp(13), 0, dp(13), dp(10));
        exampleRow.addView(rowChip("참고 옷 사진 첨부", v -> pickExample()));
        exampleRow.addView(rowChip("참고 지우기", v -> clearExample()));
        photoCard.addView(exampleRow);
        restoreExample();

        // 마스크 보관용 뷰. 이 화면에는 직접 칠하기 UI가 없어 화면에 그리지 않는다
        // (자동 마스크는 지시할 때 ImageEngine이 계산한다). setPhoto/maskBitmap 경로는 그대로 산다.
        inputView = new MaskEditorView(this);
        inputView.setVisibility(View.GONE);
        root.addView(inputView, new LinearLayout.LayoutParams(1, 1));

        // ── 카드 2: 어떻게 바꿀까요? ──────────────────────────────────
        LinearLayout promptCard = card(root);
        cardLabel(promptCard, "바꿀 내용");

        instructionLabel = new TextView(this);
        instructionLabel.setTextColor(UiTheme.CHAT_TEXT);
        instructionLabel.setTextSize(17);
        instructionLabel.setTypeface(Typeface.DEFAULT_BOLD);
        instructionLabel.setPadding(dp(16), dp(4), dp(16), dp(8));
        promptCard.addView(instructionLabel);

        promptView = new EditText(this);
        promptView.setTextSize(15);
        UiTheme.warmInput(promptView);
        promptView.setMinLines(3);
        promptView.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams promptParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        promptParams.setMargins(dp(16), 0, dp(16), 0);
        promptCard.addView(promptView, promptParams);

        // 178: 참고 옷 사진처럼 입히는 실행 버튼. 문장을 쓰지 않아도
        // 원본+참고옷이 있으면 참고옷 모드로 바로 시작한다.
        refWearButton = fullButton(promptCard, RefWear.BUTTON_LABEL,
                v -> wearReference(), false);

        // 영어 그림 설명은 평소엔 한 줄로 접어 두고 눌렀을 때만 펼친다.
        promptToggle = new TextView(this);
        promptToggle.setText("▸ 생성 프롬프트 보기");
        promptToggle.setTextSize(12);
        promptToggle.setTextColor(UiTheme.CHAT_FAINT);
        promptToggle.setPadding(dp(16), dp(10), dp(16), dp(2));
        promptToggle.setVisibility(View.GONE);
        promptToggle.setOnClickListener(v -> setPromptOpen(!promptOpen));
        promptCard.addView(promptToggle);

        englishPromptView = new TextView(this);
        englishPromptView.setTextSize(11.5f);
        englishPromptView.setTextColor(UiTheme.CHAT_FAINT);
        englishPromptView.setLineSpacing(0, 1.2f);
        englishPromptView.setPadding(dp(16), dp(2), dp(16), dp(2));
        englishPromptView.setVisibility(View.GONE);
        promptCard.addView(englishPromptView);

        promptCard.addView(divider());

        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setPadding(dp(16), dp(10), dp(16), dp(0));
        promptCard.addView(options);

        // 얼굴 유지 선택
        keepFace = getSharedPreferences("photo_edit", MODE_PRIVATE).getBoolean("keepFace", true);
        TextView faceCaption = new TextView(this);
        faceCaption.setText("얼굴");
        faceCaption.setTextSize(11.5f);
        faceCaption.setTextColor(UiTheme.CHAT_FAINT);
        faceCaption.setPadding(0, 0, 0, dp(6));
        options.addView(faceCaption);
        LinearLayout faceRow = new LinearLayout(this);
        faceRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] faceLabels = {"얼굴 그대로", "얼굴도 바꾸기"};
        for (int i = 0; i < faceLabels.length; i++) {
            final boolean keep = i == 0;
            Button b = new Button(this);
            b.setText(faceLabels[i]);
            b.setOnClickListener(v -> {
                keepFace = keep;
                getSharedPreferences("photo_edit", MODE_PRIVATE).edit()
                        .putBoolean("keepFace", keep).apply();
                refreshFaceButtons();
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            bp.setMargins(dp(0), 0, i == 0 ? dp(4) : 0, 0);
            if (i == 0) bp.leftMargin = 0;
            faceRow.addView(b, bp);
            faceButtons.add(b);
        }
        options.addView(faceRow);
        refreshFaceButtons();

        // 수정 위치(폰/서버). 서버 편집은 승운님이 안 쓴다고 해 기본 숨김.
        editModeRow = new LinearLayout(this);
        editModeRow.setOrientation(LinearLayout.HORIZONTAL);
        editModeRow.setPadding(0, dp(8), 0, 0);
        phoneModeButton = new Button(this);
        phoneModeButton.setText("폰에서 수정 (무료)");
        phoneModeButton.setOnClickListener(v -> setServerMode(false));
        editModeRow.addView(phoneModeButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        serverModeButton = new Button(this);
        serverModeButton.setText("서버 편집 (유료·숨김)");
        serverModeButton.setOnClickListener(v -> setServerMode(true));
        serverModeButton.setVisibility(View.GONE);
        editModeRow.setVisibility(View.GONE);
        options.addView(editModeRow);

        // 바꾸는 정도
        strengthSection = new LinearLayout(this);
        strengthSection.setOrientation(LinearLayout.VERTICAL);
        strengthSection.setPadding(0, dp(12), 0, 0);
        strengthLabel = new TextView(this);
        strengthLabel.setTextColor(UiTheme.CHAT_MUTED);
        strengthLabel.setTextSize(12);
        strengthSection.addView(strengthLabel);
        strengthBar = new SeekBar(this);
        strengthBar.setMax(100);
        strengthBar.setProgress(95); // 기본 강도 95%: 75%에서는 원본 옷으로 복원됐다
        strengthBar.setProgressTintList(ColorStateList.valueOf(UiTheme.SAGE));
        strengthBar.setThumbTintList(ColorStateList.valueOf(UiTheme.SAGE));
        strengthBar.setProgressBackgroundTintList(ColorStateList.valueOf(UiTheme.SURFACE_3));
        strengthBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                refreshStrengthLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        strengthSection.addView(strengthBar);
        strengthHint = new TextView(this);
        strengthHint.setText("빨간 영역만 바뀌고 나머지는 원본 그대로예요.");
        strengthHint.setTextSize(11.5f);
        strengthHint.setTextColor(UiTheme.CHAT_FAINT);
        strengthHint.setLineSpacing(0, 1.2f);
        strengthSection.addView(strengthHint);
        options.addView(strengthSection);
        refreshStrengthLabel();

        generateButton = fullButton(promptCard, "말한 대로 그려주기", v -> generate(), true);

        progressText = new TextView(this);
        progressText.setTextColor(UiTheme.CHAT_MUTED);
        progressText.setTextSize(13);
        progressText.setLineSpacing(0, 1.22f);
        LinearLayout.LayoutParams progressTextParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressTextParams.setMargins(dp(16), dp(10), dp(16), 0);
        progressText.setLayoutParams(progressTextParams);
        progressText.setTextIsSelectable(true);
        progressText.setOnLongClickListener(v -> {
            copyRecord();
            return true;
        });
        progressText.setVisibility(View.GONE);
        promptCard.addView(progressText);

        busyBar = new ProgressBar(this);
        busyBar.setIndeterminate(true);
        busyBar.setIndeterminateTintList(ColorStateList.valueOf(UiTheme.SAGE));
        busyBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams busyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        busyParams.setMargins(dp(16), dp(6), 0, 0);
        promptCard.addView(busyBar, busyParams);

        cancelButton = fullButton(promptCard, "취소하기", v -> cancelGeneration(), false);
        cancelButton.setVisibility(View.GONE);

        // ── 카드 3: 결과 (나왔을 때만) ────────────────────────────────
        resultCard = card(root);
        cardLabel(resultCard, "결과");
        // 179: 결과 카드 기록 복사도 상단에서 바로 보이게 한다.
        LinearLayout resultCopyRow = new LinearLayout(this);
        resultCopyRow.setOrientation(LinearLayout.HORIZONTAL);
        resultCopyRow.setGravity(Gravity.END);
        resultCopyRow.setPadding(dp(13), 0, dp(13), 0);
        copyDiagButton = rowChip("기록 복사", v -> copyRecord());
        // 179 피클 권장: rowChip의 균등 폭(weight 1)을 그대로 쓰면
        // 전폭 버튼이 되므로 상단 오른쪽 알약 크기로 고정한다.
        resultCopyRow.addView(copyDiagButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        resultCard.addView(resultCopyRow);
        resultView = new ImageView(this);
        resultView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        resultView.setBackgroundColor(Color.TRANSPARENT);
        UiTheme.roundedClip(resultView, 18);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        imageParams.setMargins(dp(16), dp(6), dp(16), 0);
        resultView.setLayoutParams(imageParams);
        resultCard.addView(resultView);

        LinearLayout resultRow = new LinearLayout(this);
        resultRow.setOrientation(LinearLayout.HORIZONTAL);
        resultRow.setPadding(dp(13), dp(8), dp(13), dp(10));
        saveButton = rowChip("갤러리에 저장", v -> saveToGallery());
        shareButton = rowChip("공유하기", v -> share());
        resultRow.addView(saveButton);
        resultRow.addView(shareButton);
        resultCard.addView(resultRow);
        resultCard.setVisibility(View.GONE);
        showResultCard(false);

        // ── 아래 이동 칩 + 안내 ─────────────────────────────────────
        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setOrientation(LinearLayout.HORIZONTAL);
        linkRow.setPadding(0, dp(2), 0, 0);
        linkRow.addView(rowChip("사진 수정 열기", v ->
                startActivity(new Intent(this, PhotoEditActivity.class))));
        linkRow.addView(rowChip("보조 앱 전체 보기", v ->
                startActivity(new Intent(this, HelperAppsActivity.class))));
        root.addView(linkRow);

        TextView note = new TextView(this);
        note.setText("사진 수정은 무료로 휴대폰 안에서만 처리해요. 한국어 지시는 폰 두뇌가 영어 그림 설명으로 바꿔 써요.");
        note.setTextColor(UiTheme.CHAT_FAINT);
        note.setTextSize(11.5f);
        note.setLineSpacing(0, 1.25f);
        note.setPadding(dp(4), dp(10), dp(4), 0);
        root.addView(note);

        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
    }

    // ── 카드·칩 헬퍼(127 다크 카드 톤) ──────────────────────────────
    private LinearLayout card(LinearLayout root) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackground(UiTheme.warmCardBg(this));
        container.setElevation(dp(1));
        container.setClipToOutline(true);
        container.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        root.addView(container, lp);
        return container;
    }

    private void cardLabel(LinearLayout card, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(11.5f);
        label.setTextColor(UiTheme.CHAT_FAINT);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.06f);
        label.setPadding(dp(16), dp(14), dp(16), dp(2));
        card.addView(label);
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(UiTheme.CHAT_BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(dp(16), dp(6), dp(16), 0);
        line.setLayoutParams(lp);
        return line;
    }

    /** 카드 안 알약 버튼(한 줄에 여러 개, 균등 폭). */
    private Button rowChip(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        warmPill(button, false);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(3), dp(6), dp(3), 0);
        button.setLayoutParams(params);
        return button;
    }

    /** 다크 카드용 알약. on=true면 세이지(선택·켜짐). */
    private void warmPill(Button button, boolean on) {
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        button.setTextColor(on ? UiTheme.SAGE_INK : UiTheme.CHAT_MUTED);
        GradientDrawable bg = UiTheme.rounded(this,
                on ? UiTheme.SAGE_SOFT : UiTheme.CHAT_SURFACE, 999);
        bg.setStroke(dp(1), on ? UiTheme.SAGE : UiTheme.CHAT_BORDER);
        button.setBackground(bg);
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
    }

    /** 카드 폭 전체 버튼. primary=true면 콜라 레드 실행 버튼. */
    private Button fullButton(LinearLayout parent, String text, View.OnClickListener listener,
                              boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        if (primary) UiTheme.primary(button);
        else UiTheme.secondary(button);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(16), dp(12), dp(16), dp(14));
        button.setLayoutParams(params);
        parent.addView(button);
        return button;
    }

    private void refreshStatus() {
        if (downloadButton == null || generateButton == null) return;
        // 167: 사진이 있으면 사진 수정 모델, 없으면 그림 생성 모델 기준이다.
        boolean inpaint = inputBitmap != null;
        boolean ready = ImageEngine.readyFor(this, inpaint);
        long have = ImageEngine.downloadedBytesFor(this, inpaint);
        long total = ImageEngine.modelBytesFor(inpaint);
        if (ready && inpaint && ImageEngine.legacyInpaintOnly(this)) {
            // 167: 옛 모델로 사진 수정은 되지만 새 실사 모델 받기를 안내한다.
            setStatus("새 실사 인페인팅 모델이 나왔어요. 약 " + mb(total)
                    + "를 받으면 사진 수정 품질이 좋아져요. 받기 전에는 옛 모델로 돌아가요.");
            downloadButton.setVisibility(View.VISIBLE);
            downloadButton.setText(have > 0 ? "새 실사 모델 이어받기"
                    : "새 실사 모델 받기 (약 " + mb(total) + ")");
        } else if (ready) {
            // 준비되면 배너는 띄우지 않는다(화면을 조용하게).
            setStatus("");
            downloadButton.setVisibility(View.GONE);
        } else {
            StatFs stat = new StatFs(getFilesDir().getAbsolutePath());
            long freeGb = stat.getAvailableBytes() / (1024L * 1024L * 1024L);
            setStatus(ImageEngine.purposeLabel(inpaint) + " 모델이 아직 없어요. 약 "
                    + mb(total) + "를 한 번만 받으면 돼요.\n"
                    + (have > 0 ? "받는 중이거나 끊겼어요. " + mb(have) + " / "
                            + mb(total) + "\n" : "")
                    + "연결: " + NetworkStatus.label(this) + " · 남은 저장공간 약 " + freeGb + "GB");
            downloadButton.setVisibility(View.VISIBLE);
            downloadButton.setText(have > 0
                    ? ImageEngine.purposeLabel(inpaint) + " 모델 이어받기"
                    : ImageEngine.purposeLabel(inpaint) + " 모델 받기 (약 " + mb(total) + ")");
        }
        generateButton.setEnabled(ready && !busy);
        if (refWearButton != null) refWearButton.setEnabled(!busy);
    }

    private String mb(long bytes) {
        return String.format(Locale.KOREA, "%.0fMB", bytes / 1048576.0);
    }

    /** 슬림 상태 배너에 알린다. 빈 문자열이면 배너를 숨긴다. */
    private void setStatus(String text) {
        runOnUiThread(() -> {
            if (statusView == null) return;
            boolean show = text != null && !text.trim().isEmpty();
            statusView.setText(show ? text : "");
            statusView.setVisibility(show ? View.VISIBLE : View.GONE);
        });
    }

    private void showNotice(String text) {
        setStatus(text);
    }

    /** 177: 작업 기록 전체 문자열. 저장된 message 원문을 그대로 넣는다. */
    private String recordForJob(ImageJobs.Job job) {
        if (job == null) return "";
        long versionCode = job.appVersionCode;
        String versionName = job.appVersionName;
        if (versionCode <= 0) {
            // 옛 기록은 작업 당시 버전을 모른다. 현재 버전으로
            // 지어내지 않고 기록 없음으로 남긴다.
            versionName = "";
        }
        String ended = "";
        if (job.endedAt > 0L) {
            ended = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.KOREA)
                    .format(new java.util.Date(job.endedAt));
        }
        return ImageRecordText.format(versionCode, versionName,
                job.title, job.status, job.elapsedSeconds(), ended,
                job.message);
    }

    private void setRecordText(String text) {
        lastRecordText = text == null ? "" : text;
        runOnUiThread(() -> {
            boolean show = !lastRecordText.trim().isEmpty();
            if (copyRecordButton != null) {
                copyRecordButton.setVisibility(show
                        ? View.VISIBLE : View.GONE);
            }
            if (copyDiagButton != null) {
                copyDiagButton.setVisibility(show
                        ? View.VISIBLE : View.GONE);
            }
        });
    }

    /** 177: 화면에 보이는 부분만이 아니라 저장된 기록 전체를 복사한다. */
    private void copyRecord() {
        String text = lastRecordText;
        if (text == null || text.trim().isEmpty()) {
            CharSequence shown = statusView == null ? null
                    : statusView.getText();
            if (shown == null || shown.toString().trim().isEmpty()) {
                shown = progressText == null ? null : progressText.getText();
            }
            text = shown == null ? "" : shown.toString();
        }
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "복사할 기록이 아직 없어요.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.ClipboardManager clipboard =
                getSystemService(android.content.ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "콜라 이미지 작업 기록", text));
            Toast.makeText(this, "기록을 복사했어요.",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void downloadModel() {
        if (busy) return;
        // 167: 누른 시점의 목적 모델을 받는다(받는 중 사진 첨부로 바뀌지 않게 고정).
        final boolean inpaint = inputBitmap != null;
        busy = true;
        downloadButton.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
        String via = NetworkStatus.viaLabel(this);
        setStatus(ImageEngine.purposeLabel(inpaint) + " 모델을 " + via + " 받는 중이에요…");
        new Thread(() -> {
            try {
                ImageEngine.downloadFor(this, inpaint, (done, total, eta) -> runOnUiThread(() -> {
                    progressBar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
                    String etaText = eta > 0 ? " · 약 " + eta + "초 남음" : "";
                    setStatus(ImageEngine.purposeLabel(inpaint) + " 모델 받는 중 ("
                            + NetworkStatus.shortLabel(this) + ")\n"
                            + mb(done) + " / " + mb(total) + etaText);
                }));
                runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, ImageEngine.purposeLabel(inpaint)
                            + " 모델 준비됐어요.", Toast.LENGTH_LONG).show();
                    refreshStatus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    setStatus("모델 받기가 끊겼어요. 다시 누르면 이어받아요. 연결: "
                            + NetworkStatus.label(this));
                    refreshStatus();
                });
            } finally {
                busy = false;
                runOnUiThread(() -> downloadButton.setEnabled(true));
            }
        }).start();
    }

    /** 178: "참고 옷처럼 입기" 버튼. 누락이면 안내하고 해당 선택으로 잇는다. */
    private void wearReference() {
        int decision = RefWear.decide(inputBitmap != null, exampleBitmap != null,
                busy || ImageJobs.isRunning() || ImageEngine.isGenerating());
        if (decision != RefWear.START) {
            String message = RefWear.messageFor(decision);
            showProgress(message);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            if (decision == RefWear.NEED_SOURCE) pickPhoto();
            else if (decision == RefWear.NEED_EXAMPLE) pickExample();
            return;
        }
        generate(true);
    }

    private void generate() {
        generate(false);
    }

    private void generate(boolean refButton) {
        if (busy) return;
        if (ImageEngine.isGenerating()) {
            showProgress("이전 작업이 아직 엔진에서 끝나지 않았어요. 잠시 뒤 다시 눌러주세요.");
            return;
        }
        String instruction = refButton
                ? RefWear.mergeInstruction(promptView.getText().toString())
                : promptView.getText().toString().trim();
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
        if (hasPhoto && serverMode && !refButton) {
            confirmServerEdit(instruction);
            return;
        }
        if (!ImageEngine.readyFor(this, hasPhoto)) {
            setStatus("먼저 " + ImageEngine.purposeLabel(hasPhoto)
                    + " 모델을 받아주세요. 위쪽 받기 버튼을 눌러주세요.");
            Toast.makeText(this, "먼저 " + ImageEngine.purposeLabel(hasPhoto)
                    + " 모델을 받아주세요.", Toast.LENGTH_LONG).show();
            return;
        }
        final Bitmap source = inputBitmap;
        final float strength = strengthBar.getProgress() / 100f;
        Bitmap mask = source != null && inputView.userEditedMask()
                ? inputView.maskBitmap() : null;
        resetPromptBox();
        job = ImageJobs.start(this, ImageJobs.KIND_IMAGE, source, mask, inputView.userEditedMask(),
                instruction, 0, keepFace, strength,
                exampleBitmap == null ? "" : ExampleClothing.describe(this, exampleBitmap),
                refButton);
        if (job == null) {
            showProgress("이미 다른 이미지 작업이 돌고 있어요. 그 작업이 끝난 뒤에 다시 눌러주세요.");
            return;
        }
        // v0.10.28(103): 생성은 ImageJobs(프로세스 공용)에서 돈다.
        // 화면을 나갔다 들어와도 n/12·취소·결과가 그대로 남고, 채팅은 이 상태로 즉답한다.
        showProgress(refButton ? "참고 옷처럼 입히기를 시작했어요…"
                : hasPhoto ? "지시대로 사진 수정을 시작했어요…" : "말한 대로 그림 만들기를 시작했어요…");
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
        bindRunning();
    }


    /** 결과 비율대로 높이를 맞춰 위아래 검은 띠가 생기지 않게 보여준다. */
    private void showResult(Bitmap bitmap) {
        bitmap = ImageEngine.trimBlackBorders(bitmap);
        resultView.setImageBitmap(bitmap);
        int width = getResources().getDisplayMetrics().widthPixels - dp(68);
        // 높이 상한·하한 없이 사진 비율 그대로. 그래야 위아래 검은 띠가 없다.
        int height = Math.max(1,
                width * bitmap.getHeight() / Math.max(1, bitmap.getWidth()));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        params.setMargins(dp(16), dp(6), dp(16), 0);
        resultView.setLayoutParams(params);
    }

    /** 결과 카드(사진 + 저장·공유)를 보이거나 숨긴다. */
    private void showResultCard(boolean show) {
        if (resultCard != null) resultCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (resultView != null) resultView.setVisibility(show ? View.VISIBLE : View.GONE);
        if (saveButton != null) saveButton.setVisibility(show ? View.VISIBLE : View.GONE);
        if (shareButton != null) shareButton.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** 카드 1 미리보기를 사진 유무에 맞춰 갱신한다. */
    private void refreshPhotoUi() {
        boolean hasPhoto = inputBitmap != null;
        if (photoPreview != null) {
            if (hasPhoto) {
                photoPreview.setImageBitmap(inputBitmap);
                photoPreview.setVisibility(View.VISIBLE);
            } else {
                photoPreview.setImageBitmap(null);
                photoPreview.setVisibility(View.GONE);
            }
        }
        if (photoEmptyHint != null) {
            photoEmptyHint.setVisibility(hasPhoto ? View.GONE : View.VISIBLE);
        }
        // 마스크 보관용 뷰는 이 화면에서 그리지 않는다.
        if (inputView != null) inputView.setVisibility(View.GONE);
    }

    private void setPromptOpen(boolean open) {
        promptOpen = open;
        if (promptToggle != null) {
            promptToggle.setText(open ? "▾ 생성 프롬프트 접기" : "▸ 생성 프롬프트 보기");
        }
        if (englishPromptView != null) {
            englishPromptView.setVisibility(open ? View.VISIBLE : View.GONE);
        }
    }

    /** 새 작업을 시작할 때 접힌 프롬프트를 초기화한다. */
    private void resetPromptBox() {
        promptOpen = false;
        if (promptToggle != null) {
            promptToggle.setText("▸ 생성 프롬프트 보기");
            promptToggle.setVisibility(View.GONE);
        }
        if (englishPromptView != null) {
            englishPromptView.setText("");
            englishPromptView.setVisibility(View.GONE);
        }
    }

    /** 영어 그림 설명이 생기면 접힘 줄을 보여 준다(펼침 여부는 승운님이 정한다). */
    private void setPromptText(String english) {
        if (english == null || english.trim().isEmpty()) return;
        englishPromptView.setText(english.trim());
        promptToggle.setVisibility(View.VISIBLE);
        setPromptOpen(promptOpen);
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
                    setStatus("바꿀 영역을 자동으로 잡았어요. 지시만 하면 돼요.");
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
        cancelButton.setVisibility(View.VISIBLE);
        busyBar.setVisibility(View.VISIBLE);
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
                    showResultCard(true);
                    UpdateManager versions = new UpdateManager(this);
                    setRecordText(ImageRecordText.format(
                            versions.currentVersionCode(),
                            versions.currentVersionName(),
                            "사진 수정", "완료", seconds,
                            new java.text.SimpleDateFormat(
                                    "yyyy-MM-dd HH:mm:ss", Locale.KOREA)
                                    .format(new java.util.Date()),
                            "서버 편집 완성했어요. " + seconds
                                    + "초 걸렸어요."
                                    + (ImageEngine.lastDiagnostic.isEmpty()
                                            ? "" : "\n"
                                                    + ImageEngine.lastDiagnostic)));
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
        progressText.setVisibility(View.VISIBLE);
        boolean hasRecord = (lastRecordText != null
                && !lastRecordText.trim().isEmpty())
                || (text != null && text.contains("진단:"));
        if (copyDiagButton != null) {
            copyDiagButton.setVisibility(hasRecord
                    ? View.VISIBLE : View.GONE);
        }
        if (copyRecordButton != null && hasRecord) {
            copyRecordButton.setVisibility(View.VISIBLE);
        }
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
                long eta = ImageEngine.estimatedSecondsFor(ImageAiActivity.this,
                        inputBitmap != null);
                long remaining = ImageEngine.estimatedRemainingSeconds();
                String etaText = remaining >= 0L ? "약 " + remaining + "초 남음"
                        : "약 " + eta + "초 예상";
                progressText.setText("작업 중이에요… " + elapsed + "초 경과 · " + etaText + step
                        + "\n완성도를 위해 오래 걸려도 진행 중이면 계속해요. 취소 버튼으로 언제든 멈출 수 있어요.");
                progressText.setVisibility(View.VISIBLE);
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
        progressText.setVisibility(View.VISIBLE);
        setPromptText(active.englishPrompt);
    }

    private void applyFinished(ImageJobs.Job finished) {
        ticker.removeCallbacksAndMessages(null);
        busy = false;
        generateButton.setEnabled(ImageEngine.readyFor(this, inputBitmap != null));
        cancelButton.setVisibility(View.GONE);
        busyBar.setVisibility(View.GONE);
        if (ImageJobs.STATUS_DONE.equals(finished.status)) {
            Bitmap result = ImageJobs.loadBitmap(finished.resultPath, 1600);
            if (result != null) {
                lastBitmap = result;
                lastFile = new java.io.File(finished.resultPath);
                showResult(result);
                showResultCard(true);
            }
        }
        setRecordText(recordForJob(finished));
        showProgress(finished.message);
        job = null;
    }

    private void finishGeneration(int id, String message) {
        if (generationId == id) {
            busy = false;
            ticker.removeCallbacksAndMessages(null);
            generateButton.setEnabled(ImageEngine.readyFor(this, inputBitmap != null));
            cancelButton.setVisibility(View.GONE);
            busyBar.setVisibility(View.GONE);
        }
        showProgress(message);
    }

    private void cancelGeneration() {
        ImageJobs.Job active = job;
        if (active != null) {
            ImageJobs.cancel(this, active.cardId);
            progressText.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
            progressText.setVisibility(View.VISIBLE);
            return;
        }
        if (!busy) return;
        cancelledId = generationId;
        ImageEngine.cancelGeneration();
        progressText.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
        progressText.setVisibility(View.VISIBLE);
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

    /** 사진 유무에 따라 지시 안내·예시·버튼 문구를 바꾼다. */
    private void refreshModeUi() {
        boolean hasPhoto = inputBitmap != null;
        instructionLabel.setText(hasPhoto ? "이 사진을 어떻게 바꿀까요?" : "무엇을 그려드릴까요?");
        promptView.setHint(hasPhoto
                ? "예: 배경을 바닷가로 바꿔줘 / 웃는 표정으로 바꿔줘 / 옆 사람 지워줘"
                : "예: 창가에 앉은 귀여운 고양이 / 노을 지는 바닷가 마을");
        generateButton.setText(hasPhoto ? "지시대로 사진 수정하기" : "말한 대로 그려주기");
        strengthSection.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        editModeRow.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        if (editModeRow.getChildCount() > 0) {
            View child = editModeRow.getChildAt(0);
            warmPill((Button) child, true);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            child.setLayoutParams(bp);
        }
        removePhotoButton.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        refreshPhotoUi();
        // 167: 목적이 바뀌면 필요한 모델·받기 버튼·실행 가능 여부도 함께 바뀐다.
        refreshStatus();
        ImageEngine.preloadAsyncFor(this, hasPhoto);
    }

    private void refreshStrengthLabel() {
        strengthLabel.setText("바꾸는 정도 " + strengthBar.getProgress() + "%");
        if (strengthHint != null) {
            strengthHint.setText("빨간 영역(바꿀 곳)만 바뀌고 나머지는 원본 그대로예요. "
                    + "정도를 높이면 영역 안이 더 크게 바뀌어요.");
        }
    }

    private void removePhoto() {
        inputBitmap = null;
        inputView.setPhoto(null);
        refreshModeUi();
        if (ImageEngine.readyFor(this, false)) {
            setStatus("사진을 뺐어요. 말한 내용을 그림으로 그려줄게요.");
        }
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
            examplePreview.setVisibility(View.VISIBLE);
            String desc = ExampleClothing.describe(this, exampleBitmap);
            String reading = ExampleClothing.describeKorean(exampleBitmap);
            exampleStatus.setText(desc.isEmpty()
                    ? "참고 옷 사진이 첨부돼 있어요. 폰 안에만 보관해요."
                    : "참고 옷 사진이 첨부돼 있어요."
                    + (reading.isEmpty() ? "" : "\n옷 분석: " + reading)
                    + "\n(폰 안에서만 읽어요)");
        } else {
            examplePreview.setImageBitmap(null);
            examplePreview.setVisibility(View.GONE);
            exampleStatus.setText("첨부하면 참고 옷의 색을 비슷하게 맞춰요. 참고 사진도 폰 안에만 둬요.");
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
            refreshModeUi();
            if (ImageEngine.readyFor(this, true)) {
                setStatus("사진을 넣었어요. 어떻게 바꿀지 말로 적어주세요.");
            }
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refreshFaceButtons() {
        for (int i = 0; i < faceButtons.size(); i++) {
            boolean sel = (i == 0) == keepFace;
            warmPill(faceButtons.get(i), sel);
        }
    }
}
