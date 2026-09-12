import { useState } from 'react'

import { useInventory } from '@/api/roles'
import type { InventorySummary, InviteDto, InviteWrite, Role } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { QrCode } from '@/components/QrCode'
import { useToast } from '@/components/Toasts'
import { formatDateTime } from '@/lib/format'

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
 * The Clipboard API is typed as always present and is genuinely absent on an insecure origin,
 * in an older browser and in jsdom. A rejection here means a link the reader believes was
 * copied, so both arms are handled.
 */
function copyToClipboard(text: string): Promise<void> {
  const clipboard: Clipboard | undefined = navigator.clipboard
  if (clipboard === undefined) return Promise.reject(new Error('no clipboard in this browser'))
  return clipboard.writeText(text)
}

export function InvitesPage() {
  const { inventory, caps } = useInventory()
  if (!caps.admin) {
    // Rendered rather than redirected: a bookmarked /invites link that bounced with no
    // explanation is worse than a screen that says why it is empty.
    return (
      <>
        <h1 tabIndex={-1}>Invites to {inventory.name}</h1>
        <p>Only an owner can create or revoke invites to this inventory.</p>
        <p className="muted">You are {inventory.role} here.</p>
      </>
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
    <>
      <h1 tabIndex={-1}>Invites to {inventory.name}</h1>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      <form
        noValidate
        className="inviteForm"
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(writeOf(role, expiry, cap), {
            onSuccess: () => toast('Invite created.'),
          })
        }}
      >
        <h2>New invite</h2>
        <ErrorBanner error={create.error} />
        <label htmlFor="inviteRole">Role</label>
        <select id="inviteRole" value={role} onChange={(e) => setRole(e.target.value as Role)}>
          <option value="viewer">viewer</option>
          <option value="editor">editor</option>
          <option value="owner">owner</option>
        </select>
        <label htmlFor="inviteExpiry">Expires</label>
        <select
          id="inviteExpiry"
          value={expiry}
          onChange={(e) => setExpiry(e.target.value as Expiry)}
        >
          <option value="24">in 24 hours</option>
          <option value="168">in 7 days</option>
          <option value="720">in 30 days</option>
          <option value="never">never</option>
        </select>
        <label htmlFor="inviteUses">Uses</label>
        <select id="inviteUses" value={cap} onChange={(e) => setCap(e.target.value as Cap)}>
          <option value="1">1 use</option>
          <option value="5">5 uses</option>
          <option value="25">25 uses</option>
          <option value="unlimited">unlimited</option>
        </select>
        <button type="submit" disabled={create.isPending}>
          {create.isPending ? 'Creating…' : 'Create invite'}
        </button>
      </form>

      {list.isSuccess && list.data.length === 0 ? (
        <EmptyState
          title="No invites"
          body="Create one above and hand over the link, or let somebody scan the code."
        />
      ) : null}

      <ul className="rows" aria-label="Invites">
        {(list.data ?? []).map((i) => (
          <li key={i.id}>
            <div>
              <code>{inviteUrl(i.code)}</code>
              {/* A spent invite is shown as spent rather than filtered out: the API keeps
                  returning it, and a row that silently disappears looks like a revocation
                  nobody performed. */}
              <p className="muted">
                {i.role} · used {i.uses}
                {i.max_uses == null ? ' time(s), unlimited' : ` of ${i.max_uses}`}
                {' · '}
                {i.expires_at == null ? 'never expires' : `expires ${formatDateTime(i.expires_at)}`}
                {i.max_uses != null && i.uses >= i.max_uses ? ' · spent' : null}
              </p>
            </div>
            <div className="rowActions">
              <button type="button" onClick={() => copy(inviteUrl(i.code))}>
                Copy link
              </button>
              <button type="button" className="danger" onClick={() => setRevoking(i)}>
                Revoke
              </button>
            </div>
            <QrCode
              text={inviteUrl(i.code)}
              label={`QR code for the invite to ${inventory.name}`}
            />
          </li>
        ))}
      </ul>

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
    </>
  )
}
