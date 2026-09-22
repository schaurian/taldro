import type { ItemForm } from '@/api/patch'
import type { AiDraft } from '@/api/types'

import { DRAFTED } from './copy'

/**
 * The create form, plus the two things a draft adds to it: which fields it filled, and which
 * tags it wants to suggest.
 *
 * One state object rather than three, because the three are decided together: whether a field
 * may be filled depends on whether it is marked, and clearing a mark depends on what the form
 * held a moment ago. Split across three `useState` calls, `NewPage` would have to read one
 * piece of state inside another's updater -- which React's updaters may not do, and which
 * StrictMode's double-invocation punishes.
 */
export interface DraftState {
  form: ItemForm
  /**
   * `'name'`, `'description'` and `` `properties.${key}` ``. A field is in here while it holds
   * what a draft put there and nobody has changed it since, which is exactly the set the screen
   * marks "drafted".
   */
  marks: ReadonlySet<string>
  /** The tags the draft proposed that are neither accepted nor already in the editor. */
  suggested: readonly string[]
}

/**
 * May a draft write here? Only into a field that is empty, or one that still carries a mark --
 * which is the same as "nobody has confirmed this value".
 *
 * This is what makes the automatic draft safe to fire on a form that is already being typed
 * into, and what makes the manual retry useful after one: a name somebody typed survives every
 * draft, and a name the last draft produced is replaced by the next one.
 */
function replaceable(value: string | undefined, marked: boolean): boolean {
  return value === undefined || value.trim() === '' || marked
}

/**
 * The draft, onto the form.
 *
 * What it never does, and each for a reason that is not style:
 *   - **a place.** `parentId` is where the person opened the form, and no photograph knows where
 *     a thing belongs. The spec forbids proposing one.
 *   - **a quantity.** The draft has no field for it and 1 is already the default.
 *   - **a number.** Numbers share the tags' namespace, and a drafted one could take a printed
 *     label off an item sitting in the trash (`api/src/items/tags.rs::replace_tags`).
 *   - **a tag.** Same namespace, same hazard, plus a 409 on the second identical box. They are
 *     offered instead; see `acceptTag`.
 *   - **the photo.** It is the input, not an output.
 *
 * `serial` and `barcode` are properties here. The item model has no field for either, they are
 * exactly the kind of "detail about the thing" the properties editor is for, and putting them
 * in the tag namespace would make every second identical box a conflict.
 *
 * `confidence` and `from_image` are read by nothing, on purpose. The mark follows what was
 * FILLED rather than what was read off the glass, because that is the set a person has to look
 * at; and a confidence percentage on a form has no action attached to it that "read it before
 * you press Create" does not already have.
 */
export function applyDraft(state: DraftState, draft: AiDraft): DraftState {
  const form: ItemForm = { ...state.form, properties: { ...state.form.properties } }
  const marks = new Set(state.marks)

  if (draft.name.trim() !== '' && replaceable(form.name, marks.has('name'))) {
    form.name = draft.name
    marks.add('name')
  }
  if (draft.description.trim() !== '' && replaceable(form.description, marks.has('description'))) {
    form.description = draft.description
    marks.add('description')
  }

  const drafted: Record<string, string> = { ...draft.properties }
  if (draft.serial != null && draft.serial.trim() !== '') drafted['serial'] = draft.serial
  if (draft.barcode != null && draft.barcode.trim() !== '') drafted['barcode'] = draft.barcode

  for (const [key, value] of Object.entries(drafted)) {
    const field = `properties.${key}`
    if (!replaceable(form.properties[key], marks.has(field))) continue
    form.properties[key] = value
    marks.add(field)
  }

  const suggested = draft.tags.filter((t) => !form.tags.includes(t))
  return { form, marks, suggested }
}

/**
 * The form changed. Every mark whose field no longer holds what the draft put there is dropped
 * -- which is the "editing a field clears its mark" rule, expressed once, for every field,
 * rather than in each control's handler where one of them would eventually be forgotten.
 *
 * A property key that was renamed or removed reads as `undefined` here and is therefore cleared,
 * which is correct: whatever the new key holds, it is not a value this draft produced under
 * this name.
 */
export function edited(state: DraftState, form: ItemForm): DraftState {
  const marks = new Set<string>()
  for (const field of state.marks) {
    if (field === 'name') {
      if (form.name === state.form.name) marks.add(field)
      continue
    }
    if (field === 'description') {
      if (form.description === state.form.description) marks.add(field)
      continue
    }
    const key = field.slice('properties.'.length)
    if (form.properties[key] === state.form.properties[key]) marks.add(field)
  }
  return { form, marks, suggested: state.suggested }
}

/**
 * The person rejected what the model wrote in one field: the value goes AND the mark goes.
 *
 * Both, and that is the whole rule. Taking only the mark off would leave the model's words in
 * the field, unmarked, in a form the person believes they corrected -- and **Create item** would
 * save them. Taking only the value out would leave a "drafted" chip standing over an empty box.
 *
 * `cleared` owns the MARK only, because `DraftState.marks` is all it can reach from here; the
 * form's own value is emptied by the caller in the same handler. `NewPage`'s `clearDrafted` does
 * both in one statement each, and `NewPage.test.tsx` asserts the pair end to end rather than
 * trusting that whoever calls this remembered the other half.
 */
export function cleared(state: DraftState, field: string): DraftState {
  const marks = new Set(state.marks)
  marks.delete(field)
  return { ...state, marks }
}

/**
 * One suggestion, accepted.
 *
 * It lands in the tag editor as an ordinary tag and carries NO mark: clicking it is the person's
 * act, and a "drafted" badge on it would claim the opposite. It leaves the suggestion list
 * either way, so a tag the editor already held is not offered twice.
 */
export function acceptTag(state: DraftState, tag: string): DraftState {
  const suggested = state.suggested.filter((t) => t !== tag)
  if (state.form.tags.includes(tag)) return { ...state, suggested }
  return { ...state, form: { ...state.form, tags: [...state.form.tags, tag] }, suggested }
}

/**
 * The mark, as Mantine's `description` slot. Spread it onto the control.
 *
 * `description` rather than a sibling paragraph for the same reason `fieldError` uses `error`:
 * Mantine renders it inside the input's own wrapper and writes the `aria-describedby` that ties
 * the two together (`core/Input/Input.mjs` appends its own aria attributes AFTER anything the
 * caller spreads, so a hand-wired one would be silently replaced). The mark is therefore real
 * text, announced with the field, and it moves with the field through any future layout.
 */
export function draftedMark(marks: ReadonlySet<string>, field: string): { description?: string } {
  return marks.has(field) ? { description: DRAFTED } : {}
}
