package kr.personalagent.app;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;

public final class UpdateManager {
    public static final class UpdateInfo {
        public long versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String sha256 = "";
        public String notes = "";
        public boolean mandatory;
    }

    public interface Callback {
        void onUpdate(UpdateInfo info);
        void onNoUpdate(String message);
        void onError(String message);
    }

    public interface InstallCallback {
        void onStarted(String message);
        void onError(String message);
        default void onProgress(long done, long total) {}
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public UpdateManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public long currentVersionCode() {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public String currentVersionName() {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    public void check(String manifestUrl, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                UpdateInfo info = parseManifest(httpGetText(manifestUrl));
                // 199: raw CDN이 옛 update.json을 캐시로 내주면 새 버전이 있어도
                // '최신'으로 오판한다(198 실기기). 최신 판정일 때만 GitHub API
                // contents(raw)로 교차 확인해 더 새 버전이면 그쪽을 쓴다.
                if (info.versionCode <= currentVersionCode()) {
                    String apiUrl = apiContentsUrl(manifestUrl);
                    if (apiUrl != null) {
                        try {
                            UpdateInfo viaApi = parseManifest(httpGetText(apiUrl,
                                    "application/vnd.github.raw+json"));
                            if (viaApi.versionCode > info.versionCode) info = viaApi;
                        } catch (Exception ignored) {
                            // 교차 확인 실패는 raw 결과를 그대로 쓴다.
                        }
                    }
                }
                final UpdateInfo result = info;
                String checkedAt = new java.text.SimpleDateFormat("HH:mm",
                        java.util.Locale.KOREA).format(new java.util.Date());
                if (result.versionCode > currentVersionCode()) {
                    if (result.apkUrl.isEmpty() || result.sha256 == null
                            || result.sha256.trim().length() != 64) {
                        mainHandler.post(() -> callback.onError(
                                "새 버전 정보가 올바르지 않아요. 다시 확인해 주세요."));
                    } else {
                        mainHandler.post(() -> callback.onUpdate(result));
                    }
                } else if (result.versionCode <= 0) {
                    mainHandler.post(() -> callback.onError(
                            "업데이트 정보를 읽지 못했어요. 다시 확인해 주세요."));
                } else {
                    mainHandler.post(() -> callback.onNoUpdate(
                            "지금 버전 " + currentVersionName() + " · 최신 버전이에요"
                                    + " · 원격 " + result.versionName + " · " + checkedAt + " 확인"
                                    + " · 눌러서 다시 확인"));
                }
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError("업데이트를 확인하지 못했어요. 연결을 확인해 주세요."));
            }
        });
    }

    private UpdateInfo parseManifest(String json) throws Exception {
        JSONObject object = new JSONObject(json);
        UpdateInfo info = new UpdateInfo();
        info.versionCode = object.optLong("versionCode", 0);
        info.versionName = object.optString("versionName", "");
        info.apkUrl = object.optString("apkUrl", "");
        info.sha256 = object.optString("sha256", "");
        info.notes = object.optString("notes", "");
        info.mandatory = object.optBoolean("mandatory", false);
        return info;
    }

    /** raw.githubusercontent.com/<owner>/<repo>/<ref>/<path> → API contents 주소. 아니면 null. */
    static String apiContentsUrl(String manifestUrl) {
        if (manifestUrl == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+?)(\\?.*)?$")
                .matcher(manifestUrl.trim());
        if (!m.matches()) return null;
        return "https://api.github.com/repos/" + m.group(1) + "/" + m.group(2)
                + "/contents/" + m.group(4) + "?ref=" + m.group(3);
    }

    public void downloadAndInstall(UpdateInfo info, InstallCallback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            String stage = "folder";
            File apkFile = null;
            try {
                File dir = new File(context.getCacheDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("업데이트 폴더를 만들 수 없어요.");
                if (info.sha256 == null || info.sha256.trim().length() != 64) {
                    throw new SecurityException("업데이트 해시 정보가 없어 설치를 중단했어요.");
                }
                stage = "space";
                long free = dir.getUsableSpace();
                // 다운로드 1회분 + 설치 세션 복사본 + 여유. 지난 판 캐시는 먼저 정리한다.
                File[] stale = dir.listFiles();
                if (stale != null) for (File old : stale) {
                    if (!old.getName().equals("personal-agent-" + info.versionCode + ".apk")) old.delete();
                }
                if (free > 0 && free < 170L * 1024 * 1024) {
                    throw new IllegalStateException("저장공간이 부족해 업데이트를 받을 수 없어요.");
                }
                File apk = new File(dir, "personal-agent-" + info.versionCode + ".apk");
                apkFile = apk;
                stage = "download";
                Exception last = null;
                for (int attempt = 0; attempt < 3; attempt++) {
                    try { download(info.apkUrl, apk, callback); last = null; break; }
                    catch (Exception e) {
                        last = e;
                        try { Thread.sleep(1500L * (attempt + 1)); } catch (InterruptedException ie) { throw ie; }
                    }
                }
                if (last != null) throw last;
                stage = "hash";
                String actual = sha256(apk);
                if (!actual.equalsIgnoreCase(info.sha256.trim())) {
                    apk.delete();
                    throw new SecurityException("APK 해시가 일치하지 않아 설치를 중단했어요.");
                }
                stage = "verify";
                verifyApk(apk, info.versionCode);
                stage = "session";
                install(apk);
                mainHandler.post(() -> callback.onStarted(
                        "새 버전을 검증했어요. 설치 확인 화면이 뜨면 승인해 주세요."));
            } catch (Exception e) {
                // 실패한 APK를 남기면 다음 시도가 416으로 영구 실패한다. 반드시 지운다.
                if (apkFile != null) apkFile.delete();
                String reason = e.getMessage() == null || e.getMessage().isEmpty()
                        ? e.getClass().getSimpleName() : e.getMessage();
                String detail = "업데이트 설치에 실패했어요 (" + stage + ": " + reason
                        + "). 다시 시도해 주세요.";
                mainHandler.post(() -> callback.onError(detail));
            }
        });
    }

    private String httpGetText(String urlText) throws Exception {
        return httpGetText(urlText, "application/json");
    }

    private String httpGetText(String urlText, String accept) throws Exception {
        String bust = urlText + (urlText.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        HttpURLConnection connection = (HttpURLConnection) new URL(bust).openConnection();
        connection.setUseCaches(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept", accept);
        // 199: 중간 CDN 캐시가 옛 매니페스트를 내주지 않게 명시한다.
        connection.setRequestProperty("Cache-Control", "no-cache");
        connection.setRequestProperty("Pragma", "no-cache");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) builder.append(line);
            return builder.toString();
        } finally {
            connection.disconnect();
        }
    }

    private void download(String urlText, File destination, InstallCallback callback) throws Exception {
        long existing = destination.exists() ? destination.length() : 0L;
        HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        if (existing > 0) connection.setRequestProperty("Range", "bytes=" + existing + "-");
        int code = connection.getResponseCode();
        if (code == 416 && existing > 0) {
            // 캐시에 완주한 파일이 남아 Range가 파일 끝을 가리킨 경우. 지우고 0부터 받는다.
            connection.disconnect();
            destination.delete();
            download(urlText, destination, callback);
            return;
        }
        if (code != 200 && code != 206) {
            connection.disconnect();
            throw new IllegalStateException("다운로드 HTTP " + code);
        }
        boolean append = existing > 0 && code == 206;
        if (!append) existing = 0L;
        try (InputStream input = connection.getInputStream();
             OutputStream output = new FileOutputStream(destination, append)) {
            long contentLength = connection.getContentLengthLong();
            final long total = contentLength > 0 ? contentLength + existing : contentLength;
            long done = existing;
            long lastReport = 0;
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                done += read;
                long now = System.currentTimeMillis();
                if (now - lastReport >= 500) {
                    lastReport = now;
                    final long d = done;
                    mainHandler.post(() -> callback.onProgress(d, total));
                }
            }
            final long d = done;
            mainHandler.post(() -> callback.onProgress(d, total));
        } finally {
            connection.disconnect();
        }
    }

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        StringBuilder builder = new StringBuilder();
        for (byte b : digest.digest()) builder.append(String.format("%02x", b));
        return builder.toString();
    }

    private void verifyApk(File apk, long expectedVersionCode) throws Exception {
        PackageManager pm = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (archive == null) throw new SecurityException("APK 정보를 읽을 수 없어요.");
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new SecurityException("패키지명이 달라 설치를 중단했어요.");
        }
        long archiveVersion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? archive.getLongVersionCode() : archive.versionCode;
        if (archiveVersion <= currentVersionCode() || archiveVersion != expectedVersionCode) {
            throw new SecurityException("버전 정보가 일치하지 않아 설치를 중단했어요.");
        }

        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        Set<String> installedSignatures = signatures(installed);
        Set<String> archiveSignatures = signatures(archive);
        if (installedSignatures.isEmpty() || !installedSignatures.equals(archiveSignatures)) {
            throw new SecurityException("서명이 달라 설치를 중단했어요.");
        }
    }

    private Set<String> signatures(PackageInfo info) {
        Set<String> result = new HashSet<>();
        Signature[] signatures;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null) {
            signatures = info.signingInfo.getApkContentsSigners();
        } else {
            signatures = info.signatures;
        }
        if (signatures != null) {
            for (Signature signature : signatures) {
                result.add(Arrays.toString(signature.toByteArray()));
            }
        }
        return result;
    }

    private void install(File apk) throws Exception {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }

        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            try (InputStream input = new FileInputStream(apk);
                 OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                session.fsync(output);
            }
            Intent intent = new Intent(context, InstallReceiver.class)
                    .setAction(InstallReceiver.ACTION_INSTALL_STATUS);
            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    context, sessionId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            session.commit(pendingIntent.getIntentSender());
        }
    }
}
