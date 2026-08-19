#!/usr/bin/env python3
"""生成 512x512(8x8 平铺, 64^3)3D LUT PNG。

布局与 app 内 Shaders.sampleLut() 严格一致:
  tile = (b % 8, b / 8), 块内像素 x = r(0..63 -> 0..1), 行 y = g(向下增大)

用法: uv run --with numpy --with pillow tools/generate_luts.py
"""
import os

import numpy as np
from PIL import Image

OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "luts")
N = 64
TILES = 8


def base_grid():
    r = np.linspace(0, 1, N, dtype=np.float32)
    rr, gg, bb = np.meshgrid(r, r, r, indexing="ij")  # [r, g, b]
    return rr, gg, bb


def clip(x):
    return np.clip(x, 0.0, 1.0)


def contrast(rgb, c):
    return clip((rgb - 0.5) * c + 0.5)


def saturation(rgb, s):
    luma = (rgb * np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)).sum(axis=-1, keepdims=True)
    return clip(luma + (rgb - luma) * s)


def wb(rgb, gains):
    return clip(rgb * np.array(gains, dtype=np.float32))


def lift_blacks(rgb, amount):
    return clip(rgb * (1.0 - amount) + amount)


def tint_highlights(rgb, tint, strength):
    luma = (rgb * np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)).sum(axis=-1, keepdims=True)
    mask = clip((luma - 0.7) / 0.3) ** 2
    return clip(rgb + mask * strength * np.array(tint, dtype=np.float32))


def tint_shadows(rgb, tint, strength):
    luma = (rgb * np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)).sum(axis=-1, keepdims=True)
    mask = clip((0.35 - luma) / 0.35) ** 2
    return clip(rgb + mask * strength * np.array(tint, dtype=np.float32))


def identity(rgb):
    return rgb


def sony_t20(rgb):
    # 高饱和、暖调、微抬黑位、高光偏暖
    rgb = wb(rgb, (1.07, 1.00, 0.92))
    rgb = contrast(rgb, 1.18)
    rgb = saturation(rgb, 1.30)
    rgb = lift_blacks(rgb, 0.02)
    rgb = tint_highlights(rgb, (0.05, 0.01, -0.04), 1.0)
    return rgb


def canon_ixus70(rgb):
    # 柔和、轻微褪色(抬黑)、中性偏暖
    rgb = wb(rgb, (1.03, 1.00, 0.97))
    rgb = contrast(rgb, 1.05)
    rgb = saturation(rgb, 1.08)
    rgb = lift_blacks(rgb, 0.045)
    rgb = tint_highlights(rgb, (0.03, 0.01, -0.02), 1.0)
    return rgb


def fuji_f40fd(rgb):
    # 冷调阴影、绿色通透、对比干脆
    rgb = wb(rgb, (0.96, 1.03, 0.98))
    rgb = contrast(rgb, 1.12)
    rgb = saturation(rgb, 1.16)
    rgb = tint_shadows(rgb, (-0.02, 0.01, 0.04), 1.0)
    rgb = tint_highlights(rgb, (0.0, 0.03, 0.0), 1.0)
    return rgb


PROFILES = {
    "identity": identity,
    "sony_dsc_t20": sony_t20,
    "canon_ixus_70": canon_ixus70,
    "fuji_finepix_f40fd": fuji_f40fd,
}


def build_lut(transform) -> Image.Image:
    rr, gg, bb = base_grid()
    rgb_in = np.stack([rr, gg, bb], axis=-1)  # [r, g, b, 3]
    out = transform(rgb_in)
    out8 = (out * 255.0 + 0.5).astype(np.uint8)

    img = np.zeros((N * TILES, N * TILES, 3), dtype=np.uint8)
    for b in range(N):
        tx, ty = b % TILES, b // TILES
        # 块内: x = r, y(行) = g
        block = out8[:, :, b, :]  # [r, g, 3] -> 需转置为 [g(行), r(列), 3]
        img[ty * N:(ty + 1) * N, tx * N:(tx + 1) * N, :] = np.transpose(block, (1, 0, 2))
    return Image.fromarray(img, "RGB")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    for name, fn in PROFILES.items():
        path = os.path.join(OUT_DIR, f"{name}.png")
        build_lut(fn).save(path)
        print(f"written: {path}")


if __name__ == "__main__":
    main()
