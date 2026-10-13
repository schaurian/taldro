# taldro design tokens

The contract between the web UI (Mantine) and the Android app (Compose Material 3). Two
implementations, one set of values — written down here so neither has to read the other's code.

- Web: `ui/web/src/theme.ts`. The colour anchors below are exported from it as `anchors`; the
  Mantine ten-step ramps are **derived** from them.
- Android: Compose `lightColorScheme()` / `darkColorScheme()`, filled in by hand from the M3
  column below. It does **not** use a generated `dynamicColorScheme` from a seed — a generated
  scheme is what produced the pale-peach dark variant that got rejected.

Change a value here and change it in both places, in the same PR. If the palette is rejected,
this file is the only thing that has to change.

## Why these colours

The app is read one-handed, on a phone, in a garage or a loft with bad light, by somebody who is
holding something in the other hand. Three decisions follow from that.

**Warm neutrals, cool accent.** The greys are warm — a paper off-white in light, a warm charcoal
in dark — rather than the blue-greys Mantine and stock M3 both ship. Warm neutrals are less
glaring under a single overhead bulb and at night, and the warm-ground/cool-accent contrast is
what stops this looking like every other component-library default.

**Teal, and not by taste.** The semantic triple already spends green on *restored*, amber on
*pending* and red on *destructive*, so the brand colour may not be any of those three. Of what is
left, teal is the hue that keeps the most chroma as it lightens — which is exactly what a dark
scheme needs. A terracotta or a blue at the same lightness goes pastel; that is the mechanism
behind `#FFB597` on warm near-black, and teal does not do it.

**Kraft, for decoration only.** The M3 *tertiary* is a cardboard brown — the box in the mark. It
paints the things that LABEL an item, the item number and the tag chips, and nothing else: never a
state, never a status, never an action. Resolved, pending and destructive keep the semantic triple
below, unchanged. On the web it is the `kraft` palette; on Android `tertiary` / `tertiaryContainer`.

**Name the meaning, not the hue.** The web palette is `brand` (the primary) and `kraft` (the
tertiary). A call site writes `color="brand"`, never a hue: Mantine still ships a stock `teal`, and
a `color` naming it would quietly paint a cold blue-green. `ui/web/src/theme.tokens.test.ts` fails
on any `color` prop that names a palette this theme does not define.

**Legibility floors, checked.** Nothing in either scheme is below 4.5:1 against the surface it
sits on. Body text is 16px and every control is 42–44px tall, because 14px controls are both
under the touch target and under the size iOS Safari zooms the viewport for.

## Colour — light scheme

| M3 role | Hex | Mantine | Used for |
| --- | --- | --- | --- |
| `primary` | `#0C6871` | `brand[7]`, `primaryShade.light` | filled buttons, links, focus ring, active nav |
| `onPrimary` | `#FFFFFF` | — | text on a filled primary |
| `primaryContainer` | `#BFEBEF` | `brand[1]` | tonal fills: badges, `variant="light"` |
| `onPrimaryContainer` | `#00363B` | — | text on those fills |
| `secondary` | `#4D6366` | — | Android only: a quiet blue-grey |
| `secondaryContainer` | `#D3E6E8` | — | Android only: a selected row, a quiet banner |
| `onSecondaryContainer` | `#0B1F21` | — | text on it |
| `tertiary` | `#7A5B30` | `kraft[7]`, `--taldro-tertiary` | **decorative only**: the item number |
| `tertiaryContainer` | `#F2E2C4` | `kraft[1]`, `--taldro-tertiary-container` | **decorative only**: tag chips |
| `onTertiaryContainer` | `#2B1D07` | `kraft[9]`, `--taldro-on-tertiary-container` | text on them |
| `background` | `#F6F3EE` | `--mantine-color-body` | the page behind everything |
| `surface` | `#FFFFFF` | `--taldro-surface` | cards, panels, the header |
| `surfaceVariant` | `#EDE7DE` | `--taldro-surface-variant` | reserved photo boxes, subtle fills |
| `onSurface` | `#1A1714` | `black`, `--mantine-color-text` | body text |
| `onSurfaceVariant` | `#554D44` | `gray[7]`, `--taldro-on-surface-variant` | secondary lines, metadata |
| — (dimmed) | `#655D53` | `c="dimmed"` | captions on the body colour; 5.85:1 on `background` |
| `outlineVariant` | `#D4CCC0` | `--taldro-outline` | card edges, dividers, the empty state |
| `outline` | `#7A7268` | `--taldro-outline-strong`, `gray[6]` | **control boundaries**: input, select, textarea, outlined button |
| `error` | `#A4212B` | `danger[7]` | destructive controls, field errors |
| `onError` | `#FFFFFF` | — | text on a filled destructive |
| `errorContainer` | `#FFDAD8` | `danger[1]` | the error banner's ground |
| `onErrorContainer` | `#410007` | `danger[9]` | text on it |

## Colour — dark scheme

| M3 role | Hex | Mantine | Used for |
| --- | --- | --- | --- |
| `primary` | `#4FC1CC` | `brand[4]`, `primaryShade.dark` | as above |
| `onPrimary` | `#00363B` | — | text on a filled primary |
| `primaryContainer` | `#0A4F57` | `brand[8]` | tonal fills |
| `onPrimaryContainer` | `#BFEBEF` | `brand[1]` | text on those fills |
| `secondary` | `#B2CBCE` | — | Android only |
| `secondaryContainer` | `#354B4E` | — | Android only: a selected row, a quiet banner |
| `onSecondaryContainer` | `#D3E6E8` | — | text on it |
| `tertiary` | `#DDB97F` | `kraft[4]`, `--taldro-tertiary` | **decorative only**: the item number |
| `onTertiary` | `#3D2A0B` | — | text on a filled kraft |
| `tertiaryContainer` | `#5B4422` | `kraft[8]`, `--taldro-tertiary-container` | **decorative only**: tag chips |
| `onTertiaryContainer` | `#F2E2C4` | `kraft[1]`, `--taldro-on-tertiary-container` | text on them |
| `background` | `#13110E` | `--mantine-color-body` | the page behind everything |
| `surface` | `#1D1A16` | `dark[7]`, `--taldro-surface` | cards, panels, the header |
| `surfaceVariant` | `#29251F` | `dark[6]` | reserved photo boxes, subtle fills |
| `onSurface` | `#F2EDE5` | `dark[0]` | body text |
| `onSurfaceVariant` | `#B8AFA3` | `dark[2]`, `c="dimmed"` | secondary lines, metadata |
| `outlineVariant` | `#4A443B` | `dark[4]`, `--taldro-outline` | card edges, dividers, the empty state |
| `outline` | `#847B70` | `dark[3]`, `--taldro-outline-strong` | **control boundaries**: input, select, textarea, outlined button |
| `error` | `#F2796F` | `danger[4]` | destructive controls, field errors |
| `onError` | `#5F000B` | — | text on a filled destructive |
| `errorContainer` | `#8B1A24` | — | the error banner's ground |
| `onErrorContainer` | `#FFDAD8` | `danger[1]` | text on it |

## The semantic triple

Three states the app names in words as well as in colour, so neither platform leans on hue alone.
Index 7 is the light-scheme value and index 4 the dark-scheme one, matching `primaryShade`.

| Meaning | Light | Dark | Mantine colour |
| --- | --- | --- | --- |
| resolved / restored / success | `#1F6F43` | `#4DBE85` | `ok` |
| pending / expiring / caution | `#8A5A00` | `#E0A93F` | `pending` |
| destructive / refused / error | `#A4212B` | `#F2796F` | `danger` |

Containers, for tonal fills: resolved `#C6EED6` / `#1B5334`, pending `#FFE2A8` / `#6A4400`,
destructive `#FFDAD8` / `#8B1A24`.

## The full Mantine ramps

Derived from the anchors above by OKLab interpolation, 0 lightest to 9 darkest. The Android side does not need these —
they exist because Mantine addresses a colour as a ten-step scale.

```
brand   #E7F7F8 #BFEBEF #9DDDE3 #79CFD8 #4FC1CC #3AA2AD #25858E #0C6871 #0A4F57 #053A40
kraft   #FAF3E6 #F2E2C4 #EBD4AD #E4C796 #DDB97F #BB9864 #9A7949 #7A5B30 #5B4422 #2B1D07
gray    #F6F3EE #EDE7DE #E0D9CF #D4CCC0 #B5ADA2 #978F84 #7A7268 #554D44 #36312B #1A1714
dark    #F2EDE5 #D5CEC4 #B8AFA3 #847B70 #4A443B #39342D #29251F #1D1A16 #13110E #0B0A08
ok      #E7F6ED #C6EED6 #9ADCB8 #72CD9E #4DBE85 #2F9C66 #248455 #1F6F43 #155433 #04301A
pending #FFF6E2 #FFE2A8 #FFD27C #F2BD58 #E0A93F #C08C24 #A3730F #8A5A00 #6A4400 #3A2600
danger  #FDECEB #FFDAD8 #FFB6B0 #FA9086 #F2796F #DC5045 #C33A34 #A4212B #7D151E #410007
```

`dark` is Mantine's own reserved name and its indices are load-bearing: `dark[7]` is the dark-mode
body surface, `dark[4]` is a border, `dark[0]` is text.

## Radius

Generous enough to read as a target rather than a hairline rectangle, and never a pill on
anything that holds text — a pill hides where the text starts.

| Token | px | Used for |
| --- | --- | --- |
| `xs` | 4 | the QR square, chips inside dense rows |
| `sm` | 6 | badges, code spans |
| `md` | 10 | **default** — inputs, buttons, cards, list rows |
| `lg` | 14 | panels, dialogs, the empty state |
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

Weights: body 400, a card title or a row's name 600, a heading 650, the wordmark 750. There is no
500 and no 700 — four weights is what the system font renders cleanly at these sizes, and a fifth
would be a difference nobody can see.

System font on both platforms (`system-ui` on web, the Compose default on Android). No webfont:
the app has to paint on a phone on a bad connection in a loft, and a blocking font request there
is a blank screen.

| Token | px | Line height | Used for |
| --- | --- | --- | --- |
| `xs` | 12 | 1.35 | tag chips, the `+n` overflow count |
| `sm` | 14 | 1.4 | metadata, hints, field errors |
| `md` | 16 | 1.5 | **body, and every control** |
| `lg` | 18 | 1.55 | a card's title |
| `xl` | 22 | 1.6 | a panel heading |

Headings: `h1` 28/1.22, `h2` 21/1.3, `h3` 18/1.35, weight 650.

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

## Disabled

Mantine derives its disabled palette from `gray`, and this app's `gray` is a warm near-white —
which produced beige text on a beige fill. Set explicitly instead.

| Role | Light | Dark | Mantine token |
| --- | --- | --- | --- |
| fill | `#EDE7DE` | `#29251F` | `--mantine-color-disabled` = `surfaceVariant` |
| text | `#554D44` | `#B8AFA3` | `--mantine-color-disabled-color` = `onSurfaceVariant` |
| border | `#D4CCC0` | `#4A443B` | `--mantine-color-disabled-border` = `outlineVariant` |

All three are read from the anchors in `theme.ts`, not typed. Disabled **text** measures **6.75:1**
on its fill in light and **7.03:1** in dark. Disabled **border** measures 1.59:1 and 1.80:1
against the surface behind it; that is deliberate rather
than overlooked — WCAG 1.4.11 exempts disabled controls, and a disabled control that draws as
hard an edge as a live one is the wrong signal. See the measured table below for the rest.

## Control variants in the dark scheme

Mantine derives a control's text from `primaryShade`, assuming its own dark default of 8. With
this palette's `primaryShade.dark` of 4 that put subtle and light text on shade 0, a near-white,
and filled text white on a bright accent. Four rules replace it, for every palette (this theme's
and Mantine's stock ones), in `ui/web/src/theme.ts` (`darkVariantText`, `darkFilledText`); the
light scheme is untouched, because there Mantine already uses shade 7 for all of them.

| Variant | Dark-scheme rule | Measured |
| --- | --- | --- |
| `subtle`, `light` text | shade **3** (`--mantine-color-<name>-light-color`) | ≥ 4.79:1 on every dark surface and on a `light` control's tinted fill, all five palettes |
| `outline` text and edge | shade **4**, the accent (`--mantine-color-<name>-outline`) | ≥ 5.61:1 on every dark surface |
| `filled` text | the palette's **"on" colour** (`--taldro-on-filled-<name>`) | `onPrimary` 6.18:1, `onTertiary` 7.38:1, `onSuccess` 5.63:1, `onWarning` 6.81:1, `onError` 5.19:1 |
| `filled` hover | **lighter**: shade 3, not Mantine's darker shade 5 | 6.30–8.41:1 with the "on" text |

- Shade 3 and not the accent for subtle and light: shade 4 falls to 3.89:1 on a `light` fill
  over the surface variant (#431).
- White on the shade-4 fills measures 1.86–2.71:1, so a filled control carries the dark "on"
  anchor instead — what the Android dark scheme already does with `onPrimary` on `primary`
  (#443). A Mantine stock palette has no anchor and takes the dark `background`; a palette whose
  filled shade already carries white at 4.5:1 (`dark`) keeps white.
- Dark text on a darker hover would drop to 3.5–4.8:1, so the hover moves the other way.
- A bare `Badge` and a filled `Checkbox` paint from Mantine's stylesheet, not from the variant
  resolver; `theme.components` points both at the same filled-text variable.
- A checked `Switch` keeps Mantine's white thumb, so its TRACK moves instead: white on the
  shade-4 accent is 2.14:1, under WCAG 1.4.11's 3:1 for the thumb against the track. The track
  takes the lightest shade from 4 down that carries white at 3:1 (`darkSwitchTrack`): brand 5,
  3.02:1. The light scheme keeps the filled shade (white on brand 7, 6.49:1).

## Measured contrast

Every pair, computed from the sRGB relative luminances of the hex values in this file rather
than estimated from them. Re-run it after any change here: a palette nobody measured is a
palette that is AA by assertion.

| Pair | Light | Dark |
| --- | --- | --- |
| body text on background | 16.13:1 | 16.17:1 |
| dimmed text on surface | 6.47:1 | 8.01:1 |
| dimmed text on background | 5.85:1 | 8.70:1 |
| `onPrimary` on `primary` | 6.49:1 | 6.18:1 |
| `primary` as a link on surface | 6.49:1 | 8.12:1 |
| error text on surface | 7.42:1 | 6.39:1 |
| resolved text on surface | 6.15:1 | 7.44:1 |
| pending text on surface | 5.93:1 | 8.18:1 |
| `tertiary` (the number) on surface | 6.24:1 | 9.34:1 |
| `onTertiaryContainer` on `tertiaryContainer` (a tag) | 12.84:1 | 7.17:1 |
| disabled text on disabled fill | 6.75:1 | 7.03:1 |
| `outline` on surface — a control boundary | 4.74:1 | 4.17:1 |
| `outline` on the input's own fill | 4.74:1 | 3.66:1 |
| `outlineVariant` on surface — a card edge | 1.59:1 | 1.80:1 |

**`outlineVariant` is below 3:1 and that is the decision, not an oversight.** A card edge at
1.59:1 is a hairline that says "these things belong together", and a card is identified by the
text and controls inside it rather than by its border — WCAG 1.4.11 is about the boundary that
is the *only* thing identifying a control, which is not this. Darkening it wholesale would make
every panel in the app read as a table.

The boundary that *is* the only such thing is a text input's, and it takes `outline`, which
measures **4.74:1 / 4.17:1**. That is the split M3 already names, and the two platforms get it
from the same two values:

- **Android** — `outline` and `outlineVariant` are exactly these roles, so `OutlinedTextField`,
  `OutlinedButton` and `Checkbox` pick the strong one up with no further work.
- **Web** — Mantine separates them too, as `--input-bd` and `--paper-border-color`. Only
  `--input-bd` is pointed at `--taldro-outline-strong`; see the note in `ui/web/src/styles/components.css`
  for why that is a stylesheet rule rather than a theme value.

**Read the web variable names carefully**: `--taldro-outline` is the *decorative* edge and maps
to M3 `outlineVariant`; `--taldro-outline-strong` is the *control* boundary and maps to M3
`outline`. The names predate the split. The M3 column above is the authority.

## Colour scheme

The system is followed by default on both platforms.

**Android** offers an explicit three-state override — System / Light / Dark — in Settings, added
in #91, persisted in its own preferences file so that signing out does not wipe it.

**Web** has no toggle today. `MantineProvider` is `defaultColorScheme="auto"`, which is the same
three states with the same default, and Mantine remembers an explicit choice per device — so if
a toggle is added it wires to what is already there rather than introducing a fourth behaviour.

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
