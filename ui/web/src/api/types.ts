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
