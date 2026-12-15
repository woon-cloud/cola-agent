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
import java.net.URLDecoder;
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

    public static String openUrl(Context ctx, String url, String label) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return label + " 열었어요.";
        } catch (Exception e) {
            return label + "를 열지 못했어요. 브라우저가 있는지 확인해 주세요.";
        }
    }

    private static String fetch(String urlStr, int maxChars) throws Exception {
        return fetch(urlStr, maxChars, 20000L);
    }

    /** 148 피클: readTimeout은 read()마다 리셋되므로 전체 데드라인을 따로 건다. */
    private static String fetch(String urlStr, int maxChars, long deadlineMs) throws Exception {
        long deadline = System.currentTimeMillis() + deadlineMs;
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        conn.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) != -1 && sb.length() < maxChars) {
                sb.append(buf, 0, n);
                if (System.currentTimeMillis() > deadline) { conn.disconnect(); break; }
            }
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

    private static String decodeDuckUrl(String href) {
        try {
            String h = href.replace("&amp;", "&");
            int i = h.indexOf("uddg=");
            if (i >= 0) {
                String v = h.substring(i + 5);
                int amp = v.indexOf('&');
                if (amp >= 0) v = v.substring(0, amp);
                return URLDecoder.decode(v, "UTF-8");
            }
            if (h.startsWith("//")) return "https:" + h;
            return h;
        } catch (Exception e) { return href; }
    }

    public static String webSearch(String query) {
        try {
            String html = fetch("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8"), 400000, 7500L);
            StringBuilder out = new StringBuilder();
            Matcher m = Pattern.compile("(?is)<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>.*?result__snippet[^>]*>(.*?)</a>").matcher(html);
            int count = 0;
            while (m.find() && count < 5) {
                out.append(count + 1).append(". ").append(stripHtml(m.group(2))).append("\n")
                        .append(stripHtml(m.group(3))).append("\n")
                        .append(decodeDuckUrl(m.group(1))).append("\n");
                count++;
            }
            if (count > 0) return out.toString().trim();
        } catch (Exception ignored) {}
        try {
            String html = fetch("https://www.bing.com/search?q=" + URLEncoder.encode(query, "UTF-8"), 400000, 7500L);
            StringBuilder out = new StringBuilder();
            Matcher m = Pattern.compile("(?is)<h2[^>]*>.*?<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>.*?</h2>.*?<p[^>]*>(.*?)</p>").matcher(html);
            int count = 0;
            while (m.find() && count < 5) {
                out.append(count + 1).append(". ").append(stripHtml(m.group(2))).append("\n")
                        .append(stripHtml(m.group(3))).append("\n")
                        .append(m.group(1).replace("&amp;", "&")).append("\n");
                count++;
            }
            if (count > 0) return out.toString().trim();
        } catch (Exception ignored) {}
        return "검색 결과를 가져오지 못했어요.";
    }

    public static String webRead(String url) {
        try {
            String html = fetch(url, 600000, 20000L);
            String title = "";
            Matcher tm = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
            if (tm.find()) title = stripHtml(tm.group(1));
            String body = stripHtml(html);
            String low = (title + " " + body).toLowerCase();
            if (low.contains("captcha") || low.contains("보안문자") || low.contains("자동입력 방지")
                    || low.contains("2단계 인증") || low.contains("인증번호를 입력")) {
                return "[핸드오프 필요] 이 페이지는 캡차·보안문자·2단계 인증이 필요해요. 임의로 풀지 않고 승운님께 넘길게요. 웹열기 도구로 페이지를 열면 직접 처리하실 수 있어요.\n" + url;
            }
            if ((low.contains("로그인") || low.contains("sign in") || low.contains("log in"))
                    && body.length() < 1200) {
                return "[핸드오프 필요] 로그인 세션이 필요한 페이지로 보여요. 웹열기 도구로 열면 로그인 상태를 유지한 채 볼 수 있고, 비밀번호는 승운님이 직접 입력하시면 돼요.\n" + url + "\n" + body.substring(0, Math.min(600, body.length()));
            }
            if (body.length() > 3000) body = body.substring(0, 3000);
            return (title.isEmpty() ? "" : "제목: " + title + "\n") + body;
        } catch (Exception e) {
            return "페이지를 읽지 못했어요. 주소나 연결을 확인해 주세요.";
        }
    }

    public static java.io.File downloadToFiles(Context ctx, String url, String fileName) throws Exception {
        java.io.File dir = new java.io.File(ctx.getFilesDir(), "downloads");
        if (!dir.exists()) dir.mkdirs();
        String safe = fileName.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        if (safe.isEmpty()) safe = "download.bin";
        java.io.File out = new java.io.File(dir, safe);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000); conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        try (java.io.InputStream in = conn.getInputStream();
             java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
            byte[] buf = new byte[8192]; int n; long total = 0;
            long deadline = System.currentTimeMillis() + 60000L; // 148 피클: 다운로드 전체 데드라인
            while ((n = in.read(buf)) != -1) {
                if (System.currentTimeMillis() > deadline) throw new Exception("download deadline");
                total += n;
                if (total > 50L * 1024 * 1024) throw new Exception("file too large");
                fos.write(buf, 0, n);
            }
        }
        return out;
    }

    public static String readLocalFile(java.io.File file) {
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
            String name = file.getName().toLowerCase();
            if (name.endsWith(".pdf")) {
                String raw = new String(bytes, StandardCharsets.ISO_8859_1);
                StringBuilder sb = new StringBuilder();
                Matcher m = Pattern.compile("\\(([^\\)]{2,200})\\)\\s*Tj").matcher(raw);
                while (m.find() && sb.length() < 3000) sb.append(m.group(1)).append(" ");
                return sb.length() == 0 ? "PDF에서 글자를 추출하지 못했어요. 스캔본이면 OCR이 필요해요(준비 중)." : sb.toString().trim();
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            return text.length() > 3000 ? text.substring(0, 3000) : text;
        } catch (Exception e) {
            return "파일을 읽지 못했어요.";
        }
    }

    private static void zipEntry(java.util.zip.ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String xmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /** 제목|내용을 확장자(csv/docx/xlsx/pdf/md/txt)에 맞는 파일로 만든다. */
    public static java.io.File createDocument(Context ctx, String title, String content, String ext) {
        try {
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "results");
            if (!dir.exists()) dir.mkdirs();
            String safe = title.replaceAll("[^\\p{L}\\p{N}._-]", "_");
            if (safe.isEmpty()) safe = "문서";
            java.io.File out = new java.io.File(dir, safe + "." + ext);
            if (ext.equals("csv") || ext.equals("md") || ext.equals("txt")) {
                java.nio.file.Files.write(out.toPath(), content.getBytes(StandardCharsets.UTF_8));
            } else if (ext.equals("docx")) {
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(out))) {
                    zipEntry(zos, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
                    zipEntry(zos, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
                    StringBuilder paras = new StringBuilder();
                    for (String line : content.split("\n")) {
                        paras.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(xmlEscape(line)).append("</w:t></w:r></w:p>");
                    }
                    zipEntry(zos, "word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + paras + "</w:body></w:document>");
                }
            } else if (ext.equals("xlsx")) {
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(out))) {
                    zipEntry(zos, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>");
                    zipEntry(zos, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
                    zipEntry(zos, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
                    zipEntry(zos, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
                    StringBuilder rows = new StringBuilder();
                    int r = 1;
                    for (String line : content.split("\n")) {
                        rows.append("<row r=\"").append(r).append("\">");
                        String[] cells = line.split(",", -1);
                        for (int c = 0; c < cells.length; c++) {
                            String col = String.valueOf((char) ('A' + Math.min(c, 25)));
                            rows.append("<c r=\"").append(col).append(r).append("\" t=\"inlineStr\"><is><t>").append(xmlEscape(cells[c].trim())).append("</t></is></c>");
                        }
                        rows.append("</row>"); r++;
                    }
                    zipEntry(zos, "xl/worksheets/sheet1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>" + rows + "</sheetData></worksheet>");
                }
            } else if (ext.equals("pdf")) {
                android.graphics.pdf.PdfDocument doc = new android.graphics.pdf.PdfDocument();
                android.graphics.Paint paint = new android.graphics.Paint();
                paint.setTextSize(13f);
                android.graphics.pdf.PdfDocument.PageInfo info =
                        new android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create();
                android.graphics.pdf.PdfDocument.Page page = doc.startPage(info);
                float y = 56f;
                for (String line : content.split("\n")) {
                    String rest = line;
                    while (true) {
                        int count = paint.breakText(rest, true, 495f, null);
                        if (count <= 0) break;
                        page.getCanvas().drawText(rest.substring(0, count), 50f, y, paint);
                        y += 20f;
                        rest = rest.substring(count);
                        if (rest.isEmpty() || y > 800f) break;
                    }
                    if (y > 800f) break;
                }
                doc.finishPage(page);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) { doc.writeTo(fos); }
                doc.close();
            } else {
                return null;
            }
            return out;
        } catch (Exception e) {
            return null;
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
