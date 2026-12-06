import type { CSSProperties, ReactNode } from 'react'

/**
 * The four status glyphs of the monochrome spec (docs/design/monochrome.md, section 5): every
 * status carries an icon AND words, so colour never carries the meaning alone.
 *
 * Drawn inline rather than from `lucide-react`: the paths are lucide's (ISC), and four glyphs do
 * not justify a dependency. `currentColor`, so each takes the ink of the text it stands beside --
 * the red only where that text is the red. `aria-hidden`, because the words next to it are what a
 * screen reader reads; `data-icon` is the hook the tests find it by.
 */
export type StatusIconName = 'circle-alert' | 'circle-check' | 'triangle-alert' | 'info'

const paths: Record<StatusIconName, ReactNode> = {
  'circle-alert': (
    <>
      <circle cx="12" cy="12" r="10" />
      <path d="M12 8v4" />
      <path d="M12 16h.01" />
    </>
  ),
  'circle-check': (
    <>
      <circle cx="12" cy="12" r="10" />
      <path d="m9 12 2 2 4-4" />
    </>
  ),
  'triangle-alert': (
    <>
      <path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3" />
      <path d="M12 9v4" />
      <path d="M12 17h.01" />
    </>
  ),
  info: (
    <>
      <circle cx="12" cy="12" r="10" />
      <path d="M12 16v-4" />
      <path d="M12 8h.01" />
    </>
  ),
}

/** Sits on the text baseline when it is inline in a sentence. */
const inline: CSSProperties = { verticalAlign: '-0.15em', marginInlineEnd: '0.35em', flex: 'none' }

export function StatusIcon({
  name,
  size = '1em',
  tone,
}: {
  name: StatusIconName
  size?: string | number
  /** `destructive` paints the glyph the one red; otherwise it takes the surrounding ink. */
  tone?: 'destructive'
}) {
  return (
    <svg
      data-icon={name}
      aria-hidden="true"
      focusable="false"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      style={tone === 'destructive' ? { ...inline, color: 'var(--destructive)' } : inline}
    >
      {paths[name]}
    </svg>
  )
}
