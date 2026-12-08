# Theme spec: taldro light and dark

**Consumers:** taldro `ui/` (web, Mantine) and `app/` (Compose Multiplatform, Material 3).
**Owner decisions:**
- "Don't make the designs monochrome. Make them light and dark." (2026-12-06, replacing the monochrome spec this file used to be, `docs/design/monochrome.md`.) taldro keeps its colour identity: the teal brand, the coloured mark, and the semantic colours.
- "I want rather a dark grey design than full black. But you should be able to configure that." (2026-12-06.) Dark mode sits on ONE configurable base, default #1A1A1A.
- The theme follows the system by default, with a manual System / Light / Dark override.

**Contrast:** every ratio uses WCAG 2.x. Text needs at least 4.5:1 on every surface it sits on; non-text UI (control edges, focus, icons) at least 3:1.
**Framework:** on the web, Mantine with the CSS variable names below (`ui/web/src/theme.ts`). In Compose, Material 3 with `dynamicColor = false`, because Material You would replace the brand on Android 12 and later (`app/shared/.../ui/theme/Color.kt`).

## 1. The dark base
Every dark value written "base" or "base + N%" derives from ONE colour: `--dark-base` on the web (`DARK_BASE` in `theme.ts`, published on `:root`, every derived token a `color-mix(in srgb, var(--dark-base), <colour> N%)`), and `DarkBase` in Compose (`mixSrgb`, the same sRGB mix rounded to 8 bits, so both platforms paint the same pixels). Change that one value, or override `--dark-base` live, and the dark scheme rethemes. Neutral steps mix in white; tinted containers mix in their hue.

The hex in brackets and every dark ratio below are for the default #1A1A1A. Text, control edges and the accents are fixed and keep their floors on every derived surface for a base up to about #222222. Things that cannot read a variable (the dark `theme-color` meta, `theme-init.js`, the Android night splash, the iOS dark launch colour) carry the base literally and are held to it by tests. Nothing in the dark scheme is pure black.

## 2. Neutral tokens
| Token (CSS / M3 role) | Light | Dark | Contrast (text on it) |
|---|---|---|---|
| `--background` / background, surface | #FFFFFF | base | fg 21 / 17.40 |
| `--foreground` / onBackground, onSurface | #000000 | #FFFFFF | |
| `--muted-foreground` / onSurfaceVariant | #525252 | #ADADAD | 7.81 / 7.76; on `--muted` 5.92 / 5.47 |
| `--disabled-foreground` | #8A8A8A | #737373 | exempt |
| `--card` / surfaceContainerLow | #FAFAFA | base + 3% (#212121) | |
| `--popover` (sheets, menus) / surfaceContainer | #F5F5F5 | base + 6% (#282828) | |
| surfaceContainerHigh (dialogs) | #EBEBEB | base + 9% (#2F2F2F) | |
| `--muted` (chips, segment track) / surfaceVariant, surfaceContainerHighest | #E0E0E0 | base + 12% (#353535) | |
| `--selected` (selected segment, switch off track) | #E0E0E0 | base + 16% (#3F3F3F) | |
| `--input` (control edge) / outline | #767676 | #8A8A8A | 4.54 / 5.04 (3:1 needed) |
| `--border` (card edge, decorative) | #D4D4D4 | base + 16% | never the only edge of a control |
| `--divider` / outlineVariant | #E5E5E5 | base + 10% | decorative |
| `--ink` / `--ink-foreground` (a neutral filled control) | #000000 / #FFFFFF | #FFFFFF / base | |
| inverseSurface / inverseOnSurface (toasts) | #000000 / #FFFFFF | #FFFFFF / base | |
| `--ring` (focus) | = foreground | = foreground | |
| scrim | rgba(0,0,0,.40) | rgba(0,0,0,.70) | |

## 3. Colour tokens
The accents are the pre-redesign taldro palette, re-measured on the neutral surfaces above. Each light ink clears 4.5:1 on every light surface up to `--muted`; each dark ink on every dark surface up to base + 12%.

| Role | Token | Light | Dark | Used for |
|---|---|---|---|---|
| Brand (teal) | `--primary` / primary | #0C6871 | #4FC1CC | filled buttons, links, checked controls, the active nav bar, tonal badges |
| | `--primary-foreground` / onPrimary | #FFFFFF (6.49) | base (8.15) | text on a filled primary |
| | `--primary-hover`, `--primary-pressed` | #0A4F57, #053A40 | #79CFD8, #9DDDE3 | |
| | primaryContainer / onPrimaryContainer | #BFEBEF / #00363B | base + 20% #4FC1CC / #BFEBEF | tonal fills, the current nav entry |
| Success (green) | `--success`, container, on-container | #1F6F43, #C6EED6, #1F6F43 | #4DBE85, base + 16% #4DBE85, #4DBE85 | resolved, restored, online, sent |
| Warning (amber) | `--warning`, container, on-container | #7A4F00, #FFE2A8, #6A4400 | #E0A93F, base + 16% #E0A93F, #E0A93F | pending, caution, unverified, plan limits |
| Kraft (tertiary) | `--tertiary`, container, on-container | #7A5B30, #F2E2C4, #2B1D07 | #DDB97F, base + 16% #DDB97F, #F2E2C4 | **decorative only**: item numbers, tag chips; never a state |
| Error (red) | `--destructive` / error | #D70015 | #FF6961 | errors and destructive actions only |
| | `--destructive-foreground` / onError | #FFFFFF | base | |
| | errorContainer / onErrorContainer | #FFE9E7 / #D70015 | base + 12% #FF6961 / #FF6961 | |

- Light warning is #7A4F00, darker than the old #8A5A00, which measured 4.49:1 on `--muted`.
- The red is never text on `--muted` (light 4.08); it is held to 3:1 there as an icon or edge.
- **Compose:** `surfaceTint = Color.Transparent`, `tonalElevation = 0.dp`; secondary is the neutral ink, so Material never invents a second accent.

## 4. Type, spacing, shape
- Display and headings: DejaVu Sans 700, the geometry of the mark, bundled by the apps and self-hosted by the web (`taldro display`, a Latin woff2 subset, `font-display: swap`). Row names and card titles: the system sans at 600. Body: the system sans at 400. Brand comes from type and the teal together.
- Large title 28/700; section label 13/600 in `--muted-foreground`; body 15 to 16/400 (16 on the web for anything typed into, the iOS zoom floor); numbers `tabular-nums`.
- Spacing 4, 8, 12, 16, 24, 32. Radius: controls 10px, cards and sheets 16px, chips 6px.

## 5. Controls
- Buttons 44px tall (36px `sm`), touch target at least 44×44 (48dp in Compose), radius 10, 600 at 15px, sentence case.
- **Primary** (one per view): filled teal. **Secondary**: 1.5px `--foreground` outline, no fill, hover `--secondary-hover`. **Ghost**: `--foreground` text, hover fg 8%, pressed fg 12%. **Destructive** (confirm dialogs): filled red. **Destructive inline**: ghost with red text AND a `Trash2` icon. **Disabled**: no fill, `--disabled-foreground`, fg-12% edge.
- Inputs: `--background` fill, 1px `--input` edge, 2px `--foreground` on focus plus the ring; invalid is a 2px red edge plus `CircleAlert` and a message (never the border alone).
- Focus ring on every interactive element: `outline: 2px solid var(--ring); outline-offset: 2px`. Never red.
- Checkbox, radio, switch: checked is the teal fill with the `--primary-foreground` mark; unchecked a 1.5px `--input` edge (switch off: `--selected` track, white thumb with an `--input` edge).
- Segmented control: `--muted` track, `--background` (light) / `--selected` (dark) segment, label 600. Tabs: a 2px `--primary` underline and `aria-selected`.
- Links: `--primary`, always underlined (1px, offset 3px; 2px on hover). The underline is the cue (WCAG 1.4.1).
- Navigation: the active entry gets a 3px `--primary` bar, the tonal fill, weight 600 and `aria-current`.
- Selection: `--foreground` on `--background` inverted.

## 6. Status
Every status carries an icon AND words; colour is never the only cue.
- **Error:** red text and `CircleAlert`. Error toast: `--popover` sheet, a 4px red bar, `--foreground` words.
- **Success:** `CircleCheck` on the success container, or green ink. Info toast: the inverse surface.
- **Warning:** `TriangleAlert`, weight 600, on the warning container with a 1px `--warning` edge. Escalate to red only when not acting would lose data.
- **Info:** `Info` in `--muted-foreground`.
- **Badges:** tonal chips in their role: brand for neutral markers (AI drafted), green / amber for states (online, confirmed, unconfirmed), kraft for tags (filled) and the item number (outlined).

## 7. Charts, progress, dots
- Series inks: S1 `--primary`, S2 `--success`, S3 `--warning`; neighbours still differ by dash or pattern as well (actual solid, target `6 4`, projection `1 3`), and lines carry direct labels.
- Track and grid: `--divider`. Progress bars 6px, radius 3, `--primary` on the track.
- Presence and status dots: a solid dot in the state's colour for on, a hollow `--input` ring for off, with the word beside it.
- Under `forced-colors: active`, strokes become `CanvasText` and the red `Mark`.

## 8. Elevation
- No gradients, glows or backdrop blurs.
- Light: page `--background`; cards `--card` with a `--border` edge and no shadow; floating layers `--popover` with a `--border` edge and `0 1px 2px rgba(0,0,0,.06), 0 8px 24px rgba(0,0,0,.10)`.
- Dark: elevation steps through the surfaces (card base + 3%, sheet base + 6%, dialog base + 9%), each with a `--border` edge. Compose `shadowElevation` 0dp for cards, 3dp for floating layers in light only.
- Sidebar and bottom nav: `--background` with a `--divider` edge. Under `prefers-contrast: more`, `--border` and `--divider` draw in `--input`.

## 9. Logos and icons
- The ᵔ▭ᵔ mark is outline strokes with **teal arms and a kraft box**: arms #0C6871 and box #BB9864 on light, arms #4FC1CC and box #DDB97F on dark (`taldro-mark.svg` / `taldro-mark-dark.svg`, `taldro_mark_light.xml` / `taldro_mark_dark.xml`).
- Favicon: `favicon.svg` with an inner `prefers-color-scheme: dark` swap (tile #FFFFFF / #1A1A1A).
- App icon and launcher: the light coloured mark on a #FFFFFF tile (the iOS dark icon on the dark base); the Android adaptive monochrome layer comes from the same path (the launcher themes it).
- Two `<meta name="theme-color">` tags: #FFFFFF for light and the dark base for dark; JavaScript rewrites them on a manual override.
- Third-party marks (OIDC providers, store badges) keep their official artwork.
- Printed labels stay black on white paper.

## 10. Theme switching
- Default is System. `:root` carries light; `[data-mantine-color-scheme=dark]` carries dark. `color-scheme: light dark` on `<html>`.
- Settings → Appearance: System / Light / Dark. The web stores it in `localStorage["theme"]` and listens to `prefers-color-scheme` while on System; Compose keeps it in the settings store.
- `/theme-init.js` is a blocking external script in `<head>` (the CSP is `script-src 'self'`), so a forced scheme is set before first paint.
- Compose: `val dark = override ?: isSystemInDarkTheme()`; status and navigation bars transparent with icons following `dark`; splash #FFFFFF / the dark base.
- Theme changes are instant; reduced-motion rules stay.

## 11. Verification
1. The token files hold every colour: a gate fails on `#rrggbb`, `rgb(` or `rgba(` in `ui/web/src/**` and `Color(0x` in `app/**` outside them and their listed exceptions (the QR code, the print sheet, the boot fallback, screenshot fixtures).
2. Tests hold every ink to its surfaces at the default base, every derived dark token to `--dark-base` / `DarkBase`, and nothing dark to pure black.
3. End to end: every main screen in Chrome in light and dark at 390 and 1280px with a contrast scan and a live `--dark-base` change; the Android emulator in light and dark.
