package kr.personalagent.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Tools {
    private Tools() {}

    private static final String[] SENSITIVE = {"결제", "구매", "예매 완료", "예약 확정", "전송", "보내기", "삭제", "송금", "이체", "주문하기", "확인 및 결제", "발행", "게시하기", "업로드"};

    public static boolean isSensitive(String text) {
        if (text == null) return false;
        for (String s : SENSITIVE) if (text.contains(s)) return true;
        return false;
    }

    public static String openAppByName(Context ctx, String name) {
        String q = name.trim().toLowerCase();
        PackageManager pm = ctx.getPackageManager();
        // known aliases first
        String[][] alias = {{"네이버", "com.nhn.android.search"}, {"카카오톡", "com.kakao.talk"}, {"카톡", "com.kakao.talk"},
                {"유튜브", "com.google.android.youtube"}, {"크롬", "com.android.chrome"}, {"인스타", "com.instagram.android"},
                {"인스타그램", "com.instagram.android"}, {"삼성 인터넷", "com.sec.android.app.sbrowser"}};
        for (String[] a : alias) {
            if (q.contains(a[0])) {
                Intent i = pm.getLaunchIntentForPackage(a[1]);
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(i); return a[0] + " 열었어요."; }
            }
        }
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        ResolveInfo best = null;
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString().toLowerCase();
            if (label.equals(q)) { best = ri; break; }
            if (best == null && (label.contains(q) || q.contains(label))) best = ri;
        }
        if (best == null) return name + " 앱을 찾을 수 없어요.";
        Intent i = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
        if (i == null) return name + " 앱을 열 수 없어요.";
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        return best.loadLabel(pm) + " 열었어요.";
    }

    private static String fetch(String urlStr, int maxChars) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        conn.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) != -1 && sb.length() < maxChars) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    public static String stripHtml(String html) {
        String s = html.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?is)<[^>]+>", " ");
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
        return s.replaceAll("\\s+", " ").trim();
    }

    public static String webSearch(String query) {
        try {
            String html = fetch("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8"), 400000);
            StringBuilder out = new StringBuilder();
            Matcher m = Pattern.compile("(?is)result__a[^>]*>(.*?)</a>.*?result__snippet[^>]*>(.*?)</a>").matcher(html);
            int count = 0;
            while (m.find() && count < 5) {
                out.append(count + 1).append(". ").append(stripHtml(m.group(1))).append("\n")
                        .append(stripHtml(m.group(2))).append("\n");
                count++;
            }
            if (count > 0) return out.toString().trim();
        } catch (Exception ignored) {}
        try {
            String html = fetch("https://www.bing.com/search?q=" + URLEncoder.encode(query, "UTF-8"), 400000);
            StringBuilder out = new StringBuilder();
            Matcher m = Pattern.compile("(?is)<h2[^>]*>.*?<a[^>]*>(.*?)</a>.*?</h2>.*?<p[^>]*>(.*?)</p>").matcher(html);
            int count = 0;
            while (m.find() && count < 5) {
                out.append(count + 1).append(". ").append(stripHtml(m.group(1))).append("\n")
                        .append(stripHtml(m.group(2))).append("\n");
                count++;
            }
            if (count > 0) return out.toString().trim();
        } catch (Exception ignored) {}
        return "검색 결과를 가져오지 못했어요.";
    }

    public static String webRead(String url) {
        try {
            String html = fetch(url, 600000);
            String title = "";
            Matcher tm = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
            if (tm.find()) title = stripHtml(tm.group(1));
            String body = stripHtml(html);
            if (body.length() > 3000) body = body.substring(0, 3000);
            return (title.isEmpty() ? "" : "제목: " + title + "\n") + body;
        } catch (Exception e) {
            return "페이지를 읽지 못했어요: " + e.getMessage();
        }
    }

    public static String miniAppTemplate(String name, String description) {
        String safeName = name.replace("<", "").replace(">", "");
        String safeDesc = description.replace("<", "").replace(">", "");
        return "<!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>body{font-family:sans-serif;background:#101114;color:#fff;padding:20px}"
                + "input,button{font-size:16px;padding:10px;border-radius:10px;border:0;margin:4px 0}"
                + "button{background:#fde68a;color:#111}li{margin:8px 0}</style></head><body>"
                + "<h2>" + safeName + "</h2><p>" + safeDesc + "</p>"
                + "<input id=\"t\" placeholder=\"기록할 내용\"><button onclick=\"add()\">추가</button><ul id=\"list\"></ul>"
                + "<script>let items=[];try{items=JSON.parse(AgentBridge.load('items')||'[]')}catch(e){}"
                + "function draw(){document.getElementById('list').innerHTML=items.map((x,i)=>'<li>'+x+' <button onclick=\"del('+i+')\">삭제</button></li>').join('')}"
                + "function add(){let v=document.getElementById('t').value.trim();if(!v)return;items.push(v);"
                + "AgentBridge.save('items',JSON.stringify(items));document.getElementById('t').value='';draw()}"
                + "function del(i){items.splice(i,1);AgentBridge.save('items',JSON.stringify(items));draw()}draw();</script>"
                + "</body></html>";
    }
}
