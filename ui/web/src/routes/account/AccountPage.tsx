import { Link } from '@tanstack/react-router'
import { Fragment, useState } from 'react'

import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import type { InventorySummary } from '@/api/types'
import { useSession } from '@/auth/useSession'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'
import { useInventories } from '@/routes/inventories/useInventories'

import { useChangePassword, useDeleteMe, useUpdateMe } from './useAccount'

/** One inventory a `last_owner` refusal named: the id it carried, and the name if it resolves. */
interface LastOwner {
  id: string
  /** `null` for an id the account's own list does not hold -- a list that has not loaded yet. */
  name: string | null
}

/**
 * The inventories a 409 `last_owner` was about.
 *
 * Account deletion is the one refusal that can name SEVERAL inventories at once -- the members
 * screen's can only ever mean the one it is showing -- so this reads `details.inventory_ids`
 * rather than branching on the code alone. The ids are resolved against the account's own list,
 * because a uuid tells the reader nothing about which inventory to go and fix. The id is kept
 * beside the name: it is what the link to that inventory is built from.
 */
function lastOwnerOf(error: ApiError | null, list: InventorySummary[]): LastOwner[] | null {
  if (error === null || error.code !== 'last_owner') return null
  const ids = error.objectDetail()?.['inventory_ids']
  if (!Array.isArray(ids)) return []
  return ids.map((raw) => {
    const id = String(raw)
    return { id, name: list.find((i) => i.id === id)?.name ?? null }
  })
}

/**
 * The refusal, with each named inventory a link to the screen where it can be answered --
 * web-design section 6.2: "when `details` carries ids they render as links". Being told to go and
 * make somebody else an owner somewhere, and given no way to get there, is half an instruction.
 *
 * An id the account's own list does not hold stays plain text. The route would build an href
 * happily enough, but nothing here says the reader is a member of that inventory, and a link that
 * lands on a 404 is worse than a bare id.
 */
function LastOwnerNote({ entries }: { entries: LastOwner[] }) {
  // `last_owner` with no `inventory_ids` at all: there is a rule to state and nothing to point at.
  if (entries.length === 0) {
    return (
      <p className="fieldError" role="alert">
        An inventory always has to keep at least one owner. Make somebody else an owner, then try
        again.
      </p>
    )
  }
  const pronoun = entries.length === 1 ? 'it' : 'them'
  return (
    <p className="fieldError" role="alert">
      You are the only owner of{' '}
      {entries.map((e, i) => (
        <Fragment key={e.id}>
          {i === 0 ? null : ', '}
          {e.name === null ? (
            e.id
          ) : (
            <Link to="/inv/$inv" params={{ inv: e.id }}>
              {e.name}
            </Link>
          )}
        </Fragment>
      ))}
      . Make somebody else an owner there, or delete {pronoun}, then try again.
    </p>
  )
}

export function AccountPage({ onDeleted }: { onDeleted: () => void }) {
  const session = useSession()
  const inventories = useInventories()
  const updateMe = useUpdateMe()
  const changePassword = useChangePassword()
  const deleteMe = useDeleteMe()
  const toast = useToast()

  const [displayName, setDisplayName] = useState('')
  const [seeded, setSeeded] = useState<string | undefined>(undefined)
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [mismatch, setMismatch] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [deletePassword, setDeletePassword] = useState('')

  /**
   * The form is seeded from the session during render, not from an effect: an effect that
   * setStates paints the empty field first and then replaces it, and `react-hooks/set-state-in-
   * effect` refuses it. Seeding is keyed on the value itself, so a background refetch that
   * answers the same name does NOT overwrite what the reader is halfway through typing -- only
   * a name that actually changed on the server (or the first one to arrive) re-seeds.
   */
  const serverName = session.data?.display_name
  if (serverName !== undefined && serverName !== seeded) {
    setSeeded(serverName)
    setDisplayName(serverName)
  }

  const email = session.data?.email
  const nameErrors = useFieldErrors(updateMe.error)
  const pwErrors = useFieldErrors(changePassword.error)
  const pwErr = changePassword.error === null ? null : toApiError(changePassword.error)
  /**
   * A wrong current password is a **401 invalid_credentials**, and 401 is the code this app
   * treats everywhere else as signed out. Here that would mean mistyping your own password logs
   * you out -- so this one code is answered on the field rather than as a failure of the page.
   */
  const wrongCurrent = pwErr?.code === 'invalid_credentials'
  // `DELETE /me` checks the password the same way `POST /me/password` does and answers the same
  // 401 invalid_credentials (verified against staging). It belongs on the field for the same
  // reason: a mistyped password is a typo, not a failure of the account.
  const wrongDeletePassword = deleteMe.error?.code === 'invalid_credentials'
  const lastOwner = lastOwnerOf(deleteMe.error, inventories.data ?? [])
  /**
   * The word the delete dialog makes the reader type: the account's own email, because nothing
   * else on this screen is as specific to the one account being destroyed. Spread as props
   * rather than passed as one, because `confirmWord?: string` does not take undefined under
   * `exactOptionalPropertyTypes`, and the session may not have loaded yet.
   */
  const confirmEmail = email === undefined ? {} : { confirmWord: email }

  return (
    <>
      <h1 tabIndex={-1}>Your account</h1>
      <p className="muted">{email}</p>

      <form
        className="accountForm"
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          updateMe.mutate(displayName, { onSuccess: () => toast('Name updated.') })
        }}
      >
        <h2>Display name</h2>
        <ErrorBanner error={nameErrors.size === 0 ? updateMe.error : null} />
        <label htmlFor="displayName">Display name</label>
        <input
          id="displayName"
          type="text"
          required
          maxLength={100}
          value={displayName}
          onChange={(e) => setDisplayName(e.target.value)}
          {...fieldAria(nameErrors, 'display_name')}
        />
        <FieldError errors={nameErrors} field="display_name" />
        <button type="submit" disabled={updateMe.isPending}>
          {updateMe.isPending ? 'Saving…' : 'Save'}
        </button>
        <p className="hint">
          This is what other members of an inventory see. Your email cannot be changed.
        </p>
      </form>

      <form
        className="accountForm"
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (next !== confirm) {
            // Local only: the API has no confirmation field, so a mismatch must not produce a
            // request at all.
            setMismatch(true)
            return
          }
          setMismatch(false)
          changePassword.mutate(
            { currentPassword: current, newPassword: next },
            {
              onSuccess: () => {
                // Never leave a typed password sitting in the DOM after a successful change.
                setCurrent('')
                setNext('')
                setConfirm('')
                toast('Password changed.')
              },
            },
          )
        }}
      >
        <h2>Password</h2>
        <ErrorBanner error={pwErrors.size === 0 && !wrongCurrent ? changePassword.error : null} />

        <label htmlFor="currentPassword">Current password</label>
        <input
          id="currentPassword"
          type="password"
          autoComplete="current-password"
          required
          value={current}
          onChange={(e) => setCurrent(e.target.value)}
          {...(wrongCurrent
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-current' }
            : fieldAria(pwErrors, 'current_password'))}
        />
        {wrongCurrent ? (
          <p className="fieldError" id="err-current">
            That is not your current password.
          </p>
        ) : (
          <FieldError errors={pwErrors} field="current_password" />
        )}

        <label htmlFor="newPassword">New password</label>
        <input
          id="newPassword"
          type="password"
          autoComplete="new-password"
          required
          minLength={8}
          maxLength={128}
          value={next}
          onChange={(e) => setNext(e.target.value)}
          {...fieldAria(pwErrors, 'new_password')}
        />
        <FieldError errors={pwErrors} field="new_password" />
        <p className="hint">8 to 128 characters.</p>

        <label htmlFor="confirmPassword">Repeat the new password</label>
        <input
          id="confirmPassword"
          type="password"
          autoComplete="new-password"
          required
          value={confirm}
          onChange={(e) => setConfirm(e.target.value)}
          aria-invalid={mismatch ? 'true' : undefined}
          aria-describedby={mismatch ? 'err-confirm' : undefined}
        />
        {mismatch ? (
          <p className="fieldError" id="err-confirm">
            The two new passwords do not match.
          </p>
        ) : null}

        <button type="submit" disabled={changePassword.isPending}>
          {changePassword.isPending ? 'Changing…' : 'Change password'}
        </button>
        {/* What a password change does and does not do, because the difference matters: it
            revokes every OTHER token and keeps this one, so it does not evict whoever is on
            the device you are worried about until you say which device. */}
        <p className="hint">
          Changing it signs every other device out and keeps this one. To sign out one device in
          particular, revoke its token on <Link to="/account/tokens">Signed-in devices</Link>.
        </p>
      </form>

      <section className="dangerZone">
        <h2>Delete your account</h2>
        {/* What the API actually does, which is not what a "delete everything" reading would
            suggest: `DELETE /me` removes the account, its tokens, its memberships and the
            invites it sent, and it is REFUSED with 409 last_owner while the account is the only
            owner of an inventory. No inventory is ever deleted by this button. */}
        <p>
          Your account goes, with its tokens, its memberships and the invites you sent. Inventories
          with another owner stay, and you are removed from them. This cannot be undone.
        </p>
        <p>
          Deletion is refused while you are the only owner of an inventory: make somebody else an
          owner there, or delete that inventory, first.
        </p>
        <button type="button" className="danger" onClick={() => setDeleting(true)}>
          Delete my account
        </button>
      </section>

      <ConfirmDialog
        open={deleting}
        title="Delete your account"
        body={
          <>
            <p>This is permanent.</p>
            <label htmlFor="deletePassword">Your password</label>
            <input
              id="deletePassword"
              className="accountPasswordInput"
              type="password"
              autoComplete="current-password"
              value={deletePassword}
              onChange={(e) => setDeletePassword(e.target.value)}
              aria-invalid={wrongDeletePassword ? 'true' : undefined}
              aria-describedby={wrongDeletePassword ? 'err-delete-password' : undefined}
            />
            {wrongDeletePassword ? (
              <p className="fieldError" id="err-delete-password">
                That is not your password.
              </p>
            ) : null}
            {lastOwner === null ? null : <LastOwnerNote entries={lastOwner} />}
          </>
        }
        {...confirmEmail}
        confirmLabel="Delete account"
        destructive
        busy={deleteMe.isPending}
        error={lastOwner === null && !wrongDeletePassword ? deleteMe.error : null}
        onCancel={() => {
          setDeleting(false)
          setDeletePassword('')
          // A mutation error outlives the dialog that produced it, so without this the next
          // dialog opens already showing the previous attempt's banner and request id.
          deleteMe.reset()
        }}
        onConfirm={() =>
          deleteMe.mutate(deletePassword, {
            onSuccess: () => {
              setDeletePassword('')
              onDeleted()
            },
          })
        }
      />
    </>
  )
}
