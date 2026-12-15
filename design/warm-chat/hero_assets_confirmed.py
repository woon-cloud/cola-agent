"""확정된 새 콜라 캐릭터 3종(red band)을 히어로 아바타 규격(512²)으로 정규화한다.

확정 원본(승운님 2026-12-15):
  source/cola_char_red_band_final.png      -> ic_cola_hero_idle.png
  source/cola_char_red_working.png         -> ic_cola_hero_working.png
  source/cola_char_red_working_blink.png   -> ic_cola_hero_blink.png

spec 4-1b 규격 유지 → 앱 코드 0줄 수정:
1) 배경 정돈 — 원본은 종이 질감 크림 배경(≈#EFDDD6)이다. 원판이 흰색(#FFFFFF)이라 그대로
   넣으면 흰 링 안에 크림 원이 비친다. 캐릭터 실루엣(빨강 + 검정 + 무채색 은색/흰 띠)을
   먼저 잡고 그 바깥만 화이트밸런스로 #FFFFFF까지 올린다. 캐릭터 색은 손대지 않는다.
2) 정렬 — 세 장 모두 빨간 캔 폭 = 캔버스 40%(205px), 빨간 캔 바닥 = y 0.84(430px),
   캔 중심 x = 256 에 맞춘다(원본 working은 idle보다 캔이 4.6% 작고 58px 높다).
   최종 파일은 3)의 공통 축소를 거쳐 캔 폭 0.385(197~198px)·캔 바닥 y 0.83(423px)이다.
   → idle↔working↔blink 교차 페이드에서 캐릭터가 커졌다 작아지지 않는다.
3) 안전 여백 — 노트북·접지 그림자까지 중심 반지름 0.94×256px 안에 들어오게 하고,
   한 장이라도 넘으면 **세 장을 같은 배율로** 줄여 캔 크기가 어긋나지 않게 한다.

실행: python3 design/warm-chat/hero_assets_confirmed.py
"""
import os

import numpy as np
from PIL import Image, ImageFilter

BASE = os.path.dirname(os.path.abspath(__file__)) + "/"
SRC = BASE + "source/"      # 확정 원본 3장(1254², 종이 배경 사진)
OUT = BASE                  # ic_cola_hero_*.png 를 이 폴더에 바로 쓴다
SIZE = 512
CAN_W = 0.40
CAN_BOTTOM = 0.84
CIRCLE_SAFE = 0.94
INSET = 6           # 원본 테두리의 잡티(오른쪽 끝 얼룩) 제거

IMAGES = [
    ("cola_char_red_band_final.png", "ic_cola_hero_idle.png"),
    ("cola_char_red_working.png", "ic_cola_hero_working.png"),
    ("cola_char_red_working_blink.png", "ic_cola_hero_blink.png"),
]


def propagate(allowed, seeds):
    """allowed 안에서 seeds와 4-이웃으로 이어진 영역(scipy 없이)."""
    cur = allowed & seeds
    while True:
        nxt = cur.copy()
        nxt[1:, :] |= cur[:-1, :]
        nxt[:-1, :] |= cur[1:, :]
        nxt[:, 1:] |= cur[:, :-1]
        nxt[:, :-1] |= cur[:, 1:]
        nxt &= allowed
        if nxt.sum() == cur.sum():
            return cur
        cur = nxt


def dilate(m, n=1):
    for _ in range(n):
        o = m.copy()
        o[1:, :] |= m[:-1, :]
        o[:-1, :] |= m[1:, :]
        o[:, 1:] |= m[:, :-1]
        o[:, :-1] |= m[:, 1:]
        m = o
    return m


def character_mask(a):
    """캐릭터 실루엣(안쪽 흰 띠·은색 테두리·눈까지 메운다). 종이 배경은 제외."""
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    mx, mn = a.max(axis=2), a.min(axis=2)
    red = (r >= 110) & ((r - g) >= 45) & ((r - b) >= 45)
    neutral = ((mx - mn) <= 13) & (mn >= 140)      # 은색 테·흰 띠·하이라이트
    dark = mn <= 95                                 # 눈·윤곽·진한 접지 그림자
    obj = red | neutral | dark
    obj = dilate(obj, 2)
    border = np.zeros(obj.shape, bool)
    border[:2, :] = border[-2:, :] = True
    border[:, :2] = border[:, -2:] = True
    outside = propagate(~obj, border)
    return obj | (~outside)                         # 실루엣 내부 구멍 메움


def red_mask(a):
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    return (r >= 140) & (g <= 95) & (b <= 95) & ((r - g) >= 70)


def flat_rgb(src_name):
    """배경을 흰색으로 정돈한 원본 해상도 RGB + 기준 수치."""
    im = Image.open(SRC + src_name).convert("RGB")
    im = im.crop((INSET, INSET, im.width - INSET, im.height - INSET))
    a = np.asarray(im).astype(np.float32)
    paper = np.median(np.concatenate([
        a[:16].reshape(-1, 3), a[-16:].reshape(-1, 3),
        a[:, :16].reshape(-1, 3), a[:, -16:].reshape(-1, 3)]), axis=0)
    obj = character_mask(a)
    bg = ~obj
    balanced = np.clip(a * (255.0 / paper), 0, 255)
    w = np.asarray(Image.fromarray((bg * 255).astype(np.uint8))
                   .filter(ImageFilter.GaussianBlur(1.6))).astype(np.float32)[:, :, None] / 255.0
    flat = a * (1 - w) + balanced * w
    flat[bg & (flat.min(axis=2) >= 236)] = 255.0    # 종이 질감 잔여 → 완전 흰색
    red = red_mask(a)
    ys, xs = np.where(red)
    ys2, xs2 = np.where((~bg) & (flat.min(axis=2) < 245))
    return (np.clip(flat, 0, 255).astype(np.uint8), (paper, obj, red,
            (xs.min(), xs.max() + 1, ys.min(), ys.max() + 1),   # red bbox
            (xs2.min(), xs2.max() + 1, ys2.min(), ys2.max() + 1)))  # content bbox


def compose(rgb, refs):
    paper, obj, red, (rx0, rx1, ry0, ry1), (cx0, cx1, cy0, cy1) = refs
    red_w = rx1 - rx0
    scale = (CAN_W * SIZE) / red_w
    crop = Image.fromarray(rgb[cy0:cy1, cx0:cx1])
    nw, nh = max(1, int(round(crop.width * scale))), max(1, int(round(crop.height * scale)))
    crop = crop.resize((nw, nh), Image.LANCZOS)
    px = int(round(SIZE / 2 - ((rx0 + rx1) / 2 - cx0) * scale))
    py = int(round(CAN_BOTTOM * SIZE - (ry1 - cy0) * scale))
    canvas = Image.new("RGB", (SIZE, SIZE), (255, 255, 255))
    canvas.paste(crop, (px, py))
    return canvas


def zoom_out(canvas, k):
    """원판 중심(256,256) 기준 k배 축소 — 세 장이 같은 배율로 같이 작아진다."""
    small = canvas.resize((int(round(SIZE * k)), int(round(SIZE * k))), Image.LANCZOS)
    out = Image.new("RGB", (SIZE, SIZE), (255, 255, 255))
    out.paste(small, ((SIZE - small.width) // 2, (SIZE - small.height) // 2))
    return out


def metrics(canvas):
    arr = np.asarray(canvas).astype(int)
    yy, xx = np.mgrid[0:SIZE, 0:SIZE]
    dist = np.sqrt((xx - SIZE / 2 + 0.5) ** 2 + (yy - SIZE / 2 + 0.5) ** 2)
    ink = arr.min(axis=2) < 200          # 눈에 보이는 내용만(옅은 그림자 제외)
    faint = arr.min(axis=2) < 252
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    red = (r >= 140) & (g <= 95) & (b <= 95) & ((r - g) >= 70)
    ys, xs = np.where(red)
    return dict(
        can_w=int(xs.max() - xs.min() + 1), cx=(xs.min() + xs.max()) / 2,
        bottom=int(ys.max()), r_ink=float(dist[ink].max()),
        r_faint=float(dist[faint].max()),
        bbox=(int(np.where(ink)[1].min()), int(np.where(ink)[1].max()),
              int(np.where(ink)[0].min()), int(np.where(ink)[0].max())),
        beige=int(((r - b >= 18) & (arr.min(axis=2) >= 180) & (~faint)).sum()),
        white_bg=float((arr.min(axis=2) >= 253).mean() * 100))


def main():
    data = [(n, o, *flat_rgb(n)) for n, o in IMAGES]
    limit = CIRCLE_SAFE * SIZE / 2
    first = [compose(rgb, refs) for n, o, rgb, refs in data]
    over = [metrics(c)["r_ink"] for c in first]
    k = min(1.0, min(limit / r for r in over))
    print(f"1차 r_ink={[round(v,1) for v in over]} limit={limit:.1f} → 공통 배율 k={k:.4f}")
    for i, (n, o, rgb, refs) in enumerate(data):
        canvas = first[i] if k > 0.999 else zoom_out(first[i], k)
        canvas.save(OUT + o, optimize=True)
        m = metrics(canvas)
        print(f"{o}: can_w={m['can_w']}({m['can_w']/SIZE*100:.1f}%) cx={m['cx']:.1f} "
              f"bottom={m['bottom']} r_ink={m['r_ink']:.1f} r_faint={m['r_faint']:.1f} "
              f"bbox={m['bbox']} beige={m['beige']} whiteBG={m['white_bg']:.1f}%")


main()
