#!/usr/bin/env python3
"""Checks taldro.com's static site (site/) before Pages publishes it. No dependencies; CI runs it on every PR.

1. Every local file a page links (href/src/srcset) exists, so a renamed asset cannot leave a page broken.
2. A content-hashed name (`name-<8 hex>.ext`) matches the first 8 hex of its file's sha256, so a changed file
   cannot keep the old cache-busting name and be served stale for a year.
3. One brand display face (review #16): the site's display font is "taldro display", and its file is
   byte-identical to the one the web app ships (ui/web/src/assets/fonts/dejavu-sans-bold.woff2), which is the
   DejaVu Sans Bold the apps bundle. No second display face.
4. What the landing page says about iOS matches the app (review #2): the iOS app is "coming soon", never
   "planned", and the one-repository line names it beside the API, the web app and the Android app.
5. The hero shows the web screenshot whole (review #1): `.stage .web` ends inside the stage (left + width at most
   100%), so the stage's `overflow: hidden` cannot cut the app's header and the name in it.
6. Every <img>'s width and height are its largest srcset file's real size, so a recaptured screenshot cannot keep
   the old shape's attributes (the browser reserves that box before the image arrives).

Exit 0 when all hold; otherwise every failure on stderr and exit 1.
"""

import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "site"
APP_FONT = ROOT / "ui/web/src/assets/fonts/dejavu-sans-bold.woff2"

HASHED = re.compile(r"^(?P<stem>.+)-(?P<hash>[0-9a-f]{8})\.(?P<ext>[a-z0-9]+)$")
LINK = re.compile(r"""(?:href|src)=["']([^"'#?]+)""")
SRCSET = re.compile(r"""srcset=["']([^"']+)["']""")
CSS_URL = re.compile(r"""url\(["']?([^"')]+)["']?\)""")


def local(ref: str) -> Path | None:
    if re.match(r"^[a-z]+:", ref) or ref.startswith("//"):
        return None
    if not ref.startswith("/"):
        return None
    path = SITE / ref.lstrip("/")
    if ref.endswith("/"):
        path = path / "index.html"
    elif not path.suffix:
        path = path.with_suffix(".html")
    return path


IMG = re.compile(r"<img\b[^>]*>")
ATTR = re.compile(r'([a-z-]+)="([^"]*)"')


def webp_size(path: Path) -> tuple[int, int]:
    """A WebP's (width, height) from its header: lossy VP8, lossless VP8L or extended VP8X."""
    b = path.read_bytes()[:30]
    kind = b[12:16]
    if kind == b"VP8X":
        return 1 + int.from_bytes(b[24:27], "little"), 1 + int.from_bytes(b[27:30], "little")
    if kind == b"VP8L":
        bits = int.from_bytes(b[21:25], "little")
        return 1 + (bits & 0x3FFF), 1 + ((bits >> 14) & 0x3FFF)
    return int.from_bytes(b[26:28], "little") & 0x3FFF, int.from_bytes(b[28:30], "little") & 0x3FFF


def sha8(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()[:8]


def main() -> int:
    errors: list[str] = []

    for page in sorted(SITE.glob("*.html")):
        text = page.read_text(encoding="utf-8")
        refs = LINK.findall(text)
        for srcset in SRCSET.findall(text):
            refs += [part.strip().split(" ")[0] for part in srcset.split(",")]
        for ref in refs:
            path = local(ref)
            if path is not None and not path.is_file():
                errors.append(f"{page.name}: links {ref}, which is not in site/")

    css_files = sorted(SITE.glob("*.css"))
    for css in css_files:
        for ref in CSS_URL.findall(css.read_text(encoding="utf-8")):
            path = local(ref)
            if path is not None and not path.is_file():
                errors.append(f"{css.name}: url({ref}) is not in site/")

    for path in sorted(SITE.rglob("*")):
        m = HASHED.match(path.name)
        if path.is_file() and m and m["hash"] != sha8(path):
            errors.append(f"{path.relative_to(SITE)}: name says {m['hash']}, content is {sha8(path)}")

    css_text = "\n".join(c.read_text(encoding="utf-8") for c in css_files)
    display = re.search(r"--font-display:\s*([^;]+);", css_text)
    if display is None or not display.group(1).strip().startswith('"taldro display"'):
        errors.append(f"--font-display must start with \"taldro display\", is {display and display.group(1)!r}")
    faces = re.findall(r"@font-face\s*{([^}]*)}", css_text)
    families = {re.search(r"font-family:\s*([^;]+);", f).group(1).strip() for f in faces}
    if families != {'"taldro display"'}:
        errors.append(f"the site declares {sorted(families)}; one display face, \"taldro display\", only")
    fonts = sorted(SITE.glob("*.woff2"))
    if len(fonts) != 1:
        errors.append(f"expected exactly one web font in site/, found {[f.name for f in fonts]}")
    elif fonts[0].read_bytes() != APP_FONT.read_bytes():
        errors.append(f"{fonts[0].name} is not the web app's {APP_FONT.relative_to(ROOT)}")

    index = (SITE / "index.html").read_text(encoding="utf-8")
    if re.search(r"\bplanned\b", index, re.IGNORECASE):
        errors.append('index.html still calls something "planned"; the iOS app is "coming soon"')
    ios = re.search(r"<h3>iOS</h3>\s*<p>([^<]*)</p>", index)
    if ios is None or not ios.group(1).startswith("Coming soon"):
        errors.append(f"index.html's iOS column must start with \"Coming soon\", is {ios and ios.group(1)!r}")
    if not re.search(r"the Android app and the iOS app come from one repository", index):
        errors.append("index.html's one-repository line must name the iOS app")

    web = re.search(r"\.stage \.web\s*{([^}]*)}", css_text)
    left = web and re.search(r"\bleft:\s*([\d.]+)%", web.group(1))
    width = web and re.search(r"\bwidth:\s*([\d.]+)%", web.group(1))
    if not (left and width) or float(left.group(1)) + float(width.group(1)) > 100:
        errors.append(
            f".stage .web must end inside the stage (left + width <= 100%), is "
            f"left {left and left.group(1)}% + width {width and width.group(1)}%"
        )

    for page in sorted(SITE.glob("*.html")):
        for tag in IMG.findall(page.read_text(encoding="utf-8")):
            attrs = dict(ATTR.findall(tag))
            files = [local(c.split()[0]) for c in attrs.get("srcset", attrs.get("src", "")).split(",") if c.strip()]
            sizes = [webp_size(f) for f in files if f is not None and f.suffix == ".webp" and f.is_file()]
            if not sizes or "width" not in attrs or "height" not in attrs:
                continue
            real = max(sizes)
            if (int(attrs["width"]), int(attrs["height"])) != real:
                errors.append(
                    f"{page.name}: <img src={attrs.get('src')}> says {attrs['width']}x{attrs['height']}, "
                    f"its largest file is {real[0]}x{real[1]}"
                )

    for e in errors:
        print(f"site-check: {e}", file=sys.stderr)
    if not errors:
        print(f"site-check: ok ({len(list(SITE.glob('*.html')))} pages)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
