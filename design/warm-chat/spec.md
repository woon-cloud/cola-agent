# 콜라 채팅방 · 상단 중앙 캐릭터 UI 개편안 (웜 페이퍼)

작성: 피클 · 2026-12-15 12:20 (KST) · **확정 캐릭터 3종 반영 12:55** · **대기 칩 부제목 제거 13:02**
대상: `woon-cloud/cola-agent` (이번 판 = **116**, 배포 최신 114 / v0.10.39 · main `c497245` 기준)
합의: Muse 12:21 — 구현은 ⓐ(브랜치 `ui/warm-chat`의 스펙·PNG·패치 업로드 → Muse 빌드·검증·배포), **UI 판 번호 116**, 115는 사진 넥라인 2패스 예약, main 코드는 건드리지 않음.

요청(사용자분):
1. "콜라 채팅방을 피클 너처럼 만들어줘, 프로필 이미지 계통도 그렇고"
2. "너처럼은 안돼? **가운데 이미지**?" — 피클 앱처럼 상단 가운데 큰 캐릭터
3. "**업무중일때의 노트북 모습**도 그렇고" — 작업 중에는 노트북 켠 콜라로 바뀌게

> **13:02 승운님 요청:** "앱 제어켜짐이 꼭 필요학나" → **대기(idle) 상태 칩에는 이름(`콜라`)만** 표시하고, 부가 상태 문구(`앱 제어 켜짐`)는 띄우지 않는다. `statusView`는 **작업 중일 때만 `생각 중…`으로 VISIBLE**, 그 외에는 GONE(자세한 분기·예외는 **5-4**). 목업 `mockup_chat_warm.png`의 제안 패널 두 개도 이름만 뜨게 다시 그렸다(왼쪽 '지금' 패널은 현재 코드 그대로라 예전처럼 `앱 제어 켜짐`이 보인다 — 그게 없애려는 대상이다).

> **확정(12:5x):** 승운님이 캐릭터 시안을 확정하셨다 — 콜라캔 + 까만 세로 타원 눈 두 개, 작업 중엔 노트북. **PNG 3종을 확정본으로 교체했다**(임시본 아님). 코드·레이아웃·상태 로직은 그대로, `res/drawable/` 파일명 3개만 같으면 된다 → 규격은 **4-1b**.

목업: `mockup_chat_warm.png` — 3패널 비교
| 패널 | 내용 |
|---|---|
| 지금 (다크) · 왼쪽 작은 아바타 | 현재 코드 그대로 |
| 제안 · 대기 (웜 페이퍼) | 상단 가운데 캐릭터(캔) + **이름 칩 하나(부제목 없음)** |
| 제안 · 작업 중 (웜 페이퍼 · 노트북) | 같은 자리에서 노트북 켠 캐릭터로 교체, 상태 "생각 중…" |
| (아래 줄) | 확정 캐릭터 3종 원판 나열 — 대기 / 작업 중 / 깜빡임 |

자산: `ic_cola_hero_idle.png` · `ic_cola_hero_working.png` · `ic_cola_hero_blink.png` (512², #FFFFFF 배경, 원형 크롭 안전 여백), 생성 스크립트 `hero_assets_confirmed.py`, 원본은 `source/`, 검수용 `preview_hero.png`.

---

## 0. 이번 판 요지

| 항목 | 이전(12:16 안) | 이번(12:20 안) |
|---|---|---|
| 헤더 | 한 줄: ☰ + **왼쪽 30dp 아바타** + 이름/상태 + 초대 | ☰·초대는 양옆에 두고, **상단 가운데 78dp 원형 캐릭터 + 아래 이름·상태 칩** |
| 캐릭터 크기 | 30dp(작음) | **78dp** (화면 폭의 20%, 시선 중심) |
| 상태 표현 | 작은 아이콘 교체(눈에 잘 안 띔) + `앱 제어 켜짐` 상시 표시 | **대기=캔 / 작업=노트북 켠 캔** + 상태문은 **작업 중일 때만** "생각 중…" (대기는 이름만) |
| 말풍선 아바타 | 매 말풍선 왼쪽 24dp | **없음** (피클 앱과 동일 — 말풍선은 깔끔하게) |
| 색·말풍선·입력줄·탭 | 웜 페이퍼 | **그대로** (변경 없음) |

말풍선 안 아바타를 빼면서 12:16에 경고했던 `clearStreamingBubble()` 래퍼 버그 위험도 **사라진다**(말풍선이 다시 `transcriptView`의 직접 자식). `addBubble()`은 색·반지름만 바꾸면 된다.

---

## 1. 지금 코드에서 확인한 것

| 요소 | 현재 구현 | 값 |
|---|---|---|
| 전체 배경 | `UiTheme.BG` | `#0F0F12` |
| 표면/카드 | `SURFACE` / `SURFACE_2` / `SURFACE_3` | `#1B1C22` / `#23252D` / `#2C2F39` |
| 테두리 | `BORDER` | `#343746` |
| 글자 | `TEXT` / `MUTED` / `FAINT` | `#F4F2EF` / `#A7ABB6` / `#7E8390` |
| 포인트 | `ACCENT` | `#D8484F` |
| 내 말풍선 | `WARM` + `WARM_TEXT` | `#F5E7C8` / `#262018` |
| 콜라 말풍선 | `SURFACE_2` + 1dp `BORDER` | 반지름 19dp, 패딩 12/8dp |
| 말풍선 아바타 | **없음** | — |
| 헤더 | `buildUi()` 326~390행 | `LinearLayout` 가로 1줄: ☰(34dp) → `center`(아바타 30dp + 이름 15sp/상태 11sp) → 초대(48×30) |
| 아바타 | `avatarView` 30dp 원형, `ic_launcher` | `refresh()` 4044행·`setWorkingAvatar()` 702행이 관리 |
| 작업 중 아바타 | `ic_cola_working` / `_blink` 교차 + X축 플립 | 사용자 지정 사진(`avatarFile()`)이 있으면 사진 우선 |
| 입력줄 | `SURFACE` 알약 24dp + `BORDER`, 전송 `ACCENT` 원 44dp | — |
| 창 배경 | `styles.xml` `#0E0F12` | 상태바·내비바 같은 색 |
| 키보드 | `setKeyboardLayout()` 511행이 `headerLayout`·`mailboxBanner`·`bottomNav`를 알파 0/GONE | 헤더 통째로 숨김 |

- `UiTheme`는 12개 화면이 같이 쓰는 전역 시스템(MainActivity 32회, MailboxActivity 22회, MiniAppsActivity 21회, ImageAiActivity 18회 …). **상수 값을 뒤집지 말고 추가만** 한다.
- 채팅 그리기는 전부 코드: 말풍선 `addBubble()`(4415행), 시스템 알림 `addSystemPill()`(4348행), 작업 카드 `addWorkCard()`(4204행), 스트리밍 정리 `clearStreamingBubble()`(793행).
### `ColaStageView` 실물 확인 — **헤더 히어로로 재사용 불가**
  - 파일은 있다: `src/app/src/main/java/kr/personalagent/app/ColaStageView.java` (305행, 코드 드로잉).
  - 실체는 **전면 오버레이 시작·종료 연출**이다: `MODE_INTRO`(자판기에서 캔이 떨어짐, 1,050ms), `MODE_EXIT`(캔이 분리수거함으로, 850ms). `rootFrame`에 MATCH_PARENT로 덮었다가 1초 뒤 `removeView` (206·227·570행). 배경도 `UiTheme.BG`로 어둡다.
  - 즉 이름만 Stage이고 상단에 상시 떠 있는 캐릭터 뷰가 아니다. **새 클래스 없이 `FrameLayout`+`ImageView`로 만들면 된다.** 참고로 그 안의 `drawCan()`(브랜드 로고 없는 빨간 캔 + 크림 물결 + 거품 점)은 벡터 대체가 필요할 때만 쓰고, 이번 판은 PNG 자산으로 간다.

---

## 2. 팔레트 — "웜 페이퍼" (12:16 안 그대로)

| 이름 | 값 | 쓰는 곳 |
|---|---|---|
| `PAPER` | `#FBF6EE` | 배경·하단 탭·헤더 |
| `PAPER_CARD` | `#FFFFFF` | 캐릭터 원판, 이름 칩, 콜라 말풍선, 작업 카드, 입력줄 |
| `PAPER_BORDER` | `#EFE4D2` | 1dp 테두리 |
| `PAPER_SOFT` | `#F3EBDD` | ☰ 버튼, 아이콘 배경, 칩, 진행바 트랙 |
| `INK` | `#2B241C` | 본문·이름 |
| `INK_MUTED` | `#8C7F6D` | 상태줄·보조 |
| `INK_FAINT` | `#B3A692` | 힌트·비활성 |
| `MINE` / `MINE_INK` | `#FCE3C4` / `#3B2E1F` | 내 말풍선 |
| `ACCENT_WARM` | `#D9564A` | 전송·진행바·알림 점 |
| `WARN_INK` | `#A9763F` | `workText` (지금 `#E8C596`은 크림 위에서 안 보임) |

---

## 3. 상단 구조 (390dp 폭 기준, 실측)

```
┌─────────────────────────────────────────────┐  ← 상태바(시스템, root paddingTop)
│  (☰)                                [ 초대 ] │  38dp 원 / 50×30 알약, 세로 중심 y=47
│              ╭───────────╮                   │  흰 원판 78dp, top 8
│              │   콜라    │                   │  (원형 아바타: ic_cola_hero_*)
│              ╰───────────╯                   │
│            ╭───────────────╮                 │  이름 칩, top 70 (원과 8dp 겹침)
│            │     콜라      │                 │  이름 17sp 볼드 INK — 대기엔 이 한 줄만
│            │  생각 중…     │                 │  상태 12sp INK_MUTED = 작업 중일 때만
│            ╰───────────────╯                 │  높이: 대기 36dp / 작업 중 50dp
├─────────────────────────────────────────────┤  ← 히어로 블록 총 136dp
│ ● 비서 대화 새 소식 2건 · 눌러서 열기        │  배너 34dp (위 여백 6dp)
└─────────────────────────────────────────────┘
```

| 요소 | 값 |
|---|---|
| 히어로 블록(`header`) | 높이 **136dp 고정** = 위 8 + 원 78 + (칩 50 − 겹침 8) + 아래 8. 대기 때 칩이 36dp로 낮아져도 **헤더 높이는 그대로** 둔다(작업 시작/끝에 배너·대화 영역이 위아래로 튀지 않게). 대기 때 칩 아래 여백이 14dp 더 생기는 건 의도된 여유 |
| 캐릭터 원판 | **78dp** 정원, `PAPER_CARD` + 1dp `PAPER_BORDER`, `elevation 2dp`, 가운데 정렬 |
| 캐릭터 이미지 | 원판 안 78dp, 원형 클립(`CENTER_CROP`), 상태에 따라 `ic_cola_hero_idle` / `_working` / `_blink` |
| 이름 칩 | `WRAP_CONTENT`(**`setMinimumHeight` 없음** — 내용 높이를 따라간다), 반지름 17dp, `PAPER_CARD` + 1dp 테두리, `elevation 2dp`, 패딩 15/7dp → 대기 36dp / 작업 중 50dp |
| 칩 글자 | 이름 `titleView` 17sp 볼드 `INK` (값은 기존 `prefs "agent_name"` 그대로) — **항상 표시**. 상태 `statusView` 12sp `INK_MUTED`, 최대 폭 250dp·2줄·말줄임 — **작업 중에만 VISIBLE, 평소엔 GONE** |
| ☰ 메뉴 | 38dp 원, `PAPER_SOFT` 배경 + `INK` 글자 17sp, 왼쪽 12dp·위 28dp |
| 초대 | 50×30 알약, `PAPER_CARD` + 1dp `PAPER_BORDER`, `INK` 12sp, 오른쪽 12dp·위 32dp |
| 우편함 배너 | 위 여백 6dp, 높이 34dp, 흰 카드 반지름 16dp, 앞에 8dp `ACCENT_WARM` 점 |

세로 예산: 상태바 24 + 136 + 6 + 34 + 4 = **204dp**. 남은 640dp가 대화·입력줄(56)·탭(44)이라 대화에 약 540dp — 지금(약 690dp)보다 150dp 줄지만, 상단 캐릭터가 그 자리를 값한다. 키보드가 올라오면 `setKeyboardLayout()`이 헤더를 통째로 숨기므로(기존 `chrome` 배열에 `headerLayout`이 이미 있음) 타이핑 중에는 캐릭터가 사라진다. **그게 정상 동작이다** — 별도 처리 불필요.

---

## 4. 캐릭터 자산과 상태 전환 (이번 추가분의 핵심)

### 4-1. 자산 3종 (**승운님 확정 캐릭터**)

| 파일 | 언제 | 그림(확정) |
|---|---|---|
| `ic_cola_hero_idle.png` | 대기(기본) | 빨간 콜라캔 + 까만 세로 타원 눈 두 개(정면, 웃는 눈웃음 없음) |
| `ic_cola_hero_working.png` | 작업 중 | 노트북을 연 채 앉은 같은 캔 |
| `ic_cola_hero_blink.png` | 작업 중 깜빡임 | 노트북 + 눈 감은(`⌒⌒`) 캔 |

- 512×512, **배경 #FFFFFF**(원판이 흰색이라 배경이 비쳐도 티가 안 난다).
- 원본은 종이 질감 크림 배경 사진이다. **종이 영역만 화이트밸런스로 #FFFFFF까지 올리고** 캐릭터 색은 손대지 않았다. 접지 그림자는 회색으로 남겨 캐릭터가 떠 보이지 않는다.
- **원형 크롭 안전 여백**: 노트북·그림자까지 중심 반지름 0.94×256px 안. 세 상태를 같은 배율·같은 자리로 맞췄다(교차 페이드에서 튐 없음).
- 대기 자산의 캔은 확정 시안 그대로다(이전 판의 `ic_launcher` 유래 임시 캔은 폐기).
- 생성 스크립트: `hero_assets_confirmed.py` — 원본 3장은 `design/warm-chat/source/`에 같이 올려 뒀다. 다시 만들 때 그대로 실행하면 같은 결과가 나온다.

### 4-1b. 자산 규격(그림을 다시 만들 때 이 세 줄만 맞추면 된다 — 지금 파일의 실측값)
1. **512×512 정사각, 배경 #FFFFFF** (원판이 흰색이라 배경이 비쳐도 티가 안 난다).
2. **원 안에 다 들어와야 한다**: 내용(캔·노트북·그림자 포함)의 외곽이 중심에서 반지름 0.94×256px(=240px) 안.
3. **빨간 캔 폭 = 캔버스의 0.385(197~198px), 캔 바닥 y = 0.83(423px), 캔 중심 x = 0.5(256px).** 세 장 공통.
   - 처음엔 0.40 / 0.84로 잡았는데, 노트북이 원 밖(반지름 249px)으로 나가서 **세 장을 같은 배율(0.966)로 한 번에 축소**했다. 한 장만 줄이면 상태 전환 때 캔 크기가 튀므로 반드시 세 장 같은 배율.
- 그림이 바뀌어도 `res/drawable/`의 **파일 이름 3개는 그대로** 두면 코드·레이아웃·상태 로직 수정이 0줄이다.

### 4-2. 전환 규칙
| 상태 | 이미지 | 움직임 | 칩 상태문 |
|---|---|---|---|
| 대기 | `ic_cola_hero_idle` | 둥실(translationY 0→−4dp, 2,200ms 반복) + 좌우 1.5° 흔들림 | **없음 — 이름만**(단 5-4의 경고·진행 안내는 예외) |
| 작업 시작 | `ic_cola_hero_working` | 알파 0.25→1 + 0.92→1.04→1 팝(220+140ms) | **`생각 중…`** |
| 작업 중 | `ic_cola_hero_working` ↔ `_blink` 2.4초 교차 | 타이핑하듯 1.035/0.975 눌림 반복 | `생각 중…` |
| 작업 끝 | `ic_cola_hero_idle` | 알파·스케일 1로 복귀(200ms) | **없음 — 이름만**(칩이 50→36dp로 줄어든다) |

- 기존 `setWorkingAvatar()`의 **X축 플립(rotationX −72°, pivot 0.92h)은 78dp에서는 과하다.** 알파 교차 + 작은 팝으로 바꾼다.
- 대기 깜빡임 자산은 아직 없다. 필요하면 다음 판에 `ic_cola_hero_idle_blink`(눈 감은 캔)를 같은 조건으로 하나 더 만들어 대기 중에도 4~6초마다 깜빡이게 하면 귀엽다(이번 판 필수 아님).
- **사용자 지정 프로필 사진(`avatarFile()`)이 있으면 그 사진이 항상 우선** — 지금 로직 유지. 사진은 78dp 원에 `CENTER_CROP`으로 들어간다.

---

## 5. 파일별 변경 지시

### 5-1. `UiTheme.java` — 상수·헬퍼 추가(기존 값 유지)
```java
public static final int PAPER        = Color.rgb(251, 246, 238);
public static final int PAPER_CARD   = Color.rgb(255, 255, 255);
public static final int PAPER_BORDER = Color.rgb(239, 228, 210);
public static final int PAPER_SOFT   = Color.rgb(243, 235, 221);
public static final int INK          = Color.rgb(43, 36, 28);
public static final int INK_MUTED    = Color.rgb(140, 127, 109);
public static final int INK_FAINT    = Color.rgb(179, 166, 146);
public static final int MINE         = Color.rgb(252, 227, 196);
public static final int MINE_INK     = Color.rgb(59, 46, 31);
public static final int ACCENT_WARM  = Color.rgb(217, 86, 74);
public static final int WARN_INK     = Color.rgb(169, 118, 63);

public static GradientDrawable paperCard(Context c, int radiusDp) {
    GradientDrawable bg = rounded(c, PAPER_CARD, radiusDp);
    bg.setStroke(dp(c, 1), PAPER_BORDER);
    return bg;
}
public static GradientDrawable paperDisc(Context c) {      // 캐릭터 원판
    GradientDrawable bg = new GradientDrawable();
    bg.setShape(GradientDrawable.OVAL);
    bg.setColor(PAPER_CARD);
    bg.setStroke(dp(c, 1), PAPER_BORDER);
    return bg;
}
```
> `ACCENT`를 바꾸지 않고 `ACCENT_WARM`을 따로 두는 이유: 사진 수정·이미지 AI 화면 버튼 색까지 바뀌면 114 검증과 섞인다.

### 5-2. `MainActivity.buildUi()` 322~390행 — 헤더를 히어로 구조로 교체
`LinearLayout header`(가로 1줄) 블록 전체를 아래로 바꾼다. `headerLayout`·`avatarView`·`titleView`·`statusView` **변수 이름은 그대로 유지**(다른 6곳이 이 변수를 쓴다).

```java
FrameLayout header = new FrameLayout(this);
headerLayout = header;

FrameLayout stage = new FrameLayout(this);
FrameLayout.LayoutParams stageLp = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(128));
stageLp.topMargin = dp(8);
header.addView(stage, stageLp);

// ① 캐릭터 원판 + 이미지
FrameLayout avWrap = new FrameLayout(this);
avWrap.setBackground(UiTheme.paperDisc(this));
avWrap.setElevation(dp(2));
avatarView = new ImageView(this);
avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
avatarView.setClipToOutline(true);
avatarView.setOutlineProvider(new android.view.ViewOutlineProvider() {
    @Override public void getOutline(View view, android.graphics.Outline outline) {
        outline.setOval(0, 0, view.getWidth(), view.getHeight());
    }
});
avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
avatarView.setContentDescription("콜라 캐릭터");
avatarView.setOnClickListener(v -> {
    v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(150)
            .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(200).start())
            .start();
    showIdentitySettings();
});
avWrap.addView(avatarView, new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
FrameLayout.LayoutParams avLp = new FrameLayout.LayoutParams(dp(78), dp(78));
avLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
stage.addView(avWrap, avLp);

// ② 이름·상태 칩
LinearLayout chip = new LinearLayout(this);
chip.setOrientation(LinearLayout.VERTICAL);
chip.setGravity(Gravity.CENTER_HORIZONTAL);
chip.setPadding(dp(15), dp(7), dp(15), dp(7));   // 대기 36dp / 작업 중 50dp — 최소 높이를 주지 않는다
chip.setBackground(UiTheme.paperCard(this, 17));
chip.setElevation(dp(2));
titleView = new TextView(this);
titleView.setText("콜라"); titleView.setTextSize(17); titleView.setTextColor(UiTheme.INK);
titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
titleView.setSingleLine(true);
titleView.setMaxWidth(dp(250));
chip.addView(titleView);
statusView = new TextView(this);
statusView.setTextSize(12); statusView.setTextColor(UiTheme.INK_MUTED);
statusView.setGravity(Gravity.CENTER_HORIZONTAL);
statusView.setMaxLines(2);
statusView.setMaxWidth(dp(250));
statusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
statusView.setVisibility(View.GONE);           // 대기엔 부제목 없음 — 이름만. 작업 중에만 VISIBLE
chip.addView(statusView);
FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
chipLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
chipLp.topMargin = dp(70);                     // 78 − 8 = 원 아래로 8dp 겹침
stage.addView(chip, chipLp);

// ③ 좌: ☰ / 우: 초대
Button menu = roundButton("☰", UiTheme.PAPER_SOFT, UiTheme.INK);
menu.setTextSize(17);
menu.setOnClickListener(v -> showMainMenu());
FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(dp(38), dp(38));
menuLp.gravity = Gravity.TOP | Gravity.START;
menuLp.setMargins(dp(12), dp(28), 0, 0);
header.addView(menu, menuLp);

Button invite = button("초대");
invite.setTextColor(UiTheme.INK); invite.setTextSize(12); invite.setPadding(dp(8), 0, dp(8), 0);
invite.setBackground(UiTheme.paperCard(this, 15));
invite.setOnClickListener(v -> { /* 기존 공유 인텐트 그대로 */ });
FrameLayout.LayoutParams invLp = new FrameLayout.LayoutParams(dp(50), dp(30));
invLp.gravity = Gravity.TOP | Gravity.END;
invLp.setMargins(0, dp(32), dp(12), 0);
header.addView(invite, invLp);

root.addView(header, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(136)));
```
- `bob`/`sway` 애니메이션은 `avatarView`가 아니라 **`avWrap`(원판째)** 에 걸고 진폭을 줄인다: `translationY 0→−dp(4)`(2,200ms), `rotation −1.5→1.5`(3,000ms). 원판과 캐릭터가 같이 떠야 자연스럽다.
- 우편함 배너(`mailboxBanner`)는 그대로 두되 배경만 `UiTheme.paperCard(this, 16)`, 글자 `INK`, 위 여백 6dp·높이 34dp, 앞의 빨간 점은 기존 배너 뷰 앞에 8dp 원형 `View`를 붙인다.
- `workBar` 진행 색 → `ACCENT_WARM`, `workText` → `WARN_INK`.
- `inputRow` → `UiTheme.paperCard(this, 24)` + `elevation 3dp`, `plus`·`mic` `INK`, 힌트 `INK_FAINT`, `send` `ACCENT_WARM`.
- `bottomNav` → `PAPER`, 활성 `INK`, 비활성 `INK_FAINT`.
- `root`·`rootFrame` 배경 → `PAPER`.

### 5-3. `setWorkingAvatar()` 702~770행 — 이미지·애니메이션 교체
- 이미지 3곳 교체: 714행 `ic_cola_working` → **`ic_cola_hero_working`**, 743행 `ic_cola_working_blink` → **`ic_cola_hero_blink`**, 746행 `ic_cola_working` → **`ic_cola_hero_working`**, 762행 `ic_launcher` → **`ic_cola_hero_idle`**.
- 애니메이션부 교체(플립 제거):
```java
private void setWorkingAvatar(boolean working) {
    if (workingAvatar == working && avatarView != null) return;
    workingAvatar = working;
    runOnUiThread(() -> {
        if (avatarView == null) return;
        if (blinkRunnable != null) { avatarHandler.removeCallbacks(blinkRunnable); blinkRunnable = null; }
        avatarView.animate().cancel();
        avatarView.setPivotX(avatarView.getWidth() / 2f);
        avatarView.setPivotY(avatarView.getHeight() / 2f);
        if (working) {
            if (!avatarFile().exists()) avatarView.setImageResource(R.drawable.ic_cola_hero_working);
            avatarView.setAlpha(0.25f);
            avatarView.setScaleX(0.92f); avatarView.setScaleY(0.92f);
            avatarView.animate().alpha(1f).scaleX(1.04f).scaleY(1.04f).setDuration(220)
                    .withEndAction(() -> {
                        if (workingAvatar && avatarView != null)
                            avatarView.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                    }).start();
            blinkRunnable = new Runnable() {
                @Override public void run() {
                    if (!workingAvatar || avatarView == null) return;
                    avatarView.animate().scaleX(1.035f).scaleY(0.975f).setDuration(110)
                            .withEndAction(() -> {
                                if (workingAvatar && avatarView != null)
                                    avatarView.animate().scaleX(1f).scaleY(1f).setDuration(130).start();
                            }).start();
                    if (!avatarFile().exists()) {
                        avatarView.setImageResource(R.drawable.ic_cola_hero_blink);
                        avatarHandler.postDelayed(() -> {
                            if (!workingAvatar || avatarView == null || avatarFile().exists()) return;
                            avatarView.setImageResource(R.drawable.ic_cola_hero_working);
                        }, 150);
                    }
                    avatarHandler.postDelayed(this, 2400);
                }
            };
            avatarHandler.postDelayed(blinkRunnable, 900);
        } else {
            if (!avatarFile().exists()) avatarView.setImageResource(R.drawable.ic_cola_hero_idle);
            avatarView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).start();
        }
    });
}
```

### 5-4. 칩 상태문 — **평소엔 없음, 작업 중에만 "생각 중…"** (13:02 승운님 요청)

원칙: `statusView`는 **부제목이 필요할 때만 VISIBLE**이고, 평소 대기 상태에서는 `GONE`.

**(1) 새 헬퍼 하나 추가** — 일시 안내를 띄우는 곳은 전부 이걸로 바꾼다(직접 `setText`하면 GONE 상태라 글자가 안 보인다).
```java
/** 일시 안내 — 보이게 하고 글자만 바꾼다. refresh()가 다음 틱에 다시 정리한다. */
private void setStatus(String s) {
    if (statusView == null) return;
    statusView.setText(s);
    statusView.setVisibility(View.VISIBLE);
}
```
- 1024 · 2977 · 3061행 `statusView.setText("💻 노트북으로 작업 중…")` → **`setStatus("생각 중…")`** (긴 설명은 이미 `workText`가 보여 주니 겹치지 않게 짧게).
- 3166 · 3286 · 3687 · 3759행 `업데이트 확인 중…` / `새 버전 받는 중…`, 3499 · 3500행 `Gemini Nano …` → 전부 `setStatus(...)`. (오늘도 `refresh()`가 곧이어 "앱 제어 켜짐"으로 덮어쓰던 자리라 수명이 짧은 건 기존과 같다.)

**(2) `refresh()` 4064~4085행 분기 교체.** `"앱 제어 켜짐"`을 상시 표시하던 줄을 지우고, 아래 네 갈래로 바꾼다. **`앱 제어 켜짐`은 어떤 경우에도 표시하지 않는다**; 꺼져 있을 때의 `앱 제어 꺼짐`만 경고로 남긴다(앱 제어가 안 되면 작업이 막히는데, 그걸 평소 화면에서 알 길이 사라지면 안 되니).
```java
String dl = "";                      // 기존 다운로드 진행 문구는 앞의 " · " 없이 만든다
// if (NanoAgent.downloadTotal > 0 …) dl = "모델 " + … + " · 약 " + … + " 남음";

if (workingAvatar) {
    statusView.setText("생각 중…");
    statusView.setVisibility(View.VISIBLE);
} else if (!AgentAccessibilityService.isRunning()) {
    statusView.setText("앱 제어 꺼짐");          // 경고만 — "켜짐"은 없앤다
    statusView.setVisibility(View.VISIBLE);
} else if (!dl.isEmpty()) {
    statusView.setText(dl);                     // 모델 다운로드 같은 진행 안내
    statusView.setVisibility(View.VISIBLE);
} else {
    statusView.setText("");
    statusView.setVisibility(View.GONE);        // 기본: 이름만
}
```
- `accessibility` 변수와 `statusView.setText(accessibility + dl)`(4085행)는 삭제. `mode` 변수는 다른 데서도 쓰면 그대로 둔다.
- 작업 중에 `refresh()`가 불려도 "생각 중…"이 유지되므로 캐릭터(노트북)와 말이 안 어긋난다(12:20 안의 분기 요구를 이 구조가 흡수한다).
- 전환 애니메이션은 없어도 된다(칩 높이 50↔36dp가 그대로 바뀜). 굳이 부드럽게 하려면 `animate().alpha()` 150ms 정도만 — 이번 판 필수 아님.
- 시스템 알림·말풍선 쪽 글자는 그대로라 이 변경은 **칩 한 곳**에만 영향한다.

### 5-5. `res/drawable/` 자산 3개 추가 (**확정본**, 그대로 복사)
`design/warm-chat/ic_cola_hero_idle.png` · `ic_cola_hero_working.png` · `ic_cola_hero_blink.png` 를 `src/app/src/main/res/drawable/`에 같은 이름으로 복사. 그림을 다시 만들 때는 **규격(4-1b)만 맞춰 같은 파일명으로 교체** — 코드 수정 없음.
- `NotificationHelper`의 `setSmallIcon(ic_launcher)`는 **알림 아이콘이 단색 실루엣이어야 하는 자리라 건드리지 말 것.**
- 12:16에 만든 크림 후보 4종(`ic_cola_warm_avatar/working/blink/idle`)은 이번 판에 쓰지 않는다(다른 화면 확장용으로 남겨 둔다).
- `ic_launcher` 자체를 바꾸면 앱 서랍 아이콘도 바뀐다 → 사용자분 확인 전에는 그대로.

### 5-6. `addBubble()` 4415행 — 색만
- `mine` → `MINE` / `MINE_INK`, `!mine` → `PAPER_CARD` + 1dp `PAPER_BORDER` / `INK`, 반지름 18dp, `elevation 0`(테두리로 대신).
- **말풍선 아바타는 넣지 않는다** — 그래서 `clearStreamingBubble()`도 `addBubble` 반환값 처리도 그대로 두면 된다.
- 길게 누르기 메뉴(복사·공유·삭제)와 900자 접기/펼치기는 그대로.

### 5-7. `addSystemPill()` 4348행 · `addWorkCard()` 4204행
- 알약: `PAPER_SOFT` / `INK_MUTED`, 테두리 없음, 반지름 10dp.
- 작업 카드: `paperCard(16)`, 글자 `INK`, 보조줄 `INK_MUTED`, `취소`는 `PAPER_SOFT`+`INK`, 썸네일 `UiTheme.roundedClip(image, 12)`, 진행바 `PAPER_SOFT` 트랙 / `ACCENT_WARM` 채움.

### 5-8. `styles.xml` / `styles.xml(v31)` · 상태바
- `AppTheme`·`SplashTheme`의 `windowBackground`·`statusBarColor`·`navigationBarColor` → `#FBF6EE`.
- `onCreate`에서 상태바 아이콘을 어둡게:
```java
if (Build.VERSION.SDK_INT >= 30) {
    getWindow().getInsetsController().setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
} else {
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
}
```
- 부작용: 사진 수정·이미지 AI 화면은 여전히 어두워서 화면 전환 때 크림색이 한 프레임 비친다. 거슬리면 창 배경만 `#0E0F12`로 두고 채팅 배경만 크림으로(앱을 켜면 채팅이 먼저라 크림 스플래시가 더 자연스럽다고 본다 — 네 판단).

---

## 6. 범위 3안 (변동 없음)

| 안 | 범위 | 장점 | 위험 |
|---|---|---|---|
| **A (권장)** | 메인 채팅 화면만 웜 페이퍼 + 히어로 | 114 검증과 분리, 한 커밋·한 빌드, 사진 화면은 어두운 톤 유지 | 비서 대화·미니앱 화면과 톤이 섞임 |
| B | 앱 전체 밝은 톤 | 한 번에 통일 | 12개 화면 대비·버튼·미리보기 배경 재확인, 두세 판 |
| C | A 후 `MailboxActivity`·`MiniAppsActivity` 확장 | 톤이 이어짐 | 판이 늘어남 |

---

## 7. 검증 체크리스트 (배포 전)

1. CI `Build Cola APK` 성공 + `badging` versionCode/versionName 일치.
2. 채팅 진입: 상단 가운데 78dp 캐릭터 + 이름 칩, ☰·초대가 양옆에 있는지(스크린샷 1장).
3. **상태 전환**: 사진 수정이나 긴 작업을 시켜 ① 노트북 캔으로 바뀌고 ② 칩이 "생각 중…" ③ 끝나면 웃는 얼굴로 돌아오는지(스크린샷 2장).
4. 작업 중 깜빡임(2.4초)이 노트북 캔에서 눈 감는 동작으로 보이는지, 사용자 지정 사진이 있으면 그 사진이 계속 유지되는지.
5. **원형 클립**: 사용자 지정 사진이 원 밖으로 새지 않는지. 확정 자산의 노트북·접지 그림자가 원 가장자리에서 잘리지 않는지(현재 최대 반지름 240px / 256px).
6. 스트리밍 말풍선: 답변이 흐르는 동안 생기고 끝나면 사라지는지.
7. 긴 글 접기/펼치기(900자)·길게 눌러 복사·공유·삭제.
8. 작업 카드 진행률·취소·썸네일, 시스템 알림 알약.
9. 키보드 올라올 때 히어로·탭이 접히고 입력줄이 키보드 위에 붙는지(히어로가 사라지는 게 정상).
10. 상태바 아이콘이 어두운지(크림 배경에서 흰 아이콘이면 안 보인다).
11. 대비 점검: `INK_FAINT`(`#B3A692`)는 11sp 이하 작은 글자에 쓰지 않기(크림 위 3.1:1).
12. **대기 화면 칩에 `앱 제어 켜짐` 같은 부제목이 없고 이름 `콜라` 한 줄만 뜨는지**(스크린샷), 작업을 시키면 그때만 `생각 중…`이 붙고 끝나면 다시 이름만으로 줄어드는지.
13. 앱 제어(접근성)를 꺼 둔 상태에서 칩에 `앱 제어 꺼짐`이 뜨는지, 켜면 사라지는지(5-4의 경고 예외).

---

## 8. 남은 판단(사용자분께 여쭐 것)

- 앱 아이콘(`ic_launcher`)까지 크림 톤으로 바꿀지, 채팅 화면 안 캐릭터만 바꿀지.
- 비서 대화·미니앱 화면도 같은 톤으로 이어갈지(안 B/C).
- 하단 탭 5개(지금 4개: 채팅·미니앱·학습·설정)로 늘릴지 — 참고 스크린샷의 피클 앱은 5개다. 이번 판은 4개 유지 권장.
- 스크롤하면 히어로를 접을지: 접으려면 2단 헤더(작은 가로 헤더)를 따로 만들어야 해서 판이 커진다. **이번 판은 항상 보이게** 하고 반응을 보고 판단 권장.
