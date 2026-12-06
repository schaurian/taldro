import { Alert, Button, Group, Text } from '@mantine/core'
import { useEffect, useState } from 'react'

import { CircleAlertIcon, CircleCheckIcon, InfoIcon } from '@/routes/inventories/icons'

import { PRINT_AGAIN, refusal } from './printCopy'
import { clearNote, noteView, setNote, useNote } from './printNotes'
import { reasonOf, usePrintItem, usePrintJob } from './usePrinters'

/** Spec section 5: an error carries `CircleAlert`, a success `CircleCheck`, a wait `Info`. */
const NOTE_ICON = {
  failed: <CircleAlertIcon />,
  sent: <CircleCheckIcon />,
  waiting: <InfoIcon />,
} as const

/** The note under an item saved with **Print label** on (decided question 24). */
export function PrintNote({ inv, item }: { inv: string; item: string }) {
  const note = useNote(item)
  // A refused print made no job, so there is nothing to ask about.
  const job = usePrintJob(inv, note === null || note.refused !== undefined ? null : note.job)
  const print = usePrintItem(inv)
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 5_000)
    return () => window.clearInterval(t)
  }, [])
  if (note === null) return null
  const view = noteView(note, job.data, now)
  if (view === null) return null
  // On the printer that failed, drawn afresh: always a new job (spec *Printing*).
  const printerId = job.data?.printer_id ?? note.printerId
  const onPrintAgain = () =>
    print.mutate(
      { id: item, body: printerId === undefined ? {} : { printer_id: printerId } },
      {
        onSuccess: (r) =>
          setNote(item, {
            job: r.job.id,
            printer: r.job.printer_name,
            printerId: r.job.printer_id,
            sentAt: Date.now(),
          }),
        // A refused Print again replaces the note, as on Android: the reader sees why, now.
        onError: (e) =>
          setNote(item, {
            job: '',
            printer: note.printer,
            printerId,
            sentAt: Date.now(),
            refused: refusal(reasonOf(e)),
          }),
      },
    )
  return (
    <Alert
      color={view.kind === 'failed' ? 'danger' : view.kind === 'sent' ? 'ok' : 'gray'}
      icon={NOTE_ICON[view.kind]}
      data-testid="item.printNote"
    >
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
