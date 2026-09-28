import type { ApiError } from '@/api/errors'
import type { HeldPlanDto, PlanDto, PlanName, PlanStatus } from '@/api/types'
import { reasonOf, retryAfterSeconds } from '@/auth/copy'
import { formatDate } from '@/lib/format'

/**
 * Every user-visible word about plans, seats, item limits, AI allowances and plan keys, in one
 * module.
 *
 * THE wording table of issue #186. `docs/superpowers/plans/2026-09-21-plans-web.md`, decided
 * question 1, is this file in Markdown with a stable id per entry; the Android plan (spec plan
 * 10) maps onto those ids one to one and writes no wording of its own. A change here is a change
 * to that table and to the app, in the same breath.
 *
 * Numbers go through `formatCount` and dates through `formatDate` -- the mirror of the app's
 * `Dates.kt` -- so both clients print the same characters for the same value.
 */

// --- numbers ---

/** Groups of three joined by a NO-BREAK SPACE (U+00A0): "18 432", "2 000". Never wraps. */
export function formatCount(n: number): string {
  return String(Math.trunc(n)).replace(/\B(?=(\d{3})+(?!\d))/g, ' ')
}

// --- plan names and the About line ---

export const PLAN_NAMES: Readonly<Record<PlanName, string>> = Object.freeze({
  free: 'Free',
  home: 'Home',
  teams: 'Teams',
  enterprise: 'Enterprise',
})

/** Every plan not in force: none, lapsed, not yet valid. The strategy's own words. */
export const FREE_ABOUT = 'Free, for personal use'

/** `seats` 0 (Enterprise) or null says nothing about seats: there is no limit to state. */
export function licensedLine(licensee: string, plan: PlanName, seats: number | null): string {
  const head = `Licensed to ${licensee} — ${PLAN_NAMES[plan]}`
  if (seats === null || seats === 0) return head
  return seats === 1 ? `${head}, 1 seat` : `${head}, ${formatCount(seats)} seats`
}

/** Appended to the licensed line in grace: nothing has changed yet, and this says until when. */
export function graceSuffix(graceUntil: string, now: Date = new Date()): string {
  return ` — expired, grace until ${formatDate(graceUntil, now)}`
}

export function lapsedNote(licensee: string, expiresAt: string, now: Date = new Date()): string {
  return `${licensee}’s plan expired on ${formatDate(expiresAt, now)}.`
}

export function notYetValidNote(
  licensee: string,
  startsAt: string,
  now: Date = new Date(),
): string {
  return `${licensee}’s plan starts on ${formatDate(startsAt, now)}.`
}

// --- the status line ---

export function activeStatus(expiresAt: string, now: Date = new Date()): string {
  return `Active. Renews on ${formatDate(expiresAt, now)}.`
}

/** The spec's own sentence for the grace, and the date the grace ends. */
export function graceStatus(expiresAt: string, graceUntil: string, now: Date = new Date()): string {
  return (
    `Your plan expired on ${formatDate(expiresAt, now)}; it renews when the invoice is paid. ` +
    `Nothing changes until ${formatDate(graceUntil, now)}.`
  )
}

/** When it lapsed and what changed: AI pauses, the Free limit applies, nothing is deleted. */
export function lapsedStatus(lapsedOn: string, freeLimit: number, now: Date = new Date()): string {
  return (
    `This plan lapsed on ${formatDate(lapsedOn, now)}. AI is paused and the Free limit of ` +
    `${formatCount(freeLimit)} items applies. Nothing has been deleted.`
  )
}

export function notYetValidStatus(startsAt: string, now: Date = new Date()): string {
  return `This plan starts on ${formatDate(startsAt, now)}. Until then the Free tier applies.`
}

// --- seats ---

export const SEATS_HEADING = 'Seats'
export const SEATS_MEMBERS_NOTE = 'A seat is a member who can edit. Viewers are free.'
export const THIS_MONTH = 'this month'

export function membersSeats(used: number, of: number): string {
  return `${formatCount(used)} of ${formatCount(of)} seats taken`
}

export function membersNoLimit(used: number): string {
  return used === 1
    ? '1 member who can edit, no seat limit'
    : `${formatCount(used)} members who can edit, no seat limit`
}

/** Reachable only by a downgrade or a reissue with fewer seats. Reported, never punished. */
export function seatsOver(of: number): string {
  return (
    'More members can edit than the plan has seats. Nobody has lost access, and nobody new can ' +
    `be made an editor until fewer than ${formatCount(of)} can edit.`
  )
}

export function aiUsersSeats(used: number, of: number, period: string): string {
  return of === 1
    ? `${formatCount(used)} of 1 person using AI ${period}`
    : `${formatCount(used)} of ${formatCount(of)} people using AI ${period}`
}

export function aiUsersNote(period: string): string {
  return `A person takes a seat with their first AI action ${period}.`
}

// --- items ---

export const ITEMS_HEADING = 'Items'
export const ITEMS_BAR_LABEL = 'Items used'
/** Exactly at the limit: edits still work, creates do not (API decided question 13). */
export const ITEMS_FULL =
  'At the limit: new items cannot be added until some are deleted and the trash is emptied.'

export function itemsCount(used: number, limit: number): string {
  return `${formatCount(used)} of ${formatCount(limit)} items`
}

export function itemsNoLimit(used: number): string {
  return used === 1 ? '1 item, no limit' : `${formatCount(used)} items, no limit`
}

/** The spec's "plain warning": what stops, until when, that nothing was deleted, export works. */
export function itemsOver(limit: number): string {
  return (
    'Over the limit, so everything on this plan is read-only: nothing can be added or changed ' +
    `until there are ${formatCount(limit)} or fewer. Nothing has been deleted, and export still ` +
    'works. Deleting items and emptying the trash brings the count down.'
  )
}

// --- AI ---

export const AI_HEADING = 'AI'
export const AI_UNLIMITED = 'AI actions are not counted on this plan.'
export const AI_POOLED = 'Shared by everyone on this plan.'
export const AI_PER_PERSON = 'Each person on this plan has their own.'
export const AI_LAPSED = 'The plan that paid for AI here has expired, so AI is paused.'
export const AI_LAPSED_ACCOUNT = 'Your plan has expired, so AI is paused.'
export const AI_SEATS_TAKEN = 'Every AI seat on this plan is taken by someone else.'
export const AI_NOT_INCLUDED = 'The plan covering this inventory does not include AI.'
export const AI_NOT_INCLUDED_ACCOUNT = 'Your plan does not include AI.'

/** `resets_at` null -- a yearly term, or the grace -- has no "until": nothing more arrives. */
export function actionsLeft(n: number, resetsAt: string | null, now: Date = new Date()): string {
  const count = n === 1 ? '1 AI action left' : `${formatCount(n)} AI actions left`
  return resetsAt === null ? count : `${count} until ${formatDate(resetsAt, now)}`
}

/** Where a counter would say zero, and what `plan_allowance_used` says: a pause, not an error. */
export function noActionsLeft(resetsAt: string | null, now: Date = new Date()): string {
  return resetsAt === null
    ? 'No AI actions left on this plan'
    : `No AI actions left until ${formatDate(resetsAt, now)}`
}

export function aiExpired(expiredAt: string, now: Date = new Date()): string {
  return `The plan that paid for AI here expired on ${formatDate(expiredAt, now)}, so AI is paused.`
}

// --- the plan page, as lines ---

export const PLAN_TITLE = 'Your plan'
export const PLAN_UNAVAILABLE = 'Plans are not available on this server yet.'
export const PLAN_CARD_TITLE = 'Plan'
export const PLAN_CARD_LINK = 'Plan details and key'

export interface PlanView {
  about: string
  aboutNote: string | null
  status: string | null
  seats: string | null
  seatsNote: string | null
  items: string
  /** 0-100 for the bar; `null` where there is no limit and so no bar. */
  itemsPercent: number | null
  itemsWarning: string | null
  ai: string | null
  aiNote: string | null
}

function seatsOf(p: PlanDto): Pick<PlanView, 'seats' | 'seatsNote'> {
  // Optional in the document (A10): an absent `seats` or `ai` is null.
  const s = p.seats ?? null
  const ai = p.ai ?? null
  if (s === null) return { seats: null, seatsNote: null }
  if (s.counts === 'members') {
    if (s.of === 0) return { seats: membersNoLimit(s.used), seatsNote: SEATS_MEMBERS_NOTE }
    return {
      seats: membersSeats(s.used, s.of),
      seatsNote: s.used > s.of ? seatsOver(s.of) : SEATS_MEMBERS_NOTE,
    }
  }
  // A Home seat is taken by USING AI. Where AI is not counted (`ai` null: an `all` server, or a
  // key without AI) the number means nothing, and a key with no seat limit has nothing to say.
  // The seat is held for a month on every key, a yearly one included: the server frees it when
  // the key's month ends (plans design, *Seats*), so "this year" would be false.
  if (ai === null || s.of === 0) return { seats: null, seatsNote: null }
  return { seats: aiUsersSeats(s.used, s.of, THIS_MONTH), seatsNote: aiUsersNote(THIS_MONTH) }
}

function itemsOf(p: PlanDto): Pick<PlanView, 'items' | 'itemsPercent' | 'itemsWarning'> {
  const { limit, used } = p.items
  if (limit === 0) return { items: itemsNoLimit(used), itemsPercent: null, itemsWarning: null }
  return {
    items: itemsCount(used, limit),
    itemsPercent: Math.min(100, Math.round((used / limit) * 100)),
    // `read_only` is the server's statement and is not recomputed here. "Full" is the one case
    // it does not flag: exactly at the limit, where edits still work and creates do not.
    itemsWarning: p.items.read_only ? itemsOver(limit) : used >= limit ? ITEMS_FULL : null,
  }
}

function aiOf(p: PlanDto, now: Date): Pick<PlanView, 'ai' | 'aiNote'> {
  const a = p.ai ?? null
  if (a === null) return { ai: null, aiNote: null }
  const remaining = a.remaining ?? null
  const resetsAt = a.resets_at ?? null
  if (remaining === null) return { ai: AI_UNLIMITED, aiNote: null }
  return {
    ai: remaining === 0 ? noActionsLeft(resetsAt, now) : actionsLeft(remaining, resetsAt, now),
    aiNote: a.pooled ? AI_POOLED : AI_PER_PERSON,
  }
}

/**
 * `GET /me/plan` as the lines the plan page and the card print.
 *
 * `status` decides, never `plan` or `licensee`: a lapsed or not-yet-valid key arrives as plan
 * "free" WITH its licensee (so a client can say whose plan it was), and a branch on the licensee
 * would print "Licensed to Acme GmbH — Free" for a plan that no longer applies.
 */
export function planView(p: PlanDto, now: Date = new Date()): PlanView {
  const inForce = p.status === 'active' || p.status === 'grace'
  // Optional in the document: absent is null.
  const licensee = p.licensee ?? null
  const startsAt = p.starts_at ?? null
  const expiresAt = p.expires_at ?? null
  const graceUntil = p.grace_until ?? null
  const view: PlanView = {
    about: FREE_ABOUT,
    aboutNote: null,
    status: null,
    ...seatsOf(p),
    ...itemsOf(p),
    ...aiOf(p, now),
  }
  if (inForce && licensee !== null) {
    view.about = licensedLine(licensee, p.plan, p.seats?.of ?? null)
    if (p.status === 'grace' && graceUntil !== null) view.about += graceSuffix(graceUntil, now)
  }
  if (p.status === 'active' && expiresAt !== null) view.status = activeStatus(expiresAt, now)
  if (p.status === 'grace' && expiresAt !== null && graceUntil !== null) {
    view.status = graceStatus(expiresAt, graceUntil, now)
  }
  if (p.status === 'lapsed' && licensee !== null && expiresAt !== null) {
    view.aboutNote = lapsedNote(licensee, expiresAt, now)
    view.status = lapsedStatus(graceUntil ?? expiresAt, p.items.limit, now)
  }
  if (p.status === 'not_yet_valid' && licensee !== null && startsAt !== null) {
    view.aboutNote = notYetValidNote(licensee, startsAt, now)
    view.status = notYetValidStatus(startsAt, now)
  }
  return view
}

// --- refusals on the screens that already exist ---

/**
 * Which screen a `plan_seats_used` came from: the body cannot say (decided question 5).
 * `ai` is a draft or a question; `null` is any other screen.
 */
export type PlanContext = 'ai' | 'join' | 'register' | 'promote' | null

export const ITEMS_REFUSED = 'No room for more items on the plan covering this inventory.'
export const SEATS_JOIN_REFUSED =
  'Every seat on this inventory’s plan is taken, so you cannot join as someone who can edit. ' +
  'Ask an owner to free a seat, or to invite you as a viewer.'
export const SEATS_REGISTER_REFUSED =
  'Every seat on that inventory’s plan is taken, so this invite cannot be used right now and ' +
  'no account was created. Ask whoever invited you to free a seat, or to send a viewer invite.'
export const SEATS_REFUSED = 'Every seat on this inventory’s plan is taken.'
export const PLAN_LINK = 'See your plan'

export function itemsFullRefused(limit: number): string {
  return (
    `No room for more items: the plan covering this inventory allows ${formatCount(limit)}, and ` +
    'all of them are in use. Deleting items and emptying the trash makes room.'
  )
}

export function itemsOverRefused(limit: number, used: number): string {
  return (
    `This inventory is read-only for now: its plan allows ${formatCount(limit)} items and ` +
    `${formatCount(used)} are in use. Nothing has been deleted, and export still works. ` +
    'Deleting items and emptying the trash makes it editable again.'
  )
}

export function itemsImportRefused(adding: number, limit: number, used: number): string {
  return (
    `This archive holds ${formatCount(adding)} items, and your plan allows ` +
    `${formatCount(limit)} with ${formatCount(used)} already in use.`
  )
}

export function seatsPromoteRefused(seats: number, used: number): string {
  return (
    `Every seat on this inventory’s plan is taken (${formatCount(used)} of ${formatCount(seats)}). ` +
    'Make someone a viewer or remove them to free a seat, or add seats to the plan.'
  )
}

function num(d: Record<string, unknown>, k: string): number | null {
  const v = d[k]
  return typeof v === 'number' && Number.isFinite(v) ? v : null
}

function str(d: Record<string, unknown>, k: string): string | null {
  const v = d[k]
  return typeof v === 'string' ? v : null
}

/**
 * The plan's sentence for a refusal on an existing screen, or `null` when this failure is not a
 * plan refusal. Branches on the CODE, then on `details.reason`, then on the numbers -- never on
 * the status and never on the API's own message.
 */
export function planRefusalLine(
  error: ApiError,
  context: PlanContext = null,
  now: Date = new Date(),
): string | null {
  if (error.code !== 'forbidden') return null
  const d = error.objectDetail() ?? {}
  switch (reasonOf(error)) {
    case 'plan_items_exceeded': {
      const limit = num(d, 'limit')
      const used = num(d, 'used')
      const adding = num(d, 'adding')
      if (limit === null || used === null) return ITEMS_REFUSED
      if (adding !== null) return itemsImportRefused(adding, limit, used)
      return used > limit ? itemsOverRefused(limit, used) : itemsFullRefused(limit)
    }
    case 'plan_seats_used': {
      if (context === 'ai') return AI_SEATS_TAKEN
      if (context === 'join') return SEATS_JOIN_REFUSED
      if (context === 'register') return SEATS_REGISTER_REFUSED
      const seats = num(d, 'seats')
      const used = num(d, 'used')
      if (context === 'promote' && seats !== null && used !== null) {
        return seatsPromoteRefused(seats, used)
      }
      return SEATS_REFUSED
    }
    case 'plan_allowance_used':
      return noActionsLeft(str(d, 'resets_at'), now)
    case 'plan_expired': {
      const at = str(d, 'expired_at')
      return at === null ? AI_LAPSED : aiExpired(at, now)
    }
    case 'plan_no_ai':
      return AI_NOT_INCLUDED
    default:
      return null
  }
}

/** Whether the reader's OWN plan is the lever: items and AI yes, a seat on somebody's plan no. */
export function offersPlanLink(error: ApiError): boolean {
  if (error.code !== 'forbidden') return false
  const r = reasonOf(error)
  return (
    r === 'plan_items_exceeded' ||
    r === 'plan_allowance_used' ||
    r === 'plan_expired' ||
    r === 'plan_no_ai'
  )
}

// --- entering a key ---

export const KEY_HEADING = 'Enter a plan key'
export const KEY_LABEL = 'Plan key'
export const KEY_DESCRIPTION = 'Paste the key from your mail. Spaces and line breaks are removed.'
export const KEY_PLACEHOLDER = 'taldro-plan-v1.…'
export const KEY_SUBMIT = 'Use this key'
export const KEY_SUBMITTING = 'Checking the key…'
export const KEY_HINT_FREE =
  'Bought Home or Teams? The key arrives by mail. Paste it here to use the plan on this account.'
export const KEY_HINT_RENEWAL =
  'A renewal arrives as a new key. Paste it here and it takes over from the one it renews.'
export const KEY_ACCEPTED = 'Plan key accepted.'
export const INSTANCE_NOTE =
  'This server’s plan is set by its operator and covers every account here. There is no key to enter.'

export const KEY_MALFORMED =
  'That is not a plan key. Paste the whole key from your mail; it starts with taldro-plan-v1.'
export const KEY_SIGNATURE =
  'This key could not be verified. Check that the whole key was pasted exactly as it arrived.'
export const KEY_UNKNOWN_VERSION = 'This key needs a newer version of taldro than this server runs.'
export const KEY_NOT_YET_VALID =
  'This key’s term has not started yet. Enter it on or after its start date.'
export const KEY_CLAIMED =
  'This key is already in use by another account. If that is a mistake, reply to the mail the key came in.'
export const KEY_SUPERSEDED =
  'This account already uses a newer key for the same plan, so this older one was not applied.'
export const KEY_UNAVAILABLE = 'Plan keys cannot be entered on this server yet.'
export const KEY_FAILED = 'The key could not be checked just now. Try again in a moment.'

export function keyAcceptedLapsed(
  licensee: string,
  expiresAt: string,
  now: Date = new Date(),
): string {
  return `Plan key accepted, but ${licensee}’s plan expired on ${formatDate(expiresAt, now)}.`
}

/**
 * The toast after a redemption. It does not name a plan: the answer is the account's STRONGEST
 * key, not necessarily the one just pasted (decided question 9). If even the strongest is
 * lapsed, the pasted one is too, and that is worth saying.
 */
export function keyAccepted(p: PlanDto, now: Date = new Date()): string {
  const licensee = p.licensee ?? null
  const expiresAt = p.expires_at ?? null
  return p.status === 'lapsed' && licensee !== null && expiresAt !== null
    ? keyAcceptedLapsed(licensee, expiresAt, now)
    : KEY_ACCEPTED
}

/** The redemption limit is per address and an hour by default: minutes, not a sum of seconds. */
export function keyRateLimited(seconds: number | null): string {
  const head = 'Too many tries from here. Try again'
  if (seconds === null || seconds <= 0) return `${head} shortly.`
  if (seconds < 60) return `${head} in ${seconds === 1 ? '1 second' : `${seconds} seconds`}.`
  const minutes = Math.ceil(seconds / 60)
  return `${head} in ${minutes === 1 ? 'a minute' : `${minutes} minutes`}.`
}

/**
 * One line for a refused key, always. A wrong signature and an already-claimed key never read
 * the same (spec, *Clients*): they are different problems with different fixes.
 */
export function keyRefusalLine(error: ApiError): string {
  const reason = reasonOf(error)
  switch (error.code) {
    case 'bad_request':
      return reason === 'plan_key_malformed' ? KEY_MALFORMED : KEY_FAILED
    case 'payload_too_large':
      // A key is about 380 characters. Whatever was pasted, it was not one.
      return KEY_MALFORMED
    case 'forbidden':
      if (reason === 'plan_key_signature') return KEY_SIGNATURE
      if (reason === 'plan_key_unknown_version') return KEY_UNKNOWN_VERSION
      if (reason === 'plan_key_not_yet_valid') return KEY_NOT_YET_VALID
      return KEY_FAILED
    case 'conflict':
      if (reason === 'plan_key_claimed') return KEY_CLAIMED
      if (reason === 'plan_key_superseded') return KEY_SUPERSEDED
      if (reason === 'plan_instance_key') return INSTANCE_NOTE
      return KEY_FAILED
    case 'rate_limited':
      return keyRateLimited(retryAfterSeconds(error))
    case 'not_implemented':
      return KEY_UNAVAILABLE
    default:
      return KEY_FAILED
  }
}

// --- the keys held, and removing one ---

export const HELD_HEADING = 'Your plan keys'
export const REMOVE_ACTION = 'Remove key…'
export const REMOVE_TITLE = 'Remove this plan key?'
export const REMOVE_CONFIRM = 'Remove key'
export const KEY_REMOVED = 'Plan key removed. Paste it again at any time to use the plan here.'
export const KEY_ALREADY_REMOVED = 'That key was already removed.'
export const REMOVE_FAILED = 'The key could not be removed just now. Try again in a moment.'

const HELD_STATUS: Readonly<Record<PlanStatus, string | null>> = Object.freeze({
  active: null,
  none: null,
  grace: 'expired, in grace',
  lapsed: 'expired',
  not_yet_valid: 'not started yet',
})

export function heldLine(h: HeldPlanDto, now: Date = new Date()): string {
  const line = `${PLAN_NAMES[h.plan]} — ${h.licensee}, until ${formatDate(h.expires_at, now)}`
  const status = HELD_STATUS[h.status]
  return status === null ? line : `${line} (${status})`
}

/** The button's accessible name, as `TokensPage` names its revoke buttons. */
export function removeActionLabel(h: HeldPlanDto): string {
  return `Remove the ${PLAN_NAMES[h.plan]} key for ${h.licensee}`
}

/** Says the one thing that makes removing safe: nothing is lost, and it can be pasted back. */
export function removeBody(h: HeldPlanDto): string {
  return (
    `This account stops using ${PLAN_NAMES[h.plan]} for ${h.licensee} on this server. Nothing ` +
    'is deleted and nothing is reset: paste the same key again at any time and the plan picks ' +
    'up where it left off.'
  )
}

/** A removal that failed. A 404 is not here: it means "already removed" (decided question 10). */
export function releaseFailureLine(error: ApiError): string {
  if (error.code === 'conflict' && reasonOf(error) === 'plan_instance_key') return INSTANCE_NOTE
  if (error.code === 'not_implemented') return KEY_UNAVAILABLE
  return REMOVE_FAILED
}
