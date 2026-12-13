# 내 에이전트 v0.1

서버 없이 Android 휴대폰 안에서 일하는 개인 에이전트 앱 골격입니다.

## 포함된 것

- 개인화와 로컬 대화·기억 저장
- Gemini Nano 포그라운드 대화
- 화면 꺼짐 예약 실행 테스트
- 승인 요청 알림
- 접근성 기반 다른 앱 화면 읽기
- 알림 읽기
- 미니앱 생성·실행·공유
- 자체 업그레이드 확인·다운로드·해시/서명 검증·설치 요청
- 건의 기록과 공유
- 보조 앱 카탈로그와 대체 경로 안내

## 중요한 제한

- Gemini Nano ML Kit 추론은 앱이 포그라운드일 때만 허용됩니다. 화면 꺼짐 자동 판단에는 앱이 직접 실행하는 오픈 로컬 모델 런타임이 다음 단계로 필요합니다.
- 네이버·카카오톡은 원격 브라우저보다 실제 설치 앱과 로그인 세션을 우선 사용합니다. 그래도 보안 확인이 뜨면 사용자가 직접 처리해야 합니다.
- 자체 업그레이드는 `update.json` 주소가 필요합니다. Android 정책상 설치 확인 화면이 뜰 수 있습니다.

## update.json 예시

```json
{
  "versionCode": 2,
  "versionName": "0.2.0",
  "apkUrl": "https://example.com/personal-agent-0.2.0.apk",
  "sha256": "APK_SHA256",
  "notes": "변경 사항",
  "mandatory": false
}
```

## 빌드

```bash
export JAVA_HOME=$HOME/workspace/tools/jdk-17
export ANDROID_HOME=$HOME/workspace/android-sdk
export PATH=$JAVA_HOME/bin:$HOME/workspace/tools/gradle-8.11.1/bin:$PATH
gradle assembleDebug
```

