import { Alert, Text, type TextProps } from '@mantine/core'
import type { ReactNode } from 'react'

/**
 * The status vocabulary of the inventory screens (items, look-up, receipts, trash), drawn to
 * docs/design/theme.md section 5: every status carries an icon AND words, colour never
 * carries meaning alone, and the one red is for errors and destructive actions only.
 *
 * The icons are lucide's geometry (ISC), inlined rather than added as a dependency: four glyphs
 * do not justify a package. They draw in `currentColor`, so each follows the text it sits beside,
 * and they are `aria-hidden` -- the words beside them are the accessible name.
 */
function Glyph({ size, children }: { size: number; children: ReactNode }) {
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
      style={{ flex: '0 0 auto' }}
    >
      {children}
    </svg>
  )
}

/** lucide `CircleAlert`: an error. */
export function CircleAlertIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph size={size}>
      <circle cx="12" cy="12" r="10" />
      <line x1="12" x2="12" y1="8" y2="12" />
      <line x1="12" x2="12.01" y1="16" y2="16" />
    </Glyph>
  )
}

/** lucide `TriangleAlert`: a warning. */
export function TriangleAlertIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph size={size}>
      <path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3" />
      <path d="M12 9v4" />
      <path d="M12 17h.01" />
    </Glyph>
  )
}

/** lucide `Trash2`: a destructive action, so the red is never the only cue. */
export function TrashIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph size={size}>
      <path d="M3 6h18" />
      <path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" />
      <path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2" />
      <line x1="10" x2="10" y1="11" y2="17" />
      <line x1="14" x2="14" y1="11" y2="17" />
    </Glyph>
  )
}

/** lucide `MapPin`: where a thing is -- the item screen's location chip, as on the apps. */
export function PinIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph size={size}>
      <path d="M20 10c0 4.993-5.539 10.193-7.399 11.799a1 1 0 0 1-1.202 0C9.539 20.193 4 14.993 4 10a8 8 0 0 1 16 0" />
      <circle cx="12" cy="10" r="3" />
    </Glyph>
  )
}

/** lucide `Pencil`: edit what is shown. */
export function PencilIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph size={size}>
      <path d="M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z" />
      <path d="m15 5 4 4" />
    </Glyph>
  )
}

type NoteRole = 'note' | 'status' | 'alert'

/**
 * A warning (section 5): amber, `TriangleAlert`, weight 600, on the warning container with a 1px
 * warning edge. Not red -- a warning does not lose data, so it does not escalate to the error.
 */
export function WarningNote({ role, children }: { role: NoteRole; children: ReactNode }) {
  return (
    <Alert
      color="pending"
      variant="light"
      role={role}
      icon={<TriangleAlertIcon size={20} />}
      data-status="warning"
      className="statusWarning"
      styles={{ message: { fontWeight: 600 } }}
    >
      {children}
    </Alert>
  )
}

/** An error box (section 5): the red, with `CircleAlert` and the words. */
export function ErrorNote({ role = 'alert', children }: { role?: NoteRole; children: ReactNode }) {
  return (
    <Alert
      color="danger"
      variant="light"
      role={role}
      icon={<CircleAlertIcon size={20} />}
      data-status="error"
    >
      {children}
    </Alert>
  )
}

/**
 * An error line under a control: `--destructive` text led by `CircleAlert`. The icon is a sibling
 * of the words inside the one element, so the element's text is exactly the message.
 */
export function ErrorText({
  children,
  size = 'sm',
  ...rest
}: { children: ReactNode } & Omit<TextProps, 'c' | 'children'> & {
    role?: NoteRole
    'data-testid'?: string
  }) {
  return (
    <Text
      size={size}
      c="danger"
      data-status="error"
      {...rest}
      style={{ display: 'flex', alignItems: 'center', gap: 6 }}
    >
      <CircleAlertIcon />
      {children}
    </Text>
  )
}

/**
 * The one refusal the item forms make themselves (web audit 2026-12-25, #3 and #7): an empty name
 * never leaves the browser, and it is said under the Name field rather than by a Create or Save
 * button that sat disabled with no reason given.
 */
export const NAME_REQUIRED = 'Name is required'
