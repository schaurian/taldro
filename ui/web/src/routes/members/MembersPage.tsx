import { Badge, Button, Card, Group, NativeSelect, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'

import type { ApiError } from '@/api/errors'
import { roleWord, useInventory } from '@/api/roles'
import type { MemberDto, Role } from '@/api/types'
import { useSession } from '@/auth/useSession'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { ErrorBanner } from '@/components/ErrorBanner'
import { formatDate } from '@/lib/format'
import { DemoLock } from '@/demo/DemoLock'
import { ErrorText, LogOutIcon, TrashIcon } from '@/routes/inventories/icons'

import { useLeaveInventory, useMembers, useRemoveMember, useUpdateMember } from './useMembers'

/**
 * 409 `last_owner` is the one conflict whose body is worth rendering as something other than a
 * banner. The code alone is enough to recognise it: on this route the refusal can only ever
 * concern the inventory the screen is already showing, and `details.inventory_ids` says the same
 * thing the route parameter does. It is account deletion (task 10) that can be refused for
 * several inventories at once and has to read the list.
 */
function isLastOwner(error: ApiError | null): boolean {
  return error?.code === 'last_owner'
}

function LastOwnerNote({ inventory }: { inventory: string }) {
  return (
    <ErrorText size="sm" role="alert">
      An inventory always has to keep at least one owner. Make somebody else an owner in {inventory}{' '}
      first, then try again.
    </ErrorText>
  )
}

/** The three words, never the three wire values (`MembersScreen.kt::roleWord`). */
const ROLES = [
  { value: 'viewer', label: roleWord('viewer') },
  { value: 'editor', label: roleWord('editor') },
  { value: 'owner', label: roleWord('owner') },
]

/**
 * "3 people · you are the owner" (`MembersScreen.kt::countLine`): the count the nav's People
 * entry promised, spelled out on arrival, and who the reader is in it — because whether the
 * role control on every row does anything is the first thing they need to know.
 */
/** Why the only owner can neither leave nor change their own role. */
export const SOLE_OWNER =
  'You are the only owner. Make someone else an owner before you can leave or change your role.'

export function memberCountLine(n: number, admin: boolean): string {
  const people = n === 1 ? '1 person' : `${n} people`
  return `${people} · ${admin ? 'you are the owner' : 'only an owner can change this'}`
}

/**
 * An address as the two halves its row draws: the local part, which may be cut, and the domain
 * from the `@` on, which never is (design review r2, People). On a phone the address used to wrap
 * mid-word ("taldro / .test") or lose its end ("final5-robin@t…"); cut in the middle instead,
 * "final5-robin…@taldro.test" still says whose it is and where it lives. The app splits it the
 * same way (`MembersScreen.kt::splitEmail`).
 */
export function splitEmail(email: string): { local: string; domain: string } {
  const at = email.lastIndexOf('@')
  return at <= 0
    ? { local: email, domain: '' }
    : { local: email.slice(0, at), domain: email.slice(at) }
}

/**
 * The address on a line of its own, cut in the middle. Absent for a viewer, who is not shown
 * other members' addresses (security audit L7: the API sends `email: null` to a viewer).
 */
function EmailLine({ email }: { email: string }) {
  const { local, domain } = splitEmail(email)
  return (
    <Text
      size="sm"
      c="dimmed"
      title={email}
      data-testid="member-email"
      style={{ display: 'flex', minWidth: 0 }}
    >
      <span
        data-part="local"
        style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', minWidth: 0 }}
      >
        {local}
      </span>
      <span data-part="domain" style={{ flexShrink: 0, whiteSpace: 'nowrap' }}>
        {domain}
      </span>
    </Text>
  )
}

export function MembersPage({ onLeft }: { onLeft: () => void }) {
  const { inventory, caps } = useInventory()
  const session = useSession()
  const list = useMembers(inventory.id)
  const update = useUpdateMember(inventory.id)
  const remove = useRemoveMember(inventory.id)
  const leave = useLeaveInventory(inventory.id)
  const [removing, setRemoving] = useState<MemberDto | null>(null)
  const [leaving, setLeaving] = useState(false)

  const meId = session.data?.id
  /**
   * The reader is the inventory's only owner: their own role cannot change and they cannot
   * leave -- the API answers both with `last_owner`. Offering them anyway was a red Leave box
   * and an Owner dropdown that could only fail (review r1, #17); they are shown disabled, with
   * the reason, instead.
   */
  const members = list.data ?? []
  const soleOwner =
    meId !== undefined &&
    members.some((m) => m.user_id === meId && m.role === 'owner') &&
    members.filter((m) => m.role === 'owner').length === 1

  const dismiss = () => {
    setRemoving(null)
    setLeaving(false)
  }

  /**
   * A react-query mutation error outlives the dialog that produced it, so without the reset the
   * next dialog opens already showing the previous attempt's banner and request id, before the
   * reader has touched anything.
   */
  const cancelDialogs = () => {
    dismiss()
    remove.reset()
    leave.reset()
  }

  return (
    <Stack gap="md">
      <Title order={1} tabIndex={-1}>
        People
      </Title>
      <Text c="dimmed">{memberCountLine((list.data ?? []).length, caps.admin)}</Text>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      {/* A role change has no dialog of its own, so its failure belongs here. A removal's does,
          and is rendered inside it — the modal is what the reader is looking at. */}
      {isLastOwner(update.error) ? (
        <LastOwnerNote inventory={inventory.name} />
      ) : (
        <ErrorBanner error={update.error} planContext="promote" />
      )}

      <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label="People">
        {(list.data ?? []).map((m) => (
          <Card component="li" key={m.user_id} withBorder radius="md" padding="sm" bg="var(--card)">
            <Group gap="md" wrap="wrap" align="center">
              <div style={{ flex: '1 1 14rem', minWidth: 0 }}>
                <Group gap="xs">
                  <Text fw={600}>{m.display_name}</Text>
                  {m.user_id === meId ? (
                    <Badge size="sm" variant="light" tt="none">
                      you
                    </Badge>
                  ) : null}
                </Group>
                {m.email ? <EmailLine email={m.email} /> : null}
                <Text size="sm" c="dimmed">
                  joined {formatDate(m.joined_at)}
                </Text>
              </div>
              {caps.admin ? (
                <Group gap="xs" wrap="wrap" align="center">
                  <DemoLock>
                    <NativeSelect
                      id={`role-${m.user_id}`}
                      aria-label={`Role of ${m.display_name}`}
                      size="sm"
                      w={120}
                      value={m.role}
                      disabled={update.isPending || (soleOwner && m.user_id === meId)}
                      data={ROLES}
                      onChange={(e) =>
                        update.mutate({ user: m.user_id, role: e.target.value as Role })
                      }
                    />
                  </DemoLock>
                  {/* Removing yourself is "leave", which every role gets below. Offering both on
                      your own row is two buttons doing the same thing with different wording. */}
                  {m.user_id === meId ? null : (
                    <DemoLock>
                      {/* No heavier than the role select beside it (design review r2): the
                          select's own height and weight, red only in its word and icon. */}
                      <Button
                        type="button"
                        variant="subtle"
                        color="danger"
                        size="sm"
                        fw={500}
                        leftSection={<TrashIcon />}
                        onClick={() => setRemoving(m)}
                      >
                        Remove {m.display_name}
                      </Button>
                    </DemoLock>
                  )}
                </Group>
              ) : (
                <Text c="dimmed">{roleWord(m.role)}</Text>
              )}
            </Group>
          </Card>
        ))}
      </Stack>

      {/* Not behind caps.admin. API spec section 6: any signed-in member may leave, subject to
          the last_owner rule. Gating this on admin would trap a viewer in an inventory. */}
      {meId === undefined ? null : (
        <DangerZone title="Leave">
          <Text>
            {soleOwner
              ? SOLE_OWNER
              : `You lose access to every item, photo and tag in ${inventory.name}.`}
          </Text>
          <DemoLock>
            <Button
              type="button"
              variant="subtle"
              color="danger"
              leftSection={<LogOutIcon />}
              disabled={soleOwner}
              onClick={() => setLeaving(true)}
            >
              Leave this inventory
            </Button>
          </DemoLock>
        </DangerZone>
      )}

      <ConfirmDialog
        open={removing !== null}
        title={`Remove ${removing?.display_name ?? ''}`}
        body={
          <>
            <Text>
              {removing?.display_name ?? 'They'} loses access to {inventory.name}. Items they
              created stay.
            </Text>
            {isLastOwner(remove.error) ? <LastOwnerNote inventory={inventory.name} /> : null}
          </>
        }
        {...(removing === null ? {} : { confirmWord: removing.display_name })}
        confirmLabel="Remove member"
        destructive
        busy={remove.isPending}
        error={isLastOwner(remove.error) ? null : remove.error}
        onCancel={cancelDialogs}
        onConfirm={() => {
          if (removing === null) return
          remove.mutate(removing.user_id, { onSuccess: dismiss })
        }}
      />

      <ConfirmDialog
        open={leaving}
        title={`Leave ${inventory.name}`}
        body={
          <>
            <Text>You will need a new invite to come back.</Text>
            {isLastOwner(leave.error) ? <LastOwnerNote inventory={inventory.name} /> : null}
          </>
        }
        confirmWord={inventory.name}
        confirmLabel="Leave"
        destructive
        busy={leave.isPending}
        error={isLastOwner(leave.error) ? null : leave.error}
        onCancel={cancelDialogs}
        onConfirm={() => {
          if (meId === undefined) return
          leave.mutate(meId, {
            onSuccess: () => {
              dismiss()
              // Every key under this inventory now names something this account cannot see, so
              // the route leaves rather than letting the next refetch answer 404.
              onLeft()
            },
          })
        }}
      />
    </Stack>
  )
}
