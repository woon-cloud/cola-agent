"""콜라 설정 화면(AdminActivity) 리디자인 목업 — 지금(다크 알약 31개) vs 제안(크림 카드 4개).

4패널:
  ① 지금 · 상단(상태 10줄 박스 + 같은 항목을 다시 나열한 알약)
  ② 지금 · 내 규칙(같은 모양 알약 + 어두운 붉은 '켜짐 ✓' 5개가 벽처럼 붙은 부분)
  ③ 제안 · 상태 요약 카드 + 기능 바로가기 + 내 규칙·자동화(스위치)
  ④ 제안 · 이어서(사진 2개 · 고급/개발자 설정 접힘) + '눌렀을 때' 펼친 모습

디자인 값은 Android dp, scale 배율로 픽셀화한다.
실행: python3 work/cola-ui-warm/mockup_settings.py
"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter

FONT = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"
OUT = "/workspace/work/cola-ui-warm/mockup_settings_warm.png"
S = 1.85                      # dp -> px
W_DP, H_DP = 390, 844

# ---- 지금(다크) 실제 값: UiTheme + AdminActivity.buildUi() 그대로
DARK = dict(
    bg="#0F0F12", card="#1B1C22", card2="#23252D", border="#343746",
    text="#F4F2EF", muted="#A7ABB6", faint="#7E8390",
    pill="#2C2F39", pill_border="#343746",
    sel_bg="#4A262B", sel_border="#D8484F", sel_text="#F4F2EF",
)
# ---- 제안(크림): UiTheme.CHAT_* + 새 세이지/웜 레드
CREAM = dict(
    bg="#F7F0E4", card="#FFFDF8", border="#E3D5BE", soft="#F3EBDD",
    text="#3B3128", muted="#8A7A66", faint="#B3A28A",
    sage="#7C9A7A", sage_soft="#E8EFE6", sage_ink="#4C6B4E",
    red="#C94F4F", red_soft="#FBE7E2", red_ink="#A6483F",
    accent="#C94F4F", amber="#F6DCAA",
)


def px(v):
    return int(round(v * S))


def font(size, bold=False):
    return ImageFont.truetype(FONT, px(size))


def text(d, xy, s, f, color, bold=False, anchor="la"):
    if bold:
        d.text(xy, s, font=f, fill=color, anchor=anchor,
               stroke_width=max(1, int(S * 0.32)), stroke_fill=color)
    else:
        d.text(xy, s, font=f, fill=color, anchor=anchor)


def wrap(d, s, f, max_w):
    lines, cur = [], ""
    for word in s.split(" "):
        cand = (cur + " " + word).strip()
        if d.textlength(cand, font=f) <= max_w or not cur:
            cur = cand
        else:
            lines.append(cur)
            cur = word
    if cur:
        lines.append(cur)
    return lines


class Panel:
    """한 화면(390×844dp)을 그리는 작은 캔버스."""

    def __init__(self, pal):
        self.p = pal
        self.img = Image.new("RGB", (px(W_DP), px(H_DP)), pal["bg"])
        self.d = ImageDraw.Draw(self.img)

    # ---------- 기본 도형 ----------
    def rect(self, l, t, r, b, radius, fill, outline=None, width=1):
        self.d.rounded_rectangle([px(l), px(t), px(r), px(b)], radius=px(radius),
                                 fill=fill, outline=outline,
                                 width=max(1, int(S * width)) if outline else 0)

    def status_bar(self, clock="15:09"):
        p = self.p
        d = self.d
        text(d, (px(18), px(17)), clock, font(10.5, True), p["text"], bold=True, anchor="lm")
        for i in range(3):
            d.rounded_rectangle([px(300 + i * 7), px(13), px(304 + i * 7), px(21)],
                                radius=px(1.5), fill=p["muted"])
        d.rounded_rectangle([px(328), px(13), px(340), px(21)], radius=px(2),
                            outline=p["faint"], width=max(1, int(S)))
        d.rounded_rectangle([px(329), px(14), px(335), px(20)], radius=px(1), fill=p["muted"])
        text(d, (px(348), px(17)), "HD", font(9, True), p["faint"], bold=True, anchor="lm")

    def nav_bar(self):
        p = self.p
        d = self.d
        d.line([px(0), px(820), px(W_DP), px(820)], fill=p["border"], width=max(1, int(S)))
        cy = 834
        for i, kind in enumerate(("back", "home", "rec", "acc")):
            cx = 60 + i * 92
            if kind == "back":
                d.line([px(cx + 4), px(cy - 5), px(cx - 3), px(cy)], fill=p["faint"],
                       width=max(2, int(S * 1.1)))
                d.line([px(cx - 3), px(cy), px(cx + 4), px(cy + 5)], fill=p["faint"],
                       width=max(2, int(S * 1.1)))
            elif kind == "home":
                d.ellipse([px(cx - 5), px(cy - 5), px(cx + 5), px(cy + 5)],
                          outline=p["faint"], width=max(2, int(S)))
            elif kind == "rec":
                d.rounded_rectangle([px(cx - 5), px(cy - 5), px(cx + 5), px(cy + 5)],
                                    radius=px(1.5), outline=p["faint"], width=max(2, int(S)))
            else:
                d.ellipse([px(cx - 5), px(cy - 5), px(cx + 5), px(cy + 5)],
                          fill=p["faint"])
                d.ellipse([px(cx - 2), px(cy - 9), px(cx + 2), px(cy - 5)], fill=p["faint"])
                d.line([px(cx - 6), px(cy - 1), px(cx + 6), px(cy - 1)], fill=p["bg"],
                       width=max(1, int(S)))

    # ---------- 지금(다크) 요소 ----------
    def pill(self, y, label, selected=False, dim=False, h=50):
        p = self.p
        fill = p["sel_bg"] if selected else p["pill"]
        border = p["sel_border"] if selected else p["pill_border"]
        self.rect(18, y, W_DP - 18, y + h, 18, fill, border)
        col = p["faint"] if dim else (p["sel_text"] if selected else p["text"])
        text(self.d, (px(32), px(y + h / 2)), label, font(15), col, anchor="lm")
        return y + h + 8

    def caption(self, y, s):
        text(self.d, (px(22), px(y)), s, font(12.5, True), self.p["faint"], bold=True)
        return y + 18

    def status_box(self, y, lines):
        p = self.p
        h = 14 * 2 + len(lines) * 19
        self.rect(18, y, W_DP - 18, y + h, 20, p["card"], p["border"])
        cy = y + 14
        for ln in lines:
            left, right = ln
            text(self.d, (px(34), px(cy + 9)), left, font(13.5), p["text"], anchor="lm")
            text(self.d, (px(W_DP - 34), px(cy + 9)), right, font(13.5), p["muted"],
                 anchor="rm")
            cy += 19
        return y + h

    # ---------- 제안(크림) 요소 ----------
    def section(self, y, s):
        text(self.d, (px(20), px(y)), s, font(11.5, True), self.p["muted"], bold=True)
        return y + 16

    def card(self, y, rows, x=16, w=W_DP - 32, pad=16, top=8, bottom=8, title=None):
        p = self.p
        h = top + sum(self.row_h(r) for r in rows) + bottom
        self.rect(x, y, x + w, y + h, 20, p["card"], p["border"])
        cy = y + top
        for r in rows:
            if r["k"] == "div":
                self.d.line([px(x + pad), px(cy + 10), px(x + w - pad), px(cy + 10)],
                            fill=p["border"], width=max(1, int(S)))
                text(self.d, (px(x + pad), px(cy + 14)), r["label"], font(10.5, True),
                     p["faint"], bold=True)
                cy += self.row_h(r)
                continue
            cy = self.draw_row(r, x, w, pad, cy)
        return y + h + 14

    def row_h(self, r):
        k = r["k"]
        if k == "nav":
            return 56 if r.get("sub") else 47
        if k == "switch":
            return 56 if r.get("sub") else 47
        if k == "value":
            return 40
        if k == "note":
            return 30
        if k == "div":
            return 30
        if k == "chips":
            return 62
        return 40

    def draw_row(self, r, x, w, pad, cy):
        p = self.p
        d = self.d
        k = r["k"]
        lx = x + pad
        rx = x + w - pad
        if k == "nav":
            if r.get("sub"):
                text(d, (px(lx), px(cy + 19)), r["label"], font(15), p["text"], anchor="lm")
                text(d, (px(lx), px(cy + 38)), r["sub"], font(11.5), p["muted"], anchor="lm")
            else:
                text(d, (px(lx), px(cy + 23.5)), r["label"], font(15), p["text"], anchor="lm")
            if r.get("value"):
                text(d, (px(rx - 12), px(cy + (23.5 if not r.get("sub") else 27))),
                     r["value"], font(12), p["muted"], anchor="rm")
            text(d, (px(rx), px(cy + (23.5 if not r.get("sub") else 27))), "›",
                 font(17), p["faint"], anchor="rm")
            return cy + self.row_h(r)
        if k == "switch":
            if r.get("sub"):
                text(d, (px(lx), px(cy + 18)), r["label"], font(14.5), p["text"], anchor="lm")
                text(d, (px(lx), px(cy + 37)), r["sub"], font(11), p["muted"], anchor="lm")
            else:
                text(d, (px(lx), px(cy + 23.5)), r["label"], font(14.5), p["text"], anchor="lm")
            self.switch(rx - 42, cy + (16 if r.get("sub") else 11.5), r["on"])
            return cy + self.row_h(r)
        if k == "value":
            text(d, (px(lx), px(cy + 20)), r["label"], font(13.5), p["text"], anchor="lm")
            text(d, (px(rx), px(cy + 20)), r["value"], font(12), p["muted"], anchor="rm")
            return cy + self.row_h(r)
        if k == "note":
            text(d, (px(lx), px(cy + 12)), r["label"], font(11), p["faint"], anchor="lm")
            return cy + self.row_h(r)
        if k == "chips":
            self.chips(lx, cy + 6, r["items"], rx - lx)
            text(d, (px(lx), px(cy + 44)), r["caption"], font(11.5), p["muted"], anchor="lm")
            return cy + self.row_h(r)
        return cy + 40

    def switch(self, x, y, on):
        p = self.p
        d = self.d
        tw, th = 42, 24
        track = p["sage"] if on else "#DCCBB0"
        d.rounded_rectangle([px(x), px(y), px(x + tw), px(y + th)], radius=px(th / 2),
                            fill=track)
        cy = y + th / 2
        tx = x + tw - 12 if on else x + 12
        d.ellipse([px(tx - 9.5), px(cy - 9.5), px(tx + 9.5), px(cy + 9.5)], fill="#FFFFFF")

    def chips(self, x, y, items, max_w):
        p = self.p
        d = self.d
        gap = 7
        cw = (max_w - gap * (len(items) - 1)) / len(items)
        for item in items:
            on = item["on"]
            bg = p["sage_soft"] if on else p["red_soft"]
            ink = p["sage_ink"] if on else p["red_ink"]
            dot = p["sage"] if on else p["red"]
            d.rounded_rectangle([px(x), px(y), px(x + cw), px(y + 30)], radius=px(15),
                                fill=bg, outline=None)
            d.ellipse([px(x + 11), px(y + 11), px(x + 19), px(y + 19)], fill=dot)
            text(d, (px(x + 24), px(y + 16)), item["label"], font(11.5, True), ink,
                 bold=True, anchor="lm")
            x += cw + gap


def panel_now_top():
    p = Panel(DARK)
    p.status_bar()
    text(p.d, (px(18), px(32)), "설정", font(26, True), p.p["text"], bold=True)
    text(p.d, (px(18), px(74)), "제한과 규칙은 업체가 아니라 승운님이 정해요. 콜라가 일하려면",
         font(13.5), p.p["muted"])
    text(p.d, (px(18), px(92)), "이 정도만 켜주세요.", font(13.5), p.p["muted"])
    y = p.status_box(112, [
        ("앱 제어  켜짐", ""), ("알림 읽기  켜짐", ""), ("항상 깨어 있기  켜짐", ""),
        ("업데이트 설치  켜짐", ""), ("서버 두뇌 Groq  연결됨", ""),
        ("서버 두뇌 Gemini  연결됨", ""), ("건의 연결  연결됨", ""),
        ("정확한 알람  켜짐", ""), ("두뇌 모드  auto", ""), ("폰 두뇌  큰 두뇌 준비됨", ""),
    ])
    y += 22
    y = p.caption(y, "권한")
    y = p.pill(y, "앱 제어 켜기")
    y = p.pill(y, "알림 읽기 켜기")
    y += 14
    y = p.caption(y, "두뇌")
    y = p.pill(y, "새 두뇌 준비됨 ✓ (최신)", dim=True)
    y = p.pill(y, "항상 깨어 있기 켜기")
    if y + 50 < 812:
        p.pill(y, "두뇌 모드: 자동 (Groq→Gemini→폰)")
        text(p.d, (px(24), px(y + 56)), "↑ 라벨이 알약 밖으로 넘침 — Button에 ellipsize가 없어서(실제 결함)",
             font(10), "#D8484F")
    return p


def panel_now_rules():
    p = Panel(DARK)
    p.status_bar()
    # 스크롤된 화면: 위쪽 알약 하나가 잘려 보인다
    p.rect(18, -30, W_DP - 18, 8, 18, p.p["pill"], p.p["pill_border"])
    text(p.d, (px(32), px(-11)), "보조 앱", font(15), p.p["text"], anchor="lm")
    y = 40
    y = p.caption(y, "내 규칙")
    note = ("승인 규칙·조건부 자동 실행·기억 보관·모드는 승운님이 정해요. 비밀번호·인증번호·"
            "카드 정보는 직접 입력하시고, 캡차는 콜라가 임의로 풀지 않아요.")
    f_note = font(11.5)
    nl = wrap(p.d, note, f_note, px(W_DP - 44))
    for i, ln in enumerate(nl):
        text(p.d, (px(22), px(y + 2 + i * 16)), ln, f_note, p.p["muted"])
    y += 2 + len(nl) * 16 + 6
    for label in ("결제·예약 확정: 실행 전에 묻기", "전송·발행: 실행 전에 묻기",
                  "삭제: 실행 전에 묻기", "개인정보 공유: 실행 전에 묻기",
                  "조건부 자동 실행 조건 정하기"):
        y = p.pill(y, label)
    for label in ("대화에서 기억 자동 추출: 켜짐 ✓", "아침 브리핑 먼저 챙기기: 켜짐 ✓",
                  "비서끼리 대화 주기 확인 (5분마다): 켜짐 ✓", "후속 제안·빠른 답장 칩: 켜짐 ✓",
                  "자체 점검 건의를 카드로 보여주기: 켜짐 ✓"):
        y = p.pill(y, label, selected=True)
    if y + 50 < 812:
        p.pill(y, "모드 전환: 일반")
    return p


RULES_HEAD = [
    dict(k="nav", label="실행 전에 묻기", sub="결제·예약 · 전송·발행 · 삭제 · 개인정보 4개 모두"),
    dict(k="nav", label="조건부 자동 실행", sub="조건 없음 — 지금은 항상 물어봐요"),
    dict(k="div", label="자동"),
    dict(k="switch", label="대화에서 기억 자동 추출", on=True),
    dict(k="switch", label="아침 브리핑 먼저 챙기기", on=True),
]
RULES_TAIL = [
    dict(k="switch", label="비서끼리 대화 5분마다 확인", on=True),
    dict(k="switch", label="후속 제안 · 빠른 답장 칩", on=True),
    dict(k="switch", label="자체 점검 건의 카드", on=True),
    dict(k="div", label="사진"),
    dict(k="switch", label="성인 사진 수정", sub="내 규칙 · 폰 안에서만 처리", on=True),
    dict(k="switch", label="서버 사진 편집 동의", sub="지금은 폰 안에서만 해요", on=False),
    dict(k="div", label="모드"),
    dict(k="nav", label="모드 전환", value="일반"),
    dict(k="nav", label="사용자 모드 지시", sub="업무·블로그 모드에서 따를 지시 적기"),
    dict(k="note", label="사진과 지시는 휴대폰 밖으로 나가지 않아요."),
]


def panel_new_top():
    p = Panel(CREAM)
    p.status_bar()
    text(p.d, (px(18), px(32)), "설정", font(26, True), p.p["text"], bold=True)
    text(p.d, (px(18), px(74)), "규칙은 승운님이 정해요. 자주 쓰는 것만 앞에 두었어요.",
         font(13.5), p.p["muted"])
    y = 100
    y = p.card(y, [
        dict(k="chips", items=[dict(label="앱 제어", on=True), dict(label="알림 읽기", on=True),
                               dict(label="두뇌", on=True)],
             caption="모두 켜져 있어요 · 눌러서 설정으로 이동"),
        dict(k="nav", label="나머지 상태 7개 보기", sub="업데이트 설치 · 정확한 알람 · 서버 두뇌 · 건의 · 두뇌 모드"),
    ], top=14, bottom=6)
    y = p.section(y, "기능 바로가기")
    y = p.card(y, [
        dict(k="nav", label="음성 · 답변 읽어주기", sub="목소리 고르기 · 말로 답 듣기"),
        dict(k="nav", label="이미지 AI", sub="그림 그리기 · 사진 수정"),
        dict(k="nav", label="사진 수정", sub="직접 칠해서 그 부분만 고치기"),
        dict(k="nav", label="보조 앱", sub="콜라가 쓸 앱 연결"),
    ])
    y = p.section(y, "내 규칙 · 자동화")
    y = p.card(y, RULES_HEAD)
    return p


def panel_new_tail():
    p = Panel(CREAM)
    p.status_bar()
    text(p.d, (px(20), px(22)), "내 규칙 · 자동화 (③에서 이어짐)", font(11.5, True),
         p.p["muted"], bold=True)
    y = 38
    y = p.card(y, RULES_TAIL, top=2)
    y = p.card(y, [
        dict(k="nav", label="고급 · 개발자 설정", sub="두뇌 키 · 로그 · 백업 · 업데이트 16개"),
    ], top=12, bottom=12)

    # 눌렀을 때(펼침)
    d = p.d
    xx = 16
    while xx < W_DP - 20:
        d.line([px(xx), px(y + 12), px(min(xx + 6, W_DP - 16)), px(y + 12)],
               fill=p.p["faint"], width=max(1, int(S)))
        xx += 12
    text(d, (px(30), px(y + 32)), "▾ 눌렀을 때 — 한 카드 안에서만 펼쳐져요", font(11.5, True),
         p.p["red_ink"], bold=True)
    y += 46
    groups = [
        ("두뇌", "새 두뇌 받기(준비됨 ✓) · 두뇌 모드: 자동 · Groq 연결됨 · Gemini 연결됨"),
        ("연결", "건의 연결됨 › 토큰 바꾸기"),
        ("권한", "항상 깨어 있기 켜짐 · 업데이트 설치 허용 켜짐 · 정확한 알람 켜짐"),
        ("진단 · 데이터", "콜라 로그 · 시스템 알림 정리 · 업데이트 확인 · 백업·휴대폰 이전"),
    ]
    f13, f11 = font(10.5, True), font(11)
    measured, h = [], 10
    for name, body in groups:
        lines = wrap(d, body, f11, px(W_DP - 32 - 32 - 14))
        measured.append((name, lines))
        h += 21 + len(lines) * 17 + 4
    h += 6
    p.rect(16, y, W_DP - 16, y + h, 20, p.p["card"], p.p["border"])
    cy = y + 10
    for name, lines in measured:
        text(d, (px(32), px(cy + 7)), name, f13, p.p["faint"], bold=True, anchor="lm")
        cy += 21
        for ln in lines:
            text(d, (px(40), px(cy + 7)), ln, f11, p.p["text"], anchor="lm")
            cy += 17
        cy += 4
    return p


def main():
    margin, gap, header, footer = 24, 20, 46, 78
    total_w = margin * 2 + W_DP * 4 + gap * 3
    total_h = header + H_DP + footer
    canvas = Image.new("RGB", (px(total_w), px(total_h)), "#FBF6EE")
    d = ImageDraw.Draw(canvas)

    titles = [
        ("① 지금 · 상단", "상태 10줄 박스 + 같은 항목이 아래 알약으로 또"),
        ("② 지금 · 내 규칙", "같은 모양 알약이 이어지고, 켜짐은 어두운 붉은 덩어리"),
        ("③ 제안 · 상태 요약 + 기능 + 내 규칙", "핵심 3칩 · 바로가기 4행 · 실행 전 묻기 1행 + 스위치 3"),
        ("④ 제안 · 사진 + 고급 접기", "사진 스위치 2 · 고급은 1줄로 접고 누르면 펼침"),
    ]
    panels = [panel_now_top(), panel_now_rules(), panel_new_top(), panel_new_tail()]
    for i, (p, (t1, t2)) in enumerate(zip(panels, titles)):
        ox = px(margin + i * (W_DP + gap))
        oy = px(header)
        canvas.paste(p.img, (ox, oy))
        d.rectangle([ox, oy, ox + px(W_DP), oy + px(H_DP)], outline="#D8C7AA",
                    width=max(1, int(S)))
        text(d, (ox, px(10)), t1, font(13.5, True), "#3B3128", bold=True)
        text(d, (ox, px(28)), t2, font(10.5), "#8A7A66")

    # ---- 범례·요약
    fy = header + H_DP + 8
    f_sum = font(12.5, True)
    now_txt = "지금: 알약 31개 · 상태 10줄 · 약 2.8화면(2,350dp)"
    text(d, (px(margin), px(fy)), now_txt, f_sum, "#A6483F", bold=True)
    nx = margin + d.textlength(now_txt, font=f_sum) / S + 26
    text(d, (px(nx), px(fy)), "제안: 카드 4개 · 행 18개(접힘) · 약 1.7화면(1,440dp)",
         f_sum, "#4C6B4E", bold=True)
    sw = [("CHAT_BG #F7F0E4", "#F7F0E4"), ("CHAT_SURFACE #FFFDF8", "#FFFDF8"),
          ("CHAT_BORDER #E3D5BE", "#E3D5BE"), ("스위치 ON 세이지 #7C9A7A", "#7C9A7A"),
          ("조치 필요 웜 레드 #C94F4F", "#C94F4F")]
    x = margin
    for label, col in sw:
        d.rectangle([px(x), px(fy + 24), px(x + 12), px(fy + 36)], fill=col,
                    outline="#D8C7AA", width=max(1, int(S)))
        text(d, (px(x + 17), px(fy + 30)), label, font(10.5), "#5C4E3E", anchor="lm")
        x += 17 + d.textlength(label, font=font(10.5)) / S + 14
    text(d, (px(margin), px(fy + 46)),
         "기능은 하나도 지우지 않았어요. 상태 7개는 '나머지 상태 보기'로, 권한·키·로그·백업은 '고급'으로 옮겨 접었습니다.",
         font(11), "#5C4E3E")
    text(d, (px(margin), px(fy + 62)),
         "세이지 = 정상/켜짐, 웜 레드 = 승운님이 조치해야 하는 것. 지금은 켜짐까지 붉어서 화면이 붉게 보입니다.",
         font(11), "#5C4E3E")

    canvas.save(OUT)
    print("saved", OUT, canvas.size)


if __name__ == "__main__":
    main()
