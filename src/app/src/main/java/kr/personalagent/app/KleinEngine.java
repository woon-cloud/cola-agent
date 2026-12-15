package kr.personalagent.app;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** 141: FLUX.2 Klein 시험 엔진·모델 다운로드. 실패해도 기존 SD 엔진은 그대로다. */
final class KleinEngine {
    interface Progress { void on(long done, long total, String label); }
    static volatile boolean downloading;
    private static volatile boolean cancel;
    private static volatile boolean loaded;
    private static volatile boolean verified;
    static volatile String lastLoadError = "";

    private static final String RAW = "https://raw.githubusercontent.com/woon-cloud/cola-agent/main/klein/";
    // 파일명, URL, 바이트, sha256
    private static final String[][] FILES = {
        {"libcola_sd_klein.so.part00", RAW+"libcola_sd_klein.so.part00", "16777216", "e0ccc1a56e703fdb8a50ce840f1b85e673d82e94f5360b98ebc18284be9651b2"},
        {"libcola_sd_klein.so.part01", RAW+"libcola_sd_klein.so.part01", "16777216", "2eb5b1d9245304555ba64d3278a0426ca63480cf98fd49b9108213176320b180"},
        {"libcola_sd_klein.so.part02", RAW+"libcola_sd_klein.so.part02", "16777216", "bc137f2e263f2b32952f5f1531dbdb1a36af87da9199f86dede660225ea9543f"},
        {"libcola_sd_klein.so.part03", RAW+"libcola_sd_klein.so.part03", "15426096", "d63647ea41f686cb62b09358cd09d5d74ff583270de40987348244955c4cf4eb"},
        {"flux-2-klein-4b-Q4_0.gguf", "https://huggingface.co/leejet/FLUX.2-klein-4B-GGUF/resolve/main/flux-2-klein-4b-Q4_0.gguf", "2460378560", "d1023499ef3f2f82ff7c50e6778495195c1b6cc34835741778868428111f9ff4"},
        {"Qwen3-4B-Q4_K_M.gguf", "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf", "2497281312", "f6f851777709861056efcdad3af01da38b31223a3ba26e61a4f8bf3a2195813a"},
        {"flux2-vae.safetensors", "https://huggingface.co/Comfy-Org/vae-text-encorder-for-flux-klein-4b/resolve/main/split_files/vae/flux2-vae.safetensors", "336211292", "868fe7b343cc8f3a19dbcfcafbc3d5f888802be3f89bd81b65b3621a066ce8f3"},
    };
    static final long TOTAL_BYTES = 65757744L + 2460378560L + 2497281312L + 336211292L;
    static final String SO_SHA = "f39ec2c9163dad8ff0c7428a60b827331bd4cabd048c1fe02edcbd6724fb2524";

    private KleinEngine() {}
    static File dir(Context c) { File d = new File(c.getFilesDir(), "klein"); d.mkdirs(); return d; }
    static File soFile(Context c) { return new File(dir(c), "libcola_sd_klein.so"); }
    static long downloadedBytes(Context c) {
        long sum = 0;
        for (String[] f : FILES) {
            File done = new File(dir(c), f[0]), part = new File(dir(c), f[0] + ".part");
            sum += done.exists() ? Math.min(done.length(), Long.parseLong(f[2]))
                    : (part.exists() ? part.length() : 0);
        }
        return sum;
    }
    static boolean ready(Context c) {
        if (!soFile(c).exists() || soFile(c).length() != 65757744L) return false;
        for (int i = 4; i < FILES.length; i++) {
            File f = new File(dir(c), FILES[i][0]);
            if (!f.exists() || f.length() != Long.parseLong(FILES[i][2])) return false;
        }
        return true;
    }
    static void cancelDownload() { cancel = true; }
    static File diffusionFile(Context c) { return new File(dir(c), FILES[4][0]); }
    static File llmFile(Context c) { return new File(dir(c), FILES[5][0]); }
    static File vaeFile(Context c) { return new File(dir(c), FILES[6][0]); }
    /** 142 Cue: manifest 크기·SHA가 전부 맞을 때만 로드한다. 한 번 검증하면 프로세스 안에서는 재사용. */
    static synchronized boolean verifyManifest(Context c) {
        if (verified) return true;
        if (!ready(c)) return false;
        try {
            if (!sha256(soFile(c)).equals(SO_SHA)) return false;
            for (int i = 4; i < FILES.length; i++) {
                File f = new File(dir(c), FILES[i][0]);
                if (f.length() != Long.parseLong(FILES[i][2]) || !sha256(f).equals(FILES[i][3])) return false;
            }
            verified = true; return true;
        } catch (Exception e) { return false; }
    }

    static synchronized boolean loadLibrary(Context c) {
        if (loaded) return true;
        if (!ready(c)) { lastLoadError = "파일 크기 불일치 so=" + soFile(c).length(); return false; }
        if (!verifyManifest(c)) { lastLoadError = "해시 검증 실패"; return false; }
        // 143 실기기: filesDir에서 직접 로드 실패. codeCache로 복사해 읽기전용+실행권한으로 로드.
        try {
            File cache = new File(c.getCodeCacheDir(), "libcola_sd_klein.so");
            if (!cache.exists() || cache.length() != soFile(c).length()) {
                File tmp = new File(c.getCodeCacheDir(), "libcola_sd_klein.so.tmp");
                try (InputStream in = new BufferedInputStream(new FileInputStream(soFile(c)));
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[1 << 20]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (!sha256(tmp).equals(SO_SHA)) { tmp.delete(); lastLoadError = "복사본 해시 불일치"; return false; }
                if (cache.exists()) cache.delete();
                if (!tmp.renameTo(cache)) { lastLoadError = "codeCache 이동 실패"; return false; }
            }
            cache.setReadable(true, true); cache.setExecutable(true, true); cache.setReadOnly();
            try { System.load(cache.getAbsolutePath()); }
            catch (Throwable e1) {
                // 폴백: 원본 경로도 시도하고 두 오류를 모두 남긴다
                try { System.load(soFile(c).getAbsolutePath()); }
                catch (Throwable e2) {
                    lastLoadError = "codeCache: " + e1 + " / files: " + e2
                        + " so=" + soFile(c).length() + " cache=" + cache.length()
                        + " exec=" + cache.canExecute() + " read=" + cache.canRead();
                    return false;
                }
            }
            loaded = true; lastLoadError = ""; return true;
        } catch (Throwable e) { lastLoadError = String.valueOf(e); return false; }
    }

    static void download(Context c, Progress p) throws Exception {
        if (downloading) return;
        downloading = true; cancel = false;
        try {
            long base = 0;
            for (String[] f : FILES) {
                long size = Long.parseLong(f[2]);
                File done = new File(dir(c), f[0]);
                if (done.exists() && done.length() == size && sha256(done).equals(f[3])) {
                    base += size; if (p != null) p.on(base, TOTAL_BYTES, f[0]); continue;
                }
                if (done.exists()) done.delete();
                downloadOne(c, f, base, p);
                base += size;
            }
            // 엔진 조각 합치기 + 해시 검증
            File so = soFile(c), tmp = new File(dir(c), "libcola_sd_klein.so.tmp");
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
                byte[] buf = new byte[1 << 20];
                for (int i = 0; i < 4; i++) {
                    try (InputStream in = new BufferedInputStream(
                            new FileInputStream(new File(dir(c), FILES[i][0])))) {
                        int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                }
            }
            if (!sha256(tmp).equals(SO_SHA)) { tmp.delete(); throw new IOException("엔진 해시 불일치"); }
            if (so.exists()) so.delete();
            if (!tmp.renameTo(so)) throw new IOException("엔진 파일 이동 실패");
            so.setReadOnly();
            if (!loadLibrary(c)) throw new IOException("엔진 로드 실패: " + lastLoadError + " (기존 엔진은 그대로예요)");
        } finally { downloading = false; }
    }

    private static void downloadOne(Context c, String[] f, long base, Progress p) throws Exception {
        File part = new File(dir(c), f[0] + ".part"), done = new File(dir(c), f[0]);
        long size = Long.parseLong(f[2]);
        Exception last = null;
        for (int attempt = 0; attempt < 4 && !cancel; attempt++) {
            try {
                long have = part.exists() ? part.length() : 0;
                if (have > size) { part.delete(); have = 0; }
                HttpURLConnection con = (HttpURLConnection) new URL(f[1]).openConnection();
                con.setConnectTimeout(30000); con.setReadTimeout(60000);
                if (have > 0) con.setRequestProperty("Range", "bytes=" + have + "-");
                int code = con.getResponseCode();
                if (code == 416) { part.delete(); continue; }
                if (code != 200 && code != 206) throw new IOException("HTTP " + code);
                boolean append = code == 206 && have > 0;
                if (!append) have = 0;
                try (InputStream in = new BufferedInputStream(con.getInputStream());
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(part, append))) {
                    byte[] buf = new byte[1 << 18]; int n; long got = have;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel) throw new IOException("취소됨");
                        out.write(buf, 0, n); got += n;
                        if (p != null) p.on(base + got, TOTAL_BYTES, f[0]);
                    }
                }
                if (part.length() != size) throw new IOException("크기 불일치 " + part.length());
                if (!sha256(part).equals(f[3])) { part.delete(); throw new IOException("해시 불일치"); }
                if (done.exists()) done.delete();
                if (!part.renameTo(done)) throw new IOException("파일 이동 실패");
                return;
            } catch (Exception e) {
                last = e;
                if (cancel) break;
                Thread.sleep(2000L * (attempt + 1));
            }
        }
        throw last != null ? last : new IOException("다운로드 실패");
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            byte[] buf = new byte[1 << 20]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
