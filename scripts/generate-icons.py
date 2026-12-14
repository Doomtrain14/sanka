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


def make_vertical_gradient(size: int, top_rgb, mid_rgb, bot_rgb) -> Image.Image:
    grid = 256
    img = Image.new("RGBA", (grid, grid))
    px = img.load()
    for y in range(grid):
        t = y / float(grid - 1)
        if t < 0.55:
            lt = t / 0.55
            c = tuple(int(round(top_rgb[i] + (mid_rgb[i] - top_rgb[i]) * lt)) for i in range(3))
        else:
            lt = (t - 0.55) / 0.45
            c = tuple(int(round(mid_rgb[i] + (bot_rgb[i] - mid_rgb[i]) * lt)) for i in range(3))
        for x in range(grid):
            px[x, y] = (*c, 255)
    return img.resize((size, size), Image.Resampling.BICUBIC)


def render_icon(variant: str = "transparent", size: int = 1024, inset_scale: float = 0.94) -> Image.Image:
    """
    Original Coral-Red (#EA4335) Sanka pin with Piks-Blue (#448AFF) live beacon and subtle radar arcs.
    No custom backdrop — OS supplies the icon background.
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
        pin_grad = make_vertical_gradient(s, (255, 107, 94), (234, 67, 53), (218, 52, 38))
        ring1 = (105, 162, 255, 86)
        ring2 = (255, 107, 94, 72)
        beacon1 = (105, 162, 255, 255)
        beacon2 = (251, 191, 36, 255)
        anchor = (234, 67, 53, 72)
        core = (105, 162, 255, 255)
    elif variant == "tinted_transparent":
        pin_grad = make_vertical_gradient(s, (255, 255, 255), (235, 238, 244), (212, 218, 228))
        ring1 = (255, 255, 255, 85)
        ring2 = (255, 255, 255, 110)
        beacon1 = (255, 255, 255, 255)
        beacon2 = (230, 234, 240, 255)
        anchor = (255, 255, 255, 72)
        core = (255, 255, 255, 255)
    else:  # Original Sanka Coral-Red (#EA4335) + Piks Blue (#448AFF)
        pin_grad = make_vertical_gradient(s, (242, 92, 80), (234, 67, 53), (209, 52, 38))
        ring1 = (68, 138, 255, 58)
        ring2 = (234, 67, 53, 48)
        beacon1 = (68, 138, 255, 255)
        beacon2 = (245, 158, 11, 255)
        anchor = (234, 67, 53, 52)
        core = (68, 138, 255, 255)

    # 1. Subtle concentric radar arcs & orbiting friend beacons
    overlay = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)
    rcx, rcy = tx(512), ty(524)
    for r_val, stroke_c, w_val in [(378, ring1, 14), (282, ring2, 12)]:
        r = tr(r_val)
        odraw.ellipse((rcx - r, rcy - r, rcx + r, rcy + r), outline=stroke_c, width=max(2, int(round(tr(w_val)))))

    b1x, b1y = tx(780), ty(256)
    odraw.ellipse((b1x - tr(32), b1y - tr(32), b1x + tr(32), b1y + tr(32)), fill=(beacon1[0], beacon1[1], beacon1[2], 50))
    odraw.ellipse((b1x - tr(18), b1y - tr(18), b1x + tr(18), b1y + tr(18)), fill=beacon1)

    b2x, b2y = tx(220), ty(676)
    odraw.ellipse((b2x - tr(24), b2y - tr(24), b2x + tr(24), b2y + tr(24)), fill=(beacon2[0], beacon2[1], beacon2[2], 54))
    odraw.ellipse((b2x - tr(13), b2y - tr(13), b2x + tr(13), b2y + tr(13)), fill=beacon2)

    ax, ay = tx(512), ty(828)
    odraw.ellipse((ax - tr(90), ay - tr(23), ax + tr(90), ay + tr(23)), fill=anchor)
    odraw.ellipse((ax - tr(44), ay - tr(11), ax + tr(44), ay + tr(11)), fill=(anchor[0], anchor[1], anchor[2], 82))

    base = Image.alpha_composite(base, overlay)

    # 2. Smooth Coral-Red (#EA4335) pin with spotless hollow center cutout
    pin_pts = draw_pin_polygon(tx, ty)
    pcx, pcy = tx(512), ty(426)
    r_cut = tr(108)

    if variant in ("light_plate", "transparent"):
        shadow = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        sdraw = ImageDraw.Draw(shadow)
        sdraw.polygon([(x, y + tr(16)) for (x, y) in pin_pts], fill=(209, 52, 38, 42))
        shadow = shadow.filter(ImageFilter.GaussianBlur(radius=tr(20)))
        hole_mask = Image.new("L", (s, s), 255)
        ImageDraw.Draw(hole_mask).ellipse((pcx - r_cut, pcy - r_cut, pcx + r_cut, pcy + r_cut), fill=0)
        shadow_clean = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        shadow_clean.paste(shadow, (0, 0), hole_mask)
        base = Image.alpha_composite(base, shadow_clean)

    pin_mask = Image.new("L", (s, s), 0)
    mdraw = ImageDraw.Draw(pin_mask)
    mdraw.polygon(pin_pts, fill=255)
    mdraw.ellipse((pcx - r_cut, pcy - r_cut, pcx + r_cut, pcy + r_cut), fill=0)

    pin_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    pin_layer.paste(pin_grad, (0, 0), pin_mask)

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
