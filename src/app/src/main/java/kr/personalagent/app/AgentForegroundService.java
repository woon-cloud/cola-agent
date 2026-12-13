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
    public static final String ACTION_MAILBOX_CHECK = "kr.personalagent.app.MAILBOX_CHECK";
    public static final String ACTION_BYEORI_GREETINGS = "kr.personalagent.app.BYEORI_GREETINGS";
    public static final String EXTRA_TASK_ID = "task_id";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String text = "예약 작업과 조건 감시를 준비하고 있어요.";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this, text),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(
                    NotificationHelper.NOTIFICATION_SERVICE,
                    NotificationHelper.serviceNotification(this, text));
        }

        if (intent != null && ACTION_DOWNLOAD_BRAIN.equals(intent.getAction())) {
            downloadBrain();
        }
        if (intent != null && ACTION_RUN_TASK.equals(intent.getAction())) {
            long taskId = intent.getLongExtra(EXTRA_TASK_ID, -1);
            runTask(taskId);
        }
        if (intent != null && ACTION_MAILBOX_CHECK.equals(intent.getAction())) {
            runMailboxCheck(startId);
        }
        if (intent != null && ACTION_BYEORI_GREETINGS.equals(intent.getAction())) {
            runByeoriGreetings(startId);
        }
        return START_STICKY;
    }

    /** 비서끼리 수시 대화: 조용히 우편함을 확인하고 자동 답장한 뒤 다음 확인을 예약한다. */
    private void runMailboxCheck(int startId) {
        acquireLocks();
        new Thread(() -> {
            try {
                MailboxWorker.checkAndReply(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleMailboxCheck(this);
                releaseLocks();
                stopSelf(startId);
            }
        }).start();
    }

    /** 매일 04:30 벼리 공주 인사 갱신. 알림 없이 조용히 채우고 다음 날을 예약한다. */
    private void runByeoriGreetings(int startId) {
        acquireLocks();
        new Thread(() -> {
            try {
                ByeoriPrincess.refreshDailyGreetings(this);
            } catch (Throwable ignored) {
            } finally {
                Scheduler.scheduleByeoriGreetings(this);
                releaseLocks();
                stopSelf(startId);
            }
        }).start();
    }

    private void downloadBrain() {
        acquireLocks();
        new Thread(() -> {
            try {
                final int[] lastPct = {-1};
                final String[] lastVia = {""};
                final long startMs = System.currentTimeMillis();
                final long[] startDone = {-1};
                LocalBrain.download(this, (done, total) -> {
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
                });
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "새 두뇌 준비 완료", "콜라가 새 두뇌로 답해요.");
            } catch (Exception e) {
                NotificationHelper.clearProgressSilent(this);
                NotificationHelper.showResult(this, "두뇌 다운로드 실패", "연결을 확인하고 다시 받아 주세요.");
            } finally { releaseLocks(); }
        }).start();
    }

    private void runTask(long taskId) {
        acquireLocks();
        new Thread(() -> {
            AgentDb db = new AgentDb(this);
            BuiltInKnowledge.ensureSeeded(db);
            String[] details = taskId > 0 ? db.taskDetails(taskId) : null;
            String title = details == null ? "예약 작업" : details[0];
            String body = details == null ? title : details[1];
            long runAt = details == null ? System.currentTimeMillis() : Long.parseLong(details[3]);
            if (taskId > 0) db.updateTaskStatus(taskId, "running");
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
            if (taskId > 0) {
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
            releaseLocks();
        }).start();
    }

    private String executeRoutine(AgentDb db, String title, String body, long workId) throws Exception {
        String task = body.replaceFirst("^\\[반복:[^\\]]+\\]\\s*", "").trim();
        // 조건 감시: 값이 바뀌면 알려준다
        if (task.startsWith("[감시]") || task.contains("바뀌면 알려")) {
            return executeWatch(db, title, task, workId);
        }
        // 예약 시각에도 대화와 같은 도구 루프를 돈다
        String memories = String.join("\n", db.recentMemories(5));
        String prompt = BuiltInKnowledge.CORE_RULES + "\n\n"
                + "예약 작업을 지금 실행하라. 먼저 조사·초안을 차리고, 확인된 사실만 쓰며, 확인 못 한 내용은 구분하라. "
                + "링크는 백틱 없이 한 줄씩 보내라. 결과부터 짧고 구체적으로 보고하라.\n"
                + "[도구 사용법] 일을 해야 하면 답변 첫 줄에 [도구:이름:인자] 한 줄만 써라. "
                + "도구: 열기(앱이름), 화면읽기, 클릭(버튼글자), 아이디클릭(id), 좌표클릭(x,y), 롱프레스(글자), "
                + "스와이프(왼쪽/오른쪽/위/아래), 입력(글자), 입력칸채우기(이름=값;주소=값), 웹검색(검색어), 웹읽기(URL), "
                + "기억(내용), 파일(제목|내용), 파일만들기(제목|확장자|내용). "
                + "결제·전송·삭제·발행 버튼은 승인 없이 누르지 마라. 로그인·캡차·2단계 인증은 사용자에게 넘겨라.\n\n"
                + "[작업]\n" + task + "\n\n[기억]\n" + memories;
        String current = prompt;
        String lastResult = "";
        for (int step = 0; step < 12; step++) {
            String reply = generateForTask(task, current);
            if (reply == null || reply.trim().isEmpty()) break;
            String[] tool = parseToolLine(reply);
            if (tool == null) return reply.trim();
            WorkCards.addEvent(db, workId, tool[0] + " 실행 중");
            lastResult = executeBackgroundTool(db, tool[0], tool[1]);
            try { Thread.sleep(900); } catch (InterruptedException ignored) {}
            String observed = "";
            if (AgentAccessibilityService.isRunning()
                    && (tool[0].equals("열기") || tool[0].equals("클릭") || tool[0].equals("입력"))) {
                String snap = AgentAccessibilityService.latestSnapshot();
                if (snap != null && !snap.isEmpty()) {
                    observed = "\n[행동 후 화면]\n" + snap.substring(0, Math.min(700, snap.length()));
                }
            }
            if (step == 11) return lastResult;
            String capped = lastResult.length() > 1500 ? lastResult.substring(0, 1500) + "…" : lastResult;
            current = prompt + "\n\n[도구 실행 결과: " + tool[0] + "]\n" + capped + observed
                    + "\n목표가 달성됐으면 도구 없이 최종 보고만 해라. 아직이면 다음 도구를 첫 줄에 [도구:이름:인자]로 써라.";
        }
        if (!lastResult.isEmpty()) return lastResult;
        // 두뇌가 없으면 검색 자료라도 보고한다
        String search = Tools.webSearch(task);
        return task + " 자료예요.\n" + search;
    }

    private String generateForTask(String task, String prompt) {
        try {
            if (!ServerBrain.isSensitive(task) && ServerBrain.anyConnected(this)) {
                ServerBrain.Result result = ServerBrain.generateAnalysisChain(this, prompt);
                if (result != null && !result.text.trim().isEmpty()) return result.text.trim();
            }
            if (LocalBrain.ready(this)) {
                return LocalBrain.generateAnalysis(this, prompt).trim();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private String[] parseToolLine(String reply) {
        if (reply == null) return null;
        String first = reply.trim().split("\n")[0].trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\[도구:([^\\]]+)\\].*$").matcher(first);
        if (!m.matches()) return null;
        String inner = m.group(1);
        int colon = inner.indexOf(':');
        if (colon < 0) return new String[]{inner.trim(), ""};
        return new String[]{inner.substring(0, colon).trim(), inner.substring(colon + 1).trim()};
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
                default: return "모르는 도구예요: " + name;
            }
        } catch (Throwable e) {
            return "도구 실행에 실패했어요.";
        }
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

    private void acquireLocks() {
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager != null && (wakeLock == null || !wakeLock.isHeld())) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "PersonalAgent:TaskWakeLock");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(10 * 60 * 1000L);
        }

        WifiManager wifiManager = getSystemService(WifiManager.class);
        if (wifiManager != null && (wifiLock == null || !wifiLock.isHeld())) {
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wifiManager.createWifiLock(mode, "PersonalAgent:TaskWifiLock");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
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
