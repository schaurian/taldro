import { Button, Group, Paper, Select, Stack, Switch, Text } from '@mantine/core'
import { useState } from 'react'

import type { LabelContent } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ErrorText } from '@/routes/inventories/icons'

import * as copy from './printCopy'
import { reasonOf, usePrintItem, usePrinters } from './usePrinters'

/**
 * **Send to <printer>** beside the A4 sheet (decided question 23): one `print` per item on the
 * chosen printer, with this print's content, **Show name** and **Large**.
 */
export function SendToPanel({ inv, items }: { inv: string; items: string[] }) {
  const printers = usePrinters(inv).data?.printers ?? []
  const print = usePrintItem(inv)
  const initial = printers.find((p) => p.is_default) ?? printers[0]
  const [printerId, setPrinterId] = useState<string | null>(null)
  const chosen = printers.find((p) => p.id === printerId) ?? initial
  const [content, setContent] = useState<LabelContent | null>(null)
  const [showName, setShowName] = useState<boolean | null>(null)
  const [large, setLarge] = useState(false)
  const [sent, setSent] = useState<number | null>(null)
  if (chosen === undefined) return null
  const send = async () => {
    let n = 0
    for (const id of items) {
      await print.mutateAsync({
        id,
        body: {
          printer_id: chosen.id,
          content: content ?? chosen.content,
          show_name: showName ?? chosen.show_name,
          large,
        },
      })
      n += 1
      setSent(n)
    }
  }
  return (
    <Paper
      withBorder
      radius="lg"
      p="md"
      bg="var(--card)"
      className="taldro-print-hidden"
      data-testid="labels.sendTo"
    >
      <Stack gap="xs">
        {printers.length > 1 ? (
          <Select
            aria-label={copy.PRINTERS_TITLE}
            data={printers.map((p) => ({ value: p.id, label: p.name }))}
            value={chosen.id}
            allowDeselect={false}
            onChange={setPrinterId}
          />
        ) : null}
        <Select
          label={copy.CONTENT_LABEL}
          data={[
            { value: 'qr_and_number', label: copy.CONTENT_QR_AND_NUMBER },
            { value: 'qr_only', label: copy.CONTENT_QR_ONLY },
            { value: 'number_only', label: copy.CONTENT_NUMBER_ONLY },
          ]}
          value={content ?? chosen.content}
          allowDeselect={false}
          onChange={(v) => v && setContent(v as LabelContent)}
        />
        <Group>
          <Switch
            label={copy.SHOW_NAME}
            checked={showName ?? chosen.show_name}
            onChange={(e) => setShowName(e.currentTarget.checked)}
          />
          <Switch
            label={copy.LARGE}
            checked={large}
            onChange={(e) => setLarge(e.currentTarget.checked)}
          />
        </Group>
        <ErrorBanner error={print.error} />
        {reasonOf(print.error) === 'print_queue_full' ? (
          <ErrorText>{copy.QUEUE_FULL}</ErrorText>
        ) : null}
        {reasonOf(print.error) === 'label_too_small' ? (
          <ErrorText>{copy.TOO_SMALL}</ErrorText>
        ) : null}
        <Group>
          <Button onClick={() => void send().catch(() => undefined)} loading={print.isPending}>
            {copy.sendTo(chosen.name)}
          </Button>
          {sent !== null ? <Text>{copy.sentCount(sent, chosen.name)}</Text> : null}
        </Group>
      </Stack>
    </Paper>
  )
}
