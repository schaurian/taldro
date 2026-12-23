import {
  Button,
  Code,
  Group,
  Modal,
  NativeSelect,
  Stack,
  Switch,
  Text,
  TextInput,
} from '@mantine/core'
import { useQueryClient } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import {
  COPIED,
  COPY,
  COPY_FAILED,
  CREATE_TOKEN,
  CREATE_TOKEN_BUSY,
  CREATE_TOKEN_TITLE,
  TOKEN_DONE,
  TOKEN_EXPIRY_30,
  TOKEN_EXPIRY_90,
  TOKEN_EXPIRY_365,
  TOKEN_EXPIRY_LABEL,
  TOKEN_EXPIRY_NEVER,
  TOKEN_NAME_HELP,
  TOKEN_NAME_LABEL,
  TOKEN_NAME_TAKEN,
  TOKEN_READ_ONLY_HELP,
  TOKEN_READ_ONLY_LABEL,
  TOKEN_SECRET_LABEL,
  TOKEN_SECRET_ONCE,
  tokenFailure,
} from '@/auth/copy'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'
import { copyToClipboard } from '@/lib/clipboard'
import { CircleAlert, TriangleAlert, inline } from '@/components/icons'

import { CREATE_TOKEN_MUTATION, useCreateToken } from './useAccount'

/** `never` is the ABSENCE of the field, not a value of it. See `useCreateToken`. */
type Expiry = 'never' | '30' | '90' | '365'

/**
 * A form, not a confirmation, so it is a Mantine `Modal` of its own rather than `ConfirmDialog`.
 *
 * It has two states and they never overlap: the form, and the secret. Once the token exists the
 * form is gone -- a second Create from the same dialog would mint a token nobody asked for -- and
 * the secret is shown with a copy control and the sentence that says it will not be shown again.
 *
 * The secret lives in this component's mutation result and NOWHERE else: not in a query key, not
 * in a toast, not in page storage, and not past the close, which resets the mutation.
 */
export function CreateTokenDialog({
  open,
  onClose,
}: {
  open: boolean
  onClose: () => void
}): ReactNode {
  // The mutation is held HERE, not in `Body`, so that every way out of the dialog can forget it.
  const create = useCreateToken()
  const qc = useQueryClient()

  /**
   * The one exit. A dialog has five: Done, Cancel, the header's X, Escape, and a click on the
   * overlay -- and Mantine drives the last three itself by calling `onClose`. Wired straight to
   * the caller's `onClose`, those three skipped the forgetting entirely.
   *
   * It takes both halves. `reset` drops the mutation's data and error from THIS component, so a
   * reopened dialog starts from an empty form rather than from the last token -- but it only
   * detaches the observer: the mutation stays in the `MutationCache`, `state.data` and the secret
   * in it, until garbage collection five minutes later, reachable from anything holding the
   * QueryClient. So the mutation is taken out of the cache as well, by its key, which is the only
   * thing that makes "the dialog forgot the secret" true of the process and not just of the
   * screen.
   */
  const close = () => {
    create.reset()
    const cache = qc.getMutationCache()
    for (const mutation of cache.findAll({ mutationKey: CREATE_TOKEN_MUTATION })) {
      cache.remove(mutation)
    }
    onClose()
  }

  return (
    <Modal
      opened={open}
      onClose={close}
      title={CREATE_TOKEN_TITLE}
      centered
      radius="lg"
      padding="lg"
      // No enter transition, for the reason `ConfirmDialog` documents: every caller and every
      // test reaches for a control in the same tick as the click that opened the dialog.
      transitionProps={{ duration: 0 }}
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      {/* Mounted only while open, so the typed name and the chosen expiry reset with the dialog
          itself, and no effect has to reach back into state. The secret is not among them: the
          mutation that holds it outlives this unmount, and `close` is what forgets it. */}
      {open ? <Body create={create} onClose={close} /> : null}
    </Modal>
  )
}

function Body({
  create,
  onClose,
}: {
  create: ReturnType<typeof useCreateToken>
  onClose: () => void
}) {
  const toast = useToast()
  const [name, setName] = useState('')
  const [expiry, setExpiry] = useState<Expiry>('never')
  const [readOnly, setReadOnly] = useState(false)

  const errors = useFieldErrors(create.error)
  const err = create.error === null ? null : toApiError(create.error)
  const ours = err === null ? null : tokenFailure(err)
  const nameTaken = ours === TOKEN_NAME_TAKEN
  // No `err !== null` in front: with no error the banner is `err`, which is null anyway.
  const banner = ours === null && errors.size === 0 ? err : null

  const made = create.data
  if (made !== undefined) {
    return (
      <Stack gap="sm">
        <Text size="sm" c="dimmed">
          {TOKEN_SECRET_LABEL}
        </Text>
        {/* `Code`, with `overflowWrap` so a 40-character secret wraps rather than overflowing --
            the same treatment `InvitesPage` gives an invite URL. It is selectable text, so a
            browser with no Clipboard API still has a way to take it. */}
        <Code style={{ overflowWrap: 'anywhere' }}>{made.token}</Code>
        <Text size="sm" fw={600}>
          <TriangleAlert style={inline} />
          {TOKEN_SECRET_ONCE}
        </Text>
        <Group justify="flex-end" gap="sm">
          <Button
            type="button"
            variant="default"
            onClick={() =>
              void copyToClipboard(made.token).then(
                () => toast(COPIED),
                () => toast(COPY_FAILED, 'error'),
              )
            }
          >
            {COPY}
          </Button>
          <Button type="button" onClick={onClose}>
            {TOKEN_DONE}
          </Button>
        </Group>
      </Stack>
    )
  }

  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault()
        create.mutate({
          name,
          expiresInDays: expiry === 'never' ? null : Number(expiry),
          readOnly,
        })
      }}
    >
      <Stack gap="sm">
        <ErrorBanner error={banner} />
        {ours === null || nameTaken ? null : (
          <Text size="sm" c="danger" role="alert">
            <CircleAlert style={inline} />
            {ours}
          </Text>
        )}

        <div>
          <TextInput
            id="tokenName"
            label={TOKEN_NAME_LABEL}
            type="text"
            required
            maxLength={64}
            value={name}
            onChange={(e) => setName(e.target.value)}
            {...(nameTaken ? codeError(true, TOKEN_NAME_TAKEN) : fieldError(errors, 'name'))}
          />
          <Text size="sm" c="dimmed" mt={4}>
            {TOKEN_NAME_HELP}
          </Text>
        </div>

        <NativeSelect
          id="tokenExpiry"
          label={TOKEN_EXPIRY_LABEL}
          value={expiry}
          onChange={(e) => setExpiry(e.target.value as Expiry)}
          data={[
            { value: 'never', label: TOKEN_EXPIRY_NEVER },
            { value: '30', label: TOKEN_EXPIRY_30 },
            { value: '90', label: TOKEN_EXPIRY_90 },
            { value: '365', label: TOKEN_EXPIRY_365 },
          ]}
        />

        <div>
          <Switch
            checked={readOnly}
            onChange={(e) => setReadOnly(e.currentTarget.checked)}
            label={TOKEN_READ_ONLY_LABEL}
          />
          <Text size="sm" c="dimmed" mt={4}>
            {TOKEN_READ_ONLY_HELP}
          </Text>
        </div>

        <Group justify="flex-end" gap="sm">
          <Button type="button" variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" disabled={create.isPending} loading={create.isPending}>
            {create.isPending ? CREATE_TOKEN_BUSY : CREATE_TOKEN}
          </Button>
        </Group>
      </Stack>
    </form>
  )
}
