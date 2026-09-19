import type { components, operations } from './schema'

type S = components['schemas']

export type Role = S['Role'] // 'viewer' | 'editor' | 'owner'
export type UserDto = S['UserDto']
export type TokenDto = S['TokenDto']
export type InventorySummary = S['InventorySummary']
export type MemberDto = S['MemberDto']
export type InviteDto = S['InviteDto']
export type InvitePreview = S['InvitePreview']
export type ItemDto = S['ItemDto']
export type ItemDetail = S['ItemDetail']
export type ItemsPage = S['ItemsPage']
export type PathEntry = S['PathEntry']
export type TrashEntry = S['TrashEntry']
export type LookupMatch = S['LookupMatch']
export type GeneratedTag = S['GeneratedTag']
export type LookupResponse = S['LookupResponse']
export type ImageInfo = S['ImageInfo']
export type ImageWrite = S['ImageWrite']
export type CreateItem = S['CreateItem']
export type UpdateItem = S['UpdateItem']
export type InventoryWrite = S['InventoryWrite']
export type InviteWrite = S['InviteWrite']
export type RoleWrite = S['RoleWrite']
export type ErrorBody = S['ErrorBody']
export type ErrorDetail = S['ErrorDetail']
export type FieldErrorDto = S['FieldError']
export type AuthResponse = S['AuthResponse']
export type RegisterResponse = S['RegisterResponse']

/** What a client is allowed to know before it has an account: `GET /api/v1/server`. */
export type ServerInfo = S['ServerInfo']
export type Registration = S['Registration'] // 'open' | 'invite'
export type TokenKind = S['TokenKind'] // 'session' | 'api'
/** The only response that ever carries a token secret. It is never stored anywhere. */
export type CreatedTokenDto = S['CreatedTokenDto']

// --- AI slice 1: draft an item from its photo ---
export type AiInfo = S['AiInfo']
/** `all`: everyone here may use AI. `taste`: each confirmed account has a lifetime allowance. */
export type AiAccess = S['AiAccess']
export type AiDraft = S['AiDraft']
export type MyAi = S['MyAi']
export type DraftRequest = S['DraftRequest']

/** The three auth responses minus the `token` the proxy strips. */
export type AuthResponseNoToken = Omit<AuthResponse, 'token'>
export type RegisterResponseNoToken = Omit<RegisterResponse, 'token'>

/** `list_items` query, exactly as the document declares it. */
export type ListItemsQuery = NonNullable<operations['list_items']['parameters']['query']>

// --- AI slice 2: ask taldro, and the search by meaning under it ---

/**
 * `word` when the term occurs in the text; `meaning` when only the embedding brought it. An item
 * found both ways is `word`, because that is the stronger statement to a reader.
 */
export type SearchMatch = S['SearchMatch']
/**
 * An `ItemDto` plus `path`, `score` and `matched`. `score` ranks within ONE answer and is
 * meaningless between two, so nothing renders it.
 */
export type SearchHit = S['SearchHit']
export type SearchResults = S['SearchResults']
export type AskRequest = S['AskRequest']
/** An item an answer rests on: always an item of this inventory the caller may read. */
export type AskItem = S['AskItem']
export type AskAnswer = S['AskAnswer']
export type ThreadSummary = S['ThreadSummary']
/**
 * A turn read back from the server. It carries `items: AskItem[]` -- the SAME shape a fresh
 * answer carries, hydrated under the caller's membership at read time -- so a reopened
 * conversation draws the same links a new one does. See `ai/turns.ts`.
 */
export type ThreadMessage = S['ThreadMessage']
export type Thread = S['Thread']
export type Threads = S['Threads']
