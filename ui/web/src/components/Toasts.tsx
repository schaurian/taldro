import { Group, Notification, Stack } from '@mantine/core'
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { StatusIcon } from './StatusIcon'

interface Toast {
  id: number
  message: string
  tone: 'info' | 'error'
}

const Ctx = createContext<((message: string, tone?: 'info' | 'error') => void) | null>(null)

let nextId = 0

/**
 * The toasts are Mantine's `Notification` inside this provider's own live region, rather than
 * `@mantine/notifications`.
 *
 * That package brings its own `<Notifications />` portal and its own container, and the whole
 * design of this app's announcements is that there is EXACTLY ONE `role="status"
 * aria-live="polite"` region (API design spec section 11): two regions interleave their
 * announcements, and `TokensPage` already mounts a second `role="status"` paragraph of its own,
 * which is as many as the screen can carry. Keeping the region here and putting Mantine's
 * component inside it gets the look without a second announcer and without a second dependency.
 */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([])
  /**
   * Every toast's removal timer, so the provider can cancel them when it goes. A timer left
   * running outlives the tree: in the test suite it fired after its file's jsdom was torn down,
   * threw "window is not defined", and failed a run in which every test had passed.
   */
  const timers = useRef(new Set<number>())

  useEffect(() => {
    const pending = timers.current
    return () => {
      for (const timer of pending) window.clearTimeout(timer)
      pending.clear()
    }
  }, [])

  const push = useCallback((message: string, tone: 'info' | 'error' = 'info') => {
    const id = nextId++
    setToasts((t) => [...t, { id, message, tone }])
    const timer = window.setTimeout(() => {
      timers.current.delete(timer)
      setToasts((t) => t.filter((x) => x.id !== id))
    }, 6000)
    timers.current.add(timer)
  }, [])

  const value = useMemo(() => push, [push])

  return (
    <Ctx.Provider value={value}>
      {children}
      {/* Exactly one polite live region for the whole app. Two would interleave announcements. */}
      <Stack
        role="status"
        aria-live="polite"
        gap="xs"
        pos="fixed"
        bottom="var(--mantine-spacing-md)"
        left="var(--mantine-spacing-md)"
        right="var(--mantine-spacing-md)"
        maw={420}
        mx="auto"
        style={{ zIndex: 300, pointerEvents: 'none' }}
      >
        {toasts.map((t) => (
          <Notification
            key={t.id}
            // Mantine's `Notification` is `role="alert"` unless told otherwise, and that is
            // wrong twice over here: it is an assertive role inside a POLITE region, and it
            // would make every toast a second match for the `getByRole('alert')` that finds
            // this app's error banners. The announcement is the region's job; the notification
            // is the box it is drawn in.
            role="presentation"
            // Monochrome (spec section 5): an error is the sheet colour with the red bar on its
            // left edge and the alert glyph; anything else is the inverted surface. The words
            // stay the ink either way, and the glyph says which one it is without the colour.
            color={t.tone === 'error' ? 'danger' : 'brand'}
            className="toast"
            data-tone={t.tone}
            withCloseButton={false}
            withBorder
            radius="md"
          >
            <Group gap={0} wrap="nowrap" align="flex-start">
              <StatusIcon
                name={t.tone === 'error' ? 'circle-alert' : 'info'}
                size="1.25em"
                {...(t.tone === 'error' ? { tone: 'destructive' as const } : {})}
              />
              <span>{t.message}</span>
            </Group>
          </Notification>
        ))}
      </Stack>
    </Ctx.Provider>
  )
}

export function useToast(): (message: string, tone?: 'info' | 'error') => void {
  const ctx = useContext(Ctx)
  if (ctx === null) throw new Error('useToast outside a ToastProvider')
  return ctx
}
