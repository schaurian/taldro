import { Badge, Button, Card, Group, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'

import type { TokenDto } from '@/api/types'
import {
  BADGE_API_TOKEN,
  BADGE_READ_ONLY,
  BADGE_THIS_DEVICE,
  CREATE_TOKEN,
  TOKENS_BODY,
  TOKENS_TITLE,
  tokenSubtitle,
} from '@/auth/copy'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { useToast } from '@/components/Toasts'
import { Eye, KeyRound, LogOut, Monitor, Trash2 } from '@/components/icons'

import { CreateTokenDialog } from './CreateTokenDialog'
import { useRevokeToken, useTokens } from './useAccount'

export function TokensPage({ onSignedOut }: { onSignedOut: () => void }) {
  const tokens = useTokens()
  const revoke = useRevokeToken()
  const toast = useToast()
  const [target, setTarget] = useState<TokenDto | null>(null)
  const [creating, setCreating] = useState(false)
  const stale = revoke.error?.code === 'not_found'

  // Current first, then most recently used. The one you are holding is the one you look for.
  const list = [...(tokens.data ?? [])].sort((a, b) => {
    if (a.current !== b.current) return a.current ? -1 : 1
    return (b.last_used_at ?? '').localeCompare(a.last_used_at ?? '')
  })

  return (
    <Stack gap="md" w="100%">
      <Group justify="space-between" align="center" wrap="wrap" gap="sm">
        <Title order={1} tabIndex={-1}>
          {TOKENS_TITLE}
        </Title>
        <Button type="button" onClick={() => setCreating(true)}>
          {CREATE_TOKEN}
        </Button>
      </Group>
      <Text size="sm" c="dimmed" maw={640}>
        {TOKENS_BODY}
      </Text>

      {/* Only the list's own failure belongs here. A refused revoke stays in the dialog that
          asked for it, where the reader is looking, rather than appearing twice. */}
      <ErrorBanner error={tokens.error} onRetry={() => void tokens.refetch()} />
      {stale ? (
        // A live region: this paragraph appears on a page that is already mounted, in the same
        // moment the dialog closes and the row it named disappears, so a reader who is not
        // watching that corner of the page would otherwise get no explanation at all.
        <Text size="sm" c="dimmed" role="status">
          That device was already signed out. The list has been refreshed.
        </Text>
      ) : null}

      {tokens.isSuccess && list.length === 0 ? (
        <EmptyState title="No devices" body="Nothing is signed in, which should be impossible." />
      ) : null}

      <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label={TOKENS_TITLE}>
        {list.map((t) => (
          <Card component="li" key={t.id} withBorder radius="lg" padding="sm" bg="var(--card)">
            <Group gap="md" wrap="wrap" align="center">
              <div style={{ flex: '1 1 14rem', minWidth: 0 }}>
                <Group gap="xs">
                  <Text fw={600}>{t.name}</Text>
                  {t.current ? (
                    <Badge
                      size="sm"
                      variant="light"
                      radius="sm"
                      tt="none"
                      leftSection={<Monitor size={12} />}
                    >
                      {BADGE_THIS_DEVICE}
                    </Badge>
                  ) : null}
                  {/* An absent `kind` is a session: the API's own default, and what every row
                      written before this column existed means. */}
                  {t.kind === 'api' ? (
                    <Badge
                      size="sm"
                      variant="light"
                      radius="sm"
                      tt="none"
                      leftSection={<KeyRound size={12} />}
                    >
                      {BADGE_API_TOKEN}
                    </Badge>
                  ) : null}
                  {t.read_only === true ? (
                    <Badge
                      size="sm"
                      variant="light"
                      radius="sm"
                      tt="none"
                      leftSection={<Eye size={12} />}
                    >
                      {BADGE_READ_ONLY}
                    </Badge>
                  ) : null}
                </Group>
                <Text size="sm" c="dimmed">
                  {tokenSubtitle(t)}
                </Text>
              </div>
              {/* The app's two words (`SettingsScreen.kt:473`): revoking the token this
                  browser is holding is a sign-out, and calling it a revoke makes the reader
                  work that out from the dialog. The device's name stays in the ACCESSIBLE
                  name, because two rows whose buttons both read "Revoke" is the defect the
                  app's own redesign note records fixing. */}
              <Button
                type="button"
                variant="subtle"
                color="danger"
                size="compact-md"
                leftSection={t.current ? <LogOut /> : <Trash2 />}
                aria-label={t.current ? `Sign out ${t.name}` : `Revoke ${t.name}`}
                onClick={() => {
                  // A refusal from the last attempt would otherwise arm the next dialog with a
                  // banner about a device the reader is no longer asking about.
                  revoke.reset()
                  setTarget(t)
                }}
              >
                {t.current ? 'Sign out' : 'Revoke'}
              </Button>
            </Group>
          </Card>
        ))}
      </Stack>

      <CreateTokenDialog open={creating} onClose={() => setCreating(false)} />

      <ConfirmDialog
        open={target !== null}
        title={target?.current === true ? 'Sign this browser out' : `Revoke ${target?.name ?? ''}`}
        body={
          target?.current === true
            ? // Revoking the current token is a sign-out with extra steps. Saying so beforehand
              // is the difference between a feature and a mystery.
              'This is the token this browser is using, so you will be signed out straight away and will have to sign in again.'
            : `${target?.name ?? 'That device'} is signed out immediately and has to sign in again to get back.`
        }
        {...(target?.current === true ? { confirmWord: target.name } : {})}
        confirmLabel={target?.current === true ? 'Sign out this browser' : 'Revoke'}
        destructive
        busy={revoke.isPending}
        error={stale ? null : revoke.error}
        // No `revoke.reset()` here: the dialog shows the error only while it is open, and opening
        // it again goes through the row's own `reset` first.
        onCancel={() => setTarget(null)}
        onConfirm={() => {
          const t = target
          if (t === null) return
          revoke.mutate(t, {
            onSuccess: () => {
              setTarget(null)
              if (t.current) {
                // The cookie still holds a token the API no longer knows, so the next request
                // would be a 401 from a page that thinks it is signed in. Go now, deliberately --
                // and the hook has not asked for the list again, for that same reason.
                onSignedOut()
              } else {
                toast(`${t.name} signed out.`)
              }
            },
            onError: (e) => {
              // Already revoked elsewhere: the hook has asked for the list again and the row is
              // on its way out, so there is nothing left in this dialog to confirm. Every other
              // failure keeps the dialog open with its message, which is where the reader is.
              if (e.code === 'not_found') setTarget(null)
            },
          })
        }}
      />
    </Stack>
  )
}
