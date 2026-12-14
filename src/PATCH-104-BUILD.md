# 104 분할 자동 인식 — 빌드 검증본 (피클)

브랜치: `pickle/104-segmentation-build` (base `src/` = 102(v0.10.27), 충돌 파일 6개)
이 브랜치는 **실제로 `manual_resolve.py` → `manual_build.py`를 통과해 APK까지 만들어진** 104 빌드다.
(`pickle/104-segmentation`은 코드 설명용 초안이었고, 이쪽은 컴파일·패키징 검증본이다.)

## 무엇이 들어 있나

| 파일 | 변경 |
|---|---|
| `ImageSegmenter.java` (신규) | selfie_multiclass_256x256.tflite 다운로드·SHA-256 검증·추론·얼굴/옷/보호 마스크 |
| `ImageEngine.java` | 옷 지시면 `inpaintInternal`에서 분할 우선, `recordSegDiag`(faceSrc=분할), `compositeMasked(…, seg)`에서 보호 마스크로 원본 복원, `img2img()`가 마스크를 null로 넘김 |
| `PhotoEditActivity.java` | 칠하기·자동 영역·지우기·초기화 버튼 제거, 안내 문구 교체 |
| `ImageAiActivity.java` | 같은 마스크 도구 제거(마스크는 null) |
| `app/build.gradle.kts` | `versionCode 104 / versionName 0.10.29`, `org.tensorflow:tensorflow-lite:2.16.1`, `abiFilters "arm64-v8a"` |
| `manual_resolve.py` | `org.tensorflow:tensorflow-lite:2.16.1`(aar), `tensorflow-lite-api:2.16.1`(aar) 추가 |

## 동작 규칙 (104 스펙 그대로)

1. **분할 전 레터박스 제거** — `ImageEngine.contentRect()`(기존 `blackBorderCrop`, v0.10.14의 평균휘도+표준편차 조건 포함)로
   콘텐츠만 잘라 256 정사각에 letterbox로 넣는다. 검은 여백을 '옷'으로 읽지 않는다.
2. **마스크 = 옷(clothes) 클래스 − 얼굴피부 − 머리카락**, 턱선(`jawY`) 위는 강제 0.
   팽창(dilate)을 쓰지 않고 클래스 단위로 정확히 빼서 **얼굴·머리카락 포함률이 정확히 0%**이면서
   옷 포함률은 **96.9~100%**가 나온다(18px 한 값 팽창은 88~91%로 떨어졌다).
3. **faceBox = 얼굴피부 덩어리 bbox** — 256 격자에서 4연결 성분 중 면적 ≥ 콘텐츠 1%·중심이 위쪽 70%인
   가장 큰 덩어리. 행·열 질량 3% 미만 슬리버는 잘라낸 단단한 상자. `jawY` = 그 하단.
4. **안전 실패** — 얼굴 덩어리 없음 / 옷 픽셀 없음 / 얼굴 평균 확률 < 0.45 / 모델·인터프리터 실패 시
   추정치로 밀지 않고 이유 한 줄로 끝난다. 인터프리터 생성과 run 모두 `try/catch(Throwable)`.
5. **좌표 역변환** — 256 격자 → 사진 좌표는 `(x − ox) · cw / tw + cx`(letterbox 패딩 오프셋 포함).
6. **합성** — `protectMask`(얼굴피부+머리카락)와 턱선 위는 원본 100%로 되돌린다.
7. **모델** — APK에 넣지 않고 첫 사용 때 `https://storage.googleapis.com/mediapipe-models/image_segmenter/selfie_multiclass_256x256/float32/latest/selfie_multiclass_256x256.tflite`
   (16,371,837B, sha256 `c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0`)를 받고 SHA-256 검증.

## 로컬 빌드 검증 (2026-12-15 02:04, 이 브랜치)

- `manual_resolve.py`: 67개 아티팩트, `tensorflow-lite-2.16.1.aar`(6,230,530B) + `tensorflow-lite-api-2.16.1.aar` 포함
- `manual_build.py`: `APK_READY` **42,899,991B**, sha256 **`ec0e44d5760e76b21a35ac8007cf30f8c1c796a503e54b812f0ab5f82363c836`**
- `aapt dump badging`: **versionCode 104 / versionName 0.10.29**
- `lib/arm64-v8a/libcola_sd.so` **43,079,392B / 987b1808…** = 103과 동일 해시, `NativeSd_nativeProgressStep`·`nativeProgressTotal` 심볼 유지
- `classes2.dex`에 `ImageSegmenter`·`selfie_multiclass_256x256.tflite`·`c6748b1253`·`faceSrc` 확인
- APK 크기: 103(38,586,884B) 대비 **+4,313,107B**(모든 ABI). `abiFilters arm64-v8a`를 켜면 TFLite x86·v7a `.so`(압축 2,958,616B)가 빠져 **약 39,941,375B(+1,354,491B)** — Muse의 +1,847,151B와 같은 자릿수다.

## 사전 시뮬레이션 (앱과 같은 256 격자, 승운님 사진 3장 · 사진은 밖으로 안 나감)

| 사진 | 결과 | mask% | 옷 포함 | 얼굴 in mask | 머리 in mask | jawY | maskTop | 얼굴 IoU |
|---|---|---|---|---|---|---|---|---|
| 1000015358(102가 실패한 그 사진) | PASS | 23.6 | 99.97% | 0% | 0% | 0.475 | **0.522** | 0.900 |
| 1000015361 | PASS | 25.42 | 96.92% | 0% | 0% | 0.472 | **0.494** | 0.882 |
| 1000015572(전신, 잘라낸 사진) | PASS | 20.10 | 99.99% | 0% | 0% | 0.450 | **0.492** | 1.000* |

\* 전신 사진은 기준 상자를 분할 결과에서 읽어 독립 증거가 아니다. 앞의 두 장은 사진을 눈으로 보고
따로 그린 기준 상자와 비교한 값이다.

원본 해상도 기준(참고): 실패 사진 mask 21.53%·옷 포함 99.72%·maskTop 0.538·jaw 0.454·IoU 0.954.
