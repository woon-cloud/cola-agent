package kr.personalagent.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 벼리 공주 미니앱(콜라 이식본).
 *
 * 화면·기능·말투는 피클 쪽 원본 미니앱과 같게 맞추고, 톤만 콜라의 다크 테마로 바꿨다.
 * 원본 개인 자료(날짜·대화·캡처)는 APK에 넣지 않는다. 날짜·지역은 미니앱 설정에서
 * 입력받아 휴대폰 안(mini_app_data)에만 저장하고, 카톡 통합본·캡처는 내부 파일에 둔다.
 * localStorage 키(daily_*, letter_* 등)는 원본과 똑같이 유지해 데이터가 그대로 이어진다.
 * 인사 생성은 폰 두뇌만 쓴다(서버 두뇌로 보내지 않음).
 */
public final class ByeoriPrincess {
    public static final String NAME = "벼리 공주";
    /** 화면 구성이 바뀌면 이 값을 올린다(설치된 미니앱 HTML을 한 번 새로 깔아 준다). */
    private static final String MARKER = "byeori-cola-v2";
    private static final String ASSET_PATH = "miniapps/byeori_princess.html";
    private static final String DEFAULT_CITY = "평택";
    private static final String[] DAILY_KEYS = {
            "daily_commute_in", "daily_commute_out", "daily_goodnight",
            "daily_sat_wakeup", "daily_sat_goodnight",
            "daily_sun_wakeup", "daily_sun_goodnight",
            "daily_hol_keep_wakeup", "daily_hol_keep_goodnight",
            "daily_hol_last_wakeup", "daily_hol_last_goodnight"
    };
    private static final String RULES =
            "말투: 다정한 반말, \"내 공주❤️\" 호칭, 물결(~)과 구어체, 이모지는 과하지 않게, "
            + "문장마다 줄바꿈, 꽉 찬 빨간 하트. "
            + "지시에 없는 개인 사실(여행·숙소·건강 등)은 지어내지 마라.";

    private ByeoriPrincess() {}

    /** 미니앱 탭에서 바로 보이게 시드한다. 기존 데이터는 유지하고 화면만 갱신한다. */
    public static long ensureSeeded(Context context, AgentDb db) {
        long id = db.findMiniAppByName(NAME);
        String description = "오늘의 인사 11종 · 편지 쓰기 · 보관함 · 카톡 대화 기록";
        String html = loadHtml(context);
        if (id < 0) {
            return db.addMiniApp(NAME, description, html);
        }
        String[] app = db.getMiniApp(id);
        if (app != null && (app[2] == null || !app[2].contains(MARKER))) {
            db.updateMiniApp(id, description, html);
        }
        return id;
    }

    /** 화면 HTML은 APK 자산에서 읽는다(코드에 긴 문자열로 넣지 않는다). */
    private static String loadHtml(Context context) {
        try (InputStream in = context.getAssets().open(ASSET_PATH)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return fallbackHtml();
        }
    }

    /**
     * 매일 04:30 루틴: 인사 11종을 조용히 새로 채운다(알림·채팅 말풍선 없음).
     * 폰 두뇌만 쓰고, 실패하면 날짜별 기본 인사로 채운다.
     */
    public static void refreshDailyGreetings(Context context) {
        refreshDailyGreetings(context, false);
    }

    /** force=true면 오늘 이미 채웠어도 다시 쓴다(미니앱의 '새로 받기'). */
    public static void refreshDailyGreetings(Context context, boolean force) {
        AgentDb db = new AgentDb(context);
        try {
            long id = ensureSeeded(context, db);
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
            if (!force && today.equals(db.loadMiniAppData(id, "daily_greetings_date"))) {
                boolean all = true;
                for (String key : DAILY_KEYS) {
                    String value = db.loadMiniAppData(id, key);
                    if (value == null || value.trim().isEmpty()) { all = false; break; }
                }
                if (all) return;
            }
            String city = db.loadMiniAppData(id, "byeori_weather_city");
            if (city == null || city.trim().isEmpty()) city = DEFAULT_CITY;
            String weather = fetchWeather(city.trim());
            JSONObject greetings = generateWithPhoneBrain(context, city.trim(), weather);
            if (greetings == null) greetings = fallbackGreetings();
            JSONObject fallback = fallbackGreetings();
            for (String key : DAILY_KEYS) {
                String value = greetings.optString(key, "").trim();
                if (value.isEmpty()) value = fallback.optString(key, "");
                if (!value.isEmpty()) db.saveMiniAppData(id, key, value);
            }
            db.saveMiniAppData(id, "daily_greetings_date", today);
            db.audit("byeori_greetings_refreshed", today);
        } finally {
            db.close();
        }
    }

    private static JSONObject generateWithPhoneBrain(Context context, String city, String weather) {
        if (!LocalBrain.ready(context)) return null;
        StringBuilder keys = new StringBuilder();
        for (String key : DAILY_KEYS) {
            if (keys.length() > 0) keys.append(", ");
            keys.append(key);
        }
        String prompt = "여자친구에게 보낼 오늘의 인사 11종을 새로 써라. " + RULES
                + " 출근·퇴근·기상 인사는 2~3문장, 자기전 인사는 5~7문장. "
                + "날씨 지역은 " + city + "이다. "
                + (weather.isEmpty()
                        ? "날씨를 확인하지 못했으니 날씨 수치를 지어내지 말고 운전 안전 당부만 자연스럽게 넣어라. "
                        : "오늘 날씨: " + weather + ". 기상·출근·퇴근 인사에 기온과 날씨를 자연스럽게 녹이고 운전 안전 당부를 넣어라. ")
                + "어제와 같은 문장을 반복하지 마라. "
                + "결과는 설명 없이 JSON 객체 하나로만 출력하라. 키: " + keys;
        try {
            String out = LocalBrain.generatePrivate(context, prompt, 1400);
            if (out == null) return null;
            int start = out.indexOf('{');
            int end = out.lastIndexOf('}');
            if (start < 0 || end <= start) return null;
            return new JSONObject(out.substring(start, end + 1));
        } catch (Throwable e) {
            return null;
        }
    }

    private static JSONObject fallbackGreetings() {
        JSONObject out = new JSONObject();
        int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
        String[] opens = {"내 공주❤️", "내 공주❤️ 오늘도", "내 공주❤️ 아침부터"};
        String open = opens[day % opens.length];
        try {
            for (String key : DAILY_KEYS) {
                String value;
                if (key.contains("goodnight")) {
                    value = open + " 오늘 하루도 고생 많았어~\n푹 자고 좋은 꿈 꿔~\n"
                            + "내일도 내가 옆에 있을게~\n사랑해❤️";
                } else if (key.equals("daily_commute_out")) {
                    value = "내 공주❤️ 퇴근길 조심히 와~\n오늘도 수고했어, 사랑해❤️";
                } else {
                    value = open + " 좋은 아침이야~\n오늘도 운전 조심히 하고 따뜻하게 입어~\n사랑해❤️";
                }
                out.put(key, value);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 날씨 한 줄 요약. 실패하면 빈 문자열(수치를 지어내지 않는다). */
    private static String fetchWeather(String city) {
        try {
            String query = DEFAULT_CITY.equals(city) ? "Pyeongtaek" : city;
            URL url = new URL("https://wttr.in/"
                    + URLEncoder.encode(query, "UTF-8") + "?format=j1&lang=ko");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "cola-agent");
            if (conn.getResponseCode() != 200) return "";
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject json = new JSONObject(body.toString());
            JSONObject current = json.getJSONArray("current_condition").getJSONObject(0);
            JSONObject today = json.getJSONArray("weather").getJSONObject(0);
            String desc = "";
            try {
                desc = current.getJSONArray("lang_ko").getJSONObject(0).optString("value", "");
            } catch (Exception ignored) {}
            if (desc.isEmpty()) {
                desc = current.getJSONArray("weatherDesc").getJSONObject(0).optString("value", "");
            }
            return city + " " + desc + ", 현재 " + current.optString("temp_C", "?") + "도, "
                    + "최고 " + today.optString("maxtempC", "?") + "도 최저 "
                    + today.optString("mintempC", "?") + "도";
        } catch (Exception e) {
            return "";
        }
    }

    /** 자산을 못 읽었을 때만 쓰는 최소 화면(정상 배포에서는 쓰이지 않는다). */
    private static String fallbackHtml() {
        return "<!-- " + MARKER + " --><!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>벼리 공주</title><style>body{background:#121216;color:#F4F2EF;"
                + "font-family:sans-serif;padding:24px}</style></head><body>"
                + "<h1>👑 벼리 공주</h1><p>화면을 불러오지 못했어요. 앱을 다시 설치해 주세요.</p>"
                + "</body></html>";
    }
}
