import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import type { ErrorCode } from '@/api/errors'
import {
  AI_NOT_INCLUDED,
  AI_PER_PERSON,
  AI_POOLED,
  AI_SEATS_TAKEN,
  AI_UNLIMITED,
  FREE_ABOUT,
  INSTANCE_NOTE,
  ITEMS_FULL,
  ITEMS_REFUSED,
  KEY_ACCEPTED,
  KEY_CLAIMED,
  KEY_FAILED,
  KEY_MALFORMED,
  KEY_NOT_YET_VALID,
  KEY_SIGNATURE,
  KEY_SUPERSEDED,
  KEY_UNAVAILABLE,
  KEY_UNKNOWN_VERSION,
  REMOVE_FAILED,
  SEATS_JOIN_REFUSED,
  SEATS_MEMBERS_NOTE,
  SEATS_REFUSED,
  SEATS_REGISTER_REFUSED,
  formatCount,
  heldLine,
  keyAccepted,
  keyRateLimited,
  keyRefusalLine,
  offersPlanLink,
  planRefusalLine,
  planView,
  releaseFailureLine,
  removeActionLabel,
  removeBody,
} from '@/plan/copy'

import { KEY_ID, freePlan, heldPlan, planAi, teamsPlan } from '../../test/fixtures'

/** Every date below is at 12:00 UTC, so `formatDate` gives the same day in every zone. */
const NOW = new Date('2026-10-20T12:00:00Z')
const NBSP = ' '

function refusal(status: number, code: string, detail: Record<string, unknown> | null = null) {
  return new ApiError({ status, code: code as ErrorCode, message: 'the API said this', detail })
}

/** A Teams key in force, with dates this file can print exactly. */
function teams(over: Parameters<typeof teamsPlan>[0] = {}) {
  return teamsPlan({
    starts_at: '2026-10-01T12:00:00Z',
    expires_at: '2027-10-01T12:00:00Z',
    grace_until: '2027-10-15T12:00:00Z',
    ai: planAi({ resets_at: '2026-11-14T12:00:00Z' }),
    held: [heldPlan({ expires_at: '2027-10-01T12:00:00Z' })],
    ...over,
  })
}

/** The same key after its term: Free, with whose plan it was (API Task 12). */
function lapsed() {
  return freePlan({
    status: 'lapsed',
    source: 'account',
    licensee: 'Acme GmbH',
    starts_at: '2025-10-01T12:00:00Z',
    expires_at: '2026-10-01T12:00:00Z',
    grace_until: '2026-10-15T12:00:00Z',
    key_id: KEY_ID,
    held: [heldPlan({ status: 'lapsed', expires_at: '2026-10-01T12:00:00Z' })],
  })
}

describe('formatCount', () => {
  /**
   * One rule, and both clients print it: groups of three, joined by a NO-BREAK SPACE so a
   * number never wraps across two lines.
   * Mutation: group with a plain space -> the `2 000` assertion fails on the character.
   */
  it('groups thousands with a no-break space', () => {
    expect(formatCount(0)).toBe('0')
    expect(formatCount(999)).toBe('999')
    expect(formatCount(2000)).toBe(`2${NBSP}000`)
    expect(formatCount(18432)).toBe(`18${NBSP}432`)
    expect(formatCount(1000000)).toBe(`1${NBSP}000${NBSP}000`)
  })
})

describe('the About line', () => {
  it('says Free, for personal use, without a key', () => {
    const v = planView(freePlan(), NOW)
    expect(v.about).toBe(FREE_ABOUT)
    expect(v.aboutNote).toBeNull()
    expect(v.status).toBeNull()
  })

  /**
   * The spec's own sentence, and its singular and its Enterprise: a seat count of one is "1
   * seat", and Enterprise's `0` is "no limit" -- which the About line says by saying nothing.
   * Mutation: always print `, {n} seats` -> the Home assertion reads "1 seats".
   */
  it('names the licensee, the plan and its seats while the key is in force', () => {
    expect(planView(teams(), NOW).about).toBe('Licensed to Acme GmbH — Teams, 8 seats')
    expect(
      planView(teams({ plan: 'home', seats: { of: 1, used: 0, counts: 'ai_users' } }), NOW).about,
    ).toBe('Licensed to Acme GmbH — Home, 1 seat')
    expect(
      planView(teams({ plan: 'enterprise', seats: { of: 0, used: 12, counts: 'members' } }), NOW)
        .about,
    ).toBe('Licensed to Acme GmbH — Enterprise')
    expect(planView(teams(), NOW).status).toBe('Active until 1 Oct 2027.')
  })

  /** In grace nothing changes, and the line says until when (spec, *Expiry and grace*). */
  it('adds the grace to the line, and names no invoice or payment', () => {
    const v = planView(
      teams({
        status: 'grace',
        expires_at: '2026-10-01T12:00:00Z',
        grace_until: '2026-10-15T12:00:00Z',
      }),
      NOW,
    )
    expect(v.about).toBe('Licensed to Acme GmbH — Teams, 8 seats — expired, grace until 15 Oct')
    expect(v.status).toBe('Your plan expired on 1 Oct. Nothing changes until 15 Oct.')
  })

  /**
   * **MUST-RUN mutation MA3.** A lapsed key arrives as plan "free" WITH its licensee, so a
   * client can say whose plan it was. The About line follows the STATUS: Free, and a second
   * line saying whose plan expired -- never "Licensed to …" for a plan that no longer applies.
   * Mutation: `const inForce = p.licensee !== null` -> `about` reads
   * "Licensed to Acme GmbH — Free" and the first assertion fails. Nothing else sets `about`:
   * `FREE_ABOUT` is only replaced inside the `inForce` branch, and only `status` tells this body
   * apart from one in force.
   */
  it('shows a lapsed key as Free and says whose plan expired', () => {
    const v = planView(lapsed(), NOW)
    expect(v.about).toBe('Free, for personal use')
    expect(v.aboutNote).toBe('Acme GmbH’s plan expired on 1 Oct.')
    expect(v.status).toBe(
      `This plan lapsed on 15 Oct. AI is paused and the Free limit of 2${NBSP}000 items applies. Nothing has been deleted.`,
    )
    expect(v.seats).toBeNull()
  })

  it('shows a key that has not started as Free, with when it starts', () => {
    const v = planView(
      freePlan({
        status: 'not_yet_valid',
        source: 'instance',
        redeemable: false,
        licensee: 'Acme GmbH',
        starts_at: '2026-11-01T12:00:00Z',
        expires_at: '2027-11-01T12:00:00Z',
        grace_until: '2027-11-15T12:00:00Z',
      }),
      NOW,
    )
    expect(v.about).toBe(FREE_ABOUT)
    expect(v.aboutNote).toBe('Acme GmbH’s plan starts on 1 Nov.')
    expect(v.status).toBe('This plan starts on 1 Nov. Until then the Free tier applies.')
  })
})

describe('the seats', () => {
  it('counts members who can edit, and says viewers are free', () => {
    const v = planView(teams(), NOW)
    expect(v.seats).toBe('6 of 8 seats taken')
    expect(v.seatsNote).toBe(SEATS_MEMBERS_NOTE)
  })

  /** Over is reachable only by a downgrade; it is reported, not punished (spec, *Seats*). */
  it('says so when more can edit than the plan has seats, and that nobody lost access', () => {
    const v = planView(teams({ seats: { of: 8, used: 10, counts: 'members' } }), NOW)
    expect(v.seats).toBe('10 of 8 seats taken')
    expect(v.seatsNote).toBe(
      'More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made an editor until fewer than 8 can edit.',
    )
  })

  it('has no seat limit on Enterprise, and a singular for one', () => {
    expect(
      planView(teams({ plan: 'enterprise', seats: { of: 0, used: 1, counts: 'members' } }), NOW)
        .seats,
    ).toBe('1 member who can edit, no seat limit')
    expect(
      planView(teams({ plan: 'enterprise', seats: { of: 0, used: 12, counts: 'members' } }), NOW)
        .seats,
    ).toBe('12 members who can edit, no seat limit')
  })

  /**
   * A Home seat is a person who uses AI, and it frees when the key's month ends -- on a yearly key
   * too, whose allowance is the year's but whose seat is the month's. Where AI is not counted,
   * "0 of 2 people using AI" is false.
   * Mutation: drop the `p.ai === null` guard -> the last assertion reads a sentence.
   * Mutation: word a yearly key's seat "this year" again -> the yearly assertion fails.
   */
  it('counts the people who use AI on Home, this month on every key', () => {
    const home = (over: Parameters<typeof teams>[0]) =>
      teams({
        plan: 'home',
        seats: { of: 2, used: 2, counts: 'ai_users' },
        ai: planAi({ pooled: false }),
        ...over,
      })
    expect(planView(home({}), NOW).seats).toBe('2 of 2 people using AI this month')
    expect(planView(home({}), NOW).seatsNote).toBe(
      'A person takes a seat with their first AI action this month.',
    )
    const yearly = planView(home({ ai: planAi({ pooled: false, period: 'year' }) }), NOW)
    expect(yearly.seats).toBe('2 of 2 people using AI this month')
    expect(yearly.seatsNote).toBe('A person takes a seat with their first AI action this month.')
    expect(planView(home({ seats: { of: 1, used: 0, counts: 'ai_users' } }), NOW).seats).toBe(
      '0 of 1 person using AI this month',
    )
    expect(planView(home({ ai: null }), NOW).seats).toBeNull()
  })
})

describe('the items', () => {
  it('counts the items against the limit, with a bar', () => {
    const v = planView(teams(), NOW)
    expect(v.items).toBe(`18${NBSP}432 of 20${NBSP}000 items`)
    expect(v.itemsPercent).toBe(92)
    expect(v.itemsWarning).toBeNull()
  })

  /**
   * Exactly at the limit edits still work and creates do not; over it the server says
   * `read_only` and everything on the plan is read-only. Two different warnings, and the
   * server's flag -- not a recount -- decides the second.
   * Mutation: ignore `read_only` and warn "full" whenever `used >= limit` -> the over assertion
   * reads `ITEMS_FULL`.
   */
  it('warns at the limit, and says what read-only means over it', () => {
    expect(
      planView(teams({ items: { limit: 20000, used: 20000, read_only: false } }), NOW).itemsWarning,
    ).toBe(ITEMS_FULL)
    const over = planView(teams({ items: { limit: 20000, used: 20412, read_only: true } }), NOW)
    expect(over.itemsPercent).toBe(100)
    expect(over.itemsWarning).toBe(
      `Over the limit, so everything on this plan is read-only: nothing can be added or changed until there are 20${NBSP}000 or fewer. Nothing has been deleted, and export still works. Deleting items and emptying the trash brings the count down.`,
    )
  })

  it('draws no bar where there is no limit', () => {
    const v = planView(
      teams({ plan: 'enterprise', items: { limit: 0, used: 18432, read_only: false } }),
      NOW,
    )
    expect(v.items).toBe(`18${NBSP}432 items, no limit`)
    expect(v.itemsPercent).toBeNull()
    expect(planView(teams({ items: { limit: 0, used: 1, read_only: false } }), NOW).items).toBe(
      '1 item, no limit',
    )
  })
})

describe('the AI line', () => {
  /**
   * The spec's three answers: what is left and when more arrives, "No AI actions left until …"
   * instead of a zero, and nothing at all when the plan sells no AI.
   * Mutation: print `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left".
   */
  it('says what is left and when more arrives, and never says zero', () => {
    expect(planView(teams(), NOW).ai).toBe(`1${NBSP}741 AI actions left until 14 Nov`)
    expect(
      planView(teams({ ai: planAi({ remaining: 0, resets_at: '2026-11-14T12:00:00Z' }) }), NOW).ai,
    ).toBe('No AI actions left until 14 Nov')
    expect(
      planView(teams({ ai: planAi({ remaining: 1, resets_at: '2026-11-14T12:00:00Z' }) }), NOW).ai,
    ).toBe('1 AI action left until 14 Nov')
    expect(planView(freePlan(), NOW).ai).toBeNull()
  })

  /** A yearly term and the grace have no next grant: `resets_at` is null (API decided q. 27). */
  it('names no date when no more arrives this term', () => {
    expect(planView(teams({ ai: planAi({ resets_at: null }) }), NOW).ai).toBe(
      `1${NBSP}741 AI actions left`,
    )
    expect(planView(teams({ ai: planAi({ remaining: 0, resets_at: null }) }), NOW).ai).toBe(
      'No AI actions left on this plan',
    )
  })

  it('says whose the actions are, and that an unbounded pool is not counted', () => {
    expect(planView(teams(), NOW).aiNote).toBe(AI_POOLED)
    expect(planView(teams({ ai: planAi({ pooled: false }) }), NOW).aiNote).toBe(AI_PER_PERSON)
    const unbounded = planView(
      teams({ ai: planAi({ remaining: null, granted: null, rolled_over: null }) }),
      NOW,
    )
    expect(unbounded.ai).toBe(AI_UNLIMITED)
    expect(unbounded.aiNote).toBeNull()
  })
})

describe('keyRefusalLine', () => {
  /**
   * **MUST-RUN mutation MA2.** Each refusal is worded by its reason, and the spec names the
   * pair that must never read the same: a key this server cannot verify and a key another
   * account holds are different problems with different fixes.
   * Mutation: the `plan_key_signature` arm returns `KEY_CLAIMED` -> the signature row fails on
   * `toBe(KEY_SIGNATURE)`. Nothing else produces `KEY_SIGNATURE`: it is returned by that arm
   * and no other.
   */
  it('words every key refusal by its reason, and a forged key never reads as a claimed one', () => {
    const cases: [number, string, Record<string, unknown> | null, string][] = [
      [400, 'bad_request', { reason: 'plan_key_malformed' }, KEY_MALFORMED],
      [403, 'forbidden', { reason: 'plan_key_signature' }, KEY_SIGNATURE],
      [403, 'forbidden', { reason: 'plan_key_unknown_version' }, KEY_UNKNOWN_VERSION],
      [403, 'forbidden', { reason: 'plan_key_not_yet_valid' }, KEY_NOT_YET_VALID],
      [409, 'conflict', { reason: 'plan_key_claimed' }, KEY_CLAIMED],
      [409, 'conflict', { reason: 'plan_key_superseded' }, KEY_SUPERSEDED],
      [409, 'conflict', { reason: 'plan_instance_key' }, INSTANCE_NOTE],
      [413, 'payload_too_large', null, KEY_MALFORMED],
      [501, 'not_implemented', null, KEY_UNAVAILABLE],
      [400, 'bad_request', null, KEY_FAILED],
      [403, 'forbidden', { reason: 'token_read_only' }, KEY_FAILED],
      [409, 'conflict', { reason: 'something_new' }, KEY_FAILED],
      [502, 'bad_gateway', null, KEY_FAILED],
      [0, 'network', null, KEY_FAILED],
    ]
    for (const [status, code, detail, line] of cases) {
      expect(
        keyRefusalLine(refusal(status, code, detail)),
        `${code} ${JSON.stringify(detail)}`,
      ).toBe(line)
    }
    expect(KEY_SIGNATURE).not.toBe(KEY_CLAIMED)
  })

  /**
   * The redemption limit is per address and an hour long by default, so the wait is minutes:
   * "in 1 800 seconds" is a sum, not an answer.
   * Mutation: always print seconds -> the 1800 assertion reads "in 1800 seconds".
   */
  it('says how long to wait in words a person reads', () => {
    expect(keyRateLimited(null)).toBe('Too many tries from here. Try again shortly.')
    expect(keyRateLimited(0)).toBe('Too many tries from here. Try again shortly.')
    expect(keyRateLimited(1)).toBe('Too many tries from here. Try again in 1 second.')
    expect(keyRateLimited(42)).toBe('Too many tries from here. Try again in 42 seconds.')
    expect(keyRateLimited(60)).toBe('Too many tries from here. Try again in a minute.')
    expect(keyRateLimited(1800)).toBe('Too many tries from here. Try again in 30 minutes.')
    expect(keyRefusalLine(refusal(429, 'rate_limited', { retry_after_seconds: 1799.2 }))).toBe(
      'Too many tries from here. Try again in 30 minutes.',
    )
  })

  it('reads a failed removal the same way, and a lapsed key accepted says so', () => {
    expect(releaseFailureLine(refusal(409, 'conflict', { reason: 'plan_instance_key' }))).toBe(
      INSTANCE_NOTE,
    )
    expect(releaseFailureLine(refusal(501, 'not_implemented'))).toBe(KEY_UNAVAILABLE)
    expect(releaseFailureLine(refusal(500, 'internal'))).toBe(REMOVE_FAILED)
    expect(keyAccepted(teams(), NOW)).toBe(KEY_ACCEPTED)
    expect(keyAccepted(lapsed(), NOW)).toBe(
      'Plan key accepted, but Acme GmbH’s plan expired on 1 Oct.',
    )
  })
})

describe('planRefusalLine', () => {
  /**
   * One reason, three situations, told apart by the numbers the refusal carries: an import says
   * what it would add, over the limit says read-only, at the limit says there is no room.
   * Mutation: drop the `used > limit` branch -> the over assertion reads the "no room" sentence.
   */
  it('words the item limit from the numbers it carries', () => {
    const items = (d: Record<string, unknown>) =>
      refusal(403, 'forbidden', { reason: 'plan_items_exceeded', ...d })
    expect(planRefusalLine(items({ limit: 2000, used: 2000 }), null, NOW)).toBe(
      `No room for more items: the plan covering this inventory allows 2${NBSP}000, and all of them are in use. Deleting items and emptying the trash makes room.`,
    )
    expect(planRefusalLine(items({ limit: 2000, used: 2104 }), null, NOW)).toBe(
      `This inventory is read-only for now: its plan allows 2${NBSP}000 items and 2${NBSP}104 are in use. Nothing has been deleted, and export still works. Deleting items and emptying the trash makes it editable again.`,
    )
    expect(planRefusalLine(items({ limit: 2000, used: 1500, adding: 600 }), null, NOW)).toBe(
      `This archive holds 600 items, and your plan allows 2${NBSP}000 with 1${NBSP}500 already in use.`,
    )
    expect(planRefusalLine(items({}), null, NOW)).toBe(ITEMS_REFUSED)
  })

  /**
   * The same `plan_seats_used` from four routes means four things, and only the screen knows
   * which (decided question 5).
   * Mutation: ignore `context` -> every row but the last reads `SEATS_REFUSED`.
   */
  it('words a seat refusal by the screen it happened on', () => {
    const seats = refusal(403, 'forbidden', { reason: 'plan_seats_used', seats: 8, used: 8 })
    expect(planRefusalLine(seats, 'ai', NOW)).toBe(AI_SEATS_TAKEN)
    expect(planRefusalLine(seats, 'join', NOW)).toBe(SEATS_JOIN_REFUSED)
    expect(planRefusalLine(seats, 'register', NOW)).toBe(SEATS_REGISTER_REFUSED)
    expect(planRefusalLine(seats, 'promote', NOW)).toBe(
      'Every seat on this inventory’s plan is taken (8 of 8). Make someone a viewer or remove them to free a seat.',
    )
    expect(planRefusalLine(seats, null, NOW)).toBe(SEATS_REFUSED)
  })

  it('words the three AI refusals, and leaves every other failure alone', () => {
    const ai = (d: Record<string, unknown>) => refusal(403, 'forbidden', d)
    expect(
      planRefusalLine(
        ai({ reason: 'plan_allowance_used', resets_at: '2026-11-14T12:00:00Z' }),
        'ai',
        NOW,
      ),
    ).toBe('No AI actions left until 14 Nov')
    expect(planRefusalLine(ai({ reason: 'plan_allowance_used', resets_at: null }), 'ai', NOW)).toBe(
      'No AI actions left on this plan',
    )
    expect(
      planRefusalLine(
        ai({ reason: 'plan_expired', expired_at: '2026-10-01T12:00:00Z' }),
        'ai',
        NOW,
      ),
    ).toBe('The plan that covered AI here expired on 1 Oct, so AI is paused.')
    expect(planRefusalLine(ai({ reason: 'plan_no_ai' }), 'ai', NOW)).toBe(AI_NOT_INCLUDED)
    expect(planRefusalLine(ai({ reason: 'ai_allowance_used' }), 'ai', NOW)).toBeNull()
    expect(
      planRefusalLine(ai({ reason: 'plan_item_limit', limit: 50000, items: 60000 }), null, NOW),
    ).toBeNull()
    expect(
      planRefusalLine(refusal(409, 'conflict', { reason: 'plan_key_claimed' }), null, NOW),
    ).toBeNull()
  })

  /** The reader's own plan is the lever for items and AI, never for a seat on somebody's plan. */
  it('offers the way to the plan only where the plan is the lever', () => {
    const r = (reason: string) => refusal(403, 'forbidden', { reason })
    expect(offersPlanLink(r('plan_items_exceeded'))).toBe(true)
    expect(offersPlanLink(r('plan_allowance_used'))).toBe(true)
    expect(offersPlanLink(r('plan_expired'))).toBe(true)
    expect(offersPlanLink(r('plan_no_ai'))).toBe(true)
    expect(offersPlanLink(r('plan_seats_used'))).toBe(false)
    expect(offersPlanLink(r('token_read_only'))).toBe(false)
  })
})

describe('the keys held', () => {
  it('names each key by its plan, licensee and term, and its state when it is not in force', () => {
    expect(heldLine(heldPlan({ expires_at: '2027-10-01T12:00:00Z' }), NOW)).toBe(
      'Teams — Acme GmbH, until 1 Oct 2027',
    )
    expect(heldLine(heldPlan({ status: 'grace', expires_at: '2026-10-01T12:00:00Z' }), NOW)).toBe(
      'Teams — Acme GmbH, until 1 Oct (expired, in grace)',
    )
    expect(heldLine(heldPlan({ status: 'lapsed', expires_at: '2026-10-01T12:00:00Z' }), NOW)).toBe(
      'Teams — Acme GmbH, until 1 Oct (expired)',
    )
    expect(
      heldLine(
        heldPlan({ plan: 'home', status: 'not_yet_valid', expires_at: '2027-11-01T12:00:00Z' }),
        NOW,
      ),
    ).toBe('Home — Acme GmbH, until 1 Nov 2027 (not started yet)')
  })

  /** The confirmation says the one thing that makes removing safe: it can be pasted back. */
  it('names the key a removal is about, and says it can be pasted back', () => {
    const h = heldPlan({ plan: 'home', licensee: 'The Schauers' })
    expect(removeActionLabel(h)).toBe('Remove the Home key for The Schauers')
    expect(removeBody(h)).toBe(
      'This account stops using Home for The Schauers on this server. Nothing is deleted and nothing is reset: paste the same key again at any time and the plan picks up where it left off.',
    )
  })
})

describe('the table as a whole', () => {
  /**
   * The words a person reads, never the words the wire carries: no reason code, no enum value,
   * no status number, in any string this module exports.
   * Mutation: set `KEY_CLAIMED` to "plan_key_claimed" -> this fails on it.
   */
  it('puts no wire word on screen', async () => {
    const copy: Record<string, unknown> = await import('@/plan/copy')
    const words = Object.values(copy).filter((v): v is string => typeof v === 'string')
    expect(words.length).toBeGreaterThan(40)
    for (const w of words) {
      expect(w).not.toMatch(/plan_|_key|not_yet|ai_users|\b40[0-9]\b|\b50[0-9]\b/)
    }
  })
})

/**
 * Nothing in the app may invite buying (owner, 2026-10-13; App Store guideline 3.1.1, Play payments
 * policy): purchasing a plan is not possible yet. Every fixed string of the plan and AI wording,
 * every wording table, and the dated lines that used to name a renewal, an invoice or adding seats,
 * are checked against the words that point at a purchase.
 * Mutation: restore KEY_HINT_FREE to "Bought Home or Teams? The key arrives by mail. …" -> this
 * test names it.
 */
describe('no wording that invites buying', () => {
  const BUYING =
    /\b(buy|bought|purchas\w*|invoices?|price[sd]?|pricing|upgrade\w*|checkout|paid|pay|renew\w*|renewal|subscri\w*|free AI)\b|€/i

  function texts(module: Record<string, unknown>): string[] {
    return Object.values(module).flatMap((v) => {
      if (typeof v === 'string') return [v]
      if (v && typeof v === 'object' && !Array.isArray(v)) {
        return Object.values(v).filter((x): x is string => typeof x === 'string')
      }
      return []
    })
  }

  it('says nothing about buying, invoices, prices, renewals or a free tier of AI', async () => {
    const plan = await import('./copy')
    const ai = await import('@/ai/copy')
    const lines = [
      ...texts(plan),
      ...texts(ai),
      plan.activeStatus('2027-10-01T12:00:00Z', NOW),
      plan.graceStatus('2026-10-01T12:00:00Z', '2026-10-15T12:00:00Z', NOW),
      plan.aiExpired('2026-10-01T12:00:00Z', NOW),
      plan.seatsPromoteRefused(8, 8),
      ai.aiActionsLeft(1),
      ai.aiActionsLeft(25),
    ]
    expect(lines.length).toBeGreaterThan(60)
    expect(lines.filter((l) => BUYING.test(l))).toEqual([])
  })
})
