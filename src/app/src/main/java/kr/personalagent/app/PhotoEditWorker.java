package kr.personalagent.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.File;
import java.io.OutputStream;

/**
 * 채팅 사진 수정 실행 본체.
 * Activity 스레드가 아니라 포그라운드 서비스에서 돌려 앱 화면을 닫아도 이어지게 한다.
 */
public final class PhotoEditWorker {
    public static final long PENDING_PHOTO_TTL_MS = 30L * 60L * 1000L;

    private PhotoEditWorker() {}

    public static File pendingPhotoFile(Context context) {
        return new File(context.getFilesDir(), "pending_photo.jpg");
    }

    public static boolean hasFreshPendingPhoto(Context context) {
        File photo = pendingPhotoFile(context);
        if (!photo.exists() || photo.length() == 0) return false;
        SharedPreferences prefs = context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        long attachedAt = prefs.getLong("pending_photo_at", 0L);
        long age = System.currentTimeMillis() - attachedAt;
        if (attachedAt <= 0 || age < 0 || age > PENDING_PHOTO_TTL_MS) {
            expirePendingPhoto(context);
            return false;
        }
        return true;
    }

    /** 사진 대기를 만료로 표시한다. 수정이 끝나거나 30분이 지나면 바로 만료된다. */
    public static void expirePendingPhoto(Context context) {
        try { pendingPhotoFile(context).delete(); } catch (Throwable ignored) {}
        context.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                .remove("pending_photo_at")
                .putBoolean("pending_photo_expired", true)
                .putLong("pending_photo_expired_at", System.currentTimeMillis())
                .apply();
    }

    public static boolean isPendingPhotoExpired(Context context) {
        return context.getSharedPreferences("owner", Context.MODE_PRIVATE)
                .getBoolean("pending_photo_expired", false);
    }

    public static void markPendingPhotoAttached(Context context) {
        context.getSharedPreferences("owner", Context.MODE_PRIVATE).edit()
                .putLong("pending_photo_at", System.currentTimeMillis())
                .putBoolean("pending_photo_expired", false)
                .remove("pending_photo_expired_at")
                .apply();
    }

    public static boolean isSuccessResult(String result) {
        return result != null && result.contains("저장했어요");
    }

    /** 마지막 성공 결과의 앱 내부 사본. 채팅 카드 썸네일·열어보기용. */
    public static volatile File lastSavedFile = null;

    public static String edit(Context context, String instruction) {
        return edit(context, instruction, null);
    }

    public static String edit(Context context, String instruction,
                              ImageEngine.StepProgress stepProgress) {
        Context app = context.getApplicationContext();
        try {
            Bitmap bitmap = BitmapFactory.decodeFile(pendingPhotoFile(app).getAbsolutePath());
            if (bitmap == null) return "사진을 읽지 못했어요. 다시 보내주세요.";
            boolean simpleOnly = (instruction.contains("밝게") || instruction.contains("어둡게")
                    || instruction.contains("흑백") || instruction.contains("선명")
                    || instruction.contains("또렷") || instruction.contains("따뜻")
                    || instruction.contains("정사각형") || instruction.contains("잘라")
                    || instruction.contains("회전"))
                    && !instruction.contains("배경") && !instruction.contains("표정")
                    && !instruction.contains("옷") && !instruction.contains("사람")
                    && !instruction.contains("애니") && !instruction.contains("일러스트")
                    && !instruction.contains("수채화") && !instruction.contains("AI")
                    && !instruction.contains("카페") && !instruction.contains("바다")
                    && !instruction.contains("계절") && !instruction.contains("분위기");
            if (!simpleOnly) {
                // 엔진 미탑재 기기에서는 뭉개진 안내 대신 전용 안내를 돌려준다.
                if (!ImageEngine.img2imgSupported()) {
                    return ImageEngine.IMG2IMG_UNSUPPORTED_MESSAGE;
                }
                if (!ImageEngine.ready(app)) {
                    return "사진을 AI로 수정하려면 이미지 모델이 필요해요. 이미지 AI 화면에서 사진 수정 전용 모델(약 5.36GB(Klein) 또는 1.75GB(SD))을 한 번 받아주세요. 사진은 그대로 보관해 둘게요.";
                }
                ImagePromptTranslator.Result translated =
                        ImagePromptTranslator.translate(app, instruction, true);
                float strength = 0.95f;
                if (instruction.contains("배경") || instruction.contains("계절")
                        || instruction.contains("카페") || instruction.contains("바다")
                        || instruction.contains("애니") || instruction.contains("일러스트")
                        || instruction.contains("수채화") || instruction.contains("분위기")) {
                    strength = 0.85f;
                } else if (instruction.contains("표정") || instruction.contains("옷")
                        || instruction.contains("색")) {
                    strength = 0.95f;
                }
                Bitmap converted = ImageEngine.img2img(
                        app, bitmap, translated.englishPrompt, translated.negativePrompt, strength,
                        stepProgress);
                if (!saveToGallery(app, converted)) return "사진 저장에 실패했어요.";
                expirePendingPhoto(app);
                return "지시대로 수정해서 갤러리 Pictures/콜라에 저장했어요.\n그림 설명 ("
                        + translated.sourceLabel + "): " + translated.englishPrompt
                        + (ImageEngine.lastDiagnostic.isEmpty() ? ""
                                : "\n" + ImageEngine.lastDiagnostic);
            }
            Bitmap result = bitmap;
            if (instruction.contains("정사각형") || instruction.contains("잘라")) {
                int size = Math.min(result.getWidth(), result.getHeight());
                result = Bitmap.createBitmap(result,
                        (result.getWidth() - size) / 2, (result.getHeight() - size) / 2, size, size);
            }
            if (instruction.contains("회전")) {
                Matrix matrix = new Matrix();
                matrix.postRotate(90);
                result = Bitmap.createBitmap(
                        result, 0, 0, result.getWidth(), result.getHeight(), matrix, true);
            }
            float saturation = 1f;
            float contrast = 1f;
            float brightness = 0f;
            if (instruction.contains("밝게")) brightness = 24f;
            if (instruction.contains("어둡게")) brightness = -24f;
            if (instruction.contains("흑백")) saturation = 0f;
            if (instruction.contains("선명") || instruction.contains("또렷")) contrast = 1.2f;
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(saturation);
            float translate = (-0.5f * contrast + 0.5f) * 255f + brightness;
            ColorMatrix contrastMatrix = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, translate,
                    instruction.contains("따뜻") ? 0.08f : 0, contrast, 0, 0, translate,
                    0, 0, instruction.contains("따뜻") ? contrast * 0.92f : contrast, 0, translate,
                    0, 0, 0, 1, 0});
            matrix.postConcat(contrastMatrix);
            Bitmap output = Bitmap.createBitmap(
                    result.getWidth(), result.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColorFilter(new ColorMatrixColorFilter(matrix));
            canvas.drawBitmap(result, 0, 0, paint);
            if (!saveToGallery(app, output)) return "사진 저장에 실패했어요.";
            expirePendingPhoto(app);
            return "사진 수정해서 갤러리 Pictures/콜라에 저장했어요.";
        } catch (Throwable e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            String diag = ImageEngine.lastDiagnostic;
            String diagText = diag.isEmpty() || message.contains("진단:")
                    ? "" : "\n" + diag;
            if (message.contains("시간 초과") || message.contains("멈춘 것 같아")) {
                return "사진 수정을 " + message + diagText + " 답은 나가지 않았어요.";
            }
            if (message.contains("취소")) {
                return "사진 수정을 취소했어요." + diagText + " 답은 나가지 않았어요.";
            }
            return "사진을 수정하지 못했어요. " + message + diagText
                    + " 답은 나가지 않았어요. 사진은 그대로 뒀으니 지시를 조금 바꿔 다시 말해주세요.";
        }
    }

    private static boolean saveToGallery(Context context, Bitmap bitmap) {
        // 채팅 카드용 내부 사본을 먼저 남긴다. 갤러리 저장이 실패해도 카드는 사진을 보여준다.
        lastSavedFile = ImageResultCards.saveResultBitmap(context,
                "chat-photo-" + System.currentTimeMillis(), bitmap);
        String name = "cola-photo-" + System.currentTimeMillis() + ".jpg";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/콜라");
        }
        Uri uri = context.getContentResolver().insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return false;
        try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
            return out != null && bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out);
        } catch (Exception e) {
            return false;
        }
    }
}
