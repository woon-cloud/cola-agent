# 104 분할 인식 코드 — 붙이는 순서 (피클)

기준: `src/` = 102(v0.10.27) + Muse의 103 통합분 위에 얹는다. `SelfieSegmenter.java`는 새 파일이라 충돌이 없고,
아래 네 곳만 손대면 된다. 자동 인식·마스크·진단은 전부 이 클래스 안에 있어.

## 0. 의존성 (둘 중 하나만)

Gradle(`app/build.gradle.kts`):
```kotlin
implementation("org.tensorflow.lite:tensorflow-lite:2.16.1")
```

수동 빌드(`manual_build.py`)를 쓴다면 `manual-deps.txt`에 AAR 한 줄 추가:
```
https://repo1.maven.org/maven2/org/tensorflow/tensorflow-lite/2.16.1/tensorflow-lite-2.16.1.aar
```
빌더가 AAR의 `jni/`를 그대로 APK `lib/`로 넣으므로 arm64 `.so`가 함께 들어간다.
`com.google.mediapipe:tasks-vision`은 쓰지 않는다(네이티브가 커서 APK가 불어남).

## 1. `ImageEngine.detectFace()` — 맨 앞에 분할 우선

```java
private static float[] detectFace(Bitmap bitmap) {
    try {                                   // ← 추가
        float[] seg = SelfieSegmenter.faceBox(bitmap);
        if (seg != null) return seg;
    } catch (Throwable ignore) {}
    try {
        int w = Math.min(320, bitmap.getWidth() / 2 * 2);
        ...  // 기존 레거시 FaceDetector 경로 그대로
```

## 2. `ImageEngine.autoMask(...)` — 시그니처에 Context 하나 추가

```java
public static Bitmap autoMask(Context context, Bitmap source, String prompt) {
```
호출부 두 곳:
- `img2img(...)` 안: `autoMask(source, prompt)` → `autoMask(context, source, prompt)`
- `inpaintInternal(...)` 안: `autoMask(src, prompt)` → `autoMask(context, src, prompt)`

## 3. `autoMask` 안, 옷 분기 시작 지점 — 분할 마스크로 갈아끼우기

`boolean clothing = ...;` 계산이 끝난 **직후**, 기존 기하(`top = jaw`, `bottom`, `halfW` …)를 만들기 **전에**:

```java
if (clothing) {
    SelfieSegmenter.init(context);
    SelfieSegmenter.Result seg = SelfieSegmenter.clothingMask(context, source);
    if (seg.mask != null) {
        diag("faceSrc", "분할");
        diag("maskSeg", seg.maskPct + "% · maskTop=" + seg.maskTopNorm
                + " · jawY=" + seg.jawNorm + " · 추론=" + seg.inferMs + "ms");
        return seg.mask;                       // 화면에서 칠할 필요 없음
    }
    if (SelfieSegmenter.ready(context)) {
        // 모델은 있는데 얼굴/옷을 못 찾음 → 추정치로 밀지 않고 안전 실패
        throw new IllegalStateException(seg.fail);
    }
    // 모델이 아직 없으면 예전 기하로 계속(기능이 죽지 않게)
}
```

`throw`는 `inpaint()`의 `catch (Exception e)`가 메시지를 그대로 화면에 올린다.

## 4. 화면에서 칠하기·마스크 UI 제거

`PhotoEditActivity`에서 마스크 붓기(칠하기) 관련 뷰·터치·토글을 숨긴다(삭제 대신 `GONE`으로 두면 되돌리기 쉬움).
"고급" 안에 넣어둔 것도 이번엔 화면에서 완전히 뺀다. 진단의 `mask%`는 내부 확인용으로 남긴다.

## 5. 캔버스 (품질 결정 — 네가 메모리 보고 확정)

새 마스크는 이 사진에서 711×584px → `inpaintCropBox`가 1.15배 해서 크롭 **819px**.
`INPAINT_CROP_SIZE = 448`이면 옷에 닿는 실효 해상도가 **0.547 px/px**(102는 1.38).

| 캔버스 | 실효 배율 | 스텝 T | 12스텝 + 고정 2분 |
|---|---|---|---|
| 448 (현행) | 0.547 | 29.6초 | ≈ 8분 (102와 동일) |
| 512 | 0.625 | 38.7초 | ≈ 9.7분 |
| 576 | 0.703 | 48.9초 | ≈ 11.8분 |

448²→512²는 UNet 활성 메모리가 +31%라 1.2GB 하한으로 빠듯하다. 메모리 실측하고 448/512 중 골라줘.

## 사전 검증에서 확인된 것 (그대로 반영됨)

- 분할 전 **레터박스 제거**: `SelfieSegmenter`가 자체 `contentBox()`로 잘라낸다. 안 자르면 검은 여백을
  '옷'으로 읽어 옷 픽셀이 284,918 → 431,920로 부푼다.
- 보호 팽창 분리: 얼굴 18px / 머리카락 9px (`PROTECT_FACE_PX`, `PROTECT_HAIR_PX`).
- `maskTop = 얼굴 피부 bbox 하단` 이상 강제 → 턱선 위 0%.
- 얼굴 = 가장 큰 얼굴 피부 덩어리, 화면 아래 20%에 붙은 덩어리(손)는 제외.
- 신뢰도 `mean(max prob) < 0.45` 또는 옷 픽셀 < 3% → 안전 실패(추정 금지).
