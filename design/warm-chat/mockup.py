"""콜라 메인 채팅방 UI 개편안 목업(지금 / 제안·대기 / 제안·작업 중)을 PNG로 그린다.

- 지금: 실제 코드(MainActivity.buildUi)의 다크 톤 + 왼쪽 작은 아바타 헤더.
- 제안: 웜 페이퍼 톤 + **상단 가운데 히어로 캐릭터**(흰 원형 아바타 + 이름·상태 칩).
  · 대기: 캔 캐릭터 / 작업 중: 노트북 켠 캐릭터(상태가 바뀌면 이미지가 바뀐다).
  · 말풍선마다 작은 아바타를 달지 않는다(피클 앱 방식).

디자인 값은 Android dp이고 scale 배율로 픽셀화한다.
실행: python3 work/cola-ui-warm/mockup.py
"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter

FONT = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"
OUT = "/workspace/work/cola-ui-warm/"
S = 2.0               # dp -> px
W_DP, H_DP = 390, 844

DARK = dict(
    mode="dark",
    name="지금 (다크) · 왼쪽 작은 아바타",
    bg="#0F0F12", header_btn="#23252D", card="#1B1C22", border="#343742",
    text="#F4F2EF", muted="#A7ABB6", faint="#7E8390",
    mine_bg="#F5E7C8", mine_text="#262018",
    cola_bg="#23252D", cola_text="#F4F2EF",
    pill_bg="#23252D", pill_text="#A7ABB6",
    accent="#D8484F", accent_text="#FFFFFF",
    input_bg="#1B1C22",
    hero=None,
    avatar="/workspace/work/cola-agent/src/app/src/main/res/drawable/ic_launcher.png",
)
WARM_IDLE = dict(
    mode="warm",
    name="제안 · 대기 (웜 페이퍼)",
    bg="#FBF6EE", header_btn="#F3EBDD", card="#FFFFFF", border="#EFE4D2",
    text="#2B241C", muted="#8C7F6D", faint="#B3A692",
    mine_bg="#FCE3C4", mine_text="#3B2E1F",
    cola_bg="#FFFFFF", cola_text="#2B241C",
    pill_bg="#F1E8D8", pill_text="#8C7F6D",
    accent="#D9564A", accent_text="#FFFFFF",
    input_bg="#FFFFFF",
    hero="/workspace/work/cola-ui-warm/assets/ic_cola_hero_idle.png",
    status="",                      # 대기: 부제목 없음 — 이름만
    avatar="/workspace/work/cola-ui-warm/assets/ic_cola_hero_idle.png",
)
WARM_WORK = dict(WARM_IDLE, name="제안 · 작업 중 (웜 페이퍼 · 노트북)",
                 hero="/workspace/work/cola-ui-warm/assets/ic_cola_hero_working.png",
                 status="생각 중…")


def px(v):
    return int(round(v * S))


def font(dp_size, bold=False):
    return ImageFont.truetype(FONT, px(dp_size))


def text(d, xy, s, f, color, bold=False, anchor="la"):
    if bold:
        d.text(xy, s, font=f, fill=color, anchor=anchor,
               stroke_width=max(1, int(S * 0.45)), stroke_fill=color)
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


def circle_avatar(path, size_px):
    im = Image.open(path).convert("RGB").resize((size_px, size_px), Image.LANCZOS)
    mask = Image.new("L", (size_px, size_px), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size_px - 1, size_px - 1], fill=255)
    return im, mask


def soft_shadow(img, box, radius, spread=px(6), alpha=52):
    """box(px) 아래에 부드러운 그림자 한 겹. PNG 합성용."""
    l, t, r, b = box
    lay = Image.new("L", img.size, 0)
    ImageDraw.Draw(lay).ellipse([l - spread, t - spread // 3, r + spread, b + spread],
                                fill=alpha)
    lay = lay.filter(ImageFilter.GaussianBlur(spread))
    shade = Image.new("RGB", img.size, "#6B5A42")
    img.paste(shade, (0, 0), lay)


def draw_phone(p):
    img = Image.new("RGB", (px(W_DP), px(H_DP)), p["bg"])
    d = ImageDraw.Draw(img)
    warm = p["mode"] == "warm"

    # --- 상태바
    text(d, (px(20), px(8)), "12:14", font(11, True), p["text"], bold=True)
    for i in range(3):
        d.rounded_rectangle([px(340 + i * 9), px(10), px(346 + i * 9), px(18)],
                            radius=px(1.5), fill=p["text"])
    d.rounded_rectangle([px(368), px(10), px(380), px(18)], radius=px(2),
                        outline=p["text"], width=max(1, int(S)))

    if warm:
        # ===== 웜 페이퍼: 상단 가운데 히어로 캐릭터 =====
        hero_d = 78                                     # 원형 아바타 지름
        hcx, hcy = W_DP / 2, 34 + hero_d / 2            # 중심
        box = [px(hcx - hero_d / 2), px(hcy - hero_d / 2),
               px(hcx + hero_d / 2), px(hcy + hero_d / 2)]
        soft_shadow(img, box, hero_d / 2)
        d.ellipse(box, fill=p["card"], outline=p["border"], width=max(1, int(S)))
        av, av_mask = circle_avatar(p["hero"], px(hero_d) - px(1.2))
        img.paste(av, (box[0] + px(0.6), box[1] + px(0.6)), av_mask)

        # 이름·상태 칩 — 대기는 이름만(높이 36dp), 작업 중에만 "생각 중…"이 붙어 50dp
        fn, fs = font(17, True), font(12)
        sub = p.get("status", "")
        nw = d.textlength("콜라", font=fn)
        sw = d.textlength(sub, font=fs) if sub else 0
        cw = min(max(nw, sw) + px(30), px(280))
        ch = 50 if sub else 36
        ct = hcy + hero_d / 2 - 8                       # 원 아래로 8dp 겹치게
        cbox = [px(hcx - cw / 2 / S * 1), px(ct), px(hcx + cw / 2 / S), px(ct + ch)]
        soft_shadow(img, cbox, 18, spread=px(4), alpha=44)
        d.rounded_rectangle(cbox, radius=px(17), fill=p["card"], outline=p["border"],
                            width=max(1, int(S)))
        if sub:
            text(d, (px(hcx), px(ct) + px(5)), "콜라", fn, p["text"], bold=True, anchor="ma")
            text(d, (px(hcx), px(ct) + px(27)), sub, fs, p["muted"], anchor="ma")
        else:
            text(d, (px(hcx), px(ct) + px(ch / 2)), "콜라", fn, p["text"], bold=True,
                 anchor="mm")

        # 좌: 원형 `=` 메뉴 / 우: 초대 알약
        my = hcy - 19
        d.ellipse([px(12), px(my), px(12 + 38), px(my + 38)], fill=p["header_btn"])
        for i in range(2):
            yy = px(my + 14 + i * 7)
            d.line([px(24), yy, px(38), yy], fill=p["text"], width=max(2, int(S * 1.3)))
        d.rounded_rectangle([px(328), px(hcy - 15), px(378), px(hcy + 15)], radius=px(15),
                            fill=p["card"], outline=p["border"], width=max(1, int(S)))
        text(d, (px(353), px(hcy - 9)), "초대", font(12), p["text"], anchor="ma")
        header_bottom = ct + ch + 8
    else:
        # ===== 지금(다크): 헤더 한 줄, 왼쪽 작은 아바타 =====
        hy = 30
        d.ellipse([px(10), hy + px(6), px(10 + 34), hy + px(6 + 34)], fill=p["header_btn"])
        for i in range(3):
            yy = hy + px(17 + i * 5)
            d.line([px(21), yy, px(33), yy], fill=p["text"], width=max(1, int(S * 1.4)))
        d.ellipse([px(50), hy + px(5), px(50 + 34), hy + px(5 + 34)], fill=p["card"],
                  outline=p["border"], width=max(1, int(S)))
        av, av_mask = circle_avatar(p["avatar"], px(30))
        img.paste(av, (px(52), int(hy + px(7))), av_mask)
        text(d, (px(92), hy + px(7)), "콜라", font(15, True), p["text"], bold=True)
        text(d, (px(92), hy + px(27)), "앱 제어 켜짐", font(11), p["muted"])
        d.rounded_rectangle([px(330), hy + px(9), px(380), hy + px(35)], radius=px(13),
                            fill=p["header_btn"], outline=p["border"], width=max(1, int(S)))
        text(d, (px(355), hy + px(15)), "초대", font(11), p["text"], anchor="ma")
        header_bottom = hy / S + 46

    # --- 우편함 배너
    by = px(header_bottom + 6)
    d.rounded_rectangle([px(12), by, px(378), by + px(34)], radius=px(16),
                        fill=p["card"], outline=p["border"], width=max(1, int(S)))
    d.ellipse([px(22), by + px(13), px(30), by + px(21)], fill=p["accent"])
    text(d, (px(38), by + px(9)), "비서 대화 새 소식 2건 · 눌러서 열기", font(12), p["text"])

    # --- 대화
    y = by + px(46)
    cola_max = px(300)
    mine_max = px(292)

    def sys_pill(s):
        nonlocal y
        f = font(11)
        tw = d.textlength(s, font=f)
        l, r = (W_DP * S - tw) / 2 - px(10), (W_DP * S + tw) / 2 + px(10)
        d.rounded_rectangle([l, y, r, y + px(20)], radius=px(10), fill=p["pill_bg"])
        text(d, ((l + r) / 2, y + px(4)), s, f, p["pill_text"], anchor="ma")
        y += px(26)

    def cola_bubble(s):
        nonlocal y
        f = font(15)
        lines = wrap(d, s, f, cola_max - px(24))
        lh = px(19)
        bh = len(lines) * lh + px(16)
        d.rounded_rectangle([px(10), y, px(10) + cola_max, y + bh], radius=px(18),
                            fill=p["cola_bg"], outline=p["border"], width=max(1, int(S)))
        ty = y + px(8)
        for ln in lines:
            text(d, (px(22), ty), ln, f, p["cola_text"])
            ty += lh
        y += bh + px(8)

    def mine_bubble(s):
        nonlocal y
        f = font(15)
        lines = wrap(d, s, f, mine_max - px(24))
        lh = px(19)
        bh = len(lines) * lh + px(16)
        bx = px(370) - mine_max
        d.rounded_rectangle([bx, y, px(370), y + bh], radius=px(18), fill=p["mine_bg"])
        ty = y + px(8)
        for ln in lines:
            text(d, (bx + px(12), ty), ln, f, p["mine_text"])
            ty += lh
        y += bh + px(8)

    def work_card(title, sub, prog=0.35):
        nonlocal y
        h = px(66)
        d.rounded_rectangle([px(10), y, px(370), y + h], radius=px(16), fill=p["card"],
                            outline=p["border"], width=max(1, int(S)))
        d.rounded_rectangle([px(20), y + px(11), px(20 + 22), y + px(33)], radius=px(7),
                            fill=p["pill_bg"])
        text(d, (px(31), y + px(15)), "#", font(12, True), p["muted"], anchor="ma")
        text(d, (px(50), y + px(10)), title, font(13, True), p["text"], bold=True)
        tw = d.textlength(title, font=font(13, True))
        d.rounded_rectangle([px(50) + tw + px(8), y + px(11), px(50) + tw + px(56),
                             y + px(25)], radius=px(7), fill=p["pill_bg"])
        text(d, (px(50) + tw + px(14), y + px(13)), "진행 중", font(10), p["muted"])
        text(d, (px(50), y + px(31)), sub, font(11), p["muted"])
        d.rounded_rectangle([px(20), y + px(52), px(360), y + px(56)], radius=px(2),
                            fill=p["pill_bg"])
        d.rounded_rectangle([px(20), y + px(52), px(20 + 340 * prog), y + px(56)],
                            radius=px(2), fill=p["accent"])
        y += h + px(8)

    if p["mode"] == "warm" and p["status"].startswith("생각"):
        sys_pill("· 채팅방 개편 · 116 ·")
        cola_bubble("채팅방 상단 가운데로 캐릭터를 옮기고 있어요.")
        mine_bubble("가운데 이미지 크게 넣어줘")
        work_card("#116 채팅방 개편", "48초 · 노트북 켜는 중 · 누르면 펼치기", 0.55)
        cola_bubble("노트북 켠 모습으로 바뀌었어요. 끝나면 다시 웃는 얼굴로 돌아와요.")
    elif p["mode"] == "warm":
        sys_pill("· 새 버전 113 안내 ·")
        cola_bubble("안녕하세요. 무엇을 해드릴까요?")
        mine_bubble("그리고 콜라 채팅방을 피클 너처럼 만들어줘")
        cola_bubble("상단 가운데에 캐릭터가 크게 서고, 아래에 이름과 상태가 뜨게 만들게요.")
        mine_bubble("가운데 이미지 크게 넣어줘")
        cola_bubble("말풍선마다 작은 프로필은 빼고 깔끔하게 정리했어요.")
    else:
        sys_pill("· 새 버전 113 안내 ·")
        cola_bubble("안녕하세요. 무엇을 해드릴까요?")
        mine_bubble("그리고 콜라 채팅방을 피클 너처럼 만들어줘")
        cola_bubble("지금 채팅방 코드 확인해서 Muse랑 같이 설계할게요.")
        work_card("#114 이미지 보정", "12초 · 폰 두뇌 · 누르면 펼치기", 0.35)
        mine_bubble("프로필 이미지 계통도 그렇고")
        cola_bubble("베이지·크림 톤으로 말풍선이랑 프로필을 맞출게요. 114 끝나고 115에서 올라가요.")

    # --- 입력줄
    iy = px(H_DP - 44 - 56)
    d.rounded_rectangle([px(8), iy, px(382), iy + px(48)], radius=px(24), fill=p["input_bg"],
                        outline=p["border"], width=max(1, int(S)))
    text(d, (px(28), iy + px(9)), "+", font(20), p["text"], anchor="ma")
    text(d, (px(48), iy + px(14)), "콜라에게 말하기", font(15), p["faint"])
    d.rounded_rectangle([px(300), iy + px(12), px(304), iy + px(26)], radius=px(2), fill=p["faint"])
    d.arc([px(296), iy + px(8), px(308), iy + px(22)], 180, 360, fill=p["faint"],
          width=max(1, int(S * 1.4)))
    d.ellipse([px(326), iy + px(2), px(326 + 44), iy + px(46)], fill=p["accent"])
    d.line([px(348), iy + px(30), px(348), iy + px(16)], fill=p["accent_text"],
           width=max(2, int(S * 1.8)))
    d.polygon([(px(342), iy + px(21)), (px(348), iy + px(14)), (px(354), iy + px(21))],
              fill=p["accent_text"])

    # --- 하단 탭
    ny = px(H_DP - 40)
    labels = [("채팅", True), ("미니앱", False), ("학습", False), ("설정", False)]
    for i, (lb, active) in enumerate(labels):
        cxx = px(W_DP) * (i + 0.5) / 4
        col = p["text"] if active else p["faint"]
        if i == 0:   # 말풍선
            d.rounded_rectangle([cxx - px(8), ny + px(2), cxx + px(8), ny + px(13)],
                                radius=px(5), outline=col, width=max(1, int(S)))
            d.polygon([(cxx - px(3), ny + px(12)), (cxx - px(6), ny + px(17)),
                       (cxx + px(1), ny + px(12))], fill=col)
        elif i == 1:  # 더하기
            d.line([cxx, ny + px(2), cxx, ny + px(14)], fill=col, width=max(1, int(S)))
            d.line([cxx - px(6), ny + px(8), cxx + px(6), ny + px(8)], fill=col,
                   width=max(1, int(S)))
        elif i == 2:  # 나침반
            d.ellipse([cxx - px(7), ny + px(1), cxx + px(7), ny + px(15)], outline=col,
                      width=max(1, int(S)))
            d.polygon([(cxx + px(4), ny + px(4)), (cxx - px(1), ny + px(8)),
                       (cxx - px(4), ny + px(12)), (cxx + px(1), ny + px(8))], fill=col)
        else:         # 톱니
            import math
            d.ellipse([cxx - px(5), ny + px(3), cxx + px(5), ny + px(13)], outline=col,
                      width=max(1, int(S)))
            for k in range(8):
                ang = k * math.pi / 4
                x1, y1 = cxx + 5 * S * math.cos(ang), ny + 8 * S + 5 * S * math.sin(ang)
                x2, y2 = cxx + 8 * S * math.cos(ang), ny + 8 * S + 8 * S * math.sin(ang)
                d.line([x1, y1, x2, y2], fill=col, width=max(1, int(S)))
        text(d, (cxx, ny + px(18)), lb, font(9), col, anchor="ma")
    return img


def hero_strip(canvas, d, y):
    """확정 캐릭터 3종을 작은 원판으로 나열(대기·작업 중·깜빡임)."""
    gap = px(26)
    labels = [("대기", "idle"), ("작업 중", "working"), ("깜빡임(2.4초)", "blink")]
    size = px(84)
    x = float(gap)
    for lb, key in labels:
        im = Image.open(OUT + "assets/ic_cola_hero_%s.png" % key).convert("RGB")
        im = im.resize((size, size), Image.LANCZOS)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
        d.ellipse([x, y, x + size, y + size], fill="#FFFFFF", outline="#EFE4D2",
                  width=max(1, int(S)))
        canvas.paste(im, (int(x), int(y)), mask)
        f = font(12, True)
        text(d, (x + size + px(12), y + px(28)), lb, f, "#2B241C", bold=True)
        text(d, (x + size + px(12), y + px(46)), "ic_cola_hero_%s.png" % key, font(10), "#8C7F6D")
        x += size + px(12) + max(d.textlength(lb, font=f), d.textlength("ic_cola_hero_%s.png" % key, font=font(10))) + px(30)


def main():
    panels = [draw_phone(DARK), draw_phone(WARM_IDLE), draw_phone(WARM_WORK)]
    pals = [DARK, WARM_IDLE, WARM_WORK]
    gap, top, cap = px(26), px(46), px(26)
    Wc = panels[0].width * len(panels) + gap * (len(panels) + 1)
    Hc = top + panels[0].height + px(46) + px(134)
    canvas = Image.new("RGB", (Wc, Hc), "#F2EFE9")
    d = ImageDraw.Draw(canvas)
    for i, (ph, pal) in enumerate(zip(panels, pals)):
        x = gap + i * (ph.width + gap)
        text(d, (x + ph.width / 2, px(14)), pal["name"], font(13, True), "#2B241C",
             bold=True, anchor="ma")
        canvas.paste(ph, (x, top))
        d.rounded_rectangle([x, top, x + ph.width - 1, top + ph.height - 1], radius=px(18),
                            outline="#D8CEBE", width=px(2))
    text(d, (Wc / 2, top + panels[0].height + px(6)),
         "※ 대기 상태 칩은 부제목을 없애고 이름(콜라)만 표시합니다 — '앱 제어 켜짐' 같은 부가 상태 문구는 뜨지 않고, '생각 중…'은 작업 중일 때만 붙어요.",
         font(11), "#8C7F6D", anchor="ma")
    text(d, (Wc / 2, top + panels[0].height + px(22)),
         "※ 왼쪽 '지금' 패널의 '앱 제어 켜짐'은 현재 코드 그대로이고, 오른쪽 두 패널이 제안 화면입니다. 확정 캐릭터 3종 반영 완료 — 규격(512², 흰 배경, 캔 폭 0.385, 캔 바닥 y 0.83, 중심 x 0.5)만 같으면 코드 0줄.",
         font(11), "#8C7F6D", anchor="ma")
    hero_strip(canvas, d, top + panels[0].height + px(46))
    canvas.save(OUT + "mockup_chat_warm.png")
    print("saved", OUT + "mockup_chat_warm.png", canvas.size)


main()
