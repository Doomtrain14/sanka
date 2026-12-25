#!/usr/bin/env python3
"""
Prepare real iOS and Android screenshots for the embedded Sanka landing page.

Reads hero & showcase source screenshots under assets/screenshots/ and writes
crisp, pre-downscaled 1x and HiDPI 2x WebP assets into backend/internal/web/static/.
"""

from __future__ import annotations

import pathlib
import sys
from PIL import Image, ImageFilter

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "assets" / "screenshots"
OUT_DIR = REPO_ROOT / "backend" / "internal" / "web" / "static"
TARGETS = (
    # (suffix, target_width, sharpen_radius, sharpen_percent, quality)
    ("-1x", 280, 0.55, 55, 96),
    ("", 780, 0.65, 35, 94),
)
SCREENS = (
    # (relative_source_stem, output_prefix)
    ("ios", "screen-ios"),
    ("android", "screen-android"),
    ("ios/02-settings-privacy", "screen-ios-privacy"),
    ("android/01-live-map", "screen-android-map"),
)
EXTENSIONS = (".png", ".webp", ".jpg", ".jpeg")


def find_source(stem: str) -> pathlib.Path:
    for ext in EXTENSIONS:
        candidate = SRC_DIR / f"{stem}{ext}"
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        f"Missing {stem} screenshot in {SRC_DIR} (expected one of: {', '.join(stem + e for e in EXTENSIONS)})"
    )


def process(src_stem: str, out_prefix: str) -> None:
    src = find_source(src_stem)
    with Image.open(src) as orig:
        rgb = orig.convert("RGB")
        w, h = rgb.size
        if h <= w:
            raise ValueError(f"{src.name} must be a portrait screenshot, got {w}x{h}")
        OUT_DIR.mkdir(parents=True, exist_ok=True)
        for suffix, max_w, radius, percent, quality in TARGETS:
            img = rgb
            if w > max_w:
                new_h = round(h * (max_w / w))
                img = rgb.resize((max_w, new_h), Image.Resampling.LANCZOS)
                img = img.filter(ImageFilter.UnsharpMask(radius=radius, percent=percent, threshold=2))
            out_path = OUT_DIR / f"{out_prefix}{suffix}.webp"
            img.save(out_path, format="WEBP", quality=quality, method=6)
            kb = out_path.stat().st_size / 1024
            print(f"wrote {out_path.relative_to(REPO_ROOT)} ({img.size[0]}x{img.size[1]}, {kb:.1f} KB) from {src.relative_to(SRC_DIR)}")


def main() -> int:
    for src_stem, out_prefix in SCREENS:
        process(src_stem, out_prefix)
    return 0


if __name__ == "__main__":
    sys.exit(main())
