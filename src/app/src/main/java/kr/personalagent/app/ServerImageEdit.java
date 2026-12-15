package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 동의한 비민감 사진만 서버 대형 편집 모델(Gemini 이미지 모델)로 수정한다.
 * 얼굴·배경을 그대로 두고 지시한 부분만 바꾸는 품질은 폰 SD1.5보다 훨씬 좋다.
 * 단, Gemini 이미지 모델은 무료 등급이 없어 유료 프로젝트 키가 필요할 수 있다.
 * 키는 사용자가 자기 계정으로 받아 설정에 넣은 Gemini 키를 그대로 쓴다.
 * 성인·민감 사진은 PhotoPrivacy 규칙으로 여기서도 막고 폰 처리로 돌린다.
 */
final class ServerImageEdit {
    private ServerImageEdit() {}

    /** 기본 서버 편집 모델. 설정값(gemini_image_model)으로 바꿀 수 있다. */
    static final String DEFAULT_MODEL = "gemini-3.1-flash-image";

    static String model(Context context) {
        String m = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
                .getString("gemini_image_model", "").trim();
        return m.isEmpty() ? DEFAULT_MODEL : m;
    }

    static boolean keyReady(Context context) {
        return ServerBrain.geminiConnected(context);
    }

    /**
     * 서버 편집 실행. 호출 전에 동의 카드로 사용자 동의를 받아야 한다.
     * EXIF를 제거한 JPEG만 보내고, 민감 지시면 예외로 막는다.
     */
    static Bitmap edit(Context context, Bitmap source, String instruction) throws Exception {
        // 승운님 지시(2026-12-15): 사진은 무조건 서버로 보내지 않는다.
        if (true) throw new IllegalStateException(
                "사진은 서버로 보내지 않아요. 폰에서 수정으로 해주세요.");
        String lower = instruction == null ? "" : instruction.toLowerCase(java.util.Locale.ROOT);
        boolean minor = lower.contains("미성년") || lower.contains("아동") || lower.contains("어린이")
                || lower.contains("청소년") || lower.contains("child") || lower.contains("minor")
                || lower.contains("teen") || lower.contains("underage");
        if (minor && PhotoPrivacy.isSensitive(instruction)) {
            throw new IllegalStateException("미성년자 관련 성적 내용은 만들 수 없어요.");
        }
        if (PhotoPrivacy.isSensitive(instruction)) {
            throw new IllegalStateException(
                    "민감한 사진으로 보여 서버로 보내지 않았어요. 폰 마스크 수정으로 해주세요.");
        }
        String key = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
                .getString("gemini_api_key", "").trim();
        if (key.isEmpty()) {
            throw new IllegalStateException(
                    "서버 편집에는 Gemini 키가 필요해요. 설정에서 본인 계정 키를 넣어주세요.");
        }
        // 긴 변 1536px 이하로 줄이고 EXIF 제거 JPEG로 보낸다.
        Bitmap send = source;
        int longest = Math.max(source.getWidth(), source.getHeight());
        if (longest > 1536) {
            float ratio = 1536f / longest;
            send = Bitmap.createScaledBitmap(source,
                    Math.round(source.getWidth() * ratio),
                    Math.round(source.getHeight() * ratio), true);
        }
        byte[] jpeg = PhotoPrivacy.stripExifToJpeg(send);
        String prompt = "Edit this photo exactly as instructed, and change nothing else. "
                + "Keep the same person, face, hair, pose, hands, background and lighting "
                + "identical to the original. Instruction: " + instruction;
        JSONObject part1 = new JSONObject().put("text", prompt);
        JSONObject inline = new JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP));
        JSONObject part2 = new JSONObject().put("inlineData", inline);
        JSONObject content = new JSONObject()
                .put("parts", new JSONArray().put(part1).put(part2));
        JSONObject genConfig = new JSONObject()
                .put("responseModalities", new JSONArray().put("IMAGE"));
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(content))
                .put("generationConfig", genConfig);

        String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                + model(context) + ":generateContent";
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(180000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("x-goog-api-key", key);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String response = readAll(code >= 200 && code < 300
                ? conn.getInputStream() : conn.getErrorStream());
        if (code != 200) {
            if (code == 400 || code == 403 || code == 429) {
                throw new IllegalStateException("서버 편집이 거부됐어요(HTTP " + code + "). "
                        + "Gemini 이미지 모델은 무료 등급이 없어 유료 프로젝트 키가 필요할 수 있어요. "
                        + "폰 마스크 수정은 그대로 쓸 수 있어요.");
            }
            throw new IllegalStateException("서버 편집 실패(HTTP " + code + ")");
        }
        JSONObject json = new JSONObject(response);
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates != null) {
            for (int i = 0; i < candidates.length(); i++) {
                JSONObject c = candidates.optJSONObject(i);
                JSONObject contentObj = c == null ? null : c.optJSONObject("content");
                JSONArray parts = contentObj == null ? null : contentObj.optJSONArray("parts");
                if (parts == null) continue;
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject part = parts.optJSONObject(j);
                    JSONObject data = part == null ? null : part.optJSONObject("inlineData");
                    if (data == null) data = part == null ? null : part.optJSONObject("inline_data");
                    if (data == null) continue;
                    String b64 = data.optString("data", "");
                    if (b64.isEmpty()) continue;
                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                    Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bitmap != null) return bitmap;
                }
            }
        }
        throw new IllegalStateException("서버가 결과 이미지를 주지 않았어요. 폰 마스크 수정으로 해보세요.");
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
