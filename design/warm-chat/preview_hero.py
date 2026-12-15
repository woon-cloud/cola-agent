"""히어로 아바타 3종 검수 프리뷰.

- 실제 앱과 같은 조건: 78dp 원판(PAPER_CARD #FFFFFF + 1dp #EFE4D2 테) 안에 원형 클립,
  배경 PAPER #FBF6EE. 1dp=3px로 크게, 옆에는 3배 확대 크롭.
- idle↔working 50% 교차 블렌드를 겹쳐 '캐릭터가 튀는지'를 눈으로 확인.
실행: python3 work/cola-ui-warm/preview_hero.py
"""
from PIL import Image, ImageDraw

import os

BASE = os.path.dirname(os.path.abspath(__file__)) + "/"
SIZE = 512
PAPER = "#FBF6EE"
CARD = "#FFFFFF"
BORDER = "#EFE4D2"


def disc(img, px_size, border=True):
    """px_size 크기의 원판에 원형 클립해 넣은 조각."""
    im = img.resize((px_size, px_size), Image.LANCZOS)
    mask = Image.new("L", (px_size * 4, px_size * 4), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, px_size * 4 - 1, px_size * 4 - 1], fill=255)
    mask = mask.resize((px_size, px_size), Image.LANCZOS)
    out = Image.new("RGB", (px_size, px_size), CARD)
    out.paste(im, (0, 0), mask)
    if border:
        d = ImageDraw.Draw(out)
        d.ellipse([0, 0, px_size - 1, px_size - 1], outline=BORDER, width=max(1, px_size // 78))
    return out


def main():
    names = ["ic_cola_hero_idle.png", "ic_cola_hero_working.png", "ic_cola_hero_blink.png"]
    imgs = [Image.open(BASE + n).convert("RGB") for n in names]

    small = 78 * 3          # 78dp를 3px/dp로
    big = 300
    pad = 24
    cols = 4
    W = pad + cols * (big + pad)
    H = pad + 40 + big + pad + 20 + small + pad
    canvas = Image.new("RGB", (W, H), PAPER)
    d = ImageDraw.Draw(canvas)

    # 1열: 세 상태 원판(78dp 기준 확대) + 2열: 512 원본 원형 크롭
    for i, (n, im) in enumerate(zip(names, imgs)):
        x = pad + i * (big + pad)
        d.rounded_rectangle([x, pad, x + big, pad + big], radius=16, fill=CARD, outline=BORDER)
        canvas.paste(disc(im, big), (x, pad))
        d.text((x + 8, pad + big + 6), n.replace("ic_cola_hero_", "").replace(".png", ""), fill="#2B241C")

    # 4열: idle↔working 교차 블렌드(정렬 검사)
    x = pad + 3 * (big + pad)
    blend = Image.blend(imgs[0], imgs[1], 0.5)
    d.rounded_rectangle([x, pad, x + big, pad + big], radius=16, fill=CARD, outline=BORDER)
    canvas.paste(disc(blend, big, border=False), (x, pad))
    d.text((x + 8, pad + big + 6), "idle 50% + working 50%", fill="#2B241C")

    # 아래줄: 실제 크기(78dp×3px) 원판들
    y = pad + big + 44
    for i, im in enumerate(imgs):
        canvas.paste(disc(im, small), (pad + i * (small + pad), y))
    canvas.paste(disc(blend, small, border=False), (pad + 3 * (small + pad), y))
    canvas.save(BASE + "preview_hero.png")
    print("saved", BASE + "preview_hero.png", canvas.size)


main()
