package kr.personalagent.app;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 190: 예약 알림 표시와 삼성 시계 알람 판정(순수 함수, 하네스 검증용). */
final class Alarm190 {
    private Alarm190() {}

    enum ClockVerify { VERIFIED, UNVERIFIED, FAILED }

    static String compact(String text) {
        return text == null ? "" : text.replaceAll("[\\s?!？.,~]+", "");
    }

    /** 기상·알람 등록 의도인지. 목록·취소·능력 질문은 아니다. */
    static boolean isWakeRequest(String text) {
        if (text == null) return false;
        String c = compact(text);
        if (c.contains("목록") || c.contains("취소") || c.contains("지워")
                || c.contains("삭제") || c.contains("할수있") || c.contains("가능하")
                || c.contains("어떻게") || c.contains("방법")) return false;
        return c.contains("깨워") || c.contains("기상") || c.contains("일어나")
                || (c.contains("알람") && (c.contains("맞춰") || c.contains("걸어")
                        || c.contains("등록") || c.contains("설정") || c.contains("해줘")));
    }

    /** 두뇌 없이 내용 그대로 알려주면 되는 단순 리마인더인지. */
    static boolean isSimpleReminder(String title, String body) {
        String task = stripRecurrence(body == null || body.isEmpty() ? title : body);
        if (task == null) return false;
        String c = compact(task);
        boolean remind = c.contains("알려줘") || c.contains("깨워줘")
                || c.contains("리마인더") || c.contains("알림");
        boolean complex = c.contains("검색") || c.contains("블로그") || c.contains("요약")
                || c.contains("확인해") || c.contains("조사") || c.contains("작성")
                || c.contains("바뀌면") || c.contains("감시");
        return remind && !complex;
    }

    static String stripRecurrence(String body) {
        return body == null ? "" : body.replaceFirst("^\\[반복:[^\\]]+\\]\\s*", "")
                .replace("[삼성시계]", "").trim();
    }

    /** "테스트라고 알려줘" -> "테스트", "깨워줘" -> "기상 알림". */
    static String reminderText(String title, String body) {
        String task = stripRecurrence(body == null || body.isEmpty() ? title : body);
        if (task == null || task.isEmpty()) task = title == null ? "예약 알림" : title;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(.+?)(?:라고|이라고)\\s*알려줘").matcher(task);
        if (m.find()) {
            String said = m.group(1).replaceAll("^.*?(?:뒤에|후에|시에)\\s*", "").trim();
            if (!said.isEmpty() && said.length() <= 40) return said;
        }
        if (isWakeRequest(task)) return "기상 알림";
        return task;
    }

    static String whenText(long runAt) {
        return new SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(new Date(runAt));
    }

    /** 알림 제목: 실제 예약 내용이 먼저 보인다. */
    static String notificationTitle(String title, String body, boolean success) {
        String label = reminderText(title, body);
        if (label.length() > 42) label = label.substring(0, 42) + "…";
        return (success ? "⏰ " : "⚠️ ") + label;
    }

    /** 알림 본문: 예약 시각과 결과를 함께 보여준다. */
    static String notificationBody(String title, String body, long runAt,
                                   String result, boolean success) {
        StringBuilder sb = new StringBuilder();
        sb.append(whenText(runAt)).append(" 예약");
        String label = reminderText(title, body);
        if (success && isSimpleReminder(title, body)) {
            sb.append(" · ").append(label);
        } else if (result != null && !result.trim().isEmpty()) {
            String r = result.trim();
            sb.append(" · ").append(r.length() > 140 ? r.substring(0, 140) + "…" : r);
        } else {
            sb.append(success ? " · 끝났어요." : " · 마치지 못했어요.");
        }
        return sb.toString();
    }

    /** ACTION_SET_ALARM 요일(1=일요일..7=토요일). 일회성은 빈 목록(반복 방지). */
    static List<Integer> daysFor(String recurrence, long runAt) {
        List<Integer> days = new ArrayList<>();
        if (recurrence == null || recurrence.isEmpty()) return days;
        if (recurrence.contains("매일")) {
            for (int d = 1; d <= 7; d++) days.add(d);
        } else if (recurrence.contains("평일")) {
            for (int d = 2; d <= 6; d++) days.add(d);
        } else {
            String[] names = {"일요일", "월요일", "화요일", "수요일", "목요일", "금요일", "토요일"};
            for (int i = 0; i < names.length; i++) {
                if (recurrence.contains(names[i])) days.add(i + 1);
            }
            if (days.isEmpty() && recurrence.contains("매주")) {
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(runAt);
                days.add(cal.get(Calendar.DAY_OF_WEEK));
            }
        }
        return days;
    }

    /** 시계 앱은 다음 발생 시각만 잡으므로, 24시간 밖 일회성은 콜라 예약만 쓴다. */
    static boolean clockEligible(long runAt, long now, String recurrence) {
        if (runAt <= now) return false;
        if (!daysFor(recurrence, runAt).isEmpty()) return true;
        return runAt - now <= 24L * 3600L * 1000L;
    }

    /**
     * getNextAlarmClock 결과로 등록을 검증한다. 다음 알람이 다른 알람이면
     * 등록됐어도 이 방법으로는 확인이 안 되므로 UNVERIFIED로 구분한다.
     */
    static ClockVerify verifyNextAlarm(long nextTrigger, String nextPackage, long runAt) {
        if (nextTrigger <= 0) return ClockVerify.FAILED;
        boolean timeMatch = Math.abs(nextTrigger - runAt) <= 120_000L;
        String pkg = nextPackage == null ? "" : nextPackage.toLowerCase(Locale.ROOT);
        boolean clockPkg = pkg.contains("clock") || pkg.contains("sec.android")
                || pkg.contains("samsung");
        if (timeMatch && clockPkg) return ClockVerify.VERIFIED;
        if (nextTrigger < runAt - 120_000L) return ClockVerify.UNVERIFIED;
        return ClockVerify.UNVERIFIED;
    }

    /** GPT 검토: 등록 전후 비교. 같은 시각 알람이 이미 있었으면 신규 등록으로 오인하지 않는다. */
    static ClockVerify verifyNextAlarm(long beforeTrigger, String beforePackage,
                                       long nextTrigger, String nextPackage, long runAt) {
        ClockVerify after = verifyNextAlarm(nextTrigger, nextPackage, runAt);
        if (after != ClockVerify.VERIFIED) return after;
        if (verifyNextAlarm(beforeTrigger, beforePackage, runAt) == ClockVerify.VERIFIED) {
            return ClockVerify.UNVERIFIED;
        }
        return ClockVerify.VERIFIED;
    }

    static boolean sameClockAlarmAlready(long beforeTrigger, String beforePackage, long runAt) {
        return verifyNextAlarm(beforeTrigger, beforePackage, runAt) == ClockVerify.VERIFIED;
    }

    static String recurrenceOf(String body) {
        if (body == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\[반복:([^\\]]+)\\]").matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }

    static boolean isWakeTask(String title, String body) {
        return (body != null && body.contains("[삼성시계]")) || isWakeRequest(title) || isWakeRequest(body);
    }

    /** 중복 키: 제목·시각(분)·반복요일·유형(기상/일반). 동일하면 기존 id, 없으면 -1. */
    static long findDuplicateTask(java.util.List<String[]> tasks, String title, String body,
                                  long runAt, String recurrence, boolean wake) {
        if (tasks == null) return -1L;
        String wantTitle = compact(reminderText(title, body));
        String wantRec = recurrence == null ? "" : recurrence.trim();
        for (String[] t : tasks) {
            try {
                long existingRunAt = Long.parseLong(t[4]);
                if (Math.abs(existingRunAt - runAt) > 60_000L) continue;
                if (!compact(reminderText(t[1], t[2])).equals(wantTitle)) continue;
                if (!recurrenceOf(t[2]).equals(wantRec)) continue;
                if (isWakeTask(t[1], t[2]) != wake) continue;
                return Long.parseLong(t[0]);
            } catch (Exception ignored) {}
        }
        return -1L;
    }

    static boolean isCancelAll(String text) {
        if (text == null) return false;
        String c = compact(text);
        boolean all = c.contains("다취소") || c.contains("전부취소") || c.contains("모두취소")
                || c.contains("전부지워") || c.contains("모두지워") || c.contains("다지워")
                || c.contains("전부삭제") || c.contains("모두삭제");
        return all && (c.contains("예약") || c.contains("알람") || c.contains("알림"));
    }

    static int notificationId(long taskId) {
        return 4000 + (int) Math.floorMod(taskId, 100000L);
    }

    static String samsungCancelGuide() {
        return "삼성 시계 앱 알람은 표준 기능으로 콜라가 확실히 취소할 수 없어요. "
                + "시계 앱에서 직접 꺼주세요. 콜라 자체 예약은 취소했어요.";
    }

    static String clockStatusText(ClockVerify v, long runAt) {
        String when = whenText(runAt);
        switch (v) {
            case VERIFIED:
                return "삼성 시계 알람 등록을 확인했어요, 승운님. " + when
                        + " 알람이 시계 앱에 걸려 있고, 콜라 자체 예약도 같이 유지해요.";
            case UNVERIFIED:
                return "삼성 시계 알람 등록을 요청했지만, 다음 알람이 달라서 등록 여부를 "
                        + "확인하지 못했어요, 승운님. 같은 시각 알람이 원래 있었을 수도 있어 등록됐다고 단정하지 않을게요. "
                        + "콜라 자체 예약(" + when + ")은 그대로 유지돼요.";
            default:
                return "삼성 시계 알람 등록을 확인하지 못했어요, 승운님. "
                        + "콜라 자체 예약(" + when + ")으로 알려드릴게요.";
        }
    }
}
