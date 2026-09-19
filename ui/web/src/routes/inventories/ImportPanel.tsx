import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useRef, useState } from 'react'

import { useToast } from '@/components/Toasts'

import * as copy from './importCopy'
import { useImportInventory } from './useImportInventory'

/**
 * Import beside Create, on the page where inventories are made.
 *
 * It does not belong on an inventory's Settings screen: that screen reads `useInventory()` from
 * a context that throws without an inventory scope, and an import produces a DIFFERENT
 * inventory -- a panel titled for this one would be the wrong promise. This is also the
 * first-run restore case, reachable with no inventory at all.
 */
export function ImportPanel() {
  const navigate = useNavigate()
  const toast = useToast()
  const input = useRef<HTMLInputElement>(null)
  const [file, setFile] = useState<File | null>(null)
  const run = useImportInventory()

  function onSubmit() {
    if (file === null) return
    run.mutate(file, {
      onSuccess: (made) => {
        toast(copy.done(made.inventory.name, made.items, made.photos))
        void navigate({ to: '/inv/$inv', params: { inv: made.inventory.id } })
      },
    })
  }

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)" maw={480}>
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {copy.TITLE}
        </Title>
        <Text c="dimmed">{copy.HELPER}</Text>
        <Text c="dimmed" fz="sm">
          {copy.MEMBERS_NOTE}
        </Text>

        {/* `ImagePicker`'s pattern, for `ImagePicker`'s reasons: Mantine's `FileInput` renders a
            button and no `<input>` at all, so there is nothing for `userEvent.upload` -- or for
            a password manager, or for a keyboard -- to reach. A real input, clipped rather than
            hidden so it keeps its place in the tab order, labelled by the visible button. */}
        <div className="fileInputWrap">
          <Button component="label" htmlFor="importFile" variant="default" disabled={run.isPending}>
            {copy.PICK}
          </Button>
          <input
            id="importFile"
            className="fileInput"
            ref={input}
            type="file"
            accept=".zip,application/zip"
            disabled={run.isPending}
            onChange={(e) => setFile(e.target.files?.[0] ?? null)}
          />
        </div>

        {file === null ? (
          <Text fz="sm" c="dimmed">
            {copy.CANCELLED}
          </Text>
        ) : (
          <Text fz="sm">{file.name}</Text>
        )}

        <Group>
          <Button
            onClick={onSubmit}
            disabled={file === null || run.isPending}
            loading={run.isPending}
          >
            {run.isPending ? copy.BUSY : copy.ACTION}
          </Button>
        </Group>

        {/* The app's only other polite live region is the toasts (`QrScanner.tsx`'s comment).
            This one is mounted only while the request is in flight, which is exactly when no
            toast can be showing, and is gone the moment the mutation settles. */}
        {run.isPending ? <Text role="status">{copy.WORKING}</Text> : null}

        {/* Deliberately not `ErrorBanner`: that renders `error.message`, the API's own words
            about an archive entry, and this panel's whole point is the one sentence. */}
        {run.error === null ? null : (
          <Alert role="alert" color="red" variant="light">
            {copy.importFailure(run.error)}
          </Alert>
        )}
      </Stack>
    </Paper>
  )
}
