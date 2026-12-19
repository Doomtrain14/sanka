#!/usr/bin/env python3
"""
Generate release-ready App Store / TestFlight screenshots and promotional banners for Sanka.

Outputs:
  assets/store/iphone-6.9/01-live-map.png        (1320x2868 RGB PNG - Apple 6.9" Display)
  assets/store/iphone-6.9/02-journey-replay.png  (1320x2868 RGB PNG - Apple 6.9" Display)
  assets/store/iphone-6.9/03-member-stats.png    (1320x2868 RGB PNG - Apple 6.9" Display)
  assets/store/iphone-6.9/04-smart-bubbles.png   (1320x2868 RGB PNG - Apple 6.9" Display)
  assets/store/iphone-6.9/05-privacy-first.png   (1320x2868 RGB PNG - Apple 6.9" Display)
  assets/store/ipad-13/01-ipad-overview.png      (2752x2064 RGB PNG - Apple 13" iPad Display)
  assets/store/banners/sanka-release-banner.png  (1600x900  RGB PNG - 16:9 Release Hero Banner)
  assets/store/banners/sanka-github-banner.png   (1280x640  RGB PNG - 2:1 GitHub / TestFlight Banner)

Uses headless Chrome/Edge + Sanka's Outfit font and vector S-Pin icon so all graphics are
rendered natively at 1:1 pixel resolution, then stripped of alpha channels via Pillow so
App Store Connect accepts them without transparency errors.
"""

from __future__ import annotations

import base64
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
from PIL import Image

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
FONT_PATH = REPO_ROOT / "ios" / "Sanka" / "Resources" / "Fonts" / "outfit_variable.ttf"
VERSION_PATH = REPO_ROOT / "VERSION"
OUT_ROOT = REPO_ROOT / "assets" / "store"


def find_browser() -> str:
    candidates = [
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        "/usr/bin/google-chrome",
        "/usr/bin/chromium",
        "/usr/bin/chromium-browser",
    ]
    for path in candidates:
        if os.path.exists(path):
            return path
    for name in ("chrome", "google-chrome", "chromium", "msedge"):
        found = shutil.which(name)
        if found:
            return found
    raise RuntimeError("Could not find Chrome or Edge binary for headless screenshot rendering.")


def sanka_pin_svg(size: int = 88) -> str:
    return f"""
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="{size}" height="{size}">
      <defs>
        <linearGradient id="sankaCoral_{size}" x1="30%" y1="0%" x2="75%" y2="100%">
          <stop offset="0%" stop-color="#F25C50"/>
          <stop offset="55%" stop-color="#EA4335"/>
          <stop offset="100%" stop-color="#D13426"/>
        </linearGradient>
        <mask id="sPinMask_{size}">
          <rect width="1024" height="1024" fill="#FFFFFF"/>
          <rect x="440" y="266" width="440" height="144" rx="72" fill="#000000"/>
          <rect x="140" y="502" width="438" height="132" rx="66" fill="#000000"/>
        </mask>
      </defs>
      <circle cx="512" cy="520" r="306" fill="none" stroke="#448AFF" stroke-opacity="0.30" stroke-width="16"/>
      <circle cx="512" cy="520" r="218" fill="none" stroke="#EA4335" stroke-opacity="0.22" stroke-width="14"/>
      <circle cx="808" cy="444" r="30" fill="#448AFF" fill-opacity="0.22"/>
      <circle cx="808" cy="444" r="18" fill="#448AFF"/>
      <circle cx="232" cy="652" r="24" fill="#F59E0B" fill-opacity="0.25"/>
      <circle cx="232" cy="652" r="14" fill="#F59E0B"/>
      <ellipse cx="512" cy="922" rx="96" ry="22" fill="#EA4335" fill-opacity="0.22"/>
      <path mask="url(#sPinMask_{size})" d="M512 112 C356.3 112 230 238.3 230 394 C230 582 396 796 496 896 C505 906 519 906 528 896 C628 796 794 582 794 394 C794 238.3 667.7 112 512 112 Z" fill="url(#sankaCoral_{size})"/>
      <circle cx="512" cy="338" r="44" fill="#448AFF"/>
    </svg>
    """


def map_svg(dark: bool = False, variant: str = "live") -> str:
    bg = "#0E1626" if dark else "#EEF3F8"
    water = "#162A45" if dark else "#CFE5F7"
    park = "#132B24" if dark else "#D6EEDB"
    minor = "#1D2A40" if dark else "#FFFFFF"
    major = "#273A57" if dark else "#FDF3D7"
    major_stroke = "#31486B" if dark else "#EBD399"
    label = "#7D93B2" if dark else "#7C8EA3"
    block = "#142034" if dark else "#E3EAF2"

    extra = ""
    if variant == "replay":
        extra = """
        <!-- Dimmed full day path -->
        <path d="M 90 920 C 160 850, 220 790, 285 725 C 340 670, 420 650, 505 585 C 580 530, 625 420, 690 340 C 740 280, 800 265, 860 220"
              fill="none" stroke="rgba(148,163,184,0.38)" stroke-width="18" stroke-linecap="round"/>
        <!-- Highlighted walking segment (emerald dashed) -->
        <path d="M 90 920 C 160 850, 220 790, 285 725"
              fill="none" stroke="#FFFFFF" stroke-width="20" stroke-linecap="round" opacity="0.9"/>
        <path d="M 90 920 C 160 850, 220 790, 285 725"
              fill="none" stroke="#10B981" stroke-width="12" stroke-linecap="round" stroke-dasharray="18 16"/>
        <!-- Highlighted driving segment (indigo solid with glow) -->
        <path d="M 285 725 C 340 670, 420 650, 505 585 C 560 545, 595 475, 635 412"
              fill="none" stroke="#6366F1" stroke-width="34" stroke-linecap="round" opacity="0.22"/>
        <path d="M 285 725 C 340 670, 420 650, 505 585 C 560 545, 595 475, 635 412"
              fill="none" stroke="#FFFFFF" stroke-width="20" stroke-linecap="round"/>
        <path d="M 285 725 C 340 670, 420 650, 505 585 C 560 545, 595 475, 635 412"
              fill="none" stroke="#6366F1" stroke-width="13" stroke-linecap="round"/>
        <!-- Start dot -->
        <circle cx="90" cy="920" r="18" fill="#10B981" stroke="#FFFFFF" stroke-width="6"/>
        <!-- Stop dwell badge -->
        <g transform="translate(285, 725)">
          <circle r="24" fill="#475569" stroke="#FFFFFF" stroke-width="5"/>
          <rect x="-7" y="-8" width="5" height="16" rx="2" fill="#FFFFFF"/>
          <rect x="2" y="-8" width="5" height="16" rx="2" fill="#FFFFFF"/>
        </g>
        <!-- Destination pin -->
        <circle cx="860" cy="220" r="16" fill="#EA4335" stroke="#FFFFFF" stroke-width="5"/>
        """
    elif variant == "bubble":
        extra = """
        <!-- Geofence Bubble Radar -->
        <circle cx="480" cy="490" r="245" fill="rgba(234,67,53,0.12)" stroke="#EA4335" stroke-width="4" stroke-dasharray="14 10"/>
        <circle cx="480" cy="490" r="155" fill="rgba(68,138,255,0.11)" stroke="#448AFF" stroke-width="3" opacity="0.8"/>
        <circle cx="480" cy="490" r="26" fill="#EA4335" stroke="#FFFFFF" stroke-width="6"/>
        <circle cx="480" cy="490" r="9" fill="#FFFFFF"/>
        """

    return f"""
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 960 1400" preserveAspectRatio="xMidYMid slice"
         style="position:absolute;inset:0;width:100%;height:100%;">
      <rect width="960" height="1400" fill="{bg}"/>
      <!-- Parks & green spaces -->
      <path d="M 40 160 L 290 120 L 340 310 L 90 360 Z" fill="{park}" opacity="0.9"/>
      <path d="M 650 560 L 930 510 L 960 760 L 680 790 Z" fill="{park}" opacity="0.9"/>
      <path d="M 60 880 L 280 830 L 330 1080 L 90 1120 Z" fill="{park}" opacity="0.85"/>
      <!-- River / Water -->
      <path d="M -30 470 C 160 440, 290 540, 480 510 C 660 480, 790 380, 990 420 L 990 485 C 790 450, 660 545, 480 575 C 290 605, 160 505, -30 535 Z" fill="{water}"/>
      <!-- Urban blocks -->
      <rect x="370" y="150" width="120" height="90" rx="14" fill="{block}"/>
      <rect x="520" y="180" width="160" height="110" rx="14" fill="{block}"/>
      <rect x="710" y="140" width="140" height="120" rx="14" fill="{block}"/>
      <rect x="130" y="610" width="160" height="130" rx="14" fill="{block}"/>
      <rect x="360" y="640" width="180" height="120" rx="14" fill="{block}"/>
      <rect x="440" y="830" width="200" height="130" rx="14" fill="{block}"/>
      <!-- Minor street grid -->
      <g stroke="{minor}" stroke-width="11" stroke-linecap="round" fill="none" opacity="0.92">
        <path d="M 180 -20 L 110 1420"/>
        <path d="M 350 -20 L 310 1420"/>
        <path d="M 550 -20 L 580 1420"/>
        <path d="M 760 -20 L 820 1420"/>
        <path d="M -20 260 L 980 210"/>
        <path d="M -20 400 L 980 350"/>
        <path d="M -20 690 L 980 650"/>
        <path d="M -20 840 L 980 810"/>
        <path d="M -20 1020 L 980 990"/>
      </g>
      <!-- Major avenues -->
      <g fill="none" stroke-linecap="round">
        <path d="M -20 1050 C 210 920, 400 760, 560 540 C 680 370, 770 190, 910 -20" stroke="{major_stroke}" stroke-width="26"/>
        <path d="M -20 1050 C 210 920, 400 760, 560 540 C 680 370, 770 190, 910 -20" stroke="{major}" stroke-width="18"/>
        <path d="M -20 180 C 260 230, 560 290, 980 270" stroke="{major_stroke}" stroke-width="22"/>
        <path d="M -20 180 C 260 230, 560 290, 980 270" stroke="{major}" stroke-width="15"/>
      </g>
      <!-- Subtle map labels -->
      <g fill="{label}" font-family="Outfit, sans-serif" font-size="22" font-weight="600" letter-spacing="1.2">
        <text x="195" y="295">CENTRAL PARK</text>
        <text x="615" y="665">RIVERSIDE</text>
        <text x="392" y="250" transform="rotate(6 392 250)">NORTH AVE</text>
        <text x="415" y="758" transform="rotate(-48 415 758)">SKYWAY BLVD</text>
      </g>
      {extra}
    </svg>
    """


def avatar_circle(initials: str, bg: str, size: int = 64, font_size: int = 24) -> str:
    return f"""
    <div style="width:{size}px;height:{size}px;border-radius:50%;background:{bg};
                display:flex;align-items:center;justify-content:center;color:#fff;
                font-weight:700;font-size:{font_size}px;letter-spacing:-0.02em;flex-shrink:0;">
      {initials}
    </div>
    """


def activity_svg(kind: str) -> str:
    if kind == "drive":
        return '<svg viewBox="0 0 24 24" width="20" height="20" fill="#FFFFFF"><path d="M5 11l1.5-4.5A2 2 0 0 1 8.4 5h7.2a2 2 0 0 1 1.9 1.5L19 11m-1 5h-1v1a1 1 0 0 1-2 0v-1H9v1a1 1 0 0 1-2 0v-1H6a1 1 0 0 1-1-1v-4h14v4a1 1 0 0 1-1 1zm-10.5-3.5a1.25 1.25 0 1 0 0 2.5 1.25 1.25 0 0 0 0-2.5zm9 0a1.25 1.25 0 1 0 0 2.5 1.25 1.25 0 0 0 0-2.5z"/></svg>'
    return '<svg viewBox="0 0 24 24" width="20" height="20" fill="#FFFFFF"><circle cx="13.5" cy="4.5" r="2"/><path d="M10.5 8.5l2.5-1 2.5 2.5 2.5.5v2l-3.3-.6-1.4-1.4-.8 3.2 2.5 2.8V21h-2v-3.7l-2.3-2.5-1.2 4.7-2-.5 1.8-7.5-1.8 1.5v3H5.5v-4l3.5-3.5z"/></svg>'


def photo_pin(initials: str, bg: str, badge_bg: str, badge_glyph: str, name: str,
              left: int, top: int, speed: str | None = None, scale: float = 1.0) -> str:
    glyph_html = activity_svg(badge_glyph) if badge_glyph in ("walk", "drive") else badge_glyph
    speed_html = ""
    if speed:
        speed_html = f"""
        <div style="position:absolute;top:-14px;right:-26px;background:rgba(15,23,42,0.92);
                    color:#fff;padding:4px 11px;border-radius:999px;font-size:17px;font-weight:700;
                    border:2px solid rgba(255,255,255,0.85);box-shadow:0 6px 14px rgba(0,0,0,0.28);
                    white-space:nowrap;">
          {speed}
        </div>
        """
    return f"""
    <div style="position:absolute;left:{left}px;top:{top}px;transform:translate(-50%,-100%) scale({scale});
                display:flex;flex-direction:column;align-items:center;">
      <div style="position:relative;width:96px;height:96px;border-radius:50%;padding:5px;
                  background:#fff;box-shadow:0 14px 28px rgba(15,23,42,0.28);
                  border:3px solid {badge_bg};display:flex;align-items:center;justify-content:center;">
        {avatar_circle(initials, bg, 82, 30)}
        <div style="position:absolute;right:-6px;bottom:-4px;width:36px;height:36px;border-radius:50%;
                    background:{badge_bg};border:3px solid #fff;display:flex;align-items:center;
                    justify-content:center;color:#fff;font-size:17px;font-weight:800;
                    box-shadow:0 4px 10px rgba(0,0,0,0.25);">
          {glyph_html}
        </div>
        {speed_html}
      </div>
      <div style="width:0;height:0;border-left:12px solid transparent;border-right:12px solid transparent;
                  border-top:16px solid #fff;margin-top:-2px;filter:drop-shadow(0 4px 4px rgba(0,0,0,0.18));"></div>
      <div style="margin-top:4px;background:rgba(15,23,42,0.82);color:#fff;padding:4px 12px;
                  border-radius:999px;font-size:18px;font-weight:600;backdrop-filter:blur(8px);
                  box-shadow:0 4px 10px rgba(0,0,0,0.18);white-space:nowrap;">
        {name}
      </div>
    </div>
    """


def cluster_pin(left: int, top: int) -> str:
    return f"""
    <div style="position:absolute;left:{left}px;top:{top}px;transform:translate(-50%,-100%);
                display:flex;flex-direction:column;align-items:center;">
      <div style="position:relative;display:flex;align-items:center;padding:6px 12px;border-radius:999px;
                  background:rgba(255,255,255,0.96);box-shadow:0 16px 32px rgba(15,23,42,0.26);
                  border:3px solid #10B981;">
        <div style="margin-right:-18px;z-index:2;border:3px solid #fff;border-radius:50%;">
          {avatar_circle("MK", "linear-gradient(135deg,#F97316,#EA580C)", 68, 24)}
        </div>
        <div style="z-index:1;border:3px solid #fff;border-radius:50%;">
          {avatar_circle("JL", "linear-gradient(135deg,#0EA5E9,#2563EB)", 68, 24)}
        </div>
        <div style="margin-left:8px;background:#0F172A;color:#fff;padding:5px 11px;border-radius:999px;
                    font-size:19px;font-weight:800;">+2</div>
      </div>
      <div style="width:0;height:0;border-left:12px solid transparent;border-right:12px solid transparent;
                  border-top:15px solid #fff;margin-top:-2px;"></div>
      <div style="margin-top:4px;background:rgba(15,23,42,0.84);color:#fff;padding:4px 13px;
                  border-radius:999px;font-size:17px;font-weight:600;white-space:nowrap;">
        Together at Greenbelt
      </div>
    </div>
    """


def base_page(width: int, height: int, font_b64: str, body_html: str) -> str:
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<style>
  @font-face {{
    font-family: 'Outfit';
    src: url(data:font/ttf;base64,{font_b64}) format('truetype');
    font-weight: 100 900;
    font-style: normal;
  }}
  * {{
    box-sizing: border-box;
    margin: 0;
    padding: 0;
  }}
  html, body {{
    width: {width}px;
    height: {height}px;
    overflow: hidden;
    font-family: 'Outfit', -apple-system, BlinkMacSystemFont, sans-serif;
    -webkit-font-smoothing: antialiased;
  }}
  .glass {{
    background: rgba(255, 255, 255, 0.86);
    backdrop-filter: blur(22px);
    -webkit-backdrop-filter: blur(22px);
    border: 1.5px solid rgba(255, 255, 255, 0.72);
    box-shadow: 0 14px 36px rgba(15, 23, 42, 0.14);
  }}
  .glass-dark {{
    background: rgba(19, 28, 49, 0.86);
    backdrop-filter: blur(22px);
    -webkit-backdrop-filter: blur(22px);
    border: 1.5px solid rgba(255, 255, 255, 0.12);
    box-shadow: 0 16px 38px rgba(0, 0, 0, 0.36);
  }}
</style>
</head>
<body>
{body_html}
</body>
</html>"""


def iphone_frame(screen_html: str, dark_status: bool = False) -> str:
    status_color = "#F8FAFC" if dark_status else "#0F172A"
    return f"""
    <div style="width:940px;height:1960px;border-radius:118px;padding:24px;
                background:linear-gradient(145deg,#334155 0%,#0F172A 48%,#1E293B 100%);
                box-shadow:0 55px 110px rgba(2,6,23,0.48), 0 0 0 3px rgba(255,255,255,0.16) inset;
                position:relative;">
      <div style="width:100%;height:100%;border-radius:96px;overflow:hidden;position:relative;
                  background:{'#0B1120' if dark_status else '#F8FAFC'};">
        <!-- Dynamic Island + Status Bar -->
        <div style="position:absolute;top:0;left:0;right:0;height:96px;z-index:50;
                    display:flex;align-items:center;justify-content:space-between;padding:18px 54px 0;">
          <div style="font-size:28px;font-weight:700;color:{status_color};">9:41</div>
          <div style="width:228px;height:62px;border-radius:999px;background:#020617;
                      box-shadow:0 2px 8px rgba(0,0,0,0.28);"></div>
          <div style="display:flex;align-items:center;gap:12px;color:{status_color};font-size:24px;font-weight:700;">
            <span>5G</span>
            <div style="width:46px;height:24px;border:2.5px solid {status_color};border-radius:7px;padding:2px;display:flex;align-items:center;">
              <div style="width:82%;height:100%;background:#10B981;border-radius:3px;"></div>
            </div>
          </div>
        </div>
        {screen_html}
        <!-- Home Indicator -->
        <div style="position:absolute;bottom:18px;left:50%;transform:translateX(-50%);
                    width:310px;height:10px;border-radius:999px;z-index:60;
                    background:{'rgba(248,250,252,0.45)' if dark_status else 'rgba(15,23,42,0.28)'};"></div>
      </div>
    </div>
    """


def appstore_iphone_slide(
    badge: str,
    headline: str,
    subheadline: str,
    bg_gradient: str,
    accent_glow: str,
    screen_html: str,
    dark_status: bool = False,
) -> str:
    return f"""
    <div style="width:1320px;height:2868px;background:{bg_gradient};position:relative;overflow:hidden;
                display:flex;flex-direction:column;align-items:center;padding-top:130px;">
      <!-- Ambient radar circles -->
      <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1320 2868"
           style="position:absolute;inset:0;width:100%;height:100%;pointer-events:none;">
        <defs>
          <radialGradient id="topGlow" cx="50%" cy="18%" r="55%">
            <stop offset="0%" stop-color="{accent_glow}" stop-opacity="0.34"/>
            <stop offset="100%" stop-color="{accent_glow}" stop-opacity="0"/>
          </radialGradient>
        </defs>
        <rect width="1320" height="2868" fill="url(#topGlow)"/>
        <circle cx="660" cy="480" r="340" fill="none" stroke="rgba(255,255,255,0.08)" stroke-width="2"/>
        <circle cx="660" cy="480" r="540" fill="none" stroke="rgba(255,255,255,0.06)" stroke-width="2" stroke-dasharray="14 14"/>
        <circle cx="660" cy="480" r="760" fill="none" stroke="rgba(255,255,255,0.04)" stroke-width="2"/>
      </svg>

      <!-- Header copy -->
      <div style="position:relative;z-index:5;text-align:center;max-width:1120px;padding:0 54px;">
        <div style="display:inline-flex;align-items:center;gap:12px;padding:12px 28px;border-radius:999px;
                    background:rgba(255,255,255,0.12);border:1.5px solid rgba(255,255,255,0.22);
                    color:#F8FAFC;font-size:28px;font-weight:700;letter-spacing:0.06em;text-transform:uppercase;
                    margin-bottom:34px;">
          <span style="width:12px;height:12px;border-radius:50%;background:#EA4335;display:inline-block;"></span>
          {badge}
        </div>
        <h1 style="font-size:94px;line-height:1.05;font-weight:800;color:#FFFFFF;
                   letter-spacing:-0.03em;margin-bottom:28px;">
          {headline}
        </h1>
        <p style="font-size:40px;line-height:1.35;font-weight:500;color:rgba(226,232,240,0.92);
                  max-width:980px;margin:0 auto;">
          {subheadline}
        </p>
      </div>

      <!-- Framed iPhone protruding cleanly from bottom -->
      <div style="position:relative;z-index:5;margin-top:84px;">
        {iphone_frame(screen_html, dark_status=dark_status)}
      </div>
    </div>
    """


def screen_live_map() -> str:
    return f"""
    <div style="position:relative;width:100%;height:100%;">
      {map_svg(dark=False, variant="live")}

      <!-- Top Floating Group & Live Pill -->
      <div style="position:absolute;top:114px;left:32px;right:32px;z-index:20;
                  display:flex;justify-content:space-between;align-items:center;">
        <div class="glass" style="padding:16px 26px;border-radius:999px;display:flex;align-items:center;gap:14px;">
          <div style="width:16px;height:16px;border-radius:50%;background:#EA4335;"></div>
          <span style="font-size:28px;font-weight:700;color:#0F172A;">Weekend Crew</span>
          <span style="font-size:24px;color:#64748B;">▾</span>
        </div>
        <div class="glass" style="padding:16px 26px;border-radius:999px;display:flex;align-items:center;gap:12px;">
          <div style="width:16px;height:16px;border-radius:50%;background:#10B981;
                      box-shadow:0 0 0 6px rgba(16,185,129,0.22);"></div>
          <span style="font-size:26px;font-weight:700;color:#0F172A;">Live</span>
        </div>
      </div>

      <!-- Floating Vertical Map Rail -->
      <div style="position:absolute;top:248px;right:30px;z-index:20;display:flex;flex-direction:column;gap:16px;">
        {''.join(f'<div class="glass" style="width:76px;height:76px;border-radius:24px;display:flex;align-items:center;justify-content:center;font-size:32px;color:#0F172A;">{ic}</div>' for ic in ["◎", "◉", "▦"])}
      </div>

      <!-- Off-screen coral arrow chip on left edge -->
      <div style="position:absolute;left:22px;top:630px;z-index:22;display:flex;align-items:center;">
        <div style="width:0;height:0;border-top:12px solid transparent;border-bottom:12px solid transparent;
                    border-right:16px solid #EA4335;margin-right:-4px;"></div>
        <div style="width:76px;height:76px;border-radius:50%;background:#fff;border:4px solid #EA4335;
                    display:flex;align-items:center;justify-content:center;box-shadow:0 10px 22px rgba(234,67,53,0.30);">
          {avatar_circle("AR", "linear-gradient(135deg,#8B5CF6,#6366F1)", 60, 22)}
        </div>
      </div>

      <!-- Map PhotoPins + Together Cluster -->
      {photo_pin("YE", "linear-gradient(135deg,#EA4335,#D13426)", "#10B981", "walk", "You · Walking", 270, 560, speed="4.8 km/h")}
      {photo_pin("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", "#6366F1", "drive", "Chloe · Driving", 650, 480, speed="52 km/h")}
      {cluster_pin(510, 910)}

      <!-- Bottom Frosted Member Sheet -->
      <div class="glass" style="position:absolute;left:24px;right:24px;bottom:146px;z-index:25;
                                border-radius:42px;padding:24px 28px;">
        <div style="width:74px;height:8px;border-radius:999px;background:rgba(15,23,42,0.18);margin:0 auto 20px;"></div>
        <div style="display:flex;flex-direction:column;gap:14px;">
          <div style="display:flex;align-items:center;gap:18px;padding:16px 20px;border-radius:26px;background:rgba(241,245,249,0.92);">
            {avatar_circle("YE", "linear-gradient(135deg,#EA4335,#D13426)", 68, 24)}
            <div style="flex:1;">
              <div style="display:flex;justify-content:space-between;align-items:center;">
                <span style="font-size:27px;font-weight:700;color:#0F172A;">You</span>
                <span style="font-size:22px;font-weight:600;color:#059669;">Walking · Ayala Triangle</span>
              </div>
              <div style="display:flex;justify-content:space-between;margin-top:6px;font-size:21px;color:#475569;">
                <span>92% ⚡ · 5G · iPhone 16 Pro</span>
                <span style="color:#10B981;font-weight:600;">Just now</span>
              </div>
            </div>
          </div>

          <div style="display:flex;align-items:center;gap:18px;padding:16px 20px;border-radius:26px;background:rgba(241,245,249,0.92);">
            {avatar_circle("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", 68, 24)}
            <div style="flex:1;">
              <div style="display:flex;justify-content:space-between;align-items:center;">
                <span style="font-size:27px;font-weight:700;color:#0F172A;">Chloe</span>
                <span style="font-size:22px;font-weight:600;color:#4F46E5;">Driving · 52 km/h</span>
              </div>
              <div style="display:flex;justify-content:space-between;margin-top:6px;font-size:21px;color:#475569;">
                <span>84% · 5G · Pixel 9 Pro</span>
                <span style="color:#10B981;font-weight:600;">12s ago</span>
              </div>
            </div>
          </div>

          <div style="display:flex;align-items:center;gap:18px;padding:16px 20px;border-radius:26px;background:rgba(241,245,249,0.92);">
            {avatar_circle("MK", "linear-gradient(135deg,#F97316,#EA580C)", 68, 24)}
            <div style="flex:1;">
              <div style="display:flex;justify-content:space-between;align-items:center;">
                <span style="font-size:27px;font-weight:700;color:#0F172A;">Mika &amp; 3 others</span>
                <span style="font-size:22px;font-weight:600;color:#475569;">Stopped · Greenbelt 5</span>
              </div>
              <div style="display:flex;justify-content:space-between;margin-top:6px;font-size:21px;color:#475569;">
                <span>71% · Wi-Fi · iPhone 15 Pro</span>
                <span style="color:#10B981;font-weight:600;">1m ago</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- Native Floating Bottom Tab Bar -->
      <div class="glass" style="position:absolute;left:36px;right:36px;bottom:42px;height:90px;z-index:30;
                                border-radius:999px;display:flex;align-items:center;justify-content:space-around;padding:0 18px;">
        <div style="padding:12px 28px;border-radius:999px;background:rgba(234,67,53,0.14);color:#EA4335;font-size:23px;font-weight:700;">Map</div>
        <div style="color:#64748B;font-size:23px;font-weight:600;">Groups</div>
        <div style="color:#64748B;font-size:23px;font-weight:600;">Inbox</div>
        <div style="color:#64748B;font-size:23px;font-weight:600;">Bubbles</div>
        <div style="color:#64748B;font-size:23px;font-weight:600;">Settings</div>
      </div>
    </div>
    """


def screen_journey_replay() -> str:
    return f"""
    <div style="position:relative;width:100%;height:100%;">
      {map_svg(dark=True, variant="replay")}

      <!-- Top Journey Pill -->
      <div style="position:absolute;top:118px;left:32px;right:32px;z-index:20;
                  display:flex;justify-content:space-between;align-items:center;">
        <div class="glass-dark" style="padding:16px 26px;border-radius:999px;display:flex;align-items:center;gap:14px;">
          <span style="font-size:26px;color:#94A3B8;">‹</span>
          <span style="font-size:26px;font-weight:700;color:#F8FAFC;">Home → SM North EDSA</span>
        </div>
        <div class="glass-dark" style="padding:16px 24px;border-radius:999px;color:#818CF8;font-size:24px;font-weight:700;">
          Max 64 km/h
        </div>
      </div>

      <!-- Moving Replay PhotoPin with speed capsule -->
      {photo_pin("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", "#6366F1", "drive", "Replaying · 2:42 PM", 630, 625, speed="48 km/h", scale=1.1)}

      <!-- Activity Legend Chips -->
      <div style="position:absolute;left:36px;bottom:430px;z-index:22;display:flex;gap:14px;">
        <div class="glass-dark" style="padding:12px 22px;border-radius:999px;display:flex;align-items:center;gap:10px;color:#F8FAFC;font-size:22px;font-weight:600;">
          <span style="width:14px;height:14px;border-radius:50%;background:#10B981;"></span> Walk · 0.6 km
        </div>
        <div class="glass-dark" style="padding:12px 22px;border-radius:999px;display:flex;align-items:center;gap:10px;color:#F8FAFC;font-size:22px;font-weight:600;">
          <span style="width:14px;height:14px;border-radius:50%;background:#6366F1;"></span> Drive · 11.4 km
        </div>
      </div>

      <!-- Compact Frosted Replay Mini-Player -->
      <div class="glass-dark" style="position:absolute;left:28px;right:28px;bottom:64px;z-index:30;
                                     border-radius:42px;padding:30px 32px;color:#F8FAFC;">
        <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:22px;">
          <div>
            <div style="font-size:22px;font-weight:700;color:#818CF8;text-transform:uppercase;letter-spacing:0.06em;">
              Time-Lapse Replay · 8×
            </div>
            <div style="font-size:32px;font-weight:800;margin-top:4px;">Driving along Skyway Blvd</div>
            <div style="font-size:22px;color:#94A3B8;margin-top:4px;">2:18 PM – 2:54 PM · 12.0 km total</div>
          </div>
          <div style="width:86px;height:86px;border-radius:50%;background:linear-gradient(135deg,#F25C50,#EA4335);
                      display:flex;align-items:center;justify-content:center;color:#fff;font-size:32px;font-weight:800;
                      box-shadow:0 12px 26px rgba(234,67,53,0.45);">
            ❚❚
          </div>
        </div>

        <!-- Scrubber track -->
        <div style="height:12px;border-radius:999px;background:rgba(255,255,255,0.12);overflow:hidden;margin-bottom:24px;">
          <div style="width:68%;height:100%;border-radius:999px;background:linear-gradient(90deg,#10B981 0%,#6366F1 45%,#818CF8 100%);"></div>
        </div>

        <!-- Highlighted current activity row -->
        <div style="display:flex;flex-direction:column;gap:12px;">
          <div style="display:flex;align-items:center;justify-content:space-between;padding:16px 20px;border-radius:22px;
                      background:rgba(99,102,241,0.22);border:1.5px solid rgba(129,140,248,0.55);">
            <div style="display:flex;align-items:center;gap:14px;">
              <span style="width:16px;height:16px;border-radius:50%;background:#6366F1;"></span>
              <span style="font-size:24px;font-weight:700;">Drive · Skyway Blvd</span>
            </div>
            <span style="font-size:22px;color:#C7D2FE;font-weight:600;">48 km/h · Active</span>
          </div>
          <div style="display:flex;align-items:center;justify-content:space-between;padding:14px 20px;border-radius:22px;
                      background:rgba(255,255,255,0.05);">
            <div style="display:flex;align-items:center;gap:14px;">
              <span style="width:14px;height:14px;border-radius:50%;background:#10B981;"></span>
              <span style="font-size:23px;color:#CBD5E1;">Walk · Home to Parking</span>
            </div>
            <span style="font-size:21px;color:#94A3B8;">6 min · 0.6 km</span>
          </div>
        </div>
      </div>
    </div>
    """


def screen_member_stats() -> str:
    stats = [
        ("⚡", "84%", "Battery", "rgba(16,185,129,0.12)", "rgba(16,185,129,0.30)", "#059669"),
        ("▲", "5G", "Cellular", "rgba(14,165,233,0.12)", "rgba(14,165,233,0.30)", "#0284C7"),
        ("▣", "16 Pro", "iPhone", "rgba(139,92,246,0.12)", "rgba(139,92,246,0.30)", "#7C3AED"),
        ("●", "Now", "Updated", "rgba(16,185,129,0.12)", "rgba(16,185,129,0.30)", "#059669"),
        ("↗", "6 min", "1.8 km", "rgba(99,102,241,0.12)", "rgba(99,102,241,0.30)", "#4F46E5"),
    ]
    stat_cards = "".join(
        f"""
        <div style="flex:1;background:{bg};border:2px solid {bd};border-radius:24px;
                    padding:18px 8px;text-align:center;">
          <div style="font-size:24px;color:{fg};font-weight:800;">{ic}</div>
          <div style="font-size:25px;color:#0F172A;font-weight:800;margin-top:6px;">{val}</div>
          <div style="font-size:18px;color:#475569;font-weight:600;margin-top:2px;">{cap}</div>
        </div>
        """
        for ic, val, cap, bg, bd, fg in stats
    )

    return f"""
    <div style="position:relative;width:100%;height:100%;background:#F8FAFC;overflow:hidden;">
      <!-- Top peek of map -->
      <div style="position:relative;height:390px;overflow:hidden;">
        {map_svg(dark=False, variant="live")}
        {photo_pin("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", "#6366F1", "drive", "Chloe", 450, 315, speed="36 km/h", scale=0.88)}
      </div>

      <!-- Member Sheet Body -->
      <div style="position:relative;margin-top:-36px;background:#FFFFFF;border-radius:46px 46px 0 0;
                  padding:26px 34px 120px;min-height:1600px;box-shadow:0 -18px 42px rgba(15,23,42,0.12);">
        <div style="width:76px;height:8px;border-radius:999px;background:#CBD5E1;margin:0 auto 26px;"></div>

        <!-- Member Header -->
        <div style="display:flex;align-items:center;gap:22px;margin-bottom:28px;">
          {avatar_circle("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", 94, 34)}
          <div style="flex:1;">
            <div style="font-size:38px;font-weight:800;color:#0F172A;">Chloe Reyes</div>
            <div style="font-size:25px;font-weight:600;color:#4F46E5;margin-top:4px;">Driving · Ayala Avenue</div>
            <div style="font-size:21px;color:#64748B;margin-top:4px;">36 km/h · Tap ETA for Google Maps or Waze</div>
          </div>
        </div>

        <!-- Five equal color-tinted stat cells -->
        <div style="display:flex;gap:12px;margin-bottom:28px;">
          {stat_cards}
        </div>

        <!-- Unified Today & Last 30 Days Table -->
        <div style="background:#F1F5F9;border-radius:30px;padding:24px 28px;margin-bottom:26px;">
          <div style="display:grid;grid-template-columns:1.2fr 1fr 1fr 1fr;font-size:21px;font-weight:700;margin-bottom:16px;">
            <span style="color:#64748B;">Activity</span>
            <span style="color:#059669;text-align:right;">On foot</span>
            <span style="color:#4F46E5;text-align:right;">Driving</span>
            <span style="color:#475569;text-align:right;">Stops</span>
          </div>
          <div style="display:grid;grid-template-columns:1.2fr 1fr 1fr 1fr;font-size:25px;font-weight:700;color:#0F172A;
                      padding:14px 0;border-top:1.5px solid #E2E8F0;">
            <span>Today</span>
            <span style="text-align:right;">3.4 km</span>
            <span style="text-align:right;">18.2 km</span>
            <span style="text-align:right;">4</span>
          </div>
          <div style="display:grid;grid-template-columns:1.2fr 1fr 1fr 1fr;font-size:25px;font-weight:700;color:#0F172A;
                      padding-top:14px;border-top:1.5px solid #E2E8F0;">
            <span>Last 30 days</span>
            <span style="text-align:right;">94.6 km</span>
            <span style="text-align:right;">612 km</span>
            <span style="text-align:right;">118</span>
          </div>
        </div>

        <!-- You & Them (Hangouts & Near Misses) -->
        <div style="background:#FFFFFF;border:2px solid #E2E8F0;border-radius:30px;padding:24px 26px;margin-bottom:26px;">
          <div style="font-size:26px;font-weight:800;color:#0F172A;margin-bottom:16px;">You &amp; Chloe</div>
          <div style="display:flex;gap:16px;margin-bottom:16px;">
            <div style="flex:1;background:rgba(236,72,153,0.10);border:2px solid rgba(236,72,153,0.24);
                        border-radius:22px;padding:18px 20px;">
              <div style="font-size:20px;font-weight:700;color:#DB2777;">Hangouts</div>
              <div style="font-size:40px;font-weight:800;color:#0F172A;margin-top:4px;">14</div>
              <div style="font-size:19px;color:#64748B;">9h 40m together</div>
            </div>
            <div style="flex:1;background:rgba(245,158,11,0.10);border:2px solid rgba(245,158,11,0.24);
                        border-radius:22px;padding:18px 20px;">
              <div style="font-size:20px;font-weight:700;color:#D97706;">Near Misses</div>
              <div style="font-size:40px;font-weight:800;color:#0F172A;margin-top:4px;">3</div>
              <div style="font-size:19px;color:#64748B;">Within 250 m</div>
            </div>
          </div>
          <div style="font-size:21px;color:#475569;">Last hangout: Yesterday at Greenbelt 5 · 1h 25m</div>
        </div>

        <!-- Journeys with Map Previews -->
        <div style="font-size:26px;font-weight:800;color:#0F172A;margin-bottom:14px;">Today's Journeys</div>
        <div style="display:flex;align-items:center;gap:20px;padding:18px 20px;border-radius:28px;
                    background:#F8FAFC;border:2px solid #E2E8F0;">
          <!-- Mini map preview -->
          <div style="width:128px;height:128px;border-radius:22px;overflow:hidden;position:relative;flex-shrink:0;border:2px solid #CBD5E1;">
            <svg viewBox="0 0 128 128" width="128" height="128">
              <rect width="128" height="128" fill="#E6EEF7"/>
              <path d="M0 40 L128 30 M0 90 L128 84 M42 0 L38 128 M92 0 L98 128" stroke="#FFFFFF" stroke-width="5"/>
              <path d="M22 104 C44 86, 56 64, 72 48 C84 36, 98 30, 108 22" fill="none" stroke="#FFFFFF" stroke-width="11" stroke-linecap="round"/>
              <path d="M22 104 C44 86, 56 64, 72 48 C84 36, 98 30, 108 22" fill="none" stroke="#6366F1" stroke-width="6.5" stroke-linecap="round"/>
              <circle cx="22" cy="104" r="7" fill="#10B981" stroke="#fff" stroke-width="3"/>
              <circle cx="108" cy="22" r="7" fill="#EA4335" stroke="#fff" stroke-width="3"/>
            </svg>
          </div>
          <div style="flex:1;">
            <div style="font-size:26px;font-weight:700;color:#0F172A;">Home → SM North EDSA</div>
            <div style="font-size:21px;color:#475569;margin-top:6px;">2:18 PM – 2:54 PM · 12.0 km</div>
            <div style="font-size:20px;color:#4F46E5;font-weight:700;margin-top:6px;">Max 64 km/h · Tap to replay ▶</div>
          </div>
        </div>
      </div>

      <!-- Floating Message FAB -->
      <div style="position:absolute;right:40px;bottom:68px;width:104px;height:104px;border-radius:50%;
                  background:linear-gradient(135deg,#F25C50,#EA4335);display:flex;align-items:center;
                  justify-content:center;color:#fff;font-size:44px;box-shadow:0 18px 34px rgba(234,67,53,0.42);">
        ✉
      </div>
    </div>
    """


def screen_smart_bubbles() -> str:
    return f"""
    <div style="position:relative;width:100%;height:100%;">
      {map_svg(dark=False, variant="bubble")}

      <!-- Top Floating Label -->
      <div style="position:absolute;top:118px;left:32px;right:32px;z-index:20;
                  display:flex;justify-content:space-between;align-items:center;">
        <div class="glass" style="padding:16px 26px;border-radius:999px;font-size:26px;font-weight:700;color:#0F172A;">
          Bubble Map Studio
        </div>
        <div style="padding:16px 26px;border-radius:999px;background:#EA4335;color:#fff;
                    font-size:24px;font-weight:700;box-shadow:0 10px 24px rgba(234,67,53,0.34);">
          + New Bubble
        </div>
      </div>

      <!-- Bubble callout label on map -->
      <div class="glass" style="position:absolute;left:50%;top:365px;transform:translateX(-50%);
                                padding:12px 24px;border-radius:999px;font-size:24px;font-weight:700;
                                color:#0F172A;z-index:20;white-space:nowrap;">
        🏠 Home · 150 m radius
      </div>

      <!-- Bottom Bubble Editor & Vertical Alert Timeline -->
      <div class="glass" style="position:absolute;left:24px;right:24px;bottom:48px;z-index:25;
                                border-radius:44px;padding:30px 32px;">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:18px;">
          <div>
            <div style="font-size:32px;font-weight:800;color:#0F172A;">Home Bubble</div>
            <div style="font-size:21px;color:#475569;margin-top:2px;">Notify on arrival &amp; departure</div>
          </div>
          <div style="padding:10px 20px;border-radius:999px;background:rgba(16,185,129,0.14);
                      color:#059669;font-size:21px;font-weight:700;">
            Shared · Family
          </div>
        </div>

        <!-- Radius slider -->
        <div style="margin-bottom:26px;">
          <div style="display:flex;justify-content:space-between;font-size:21px;font-weight:600;color:#475569;margin-bottom:10px;">
            <span>Bubble Radius</span>
            <span style="color:#EA4335;font-weight:800;">150 m</span>
          </div>
          <div style="height:14px;border-radius:999px;background:#E2E8F0;position:relative;">
            <div style="width:42%;height:100%;border-radius:999px;background:linear-gradient(90deg,#448AFF,#EA4335);"></div>
            <div style="position:absolute;left:42%;top:50%;transform:translate(-50%,-50%);width:36px;height:36px;
                        border-radius:50%;background:#fff;border:5px solid #EA4335;box-shadow:0 4px 10px rgba(0,0,0,0.2);"></div>
          </div>
        </div>

        <!-- Vertical Timeline Alerts -->
        <div style="font-size:24px;font-weight:800;color:#0F172A;margin-bottom:16px;">Recent Bubble Alerts</div>
        <div style="position:relative;padding-left:34px;border-left:4px solid #CBD5E1;display:flex;flex-direction:column;gap:18px;">
          <div style="position:relative;">
            <div style="position:absolute;left:-46px;top:6px;width:22px;height:22px;border-radius:50%;
                        background:#10B981;border:4px solid #fff;"></div>
            <div style="font-size:24px;font-weight:700;color:#0F172A;">Chloe arrived at Home</div>
            <div style="font-size:20px;color:#64748B;margin-top:2px;">6:14 PM · Instant APNs alert · Family</div>
          </div>
          <div style="position:relative;">
            <div style="position:absolute;left:-46px;top:6px;width:22px;height:22px;border-radius:50%;
                        background:#F59E0B;border:4px solid #fff;"></div>
            <div style="font-size:24px;font-weight:700;color:#0F172A;">Mika left Office</div>
            <div style="font-size:20px;color:#64748B;margin-top:2px;">5:48 PM · Driving · Weekend Crew</div>
          </div>
          <div style="position:relative;">
            <div style="position:absolute;left:-46px;top:6px;width:22px;height:22px;border-radius:50%;
                        background:#6366F1;border:4px solid #fff;"></div>
            <div style="font-size:24px;font-weight:700;color:#0F172A;">You arrived at Gym</div>
            <div style="font-size:20px;color:#64748B;margin-top:2px;">4:05 PM · Personal Bubble</div>
          </div>
        </div>
      </div>
    </div>
    """


def screen_privacy_first() -> str:
    return f"""
    <div style="position:relative;width:100%;height:100%;background:#0B1120;overflow:hidden;
                display:flex;flex-direction:column;align-items:center;padding:150px 44px 70px;">
      <!-- Concentric radar backdrop matching v0.1.34 Onboarding -->
      <svg viewBox="0 0 900 1900" style="position:absolute;inset:0;width:100%;height:100%;pointer-events:none;">
        <defs>
          <radialGradient id="obGlow" cx="50%" cy="19%" r="48%">
            <stop offset="0%" stop-color="#448AFF" stop-opacity="0.26"/>
            <stop offset="50%" stop-color="#EA4335" stop-opacity="0.12"/>
            <stop offset="100%" stop-color="#0B1120" stop-opacity="0"/>
          </radialGradient>
        </defs>
        <rect width="900" height="1900" fill="url(#obGlow)"/>
        <line x1="80" y1="315" x2="820" y2="315" stroke="rgba(68,138,255,0.12)" stroke-width="2"/>
        <line x1="450" y1="30" x2="450" y2="700" stroke="rgba(68,138,255,0.12)" stroke-width="2"/>
        <circle cx="450" cy="315" r="145" fill="none" stroke="rgba(68,138,255,0.28)" stroke-width="2.5"/>
        <circle cx="450" cy="315" r="265" fill="none" stroke="rgba(234,67,53,0.22)" stroke-width="2" stroke-dasharray="14 14"/>
        <circle cx="450" cy="315" r="395" fill="none" stroke="rgba(68,138,255,0.16)" stroke-width="2"/>
        <circle cx="574" cy="240" r="10" fill="#448AFF" stroke="#fff" stroke-width="3"/>
        <circle cx="235" cy="160" r="9" fill="#F59E0B" stroke="#fff" stroke-width="3"/>
        <circle cx="775" cy="540" r="9" fill="#10B981" stroke="#fff" stroke-width="3"/>
      </svg>

      <!-- Centered Sanka Icon Squircle -->
      <div style="position:relative;z-index:5;width:190px;height:190px;border-radius:52px;background:#1E293B;
                  border:2px solid rgba(255,255,255,0.16);display:flex;align-items:center;justify-content:center;
                  box-shadow:0 24px 52px rgba(0,0,0,0.42);">
        {sanka_pin_svg(152)}
      </div>

      <div style="position:relative;z-index:5;text-align:center;margin-top:26px;">
        <div style="font-size:62px;font-weight:800;color:#F8FAFC;letter-spacing:-0.02em;">Sanka</div>
        <div style="font-size:26px;color:#94A3B8;margin-top:6px;">"Saan ka?" — Private friend location sharing</div>
        <div style="display:inline-flex;align-items:center;gap:12px;margin-top:22px;padding:12px 24px;
                    border-radius:999px;background:rgba(30,41,59,0.92);border:1.5px solid rgba(255,255,255,0.14);
                    color:#F8FAFC;font-size:22px;font-weight:700;">
          <span style="width:12px;height:12px;border-radius:50%;background:#10B981;"></span>
          Sanka Cloud · Self-Host Ready ▾
        </div>
      </div>

      <!-- Privacy Control Cards -->
      <div class="glass-dark" style="position:relative;z-index:5;width:100%;border-radius:38px;
                                     padding:32px;margin-top:46px;color:#F8FAFC;">
        <div style="font-size:28px;font-weight:800;margin-bottom:22px;">Granular Privacy Controls</div>

        <div style="display:flex;flex-direction:column;gap:18px;">
          <div style="display:flex;align-items:center;justify-content:space-between;padding:22px 24px;
                      border-radius:26px;background:rgba(139,92,246,0.16);border:1.5px solid rgba(139,92,246,0.38);">
            <div>
              <div style="font-size:25px;font-weight:700;">Ghost Mode</div>
              <div style="font-size:20px;color:#C4B5FD;margin-top:3px;">Pause sharing everywhere with one tap</div>
            </div>
            <div style="width:86px;height:48px;border-radius:999px;background:#8B5CF6;padding:5px;display:flex;justify-content:flex-end;">
              <div style="width:38px;height:38px;border-radius:50%;background:#fff;"></div>
            </div>
          </div>

          <div style="display:flex;align-items:center;justify-content:space-between;padding:22px 24px;
                      border-radius:26px;background:rgba(255,255,255,0.06);">
            <div>
              <div style="font-size:25px;font-weight:700;">Family Circle</div>
              <div style="font-size:20px;color:#94A3B8;margin-top:3px;">Sharing live location &amp; Bubbles</div>
            </div>
            <div style="width:86px;height:48px;border-radius:999px;background:#10B981;padding:5px;display:flex;justify-content:flex-end;">
              <div style="width:38px;height:38px;border-radius:50%;background:#fff;"></div>
            </div>
          </div>

          <div style="display:flex;align-items:center;justify-content:space-between;padding:22px 24px;
                      border-radius:26px;background:rgba(255,255,255,0.06);">
            <div>
              <div style="font-size:25px;font-weight:700;">Road Trip Friends</div>
              <div style="font-size:20px;color:#94A3B8;margin-top:3px;">Paused for this group only</div>
            </div>
            <div style="width:86px;height:48px;border-radius:999px;background:#334155;padding:5px;display:flex;justify-content:flex-start;">
              <div style="width:38px;height:38px;border-radius:50%;background:#CBD5E1;"></div>
            </div>
          </div>
        </div>

        <div style="margin-top:26px;padding:20px 24px;border-radius:24px;background:rgba(16,185,129,0.12);
                    border:1.5px solid rgba(16,185,129,0.28);font-size:21px;color:#A7F3D0;line-height:1.45;">
          <strong>Zero-Trust Admin:</strong> Even server admins cannot see your location unless you explicitly join and share in a group.
        </div>
      </div>

      <!-- Cloud or Self-Hosted Card -->
      <div class="glass-dark" style="position:relative;z-index:5;width:100%;border-radius:36px;
                                     padding:28px 32px;margin-top:26px;color:#F8FAFC;">
        <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:14px;">
          <div style="font-size:26px;font-weight:800;">Sanka Cloud &amp; Self-Hosted</div>
          <div style="padding:8px 18px;border-radius:999px;background:rgba(68,138,255,0.18);
                      color:#93C5FD;font-size:19px;font-weight:700;">TLS Encrypted</div>
        </div>
        <div style="font-size:21px;color:#94A3B8;line-height:1.45;">
          Start instantly on Sanka Cloud or point the app to your own Docker VPS with invite-only accounts and full history export or deletion.
        </div>
      </div>
    </div>
    """


def ipad_slide() -> str:
    return f"""
    <div style="width:2752px;height:2064px;
                background:linear-gradient(135deg,#0B1120 0%,#13203B 55%,#1E1B4B 100%);
                position:relative;overflow:hidden;display:flex;flex-direction:column;align-items:center;
                padding:96px 110px 0;">
      <svg viewBox="0 0 2752 2064" style="position:absolute;inset:0;width:100%;height:100%;pointer-events:none;">
        <defs>
          <radialGradient id="ipadGlow" cx="50%" cy="15%" r="55%">
            <stop offset="0%" stop-color="#448AFF" stop-opacity="0.28"/>
            <stop offset="55%" stop-color="#EA4335" stop-opacity="0.12"/>
            <stop offset="100%" stop-color="#0B1120" stop-opacity="0"/>
          </radialGradient>
        </defs>
        <rect width="2752" height="2064" fill="url(#ipadGlow)"/>
      </svg>

      <!-- Header -->
      <div style="position:relative;z-index:5;text-align:center;margin-bottom:58px;">
        <div style="display:inline-flex;align-items:center;gap:12px;padding:10px 26px;border-radius:999px;
                    background:rgba(255,255,255,0.12);border:1.5px solid rgba(255,255,255,0.2);
                    color:#F8FAFC;font-size:26px;font-weight:700;letter-spacing:0.06em;text-transform:uppercase;
                    margin-bottom:22px;">
          <span style="width:12px;height:12px;border-radius:50%;background:#EA4335;"></span>
          Adaptive iPadOS Layout
        </div>
        <h1 style="font-size:86px;font-weight:800;color:#fff;letter-spacing:-0.03em;line-height:1.05;">
          Your circle &amp; live map, side by side.
        </h1>
        <p style="font-size:36px;color:rgba(226,232,240,0.9);margin-top:16px;">
          Native NavigationSplitView for iPad with docked members, journeys, and full-bleed MapLibre radar.
        </p>
      </div>

      <!-- iPad Pro Landscape Frame -->
      <div style="position:relative;z-index:5;width:2360px;height:1520px;border-radius:74px;padding:30px;
                  background:linear-gradient(145deg,#334155,#0F172A);
                  box-shadow:0 50px 100px rgba(0,0,0,0.52), 0 0 0 3px rgba(255,255,255,0.15) inset;">
        <div style="width:100%;height:100%;border-radius:48px;overflow:hidden;display:flex;background:#F8FAFC;">
          <!-- Left iPad Sidebar -->
          <div style="width:650px;background:#FFFFFF;border-right:2px solid #E2E8F0;padding:42px 34px;
                      display:flex;flex-direction:column;gap:22px;">
            <div style="display:flex;align-items:center;gap:18px;">
              <div style="width:74px;height:74px;border-radius:20px;background:#F8FAFC;border:1.5px solid #E2E8F0;
                          display:flex;align-items:center;justify-content:center;">
                {sanka_pin_svg(58)}
              </div>
              <div>
                <div style="font-size:36px;font-weight:800;color:#0F172A;">Sanka</div>
                <div style="font-size:21px;color:#10B981;font-weight:700;">● Live · Weekend Crew</div>
              </div>
            </div>

            <div style="display:flex;gap:10px;background:#F1F5F9;padding:8px;border-radius:20px;font-size:21px;font-weight:700;">
              <div style="flex:1;text-align:center;padding:12px;border-radius:14px;background:#fff;color:#EA4335;box-shadow:0 2px 8px rgba(0,0,0,0.06);">Map</div>
              <div style="flex:1;text-align:center;padding:12px;color:#64748B;">Groups</div>
              <div style="flex:1;text-align:center;padding:12px;color:#64748B;">Bubbles</div>
              <div style="flex:1;text-align:center;padding:12px;color:#64748B;">Inbox</div>
            </div>

            <div style="font-size:22px;font-weight:700;color:#64748B;text-transform:uppercase;letter-spacing:0.05em;margin-top:8px;">
              Members (4)
            </div>

            <div style="display:flex;flex-direction:column;gap:14px;">
              <div style="display:flex;align-items:center;gap:16px;padding:18px;border-radius:24px;
                          background:rgba(234,67,53,0.08);border:2px solid rgba(234,67,53,0.28);">
                {avatar_circle("YE", "linear-gradient(135deg,#EA4335,#D13426)", 64, 24)}
                <div style="flex:1;">
                  <div style="display:flex;justify-content:space-between;font-size:24px;font-weight:700;color:#0F172A;">
                    <span>You</span><span style="color:#059669;">Walking</span>
                  </div>
                  <div style="font-size:19px;color:#475569;margin-top:4px;">92% ⚡ · 5G · Ayala Triangle</div>
                </div>
              </div>

              <div style="display:flex;align-items:center;gap:16px;padding:18px;border-radius:24px;background:#F8FAFC;">
                {avatar_circle("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", 64, 24)}
                <div style="flex:1;">
                  <div style="display:flex;justify-content:space-between;font-size:24px;font-weight:700;color:#0F172A;">
                    <span>Chloe</span><span style="color:#4F46E5;">Driving · 52 km/h</span>
                  </div>
                  <div style="font-size:19px;color:#475569;margin-top:4px;">84% · 5G · 1.8 km (6 min)</div>
                </div>
              </div>

              <div style="display:flex;align-items:center;gap:16px;padding:18px;border-radius:24px;background:#F8FAFC;">
                {avatar_circle("MK", "linear-gradient(135deg,#F97316,#EA580C)", 64, 24)}
                <div style="flex:1;">
                  <div style="display:flex;justify-content:space-between;font-size:24px;font-weight:700;color:#0F172A;">
                    <span>Mika</span><span style="color:#475569;">Greenbelt 5</span>
                  </div>
                  <div style="font-size:19px;color:#475569;margin-top:4px;">71% · Wi-Fi · Together with Jules</div>
                </div>
              </div>

              <div style="display:flex;align-items:center;gap:16px;padding:18px;border-radius:24px;background:#F8FAFC;">
                {avatar_circle("JL", "linear-gradient(135deg,#0EA5E9,#2563EB)", 64, 24)}
                <div style="flex:1;">
                  <div style="display:flex;justify-content:space-between;font-size:24px;font-weight:700;color:#0F172A;">
                    <span>Jules</span><span style="color:#475569;">Greenbelt 5</span>
                  </div>
                  <div style="font-size:19px;color:#475569;margin-top:4px;">65% · Wi-Fi · Just now</div>
                </div>
              </div>
            </div>

            <div style="margin-top:auto;padding:20px 22px;border-radius:24px;background:#F1F5F9;">
              <div style="font-size:21px;font-weight:700;color:#0F172A;">Latest Journey · Chloe</div>
              <div style="font-size:19px;color:#475569;margin-top:4px;">Home → SM North EDSA · 12.0 km · Max 64 km/h</div>
            </div>
          </div>

          <!-- Right Full-Bleed Map -->
          <div style="flex:1;position:relative;overflow:hidden;">
            {map_svg(dark=False, variant="replay")}
            {photo_pin("YE", "linear-gradient(135deg,#EA4335,#D13426)", "#10B981", "walk", "You · 4.8 km/h", 460, 560, speed="4.8 km/h")}
            {photo_pin("CH", "linear-gradient(135deg,#4F46E5,#6366F1)", "#6366F1", "drive", "Chloe · Driving", 1040, 480, speed="52 km/h")}
            {cluster_pin(820, 960)}

            <div class="glass" style="position:absolute;top:36px;right:36px;padding:16px 26px;border-radius:999px;
                                      font-size:24px;font-weight:700;color:#0F172A;">
              iPad Pro · Live Map &amp; Replay
            </div>
          </div>
        </div>
      </div>
    </div>
    """


def release_banner(width: int, height: int, version: str) -> str:
    is_wide = (width == 1280)
    pad_x = 68 if is_wide else 88
    title_sz = 82 if is_wide else 104
    sub_sz = 26 if is_wide else 32
    icon_box = 96 if is_wide else 118
    icon_svg_sz = 78 if is_wide else 96
    phone_scale = 0.34 if is_wide else 0.44

    return f"""
    <div style="width:{width}px;height:{height}px;
                background:linear-gradient(125deg,#090E1A 0%,#111D36 52%,#1D1B3A 100%);
                position:relative;overflow:hidden;display:flex;align-items:center;
                justify-content:space-between;padding:0 {pad_x}px;">
      <!-- Radar atmospheric waves -->
      <svg viewBox="0 0 {width} {height}" style="position:absolute;inset:0;width:100%;height:100%;pointer-events:none;">
        <defs>
          <radialGradient id="bGlow1" cx="22%" cy="46%" r="48%">
            <stop offset="0%" stop-color="#EA4335" stop-opacity="0.28"/>
            <stop offset="100%" stop-color="#EA4335" stop-opacity="0"/>
          </radialGradient>
          <radialGradient id="bGlow2" cx="78%" cy="50%" r="50%">
            <stop offset="0%" stop-color="#448AFF" stop-opacity="0.30"/>
            <stop offset="100%" stop-color="#448AFF" stop-opacity="0"/>
          </radialGradient>
        </defs>
        <rect width="{width}" height="{height}" fill="url(#bGlow1)"/>
        <rect width="{width}" height="{height}" fill="url(#bGlow2)"/>
        <circle cx="{int(width*0.74)}" cy="{int(height*0.52)}" r="{int(height*0.32)}" fill="none" stroke="rgba(68,138,255,0.22)" stroke-width="2"/>
        <circle cx="{int(width*0.74)}" cy="{int(height*0.52)}" r="{int(height*0.48)}" fill="none" stroke="rgba(234,67,53,0.18)" stroke-width="2" stroke-dasharray="10 10"/>
        <circle cx="{int(width*0.74)}" cy="{int(height*0.52)}" r="{int(height*0.64)}" fill="none" stroke="rgba(255,255,255,0.08)" stroke-width="2"/>
      </svg>

      <!-- Left Brand Column -->
      <div style="position:relative;z-index:5;max-width:{'620px' if is_wide else '760px'};">
        <div style="display:flex;align-items:center;gap:22px;margin-bottom:{'22px' if is_wide else '30px'};">
          <div style="width:{icon_box}px;height:{icon_box}px;border-radius:28px;background:#FFFFFF;
                      display:flex;align-items:center;justify-content:center;
                      box-shadow:0 20px 44px rgba(0,0,0,0.42);">
            {sanka_pin_svg(icon_svg_sz)}
          </div>
          <div style="display:inline-flex;align-items:center;gap:10px;padding:10px 20px;border-radius:999px;
                      background:rgba(255,255,255,0.10);border:1.5px solid rgba(255,255,255,0.18);
                      color:#E2E8F0;font-size:{'18px' if is_wide else '21px'};font-weight:700;letter-spacing:0.05em;">
            <span style="width:10px;height:10px;border-radius:50%;background:#10B981;"></span>
            TESTFLIGHT RELEASE · v{version}
          </div>
        </div>

        <h1 style="font-size:{title_sz}px;font-weight:800;color:#FFFFFF;letter-spacing:-0.035em;line-height:0.98;">
          Sanka
        </h1>
        <p style="font-size:{sub_sz}px;color:#CBD5E1;line-height:1.38;font-weight:500;margin-top:16px;">
          <strong style="color:#FFFFFF;">"Saan ka?"</strong> — Privacy-first friend location sharing, time-lapse journey replay, and smart Bubble alerts.
        </p>

        <!-- Feature pills -->
        <div style="display:flex;flex-wrap:wrap;gap:12px;margin-top:{'26px' if is_wide else '34px'};">
          {''.join(
              f'<div style="padding:10px 18px;border-radius:999px;background:rgba(255,255,255,0.09);border:1px solid rgba(255,255,255,0.16);color:#F8FAFC;font-size:{"17px" if is_wide else "20px"};font-weight:600;">{t}</div>'
              for t in ["Live PhotoPins", "Journey Replay", "Smart Bubbles", "iOS · iPadOS · Android"]
          )}
        </div>
      </div>

      <!-- Right Angled Dual iPhones -->
      <div style="position:relative;z-index:5;width:{'500px' if is_wide else '640px'};height:{height}px;">
        <div style="position:absolute;right:{'150px' if is_wide else '195px'};top:{'44px' if is_wide else '64px'};
                    transform:scale({phone_scale}) rotate(-6deg);transform-origin:top right;">
          {iphone_frame(screen_live_map(), dark_status=False)}
        </div>
        <div style="position:absolute;right:{'-18px' if is_wide else '-10px'};top:{'110px' if is_wide else '140px'};
                    transform:scale({phone_scale * 0.94}) rotate(5deg);transform-origin:top right;">
          {iphone_frame(screen_journey_replay(), dark_status=True)}
        </div>
      </div>
    </div>
    """


def render_png(browser: str, html: str, out_path: pathlib.Path, width: int, height: int) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        html_file = pathlib.Path(td) / "scene.html"
        raw_png = pathlib.Path(td) / "raw.png"
        html_file.write_text(html, encoding="utf-8")
        cmd = [
            browser,
            "--headless=new",
            "--disable-gpu",
            "--hide-scrollbars",
            "--force-device-scale-factor=1",
            f"--window-size={width},{height}",
            f"--screenshot={raw_png}",
            "--virtual-time-budget=1200",
            html_file.as_uri(),
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, check=False)
        if not raw_png.exists():
            raise RuntimeError(f"Browser failed to render {out_path.name}: {res.stderr}")
        # Strip alpha channel (required by App Store Connect) and ensure exact dimensions
        with Image.open(raw_png) as img:
            if img.size != (width, height):
                img = img.resize((width, height), Image.Resampling.LANCZOS)
            rgb = img.convert("RGB")
            rgb.save(out_path, format="PNG", optimize=True)


def main() -> int:
    browser = find_browser()
    font_b64 = base64.b64encode(FONT_PATH.read_bytes()).decode("ascii")
    version = VERSION_PATH.read_text(encoding="utf-8").strip()

    jobs: list[tuple[pathlib.Path, int, int, str]] = [
        (
            OUT_ROOT / "iphone-6.9" / "01-live-map.png",
            1320,
            2868,
            appstore_iphone_slide(
                badge="Live Group Map",
                headline="See where your circle is, live.",
                subheadline="Merging PhotoPins, real-time speed badges, and off-screen radar arrows.",
                bg_gradient="linear-gradient(160deg,#0F172A 0%,#1E293B 48%,#0F3D5E 100%)",
                accent_glow="#448AFF",
                screen_html=screen_live_map(),
                dark_status=False,
            ),
        ),
        (
            OUT_ROOT / "iphone-6.9" / "02-journey-replay.png",
            1320,
            2868,
            appstore_iphone_slide(
                badge="Journey Replay",
                headline="Replay every trip like a time-lapse.",
                subheadline="Smooth walking, running &amp; driving paths with top speed and place names.",
                bg_gradient="linear-gradient(160deg,#0B1120 0%,#1E1B4B 52%,#312E81 100%)",
                accent_glow="#6366F1",
                screen_html=screen_journey_replay(),
                dark_status=True,
            ),
        ),
        (
            OUT_ROOT / "iphone-6.9" / "03-member-stats.png",
            1320,
            2868,
            appstore_iphone_slide(
                badge="Member Insights",
                headline="Know more at a single glance.",
                subheadline="Battery, 5G/Wi-Fi, live ETA with Maps &amp; Waze, hangouts, and near misses.",
                bg_gradient="linear-gradient(160deg,#0F172A 0%,#134E4A 52%,#0F766E 100%)",
                accent_glow="#2DD4BF",
                screen_html=screen_member_stats(),
                dark_status=False,
            ),
        ),
        (
            OUT_ROOT / "iphone-6.9" / "04-smart-bubbles.png",
            1320,
            2868,
            appstore_iphone_slide(
                badge="Bubble Map Spaces",
                headline="Smart Bubbles. Instant Alerts.",
                subheadline="Draw personal or group geofences for arrival &amp; departure push notifications.",
                bg_gradient="linear-gradient(160deg,#1E1B4B 0%,#4C1D24 55%,#7F1D1D 100%)",
                accent_glow="#EA4335",
                screen_html=screen_smart_bubbles(),
                dark_status=False,
            ),
        ),
        (
            OUT_ROOT / "iphone-6.9" / "05-privacy-first.png",
            1320,
            2868,
            appstore_iphone_slide(
                badge="Zero-Trust Privacy",
                headline="Your location stays strictly yours.",
                subheadline="Private invite-only circles, Ghost Mode, and Sanka Cloud or self-hosted VPS.",
                bg_gradient="linear-gradient(160deg,#090E1A 0%,#172554 55%,#1E1B4B 100%)",
                accent_glow="#448AFF",
                screen_html=screen_privacy_first(),
                dark_status=True,
            ),
        ),
        (
            OUT_ROOT / "ipad-13" / "01-ipad-overview.png",
            2752,
            2064,
            ipad_slide(),
        ),
        (
            OUT_ROOT / "banners" / "sanka-release-banner.png",
            1600,
            900,
            release_banner(1600, 900, version),
        ),
        (
            OUT_ROOT / "banners" / "sanka-github-banner.png",
            1280,
            640,
            release_banner(1280, 640, version),
        ),
    ]

    for path, w, h, body in jobs:
        html = base_page(w, h, font_b64, body)
        render_png(browser, html, path, w, h)
        with Image.open(path) as im:
            print(f"OK  {path.relative_to(REPO_ROOT)}  ({im.size[0]}x{im.size[1]}, {im.mode}, {path.stat().st_size // 1024} KB)")

    # Also export 6.3" iPhone with Dynamic Island (medium display: 1206x2622 RGB)
    med_dir = OUT_ROOT / "iphone-6.3"
    med_dir.mkdir(parents=True, exist_ok=True)
    for src in sorted((OUT_ROOT / "iphone-6.9").glob("*.png")):
        dst = med_dir / src.name
        with Image.open(src) as im:
            resized = im.resize((1206, 2622), Image.Resampling.LANCZOS).convert("RGB")
            resized.save(dst, format="PNG", optimize=True)
        print(f"OK  {dst.relative_to(REPO_ROOT)}  (1206x2622, RGB, {dst.stat().st_size // 1024} KB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
