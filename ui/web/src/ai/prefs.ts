import { useCallback, useSyncExternalStore } from 'react'

/**
 * Whether a photo picked for a new item drafts the item by itself.
 *
 * This is a PER-BROWSER UI preference, which is the one thing CLAUDE.md's rule about page
 * storage leaves room for: it is not a token and it is not server state. It is stored the way
 * the app already stores its one other preference -- `taldro.lastInventory` in
 * `routes/inventories/routes.tsx` -- behind a try/catch on every access, because
 * `window.localStorage` throws outright in a private window on some browsers rather than
 * returning null.
 *
 * It is deliberately not on the server. An account is used from a phone and from a desktop, and
 * "draft automatically" is a statement about the device in your hand -- the phone that is
 * pointed at a shelf wants it, the desktop typing up a receipt may not.
 */
export const AUTO_DRAFT_KEY = 'taldro.autoDraft'

const listeners = new Set<() => void>()

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange)
  return () => {
    listeners.delete(onChange)
  }
}

/** `null` means nothing has been stored, which is not the same as `false`. */
export function readAutoDraft(): boolean | null {
  try {
    const raw = window.localStorage.getItem(AUTO_DRAFT_KEY)
    return raw === 'on' ? true : raw === 'off' ? false : null
  } catch {
    // A browser that refuses to remember is a browser that keeps the default. Nothing else.
    return null
  }
}

export function writeAutoDraft(on: boolean): void {
  try {
    window.localStorage.setItem(AUTO_DRAFT_KEY, on ? 'on' : 'off')
  } catch {
    // Same as above -- and the notify below still runs, so every reader re-reads storage and
    // shows what the next page load would show. The screen cannot say something the browser
    // will not do.
  }
  for (const onChange of [...listeners]) onChange()
}

/**
 * `[on, setOn]`, defaulting to ON: the spec's "default on when the server has AI", and the
 * capability half of that is the caller's -- this hook knows nothing about servers.
 *
 * `useSyncExternalStore` rather than `useState`, so two mounted readers cannot disagree. The
 * snapshot is a `boolean | null`, a primitive, so React's identity check is stable across
 * renders without any memoisation.
 */
export function useAutoDraft(): readonly [boolean, (on: boolean) => void] {
  const stored = useSyncExternalStore(subscribe, readAutoDraft, () => null)
  const set = useCallback((on: boolean) => writeAutoDraft(on), [])
  return [stored ?? true, set] as const
}
