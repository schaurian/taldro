#!/usr/bin/env python3
"""Render platform assets from the approved SVG; requires librsvg's rsvg-convert."""
from copy import deepcopy
from pathlib import Path
import json
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BRAND = ROOT / "docs/brand"
SVG = "http://www.w3.org/2000/svg"
ET.register_namespace("", SVG)
MARK = ET.parse(BRAND / "taldro-mark.svg").getroot()
# (background, box, arms). docs/design/theme.md section 9: each scheme's page colour (white, and the dark base --
# `DarkBase` in app/shared theme/Color.kt, `DARK_BASE` in ui/web/src/theme.ts), the kraft ramp for the box
# (kraft[5] light, kraft[4] dark) and the brand primary for the arms.
LIGHT = ("#FFFFFF", "#BB9864", "#0C6871")
DARK = ("#1A1A1A", "#DDB97F", "#4FC1CC")


def write(path, data):
    path = ROOT / path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(data + "\n")


def svg(width, height, palette, transform=None, background=False, rounded=False):
    root = ET.Element(f"{{{SVG}}}svg", {
        "width": str(width), "height": str(height), "viewBox": f"0 0 {width} {height}",
    })
    if background:
        attrs = {"width": str(width), "height": str(height), "fill": palette[0]}
        if rounded:
            attrs["rx"] = "112"
        ET.SubElement(root, f"{{{SVG}}}rect", attrs)
    group = ET.SubElement(root, f"{{{SVG}}}g", {"transform": transform} if transform else {})
    for element in MARK:
        node = deepcopy(element)
        node.set("stroke", palette[1] if node.tag.endswith("rect") else palette[2])
        group.append(node)
    return ET.tostring(root, encoding="unicode")


def png(path, source, width, height):
    target = ROOT / path
    target.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["rsvg-convert", "-w", str(width), "-h", str(height), "-o", str(target)],
                   input=source.encode(), check=True)


def vector(palette, launcher=False, monochrome=False):
    size = 108 if launcher else 320
    height = 108 if launcher else 200
    parts = [f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{height}dp" android:viewportWidth="{size}" android:viewportHeight="{height}">']
    if launcher:
        parts.append('  <group android:scaleX="0.22" android:scaleY="0.22" android:translateX="18.8" android:translateY="28.26">')
    for element in MARK:
        if element.tag.endswith("rect"):
            x, y, w, h = (int(element.attrib[k]) for k in ("x", "y", "width", "height"))
            path = f"M{x},{y} h{w} v{h} h{-w} Z"
            color = palette[1]
        else:
            path = element.attrib["d"]
            color = palette[2]
        # Explicit join and miter limit: Compose's XML vector parser defaults strokeMiterLimit to 1, which turns
        # every 90 degree corner of the box into a bevel. The platform VectorDrawable defaults to 4, so the
        # launcher icon was sharp while the in-app mark had cut corners. BrandMarkTest samples the outer corner.
        parts.append(f'    <path android:fillColor="#00000000" android:strokeColor="{"#000000" if monochrome else color}" android:strokeWidth="12" android:strokeLineJoin="miter" android:strokeMiterLimit="4" android:pathData="{path}"/>')
    if launcher:
        parts.append("  </group>")
    parts.append("</vector>")
    return "\n".join(parts)


for name, palette in (("light", LIGHT), ("dark", DARK)):
    suffix = "" if name == "light" else "-dark"
    icon = svg(512, 512, palette, "translate(71.7 140.8) scale(1.152)", True, True)
    write(f"docs/brand/taldro-icon{suffix}.svg", icon)
    write(f"ui/web/public/taldro-mark{suffix}.svg", svg(320, 200, palette))
    write(f"app/shared/src/commonMain/composeResources/drawable/taldro_mark_{name}.xml", vector(palette))
    # The OS applies its own icon mask. iOS icons must have an opaque, square background.
    square = svg(512, 512, palette, "translate(71.7 140.8) scale(1.152)", True)
    png(f"app/iosApp/taldro/Assets.xcassets/AppIcon.appiconset/AppIcon{suffix}-1024.png", square, 1024, 1024)
    for scale in (1, 2, 3):
        png(f"app/iosApp/taldro/Assets.xcassets/LaunchMark.imageset/mark{suffix}@{scale}x.png",
            svg(320, 200, palette), 160 * scale, 100 * scale)
    write(f"app/androidApp/src/main/res/drawable{'' if name == 'light' else '-night'}/ic_splash.xml", vector(palette, True))

icon = svg(512, 512, LIGHT, "translate(71.7 140.8) scale(1.152)", True, True)
# SVG favicon follows the browser theme; PNG is the light fallback.
icon = icon.replace("</svg>", f'<style>@media(prefers-color-scheme:dark){{rect[fill="{LIGHT[0]}"]{{fill:{DARK[0]}}}'
                    f'rect[stroke]{{stroke:{DARK[1]}}}path{{stroke:{DARK[2]}}}}}</style></svg>')
write("ui/web/public/favicon.svg", icon)
png("ui/web/public/favicon-32.png", icon, 32, 32)
png("ui/web/public/apple-touch-icon.png", svg(512, 512, LIGHT, "translate(71.7 140.8) scale(1.152)", True), 180, 180)
og = svg(1200, 630, LIGHT, "translate(280 81) scale(2)", True)
write("docs/brand/opengraph.svg", og)
png("ui/web/public/opengraph.png", og, 1200, 630)


def social_preview():
    """1280 x 640: the mark over the outlined wordmark and tagline, for GitHub and the site's og:image."""
    width, height = 1280, 640
    root = ET.fromstring(svg(width, height, LIGHT, "translate(288 -63.4) scale(2.2)", True))
    words = {p.get("id"): p for p in ET.parse(BRAND / "social-preview-text.svg").getroot()}
    # The stack is 406 px tall and centred: mark (154), 56, wordmark ascender (110), 52, tagline (34).
    for ident, baseline, fill in (("wordmark", 437, "#1A1714"), ("tagline", 523, "#554D44")):
        x = (width - float(words[ident].get("data-width"))) / 2
        ET.SubElement(root, f"{{{SVG}}}path", {
            "transform": f"translate({x:.2f} {baseline})", "fill": fill, "d": words[ident].get("d"),
        })
    return ET.tostring(root, encoding="unicode")


preview = social_preview()
write("docs/brand/social-preview.svg", preview)
png("docs/brand/social-preview.png", preview, 1280, 640)
write("app/androidApp/src/main/res/drawable/ic_launcher_foreground.xml", vector(LIGHT, True))
write("app/androidApp/src/main/res/drawable/ic_launcher_monochrome.xml", vector(LIGHT, True, True))
images = []
for dark in (False, True):
    for scale in (1, 2, 3):
        image = {"filename": f"mark{'-dark' if dark else ''}@{scale}x.png", "idiom": "universal", "scale": f"{scale}x"}
        if dark:
            image["appearances"] = [{"appearance": "luminosity", "value": "dark"}]
        images.append(image)
write("app/iosApp/taldro/Assets.xcassets/LaunchMark.imageset/Contents.json",
      json.dumps({"images": images, "info": {"author": "xcode", "version": 1}}, indent=2))


def android_colors(background, launcher):
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    if launcher:
        lines.append(f'    <color name="ic_launcher_background">{background}</color>')
    lines.append(f'    <color name="splash_background">{background}</color>')
    lines.append("</resources>")
    return "\n".join(lines)


# The splash and launcher grounds are the app's own backgrounds, so the first frame matches the first screen.
write("app/androidApp/src/main/res/values/colors.xml", android_colors(LIGHT[0], True))
write("app/androidApp/src/main/res/values-night/colors.xml", android_colors(DARK[0], False))


def srgb(hex_color):
    return {"alpha": "1.000", **{k: f"0x{hex_color[i:i + 2]}" for k, i in (("blue", 5), ("green", 3), ("red", 1))}}


launch = {
    "colors": [
        {"color": {"color-space": "srgb", "components": srgb(LIGHT[0])}, "idiom": "universal"},
        {"appearances": [{"appearance": "luminosity", "value": "dark"}],
         "color": {"color-space": "srgb", "components": srgb(DARK[0])}, "idiom": "universal"},
    ],
    "info": {"author": "xcode", "version": 1},
}
write("app/iosApp/taldro/Assets.xcassets/LaunchBackground.colorset/Contents.json",
      json.dumps(launch, indent=2, separators=(",", " : ")))

# The Play listing's graphics: the full-bleed square icon (Play applies its own mask) and the 1024 x 500 feature
# graphic, which is the social preview's composition with its 2:1 frame trimmed to Play's 2.048:1.
png("docs/store/screenshots/play/graphics/icon-512.png",
    svg(512, 512, LIGHT, "translate(71.7 140.8) scale(1.152)", True), 512, 512)
feature = preview.replace('viewBox="0 0 1280 640"', 'viewBox="0 7.5 1280 625"', 1)
png("docs/store/screenshots/play/graphics/feature-graphic.png", feature, 1024, 500)
