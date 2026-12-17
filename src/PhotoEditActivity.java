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

/** 사진 AI 수정 화면. 스타일 프리셋이 아니라 말로 지시해서 실제 사진을 수정한다. */
public final class PhotoEditActivity extends Activity {
    private static final int REQUEST_PICK_PHOTO = 77;
    private static final int REQUEST_CAMERA = 78;
    private static final int REQUEST_PICK_EXAMPLE = 79;

    private MaskEditorView preview;
    private boolean serverMode = false;
    private TextView statusView;
    private TextView strengthLabel;
    private EditText promptView;
    private SeekBar strengthBar;
    private Button convertButton;
    private Button refWearButton;
    private boolean keepFace = true;
    private final java.util.List<Button> faceButtons = new java.util.ArrayList<>();
    private Bitmap current;
    private Bitmap exampleBitmap;
    private ImageView examplePreview;
    private TextView exampleStatus;
    private TextView englishPromptView;
    private volatile boolean busy = false;
    private AgentDb db;
    private Button cancelButton;
    private android.widget.ProgressBar busyBar;
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile int generationId = 0;
    private volatile int cancelledId = -1;
    private volatile long generationStartMs = 0L;
    private volatile String stepText = "";
    private volatile String currentGenerationId = "";
    /** v0.10.28(103): 화면이 보고 있는 이미지 작업(레지스트리). 화면을 나가도 이 작업은 계속 돈다. */
    private ImageJobs.Job job;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        buildUi();
        // 예전 스타일 지정으로 열렸으면 지시 문장으로 바꿔 채워준다.
        String style = getIntent() == null ? null : getIntent().getStringExtra("style");
        if (style != null) {
            java.util.Map<String, String> legacy = new java.util.HashMap<>();
            legacy.put("anime", "애니메이션풍으로 바꿔줘");
            legacy.put("illustration", "일러스트풍으로 바꿔줘");
            legacy.put("watercolor", "수채화풍으로 바꿔줘");
            legacy.put("photo", "실사 사진처럼 자연스럽게 보정해줘");
            String instruction = legacy.get(style);
            if (instruction != null) promptView.setText(instruction);
        }
        String initial = getIntent() == null ? null : getIntent().getStringExtra("prompt");
        if (initial != null && !initial.trim().isEmpty()) promptView.setText(initial.trim());
        refreshStatus();
        String crashNotice = ImageEngine.checkPreviousCrash(this);
        if (crashNotice != null) statusView.setText(crashNotice);
        // v0.10.28(103): 돌고 있는 작업이나 방금 끝난 결과를 화면에 복원한다.
        resumeJob();
        // 사진 화면 진입 시 이미지 모델을 미리 열어 생성 시작 로드를 줄인다.
        ImageEngine.preloadAsyncFor(this, true);
    }

    /** 화면을 나갔다 다시 들어와도 진행 n/12·취소·결과가 그대로 보이게 복원한다. */
    private void resumeJob() {
        ImageJobs.Job active = ImageJobs.runningFor(ImageJobs.KIND_PHOTO);
        if (active != null) {
            job = active;
            if (current == null) {
                Bitmap source = ImageJobs.loadBitmap(active.sourcePath, 1600);
                if (source != null) {
                    current = source;
                    preview.setPhoto(source);
                }
            }
            bindRunning();
            statusView.setText("돌고 있는 사진 수정 작업이에요. 진행 상황은 아래에 표시돼요.");
            return;
        }
        ImageJobs.Job last = ImageJobs.lastFor(this, ImageJobs.KIND_PHOTO);
        if (last == null || last.endedAt <= 0L) return;
        if (ImageJobs.STATUS_DONE.equals(last.status) && current == null) {
            Bitmap result = ImageJobs.loadBitmap(last.resultPath, 1600);
            if (result != null) {
                current = result;
                preview.setPhoto(result);
                statusView.setText("지난 사진 수정 결과예요.\n" + shortLine(last.message)
                        + "\n새로 하려면 사진을 다시 골라주세요.");
                if (!last.englishPrompt.isEmpty()) {
                    englishPromptView.setText("그림 설명: " + last.englishPrompt);
                    englishPromptView.setVisibility(android.view.View.VISIBLE);
                }
                return;
            }
        }
        if (!ImageJobs.STATUS_DONE.equals(last.status)) {
            String line = shortLine(last.message);
            // 125: 앱이 끊겨 중단된 작업이면 채팅 카드에서 바로 다시 돌릴 수 있다고 알린다.
            if (ImageJobs.STATUS_INTERRUPTED.equals(last.status)
                    && ImageResume.canResume(this, last.cardId)) {
                line = line + "\n채팅의 작업 카드에서 ‘다시 이어서 돌리기’를 누르면 같은 사진·지시로 처음부터 다시 돌려요.";
            }
            statusView.setText(line);
        }
    }

    private String shortLine(String text) {
        if (text == null) return "";
        String line = text.trim();
        return line.length() > 400 ? line.substring(0, 400) + "…" : line;
    }

    private void bindRunning() {
        busy = true;
        convertButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        startTicker(0);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiTheme.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(UiTheme.BG);

        TextView title = new TextView(this);
        title.setText("사진 AI 수정");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("사진을 고르고 지시만 하면 콜라가 얼굴·옷 영역을 자동으로 인식해 휴대폰 안에서 수정해요. 얼굴 그대로가 기본이에요.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(UiTheme.MUTED);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        preview = new MaskEditorView(this);
        preview.setBackground(UiTheme.card(this)); UiTheme.roundedClip(preview, 20);
        preview.setMinimumHeight(dp(260));
        root.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout pickRow = row();
        pickRow.addView(button("사진 선택", v -> pickPhoto()));
        pickRow.addView(button("촬영하기", v -> takePhoto()));
        root.addView(pickRow);

        // 예시 옷 사진칸(선택): 다른 사람 옷 캡처를 첨부하면 그 옷 색을 참고한다.
        // 사진은 폰 안에만 보관하고 밖으로 올리지 않는다.
        TextView exampleLabel = label("참고 옷 사진 (선택)");
        exampleLabel.setTextColor(Color.WHITE);
        exampleLabel.setTextSize(15);
        exampleLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(exampleLabel);
        examplePreview = new ImageView(this);
        examplePreview.setAdjustViewBounds(true);
        examplePreview.setMaxHeight(dp(160));
        examplePreview.setVisibility(android.view.View.GONE);
        root.addView(examplePreview);
        exampleStatus = new TextView(this);
        exampleStatus.setTextColor(UiTheme.FAINT);
        exampleStatus.setTextSize(12);
        exampleStatus.setText("첨부하면 참고 옷의 색을 참고해 비슷한 색으로 바꿔요. 참고 사진은 폰 안에만 두고 밖으로 올리지 않아요.");
        root.addView(exampleStatus);
        LinearLayout exampleRow = row();
        exampleRow.addView(button("참고 옷 사진 첨부", v -> pickExample()));
        exampleRow.addView(button("참고 지우기", v -> clearExample()));
        root.addView(exampleRow);
        restoreExample();


        LinearLayout modeRow = row();
        modeRow.addView(button("폰에서 수정 (무료)", v -> {
            serverMode = false;
            statusView.setText("폰에서 수정해요. 사진이 휴대폰 밖으로 나가지 않아요.");
        }));
        // 유료 서버 편집 버튼은 기본 화면에서 숨긴다.
        root.addView(modeRow);

        TextView instructionLabel = label("이 사진을 어떻게 바꿀까요?");
        instructionLabel.setTextColor(Color.WHITE);
        instructionLabel.setTextSize(17);
        instructionLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(instructionLabel);

        promptView = new EditText(this);
        promptView.setHint("예: 배경을 바닷가로 바꿔줘 / 웃는 표정으로 바꿔줘 / 옆 사람 지워줘");
        promptView.setTextColor(Color.WHITE);
        promptView.setTextSize(17);
        promptView.setHintTextColor(UiTheme.FAINT);
        UiTheme.input(promptView);
        promptView.setPadding(dp(14), dp(14), dp(14), dp(14));
        promptView.setMinLines(3);
        promptView.setGravity(android.view.Gravity.TOP);
        LinearLayout.LayoutParams promptParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        promptParams.setMargins(0, dp(8), 0, 0);
        promptView.setLayoutParams(promptParams);
        root.addView(promptView);

        // 178: 참고 옷 사진처럼 입히는 실행 버튼(이미지 AI 화면과 동일 동작).
        refWearButton = new Button(this);
        refWearButton.setText(RefWear.BUTTON_LABEL);
        refWearButton.setAllCaps(false);
        refWearButton.setTextSize(16);
        refWearButton.setOnClickListener(v -> wearReference());
        LinearLayout.LayoutParams refParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refParams.setMargins(0, dp(10), 0, 0);
        refWearButton.setLayoutParams(refParams);
        UiTheme.secondary(refWearButton);
        root.addView(refWearButton);

        englishPromptView = new TextView(this);
        englishPromptView.setTextColor(UiTheme.FAINT);
        englishPromptView.setTextSize(12);
        englishPromptView.setPadding(0, dp(6), 0, 0);
        englishPromptView.setVisibility(android.view.View.GONE);
        root.addView(englishPromptView);

        // 113: 예시문 버튼 6개 제거(승운님 지시).

        strengthLabel = label("");
        root.addView(strengthLabel);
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
        root.addView(strengthBar);
        refreshStrengthLabel();


        // 113: 옷 스타일 선택 UI 제거(승운님 지시). 기본 깊은 V넥 레이스 경로 고정, 얼굴 선택만 유지.
        keepFace = getSharedPreferences("photo_edit", MODE_PRIVATE).getBoolean("keepFace", true);
        TextView faceLabel = new TextView(this);
        faceLabel.setText("얼굴");
        faceLabel.setTextColor(UiTheme.MUTED);
        faceLabel.setPadding(0, dp(10), 0, dp(4));
        root.addView(faceLabel);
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
        root.addView(faceRow);
        refreshFaceButtons();

        convertButton = new Button(this);
        convertButton.setText("지시대로 사진 수정하기");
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
        cancelButton.setText("취소하기");
        cancelButton.setAllCaps(false);
        cancelButton.setVisibility(android.view.View.GONE);
        cancelButton.setOnClickListener(v -> cancelGeneration());
        root.addView(cancelButton);

        statusView = new TextView(this);
        statusView.setTextColor(Color.rgb(232, 197, 150));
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
        view.setTextColor(UiTheme.MUTED);
        view.setPadding(0, dp(16), 0, dp(4));
        return view;
    }

    private void applyAutoMask() {
        if (current == null) return;
        String instruction = promptView == null ? "" : promptView.getText().toString().trim();
        Bitmap source = current;
        new Thread(() -> {
            try {
                Bitmap mask = ImageEngine.autoMask(this, source, instruction);
                runOnUiThread(() -> {
                    preview.setMask(mask);
                    preview.setEraseMode(false);
                    preview.setEditingEnabled(false);
                    if (statusView != null) {
                        statusView.setText("자동 인식으로 바꿀 영역을 잡았어요. 지시만 하면 돼요.");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (statusView != null) statusView.setText(e.getMessage());
                });
            }
        }, "cola-auto-seg").start();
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

    private void confirmServerEdit(String instruction) {
        if (PhotoPrivacy.isSensitive(instruction)) {
            statusView.setText("민감한 사진으로 보여 서버로 보내지 않았어요. 폰에서 수정으로 해주세요.");
            return;
        }
        if (!ServerImageEdit.keyReady(this)) {
            statusView.setText("서버 편집에는 Gemini 키가 필요해요. 설정에서 본인 계정 키를 넣어주세요. "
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
        if (busy || current == null) return;
        Bitmap source = current;
        final int id = ++generationId;
        busy = true;
        generationStartMs = System.currentTimeMillis();
        convertButton.setEnabled(false);
        cancelButton.setVisibility(android.view.View.VISIBLE);
        busyBar.setVisibility(android.view.View.VISIBLE);
        statusView.setText("서버 편집을 시작했어요…");
        currentGenerationId = "img-" + System.currentTimeMillis() + "-" + id;
        startTicker(id);
        new Thread(() -> {
            try {
                Bitmap result = ServerImageEdit.edit(this, source, instruction);
                long seconds = Math.max(1L, (System.currentTimeMillis() - generationStartMs) / 1000L);
                // 화면이 나가 있어도 결과 사진이 채팅 카드로 도착하게 먼저 남긴다.
                if (cancelledId == id) {
                    ImageResultCards.cancelled(this, currentGenerationId, -1L, "사진 수정",
                            ImageEngine.lastDiagnostic);
                } else {
                    java.io.File saved = ImageResultCards.saveResultBitmap(
                            this, currentGenerationId, result);
                    ImageResultCards.complete(this, currentGenerationId, -1L, "사진 수정",
                            "수정 완성했어요. " + seconds + "초 걸렸어요."
                                    + (ImageEngine.lastDiagnostic.isEmpty() ? ""
                                            : "\n" + ImageEngine.lastDiagnostic), saved);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (cancelledId == id) {
                        finishGeneration(id, "취소해서 결과를 버렸어요.");
                        return;
                    }
                    current = result;
                    preview.setPhoto(result);
                    db.audit("photo_server_edited", "instruction_edit");
                    finishGeneration(id, "서버 편집 완성했어요. " + seconds
                            + "초 걸렸어요. 저장·공유로 갤러리에 남길 수 있어요.");
                });
            } catch (Throwable e) {
                String reason = e.getMessage() == null ? "" : e.getMessage();
                runOnUiThread(() -> finishGeneration(id, reason));
            }
        }, "cola-photo-server-edit").start();
    }

    private void refreshStrengthLabel() {
        strengthLabel.setText("바꾸는 정도 " + strengthBar.getProgress() + "%"
                + "\n빨간 영역만 바뀌고 나머지는 원본 픽셀 그대로예요.");
    }

    private void refreshStatus() {
        if (statusView == null) return;
        if (!ImageEngine.readyFor(this, true)) {
            statusView.setText("사진 수정 전용 모델이 아직 없어요. 수정을 누르면 받는 화면으로 안내할게요. (SD1.5 인페인팅 약 1.75GB, 한 번만 받아요)");
        } else if (current == null) {
            statusView.setText("사진을 선택하거나 촬영해 주세요.");
        } else {
            statusView.setText("준비됐어요. 어떻게 바꿀지 적고 지시대로 사진 수정하기를 눌러주세요.");
        }
    }

    private void pickPhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(intent, REQUEST_PICK_PHOTO);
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
            String desc = ExampleClothing.describe(this, exampleBitmap);
            String reading = ExampleClothing.describeKorean(exampleBitmap);
            exampleStatus.setText(desc.isEmpty()
                    ? "참고 옷 사진이 첨부돼 있어요. 폰 안에만 보관해요."
                    : "참고 옷 사진이 첨부돼 있어요."
                    + (reading.isEmpty() ? "" : "\n옷 분석: " + reading)
                    + "\n(폰 안에서만 읽어요)");
        } else {
            examplePreview.setImageBitmap(null);
            examplePreview.setVisibility(android.view.View.GONE);
            exampleStatus.setText("첨부하면 참고 옷의 색을 참고해 비슷한 색으로 바꿔요. 참고 사진은 폰 안에만 두고 밖으로 올리지 않아요.");
        }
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
            current = scaleDown(bitmap, 1600);
            preview.setPhoto(current);
            applyAutoMask();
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

    /** 178: "참고 옷처럼 입기" 버튼. 누락이면 안내하고 해당 선택으로 잇는다. */
    private void wearReference() {
        int decision = RefWear.decide(current != null, exampleBitmap != null,
                busy || ImageJobs.isRunning() || ImageEngine.isGenerating());
        if (decision != RefWear.START) {
            String message = RefWear.messageFor(decision);
            statusView.setText(message);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            if (decision == RefWear.NEED_SOURCE) pickPhoto();
            else if (decision == RefWear.NEED_EXAMPLE) pickExample();
            return;
        }
        convert(true);
    }

    private void convert() {
        convert(false);
    }

    private void convert(boolean refButton) {
        if (busy) return;
        if (!ImageEngine.img2imgSupported()) {
            statusView.setText(ImageEngine.IMG2IMG_UNSUPPORTED_MESSAGE);
            return;
        }
        if (ImageEngine.isGenerating()) {
            statusView.setText("이전 작업이 아직 엔진에서 끝나지 않았어요. 잠시 뒤 다시 눌러주세요.");
            return;
        }
        if (!requirePhoto()) return;
        String instruction = refButton
                ? RefWear.mergeInstruction(promptView.getText().toString())
                : promptView.getText().toString().trim();
        if (instruction.isEmpty()) {
            statusView.setText("이 사진을 어떻게 바꿀까요? 예: 배경을 바닷가로 바꿔줘, 웃는 표정으로 바꿔줘");
            promptView.requestFocus();
            return;
        }
        if (serverMode && !refButton) {
            confirmServerEdit(instruction);
            return;
        }
        if (!ImageEngine.readyFor(this, true)) {
            Toast.makeText(this, "먼저 이미지 모델을 받아주세요.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, ImageAiActivity.class));
            return;
        }
        float strength = strengthBar.getProgress() / 100f;
        Bitmap source = current;
        Bitmap mask = preview.maskBitmap();
        boolean userEdited = preview.userEditedMask() && mask != null && !maskIsEmpty(mask);
        englishPromptView.setVisibility(android.view.View.GONE);
        // v0.10.28(103): 생성은 Activity가 아니라 ImageJobs(프로세스 공용)에서 돈다.
        // 화면을 나갔다 들어와도 n/12·취소·결과가 그대로 남고, 채팅은 이 상태로 즉답한다.
        String exampleDesc = exampleBitmap == null ? "" : ExampleClothing.describe(this, exampleBitmap);
        job = ImageJobs.start(this, ImageJobs.KIND_PHOTO, source, mask, userEdited,
                instruction, 0, keepFace, strength, exampleDesc, refButton);
        if (job == null) {
            statusView.setText("이미 다른 이미지 작업이 돌고 있어요. 그 작업이 끝난 뒤에 다시 눌러주세요.");
            return;
        }
        statusView.setText(refButton ? "참고 옷처럼 입히기를 시작했어요…" : "지시대로 사진 수정을 시작했어요…");
        bindRunning();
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
                long eta = ImageEngine.estimatedSecondsFor(PhotoEditActivity.this, true);
                long remaining = ImageEngine.estimatedRemainingSeconds();
                String etaText = remaining >= 0L ? "약 " + remaining + "초 남음"
                        : "약 " + eta + "초 예상";
                statusView.setText("사진 수정 중이에요… " + elapsed + "초 경과 · " + etaText + step
                        + "\n완성도를 위해 오래 걸려도 진행 중이면 계속해요. 취소 버튼으로 언제든 멈출 수 있어요.");
                ticker.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    /** 진행 중 카드·화면에 보이는 실제 상태(엔진이 읽은 스텝을 그대로 쓴다). */
    private void showJobProgress(ImageJobs.Job active) {
        long elapsed = ImageEngine.isGenerating()
                ? ImageEngine.generationElapsedSeconds() : active.elapsedSeconds();
        String phase = ImageEngine.generationPhaseLabel();
        String stepInfo = ImageEngine.progressText();
        if (stepInfo.isEmpty()) stepInfo = active.stepText;
        String step = (phase.isEmpty() ? "" : " · " + phase + " 단계")
                + (stepInfo.isEmpty() ? "" : " · " + stepInfo);
        long remain = ImageEngine.remainingSecondsEstimate();
        statusView.setText("사진 수정 중이에요… " + elapsed + "초 경과" + step
                + (remain > 0 ? " · 남은 약 " + remain + "초" : "")
                + (remain > 0
                        ? "\n진행이 보이는 동안은 끝까지 기다려 주세요. 취소 버튼으로 언제든 멈출 수 있어요."
                        : "\n처음에는 모델을 불러오고 3스텝을 지나야 남은 시간이 잡혀요. 취소 버튼으로 언제든 멈출 수 있어요."));
        if (englishPromptView.getVisibility() != android.view.View.VISIBLE
                && active.englishPrompt != null && !active.englishPrompt.isEmpty()) {
            englishPromptView.setText("그림 설명: " + active.englishPrompt);
            englishPromptView.setVisibility(android.view.View.VISIBLE);
        }
    }

    /** 끝난 작업을 화면에 마감한다. 결과 사진은 파일에서 다시 읽어 보여준다. */
    private void applyFinished(ImageJobs.Job finished) {
        ticker.removeCallbacksAndMessages(null);
        busy = false;
        convertButton.setEnabled(true);
        cancelButton.setVisibility(android.view.View.GONE);
        busyBar.setVisibility(android.view.View.GONE);
        if (ImageJobs.STATUS_DONE.equals(finished.status)) {
            Bitmap result = ImageJobs.loadBitmap(finished.resultPath, 1600);
            if (result != null) {
                current = result;
                preview.setPhoto(result);
                try { db.audit("photo_ai_edited", "instruction_edit"); } catch (Throwable ignored) {}
            }
        }
        statusView.setText(shortLine(finished.message));
        if (englishPromptView.getVisibility() != android.view.View.VISIBLE
                && finished.englishPrompt != null && !finished.englishPrompt.isEmpty()) {
            englishPromptView.setText("그림 설명: " + finished.englishPrompt);
            englishPromptView.setVisibility(android.view.View.VISIBLE);
        }
        job = null;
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
        ImageJobs.Job active = job;
        if (active != null) {
            ImageJobs.cancel(this, active.cardId);
            statusView.setText("취소 요청을 보냈어요. 엔진이 멈추는 중이에요…");
            return;
        }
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
        preview.setPhoto(current);
    }

    private void cropSquare() {
        if (!requirePhoto()) return;
        int size = Math.min(current.getWidth(), current.getHeight());
        current = Bitmap.createBitmap(current,
                (current.getWidth() - size) / 2, (current.getHeight() - size) / 2, size, size);
        preview.setPhoto(current);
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
        // 디자인 통일: 아래에서 UiTheme 적용
        Button button = new Button(this);
        button.setText(text);
        if (text.contains("수정하기")) UiTheme.primary(button); else UiTheme.secondary(button);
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

    private void refreshFaceButtons() {
        for (int i = 0; i < faceButtons.size(); i++) {
            boolean sel = (i == 0) == keepFace;
            if (sel) UiTheme.selected(faceButtons.get(i));
            else UiTheme.chip(faceButtons.get(i));
            faceButtons.get(i).setTextSize(13);
        }
    }
}
