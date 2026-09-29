import { useCallback, useSyncExternalStore } from 'react'

/**
 * Whether a new item's label is printed when it is saved (#420): the **Print label** switch's last
 * position in THIS browser (spec *Printing*: "the last choice remembered per device"). A per-browser
 * UI preference, as `ai/prefs.ts`'s is, and stored the same way: never a token, never server state,
 * every access behind a try/catch.
 */
export const PRINT_ON_SAVE_KEY = 'taldro.printOnSave'

const listeners = new Set<() => void>()

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange)
  return () => {
    listeners.delete(onChange)
  }
}

export function readPrintOnSave(): boolean | null {
  try {
    const raw = window.localStorage.getItem(PRINT_ON_SAVE_KEY)
    return raw === 'on' ? true : raw === 'off' ? false : null
  } catch {
    return null
  }
}

export function writePrintOnSave(on: boolean): void {
  try {
    window.localStorage.setItem(PRINT_ON_SAVE_KEY, on ? 'on' : 'off')
  } catch {
    // A browser that refuses to remember keeps the default; every reader is still told.
  }
  for (const onChange of [...listeners]) onChange()
}

/** `[on, setOn]`, ON by default (spec: "on by default"). */
export function usePrintOnSave(): readonly [boolean, (on: boolean) => void] {
  const stored = useSyncExternalStore(subscribe, readPrintOnSave, () => null)
  const set = useCallback((on: boolean) => writePrintOnSave(on), [])
  return [stored ?? true, set] as const
}
