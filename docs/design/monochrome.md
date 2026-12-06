# Monochrome design spec: schautrack and taldro

**Consumers:** taldro `ui/` (web) and `app/` (Compose Multiplatform). schautrack's web client follows the same tokens through its own shadcn/ui workflow.
**Owner constraints:** light mode is #000 on #FFF and dark mode is #FFF on #000. Nothing is colourful, logos are monochrome, and the theme follows the system. There is one red, used only for errors and destructive actions.
**Contrast:** every ratio below uses WCAG 2.x and is measured against that mode's background unless another surface is named. Text needs at least 4.5:1. Non-text UI (control edges, focus, icons) needs at least 3:1.
**Framework:** on the web, use shadcn/ui (Radix, Tailwind v4, cva, lucide) with the variable names below. In Compose, use Material 3 with `dynamicColor = false`, because Material You would bring hue back on Android 12 and later.

## 1. Tokens
| Token (CSS / M3 role) | Light | Dark | Contrast |
|---|---|---|---|
| `--background` / background, surface, surfaceContainerLowest | #FFFFFF | #000000 | text 21:1 |
| `--foreground` / onBackground, onSurface | #000000 | #FFFFFF | 21:1 |
| `--muted-foreground` / onSurfaceVariant | #525252 | #A3A3A3 | 7.81 L, 7.17 on #F5F5F5 / 8.33 D, 7.30 on #141414 (AAA) |
| `--disabled-foreground` (M3: onSurface 38%) | #8A8A8A | #737373 | 3.45 / 4.43 (disabled text is exempt) |
| `--card` / surfaceContainerLow | #FAFAFA | #0A0A0A | ink ≥19 |
| `--popover` (sheets, menus) / surfaceContainer | #F5F5F5 | #141414 | ink 19.26 / 18.42 |
| surfaceContainerHigh (dialogs) | #EBEBEB | #1F1F1F | ink 17.62 / 16.48 |
| `--muted` (chips, segment track) / surfaceContainerHighest, surfaceVariant | #E0E0E0 | #292929 | ink 15.91 / 14.55; secondary 5.92 / 5.77 |
| `--input` (control edge, 1.4.11) / outline | #767676 | #8A8A8A | 4.54 / 6.08 |
| `--border` (card edge, decorative) | #D4D4D4 | #333333 | 1.48 / 1.66, never the only edge of a control |
| `--divider` / outlineVariant | #E5E5E5 | #262626 | 1.26 / 1.39, decorative |
| `--primary` / primary, secondary, tertiary | #000000 | #FFFFFF | no second hue exists |
| `--primary-foreground` / onPrimary (and all `on*`) | #FFFFFF | #000000 | 21:1 |
| `--primary-hover` | #262626 | #D9D9D9 | label 15.13 / 14.88 |
| `--primary-pressed` | #404040 | #BFBFBF | label 10.37 / 11.42 |
| primaryContainer / onPrimaryContainer | #E0E0E0 / #000000 | #333333 / #FFFFFF | 15.91 / 12.63 |
| inverseSurface / inverseOnSurface (toasts, snackbars) | #000000 / #FFFFFF | #FFFFFF / #000000 | 21:1 |
| `--destructive` / error (**the only hue**) | #D70015 | #FF453A | 5.38 on W, 4.94 on #F5F5F5 / 6.16 on B, 5.41 on #141414 |
| `--destructive-foreground` / onError | #FFFFFF | #000000 | 5.38 / 6.16 |
| errorContainer / onErrorContainer | #FFE9E7 / #D70015 | #3D0A08 / #FF453A | 4.63 / 4.95 |
| `--ring` (focus) | = foreground | = foreground | 21:1 |
| scrim | rgba(0,0,0,.40) | rgba(0,0,0,.70) | none |

- **Compose:** set `surfaceTint = Color.Transparent` and `tonalElevation = 0.dp` everywhere. This stops Material tinting surfaces.
- **Compose:** set `surfaceDim` and `surfaceBright` to #E0E0E0 and #FFFFFF in light, and to #000000 and #292929 in dark. Every `*Container` uses the shades above, so Material never injects a tonal hue.

## 2. Type, spacing, shape
- **Display and headings:** Space Grotesk 700 (schautrack). For taldro, the display face is DejaVu Sans, which matches its logo geometry. Body text uses each app's existing sans at 400.
- **Brand comes from type, not colour.**
- **Type scale:**
  - Large title: 28/700.
  - Section label: 13/600 in `--muted-foreground`. This replaces every grey-blue such as `#c3ccdd`.
  - Body: 15/400.
  - Numbers use `tabular-nums`.
- **Spacing:** 4, 8, 12, 16, 24, 32.
- **Radius:** controls 10px, cards and sheets 16px, chips 6px.

## 3. Buttons
Shared rules:
- Height 44px, or 36px for `sm`. The touch target is always at least 44×44, or 48dp in Compose.
- Radius 10px, 600 weight at 15px, sentence-case labels.
- **The variants are told apart by fill, outline or none, never by colour.**

| Variant | Light | Dark | M3 |
|---|---|---|---|
| Primary (filled, one per view) | #000 fill, #FFF text 21:1; hover #262626, pressed #404040 | #FFF fill, #000 text; hover #D9D9D9, pressed #BFBFBF | Button |
| Secondary (outline) | 1.5px #000 border, #000 text, transparent; hover fill #F5F5F5 | 1.5px #FFF border, #FFF text; hover fill #1F1F1F | OutlinedButton |
| Ghost (cancel, toolbar, icon) | `--foreground` text; hover = fg at 8%, pressed = fg at 12% | same | TextButton |
| Destructive (confirm dialogs only) | #D70015 fill, #FFF text 5.38 | #FF453A fill, #000 text 6.16 | Button with error colours |
| Destructive inline ("Delete" in lists) | ghost with `--destructive` text and a lucide `Trash2` icon, never red alone | same | TextButton |
| Disabled (all variants) | no fill, text `--disabled-foreground`, border fg at 12%, no hover, `aria-disabled` | same | onSurface at 38% |

- Delete every accent variant, gradient and `saturate-0` filter, including schautrack's `#0ea5e9` and `#a855f7`.

## 4. Inputs, focus, selection, links
- **Input:**
  - `--background` fill, 1px `--input` border, radius 10px, height 44px, placeholder in `--muted-foreground`.
  - Hover: the border turns `--foreground`.
  - Focus: a 2px `--foreground` border, plus the ring below.
- **Invalid input:**
  - A 2px `--destructive` border, plus a `CircleAlert` icon and a message in `--destructive`.
  - The border is never the only signal.
- **Autofill:** an inset box-shadow in `--background`, with `-webkit-text-fill-color: var(--foreground)`.
- **Date and time inputs:** remove the `invert()` hacks and rely on `color-scheme`.
- **Focus ring (every interactive element):**
  - `outline: 2px solid var(--ring); outline-offset: 2px`. The offset gap shows the page colour, so the ring stays at 21:1 even around filled black or red buttons.
  - Meets WCAG 2.4.11 and the AAA criterion 2.4.13.
  - Never `outline: none` without a replacement. Never show focus in red.
  - Compose: a 2dp `onSurface` border drawn around a 2dp gap.
- **Checkbox and radio:**
  - Unchecked: a 1.5px `--input` border.
  - Checked: filled `--foreground`, with the tick in `--background`.
- **Switch:**
  - On: the track is `--foreground` and the thumb is `--background`.
  - Off: the track is #E0E0E0 (light) or #333333 (dark), and the thumb is #FFFFFF with a 1px `--input` edge.
- **Segmented control and tabs:**
  - The track is `--muted`.
  - The selected segment is `--background` (light) or #333333 (dark), with its label at 600.
  - The selected tab gets a 2px `--foreground` underline and `aria-selected`.
- **Selection:** `::selection { background: var(--foreground); color: var(--background) }` (21:1).
- **Links:**
  - `--foreground` text, always underlined (1px, offset 3px), 2px on hover. Visited links look the same.
  - The underline is the only cue, so never drop it (1.4.1).
- **Navigation:** the active item gets a `--foreground` bar or dot, weight 600 and `aria-current`. No accent colour.
- **Scrollbar:** the thumb is `--input` and the track is transparent.

## 5. Status (one red)
- **Error:** `--destructive` text and icon plus words. An error toast uses the `--popover` background, a 4px `--destructive` left bar, a `CircleAlert` icon and `--foreground` text.
- **Success:** a `CircleCheck` icon in `--foreground` with text. The toast is inverted (inverseSurface). No green.
- **Warning:** a `TriangleAlert` icon in `--foreground`, weight 600, on `--muted` with a 1px `--foreground` border. No amber. Escalate to red only when not acting would lose data.
- **Info:** an `Info` icon in `--muted-foreground`.
- **Rules:**
  - Every status carries an icon and a text label. Colour never carries meaning alone.
  - Alert components reduce to two variants: `neutral` and `destructive`.
  - Badges and tags (for example taldro's AI-draft markers, item states and label chips) are `--muted` chips with `--foreground` text, distinguished by icon and wording.

## 6. Charts, progress, rings (no hue)
**Series inks.** Neighbouring series must differ by shade **and** pattern or dash. Lines and rings always carry direct labels; a legend alone is not enough.

| Step | Light | Dark |
|---|---|---|
| S1 | #000000 (21) | #FFFFFF (21) |
| S2 | #404040 (10.37) | #BFBFBF (11.42) |
| S3 | #737373 (4.74) | #8C8C8C (6.25) |
| Track and grid | #E5E5E5 | #262626 |

- **Fills:** solid, 45° hatch (1.5px lines 4px apart), 2px dots 5px apart, cross-hatch, and outline only (1.5px). Ship them as SVG `<pattern>` definitions in one `ChartPatterns` component. In Compose, use a `DrawScope` brush helper.
- **Lines:**
  - Actual: 2px S1, solid.
  - Target: 1.5px S2, dashed `6 4`.
  - Projection: 1.5px S3, dotted `1 3`.
  - Further series: `4 3`, each with its own marker (filled circle, hollow circle, square).
  - Axis text is `--muted-foreground` at 12px.
  - A target band is a 12% `--foreground` overlay with a hatch.
- **schautrack macros:**

| Macro | Ink | Fill |
|---|---|---|
| kcal | S1 | solid |
| protein | S1 | hatch |
| carbs | S2 | solid |
| fat | S2 | dots |
| fiber | S3 | solid |
| sugar | S3 | cross-hatch |

- **MacroPill:** a `--muted` chip with a pattern swatch and a `--foreground` label.
- **Rings:**
  - The arc is `--foreground` on a `--divider` track.
  - Near the limit, the arc goes dashed `4 3`.
  - Over the limit, the ring closes and a second lap runs in S3 with a hatch, labelled "+120 over" at 600.
  - Over the hard threshold, this is an error, so add a 1.5px `--destructive` outer hairline and a "!".
  - No glow.
- **Day dots and other status dots:**
  - Under: a solid fg circle.
  - Over: an fg ring with a hatch fill.
  - Over the threshold: a solid `--destructive` circle with a 1px fg outer ring.
  - Zero: a hollow 1.5px `--input` ring.
  - None: a 4px `--border` dot.
- **Progress bars:** 6px tall, radius 3px, a `--foreground` fill on the track. Indeterminate progress is a moving 30% bar.
- **Forced colours:** under `forced-colors: active`, strokes become `CanvasText` and the red becomes `Mark`. A test renders each chart in greyscale.

## 7. Elevation
- **Remove all gradients, glows, backdrop blurs and hard-coded panel colours** (sidebar, bottom nav and sheet backgrounds).
- **Light:**
  - Page: `--background`.
  - Cards: `--card` with a 1px `--border` edge and no shadow.
  - Floating layers (sheets, menus, dialogs, FAB): `--popover` with a 1px `--border` edge and `0 1px 2px rgba(0,0,0,.06), 0 8px 24px rgba(0,0,0,.10)`.
- **Dark:** shadows are invisible on black, so elevation steps through the surfaces instead (card #0A0A0A, then sheet #141414, then dialog #1F1F1F), each with a 1px #333333 edge.
- **Compose:** `shadowElevation` is 0dp for cards and 3dp for floating layers, in light mode only.
- **Sidebar and bottom nav:** `--background` with a `--divider` edge.
- **High contrast:** under `prefers-contrast: more`, draw `--border` and `--divider` in `--input`.

## 8. Logos and icons
- **Logos:**
  - Each logo is redrawn as a single-colour SVG with `fill="currentColor"`, so it follows `--foreground`.
  - taldro's ᵔ▭ᵔ mark loses its teal arms and its cardboard box colour. It is drawn as outline strokes only.
  - schautrack drops its raster `logo.png` and `logo-128.webp`.
- **App icon and launcher:**
  - A white mark on a #000000 tile.
  - The Android adaptive monochrome layer uses the same path.
  - iOS uses the same mark. The iOS 18 tinted and dark variants come from that path.
- **Favicons and touch icons:**
  - Ship `favicon.svg` with an inner `@media (prefers-color-scheme: dark)` so it inverts.
  - The PNG fallbacks are a white mark on a black tile.
- **Manifest:**
  - `theme_color` and `background_color` are #FFFFFF.
  - Two `<meta name="theme-color">` tags: #FFFFFF with `media="(prefers-color-scheme: light)"`, and #000000 with `media="(prefers-color-scheme: dark)"`. JavaScript rewrites them on a manual override.
- **Social images:** og-image and store screenshots are regenerated black on white.
- **Third-party marks:**
  - OIDC provider logos and the Google Play and App Store badges keep their official artwork, because their brand rules forbid recolouring.
  - They sit on neutral buttons. Alternatively, use the official black badge, or a text link with an fg icon.

## 9. Theme switching (follow the system)
- **Default is System:**
  - `:root` carries the light values.
  - `@media (prefers-color-scheme: dark) { :root:not([data-theme=light]) { …dark } }` applies dark when the system asks.
  - `[data-theme=dark]` forces dark.
  - Tailwind's `@custom-variant dark` must match both the media query and `[data-theme=dark]`.
- **Set `color-scheme: light dark` on `<html>`.**
- **Toggle:**
  - Settings → Appearance has a System / Light / Dark segmented control.
  - The web stores the choice in `localStorage["theme"]`.
  - Compose stores it in the existing settings store: DataStore on Android, `NSUserDefaults` on iOS through `expect`/`actual`.
  - While the setting is System, the web listens to `matchMedia('(prefers-color-scheme: dark)')` for changes.
- **Preventing a theme flash on load:**
  - Load `/theme-init.js` as a **blocking external script** in `<head>`, so it sets `data-theme` before first paint.
  - Both apps use `script-src 'self'`, so an inline script would be blocked by CSP.
  - jsdom does not enforce CSP, so a unit test cannot catch this. Verify in a real browser.
- **Compose:**
  - `val dark = override ?: isSystemInDarkTheme()`, which picks `lightColorScheme(...)` or `darkColorScheme(...)` built from section 1.
  - Status and navigation bars are transparent, with icon appearance following `dark`.
  - Splash screens are #FFFFFF (light) and #000000 (dark).
- **Motion:** theme changes are instant, with no colour transition. Keep the existing reduced-motion rules.

## 10. Migration and verification
1. Replace the theme files with the section 1 tokens: the web `@theme` block and the Compose `Theme.kt` / `ColorScheme` in `app/shared`. Delete every accent, gradient, `macro-*` value and status hue.
2. Rebuild Button, Input, Select, Checkbox, Switch, Tabs, Sheet, Dialog and Toast against the tokens (shadcn/ui on the web, M3 in Compose).
3. Convert charts, rings, dots and badges to the shade-plus-pattern system.
4. Ship the SVG logos and icons, the manifest, the theme-color metas, `theme-init.js` and the Appearance toggle.
5. Add a CI gate that fails the build on any `#rrggbb`, `rgb(` or `rgba(` in `ui/src/**` (and schautrack's `client/src/**`), and on any `Color(0x` in `app/**`, outside the token files and the third-party logo folders.
6. Verify end to end:
   - Playwright screenshots of every main screen and a sheet, in light and dark, with axe contrast checks run against the built app under its real CSP.
   - Compose screenshot tests in both schemes.
   - The Android emulator in system light, system dark, and both manual overrides.
