"""상단 중앙 히어로 아바타용 자산을 만든다(흰 배경 + 원형 크롭 안전 여백).

원본(어두운 남색 배경) → 흰 배경(#FFFFFF)으로 바꾸고, 캐릭터 전체(거품·노트북 포함)가
지름 76dp 원형 ImageView의 안쪽 원 안에 들어오도록 내용만 축소해 다시 앉힌다.

대기 ↔ 작업 전환 때 캐릭터가 커졌다 작아지지 않도록 **빨간 캔의 폭·바닥선을 기준**으로
세 상태를 같은 크기·같은 위치에 맞춘다(교차 페이드에서 튀지 않게).
원본·기존 크림 후보는 그대로 둔다.

실행: python3 work/cola-ui-warm/hero_assets.py
"""
import numpy as np
from PIL import Image, ImageFilter

SRC = "/workspace/work/cola-agent/src/app/src/main/res/drawable/"
OUT = "/workspace/work/cola-ui-warm/assets/"
SIZE = 512
CAN_W = 0.40        # 빨간 캔 폭 / 캔버스 (원형 아바타 안에서 이 비율)
CAN_BOTTOM = 0.84   # 빨간 캔 바닥 y / 캔버스
CIRCLE_SAFE = 0.98  # 내용 전체가 들어갈 원 반지름 / 캔버스 반지름(거품 끝만 살짝 닿게)


def bg_mask(a):
    """원본 어두운 남색 배경만 정확히 잡는다(캐릭터 검붉은 그림자·노트북은 보존)."""
    return (a.max(axis=2) <= 48) & ((a[:, :, 2] - a[:, :, 1]) >= 8)


def red_mask(a):
    """콜라 캔 본체(빨강)만. 거품(하늘색)·노트북(회색)은 안 걸린다."""
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    return (r >= 150) & (g <= 90) & (b <= 90)


def hero(src_name, out_name, white_too=False, inset_frac=0.0):
    """white_too: 아이콘의 흰 코너(둥근 사각 바깥)도 배경으로 본다.
    inset_frac: 내용 bbox를 잴 때 바깥에서 잘라낼 비율(아이콘 둥근 사각 테두리 제거용)."""
    im = Image.open(SRC + src_name).convert("RGB")
    if im.size != (SIZE, SIZE):
        im = im.resize((SIZE, SIZE), Image.LANCZOS)
    a = np.asarray(im).astype(np.float32)
    is_bg = bg_mask(a.astype(np.int16))
    if white_too:
        is_bg = is_bg | (a.min(axis=2) >= 242)
    m = Image.fromarray((is_bg * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.1))
    alpha = (np.asarray(m).astype(np.float32) / 255.0)[:, :, None]
    flat = a * (1 - alpha) + 255.0 * alpha          # 배경을 흰색으로

    content = ~bg_mask(a.astype(np.int16))
    if inset_frac > 0:
        pad = int(SIZE * inset_frac)
        content[:pad, :] = content[-pad:, :] = False
        content[:, :pad] = content[:, -pad:] = False
    ys, xs = np.where(content)
    if len(xs) == 0:
        raise SystemExit("no content in " + src_name)
    cx0, cx1, cy0, cy1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1

    red = red_mask(a)
    ys, xs = np.where(red)
    rx0, rx1, ry1 = xs.min(), xs.max() + 1, ys.max() + 1
    red_w = rx1 - rx0

    scale = (CAN_W * SIZE) / red_w
    # 원형 안전 영역(내접원 반지름 CIRCLE_SAFE × SIZE/2)에 내용 전체가 들어가는지 확인
    need = max((cx1 - cx0), (cy1 - cy0)) * scale * 0.7071
    limit = CIRCLE_SAFE * SIZE / 2
    if need > limit:
        scale *= limit / need

    crop = Image.fromarray(np.clip(flat[cy0:cy1, cx0:cx1], 0, 255).astype(np.uint8))
    nw, nh = max(1, int(round(crop.width * scale))), max(1, int(round(crop.height * scale)))
    crop = crop.resize((nw, nh), Image.LANCZOS)

    # 빨간 캔 중심 x·바닥 y가 모든 상태에서 같은 자리에 오도록 붙인다
    red_cx_in_crop = ((rx0 + rx1) / 2 - cx0) * scale
    red_bottom_in_crop = (ry1 - cy0) * scale
    px = int(round(SIZE / 2 - red_cx_in_crop))
    py = int(round(CAN_BOTTOM * SIZE - red_bottom_in_crop))
    canvas = Image.new("RGB", (SIZE, SIZE), (255, 255, 255))
    canvas.paste(crop, (px, py))

    # 원 밖으로 나간 픽셀이 없는지 검사(내접원 반지름 0.94 기준)
    yy, xx = np.mgrid[0:SIZE, 0:SIZE]
    far = ((xx - SIZE / 2) ** 2 + (yy - SIZE / 2) ** 2) > (0.94 * SIZE / 2) ** 2
    out_px = int((np.asarray(canvas).max(axis=2)[far] < 250).sum())
    canvas.save(OUT + out_name, optimize=True)
    print(f"wrote {out_name} scale={scale:.3f} paste=({px},{py}) size=({nw},{nh}) "
          f"red_w={red_w} edge_px={out_px}")


hero("ic_launcher.png", "ic_cola_hero_idle.png", white_too=True, inset_frac=0.06)
hero("ic_cola_working.png", "ic_cola_hero_working.png")
hero("ic_cola_working_blink.png", "ic_cola_hero_blink.png")
