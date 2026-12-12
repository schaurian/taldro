import {
  Badge,
  Button,
  Code,
  Group,
  Paper,
  Select,
  Stack,
  Switch,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useState } from 'react'

import { useInventory } from '@/api/roles'
import type { LabelContent, Media, Printer, PrinterAgent } from '@/api/types'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ErrorText, PresenceDot, TrashIcon } from '@/routes/inventories/icons'

import * as copy from './printCopy'
import {
  reasonOf,
  useCancelAll,
  useCancelJob,
  useCreatePairing,
  useDeleteAgent,
  useDeletePrinter,
  usePrinterJobs,
  usePrinters,
  useTestPrint,
  useUpdatePrinter,
  useUsePrinter,
} from './usePrinters'

/**
 * Inventory settings › Printers (#420): pairing, the agents and their queues, the printers with
 * their media and settings, waiting labels. Owners manage; every member may look (decided question 26).
 */
export function PrintersPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const view = usePrinters(inv)
  const owner = caps.admin
  const pairing = useCreatePairing(inv)
  const printers = view.data?.printers ?? []
  const agents = view.data?.agents ?? []

  return (
    <Stack gap="md" w="100%">
      <Title order={1} tabIndex={-1}>
        {copy.PRINTERS_TITLE}
      </Title>
      <ErrorBanner error={view.error ?? pairing.error} />
      {printers.length === 0 && agents.length === 0 && view.isSuccess ? (
        <EmptyState title={copy.PRINTERS_EMPTY_TITLE} body={copy.PRINTERS_EMPTY_BODY} />
      ) : null}
      {owner ? (
        <Group>
          <Button onClick={() => pairing.mutate()} loading={pairing.isPending}>
            {copy.ADD_PRINTER}
          </Button>
        </Group>
      ) : null}
      {owner && pairing.data ? (
        <Paper withBorder radius="lg" p="md" bg="var(--card)" data-testid="printers.pairing">
          <Title order={2} fz="lg">
            {copy.PAIRING_TITLE}
          </Title>
          <Text>{copy.PAIRING_HELP}</Text>
          <Code block>{copy.pairCommand(pairing.data.api_url, pairing.data.code)}</Code>
          {pairing.data.api_url ? null : <Text c="dimmed">{copy.PAIRING_NO_URL}</Text>}
        </Paper>
      ) : null}
      {printers.map((p) => (
        <PrinterCard key={p.id} printer={p} inv={inv} owner={owner} />
      ))}
      {agents.map((a) => (
        <AgentCard key={a.id} agent={a} inv={inv} owner={owner} />
      ))}
    </Stack>
  )
}

const CONTENTS: { value: LabelContent; label: string }[] = [
  { value: 'qr_and_number', label: copy.CONTENT_QR_AND_NUMBER },
  { value: 'qr_only', label: copy.CONTENT_QR_ONLY },
  { value: 'number_only', label: copy.CONTENT_NUMBER_ONLY },
]

function PrinterCard({
  printer: p,
  inv,
  owner,
}: {
  printer: Printer
  inv: string
  owner: boolean
}) {
  const update = useUpdatePrinter(inv)
  const remove = useDeletePrinter(inv)
  const test = useTestPrint(inv)
  const [name, setName] = useState(p.name)
  const patch = (body: Parameters<typeof update.mutate>[0]['patch']) =>
    update.mutate({ id: p.id, patch: body })
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)" data-testid={`printers.printer.${p.id}`}>
      <Stack gap="xs">
        <Group justify="space-between">
          <Group gap="xs">
            <Title order={2} fz="lg">
              {p.name}
            </Title>
            {p.is_default ? (
              <Badge variant="light" tt="none">
                {copy.DEFAULT_BADGE}
              </Badge>
            ) : null}
            <Badge
              variant="light"
              color={p.online ? 'ok' : 'gray'}
              leftSection={<PresenceDot online={p.online} />}
              tt="none"
            >
              {p.online ? copy.ONLINE : copy.OFFLINE}
            </Badge>
          </Group>
          {owner && !p.is_default ? (
            <Button variant="subtle" onClick={() => patch({ is_default: true })}>
              {copy.MAKE_DEFAULT}
            </Button>
          ) : null}
        </Group>
        <ErrorBanner error={update.error ?? remove.error ?? test.error} />
        {test.error && reasonOf(test.error) === 'print_queue_full' ? (
          <ErrorText>{copy.QUEUE_FULL}</ErrorText>
        ) : null}
        {/* Unknown media is asked once: an owner gets the question as the choice's label below. */}
        {(p.media && p.media_source) || !owner ? (
          <Group gap="xs" wrap="wrap">
            <Text c="dimmed">{copy.MEDIA_LABEL}</Text>
            <Text>
              {p.media && p.media_source
                ? copy.mediaLine(p.media, p.media_source)
                : copy.MEDIA_QUESTION}
            </Text>
          </Group>
        ) : null}
        {owner && (!p.media || p.media_source === 'manual') ? (
          <MediaChoice
            value={p.manual_media ?? null}
            onChange={(m) => patch({ manual_media: m })}
          />
        ) : null}
        {p.media && !p.fits ? <ErrorText>{copy.TOO_SMALL}</ErrorText> : null}
        {owner ? (
          <>
            <TextInput
              label="Name"
              value={name}
              maxLength={100}
              onChange={(e) => setName(e.target.value)}
              onBlur={() => name.trim() !== p.name && patch({ name: name.trim() })}
            />
            <Select
              label={copy.CONTENT_LABEL}
              data={CONTENTS}
              value={p.content}
              allowDeselect={false}
              onChange={(v) => v && patch({ content: v as LabelContent })}
            />
            <Switch
              label={copy.SHOW_NAME}
              checked={p.show_name}
              onChange={(e) => patch({ show_name: e.currentTarget.checked })}
            />
            <Group>
              <Button
                variant="default"
                onClick={() => test.mutate(p.id)}
                loading={test.isPending}
                disabled={!p.fits}
              >
                {copy.TEST_PRINT}
              </Button>
              <Button
                variant="subtle"
                color="danger"
                leftSection={<TrashIcon />}
                onClick={() => remove.mutate(p.id)}
              >
                {copy.REMOVE_PRINTER}
              </Button>
            </Group>
          </>
        ) : null}
        {p.waiting > 0 ? <Jobs inv={inv} printer={p.id} owner={owner} /> : null}
      </Stack>
    </Paper>
  )
}

function MediaChoice({
  value,
  onChange,
}: {
  value: Media | null
  onChange: (m: Media | null) => void
}) {
  const current = copy.STOCKS.find(
    (s) =>
      value !== null &&
      s.media.width_mm === value.width_mm &&
      s.media.length_mm === value.length_mm,
  )
  return (
    <Select
      label={copy.MEDIA_QUESTION}
      data={copy.STOCKS.map((s) => ({ value: s.id, label: s.label }))}
      value={current?.id ?? null}
      placeholder={copy.MEDIA_OTHER}
      clearable
      onChange={(id) => onChange(copy.STOCKS.find((s) => s.id === id)?.media ?? null)}
    />
  )
}

function Jobs({ inv, printer, owner }: { inv: string; printer: string; owner: boolean }) {
  const jobs = usePrinterJobs(inv, printer)
  const cancel = useCancelJob(inv)
  const all = useCancelAll(inv)
  const waiting = (jobs.data?.jobs ?? []).filter((j) => j.state === 'waiting')
  if (waiting.length === 0) return null
  return (
    <Stack gap="xs" data-testid={`printers.jobs.${printer}`}>
      <Group justify="space-between">
        <Title order={3} fz="md">
          {copy.WAITING_JOBS}
        </Title>
        {owner ? (
          <Button variant="subtle" onClick={() => all.mutate(printer)}>
            {copy.CANCEL_ALL}
          </Button>
        ) : null}
      </Group>
      {waiting.map((j) => (
        <Group key={j.id} justify="space-between">
          <Text>{j.item_name ?? copy.TEST_PRINT}</Text>
          <Button variant="subtle" size="xs" onClick={() => cancel.mutate(j.id)}>
            {copy.CANCEL}
          </Button>
        </Group>
      ))}
    </Stack>
  )
}

function AgentCard({ agent, inv, owner }: { agent: PrinterAgent; inv: string; owner: boolean }) {
  const use = useUsePrinter(inv)
  const remove = useDeleteAgent(inv)
  return (
    <Paper
      withBorder
      radius="lg"
      p="md"
      bg="var(--card)"
      data-testid={`printers.agent.${agent.id}`}
    >
      <Stack gap="xs">
        <Group justify="space-between">
          <Text fw={600}>
            {agent.name} · taldro-print {agent.version}
          </Text>
          <Badge
            variant="light"
            color={agent.online ? 'ok' : 'gray'}
            leftSection={<PresenceDot online={agent.online} />}
            tt="none"
          >
            {agent.online ? copy.ONLINE : copy.OFFLINE}
          </Badge>
        </Group>
        <ErrorBanner error={use.error ?? remove.error} />
        {agent.queues
          .filter((q) => q.printer_id === null)
          .map((q) => (
            <Group key={q.queue} justify="space-between" data-testid={`printers.queue.${q.queue}`}>
              <Text>
                {q.queue}
                {q.make_model ? ` · ${q.make_model}` : ''}
              </Text>
              {owner ? (
                <Button
                  variant="default"
                  size="xs"
                  onClick={() => use.mutate({ agent_id: agent.id, queue: q.queue })}
                >
                  {copy.USE_PRINTER}
                </Button>
              ) : null}
            </Group>
          ))}
        {owner ? (
          <Group>
            <Button
              variant="subtle"
              color="danger"
              leftSection={<TrashIcon />}
              onClick={() => remove.mutate(agent.id)}
            >
              {copy.REMOVE_AGENT}
            </Button>
          </Group>
        ) : null}
      </Stack>
    </Paper>
  )
}
