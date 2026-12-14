#!/usr/bin/env python3
"""Generate crisp Google-style 4-color Sanka icons with OS-provided backgrounds."""

from __future__ import annotations

import json
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

REPO_ROOT = Path(__file__).resolve().parent.parent
SUPERSAMPLE = 2048  # Render at 2x and LANCZOS-downsample for razor-sharp anti-aliasing


def cubic_bezier(p0, p1, p2, p3, steps=48):
    pts = []
    for i in range(steps + 1):
        t = i / steps
        mt = 1.0 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def draw_pin_polygon(tx, ty) -> list[tuple[float, float]]:
    """Build a perfectly smooth C1-continuous rounded-tip location pin silhouette."""
    r = 242.0
    cy = 426.0
    top_y = cy - r  # 184
    k = 0.55228475 * r

    p_top = (tx(512), ty(top_y))
    p_left = (tx(512 - r), ty(cy))
    p_right = (tx(512 + r), ty(cy))
    p_tip_l = (tx(499), ty(796))
    p_tip_r = (tx(525), ty(796))

    pts = []
    # Top -> Left quarter circle
    pts.extend(cubic_bezier(p_top, (tx(512 - k), ty(top_y)), (tx(512 - r), ty(cy - k)), p_left, 56))
    # Left -> Rounded tip (vertical tangent at p_left for seamless C1 join)
    pts.extend(cubic_bezier(p_left, (tx(512 - r), ty(578)), (tx(418), ty(730)), p_tip_l, 56)[1:])
    # Smooth rounded bottom tip
    pts.extend(cubic_bezier(p_tip_l, (tx(507), ty(803)), (tx(517), ty(803)), p_tip_r, 16)[1:])
    # Tip -> Right
    pts.extend(cubic_bezier(p_tip_r, (tx(606), ty(730)), (tx(512 + r), ty(578)), p_right, 56)[1:])
    # Right -> Top quarter circle
    pts.extend(cubic_bezier(p_right, (tx(512 + r), ty(cy - k)), (tx(512 + k), ty(top_y)), p_top, 56)[1:])
    return pts


def render_icon(variant: str = "transparent", size: int = 1024, inset_scale: float = 0.94) -> Image.Image:
    """
    Variants:
    - "transparent": Pure transparent background (master PNG, Web, Android foreground)
    - "light_plate": Clean OS-native pure white (#FFFFFF) surface for iOS Light AppIcon (iOS fills alpha with black on light icons)
    - "dark_transparent": Transparent RGBA with brighter Google-style tones so iOS 18+ renders its native Dark glass backdrop
    - "tinted_transparent": Transparent monochrome grayscale so iOS 18+ renders its native Tinted backdrop
    """
    s = SUPERSAMPLE
    scale = (s / 1024.0) * inset_scale
    offset = (s - s * inset_scale) / 2.0

    def tx(x: float) -> float:
        return offset + x * scale

    def ty(y: float) -> float:
        return offset + y * scale

    def tr(r: float) -> float:
        return r * scale

    if variant == "light_plate":
        base = Image.new("RGBA", (s, s), (255, 255, 255, 255))
    else:
        base = Image.new("RGBA", (s, s), (0, 0, 0, 0))

    if variant == "dark_transparent":
        c_red = (242, 92, 79, 255)
        c_blue = (90, 155, 255, 255)
        c_yellow = (252, 201, 52, 255)
        c_green = (70, 194, 102, 255)
        ring1 = (102, 157, 246, 95)
        ring2 = (91, 185, 116, 100)
        beacon1 = (90, 155, 255, 255)
        beacon2 = (252, 201, 52, 255)
        anchor = (70, 194, 102, 85)
        core = (90, 155, 255, 255)
    elif variant == "tinted_transparent":
        c_red = (235, 238, 244, 255)
        c_blue = (255, 255, 255, 255)
        c_yellow = (210, 215, 224, 255)
        c_green = (225, 230, 238, 255)
        ring1 = (255, 255, 255, 85)
        ring2 = (255, 255, 255, 115)
        beacon1 = (255, 255, 255, 255)
        beacon2 = (230, 234, 240, 255)
        anchor = (255, 255, 255, 75)
        core = (255, 255, 255, 255)
    else:  # Google 4-color light / transparent
        c_red = (234, 67, 53, 255)     # #EA4335
        c_blue = (66, 133, 244, 255)   # #4285F4
        c_yellow = (251, 188, 5, 255)  # #FBBC05
        c_green = (52, 168, 83, 255)   # #34A853
        ring1 = (66, 133, 244, 64)
        ring2 = (52, 168, 83, 72)
        beacon1 = (66, 133, 244, 255)
        beacon2 = (251, 188, 5, 255)
        anchor = (52, 168, 83, 62)
        core = (66, 133, 244, 255)

    # 1. Subtle radar rings & orbiting friend beacons
    overlay = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)
    rcx, rcy = tx(512), ty(524)
    for r_val, stroke_c, w_val in [(376, ring1, 14), (278, ring2, 12)]:
        r = tr(r_val)
        odraw.ellipse((rcx - r, rcy - r, rcx + r, rcy + r), outline=stroke_c, width=max(2, int(round(tr(w_val)))))

    # Orbiting beacon dots
    b1x, b1y = tx(778), ty(258)
    odraw.ellipse((b1x - tr(30), b1y - tr(30), b1x + tr(30), b1y + tr(30)), fill=(beacon1[0], beacon1[1], beacon1[2], 52))
    odraw.ellipse((b1x - tr(18), b1y - tr(18), b1x + tr(18), b1y + tr(18)), fill=beacon1)

    b2x, b2y = tx(222), ty(672)
    odraw.ellipse((b2x - tr(24), b2y - tr(24), b2x + tr(24), b2y + tr(24)), fill=(beacon2[0], beacon2[1], beacon2[2], 58))
    odraw.ellipse((b2x - tr(14), b2y - tr(14), b2x + tr(14), b2y + tr(14)), fill=beacon2)

    # Soft ground anchor pulse
    ax, ay = tx(512), ty(828)
    odraw.ellipse((ax - tr(90), ay - tr(24), ax + tr(90), ay + tr(24)), fill=anchor)
    odraw.ellipse((ax - tr(44), ay - tr(12), ax + tr(44), ay + tr(12)), fill=(beacon1[0], beacon1[1], beacon1[2], 82))

    base = Image.alpha_composite(base, overlay)

    # 2. Build 4-color Google-style segmented pin artwork clipped to smooth pin + hollow center cutout
    pin_pts = draw_pin_polygon(tx, ty)

    # Subtle contact shadow (cut out hollow center so cutout stays 100% pure & crisp)
    if variant in ("light_plate", "transparent"):
        shadow = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        sdraw = ImageDraw.Draw(shadow)
        sdraw.polygon([(x, y + tr(16)) for (x, y) in pin_pts], fill=(15, 23, 42, 42))
        shadow = shadow.filter(ImageFilter.GaussianBlur(radius=tr(20)))
        # Erase shadow inside the pin's hollow center cutout
        hole_mask = Image.new("L", (s, s), 255)
        hdraw = ImageDraw.Draw(hole_mask)
        pcx, pcy = tx(512), ty(426)
        r_cut = tr(104)
        hdraw.ellipse((pcx - r_cut, pcy - r_cut, pcx + r_cut, pcy + r_cut), fill=0)
        shadow_clean = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        shadow_clean.paste(shadow, (0, 0), hole_mask)
        base = Image.alpha_composite(base, shadow_clean)

    # Color segments canvas
    color_canvas = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    cdraw = ImageDraw.Draw(color_canvas)
    # Red top-left
    cdraw.polygon([(0, 0), (tx(512), 0), (tx(512), ty(426)), (tx(220), ty(540)), (0, ty(460))], fill=c_red)
    # Blue top-right
    cdraw.polygon([(tx(512), 0), (s, 0), (s, ty(520)), (tx(512), ty(426))], fill=c_blue)
    # Yellow bottom-left
    cdraw.polygon([(0, ty(440)), (tx(512), ty(426)), (tx(512), s), (0, s)], fill=c_yellow)
    # Green bottom-right
    cdraw.polygon([(tx(512), ty(426)), (s, ty(490)), (s, s), (tx(512), s)], fill=c_green)

    # Pin silhouette mask with hollow circular cutout (radius 104)
    pin_mask = Image.new("L", (s, s), 0)
    mdraw = ImageDraw.Draw(pin_mask)
    mdraw.polygon(pin_pts, fill=255)
    pcx, pcy = tx(512), ty(426)
    r_cut = tr(104)
    mdraw.ellipse((pcx - r_cut, pcy - r_cut, pcx + r_cut, pcy + r_cut), fill=0)

    pin_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    pin_layer.paste(color_canvas, (0, 0), pin_mask)

    # Vibrant center beacon dot inside hollow cutout
    pdraw = ImageDraw.Draw(pin_layer)
    r_core = tr(46)
    pdraw.ellipse((pcx - r_core, pcy - r_core, pcx + r_core, pcy + r_core), fill=core)

    base = Image.alpha_composite(base, pin_layer)
    return base.resize((size, size), Image.Resampling.LANCZOS)


def main() -> None:
    master_dir = REPO_ROOT / "assets" / "icon"
    ios_appicon = REPO_ROOT / "ios" / "Sanka" / "Resources" / "Assets.xcassets" / "AppIcon.appiconset"
    android_res = REPO_ROOT / "android" / "app" / "src" / "main" / "res"
    web_static = REPO_ROOT / "backend" / "internal" / "web" / "static"

    for p in [master_dir, ios_appicon, web_static]:
        p.mkdir(parents=True, exist_ok=True)

    # 1. Master transparent 1024px icons (no custom background)
    transparent_1024 = render_icon("transparent", 1024)
    light_ios_1024 = render_icon("light_plate", 1024, inset_scale=0.90)
    dark_ios_1024 = render_icon("dark_transparent", 1024, inset_scale=0.90)
    tinted_ios_1024 = render_icon("tinted_transparent", 1024, inset_scale=0.90)

    transparent_1024.save(master_dir / "sanka-icon-1024.png", "PNG", optimize=True)
    dark_ios_1024.save(master_dir / "sanka-icon-dark-1024.png", "PNG", optimize=True)

    # 2. iOS / iPadOS AppIcon.appiconset:
    # - Light: clean white OS plate (Apple renders transparent pixels on Light icons as black)
    # - Dark & Tinted: transparent RGBA so iOS 18+ applies its native dark/tinted glass background!
    light_ios_1024.convert("RGB").save(ios_appicon / "AppIcon.png", "PNG", optimize=True)
    dark_ios_1024.save(ios_appicon / "AppIcon-Dark.png", "PNG", optimize=True)
    tinted_ios_1024.save(ios_appicon / "AppIcon-Tinted.png", "PNG", optimize=True)

    contents = {
        "images": [
            {"filename": "AppIcon.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"},
            {
                "appearances": [{"appearance": "luminosity", "value": "dark"}],
                "filename": "AppIcon-Dark.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [{"appearance": "luminosity", "value": "tinted"}],
                "filename": "AppIcon-Tinted.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
        ],
        "info": {"author": "xcode", "version": 1},
    }
    (ios_appicon / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")
    (ios_appicon.parent / "Contents.json").write_text(
        json.dumps({"info": {"author": "xcode", "version": 1}}, indent=2) + "\n", encoding="utf-8"
    )

    # 3. Android mipmap fallback PNGs (transparent, no baked backdrop)
    densities = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, px in densities.items():
        target = android_res / folder
        target.mkdir(parents=True, exist_ok=True)
        resized = transparent_1024.resize((px, px), Image.Resampling.LANCZOS)
        resized.save(target / "ic_launcher.png", "PNG", optimize=True)
        resized.save(target / "ic_launcher_round.png", "PNG", optimize=True)

    # 4. Web Invite Portal favicons & Apple Touch Icon
    light_ios_1024.resize((180, 180), Image.Resampling.LANCZOS).save(
        web_static / "apple-touch-icon.png", "PNG", optimize=True
    )
    transparent_1024.resize((64, 64), Image.Resampling.LANCZOS).save(
        web_static / "favicon-64.png", "PNG", optimize=True
    )
    (web_static / "sanka-icon.svg").write_text(
        (master_dir / "sanka-icon.svg").read_text(encoding="utf-8"), encoding="utf-8"
    )

    print("Generated Google-style 4-color Sanka icons (OS-supplied backgrounds).")


if __name__ == "__main__":
    main()
