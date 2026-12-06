import {
  ActionIcon,
  Badge,
  Button,
  Checkbox,
  Chip,
  createTheme,
  DEFAULT_THEME,
  defaultVariantColorsResolver,
  Modal,
  parseThemeColor,
  Radio,
  Switch,
} from '@mantine/core'
import type {
  CSSVariablesResolver,
  MantineColorsTuple,
  MantineTheme,
  MantineThemeOverride,
  VariantColorsResolver,
} from '@mantine/core'

/**
 * The taldro design language, in the one place that defines it: MONOCHROME.
 *
 * `docs/design/monochrome.md` is the spec. Black on white in the light scheme, white on black in
 * the dark one, greys only for surfaces, edges and secondary text, and exactly one hue: the red of
 * an error or a destructive action. The scheme follows the system (`defaultColorScheme="auto"` in
 * `Providers.tsx`). `docs/design-tokens.md` maps each token onto the Mantine slot that carries it.
 *
 * How the spec lands on Mantine. The spec names its tokens the way shadcn/ui does (`--background`,
 * `--foreground`, `--muted`, `--destructive`, ...), and `cssVariablesResolver` publishes every one
 * of them under exactly that name, per scheme, from `anchors` below. Everything else is wiring:
 *
 *   - Every palette's dynamic variables (`-filled`, `-light`, `-text`, ...) are pointed at those
 *     tokens, so a `color=` prop picks a ROLE -- neutral or destructive -- and never a hue.
 *   - `brand` and `pending` are the neutral ink (the spec has no green, amber or cardboard), and
 *     `danger` is the one red. Mantine's stock palettes are overwritten the same way (`red` is the
 *     red, everything else neutral), so a `color="teal"` that slips through paints grey, not teal.
 *   - The pre-monochrome `--taldro-*` aliases are retired: every call site reads the spec names.
 */

/** The spec's section 1 tokens, per scheme. Exported so tests and docs read them, not retype them. */
export const anchors = {
  light: {
    background: '#ffffff',
    foreground: '#000000',
    mutedForeground: '#525252',
    disabledForeground: '#8a8a8a',
    card: '#fafafa',
    popover: '#f5f5f5',
    surfaceContainerHigh: '#ebebeb',
    muted: '#e0e0e0',
    input: '#767676',
    border: '#d4d4d4',
    divider: '#e5e5e5',
    primary: '#000000',
    primaryForeground: '#ffffff',
    primaryHover: '#262626',
    primaryPressed: '#404040',
    primaryContainer: '#e0e0e0',
    onPrimaryContainer: '#000000',
    inverseSurface: '#000000',
    inverseOnSurface: '#ffffff',
    destructive: '#d70015',
    destructiveForeground: '#ffffff',
    /** Not in the spec's table: the filled destructive hover, darker so its white label gains. */
    destructiveHover: '#b00012',
    errorContainer: '#ffe9e7',
    onErrorContainer: '#d70015',
    ring: '#000000',
    scrim: 'rgba(0, 0, 0, 0.4)',
    /** The spec's Secondary (outline) button hover fill. */
    secondaryHover: '#f5f5f5',
    /** The spec's Ghost hover and pressed: the foreground at 8% and 12%. */
    stateHover: 'rgba(0, 0, 0, 0.08)',
    statePressed: 'rgba(0, 0, 0, 0.12)',
    /** The spec's disabled border: the foreground at 12%. */
    disabledBorder: 'rgba(0, 0, 0, 0.12)',
  },
  dark: {
    background: '#000000',
    foreground: '#ffffff',
    mutedForeground: '#a3a3a3',
    disabledForeground: '#737373',
    card: '#0a0a0a',
    popover: '#141414',
    surfaceContainerHigh: '#1f1f1f',
    muted: '#292929',
    input: '#8a8a8a',
    border: '#333333',
    divider: '#262626',
    primary: '#ffffff',
    primaryForeground: '#000000',
    primaryHover: '#d9d9d9',
    primaryPressed: '#bfbfbf',
    primaryContainer: '#333333',
    onPrimaryContainer: '#ffffff',
    inverseSurface: '#ffffff',
    inverseOnSurface: '#000000',
    destructive: '#ff453a',
    destructiveForeground: '#000000',
    destructiveHover: '#ff6961',
    errorContainer: '#3d0a08',
    onErrorContainer: '#ff453a',
    ring: '#ffffff',
    scrim: 'rgba(0, 0, 0, 0.7)',
    secondaryHover: '#1f1f1f',
    stateHover: 'rgba(255, 255, 255, 0.08)',
    statePressed: 'rgba(255, 255, 255, 0.12)',
    disabledBorder: 'rgba(255, 255, 255, 0.12)',
  },
} as const

export type Token = keyof (typeof anchors)['light']

/** `mutedForeground` -> `--muted-foreground`: the spec's CSS name for a token. */
export const tokenVar = (token: Token) =>
  `--${token.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`

/**
 * The ten-step ramps. Mantine reads a ramp by SLOT, not by lightness, so these are laid out by
 * what Mantine paints from each index, which is why two of them are not monotonic.
 *
 * `neutral` (every palette but the red): `primaryShade` is 7 in light and 4 in dark, so 7 is the
 * light primary (black) and 8 its hover; 4 the dark primary (white) and 3 its hover.
 */
const neutral: MantineColorsTuple = [
  '#f5f5f5',
  '#ebebeb',
  '#e0e0e0',
  '#d9d9d9',
  '#ffffff',
  '#737373',
  '#525252',
  '#000000',
  '#262626',
  '#141414',
]

/** The one red: 7 the light destructive and 8 its hover, 4 the dark one and 3 its hover. */
const danger: MantineColorsTuple = [
  '#ffe9e7',
  '#ffd6d2',
  '#ffb3ab',
  '#ff6961',
  '#ff453a',
  '#f0202a',
  '#e00a1d',
  '#d70015',
  '#b00012',
  '#3d0a08',
]

/**
 * Mantine's light-scheme greys, by slot: 0 the default hover, 1 the segment track and filled
 * input, 2 and 3 the popover, paper and fieldset edges (`--border`), 4 the checkbox and input
 * edge (`--input`), 6 dimmed text, 9 the tooltip (inverse surface).
 */
const gray: MantineColorsTuple = [
  '#f5f5f5',
  '#e0e0e0',
  '#d4d4d4',
  '#d4d4d4',
  '#767676',
  '#737373',
  '#525252',
  '#404040',
  '#262626',
  '#000000',
]

/**
 * Mantine's dark-scheme greys, by slot: 0 text, 2 dimmed, 3 placeholder, 4 edges (`--border`),
 * 5 hover, selected segment and the unchecked switch track (the spec's #333333), 6 popover and
 * raised surfaces (`--popover`), 7 the body, 8 the segment track (`--muted`).
 */
const dark: MantineColorsTuple = [
  '#ffffff',
  '#d9d9d9',
  '#a3a3a3',
  '#8a8a8a',
  '#333333',
  '#333333',
  '#141414',
  '#000000',
  '#292929',
  '#0a0a0a',
]

/** The palettes that are the red. Every other palette is the neutral ink. */
const destructivePalettes = new Set(['danger', 'red'])

/** Mantine's stock palettes, overwritten: `red` is the red, the rest neutral. */
const stock = Object.fromEntries(
  Object.keys(DEFAULT_THEME.colors)
    .filter((name) => name !== 'dark' && name !== 'gray')
    .map((name) => [name, destructivePalettes.has(name) ? danger : neutral]),
)

const sans = 'system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif'

export const theme: MantineThemeOverride = createTheme({
  primaryColor: 'brand',
  black: anchors.light.foreground,
  white: anchors.light.background,
  primaryShade: { light: 7, dark: 4 },
  /**
   * Mantine's own transitions (menus, popovers, the burger) go instant under the OS "reduce
   * motion" setting; `reset.css` does the same for every CSS transition and animation.
   */
  respectReducedMotion: true,

  /**
   * A filled control's text reads a per-palette variable instead of Mantine's hard-coded white:
   * the dark scheme's primary fill IS white, so its label must be black. See `onFilled` below.
   * A palette with an explicit shade (`brand.7`), a raw CSS colour or an `autoContrast` request
   * keeps Mantine's own answer.
   */
  variantColorResolver: filledTextResolver,

  colors: {
    ...stock,
    // The names say what a colour MEANS at the call site; all but `danger` are one neutral ink.
    brand: neutral,
    pending: neutral,
    danger,
    gray,
    dark,
  },

  /** Controls 10px, cards and sheets 16px, chips 6px (spec section 2). */
  defaultRadius: 'md',
  radius: { xs: '4px', sm: '6px', md: '10px', lg: '16px', xl: '20px' },

  spacing: { xs: '6px', sm: '10px', md: '16px', lg: '24px', xl: '36px' },

  /**
   * `md` is 16px and `md` is the default control size (see `components` below). Never below 16px
   * for anything typed into: iOS Safari zooms the viewport on a focused field under it and the
   * page does not zoom back out. That floor is why body stays at 16 rather than the spec's 15.
   */
  fontSizes: { xs: '12px', sm: '14px', md: '16px', lg: '18px', xl: '22px' },
  lineHeights: { xs: '1.35', sm: '1.4', md: '1.5', lg: '1.55', xl: '1.6' },

  fontFamily: sans,
  fontFamilyMonospace:
    'ui-monospace, SFMono-Regular, "SF Mono", Menlo, Consolas, "Liberation Mono", monospace',

  /**
   * Brand comes from type, not colour: DejaVu Sans is the geometry of the mark. No webfont is
   * shipped, so a device without it falls back to the system sans.
   */
  headings: {
    fontFamily: `"DejaVu Sans", ${sans}`,
    fontWeight: '700',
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
   * `md` everywhere a value is typed or pressed: Mantine's default `sm` is a 14px font in a 36px
   * box, under the touch target and under the 16px iOS needs.
   *
   * `withAsterisk: false` everywhere is not cosmetic. Mantine defaults it to the `required` prop,
   * so a required field's label becomes "Name *" -- and the label is the field's accessible NAME.
   */
  components: {
    // A pressed control is told apart from a hovered one (spec section 3): `components.css` paints
    // `:active` from `--taldro-pressed`, which these set per palette and variant.
    Button: Button.extend({
      defaultProps: { size: 'md' },
      vars: (t, props) => ({ root: pressedVars(t, props.color, props.variant ?? 'filled') }),
    }),
    ActionIcon: ActionIcon.extend({
      defaultProps: { size: 'lg', variant: 'subtle' },
      vars: (t, props) => ({ root: pressedVars(t, props.color, props.variant ?? 'subtle') }),
    }),
    // The scrim is the spec's token (.40 light, .70 dark) and nothing behind a dialog is blurred
    // (sections 1 and 7). A call site that passes its own `overlayProps` replaces this whole.
    Modal: Modal.extend({
      defaultProps: { overlayProps: { color: 'var(--scrim)', backgroundOpacity: 1 } },
    }),
    TextInput: { defaultProps: { size: 'md', withAsterisk: false } },
    PasswordInput: { defaultProps: { size: 'md', withAsterisk: false } },
    Textarea: { defaultProps: { size: 'md', withAsterisk: false } },
    NativeSelect: { defaultProps: { size: 'md', withAsterisk: false } },
    // A Badge or Chip with no `color` (and a Badge with no `variant`), and a filled Checkbox, never
    // ask `variantColorResolver`: Mantine's stylesheet paints their text and tick plain white,
    // which is white on white on the dark scheme's primary. Point them at the filled-text variable.
    Badge: Badge.extend({
      vars: (t, props) => ({
        root:
          props.color === undefined && props.variant === undefined
            ? { '--badge-color': onFilledVar(t, undefined) }
            : {},
      }),
    }),
    Chip: Chip.extend({
      vars: (t, props) => ({
        root: props.color === undefined ? { '--chip-color': onFilledVar(t, undefined) } : {},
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
    // A checked Switch's track is the foreground (or the red); its thumb is set in components.css.
    Switch: Switch.extend({
      vars: (t, props) => {
        const track = switchTrackVar(t, props.color)
        return { root: track === undefined ? {} : { '--switch-color': track } }
      },
    }),
    // A checked Radio's dot is Mantine's white on the fill: white on white in the dark scheme.
    Radio: Radio.extend({
      defaultProps: { size: 'md' },
      vars: (t, props) => ({
        root:
          props.iconColor === undefined &&
          !(props.autoContrast ?? t.autoContrast) &&
          (props.variant ?? 'filled') === 'filled'
            ? { '--radio-icon-color': onFilledVar(t, props.color) }
            : {},
      }),
    }),
    // The link colour is the text colour, so the underline is the only cue (WCAG 1.4.1).
    Anchor: { defaultProps: { underline: 'always' } },
    // A modal's title bar is a `<header>`, which a browser exposes as a SECOND banner landmark
    // next to the app shell's while the dialog is open. The dialog is already its own landmark.
    ModalHeader: { defaultProps: { component: 'div' } },
    // One box treatment on a form: a `Fieldset` and the `Paper` beside it hold the same content.
    Fieldset: { defaultProps: { radius: 'lg', p: 'md', bg: 'var(--card)' } },
  },
})

/** The variable a filled control of palette `name` takes its text colour from. */
const filledTextVar = (name: string) => `--taldro-on-filled-${name}`

/** The variable a checked Switch of palette `name` takes its track colour from. */
const switchTrackName = (name: string) => `--taldro-switch-on-${name}`

const ref = (token: Token) => `var(${tokenVar(token)})`

/**
 * What every palette paints, as spec tokens. The same references in both schemes: the tokens
 * themselves change per scheme.
 *
 * A neutral `light` control (a Badge, a light Button, an active NavLink) is a `--muted` chip with
 * `--foreground` text. `subtle` and `outline` hover with the ghost's 8% foreground wash. The red's
 * tinted fill is `errorContainer` at rest AND on hover: the red ink measures 4.63:1 on that
 * container and less on anything darker, so a hover may not deepen it.
 */
function paletteVariables(name: string): Record<string, string> {
  const red = destructivePalettes.has(name)
  const p = `--mantine-color-${name}`
  const ink = red ? ref('destructive') : ref('foreground')
  return {
    [`${p}-text`]: ink,
    [`${p}-filled`]: red ? ref('destructive') : ref('primary'),
    [`${p}-filled-hover`]: red ? ref('destructiveHover') : ref('primaryHover'),
    [`${p}-light`]: red ? ref('errorContainer') : ref('muted'),
    [`${p}-light-hover`]: red ? ref('errorContainer') : ref('stateHover'),
    [`${p}-light-color`]: ink,
    [`${p}-outline`]: ink,
    [`${p}-outline-hover`]: red ? ref('errorContainer') : ref('stateHover'),
    [filledTextVar(name)]: red ? ref('destructiveForeground') : ref('primaryForeground'),
    [switchTrackName(name)]: ink,
  }
}

function schemeVariables(scheme: 'light' | 'dark', resolved: MantineTheme): Record<string, string> {
  const a = anchors[scheme]
  const out: Record<string, string> = {}
  for (const [token, value] of Object.entries(a)) out[tokenVar(token as Token)] = value
  Object.assign(out, {
    '--mantine-color-body': a.background,
    '--mantine-color-text': a.foreground,
    '--mantine-color-bright': a.foreground,
    '--mantine-color-dimmed': a.mutedForeground,
    '--mantine-color-placeholder': a.mutedForeground,
    '--mantine-color-anchor': a.foreground,
    '--mantine-color-error': a.destructive,
    '--mantine-primary-color-contrast': a.primaryForeground,
    // `variant="default"` is the spec's Secondary: an outline in the ink, no fill.
    '--mantine-color-default': 'transparent',
    '--mantine-color-default-hover': a.secondaryHover,
    '--mantine-color-default-color': a.foreground,
    '--mantine-color-default-border': a.foreground,
    // Disabled: no fill, the disabled ink, a 12% edge (disabled text is exempt from 1.4.3).
    '--mantine-color-disabled': 'transparent',
    '--mantine-color-disabled-color': a.disabledForeground,
    '--mantine-color-disabled-border': a.disabledBorder,
  })
  for (const name of Object.keys(resolved.colors)) Object.assign(out, paletteVariables(name))
  return out
}

export const cssVariablesResolver: CSSVariablesResolver = (resolved) => ({
  variables: {},
  light: schemeVariables('light', resolved),
  dark: schemeVariables('dark', resolved),
})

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

/**
 * The `:active` fill of a Button or ActionIcon of palette `color` and `variant`: a filled neutral
 * goes to `primaryPressed`, a filled red to its hover (the spec names no pressed red), and every
 * unfilled neutral to the ghost's 12% wash. An unfilled red stays on `errorContainer`, the one
 * fill its ink keeps 4.5:1 on. A shade or a raw colour keeps Mantine's own hover.
 */
function pressedVars(
  theme: MantineTheme,
  color: string | undefined,
  variant: string,
): Record<string, string> {
  const parsed = parseThemeColor({ color: color ?? theme.primaryColor, theme })
  if (!parsed.isThemeColor || parsed.shade !== undefined) return {}
  const red = destructivePalettes.has(parsed.color)
  const filled = variant === 'filled'
  const value = filled
    ? ref(red ? 'destructiveHover' : 'primaryPressed')
    : red
      ? ref('errorContainer')
      : // The Secondary's hover is already an opaque step (#F5F5F5 / #1F1F1F), and the 12% wash
        // over black IS #1F1F1F: pressed takes the next step, `--muted`.
        ref(variant === 'default' ? 'muted' : 'statePressed')
  return { '--taldro-pressed': value }
}

/** The track variable for `color` (default: the primary), or undefined for a shade or a raw colour. */
function switchTrackVar(theme: MantineTheme, color: string | undefined): string | undefined {
  const parsed = parseThemeColor({ color: color ?? theme.primaryColor, theme })
  return parsed.isThemeColor && parsed.shade === undefined
    ? `var(${switchTrackName(parsed.color)})`
    : undefined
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
