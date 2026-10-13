import type {
  AiDraft,
  AiInfo,
  AllowanceDto,
  AskAnswer,
  AskItem,
  CreatedTokenDto,
  DuplicateMatch,
  DuplicateSignal,
  ErrorBody,
  FindAnswer,
  FindCandidate,
  HeldPlanDto,
  ImageInfo,
  InventorySummary,
  InviteDto,
  InvitePreview,
  ItemDetail,
  ItemDto,
  ItemsPage,
  LookupMatch,
  LookupResponse,
  Media,
  MemberDto,
  MyAi,
  OpView,
  Placement,
  PlacementAnswer,
  PlacementBox,
  PlanAiDto,
  PlanDto,
  Printer,
  PrintersView,
  PrintJob,
  ProposalView,
  Purchase,
  Receipt,
  ReceiptAnswer,
  ReceiptInputs,
  ReceiptLine,
  SearchHit,
  SearchResults,
  Role,
  ServerInfo,
  Thread,
  ThreadSummary,
  TokenDto,
  TrashEntry,
  UserDto,
  DemoInfo,
  DemoSessionResponse,
} from '@/api/types'

export const user: UserDto = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'seed@taldro.test',
  display_name: 'Seed Owner',
  created_at: '2026-01-01T00:00:00Z',
  // On every real response (`api/src/auth/dto.rs`), so it is on the fixture: a test that asserts
  // "no banner" against a body that omitted the field would be asserting the absence rule rather
  // than the verified one.
  email_verified_at: '2026-01-01T00:00:00Z',
}

/** The same account before the link in the mail has been opened. */
export function unverified(over: Partial<UserDto> = {}): UserDto {
  return { ...user, email_verified_at: null, ...over }
}

export const inventory: InventorySummary = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 3,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-02T00:00:00Z',
  // Spelled out rather than left absent, so the settings screen has values to render and the
  // create screen has a numbering to describe. All three are the API's own defaults except the
  // counter, which is past 000-000 precisely so a test cannot pass on a formatter that only
  // ever prints zeros.
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
}

export function envelope(code: string, message: string, details: unknown = null): ErrorBody {
  return { error: { code, message, details, request_id: 'req-test' } } as ErrorBody
}

// --- task 03 ---

export const invitePreview: InvitePreview = { inventory_name: 'Garage', role: 'editor' }
export const INVITE_CODE = 'kx7f2p9q'

// --- task 05 ---

export function item(n: number, over: Partial<ItemDto> = {}): ItemDto {
  const id = `33333333-3333-7333-8333-${String(n).padStart(12, '0')}`
  return {
    id,
    inventory_id: inventory.id,
    name: `Item ${n}`,
    description: '',
    quantity: 1,
    tags: [],
    properties: {},
    child_count: 0,
    parent_id: null,
    image: null,
    // Unnumbered by default: the badge and the tile line both have to disappear for an item
    // without a number, and a fixture that always carried one would make that impossible to
    // assert. A test that wants a number passes `{ number: '000-042' }`.
    number: null,
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-01-01T00:00:00Z',
    ...over,
  }
}

/** The API's keyset: ascending by id, `next_cursor` is the last id of the page. */
export function page(all: ItemDto[], cursor: string | null, limit: number): ItemsPage {
  const from = cursor === null ? 0 : all.findIndex((i) => i.id === cursor) + 1
  const slice = all.slice(from, from + limit)
  const last = slice.at(-1)
  const more = from + limit < all.length
  return { items: slice, next_cursor: more && last !== undefined ? last.id : null }
}

// --- task 06 ---

/**
 * What `GET /items/{id}` answers: an `ItemDto` plus the ancestor path, which is the only field
 * the detail adds. Typed rather than hand-shaped, so a regenerated `schema.d.ts` that renames a
 * field fails here rather than silently keeping a test green against a body the API stopped
 * sending.
 */
export function detail(n: number, over: Partial<ItemDetail> = {}): ItemDetail {
  return { ...item(n), path: [], ...over }
}

// --- task 09 ---

export function member(n: number, role: Role): MemberDto {
  return {
    user_id: `55555555-5555-7555-8555-${String(n).padStart(12, '0')}`,
    email: `person${n}@taldro.test`,
    display_name: `Person ${n}`,
    role,
    joined_at: '2026-01-05T00:00:00Z',
  }
}

export function invite(n: number, over: Partial<InviteDto> = {}): InviteDto {
  return {
    id: `66666666-6666-7666-8666-${String(n).padStart(12, '0')}`,
    code: `code${n}`,
    role: 'editor',
    uses: 0,
    max_uses: 1,
    expires_at: '2026-12-31T00:00:00Z',
    created_at: '2026-01-05T00:00:00Z',
    ...over,
  }
}

// --- task 10 ---

export function token(n: number, over: Partial<TokenDto> = {}): TokenDto {
  return {
    id: `77777777-7777-7777-8777-${String(n).padStart(12, '0')}`,
    name: `Device ${n}`,
    created_at: '2026-01-01T00:00:00Z',
    last_used_at: '2026-02-01T09:00:00Z',
    current: false,
    // The API's own defaults, spelled out: a login is a `session`, it never expires, and it is
    // not read-only. A test that wants an API token passes all three.
    kind: 'session',
    expires_at: null,
    read_only: false,
    ...over,
  }
}

// --- task 07 ---

/**
 * What `api/src/items/model.rs` puts on an item that has a photo: one path, a `?v=<unix nanos>`
 * cache-buster, and `&size=thumb` appended for the 256x256 thumbnail. Typed against the
 * generated `ImageInfo`, so a regenerated schema that renames a field fails here.
 */
export function imageInfo(itemId = '33333333-3333-7333-8333-000000000000'): ImageInfo {
  const url = `/api/v1/inventories/${inventory.id}/items/${itemId}/image?v=1767225600000000000`
  return {
    url,
    thumb_url: `${url}&size=thumb`,
    mime: 'image/jpeg',
    size: 41234,
    width: 2048,
    height: 1536,
    updated_at: '2026-01-01T00:00:00Z',
  }
}

// --- task 08 ---

/**
 * One row of `GET /trash`: the root of a trashed subtree, and how many descendants went with it.
 *
 * `contains` and `child_count` count different things and legitimately disagree (API spec
 * section 9): `child_count` counts LIVE children, so it is 0 for a container whose whole subtree
 * was trashed with it, while `contains` counts the descendants that share its `deletion_id`.
 * The default `deleted_at` is what makes it a trash row at all.
 */
export function trashEntry(n: number, contains: number, over: Partial<ItemDto> = {}): TrashEntry {
  return {
    item: item(n, { deleted_at: '2026-02-01T10:00:00Z', ...over }),
    contains,
  }
}

// --- task 11 ---

/**
 * The tag the lookup handlers answer for, and the item that carries it. A tag is whatever
 * somebody wrote on a label, not a uuid -- which is the whole reason the lookup path has to
 * survive percent-encoding.
 */
export const LOOKUP_TAG = 'shelf-b-3'

/** One row of `GET /lookup/{tag}`: which inventory, and the item in it holding the tag. */
export function lookupMatch(n: number, over: Partial<ItemDto> = {}): LookupMatch {
  return { inventory, item: item(n, { tags: [LOOKUP_TAG], ...over }) }
}

/**
 * The whole cross-inventory answer. Typed rather than hand-shaped: an empty `matches` is a 200
 * and means "no match", and the screen branches on that rather than on an error, so the shape
 * is the thing a regenerated schema must keep.
 */
export function lookupResponse(matches: LookupMatch[]): LookupResponse {
  return { matches }
}

// --- auth, email and tokens ---

/**
 * The server's public settings. Mail is ON by default, because that is what local compose and CI
 * run (Mailpit) and therefore the configuration the suite should exercise by default. A test
 * about a server with no mail says so explicitly -- `serverInfo({ email: false })` -- which is
 * also the only way to read that test and know what it is about.
 */
export function serverInfo(over: Partial<ServerInfo> = {}): ServerInfo {
  return {
    version: '0.0.0-test',
    registration: 'open',
    email: true,
    // No provider: the default server this suite exercises has AI off, which is the mode every
    // screen must still render. A test about a server with AI says so -- `serverInfo({ ai: ... })`.
    ai: {
      drafts: false,
      find: false,
      ask: false,
      smart_search: false,
      generic: false,
      actions: false,
    },
    // Not a demo: every real server sends the key, and null is what prod sends (spec D12).
    demo: null,
    ...over,
  }
}

// --- the demo (spec D13) ---

/** A demo instance: 30-minute guests with a taste of 3 AI actions, unless a test says otherwise. */
export function demoServer(over: Partial<DemoInfo> = {}): ServerInfo {
  return serverInfo({
    registration: 'invite',
    email: false,
    demo: { guest_minutes: 30, ai_actions: 3, ...over },
  })
}

/** A demo guest whose account, inventory and session end at `expiresAt`. */
export function guest(expiresAt: string, over: Partial<UserDto> = {}): UserDto {
  return {
    ...user,
    email: 'guest-0199@demo.invalid',
    display_name: 'Demo guest',
    demo_expires_at: expiresAt,
    ...over,
  }
}

/** `POST /demo/session` as the browser sees it: the proxy has already lifted `token` out. */
export function demoSession(
  expiresAt = '2026-10-13T10:30:00Z',
  over: Partial<Omit<DemoSessionResponse, 'token'>> = {},
): Omit<DemoSessionResponse, 'token'> {
  return {
    user: guest(expiresAt),
    inventory: {
      ...inventory,
      id: '0199dead-0000-7000-8000-000000000001',
      name: 'Home',
      item_count: 38,
    },
    expires_at: expiresAt,
    ...over,
  }
}

/**
 * The one response that carries a token secret. The value is obviously not a real token: a
 * fixture that looked like one is a fixture somebody eventually pastes somewhere.
 */
export function createdToken(over: Partial<CreatedTokenDto> = {}): CreatedTokenDto {
  return {
    id: '77777777-7777-7777-8777-000000000009',
    name: 'Backup script',
    kind: 'api',
    created_at: '2026-03-01T00:00:00Z',
    expires_at: null,
    read_only: false,
    token: 'tal_EXAMPLE_ONLY_not_a_real_token',
    ...over,
  }
}

// --- AI slice 1 ---

/**
 * The same server with a provider configured. `ask` is false in this release, always.
 *
 * Built on `serverInfo()` rather than replacing it: that factory is what every mail and
 * registration test already passes overrides to, and it already defaults `ai` to all-false --
 * so a server with no provider stays the shape this suite exercises by default, and the
 * "nothing about AI is visible" rule is what the whole suite asserts rather than one test.
 */
export function serverWithAi(over: Partial<AiInfo> = {}): ServerInfo {
  return serverInfo({
    // `find` is `drafts` on the API today -- both are "a provider is configured" -- so a server
    // WITH a provider has the find. A test about a server that gates them apart says so:
    // `serverWithAi({ find: false })`.
    ai: {
      drafts: true,
      find: true,
      ask: false,
      smart_search: false,
      generic: false,
      actions: false,
      ...over,
    },
  })
}

/**
 * What the fake provider drafts, normalised by the API's own rules: five properties at most,
 * three tags at most, lower-case keys, and a serial only because it is printed on the tool in
 * the photograph.
 */
export const aiDraft: AiDraft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  properties: { brand: 'Bosch', colour: 'blue', material: 'plastic', model: 'GSB 18', size: '18V' },
  tags: ['tool', 'power', 'cordless'],
  serial: 'SN-4711',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'fake-vision',
  generic: false,
}

/** `all` with no counter is the self-hosted default; a test that wants a counter passes one. */
export const CONSENTED_AT = '2026-10-01T09:00:00Z'

/** An account that has allowed AI (`ai_consent_at` set): every AI test but the consent ones. */
export function myAi(over: Partial<MyAi> = {}): MyAi {
  return { access: 'all', taste_remaining: null, ai_consent_at: CONSENTED_AT, ...over }
}

// --- AI slice 2 ---

export const DRILL_ID = '33333333-3333-7333-8333-333333333333'
export const THREAD_ID = '44444444-4444-7444-8444-444444444444'

/** One word hit and one meaning hit, which is the only shape the section has to tell apart. */
export function searchResults(hits: SearchHit[] | null = null): SearchResults {
  if (hits !== null) return { hits }
  return {
    hits: [
      {
        ...item(1, { id: DRILL_ID, name: 'Cordless drill' }),
        path: [],
        score: 0.9,
        matched: 'word',
      },
      {
        ...item(2, { id: '55555555-5555-7555-8555-555555555555', name: 'Masonry bit set' }),
        path: [{ id: 'g', name: 'Garage' }],
        score: 0.5,
        matched: 'meaning',
      },
    ] as SearchHit[],
  }
}

export function askAnswer(over: Partial<AskAnswer> = {}): AskAnswer {
  return {
    thread_id: THREAD_ID,
    answer: 'The cordless drill is in the Garage, on the second shelf.',
    items: [{ id: DRILL_ID, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
    ...over,
  }
}

export function threadSummary(over: Partial<ThreadSummary> = {}): ThreadSummary {
  return {
    id: THREAD_ID,
    title: 'where is the drill?',
    message_count: 2,
    created_at: '2026-09-18T09:00:00Z',
    updated_at: '2026-09-18T09:00:05Z',
    ...over,
  }
}

/**
 * A conversation read back. Its assistant turn carries `items` -- the same shape a fresh answer
 * carries -- because the API hydrates the stored ids at read time. See `src/ai/turns.ts`.
 */
export function thread(over: Partial<Thread> = {}): Thread {
  return {
    id: THREAD_ID,
    title: 'where is the drill?',
    created_at: '2026-09-18T09:00:00Z',
    updated_at: '2026-09-18T09:00:05Z',
    messages: [
      {
        id: 'm1',
        role: 'user',
        body: 'where is the drill?',
        items: [],
        created_at: '2026-09-18T09:00:00Z',
      },
      {
        id: 'm2',
        role: 'assistant',
        body: 'The cordless drill is in the Garage, on the second shelf.',
        items: [{ id: DRILL_ID, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
        created_at: '2026-09-18T09:00:05Z',
      },
    ],
    ...over,
  }
}

// --- Plans and capacity (#186) ---

export const KEY_ID = '01K6M3F0RS5T7V9XZB2D4G6H8J'
export const HOME_KEY_ID = '01K6M3F0RS5T7V9XZB2D4G6H9K'

/**
 * A plan key's SHAPE and nothing more: the payload decodes to `{"jti":"web-test"}` and the
 * "signature" is words. A fixture that looked like a real key is a fixture somebody eventually
 * pastes somewhere -- the same reason `createdToken` says EXAMPLE_ONLY.
 */
export const PLAN_KEY = 'taldro-plan-v1.eyJqdGkiOiJ3ZWItdGVzdCJ9.bm90LWEtcmVhbC1zaWduYXR1cmU'

/**
 * An instant `days` from today at 12:00 UTC. Noon, so `formatDate` prints the same day in every
 * zone from UTC-11 to UTC+11; relative, so a component test never hard-codes a date that turns
 * into "14 Nov 2026" the year after it was written.
 */
export function soon(days: number): string {
  const d = new Date(Date.now() + days * 86_400_000)
  d.setUTCHours(12, 0, 0, 0)
  return d.toISOString()
}

/** Free, nothing held, on a server that redeems keys: the default every screen starts from. */
export function freePlan(over: Partial<PlanDto> = {}): PlanDto {
  return {
    plan: 'free',
    source: 'none',
    status: 'none',
    licensee: null,
    starts_at: null,
    expires_at: null,
    grace_until: null,
    key_id: null,
    redeemable: true,
    seats: null,
    items: { limit: 2000, used: 1204, read_only: false },
    ai: null,
    held: [],
    ...over,
  }
}

export function heldPlan(over: Partial<HeldPlanDto> = {}): HeldPlanDto {
  return {
    key_id: KEY_ID,
    plan: 'teams',
    licensee: 'Acme GmbH',
    status: 'active',
    expires_at: soon(355),
    ...over,
  }
}

/** The spec's own example: 2 400 this month, 300 carried over, 1 741 left. */
export function planAi(over: Partial<PlanAiDto> = {}): PlanAiDto {
  return {
    pooled: true,
    per_seat: 300,
    period: 'month',
    period_start: soon(-10),
    period_end: soon(20),
    resets_at: soon(20),
    granted: 2400,
    rolled_over: 300,
    remaining: 1741,
    ...over,
  }
}

/** The spec's `GET /me/plan` example, a Teams key redeemed by this account. */
export function teamsPlan(over: Partial<PlanDto> = {}): PlanDto {
  return {
    plan: 'teams',
    source: 'account',
    status: 'active',
    licensee: 'Acme GmbH',
    starts_at: soon(-10),
    expires_at: soon(355),
    grace_until: soon(369),
    key_id: KEY_ID,
    redeemable: true,
    seats: { of: 8, used: 6, counts: 'members' },
    items: { limit: 20000, used: 18432, read_only: false },
    ai: planAi(),
    held: [heldPlan()],
    ...over,
  }
}

/** `GET /me/ai`'s `allowance`, the same numbers as `planAi`. */
export function allowance(over: Partial<AllowanceDto> = {}): AllowanceDto {
  return {
    remaining: 1741,
    granted: 2400,
    rolled_over: 300,
    pooled: true,
    period_start: soon(-10),
    period_end: soon(20),
    resets_at: soon(20),
    ...over,
  }
}

// --- find by photo (#342) ---

/**
 * One candidate: a whole `ItemDto` plus the two things the answer adds to it. `n` keeps the ids
 * apart so a list of them renders distinct rows; the default `path` is empty and the default
 * score is a plausible cosine, because nothing on the screen may render either.
 */
export function findCandidate(over: Partial<FindCandidate> = {}, n = 1): FindCandidate {
  return { ...item(n), path: [], score: 0.9, ...over }
}

/**
 * What `POST /inventories/{inv}/ai/find` answers. `draft` takes a PARTIAL draft, because the
 * only field the surface reads out of it is the name and a test about "nothing matches" should
 * say what it looked for and nothing else.
 */
export function findAnswer(
  over: Partial<Omit<FindAnswer, 'draft'>> & { draft?: Partial<AiDraft> } = {},
): FindAnswer {
  const { draft, ...rest } = over
  return {
    draft: { ...aiDraft, ...draft },
    candidates: [],
    sure: false,
    matched: 'meaning',
    ...rest,
  }
}

/** The owner's cable box, on a shelf in the garage (#374). */
export function placementBox(over: Partial<PlacementBox> = {}): PlacementBox {
  return {
    id: '33333333-3333-7333-8333-000000000077',
    name: 'Video cables',
    number: '000-012',
    path: [{ id: '33333333-3333-7333-8333-000000000076', name: 'Garage' }],
    ...over,
  }
}

/** "7 of the 8 things most like this are in it", unless the test says otherwise. */
export function placementAnswer(over: Partial<Placement> = {}): PlacementAnswer {
  return { suggestion: { rule: 'likes', place: placementBox(), likes: 7, of: 8, ...over } }
}

/**
 * A drill in the garage that a new item may duplicate (#378). Add is offered for the signals the
 * API offers it for -- name, meaning, barcode -- unless the test says otherwise.
 */
export function dupMatch(
  signal: DuplicateSignal,
  over: Partial<DuplicateMatch> = {},
): DuplicateMatch {
  return {
    ...item(42, { name: 'Bohrmaschine', quantity: 1 }),
    path: [
      { id: '33333333-3333-7333-8333-000000000076', name: 'Garage' },
      { id: '33333333-3333-7333-8333-000000000077', name: 'Regal A' },
    ],
    signal,
    add_offer: signal !== 'tag' && signal !== 'serial',
    ...over,
  }
}

export const roll62: Media = { width_mm: 62, length_mm: null, kind: 'continuous' }

export function printer(over: Partial<Printer> = {}): Printer {
  return {
    id: '44444444-4444-7444-8444-000000000001',
    agent_id: '55555555-5555-7555-8555-000000000001',
    queue: 'QL700',
    name: 'Werkstatt',
    is_default: true,
    content: 'qr_and_number',
    show_name: true,
    media: roll62,
    media_source: 'printer',
    manual_media: null,
    online: true,
    fits: true,
    waiting: 0,
    ...over,
  }
}

export function printersView(
  printers: Printer[] = [],
  agents: PrintersView['agents'] = [],
): PrintersView {
  return { printers, agents, setup_url: null }
}

export function printJob(over: Partial<PrintJob> = {}): PrintJob {
  return {
    id: '66666666-6666-7666-8666-000000000001',
    printer_id: printer().id,
    printer_name: 'Werkstatt',
    item_id: null,
    item_name: null,
    state: 'waiting',
    reason: null,
    created_at: '2026-09-28T10:00:00Z',
    sent_at: null,
    finished_at: null,
    ...over,
  }
}

// --- Receipt intake (#377) ---

/** What `ai.receipt_inputs` publishes since the calibration: no photos, PDFs and text. */
export const RECEIPT_INPUTS: ReceiptInputs = { photo: 'off', pdf: true, text: true, max_lines: 40 }

/** A server that reads receipts. `inputs` overrides what it reads. */
export function serverWithReceipts(inputs: Partial<ReceiptInputs> = {}): ServerInfo {
  return serverWithAi({ receipts: true, receipt_inputs: { ...RECEIPT_INPUTS, ...inputs } })
}

export const RECEIPT_ID = '88888888-8888-7888-8888-000000000001'

export function receiptLine(over: Partial<ReceiptLine> = {}): ReceiptLine {
  return {
    name: 'Akkuschrauber',
    kind: 'item',
    quantity: 1,
    line_total_minor: 8999,
    unit_price_minor: 8999,
    properties: {},
    offered: true,
    ticked: true,
    target: false,
    attach_default: false,
    duplicate: null,
    warranty: null,
    ...over,
  }
}

/**
 * A German receipt: two items (the drill already in the garage, so it attaches by default), a
 * consumable offered but not ticked, and food and a deposit that are not offered at all. The
 * lines add up to 158,47 and the total says 158,47.
 */
export function receiptAnswer(over: Partial<ReceiptAnswer> = {}): ReceiptAnswer {
  return {
    document: 'receipt',
    shop: 'Baumarkt Süd',
    purchased_on: '2026-09-30',
    currency: 'EUR',
    total_minor: 15847,
    totals_agree: true,
    more: false,
    actions: 1,
    model: 'fake-receipt',
    generic: false,
    lines: [
      receiptLine({
        name: 'Akkuschrauber',
        warranty: { until: '2029-09-30', source: 'document' },
      }),
      receiptLine({
        name: 'Bohrmaschine',
        quantity: 2,
        line_total_minor: 13000,
        unit_price_minor: 6500,
        attach_default: true,
        duplicate: dupMatch('name'),
        warranty: { until: '2028-09-30', source: 'default' },
      }),
      receiptLine({
        name: 'Schrauben 4x40',
        kind: 'consumable',
        line_total_minor: 499,
        unit_price_minor: 499,
        ticked: false,
      }),
      receiptLine({
        name: 'Brezel',
        kind: 'food',
        line_total_minor: 99,
        unit_price_minor: 99,
        offered: false,
        ticked: false,
      }),
      receiptLine({
        name: 'Pfand',
        kind: 'deposit',
        line_total_minor: -6750,
        unit_price_minor: -6750,
        offered: false,
        ticked: false,
      }),
    ],
    ...over,
  }
}

export function receipt(over: Partial<Receipt> = {}): Receipt {
  return {
    id: RECEIPT_ID,
    document_kind: 'text',
    mime: 'text/plain',
    size: 120,
    shop: 'Baumarkt Süd',
    purchased_on: '2026-09-30',
    currency: 'EUR',
    total_minor: 15847,
    created_at: '2026-10-01T00:00:00Z',
    document_url: `/api/v1/inventories/${inventory.id}/receipts/${RECEIPT_ID}/document`,
    ...over,
  }
}

export function purchase(over: Partial<Purchase> = {}): Purchase {
  return {
    price_minor: 8999,
    currency: 'EUR',
    purchased_on: '2026-09-30',
    shop: 'Baumarkt Süd',
    warranty_until: '2028-09-30',
    warranty_source: 'default',
    receipt_id: null,
    receipt_url: null,
    ...over,
  }
}

// --- ask actions (#460) ---

export const PROPOSAL_ID = '55555555-5555-7555-8555-555555555555'
export const CHANGE_ID = '66666666-6666-7666-8666-666666666666'
export const ATTIC_ID = '77777777-7777-7777-8777-777777777777'

/** An item as a proposal names it: id, name, and its path, root first. */
export function askItem(id: string, name: string, ...path: string[]): AskItem {
  return { id, name, path: path.map((p, i) => ({ id: `${id.slice(0, 8)}-p${i}`, name: p })) }
}

export const drill = askItem(DRILL_ID, 'Cordless drill', 'Garage', 'Shelf A')
export const attic = askItem(ATTIC_ID, 'Attic')

/** One op, a plain move of the drill to the attic unless told otherwise. */
export function opView(over: Partial<OpView> = {}): OpView {
  return {
    index: 0,
    op: 'move',
    items: [drill],
    choices: [],
    to: attic,
    to_top: false,
    to_choices: [],
    value: '',
    amount: null,
    now_quantity: null,
    contents: [],
    contents_count: 0,
    blocked: null,
    blocked_by: null,
    yields_from: null,
    ...over,
  }
}

export function proposalView(over: Partial<ProposalView> = {}): ProposalView {
  return {
    id: PROPOSAL_ID,
    state: 'proposed',
    expires_at: '2099-01-01T00:30:00Z',
    ops: [opView()],
    change: null,
    ...over,
  }
}
