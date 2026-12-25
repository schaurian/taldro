import { Anchor, Button, Group, Paper, Stack, Text, Title } from '@mantine/core'

import { DemoLock } from '@/demo/DemoLock'
import { useDemo } from '@/demo/useDemo'

export type ReportFormat = 'pdf' | 'csv'

export const REPORT_TITLE = 'Insurance report'
export const REPORT_SENTENCE =
  'What an insurer asks for after a loss, room by room: make, model, serial, purchase date, price, receipt and photo, with totals.'
export const BOX_REPORT_SENTENCE = 'The same report for this box and everything in it.'

/** The API's report URL (spec 2026-12-25-insurance-report): the whole inventory, or one box. */
export function reportUrl(inventoryId: string, format: ReportFormat, boxId?: string): string {
  const q = new URLSearchParams({ format })
  if (boxId !== undefined) q.set('box', boxId)
  return `/api/v1/inventories/${inventoryId}/report?${q.toString()}`
}

/**
 * The two downloads, as plain anchors -- the export's pattern (`SettingsPage.tsx`): the proxy
 * turns the session cookie into the bearer, so the browser downloads the file itself, with no
 * fetch, no blob and no object URL. A new tab, so the one answer that is not a file (a busy
 * server's 503) does not replace the page. A demo refuses the report (spec D7), so it gets
 * disabled buttons with the same words.
 */
export function ReportLinks({ inventoryId, boxId }: { inventoryId: string; boxId?: string }) {
  const demo = useDemo() !== null
  const formats: [ReportFormat, string][] = [
    ['pdf', 'PDF'],
    ['csv', 'CSV (spreadsheet)'],
  ]
  return (
    <Group gap="md">
      {formats.map(([format, label]) =>
        demo ? (
          <DemoLock key={format}>
            <Button variant="default" size="compact-md">
              {`${REPORT_TITLE} (${label})`}
            </Button>
          </DemoLock>
        ) : (
          <Anchor
            key={format}
            href={reportUrl(inventoryId, format, boxId)}
            target="_blank"
            rel="noopener noreferrer"
            aria-label={`${REPORT_TITLE} as ${label}`}
          >
            {label}
          </Anchor>
        ),
      )}
    </Group>
  )
}

/** The overview's panel: the whole inventory. */
export function InsuranceReportPanel({ inventoryId }: { inventoryId: string }) {
  return (
    <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="xs">
        <Title order={2} fz="lg">
          {REPORT_TITLE}
        </Title>
        <Text c="dimmed">{REPORT_SENTENCE}</Text>
        <ReportLinks inventoryId={inventoryId} />
      </Stack>
    </Paper>
  )
}
