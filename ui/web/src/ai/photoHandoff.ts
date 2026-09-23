import type { AiDraft, ImageWrite } from '@/api/types'

/**
 * The draft a find hands to the create form, in the router's own `state` (Decided question 4).
 *
 * Declared here rather than at a call site so that BOTH ends are typed against one name: the
 * lookup screen writes `state: { draft }` and the create route reads `location.state.draft`,
 * and a rename that touched only one of them would not compile.
 */
declare module '@tanstack/react-router' {
  interface HistoryState {
    draft?: AiDraft
  }
}

/**
 * The photograph, from the find surface to the create form, in memory and nowhere else.
 *
 * The DRAFT travels in the router's `state` (Decided question 4): it is prose, it is small, and
 * it survives the back button. The PHOTOGRAPH cannot go with it. `toImageWrite` will hand back
 * up to `MAX_BODY_BYTES` (14 MB) of base64, `history.pushState` throws above about 2 MB in
 * Chromium, and the browser writes its session history to disk -- so putting a photograph there
 * would break the create for exactly the people with the best cameras, and would write their
 * photograph somewhere this app has promised it does not (`csp-smoke`, MF13).
 *
 * So it is handed over the way the find surface itself holds it: a value in memory, for one
 * navigation. A reload loses it, which is the truth -- there is no photograph any more -- and
 * the form still opens prefilled from the draft the router state carried.
 *
 * One slot, not a map: there is one create form and one navigation between setting this and
 * reading it. It is stamped with the inventory it was taken in, so a hand-off that never landed
 * cannot seed a create screen somewhere else, and reading it CLEARS it, so the second visit to
 * New item is a blank form and not a repeat of somebody's last find.
 */
let held: { inv: string; image: ImageWrite } | null = null

/** Called by the find surface, immediately before it navigates to the create form. */
export function handPhoto(inv: string, image: ImageWrite): void {
  held = { inv, image }
}

/**
 * Called by the create form while it builds its initial state. A READ and not a take, because
 * React calls a `useState` initialiser more than once in development (StrictMode) and a read
 * that consumed would hand the photograph to whichever call happened to be discarded.
 * `dropPhoto` is what clears it, in the form's mount effect, once.
 */
export function peekPhoto(inv: string): ImageWrite | null {
  return held === null || held.inv !== inv ? null : held.image
}

/** The create form's own cleanup, and the test seam: nothing is left holding a photograph. */
export function dropPhoto(): void {
  held = null
}
