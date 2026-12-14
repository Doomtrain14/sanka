#!/usr/bin/env python3
"""Generate crisp anti-aliased PNG app icons for iOS, iPadOS, Android, and Web."""

from __future__ import annotations

import json
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

REPO_ROOT = Path(__file__).resolve().parent.parent
SUPERSAMPLE = 2048  # Render at 2x and LANCZOS-downsample for razor-sharp anti-aliasing


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def lerp_rgb(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    return (
        int(round(lerp(c1[0], c2[0], t))),
        int(round(lerp(c1[1], c2[1], t))),
        int(round(lerp(c1[2], c2[2], t))),
    )


def make_diagonal_gradient(size: int, stops: list[tuple[float, tuple[int, int, int]]]) -> Image.Image:
    # Fast low-res gradient upscaled smoothly
    grid = 256
    img = Image.new("RGBA", (grid, grid))
    px = img.load()
    denom = float((grid - 1) * 2)
    for y in range(grid):
        for x in range(grid):
            t = (x + y) / denom
            color = stops[-1][1]
            for i in range(len(stops) - 1):
                t0, c0 = stops[i]
                t1, c1 = stops[i + 1]
                if t0 <= t <= t1:
                    local_t = (t - t0) / max(1e-6, (t1 - t0))
                    color = lerp_rgb(c0, c1, local_t)
                    break
            px[x, y] = (*color, 255)
    return img.resize((size, size), Image.Resampling.BICUBIC)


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
    """Build a perfectly smooth C1-continuous location pin silhouette."""
    # Exact symmetrical cubic Bezier curves (radius=206, center=(512, 412), tip=(512, 742))
    k = 0.55228475 * 206.0
    p_top = (tx(512), ty(206))
    p_left = (tx(306), ty(412))
    p_right = (tx(718), ty(412))
    p_tip_l = (tx(502), ty(737))
    p_tip = (tx(512), ty(744))
    p_tip_r = (tx(522), ty(737))

    pts = []
    # Top -> Left quarter circle
    pts.extend(cubic_bezier(p_top, (tx(512 - k), ty(206)), (tx(306), ty(412 - k)), p_left, 48))
    # Left -> Tip (vertical tangent at p_left for seamless C1 join!)
    pts.extend(cubic_bezier(p_left, (tx(306), ty(548)), (tx(434), ty(686)), p_tip_l, 48)[1:])
    # Rounded tip
    pts.extend(cubic_bezier(p_tip_l, (tx(508), ty(742)), (tx(516), ty(742)), p_tip_r, 12)[1:])
    # Tip -> Right (vertical tangent at p_right)
    pts.extend(cubic_bezier(p_tip_r, (tx(590), ty(686)), (tx(718), ty(548)), p_right, 48)[1:])
    # Right -> Top quarter circle
    pts.extend(cubic_bezier(p_right, (tx(718), ty(412 - k)), (tx(512 + k), ty(206)), p_top, 48)[1:])
    return pts


def render_icon(variant: str = "light", size: int = 1024, inset_scale: float = 1.0) -> Image.Image:
    s = SUPERSAMPLE
    scale = (s / 1024.0) * inset_scale
    offset = (s - s * inset_scale) / 2.0

    def tx(x: float) -> float:
        return offset + x * scale

    def ty(y: float) -> float:
        return offset + y * scale

    def tr(r: float) -> float:
        return r * scale

    if variant == "light":
        base = make_diagonal_gradient(s, [(0.0, (13, 148, 136)), (0.52, (21, 94, 117)), (1.0, (49, 46, 129))])
        glow_color = (45, 212, 191)
        outer_ring_fill = (45, 212, 191, 18)
        outer_ring_stroke = (94, 234, 212, 82)
        inner_ring_fill = (45, 212, 191, 32)
        inner_ring_stroke = (153, 246, 228, 135)
        pin_fill = (255, 255, 255, 255)
        core_outer = (13, 148, 136, 255)
        core_inner = (94, 234, 212, 255)
        core_dot = (255, 255, 255, 242)
        beacon1 = (94, 234, 212, 255)
        beacon1_stroke = (255, 255, 255, 255)
        beacon2 = (165, 180, 252, 255)
    elif variant == "dark":
        base = make_diagonal_gradient(s, [(0.0, (11, 17, 32)), (0.55, (19, 28, 49)), (1.0, (30, 27, 75))])
        glow_color = (45, 212, 191)
        outer_ring_fill = (45, 212, 191, 14)
        outer_ring_stroke = (45, 212, 191, 92)
        inner_ring_fill = (45, 212, 191, 28)
        inner_ring_stroke = (94, 234, 212, 148)
        pin_fill = (45, 212, 191, 255)
        core_outer = (11, 17, 32, 255)
        core_inner = (153, 246, 228, 255)
        core_dot = (255, 255, 255, 255)
        beacon1 = (94, 234, 212, 255)
        beacon1_stroke = (11, 17, 32, 255)
        beacon2 = (129, 140, 248, 255)
    else:  # tinted (monochrome grayscale on dark slate for iOS 18 tinted icons)
        base = make_diagonal_gradient(s, [(0.0, (38, 44, 58)), (1.0, (18, 22, 32))])
        glow_color = (220, 225, 235)
        outer_ring_fill = (255, 255, 255, 14)
        outer_ring_stroke = (255, 255, 255, 85)
        inner_ring_fill = (255, 255, 255, 26)
        inner_ring_stroke = (255, 255, 255, 145)
        pin_fill = (255, 255, 255, 255)
        core_outer = (32, 38, 50, 255)
        core_inner = (210, 216, 226, 255)
        core_dot = (255, 255, 255, 255)
        beacon1 = (240, 244, 248, 255)
        beacon1_stroke = (32, 38, 50, 255)
        beacon2 = (200, 208, 220, 255)

    # Soft radial radar glow layer
    glow_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    gdraw = ImageDraw.Draw(glow_layer)
    cx, cy = tx(512), ty(548)
    gdraw.ellipse((cx - tr(360), cy - tr(360), cx + tr(360), cy + tr(360)), fill=(*glow_color, 95))
    glow_layer = glow_layer.filter(ImageFilter.GaussianBlur(radius=tr(110)))
    base = Image.alpha_composite(base, glow_layer)

    # Radar rings + orbiting friend beacons
    overlay = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)

    for r_val, fill_c, stroke_c in [
        (356, outer_ring_fill, outer_ring_stroke),
        (244, inner_ring_fill, inner_ring_stroke),
    ]:
        r = tr(r_val)
        odraw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=fill_c, outline=stroke_c, width=max(2, int(round(tr(10)))))

    # Orbiting beacon 1 (top-right on outer ring)
    b1x, b1y = tx(764), ty(296)
    odraw.ellipse((b1x - tr(38), b1y - tr(38), b1x + tr(38), b1y + tr(38)), fill=(*glow_color, 64))
    odraw.ellipse((b1x - tr(22), b1y - tr(22), b1x + tr(22), b1y + tr(22)), fill=beacon1, outline=beacon1_stroke, width=max(2, int(round(tr(6)))))

    # Orbiting beacon 2 (bottom-left on outer ring)
    b2x, b2y = tx(242), ty(686)
    odraw.ellipse((b2x - tr(26), b2y - tr(26), b2x + tr(26), b2y + tr(26)), fill=(beacon2[0], beacon2[1], beacon2[2], 70))
    odraw.ellipse((b2x - tr(15), b2y - tr(15), b2x + tr(15), b2y + tr(15)), fill=beacon2, outline=beacon1_stroke, width=max(2, int(round(tr(5)))))

    # Ground pulse ellipse under pin tip
    px_c, py_tip = tx(512), ty(762)
    odraw.ellipse((px_c - tr(90), py_tip - tr(28), px_c + tr(90), py_tip + tr(28)), fill=(*glow_color, 65))
    odraw.ellipse((px_c - tr(46), py_tip - tr(14), px_c + tr(46), py_tip + tr(14)), fill=(*glow_color, 130))

    base = Image.alpha_composite(base, overlay)

    # Pin drop shadow
    pin_pts = draw_pin_polygon(tx, ty)
    shadow_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    sdraw = ImageDraw.Draw(shadow_layer)
    shifted = [(x, y + tr(22)) for (x, y) in pin_pts]
    sdraw.polygon(shifted, fill=(11, 17, 32, 108))
    shadow_layer = shadow_layer.filter(ImageFilter.GaussianBlur(radius=tr(26)))
    base = Image.alpha_composite(base, shadow_layer)

    # Crisp location pin + clean minimal inner core
    pin_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    pdraw = ImageDraw.Draw(pin_layer)
    pdraw.polygon(pin_pts, fill=pin_fill)

    pcx, pcy = tx(512), ty(412)
    r_outer = tr(86)
    r_inner = tr(44)
    pdraw.ellipse((pcx - r_outer, pcy - r_outer, pcx + r_outer, pcy + r_outer), fill=core_outer)
    pdraw.ellipse((pcx - r_inner, pcy - r_inner, pcx + r_inner, pcy + r_inner), fill=core_inner)

    base = Image.alpha_composite(base, pin_layer)
    return base.resize((size, size), Image.Resampling.LANCZOS)


def make_round_mask(img: Image.Image) -> Image.Image:
    size = img.size[0]
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def make_squircle_mask(img: Image.Image) -> Image.Image:
    size = img.size[0]
    mask = Image.new("L", (size, size), 0)
    r = int(round(size * 0.225))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size - 1, size - 1), radius=r, fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def main() -> None:
    master_dir = REPO_ROOT / "assets" / "icon"
    ios_appicon = REPO_ROOT / "ios" / "Sanka" / "Resources" / "Assets.xcassets" / "AppIcon.appiconset"
    android_res = REPO_ROOT / "android" / "app" / "src" / "main" / "res"
    web_static = REPO_ROOT / "backend" / "internal" / "web" / "static"

    for p in [master_dir, ios_appicon, web_static]:
        p.mkdir(parents=True, exist_ok=True)

    # 1. Master 1024px icons (RGB for iOS App Store compliance: no alpha channel on AppIcon)
    light_1024 = render_icon("light", 1024)
    dark_1024 = render_icon("dark", 1024)
    tinted_1024 = render_icon("tinted", 1024)

    light_1024.convert("RGB").save(master_dir / "sanka-icon-1024.png", "PNG", optimize=True)
    dark_1024.convert("RGB").save(master_dir / "sanka-icon-dark-1024.png", "PNG", optimize=True)

    # 2. iOS / iPadOS AppIcon.appiconset (universal 1024 light + dark + tinted)
    light_1024.convert("RGB").save(ios_appicon / "AppIcon.png", "PNG", optimize=True)
    dark_1024.convert("RGB").save(ios_appicon / "AppIcon-Dark.png", "PNG", optimize=True)
    tinted_1024.convert("RGB").save(ios_appicon / "AppIcon-Tinted.png", "PNG", optimize=True)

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

    # Root Assets.xcassets Contents.json
    (ios_appicon.parent / "Contents.json").write_text(
        json.dumps({"info": {"author": "xcode", "version": 1}}, indent=2) + "\n", encoding="utf-8"
    )

    # 3. Android mipmap PNG fallbacks (squircle + round)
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
        resized = light_1024.resize((px, px), Image.Resampling.LANCZOS)
        make_squircle_mask(resized).save(target / "ic_launcher.png", "PNG", optimize=True)
        make_round_mask(resized).save(target / "ic_launcher_round.png", "PNG", optimize=True)

    # 4. Web Invite Portal favicons & Apple Touch Icon
    make_squircle_mask(light_1024.resize((180, 180), Image.Resampling.LANCZOS)).save(
        web_static / "apple-touch-icon.png", "PNG", optimize=True
    )
    make_squircle_mask(light_1024.resize((64, 64), Image.Resampling.LANCZOS)).save(
        web_static / "favicon-64.png", "PNG", optimize=True
    )
    (web_static / "sanka-icon.svg").write_text(
        (master_dir / "sanka-icon.svg").read_text(encoding="utf-8"), encoding="utf-8"
    )

    print("Generated Sanka app icons for iOS/iPadOS, Android, and Web.")


if __name__ == "__main__":
    main()
