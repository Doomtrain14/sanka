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
    """Build a bold, larger smooth C1-continuous rounded-tip location pin silhouette (y=112..904)."""
    r = 282.0
    cy = 394.0
    top_y = cy - r  # 112
    k = 0.55228475 * r

    p_top = (tx(512), ty(top_y))
    p_left = (tx(512 - r), ty(cy))
    p_right = (tx(512 + r), ty(cy))
    p_tip_l = (tx(496), ty(896))
    p_tip_r = (tx(528), ty(896))

    pts = []
    pts.extend(cubic_bezier(p_top, (tx(512 - k), ty(top_y)), (tx(512 - r), ty(cy - k)), p_left, 56))
    pts.extend(cubic_bezier(p_left, (tx(512 - r), ty(582)), (tx(396), ty(796)), p_tip_l, 56)[1:])
    pts.extend(cubic_bezier(p_tip_l, (tx(505), ty(906)), (tx(519), ty(906)), p_tip_r, 16)[1:])
    pts.extend(cubic_bezier(p_tip_r, (tx(628), ty(796)), (tx(512 + r), ty(582)), p_right, 56)[1:])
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


def draw_s_cutout_mask(s: int, tx, ty, tr) -> Image.Image:
    """Carve two silky rounded stadium channels into the pin so the solid pin forms a bold letter 'S'."""
    pin_pts = draw_pin_polygon(tx, ty)
    mask = Image.new("L", (s, s), 0)
    mdraw = ImageDraw.Draw(mask)
    mdraw.polygon(pin_pts, fill=255)

    # Seamless stadium/pill cutout for upper-right S gap (circle + matching-height rect -> zero jagged corners!)
    ux, uy, ur = tx(512), ty(338), tr(72)
    mdraw.rounded_rectangle((ux - ur, uy - ur, tx(880), uy + ur), radius=ur, fill=0)

    # Seamless stadium/pill cutout for lower-left S gap
    lx, ly, lr = tx(512), ty(568), tr(66)
    mdraw.rounded_rectangle((tx(140), ly - lr, lx + lr, ly + lr), radius=lr, fill=0)

    return mask


def render_icon(variant: str = "transparent", size: int = 1024, inset_scale: float = 0.94) -> Image.Image:
    """
    Original S-Pin icon: stylized letter 'S' forming the Coral-Red (#EA4335) map pin,
    boldly larger than the subtle radar circles behind it. OS supplies the background.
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
        ring1 = (105, 162, 255, 92)
        ring2 = (255, 107, 94, 76)
        beacon1 = (105, 162, 255, 255)
        beacon2 = (251, 191, 36, 255)
        anchor = (234, 67, 53, 76)
        core = (105, 162, 255, 255)
    elif variant == "tinted_transparent":
        pin_grad = make_vertical_gradient(s, (255, 255, 255), (235, 238, 244), (212, 218, 228))
        ring1 = (255, 255, 255, 85)
        ring2 = (255, 255, 255, 110)
        beacon1 = (255, 255, 255, 255)
        beacon2 = (230, 234, 240, 255)
        anchor = (255, 255, 255, 72)
        core = (255, 255, 255, 255)
    else:
        pin_grad = make_vertical_gradient(s, (242, 92, 80), (234, 67, 53), (209, 52, 38))
        ring1 = (68, 138, 255, 66)
        ring2 = (234, 67, 53, 52)
        beacon1 = (68, 138, 255, 255)
        beacon2 = (245, 158, 11, 255)
        anchor = (234, 67, 53, 52)
        core = (68, 138, 255, 255)

    # 1. Smaller concentric radar circles tucked BEHIND the larger S-Pin (pin breaks cleanly outside!)
    overlay = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)
    rcx, rcy = tx(512), ty(520)
    for r_val, stroke_c, w_val in [(306, ring1, 14), (218, ring2, 12)]:
        r = tr(r_val)
        odraw.ellipse((rcx - r, rcy - r, rcx + r, rcy + r), outline=stroke_c, width=max(2, int(round(tr(w_val)))))

    # Orbiting friend beacons positioned cleanly clear of the S gaps
    b1x, b1y = tx(808), ty(444)
    odraw.ellipse((b1x - tr(28), b1y - tr(28), b1x + tr(28), b1y + tr(28)), fill=(beacon1[0], beacon1[1], beacon1[2], 52))
    odraw.ellipse((b1x - tr(16), b1y - tr(16), b1x + tr(16), b1y + tr(16)), fill=beacon1)

    b2x, b2y = tx(232), ty(652)
    odraw.ellipse((b2x - tr(22), b2y - tr(22), b2x + tr(22), b2y + tr(22)), fill=(beacon2[0], beacon2[1], beacon2[2], 54))
    odraw.ellipse((b2x - tr(12), b2y - tr(12), b2x + tr(12), b2y + tr(12)), fill=beacon2)

    # Soft ground pulse under pin tip
    ax, ay = tx(512), ty(922)
    odraw.ellipse((ax - tr(96), ay - tr(22), ax + tr(96), ay + tr(22)), fill=anchor)
    odraw.ellipse((ax - tr(46), ay - tr(10), ax + tr(46), ay + tr(10)), fill=(anchor[0], anchor[1], anchor[2], 85))

    base = Image.alpha_composite(base, overlay)

    # 2. Bold Coral-Red S-Pin (larger than the circles behind it)
    s_pin_mask = draw_s_cutout_mask(s, tx, ty, tr)

    if variant in ("light_plate", "transparent"):
        # Soft drop shadow matching the S-Pin silhouette without tinting the cutouts
        shadow_raw = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        shadow_fill = Image.new("RGBA", (s, s), (209, 52, 38, 44))
        shadow_raw.paste(shadow_fill, (0, int(round(tr(14)))), s_pin_mask)
        shadow_raw = shadow_raw.filter(ImageFilter.GaussianBlur(radius=tr(18)))
        base = Image.alpha_composite(base, shadow_raw)

    pin_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    pin_layer.paste(pin_grad, (0, 0), s_pin_mask)

    # Live Piks-Blue beacon dot centered in the upper eye of the 'S'
    pdraw = ImageDraw.Draw(pin_layer)
    ux, uy, r_core = tx(512), ty(338), tr(42)
    pdraw.ellipse((ux - r_core, uy - r_core, ux + r_core, uy + r_core), fill=core)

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

    # 3b. Crash-proof transparent PNG logo for Compose OnboardingScreen (avoids adaptive-icon painterResource crash)
    nodpi = android_res / "drawable-nodpi"
    nodpi.mkdir(parents=True, exist_ok=True)
    transparent_1024.resize((256, 256), Image.Resampling.LANCZOS).save(
        nodpi / "sanka_logo.png", "PNG", optimize=True
    )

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
