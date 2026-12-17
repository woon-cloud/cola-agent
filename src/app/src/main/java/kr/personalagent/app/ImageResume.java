package kr.personalagent.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 125: 중단된 이미지 작업(사진 수정·이미지 수정·그림 그리기)의 **요청을 남겨 두었다가
 * 처음부터 다시 돌리는** 재개 저장소.
 *
 * 왜 0스텝부터인가 — 온디바이스 엔진(libcola_sd.so)의 공개 API에는 스텝 중간 latent를
 * 저장·복원하는 함수가 없다. 있는 것은 sd_ctx_create/free·sd_cancel_generation·
 * sd_ctx_set_progress_callback·sd_tensor_save(텐서 직렬화)까지이고, 반쯤 그려진 latent를
 * 샘플러에 되돌려 넣는 길(sd_ctx_set_latent 같은 것)이 없어서 끊긴 스텝에서 이어 그릴 수는
 * 없다. 그래서 재개는 "끊긴 그 요청(원본·마스크·지시·옵션)을 그대로 다시 0스텝부터"가
 * 이 엔진에서 확실한 유일한 방법이다.
 *
 * 재개 대상은 **비자발적 중단**(앱 종료·업데이트로 프로세스가 죽음)만이다.
 * 사용자가 직접 누른 취소·중지·앱 종료 버튼은 기록을 지워 재개하지 않는다.
 *
 * 남기는 것: 두 경로 모두 카드 번호(cardId)로 묶는다.
 *  - photo: 사진 수정 화면·이미지 AI 화면(ImageJobs) — 원본·마스크 사본, 지시, 강도,
 *           얼굴 유지, 참고 옷 설명, 스타일 번호.
 *  - chat : 채팅으로 시킨 사진 수정(PhotoEditWorker) — pending_photo.jpg 한 장과 지시.
 */
public final class ImageResume {

    /** 카드의 '다시 이어서 돌리기'가 시작됐다. MainActivity가 받아 채팅을 새로 그린다. */
    public static final String ACTION_IMAGE_RESUME_STARTED =
            "kr.personalagent.app.IMAGE_RESUME_STARTED";

    private static final String PREFS = "image_resume";
    private static final String KEY_PHOTO = "photo";
    private static final String KEY_CHAT = "chat";

    private static final String STATE_RUNNING = "running";
    private static final String STATE_INTERRUPTED = "interrupted";

    /** 남겨 둔 요청의 수명. 이보다 오래된 요청은 지우고 재개하지 않는다. */
    public static final long TTL_MS = 6L * 60L * 60L * 1000L;
    /** 앱을 다시 열었을 때 저절로 다시 돌리는 건 이 시간 안에 끊긴 것만. */
    public static final long AUTO_TTL_MS = 60L * 60L * 1000L;

    /** 자동 재개는 프로세스당 한 번만 시도한다(같은 요청으로 계속 되살아나지 않게). */
    private static boolean autoCheckedThisProcess = false;

    private ImageResume() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 재개용 사본 폴더. getCacheDir가 아니라 filesDir라서 시스템 캐시 정리에 지워지지 않는다. */
    private static File dir(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "image_resume");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** 재개용 사본을 남긴다. 실패하면 빈 문자열. */
    public static String saveCopy(Context context, Bitmap bitmap, String name,
                                  Bitmap.CompressFormat format) {
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) return "";
        try {
            boolean png = format == Bitmap.CompressFormat.PNG;
            File file = new File(dir(context), name + (png ? ".png" : ".jpg"));
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!bitmap.compress(format, png ? 100 : 95, out)) return "";
            }
            return file.getAbsolutePath();
        } catch (Throwable e) {
            return "";
        }
    }

    // ── 남기기 ──────────────────────────────────────────────

    /** 사진 수정 화면(ImageJobs) 작업의 요청을 남긴다. source가 null이면 그림 그리기(글만). */
    public static void recordPhotoStart(Context context, long cardId, String kind,
                                        String instruction, int styleIndex, boolean keepFace,
                                        float strength, String exampleDesc,
                                        String sourcePath, String maskPath, boolean userEditedMask) {
        if (cardId <= 0) return;
        try {
            JSONObject prev = read(prefs(context).getString(KEY_PHOTO, ""));
            boolean keepAuto = prev != null && prev.optLong("cardId", 0L) == cardId
                    && prev.optBoolean("autoTried", false);
            int resumed = prev != null && prev.optLong("cardId", 0L) == cardId
                    ? prev.optInt("resumed", 0) : 0;
            JSONObject o = new JSONObject();
            o.put("v", 1);
            o.put("cardId", cardId);
            o.put("kind", kind == null ? ImageJobs.KIND_PHOTO : kind);
            o.put("instruction", instruction == null ? "" : instruction);
            o.put("styleIndex", styleIndex);
            o.put("keepFace", keepFace);
            o.put("strength", (double) strength);
            o.put("exampleDesc", exampleDesc == null ? "" : exampleDesc);
            o.put("hasSource", sourcePath != null && !sourcePath.isEmpty());
            o.put("sourcePath", sourcePath == null ? "" : sourcePath);
            o.put("maskPath", maskPath == null ? "" : maskPath);
            o.put("userEditedMask", userEditedMask);
            o.put("startedAt", System.currentTimeMillis());
            o.put("state", STATE_RUNNING);
            o.put("autoTried", keepAuto);
            o.put("resumed", resumed);
            prefs(context).edit().putString(KEY_PHOTO, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** 채팅 사진 수정(PhotoEditWorker)의 요청을 남긴다. 원본은 pending_photo.jpg 하나뿐이다. */
    public static void recordChatStart(Context context, long cardId, String instruction) {
        if (cardId <= 0) return;
        try {
            File photo = PhotoEditWorker.pendingPhotoFile(context);
            JSONObject prev = read(prefs(context).getString(KEY_CHAT, ""));
            boolean keepAuto = prev != null && prev.optLong("cardId", 0L) == cardId
                    && prev.optBoolean("autoTried", false);
            int resumed = prev != null && prev.optLong("cardId", 0L) == cardId
                    ? prev.optInt("resumed", 0) : 0;
            JSONObject o = new JSONObject();
            o.put("v", 1);
            o.put("cardId", cardId);
            o.put("instruction", instruction == null ? "" : instruction);
            o.put("startedAt", System.currentTimeMillis());
            o.put("state", STATE_RUNNING);
            o.put("autoTried", keepAuto);
            o.put("resumed", resumed);
            // 다른 사진을 새로 보내면 pending_photo.jpg가 바뀐다. 길이·수정시각으로 구분한다.
            o.put("photoLength", photo.exists() ? photo.length() : 0L);
            o.put("photoModified", photo.exists() ? photo.lastModified() : 0L);
            prefs(context).edit().putString(KEY_CHAT, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** 끝났거나 사용자가 취소한 작업은 남겨 두지 않는다(재개 금지). */
    public static void clearPhoto(Context context, long cardId) {
        JSONObject o = read(prefs(context).getString(KEY_PHOTO, ""));
        if (o == null) return;
        if (cardId > 0 && o.optLong("cardId", 0L) != cardId) return;
        deleteFiles(o);
        prefs(context).edit().remove(KEY_PHOTO).apply();
    }

    public static void clearChat(Context context, long cardId) {
        JSONObject o = read(prefs(context).getString(KEY_CHAT, ""));
        if (o == null) return;
        if (cardId > 0 && o.optLong("cardId", 0L) != cardId) return;
        prefs(context).edit().remove(KEY_CHAT).apply();
    }

    /** 앱이 꺼져 끊겼다고 확인된 순간(ImageJobs.readLast). */
    public static void markInterrupted(Context context, long cardId) {
        JSONObject o = read(prefs(context).getString(KEY_PHOTO, ""));
        if (o == null) return;
        if (cardId > 0 && o.optLong("cardId", 0L) != cardId) return;
        try {
            o.put("state", STATE_INTERRUPTED);
            o.put("interruptedAt", System.currentTimeMillis());
            prefs(context).edit().putString(KEY_PHOTO, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    // ── 읽기 ───────────────────────────────────────────────

    /** 이 카드에 다시 돌릴 요청이 남아 있는지. 상태가 '중단됨'인 카드에 버튼을 붙일 때 쓴다. */
    public static boolean canResume(Context context, long cardId) {
        if (cardId <= 0) return false;
        if (ImageJobs.isRunning() || ImageEngine.isGenerating()) return false;
        return hasRecord(context, cardId);
    }

    /**
     * 128: 다시 돌릴 요청이 남아 있는지만 본다(엔진·실행 상태와 무관).
     * 방금 실패한 작업의 알림에 '다시 시작'을 달지 판단할 때 쓴다.
     */
    /**
     * 167: 이 카드 기록이 사진 수정(원본 있음)인지 그림 그리기인지.
     * 기록이 없거나 채팅 사진 수정이면 true(사진 수정 모델 기준).
     */
    public static boolean recordHasSource(Context context, long cardId) {
        JSONObject photo = validPhoto(context);
        if (photo != null && photo.optLong("cardId", 0L) == cardId) {
            return photo.optBoolean("hasSource", true);
        }
        return true;
    }

    public static boolean hasRecord(Context context, long cardId) {
        if (cardId <= 0) return false;
        JSONObject photo = validPhoto(context);
        if (photo != null && photo.optLong("cardId", 0L) == cardId) return true;
        JSONObject chat = validChat(context);
        return chat != null && chat.optLong("cardId", 0L) == cardId;
    }

    /**
     * 앱을 다시 열었을 때(업데이트 복구 포함) 비자발적으로 끊긴 작업을 한 번만 자동 재개한다.
     * 앱이 다른 작업 중이면 건너뛰고, 이미 한 번 시도했거나 1시간이 지난 요청은 두 번 건드리지 않는다.
     *
     * @return 자동 재개를 시작했으면 true
     */
    public static boolean autoResumeIfNeeded(Context context, boolean appBusy) {
        if (autoCheckedThisProcess) return false;
        if (appBusy) return false;
        autoCheckedThisProcess = true;
        JSONObject photo = validPhoto(context);
        JSONObject target = photo != null ? photo : validChat(context);
        if (target == null) return false;
        String state = target.optString("state", "");
        if (STATE_INTERRUPTED.equals(state) == false && STATE_RUNNING.equals(state) == false) {
            return false;
        }
        long started = target.optLong("startedAt", 0L);
        if (started <= 0L || System.currentTimeMillis() - started > AUTO_TTL_MS) return false;
        if (target.optBoolean("autoTried", false)) return false;
        long cardId = target.optLong("cardId", 0L);
        // 사용자가 취소한 카드를 되살리지 않는다. 카드 상태가 '중단됨'일 때만 자동 재개한다.
        if (!isInterruptedCard(context, cardId)) return false;
        if (photo != null) {
            // 167: 원본 있으면 사진 수정 모델, 없으면(그림 그리기) 일반 모델 기준.
            boolean inpaint = photo.optBoolean("hasSource", true);
            if (!ImageEngine.img2imgSupported()
                    || !ImageEngine.readyFor(context, inpaint)) return false;
            if (ImageJobs.isRunning() || ImageEngine.isGenerating()) return false;
        }
        resumeAsync(context, cardId);
        return true;
    }

    // ── 다시 돌리기 ─────────────────────────────────────────

    /** 버튼·자동 재개 공용. 사진 읽기와 엔진 준비를 스레드에서 하고 결과를 채팅에 남긴다. */
    public static void resumeAsync(final Context context, final long cardId) {
        final Context app = context.getApplicationContext();
        new Thread(() -> resumeNow(app, cardId), "cola-image-resume").start();
    }

    private static void resumeNow(Context app, long cardId) {
        if (ImageJobs.isRunning() || ImageEngine.isGenerating()) {
            note(app, "지금 다른 이미지 작업이 돌고 있어요. 그 작업이 끝난 뒤 카드의 ‘다시 이어서 돌리기’를 눌러주세요.");
            return;
        }
        JSONObject photo = validPhoto(app);
        if (photo != null && photo.optLong("cardId", 0L) == cardId) {
            resumePhoto(app, photo, cardId);
            return;
        }
        JSONObject chat = validChat(app);
        if (chat != null && chat.optLong("cardId", 0L) == cardId) {
            String instruction = chat.optString("instruction", "");
            AgentForegroundService.resumePhotoEdit(app, cardId, instruction);
            markTried(app, KEY_CHAT, cardId);
            note(app, "중단됐던 사진 수정(#" + cardId + ")을 처음부터 다시 돌려요. 멈추려면 카드의 취소를 눌러주세요.");
            broadcast(app);
            return;
        }
        note(app, "다시 돌릴 요청이 남아 있지 않아요. 사진을 다시 보내 주시면 새로 시작할게요.");
    }

    private static void resumePhoto(Context app, JSONObject record, long cardId) {
        boolean hasSource = record.optBoolean("hasSource", true);
        Bitmap source = null;
        if (hasSource) {
            source = ImageJobs.loadBitmap(record.optString("sourcePath", ""), 4096);
            if (source == null) {
                clearPhoto(app, cardId);
                note(app, "남겨 둔 원본 사진을 읽지 못해 다시 돌릴 수 없어요. 사진을 다시 보내 주세요.");
                return;
            }
        }
        boolean userEdited = record.optBoolean("userEditedMask", false);
        String maskPath = record.optString("maskPath", "");
        Bitmap mask = userEdited && !maskPath.isEmpty()
                ? ImageJobs.loadBitmap(maskPath, 4096) : null;
        if (mask == null) userEdited = false;   // 마스크가 사라졌으면 자동 마스크로 다시 잡는다
        ImageJobs.Job job = ImageJobs.restart(app, cardId,
                record.optString("kind", ImageJobs.KIND_PHOTO),
                source, mask, userEdited,
                record.optString("instruction", ""),
                record.optInt("styleIndex", 0),
                record.optBoolean("keepFace", true),
                (float) record.optDouble("strength", 0.95),
                record.optString("exampleDesc", ""));
        if (job == null) {
            note(app, "이미 다른 이미지 작업이 돌고 있어 지금은 다시 시작할 수 없어요. 그 작업이 끝난 뒤 다시 눌러주세요.");
            return;
        }
        saveState(app, KEY_PHOTO, record);
        note(app, "중단됐던 " + job.title + "(#" + cardId + ")을 처음부터 다시 돌려요. 멈추려면 카드의 취소를 눌러주세요.");
        broadcast(app);
    }

    /**
     * 재개 직후 상태를 갱신한다. autoTried는 참으로 두어 자동 재개가 같은 요청을 반복하지 않는다.
     * 주의: 재개한 작업이 run()에서 새 기록을 쓰므로 여기서는 **지금 저장된 기록을 다시 읽어**
     * 고친다(메모리에 들고 있던 옛 객체로 새 기록을 덮어쓰지 않게).
     */
    private static void saveState(Context app, String key, JSONObject record) {
        markTried(app, key, record.optLong("cardId", 0L));
    }

    private static void markTried(Context app, String key, long cardId) {
        JSONObject current = read(prefs(app).getString(key, ""));
        if (current == null) return;
        if (cardId > 0 && current.optLong("cardId", 0L) != cardId) return;
        try {
            current.put("state", STATE_RUNNING);
            current.put("resumed", current.optInt("resumed", 0) + 1);
            current.put("autoTried", true);
            prefs(app).edit().putString(key, current.toString()).apply();
        } catch (Throwable ignored) {}
    }

    // ── 검사 ───────────────────────────────────────────────

    private static JSONObject validPhoto(Context context) {
        JSONObject o = read(prefs(context).getString(KEY_PHOTO, ""));
        if (o == null) return null;
        long started = o.optLong("startedAt", 0L);
        if (started <= 0L || System.currentTimeMillis() - started > TTL_MS) {
            clearPhoto(context, 0L);
            return null;
        }
        if (o.optBoolean("hasSource", true)) {
            String sourcePath = o.optString("sourcePath", "");
            if (sourcePath.isEmpty() || !new File(sourcePath).exists()) {
                clearPhoto(context, 0L);
                return null;
            }
        }
        if (isLiveCard(o.optLong("cardId", 0L))) return null;   // 지금 돌고 있는 바로 그 작업
        return o;
    }

    private static JSONObject validChat(Context context) {
        JSONObject o = read(prefs(context).getString(KEY_CHAT, ""));
        if (o == null) return null;
        long started = o.optLong("startedAt", 0L);
        if (started <= 0L || System.currentTimeMillis() - started > TTL_MS) {
            clearChat(context, 0L);
            return null;
        }
        File photo = PhotoEditWorker.pendingPhotoFile(context);
        if (!photo.exists() || photo.length() == 0L) {
            clearChat(context, 0L);
            return null;
        }
        // 그 뒤에 다른 사진을 새로 보냈다면 예전 요청을 되살리면 엉뚱한 사진이 바뀐다.
        if (o.optLong("photoLength", 0L) != photo.length()
                || o.optLong("photoModified", 0L) != photo.lastModified()) {
            clearChat(context, 0L);
            return null;
        }
        if (isLiveCard(o.optLong("cardId", 0L))) return null;
        return o;
    }

    /** 이 프로세스에서 그 카드 작업이 실제로 돌고 있는지. */
    private static boolean isLiveCard(long cardId) {
        if (cardId <= 0) return false;
        ImageJobs.Job live = ImageJobs.current();
        if (live != null && live.running && live.cardId == cardId) return true;
        return AgentForegroundService.isPhotoEditRunning(cardId);
    }

    /** 카드가 아직 '중단됨'인지. 취소·완료된 카드는 자동 재개 대상이 아니다. */
    private static boolean isInterruptedCard(Context context, long cardId) {
        if (cardId <= 0) return false;
        AgentDb db = null;
        try {
            db = new AgentDb(context);
            String status = WorkCards.read(db, cardId).optString("status", "");
            return ImageJobs.STATUS_INTERRUPTED.equals(status);
        } catch (Throwable e) {
            return false;
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
    }

    private static void deleteFiles(JSONObject record) {
        for (String key : new String[]{"sourcePath", "maskPath"}) {
            String path = record.optString(key, "");
            if (path.isEmpty()) continue;
            try {
                File file = new File(path);
                if (file.exists() && file.getParentFile() != null
                        && "image_resume".equals(file.getParentFile().getName())) {
                    file.delete();
                }
            } catch (Throwable ignored) {}
        }
    }

    private static JSONObject read(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONObject(raw); } catch (Throwable e) { return null; }
    }

    /** 재개 안내는 카드 옆 대화로 남긴다(무슨 일이 일어나는지 소리 없이 지나가지 않게). */
    private static void note(Context app, String text) {
        AgentDb db = null;
        try {
            db = new AgentDb(app);
            db.addMessage("agent", text);
        } catch (Throwable ignored) {
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
    }

    private static void broadcast(Context app) {
        try {
            app.sendBroadcast(new Intent(ACTION_IMAGE_RESUME_STARTED)
                    .setPackage(app.getPackageName()));
        } catch (Throwable ignored) {}
    }
}
