import { useMemo } from 'react'

import { toApiError } from '@/api/errors'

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

export function fieldId(field: string): string {
  // `tags[1]` and `properties.colour` are valid API field paths and invalid id characters.
  return `err-${field.replace(/[^a-zA-Z0-9]+/g, '-')}`
}

export function FieldError({ errors, field }: { errors: Map<string, string>; field: string }) {
  const message = errors.get(field)
  if (message === undefined) return null
  return (
    <p className="fieldError" id={fieldId(field)}>
      {message}
    </p>
  )
}

/** The aria wiring for one input. Spread it onto the control. */
export function fieldAria(
  errors: Map<string, string>,
  field: string,
): { 'aria-invalid'?: 'true'; 'aria-describedby'?: string } {
  if (!errors.has(field)) return {}
  return { 'aria-invalid': 'true', 'aria-describedby': fieldId(field) }
}
