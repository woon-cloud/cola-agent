package kr.personalagent.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 이미지 작업 결과를 채팅 작업 카드(role=work)로 자동 도착시킨다. (Muse 분담 ④)
 *
 * 카드 JSON 형태는 기존 WorkCards와 같은 필드를 써서 MainActivity 렌더링을 그대로 탄다.
 * WorkCards 스키마 자체는 건드리지 않고, generationId 필드만 추가로 실어 중복 카드를 막는다.
 * 피클의 레지스트리(①)가 붙으면 generationId로 이 카드 행을 찾아 이어 쓰면 된다.
 */
public final class ImageResultCards {
    public static final String ACTION_IMAGE_JOB_DONE = "kr.personalagent.app.IMAGE_JOB_DONE";
    public static final String EXTRA_GENERATION_ID = "generation_id";

    private ImageResultCards() {}

    /** 결과 비트맵을 앱 내부 저장소에 남긴다. 갤러리 저장과 별개로 카드 썸네일·열어보기용. */
    public static File saveResultBitmap(Context context, String generationId, Bitmap bitmap) {
        if (bitmap == null) return null;
        try {
            File dir = new File(context.getFilesDir(), "generated");
            if (!dir.exists()) dir.mkdirs();
            String safe = (generationId == null ? "image" : generationId)
                    .replaceAll("[^a-zA-Z0-9_-]", "_");
            File file = new File(dir, safe + ".jpg");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            return file;
        } catch (Throwable e) {
            return null;
        }
    }

    /** generationId가 같은 기존 카드 행 id. 없으면 -1. */
    public static long findCardId(AgentDb db, String generationId) {
        if (db == null || generationId == null || generationId.isEmpty()) return -1L;
        for (String[] item : db.workMessages()) {
            try {
                JSONObject card = new JSONObject(item[1]);
                if (generationId.equals(card.optString("generationId", ""))) {
                    return Long.parseLong(item[0]);
                }
            } catch (Exception ignored) {}
        }
        return -1L;
    }

    /**
     * 완료 카드 도착. 같은 generationId 카드가 이미 있으면 그 행을 갱신하고,
     * existingWorkId(채팅 사진 수정 카드)가 있으면 그 행에 generationId를 붙여 재사용한다.
     */
    public static long complete(Context context, String generationId, long existingWorkId,
                                String title, String summary, File resultFile) {
        return upsert(context, generationId, existingWorkId, title, "완료",
                "결과 사진이 도착했어요.", summary, resultFile);
    }

    /** 실패 카드 도착. 진단 줄을 summary에 그대로 남긴다. */
    public static long fail(Context context, String generationId, long existingWorkId,
                            String title, String failureWithDiagnostic) {
        return upsert(context, generationId, existingWorkId, title, "실패",
                "사진 수정을 마치지 못했어요.", failureWithDiagnostic, null);
    }

    public static long cancelled(Context context, String generationId, long existingWorkId,
                                 String title, String diagnostic) {
        return upsert(context, generationId, existingWorkId, title, "취소됨",
                "승운님이 취소했어요.", diagnostic, null);
    }

    private static synchronized long upsert(Context context, String generationId,
                                            long existingWorkId, String title, String status,
                                            String detail, String summary, File resultFile) {
        Context app = context.getApplicationContext();
        AgentDb db = new AgentDb(app);
        long cardId;
        try {
            cardId = findCardId(db, generationId);
            if (cardId <= 0 && existingWorkId > 0) cardId = existingWorkId;
            JSONObject card = cardId > 0 ? WorkCards.read(db, cardId) : new JSONObject();
            long now = System.currentTimeMillis();
            card.put("title", title == null || title.isEmpty() ? "사진 수정" : title);
            card.put("status", status);
            card.put("detail", detail == null ? "" : detail);
            card.put("summary", summary == null ? "" : summary);
            card.put("generationId", generationId == null ? "" : generationId);
            // 177: 기록 복사용 앱 버전(작업이 끝난 판 기준).
            try {
                UpdateManager versions = new UpdateManager(app);
                card.put("appVersionCode", versions.currentVersionCode());
                card.put("appVersionName", versions.currentVersionName());
            } catch (Throwable ignored) {
            }
            card.put("actualWork", true);
            card.put("toolCount", Math.max(1, card.optInt("toolCount", 0)));
            if (!card.has("events")) card.put("events", new JSONArray());
            if (card.optLong("startedAt", 0) <= 0) card.put("startedAt", now);
            card.put("endedAt", now);
            if (resultFile != null) {
                card.put("fileName", resultFile.getName());
                card.put("filePath", resultFile.getAbsolutePath());
            }
            if (cardId > 0) {
                db.updateMessage(cardId, card.toString());
            } else {
                cardId = db.addMessage("work", card.toString());
            }
        } catch (Throwable e) {
            cardId = existingWorkId;
        } finally {
            db.close();
        }
        // MainActivity가 떠 있으면 바로 새로고침해 카드가 채팅에 도착하게 한다.
        try {
            Intent done = new Intent(ACTION_IMAGE_JOB_DONE)
                    .setPackage(app.getPackageName())
                    .putExtra(EXTRA_GENERATION_ID, generationId)
                    .putExtra(AgentForegroundService.EXTRA_WORK_ID, cardId);
            app.sendBroadcast(done);
        } catch (Throwable ignored) {}
        return cardId;
    }
}
