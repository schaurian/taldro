import {
  Badge,
  Checkbox,
  createTheme,
  defaultVariantColorsResolver,
  parseThemeColor,
  Switch,
} from '@mantine/core'
import type {
  CSSVariablesResolver,
  MantineTheme,
  MantineThemeOverride,
  VariantColorsResolver,
} from '@mantine/core'

/**
 * The taldro design language, in the one place that defines it.
 *
 * This file is the WEB half of a two-platform contract. `docs/design-tokens.md` records the same
 * values as plain numbers and hex, and the Android app mirrors them by hand into a Compose
 * Material 3 `ColorScheme`. Change a value here and change it there, in the same PR.
 *
 * Why these colours. A home inventory is read one-handed, on a phone, in a garage or a loft with
 * bad light, by somebody who is holding something in the other hand. So:
 *
 *   - The neutrals are WARM (a paper off-white, a warm charcoal) rather than the blue-grey most
 *     component libraries ship. Warm neutrals read as less glaring under a single overhead bulb
 *     and at night, and they are what separates this from stock Mantine at a glance.
 *   - The accent is a deep TEAL, cool against those warm neutrals. Teal was picked over the
 *     obvious alternatives for one concrete reason: the semantic triple already spends green on
 *     "restored", amber on "pending" and red on "destructive", so the brand colour may not be any
 *     of those three, and teal is the hue that keeps the most chroma as it lightens — which is
 *     exactly what a dark scheme needs. A terracotta or a blue at the same lightness goes pastel
 *     (the pale peach the previous Android scheme produced); teal stays a colour.
 *   - Nothing in either scheme is below 4.5:1 against the surface it sits on.
 *
 * Material 3 wants `primary`/`onPrimary`/`primaryContainer`/`onPrimaryContainer` and
 * `surface`/`surfaceVariant` in both schemes, and those anchors are what was chosen first; the
 * ten-step Mantine ramp below is DERIVED from them, not the other way round. `teal[7]` is the
 * light-scheme primary and `teal[4]` the dark-scheme one — see `primaryShade`.
 */

/** The M3 anchors, exported so a test or a doc generator can read them rather than re-typing. */
export const anchors = {
  light: {
    primary: '#0f6e77',
    onPrimary: '#ffffff',
    primaryContainer: '#b8ecf0',
    onPrimaryContainer: '#00373c',
    background: '#faf8f5',
    surface: '#ffffff',
    surfaceVariant: '#f0ebe4',
    onSurface: '#1a1714',
    onSurfaceVariant: '#5a5249',
    outline: '#d6cfc5',
    outlineStrong: '#7a7268',
    /**
     * Secondary text (`c="dimmed"`). Mantine's default is `gray[6]`, which is `outlineStrong`
     * above and measured 4.46:1 on `background` -- short of WCAG 1.4.3's 4.5 on every page that
     * sets a caption on the body colour (axe, 2026-10-02). This clears 4.5 on `background`,
     * `surface` and `surfaceVariant`.
     */
    dimmed: '#6e665c',
    success: '#1f6f43',
    onSuccess: '#ffffff',
    warning: '#8a5a00',
    onWarning: '#ffffff',
    error: '#a4212b',
    onError: '#ffffff',
  },
  dark: {
    primary: '#3fb8c4',
    onPrimary: '#00363b',
    primaryContainer: '#0b545c',
    onPrimaryContainer: '#b8ecf0',
    background: '#14120f',
    surface: '#1e1b16',
    surfaceVariant: '#2a2621',
    onSurface: '#f2ede5',
    onSurfaceVariant: '#b6ada1',
    outline: '#4a443b',
    outlineStrong: '#7e756a',
    success: '#4dbe85',
    onSuccess: '#00391d',
    warning: '#e0a93f',
    onWarning: '#3a2600',
    error: '#f2796f',
    onError: '#5f000b',
  },
} as const

export const theme: MantineThemeOverride = createTheme({
  primaryColor: 'teal',
  /**
   * The one line that makes the palette work in both schemes. Mantine picks `colors.teal[7]`
   * for a light scheme and `colors.teal[4]` for a dark one, which are the two M3 `primary`
   * anchors above — so a filled Button, a focus ring and an Anchor all land on the colour that
   * was actually contrast-checked against that scheme's surface, rather than on one shade that
   * is too dark on black or too pale on white.
   */
  primaryShade: { light: 7, dark: 4 },
  /**
   * Mantine's own transitions (menus, popovers, the burger) go instant under the OS "reduce
   * motion" setting; `reset.css` does the same for every CSS transition and animation.
   */
  respectReducedMotion: true,

  /**
   * A filled control's text reads a per-palette variable instead of Mantine's hard-coded white,
   * so the dark scheme can put dark text on its bright accent -- see `darkFilledText` below. The
   * light scheme sets that variable to white, which is exactly what Mantine paints there anyway.
   * A palette with an explicit shade (`teal.7`), a raw CSS colour or an `autoContrast` request
   * keeps Mantine's own answer.
   */
  variantColorResolver: filledTextResolver,

  colors: {
    // Derived from the two anchors: 7 is `light.primary`, 4 is `dark.primary`.
    teal: [
      '#e6f7f8',
      '#cdeff1',
      '#a6e3e8',
      '#7ad3db',
      '#3fb8c4',
      '#22a0ad',
      '#128894',
      '#0f6e77',
      '#0b555c',
      '#073f44',
    ],
    // Mantine reads `dark[7]` as the body background, `dark[6]` as a raised surface, `dark[4]`
    // as a border and `dark[0]` as text. Warm charcoals rather than Mantine's blue-greys.
    dark: [
      '#f2ede5',
      '#dcd5ca',
      '#b6ada1',
      '#7e756a',
      '#4a443b',
      '#343029',
      '#2a2621',
      '#1e1b16',
      '#14120f',
      '#0d0b09',
    ],
    // The warm neutral ramp the light scheme uses for borders, dimmed text and subtle fills.
    // Replaces Mantine's `gray`, which is cold.
    gray: [
      '#faf8f5',
      '#f0ebe4',
      '#e4ddd3',
      '#d6cfc5',
      '#bdb4a8',
      '#9a9187',
      '#7a7268',
      '#5a5249',
      '#3a352f',
      '#1a1714',
    ],
    // The semantic triple. Index 7 is the light-scheme value, index 4 the dark-scheme one, so
    // `c="ok.7"` / `c="ok.4"` line up with `primaryShade` above.
    ok: [
      '#e7f6ed',
      '#c6eed6',
      '#9adcb8',
      '#72cd9e',
      '#4dbe85',
      '#2f9c66',
      '#248455',
      '#1f6f43',
      '#155433',
      '#04301a',
    ],
    pending: [
      '#fff6e2',
      '#ffe2a8',
      '#ffd27c',
      '#f2bd58',
      '#e0a93f',
      '#c08c24',
      '#a3730f',
      '#8a5a00',
      '#6a4400',
      '#3a2600',
    ],
    danger: [
      '#fdeceb',
      '#ffdad8',
      '#ffb6b0',
      '#fa9086',
      '#f2796f',
      '#dc5045',
      '#c33a34',
      '#a4212b',
      '#7d151e',
      '#410007',
    ],
  },

  /**
   * Chunkier than Mantine's default. A thumb is about 9mm across and this app's controls are
   * pressed while the other hand is holding a box, so the corner radius is generous enough to
   * read as a target rather than as a hairline rectangle — but not a pill, because a pill on a
   * text input hides where the text starts.
   */
  defaultRadius: 'md',
  radius: { xs: '4px', sm: '6px', md: '10px', lg: '14px', xl: '20px' },

  spacing: { xs: '6px', sm: '10px', md: '16px', lg: '24px', xl: '36px' },

  /**
   * `md` is 16px and `md` is the default control size (see `components` below). Never below 16px
   * for anything typed into: iOS Safari zooms the viewport on a focused field under it and the
   * page does not zoom back out.
   */
  fontSizes: { xs: '12px', sm: '14px', md: '16px', lg: '18px', xl: '22px' },
  lineHeights: { xs: '1.35', sm: '1.4', md: '1.5', lg: '1.55', xl: '1.6' },

  fontFamily: 'system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
  fontFamilyMonospace:
    'ui-monospace, SFMono-Regular, "SF Mono", Menlo, Consolas, "Liberation Mono", monospace',

  headings: {
    fontFamily: 'system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
    fontWeight: '650',
    sizes: {
      h1: { fontSize: '28px', lineHeight: '1.22' },
      h2: { fontSize: '21px', lineHeight: '1.3' },
      h3: { fontSize: '18px', lineHeight: '1.35' },
      h4: { fontSize: '16px', lineHeight: '1.4' },
      h5: { fontSize: '15px', lineHeight: '1.4' },
      h6: { fontSize: '14px', lineHeight: '1.4' },
    },
  },

  /**
   * `md` everywhere a value is typed or pressed. Mantine's default is `sm`, which is a 14px font
   * in a 36px box: under the 44px touch target this app has always used, and under the 16px iOS
   * needs. This is the single change that makes the whole UI phone-first rather than desktop-first.
   */
  /**
   * `withAsterisk: false` everywhere is not cosmetic. Mantine defaults it to the `required`
   * prop, so a required field's label becomes "Name *" -- and the label is the field's
   * accessible NAME, which this whole redesign is built on not changing. Nearly every field in
   * this app is required in any case, so an asterisk on all of them marks nothing.
   */
  components: {
    Button: { defaultProps: { size: 'md' } },
    ActionIcon: { defaultProps: { size: 'lg', variant: 'subtle' } },
    TextInput: { defaultProps: { size: 'md', withAsterisk: false } },
    PasswordInput: { defaultProps: { size: 'md', withAsterisk: false } },
    Textarea: { defaultProps: { size: 'md', withAsterisk: false } },
    NativeSelect: { defaultProps: { size: 'md', withAsterisk: false } },
    // A Badge with neither `color` nor `variant` and a filled Checkbox never ask
    // `variantColorResolver`: Mantine's stylesheet paints their text and tick plain white. Point
    // both at the same per-scheme filled-text variable a filled Button reads.
    Badge: Badge.extend({
      vars: (t, props) => ({
        root:
          props.color === undefined && props.variant === undefined
            ? { '--badge-color': onFilledVar(t, undefined) }
            : {},
      }),
    }),
    Checkbox: Checkbox.extend({
      defaultProps: { size: 'md' },
      vars: (t, props) => ({
        root:
          props.iconColor === undefined &&
          !(props.autoContrast ?? t.autoContrast) &&
          (props.variant ?? 'filled') === 'filled'
            ? { '--checkbox-icon-color': onFilledVar(t, props.color) }
            : {},
      }),
    }),
    // A checked Switch's track takes a per-scheme variable rather than the filled accent: in the
    // dark scheme Mantine's white thumb on the bright shade 4 is 2.4:1 -- see `darkSwitchTrack`.
    Switch: Switch.extend({
      vars: (t, props) => {
        const track = switchTrackVar(t, props.color)
        return { root: track === undefined ? {} : { '--switch-color': track } }
      },
    }),
    Radio: { defaultProps: { size: 'md' } },
    Anchor: { defaultProps: { underline: 'hover' } },
    // A modal's title bar is a `<header>`, which a browser exposes as a SECOND banner landmark
    // next to the app shell's while the dialog is open. The dialog is already its own landmark.
    ModalHeader: { defaultProps: { component: 'div' } },
    // One box treatment on a form, not three. A `Fieldset` and the `Paper` beside it hold the
    // same kind of content and were rendering at different radii and different padding, which
    // read as two unrelated widgets on one screen.
    Fieldset: { defaultProps: { radius: 'lg', p: 'md', bg: 'var(--taldro-surface)' } },
  },
})

/**
 * The two schemes' surfaces, as CSS variables.
 *
 * Mantine's own `--mantine-color-body` is plain white in light mode and `dark[7]` in dark mode.
 * The warm off-white is the whole point of the palette, so it is set here rather than left to a
 * stylesheet that would have to win a specificity argument with Mantine's.
 *
 * `--taldro-*` are the M3 anchors that Mantine has no variable of its own for: the container
 * pairs and the surface variant. They are what the feature stylesheets and the Android side both
 * read, and they are named after the M3 role rather than after where they happen to be used.
 *
 * The two outlines are the exception worth reading twice, because the names do not line up with
 * M3's on their own. `--taldro-outline` is the DECORATIVE edge -- a card, a dashed empty state,
 * the skip link -- and it is M3's `outlineVariant`. `--taldro-outline-strong` is the CONTROL
 * boundary, M3's `outline`, and it exists because the decorative one measures 1.55:1 against the
 * surface behind it: fine for a card, which is identified by the text and controls inside it,
 * and short of WCAG 1.4.11's 3:1 for a text input, whose edge is the only thing saying where the
 * control is. `docs/design-tokens.md` carries the mapping and the measurements.
 */
export const cssVariablesResolver: CSSVariablesResolver = (resolved) => ({
  variables: {},
  light: {
    ...lightFilledText(resolved),
    ...lightSwitchTrack(resolved),
    '--mantine-color-body': anchors.light.background,
    '--mantine-color-dimmed': anchors.light.dimmed,
    // Mantine's own disabled palette is derived from `gray`, and this app's `gray` is a warm
    // near-white -- which produced beige text on a beige fill. Set explicitly, and both pairs
    // clear 5:1 against the fill they sit on.
    '--mantine-color-disabled': '#ece6de',
    '--mantine-color-disabled-color': '#5f574c',
    '--mantine-color-disabled-border': '#d6cfc5',
    '--taldro-surface': anchors.light.surface,
    '--taldro-surface-variant': anchors.light.surfaceVariant,
    '--taldro-on-surface-variant': anchors.light.onSurfaceVariant,
    '--taldro-outline': anchors.light.outline,
    '--taldro-outline-strong': anchors.light.outlineStrong,
    '--taldro-primary-container': anchors.light.primaryContainer,
    '--taldro-on-primary-container': anchors.light.onPrimaryContainer,
  },
  dark: {
    '--mantine-color-body': anchors.dark.background,
    // Mantine's own disabled palette is derived from `gray`, and this app's `gray` is a warm
    // near-white -- which produced beige text on a beige fill. Set explicitly, and both pairs
    // clear 5:1 against the fill they sit on.
    '--mantine-color-disabled': '#2a2621',
    '--mantine-color-disabled-color': '#a79d91',
    '--mantine-color-disabled-border': '#3d382f',
    '--taldro-surface': anchors.dark.surface,
    '--taldro-surface-variant': anchors.dark.surfaceVariant,
    '--taldro-on-surface-variant': anchors.dark.onSurfaceVariant,
    '--taldro-outline': anchors.dark.outline,
    '--taldro-outline-strong': anchors.dark.outlineStrong,
    '--taldro-primary-container': anchors.dark.primaryContainer,
    '--taldro-on-primary-container': anchors.dark.onPrimaryContainer,
    ...darkVariantText(resolved),
    ...darkFilledText(resolved),
    ...darkSwitchTrack(resolved),
  },
})

/**
 * The text of a `light`, `subtle` or `outline` control in the dark scheme, for every palette.
 *
 * Mantine derives those from the dark `primaryShade`, assuming its own default of 8: the text of
 * a light or subtle control is shade `primaryShade - 5` and an outline is `primaryShade - 4`. With
 * this theme's `dark: 4` both land on shade 0 -- a near-white `#e6f7f8` -- so every subtle and
 * light Button ("Change" on the new item's place row, the dialogs' secondary actions, the default
 * `subtle` ActionIcon) read as plain text in dark mode while the same control is teal in light.
 *
 * Shade 3 for light and subtle is what Mantine's own default gives (8 - 5), and it clears 4.5:1
 * against the tinted fill of a `light` control on every dark surface -- body, surface and surface
 * variant -- for all four palettes; shade 4, the dark accent itself, falls to 4.3:1 on the surface
 * variant. An outline sits on no fill, so it takes the accent. The light scheme is untouched:
 * there Mantine already uses `primaryShade.light` (7) for all three.
 */
function darkVariantText(resolved: MantineTheme): Record<string, string> {
  const out: Record<string, string> = {}
  for (const name of Object.keys(resolved.colors)) {
    out[`--mantine-color-${name}-light-color`] = `var(--mantine-color-${name}-3)`
    out[`--mantine-color-${name}-outline`] = `var(--mantine-color-${name}-4)`
  }
  return out
}

/** The variable a filled control of palette `name` takes its text colour from. */
const filledTextVar = (name: string) => `--taldro-on-filled-${name}`

/** The filled-text variable for `color` (default: the primary), or undefined for a shade or a raw colour. */
function onFilledVar(theme: MantineTheme, color: string | undefined): string | undefined {
  const parsed = parseThemeColor({ color: color ?? theme.primaryColor, theme })
  return parsed.isThemeColor && parsed.shade === undefined
    ? `var(${filledTextVar(parsed.color)})`
    : undefined
}

function filledTextResolver(input: Parameters<VariantColorsResolver>[0]) {
  const colors = defaultVariantColorsResolver(input)
  const autoContrast = input.autoContrast ?? input.theme.autoContrast
  if (input.variant !== 'filled' || autoContrast) return colors
  const text = onFilledVar(input.theme, input.color)
  return text === undefined ? colors : { ...colors, color: text }
}

function lightFilledText(resolved: MantineTheme): Record<string, string> {
  const out: Record<string, string> = {}
  for (const name of Object.keys(resolved.colors)) {
    out[filledTextVar(name)] = 'var(--mantine-color-white)'
  }
  return out
}

/**
 * The text of a FILLED control in the dark scheme, for every palette.
 *
 * Mantine paints a filled control white on the dark `primaryShade`, and this theme's dark accent
 * is the bright shade 4 -- white on `#3fb8c4` is 2.4:1, on the danger, ok and pending shade 4
 * 2.1-2.7:1, all short of WCAG AA's 4.5:1. The fix keeps the bright accent, which is the dark
 * scheme's brand colour, and puts DARK text on it: the M3 `on*` anchors above, which is what the
 * Android dark scheme already does (`onPrimary` on `primary`). That reads 5.6:1 on teal, 5.6:1 on
 * ok, 6.8:1 on pending and 5.2:1 on danger.
 *
 * The hover moves with it. Mantine darkens a filled control on hover (shade 5), which takes dark
 * text down to 3.5-4.8:1; with dark text the hover LIGHTENS instead, to shade 3 (6.3-8.4:1).
 *
 * Mantine's stock palettes (`color="red"`) get the warm near-black body colour, and a palette
 * whose filled shade already carries white at 4.5:1 (`dark`, a charcoal) is left alone. The light
 * scheme is untouched: white on shade 7 is 5.9:1 or better there.
 */
const darkOnFilled: Record<string, string> = {
  teal: anchors.dark.onPrimary,
  ok: anchors.dark.onSuccess,
  pending: anchors.dark.onWarning,
  danger: anchors.dark.onError,
}

function darkFilledText(resolved: MantineTheme): Record<string, string> {
  const shade =
    typeof resolved.primaryShade === 'number' ? resolved.primaryShade : resolved.primaryShade.dark
  const out: Record<string, string> = {}
  for (const [name, shades] of Object.entries(resolved.colors)) {
    const fill = shades[shade] ?? ''
    if (contrastRatio('#ffffff', fill) >= 4.5) {
      out[filledTextVar(name)] = 'var(--mantine-color-white)'
      continue
    }
    out[filledTextVar(name)] = darkOnFilled[name] ?? anchors.dark.background
    out[`--mantine-color-${name}-filled-hover`] =
      `var(--mantine-color-${name}-${Math.max(0, shade - 1)})`
  }
  return out
}

/** The variable a checked Switch of palette `name` takes its track colour from. */
const switchTrackName = (name: string) => `--taldro-switch-on-${name}`

/** The track variable for `color` (default: the primary), or undefined for a shade or a raw colour. */
function switchTrackVar(theme: MantineTheme, color: string | undefined): string | undefined {
  const parsed = parseThemeColor({ color: color ?? theme.primaryColor, theme })
  return parsed.isThemeColor && parsed.shade === undefined
    ? `var(${switchTrackName(parsed.color)})`
    : undefined
}

function lightSwitchTrack(resolved: MantineTheme): Record<string, string> {
  const out: Record<string, string> = {}
  for (const name of Object.keys(resolved.colors)) {
    out[switchTrackName(name)] = `var(--mantine-color-${name}-filled)`
  }
  return out
}

/**
 * The track of a CHECKED Switch in the dark scheme, for every palette.
 *
 * A Switch's thumb is Mantine's white and its state is where the thumb sits on the track, so the
 * thumb against the track is the contrast WCAG 1.4.11 asks 3:1 of. On the dark accent, shade 4,
 * white measures 2.4:1 (teal), and 2.1-2.7:1 on ok, pending and danger. The track therefore takes
 * the LIGHTEST shade at or below the accent that carries white at 3:1 -- teal 5 (3.1:1) -- so it
 * stays as close to the brand colour as the rule allows; a palette whose accent already does keeps
 * it, and one with no such shade (Mantine's stock `yellow`) its darkest. Thumb indicator dot: the
 * same pair. Unchecked tracks are Mantine's `dark-5`, 13:1 to white.
 */
function darkSwitchTrack(resolved: MantineTheme): Record<string, string> {
  const shade =
    typeof resolved.primaryShade === 'number' ? resolved.primaryShade : resolved.primaryShade.dark
  const out: Record<string, string> = {}
  for (const [name, shades] of Object.entries(resolved.colors)) {
    let s = shade
    while (s < shades.length - 1 && contrastRatio('#ffffff', shades[s] ?? '') < 3) s += 1
    out[switchTrackName(name)] = `var(--mantine-color-${name}-${s})`
  }
  return out
}

function relativeLuminance(hex: string): number {
  const [r = 0, g = 0, b = 0] = [1, 3, 5].map((i) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

/** WCAG contrast ratio of two `#rrggbb` colours. */
export function contrastRatio(a: string, b: string): number {
  const [hi, lo] = [relativeLuminance(a), relativeLuminance(b)].sort((x, y) => y - x)
  return ((hi ?? 0) + 0.05) / ((lo ?? 0) + 0.05)
}
