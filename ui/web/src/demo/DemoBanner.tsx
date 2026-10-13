import { Anchor, Group, Paper, Text } from '@mantine/core'
import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { useMyAi } from '@/ai/useAi'
import { api, unwrapVoid } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { useSession } from '@/auth/useSession'

import { minutesLeft } from './banner'
import { REQUEST_INVITE, REQUEST_INVITE_URL, banner } from './demoCopy'
import { useDemo } from './useDemo'

/** How often the countdown repaints. A minute's resolution needs no more. */
export const TICK_MS = 15_000

/**
 * `Demo · 27 min left · AI: 2 of 3 left` on every signed-in screen of a demo (spec D13), and the
 * end of the demo when it reaches zero: sign out, forget the guest, show the ended screen.
 *
 * Two gates, both needed: the server is a demo AND this account is a guest. An operator signed in
 * on a demo instance (there is no way to, but the gate costs nothing) sees no countdown.
 */
export function DemoBanner(): ReactNode {
  const demo = useDemo()
  const me = useSession().data
  const expiresAt = me?.demo_expires_at ?? null
  const live = demo !== null && expiresAt !== null
  const aiTotal = demo?.ai_actions ?? 0
  const myAi = useMyAi(live && aiTotal > 0)
  const [now, setNow] = useState(() => Date.now())
  const qc = useQueryClient()
  const navigate = useNavigate()
  const ended = useRef(false)

  useEffect(() => {
    if (!live) return
    const id = setInterval(() => setNow(Date.now()), TICK_MS)
    return () => clearInterval(id)
  }, [live])

  const minutes = expiresAt === null ? null : minutesLeft(expiresAt, now)

  useEffect(() => {
    if (!live || minutes === null || minutes > 0 || ended.current) return
    ended.current = true
    // The guest is deleted at this minute anyway; the logout clears the proxy's cookie, and its
    // answer does not matter -- a 401 from an already-swept token is the expected one.
    void unwrapVoid(api.POST('/api/v1/auth/logout', {}))
      .catch(() => undefined)
      .finally(() => {
        void navigate({ to: '/signin', search: { ended: '1' }, replace: true }).then(() => {
          // Everything but the server's capabilities: the ended screen needs to know it is on a
          // demo, and a refetch of `/server` would paint the sign-in form for a beat first.
          qc.removeQueries({ predicate: (q) => q.queryKey[0] !== qk.server()[0] })
          qc.setQueryData(qk.me(), null)
        })
      })
  }, [live, minutes, navigate, qc])

  if (!live || minutes === null) return null
  const left = myAi.data?.taste_remaining
  const ai = aiTotal > 0 && typeof left === 'number' ? { left, total: aiTotal } : null

  return (
    <Paper
      component="section"
      aria-label="Demo"
      radius="md"
      px="md"
      py="xs"
      mb="md"
      bg="var(--taldro-primary-container)"
      c="var(--taldro-on-primary-container)"
    >
      <Group gap="sm" justify="space-between" wrap="wrap">
        <Text fw={550} size="sm">
          {banner(Math.max(minutes, 0), ai)}
        </Text>
        <Anchor
          href={REQUEST_INVITE_URL}
          target="_blank"
          rel="noopener"
          size="sm"
          c="inherit"
          underline="always"
        >
          {REQUEST_INVITE}
        </Anchor>
      </Group>
    </Paper>
  )
}
