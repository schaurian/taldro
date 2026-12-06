import { Box, Group, Text } from '@mantine/core'
import type { MantineSize } from '@mantine/core'
import type { ReactNode } from 'react'

/**
 * The few lucide glyphs the inventory administration and printing screens need (spec
 * `docs/design/monochrome.md` sections 3 and 5: an error carries `CircleAlert`, an inline delete
 * `Trash2` (lucide's current `trash`), information `Info`, success `CircleCheck`). The app has no
 * icon dependency yet, so these are lucide's 24px stroke glyphs (ISC) written out by hand, drawn
 * in `currentColor` so every glyph takes the ink of the words beside it.
 *
 * Decorative by construction: `aria-hidden`, no title. The words next to it carry the meaning,
 * and a button's accessible name stays its label.
 */
function Glyph({
  name,
  size,
  ink,
  children,
}: {
  name: string
  size: number
  ink?: string
  children: ReactNode
}) {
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
      style={{ flex: 'none', color: ink }}
    >
      {children}
    </svg>
  )
}

export function CircleAlertIcon({ size = 18 }: { size?: number }) {
  return (
    <Glyph name="circle-alert" size={size}>
      <circle cx="12" cy="12" r="10" />
      <path d="M12 8v4" />
      <path d="M12 16h.01" />
    </Glyph>
  )
}

export function InfoIcon({ size = 18 }: { size?: number }) {
  return (
    // Information is the quiet status (spec section 5): its glyph is `--muted-foreground`.
    <Glyph name="info" size={size} ink="var(--muted-foreground)">
      <circle cx="12" cy="12" r="10" />
      <path d="M12 16v-4" />
      <path d="M12 8h.01" />
    </Glyph>
  )
}

export function CircleCheckIcon({ size = 18 }: { size?: number }) {
  return (
    <Glyph name="circle-check" size={size}>
      <circle cx="12" cy="12" r="10" />
      <path d="m16 9-5.5 5.5L8 12" />
    </Glyph>
  )
}

export function TrashIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph name="trash" size={size}>
      <path d="M10 11v6" />
      <path d="M14 11v6" />
      <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6" />
      <path d="M3 6h18" />
      <path d="M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
    </Glyph>
  )
}

export function LogOutIcon({ size = 16 }: { size?: number }) {
  return (
    <Glyph name="log-out" size={size}>
      <path d="m16 17 5-5-5-5" />
      <path d="M21 12H9" />
      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
    </Glyph>
  )
}

/**
 * Online and offline in one ink (spec section 6, status dots): a solid dot is online, a hollow
 * ring offline. The shape tells them apart, and the word beside it says which.
 */
export function PresenceDot({ online }: { online: boolean }) {
  return (
    <svg
      width={10}
      height={10}
      viewBox="0 0 10 10"
      aria-hidden="true"
      focusable="false"
      data-icon={online ? 'presence-online' : 'presence-offline'}
      style={{ flex: 'none' }}
    >
      {online ? (
        <circle cx="5" cy="5" r="4.5" fill="currentColor" />
      ) : (
        <circle cx="5" cy="5" r="3.75" fill="none" stroke="currentColor" strokeWidth={1.5} />
      )}
    </svg>
  )
}

/**
 * An error line: `--destructive` words with the `CircleAlert` glyph, never the colour alone. The
 * role and the words sit on the `Text`, as before, so a screen reader and a test find the same node.
 */
export function ErrorText({
  children,
  size,
  role,
}: {
  children: ReactNode
  size?: MantineSize
  role?: 'alert'
}) {
  return (
    <Group gap={6} wrap="nowrap" align="flex-start" c="danger">
      <Box component="span" mt={3} style={{ display: 'inline-flex' }}>
        <CircleAlertIcon size={16} />
      </Box>
      <Text
        c="danger"
        {...(size === undefined ? {} : { size })}
        {...(role === undefined ? {} : { role })}
      >
        {children}
      </Text>
    </Group>
  )
}
