# taldro design tokens

**The spec is [`design/theme.md`](design/theme.md).** Dark text on white in light, white text on a
configurable dark grey in dark (`DARK_BASE` / `--dark-base`, default #1A1A1A), neutral greys for
surfaces and edges, and taldro's colours as accents: the teal brand, green / amber / red for
states, kraft for decoration. This file records how the web UI (Mantine) carries it; the spec's
tables are the value list both platforms read.

- Web: `ui/web/src/theme.ts`. The spec tokens are exported as `anchors` and published per scheme
  under the spec's own CSS names (`--background`, `--foreground`, `--muted-foreground`, `--card`,
  `--popover`, `--muted`, `--input`, `--border`, `--divider`, `--primary`, `--success`,
  `--warning`, `--tertiary`, `--destructive`, `--ring`, …). New code reads those names. In the dark
  scheme every surface, edge, tinted container and on-fill ink is a `color-mix()` of `--dark-base`
  (published on `:root`); `--mantine-color-dark-0..9` point at the same tokens, so Mantine's own
  dark surfaces follow it too.
- Android / iOS (`app/`): Compose Material 3 `lightColorScheme()` / `darkColorScheme()` built from
  the same values (`DarkBase`, `darkColors(base)`), `dynamicColor = false`.

## How the spec lands on Mantine

| Mantine slot | Token |
| --- | --- |
| `--mantine-color-body` | `--background` |
| `--mantine-color-text`, `-bright`, `-anchor` | `--foreground` |
| `--mantine-color-dimmed`, `-placeholder` | `--muted-foreground` |
| `--mantine-color-error` | `--destructive` |
| `--mantine-color-default` (Secondary button) | transparent, `--foreground` text and edge, hover `--secondary-hover` |
| `--mantine-color-disabled*` | transparent, `--disabled-foreground`, `--disabled-border` (fg at 12%) |
| a palette's `-filled` / `-filled-hover` | `--primary` / `--primary-hover` (red: `--destructive` / `--destructive-hover`) |
| a palette's `-light` (chips, light buttons, active nav) | `--muted` (red: `--error-container`) |
| a palette's `-light-color`, `-outline`, `-text` | `--foreground` (red: `--destructive`) |
| a palette's `-light-hover`, `-outline-hover` (ghost) | `--state-hover`, fg at 8% (red: `--error-container`) |
| filled label (`--taldro-on-filled-<palette>`) | `--primary-foreground` (red: `--destructive-foreground`) |
| checked Switch track (`--taldro-switch-on-<palette>`) | `--foreground` (red: `--destructive`); thumb `--background` |

Tokens the spec's table does not name, added for Mantine: `--destructive-hover` (#B00012 /
#FF8A84, label 7.4:1 / 7.6:1), `--secondary-hover` (#F5F5F5 / base + 9%, the spec's Secondary hover),
`--state-hover` / `--state-pressed` (fg at 8% / 12%) and `--disabled-border` (fg at 12%).

**Palettes are roles, not hues.** `brand` is the teal (`--primary`), `ok` the success green,
`pending` the warning amber, `kraft` the decorative tertiary and `danger` (and Mantine's stock
`red`) the destructive red; `gray`, `dark` and every other stock palette are the neutral ink
(`--ink`). `theme.ts` maps each through its `roles` table onto the tokens, so a `color=` prop picks
a meaning and nothing else. `theme.tokens.test.ts` refuses a `color` prop that names a stock hue
(`teal`, `red`), and `theme.test.ts` fails if a neutral palette has a hue.

**Ramps are laid out by slot.** Mantine reads a ramp by index, so every coloured ramp has the light
ink at 7 (hover 8) and the dark ink at 4 (hover 3); the `gray` and `dark` ramps put the
spec's surfaces where Mantine paints from (`gray-0` hover, `gray-1` segment track, `gray-3`
edges, `gray-4` control edge; `dark-4` edges, `dark-5` hover and selected segment, `dark-6`
popover, `dark-7` body, `dark-8` segment track). That is why two ramps are not monotonic.

**Legacy names.** The pre-redesign `--taldro-*` aliases (`--taldro-surface`, `--taldro-outline`,
...) are retired: nothing defines them, and `theme.test.ts` fails if a call site reads one. Read
the spec names.

**The colour-literal gate.** `src/colour.gate.test.ts` fails on any `#rrggbb`, `rgb(` or
`rgba(` anywhere under `src/` outside `theme.ts` and its short list of exceptions (the QR code,
the print sheet, the boot fallback, the camera letterbox, screenshot fixtures), and on any blur.

## Radius

Generous enough to read as a target rather than a hairline rectangle, and never a pill on
anything that holds text — a pill hides where the text starts.

| Token | px | Used for |
| --- | --- | --- |
| `xs` | 4 | the QR square, chips inside dense rows |
| `sm` | 6 | badges, code spans |
| `md` | 10 | **default** — inputs, buttons, cards, list rows |
| `lg` | 16 | cards, sheets, panels, dialogs, the empty state |
| `xl` | 20 | nothing yet; reserved |

## Spacing

| Token | px |
| --- | --- |
| `xs` | 6 |
| `sm` | 10 |
| `md` | 16 |
| `lg` | 24 |
| `xl` | 36 |

`md` (16) is the page gutter, the gap between cards and the default padding of a panel.

## Type

Weights: body 400, a card title or a row's name 600, a heading 700. Brand comes from type, not
colour: headings, the large title and the wordmark are DejaVu Sans Bold (the geometry of the mark) on
all three clients; everything else is the system sans.

DejaVu Sans Bold ships with every client (release polish, 2026-12-08). The apps bundle
`dejavu_sans_bold.ttf`; the web self-hosts a 35 KB Latin woff2 subset of the same file as the
`taldro display` family (`ui/web/src/styles/fonts.css`), behind `local()` so a machine that has the
face fetches nothing. Until then the web only *named* DejaVu Sans, so every Mac, iPhone and Windows
visitor got the system sans for headings while the apps showed DejaVu.

It is the one webfont, and it is `font-display: swap`: a heading paints in the system sans at once
and swaps when the file lands. The old rule -- no webfont, because a blocking font request on a
phone on a bad connection in a loft is a blank screen -- still holds for anything that would block.

Body and every control stay in the system font on every platform (`system-ui` on web, the Compose
default on Android and iOS). A card's title or a row's name is that system font at 600 on all three
(the apps' `title*` slots), not the display face.

| Token | px | Line height | Used for |
| --- | --- | --- | --- |
| `xs` | 12 | 1.35 | tag chips, the `+n` overflow count |
| `sm` | 14 | 1.4 | metadata, hints, field errors |
| `md` | 16 | 1.5 | **body, and every control** |
| `lg` | 18 | 1.55 | a card's title |
| `xl` | 22 | 1.6 | a panel heading |

Headings: `h1` 28/1.22, `h2` 21/1.3, `h3` 18/1.35, weight 700.

**16px is a floor, not a preference.** Anything a person types into renders at 16px or more, or
iOS Safari zooms the viewport on focus and does not zoom back out. On web this is `theme.components`
setting every control to `size="md"`; the Android side gets it from `bodyLarge`.

## Control sizes

| Control | Height |
| --- | --- |
| text input, select, textarea row | 42px |
| button (default) | 42px |
| compact button (inside a list row) | 34px |
| icon button | 34px |
| app bar | 60px |

## Colour scheme

The system is followed by default on both platforms. **Web** is `MantineProvider`
`defaultColorScheme="auto"` with no toggle yet; the scheme lands on
`html[data-mantine-color-scheme]`, and `index.html` carries `color-scheme: light dark` and the two
`theme-color` metas (#FFFFFF light, #000000 dark). **Android** offers System / Light / Dark in
Settings.

## Two Mantine defaults this palette had to override, and why

Recorded here as well as beside `fieldError()` in `ui/web/src/components/FieldErrors.tsx`, because
both are **silent accessibility regressions that a green test suite will ship**, and the next
person to reach for a raw Mantine input will hit them:

1. `Input` writes `aria-invalid` and `aria-describedby` onto the control itself, unconditionally
   and *after* anything the caller spreads (`core/Input/Input.mjs`: `...rest, ...ariaAttributes`).
   A caller's own `aria-describedby` is therefore replaced by Mantine's, which points at Mantine's
   error node — so a message rendered any other way is announced by nothing. Use the `error` prop.
2. `PasswordInput` renders its inner `<input>` with `withAria: false` on the wrapper, so `error`
   styles the box and sets `data-invalid` and writes **no `aria-invalid` at all**. Four fields in
   this app are passwords. `fieldError()` / `codeError()` write the attribute themselves; on every
   other control Mantine overwrites it with the same value, so it costs nothing.

Neither has an Android equivalent — Compose's `TextField` takes `isError` and wires the semantics
itself — so this section is web-only. It is here because this file is the one both sides read.
