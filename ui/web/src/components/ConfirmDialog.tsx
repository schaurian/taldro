import { Button, Group, Modal, Stack, Text, TextInput } from '@mantine/core'
import { useEffect, useId, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { ErrorBanner } from './ErrorBanner'
import { PendingButton } from './PendingButton'

export interface ConfirmDialogProps {
  open: boolean
  title: string
  body: ReactNode
  /** When set, the confirm button stays disabled until the user types this exactly. */
  confirmWord?: string
  confirmLabel: string
  /** The way back out. "Cancel" unless the screen has its own word (#377: Keep editing). */
  cancelLabel?: string
  destructive?: boolean
  busy?: boolean
  error?: unknown
  onConfirm: () => void
  onCancel: () => void
  /**
   * Where focus goes when the dialog closes, for a dialog whose opener is gone by then -- the AI
   * consent asked on a photo pick, whose picker button the preview has replaced. Without it
   * Mantine returns focus to that detached button, which is `<body>` (web audit 2026-12-25, #4).
   */
  returnFocusTo?: () => HTMLElement | null
}

/**
 * Mantine's `Modal`, which is the component equivalent of the native `<dialog>` this used to
 * hand-roll: it portals, traps focus, marks the rest of the page inert, locks the scroll and
 * closes on Escape and on a backdrop click. All of that was the reason the native element was
 * chosen in the first place, so nothing about the behaviour is being given up -- what is given
 * up is the three `useEffect`s that were keeping a DOM element's `open` attribute in step with a
 * React prop, and a `cancel` listener that existed because jsdom has no close watcher.
 *
 * `onCancel` is still required to be idempotent: Mantine calls `onClose` for Escape, for the
 * backdrop and for the close button, and a caller that also closes on success will see two.
 */
export function ConfirmDialog(props: ConfirmDialogProps) {
  const { open, title, onCancel, returnFocusTo } = props
  const wasOpen = useRef(open)
  useEffect(() => {
    if (wasOpen.current && !open) returnFocusTo?.()?.focus()
    wasOpen.current = open
  }, [open, returnFocusTo])
  // Derived, not fixed: tasks 8 and 9 mount a per-row confirm beside a page-level one, and two
  // nodes carrying the same id break both `getByLabelText` and the accessible name.
  const uid = useId()

  return (
    <Modal
      opened={open}
      onClose={onCancel}
      title={title}
      centered
      radius="lg"
      // The one place this app uses more than its default padding: a destructive confirmation is
      // the screen where a mis-press is unrecoverable, so the buttons get room around them.
      padding="lg"
      // No enter transition, and that is a behaviour decision rather than a taste one. Mantine's
      // `Transition` mounts its children a `requestAnimationFrame` late for any non-zero
      // duration; the native `<dialog>` this replaces opened synchronously, and every caller --
      // and every test -- reaches for the confirm control in the same tick as the click that
      // opened it. A confirmation that is not on screen yet when the reader looks for it is
      // worse than one that does not slide in.
      transitionProps={{ duration: 0 }}
      closeButtonProps={{ 'aria-label': 'Close' }}
      returnFocus={returnFocusTo === undefined}
    >
      {/* Mounted only while open, so the typed word resets with the dialog itself and no effect
          has to reach back into state to clear it: a half-typed confirmation cannot survive a
          cancel and arm the next opening. That matters most for `TrashPage`'s empty-the-trash
          dialog, which is mounted unconditionally with `open={emptying}` and is therefore the
          SAME component instance from one opening to the next.

          Belt and braces rather than the only protection, and worth being accurate about:
          Mantine's `ModalBaseContent` already wraps its children in a `Transition` whose
          `keepMounted` is false, so deleting this guard changes no behaviour today -- proved by
          mutation, the test below stays green. What it buys is that the reset is local and
          explicit instead of resting on a library default that a later `keepMounted` would
          quietly reverse. The state itself must stay INSIDE the body for either to work; hoisting
          it up here is the mutation that does turn the test red. */}
      {open ? <ConfirmDialogBody {...props} uid={uid} /> : null}
    </Modal>
  )
}

function ConfirmDialogBody({
  uid,
  body,
  confirmWord,
  confirmLabel,
  cancelLabel = 'Cancel',
  destructive = false,
  busy = false,
  error,
  onConfirm,
  onCancel,
}: ConfirmDialogProps & { uid: string }) {
  const [typed, setTyped] = useState('')
  const armed = confirmWord === undefined || typed === confirmWord

  return (
    <Stack gap="md">
      {typeof body === 'string' ? <Text>{body}</Text> : body}
      <ErrorBanner error={error} />
      {confirmWord === undefined ? null : (
        <TextInput
          id={`${uid}-word`}
          label={`Type ${confirmWord} to confirm`}
          type="text"
          autoComplete="off"
          value={typed}
          onChange={(e) => setTyped(e.target.value)}
        />
      )}
      <Group justify="flex-end" gap="sm">
        <Button type="button" variant="default" onClick={onCancel}>
          {cancelLabel}
        </Button>
        <PendingButton
          type="button"
          // Spread rather than `color={destructive ? 'danger' : undefined}`:
          // `exactOptionalPropertyTypes` makes an explicit `undefined` a different value from an
          // absent key, and Mantine's `color` does not take one.
          {...(destructive ? { color: 'danger' as const } : {})}
          disabled={!armed}
          pending={busy}
          onClick={onConfirm}
        >
          {busy ? 'Working…' : confirmLabel}
        </PendingButton>
      </Group>
    </Stack>
  )
}
