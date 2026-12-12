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
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { inventoryLine, roleWord } from '@/api/roles'
import { useAcceptInvite, useInvitePreview } from '@/auth/useInvite'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { DemoLock } from '@/demo/DemoLock'
import { lastInventory } from '@/lib/lastInventory'
import { useDebounced } from '@/lib/useDebounced'

import { ImportPanel } from './ImportPanel'
import { useCreateInventory, useInventories } from './useInventories'

export function IndexPage() {
  const list = useInventories()
  const last = lastInventory()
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
        {(list.data ?? []).map((i) => {
          // `InventoriesScreen.kt`: the inventory the reader is in carries a checkmark and a
          // heavier ink border; every card is one target, its name in the ink at 600 rather than a
          // big underlined teal link (design review r2).
          const current = i.id === last
          return (
            <Card
              component="li"
              key={i.id}
              withBorder
              radius="lg"
              padding="md"
              bg="var(--card)"
              className="taldro-tile"
              style={current ? { borderColor: 'var(--foreground)', borderWidth: 2 } : undefined}
            >
              <Group gap="sm" wrap="nowrap">
                {current ? <Check /> : null}
                <Stack gap={2} style={{ minWidth: 0 }}>
                  <AnchorLink
                    to="/inv/$inv"
                    params={{ inv: i.id }}
                    fw={600}
                    fz="lg"
                    underline="never"
                    c="var(--foreground)"
                    className="taldro-stretch"
                    {...(current ? { 'aria-current': 'true' as const } : {})}
                  >
                    {i.name}
                  </AnchorLink>
                  {/* `InventoriesScreen.kt::inventoryLine`: the role as a WORD, and the singular
                      at one -- this line read "owner · 1 items". */}
                  <Text size="sm" c="dimmed">
                    {inventoryLine(i)}
                  </Text>
                </Stack>
              </Group>
            </Card>
          )
        })}
      </SimpleGrid>

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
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

      <JoinPanel />

      {/* Beside creating, because both make an inventory and a restore is the first-run case.
          `/inv/$inv/settings` is where Export lives and is deliberately NOT where this goes:
          an import makes a DIFFERENT inventory than the one that screen is titled for. */}
      <ImportPanel />
    </Stack>
  )
}

/**
 * **Join with a code** (`InventoriesScreen.kt`, `InventoriesViewModel.join`): somebody handed this
 * reader an invite code rather than a link. The box previews what the code opens -- "Garage · Can
 * edit", the apps' line -- once typing settles, and Join accepts it and opens the inventory. A
 * link (`/invite/<code>`) still lands on the invite page; this is the same two requests for a code
 * read off a screen or a message.
 */
function JoinPanel() {
  const navigate = useNavigate()
  const [code, setCode] = useState('')
  const typed = code.trim()
  const settled = useDebounced(typed, 400)
  const preview = useInvitePreview(settled)
  const accept = useAcceptInvite()
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (typed === '') return
          accept.mutate(typed, {
            onSuccess: (summary) => {
              setCode('')
              void navigate({ to: '/inv/$inv', params: { inv: summary.id } })
            },
          })
        }}
      >
        <Stack gap="sm">
          <Title order={2} fz="lg">
            Join with a code
          </Title>
          <ErrorBanner error={accept.error ?? (settled === typed ? preview.error : null)} />
          <TextInput
            id="joinCode"
            label="Invite code"
            type="text"
            autoComplete="off"
            autoCapitalize="off"
            spellCheck={false}
            value={code}
            onChange={(e) => {
              setCode(e.target.value)
              accept.reset()
            }}
          />
          {preview.isSuccess && settled === typed ? (
            <Text size="sm" c="dimmed" data-testid="join.preview">
              {preview.data.inventory_name} · {roleWord(preview.data.role)}
            </Text>
          ) : null}
          <Group>
            <DemoLock>
              <Button
                type="submit"
                disabled={accept.isPending || typed === ''}
                loading={accept.isPending}
              >
                Join
              </Button>
            </DemoLock>
          </Group>
        </Stack>
      </form>
    </Paper>
  )
}

/** lucide `Check`: the inventory the reader is in. Decorative; `aria-current` carries it. */
function Check() {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={22}
      height={22}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2.25}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      data-icon="check"
      style={{ flex: 'none' }}
    >
      <path d="M20 6 9 17l-5-5" />
    </svg>
  )
}
