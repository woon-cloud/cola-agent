package kr.personalagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/**
 * 153: 최선안 확정 뒤 기존 엔진 충돌 잔재를 한 번에 밀어버린다.
 * 남기는 것: 작은두뇌 Qwen3.5-4B(폴백 Qwen3.5-2B), 이미지 SD1.5 인페인팅 기본.
 * 167: 그림 생성 일반 모델 파일은 정리 대상이 아니다(목적별 공존).
 * image_model=MODEL_INPAINT 기록은 옛 단일 선택의 흔적일 뿐, 목적별
 * 선택(modelForPurpose)과 충돌하지 않는다.
 * 166: 큰두뇌 삭제·4B 통합으로 옛 큰두뇌 파일도 정리 대상이다.
 * 지우는 것: 옛 Gemma 두뇌 파일, SDXS·DreamShaper·SDXL-Turbo 이미지 모델,
 * 다운로드 방식 Klein .so 잔재(filesDir/codeCache), 그 선택을 가리키던 설정.
 * 164: Klein은 폰에서 완주한 적이 없어 filesDir/klein 전체와 klein_trial 설정을 지운다.
 * 대화·기억·사진·미니앱은 건드리지 않는다. 한 번만 돌고 숫자를 남긴다.
 */
final class EngineSweep {
    private EngineSweep() {}

    static volatile String lastDiag = "";

    static synchronized void runOnce(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("owner", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("engine_sweep_153_done", false)) {
            run153(c, prefs);
        } else {
            lastDiag = prefs.getString("engine_sweep_153_diag", "");
        }
        if (!prefs.getBoolean("engine_sweep_164_done", false)) {
            run164(c, prefs);
        } else {
            String diag164 = prefs.getString("engine_sweep_164_diag", "");
            if (!diag164.isEmpty()) {
                lastDiag = lastDiag.isEmpty() ? diag164 : lastDiag + " · " + diag164;
            }
        }
        if (!prefs.getBoolean("engine_sweep_165_done", false)) {
            run165(c, prefs);
        } else {
            String diag165 = prefs.getString("engine_sweep_165_diag", "");
            if (!diag165.isEmpty()) {
                lastDiag = lastDiag.isEmpty() ? diag165 : lastDiag + " · " + diag165;
            }
        }
        if (!prefs.getBoolean("engine_sweep_166_done", false)) {
            run166(c, prefs);
        } else {
            String diag166 = prefs.getString("engine_sweep_166_diag", "");
            if (!diag166.isEmpty()) {
                lastDiag = lastDiag.isEmpty() ? diag166 : lastDiag + " · " + diag166;
            }
        }
    }

    /**
     * 166 승운님 결정: 큰두뇌 삭제·Qwen3.5-4B 통합. 옛 큰두뇌 모델 파일과
     * 이어받기 파일을 지워 용량을 회수하고, 옛 brain_mode=big는 fast로 이관한다.
     * 단, 대체 두뇌 4B(새 파일 또는 옛 4B 파일)가 준비됐을 때만 파일을 지운다.
     * 준비 전이면 파일을 남기고 다음 실행에 다시 시도한다(모드 이관은 먼저 한다).
     * 대화·기억·사진은 건드리지 않는다.
     */
    private static void run166(Context c, SharedPreferences prefs) {
        if ("big".equals(prefs.getString("brain_mode", ""))) {
            prefs.edit().putString("brain_mode", "fast").apply();
        }
        File filesDir = c.getFilesDir();
        File[] targets = {
                new File(filesDir, "brain9.gguf"),
                new File(filesDir, "brain9.gguf.part"),
        };
        boolean replacementReady = LocalBrain.readyQwen4(c) || LocalBrain.readyLegacy4(c);
        boolean anyLeft = false;
        for (File f : targets) if (f.isFile()) anyLeft = true;
        if (anyLeft && !replacementReady) {
            lastDiag = (lastDiag.isEmpty() ? "" : lastDiag + " · ")
                    + "166 큰두뇌 정리 보류: 대체 4B 준비 전이라 파일 유지";
            return;
        }
        int files = 0;
        long bytes = 0L;
        for (File f : targets) {
            try {
                if (f.isFile()) {
                    long len = f.length();
                    if (f.delete()) { files++; bytes += len; }
                }
            } catch (Throwable ignored) {}
        }
        String diag = "166 큰두뇌 정리: 파일 " + files + "개·" + bytes + "바이트 삭제";
        prefs.edit()
                .putBoolean("engine_sweep_166_done", true)
                .putString("engine_sweep_166_diag", diag)
                .apply();
        lastDiag = lastDiag.isEmpty() ? diag : lastDiag + " · " + diag;
    }

    /**
     * 165 승운님 결정: Kanana 모델 파일·이어받기 파일과 시험 설정을 지워 용량을 회수한다.
     * 단, 대체 작은두뇌(4B 또는 2B 폴백)가 준비됐을 때만 지운다. 준비 전이면
     * 파일을 남기고 다음 실행에 다시 시도해 폰 두뇌가 비는 사고를 막는다.
     * 대화·기억·사진은 건드리지 않는다.
     */
    private static void run165(Context c, SharedPreferences prefs) {
        File filesDir = c.getFilesDir();
        File[] targets = {
                new File(filesDir, "brain_kanana.gguf"),
                new File(filesDir, "brain_kanana.gguf.part"),
        };
        boolean replacementReady = LocalBrain.readyQwen4(c)
                || LocalBrain.readySmall(c) || LocalBrain.readyLegacy4(c);
        boolean anyLeft = false;
        for (File f : targets) if (f.isFile()) anyLeft = true;
        if (anyLeft && !replacementReady) {
            lastDiag = (lastDiag.isEmpty() ? "" : lastDiag + " · ")
                    + "165 Kanana 정리 보류: 대체 작은두뇌 준비 전이라 파일 유지";
            return;
        }
        int files = 0;
        long bytes = 0L;
        for (File f : targets) {
            try {
                if (f.isFile()) {
                    long len = f.length();
                    if (f.delete()) { files++; bytes += len; }
                }
            } catch (Throwable ignored) {}
        }
        SharedPreferences.Editor e = prefs.edit();
        e.remove("qwen4_trial");
        if ("kanana".equals(prefs.getString("fast_brain_choice", ""))) {
            e.putString("fast_brain_choice", "qwen");
        }
        String diag = "165 Kanana 정리: 파일 " + files + "개·" + bytes + "바이트 삭제";
        e.putBoolean("engine_sweep_165_done", true)
                .putString("engine_sweep_165_diag", diag)
                .apply();
        lastDiag = lastDiag.isEmpty() ? diag : lastDiag + " · " + diag;
    }

    /** 164 1회 정리: Klein 모델 디렉터리 전체와 시험 설정을 지운다. */
    private static void run164(Context c, SharedPreferences prefs) {
        long[] deleted = deleteRecursive(new File(c.getFilesDir(), "klein"));
        String diag = "164 Klein 정리: 파일 " + deleted[0] + "개·" + deleted[1] + "바이트 삭제";
        prefs.edit()
                .remove("klein_trial")
                .putBoolean("engine_sweep_164_done", true)
                .putString("engine_sweep_164_diag", diag)
                .apply();
        lastDiag = lastDiag.isEmpty() ? diag : lastDiag + " · " + diag;
    }

    /** 디렉터리를 재귀 삭제하고 {지운 파일 수, 지운 바이트}를 돌려준다. */
    private static long[] deleteRecursive(File target) {
        long[] result = {0L, 0L};
        if (target == null || !target.exists()) return result;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    long[] sub = deleteRecursive(child);
                    result[0] += sub[0];
                    result[1] += sub[1];
                }
            }
        }
        try {
            long len = target.isFile() ? target.length() : 0L;
            if (target.delete() && len > 0L) {
                result[0]++;
                result[1] += len;
            }
        } catch (Throwable ignored) {}
        return result;
    }

    private static void run153(Context c, SharedPreferences prefs) {
        int files = 0;
        long bytes = 0L;
        File filesDir = c.getFilesDir();
        File imageDir = new File(filesDir, "image");
        File kleinDir = new File(filesDir, "klein");
        File[] targets = {
                new File(filesDir, "brain_gemma.gguf"),
                new File(filesDir, "brain_gemma.gguf.part"),
                new File(filesDir, "brain_gemma.trying"),
                new File(imageDir, "sdxs-512.gguf"),
                new File(imageDir, "sdxs-512.gguf.part"),
                new File(imageDir, "dreamshaper-7-lcm-q4_0.gguf"),
                new File(imageDir, "dreamshaper-7-lcm-q4_0.gguf.part"),
                new File(imageDir, "sdxl-turbo-q4_0.gguf"),
                new File(imageDir, "sdxl-turbo-q4_0.gguf.part"),
                new File(kleinDir, "libcola_sd_klein.so"),
                new File(kleinDir, "libcola_sd_klein.so.part00"),
                new File(kleinDir, "libcola_sd_klein.so.part01"),
                new File(kleinDir, "libcola_sd_klein.so.part02"),
                new File(kleinDir, "libcola_sd_klein.so.part03"),
                new File(c.getCodeCacheDir(), "libcola_sd_klein.so"),
                new File(c.getCodeCacheDir(), "libcola_sd.so"),
                new File(filesDir, "libcola_sd.so"),
                new File(filesDir, "libcola_sd_klein.so"),
        };
        for (File f : targets) {
            try {
                if (f != null && f.isFile()) {
                    long len = f.length();
                    if (f.delete()) { files++; bytes += len; }
                }
            } catch (Throwable ignored) {}
        }
        SharedPreferences.Editor e = prefs.edit();
        // 옛 선택이 지운 엔진을 가리키면 최선안 기본값으로 되돌린다.
        if ("gemma".equals(prefs.getString("fast_brain_choice", ""))) {
            e.putString("fast_brain_choice", "qwen");
        }
        e.putBoolean("gemma_disabled", true);
        e.putBoolean("gpu_enabled", false); // OpenCL은 시험 토글 분리, 기본은 CPU
        // 167: 옛 단일 선택 기록. 목적별 선택은 이 값을 읽지 않으므로
        // 일반 모델을 지우거나 그림 생성을 인페인팅으로 되돌리지 않는다.
        e.putString("image_model", ImageEngine.MODEL_INPAINT);
        lastDiag = "153 엔진 정리: 옛 파일 " + files + "개·" + bytes + "바이트 삭제";
        e.putBoolean("engine_sweep_153_done", true)
                .putString("engine_sweep_153_diag", lastDiag)
                .apply();
    }
}
