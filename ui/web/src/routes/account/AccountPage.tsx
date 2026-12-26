import { Button, Group, PasswordInput, Paper, Stack, Text, TextInput, Title } from '@mantine/core'
import { Fragment, useState } from 'react'

import { AiSettings } from '@/ai/AiSettings'
import type { ApiError } from '@/api/errors'
import type { InventorySummary } from '@/api/types'
import { useSession } from '@/auth/useSession'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FeedbackLink } from '@/components/FeedbackLink'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { LegalLinks } from '@/components/LegalLinks'
import { useToast } from '@/components/Toasts'
import { AnchorLink } from '@/components/links'
import { AppearanceCard } from '@/routes/account/AppearanceCard'
import { BackupCard } from '@/routes/account/BackupCard'
import { EmailCard } from '@/routes/account/EmailCard'
import { DemoLock } from '@/demo/DemoLock'
import { RemindersCard } from '@/reminders/RemindersCard'
import { useInventories } from '@/routes/inventories/useInventories'
import { CircleAlert, Trash2, inline } from '@/components/icons'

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
      <Text size="sm" c="danger" role="alert">
        <CircleAlert style={inline} />
        An inventory always has to keep at least one owner. Make somebody else an owner, then try
        again.
      </Text>
    )
  }
  const pronoun = entries.length === 1 ? 'it' : 'them'
  return (
    <Text size="sm" c="danger" role="alert">
      <CircleAlert style={inline} />
      You are the only owner of{' '}
      {entries.map((e, i) => (
        <Fragment key={e.id}>
          {i === 0 ? null : ', '}
          {e.name === null ? (
            e.id
          ) : (
            <AnchorLink to="/inv/$inv" params={{ inv: e.id }} size="sm">
              {e.name}
            </AnchorLink>
          )}
        </Fragment>
      ))}
      . Make somebody else an owner there, or delete {pronoun}, then try again.
    </Text>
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
  /** The app's `displayNameDirty`: something to save only once the trimmed name differs. */
  const nameDirty = serverName !== undefined && displayName.trim() !== serverName
  /** The app's `passwordDirty`: anything typed into the password boxes. */
  const passwordDirty = current !== '' || next !== '' || confirm !== ''
  const nameErrors = useFieldErrors(updateMe.error)
  const pwErrors = useFieldErrors(changePassword.error)
  /**
   * A wrong current password is a **401 invalid_credentials**, and 401 is the code this app
   * treats everywhere else as signed out. Here that would mean mistyping your own password logs
   * you out -- so this one code is answered on the field rather than as a failure of the page.
   */
  const wrongCurrent = changePassword.error?.code === 'invalid_credentials'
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
    <Stack gap="lg" w="100%">
      <Stack gap={4}>
        <Title order={1} tabIndex={-1}>
          Your account
        </Title>
        <Text c="dimmed">{email}</Text>
      </Stack>

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            updateMe.mutate(displayName, { onSuccess: () => toast('Name updated.') })
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              Display name
            </Title>
            <ErrorBanner error={nameErrors.size === 0 ? updateMe.error : null} />
            <div>
              <TextInput
                id="displayName"
                label="Display name"
                type="text"
                required
                maxLength={100}
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                {...fieldError(nameErrors, 'display_name')}
              />
            </div>
            <Group>
              {/* Live only once the name differs from the saved one, as in the app
                  (`SettingsUiState.displayNameDirty`): a filled button over an unchanged field
                  offered a save that would change nothing. */}
              <Button
                type="submit"
                disabled={!nameDirty || updateMe.isPending}
                loading={updateMe.isPending}
              >
                {updateMe.isPending ? 'Saving…' : 'Save name'}
              </Button>
            </Group>
            <Text size="sm" c="dimmed">
              This is what other members of an inventory see.
            </Text>
          </Stack>
        </form>
      </Paper>

      <EmailCard />

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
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
                  // `SettingsScreen.kt:389`: what the change DID, not that it happened. The
                  // standing paragraph below says it in advance; this says it afterwards.
                  toast('Password changed — your other devices were signed out')
                },
              },
            )
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              Password
            </Title>
            <ErrorBanner
              error={pwErrors.size === 0 && !wrongCurrent ? changePassword.error : null}
            />

            <div>
              <PasswordInput
                id="currentPassword"
                label="Current password"
                autoComplete="current-password"
                // See `SignInPage`: never the word "password" in a control's own name, so the
                // three fields on this screen keep unambiguous ones.
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                required
                value={current}
                onChange={(e) => setCurrent(e.target.value)}
                {...(wrongCurrent
                  ? codeError(true, 'That is not your current password.')
                  : fieldError(pwErrors, 'current_password'))}
              />
            </div>

            <div>
              <PasswordInput
                id="newPassword"
                label="New password"
                autoComplete="new-password"
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                required
                minLength={8}
                maxLength={128}
                value={next}
                onChange={(e) => setNext(e.target.value)}
                {...fieldError(pwErrors, 'new_password')}
              />
              <Text size="sm" c="dimmed" mt={4}>
                8 to 128 characters.
              </Text>
            </div>

            <div>
              <PasswordInput
                id="confirmPassword"
                label="Repeat the new password"
                autoComplete="new-password"
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                required
                value={confirm}
                onChange={(e) => setConfirm(e.target.value)}
                {...codeError(mismatch, 'The two new passwords do not match.')}
              />
            </div>

            <Group>
              <DemoLock>
                <Button
                  type="submit"
                  disabled={!passwordDirty || changePassword.isPending}
                  loading={changePassword.isPending}
                >
                  {changePassword.isPending ? 'Changing…' : 'Change password'}
                </Button>
              </DemoLock>
            </Group>
            {/* What a password change does and does not do, because the difference matters: it
                revokes every OTHER token and keeps this one, so it does not evict whoever is on
                the device you are worried about until you say which device. */}
            <Text size="sm" c="dimmed">
              Changing it signs every other device out and keeps this one. To sign out one device in
              particular, revoke it on{' '}
              <AnchorLink to="/account/tokens" size="sm">
                Devices
              </AnchorLink>
              .
            </Text>
          </Stack>
        </form>
      </Paper>

      <AiSettings />

      <RemindersCard />

      {/* After the account's own cards, as on the app's Account screen (review r2): name, email,
          password, AI, appearance, then the danger zone -- one order on both clients. */}
      <AppearanceCard />

      {/* The operator's only (scheduled backups spec, B7); nobody else gets a card at all. */}
      <BackupCard />

      <DangerZone title="Delete your account">
        {/* What the API actually does, which is not what a "delete everything" reading would
            suggest: `DELETE /me` removes the account, its tokens, its memberships and the
            invites it sent, and it is REFUSED with 409 last_owner while the account is the only
            owner of an inventory. No inventory is ever deleted by this button. */}
        <Text>
          Your account goes, with its tokens, its memberships and the invites you sent. Inventories
          with another owner stay, and you are removed from them. This cannot be undone.
        </Text>
        <Text>
          Deletion is refused while you are the only owner of an inventory: make somebody else an
          owner there, or delete that inventory, first.
        </Text>
        <DemoLock>
          {/* The spec's destructive INLINE button (§3): red text and a bin on no fill. The filled
              red is the confirm dialog's own, one press further on. */}
          <Button
            type="button"
            variant="subtle"
            color="danger"
            leftSection={<Trash2 />}
            onClick={() => setDeleting(true)}
          >
            Delete my account
          </Button>
        </DemoLock>
      </DangerZone>

      <FeedbackLink />
      <LegalLinks />

      <ConfirmDialog
        open={deleting}
        title="Delete your account"
        body={
          <Stack gap="sm">
            <Text>This is permanent.</Text>
            <div>
              <PasswordInput
                id="deletePassword"
                label="Your password"
                autoComplete="current-password"
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                value={deletePassword}
                onChange={(e) => setDeletePassword(e.target.value)}
                {...codeError(wrongDeletePassword, 'That is not your password.')}
              />
            </div>
            {lastOwner === null ? null : <LastOwnerNote entries={lastOwner} />}
          </Stack>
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
    </Stack>
  )
}
