import type {
  AiDraft,
  AiInfo,
  AskAnswer,
  CreatedTokenDto,
  ErrorBody,
  ImageInfo,
  InventorySummary,
  InviteDto,
  InvitePreview,
  ItemDetail,
  ItemDto,
  ItemsPage,
  LookupMatch,
  LookupResponse,
  MemberDto,
  MyAi,
  SearchHit,
  SearchResults,
  Role,
  ServerInfo,
  Thread,
  ThreadSummary,
  TokenDto,
  TrashEntry,
  UserDto,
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
    ai: { drafts: false, ask: false, smart_search: false, generic: false },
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
    ai: { drafts: true, ask: false, smart_search: false, generic: false, ...over },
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
export function myAi(over: Partial<MyAi> = {}): MyAi {
  return { access: 'all', taste_remaining: null, ...over }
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
