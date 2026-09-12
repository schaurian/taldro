import { useEffect, useId, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { ErrorBanner } from './ErrorBanner'

export interface ConfirmDialogProps {
  open: boolean
  title: string
  body: ReactNode
  /** When set, the confirm button stays disabled until the user types this exactly. */
  confirmWord?: string
  confirmLabel: string
  destructive?: boolean
  busy?: boolean
  error?: unknown
  onConfirm: () => void
  onCancel: () => void
}

/**
 * A native <dialog> opened with showModal(). The platform gives the focus trap, the inert
 * backdrop and aria-modal for free; a hand-rolled equivalent is 300 lines that are wrong in at
 * least one browser. Escape is handled in both directions: the platform's own close request
 * arrives as `cancel`, and the key is watched directly for the environments that have no close
 * watcher. `onCancel` is therefore required to be idempotent.
 */
export function ConfirmDialog(props: ConfirmDialogProps) {
  const { open, onCancel } = props
  const ref = useRef<HTMLDialogElement>(null)
  // Derived, not fixed: tasks 8 and 9 mount a per-row confirm beside a page-level one, and two
  // nodes carrying the same id break both `getByLabelText` and the accessible name.
  const uid = useId()

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    if (open && !el.open) el.showModal()
    if (!open && el.open) el.close()
  }, [open])

  // A close request -- Escape, or the platform's own gesture -- fires `cancel` and the dialog
  // closes itself. Tell the owner, or its `open` state disagrees with the DOM and the dialog
  // can never be opened again.
  useEffect(() => {
    const el = ref.current
    if (el === null) return
    const handler = (e: Event) => {
      e.preventDefault()
      onCancel()
    }
    el.addEventListener('cancel', handler)
    return () => el.removeEventListener('cancel', handler)
  }, [onCancel])

  // And Escape itself, because a close watcher is not everywhere: jsdom has none at all, and
  // neither does a browser old enough to want the polyfill. `preventDefault` stops the
  // platform's request where there is one, so the owner usually hears this once.
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return
      e.preventDefault()
      onCancel()
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [open, onCancel])

  return (
    <dialog ref={ref} aria-labelledby={`${uid}-title`}>
      {/* Mounted only while open. The typed word then resets with the dialog itself, so no
          effect has to reach back into state to clear it -- and a half-typed confirmation
          cannot survive a cancel and arm the next one. */}
      {open ? <ConfirmDialogBody {...props} uid={uid} /> : null}
    </dialog>
  )
}

function ConfirmDialogBody({
  uid,
  title,
  body,
  confirmWord,
  confirmLabel,
  destructive = false,
  busy = false,
  error,
  onConfirm,
  onCancel,
}: ConfirmDialogProps & { uid: string }) {
  const [typed, setTyped] = useState('')
  const armed = confirmWord === undefined || typed === confirmWord

  return (
    <>
      <h2 id={`${uid}-title`}>{title}</h2>
      <div>{body}</div>
      <ErrorBanner error={error} />
      {confirmWord === undefined ? null : (
        <>
          <label htmlFor={`${uid}-word`}>Type {confirmWord} to confirm</label>
          <input
            id={`${uid}-word`}
            type="text"
            autoComplete="off"
            value={typed}
            onChange={(e) => setTyped(e.target.value)}
          />
        </>
      )}
      <div className="dialogActions">
        <button type="button" onClick={onCancel}>
          Cancel
        </button>
        <button
          type="button"
          className={destructive ? 'danger' : undefined}
          disabled={!armed || busy}
          onClick={onConfirm}
        >
          {busy ? 'Working…' : confirmLabel}
        </button>
      </div>
    </>
  )
}
