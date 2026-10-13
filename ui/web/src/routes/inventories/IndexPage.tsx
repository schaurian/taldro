import {
  Button,
  Card,
  Group,
  Paper,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useState } from 'react'

import { inventoryLine } from '@/api/roles'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { DemoLock } from '@/demo/DemoLock'

import { ImportPanel } from './ImportPanel'
import { useCreateInventory, useInventories } from './useInventories'

export function IndexPage() {
  const list = useInventories()
  const create = useCreateInventory()
  const [name, setName] = useState('')
  const errors = useFieldErrors(create.error)

  return (
    <Stack gap="lg">
      <Title order={1} tabIndex={-1}>
        Your inventories
      </Title>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      {list.isSuccess && list.data.length === 0 ? (
        <EmptyState
          title="No inventories yet"
          body="Create one, or join someone else's with a code."
        />
      ) : null}

      {/* One column on a phone, as many as fit on anything wider. `SimpleGrid` as the `<ul>`,
          so the list semantics survive the layout. */}
      <SimpleGrid
        component="ul"
        cols={{ base: 1, xs: 2, md: 3 }}
        spacing="md"
        p={0}
        style={{ listStyle: 'none' }}
      >
        {(list.data ?? []).map((i) => (
          <Card
            component="li"
            key={i.id}
            withBorder
            radius="md"
            padding="md"
            bg="var(--taldro-surface)"
          >
            <Stack gap={4}>
              <AnchorLink to="/inv/$inv" params={{ inv: i.id }} fw={650} fz="lg">
                {i.name}
              </AnchorLink>
              {/* `InventoriesScreen.kt::inventoryLine`: the role as a WORD, and the singular
                  at one -- this line read "owner · 1 items". */}
              <Text size="sm" c="dimmed">
                {inventoryLine(i)}
              </Text>
            </Stack>
          </Card>
        ))}
      </SimpleGrid>

      <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)" maw={480}>
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            create.mutate(name, { onSuccess: () => setName('') })
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              New inventory
            </Title>
            <ErrorBanner error={errors.size === 0 ? create.error : null} />
            <div>
              <TextInput
                id="newInv"
                label="New inventory name"
                type="text"
                required
                maxLength={100}
                value={name}
                onChange={(e) => setName(e.target.value)}
                {...fieldError(errors, 'name')}
              />
            </div>
            <Group>
              <DemoLock>
                <Button
                  type="submit"
                  disabled={create.isPending || name.trim() === ''}
                  loading={create.isPending}
                >
                  {create.isPending ? 'Creating…' : 'Create'}
                </Button>
              </DemoLock>
            </Group>
          </Stack>
        </form>
      </Paper>

      {/* Beside creating, because both make an inventory and a restore is the first-run case.
          `/inv/$inv/settings` is where Export lives and is deliberately NOT where this goes:
          an import makes a DIFFERENT inventory than the one that screen is titled for. */}
      <ImportPanel />
    </Stack>
  )
}
