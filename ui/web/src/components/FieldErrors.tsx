import { Text } from '@mantine/core'
import type { ReactNode, RefObject } from 'react'
import { useEffect, useMemo } from 'react'

import { toApiError } from '@/api/errors'

import { StatusIcon } from './StatusIcon'

/** field path -> message, from a validation_failed. Empty for anything else. */
export function useFieldErrors(error: unknown): Map<string, string> {
  return useMemo(() => {
    if (error === null || error === undefined) return new Map<string, string>()
    const map = new Map<string, string>()
    for (const fe of toApiError(error).fieldErrors()) {
      // The API lists every failing field, not only the first, and may list one twice; the
      // first message is the one shown.
      if (!map.has(fe.field)) map.set(fe.field, fe.message)
    }
    return map
  }, [error])
}

/**
 * After a refused save, focus the first control that carries the refusal (web audit 2026-12-25,
 * #3): the Save button that was pressed has just been re-enabled, focus is on it or nowhere, and
 * the message is somewhere above it. `errors` is `useFieldErrors`' memoised map, so this fires
 * once per refusal and not on every render. `[aria-invalid="true"]` is what `fieldError` and
 * Mantine's `Input` both write on a control with an error.
 */
export function useFocusFirstInvalid(
  errors: Map<string, string>,
  container: RefObject<HTMLElement | null>,
): void {
  useEffect(() => {
    if (errors.size === 0) return
    container.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus()
  }, [errors, container])
}

export function fieldId(field: string): string {
  // `tags[1]` and `properties.colour` are valid API field paths and invalid id characters.
  return `err-${field.replace(/[^a-zA-Z0-9]+/g, '-')}`
}

/**
 * One field's failure, as Mantine's `error` slot. Spread it onto the control.
 *
 * This REPLACES the hand-wired `aria-invalid` / `aria-describedby` pair that used to sit beside a
 * separate `<FieldError>` paragraph, and not because the hand-wired version was wrong: Mantine's
 * `Input` writes both attributes itself, unconditionally and AFTER anything the caller spreads
 * (`core/Input/Input.mjs`: `...rest, ...ariaAttributes`). A caller's `aria-describedby` is
 * therefore silently replaced by Mantine's, which points at Mantine's own error node -- so the
 * only way to keep a message and its input actually associated is to let Mantine render it.
 *
 * What that buys, beyond the association surviving: the message lands inside the input's own
 * wrapper, so it moves with the field rather than being a sibling that a future layout can
 * separate from it, and the error styling on the border comes along for free.
 *
 * `aria-invalid` is ALSO written here, and it is not redundant. `PasswordInput` is the exception
 * to the paragraph above: it renders its own inner `<input>` with `withAria: false` on the
 * wrapper, so `error` styles the box and sets `data-invalid` but writes no `aria-invalid` at all
 * (`components/PasswordInput/PasswordInput.mjs`). Four of this app's fields are passwords. On
 * every other control Mantine overwrites this with the same value, so it costs nothing.
 */
export function fieldError(
  errors: Map<string, string>,
  field: string,
): { error?: ReactNode; 'aria-invalid'?: 'true' } {
  const message = errors.get(field)
  return message === undefined ? {} : { error: withAlertIcon(message), 'aria-invalid': 'true' }
}

/**
 * A message in Mantine's error slot, behind the spec's `CircleAlert` (docs/design/theme.md,
 * sections 4 and 5): the red border is never the only signal, and neither is the red text.
 */
function withAlertIcon(message: ReactNode): ReactNode {
  return (
    <>
      <StatusIcon name="circle-alert" />
      {message}
    </>
  )
}

/**
 * A failure that belongs to a row or a group rather than to one control -- `tags[2]` on a chip,
 * `properties` on the whole editor. Anything with an input of its own uses `fieldError` above.
 */
export function FieldError({ errors, field }: { errors: Map<string, string>; field: string }) {
  const message = errors.get(field)
  if (message === undefined) return null
  return (
    <Text size="sm" c="danger" id={fieldId(field)} mt={4}>
      <StatusIcon name="circle-alert" />
      {message}
    </Text>
  )
}

/**
 * A failure this app recognises by CODE rather than by field path -- `email_taken`,
 * `invite_expired`, a 401 on the current-password field, a local password mismatch -- in the same
 * slot `fieldError` uses, so it is announced and associated identically.
 */
export function codeError(
  when: boolean,
  message: ReactNode,
): { error?: ReactNode; 'aria-invalid'?: 'true' } {
  return when ? { error: withAlertIcon(message), 'aria-invalid': 'true' } : {}
}
