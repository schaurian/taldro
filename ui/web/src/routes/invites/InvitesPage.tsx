import { Button, Card, Code, Group, NativeSelect, Paper, Stack, Text, Title } from '@mantine/core'
import { useEffect, useRef, useState } from 'react'

import { copyToClipboard } from '@/lib/clipboard'
import { roleSentence, roleWord, useInventory } from '@/api/roles'
import type { InventorySummary, InviteDto, InviteWrite, Role } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { PendingButton } from '@/components/PendingButton'
import { QrCode } from '@/components/QrCode'
import { useToast } from '@/components/Toasts'
import { formatRelative } from '@/lib/format'
import { TrashIcon } from '@/routes/inventories/icons'

import { inviteUrl, useCreateInvite, useInvites, useRevokeInvite } from './useInvites'

/** `never` and `unlimited` are the absence of the field, not a value of it. See `writeOf`. */
type Expiry = '24' | '168' | '720' | 'never'
type Cap = '1' | '5' | '25' | 'unlimited'

/**
 * `expires_in_hours` is 1 to 8760 when given and "omitted means the invite never expires"; the
 * same for `max_uses`, 1 to 1000 and omitted meaning unlimited. The two open-ended options
 * therefore omit the key rather than sending `null`, which is what the schema's own description
 * asks for. Staging accepts an explicit `null` today and treats it as absent — checked, not
 * assumed — so this is the contract rather than a workaround; omission is the shape that
 * survives the day the range validation stops making an exception for it.
 */
function writeOf(role: Role, expiry: Expiry, cap: Cap): InviteWrite {
  return {
    role,
    ...(expiry === 'never' ? {} : { expires_in_hours: Number(expiry) }),
    ...(cap === 'unlimited' ? {} : { max_uses: Number(cap) }),
  }
}

/**
 * "Can edit · 2 of 5 uses · expires in 6 days" (`MembersScreen.kt::inviteSubtitle`). Three
 * clauses, and the expiry is a phrase rather than a raw timestamp: what a reader wants off this
 * line is how long they have, not the minute it lapses. The role is the word People and the
 * role select use (`roleWord`), not a lower-case second spelling of it (design review r2).
 */
export function inviteSubtitle(invite: InviteDto): string {
  const uses =
    invite.max_uses == null ? `${invite.uses} uses` : `${invite.uses} of ${invite.max_uses} uses`
  const expiry =
    invite.expires_at == null ? 'never expires' : `expires ${formatRelative(invite.expires_at)}`
  return `${roleWord(invite.role)} · ${uses} · ${expiry}`
}

export function InvitesPage() {
  const { inventory, caps } = useInventory()
  if (!caps.admin) {
    // Rendered rather than redirected: a bookmarked /invites link that bounced with no
    // explanation is worse than a screen that says why it is empty.
    return (
      <Stack gap="sm">
        <Title order={1} tabIndex={-1}>
          Invite codes for {inventory.name}
        </Title>
        <Text>Only an owner can create or revoke invite codes for this inventory.</Text>
        <Text c="dimmed">{roleSentence(inventory.role)}</Text>
      </Stack>
    )
  }
  return <OwnerInvites inventory={inventory} />
}

/**
 * Split out so the list query is never even started for a role the API would answer 403 to.
 * A conditional hook is not an option and an `enabled` flag would be one more thing to keep in
 * step with `caps.admin`.
 */
function OwnerInvites({ inventory }: { inventory: InventorySummary }) {
  const list = useInvites(inventory.id)
  const create = useCreateInvite(inventory.id)
  const revoke = useRevokeInvite(inventory.id)
  const toast = useToast()
  const [role, setRole] = useState<Role>('editor')
  const [expiry, setExpiry] = useState<Expiry>('168')
  const [cap, setCap] = useState<Cap>('1')
  const [revoking, setRevoking] = useState<InviteDto | null>(null)
  /**
   * The code just created, whose Copy link takes focus once its row is on screen (web audit
   * 2026-12-25, #4): the result of the press, rather than the button that made it.
   */
  const [created, setCreated] = useState<string | null>(null)
  const copyRef = useRef<HTMLButtonElement>(null)
  const shown = created !== null && (list.data ?? []).some((i) => i.id === created)
  useEffect(() => {
    if (shown) copyRef.current?.focus()
  }, [shown])

  const copy = (url: string): void => {
    void copyToClipboard(url).then(
      () => toast('Invite link copied.'),
      () => toast('Could not copy. Select the link and copy it by hand.', 'error'),
    )
  }

  const closeRevoke = () => {
    setRevoking(null)
    revoke.reset()
  }

  return (
    <Stack gap="md">
      <Title order={1} tabIndex={-1}>
        Invite codes for {inventory.name}
      </Title>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            create.mutate(writeOf(role, expiry, cap), {
              onSuccess: (made) => {
                toast('Invite created.')
                setCreated(made.id)
              },
            })
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              New invite
            </Title>
            <ErrorBanner error={create.error} />
            <Group align="flex-end" gap="sm" wrap="wrap">
              <NativeSelect
                id="inviteRole"
                label="Role"
                value={role}
                onChange={(e) => setRole(e.target.value as Role)}
                data={[
                  { value: 'viewer', label: roleWord('viewer') },
                  { value: 'editor', label: roleWord('editor') },
                  { value: 'owner', label: roleWord('owner') },
                ]}
              />
              <NativeSelect
                id="inviteExpiry"
                label="Expires"
                value={expiry}
                onChange={(e) => setExpiry(e.target.value as Expiry)}
                data={[
                  { value: '24', label: 'In 24 hours' },
                  { value: '168', label: 'In 7 days' },
                  { value: '720', label: 'In 30 days' },
                  { value: 'never', label: 'Never' },
                ]}
              />
              <NativeSelect
                id="inviteUses"
                label="Uses"
                value={cap}
                onChange={(e) => setCap(e.target.value as Cap)}
                data={[
                  { value: '1', label: '1 use' },
                  { value: '5', label: '5 uses' },
                  { value: '25', label: '25 uses' },
                  { value: 'unlimited', label: 'Unlimited' },
                ]}
              />
              <PendingButton type="submit" pending={create.isPending}>
                {create.isPending ? 'Creating…' : 'Create the code'}
              </PendingButton>
            </Group>
          </Stack>
        </form>
      </Paper>

      {list.isSuccess && list.data.length === 0 ? (
        <EmptyState
          title="No open invite codes"
          body="Create a code to let someone into this inventory."
        />
      ) : null}

      <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label="Invite codes">
        {(list.data ?? []).map((i) => (
          <Card component="li" key={i.id} withBorder radius="md" padding="sm" bg="var(--card)">
            <Group gap="md" wrap="wrap" align="center">
              <div style={{ flex: '1 1 14rem', minWidth: 0 }}>
                <Code style={{ overflowWrap: 'anywhere' }}>{inviteUrl(i.code)}</Code>
                {/* A spent invite is shown as spent rather than filtered out: the API keeps
                    returning it, and a row that silently disappears looks like a revocation
                    nobody performed. */}
                <Text size="sm" c="dimmed" mt={4}>
                  {inviteSubtitle(i)}
                  {/* A spent code is marked spent, which the app has no counterpart for: the
                      API keeps returning it, and a row that silently disappears looks like a
                      revocation nobody performed. Recorded `intentional` in row V3. */}
                  {i.max_uses != null && i.uses >= i.max_uses ? ' · spent' : null}
                </Text>
              </div>
              <Group gap="xs" wrap="wrap">
                <Button
                  type="button"
                  variant="default"
                  size="compact-md"
                  onClick={() => copy(inviteUrl(i.code))}
                  {...(i.id === created ? { ref: copyRef } : {})}
                >
                  Copy link
                </Button>
                <Button
                  type="button"
                  variant="subtle"
                  color="danger"
                  size="compact-md"
                  leftSection={<TrashIcon />}
                  onClick={() => setRevoking(i)}
                >
                  Revoke
                </Button>
              </Group>
              <QrCode
                text={inviteUrl(i.code)}
                label={`QR code for the invite to ${inventory.name}`}
              />
            </Group>
          </Card>
        ))}
      </Stack>

      <ConfirmDialog
        open={revoking !== null}
        title="Revoke this invite"
        body={`Nobody will be able to join ${inventory.name} with this link any more. People who already joined stay members.`}
        confirmLabel="Revoke invite"
        destructive
        busy={revoke.isPending}
        error={revoke.error}
        onCancel={closeRevoke}
        onConfirm={() => {
          if (revoking === null) return
          // By id. The code is what a person carries, and is not a uuid.
          revoke.mutate(revoking.id, {
            onSuccess: () => {
              setRevoking(null)
              toast('Invite revoked.')
            },
          })
        }}
      />
    </Stack>
  )
}
