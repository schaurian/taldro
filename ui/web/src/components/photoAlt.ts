/**
 * The text alternative of a photo that is not yet an item's own (the create form, the find).
 * An item's stored photo is named after the item everywhere else; these two are the cases where
 * there is no name yet, or no item at all.
 */

/** The photograph on the find surface: what is being looked for, not an item. */
export const FIND_PHOTO_ALT = 'The photo to look for'

/** The create form's photo: the name typed so far, or what it will be until there is one. */
export function photoAlt(name: string): string {
  const typed = name.trim()
  return typed === '' ? 'Photo of the new item' : typed
}
