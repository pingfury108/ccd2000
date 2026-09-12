#!/usr/bin/env python3
"""生成各机型 512x512(8x8 平铺, 64^3)3D LUT PNG + profiles/index.json。

布局与 app 内 Shaders.sampleLut() 严格一致:
  tile = (b % 8, b / 8), 块内像素 x = r(0..63 -> 0..1), 行 y = g(向下增大)

用法:
  uv run --with numpy --with pillow tools/generate_luts.py
  PACK_VERSION=12 uv run --with numpy --with pillow tools/generate_luts.py  # CI 用
"""
import hashlib
import json
import os

import numpy as np
from PIL import Image

ROOT = os.path.join(os.path.dirname(__file__), "..")
PROFILES_DIR = os.path.join(ROOT, "profiles")
INDEX_PATH = os.path.join(PROFILES_DIR, "index.json")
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


# 机型 id -> 色彩变换
TRANSFORMS = {}


def register(profile_id):
    def deco(fn):
        TRANSFORMS[profile_id] = fn
        return fn
    return deco


@register("sony_dsc_t20")
def sony_t20(rgb):
    # 高饱和、暖调、微抬黑位、高光偏暖
    rgb = wb(rgb, (1.07, 1.00, 0.92))
    rgb = contrast(rgb, 1.18)
    rgb = saturation(rgb, 1.30)
    rgb = lift_blacks(rgb, 0.02)
    rgb = tint_highlights(rgb, (0.05, 0.01, -0.04), 1.0)
    return rgb


@register("canon_ixus_70")
def canon_ixus70(rgb):
    # 柔和、轻微褪色(抬黑)、中性偏暖
    rgb = wb(rgb, (1.03, 1.00, 0.97))
    rgb = contrast(rgb, 1.05)
    rgb = saturation(rgb, 1.08)
    rgb = lift_blacks(rgb, 0.045)
    rgb = tint_highlights(rgb, (0.03, 0.01, -0.02), 1.0)
    return rgb


@register("fuji_finepix_f40fd")
def fuji_f40fd(rgb):
    # 冷调阴影、绿色通透、对比干脆
    rgb = wb(rgb, (0.96, 1.03, 0.98))
    rgb = contrast(rgb, 1.12)
    rgb = saturation(rgb, 1.16)
    rgb = tint_shadows(rgb, (-0.02, 0.01, 0.04), 1.0)
    rgb = tint_highlights(rgb, (0.0, 0.03, 0.0), 1.0)
    return rgb


def build_lut(transform) -> Image.Image:
    rr, gg, bb = base_grid()
    rgb_in = np.stack([rr, gg, bb], axis=-1)  # [r, g, b, 3]
    out = transform(rgb_in)
    out8 = (out * 255.0 + 0.5).astype(np.uint8)

    img = np.zeros((N * TILES, N * TILES, 3), dtype=np.uint8)
    for b in range(N):
        tx, ty = b % TILES, b // TILES
        # 块内: x = r, y(行) = g
        block = out8[:, :, b, :]  # [r, g, 3] -> 转置为 [g(行), r(列), 3]
        img[ty * N:(ty + 1) * N, tx * N:(tx + 1) * N, :] = np.transpose(block, (1, 0, 2))
    return Image.fromarray(img, "RGB")


def sha256_of(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


def main():
    entries = []
    for name in sorted(os.listdir(PROFILES_DIR)):
        pdir = os.path.join(PROFILES_DIR, name)
        profile_path = os.path.join(pdir, "profile.json")
        if not os.path.isdir(pdir) or not os.path.exists(profile_path):
            continue
        with open(profile_path) as f:
            profile = json.load(f)
        pid = profile["id"]
        assert pid == name, f"profile id 与目录名不一致: {pid} != {name}"
        transform = TRANSFORMS.get(pid)
        assert transform, f"未注册色彩变换: {pid}"

        lut_path = os.path.join(pdir, "lut.png")
        build_lut(transform).save(lut_path)
        print(f"written: {lut_path}")

        entries.append({
            "id": pid,
            "profile": f"{pid}/profile.json",
            "profileSha256": sha256_of(profile_path),
            "lut": f"{pid}/lut.png",
            "lutSha256": sha256_of(lut_path),
        })

    # packVersion: CI 通过环境变量递增;本地运行保留原值
    pack_version = os.environ.get("PACK_VERSION")
    if pack_version is None and os.path.exists(INDEX_PATH):
        with open(INDEX_PATH) as f:
            pack_version = str(json.load(f).get("packVersion", 1))
    pack_version = int(pack_version or 1)

    index = {"schemaVersion": 1, "packVersion": pack_version, "profiles": entries}
    with open(INDEX_PATH, "w") as f:
        json.dump(index, f, indent=2, ensure_ascii=False)
        f.write("\n")
    print(f"written: {INDEX_PATH} (packVersion={pack_version}, {len(entries)} profiles)")


if __name__ == "__main__":
    main()
