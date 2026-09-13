import { Button, Group, Paper, Stack, Text, TextInput, Title } from '@mantine/core'
import { useState } from 'react'

import { useInventory } from '@/api/roles'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'

import { useDeleteInventory, useRenameInventory } from './useInventories'

export function SettingsPage({ onDeleted }: { onDeleted: () => void }) {
  const { inventory, caps } = useInventory()
  const rename = useRenameInventory(inventory.id)
  const del = useDeleteInventory()
  const toast = useToast()
  const [name, setName] = useState(inventory.name)
  const [confirming, setConfirming] = useState(false)
  const errors = useFieldErrors(rename.error)

  if (!caps.admin) {
    return (
      <Stack gap="sm">
        <Title order={1} tabIndex={-1}>
          {inventory.name}
        </Title>
        <Text>Only an owner can change or delete this inventory.</Text>
        <Text c="dimmed">You are {inventory.role} here.</Text>
      </Stack>
    )
  }

  return (
    <Stack gap="lg">
      <Title order={1} tabIndex={-1}>
        {inventory.name} settings
      </Title>

      <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)" maw={480}>
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            rename.mutate(name, { onSuccess: (u) => toast(`Renamed to ${u.name}.`) })
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              Name
            </Title>
            <ErrorBanner error={errors.size === 0 ? rename.error : null} />
            <div>
              <TextInput
                id="invName"
                label="Name"
                type="text"
                required
                maxLength={100}
                value={name}
                onChange={(e) => setName(e.target.value)}
                {...fieldError(errors, 'name')}
              />
            </div>
            <Group>
              <Button type="submit" disabled={rename.isPending} loading={rename.isPending}>
                {rename.isPending ? 'Saving…' : 'Save'}
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>

      <DangerZone title="Danger zone">
        <Text>
          Deleting removes every item, tag, photo and invite in this inventory, for every member. It
          cannot be undone and the trash does not hold it.
        </Text>
        <Group>
          <Button type="button" color="danger" onClick={() => setConfirming(true)}>
            Delete this inventory
          </Button>
        </Group>
      </DangerZone>

      <ConfirmDialog
        open={confirming}
        title={`Delete ${inventory.name}`}
        body="Every item, tag, photo and invite goes with it, for every member. This cannot be undone."
        confirmWord={inventory.name}
        confirmLabel="Delete inventory"
        destructive
        busy={del.isPending}
        error={del.error}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          del.mutate(inventory.id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`Deleted ${inventory.name}.`)
              onDeleted()
            },
          })
        }
      />
    </Stack>
  )
}
