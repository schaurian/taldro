import { useServerInfo } from '@/api/useServerInfo'
import type { DemoInfo } from '@/api/types'

/**
 * Whether this is a demo instance (`GET /server`'s `demo`), and its numbers.
 *
 * `null` while the capability query is loading and after it fails, the `useMailEnabled` rule: a
 * prod screen must never flash the demo landing or grey out a control because the server has not
 * answered yet, and a demo that paints its ordinary sign-in form for one beat is the harmless
 * direction.
 */
export function useDemo(): DemoInfo | null {
  return useServerInfo().data?.demo ?? null
}

/**
 * True while `GET /server` has not answered yet. For the few places that must not even START a
 * request the demo refuses (a page that is nothing but a blocked feature, the printers list): they
 * wait for the answer instead of reading "not yet known" as "not a demo". An error is an answer --
 * it reads as not-demo, as everywhere else.
 */
export function useDemoPending(): boolean {
  return useServerInfo().isPending
}
