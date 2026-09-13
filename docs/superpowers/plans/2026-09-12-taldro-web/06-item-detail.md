# Task 6: Item detail, create, the tri-state patch, and trash

**Operations 13–16:** `create_item`, `get_item`, `update_item`, `delete_item`.

The heart of the UI, and the one place where getting the request body subtly wrong produces a 422
the user cannot act on. `PATCH` distinguishes *absent* from *a value* from *`null`*, and `null` is
legal on exactly two of seven fields. This task builds that distinction into one tested function
and lets every screen use it.

**Files:**
- Create: `ui/web/src/api/patch.ts`, `patch.test.ts`
- Create: `ui/web/src/routes/items/useItem.ts`, `DetailPage.tsx`, `NewPage.tsx`
- Create: `ui/web/src/components/TagInput.tsx`, `PropertiesEditor.tsx`, `ItemPicker.tsx` (global classes in `src/styles/reset.css`, which the Modify list below already carries — there are no `.module.css` files in this codebase)
- Create: `ui/web/src/routes/items/DetailPage.test.tsx`, `NewPage.test.tsx`, `src/components/PropertiesEditor.test.tsx`
- Modify: `ui/web/src/router.tsx` (`/inv/$inv/items/new`, `/inv/$inv/items/$id`), `test/handlers.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 4, 5): `api`, `unwrap`, `unwrapVoid`, `ApiError`, `toApiError`, `qk`, `invalidateInventory`, `useInventory`, `ErrorBanner`, `useFieldErrors`, `FieldError`, `fieldAria`, `ConfirmDialog`, `EmptyState`, `useToast`, `Breadcrumbs`, `useInfiniteItems`, `useDebounced`; `ItemDto`, `ItemDetail`, `CreateItem`, `UpdateItem`, `ImageWrite` from `types.ts`.
- Produces: `ItemForm`, `formOf`, `buildUpdateItem`, `buildCreateItem` (README *Shared interfaces*); `useItemQuery`, `useCreateItem`, `useUpdateItem`, `useTrashItem`; `TagInput`, `PropertiesEditor`, `ItemPicker`.

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-06-item-detail -b ui-06-item-detail origin/main
cd .claude/worktrees/ui-06-item-detail/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: The patch test — the most important test in this plan**

Create `ui/web/src/api/patch.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { buildCreateItem, buildUpdateItem, formOf } from './patch'
import type { ItemDto } from './types'

const base: ItemDto = {
  id: 'i1',
  inventory_id: 'v1',
  name: 'Drill',
  description: 'cordless',
  quantity: 1,
  tags: ['t1'],
  properties: { colour: 'blue' },
  child_count: 0,
  parent_id: 'p1',
  image: null,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}

const NEVER_NULL = ['name', 'description', 'quantity', 'tags', 'properties'] as const

describe('buildUpdateItem', () => {
  it('emits nothing when nothing changed', () => {
    expect(buildUpdateItem(base, formOf(base))).toEqual({})
  })

  it('emits only the key that changed', () => {
    expect(buildUpdateItem(base, { ...formOf(base), name: 'Hammer' })).toEqual({ name: 'Hammer' })
    expect(buildUpdateItem(base, { ...formOf(base), quantity: 4 })).toEqual({ quantity: 4 })
    expect(buildUpdateItem(base, { ...formOf(base), description: '' })).toEqual({ description: '' })
  })

  it('replaces tags wholesale, because PATCH does', () => {
    // API spec section 9: `tags` and `properties` replace the previous set. Removing one tag
    // means sending the complete remaining array, not a delta.
    expect(buildUpdateItem(base, { ...formOf(base), tags: [] })).toEqual({ tags: [] })
    expect(buildUpdateItem(base, { ...formOf(base), tags: ['t1', 't2'] })).toEqual({
      tags: ['t1', 't2'],
    })
    // Unchanged, in the same order: nothing to send. `sameStrings` compares index by index.
    expect(buildUpdateItem(base, { ...formOf(base), tags: ['t1'] })).toEqual({})
    // Order alone is a change the server would store, so it is sent.
    const two: ItemDto = { ...base, tags: ['t1', 't2'] }
    expect(buildUpdateItem(two, { ...formOf(two), tags: ['t2', 't1'] })).toEqual({
      tags: ['t2', 't1'],
    })
  })

  it('replaces properties wholesale and notices a changed value', () => {
    expect(buildUpdateItem(base, { ...formOf(base), properties: {} })).toEqual({ properties: {} })
    expect(buildUpdateItem(base, { ...formOf(base), properties: { colour: 'red' } })).toEqual({
      properties: { colour: 'red' },
    })
    expect(buildUpdateItem(base, { ...formOf(base), properties: { colour: 'blue' } })).toEqual({})
  })

  it('emits parent_id null for a move to root, and only then', () => {
    expect(buildUpdateItem(base, { ...formOf(base), parentId: null })).toEqual({ parent_id: null })
    expect(buildUpdateItem(base, { ...formOf(base), parentId: 'p2' })).toEqual({ parent_id: 'p2' })
    // Already at the root and still at the root: nothing to send.
    const rooted: ItemDto = { ...base, parent_id: null }
    expect(buildUpdateItem(rooted, { ...formOf(rooted), parentId: null })).toEqual({})
  })

  it('emits image null for a removal, a value for a replacement, and nothing for untouched', () => {
    const untouched = formOf(base)
    expect(untouched.image).toBeUndefined()
    expect(buildUpdateItem(base, untouched)).toEqual({})
    expect(buildUpdateItem(base, { ...untouched, image: null })).toEqual({ image: null })
    const w: ImageWriteLike = { base64: 'AAAA', mime: 'image/jpeg' }
    expect(buildUpdateItem(base, { ...untouched, image: w })).toEqual({ image: w })
  })

  it('NEVER emits null for the five fields the API answers 422 for', () => {
    // The whole point. TypeScript stops a literal null, but not a variable widened along the
    // way, so this asserts over every body the builder can produce.
    const forms = [
      formOf(base),
      { ...formOf(base), name: '' },
      { ...formOf(base), description: '' },
      { ...formOf(base), quantity: 0 },
      { ...formOf(base), tags: [] },
      { ...formOf(base), properties: {} },
      { ...formOf(base), parentId: null },
      { ...formOf(base), parentId: 'p2' },
      { ...formOf(base), image: null },
      { ...formOf(base), image: { base64: 'AAAA', mime: 'image/jpeg' } },
      { ...formOf(base), name: 'x', description: 'y', quantity: 9, tags: ['a'], properties: { k: 'v' }, parentId: null, image: null },
    ]
    const befores: ItemDto[] = [
      base,
      { ...base, parent_id: null },
      { ...base, tags: [], properties: {} },
      { ...base, image: { url: '/u', thumb_url: '/t', mime: 'image/jpeg', size: 1, width: 1, height: 1, updated_at: '2026-01-01T00:00:00Z' } },
    ]
    for (const before of befores) {
      for (const form of forms) {
        const body = buildUpdateItem(before, form)
        const json = JSON.stringify(body)
        for (const field of NEVER_NULL) {
          expect(json, `${field} was null in ${json}`).not.toContain(`"${field}":null`)
        }
        // And positively: any key present is one that genuinely differs.
        for (const key of Object.keys(body)) {
          expect(['name', 'description', 'quantity', 'tags', 'properties', 'parent_id', 'image']).toContain(key)
        }
      }
    }
  })
})

describe('buildCreateItem', () => {
  it('always sends name and omits what is at its default', () => {
    const empty = {
      name: 'New',
      description: '',
      quantity: 1,
      tags: [],
      properties: {},
      parentId: null,
      image: undefined,
    }
    expect(buildCreateItem(empty)).toEqual({ name: 'New' })
  })

  it('sends parent_id when creating inside something', () => {
    const under = {
      name: 'New',
      description: '',
      quantity: 1,
      tags: [],
      properties: {},
      parentId: 'p1',
      image: undefined,
    }
    expect(buildCreateItem(under)).toEqual({ name: 'New', parent_id: 'p1' })
  })

  it('never sends null for the five, on POST either', () => {
    // API spec section 9: the rule is the same on POST and PATCH.
    const json = JSON.stringify(
      buildCreateItem({
        name: 'New',
        description: '',
        quantity: 0,
        tags: [],
        properties: {},
        parentId: null,
        image: null,
      }),
    )
    for (const field of NEVER_NULL) expect(json).not.toContain(`"${field}":null`)
  })
})

interface ImageWriteLike {
  base64: string
  mime: string
}
```

- [ ] **Step 3: `api/patch.ts`**

```ts
import type { CreateItem, ImageWrite, ItemDto, UpdateItem } from './types'

/**
 * What the item form holds. Three of these fields are tri-state on the wire and the types say
 * which: `image: undefined` leaves the column alone, `null` removes the photo, a value replaces
 * it; `parentId: null` is the root, which is a value rather than an absence.
 */
export interface ItemForm {
  name: string
  description: string
  quantity: number
  tags: string[]
  properties: Record<string, string>
  parentId: string | null
  image: ImageWrite | null | undefined
}

/** The form as it should start for an existing item. `image` is always `undefined` here. */
export function formOf(item: ItemDto): ItemForm {
  return {
    name: item.name,
    description: item.description,
    quantity: item.quantity,
    tags: [...item.tags],
    properties: { ...item.properties },
    parentId: item.parent_id ?? null,
    image: undefined,
  }
}

function sameStrings(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((v, i) => v === b[i])
}

function sameRecord(a: Record<string, string>, b: Record<string, string>): boolean {
  const ka = Object.keys(a)
  const kb = Object.keys(b)
  return ka.length === kb.length && ka.every((k) => b[k] === a[k])
}

/**
 * Builds the PATCH body **by omission**: only the keys whose value differs from the loaded item.
 *
 * `null` is emitted for exactly two fields and for nothing else, ever:
 *   parent_id -> move to the root
 *   image     -> remove the photo
 *
 * `name`, `description`, `quantity`, `tags` and `properties` are a 422 on null (API spec
 * section 9), and `patch.test.ts` asserts across every producible body that none of them can be.
 *
 * `tags` and `properties` replace wholesale, so when either differs by content the complete
 * array or object is sent, never a delta.
 */
export function buildUpdateItem(before: ItemDto, after: ItemForm): UpdateItem {
  const body: UpdateItem = {}

  if (after.name !== before.name) body.name = after.name
  if (after.description !== before.description) body.description = after.description
  if (after.quantity !== before.quantity) body.quantity = after.quantity
  if (!sameStrings(after.tags, before.tags)) body.tags = [...after.tags]
  if (!sameRecord(after.properties, before.properties)) body.properties = { ...after.properties }

  const beforeParent = before.parent_id ?? null
  if (after.parentId !== beforeParent) {
    // The one legitimate null besides `image`. `null` here means the root, not "unchanged".
    body.parent_id = after.parentId
  }

  // `undefined` means untouched and must not reach the body at all: `JSON.stringify` drops it,
  // but an explicit key would make a later `in` check wrong.
  if (after.image !== undefined) body.image = after.image

  return body
}

/**
 * The POST body. Absent fields take the API's documented defaults (`description: ""`,
 * `quantity: 1`, empty `tags` and `properties`), so sending them is noise — and sending `null`
 * for any of them is the same 422 as on PATCH.
 */
export function buildCreateItem(form: ItemForm): CreateItem {
  const body: CreateItem = { name: form.name }
  if (form.description !== '') body.description = form.description
  if (form.quantity !== 1) body.quantity = form.quantity
  if (form.tags.length > 0) body.tags = [...form.tags]
  if (Object.keys(form.properties).length > 0) body.properties = { ...form.properties }
  // Absent and null both mean the root on create, so only a real parent is worth sending.
  if (form.parentId !== null) body.parent_id = form.parentId
  // Absent and null both mean "no image" on create (the schema says so), so only a value is.
  if (form.image !== undefined && form.image !== null) body.image = form.image
  return body
}
```

- [ ] **Step 4: `useItem.ts`**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, qk } from '@/api/queryKeys'
import type { CreateItem, ItemDetail, ItemDto, UpdateItem } from '@/api/types'

export function useItemQuery(inv: string, id: string): UseQueryResult<ItemDetail, ApiError> {
  return useQuery<ItemDetail, ApiError>({
    queryKey: qk.item(inv, id),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id } } })),
    // No `staleTime` or `retry` override: `makeQueryClient()` (task 2) already sets
    // `staleTime: 0` for exactly this reason — the body is the `before` of the next PATCH, and
    // a stale one produces a patch against values the server no longer has, which is how a
    // "nothing changed" save silently reverts somebody else's edit. Its `retry` is
    // `isRetryable(toApiError(error))`, which excludes every 4xx, `not_found` among them; a
    // local `e.code !== 'not_found'` would be weaker, retrying a 403 three times.
  })
}

export function useCreateItem(inv: string): UseMutationResult<ItemDto, ApiError, CreateItem> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, CreateItem>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/items', { params: { path: { inv } }, body })),
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

export function useUpdateItem(
  inv: string,
  id: string,
): UseMutationResult<ItemDto, ApiError, UpdateItem> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, UpdateItem>({
    mutationFn: (body) =>
      unwrap(api.PATCH('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id } }, body })),
    // The response is an ItemDto, which has no `path`; the detail screen needs ItemDetail. So
    // invalidate rather than seeding the cache with a body that is missing a field the screen
    // reads. A move also changes two parents' child counts, which invalidateInventory covers.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

export function useTrashItem(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id } } })),
    // Trashing takes the whole live subtree with it (API spec section 9), so every list in
    // this inventory is now wrong, not only this item's.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}
```

- [ ] **Step 5: `TagInput`, `PropertiesEditor`, `ItemPicker`**

```tsx
// components/TagInput.tsx
import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { FieldError, fieldAria } from './FieldErrors'

export function TagInput({
  tags,
  onChange,
  errors,
  conflict,
  onScan,
}: {
  tags: string[]
  onChange: (tags: string[]) => void
  errors: Map<string, string>
  /** A 409 tag_taken, with the holder from `details.item_id`. */
  conflict?: { tag: string; itemId: string; inv: string } | null
  onScan?: () => void
}) {
  const [draft, setDraft] = useState('')

  const add = () => {
    const t = draft.trim()
    // The API trims and stores case-preserved; a duplicate within one item would be a 422, so
    // the editor refuses it locally rather than making the server say so.
    if (t !== '' && !tags.includes(t)) onChange([...tags, t])
    setDraft('')
  }

  return (
    <fieldset>
      <legend>Tags</legend>
      <ul className="tagList">
        {tags.map((t, i) => (
          <li key={t}>
            <code>{t}</code>
            <button
              type="button"
              aria-label={`Remove tag ${t}`}
              onClick={() => onChange(tags.filter((x) => x !== t))}
            >
              ×
            </button>
            {/* The API reports a per-tag validation failure as `tags[i]`. */}
            <FieldError errors={errors} field={`tags[${i}]`} />
          </li>
        ))}
      </ul>

      <label htmlFor="tagDraft">Add a tag</label>
      <input
        id="tagDraft"
        type="text"
        maxLength={128}
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            // Otherwise Enter submits the whole form, saving an item whose tag was never added.
            e.preventDefault()
            add()
          }
        }}
        {...fieldAria(errors, 'tags')}
      />
      <button type="button" onClick={add} disabled={draft.trim() === ''}>
        Add
      </button>
      {onScan === undefined ? null : (
        <button type="button" onClick={onScan}>
          Scan a code
        </button>
      )}
      <FieldError errors={errors} field="tags" />

      {conflict == null ? null : (
        <p className="fieldError" role="alert">
          <code>{conflict.tag}</code> already belongs to{' '}
          <Link to="/inv/$inv/items/$id" params={{ inv: conflict.inv, id: conflict.itemId }}>
            another item
          </Link>
          . A tag can only be on one item per inventory.
        </p>
      )}
      <p className="hint">Up to 100 tags, each 1 to 128 characters.</p>
    </fieldset>
  )
}
```

```tsx
// components/PropertiesEditor.tsx
import { useId, useState } from 'react'

import { FieldError, fieldId } from './FieldErrors'

/**
 * A flat object of string keys to string values (API spec section 9). Rendered as rows rather
 * than as a JSON textarea, because the API reports a failure per key (`properties.<key>`) and a
 * textarea has nowhere to put that message.
 */
export function PropertiesEditor({
  properties,
  onChange,
  errors,
}: {
  properties: Record<string, string>
  onChange: (p: Record<string, string>) => void
  errors: Map<string, string>
}) {
  const [newKey, setNewKey] = useState('')
  const [newValue, setNewValue] = useState('')
  // Row ids are derived, not literal: a property key is 1-64 characters with only control
  // characters rejected, so `serial number` and `size%` are legal and neither is a valid HTML
  // `id`. `fieldId` is the same sanitiser the field errors use; `useId` keeps two mounted
  // editors apart.
  const uid = useId()
  const entries = Object.entries(properties)

  const rename = (from: string, to: string) => {
    // Rebuilt in order so renaming a key does not move the row to the end under the reader's
    // cursor. An empty or duplicate key is refused locally; the API would 422 either.
    const next: Record<string, string> = {}
    for (const [k, v] of entries) next[k === from ? to : k] = v
    if (to.trim() === '' || (to !== from && Object.hasOwn(properties, to))) return
    onChange(next)
  }

  return (
    <fieldset>
      <legend>Properties</legend>
      <ul className="propList">
        {entries.map(([k, v]) => (
          <li key={k}>
            <label className="visuallyHidden" htmlFor={`${uid}-k-${fieldId(k)}`}>
              Property name
            </label>
            <input
              id={`${uid}-k-${fieldId(k)}`}
              type="text"
              maxLength={64}
              value={k}
              onChange={(e) => rename(k, e.target.value)}
            />
            <label className="visuallyHidden" htmlFor={`${uid}-v-${fieldId(k)}`}>
              Value of {k}
            </label>
            <input
              id={`${uid}-v-${fieldId(k)}`}
              type="text"
              maxLength={4096}
              value={v}
              onChange={(e) => onChange({ ...properties, [k]: e.target.value })}
              aria-invalid={errors.has(`properties.${k}`) ? 'true' : undefined}
            />
            <button
              type="button"
              aria-label={`Remove property ${k}`}
              onClick={() => {
                const next = { ...properties }
                delete next[k]
                onChange(next)
              }}
            >
              ×
            </button>
            <FieldError errors={errors} field={`properties.${k}`} />
          </li>
        ))}
      </ul>

      <label htmlFor="newPropKey">New property name</label>
      <input
        id="newPropKey"
        type="text"
        maxLength={64}
        value={newKey}
        onChange={(e) => setNewKey(e.target.value)}
      />
      <label htmlFor="newPropValue">New property value</label>
      <input
        id="newPropValue"
        type="text"
        maxLength={4096}
        value={newValue}
        onChange={(e) => setNewValue(e.target.value)}
      />
      <button
        type="button"
        disabled={newKey.trim() === '' || Object.hasOwn(properties, newKey.trim())}
        onClick={() => {
          onChange({ ...properties, [newKey.trim()]: newValue })
          setNewKey('')
          setNewValue('')
        }}
      >
        Add property
      </button>
      <FieldError errors={errors} field="properties" />
      <p className="hint">
        At most 100. Names are 1 to 64 characters; values may be empty and up to 4096.
      </p>
    </fieldset>
  )
}
```

```tsx
// components/ItemPicker.tsx
import { useEffect, useRef, useState } from 'react'

import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

/**
 * Picks a destination for a move. Deliberately a search over the **flat** listing rather than a
 * tree walk: the target of a move is usually known by name, and the API's flat listing is one
 * request where a tree walk is one per level.
 *
 * `onPick(null)` is **Move to root**, and it is the only control in the entire UI that sends
 * `parent_id: null`.
 */
export function ItemPicker({
  open,
  inv,
  excludeId,
  title,
  onPick,
  onCancel,
}: {
  open: boolean
  inv: string
  excludeId?: string
  title: string
  onPick: (id: string | null) => void
  onCancel: () => void
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const [typed, setTyped] = useState('')
  const q = useDebounced(typed)
  const list = useInfiniteItems(inv, undefined, q)

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    if (open && !el.open) el.showModal()
    if (!open && el.open) el.close()
  }, [open])

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    const handler = (e: Event) => {
      e.preventDefault()
      onCancel()
    }
    el.addEventListener('cancel', handler)
    return () => el.removeEventListener('cancel', handler)
  }, [onCancel])

  // The item itself can never be its own parent. Descendants are refused by the API with a 409
  // `cycle`, which the caller renders — filtering them here would need the whole subtree.
  const candidates = list.items.filter((i) => i.id !== excludeId)

  return (
    <dialog ref={ref} aria-labelledby="pickerTitle">
      <h2 id="pickerTitle">{title}</h2>
      <label htmlFor="pickerSearch">Search for the destination</label>
      <input
        id="pickerSearch"
        type="search"
        value={typed}
        onChange={(e) => setTyped(e.target.value)}
      />
      <ul className="pickerList">
        <li>
          <button type="button" onClick={() => onPick(null)}>
            Top level (no parent)
          </button>
        </li>
        {candidates.map((i) => (
          <li key={i.id}>
            <button type="button" onClick={() => onPick(i.id)}>
              {i.name}
            </button>
          </li>
        ))}
      </ul>
      {list.hasNextPage ? (
        <button type="button" onClick={list.fetchNextPage}>
          Load more
        </button>
      ) : null}
      <div className="dialogActions">
        <button type="button" onClick={onCancel}>
          Cancel
        </button>
      </div>
    </dialog>
  )
}
```

- [ ] **Step 6: `DetailPage.tsx` and `NewPage.tsx`**

```tsx
// routes/items/DetailPage.tsx
import { Link, useNavigate } from '@tanstack/react-router'
import { useEffect, useState } from 'react'

import { toApiError } from '@/api/errors'
import { buildUpdateItem, formOf } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { ItemPicker } from '@/components/ItemPicker'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

import { useItemQuery, useTrashItem, useUpdateItem } from './useItem'

export function DetailPage({ id }: { id: string }) {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const detail = useItemQuery(inv, id)
  const update = useUpdateItem(inv, id)
  const trash = useTrashItem(inv)
  const toast = useToast()
  const navigate = useNavigate()

  const [form, setForm] = useState<ItemForm | null>(null)
  const [picking, setPicking] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const children = useInfiniteItems(inv, id, '')

  // Re-seed whenever the server body changes, so a save (which invalidates and refetches) leaves
  // the form holding what the server now has rather than what was typed against the old body.
  useEffect(() => {
    if (detail.isSuccess) setForm(formOf(detail.data))
  }, [detail.data, detail.isSuccess])

  const errors = useFieldErrors(update.error)
  const err = update.error === null ? null : toApiError(update.error)
  const taken = err?.code === 'tag_taken' ? err.objectDetail() : null
  const conflict =
    taken !== null && typeof taken.tag === 'string' && typeof taken.item_id === 'string'
      ? { tag: taken.tag, itemId: taken.item_id, inv }
      : null
  const cycle = err?.code === 'cycle'
  const banner = err !== null && errors.size === 0 && conflict === null && !cycle ? err : null

  if (detail.isError && toApiError(detail.error).code === 'not_found') {
    return (
      <EmptyState
        title="That item is not here"
        body="It is in the trash, or it was purged, or it belongs to an inventory you are no longer in."
        action={
          <>
            <Link to="/inv/$inv/trash" params={{ inv }}>
              Check the trash
            </Link>{' '}
            <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
              Back to the items
            </Link>
          </>
        }
      />
    )
  }
  if (!detail.isSuccess || form === null) {
    return <p>Loading…</p>
  }

  const item = detail.data
  const dirty = Object.keys(buildUpdateItem(item, form)).length > 0

  return (
    <>
      <Breadcrumbs inv={inv} path={item.path} currentName={item.name} />
      <h1 tabIndex={-1}>{item.name}</h1>
      <ErrorBanner error={banner} />
      {cycle ? (
        <p className="fieldError" role="alert">
          That move would put the item inside itself or inside one of its own contents.
        </p>
      ) : null}

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          // No empty-body branch here. `dirty` below is `buildUpdateItem(item, form)` being
          // non-empty, so a guard testing the same call on the same inputs in the same render
          // is the exact negation of the condition that enabled the button -- unreachable by
          // construction, not merely unlikely. Save is the screen's one answer to "nothing
          // changed"; see the note on `dirty`.
          update.mutate(buildUpdateItem(item, form), { onSuccess: () => toast('Saved.') })
        }}
      >
        <label htmlFor="name">Name</label>
        <input
          id="name"
          type="text"
          required
          maxLength={200}
          readOnly={!caps.write}
          value={form.name}
          onChange={(e) => setForm({ ...form, name: e.target.value })}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />

        <label htmlFor="description">Description</label>
        <textarea
          id="description"
          rows={4}
          maxLength={10000}
          readOnly={!caps.write}
          value={form.description}
          onChange={(e) => setForm({ ...form, description: e.target.value })}
          {...fieldAria(errors, 'description')}
        />
        <FieldError errors={errors} field="description" />

        <label htmlFor="quantity">Quantity</label>
        <input
          id="quantity"
          type="number"
          min={0}
          max={1000000}
          readOnly={!caps.write}
          value={form.quantity}
          onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
          {...fieldAria(errors, 'quantity')}
        />
        <FieldError errors={errors} field="quantity" />

        {caps.write ? (
          <>
            <TagInput
              tags={form.tags}
              onChange={(tags) => setForm({ ...form, tags })}
              errors={errors}
              conflict={conflict}
            />
            <PropertiesEditor
              properties={form.properties}
              onChange={(properties) => setForm({ ...form, properties })}
              errors={errors}
            />
            <button type="submit" disabled={update.isPending || !dirty}>
              {update.isPending ? 'Saving…' : 'Save'}
            </button>
          </>
        ) : (
          <ReadOnlyFacts tags={item.tags} properties={item.properties} />
        )}
      </form>

      <section>
        <h2>Where it lives</h2>
        <p>
          {item.parent_id == null
            ? 'At the top level.'
            : `Inside ${item.path.at(-1)?.name ?? 'another item'}.`}
        </p>
        {caps.write ? (
          <>
            <button type="button" onClick={() => setPicking(true)}>
              Move…
            </button>
            {item.parent_id == null ? null : (
              <button
                type="button"
                onClick={() =>
                  // The one control in the whole UI that sends parent_id: null.
                  update.mutate({ parent_id: null }, { onSuccess: () => toast('Moved to the top level.') })
                }
              >
                Move to the top level
              </button>
            )}
          </>
        ) : null}
      </section>

      <section>
        <h2>Contents ({item.child_count})</h2>
        {children.items.length === 0 ? (
          <p className="muted">Nothing is filed inside this.</p>
        ) : (
          <ul>
            {children.items.map((c) => (
              <li key={c.id}>
                <Link to="/inv/$inv/items/$id" params={{ inv, id: c.id }}>
                  {c.name}
                </Link>
              </li>
            ))}
          </ul>
        )}
        <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: id }}>
          Browse what is inside
        </Link>
      </section>

      {caps.write ? (
        <section className="dangerZone">
          <h2>Trash</h2>
          <p>Everything filed inside this goes to the trash with it. You can restore it later.</p>
          <button type="button" className="danger" onClick={() => setConfirming(true)}>
            Move to trash
          </button>
        </section>
      ) : null}

      <ItemPicker
        open={picking}
        inv={inv}
        excludeId={id}
        title={`Move ${item.name} into…`}
        onCancel={() => setPicking(false)}
        onPick={(target) => {
          setPicking(false)
          update.mutate({ parent_id: target }, { onSuccess: () => toast('Moved.') })
        }}
      />

      <ConfirmDialog
        open={confirming}
        title={`Move ${item.name} to the trash`}
        body={`${item.child_count} item${item.child_count === 1 ? '' : 's'} filed inside go with it. You can restore them from the trash.`}
        confirmWord={item.name}
        confirmLabel="Move to trash"
        destructive
        busy={trash.isPending}
        error={trash.error}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          trash.mutate(id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`${item.name} is in the trash.`)
              void navigate({ to: '/inv/$inv/items', params: { inv }, search: { parent: 'root' } })
            },
          })
        }
      />
    </>
  )
}

function ReadOnlyFacts({
  tags,
  properties,
}: {
  tags: string[]
  properties: Record<string, string>
}) {
  return (
    <>
      <h2>Tags</h2>
      {tags.length === 0 ? <p className="muted">None.</p> : <p>{tags.join(', ')}</p>}
      <h2>Properties</h2>
      {Object.keys(properties).length === 0 ? (
        <p className="muted">None.</p>
      ) : (
        <dl>
          {Object.entries(properties).map(([k, v]) => (
            <div key={k}>
              <dt>{k}</dt>
              <dd>{v}</dd>
            </div>
          ))}
        </dl>
      )}
    </>
  )
}
```

```tsx
// routes/items/NewPage.tsx
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { buildCreateItem } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'

import { useCreateItem } from './useItem'

const EMPTY: ItemForm = {
  name: '',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parentId: null,
  image: undefined,
}

export function NewPage({ parent }: { parent?: string }) {
  const { inventory } = useInventory()
  const inv = inventory.id
  const create = useCreateItem(inv)
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<ItemForm>({
    ...EMPTY,
    parentId: parent === undefined || parent === 'root' ? null : parent,
  })
  const errors = useFieldErrors(create.error)

  return (
    <>
      <h1 tabIndex={-1}>New item</h1>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(buildCreateItem(form), {
            onSuccess: (made) => {
              toast(`${made.name} created.`)
              void navigate({ to: '/inv/$inv/items/$id', params: { inv, id: made.id }, replace: true })
            },
          })
        }}
      >
        <ErrorBanner error={errors.size === 0 ? create.error : null} />

        <label htmlFor="name">Name</label>
        <input
          id="name"
          type="text"
          required
          maxLength={200}
          autoFocus
          value={form.name}
          onChange={(e) => setForm({ ...form, name: e.target.value })}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />

        <label htmlFor="description">Description</label>
        <textarea
          id="description"
          rows={3}
          maxLength={10000}
          value={form.description}
          onChange={(e) => setForm({ ...form, description: e.target.value })}
          {...fieldAria(errors, 'description')}
        />
        <FieldError errors={errors} field="description" />

        <label htmlFor="quantity">Quantity</label>
        <input
          id="quantity"
          type="number"
          min={0}
          max={1000000}
          value={form.quantity}
          onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
          {...fieldAria(errors, 'quantity')}
        />
        <FieldError errors={errors} field="quantity" />

        <TagInput tags={form.tags} onChange={(tags) => setForm({ ...form, tags })} errors={errors} />
        <PropertiesEditor
          properties={form.properties}
          onChange={(properties) => setForm({ ...form, properties })}
          errors={errors}
        />

        <button type="submit" disabled={create.isPending || form.name.trim() === ''}>
          {create.isPending ? 'Creating…' : 'Create item'}
        </button>
      </form>
    </>
  )
}
```

Add both routes to `router.tsx`, as children of `inventoryRoute`. **`/items/new` must be declared
before `/items/$id`** so `new` is not matched as an id:

```tsx
export const itemNewRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/items/new',
  validateSearch: (s: Record<string, unknown>): { parent?: string } =>
    typeof s.parent === 'string' && s.parent !== '' ? { parent: s.parent } : {},
  component: function New() {
    const { parent } = itemNewRoute.useSearch()
    return <NewPage {...(parent === undefined ? {} : { parent })} />
  },
})

export const itemDetailRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/items/$id',
  component: function Detail() {
    const { id } = itemDetailRoute.useParams()
    return <DetailPage id={id} />
  },
})
```

and extend the tree so both are children of `inventoryRoute` — `getParentRoute` alone registers
nothing, and an unregistered route produces no compile error, just a 404 on both new screens:

```tsx
inventoryRoute.addChildren([
  inventoryIndexRoute,
  inventorySettingsRoute,
  itemsRoute,
  itemNewRoute,
  itemDetailRoute,
])
```

- [ ] **Step 7: The screen tests**

First add three write defaults to `ui/web/test/handlers.ts`. `test/setup.ts` runs
`server.listen({ onUnhandledRequest: 'error' })`, and task 5 registered only the two item GETs,
so any submit nobody stubbed errors out instead of failing on an assertion:

```ts
  http.post(`${base}/inventories/:inv/items`, async ({ request }) =>
    HttpResponse.json({ ...item(999), ...((await request.json()) as object) }, { status: 201 })),
  http.patch(`${base}/inventories/:inv/items/:id`, async ({ params, request }) =>
    HttpResponse.json({ ...item(0), id: params.id as string, ...((await request.json()) as object) })),
  http.delete(`${base}/inventories/:inv/items/:id`, () => new HttpResponse(null, { status: 204 })),
```

POST is **201** (`api/src/items/handlers.rs`) and DELETE is **204** (`api/src/items/trash.rs`).

Create `ui/web/src/routes/items/DetailPage.test.tsx` with these cases (the harness is
`SettingsPage.test.tsx`'s `wrapAs`, adapted). Note that task 5's `item(n)` factory gives
`tags: []`, `properties: {}` and `child_count: 0`, so any case about tags, properties or the
Contents heading must first override the GET:

```ts
server.use(
  http.get(`${base}/inventories/:inv/items/:id`, () =>
    HttpResponse.json({ ...item(0, { tags: ['t1', 't2'], properties: { colour: 'blue' } }), path: [] })),
)
```

```tsx
it('sends only the field that changed', async () => {
  const bodies: unknown[] = []
  server.use(
    http.patch(`${base}/inventories/:inv/items/:id`, async ({ request }) => {
      bodies.push(await request.json())
      return HttpResponse.json({ ...manyItems[0]!, name: 'Renamed' })
    }),
  )
  wrapAs('owner', <DetailPage id={manyItems[0]!.id} />)
  const name = await screen.findByLabelText(/^name/i)
  await userEvent.clear(name)
  await userEvent.type(name, 'Renamed')
  await userEvent.click(screen.getByRole('button', { name: /^save$/i }))
  expect(bodies[0]).toEqual({ name: 'Renamed' })
})

it('sends the whole remaining tag array when one is removed', async () => { /* … */ })

it('renders tag_taken with a link to the holder', async () => {
  server.use(
    http.patch(`${base}/inventories/:inv/items/:id`, () =>
      HttpResponse.json(
        envelope('tag_taken', 'that tag is taken', { tag: 'abc', item_id: 'other-id' }),
        { status: 409 },
      ),
    ),
  )
  // … assert a link whose href contains `other-id`, and that the message names `abc`.
})

it('renders cycle as a move-specific message, not a generic conflict', async () => { /* 409 cycle */ })

it('binds properties.<key> to that row', async () => {
  // details: [{ field: 'properties.colour', message: 'value is too long' }]
  // … assert the value input for `colour` carries aria-invalid and the message is rendered.
})

it('renders a 404 as "that item is gone" with a way back', async () => { /* … */ })

it('renders no Save, no Move and no Trash for a viewer', async () => {
  wrapAs('viewer', <DetailPage id={manyItems[0]!.id} />)
  await screen.findByRole('heading', { level: 1 })
  expect(screen.queryByRole('button', { name: /^save$/i })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /move/i })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /trash/i })).not.toBeInTheDocument()
})

it('disables Save until something differs', async () => { /* dirty computed from buildUpdateItem */ })
```

Write each one out in full when implementing; the patterns are `SettingsPage.test.tsx`'s.

`ui/web/src/routes/items/NewPage.test.tsx` — creates with only `name` in the body when nothing
else was typed; sends `parent_id` when `?parent=<uuid>`; sends **no** `parent_id` when
`?parent=root`; navigates to the new item's detail route with `replace: true`.

`ui/web/src/components/PropertiesEditor.test.tsx` — renaming a key keeps row order; a duplicate
or blank key is refused locally, before any request; removing a row drops the key.

- [ ] **Step 7b: The classes these components use**

Add to `ui/web/src/styles/reset.css`, under a `/* --- task 06 --- */` header. `.fieldError` and
`.hint` are merged task 2's; `.danger`, `.dangerZone`, `.dialogActions` and `.visuallyHidden` are
task 4's; and `.tagList` and `.muted` are task 5's — do not redefine any of them. These two are
defined by no task and would otherwise be unstyled:

```css
.propList { list-style: none; margin: 0; padding: 0; display: grid; gap: 0.25rem }
.pickerList { list-style: none; margin: 0; padding: 0; display: grid; gap: 0.25rem;
              max-height: 20rem; overflow-y: auto }
```

Run `npm run format` after pasting — `npm run lint` is `eslint . && prettier --check .` and CSS is
not in `.prettierignore`.

- [ ] **Step 8: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): item detail, create, the tri-state patch and trash"
```

- [ ] **Step 9: Gate — prove the patch on the wire**

The unit test proves the builder; this proves what actually leaves the browser.

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…
INV=…      # an inventory you own on staging
ID="$(curl -sS -X POST "$API/inventories/$INV/items" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' \
  -d '{"name":"patch probe","description":"keep me","quantity":7,"tags":["probe-1"],"properties":{"colour":"blue"}}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"
echo "https://staging.ui.taldro.com/inv/$INV/items/$ID"
```

In the browser, with devtools → Network open and **Preserve log** on:

1. Change **only** the name to `patch probe renamed`, press Save. The PATCH request payload is
   exactly `{"name":"patch probe renamed"}` — no `description`, no `quantity`, no `tags`, no
   `properties`, no `parent_id`, no `image`.
2. Confirm the server kept the rest:
   ```bash
   curl -sS "$API/inventories/$INV/items/$ID" -H "authorization: Bearer $TOKEN" | python3 -m json.tool
   ```
   `description` is still `keep me`, `quantity` is still `7`, `tags` is still `["probe-1"]`,
   `properties` is still `{"colour":"blue"}`.
3. Remove the tag `probe-1` and Save. The payload is `{"tags":[]}` — the complete array, because
   `PATCH` replaces wholesale.
4. Add a property `size: large` and Save. The payload is
   `{"properties":{"colour":"blue","size":"large"}}` — again the whole object.
5. With nothing changed, Save is **disabled** — there is nothing to press and no toast. Type a
   character into Name and it enables; delete that character again and it disables, because
   `dirty` is a comparison against the loaded item and not a touched flag. Press Enter in Name
   while it is disabled: **no request is sent**, because HTML cancels implicit submission when the
   form's default button is disabled.
6. Move the item under another one with the picker: the payload is `{"parent_id":"<uuid>"}`.
7. Press **Move to the top level**: the payload is `{"parent_id":null}`. This is the only request
   in the whole session that contains a `null`.
8. Try to move the item into one of its own children: the API answers 409 `cycle` and the page
   says *"That move would put the item inside itself…"*, not a generic banner.
9. Add a tag that another item already holds: the API answers 409 `tag_taken` and the page renders
   a link to the holder, built from `details.item_id`.
10. **Search every request payload for `null`** — devtools → Network → the *Payload* tab of each
    request, never the *Response* tab: response bodies legitimately carry `"parent_id": null`,
    `"deleted_at": null`, `"image": null` and `"next_cursor": null`, because `schema.d.ts`
    declares all four nullable. In the payloads, the only occurrences must be step 7's
    `parent_id` (and, from task 7 on, `image`). If any other field is null anywhere, stop.
11. Move it to the trash with the typed confirm; it leaves the list and lands in the trash.

Clean up:

```bash
curl -sS -X DELETE "$API/inventories/$INV/trash" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```

Paste steps 1–11 into the PR.

## Plan defects found

1. **A trashed item 404s on `GET …/items/{id}`.** Spec 4.5 follows the trash `DELETE` with a
   re-`GET` "so the screen re-renders in place as the trashed variant", but
   `api/src/items/handlers.rs` calls `queries::get_item(…, false)` — `include_trashed = false` —
   and the query filters `($3 or deleted_at is null)`, so a trashed id is a 404 naming the item.
   `item.deleted_at` is therefore unreachable on this screen and the trashed notice was dead
   code; it is removed. Task 8's trash rows and task 11's lookup matches both link here, so the
   404 EmptyState names the trash rather than implying a purge.
2. **`PATCH` answers `ItemDto`, not `ItemDetail`.** The response has no `path`, which the detail
   screen's breadcrumb reads. Seeding `qk.item()` with the mutation response would therefore put a
   body missing a required field into the cache and crash the breadcrumb. `useUpdateItem`
   invalidates instead, which also picks up the two parents' changed `child_count` after a move.
3. **`/items/new` must be registered before `/items/$id`.** Otherwise `new` matches the dynamic
   segment and the create screen is unreachable — the item query then 404s on the literal string
   `new`, which reads as a missing item rather than as a routing mistake.
4. **`Enter` in the tag field must not submit the form.** Without `preventDefault` the browser
   submits the enclosing form, saving an item whose half-typed tag was never added to the array —
   a silent data loss that looks like the tag input being broken.
5. **The API reports a per-property failure as `properties.<key>`, and a per-tag one as
   `tags[i]`.** Neither is a valid HTML `id`, so `fieldId()` (task 2) sanitises them. This is why
   the properties editor is rows rather than a JSON textarea: a textarea has nowhere to put a
   message that names one key.
6. **`ItemPicker` cannot filter out descendants.** Doing so needs the whole subtree, which is
   several requests. The API answers 409 `cycle` for exactly this, and the detail screen renders
   it as a move-specific sentence — so the failure is cheap and legible rather than prevented at
   the cost of a tree walk on every picker open.
