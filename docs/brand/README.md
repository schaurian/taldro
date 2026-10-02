# Taldro brand

The approved mark is a plain outlined box held by two arms: `ᵔ▭ᵔ`.
`taldro-mark.svg` is the source of truth, using the variant A geometry recorded in #179:
96 × 58 box, 12-unit strokes, 28-radius arms, and an 18-unit gap between paths.
Keep the box unfilled, the corners square and the arms undecorated. Never thicken the mark at small sizes.

| Use | Background | Box | Arms |
| --- | --- | --- | --- |
| Light | `#FAF8F5` | `#B8905A` | `#0F6F73` |
| Dark | `#1E2226` | `#D2AA6C` | `#4FB6BA` |

Keep at least 24 source units of clear space around the painted mark. Use the complete
320 × 200 viewBox in headers. Minimum width is 16 px; slight blur at that size is accepted.
App icons use the 512 × 512 composition, with platform-applied masks; the preview SVGs
have 112-unit corner radii. The monochrome Android icon keeps the same geometry.

Run `python3 scripts/brand-assets.py` from any directory to regenerate the SVG, PNG and
vector drawable assets. It requires `rsvg-convert` (librsvg). No image generation or
prompting is involved. Commit the generated outputs with changes to the source.

Use `ᵔ▭ᵔ taldro` as the plain-text email signature. Printed labels offer **Show logo**,
off by default; the mark sits beside the number without entering the QR quiet zone.

`social-preview.png` (1280 × 640) is the GitHub social preview and taldro.com's `og:image`: the mark over the
wordmark and the tagline, on the light background. Its words are paths in `social-preview-text.svg`, outlined
from IBM Plex Sans by `scripts/brand-outline-text.py`, so every machine renders it the same; rerun that script
only when the words change. GitHub takes the image by hand: Settings → General → Social preview.
