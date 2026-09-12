import { useState } from 'react'

import type { ApiError } from '@/api/errors'
import { useInventory } from '@/api/roles'
import type { MemberDto, Role } from '@/api/types'
import { useSession } from '@/auth/useSession'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { formatDateTime } from '@/lib/format'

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
    <p className="fieldError" role="alert">
      An inventory always has to keep at least one owner. Make somebody else an owner in {inventory}{' '}
      first, then try again.
    </p>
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
    <>
      <h1 tabIndex={-1}>Members of {inventory.name}</h1>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      {/* A role change has no dialog of its own, so its failure belongs here. A removal's does,
          and is rendered inside it — the modal is what the reader is looking at. */}
      {isLastOwner(update.error) ? (
        <LastOwnerNote inventory={inventory.name} />
      ) : (
        <ErrorBanner error={update.error} />
      )}

      <ul className="rows" aria-label="Members">
        {(list.data ?? []).map((m) => (
          <li key={m.user_id}>
            <div>
              <strong>{m.display_name}</strong>
              {m.user_id === meId ? <span className="badge">you</span> : null}
              <p className="muted">
                {m.email} · joined {formatDateTime(m.joined_at)}
              </p>
            </div>
            {caps.admin ? (
              <div className="rowActions">
                <label className="visuallyHidden" htmlFor={`role-${m.user_id}`}>
                  Role of {m.display_name}
                </label>
                <select
                  id={`role-${m.user_id}`}
                  value={m.role}
                  disabled={update.isPending}
                  onChange={(e) => update.mutate({ user: m.user_id, role: e.target.value as Role })}
                >
                  <option value="viewer">viewer</option>
                  <option value="editor">editor</option>
                  <option value="owner">owner</option>
                </select>
                {/* Removing yourself is "leave", which every role gets below. Offering both on
                    your own row is two buttons doing the same thing with different wording. */}
                {m.user_id === meId ? null : (
                  <button type="button" className="danger" onClick={() => setRemoving(m)}>
                    Remove {m.display_name}
                  </button>
                )}
              </div>
            ) : (
              <span className="muted">{m.role}</span>
            )}
          </li>
        ))}
      </ul>

      {/* Not behind caps.admin. API spec section 6: any signed-in member may leave, subject to
          the last_owner rule. Gating this on admin would trap a viewer in an inventory. */}
      {meId === undefined ? null : (
        <section className="dangerZone">
          <h2>Leave</h2>
          <p>You lose access to every item, photo and tag in {inventory.name}.</p>
          <button type="button" className="danger" onClick={() => setLeaving(true)}>
            Leave this inventory
          </button>
        </section>
      )}

      <ConfirmDialog
        open={removing !== null}
        title={`Remove ${removing?.display_name ?? ''}`}
        body={
          <>
            <p>
              {removing?.display_name ?? 'They'} loses access to {inventory.name}. Items they
              created stay.
            </p>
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
            <p>You will need a new invite to come back.</p>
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
    </>
  )
}
