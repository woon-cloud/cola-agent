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
            return "페이지를 읽지 못했어요. 주소나 연결을 확인해 주세요.";
        }
    }

    public static String miniAppTemplate(String name, String description) {
        String safeName = name.replace("<", "").replace(">", "");
        String safeDesc = description.replace("<", "").replace(">", "");
        return "<!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>*{box-sizing:border-box}body{font-family:sans-serif;background:#0E0F12;color:#F3EFE8;"
                + "padding:22px 18px 40px;margin:0}h2{font-size:24px;margin:6px 0 4px}p{color:#A8A29A;line-height:1.5}"
                + ".card{background:#1B1D22;border:1px solid #2C2F36;border-radius:20px;padding:16px;margin-top:16px}"
                + ".row{display:flex;gap:8px}input{flex:1;font-size:16px;padding:13px 14px;border-radius:14px;"
                + "border:1px solid #2C2F36;background:#14161A;color:#F3EFE8;outline:none}"
                + "button{font-size:15px;font-weight:700;padding:13px 18px;border-radius:999px;border:0;"
                + "background:#E03A3A;color:#fff}.ghost{background:#23262D;color:#F3EFE8;padding:8px 13px;font-size:13px}"
                + "ul{list-style:none;padding:0;margin:6px 0 0}li{display:flex;justify-content:space-between;"
                + "align-items:center;gap:10px;padding:12px 2px;border-bottom:1px solid #23262D}"
                + ".empty{color:#7C766C;text-align:center;padding:22px 0}</style></head><body>"
                + "<h2>" + safeName + "</h2><p>" + safeDesc + "</p>"
                + "<div class=\"card\"><div class=\"row\"><input id=\"t\" placeholder=\"기록할 내용\">"
                + "<button onclick=\"add()\">추가</button></div><ul id=\"list\"></ul></div>"
                + "<script>let items=[];try{items=JSON.parse(localStorage.getItem('items')||'[]')}catch(e){}"
                + "function save(){localStorage.setItem('items',JSON.stringify(items))}"
                + "function draw(){var el=document.getElementById('list');"
                + "el.innerHTML=items.length?items.map(function(x,i){return '<li><span>'+x+'</span>"
                + "<button class=ghost onclick=del('+i+')>삭제</button></li>'}).join('')"
                + ":'<div class=empty>아직 기록이 없어요</div>'}"
                + "function add(){let v=document.getElementById('t').value.trim();if(!v)return;items.push(v);"
                + "save();document.getElementById('t').value='';draw()}"
                + "function del(i){items.splice(i,1);save();draw()}draw();</script>"
                + "</body></html>";
    }
}
