package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 화면(사진 AI 수정·이미지 AI)에서 시작한 이미지 작업의 공용 레지스트리.
 *
 * v0.10.27까지는 생성 스레드가 Activity 안에 있어서, 화면을 나갔다 들어오면
 * 진행 n/12·취소 버튼·결과 사진이 전부 사라졌다. 채팅에서 "어디까지 됐어?"라고
 * 물으면 두뇌가 상태를 알 길이 없어 그럴듯한 말을 지어냈다.
 *
 * v0.10.28(103)부터는 작업 본체가 Activity가 아니라 여기(프로세스 공용)에서 돌고,
 * 같은 상태를 작업 카드(WorkCards)에 적는다. 화면은 다시 열릴 때 여기서 상태를 읽어
 * 진행 스텝·취소·결과를 그대로 복원하고, 채팅은 두뇌 없이 이 상태 문자열로 즉답한다.
 */
public final class ImageJobs {

    public static final String KIND_PHOTO = "photo";
    public static final String KIND_IMAGE = "image";

    public static final String STATUS_RUNNING = "진행 중";
    public static final String STATUS_DONE = "완료";
    public static final String STATUS_FAILED = "실패";
    public static final String STATUS_CANCELLED = "취소됨";
    public static final String STATUS_INTERRUPTED = "중단됨";

    private static final String PREFS = "image_jobs";
    private static final String KEY_LAST = "last_job";
    /** 마지막 작업 상태(결과 복원·상태 즉답)를 언제까지 보여줄지. */
    private static final long LAST_VISIBLE_MS = 24L * 60L * 60L * 1000L;

    private ImageJobs() {}

    /** 진행 중이거나 방금 끝난 이미지 작업 한 건. Activity·채팅이 함께 읽는다. */
    public static final class Job {
        public final long cardId;
        public final String kind;
        public final String title;
        public final String instruction;
        public final long startedAt;

        public volatile boolean running = true;
        public volatile String status = STATUS_RUNNING;
        /** 지금 하고 있는 일: "지시 이해 중" / "모델 준비 중" / "생성 5/12 스텝". */
        public volatile String phaseText = "";
        public volatile String stepText = "";
        public volatile String englishPrompt = "";
        public volatile String message = "";
        public volatile String sourcePath = "";
        public volatile String resultPath = "";
        public volatile int step = 0;
        public volatile int total = 0;
        public volatile long endedAt = 0L;
        /** 177: 기록 복사용 앱 버전. 옛 기록은 0/빈 문자열. */
        public volatile long appVersionCode = 0L;
        public volatile String appVersionName = "";
        volatile Thread runner;

        Job(long cardId, String kind, String title, String instruction, long startedAt) {
            this.cardId = cardId;
            this.kind = kind;
            this.title = title;
            this.instruction = instruction == null ? "" : instruction;
            this.startedAt = startedAt <= 0L ? System.currentTimeMillis() : startedAt;
        }

        public long elapsedSeconds() {
            long end = running ? System.currentTimeMillis() : (endedAt > 0L ? endedAt : System.currentTimeMillis());
            return Math.max(0L, (end - startedAt) / 1000L);
        }
    }

    private static volatile Job current;

    public static Job current() { return current; }

    /** 작업 본체가 도는 스레드인지. 이 스레드만 지시 번역에 두뇌를 쓸 수 있다. */
    public static boolean isJobThread() {
        return JOB_THREAD.equals(Thread.currentThread().getName());
    }

    private static final String JOB_THREAD = "cola-image-job";

    public static boolean isRunning() {
        Job job = current;
        return job != null && job.running;
    }

    /** 이 화면 종류의 작업이 돌고 있으면 그 작업, 아니면 null. */
    public static Job runningFor(String kind) {
        Job job = current;
        if (job == null || !job.running) return null;
        if (kind != null && !kind.isEmpty() && !kind.equals(job.kind)) return null;
        return job;
    }

    /** 화면 재진입용: 살아 있는 작업이 있으면 그 작업, 없으면 저장된 마지막 작업. */
    public static Job lastFor(Context context, String kind) {
        Job job = current;
        if (job != null && (kind == null || kind.isEmpty() || kind.equals(job.kind))) return job;
        return readLast(context, kind);
    }

    /** 최근(기본 30분)에 끝난 이미지 작업. 상태 즉답에 쓴다. */
    public static Job recentImageJob(Context context, long windowMs) {
        Job job = current;
        if (job == null) job = readLast(context, null);
        if (job == null || job.running || job.endedAt <= 0L) return null;
        long age = System.currentTimeMillis() - job.endedAt;
        return age >= 0L && age <= windowMs ? job : null;
    }

    /**
     * 작업을 시작한다. 이미 도는 이미지 작업이 있으면 null을 돌려준다(엔진은 한 번에 하나).
     * 작업 카드를 만들고, 생성은 Activity가 아니라 여기서 도는 스레드에서 한다.
     */
    public static synchronized Job start(Context context, String kind, Bitmap source,
                                         Bitmap mask, boolean userEditedMask,
                                         String instruction, int styleIndex,
                                         boolean keepFace, float strength) {
        return start(context, kind, source, mask, userEditedMask, instruction,
                styleIndex, keepFace, strength, "");
    }

    /** 예시 옷 사진 설명(색 참고 문구)을 함께 받는 시작. 예시 사진 자체는 받지 않는다. */
    public static synchronized Job start(Context context, String kind, Bitmap source,
                                         Bitmap mask, boolean userEditedMask,
                                         String instruction, int styleIndex,
                                         boolean keepFace, float strength,
                                         String exampleDesc) {
        return start(context, kind, source, mask, userEditedMask, instruction,
                styleIndex, keepFace, strength, exampleDesc, false);
    }

    /** 178: "참고 옷처럼 입기" 버튼 실행. 참고옷 모드를 결정적으로 켠다. */
    public static synchronized Job start(Context context, String kind, Bitmap source,
                                         Bitmap mask, boolean userEditedMask,
                                         String instruction, int styleIndex,
                                         boolean keepFace, float strength,
                                         String exampleDesc, boolean refButton) {
        return startJob(context, 0L, kind, source, mask, userEditedMask, instruction,
                styleIndex, keepFace, strength, exampleDesc, refButton);
    }

    /**
     * 125: 앱이 꺼져 중단된 작업을 **같은 카드 행에서** 처음부터 다시 돌린다(0스텝부터).
     * 엔진(.so)에 스텝 중간 latent 저장/복원 API가 없어서 이어 그리기는 불가능하고,
     * 끊긴 요청(원본·마스크·지시·옵션)을 그대로 다시 돌리는 것이 재개다.
     */
    public static synchronized Job restart(Context context, long cardId, String kind,
                                           Bitmap source, Bitmap mask, boolean userEditedMask,
                                           String instruction, int styleIndex,
                                           boolean keepFace, float strength,
                                           String exampleDesc) {
        return startJob(context, cardId, kind, source, mask, userEditedMask, instruction,
                styleIndex, keepFace, strength, exampleDesc, false);
    }

    private static synchronized Job startJob(Context context, long reuseCardId, String kind,
                                             Bitmap source, Bitmap mask, boolean userEditedMask,
                                             String instruction, int styleIndex,
                                             boolean keepFace, float strength,
                                             String exampleDesc, boolean refButton) {
        if (isRunning() || ImageEngine.isGenerating()) return null;
        final Context app = context.getApplicationContext();
        String title = KIND_PHOTO.equals(kind) ? "사진 수정"
                : (source == null ? "그림 그리기" : "이미지 수정");
        String detail = reuseCardId > 0 ? "중단된 작업을 처음부터 다시 돌리고 있어요."
                : KIND_PHOTO.equals(kind) ? "사진을 수정하고 있어요."
                : (source == null ? "그림을 그리고 있어요." : "이미지를 수정하고 있어요.");
        long cardId = reuseCardId;
        AgentDb db = null;
        try {
            db = new AgentDb(app);
            if (cardId > 0) {
                WorkCards.restart(db, cardId, detail);
            } else {
                cardId = WorkCards.create(db, title, detail);
            }
            // 실제 엔진이 도는 작업이라는 표시(완료 뒤 카드에 결과 요약이 보인다).
            WorkCards.markToolExecuted(db, cardId, "이미지 엔진");
        } catch (Throwable ignored) {
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
        final Job job = new Job(cardId, kind, title, instruction, System.currentTimeMillis());
        try {
            UpdateManager versions = new UpdateManager(app);
            job.appVersionCode = versions.currentVersionCode();
            job.appVersionName = versions.currentVersionName();
        } catch (Throwable ignored) {
        }
        current = job;
        final long card = cardId;
        Thread runner = new Thread(() -> run(app, job, card, source, mask, userEditedMask,
                styleIndex, keepFace, strength, exampleDesc, refButton), JOB_THREAD);
        job.runner = runner;
        startKeepAlive(app, job);
        saveLast(app, job);
        runner.start();
        return job;
    }

    /** 카드 번호가 맞을 때만 취소한다. 카드 번호 0 이하면 지금 작업을 취소한다. */
    public static boolean cancel(Context context, long cardId) {
        Job job = current;
        if (job == null || !job.running) return false;
        if (cardId > 0 && job.cardId > 0 && job.cardId != cardId) return false;
        job.status = STATUS_CANCELLED;
        job.message = "승운님이 취소했어요.";
        // 125: 사용자가 직접 멈춘 작업은 재개하지 않는다. 프로세스가 곧 죽어도
        //        남겨 둔 요청을 지워 '저절로 되살아나는' 일이 없게 한다.
        ImageResume.clearPhoto(context, job.cardId);
        ImageEngine.cancelGeneration();
        Thread runner = job.runner;
        if (runner != null) runner.interrupt();
        return true;
    }

    private static void run(Context app, Job job, long cardId, Bitmap source, Bitmap mask,
                            boolean userEditedMask, int styleIndex, boolean keepFace,
                            float strength, String exampleDesc, boolean refButton) {
        AgentDb db = null;
        String message = "";
        boolean success = false;
        try {
            db = new AgentDb(app);
            final AgentDb cardDb = db;

            job.sourcePath = saveBitmap(app, source, "src", Bitmap.CompressFormat.JPEG, 92);
            // 125: 끊겨도 같은 요청을 처음부터 다시 돌릴 수 있게 원본·마스크·지시·옵션을
            //      filesDir에 남긴다(getCacheDir는 시스템이 지울 수 있어 재개용으로 부적합).
            String resumeSource = source == null ? "" : ImageResume.saveCopy(
                    app, source, "src-" + job.cardId, Bitmap.CompressFormat.JPEG);
            String resumeMask = (userEditedMask && mask != null) ? ImageResume.saveCopy(
                    app, mask, "mask-" + job.cardId, Bitmap.CompressFormat.PNG) : "";
            ImageResume.recordPhotoStart(app, job.cardId, job.kind, job.instruction, styleIndex,
                    keepFace, strength, exampleDesc, resumeSource, resumeMask, userEditedMask);
            saveLast(app, job);

            // 카드에는 스텝이 바뀔 때마다 실제 상태를 적는다. 채팅 카드가 이걸 읽어 1초마다 갱신된다.
            Thread cardTicker = new Thread(() -> {
                String lastDetail = "";
                while (job.running) {
                    try {
                        String detail = cardDetail(job);
                        if (!detail.equals(lastDetail)) {
                            lastDetail = detail;
                            setCard(cardDb, cardId, STATUS_RUNNING, detail, null);
                        }
                    } catch (Throwable ignored) {
                    }
                    try { Thread.sleep(700L); }
                    catch (InterruptedException e) { return; }
                }
            }, "cola-image-card");
            cardTicker.setDaemon(true);
            cardTicker.start();

            job.phaseText = "지시 이해 중";
            setCard(cardDb, cardId, STATUS_RUNNING, "말한 지시를 그림 설명으로 바꾸고 있어요.", null);
            ImageEngine.lastRefButton178 = refButton;
            ImagePromptTranslator.Result translated = ImagePromptTranslator.translate(
                    app, job.instruction, source != null,
                    ImagePromptTranslator.STYLE_PROMPTS[clampStyle(styleIndex)],
                    exampleDesc == null ? "" : exampleDesc, refButton);
            String effectivePrompt = translated.englishPrompt == null ? "" : translated.englishPrompt;
            // 115: 참고 사진은 디자인 우선으로 병합한다. 색 프리픽스를 앞에
            // 붙이면(114) white 프롬프트·black lace 네거티브와 충돌해
            // genΔ상이 61.8→33.2로 떨어지고 넥라인이 얕아졌다.
            if (exampleDesc != null && !exampleDesc.trim().isEmpty() && !translated.exampleApplied) {
                effectivePrompt = ImagePromptTranslator.applyExample(
                        effectivePrompt, exampleDesc.trim());
            }
            job.englishPrompt = effectivePrompt;
            ImageEngine.lastExampleDesc = exampleDesc == null ? "" : exampleDesc.trim();
            checkCancelled(job);

            job.phaseText = "모델 준비 중";
            setCard(cardDb, cardId, STATUS_RUNNING, "이미지 모델을 준비하고 있어요.", null);
            ImageEngine.StepProgress progress = (step, total) -> {
                job.step = step;
                job.total = total;
                job.stepText = total > 0 ? "생성 " + step + "/" + total + " 스텝" : "";
                job.phaseText = job.stepText.isEmpty() ? "모델 준비 중" : job.stepText;
                AgentForegroundService.reportImageProgress(app, String.valueOf(job.cardId),
                        step, total, "");
            };
            Bitmap result;
            if (source == null) {
                result = ImageEngine.generate(app, effectivePrompt, progress);
            } else {
                Bitmap useMask = (userEditedMask && mask != null) ? mask
                        : ImageEngine.autoMask(app, source, effectivePrompt);
                result = ImageEngine.inpaint(app, source, useMask, effectivePrompt,
                        translated.negativePrompt, strength, progress, keepFace,
                        translated.pass2);
            }
            checkCancelled(job);
            job.resultPath = saveBitmap(app, result, "result", Bitmap.CompressFormat.PNG, 100);
            success = true;
            long seconds = Math.max(1L, job.elapsedSeconds());
            message = (source == null ? "그림을 완성했어요. " : "사진 수정을 완성했어요. ")
                    + seconds + "초 걸렸어요. 저장·공유로 갤러리에 남길 수 있어요."
                    + (ImageEngine.lastDiagnostic.isEmpty() ? "" : "\n" + ImageEngine.lastDiagnostic);
        } catch (Throwable e) {
            String reason = e.getMessage() == null ? "" : e.getMessage();
            String diag = ImageEngine.lastDiagnostic;
            if (STATUS_CANCELLED.equals(job.status) || reason.contains("취소")) {
                message = "취소해서 결과를 버렸어요. 다시 시도할 수 있어요."
                        + (diag.isEmpty() ? "" : "\n" + diag);
            } else {
                message = (source == null ? "그림을 만들지 못했어요. " : "사진을 수정하지 못했어요. ")
                        + reason
                        + (diag.isEmpty() ? "" : "\n" + diag);
            }
        } finally {
            finish(app, job, db, success, message);
        }
    }

    private static void checkCancelled(Job job) {
        if (STATUS_CANCELLED.equals(job.status)) throw new IllegalStateException("사용자가 취소했어요.");
    }

    private static void finish(Context app, Job job, AgentDb db, boolean success, String message) {
        job.running = false;
        job.endedAt = System.currentTimeMillis();
        job.phaseText = "";
        String cardStatus = cardStatus(db, job.cardId);
        boolean cancelled = STATUS_CANCELLED.equals(job.status)
                || STATUS_CANCELLED.equals(cardStatus) || STATUS_INTERRUPTED.equals(cardStatus);
        String status = success && !cancelled ? STATUS_DONE
                : cancelled ? STATUS_CANCELLED : STATUS_FAILED;
        // 125: 프로세스가 살아 있는 채로 끝났으니 재개용 요청은 남기지 않는다.
        //      (중단은 이 finally를 못 지나므로 기록이 남아 있으면 그게 곧 재개 신호다.)
        // 128: 단, 실패로 끝나 알림에 '다시 시작'을 다는 경우에는 그 요청을 남겨 둔다.
        boolean keepResume = STATUS_FAILED.equals(status) && canRetryLater(app, job.cardId);
        if (keepResume) ImageResume.markInterrupted(app, job.cardId);
        else ImageResume.clearPhoto(app, job.cardId);
        job.status = status;
        if (message == null || message.trim().isEmpty()) {
            message = STATUS_DONE.equals(status) ? job.title + "이 끝났어요."
                    : job.title + "을 마치지 못했어요.";
        }
        job.message = message;
        if (job.resultPath == null) job.resultPath = "";
        // 103 통합 ④: 종료 훅은 Activity finally가 아니라 여기 finish()다.
        // 새 행을 만들지 않고 job.cardId 행을 마감하며, generationId=cardId로
        // 중복을 막고 결과 파일 경로를 같은 카드에 붙인다.
        if (job.cardId > 0) {
            String now = cardStatus(db, job.cardId);
            if (!STATUS_INTERRUPTED.equals(now)) {
                String generationId = String.valueOf(job.cardId);
                java.io.File resultFile = job.resultPath == null || job.resultPath.isEmpty()
                        ? null : new java.io.File(job.resultPath);
                if (STATUS_DONE.equals(status)) {
                    ImageResultCards.complete(app, generationId, job.cardId, job.title,
                            message, resultFile);
                } else if (STATUS_CANCELLED.equals(status)) {
                    ImageResultCards.cancelled(app, generationId, job.cardId, job.title, message);
                } else {
                    ImageResultCards.fail(app, generationId, job.cardId, job.title, message);
                }
            }
        }
        saveLast(app, job);
        // 128: 작업이 끝나면 진행 알림(2003)이 사라진다. 끝난 사실을 상단바·잠금화면에
        //      남기는 알림으로 다시 띄운다(2004 완료 / 2005 중단·취소).
        if (STATUS_DONE.equals(status)) {
            ImageNotices.done(app);
        } else if (STATUS_CANCELLED.equals(status)) {
            ImageNotices.cancelled(app);
        } else {
            ImageNotices.stopped(app, ImageNotices.shortReason(message), job.cardId, keepResume);
        }
        stopKeepAlive(app);
        if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
    }

    /**
     * 128: 실패한 작업을 알림에서 다시 돌릴 수 있는지.
     * 엔진·모델이 준비되어 있고 재개용 요청(원본·지시·옵션)이 남아 있어야 한다.
     */
    private static boolean canRetryLater(Context app, long cardId) {
        try {
            // 167: 재시도 가능 여부는 그 작업 목적 모델 기준으로 본다.
            boolean inpaint = ImageResume.recordHasSource(app, cardId);
            if (!ImageEngine.img2imgSupported()
                    || !ImageEngine.readyFor(app, inpaint)) return false;
        } catch (Throwable e) {
            return false;
        }
        return ImageResume.hasRecord(app, cardId);
    }

    private static int clampStyle(int styleIndex) {
        int max = ImagePromptTranslator.STYLE_PROMPTS.length - 1;
        return Math.max(0, Math.min(max, styleIndex));
    }

    /** 두뇌 없이 답하는 실제 상태 문자열. 모르는 값은 지어내지 않는다. */
    public static String statusLine(Context context) {
        Job running = current;
        if (running != null && running.running) return describe(running);
        if (ImageEngine.isGenerating()) {
            StringBuilder sb = new StringBuilder("이미지 엔진이 마무리 중이에요");
            String step = ImageEngine.progressText();
            if (!step.isEmpty()) sb.append(" · ").append(step);
            long remain = ImageEngine.remainingSecondsEstimate();
            if (remain > 0) sb.append(" · 남은 약 ").append(remain).append("초");
            return sb.toString();
        }
        String cardLine = activeCardLine(context);
        if (cardLine != null) return cardLine;
        Job recent = recentImageJob(context, 24L * 60L * 60L * 1000L);
        if (recent != null) {
            String head = STATUS_DONE.equals(recent.status) ? "마지막 이미지 작업은 완료됐어요"
                    : STATUS_CANCELLED.equals(recent.status) ? "마지막 이미지 작업은 취소됐어요"
                    : STATUS_INTERRUPTED.equals(recent.status) ? "마지막 이미지 작업은 앱이 꺼져 중간에 끊겼어요"
                    : "마지막 이미지 작업은 실패했어요";
            String msg = recent.message == null ? "" : recent.message;
            if (msg.length() > 220) msg = msg.substring(0, 220) + "…";
            return head + (msg.isEmpty() ? "" : "\n" + msg);
        }
        String lastCard = lastImageCardLine(context);
        if (lastCard != null) return lastCard;
        return "지금 도는 이미지 작업은 없어요.";
    }

    /** 이미지 작업 중 두뇌를 못 올렸을 때 대신 하는 답. */
    public static String brainBusyReply(Context context) {
        return "이미지 작업을 하는 동안에는 폰 두뇌를 같이 올리지 않아요(메모리가 겹쳐요).\n"
                + statusLine(context)
                + "\n작업이 끝나면 다시 말해주세요.";
    }

    private static String describe(Job job) {
        StringBuilder sb = new StringBuilder();
        sb.append(job.title).append(" 중이에요 · ")
                .append(duration(job.elapsedSeconds())).append(" 지났어요");
        String step = ImageEngine.progressText();
        if (step.isEmpty()) step = job.stepText;
        if (!step.isEmpty()) {
            sb.append("\n").append(step);
        } else {
            sb.append("\n스텝 수는 아직 안 잡혔어요(")
                    .append(ImageEngine.isGenerating() ? "모델 준비 단계" : "준비 단계").append(")");
        }
        String phase = ImageEngine.generationPhaseLabel();
        if (!phase.isEmpty()) sb.append(" · ").append(phase).append(" 단계");
        long remain = ImageEngine.remainingSecondsEstimate();
        if (remain > 0) sb.append(" · 남은 약 ").append(remain).append("초");
        sb.append("\n멈추려면 \"사진 취소\"라고 하거나 그 화면의 취소 버튼을 눌러주세요.");
        return sb.toString();
    }

    /** 채팅에서 시작한 사진 수정처럼 레지스트리 밖에서 도는 작업도 카드에서 읽어 답한다. */
    private static String activeCardLine(Context context) {
        AgentDb db = null;
        try {
            db = new AgentDb(context);
            java.util.List<String[]> items = db.recentChatItems(200);
            for (int i = items.size() - 1; i >= 0; i--) {
                String[] item = items.get(i);
                if (!"work".equals(item[1])) continue;
                JSONObject card = new JSONObject(item[2]);
                if (!WorkCards.isActive(card.optString("status", ""))) continue;
                String title = card.optString("title", "");
                if (!isImageTitle(title)) continue;
                long started = card.optLong("startedAt", System.currentTimeMillis());
                long sec = Math.max(0L, (System.currentTimeMillis() - started) / 1000L);
                StringBuilder sb = new StringBuilder(title).append(" ")
                        .append(card.optString("status", "진행 중"));
                if (sec >= 2L) sb.append(" · ").append(duration(sec)).append(" 지났어요");
                String step = ImageEngine.progressText();
                if (!step.isEmpty()) sb.append("\n").append(step);
                else if (ImageEngine.isGenerating()) sb.append("\n스텝 수는 아직 안 잡혔어요");
                long remain = ImageEngine.remainingSecondsEstimate();
                if (remain > 0) sb.append(" · 남은 약 ").append(remain).append("초");
                return sb.toString();
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
        return null;
    }

    /** 최근 이미지 작업 카드가 있는지(중단 이유 즉답용). */
    public static boolean hasImageCard(Context context) {
        return lastImageCardLine(context) != null;
    }

    /** 가장 최근 이미지 작업 카드의 상태·이유를 그대로 읽어준다. */
    private static String lastImageCardLine(Context context) {
        AgentDb db = null;
        try {
            db = new AgentDb(context);
            java.util.List<String[]> items = db.recentChatItems(200);
            for (int i = items.size() - 1; i >= 0; i--) {
                String[] item = items.get(i);
                if (!"work".equals(item[1])) continue;
                JSONObject card = new JSONObject(item[2]);
                String title = card.optString("title", "");
                if (!isImageTitle(title)) continue;
                String status = card.optString("status", "");
                String detail = card.optString("detail", "");
                StringBuilder sb = new StringBuilder("마지막 ").append(title)
                        .append(" 작업(#").append(item[0]).append(")은 ")
                        .append(status.isEmpty() ? "상태 기록이 없어요" : status + " 상태예요");
                if (!detail.isEmpty()) sb.append("\n이유: ").append(detail);
                String summary = card.optString("summary", "");
                if (!summary.isEmpty() && !summary.equals(detail)) sb.append("\n").append(summary);
                if (STATUS_INTERRUPTED.equals(status)) {
                    sb.append("\n앱이 꺼지거나 업데이트로 프로세스가 끊기면 이렇게 중단돼요. 다시 시도하면 이어서 할 수 있어요.");
                }
                return sb.toString();
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
        return null;
    }

    public static boolean isImageTitle(String title) {
        if (title == null) return false;
        return title.contains("사진") || title.contains("이미지") || title.contains("그림");
    }

    private static String cardDetail(Job job) {
        StringBuilder sb = new StringBuilder();
        sb.append(job.phaseText == null || job.phaseText.isEmpty()
                ? job.title + " 중" : job.phaseText);
        long sec = job.elapsedSeconds();
        if (sec >= 2L) sb.append(" · ").append(duration(sec)).append(" 지남");
        if (job.total > 0 && job.step > 0 && (job.phaseText == null || !job.phaseText.contains("스텝"))) {
            sb.append(" · ").append(job.step).append("/").append(job.total).append(" 스텝");
        }
        return sb.toString();
    }

    private static String cardStatus(AgentDb db, long cardId) {
        if (db == null || cardId <= 0) return "";
        try {
            return WorkCards.read(db, cardId).optString("status", "");
        } catch (Throwable e) {
            return "";
        }
    }

    private static void setCard(AgentDb db, long cardId, String status, String detail, String summary) {
        if (db == null || cardId <= 0) return;
        try {
            WorkCards.update(db, cardId, status, detail, summary, null);
        } catch (Throwable ignored) {}
    }

    private static String duration(long seconds) {
        if (seconds < 60L) return seconds + "초";
        long min = seconds / 60L;
        long sec = seconds % 60L;
        if (min < 60L) return sec == 0L ? min + "분" : min + "분 " + sec + "초";
        long hour = min / 60L;
        long restMin = min % 60L;
        return restMin == 0L ? hour + "시간" : hour + "시간 " + restMin + "분";
    }

    // ── 저장·복원 ─────────────────────────────────────────────

    private static void saveLast(Context context, Job job) {
        try {
            JSONObject o = new JSONObject();
            o.put("cardId", job.cardId);
            o.put("kind", job.kind);
            o.put("title", job.title);
            o.put("instruction", job.instruction);
            o.put("startedAt", job.startedAt);
            o.put("endedAt", job.endedAt);
            o.put("status", job.status);
            o.put("message", job.message == null ? "" : job.message);
            o.put("englishPrompt", job.englishPrompt == null ? "" : job.englishPrompt);
            o.put("sourcePath", job.sourcePath == null ? "" : job.sourcePath);
            o.put("resultPath", job.resultPath == null ? "" : job.resultPath);
            o.put("appVersionCode", job.appVersionCode);
            o.put("appVersionName", job.appVersionName == null
                    ? "" : job.appVersionName);
            prefs(context).edit().putString(KEY_LAST, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private static Job readLast(Context context, String kind) {
        try {
            String raw = prefs(context).getString(KEY_LAST, "");
            if (raw == null || raw.isEmpty()) return null;
            JSONObject o = new JSONObject(raw);
            String savedKind = o.optString("kind", "");
            if (kind != null && !kind.isEmpty() && !kind.equals(savedKind)) return null;
            long endedAt = o.optLong("endedAt", 0L);
            if (endedAt > 0L && System.currentTimeMillis() - endedAt > LAST_VISIBLE_MS) {
                return null;
            }
            Job job = new Job(o.optLong("cardId", 0L), savedKind,
                    o.optString("title", "이미지 작업"),
                    o.optString("instruction", ""), o.optLong("startedAt", 0L));
            job.endedAt = endedAt;
            job.status = o.optString("status", STATUS_DONE);
            job.message = o.optString("message", "");
            job.englishPrompt = o.optString("englishPrompt", "");
            job.sourcePath = o.optString("sourcePath", "");
            job.resultPath = o.optString("resultPath", "");
            job.appVersionCode = o.optLong("appVersionCode", 0L);
            job.appVersionName = o.optString("appVersionName", "");
            job.running = false;
            if (STATUS_RUNNING.equals(job.status)) {
                // 지금 도는 바로 그 작업이면 중단으로 마감하지 않는다(종류 불일치 오탐 방지).
                Job live = current;
                if (live != null && live.running && live.cardId == job.cardId) return live;
                // 저장은 진행 중인데 살아 있는 작업이 없다 = 그 사이 앱이 꺼졌다.
                job.status = STATUS_INTERRUPTED;
                if (job.endedAt <= 0L) job.endedAt = System.currentTimeMillis();
                if (job.message == null || job.message.trim().isEmpty()) {
                    job.message = "앱이 꺼져 작업이 중간에 멈췄어요. 다시 시작해 주세요.";
                }
                // 125: 비자발적 중단. 남겨 둔 요청이 있으면 카드에 '다시 이어서 돌리기'가 붙는다.
                ImageResume.markInterrupted(context, job.cardId);
                markInterruptedCard(context, job);
                saveLast(context, job);
                // 128: 앱이 꺼져 끊긴 사실도 상단바·잠금화면에 남긴다(요청이 남아 있으면 재시작 가능).
                ImageNotices.stopped(context, "앱이 꺼져 중단됐어요", job.cardId,
                        ImageResume.canResume(context, job.cardId));
            }
            return job;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void markInterruptedCard(Context context, Job job) {
        if (job.cardId <= 0) return;
        AgentDb db = null;
        try {
            db = new AgentDb(context);
            String status = cardStatus(db, job.cardId);
            if (WorkCards.isActive(status) || STATUS_INTERRUPTED.equals(status)) {
                setCard(db, job.cardId, STATUS_INTERRUPTED, "앱이 꺼져 중단됐어요.",
                        "답이 나가지 않았어요. 다시 시작할 수 있어요.");
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) { try { db.close(); } catch (Throwable ignored) {} }
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 결과·원본을 파일로 남긴다. 화면을 나갔다 들어와도 그대로 복원하기 위해서다. */
    private static String saveBitmap(Context context, Bitmap bitmap, String prefix,
                                     Bitmap.CompressFormat format, int quality) {
        if (bitmap == null) return "";
        try {
            File dir = new File(context.getCacheDir(), "image_jobs");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, prefix + "-" + System.currentTimeMillis()
                    + (format == Bitmap.CompressFormat.PNG ? ".png" : ".jpg"));
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!bitmap.compress(format, quality, out)) return "";
            }
            return file.getAbsolutePath();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 저장해 둔 결과·원본을 메모리에 맞는 크기로 읽는다. 없으면 null. */
    public static Bitmap loadBitmap(String path, int maxSize) {
        if (path == null || path.isEmpty()) return null;
        File file = new File(path);
        if (!file.exists() || file.length() == 0L) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int limit = Math.max(256, maxSize);
            int sample = 1;
            int largest = Math.max(bounds.outWidth, bounds.outHeight);
            while (largest / (sample * 2) >= limit) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, options);
        } catch (Throwable e) {
            return null;
        }
    }

    private static void startKeepAlive(Context context, Job job) {
        // Muse 분담 ②: 이미지 전용 진행 알림(ID 2003)으로 FGS를 올린다.
        AgentForegroundService.startImageJob(context, String.valueOf(job.cardId),
                "💻 " + job.title + " 중", 12);
    }

    private static void stopKeepAlive(Context context) {
        try {
            context.startService(new android.content.Intent(context, AgentForegroundService.class)
                    .setAction(AgentForegroundService.ACTION_STOP_IMAGE_KEEP_ALIVE));
        } catch (Throwable ignored) {}
    }
}
