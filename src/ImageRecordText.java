package kr.personalagent.app;

/**
 * 177: 이미지 작업 기록 복사 텍스트. 캡처 여러 장 대신 붙여넣기
 * 한 번으로 판정할 수 있게 앱 버전·작업 상태/소요·결과 요약과
 * 진단 전체 원문을 한 문자열로 만든다. 사진 자체는 넣지 않는다.
 * 순수 문자열 로직이라 합성 하네스가 원문 보존을 검증할 수 있다.
 */
public final class ImageRecordText {
    private ImageRecordText() {
    }

    public static String format(long versionCode, String versionName,
                                String title, String status,
                                long elapsedSeconds, String endedAtText,
                                String message) {
        StringBuilder sb = new StringBuilder();
        sb.append("콜라 이미지 작업 기록\n");
        sb.append("앱 버전: ");
        if (versionCode > 0) {
            sb.append(versionCode);
            if (versionName != null && !versionName.trim().isEmpty()) {
                sb.append(" (v").append(versionName.trim()).append(")");
            }
        } else if (versionName != null && !versionName.trim().isEmpty()) {
            sb.append("v").append(versionName.trim());
        } else {
            sb.append("기록 없음");
        }
        sb.append("\n작업: ");
        sb.append(title == null || title.trim().isEmpty()
                ? "이미지 작업" : title.trim());
        if (status != null && !status.trim().isEmpty()) {
            sb.append(" · ").append(status.trim());
        }
        if (elapsedSeconds > 0) {
            sb.append(" · ").append(elapsedSeconds).append("초");
        }
        if (endedAtText != null && !endedAtText.trim().isEmpty()) {
            sb.append("\n완료 시각: ").append(endedAtText.trim());
        }
        sb.append("\n결과·진단 전체:\n");
        sb.append(message == null ? "" : message);
        return sb.toString();
    }
}
