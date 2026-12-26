import type { ApiError } from '@/api/errors'
import type { TokenDto } from '@/api/types'
import { formatDate, formatDayTime, formatRelative } from '@/lib/format'

/**
 * Every user-visible string of password reset, email verification, email change, registration
 * mode and API tokens -- in ONE module, so the Android lane's table can be diffed against this
 * file line by line. The plan's "Exact copy" table is this file in Markdown; if the two ever
 * disagree, the table is the record and this file is the bug.
 *
 * Nothing here formats a date except `tokenSubtitle`, and nothing here reads a hook.
 */

// --- the sentence that says nothing ---

/**
 * The whole point of the forgot flow, in one line. It is the SAME answer for an address with an
 * account, without one, with an unverified one, and for a string that is not an address at all --
 * because the API answers all four alike (202) and a client that varied its wording would undo
 * that. Never "we sent you a mail": that would be a claim about the address.
 */
export const MAIL_ON_ITS_WAY = 'If that address has an account, a mail is on its way.'
export const MAIL_OFF = 'This server does not send email.'

// --- sign in ---

export const FORGOT_LINK = 'Forgot password?'
/** Sign in's line after Delete account (`/signin?deleted=1`); the app says the same. */
export const ACCOUNT_DELETED = 'Your account was deleted.'
export const SIGN_IN = 'Sign in'
/** `invalid_credentials`, in the app's words (web audit 2026-12-25, #9). */
export const SIGN_IN_WRONG = 'That email and password do not match. Check both and try again.'
/**
 * Sign in's way to register. Without it a new server's owner, sent to "register" by the README,
 * lands on sign-in with nowhere to go but typing `/register` by hand.
 */
export const NEW_HERE = 'New here?'
export const CREATE_ACCOUNT_LINK = 'Create an account'

// --- register ---

/** Invite-only, but the first account of an empty server needs no code: say both. */
export const INVITE_REQUIRED =
  'You need an invite code from someone who already uses this taldro. The first account on a new server needs none.'
export const INVITE_OPTIONAL = 'Leave this empty unless somebody sent you a code.'
export const REGISTRATION_CLOSED =
  'A code is required here. Ask somebody already on this taldro for one.'
/** 403 `forbidden`, `details.reason = "email_disposable"`: an open server's blocklist. */
export const EMAIL_DISPOSABLE =
  'This taldro does not accept addresses from disposable email services. Use an address you keep.'
/** 503 `unavailable`, `details.reason = "signups_paused_today"`: an open server's daily cap. */
export const SIGNUPS_PAUSED =
  'New sign-ups are paused for today. Try again tomorrow, or use an invite code if somebody sent you one.'

// --- /forgot ---

export const FORGOT_TITLE = 'Reset your password'
export const FORGOT_BODY =
  'Type the address you sign in with. If it has an account, we will send a link for choosing a new password.'
export const FORGOT_SUBMIT = 'Send the link'
export const FORGOT_SUBMIT_BUSY = 'Sending…'
export const FORGOT_MAIL_OFF =
  'This server does not send email, so a password cannot be reset by mail. Ask whoever runs it.'

// --- /reset ---

export const RESET_TITLE = 'Choose a new password'
export const RESET_SUBMIT = 'Set the password'
export const RESET_SUBMIT_BUSY = 'Setting…'
export const RESET_DONE =
  'Your password is set. Every device that was signed in has been signed out.'
export const NEW_PASSWORD_LABEL = 'New password'
export const REPEAT_PASSWORD_LABEL = 'Repeat the new password'
export const PASSWORD_RULE = '8 to 128 characters.'
export const PASSWORD_MISMATCH = 'The two new passwords do not match.'

// --- /verify ---

export const VERIFY_WORKING = 'Confirming your email address…'
/** Every state but success: a missing, expired or used link has confirmed nothing. */
export const VERIFY_TITLE = 'Confirm your email'
export const VERIFY_DONE_TITLE = 'Email confirmed'
export const VERIFY_DONE = 'Your email address is confirmed.'
export const VERIFY_EMAIL_TAKEN =
  'That address now belongs to another account, so your account keeps the one it had.'
export const CONTINUE = 'Continue to taldro'

// --- what a link can be wrong in ---

export const LINK_EXPIRED = 'That link has expired.'
export const LINK_USED = 'That link has already been used.'
export const LINK_UNKNOWN = 'We do not know that link. Check that you copied the whole of it.'
export const LINK_MISSING = 'This page opens from a link in an email. Open the link we sent you.'
export const ASK_AGAIN_RESET = 'Ask for a new link.'
export const ASK_AGAIN_VERIFY = 'Sign in and ask for a new one from your account.'

// --- the account's email ---

export const EMAIL_TITLE = 'Email'
export const EMAIL_CONFIRMED = 'Confirmed'
export const EMAIL_UNCONFIRMED = 'Not confirmed yet'
export const RESEND = 'Resend'
export const RESEND_BUSY = 'Sending…'
export const RESEND_DONE = 'Sent. Open the link in the mail to confirm this address.'
export const CHANGE_EMAIL = 'Change email'
export const CHANGE_EMAIL_BUSY = 'Sending…'
export const NEW_EMAIL_LABEL = 'New email address'
/**
 * Not "Current password" and not "Your password": both are already labels on the account page
 * (the password card, and the delete dialog), and a third field carrying either would make the
 * accessible name of all three ambiguous -- for `getByLabelText` and for anybody reading the
 * page by name.
 */
export const EMAIL_PASSWORD_LABEL = 'Confirm with your password'
export const CHANGE_EMAIL_WHY =
  'Your password, so a stolen session cannot move your account somewhere else.'
export const EMAIL_TAKEN = 'That address already belongs to another account.'
export const WRONG_PASSWORD = 'That is not your current password.'
export const EMAIL_FIXED = 'This server does not send email, so the address cannot be changed here.'

/** The banner, on every signed-in page while the address is unconfirmed. Spec wording. */
export function verifyBanner(email: string): string {
  return `Verify your email — we sent a link to ${email}`
}

/** After `POST /me/email`: the address has NOT changed yet, and the sentence says so. */
export function changeEmailSent(to: string): string {
  return `Check ${to} for a link. Your address changes when you open it.`
}

// --- devices and tokens ---

export const TOKENS_TITLE = 'Devices'
export const TOKENS_BODY =
  'Everywhere you are signed in, and the keys you made for scripts. Revoking one signs it out at once.'
export const BADGE_THIS_DEVICE = 'This device'
export const BADGE_API_TOKEN = 'Script key'
export const BADGE_READ_ONLY = 'Read-only'
export const NEVER_EXPIRES = 'never expires'
export const CREATE_TOKEN = 'Create script key'
export const CREATE_TOKEN_TITLE = 'Create a script key'
export const CREATE_TOKEN_BUSY = 'Creating…'
export const TOKEN_NAME_LABEL = 'Name'
export const TOKEN_NAME_HELP = 'What it is for, like “Backup script”.'
export const TOKEN_EXPIRY_LABEL = 'Expires'
export const TOKEN_EXPIRY_NEVER = 'Never'
export const TOKEN_EXPIRY_30 = 'In 30 days'
export const TOKEN_EXPIRY_90 = 'In 90 days'
export const TOKEN_EXPIRY_365 = 'In a year'
export const TOKEN_READ_ONLY_LABEL = 'Read-only'
export const TOKEN_READ_ONLY_HELP =
  'A read-only key can read everything you can read, and change nothing.'
export const TOKEN_SECRET_LABEL = 'Your new key'
export const TOKEN_SECRET_ONCE = 'Copy it now. This is the only time it is shown.'
export const COPY = 'Copy'
export const COPIED = 'Key copied.'
export const COPY_FAILED = 'Could not copy. Select the key and copy it by hand.'
export const TOKEN_DONE = 'Done'
export const TOKEN_NAME_TAKEN = 'You already have a key with that name.'
export const TOKEN_READ_ONLY_REFUSED = 'This key is read-only. It can read, and nothing else.'
export const SESSION_REQUIRED =
  'Only a signed-in browser can create a key. A script key cannot create another one.'

// --- reading a refusal ---

/** `details.reason`, when the failure carries one. `null` for every other shape of `details`. */
export function reasonOf(e: ApiError): string | null {
  const reason = e.objectDetail()?.['reason']
  return typeof reason === 'string' ? reason : null
}

/**
 * How long the API said to wait. The BODY first -- `details.retry_after_seconds` is what the
 * spec names and what survives a proxy that strips headers -- then the `Retry-After` header.
 */
export function retryAfterSeconds(e: ApiError): number | null {
  const fromBody = e.objectDetail()?.['retry_after_seconds']
  if (typeof fromBody === 'number' && Number.isFinite(fromBody)) return Math.ceil(fromBody)
  return e.retryAfter
}

function seconds(n: number): string {
  // "1 seconds" is reachable: the cooldown counts down to exactly one.
  return n === 1 ? '1 second' : `${n} seconds`
}

/** The per-address mail cooldown: Resend, and Change email. */
export function mailRateLimited(e: ApiError): string {
  const n = retryAfterSeconds(e)
  const when = n === null ? 'shortly' : `in ${seconds(n)}`
  return `A mail went out a moment ago. Try again ${when}.`
}

/** The per-IP limit: /forgot and register, where the reader's address is not the subject. */
export function tooManyAttempts(e: ApiError): string {
  const n = retryAfterSeconds(e)
  const when = n === null ? 'shortly' : `in ${seconds(n)}`
  return `Too many requests from here. Try again ${when}.`
}

/**
 * Our sentence for the failures this feature owns, or `null` for "let `ErrorBanner` say it with
 * the API's own message and its request id".
 *
 * `unavailable` is deliberately narrowed by `reason`: the same 503 also means "the database is at
 * capacity", and claiming the server sends no mail in that case would send somebody to read a
 * configuration that is correct.
 */
export function mailFailure(e: ApiError): string | null {
  if (e.code === 'rate_limited') return mailRateLimited(e)
  if (e.code === 'unavailable' && reasonOf(e) === 'email_disabled') return MAIL_OFF
  if (e.code === 'email_taken') return EMAIL_TAKEN
  return null
}

/**
 * A reset or verification link, always a sentence. There is no useful generic arm: somebody has
 * arrived from a mail and needs to know whether to click again, ask again, or give up.
 */
export function linkFailure(e: ApiError): string {
  if (e.code === 'gone') return reasonOf(e) === 'token_used' ? LINK_USED : LINK_EXPIRED
  if (e.code === 'not_found') return LINK_UNKNOWN
  if (e.code === 'email_taken') return VERIFY_EMAIL_TAKEN
  return e.message
}

/** The create-token dialog's own failures. `null` goes to the banner. */
export function tokenFailure(e: ApiError): string | null {
  if (e.code === 'token_name_taken') return TOKEN_NAME_TAKEN
  if (e.code === 'forbidden') {
    const reason = reasonOf(e)
    if (reason === 'token_read_only') return TOKEN_READ_ONLY_REFUSED
    if (reason === 'session_required') return SESSION_REQUIRED
  }
  return null
}

/**
 * "last used 2 minutes ago · added 14 Mar · expires in 29 days".
 *
 * Last used FIRST (`SettingsScreen.kt::tokenSubtitle`): which device is the stale one is the
 * question this row is read for. A token never used says nothing about it rather than "last used
 * never". The expiry clause appears only on an API token: a login never has one, so "never
 * expires" on every browser row would be noise on every row.
 */
export function tokenSubtitle(t: TokenDto): string {
  const used = t.last_used_at == null ? null : `last used ${formatRelative(t.last_used_at)}`
  const expiry =
    t.kind !== 'api'
      ? null
      : t.expires_at == null
        ? NEVER_EXPIRES
        : `expires ${formatRelative(t.expires_at)}`
  // A sign-in says WHEN, to the minute: two "Chrome on Linux" rows from the same day were
  // otherwise identical, and the time is what tells the reader which one is the laptop they used
  // this morning. A script key keeps the date alone; nobody tells two of those apart by the hour.
  const made =
    t.kind === 'api'
      ? `added ${formatDate(t.created_at)}`
      : `signed in ${formatDayTime(t.created_at)}`
  return [used, made, expiry].filter((p) => p !== null).join(' · ')
}
