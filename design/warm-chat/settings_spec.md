# 콜라 설정 화면 · 크림 톤 카드 리디자인 설계안 (118 상의용)

작성: 피클 · 2026-12-15 15:25 (KST)
대상: `woon-cloud/cola-agent` — main `4d4deb0` 기준 (배포 최신 117 / v0.10.42), 화면 코드는 `AdminActivity.java` 391행
브랜치: `ui/warm-chat` (`design/warm-chat/`)
목업: `mockup_settings_warm.png` (4패널) · 생성 스크립트 `mockup_settings.py`

요청(사용자분, 15:09~15:11): **"너무 조잡해... 패치하자..."** + 설정 화면 캡처 4장
넷 상의: 14:54 "모든 작업은 넷이 먼저 상의한 뒤에 진행" → 이 문서는 **118 범위 확정 전 의견 요청용**이며 `src/**`(main 코드)는 한 줄도 건드리지 않았다.

> **용어 정정**: 사용자분이 부르는 "설정 화면"의 실제 클래스는 **`AdminActivity`** 다(`MainActivity` 하단 탭 `⚙ 설정` → `AdminActivity`, 매니페스트 109행). 이 문서에서 `SettingsActivity`는 `AdminActivity`를 뜻한다. 새 클래스를 만들지 않고 같은 파일을 고친다.

---

## 0. 이번 판 요지

| 항목 | 지금 | 제안 |
|---|---|---|
| 톤 | 다크 `#0F0F12` (메인·우편함만 크림) | **`UiTheme.CHAT_BG` 크림 한 판** + 밝은 상태바·내비바 |
| 목록 | **같은 모양 알약 31개** 세로 나열(전부 동일 스타일) | **카드 4개 · 18행** — 이동(`›`)과 켜고 끄기(스위치)를 모양으로 구분 |
| 상태 | 상단에 **10줄 텍스트 박스**, 그중 8개를 아래 알약으로 또 나열 | **핵심 3칩 + "나머지 7개 보기"** — 중복 8건 제거 |
| 켜짐 표시 | 어두운 붉은 알약(`켜짐 ✓`)이 5개 붙어 화면이 붉게 뭉침 | **세이지 스위치** — 붉은색은 "승운님이 조치해야 할 것"에만 |
| 개발자용 | `키 바꾸기`·`토큰 바꾸기`·`로그`·`시스템 알림 정리` 등이 전면 노출 | **`고급 · 개발자 설정` 1줄로 접기**(누르면 펼침) — 기능은 그대로 |
| 길이 | 2,350dp ≈ **2.8화면**(캡처 4장) | 1,440dp ≈ **1.7화면** (39% 짧아짐) |
| 기능 | 31개 | **31개 그대로** (하나도 삭제 없음 — 1장 대조표) |

목업 4패널:

| 패널 | 내용 |
|---|---|
| ① 지금 · 상단 | 상태 10줄 박스 + 그 항목을 다시 알약으로(중복) |
| ② 지금 · 내 규칙 | 같은 모양 알약 + 어두운 붉은 `켜짐 ✓` 5개가 벽처럼 붙은 부분 |
| ③ 제안 · 상태 요약 + 기능 + 내 규칙 | 3칩 · 바로가기 4행 · 실행 전에 묻기 1행 + 자동 스위치 |
| ④ 제안 · 사진 + 고급 | 사진 스위치 2 · 모드 2 · **고급은 1줄로 접고, 눌렀을 때 펼친 모습** |

---

## 1. 지금 코드 실측 — 기능 인벤토리(무손실 대조표)

`AdminActivity.buildUi()`(45~203행)가 만드는 **버튼 31개**, `refresh()`(281~300행)가 쓰는 **상태 10줄**, 안내문 2개. 캡처 4장과 코드가 일치한다.

### 1-1. 버튼 31개

| # | 지금 라벨 (행) | 누르면 | 상태박스 중복 | 제안 위치 |
|---|---|---|---|---|
| 1 | 앱 제어 켜기 (71) | 접근성 설정 | ✅ 앱 제어 | ① **앱 제어 칩** |
| 2 | 알림 읽기 켜기 (73) | 알림 접근 설정 | ✅ 알림 읽기 | ① **알림 칩** |
| 3 | 새 두뇌 받기 / 준비됨 ✓ (78) | 5.7GB 다운로드, 준비되면 비활성 | ✅ 폰 두뇌 | ④ 두뇌 |
| 4 | 항상 깨어 있기 켜기 (90) | 배터리 최적화 예외 | ✅ 항상 깨어 있기 | ④ 권한 |
| 5 | 두뇌 모드 순환 (105) | `brain_mode` 5종 | ✅ 두뇌 모드 | ④ 두뇌 |
| 6 | 서버 두뇌 (Groq) 연결/키 (111) | 키 다이얼로그 | ✅ Groq | ④ 두뇌 |
| 7 | 서버 두뇌 (Gemini) 연결/키 (112) | 키 다이얼로그 | ✅ Gemini | ④ 두뇌 |
| 8 | 건의 연결 / 토큰 바꾸기 (120) | 토큰 다이얼로그 | ✅ 건의 연결 | ④ 연결 |
| 9 | 콜라 목소리·답변 읽어주기 (122) | `VoiceSettingsActivity` | — | ② 기능 |
| 10 | 이미지 AI (사진 수정·그림 그리기) (123) | `ImageAiActivity` | — | ② 기능(부제로 정리) |
| 11 | 사진 수정 (124) | `PhotoEditActivity` | — | ② 기능(별도 행 + 부제) |
| 12 | 보조 앱 (125) | `HelperAppsActivity` | — | ② 기능 |
| 13 | 결제·예약 확정 (138) | 승인 규칙 순환 | — | ③ 아코디언 |
| 14 | 전송·발행 (138) | 〃 | — | ③ 아코디언 |
| 15 | 삭제 (138) | 〃 | — | ③ 아코디언 |
| 16 | 개인정보 공유 (138) | 〃 | — | ③ 아코디언 |
| 17 | 조건부 자동 실행 조건 정하기 (145) | 다이얼로그 | — | ③ 행 |
| 18 | 대화에서 기억 자동 추출 (146) | 스위치 | — | ③ 스위치 |
| 19 | 아침 브리핑 먼저 챙기기 (147) | 스위치 | — | ③ 스위치 |
| 20 | 비서끼리 대화 주기 (5분마다) (148) | 스위치 + `Scheduler` 예약/취소 | — | ③ 스위치 |
| 21 | 후속 제안·빠른 답장 칩 (156) | 스위치 | — | ③ 스위치 |
| 22 | 자체 점검 건의를 카드로 (157) | 스위치 | — | ③ 스위치 |
| 23 | 모드 전환: 일반 (158) | 8종 다이얼로그(성인은 2차 확인) | — | ③ 모드 |
| 24 | 성인 사진 수정: 허용/차단 (159) | 스위치 + 안내 토스트 | — | ③ 사진 |
| 25 | 서버 사진 편집 동의 (167) | 스위치 + 안내 토스트 | — | ③ 사진 |
| 26 | 콜라 로그 확인 (175) | `LogActivity` | — | ④ 진단·데이터 |
| 27 | 사용자 모드 지시 적기 (176) | 다이얼로그 | — | ③ 모드 |
| 28 | 업데이트 확인 (178) | 플래그 + `MainActivity` | — | ④ 진단·데이터 |
| 29 | 시스템 알림 기록 정리 (184) | `deleteSystemNotices` + 토스트 | — | ④ 진단·데이터 |
| 30 | 백업·휴대폰 이전 (191) | `BackupActivity` | — | ④ 진단·데이터 |
| 31 | 업데이트 설치 허용 (192) | 알 수 없는 앱 설치 | ✅ 업데이트 설치 | ④ 권한 |

### 1-2. 상태 10줄 (292행) — 그중 8개가 위 버튼과 **같은 값**

| 줄 | 값 | 버튼으로도 있나 |
|---|---|---|
| 앱 제어 | `AgentAccessibilityService.isRunning()` | ✅ #1 |
| 알림 읽기 | `isNotificationListenerEnabled()` | ✅ #2 |
| 항상 깨어 있기 | `isIgnoringBatteryOptimizations` | ✅ #4 |
| 업데이트 설치 | `canRequestPackageInstalls()` | ✅ #31 |
| 서버 두뇌 Groq | `ServerBrain.groqConnected` | ✅ #6 |
| 서버 두뇌 Gemini | `geminiConnected` | ✅ #7 |
| 건의 연결 | `SuggestionSync.connected` | ✅ #8 |
| 정확한 알람 | `canScheduleExactAlarms()` | ❌ **버튼 없음(표시 전용)** |
| 두뇌 모드 | `prefs "brain_mode"` | ✅ #5 |
| 폰 두뇌 | `LocalBrain.ready9/ready4` | ✅ #3 |

- 중복 8건 → **①카드에 3칩 + "나머지 7개 보기"**로 합치고, 각 칩/행은 그 값의 **조치 화면으로 바로 이동**한다. 정보를 지우는 게 아니라 두 번 보이던 것을 한 번으로 만든다.
- `정확한 알람`만 누를 곳이 없다 → ④ 권한에 **표시 전용 행**으로 남긴다(값: 켜짐/꺼짐).

### 1-3. 안내문 2개 (지우지 않음)

| 지금 | 내용 | 제안 |
|---|---|---|
| `privacy` (114, 12sp) | "Groq는 학습에 안 써요 / Gemini 무료는 제품 개선에 쓰일 수 있어요 / 민감한 내용은 폰 두뇌로" | ④ 두뇌 묶음 아래 11sp 노트 |
| `rulesNote` (128, 12sp) | "승인 규칙·조건부 자동 실행·기억 보관·모드는 승운님이 정해요 / 비밀번호·인증번호·카드는 직접 / 캡차는 임의로 풀지 않아요" | ③ 카드 맨 아래 11sp 노트 (항상 보이게) |

### 1-4. 덤으로 확인한 결함 2건 (같이 고치자)

1. **긴 라벨이 알약 밖으로 넘친다** — `두뇌 모드: 자동 (Groq→Gemini→폰)`이 캡처 1·2에서 알약 오른쪽을 뚫고 나간다. `addButton()`(324행)이 `Button`에 `setSingleLine`/`setEllipsize`를 안 걸고, 알약은 `WRAP_CONTENT` 높이 + 가로 `MATCH_PARENT`라 글자가 넘치면 그대로 삐져나온다. 새 행 구조에서는 라벨 `maxLines(1)` + `ellipsize(END)` + 오른쪽 값 영역을 따로 두어 구조적으로 막는다.
2. **켜짐이 붉다** — `addToggleButton()`이 `UiTheme.selected()`(붉은 `ACCENT_SOFT` + `ACCENT` 테두리)를 쓰는데, 이 화면의 "켜짐"은 대부분 **정상 상태**다. 붉은색은 경고에만 써야 한다(지금은 경고와 정상이 같은 색).

---

## 2. 팔레트 — 크림 한 판 + 세이지

`UiTheme`의 기존 값은 **바꾸지 않고 추가만** 한다(12개 화면이 같이 쓴다). 화면은 메인 채팅·우편함과 **같은 크림**을 쓴다.

| 토큰 | 값 | 쓰는 곳 |
|---|---|---|
| `CHAT_BG` | `#F7F0E4` (247,240,228) | 화면 배경·상태바·내비바 |
| `CHAT_SURFACE` | `#FFFDF8` (255,253,248) | 카드·행 배경·스위치 썸 |
| `CHAT_BORDER` | `#E3D5BE` (227,213,190) | 카드 1dp 테두리·구분선 |
| `CHAT_TEXT` | `#3B3128` | 제목·행 라벨 |
| `CHAT_MUTED` | `#8A7A66` | 부제·섹션 라벨·오른쪽 값 |
| `CHAT_FAINT` | `#B3A28A` | 꺾쇠(`›`)·11sp 노트만 |
| **신규** `SAGE` | `#7C9A7A` (124,154,122) | 스위치 ON 트랙·정상 도트 |
| **신규** `SAGE_SOFT` | `#E8EFE6` | 정상 칩 바탕 |
| **신규** `SAGE_INK` | `#4C6B4E` | 정상 칩 글자 |
| **신규** `WARM_RED_SOFT` | `#FBE7E2` | 조치 필요 칩 바탕 |
| **신규** `WARM_RED_INK` | `#A6483F` | 조치 필요 칩 글자 |
| `CHAT_ACCENT` | `#C94F4F` (이미 있음) | 조치 필요 도트·경고 값 |
| **신규** `SWITCH_OFF` | `#DCCBB0` | 스위치 OFF 트랙 |

대비(크림 위): `CHAT_TEXT` 11.8:1 · `CHAT_MUTED` 4.6:1 · `SAGE_INK`/`SAGE_SOFT` 5.4:1 · `WARM_RED_INK`/`WARM_RED_SOFT` 5.2:1 — 전부 4.5:1 이상이라 12sp까지 안전. **`CHAT_FAINT`는 3.1:1이라 11sp 이하 노트와 꺾쇠에만** 쓴다(본문 금지).

---

## 3. 구조·수치 (390dp 폭 기준)

```
┌─────────────────────────────────────────────┐
│ 15:09                              ▮▮▮ ▭ HD │  상태바(밝은 아이콘)
│  설정                                        │  27sp 볼드
│  규칙은 승운님이 정해요. 자주 쓰는 것만 앞에 두었어요. │  14sp MUTED
│ ┌─────────────────────────────────────────┐ │
│ │ (● 앱 제어) (● 알림 읽기) (● 두뇌)      │ │  ①상태 요약 카드 — 30dp 칩 3개
│ │ 모두 켜져 있어요 · 눌러서 설정으로 이동  │ │
│ │ 나머지 상태 7개 보기                  › │ │  탭 = 펼침(7줄 그리드)
│ └─────────────────────────────────────────┘ │
│  기능 바로가기                                │  섹션 라벨 12sp
│ ┌─────────────────────────────────────────┐ │
│ │ 음성 · 답변 읽어주기                  › │ │  ②기능 카드 (4행 · 56dp)
│ │ 목소리 고르기 · 말로 답 듣기             │ │
│ │ 이미지 AI                             › │ │
│ │ 그림 그리기 · 사진 수정                  │ │
│ │ 사진 수정                             › │ │
│ │ 직접 칠해서 그 부분만 고치기             │ │
│ │ 보조 앱                               › │ │
│ │ 콜라가 쓸 앱 연결                        │ │
│ └─────────────────────────────────────────┘ │
│  내 규칙 · 자동화                             │
│ ┌─────────────────────────────────────────┐ │
│ │ 실행 전에 묻기                        › │ │  ③내 규칙 카드 — 한 카드 안 3묶음
│ │ 결제·예약 · 전송·발행 · 삭제 · 개인정보 4개 모두 │
│ │ 조건부 자동 실행                      › │ │
│ │ 조건 없음 — 지금은 항상 물어봐요          │ │
│ │ ── 자동 ──────────────────────────────── │ │
│ │ 대화에서 기억 자동 추출            (●━)  │ │  스위치 42×24
│ │ 아침 브리핑 먼저 챙기기            (●━)  │ │
│ │ 비서끼리 대화 5분마다 확인          (●━)  │ │
│ │ 후속 제안 · 빠른 답장 칩            (●━)  │ │
│ │ 자체 점검 건의 카드                (●━)  │ │
│ │ ── 사진 ──────────────────────────────── │ │
│ │ 성인 사진 수정                     (●━)  │ │
│ │ 내 규칙 · 폰 안에서만 처리               │ │
│ │ 서버 사진 편집 동의                ( ○ ) │ │
│ │ 지금은 폰 안에서만 해요                  │ │
│ │ ── 모드 ──────────────────────────────── │ │
│ │ 모드 전환                       일반  › │ │
│ │ 사용자 모드 지시                      › │ │
│ │ 사진과 지시는 휴대폰 밖으로 나가지 않아요. │ │  11sp FAINT
│ └─────────────────────────────────────────┘ │
│ ┌─────────────────────────────────────────┐ │
│ │ 고급 · 개발자 설정                    › │ │  ④접힘 1줄 (기본 닫힘)
│ │ 두뇌 키 · 로그 · 백업 · 업데이트 16개     │ │
│ └─────────────────────────────────────────┘ │
└─────────────────────────────────────────────┘
```

| 요소 | 값 |
|---|---|
| 화면 좌우 여백 | **16dp** (지금 18dp → 카드가 화면 폭을 더 쓴다) |
| 카드 | `CHAT_SURFACE`, 반지름 20dp, 1dp `CHAT_BORDER`, `elevation 1dp`, 안쪽 패딩 좌우 16 / 위아래 8 |
| 카드 사이 | **14dp** / 섹션 라벨은 카드 위 16dp, 아래 6dp |
| 행(이동) | 최소 높이 **56dp**(부제 있음) / 47dp(부제 없음), 라벨 15sp `CHAT_TEXT`, 부제 11.5sp `CHAT_MUTED`, 오른쪽 값 12sp `CHAT_MUTED` + 꺾쇠 `›` 17sp `CHAT_FAINT` |
| 행(스위치) | 같은 높이, 라벨 왼쪽 / 스위치 오른쪽 끝. **행 전체를 눌러도 토글**되게(터치 타깃 56dp) |
| 스위치 | 트랙 **42×24dp**(반지름 12), 썸 흰 원 19dp, ON `SAGE` / OFF `SWITCH_OFF` |
| 상태 칩 | 높이 **30dp**, 반지름 15, 도트 8dp + 라벨 11.5sp 볼드, 칩 사이 7dp, 3개가 폭을 3등분 |
| 구분선 + 묶음 캡션 | 1dp `CHAT_BORDER` + 캡션 10.5sp `CHAT_FAINT`, 위아래 15dp씩 |
| 제목 | 27sp 볼드 `CHAT_TEXT`, 위 26dp(상태바 아래) |
| 부제 | 14sp `CHAT_MUTED`, 제목 아래 4dp, 카드까지 10dp |
| 하단 | 스크롤 끝 여백 120dp(내비바 + 마지막 카드가 가리지 않게) |

**세로 예산**: 26(위 여백) + 68(제목+부제) + 152(①) + 16(섹션) + 254(②) + 16(섹션) + 712(③) + 80(④) + 120(끝 여백) = **1,444dp ≈ 1.7화면**. 지금은 2,352dp(2.8화면)라 39% 짧아진다. 고급을 펼치면 약 2.2화면.

---

## 4. 카드별 상세

### 4-1. ① 상태 요약 카드 — "지금 켜져 있나?"만 남긴다

| 요소 | 규칙 |
|---|---|
| 칩 3개 | **앱 제어 / 알림 읽기 / 두뇌**. 값은 지금 `refresh()` 그대로 |
| 칩 색 | 켜짐 = `SAGE_SOFT` 바탕 + `SAGE` 도트 + `SAGE_INK` 글자 / 꺼짐 = `WARM_RED_SOFT` + `CHAT_ACCENT` 도트 + `WARM_RED_INK` 글자 |
| 칩 글자 | 켜짐: `앱 제어` / 꺼짐: `앱 제어 · 켜기` (꺼졌을 때만 "켜기"를 붙여 조치를 유도) |
| 칩 탭 | 앱 제어 → `Settings.ACTION_ACCESSIBILITY_SETTINGS`, 알림 → `ACTION_NOTIFICATION_LISTENER_SETTINGS`, 두뇌 → ④ 두뇌 묶음으로 스크롤(펼치고 이동) |
| 아래 문장 | 전부 켜짐: "모두 켜져 있어요 · 눌러서 설정으로 이동" / 하나라도 꺼짐: "**2개가 꺼져 있어요** — 눌러서 켜기"(11.5sp `CHAT_MUTED`) |
| `두뇌` 판정 | `LocalBrain.ready9 || ready4 || groqConnected || geminiConnected` (폰 두뇌 또는 서버 두뇌 중 하나라도 있으면 켜짐) |
| `나머지 상태 7개 보기` | 탭하면 카드 안에서 펼침: 업데이트 설치 · 정확한 알람 · 서버 두뇌 Groq · Gemini · 건의 연결 · 두뇌 모드 · 폰 두뇌. **2열 그리드**(라벨 12sp MUTED / 값 12sp TEXT, 행 26dp) → 4줄. 다시 누르면 접힘. 펼침 상태는 `prefs "settings_status_open"`에 저장 |

- 칩은 `TextView`가 아니라 **`Button`(또는 `LinearLayout` + `setOnClickListener`)** 로 만들어 TalkBack이 "앱 제어, 켜짐, 버튼"으로 읽히게 한다(`setContentDescription`).

### 4-2. ② 기능 바로가기 — 중복 정리

| 행 | 부제 | 누르면 |
|---|---|---|
| 음성 · 답변 읽어주기 | 목소리 고르기 · 말로 답 듣기 | `VoiceSettingsActivity` |
| 이미지 AI | 그림 그리기 · 사진 수정 | `ImageAiActivity` |
| 사진 수정 | 직접 칠해서 그 부분만 고치기 | `PhotoEditActivity` |
| 보조 앱 | 콜라가 쓸 앱 연결 | `HelperAppsActivity` |

- 지금 `이미지 AI (사진 수정·그림 그리기)` **아래에 `사진 수정`이 또 있는** 중복은, 부제(`그림 그리기 · 사진 수정`)와 별도 행(`사진 수정`)으로 **역할을 나눠** 해소한다. 두 화면이 실제로 다른 화면이므로 합치지 않는다(합치면 한 기능이 사라진다).
- 대안(원하면 Muse가 선택): 한 행으로 합치고 오른쪽 값 자리에 작은 `사진 수정` 알약을 붙이는 안. 다만 터치 타깃이 12dp로 줄어 손가락으로 누르기 어렵고 TalkBack 낭독도 애매해져 **권장하지 않는다**.

### 4-3. ③ 내 규칙 · 자동화 — 한 카드에 3묶음

**(a) 실행 전에 묻기 (접힘 1행 → 펼침 4행)**

| 상태 | 모양 |
|---|---|
| 접힘 | `실행 전에 묻기` + 부제 = 4개 요약. **4개 모두 `실행 전에 묻기`면** "결제·예약 · 전송·발행 · 삭제 · 개인정보 4개 모두" / 하나라도 다르면 "**전송·발행: 조건 맞으면 자동** 외 3개 묻기"(12sp `CHAT_ACCENT`) |
| 펼침 | 4행: `결제·예약 확정` / `전송·발행` / `삭제` / `개인정보 공유`, 오른쪽에 현재 값(`실행 전에 묻기` · `조건 맞으면 자동` · `하지 않기`). **행 탭 = 다음 값으로 순환**(`UserRules.nextApprovalMode`) — 지금 알약 탭과 같은 동작, 토스트도 그대로 |
| 펼침 상태 | 기본 접힘. 펼침 여부는 `prefs "settings_approval_open"` |

- 부제에 경고가 뜨는 게 핵심이다. 접혀 있어도 "자동/하지 않기"로 바뀐 범주가 있으면 바로 보인다.

**(b) 조건부 자동 실행** — 행 1개, 부제 = `UserRules.autoConditions(this)` 앞 24자(없으면 "조건 없음 — 지금은 항상 물어봐요"), 탭 = 지금 다이얼로그 그대로.

**(c) 자동 스위치 5개** — `rule_memory_auto_extract` · `rule_morning_briefing` · `mailbox_periodic_check` · `rule_followup_suggest` · `rule_self_check_card`. 값·기본값·부수효과 **전부 지금 그대로**, 특히 `mailbox_periodic_check`는 켤 때 `Scheduler.scheduleMailboxCheck`, 끌 때 `cancelMailboxCheck`(148~155행 로직 유지).

**(d) 사진 스위치 2개** — `성인 사진 수정`(부제 "내 규칙 · 폰 안에서만 처리"), `서버 사진 편집 동의`(부제는 상태에 따라 "지금은 폰 안에서만 해요" / "동의함 · 비민감 사진만, EXIF 제거"). 켜고 끌 때 **지금 토스트 문구 그대로**(159~174행) — "성인 사진 수정을 허용했어요. 사진과 지시는 휴대폰 안에서만 처리해요." 등.

**(e) 모드** — `모드 전환`(오른쪽 값 = `UserRules.agentMode`, 탭 = 8종 다이얼로그, `성인`은 19세 확인 2차 다이얼로그 유지), `사용자 모드 지시`(부제 "업무·블로그 모드에서 따를 지시 적기", 탭 = 다이얼로그).

**(f) 노트** — `rulesNote` 문구를 11sp `CHAT_FAINT`로 카드 맨 아래. 2~3줄.

### 4-4. ④ 고급 · 개발자 설정 — 1줄로 접고, 누르면 카드 안에서 펼침

접힌 모습: `고급 · 개발자 설정` + 부제 "두뇌 키 · 로그 · 백업 · 업데이트 16개", 오른쪽 `›`.
펼치면(같은 카드 안 3묶음 + 구분선) — **지금 순서·문구·동작 그대로**:

| 묶음 | 행 (지금 라벨 → 새 라벨) | 오른쪽 값 / 동작 |
|---|---|---|
| 두뇌 | `새 두뇌 받기 (약 5.7GB…)` → `새 두뇌 받기` | 값: "준비됨 ✓ 최신" / "받는 중…" / "5.7GB". 준비·다운로드 중이면 비활성(지금처럼 `setEnabled(false)` + 알파 0.55) |
| 두뇌 | `두뇌 모드: 자동 (…)` → `두뇌 모드` | 값: 자동 / 폰 두뇌만 / 서버 두뇌만 / 빠른 두뇌만 / 큰 두뇌만. 탭 = 지금처럼 순환 |
| 두뇌 | `서버 두뇌 (Groq) 연결됨 ✓ (키 바꾸기)` → `서버 두뇌 Groq` | 값: 연결됨 / 연결하기 → 키 다이얼로그 |
| 두뇌 | `서버 두뇌 (Gemini) …` → `서버 두뇌 Gemini` | 〃 |
| 두뇌 | (안내문) Groq 학습 미사용 · Gemini 무료 주의 · 민감한 내용은 폰 두뇌 | 11sp `CHAT_FAINT`, 2줄 |
| 연결 | `건의 연결됨 ✓ (토큰 바꾸기)` → `건의 연결` | 값: 연결됨 / 연결하기 → 토큰 다이얼로그 |
| 권한 | `항상 깨어 있기 켜기` → `항상 깨어 있기` | 값: 켜짐/꺼짐 → 배터리 예외 화면 |
| 권한 | `업데이트 설치 허용` → `업데이트 설치 허용` | 값: 켜짐/꺼짐 → 알 수 없는 앱 설치 화면 |
| 권한 | (표시 전용) `정확한 알람` | 값: 켜짐/꺼짐 — 누를 곳 없음(안드로이드 기본 설정이라 화면 이동 없음) |
| 진단·데이터 | `콜라 로그 확인` | `LogActivity` |
| 진단·데이터 | `시스템 알림 기록 정리` | 실행 + 토스트 |
| 진단·데이터 | `업데이트 확인` | 플래그 + `MainActivity` |
| 진단·데이터 | `백업·휴대폰 이전` | `BackupActivity` |

- 펼침 상태는 `prefs "settings_advanced_open"` 저장, 아니면 매번 접힌 채로 (개발자용은 기본 숨김).
- **서브화면(새 Activity)로 빼는 안은 권장하지 않는다**: 16개 중 대부분이 다이얼로그·시스템 설정 이동이라 화면 하나를 더 만들면 뒤로가기가 한 단계 늘고, `AdminActivity.refresh()`가 두 곳으로 갈라진다. 아코디언이면 코드·상태가 한 곳에 남는다.

---

## 5. 파일별 변경 지시

### 5-1. `UiTheme.java` — 상수·헬퍼 **추가만** (기존 값 유지)

```java
// 크림 설정 화면 전용 (추가)
public static final int SAGE          = Color.rgb(124, 154, 122);
public static final int SAGE_SOFT     = Color.rgb(232, 239, 230);
public static final int SAGE_INK      = Color.rgb( 76, 107,  78);
public static final int WARM_RED_SOFT = Color.rgb(251, 231, 226);
public static final int WARM_RED_INK  = Color.rgb(166,  72,  63);
public static final int SWITCH_OFF    = Color.rgb(220, 203, 176);

public static void warmTitle(TextView v) {
    v.setTextColor(CHAT_TEXT); v.setTextSize(27);
    v.setTypeface(Typeface.DEFAULT_BOLD); v.setLetterSpacing(-0.01f);
}
public static void warmSubtitle(TextView v) {
    v.setTextColor(CHAT_MUTED); v.setTextSize(14); v.setLineSpacing(0, 1.3f);
}
public static void warmSection(TextView v) {
    v.setTextColor(CHAT_MUTED); v.setTextSize(12);
    v.setTypeface(Typeface.DEFAULT_BOLD); v.setLetterSpacing(0.06f);
}
public static GradientDrawable warmCardBg(Context c) {
    GradientDrawable bg = rounded(c, CHAT_SURFACE, 20);
    bg.setStroke(dp(c, 1), CHAT_BORDER);
    return bg;
}
/** 켜짐/정상 = 세이지, 꺼짐 = 베이지. 붉은색은 경고에만. */
public static void tintSwitch(android.widget.Switch s) {
    s.setShowText(false);
    s.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
    s.setTrackTintList(new ColorStateList(
            new int[][] { { android.R.attr.state_checked }, {} },
            new int[]   { SAGE, SWITCH_OFF }));
    s.setMinWidth(dp(s.getContext(), 42));
}
```

### 5-2. `AdminActivity.buildUi()` — 알약 나열을 4카드로 교체

`onCreate`에 배경·시스템 바(5-5)를 먼저 넣고, `buildUi()`는 아래 뼈대로 다시 쓴다. **`addGroup`/`addButton`은 지우지 말고** 다른 화면이 참고할 수 있게 남겨 두거나, 이 파일 안에서만 쓰는 `row()` 계열로 대체한다.

```java
private void buildUi() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(16), dp(26), dp(16), dp(120));
    root.setBackgroundColor(UiTheme.CHAT_BG);

    TextView title = new TextView(this);
    title.setText("설정"); UiTheme.warmTitle(title);
    root.addView(title);

    TextView sub = new TextView(this);
    sub.setText("규칙은 승운님이 정해요. 자주 쓰는 것만 앞에 두었어요.");
    UiTheme.warmSubtitle(sub);
    sub.setPadding(0, dp(4), 0, dp(10));
    root.addView(sub);

    buildSummaryCard(root);        // ①
    section(root, "기능 바로가기");  buildFeatureCard(root);       // ②
    section(root, "내 규칙 · 자동화"); buildRulesCard(root);        // ③
    buildAdvancedCard(root);       // ④
    scroll.setBackgroundColor(UiTheme.CHAT_BG);
    UiInsets.applyScroll(scroll);
    scroll.addView(root);
    setContentView(scroll);
}
```

행 헬퍼(핵심 4개):

```java
private LinearLayout card(LinearLayout root) {
    LinearLayout c = new LinearLayout(this);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setBackground(UiTheme.warmCardBg(this));
    c.setElevation(dp(1));
    c.setClipToOutline(true);                  // 행 리플이 둥근 모서리 밖으로 새지 않게
    c.setOutlineProvider(new android.view.ViewOutlineProvider() {
        @Override public void getOutline(View v, android.graphics.Outline o) {
            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(20));
        }
    });
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.bottomMargin = dp(14);
    root.addView(c, lp);
    return c;
}

/** 이동 행: 라벨 + 부제 + (오른쪽 값) + › */
private View navRow(LinearLayout card, String label, String sub, String value, Runnable onClick) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
    row.setMinimumHeight(dp(sub == null ? 47 : 56));
    row.setPadding(dp(16), dp(8), dp(14), dp(8));
    android.util.TypedValue tv = new android.util.TypedValue();
    getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
    row.setBackgroundResource(tv.resourceId);                    // 리플만, 색 없음
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    TextView t = new TextView(this);
    t.setText(label); t.setTextSize(15); t.setTextColor(UiTheme.CHAT_TEXT);
    t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
    col.addView(t);
    if (sub != null) {
        TextView s = new TextView(this);
        s.setText(sub); s.setTextSize(11.5f); s.setTextColor(UiTheme.CHAT_MUTED);
        s.setMaxLines(1); s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(s);
    }
    row.addView(col, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    if (value != null) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextSize(12); v.setTextColor(UiTheme.CHAT_MUTED);
        v.setMaxLines(1); v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setPadding(dp(8), 0, dp(6), 0);
        row.addView(v);
    }
    TextView chev = new TextView(this);
    chev.setText("›"); chev.setTextSize(17); chev.setTextColor(UiTheme.CHAT_FAINT);
    row.addView(chev);
    row.setOnClickListener(x -> onClick.run());
    card.addView(row);
    return row;
}

/** 스위치 행: 행 전체를 눌러도 토글, 기존 리스너는 그대로 붙인다 */
private android.widget.Switch switchRow(LinearLayout card, String label, String sub,
                                        String key, boolean fallback,
                                        CompoundButton.OnCheckedChangeListener extra) {
    LinearLayout row = new LinearLayout(this);
    ... // navRow와 같은 뼈대, 오른쪽에 Switch
    android.widget.Switch sw = new android.widget.Switch(this);
    UiTheme.tintSwitch(sw);
    sw.setChecked(UserRules.bool(this, key, fallback));
    sw.setOnCheckedChangeListener((b, on) -> {
        UserRules.setBool(this, key, on);
        if (extra != null) extra.onCheckedChanged(b, on);
    });
    sw.setContentDescription(label);
    ... row.setOnClickListener(x -> sw.toggle());
    return sw;
}
```

> `switchRow`는 `UserRules.bool/setBool`을 그대로 쓴다(지금 `addToggleButton`과 같은 저장 키). `썸·트랙`만 `UiTheme.tintSwitch`로 바꾼다. **`android.widget.Switch` 기본 최소 폭(약 52dp)이 있어 `setMinWidth(dp(42))`를 꼭** 넣어야 행 오른쪽이 들쭉날쭉하지 않다.

### 5-3. `refresh()` — 3칩 + 펼침 값

```java
private void refresh() {
    if (chipApp == null) return;
    boolean ax = AgentAccessibilityService.isRunning();
    boolean nl = isNotificationListenerEnabled();
    boolean brain = LocalBrain.ready9(this) || LocalBrain.ready4(this)
            || ServerBrain.groqConnected(this) || ServerBrain.geminiConnected(this);
    styleChip(chipApp,  "앱 제어",   ax);
    styleChip(chipNoti, "알림 읽기", nl);
    styleChip(chipBrain,"두뇌",      brain);
    int off = (ax ? 0 : 1) + (nl ? 0 : 1) + (brain ? 0 : 1);
    chipCaption.setText(off == 0 ? "모두 켜져 있어요 · 눌러서 설정으로 이동"
                                 : off + "개가 꺼져 있어요 — 눌러서 켜기");
    chipCaption.setTextColor(off == 0 ? UiTheme.CHAT_MUTED : UiTheme.CHAT_ACCENT);
    if (statusGrid != null && statusGrid.getVisibility() == View.VISIBLE) fillStatusGrid();
}
```

`fillStatusGrid()`는 지금 10줄 중 칩 3개를 뺀 7개를 2열로 채운다(업데이트 설치 · 정확한 알람 · Groq · Gemini · 건의 · 두뇌 모드 · 폰 두뇌). 기존 `isNotificationListenerEnabled()`·`onOff()` 헬퍼는 그대로 재사용.

`onResume()`의 `refresh()`도 그대로 두면 시스템 설정에서 돌아왔을 때 칩이 바로 갱신된다(지금과 동일).

### 5-4. 상태바·내비바 밝게 (`AdminActivity.onCreate`)

```java
getWindow().setStatusBarColor(UiTheme.CHAT_BG);
getWindow().setNavigationBarColor(UiTheme.CHAT_BG);
getWindow().getDecorView().setSystemUiVisibility(
        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
```

MailboxActivity 129~133행과 같은 방식. **`styles.xml`은 건드리지 않는다**(전 화면이 어두운 톤이라 `AppTheme`을 바꾸면 사진 화면이 깨진다). 대신 진입 순간 창 배경(`#0E0F12`)이 한 프레임 비치는데, 없애려면 `values/styles.xml`에 `AppTheme.Warm`(windowBackground `#F7F0E4`)을 추가하고 매니페스트의 `AdminActivity`에만 `android:theme="@style/AppTheme.Warm"`을 건다 — 이건 **선택 사항**(2줄).

### 5-5. 접근성·일관성

- 모든 행에 `row.setOnClickListener` + 리플(`selectableItemBackground`) — 지금 알약과 같은 "누를 수 있다" 느낌.
- 스위치 행은 `Switch`에 `contentDescription`, 접힌 아코디언 행은 `row.setContentDescription(label + ", " + sub)`.
- 행 라벨은 `maxLines(1)` + `ellipsize(END)`, 오른쪽 값도 `maxLines(1)` — **1-4의 넘침 결함이 구조적으로 재발하지 않는다**.
- 글자 크기: 라벨 15sp 이상 유지(지금 `Button` 15sp와 동일), 부제 11.5sp는 `CHAT_MUTED`(4.6:1)라 안전.

---

## 6. 무손실 검증 체크리스트 (구현 후 손으로 31개)

| # | 항목 | 확인 |
|---|---|---|
| 1 | 앱 제어 칩 → 접근성 설정 열림, 켜면 돌아왔을 때 칩이 세이지로 | ☐ |
| 2 | 알림 칩 → 알림 접근 설정, 값 갱신 | ☐ |
| 3 | 고급 › 두뇌 › 새 두뇌 받기 → 다운로드 시작, 준비되면 "준비됨 ✓ 최신"·비활성 | ☐ |
| 4 | 고급 › 항상 깨어 있기 → 배터리 예외 화면 | ☐ |
| 5 | 고급 › 두뇌 모드 5종 순환 + 재진입 시 유지 | ☐ |
| 6·7 | Groq/Gemini 키 다이얼로그, 저장 후 값 "연결됨", 키 재입력 가능 | ☐ |
| 8 | 건의 연결 토큰 다이얼로그·저장 | ☐ |
| 9~12 | 목소리 · 이미지 AI · 사진 수정 · 보조 앱 각각 해당 화면 열림 | ☐ |
| 13~16 | 실행 전에 묻기 펼쳐 4범주 순환(묻기→자동→하지 않기), 재진입 유지 | ☐ |
| 17 | 조건부 자동 실행 조건 다이얼로그 저장·부제 반영 | ☐ |
| 18~22 | 스위치 5개 on/off 유지, 5분 우편함은 끄면 실제 예약 취소 | ☐ |
| 23 | 모드 전환 8종, 성인은 19세 확인 2차 | ☐ |
| 24·25 | 성인 사진/서버 사진 동의 스위치 + 지금 토스트 문구 | ☐ |
| 26 | 콜라 로그 열림 | ☐ |
| 27 | 사용자 모드 지시 저장 | ☐ |
| 28~30 | 업데이트 확인 · 시스템 알림 정리(개수 토스트) · 백업 | ☐ |
| 31 | 업데이트 설치 허용 → 알 수 없는 앱 설치 화면 | ☐ |
| + | 상태 자세히 7개 값이 지금 10줄과 동일 | ☐ |
| + | 안내문 2개(privacy·rulesNote) 남아 있음 | ☐ |

---

## 7. 범위 3안

| 안 | 범위 | 장점 | 위험 |
|---|---|---|---|
| **A (권장)** | `AdminActivity` 한 화면만 크림 카드로 (이 문서) | 118에서 한 커밋·한 빌드, 다른 화면 무영향 | 사진·목소리 화면은 여전히 어둡다(설정에서 넘어갈 때 톤 단절) |
| B | 설정 + `VoiceSettingsActivity` + `HelperAppsActivity`까지 | 설정 계열 톤 통일 | 파일 3개·검증 3배, 118에 다른 항목과 섞임 |
| C | 앱 전체 크림 | 완전 통일 | 12개 화면 대비 재점검, 2~3판 필요 |

**118에는 A만** 넣자. 118은 이미 히어로·우편함·중단이유 답변 등이 겹쳐 있어, 설정 화면은 "한 판 = 한 화면"으로 끝내는 게 안전하다.

---

## 8. 넷이 정할 것 / 사용자분께 여쭐 것

1. **고급 기본값**: 접힘(권장) / 펼침. 접으면 개발자 기능이 한 번 더 눌러야 나온다.
2. **`사진 수정` 행 유지 vs `이미지 AI` 한 행에 합치기**: 권장은 2행(터치 타깃).
3. **`실행 전에 묻기` 기본 접힘** 여부: 접힘 권장(부제에 경고 표시). 펼침을 기본으로 하면 ③카드가 140dp 길어진다.
4. **모드 전환 위치**: ③ 안(권장) / ④ 고급 안. 자주 쓰면 ③.
5. **상태 칩 3개 vs 4개(업데이트 설치 포함)**: 3개 권장(폭 390dp에서 4개면 라벨이 8자 넘게 잘린다).
6. 사용자분께는 이렇게만: **"설정 화면을 크림 톤 카드 4개로 정리했어요. 같은 걸 두 번 보여주던 8개를 하나로 합치고, 켜짐은 초록 스위치로 바꿔서 붉은 알약 벽을 없앴어요. 개발자용은 '고급' 한 줄로 접었고, 기능은 31개 그대로예요."**

---

## 9. 배포 전 검증

1. CI `Build Cola APK` 성공 + `aapt dump badging` versionCode/versionName 일치.
2. 설정 진입 스크린샷 2장(접힘 상태 / 고급 펼침) — 세로 길이가 2화면 안에 드는지.
3. 상태바 아이콘이 어두운지(크림 위 흰 아이콘이면 안 보인다), 내비바도 크림인지.
4. 시스템 설정에서 돌아왔을 때 칩·값이 갱신되는지(`onResume`).
5. 다크 톤 화면(사진 수정·이미지 AI)에서 설정으로 올 때 글자·버튼이 크림 위에서 읽히는지(이 화면만 밝으므로 `UiTheme.TEXT`를 쓰는 뷰가 남아 있지 않은지 grep).
6. 긴 라벨 3종(`두뇌 모드`, `서버 사진 편집 동의`, `자체 점검 건의를 카드로`)이 잘리되 넘치지 않는지.
7. `prefs` 키 3개(`settings_status_open`, `settings_approval_open`, `settings_advanced_open`)가 백업 복원 후에도 안전한지(값이 없으면 접힘 기본).
