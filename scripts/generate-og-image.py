#!/usr/bin/env python3
"""
Generate the 1200x630 Open Graph / Twitter link-preview card for Sanka invite & landing pages.

Writes:
  backend/internal/web/static/og-image.png (1200x630 opaque PNG, <300 KB for WhatsApp/Messenger/iMessage)
"""

from __future__ import annotations

import base64
import io
import pathlib
import sys
from PIL import Image, ImageFilter
from playwright.sync_api import sync_playwright

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
WEB_STATIC = REPO_ROOT / "backend" / "internal" / "web" / "static"
SHOTS_DIR = REPO_ROOT / "assets" / "screenshots"
FONT_PATH = WEB_STATIC / "outfit_variable.ttf"
MAP_SVG_PATH = WEB_STATIC / "map.svg"
MARK_SVG_PATH = WEB_STATIC / "sanka-mark.svg"
OUT_PATH = WEB_STATIC / "og-image.png"


def data_uri(path: pathlib.Path, mime: str) -> str:
    b64 = base64.b64encode(path.read_bytes()).decode("ascii")
    return f"data:{mime};base64,{b64}"


def crisp_shot_uri(path: pathlib.Path, target_w: int) -> str:
    with Image.open(path) as im:
        rgb = im.convert("RGB")
        w, h = rgb.size
        if w > target_w:
            rgb = rgb.resize((target_w, round(h * target_w / w)), Image.Resampling.LANCZOS)
            rgb = rgb.filter(ImageFilter.UnsharpMask(radius=0.6, percent=50, threshold=2))
        buf = io.BytesIO()
        rgb.save(buf, format="PNG")
        return "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode("ascii")


def build_html() -> str:
    font_uri = data_uri(FONT_PATH, "font/ttf")
    map_uri = data_uri(MAP_SVG_PATH, "image/svg+xml")
    mark_uri = data_uri(MARK_SVG_PATH, "image/svg+xml")
    ios_uri = crisp_shot_uri(SHOTS_DIR / "ios.png", 440)
    android_uri = crisp_shot_uri(SHOTS_DIR / "android.png", 420)

    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<style>
  @font-face {{
    font-family: Outfit;
    src: url("{font_uri}") format("truetype");
    font-weight: 100 900;
  }}
  * {{ box-sizing: border-box; margin: 0; padding: 0; }}
  html, body {{
    width: 1200px;
    height: 630px;
    overflow: hidden;
    background: #091220;
    color: #f1f6ff;
    font-family: Outfit, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
    -webkit-font-smoothing: antialiased;
  }}
  .canvas {{
    position: relative;
    width: 1200px;
    height: 630px;
    display: grid;
    grid-template-columns: 1.05fr 0.95fr;
    align-items: center;
    padding: 46px 56px 46px 64px;
    gap: 32px;
  }}
  .map-bg {{
    position: absolute;
    inset: 0;
    background: url("{map_uri}") center / cover no-repeat;
    filter: invert(1) hue-rotate(188deg) brightness(1.14) saturate(.82);
    opacity: .85;
  }}
  .wash {{
    position: absolute;
    inset: 0;
    background:
      linear-gradient(108deg, rgb(9 18 32 / 94%) 0%, rgb(9 18 32 / 84%) 46%, rgb(15 30 58 / 60%) 100%),
      radial-gradient(520px circle at 10% 10%, rgb(59 130 246 / 24%), transparent 70%),
      radial-gradient(460px circle at 82% 28%, rgb(241 64 60 / 22%), transparent 68%),
      radial-gradient(440px circle at 76% 90%, rgb(45 212 191 / 20%), transparent 70%);
  }}
  .copy {{
    position: relative;
    z-index: 2;
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 20px;
  }}
  .brand {{
    display: inline-flex;
    align-items: center;
    gap: 14px;
    font-size: 34px;
    font-weight: 760;
    letter-spacing: -.035em;
  }}
  .brand img {{
    width: 54px;
    height: 54px;
    filter: drop-shadow(0 8px 16px rgb(37 99 235 / 34%));
  }}
  .eyebrow {{
    display: inline-flex;
    align-items: center;
    gap: 10px;
    padding: 8px 16px;
    border-radius: 999px;
    background: rgb(20 36 58 / 86%);
    border: 1px solid rgb(196 225 255 / 20%);
    font-size: 16px;
    font-weight: 600;
    color: #dbeafe;
  }}
  .dot {{
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: #34d399;
    box-shadow: 0 0 0 4px rgb(52 211 153 / 22%);
  }}
  h1 {{
    font-size: 56px;
    font-weight: 760;
    line-height: 1.06;
    letter-spacing: -.038em;
    max-width: 12.5ch;
  }}
  .accent {{
    background: linear-gradient(125deg, #60a5fa 0%, #2dd4bf 58%, #ff7b72 100%);
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
  }}
  .sub {{
    font-size: 21px;
    line-height: 1.48;
    color: #a9bdd6;
    max-width: 34ch;
  }}
  .pills {{
    display: flex;
    gap: 12px;
    margin-top: 4px;
  }}
  .pill {{
    padding: 8px 15px;
    border-radius: 10px;
    background: rgb(17 31 51 / 88%);
    border: 1px solid rgb(196 225 255 / 16%);
    font-size: 15px;
    font-weight: 600;
    color: #e2edff;
  }}
  .stage {{
    position: relative;
    z-index: 2;
    display: flex;
    align-items: flex-start;
    justify-content: center;
    gap: 20px;
    height: 540px;
  }}
  .phone {{
    border-radius: 34px;
    padding: 3px;
    background: linear-gradient(145deg, #747c88 0%, #2a303a 28%, #161a21 55%, #555d6a 85%, #6d7582 100%);
    box-shadow:
      inset 0 1px 1.5px rgb(255 255 255 / 45%),
      0 0 0 1px rgb(196 225 255 / 18%),
      0 28px 54px -10px rgb(0 4 14 / 82%);
  }}
  .phone-ios {{
    width: 236px;
    transform: translateY(-6px);
  }}
  .phone-android {{
    width: 226px;
    border-radius: 26px;
    transform: translateY(24px);
  }}
  .bezel {{
    background: #0b0c10;
    padding: 6px;
    border-radius: 31px;
  }}
  .phone-android .bezel {{
    border-radius: 23px;
  }}
  .screen {{
    position: relative;
    overflow: hidden;
    border-radius: 25px;
    background: #fff;
  }}
  .phone-android .screen {{
    border-radius: 17px;
  }}
  .screen img {{
    display: block;
    width: 100%;
    height: auto;
  }}
  .island {{
    position: absolute;
    top: 1.55%;
    left: 50%;
    transform: translateX(-50%);
    width: 27.5%;
    height: 2.85%;
    border-radius: 999px;
    background: #07080b;
  }}
  .punch {{
    position: absolute;
    top: 1.45%;
    left: 50%;
    transform: translateX(-50%);
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: #07080b;
  }}
</style>
</head>
<body>
  <div class="canvas">
    <div class="map-bg"></div>
    <div class="wash"></div>
    <div class="copy">
      <div class="brand"><img src="{mark_uri}" alt="" />Sanka</div>
      <div class="eyebrow"><span class="dot"></span>Private location sharing &middot; iOS &amp; Android</div>
      <h1>Know where your circle is, <span class="accent">privately.</span></h1>
      <p class="sub">Live maps, journey replay, smart Bubbles, and group chat&mdash;with zero-trust privacy.</p>
      <div class="pills">
        <span class="pill">Consent-based groups</span>
        <span class="pill">Ghost Mode</span>
        <span class="pill">Zero-trust</span>
      </div>
    </div>
    <div class="stage">
      <div class="phone phone-ios">
        <div class="bezel">
          <div class="screen">
            <img src="{ios_uri}" alt="" />
            <div class="island"></div>
          </div>
        </div>
      </div>
      <div class="phone phone-android">
        <div class="bezel">
          <div class="screen">
            <img src="{android_uri}" alt="" />
            <div class="punch"></div>
          </div>
        </div>
      </div>
    </div>
  </div>
</body>
</html>"""


def main() -> int:
    html = build_html()
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        page = browser.new_page(viewport={"width": 1200, "height": 630}, device_scale_factor=1)
        page.set_content(html, wait_until="load")
        page.evaluate("() => document.fonts.ready")
        raw_png = page.screenshot(type="png")
        browser.close()

    with Image.open(io.BytesIO(raw_png)) as im:
        rgb = im.convert("RGB")
        # Save as crisp quantized PNG if full RGB exceeds 280 KB so WhatsApp/Messenger crawlers fetch reliably.
        buf = io.BytesIO()
        rgb.save(buf, format="PNG", optimize=True)
        if len(buf.getvalue()) > 280 * 1024:
            pal = rgb.quantize(colors=256, method=Image.Quantize.FASTOCTREE, dither=Image.Dither.FLOYDSTEINBERG)
            buf = io.BytesIO()
            pal.save(buf, format="PNG", optimize=True)
        OUT_PATH.write_bytes(buf.getvalue())
        kb = OUT_PATH.stat().st_size / 1024
        print(f"wrote {OUT_PATH.relative_to(REPO_ROOT)} ({rgb.size[0]}x{rgb.size[1]}, {kb:.1f} KB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
