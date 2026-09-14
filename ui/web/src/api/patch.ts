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
  /**
   * The item's number as a *text box* holds it: the empty string is "no number", never a value.
   * The tri-state is derived rather than held, because a text input cannot be `undefined` --
   * `buildUpdateItem` compares it with what the item has and sends `null` only for a removal.
   */
  number: string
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
    number: item.number ?? '',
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
 * `null` is emitted for exactly three fields and for nothing else, ever:
 *   parent_id -> move to the root
 *   image     -> remove the photo
 *   number    -> remove the number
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

  // The third legitimate null, and the only one a text box produces. The API trims a number the
  // way it trims a tag, so the trimmed value is what "differs" is decided on as well as what is
  // sent -- otherwise typing a trailing space would arm Save and then send a no-op.
  const beforeNumber = before.number ?? ''
  const afterNumber = after.number.trim()
  if (afterNumber !== beforeNumber) body.number = afterNumber === '' ? null : afterNumber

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
  // Absent is what asks the counter for the next number, so an empty box must send no key at
  // all: `number: null` on POST is "no number", which is the opposite of what a blank field in
  // an auto-numbering inventory means.
  const number = form.number.trim()
  if (number !== '') body.number = number
  return body
}
