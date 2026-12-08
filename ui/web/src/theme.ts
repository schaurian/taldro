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
 * The taldro design language, in the one place that defines it: LIGHT AND DARK.
 *
 * `docs/design/theme.md` is the spec. Dark text on white in the light scheme, white text on a
 * configurable dark grey (`DARK_BASE`) in the dark one, neutral greys for surfaces and edges, and
 * taldro's colours as accents: the teal brand, the semantic triple (green resolved, amber pending,
 * red destructive) and kraft for the decorative item number and tag chips. The scheme follows the
 * system (`defaultColorScheme="auto"` in `Providers.tsx`) with a manual override under Appearance.
 * `docs/design-tokens.md` maps each token onto the Mantine slot that carries it.
 *
 * How the spec lands on Mantine. The spec names its tokens the way shadcn/ui does (`--background`,
 * `--foreground`, `--muted`, `--primary`, `--destructive`, ...), and `cssVariablesResolver`
 * publishes every one of them under exactly that name, per scheme, from `anchors` below:
 *
 *   - Every palette's dynamic variables (`-filled`, `-light`, `-text`, ...) are pointed at those
 *     tokens through `roles`, so a `color=` prop picks a ROLE -- `brand`, `ok`, `pending`, `kraft`,
 *     `danger` or the neutral ink -- and never a hue. Mantine's stock palettes are overwritten
 *     (`red` is the red, everything else neutral), so a `color="teal"` that slips through paints
 *     grey rather than Mantine's own teal.
 *   - The pre-redesign `--taldro-*` aliases are retired: every call site reads the spec names.
 */

/**
 * The dark scheme's ONE base colour. The owner asked for a dark grey rather than full black, and for
 * it to be configurable (2026-12-06): change this value and every dark surface, edge and on-fill ink
 * follows. In CSS it is `--dark-base`, published on `:root` in both schemes, and every dark token
 * that is a surface is a `color-mix()` of it -- so overriding `--dark-base` at run time (devtools,
 * an inline style on `<html>`) rethemes the page live as well.
 *
 * Text, control edges and the red are fixed: `foreground`, `mutedForeground`, `input` and
 * `destructive` keep 4.5:1 (3:1 for the edge) on every derived surface for a base up to about
 * #222222; `theme.test.ts` checks the default. The dark `theme-color` meta in `index.html` and
 * `public/theme-init.js` cannot read a CSS variable and carry this value literally (tested).
 */
export const DARK_BASE = '#1a1a1a'

/** The dark tokens that ARE the base: the page, and the ink on every light fill (no pure black). */
const darkIsBase = [
  'background',
  'primaryForeground',
  'inkForeground',
  'successForeground',
  'warningForeground',
  'tertiaryForeground',
  'inverseOnSurface',
  'destructiveForeground',
] as const

/** The dark surfaces and edges, as the percentage of white mixed into the base. */
export const darkSteps = {
  card: 3,
  popover: 6,
  surfaceContainerHigh: 9,
  secondaryHover: 9,
  divider: 10,
  muted: 12,
  border: 16,
  selected: 16,
} as const

/** The dark accents: teal (the brand), the semantic triple and kraft (decorative). */
const darkHue = {
  primary: '#4fc1cc',
  success: '#4dbe85',
  warning: '#e0a93f',
  tertiary: '#ddb97f',
  destructive: '#ff6961',
} as const

/** The dark tinted containers: the percentage of their hue mixed into the base. */
export const darkTints = {
  primaryContainer: ['primary', 20],
  successContainer: ['success', 16],
  warningContainer: ['warning', 16],
  tertiaryContainer: ['tertiary', 16],
  errorContainer: ['destructive', 12],
} as const

/** `color-mix(in srgb, base, other pct%)`, computed: what the browser paints for those inputs. */
export function mixSrgb(base: string, other: string, pct: number): string {
  const ch = (hex: string, i: number) => parseInt(hex.slice(1 + 2 * i, 3 + 2 * i), 16)
  return `#${[0, 1, 2]
    .map((i) =>
      Math.round(ch(base, i) * (1 - pct / 100) + ch(other, i) * (pct / 100))
        .toString(16)
        .padStart(2, '0'),
    )
    .join('')}`
}

/** The dark tokens that do not derive from the base. */
const darkFixed = {
  foreground: '#ffffff',
  mutedForeground: '#adadad',
  disabledForeground: '#737373',
  input: '#8a8a8a',
  ink: '#ffffff',
  inkHover: '#d9d9d9',
  inkPressed: '#bfbfbf',
  primary: darkHue.primary,
  primaryHover: '#79cfd8',
  primaryPressed: '#9ddde3',
  onPrimaryContainer: '#bfebef',
  success: darkHue.success,
  onSuccessContainer: darkHue.success,
  warning: darkHue.warning,
  onWarningContainer: darkHue.warning,
  tertiary: darkHue.tertiary,
  onTertiaryContainer: '#f2e2c4',
  inverseSurface: '#ffffff',
  destructive: darkHue.destructive,
  destructiveHover: '#ff8a84',
  onErrorContainer: darkHue.destructive,
  ring: '#ffffff',
  scrim: 'rgba(0, 0, 0, 0.7)',
  stateHover: 'rgba(255, 255, 255, 0.08)',
  statePressed: 'rgba(255, 255, 255, 0.12)',
  disabledBorder: 'rgba(255, 255, 255, 0.12)',
} as const

/** Every dark token as a colour, for a given base: the mirror tests and contrast checks read. */
export function darkAnchors(base: string): Record<Token, string> {
  const out: Record<string, string> = { ...darkFixed }
  for (const t of darkIsBase) out[t] = base
  for (const [t, pct] of Object.entries(darkSteps)) out[t] = mixSrgb(base, '#ffffff', pct)
  for (const [t, [hue, pct]] of Object.entries(darkTints)) out[t] = mixSrgb(base, darkHue[hue], pct)
  // Every token has a dark value: `darkFixed`, `darkIsBase`, `darkSteps` and `darkTints` together
  // cover the light list (tested).
  return out
}

/** Every dark token as the CSS the page carries: derived ones read `--dark-base`. */
export function darkCss(token: Token): string {
  if ((darkIsBase as readonly string[]).includes(token)) return 'var(--dark-base)'
  if (token in darkSteps)
    return `color-mix(in srgb, var(--dark-base), #ffffff ${darkSteps[token as keyof typeof darkSteps]}%)`
  if (token in darkTints) {
    const [hue, pct] = darkTints[token as keyof typeof darkTints]
    return `color-mix(in srgb, var(--dark-base), ${darkHue[hue]} ${pct}%)`
  }
  return darkFixed[token as keyof typeof darkFixed]
}

/**
 * The spec's section 1 tokens, per scheme. Exported so tests and docs read them, not retype them.
 * The dark ones are the colours `DARK_BASE` resolves to; the page itself carries `darkCss`.
 */
const lightAnchors = {
  background: '#ffffff',
  foreground: '#000000',
  mutedForeground: '#525252',
  disabledForeground: '#8a8a8a',
  card: '#fafafa',
  popover: '#f5f5f5',
  surfaceContainerHigh: '#ebebeb',
  muted: '#e0e0e0',
  /** A selected segment, an unchecked switch track (the dark scheme's next neutral step). */
  selected: '#e0e0e0',
  input: '#767676',
  border: '#d4d4d4',
  divider: '#e5e5e5',
  /** The neutral filled control (a `color="gray"` button): the text colour as a fill. */
  ink: '#000000',
  inkForeground: '#ffffff',
  inkHover: '#262626',
  inkPressed: '#404040',
  /** The brand: taldro's teal. Filled buttons, links, the active nav entry, tonal badges. */
  primary: '#0c6871',
  primaryForeground: '#ffffff',
  primaryHover: '#0a4f57',
  primaryPressed: '#053a40',
  primaryContainer: '#bfebef',
  onPrimaryContainer: '#00363b',
  /** The semantic triple: resolved / restored / online, pending / caution, and the red below. */
  success: '#1f6f43',
  successForeground: '#ffffff',
  successContainer: '#c6eed6',
  onSuccessContainer: '#1f6f43',
  /** Darker than the pre-redesign #8a5a00, which measured 4.49:1 on `--muted`. */
  warning: '#7a4f00',
  warningForeground: '#ffffff',
  warningContainer: '#ffe2a8',
  onWarningContainer: '#6a4400',
  /** Kraft, the cardboard of the mark's box: DECORATIVE ONLY (item numbers, tag chips). */
  tertiary: '#7a5b30',
  tertiaryForeground: '#ffffff',
  tertiaryContainer: '#f2e2c4',
  onTertiaryContainer: '#2b1d07',
  inverseSurface: '#000000',
  inverseOnSurface: '#ffffff',
  destructive: '#d70015',
  destructiveForeground: '#ffffff',
  /** The filled destructive hover, darker so its white label gains. */
  destructiveHover: '#b00012',
  errorContainer: '#ffe9e7',
  onErrorContainer: '#d70015',
  ring: '#000000',
  scrim: 'rgba(0, 0, 0, 0.4)',
  /** The Secondary (outline) button hover fill. */
  secondaryHover: '#f5f5f5',
  /** The Ghost hover and pressed: the foreground at 8% and 12%. */
  stateHover: 'rgba(0, 0, 0, 0.08)',
  statePressed: 'rgba(0, 0, 0, 0.12)',
  /** The disabled border: the foreground at 12%. */
  disabledBorder: 'rgba(0, 0, 0, 0.12)',
}

export type Token = keyof typeof lightAnchors

/** Every token, in the order the light scheme lists them. */
const tokens = Object.keys(lightAnchors) as Token[]

export const anchors: { light: Record<Token, string>; dark: Record<Token, string> } = {
  light: lightAnchors,
  dark: darkAnchors(DARK_BASE),
}

/** `mutedForeground` -> `--muted-foreground`: the spec's CSS name for a token. */
export const tokenVar = (token: Token) =>
  `--${token.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`

/**
 * The ten-step ramps. Mantine reads a ramp by SLOT, not by lightness, so these are laid out by
 * what Mantine paints from each index, which is why two of them are not monotonic.
 *
 * Every coloured ramp follows `primaryShade` (7 in light, 4 in dark): 7 is the light ink and 8 its
 * hover, 4 the dark ink and 3 its hover. The rest are the pre-redesign OKLab steps between them.
 *
 * `neutral` (Mantine's stock palettes but the red): 7 the light ink (black), 4 the dark one (white).
 */
const brand: MantineColorsTuple = [
  '#e7f7f8',
  '#bfebef',
  '#9ddde3',
  anchors.dark.primaryHover,
  anchors.dark.primary,
  '#3aa2ad',
  '#25858e',
  anchors.light.primary,
  anchors.light.primaryHover,
  '#053a40',
]

/** Resolved, restored, online: green. */
const ok: MantineColorsTuple = [
  '#e7f6ed',
  anchors.light.successContainer,
  '#9adcb8',
  '#72cd9e',
  anchors.dark.success,
  '#2f9c66',
  '#248455',
  anchors.light.success,
  '#155433',
  '#04301a',
]

/** Pending, expiring, caution: amber. */
const pending: MantineColorsTuple = [
  '#fff6e2',
  anchors.light.warningContainer,
  '#ffd27c',
  '#f2bd58',
  anchors.dark.warning,
  '#c08c24',
  '#a3730f',
  anchors.light.warning,
  '#6a4400',
  '#3a2600',
]

/** Kraft, the M3 tertiary: DECORATIVE ONLY, the item number and tag chips. Never a state. */
const kraft: MantineColorsTuple = [
  '#faf3e6',
  anchors.light.tertiaryContainer,
  '#ebd4ad',
  '#e4c796',
  anchors.dark.tertiary,
  '#bb9864',
  '#9a7949',
  anchors.light.tertiary,
  '#5b4422',
  '#2b1d07',
]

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
  anchors.dark.destructiveHover,
  anchors.dark.destructive,
  '#f0202a',
  '#e00a1d',
  '#d70015',
  '#b00012',
  anchors.dark.errorContainer,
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
 * 5 hover, selected segment and the unchecked switch track (`selected`), 6 popover and
 * raised surfaces (`--popover`), 7 the body, 8 the segment track (`--muted`), 9 `--card`. Every
 * slot mirrors a dark token, so it moves with `DARK_BASE`.
 */
const dark: MantineColorsTuple = [
  anchors.dark.foreground,
  anchors.dark.inkHover,
  anchors.dark.mutedForeground,
  anchors.dark.input,
  anchors.dark.border,
  anchors.dark.selected,
  anchors.dark.popover,
  anchors.dark.background,
  anchors.dark.muted,
  anchors.dark.card,
]

/**
 * The same slots as the tokens they mirror, published as `var(--token)` in the dark scheme so
 * Mantine's own dark surfaces (inputs, menus, hovers, the segment track) follow `--dark-base` too.
 */
const darkSlots: readonly Token[] = [
  'foreground',
  'inkHover',
  'mutedForeground',
  'input',
  'border',
  'selected',
  'popover',
  'background',
  'muted',
  'card',
]

/** The palettes that are the red. */
const destructivePalettes = new Set(['danger', 'red'])

/**
 * What a palette MEANS, as the tokens it paints with. A call site names a role (`brand`, `ok`,
 * `pending`, `kraft`, `danger`), never a hue; every other palette is the neutral ink.
 */
type Role = {
  ink: Token
  fill: Token
  fillHover: Token
  fillPressed: Token
  onFill: Token
  container: Token
  onContainer: Token
}
const roles: Record<string, Role> = {
  brand: {
    ink: 'primary',
    fill: 'primary',
    fillHover: 'primaryHover',
    fillPressed: 'primaryPressed',
    onFill: 'primaryForeground',
    container: 'primaryContainer',
    // The teal itself on its tint (M3's text button): a ghost, a badge and the current nav entry
    // read as the brand. 5.0:1 light, 5.5:1 dark.
    onContainer: 'primary',
  },
  ok: {
    ink: 'success',
    fill: 'success',
    fillHover: 'success',
    fillPressed: 'success',
    onFill: 'successForeground',
    container: 'successContainer',
    onContainer: 'onSuccessContainer',
  },
  pending: {
    ink: 'warning',
    fill: 'warning',
    fillHover: 'warning',
    fillPressed: 'warning',
    onFill: 'warningForeground',
    container: 'warningContainer',
    onContainer: 'onWarningContainer',
  },
  kraft: {
    ink: 'tertiary',
    fill: 'tertiary',
    fillHover: 'tertiary',
    fillPressed: 'tertiary',
    onFill: 'tertiaryForeground',
    container: 'tertiaryContainer',
    onContainer: 'onTertiaryContainer',
  },
  danger: {
    ink: 'destructive',
    fill: 'destructive',
    fillHover: 'destructiveHover',
    // The spec names no pressed red: pressed is the hover.
    fillPressed: 'destructiveHover',
    onFill: 'destructiveForeground',
    container: 'errorContainer',
    onContainer: 'onErrorContainer',
  },
}
roles.red = roles.danger as Role
/** The neutral ink: black on white, white on the dark grey. `container` is the `--muted` chip. */
const neutralRole: Role = {
  ink: 'foreground',
  fill: 'ink',
  fillHover: 'inkHover',
  fillPressed: 'inkPressed',
  onFill: 'inkForeground',
  container: 'muted',
  onContainer: 'foreground',
}
const roleOf = (name: string): Role => roles[name] ?? neutralRole

/** Mantine's stock palettes, overwritten: `red` is the red, the rest neutral. */
const stock = Object.fromEntries(
  Object.keys(DEFAULT_THEME.colors)
    .filter((name) => name !== 'dark' && name !== 'gray')
    .map((name) => [name, destructivePalettes.has(name) ? danger : neutral]),
)

const sans = 'system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif'

/** The `@font-face` family `styles/fonts.css` declares: the bundled DejaVu Sans Bold. */
export const DISPLAY_FACE = '"taldro display"'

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
   * the dark scheme's fills are light, so their label is the dark base. See `onFilled` below.
   * A palette with an explicit shade (`brand.7`), a raw CSS colour or an `autoContrast` request
   * keeps Mantine's own answer.
   */
  variantColorResolver: filledTextResolver,

  colors: {
    ...stock,
    // The names say what a colour MEANS at the call site (see `roles`).
    brand,
    ok,
    pending,
    kraft,
    danger,
    gray,
    dark,
  },

  /** Controls 10px, cards and sheets 16px, chips 6px (spec section 2). */
  defaultRadius: 'md',
  radius: { xs: '4px', sm: '6px', md: '10px', lg: '16px', xl: '20px' },

  /**
   * The spec's spacing scale is 4, 8, 12, 16, 24, 32 (section 4) and the app paints the same steps.
   * Mantine has five keys for six values: `md` stays 16 because it is Mantine's default gap and
   * padding nearly everywhere, so 12 is the one step without a key (write `12px` where it is meant).
   */
  spacing: { xs: '4px', sm: '8px', md: '16px', lg: '24px', xl: '32px' },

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
   * Brand comes from type, not colour: DejaVu Sans Bold is the geometry of the mark. Self-hosted as
   * `taldro display` (`styles/fonts.css`), so every device gets it, as the apps do; the system sans
   * is the fallback while it loads (`font-display: swap`).
   */
  headings: {
    fontFamily: `${DISPLAY_FACE}, "DejaVu Sans", ${sans}`,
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
  const r = roleOf(name)
  const p = `--mantine-color-${name}`
  const ink = ref(r.ink)
  // A tinted container keeps its ink's contrast only on itself, so a tinted control's hover stays
  // on it; the neutral one hovers with the ghost's 8% wash.
  const hover = r === neutralRole ? ref('stateHover') : ref(r.container)
  return {
    [`${p}-text`]: ink,
    [`${p}-filled`]: ref(r.fill),
    [`${p}-filled-hover`]: ref(r.fillHover),
    [`${p}-light`]: ref(r.container),
    [`${p}-light-hover`]: hover,
    [`${p}-light-color`]: ref(r.onContainer),
    [`${p}-outline`]: ink,
    [`${p}-outline-hover`]: hover,
    [filledTextVar(name)]: ref(r.onFill),
    [switchTrackName(name)]: ink,
  }
}

function schemeVariables(scheme: 'light' | 'dark', resolved: MantineTheme): Record<string, string> {
  // Light: the literal tokens. Dark: `darkCss`, so the derived ones read `--dark-base`.
  const a = Object.fromEntries(
    tokens.map((t) => [t, scheme === 'dark' ? darkCss(t) : anchors.light[t]]),
  ) as Record<Token, string>
  const out: Record<string, string> = {}
  for (const t of tokens) out[tokenVar(t)] = a[t]
  Object.assign(out, {
    '--mantine-color-body': a.background,
    '--mantine-color-text': a.foreground,
    '--mantine-color-bright': a.foreground,
    '--mantine-color-dimmed': a.mutedForeground,
    '--mantine-color-placeholder': a.mutedForeground,
    // Links are the brand, always underlined (the underline is the cue, WCAG 1.4.1).
    '--mantine-color-anchor': a.primary,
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
  if (scheme === 'dark') darkSlots.forEach((t, i) => (out[`--mantine-color-dark-${i}`] = ref(t)))
  for (const name of Object.keys(resolved.colors)) Object.assign(out, paletteVariables(name))
  return out
}

export const cssVariablesResolver: CSSVariablesResolver = (resolved) => ({
  // On `:root` in both schemes, so a light-scheme rule (the camera letterbox) can read it too.
  variables: { '--dark-base': DARK_BASE },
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
 * The `:active` fill of a Button or ActionIcon of palette `color` and `variant`: a filled control
 * goes to its role's pressed fill, an unfilled neutral to the ghost's 12% wash (the Secondary to
 * `--muted`), and an unfilled tinted control stays on its container, the one fill its ink keeps
 * 4.5:1 on. A shade or a raw colour keeps Mantine's own hover.
 */
function pressedVars(
  theme: MantineTheme,
  color: string | undefined,
  variant: string,
): Record<string, string> {
  const parsed = parseThemeColor({ color: color ?? theme.primaryColor, theme })
  if (!parsed.isThemeColor || parsed.shade !== undefined) return {}
  const r = roleOf(parsed.color)
  // `default` is the Secondary: a neutral outline whatever its palette, pressed onto `--muted`.
  const value =
    variant === 'filled'
      ? ref(r.fillPressed)
      : variant === 'default'
        ? ref('muted')
        : r !== neutralRole
          ? ref(r.container)
          : ref('statePressed')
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
