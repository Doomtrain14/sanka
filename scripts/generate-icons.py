#!/usr/bin/env python3
"""Render launcher, in-app and web icons from the shared Sanka SVG."""

from io import BytesIO
from pathlib import Path
from xml.etree import ElementTree

from PIL import Image
from playwright.sync_api import Page, sync_playwright

ROOT = Path(__file__).resolve().parent.parent
MASTER = ROOT / "assets" / "icon"
IOS = ROOT / "ios" / "Sanka" / "Resources" / "Assets.xcassets"
ANDROID = ROOT / "android" / "app" / "src" / "main" / "res"
WEB = ROOT / "backend" / "internal" / "web" / "static"


def render(page: Page, svg: str) -> Image.Image:
    page.set_content("<style>body{margin:0}svg{display:block;width:100%;height:auto}</style>" + svg)
    return Image.open(BytesIO(page.screenshot(omit_background=True))).convert("RGBA")


def resize(image: Image.Image, size: int) -> Image.Image:
    return image.resize((size, size), Image.Resampling.LANCZOS)


def launcher(image: Image.Image, opaque: bool = False) -> Image.Image:
    plate = Image.new("RGBA", (1024, 1024), "white" if opaque else (0, 0, 0, 0))
    plate.alpha_composite(resize(image, 800), (112, 112))
    return plate.convert("RGB") if opaque else plate


def main() -> None:
    svg = (MASTER / "sanka-icon.svg").read_text(encoding="utf-8")
    for target in (MASTER / "sanka-icon-dark.svg", WEB / "sanka-icon.svg", WEB / "sanka-mark.svg"):
        target.write_text(svg, encoding="utf-8")

    # Themed icons need transparent gaps rather than a solid white pin silhouette.
    root_el = ElementTree.fromstring(svg)
    paths = [
        p.attrib["d"]
        for p in root_el.findall(".//{*}path")
        if p.attrib.get("data-mono") == "1"
    ]
    mono = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" fill="white">\n'
    mono += '  <g transform="translate(32 31) scale(.93) translate(-32 -31)"><g transform="translate(32 27.6) scale(.974) translate(-32 -27.6)">\n'
    mono += "".join(f'    <path d="{d}"/>\n' for d in paths)
    mono += "  </g></g>\n</svg>\n"
    (MASTER / "sanka-icon-monochrome.svg").write_text(mono, encoding="utf-8")

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        page = browser.new_page(viewport={"width": 2048, "height": 2048}, offline=True)
        mark = render(page, svg)
        tinted = render(page, mono)
        browser.close()

    light = launcher(mark, opaque=True)
    dark = launcher(mark)
    resize(mark, 1024).save(MASTER / "sanka-icon-1024.png")
    dark.save(MASTER / "sanka-icon-dark-1024.png")
    light.save(IOS / "AppIcon.appiconset" / "AppIcon.png")
    dark.save(IOS / "AppIcon.appiconset" / "AppIcon-Dark.png")
    launcher(tinted).save(IOS / "AppIcon.appiconset" / "AppIcon-Tinted.png")
    logo = resize(mark, 512)
    logo.save(IOS / "SankaMark.imageset" / "SankaMark.png")
    logo.save(ANDROID / "drawable-nodpi" / "sanka_logo.png")
    resize(tinted, 512).save(ANDROID / "drawable-nodpi" / "sanka_logo_monochrome.png")

    for density, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        icon = resize(mark, size)
        for name in ("ic_launcher.png", "ic_launcher_round.png"):
            icon.save(ANDROID / f"mipmap-{density}" / name)

    resize(light, 180).save(WEB / "apple-touch-icon.png")
    resize(mark, 64).save(WEB / "favicon-64.png")
    resize(mark, 48).save(WEB / "favicon.ico", format="ICO", sizes=[(16, 16), (32, 32), (48, 48)])
    # Exact-size supersampled marks for 1x screens, where the SVG's ~1px outline rasterizes jaggy.
    for size in (26, 30, 34, 52):
        resize(mark, size).save(WEB / f"sanka-mark-{size}.png")


if __name__ == "__main__":
    main()
