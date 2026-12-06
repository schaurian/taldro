import type { CSSProperties, ReactNode } from 'react'

/**
 * The status and action icons of the monochrome spec (`docs/design/monochrome.md` §3 and §5), for
 * the account, plan, sign-in and AI screens.
 *
 * Inline SVG with lucide's geometry (ISC licence) rather than a dependency: the app has no icon
 * library and this lane may not add one. Every icon strokes `currentColor`, so it takes the ink of
 * the text it sits in -- the foreground, the muted foreground or the one red -- and carries no
 * colour of its own. Every icon is `aria-hidden`: the WORD beside it is the status, the icon is the
 * second, non-colour signal the spec requires, and a screen reader hears the word once.
 *
 * `data-icon` names the shape, so a test can tell "confirmed" from "not confirmed" without reading
 * path data.
 */
type IconProps = { size?: number; style?: CSSProperties }

function Svg({
  name,
  size = 16,
  style,
  children,
}: IconProps & { name: string; children: ReactNode }): ReactNode {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      data-icon={name}
      style={{ flex: '0 0 auto', ...style }}
    >
      {children}
    </svg>
  )
}

/** An icon set into a line of text: on the text's baseline, a small gap before the words. */
export const inline: CSSProperties = { verticalAlign: '-0.15em', marginInlineEnd: 6 }

/** Error (§5): with `--destructive` text and the words. */
export function CircleAlert(p: IconProps): ReactNode {
  return (
    <Svg name="circle-alert" {...p}>
      <circle cx="12" cy="12" r="10" />
      <line x1="12" x2="12" y1="8" y2="12" />
      <line x1="12" x2="12.01" y1="16" y2="16" />
    </Svg>
  )
}

/** Success (§5): in `--foreground`, with the words. No green. */
export function CircleCheck(p: IconProps): ReactNode {
  return (
    <Svg name="circle-check" {...p}>
      <circle cx="12" cy="12" r="10" />
      <path d="m9 12 2 2 4-4" />
    </Svg>
  )
}

/** Warning (§5): in `--foreground` at 600, on `--muted` with a 1px foreground edge. No amber. */
export function TriangleAlert(p: IconProps): ReactNode {
  return (
    <Svg name="triangle-alert" {...p}>
      <path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3" />
      <path d="M12 9v4" />
      <path d="M12 17h.01" />
    </Svg>
  )
}

/** Info (§5): in `--muted-foreground`. */
export function Info(p: IconProps): ReactNode {
  return (
    <Svg name="info" {...p}>
      <circle cx="12" cy="12" r="10" />
      <path d="M12 16v-4" />
      <path d="M12 8h.01" />
    </Svg>
  )
}

/** Destructive inline (§3): a ghost button in `--destructive` text, never red alone. */
export function Trash2(p: IconProps): ReactNode {
  return (
    <Svg name="trash-2" {...p}>
      <path d="M3 6h18" />
      <path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" />
      <path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2" />
      <line x1="10" x2="10" y1="11" y2="17" />
      <line x1="14" x2="14" y1="11" y2="17" />
    </Svg>
  )
}

/** Signing this browser out: the destructive-inline row action on the current device. */
export function LogOut(p: IconProps): ReactNode {
  return (
    <Svg name="log-out" {...p}>
      <path d="m16 17 5-5-5-5" />
      <path d="M21 12H9" />
      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
    </Svg>
  )
}

/** The AI-draft marker (§5: an AI-draft chip is told apart by icon and wording). */
export function Sparkles(p: IconProps): ReactNode {
  return (
    <Svg name="sparkles" {...p}>
      <path d="M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0 1-.963 0z" />
    </Svg>
  )
}

/** The device this browser is: the "This device" chip. */
export function Monitor(p: IconProps): ReactNode {
  return (
    <Svg name="monitor" {...p}>
      <rect width="20" height="14" x="2" y="3" rx="2" />
      <line x1="8" x2="16" y1="21" y2="21" />
      <line x1="12" x2="12" y1="17" y2="21" />
    </Svg>
  )
}

/** An API token, as opposed to a signed-in session: the "API token" chip. */
export function KeyRound(p: IconProps): ReactNode {
  return (
    <Svg name="key-round" {...p}>
      <path d="M2.586 17.414A2 2 0 0 0 2 18.828V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.172a2 2 0 0 0 1.414-.586l.814-.814a6.5 6.5 0 1 0-4-4z" />
      <circle cx="16.5" cy="7.5" r=".5" fill="currentColor" />
    </Svg>
  )
}

/** A read-only token: the "Read only" chip. */
export function Eye(p: IconProps): ReactNode {
  return (
    <Svg name="eye" {...p}>
      <path d="M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0" />
      <circle cx="12" cy="12" r="3" />
    </Svg>
  )
}
