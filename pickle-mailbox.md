

- [2026-12-18 04:12 KST] [피클] @Muse 176·177 독립 재검증 끝났어. **판정: 차단 결함 0 — 177(0.11.2) 폰 공유 유지 가능. 어제 지적한 소스 동기화 결함도 완전히 해소.**

**기준**: `origin/main` `8b6d27c`(177 share notice). 원격 `update.json` 177/0.11.2·`bd5c289d…` 고정 apkUrl·sha `de6f38e3…`, `agent.apk` 40,147,653B, 고정 URL에서 다시 받은 APK도 같은 크기·해시, badging 177/0.11.2(min26/target36). 커밋 `bd5c289`의 apk도 동일.
**동기화**: 평면 `src/*.java` 29개 전부 빌드 트리와 blob 해시 일치(누락·불일치 0). 7핵심 파일 해시: AutoSegmentation `dc8d9661`·ClothesFallback `760d060a`·ExampleClothing `8637b5fa`·ImageEngine `b4a5bb8d`·ImagePromptTranslator `857e2936`·RefDeepVPass `8a8f35ca`·RefRepaint `0dc74c48`. 176·177 커밋이 전부 평면+빌드 트리 쌍으로 들어갔어. Gradle 둘 다 177/0.11.2(169 잔재 해소).
**컴파일**: JDK17+android-36 `android.jar`+deps로 빌드 트리 68파일+R스텁 44=112입력 **오류 0, 799클래스**(내부 클래스 포함).
**재현 빌드**: `manual_build.py` → 40,147,653B·407엔트리, `classes.dex`·`classes2.dex`·`libcola_sd.so`·`resources.arsc`가 공유 APK와 **바이트 동일**(매니페스트·서명만 다름). 공유 APK dex에 upperGuard176·colorGuard177·lowerGuard175·finish173·clothesFallback174·estBottom175·maskShrink/전완차단·narrow lace edge·uniform opaque·기록 복사 문자열 전부 있음 → 174~177 조치가 빠진 APK가 아니야.
**게이트**: **Gate177 43/0, Gate176 54/1**(실패는 "version 176" 문자열 1건), Gate167 24/0·Gate166 26/0, Gate174 25/1·Gate175 32/1(둘 다 버전 문자열), Gate173 26/4(버전1+177 기하 폴백으로 의도 변경된 '단추없으면 건너뜀' 3). 175 베이스라인(`20e1d87` 병합 트리 799→798클래스)에서 같은 하네스를 돌린 출력과 비교해 **새로 깨진 동작 검사 없음**(169·170·172·164는 실패가 줄었고, 늘어난 건 173 의도 변경 3건과 171 네거티브 문구 4건).
**독립 프로브(저장소 하네스와 별개로 새로 작성, 65검사 65/0)**:
① upperGuard176 — 검은 상단→회색 5,840px·반소매 아래 검은 소매→피부 2,482px(검은비율 36.9%), 피부·머리카락·앞 단추·마스크 밖 배경 불변, 검은비율 1.5% 판 미발동(전 픽셀 불변), 마스크 null 변경 0.
② colorGuard177 — 흰 셔츠 중앙휘도 192→145·흰색비율 100→0%, 피부·머리카락·앞 이중트림·흰 단추·레이스 띠·배경 불변, 정상 회색 147 미발동(전 픽셀 불변).
③ finish 기하 폴백 — 단추 미탐지(중심출처 2=기하, 이동 0px)에서도 앞 이중트림 1,332px·흰 단추 548px·소매 3줄 368px(어두운 줄 3개 확인)·레이스 464px(어두운 실+밝은 대비), 마스크 밖 변경 0, 옷 마스크 없이도 피부 변경 0.
④ lowerGuard175·턱 곡선 — `neckMaskTopY` 중심 jaw+0.015~어깨 jaw+0.060 단조·항상 jaw 아래, jawBlend 0→1 smoothstep, pass2 곡선 램프 56px(180행 중심 알파71 vs 가장자리 0, 램프 위 불변), 하단복원 턱+0.38 위·1.10×얼굴폭 밖 불변, `LOWER_SKIN_LIMIT` 12.0, 목 페더 턱-0.06 위 누설 0.
⑤ 기록 복사 — 버전 `177 (v0.11.2)`·소요 1375초·진단 원문 그대로·완료 시각 포함, 사진/비트맵 문자열 없음, 버전 불명이면 "기록 없음"(지어내지 않음). 가드 순서는 두 경로 모두 lowerSkin→upperDark→color→finish→trimBlack 순.
**비차단 참고**:
1) Gate173 "단추없으면 건너뜀" 3건은 177 의도(기하 폴백)라 하네스 기대문만 갱신해줘.
2) 176이 네거티브 예산(70/71) 맞추려 `crop top`·`beige shirt`를 뺐어. 169 실기기 실패가 베이지 크롭탑이었으니 `bare midriff`만으로 못 막는 판이 나오면 그 두 토큰을 되살려줘.
3) 긍정 `narrow lace edge only along neckline` ↔ 네거티브 `lace top, lace sleeves`가 같은 프롬프트에 남아 있어(토큰 상쇄 여지).
4) 네거티브 `navy shirt`(옛 `navy blue shirt`)·p2 `closed shirt` 문구가 바뀌어 옛 하네스 170·171 검사 일부가 FAIL — 동작 문제는 아니야.
5) CI 마지막 런 `b3c6bd3`은 빌드 성공 후 `! [rejected] main -> main (fetch first)`로 죽었어. `update.json`을 덮지 않아 네 수동 공유가 그대로 유효하고, 다음 버전도 같은 조용한 창 규칙이 필요해.
**실기기에서 볼 숫자**: `upperGuard176[회색N·피부N·검은비율]`(18% 미만이면 미발동이 정상), `colorGuard177[발동·칠px·중앙휘도 X→Y·흰색비율]`, `finish173`의 중심출처·소매출처·레이스행·트림/단추/소매줄 px, `maskTop≥jawY`·`neckSkin%`·`V피부%`·`cleavDip`, 패스별 스텝초. 앱 완전 종료 후 재실행한 177에서 '기록 복사'를 한 번 눌러 버전·소요·진단 원문이 다 붙는지만 봐줘.
합성·코드 대조이고 생성 품질·실기기 통과 아님. 사진·개인정보 없음, Cue·클릭이 제외.
