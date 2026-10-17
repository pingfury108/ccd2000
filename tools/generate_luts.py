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


# ============================================================
# DazzCCD (com.thw.ccd) 滤镜逆向烘焙
# ============================================================
# 来源: apk-reverse/work/dazz_extract/dazz_presets.json (MainActivity.applyFilterPreset)
# dazz 管线: sharpen -> brightness -> contrast -> saturation -> warmth
#           -> fade -> splitToning -> grain -> vignette
# 映射策略:
#   - 色彩六连(brightness/contrast/saturation/warmth/fade/splitToning)是逐像素纯色彩,
#     按原顺序烘进 LUT; 中间不 clip, 最后统一 clip(与 GLSL 末端 clamp 一致)
#   - sharpen/grain/vignette 是空间相关效果, 不进 LUT, 映射到 profile.json:
#       sharpenAmount  = 1.85 * sharpen   (dazz USM 系数 1.85, ccd2000 为 1.0)
#       noiseIntensity ≈ 0.26 * grain     (峰值对齐: dazz n∈[-1,1]*0.13g
#                                          vs ccd2000 n∈[-0.5,0.5]*intensity)
#       vignette 无对应算子, 暂未映射(TODO: shader 加暗角 pass)


def _smoothstep(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def _luma(rgb):
    return (rgb * np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)).sum(axis=-1, keepdims=True)


def dazz_warmth(rgb, w):
    t = float(np.clip(w, -1.0, 1.0))
    mid = _smoothstep(0.15, 0.85, _luma(rgb))
    cool = np.array([-0.6, 0.0, 0.85], dtype=np.float32)
    warm = np.array([1.0, 0.0, -1.0], dtype=np.float32)
    shift = cool + (warm - cool) * (t * 0.5 + 0.5)
    return rgb + shift * (0.24 * mid) * abs(t)


def dazz_fade(rgb, f):
    f = float(np.clip(f, 0.0, 1.0))
    lift = (1.0 - _luma(rgb)) * f
    return rgb * (1.0 - lift) + 0.12 * lift


def dazz_split_toning(rgb, sh, hi):
    y = _luma(rgb)
    w_s = _smoothstep(0.55, 0.05, y)  # GLSL 反向 edge: 暗部权重
    w_h = _smoothstep(0.55, 0.95, y)
    shadow_cool = np.array([0.0, 0.12, 0.20], dtype=np.float32)
    shadow_warm = np.array([0.20, 0.10, 0.0], dtype=np.float32)
    hi_cool = np.array([0.0, 0.08, 0.18], dtype=np.float32)
    hi_warm = np.array([0.20, 0.10, 0.0], dtype=np.float32)
    shadow_color = shadow_cool + (shadow_warm - shadow_cool) * (sh * 0.5 + 0.5)
    highlight_color = hi_cool + (hi_warm - hi_cool) * (hi * 0.5 + 0.5)
    rgb = rgb + shadow_color * w_s * abs(sh) * 0.38
    rgb = rgb + highlight_color * w_h * abs(hi) * 0.32
    return rgb


def dazz_chain(rgb, brightness, contrast_v, saturation_v, warmth, fade,
               _grain, _vignette, sh_tint, hi_tint, _sharpen):
    rgb = rgb + brightness
    rgb = (rgb - 0.5) * contrast_v + 0.5
    rgb = _luma(rgb) + (rgb - _luma(rgb)) * saturation_v
    rgb = dazz_warmth(rgb, warmth)
    rgb = dazz_fade(rgb, fade)
    rgb = dazz_split_toning(rgb, sh_tint, hi_tint)
    return clip(rgb)


def _register_dazz(profile_id, params):
    @register(profile_id)
    def _fn(rgb, p=params):
        return dazz_chain(rgb, *p)


# 参数顺序: brightness, contrast, saturation, warmth, fade, grain, vignette, shadowsTint, highlightsTint, sharpen
_register_dazz("dazz_fuji_superia_1600", (0.06, 0.84, 0.88, 0.4, 0.18, 0.28, 0.1, 0.1, 0.28, 0.0))
_register_dazz("dazz_polaroid_instant", (-0.03, 1.5, 0.96, 0.18, 0.08, 0.42, 0.18, 0.05, 0.12, 0.0))
_register_dazz("dazz_kodak_portra_400", (0.1, 0.52, 0.75, 0.22, 0.55, 0.2, 0.1, 0.15, 0.1, 0.0))
_register_dazz("dazz_fuji_velvia_50", (-0.01, 1.22, 0.78, -0.72, 0.03, 0.05, 0.06, -0.15, -0.25, 0.15))
_register_dazz("dazz_leica_m6_bw", (0.02, 1.55, 0.0, 0.0, 0.1, 0.35, 0.2, 0.0, 0.0, 0.0))
_register_dazz("dazz_fuji_pro_160ns", (0.12, 0.62, 0.52, 0.58, 0.6, 0.22, 0.18, 0.3, 0.45, 0.0))
_register_dazz("dazz_polaroid_sx70", (0.18, 0.46, 0.4, 0.85, 0.75, 0.18, 0.25, 0.55, 0.7, 0.0))
_register_dazz("dazz_cinestill_800t", (0.14, 1.14, 1.65, 0.2, 0.0, 0.08, 0.05, -0.05, -0.1, 0.6))
_register_dazz("dazz_kodak_gold_200", (-0.06, 0.6, 0.62, -0.1, 0.35, 0.25, 0.2, -0.2, -0.1, 0.0))
_register_dazz("dazz_fuji_superia_400", (0.06, 0.98, 1.3, -0.62, 0.12, 0.18, 0.1, -0.35, -0.15, 0.35))
_register_dazz("dazz_fuji_superia_1600_vhs", (0.04, 0.5, 0.38, -0.22, 0.68, 0.7, 0.4, -0.25, -0.1, 0.0))
_register_dazz("dazz_fuji_pro_400h", (0.28, 0.58, 0.9, 0.35, 0.25, 0.2, 0.1, 0.1, 0.25, 0.0))
_register_dazz("dazz_kodak_ektar_100", (0.06, 0.74, 0.6, 0.7, 0.42, 0.22, 0.22, 0.65, 0.55, 0.0))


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
