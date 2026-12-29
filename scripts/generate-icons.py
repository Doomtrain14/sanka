#!/usr/bin/env python3
"""Render launcher, alternate app icons, in-app marks, and web icons for Sanka.

Master design: Two-Toned + Framed Pin Ring over a full-bleed diagonal gradient plate.
- Default palette: Coral (#FF735D -> #C91E48)
- Light mode: Pure white (#FFFFFF) framed pin ring & S, with 34% white two-toned notch pills.
- Dark mode:  Deep obsidian (#0F172A) framed pin ring & S, with 34% obsidian two-toned notch pills
              over a dark-calibrated vibrant background plate.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from io import BytesIO
from pathlib import Path

from PIL import Image
from playwright.sync_api import Page, sync_playwright

ROOT = Path(__file__).resolve().parent.parent
MASTER = ROOT / "assets" / "icon"
IOS = ROOT / "ios" / "Sanka" / "Resources" / "Assets.xcassets"
ANDROID = ROOT / "android" / "app" / "src" / "main" / "res"
WEB = ROOT / "backend" / "internal" / "web" / "static"

PIN_RING_D = (
    "M32 1C18 1 7 12 7 26c0 13 12 26 22 34q3 2.5 6 0"
    "c10-8 22-21 22-34C57 12 46 1 32 1Z"
)
S_RIBBON_D = (
    "M54 18H32a6 6 0 0 0 0 12h23c-2 11-12 21-21 29q-2 1.7-4 0"
    "L17 46h15a6 6 0 0 0 0-12H10a26 26 0 0 1-1.3-8"
    "C8.7 13 19 2.5 32 2.5 42.3 2.5 51 9 54 18Z"
)
PILL_TOP_D = "M32 19.6H54.55C55.34 22.4 55.65 25.47 55.24 28.4H32a4.4 4.4 0 0 1 0-8.8Z"
PILL_BOT_D = "M32 35.6a4.4 4.4 0 0 1 0 8.8H15.78C13.63 41.51 11.83 38.58 10.6 35.6Z"

LIGHT_INK = "#FFFFFF"
DARK_INK = "#0F172A"


@dataclass(frozen=True)
class IconPreset:
    key: str
    name: str
    ios_set_name: str
    light_start: str
    light_end: str
    dark_start: str
    dark_end: str


PRESETS: list[IconPreset] = [
    IconPreset("coral", "Coral", "AppIcon", "#FF735D", "#C91E48", "#FF7D69", "#DC2F4A"),
    IconPreset("green", "Green", "AppIconGreen", "#3AE874", "#16A34A", "#3AE874", "#16A34A"),
    IconPreset("emerald", "Emerald", "AppIconEmerald", "#10B981", "#047857", "#34D399", "#059669"),
    IconPreset("teal", "Teal", "AppIconTeal", "#14B8A6", "#0F766E", "#2DD4BF", "#0D9488"),
    IconPreset("purple", "Purple", "AppIconPurple", "#8B6CF6", "#665CAC", "#A78BFA", "#7C3AED"),
    IconPreset("blue", "Blue", "AppIconBlue", "#448AFF", "#2563EB", "#60A5FA", "#3B82F6"),
    IconPreset("amber", "Amber", "AppIconAmber", "#F59E0B", "#EA580C", "#FBBF24", "#F59E0B"),
    IconPreset("slate", "Obsidian", "AppIconSlate", "#334155", "#0F172A", "#CBD5E1", "#94A3B8"),
]


def mark_group_svg(ink: str, shadow: bool = False) -> str:
    shadow_layer = ""
    if shadow:
        shadow_layer = (
            f'    <g transform="translate(0 1.2)" opacity="0.14">\n'
            f'      <path fill="none" stroke="#000000" stroke-width="3.2" stroke-linejoin="round" d="{PIN_RING_D}"/>\n'
            f'      <g transform="translate(32 30.5) scale(0.84) translate(-32 -30.5)">\n'
            f'        <path fill="#000000" d="{S_RIBBON_D}"/>\n'
            f"      </g>\n"
            f"    </g>\n"
        )
    return (
        f"{shadow_layer}"
        f'    <path fill="none" stroke="{ink}" stroke-width="3.2" stroke-linejoin="round" d="{PIN_RING_D}"/>\n'
        f'    <g transform="translate(32 30.5) scale(0.84) translate(-32 -30.5)">\n'
        f'      <path fill="{ink}" d="{S_RIBBON_D}"/>\n'
        f'      <path fill="{ink}" fill-opacity="0.34" d="{PILL_TOP_D}"/>\n'
        f'      <path fill="{ink}" fill-opacity="0.34" d="{PILL_BOT_D}"/>\n'
        f"    </g>\n"
    )


def standalone_mark_svg(ink: str) -> str:
    """Transparent 64x64 Two-Toned + Framed Pin Ring mark centered with balanced stroke padding."""
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="1024" height="1024" shape-rendering="geometricPrecision">\n'
        '  <g transform="translate(32 32) scale(0.91) translate(-32 -31.1)">\n'
        f"{mark_group_svg(ink, shadow=False)}"
        "  </g>\n"
        "</svg>\n"
    )


def plate_icon_svg(start_hex: str, end_hex: str, ink: str, rx: float, shadow: bool) -> str:
    """Full icon on a 120x120 diagonal gradient plate (rx=0 for opaque square, rx=27 squircle, rx=60 round)."""
    rx_attr = f' rx="{rx:g}"' if rx > 0 else ""
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" width="1024" height="1024" shape-rendering="geometricPrecision">\n'
        "  <defs>\n"
        '    <linearGradient id="bg" x1="0.2" y1="0" x2="0.8" y2="1">\n'
        f'      <stop offset="0%" stop-color="{start_hex}"/>\n'
        f'      <stop offset="100%" stop-color="{end_hex}"/>\n'
        "    </linearGradient>\n"
        "  </defs>\n"
        f'  <rect width="120" height="120"{rx_attr} fill="url(#bg)"/>\n'
        '  <g transform="translate(60 60) scale(1.36) translate(-32 -31.1)">\n'
        f"{mark_group_svg(ink, shadow=shadow)}"
        "  </g>\n"
        "</svg>\n"
    )


def render_svg(page: Page, svg: str) -> Image.Image:
    page.set_content("<style>body{margin:0}svg{display:block;width:100%;height:auto}</style>" + svg)
    return Image.open(BytesIO(page.screenshot(omit_background=True))).convert("RGBA")


def resize(image: Image.Image, size: int) -> Image.Image:
    return image.resize((size, size), Image.Resampling.LANCZOS)


def write_ios_appiconset(set_dir: Path, name: str, light_img: Image.Image, dark_img: Image.Image, tinted_img: Image.Image) -> None:
    set_dir.mkdir(parents=True, exist_ok=True)
    light_file = f"{name}.png"
    dark_file = f"{name}-Dark.png"
    tinted_file = f"{name}-Tinted.png"

    resize(light_img, 1024).convert("RGB").save(set_dir / light_file, optimize=True, compress_level=9)
    resize(dark_img, 1024).convert("RGB").save(set_dir / dark_file, optimize=True, compress_level=9)
    resize(tinted_img, 1024).save(set_dir / tinted_file, optimize=True, compress_level=9)

    contents = {
        "images": [
            {"filename": light_file, "idiom": "universal", "platform": "ios", "size": "1024x1024"},
            {
                "appearances": [{"appearance": "luminosity", "value": "dark"}],
                "filename": dark_file,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [{"appearance": "luminosity", "value": "tinted"}],
                "filename": tinted_file,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
        ],
        "info": {"author": "xcode", "version": 1},
    }
    (set_dir / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")


def write_ios_forced_appiconset(set_dir: Path, name: str, img: Image.Image, tinted_img: Image.Image) -> None:
    """Writes an iOS appiconset whose Light and Dark luminosity slots both render the same forced image."""
    set_dir.mkdir(parents=True, exist_ok=True)
    base_file = f"{name}.png"
    dark_file = f"{name}-Dark.png"
    tinted_file = f"{name}-Tinted.png"

    rgb = resize(img, 1024).convert("RGB")
    rgb.save(set_dir / base_file, optimize=True, compress_level=9)
    rgb.save(set_dir / dark_file, optimize=True, compress_level=9)
    resize(tinted_img, 1024).save(set_dir / tinted_file, optimize=True, compress_level=9)

    contents = {
        "images": [
            {"filename": base_file, "idiom": "universal", "platform": "ios", "size": "1024x1024"},
            {
                "appearances": [{"appearance": "luminosity", "value": "dark"}],
                "filename": dark_file,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [{"appearance": "luminosity", "value": "tinted"}],
                "filename": tinted_file,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
        ],
        "info": {"author": "xcode", "version": 1},
    }
    (set_dir / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")


def write_ios_imageset(set_dir: Path, filename: str, img: Image.Image, dark_filename: str | None = None, dark_img: Image.Image | None = None) -> None:
    set_dir.mkdir(parents=True, exist_ok=True)
    img.save(set_dir / filename)
    images: list[dict[str, object]] = [{"filename": filename, "idiom": "universal", "scale": "1x"}]
    if dark_filename and dark_img is not None:
        dark_img.save(set_dir / dark_filename)
        images.append(
            {
                "appearances": [{"appearance": "luminosity", "value": "dark"}],
                "filename": dark_filename,
                "idiom": "universal",
                "scale": "1x",
            }
        )
    contents = {"images": images, "info": {"author": "xcode", "version": 1}}
    (set_dir / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")


def write_android_bg_xml(path: Path, start_hex: str, end_hex: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        "    <gradient\n"
        '        android:type="linear"\n'
        '        android:angle="315"\n'
        f'        android:startColor="{start_hex}"\n'
        f'        android:endColor="{end_hex}" />\n'
        "</shape>\n"
    )
    path.write_text(xml, encoding="utf-8")


def write_android_adaptive_xml(path: Path, bg_drawable: str, fg_drawable: str = "ic_launcher_foreground") -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f'    <background android:drawable="@drawable/{bg_drawable}" />\n'
        f'    <foreground android:drawable="@drawable/{fg_drawable}" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n"
    )
    path.write_text(xml, encoding="utf-8")


def main() -> None:
    default = PRESETS[0]  # Coral

    # Master SVGs (Coral squircle light + dark, plus transparent white monochrome mark)
    master_light_svg = plate_icon_svg(default.light_start, default.light_end, LIGHT_INK, rx=27, shadow=True)
    master_dark_svg = plate_icon_svg(default.dark_start, default.dark_end, DARK_INK, rx=27, shadow=False)
    master_mono_svg = standalone_mark_svg(LIGHT_INK)
    master_dark_mark_svg = standalone_mark_svg(DARK_INK)

    (MASTER / "sanka-icon.svg").write_text(master_light_svg, encoding="utf-8")
    (MASTER / "sanka-icon-dark.svg").write_text(master_dark_svg, encoding="utf-8")
    (MASTER / "sanka-icon-monochrome.svg").write_text(master_mono_svg, encoding="utf-8")

    (WEB / "sanka-icon.svg").write_text(master_light_svg, encoding="utf-8")
    (WEB / "sanka-mark.svg").write_text(master_light_svg, encoding="utf-8")
    (WEB / "sanka-mark-dark.svg").write_text(master_dark_svg, encoding="utf-8")

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        page = browser.new_page(viewport={"width": 1024, "height": 1024}, offline=True)

        # Standalone transparent marks (white for light mode / tinted, dark obsidian for dark mode)
        white_mark = render_svg(page, master_mono_svg)
        dark_mark = render_svg(page, master_dark_mark_svg)

        # Tinted plate for iOS 18+ Tinted Home Screen icons (centered cleanly at 74% fill)
        tinted_plate = Image.new("RGBA", (1024, 1024), (0, 0, 0, 0))
        tinted_plate.alpha_composite(resize(white_mark, 760), (132, 132))

        # Default Coral squircle + round icons for web, master PNGs, and Android legacy mipmaps
        coral_squircle_light = render_svg(page, master_light_svg)
        coral_squircle_dark = render_svg(page, master_dark_svg)
        coral_round_light = render_svg(
            page,
            plate_icon_svg(default.light_start, default.light_end, LIGHT_INK, rx=60, shadow=True),
        )

        # Render all 8 iOS AppIcon sets: Auto (Light+Dark), Forced Light, and Forced Dark
        coral_square_light: Image.Image | None = None
        for preset in PRESETS:
            sq_light = render_svg(
                page,
                plate_icon_svg(preset.light_start, preset.light_end, LIGHT_INK, rx=0, shadow=True),
            )
            sq_dark = render_svg(
                page,
                plate_icon_svg(preset.dark_start, preset.dark_end, DARK_INK, rx=0, shadow=False),
            )
            if preset.key == default.key:
                coral_square_light = sq_light
            write_ios_appiconset(
                IOS / f"{preset.ios_set_name}.appiconset",
                preset.ios_set_name,
                sq_light,
                sq_dark,
                tinted_plate,
            )
            forced_base = "AppIconCoral" if preset.key == "coral" else preset.ios_set_name
            write_ios_forced_appiconset(
                IOS / f"{forced_base}Light.appiconset",
                f"{forced_base}Light",
                sq_light,
                tinted_plate,
            )
            write_ios_forced_appiconset(
                IOS / f"{forced_base}Dark.appiconset",
                f"{forced_base}Dark",
                sq_dark,
                tinted_plate,
            )

        browser.close()

    assert coral_square_light is not None

    # Master 1024px PNGs
    resize(coral_squircle_light, 1024).save(MASTER / "sanka-icon-1024.png")
    resize(coral_squircle_dark, 1024).save(MASTER / "sanka-icon-dark-1024.png")

    # iOS in-app mark imagesets
    write_ios_imageset(
        IOS / "SankaMark.imageset",
        "SankaMark.png",
        resize(coral_squircle_light, 512),
        dark_filename="SankaMark-Dark.png",
        dark_img=resize(coral_squircle_dark, 512),
    )
    write_ios_imageset(IOS / "SankaMarkWhite.imageset", "SankaMarkWhite.png", resize(white_mark, 512))
    write_ios_imageset(IOS / "SankaMarkDark.imageset", "SankaMarkDark.png", resize(dark_mark, 512))

    # Android drawable-nodpi marks
    nodpi = ANDROID / "drawable-nodpi"
    nodpi.mkdir(parents=True, exist_ok=True)
    resize(coral_squircle_light, 512).save(nodpi / "sanka_logo.png")
    resize(white_mark, 512).save(nodpi / "sanka_logo_white.png")
    resize(dark_mark, 512).save(nodpi / "sanka_logo_dark.png")
    resize(white_mark, 512).save(nodpi / "sanka_logo_monochrome.png")

    # Android adaptive icon foregrounds (light = white mark, night = dark obsidian mark)
    fg_light_xml = (
        '<inset xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:drawable="@drawable/sanka_logo_white"\n'
        '    android:inset="22%" />\n'
    )
    fg_dark_xml = (
        '<inset xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:drawable="@drawable/sanka_logo_dark"\n'
        '    android:inset="22%" />\n'
    )
    mono_xml = (
        '<inset xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:drawable="@drawable/sanka_logo_monochrome"\n'
        '    android:inset="22%" />\n'
    )
    (ANDROID / "drawable" / "ic_launcher_foreground.xml").write_text(fg_light_xml, encoding="utf-8")
    (ANDROID / "drawable" / "ic_launcher_fg_light.xml").write_text(fg_light_xml, encoding="utf-8")
    (ANDROID / "drawable" / "ic_launcher_fg_dark.xml").write_text(fg_dark_xml, encoding="utf-8")
    (ANDROID / "drawable-night").mkdir(parents=True, exist_ok=True)
    (ANDROID / "drawable-night" / "ic_launcher_foreground.xml").write_text(fg_dark_xml, encoding="utf-8")
    (ANDROID / "drawable" / "ic_launcher_monochrome.xml").write_text(mono_xml, encoding="utf-8")

    # Android gradient backgrounds & adaptive icon XMLs for all 8 presets (Auto, Forced Light, Forced Dark)
    write_android_bg_xml(ANDROID / "drawable" / "ic_launcher_background.xml", default.light_start, default.light_end)
    write_android_bg_xml(ANDROID / "drawable-night" / "ic_launcher_background.xml", default.dark_start, default.dark_end)
    write_android_adaptive_xml(ANDROID / "mipmap-anydpi-v26" / "ic_launcher.xml", "ic_launcher_background")
    write_android_adaptive_xml(ANDROID / "mipmap-anydpi-v26" / "ic_launcher_round.xml", "ic_launcher_background")

    for preset in PRESETS:
        bg_name = f"ic_launcher_bg_{preset.key}"
        write_android_bg_xml(ANDROID / "drawable" / f"{bg_name}.xml", preset.light_start, preset.light_end)
        write_android_bg_xml(ANDROID / "drawable-night" / f"{bg_name}.xml", preset.dark_start, preset.dark_end)
        write_android_adaptive_xml(ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}.xml", bg_name)
        write_android_adaptive_xml(ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}_round.xml", bg_name)

        # Explicit forced-Light and forced-Dark adaptive icons (never flip on system night mode)
        write_android_bg_xml(ANDROID / "drawable" / f"{bg_name}_light.xml", preset.light_start, preset.light_end)
        write_android_bg_xml(ANDROID / "drawable" / f"{bg_name}_dark.xml", preset.dark_start, preset.dark_end)
        write_android_adaptive_xml(
            ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}_light.xml",
            f"{bg_name}_light",
            "ic_launcher_fg_light",
        )
        write_android_adaptive_xml(
            ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}_light_round.xml",
            f"{bg_name}_light",
            "ic_launcher_fg_light",
        )
        write_android_adaptive_xml(
            ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}_dark.xml",
            f"{bg_name}_dark",
            "ic_launcher_fg_dark",
        )
        write_android_adaptive_xml(
            ANDROID / "mipmap-anydpi-v26" / f"ic_launcher_{preset.key}_dark_round.xml",
            f"{bg_name}_dark",
            "ic_launcher_fg_dark",
        )

    # Android legacy density mipmaps (Coral default)
    for density, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        resize(coral_squircle_light, size).save(ANDROID / f"mipmap-{density}" / "ic_launcher.png")
        resize(coral_round_light, size).save(ANDROID / f"mipmap-{density}" / "ic_launcher_round.png")

    # Web icons (apple-touch-icon opaque square, favicon, light + dark supersampled marks)
    resize(coral_square_light, 180).convert("RGB").save(WEB / "apple-touch-icon.png")
    resize(coral_squircle_light, 64).save(WEB / "favicon-64.png")
    resize(coral_squircle_light, 48).save(WEB / "favicon.ico", format="ICO", sizes=[(16, 16), (32, 32), (48, 48)])
    for size in (26, 30, 34, 52):
        resize(coral_squircle_light, size).save(WEB / f"sanka-mark-{size}.png")
        resize(coral_squircle_dark, size).save(WEB / f"sanka-mark-dark-{size}.png")

    print(f"Generated {len(PRESETS)} icon presets across master, iOS, Android, and Web.")


if __name__ == "__main__":
    main()
