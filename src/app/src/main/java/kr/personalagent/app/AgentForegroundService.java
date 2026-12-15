package kr.personalagent.app;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public final class AgentForegroundService extends Service {
    public static final String ACTION_RUN_TASK = "kr.personalagent.app.RUN_TASK";
    public static final String ACTION_DOWNLOAD_BRAIN = "kr.personalagent.app.DOWNLOAD_BRAIN";
    public static final String ACTION_DOWNLOAD_GEMMA = "kr.personalagent.app.DOWNLOAD_GEMMA";
    public static final String ACTION_DOWNLOAD_KLEIN = "kr.personalagent.app.DOWNLOAD_KLEIN";
    public static final String ACTION_DOWNLOAD_SMALL = "kr.personalagent.app.DOWNLOAD_SMALL";
    public static final String ACTION_MAILBOX_CHECK = "kr.personalagent.app.MAILBOX_CHECK";
    public static final String ACTION_BYEORI_GREETINGS = "kr.personalagent.app.BYEORI_GREETINGS";
    public static final String ACTION_PHOTO_EDIT = "kr.personalagent.app.PHOTO_EDIT";
    public static final String ACTION_CANCEL_PHOTO_EDIT = "kr.personalagent.app.CANCEL_PHOTO_EDIT";
    public static final String ACTION_IMAGE_KEEP_ALIVE = "kr.personalagent.app.IMAGE_KEEP_ALIVE";
    public static final String ACTION_STOP_IMAGE_KEEP_ALIVE = "kr.personalagent.app.STOP_IMAGE_KEEP_ALIVE";
    public static final String ACTION_PHOTO_EDIT_DONE = "kr.personalagent.app.PHOTO_EDIT_DONE";
    public static final String ACTION_IMAGE_PROGRESS = "kr.personalagent.app.IMAGE_PROGRESS";
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String EXTRA_WORK_ID = "work_id";
    public static final String EXTRA_INSTRUCTION = "instruction";
    public static final String EXTRA_GENERATION_ID = "generation_id";
    public static final String EXTRA_IMAGE_TITLE = "image_title";
    public static final String EXTRA_IMAGE_STEP = "image_step";
    public static final String EXTRA_IMAGE_TOTAL = "image_total";
    public static final String EXTRA_IMAGE_PHASE = "image_phase";

    // 이미지 작업 진행 상태(프로세스 안). 영속 레지스트리는 피클 분담(WorkCards)이고,
    // 여기서는 진행 알림·Foreground Service 유지에만 쓴다.
    private static volatile boolean imageActive = false;
    private static volatile String imageGenerationId = "";
    private static volatile String imageTitle = "💻 사진 수정 중";
    private static volatile String imagePhase = "";
    private static volatile int imageStep = 0;
    private static volatile int imageTotal = 0;
    private static volatile long imageStartMs = 0L;

    public static boolean isImageActive() { return imageActive; }
    public static String activeImageGenerationId() { return imageGenerationId; }

    private static String etaText(android.content.Context context) {
        long remain = ImageEngine.remainingSecondsEstimate();
        if (remain <= 0 && context != null) {
            // 0스텝에서도 예상 종료를 보여준다(승운님 지시). 실측 스텝 평균이
            // 잡히기 전에는 모델 기준 전체 예상에서 지난 시간을 뺀다.
            long elapsed = imageStartMs > 0
                    ? Math.max(0L, (System.currentTimeMillis() - imageStartMs) / 1000L) : 0L;
            remain = Math.max(0L, ImageEngine.estimatedSeconds(context) - elapsed);
        }
        if (remain <= 0) return "";
        if (remain < 90) return "약 " + remain + "초 뒤 종료 예상";
        return "약 " + Math.max(1L, Math.round(remain / 60.0)) + "분 뒤 종료 예상";
    }

    private static String imageProgressBody(android.content.Context context) {
        StringBuilder body = new StringBuilder();
        if (imageTotal > 0) body.append("생성 ").append(imageStep).append("/")
                .append(imageTotal).append("스텝");
        String eta = etaText(context);
        if (!eta.isEmpty()) {
            if (body.length() > 0) body.append(" · ");
            body.append(eta);
        }
        if (imagePhase != null && !imagePhase.isEmpty()
                && !imagePhase.contains("스텝")) {
            if (body.length() > 0) body.append(" · ");
            body.append(imagePhase);
        }
        if (body.length() > 0) body.append(" · ");
        body.append("앱을 닫아도 이어서 해요");
        return body.toString();
    }

    /**
     * 이미지 작업 시작: 진행 알림을 즉시 띄우고 Foreground Service를 그 알림으로 올린다.
     * 화면(Activity)이 나가도 서비스·알림이 유지된다.
     */
    public static void startImageJob(android.content.Context context, String generationId,
                                     String title, int total) {
        // 서비스 시작이 늦거나 막혀도 알림부터 보이게 먼저 띄운다.
        imageStartMs = System.currentTimeMillis();
        // 128: 지난 작업의 완료·중단 알림은 새 작업을 시작할 때 정리한다.
        ImageNotices.clear(context);
        String eta = etaText(context);
        NotificationHelper.showImageProgress(context, title,
                "생성 0/" + Math.max(0, total) + "스텝"
                        + (eta.isEmpty() ? "" : " · " + eta)
                        + " · 앱을 닫아도 이어서 해요",
                0, total, imageStartMs);
        Intent intent = new Intent(context, AgentForegroundService.class)
                .setAction(ACTION_IMAGE_KEEP_ALIVE)
                .putExtra(EXTRA_GENERATION_ID, generationId)
                .putExtra(EXTRA_IMAGE_TITLE, title)
                .putExtra(EXTRA_IMAGE_TOTAL, total);
        startServiceCompat(context, intent, true);
    }

    /** 스텝 진행 보고. 같은 generationId일 때만 반영한다. */
    public static void reportImageProgress(android.content.Context context, String generationId,
                                           int step, int total, String phase) {
        // 백그라운드에서는 startService가 막힐 수 있어, 같은 ID 알림을 직접 갱신한다.
        // Foreground Service 알림과 같은 ID라 서비스 알림 자체가 갱신된다.
        if (imageActive && (generationId == null || generationId.isEmpty()
                || generationId.equals(imageGenerationId))) {
            imageStep = Math.max(0, step);
            if (total > 0) imageTotal = total;
            imagePhase = phase == null ? "" : phase;
            NotificationHelper.showImageProgress(context, imageTitle, imageProgressBody(context),
                    imageStep, imageTotal, imageStartMs);
        }
        Intent intent = new Intent(context, AgentForegroundService.class)
                .setAction(ACTION_IMAGE_PROGRESS)
                .putExtra(EXTRA_GENERATION_ID, generationId)
                .putExtra(EXTRA_IMAGE_STEP, step)
                .putExtra(EXTRA_IMAGE_TOTAL, total)
                .putExtra(EXTRA_IMAGE_PHASE, phase);
        startServiceCompat(context, intent, false);
    }

    /** 이미지 작업 종료(완료·실패·취소 공통): 진행 알림 정리 + 서비스 카운트 반환. */
    public static void stopImageJob(android.content.Context context, String generationId) {
        // 103 통합: 레지스트리 작업이 아직 돌면 알림·서비스를 정리하지 않는다.
        if (ImageJobs.isRunning()) return;
        if (!imageActive || generationId == null || generationId.isEmpty()
                || generationId.equals(imageGenerationId)) {
            NotificationHelper.clearImageProgress(context);
        }
        Intent intent = new Intent(context, AgentForegroundService.class)
                .setAction(ACTION_STOP_IMAGE_KEEP_ALIVE)
                .putExtra(EXTRA_GENERATION_ID, generationId);
        startServiceCompat(context, intent, false);
    }

    private static void startServiceCompat(android.content.Context context, Intent intent,
                                           boolean foreground) {
        try {
            if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {}
    }

    private static volatile java.util.concurrent.Future<?> photoFuture;
    private static volatile long photoWorkId = -1L;
    private static final java.util.concurrent.ExecutorService PHOTO_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "cola-photo-service");
                t.setDaemon(true);
                return t;
            });

    /** 채팅 사진 수정 취소. 카드 번호가 맞을 때만 멈춘다. */
    public static boolean cancelPhotoEdit(long workId) {
        if (workId > 0 && photoWorkId != workId) return false;
        java.util.concurrent.Future<?> future = photoFuture;
        if (future != null) future.cancel(true);
        ImageEngine.forceStopGeneration();
        return future != null;
    }

    /**
     * 125: 중단된 채팅 사진 수정을 같은 카드에서 처음부터 다시 돌린다.
     * 원본은 pending_photo.jpg, 지시는 ImageResume가 남긴 것을 그대로 쓴다.
     */
    public static void resumePhotoEdit(android.content.Context context, long workId,
                                       String instruction) {
        if (workId <= 0) return;
        Intent intent = new Intent(context, AgentForegroundService.class)
                .setAction(ACTION_PHOTO_EDIT)
                .putExtra(EXTRA_WORK_ID, workId)
                .putExtra(EXTRA_INSTRUCTION, instruction == null ? "" : instruction);
        startServiceCompat(context.getApplicationContext(), intent, true);
    }

    public static boolean isPhotoEditRunning(long workId) {
        java.util.concurrent.Future<?> future = photoFuture;
        return future != null && !future.isDone() && (workId <= 0 || photoWorkId == workId);
    }

    /**
     * 128: 중단 알림의 '다시 시작'으로 이어 돌릴 수 있는지.
     * 엔진이 있고 모델이 준비됐으며 원본 사진(pending_photo.jpg)이 아직 남아 있어야 한다.
     * (사진이 지워진 뒤 누르면 다시 돌릴 요청이 없으므로 버튼을 달지 않는다.)
     */
    static boolean canRetryFromNotice(android.content.Context context) {
        try {
            if (!ImageEngine.img2imgSupported() || !ImageEngine.ready(context)) return false;
            java.io.File photo = PhotoEditWorker.pendingPhotoFile(context);
            return photo.exists() && photo.length() > 0L;
        } catch (Throwable e) {
            return false;
        }
    }

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private final java.util.concurrent.atomic.AtomicInteger activeJobs =
            new java.util.concurrent.atomic.AtomicInteger(0);

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : String.valueOf(intent.getAction());
        boolean imageIntent = ACTION_IMAGE_KEEP_ALIVE.equals(action)
                || ACTION_IMAGE_PROGRESS.equals(action) || ACTION_PHOTO_EDIT.equals(action);
        // 이미지 작업 중에는 일반 서비스 알림으로 덮지 않는다. 진행 알림이 곧 FGS 알림이다.
        if (imageIntent || imageActive) {
            startForegroundCompat(NotificationHelper.NOTIFICATION_IMAGE_PROGRESS,
                    NotificationHelper.imageProgressNotification(this, imageTitle,
                            imageProgressBody(this), imageStep, imageTotal,
                            imageStartMs > 0 ? imageStartMs : System.currentTimeMillis()));
        } else {
            startForegroundCompat(NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this,
                            "예약 작업과 조건 감시를 준비하고 있어요."));
        }

        // 프로세스가 새로 뜬 경우에만 옛 진행 중 카드를 중단됨으로 마감한다.
        try { WorkCards.recoverInterrupted(new AgentDb(this)); } catch (Throwable ignored) {}
        boolean handled = false;
        if (intent != null && ACTION_DOWNLOAD_BRAIN.equals(intent.getAction())) {
            handled = true; downloadBrain(startId, 0);
        }
        if (intent != null && ACTION_DOWNLOAD_GEMMA.equals(intent.getAction())) {
            handled = true; downloadBrain(startId, 1);
        }
        if (intent != null && ACTION_DOWNLOAD_SMALL.equals(intent.getAction())) {
            handled = true; downloadBrain(startId, 2);
        }
        if (intent != null && ACTION_DOWNLOAD_KLEIN.equals(intent.getAction())) {
            handled = true; downloadKlein(startId);
        }
        if (intent != null && ACTION_RUN_TASK.equals(intent.getAction())) {
            handled = true;
            long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
            runTask(taskId, startId);
        }
        if (intent != null && ACTION_MAILBOX_CHECK.equals(intent.getAction())) {
            handled = true; runMailboxCheck(startId);
        }
        if (intent != null && ACTION_BYEORI_GREETINGS.equals(intent.getAction())) {
            handled = true; runByeoriGreetings(startId);
        }
        if (intent != null && ACTION_PHOTO_EDIT.equals(intent.getAction())) {
            handled = true;
            runPhotoEdit(intent.getStringExtra(EXTRA_INSTRUCTION),
                    intent.getLongExtra(EXTRA_WORK_ID, -1L), startId);
        }
        if (intent != null && ACTION_CANCEL_PHOTO_EDIT.equals(intent.getAction())) {
            handled = true;
            cancelPhotoEdit(intent.getLongExtra(EXTRA_WORK_ID, -1L));
            // 진행 알림 정리는 생성 스레드 finally에서 한다. 여기서 지우면
            // 아직 도는 작업이 알림 없이 남는다.
        }
        if (intent != null && ACTION_IMAGE_KEEP_ALIVE.equals(intent.getAction())) {
            handled = true;
            String genId = intent.getStringExtra(EXTRA_GENERATION_ID);
            boolean sameJob = imageActive && genId != null && genId.equals(imageGenerationId);
            if (!sameJob) {
                if (!imageActive) activeJobs.incrementAndGet();
                imageGenerationId = genId == null ? "" : genId;
                imageStartMs = System.currentTimeMillis();
                imageStep = 0;
            }
            imageActive = true;
            String title = intent.getStringExtra(EXTRA_IMAGE_TITLE);
            if (title != null && !title.isEmpty()) imageTitle = title;
            int total = intent.getIntExtra(EXTRA_IMAGE_TOTAL, 0);
            if (total > 0) imageTotal = total;
            imagePhase = "준비 중";
            acquireLocks(25 * 60 * 1000L, false);
            refreshImageForeground();
        }
        if (intent != null && ACTION_IMAGE_PROGRESS.equals(intent.getAction())) {
            handled = true;
            String genId = intent.getStringExtra(EXTRA_GENERATION_ID);
            if (imageActive && (genId == null || genId.isEmpty()
                    || genId.equals(imageGenerationId))) {
                imageStep = Math.max(0, intent.getIntExtra(EXTRA_IMAGE_STEP, imageStep));
                int total = intent.getIntExtra(EXTRA_IMAGE_TOTAL, 0);
                if (total > 0) imageTotal = total;
                String phase = intent.getStringExtra(EXTRA_IMAGE_PHASE);
                imagePhase = phase == null ? "" : phase;
                acquireLocks(25 * 60 * 1000L, false);
                refreshImageForeground();
            }
        }
        if (intent != null && ACTION_STOP_IMAGE_KEEP_ALIVE.equals(intent.getAction())) {
            handled = true;
            if (ImageJobs.isRunning()) {
                // 아직 도는 작업의 진행 알림을 지우지 않는다.
                refreshImageForeground();
                return START_NOT_STICKY;
            }
            String genId = intent.getStringExtra(EXTRA_GENERATION_ID);
            if (!imageActive || genId == null || genId.isEmpty()
                    || genId.equals(imageGenerationId)) {
                boolean wasActive = imageActive;
                imageActive = false;
                imageGenerationId = "";
                imageStep = 0;
                imageTotal = 0;
                imagePhase = "";
                NotificationHelper.clearImageProgress(this);
                if (wasActive) finishJob(startId);
                else if (activeJobs.get() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf(startId);
                }
            }
        }
        if (!handled) stopSelf(startId);
        // 작업이 끝나면 스스로 종료한다. 죽은 뒤 빈 서비스로 되살아나지 않는다.
        return START_NOT_STICKY;
    }

    private void startForegroundCompat(int notificationId, android.app.Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(notificationId, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(notificationId, notification);
        }
    }

    private void refreshImageForeground() {
        startForegroundCompat(NotificationHelper.NOTIFICATION_IMAGE_PROGRESS,
                NotificationHelper.imageProgressNotification(this, imageTitle,
                        imageProgressBody(this), imageStep, imageTotal,
                        imageStartMs > 0 ? imageStartMs : System.currentTimeMillis()));
    }

    private void finishJob(int startId) {
        int remaining = activeJobs.updateAndGet(v -> Math.max(0, v - 1));
        // 다른 작업(우편함 등)이 끝나도 이미지 작업의 알림·웨이크락을 지우지 않는다.
        if (imageActive) {
            refreshImageForeground();
            return;
        }
        releaseLocks();
        if (remaining == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else {
            startForegroundCompat(NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this,
                            "예약 작업과 조건 감시를 준비하고 있어요."));
        }
    }

    /** 비서끼리 수시 대화: 조용히 우편함을 확인하고 자동 답장한 뒤 다음 확인을 예약한다. */
    private void runMailboxCheck(int startId) {
        activeJobs.incrementAndGet();
        acquireLocks(2 * 60 * 1000L, false);
        new Thread(() -> {
            try {
                MailboxWorker.checkAndReply(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleMailboxCheck(this);
                finishJob(startId);
            }
        }).start();
    }

    /** 매일 04:30 벼리 공주 인사 갱신. 알림 없이 조용히 채우고 다음 날을 예약한다. */
    private void runByeoriGreetings(int startId) {
        activeJobs.incrementAndGet();
        acquireLocks(5 * 60 * 1000L, false);
        new Thread(() -> {
            try {
                ByeoriPrincess.refreshDailyGreetings(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleByeoriGreetings(this);
                finishJob(startId);
            }
        }).start();
    }

    /**
     * 채팅 사진 수정을 포그라운드 서비스에서 실행한다.
     * 앱 화면을 닫아도 이어지고, 결과는 작업 카드와 채팅 메시지로 남는다.
     */
    private void runPhotoEdit(String instruction, long workId, int startId) {
        activeJobs.incrementAndGet();
        acquireLocks(25 * 60 * 1000L, false);
        photoWorkId = workId;
        final String generationId = "chat-" + workId;
        final String chatInstruction = instruction == null ? "" : instruction;
        // 125: 앱이 꺼져도 같은 지시로 다시 돌릴 수 있게 원본(pending_photo.jpg)과 지시를 묶어 남긴다.
        ImageResume.recordChatStart(this, workId, chatInstruction);
        // 128: 지난 작업의 완료·중단 알림이 남아 있으면 새 작업을 시작하며 정리한다.
        ImageNotices.clear(this);
        imageActive = true;
        imageGenerationId = generationId;
        imageTitle = "💻 사진 수정 중";
        imagePhase = "준비 중";
        imageStep = 0;
        imageTotal = 12;
        imageStartMs = System.currentTimeMillis();
        refreshImageForeground();
        photoFuture = PHOTO_EXECUTOR.submit(() -> {
            AgentDb db = new AgentDb(this);
            String result;
            boolean success;
            // 128: 실패로 끝나 알림에 '다시 시작'을 달았으면 재개 기록을 지우지 않는다.
            boolean keepResume = false;
            try {
                if (workId > 0) {
                    WorkCards.markToolExecuted(db, workId, "사진 수정 중");
                    // 125: 중단됐던 카드를 다시 돌리면 경과 시간을 그대로 두지 않고 새로 잡는다.
                    if ("중단됨".equals(WorkCards.read(db, workId).optString("status", ""))) {
                        WorkCards.restart(db, workId, "중단된 사진 수정을 처음부터 다시 돌려요.");
                    } else {
                        WorkCards.update(db, workId, "진행 중", "사진 수정 중", null, null);
                    }
                }
                result = PhotoEditWorker.edit(this,
                        chatInstruction,
                        (step, total) -> {
                            imageStep = step;
                            if (total > 0) imageTotal = total;
                            imagePhase = "";
                            acquireLocks(25 * 60 * 1000L, false);
                            refreshImageForeground();
                        });
                success = PhotoEditWorker.isSuccessResult(result);
            } catch (Throwable e) {
                success = false;
                result = "사진을 수정하지 못했어요. 답은 나가지 않았어요.";
            }
            try {
                String status = workId > 0
                        ? WorkCards.read(db, workId).optString("status", "") : "";
                boolean cancelled = "취소됨".equals(status) || "중단됨".equals(status)
                        || Thread.currentThread().isInterrupted();
                if (!cancelled) {
                    // 결과 사진·실패 진단을 채팅 카드로 자동 도착시킨다(중복 방지: generationId).
                    if (success) {
                        ImageResultCards.complete(this, generationId, workId, "사진 수정 중",
                                result, PhotoEditWorker.lastSavedFile);
                    } else {
                        ImageResultCards.fail(this, generationId, workId, "사진 수정 중", result);
                    }
                    db.addMessage("agent", result);
                    // 128: 진행 알림(2003)은 여기서 사라지므로, 끝난 사실을 상단바·잠금화면에
                    //      남는 알림으로 다시 띄운다(2004 완료 / 2005 중단).
                    if (success) {
                        ImageNotices.done(this);
                    } else {
                        keepResume = canRetryFromNotice(this);
                        ImageNotices.stopped(this, ImageNotices.shortReason(result),
                                workId, keepResume);
                    }
                } else {
                    // 사용자가 직접 멈춘 작업: 재시작 버튼 없이 짧게만 남긴다.
                    ImageNotices.cancelled(this);
                }
                Intent done = new Intent(ACTION_PHOTO_EDIT_DONE)
                        .setPackage(getPackageName())
                        .putExtra(EXTRA_WORK_ID, workId);
                sendBroadcast(done);
            } catch (Throwable ignored) {
            } finally {
                imageActive = false;
                imageGenerationId = "";
                NotificationHelper.clearImageProgress(this);
                if (photoWorkId == workId) {
                    photoFuture = null;
                    photoWorkId = -1L;
                }
                // 125: 여기까지 왔으면 끝났든 취소됐든 프로세스가 살아 있다 → 재개 기록을 지운다.
                // 128: 단, 실패라 알림에 '다시 시작'을 달았으면 그 요청은 남겨 둔다.
                if (!keepResume) ImageResume.clearChat(this, workId);
                db.close();
                finishJob(startId);
            }
        });
    }

    private void downloadBrain(int startId, int kind) { boolean gemma = kind == 1;
        activeJobs.incrementAndGet();
        acquireLocks(30 * 60 * 1000L, true);
        new Thread(() -> {
            try {
                final int[] lastPct = {-1};
                final String[] lastVia = {""};
                final long startMs = System.currentTimeMillis();
                final long[] startDone = {-1};
                LocalBrain.Progress progress = (done, total) -> {
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    String via = NetworkStatus.viaLabel(this);
                    if (pct == lastPct[0] && via.equals(lastVia[0])) return;
                    lastPct[0] = pct;
                    lastVia[0] = via;
                    if (startDone[0] < 0) startDone[0] = done;
                    long elapsedSec = Math.max(1, (System.currentTimeMillis() - startMs) / 1000);
                    long speed = (done - startDone[0]) / elapsedSec;
                    String remain = speed > 0 ? " · 약 " + Math.max(1, (total - done) / speed / 60) + "분 남음" : "";
                    NotificationHelper.showProgressSilent(this, "두뇌 받는 중 " + pct + "%",
                            (done / 1048576) + "/" + (total / 1048576) + "MB" + remain + " · " + via + " 받는 중", pct);
                };
                if (kind == 2) LocalBrain.downloadSmall(this, progress);
                else if (gemma) LocalBrain.downloadGemma(this, progress);
                else LocalBrain.download(this, progress);
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, kind == 2 ? "작은 두뇌 Qwen3.5-2B 준비 완료" : gemma ? "Gemma 작은 두뇌 준비 완료" : "새 두뇌 준비 완료", kind == 2 ? "작은 두뇌가 가벼운 Qwen3.5-2B로 바뀌었어요. 큰 두뇌 9B는 그대로예요." : gemma ? "설정에서 직접 선택할 때만 Gemma로 바뀌어요. 지금은 Qwen 그대로예요." : "콜라가 새 두뇌로 답해요.");
            } catch (Exception e) {
                NotificationHelper.clearProgressSilent(this);
                boolean cancelled = e.getMessage() != null && e.getMessage().contains("cancelled");
                NotificationHelper.showResult(this, cancelled ? "두뇌 받기 취소" : "두뇌 다운로드 실패",
                        cancelled ? "받은 만큼은 남아 있어요. 설정에서 다시 누르면 이어받아요."
                                : "연결을 확인하고 설정에서 다시 누르면 이어받아요.");
            } finally { finishJob(startId); }
        }).start();
    }

    private void downloadKlein(int startId) {
        activeJobs.incrementAndGet();
        acquireLocks(60 * 60 * 1000L, true);
        new Thread(() -> {
            try {
                final int[] lastPct = {-1};
                KleinEngine.download(this, (done, total, label) -> {
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    if (pct == lastPct[0]) return;
                    lastPct[0] = pct;
                    NotificationHelper.showProgressSilent(this, "새 이미지 엔진 받는 중 " + pct + "%",
                            (done / 1048576) + "/" + (total / 1048576) + "MB · " + NetworkStatus.viaLabel(this) + " 받는 중", pct);
                });
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "새 이미지 엔진 준비 완료", "Klein 엔진과 모델을 받았고 해시 검증까지 끝났어요. 기존 엔진도 그대로 있어요.");
            } catch (Exception e) {
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "새 이미지 엔진 받기 중단",
                        "받은 만큼은 남아 있어요. 설정에서 다시 누르면 이어받아요. 기존 엔진은 그대로예요.");
            } finally { finishJob(startId); }
        }).start();
    }

    private void runTask(long taskId, int startId) {
        activeJobs.incrementAndGet();
        acquireLocks(10 * 60 * 1000L, false);
        new Thread(() -> {
            AgentDb db = new AgentDb(this);
            db.pruneOldRecords();
            BuiltInKnowledge.ensureSeeded(db);
            String[] details = taskId > 0 ? db.taskDetails(taskId) : null;
            if (details == null || "completed".equals(details[2]) || "cancelled".equals(details[2])) {
                // 취소됐거나 없는 예약의 알람이 늦게 와도 헛소리 알림 없이 조용히 끝낸다.
                db.close();
                finishJob(startId);
                return;
            }
            String title = details[0];
            String body = details[1];
            long runAt = Long.parseLong(details[3]);
            db.updateTaskStatus(taskId, "running");
            NotificationHelper.showWork(this, "💻 " + title,
                    "예약 작업을 실행하고 있어요 · 그동안 다른 얘기 하셔도 돼요", System.currentTimeMillis());
            long workId = WorkCards.create(db, title, "예약 작업을 실행하고 있어요.");
            String result;
            boolean success = true;
            try {
                result = executeRoutine(db, title, body, workId);
            } catch (Throwable e) {
                success = false;
                result = title + " 작업을 마치지 못했어요. 다시 시도해 주세요.";
            }
            java.io.File file = success && result.length() >= 450
                    ? WorkCards.saveResultFile(this, title, result) : null;
            WorkCards.update(db, workId, success ? "완료" : "실패",
                    success ? "예약 작업이 끝났어요." : "예약 작업을 마치지 못했어요.",
                    result.length() > 220 ? result.substring(0, 220) + "…" : result, file);
            NotificationHelper.clearWork(this);
            db.addMessage("agent", result);
            db.audit("background_task_executed", title);
            {
                long next = nextRunAt(body, runAt);
                if (next > 0) {
                    db.rescheduleTask(taskId, next);
                    Scheduler.scheduleTask(this, taskId, next);
                } else {
                    db.updateTaskStatus(taskId, success ? "completed" : "failed");
                }
            }
            db.close();
            NotificationHelper.showResult(this, "콜라 작업 완료",
                    result.length() > 160 ? result.substring(0, 160) : result);
            finishJob(startId);
        }).start();
    }

    private String executeRoutine(AgentDb db, String title, String body, long workId) throws Exception {
        String task = body.replaceFirst("^\\[반복:[^\\]]+\\]\\s*", "").trim();
        // 조건 감시: 값이 바뀌면 알려준다
        if (task.startsWith("[감시]") || task.contains("바뀌면 알려")) {
            return executeWatch(db, title, task, workId);
        }
        // 예약 시각에도 대화와 같은 규칙·도구·단계로 돈다.
        String memories = String.join("\n", db.recentMemories(5));
        StringBuilder prompt = new StringBuilder();
        prompt.append("너는 이 휴대폰 주인만을 위해 일하는 개인 에이전트다. 승운님이라고 부르고 존댓말을 기본으로 핵심부터 짧게 보고하라. 마크다운 기호를 쓰지 마라. 주인님이라고 부르지 마라.\n");
        prompt.append(BuiltInKnowledge.CORE_RULES).append("\n");
        prompt.append(BuiltInKnowledge.TOOL_USAGE).append("\n");
        prompt.append("[답변 규칙] 예약 작업을 지금 실행하라. 먼저 조사·초안을 차리고, 확인된 사실만 쓰며, 확인 못 한 내용은 구분하라. 링크는 백틱 없이 한 줄씩 보내라. 결과부터 짧고 구체적으로 보고하라. 도구 실행 결과가 없으면 실행했다고 거짓말하지 마라. 생각 과정을 출력하지 마라.\n");
        prompt.append(UserRules.summaryForPrompt(this)).append("\n");
        if (task.contains("블로그") || task.contains("티스토리")) {
            prompt.append("[블로그 작업] 글 구조는 30초 요약, 목차, H2/H3, 표 3열 이하, Q&A 2~3개, 체크리스트, 공식 출처 순서다. 분량은 2,000자 이상 보통 공백 제외 3,000~4,000자다. 숫자·법령·스펙은 공식 페이지 교차 확인만 쓰고 확인 안 된 값은 지어내지 마라. 순수 정보성으로 쓴다. 발행 확정은 승인 후에만 하고, 발행 후에는 실제 페이지를 열어 레이아웃을 확인하라.\n");
        }
        if (!memories.isEmpty()) prompt.append("[기억]\n").append(memories).append("\n");
        prompt.append("[현재 요청]\n예약 작업: ").append(title).append("\n").append(task);
        String basePrompt = prompt.toString();
        String current = basePrompt;
        String lastResult = "";
        String lastSignature = "";
        int repeated = 0;
        for (int step = 0; step < 16; step++) {
            String reply = generateForTask(db, title, task, current);
            if (reply == null || reply.trim().isEmpty()) break;
            String[] tool = parseToolLine(reply);
            if (tool == null) return stripToolSyntax(reply);
            String signature = tool[0] + ":" + tool[1];
            repeated = signature.equals(lastSignature) ? repeated + 1 : 0;
            lastSignature = signature;
            if (repeated >= 2 && !lastResult.isEmpty()) {
                return lastResult + "\n\n같은 도구를 반복해서 여기서 멈췄어요. 이어서 하려면 \"이어서 계속해줘\"라고 말해주세요.";
            }
            WorkCards.addEvent(db, workId, tool[0] + " 실행 중");
            lastResult = executeBackgroundTool(db, tool[0], tool[1]);
            try { Thread.sleep(900); } catch (InterruptedException ignored) {}
            String observed = "";
            if (AgentAccessibilityService.isRunning()
                    && (tool[0].equals("열기") || tool[0].equals("클릭") || tool[0].equals("스크롤")
                    || tool[0].equals("스와이프") || tool[0].equals("입력") || tool[0].equals("뒤로"))) {
                String snap = AgentAccessibilityService.latestSnapshot();
                if (snap != null && !snap.isEmpty()) {
                    observed = "\n[행동 후 화면]\n" + snap.substring(0, Math.min(700, snap.length()));
                }
            }
            if (step == 15) {
                return lastResult + "\n\n아직 끝나지 않았으면 \"이어서 계속해줘\"라고 하면 이어서 할게요.";
            }
            boolean toolFailed = lastResult.contains("실패") || lastResult.contains("못 찾")
                    || lastResult.contains("모르는 도구") || lastResult.contains("꺼져 있어요");
            String capped = lastResult.length() > 1200 ? lastResult.substring(0, 1200) + "…" : lastResult;
            current = basePrompt + "\n\n[도구 실행 결과: " + tool[0] + "]\n" + capped + observed
                    + "\n목표가 달성됐으면 도구 없이 최종 보고만 해라. 아직이면 다음 도구를 [도구:이름:인자]로 써라. "
                    + (toolFailed ? "방금 도구가 실패했으니 같은 방법을 반복하지 말고 화면읽기·다른 버튼·웹검색 등 대안을 써라. " : "")
                    + (repeated > 0 ? "같은 도구를 반복했으니 다른 방법을 써라. " : "")
                    + "민감한 버튼은 승인 없이 누르지 마라.";
        }
        if (!lastResult.isEmpty()) return lastResult;
        // 두뇌가 없으면 검색 자료라도 보고한다
        String search = Tools.webSearch(task);
        return task + " 자료예요.\n" + search;
    }

    private String stripToolSyntax(String reply) {
        return reply.replaceAll("\\[도구:[^\\]]*\\]", "").trim();
    }

    private String generateForTask(AgentDb db, String title, String task, String prompt) {
        try {
            if (ServerBrain.isSensitive(task)) {
                // 민감한 내용은 서버로 보내지 않는다. 대신 폰 두뇌로 대화와 같은 규칙을 써서 제대로 실행한다.
                if (LocalBrain.ready(this)) {
                    return LocalBrain.generateTask(this, prompt).trim();
                }
                long approvalId = db.addApproval("예약 작업 확인: " + title,
                        "민감한 내용이 있어 서버 두뇌로 보내지 않았고, 폰 두뇌도 준비되지 않았어요. "
                                + "폰 두뇌를 준비하거나 직접 확인해 주세요: " + task);
                NotificationHelper.showApproval(this, approvalId, "예약 작업 확인: " + title,
                        "민감한 내용이라 서버로 보내지 않았어요. 확인해 주세요.");
                return "민감한 내용이 있는 예약이라 서버 두뇌로 보내지 않았어요. 폰 두뇌가 준비되지 않아 승인 요청을 보냈으니 확인해 주세요.";
            }
            if (ServerBrain.anyConnected(this)) {
                ServerBrain.Result result = ServerBrain.generateTaskChain(this, prompt);
                if (result != null && !result.text.trim().isEmpty()) return result.text.trim();
            }
            if (LocalBrain.ready(this)) {
                return LocalBrain.generateTask(this, prompt).trim();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final java.util.Set<String> KNOWN_TOOLS = new java.util.HashSet<>(
            java.util.Arrays.asList("열기", "화면읽기", "클릭", "아이디클릭", "좌표클릭", "롱프레스",
                    "스와이프", "스크롤", "뒤로", "홈", "입력", "입력칸채우기", "웹검색", "웹읽기",
                    "웹열기", "기억", "기억찾기", "기억수정", "기억삭제", "건의", "알림읽기", "미니앱", "예약목록", "일정조회",
                    "파일", "파일만들기", "파일읽기", "다운로드", "메일"));

    /** 도구 줄이 첫 줄이 아니어도 찾아서 실행한다. */
    private String[] parseToolLine(String reply) {
        if (reply == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\[도구:([^\\]]+)\\]").matcher(reply);
        while (m.find()) {
            String inner = m.group(1);
            int colon = inner.indexOf(':');
            String name = (colon < 0 ? inner : inner.substring(0, colon)).trim();
            if (!KNOWN_TOOLS.contains(name)) continue;
            return new String[]{name, colon < 0 ? "" : inner.substring(colon + 1).trim()};
        }
        return null;
    }

    private String executeBackgroundTool(AgentDb db, String name, String arg) {
        try {
            switch (name) {
                case "열기": return Tools.openAppByName(this, arg);
                case "화면읽기": {
                    if (!AgentAccessibilityService.isRunning()) return "앱 제어가 꺼져 있어요.";
                    String snap = AgentAccessibilityService.latestSnapshot();
                    return (snap == null || snap.isEmpty() ? "읽은 화면이 없어요."
                            : snap.substring(0, Math.min(2000, snap.length())))
                            + AgentAccessibilityService.visualHints();
                }
                case "클릭":
                    if (Tools.isSensitive(arg)) return "'" + arg + "'는 민감한 버튼이라 승인 없이 누르지 않았어요.";
                    return AgentAccessibilityService.clickText(arg) ? arg + " 눌렀어요." : arg + " 버튼을 못 찾았어요.";
                case "아이디클릭":
                    if (Tools.isSensitive(arg)) return "'" + arg + "'는 민감할 수 있어 승인 없이 누르지 않았어요.";
                    return AgentAccessibilityService.clickById(arg) ? arg + " 눌렀어요." : arg + " id를 못 찾았어요.";
                case "좌표클릭": {
                    String[] xy = arg.split("[,\\s]+");
                    if (xy.length < 2) return "좌표 형식이 잘못됐어요. 예: 540,1200";
                    return AgentAccessibilityService.clickAt(
                            Integer.parseInt(xy[0].trim()), Integer.parseInt(xy[1].trim()))
                            ? "좌표를 눌렀어요." : "앱 제어가 꺼져 있어요.";
                }
                case "롱프레스":
                    return AgentAccessibilityService.longPressText(arg) ? arg + " 길게 눌렀어요." : arg + "를 못 찾았어요.";
                case "스와이프":
                    return AgentAccessibilityService.swipe(arg) ? "스와이프했어요." : "앱 제어가 꺼져 있어요.";
                case "입력":
                    return AgentAccessibilityService.setFocusedText(arg) ? "입력했어요." : "입력칸을 못 찾았어요.";
                case "입력칸채우기":
                    return AgentAccessibilityService.fillFields(arg);
                case "웹검색": return Tools.webSearch(arg);
                case "웹읽기": return Tools.webRead(arg);
                case "기억": db.addMemory(arg, "scheduled"); return "기억해둘게요.";
                case "기억찾기": {
                    java.util.List<String> found = db.searchMemories(arg, 10);
                    return found.isEmpty() ? "관련 기억을 못 찾았어요." : String.join("\n", found);
                }
                case "기억수정": {
                    String[] parts = arg.split("\\|", 2);
                    return parts.length == 2 && db.updateMemoryBySearch(parts[0], parts[1])
                            ? "기억을 고쳤어요." : "고칠 기억을 못 찾았어요.";
                }
                case "기억삭제": {
                    int deleted = db.deleteMemoryBySearch(arg);
                    return deleted > 0 ? "기억 " + deleted + "건을 지웠어요." : "지울 기억을 못 찾았어요.";
                }
                case "로그확인": {
                    java.util.List<String> lines = db.recentAuditLines(30, arg);
                    return lines.isEmpty() ? "최근 로그가 없어요."
                            : "최근 로그 " + lines.size() + "건이에요.\n- " + String.join("\n- ", lines);
                }
                case "파일": {
                    String[] parts = arg.split("\\|", 2);
                    java.io.File file = WorkCards.saveResultFile(this, parts[0].trim(),
                            parts.length > 1 ? parts[1].trim() : parts[0].trim());
                    return file == null ? "파일을 만들지 못했어요." : "파일 '" + file.getName() + "'을 만들었어요.";
                }
                case "파일만들기": {
                    String[] parts = arg.split("\\|", 3);
                    if (parts.length < 3) return "파일 형식이 잘못됐어요. 예: [도구:파일만들기:제목|csv|내용]";
                    java.io.File file = Tools.createDocument(this, parts[0].trim(), parts[2].trim(),
                            parts[1].trim().toLowerCase());
                    return file == null ? "파일을 만들지 못했어요." : "파일 '" + file.getName() + "'을 만들었어요.";
                }
                case "스크롤": return AgentAccessibilityService.scroll(true) ? "스크롤했어요." : "스크롤할 화면이 없어요.";
                case "뒤로": return AgentAccessibilityService.globalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                        ? "뒤로 갔어요." : "앱 제어가 꺼져 있어요.";
                case "홈": return AgentAccessibilityService.globalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                        ? "홈으로 갔어요." : "앱 제어가 꺼져 있어요.";
                case "웹열기": {
                    String[] parts = arg.split("\\|", 2);
                    String pageUrl = parts[0].trim();
                    if (!pageUrl.startsWith("http")) return "열 페이지 주소(URL)를 알려주세요.";
                    Intent web = new Intent(this, WebBrowseActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra(WebBrowseActivity.EXTRA_URL, pageUrl);
                    if (parts.length > 1) web.putExtra(WebBrowseActivity.EXTRA_FILL_TEXT, parts[1].trim());
                    startActivity(web);
                    return "로그인 세션을 유지하는 웹 열람 화면을 열었어요. 로그인·캡차·인증번호는 직접 입력해 주세요."
                            + (parts.length > 1 ? " 위쪽 '에디터에 글 넣기' 버튼으로 글을 넣을 수 있어요." : "");
                }
                case "알림읽기": {
                    java.util.List<String> notes = db.recentNotifications(10);
                    return notes.isEmpty() ? "최근 알림이 없어요."
                            : "최근 알림 " + notes.size() + "개예요.\n- " + String.join("\n- ", notes);
                }
                case "건의": {
                    android.content.SharedPreferences prefs =
                            getSharedPreferences("owner", MODE_PRIVATE);
                    String old = prefs.getString("suggestions", "");
                    prefs.edit().putString("suggestions",
                            old.isEmpty() ? "- " + arg : old + "\n- " + arg).apply();
                    db.audit("suggestion_added", arg);
                    return "건의로 기록했어요.";
                }
                case "미니앱": {
                    String[] parts = arg.split("\\|", 2);
                    String appName = parts[0].trim();
                    String desc = parts.length > 1 ? parts[1].trim() : appName;
                    long existingId = db.findMiniAppByName(appName);
                    if (existingId > 0) {
                        db.updateMiniApp(existingId, desc, Tools.miniAppTemplate(appName, desc));
                        return "미니앱 '" + appName + "'를 고쳤어요.";
                    }
                    db.addMiniApp(appName, desc, Tools.miniAppTemplate(appName, desc));
                    return "미니앱 '" + appName + "' 만들었어요.";
                }
                case "예약목록": {
                    java.util.List<String[]> tasks = db.listTasks();
                    if (tasks.isEmpty()) return "예약된 작업이 없어요.";
                    StringBuilder sb = new StringBuilder("예약 목록이에요.\n");
                    java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                            "M월 d일 HH:mm", java.util.Locale.KOREA);
                    for (String[] t : tasks) {
                        sb.append(t[0]).append("번 · ").append(t[1]).append(" · ")
                                .append(fmt.format(new java.util.Date(Long.parseLong(t[4]))))
                                .append("\n");
                    }
                    return sb.toString().trim();
                }
                case "일정조회": {
                    if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        return "일정 권한이 없어 조회하지 못했어요. 콜라에서 \"일정 보여줘\"라고 하면 권한을 요청해요.";
                    }
                    long now = System.currentTimeMillis();
                    StringBuilder sb = new StringBuilder();
                    try (android.database.Cursor cursor = getContentResolver().query(
                            android.provider.CalendarContract.Instances.CONTENT_URI,
                            new String[]{android.provider.CalendarContract.Instances.TITLE,
                                    android.provider.CalendarContract.Instances.BEGIN},
                            android.provider.CalendarContract.Instances.BEGIN + ">=? AND "
                                    + android.provider.CalendarContract.Instances.BEGIN + "<?",
                            new String[]{String.valueOf(now), String.valueOf(now + 7L * 86400000L)},
                            android.provider.CalendarContract.Instances.BEGIN + " ASC")) {
                        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                                "M월 d일 HH:mm", java.util.Locale.KOREA);
                        while (cursor != null && cursor.moveToNext() && sb.length() < 1200) {
                            sb.append("- ").append(fmt.format(new java.util.Date(cursor.getLong(1))))
                                    .append(" ").append(cursor.getString(0)).append("\n");
                        }
                    }
                    return sb.length() == 0 ? "앞으로 7일 안에 잡힌 일정이 없어요."
                            : "앞으로 7일 일정이에요.\n" + sb.toString().trim();
                }
                case "파일읽기": {
                    java.io.File file = findLocalFile(arg.trim());
                    if (file == null) return "'" + arg + "' 파일을 못 찾았어요.";
                    return Tools.readLocalFile(file);
                }
                case "다운로드": {
                    String[] parts = arg.split("\\|", 2);
                    String fileUrl = parts[0].trim();
                    String fileName = parts.length > 1 ? parts[1].trim()
                            : fileUrl.substring(fileUrl.lastIndexOf('/') + 1);
                    try {
                        java.io.File file = Tools.downloadToFiles(this, fileUrl, fileName);
                        return "파일 '" + file.getName() + "'을 다운로드했어요.";
                    } catch (Exception e) {
                        return "다운로드하지 못했어요. 주소나 연결을 확인해 주세요.";
                    }
                }
                case "메일":
                    return "메일 계정 연동은 아직 준비 중이에요. 지금은 알림으로 온 메일 제목만 확인할 수 있어요.";
                default: return "모르는 도구예요: " + name;
            }
        } catch (Throwable e) {
            return "도구 실행에 실패했어요.";
        }
    }

    private java.io.File findLocalFile(String name) {
        String[] dirs = {"results", "downloads", "miniapp_files"};
        for (String dirName : dirs) {
            java.io.File dir = new java.io.File(getFilesDir(), dirName);
            java.io.File[] files = dir.listFiles();
            if (files == null) continue;
            for (java.io.File file : files) {
                if (file.getName().equals(name) || file.getName().contains(name)) return file;
            }
        }
        return null;
    }

    private String executeWatch(AgentDb db, String title, String task, long workId) {
        String query = task.replace("[감시]", "").replace("바뀌면 알려줘", "")
                .replace("바뀌면 알려", "").trim();
        if (query.isEmpty()) query = title;
        WorkCards.addEvent(db, workId, "값이 바뀌었는지 확인하고 있어요");
        String current = query.startsWith("http") ? Tools.webRead(query) : Tools.webSearch(query);
        android.content.SharedPreferences prefs = getSharedPreferences("agent", MODE_PRIVATE);
        String key = "watch_" + Integer.toHexString((title + query).hashCode());
        String previous = prefs.getString(key, "");
        String hash = Integer.toHexString(current.hashCode());
        prefs.edit().putString(key, hash).apply();
        if (previous.isEmpty()) {
            return "감시를 시작했어요: " + query + "\n지금 값을 기준으로 저장했어요. 바뀌면 알려드릴게요.";
        }
        if (previous.equals(hash)) {
            return "감시 중이에요: " + query + "\n아직 바뀐 게 없어요.";
        }
        return "값이 바뀌었어요: " + query + "\n"
                + current.substring(0, Math.min(900, current.length()));
    }

    private long nextRunAt(String body, long previousRunAt) {
        if (body == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\[반복:([^\\]]+)\\]").matcher(body);
        if (!m.find()) return -1;
        String rule = m.group(1).trim();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(Math.max(previousRunAt, System.currentTimeMillis()));
        if (rule.equals("매일")) {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
            return cal.getTimeInMillis();
        }
        if (rule.equals("평일")) {
            do { cal.add(java.util.Calendar.DAY_OF_YEAR, 1); }
            while (cal.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SATURDAY
                    || cal.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY);
            return cal.getTimeInMillis();
        }
        if (rule.equals("매주")) {
            cal.add(java.util.Calendar.WEEK_OF_YEAR, 1);
            return cal.getTimeInMillis();
        }
        if (rule.equals("매월")) {
            cal.add(java.util.Calendar.MONTH, 1);
            return cal.getTimeInMillis();
        }
        java.util.regex.Matcher hours = java.util.regex.Pattern.compile("(\\d+)\\s*시간마다").matcher(rule);
        if (hours.find()) {
            return System.currentTimeMillis() + Long.parseLong(hours.group(1)) * 3600000L;
        }
        java.util.regex.Matcher mins = java.util.regex.Pattern.compile("(\\d+)\\s*분마다").matcher(rule);
        if (mins.find()) {
            return System.currentTimeMillis() + Long.parseLong(mins.group(1)) * 60000L;
        }
        int targetDow = dayOfWeek(rule);
        if (targetDow > 0) {
            do { cal.add(java.util.Calendar.DAY_OF_YEAR, 1); }
            while (cal.get(java.util.Calendar.DAY_OF_WEEK) != targetDow);
            return cal.getTimeInMillis();
        }
        return -1;
    }

    private int dayOfWeek(String rule) {
        if (rule.contains("일요일")) return java.util.Calendar.SUNDAY;
        if (rule.contains("월요일")) return java.util.Calendar.MONDAY;
        if (rule.contains("화요일")) return java.util.Calendar.TUESDAY;
        if (rule.contains("수요일")) return java.util.Calendar.WEDNESDAY;
        if (rule.contains("목요일")) return java.util.Calendar.THURSDAY;
        if (rule.contains("금요일")) return java.util.Calendar.FRIDAY;
        if (rule.contains("토요일")) return java.util.Calendar.SATURDAY;
        return -1;
    }

    private boolean containsAny(String text, String[] words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private void acquireLocks(long wakeTimeoutMs, boolean wifi) {
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager != null) {
            if (wakeLock == null) {
                wakeLock = powerManager.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "PersonalAgent:TaskWakeLock");
                wakeLock.setReferenceCounted(false);
            }
            // 이미 잡혀 있어도 타임아웃을 다시 걸어 긴 이미지 작업을 끝까지 유지한다.
            wakeLock.acquire(Math.max(60 * 1000L, wakeTimeoutMs));
        }
        // WiFi 고전력 락은 큰 다운로드 때만 쓴다. 우편함·예약 확인에는 쓰지 않는다.
        if (!wifi) return;
        WifiManager wifiManager = getSystemService(WifiManager.class);
        if (wifiManager != null && (wifiLock == null || !wifiLock.isHeld())) {
            wifiLock = wifiManager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL, "PersonalAgent:TaskWifiLock");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (!imageActive && wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && activeJobs.get() == 0) {
            LocalBrain.unloadModel();
            ImageEngine.release();
        }
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
