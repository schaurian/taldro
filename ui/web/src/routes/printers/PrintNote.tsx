import { Alert, Button, Group, Text } from '@mantine/core'
import { useEffect, useState } from 'react'

import { PRINT_AGAIN } from './printCopy'
import { clearNote, noteView, setNote, useNote } from './printNotes'
import { usePrintItem, usePrintJob } from './usePrinters'

/** The note under an item saved with **Print label** on (decided question 24). */
export function PrintNote({ inv, item }: { inv: string; item: string }) {
  const note = useNote(item)
  const job = usePrintJob(inv, note?.job ?? null)
  const print = usePrintItem(inv)
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 5_000)
    return () => window.clearInterval(t)
  }, [])
  if (note === null) return null
  const view = noteView(note, job.data, now)
  if (view === null) return null
  const onPrintAgain = () =>
    print.mutate(
      // On the printer that failed, drawn afresh: always a new job (spec *Printing*).
      { id: item, body: job.data === undefined ? {} : { printer_id: job.data.printer_id } },
      {
        onSuccess: (r) =>
          setNote(item, { job: r.job.id, printer: r.job.printer_name, sentAt: Date.now() }),
      },
    )
  return (
    <Alert color={view.kind === 'failed' ? 'danger' : 'gray'} data-testid="item.printNote">
      <Group justify="space-between">
        <Text>{view.text}</Text>
        {view.kind === 'failed' ? (
          <Group gap="xs">
            <Button size="xs" onClick={onPrintAgain} loading={print.isPending}>
              {PRINT_AGAIN}
            </Button>
            <Button size="xs" variant="subtle" onClick={() => clearNote(item)} aria-label="Dismiss">
              ×
            </Button>
          </Group>
        ) : null}
      </Group>
    </Alert>
  )
}
