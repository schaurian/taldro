import type {
  ErrorBody,
  ImageInfo,
  InventorySummary,
  InviteDto,
  InvitePreview,
  ItemDetail,
  ItemDto,
  ItemsPage,
  MemberDto,
  Role,
  TokenDto,
  UserDto,
} from '@/api/types'

export const user: UserDto = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'seed@taldro.test',
  display_name: 'Seed Owner',
  created_at: '2026-01-01T00:00:00Z',
}

export const inventory: InventorySummary = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 3,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-02T00:00:00Z',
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
