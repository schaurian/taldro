import type { ApiError } from '@/api/errors'

/**
 * Every user-visible word this slice puts on screen, in one module.
 *
 * Not an i18n layer and not a style: the Android app ships the same feature with the same
 * strings in the same release, and "the same" has to be checkable. One file per platform means
 * a reviewer can put them side by side; a string typed into the component that happened to need
 * it means nobody ever can. The taldro localisation work will take this file as its input.
 */

/** The account-page switch. */
export const AUTO_DRAFT_LABEL = 'Draft items from photos automatically'
/** The button on the create form: the retry, and the way in when the switch is off. */
export const DRAFT_ACTION = 'Draft from photo'
/** While the provider is thinking. `role="status"`. */
export const DRAFTING = 'Drafting from the photo…'
/** The per-field mark, in Mantine's `description` slot so it is inside the field's own wrapper. */
export const DRAFTED = 'drafted'
/** Every failure that is not one of the two below. `role="alert"`. */
export const DRAFT_FAILED = 'No draft this time'
/** `403 forbidden`, `details.reason = "ai_allowance_used"`. */
export const ALLOWANCE_USED = 'Your free AI drafts are used up.'
/** `403 forbidden`, `details.reason = "email_unverified"`. */
export const EMAIL_UNVERIFIED = 'Confirm your email address to use AI drafts.'
/** Beside an AI result when the server is pointed at something other than Anthropic. */
export const GENERIC_MODEL = 'generic model'

/** `MyAi.taste_remaining`, as a sentence. Singular and plural are two sentences, not a suffix. */
export function draftsLeft(n: number): string {
  return n === 1 ? '1 free AI draft left' : `${n} free AI drafts left`
}

/**
 * The paragraph beside the switch, with the one substitution the design allows: an operator who
 * pointed this server at their own endpoint is not sending photographs to Anthropic, and the
 * screen must not say they are.
 */
export function privacyCopy(generic: boolean): string {
  const provider = generic ? 'your own endpoint' : 'Anthropic'
  return (
    'Photos and questions are sent to the configured AI provider to draft items and answer ' +
    `questions. Nothing is stored there. Provider: ${provider}.`
  )
}

/**
 * One line per failure, branching on the CODE and then on `details.reason` -- never on the
 * status, which is the rule everywhere in this app (`api/errors.ts`).
 *
 * Only two failures get a sentence of their own, and both because there is something the
 * person can go and do: spend no more, or confirm an address. A 502, a busy server, a 429, a
 * timeout and an offline browser are all the same to somebody standing in a garage holding a
 * drill, and each of them means "try again or type it in" -- so they get one line, and it does
 * not make anybody read a number.
 */
export function failureLine(error: ApiError): string {
  if (error.code === 'forbidden') {
    const reason = error.objectDetail()?.['reason']
    if (reason === 'ai_allowance_used') return ALLOWANCE_USED
    if (reason === 'email_unverified') return EMAIL_UNVERIFIED
  }
  return DRAFT_FAILED
}
