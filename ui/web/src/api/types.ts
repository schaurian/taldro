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
export type PlacementRequest = S['PlacementRequest']
export type PlacementAnswer = S['PlacementAnswer']
export type Placement = S['Placement']
export type PlacementBox = S['PlacementBox']
export type PlacementRule = S['PlacementRule']
/** Duplicate detection (#378): free and local, no provider, no AI action. */
export type DuplicateProbe = S['DuplicateProbe']
export type DuplicateRequest = S['DuplicateRequest']
export type DuplicateAnswer = S['DuplicateAnswer']
/** An `ItemDto` plus `path`, `signal` and `add_offer`. No score: nothing ranks two answers. */
export type DuplicateMatch = S['DuplicateMatch']
/** Strongest first: `tag`, `serial`, `barcode`, `name`, `meaning`. */
export type DuplicateSignal = S['DuplicateSignal']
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
/** `GET /server`'s `demo`: null off demo (spec D12). */
export type DemoInfo = S['DemoInfo']
export type DemoLang = S['DemoLang']
export type DemoSessionResponse = S['DemoSessionResponse']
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

// --- ask actions (#460): a proposal under an answer, drawn from database fields ---
export type ProposalView = S['ProposalView']
export type OpView = S['OpView']
export type ChangeView = S['ChangeView']
export type LeftItem = S['LeftItem']
export type ConfirmRequest = S['ConfirmRequest']
export type Pick = S['Pick']
export type UndoResult = S['UndoResult']
export type ProposalState = S['ProposalState']
export type Blocked = S['Blocked']
export type UndoLeft = S['UndoLeft']
export type OpKind = S['OpKind']

// --- find by photo (#342) ---

/**
 * What a photograph came back as: the draft the provider made of it, the items of this
 * inventory it could be, and whether one of them is worth naming.
 */
export type FindAnswer = S['FindAnswer']
/**
 * An `ItemDto` plus `path` and `score` -- the same flattening `SearchHit` uses, so the result
 * list is the item row both clients already draw. `score` ranks within ONE answer and is
 * meaningless between two, so nothing renders it.
 */
export type FindCandidate = S['FindCandidate']
/** Which half found the candidates: only `meaning` can ever be `sure`. */
export type FindMatch = S['FindMatch']
export type FindRequest = S['FindRequest']

// --- Plans and capacity (#186) ---

/**
 * `free` is not a key: it is what an account has without one, and what a lapsed or not-yet-valid
 * key grants -- which is why a Free `PlanDto` can carry a licensee.
 */
export type PlanName = S['PlanName']
/** `instance` (the operator's `TALDRO_PLAN_KEY`), `account` (a key redeemed here), `none`. */
export type PlanSource = S['PlanSource']
/** `grace` changes nothing; `lapsed` and `not_yet_valid` are Free. `none` without a key. */
export type PlanStatus = S['PlanStatus']
/** `members` (Teams, Enterprise) or `ai_users` (Home): what one seat is on this plan. */
export type SeatCount = S['SeatCount']
export type BillingPeriod = S['BillingPeriod']
export type SeatsDto = S['SeatsDto']
export type ItemsDto = S['ItemsDto']
export type PlanAiDto = S['PlanAiDto']
export type HeldPlanDto = S['HeldPlanDto']
/** `GET /me/plan`. Never the key itself: `key_id` names it. */
export type PlanDto = S['PlanDto']
export type RedeemRequest = S['RedeemRequest']
export type PlansInfo = S['PlansInfo']
export type PlanMode = S['PlanMode']
/** `GET /me/ai`'s plan allowance. `remaining: null` is "not counted", never "none left". */
export type AllowanceDto = S['AllowanceDto']
export type AiSeatDto = S['AiSeatDto']

/** Label printers (#420). */
export type Media = S['Media']
export type MediaKind = S['MediaKind']
export type MediaSource = S['MediaSource']
export type LabelContent = S['LabelContent']
export type JobState = S['JobState']
export type Printer = S['Printer']
export type PrinterAgent = S['PrinterAgent']
export type AgentQueue = S['AgentQueue']
export type PrintersView = S['PrintersView']
export type Pairing = S['Pairing']
export type PrinterPatch = S['PrinterPatch']
export type PrintJob = S['PrintJob']
export type PrintJobs = S['PrintJobs']
export type PrintRequest = S['PrintRequest']
export type PrintQueued = S['PrintQueued']

// --- Receipt intake (#377) ---

/** One flat object `{kind, base64?, mime?, text?}`: the Kotlin generator cannot draw a oneOf. */
export type ReceiptSource = S['ReceiptSource']
export type ReceiptRequest = S['ReceiptRequest']
/** What one read came back as. Nothing is written on the server but the `ai_usage` row. */
export type ReceiptAnswer = S['ReceiptAnswer']
export type ReceiptLine = S['ReceiptLine']
export type ReceiptDocument = S['ReceiptDocument']
export type LineKind = S['LineKind']
/** Which inputs this server reads: a client offers exactly these. */
export type ReceiptInputs = S['ReceiptInputs']
export type ReceiptPhotoMode = S['ReceiptPhotoMode']
export type Receipt = S['Receipt']
export type ReceiptCreate = S['ReceiptCreate']
/** On `ItemDto`. `receipt_url` is there for every reader; only editors and owners open it. */
export type Purchase = S['Purchase']
/** The whole purchase: an object replaces the row, `null` in a PATCH deletes it. */
export type PurchaseWrite = S['PurchaseWrite']
export type Warranty = S['Warranty']
export type WarrantySource = S['WarrantySource']
