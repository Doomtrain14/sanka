#!/usr/bin/env python3
"""
Prepare real iOS and Android screenshots for the embedded Sanka landing page.

Reads:
  assets/screenshots/ios.{png,webp,jpg,jpeg}
  assets/screenshots/android.{png,webp,jpg,jpeg}

Writes crisp, HiDPI-ready, size-optimized WebP assets to:
  backend/internal/web/static/screen-ios.webp
  backend/internal/web/static/screen-android.webp
"""

from __future__ import annotations

import pathlib
import sys
from PIL import Image

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "assets" / "screenshots"
OUT_DIR = REPO_ROOT / "backend" / "internal" / "web" / "static"
MAX_WIDTH = 780
WEBP_QUALITY = 88
EXTENSIONS = (".png", ".webp", ".jpg", ".jpeg")


def find_source(stem: str) -> pathlib.Path:
    for ext in EXTENSIONS:
        candidate = SRC_DIR / f"{stem}{ext}"
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        f"Missing {stem} screenshot in {SRC_DIR} (expected one of: {', '.join(stem + e for e in EXTENSIONS)})"
    )


def process(stem: str, out_name: str) -> None:
    src = find_source(stem)
    with Image.open(src) as img:
        img = img.convert("RGB")
        w, h = img.size
        if h <= w:
            raise ValueError(f"{src.name} must be a portrait screenshot, got {w}x{h}")
        if w > MAX_WIDTH:
            new_h = round(h * (MAX_WIDTH / w))
            img = img.resize((MAX_WIDTH, new_h), Image.Resampling.LANCZOS)
        out_path = OUT_DIR / out_name
        OUT_DIR.mkdir(parents=True, exist_ok=True)
        img.save(out_path, format="WEBP", quality=WEBP_QUALITY, method=6)
        kb = out_path.stat().st_size / 1024
        print(f"wrote {out_path.relative_to(REPO_ROOT)} ({img.size[0]}x{img.size[1]}, {kb:.1f} KB) from {src.name}")


def main() -> int:
    process("ios", "screen-ios.webp")
    process("android", "screen-android.webp")
    return 0


if __name__ == "__main__":
    sys.exit(main())
