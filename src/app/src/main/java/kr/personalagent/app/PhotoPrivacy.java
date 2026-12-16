package kr.personalagent.app;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;

/**
 * 하이브리드 사진 편집 개인정보 규칙.
 * 성인·민감 사진은 서버로 보내지 않고 폰 안에서만 처리한다.
 * 서버 편집은 사용자가 명시적으로 동의한 비민감 사진에만, EXIF 제거 후에만 가능하다.
 */
final class PhotoPrivacy {
    private PhotoPrivacy() {}

    private static final String[] SENSITIVE_WORDS = {
            "성인", "노출", "속옷", "브래지어", "브라", "팬티", "란제리", "수영복", "비키니", "가슴", "몸매", "섹시",
            "여자친구", "벼리", "얼굴", "신분증", "여권", "카드", "계좌",
            "adult", "nude", "lingerie", "underwear", "panties", "bikini", "sexy", "cleavage"
    };

    /** 지시나 맥락이 성인·민감 사진으로 보이면 true. 애매하면 민감으로 본다. */
    static boolean isSensitive(String instruction) {
        if (instruction == null) return true;
        String lower = instruction.toLowerCase();
        for (String word : SENSITIVE_WORDS) {
            if (lower.contains(word)) return true;
        }
        return false;
    }

    /**
     * 서버 편집을 써도 되는지 판단한다.
     * 동의가 없거나 민감 사진이면 무조건 폰 안에서만 처리한다.
     */
    static boolean canUseServer(Context context, String instruction) {
        return false; // 승운님 지시: 사진은 무조건 서버로 보내지 않는다.
    }

    /** EXIF(위치·기기 정보)를 제거한 JPEG 바이트로 다시 인코딩한다. */
    static byte[] stripExifToJpeg(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out);
        return out.toByteArray();
    }
}
