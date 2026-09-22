import type {
  InventorySummary,
  InviteDto,
  ItemDetail,
  ItemDto,
  MemberDto,
  PlanDto,
  TokenDto,
  TrashEntry,
  UserDto,
} from '@/api/types'

/**
 * The data the screenshot harness paints. Deliberately separate from `test/fixtures.ts`: those
 * are minimal on purpose -- `Item 0`, no photo, no tags -- because a test asserts on them, and a
 * grid of twelve identical grey squares says nothing about a design. These are a plausible loft.
 */

export const INV = '22222222-2222-7222-8222-222222222222'

export const user: UserDto = {
  id: 'u1',
  email: 'flo@taldro.test',
  display_name: 'Florian',
  created_at: '2026-01-01T00:00:00Z',
  // Always sent; `null` while the address is unconfirmed.
  email_verified_at: null,
}

export const inventory: InventorySummary = {
  id: INV,
  name: 'Loft',
  role: 'owner',
  item_count: 128,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-09-11T18:20:00Z',
  // A loft that has been numbering since it was made: the counter is well past 000-000, so the
  // settings panel paints a real number rather than a screenful of zeros.
  numbering: 'auto',
  next_number: 131,
  reuse_numbers: false,
}

export const inventories: InventorySummary[] = [
  inventory,
  { ...inventory, id: 'i2', name: 'Garage', role: 'editor', item_count: 64 },
  { ...inventory, id: 'i3', name: 'Cellar', role: 'viewer', item_count: 12 },
]

/**
 * A stand-in photo: a flat colour with one emoji on it, as an SVG data URL.
 *
 * `encodeURIComponent`, never `btoa` -- an emoji is outside Latin-1 and `btoa` throws on it,
 * which is how the first version of this harness rendered a blank page.
 */
function swatch(bg: string, glyph: string) {
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256"><rect width="256" height="256" fill="${bg}"/><text x="128" y="168" font-size="120" text-anchor="middle" font-family="system-ui">${glyph}</text></svg>`
  const url = `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`
  return {
    url,
    thumb_url: url,
    mime: 'image/svg+xml',
    size: svg.length,
    width: 256,
    height: 256,
    updated_at: '2026-01-01T00:00:00Z',
  }
}

/**
 * Name, quantity, children, tags, photo, number.
 *
 * The numbers are the counter's, in the order the items were added, with two deliberate
 * exceptions: `Spare tiles` carries a custom number somebody printed before taldro existed, and
 * `Garden hose` carries none at all -- an item made while numbering was off. Both are states the
 * screens have to render, and a grid where every tile reads `000-0nn` would show neither.
 */
const ROWS: [string, number, number, string[], ReturnType<typeof swatch> | null, string | null][] =
  [
    ['Drill, cordless', 1, 0, ['tool-014'], swatch('#cfe9ec', '\u{1F529}'), '000-042'],
    ['Christmas box', 1, 14, ['xmas'], swatch('#f6dcd2', '\u{1F384}'), '000-043'],
    ['Camping stove', 1, 0, [], swatch('#dfe9d2', '\u{26FA}'), '000-051'],
    ['Skis, 170cm', 2, 0, ['winter', 'sport'], null, '000-052'],
    ['Paint, eggshell', 3, 0, ['decor'], swatch('#e8e0f0', '\u{1F3A8}'), '000-060'],
    ['Spare tiles', 40, 0, [], null, 'TILE-07'],
    ['Suitcase, large', 1, 3, ['travel'], swatch('#e4ded2', '\u{1F9F3}'), '000-077'],
    ['Router, old', 1, 0, ['net-2'], null, '000-088'],
    ['Baby clothes 0-6m', 1, 22, ['kids'], swatch('#f2e2ea', '\u{1F9F8}'), '000-104'],
    ['Garden hose', 1, 0, [], null, null],
    ['Photo albums', 6, 0, ['memories'], swatch('#dde6ee', '\u{1F5BC}'), '000-119'],
    ['Tent, 4 person', 1, 0, ['camping', 'summer', 'outdoor'], null, '000-130'],
  ]

export const items: ItemDto[] = ROWS.map(
  ([name, quantity, childCount, tags, image, number], n) => ({
    id: `33333333-3333-7333-8333-${String(n).padStart(12, '0')}`,
    inventory_id: INV,
    name,
    description: '',
    quantity,
    tags,
    properties: {},
    child_count: childCount,
    parent_id: null,
    image,
    number,
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-09-10T00:00:00Z',
  }),
)

export const detail: ItemDetail = {
  ...(items[0] as ItemDto),
  description: 'The 18V one with the two batteries. Charger is in the same box.',
  tags: ['tool-014', 'loaned-to-sam'],
  properties: { Brand: 'Makita', Voltage: '18V', 'Serial number': 'XPH12Z-0099' },
  child_count: 0,
  // `parent_id` and `path` are two views of ONE fact and have to agree: the locate row reads the
  // first and the trail reads the second, so a fixture where they disagree paints an item that
  // is at the top level under a trail saying it is on Shelf B.
  parent_id: 'p1',
  path: [{ id: 'p1', name: 'Shelf B' }],
}

export const members: MemberDto[] = [
  {
    user_id: 'u1',
    email: 'flo@taldro.test',
    display_name: 'Florian',
    role: 'owner',
    joined_at: '2026-01-01T00:00:00Z',
  },
  {
    user_id: 'u2',
    email: 'sam@taldro.test',
    display_name: 'Sam',
    role: 'editor',
    joined_at: '2026-03-12T00:00:00Z',
  },
  {
    user_id: 'u3',
    email: 'kim@taldro.test',
    display_name: 'Kim',
    role: 'viewer',
    joined_at: '2026-06-02T00:00:00Z',
  },
]

/** The tag the lookup harness screen searches for, and the item that carries it. */
export const LOOKUP_TAG = 'shelf-b-3'

/**
 * A hit that is in the trash: what the lookup screen looks like at the moment the one control
 * behind `caps.write` appears. It is the state the restore path is about, so it is the state
 * worth a picture.
 */
export const trashedHit: ItemDto = {
  ...(items[1] as ItemDto),
  name: 'Christmas box',
  tags: [LOOKUP_TAG],
  deleted_at: '2026-09-02T17:04:00Z',
}

/** The number the retired-lookup screen searches for: held once, by an item that was purged. */
export const RETIRED_NUMBER = '000-018'

/**
 * A LIVE hit, with a place. The trashed one above is the state the restore control exists for;
 * this one is the state the sheet's trail and its place strip exist for (parity rows R1, R3, R7),
 * and neither picture shows the other.
 */
export const LIVE_TAG = 'nfc-04a1b2'
export const SHELF = { id: 'p1', name: 'Shelf B' }
// NOT `items[0]`, which is what `detail` is built from: the two would share `qk.item(INV, id)`
// and whichever seed ran last would decide what the item screen paints.
export const liveHit: ItemDto = { ...(items[2] as ItemDto), parent_id: SHELF.id, tags: [LIVE_TAG] }
export const liveHitDetail: ItemDetail = { ...liveHit, path: [SHELF] }
/** What else is on the shelf: the strip is what turns the answer into a picture of a place. */
export const shelfContents: ItemDto[] = [
  liveHit,
  ...items.slice(3, 7).map((i) => ({ ...i, parent_id: SHELF.id })),
]

/** A tag nothing here carries, for the attach picture (row R13). */
export const FRESH_TAG = 'nfc-9f00c1'

/**
 * Two trashed roots, and the pair of numbers the trash screen must not reconcile: the crate went
 * with its whole subtree, so its live `child_count` is 0 while `contains` is 4. Both are correct
 * and they mean different things (API spec section 9).
 */
export const trashRows: TrashEntry[] = [
  {
    item: {
      ...(items[6] as ItemDto),
      name: 'Suitcase, large',
      child_count: 0,
      deleted_at: '2026-09-02T17:04:00Z',
    },
    contains: 3,
  },
  {
    item: { ...(items[9] as ItemDto), deleted_at: '2026-08-20T09:10:00Z' },
    contains: 0,
  },
]

/** A term nothing in the loft matches, so the empty panel and its offer have a picture. */
export const EMPTY_SEARCH = 'abc123'

/**
 * An instant exactly `n` calendar days out, anchored at local midday, so the picture reads
 * "expires in 6 days" whatever hour it is shot at rather than tipping over into a date.
 */
function inCalendarDays(n: number): string {
  const d = new Date()
  d.setHours(12, 0, 0, 0)
  d.setDate(d.getDate() + n)
  return d.toISOString()
}

/**
 * Two codes: one that is half spent and expires within the week, one that is open-ended. The
 * subtitle says three different things about them (row V3), and one picture has to carry both.
 */
export const invites: InviteDto[] = [
  {
    id: 'inv-1',
    code: 'kx7f2p9q',
    role: 'editor',
    uses: 2,
    max_uses: 5,
    expires_at: inCalendarDays(6),
    created_at: '2026-09-10T00:00:00Z',
  },
  {
    id: 'inv-2',
    code: 'b3n8t1wq',
    role: 'viewer',
    uses: 3,
    max_uses: null,
    expires_at: null,
    created_at: '2026-09-08T00:00:00Z',
  },
]

/** The device list, with the one this browser is holding first (row A6). */
export const devices: TokenDto[] = [
  {
    id: 'tok-1',
    name: 'Firefox on Linux',
    created_at: '2026-03-14T08:00:00Z',
    last_used_at: new Date(Date.now() - 2 * 60_000 - 5_000).toISOString(),
    current: true,
    kind: 'session',
    read_only: false,
    expires_at: null,
  },
  {
    id: 'tok-2',
    name: 'Pixel 8',
    created_at: '2026-01-20T19:30:00Z',
    last_used_at: new Date(Date.now() - 3 * 86_400_000).toISOString(),
    current: false,
    kind: 'session',
    read_only: false,
    expires_at: null,
  },
]

/** Noon UTC, `days` from today: the same calendar day in every zone, and never a stale year. */
function daysFromNow(days: number): string {
  const d = new Date(Date.now() + days * 86_400_000)
  d.setUTCHours(12, 0, 0, 0)
  return d.toISOString()
}

/**
 * The account's plan (#186), for the account page's Plan card: a Home key this loft's owner
 * bought, in force, with its AI allowance. The card draws only the About line from it; the rest
 * is here so the fixture is a whole `GET /me/plan` answer rather than the two fields one screen
 * happens to read.
 */
export const plan: PlanDto = {
  plan: 'home',
  source: 'account',
  status: 'active',
  licensee: 'Florian',
  starts_at: daysFromNow(-40),
  expires_at: daysFromNow(325),
  grace_until: daysFromNow(339),
  key_id: '01K6M3F0RS5T7V9XZB2D4G6H8K',
  redeemable: true,
  seats: { of: 2, used: 1, counts: 'ai_users' },
  items: { limit: 10000, used: 204, read_only: false },
  ai: {
    pooled: true,
    per_seat: 100,
    period: 'month',
    period_start: daysFromNow(-10),
    period_end: daysFromNow(20),
    resets_at: daysFromNow(20),
    granted: 200,
    rolled_over: 0,
    remaining: 163,
  },
  held: [
    {
      key_id: '01K6M3F0RS5T7V9XZB2D4G6H8K',
      plan: 'home',
      licensee: 'Florian',
      status: 'active',
      expires_at: daysFromNow(325),
    },
  ],
}
