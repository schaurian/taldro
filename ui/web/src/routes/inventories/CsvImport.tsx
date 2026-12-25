import {
  Alert,
  Button,
  Checkbox,
  Group,
  NativeSelect,
  Stack,
  Table,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { DemoLock } from '@/demo/DemoLock'
import { useDemo } from '@/demo/useDemo'
import { useToast } from '@/components/Toasts'

import * as copy from './csvImportCopy'
import { CircleAlertIcon } from './icons'
import { useCsvImport } from './useCsvImport'
import type { CsvImportReport, CsvQuery, CsvTarget } from './useCsvImport'

/** How many row problems and preview rows the panel lists; the report carries more. */
const LISTED = 20
const SAMPLE = 10

/**
 * The Homebox / spreadsheet import, inside the Import panel: choose a CSV, preview it (a dry run:
 * nothing is written and the once-a-minute import is not spent), adjust what each column means
 * for a plain spreadsheet, then import. Any change after a preview makes it stale, and Import
 * waits for a fresh one, so what is imported is always what was last shown.
 */
export function CsvImport() {
  const demo = useDemo() !== null
  const navigate = useNavigate()
  const toast = useToast()
  const post = useCsvImport()
  const [file, setFile] = useState<File | null>(null)
  const [name, setName] = useState('')
  const [currency, setCurrency] = useState('EUR')
  const [targets, setTargets] = useState<CsvTarget[] | null>(null)
  const [report, setReport] = useState<CsvImportReport | null>(null)
  const [stale, setStale] = useState(false)
  const [skip, setSkip] = useState(false)
  const [busy, setBusy] = useState<'preview' | 'import' | null>(null)
  const [refusal, setRefusal] = useState<string | null>(null)

  function changed() {
    setStale(true)
    setRefusal(null)
  }

  function query(dryRun: boolean): CsvQuery {
    const q: CsvQuery = { dry_run: dryRun, currency: currency.trim().toUpperCase() }
    if (name.trim() !== '') q.name = name.trim()
    if (targets !== null) q.columns = targets.join(',')
    if (!dryRun && skip) q.skip_invalid = true
    return q
  }

  async function send(dryRun: boolean) {
    if (file === null || busy !== null) return
    setBusy(dryRun ? 'preview' : 'import')
    setRefusal(null)
    let text: string
    try {
      text = await file.text()
    } catch {
      setBusy(null)
      setRefusal(copy.UNREADABLE)
      return
    }
    try {
      const r = await post.mutateAsync({ text, query: query(dryRun) })
      if (r.inventory != null) {
        toast(copy.imported(r.inventory.name, r.items, r.containers))
        void navigate({ to: '/inv/$inv', params: { inv: r.inventory.id } })
        return
      }
      setReport(r)
      setStale(false)
      if (r.format === 'generic') setTargets(r.columns.map((c) => c.target))
      if (r.errors_total === 0) setSkip(false)
    } catch (e) {
      setRefusal(copy.failure(e))
    } finally {
      setBusy(null)
    }
  }

  const canImport =
    report !== null &&
    !stale &&
    report.items > 0 &&
    (report.errors_total === 0 || skip) &&
    busy === null

  return (
    <Stack gap="sm" mt="md">
      <Title order={3} fz="md">
        {copy.TITLE}
      </Title>
      <Text c="dimmed" fz="sm">
        {copy.HELPER}
      </Text>
      <div className="fileInputWrap">
        <DemoLock>
          <Button component="label" htmlFor="csvFile" variant="default" disabled={busy !== null}>
            {copy.PICK}
          </Button>
        </DemoLock>
        <input
          id="csvFile"
          className="fileInput"
          type="file"
          accept=".csv,.tsv,text/csv,text/tab-separated-values"
          disabled={busy !== null || demo}
          onChange={(e) => {
            const picked = e.target.files?.[0] ?? null
            setFile(picked)
            setReport(null)
            setTargets(null)
            setSkip(false)
            setStale(false)
            setRefusal(null)
            if (picked !== null) setName(picked.name.replace(/\.(csv|tsv|txt)$/i, ''))
          }}
        />
      </div>
      {file === null ? null : <Text fz="sm">{file.name}</Text>}

      {file === null ? null : (
        <Group align="end">
          <TextInput
            label={copy.NAME}
            value={name}
            maxLength={100}
            onChange={(e) => {
              setName(e.currentTarget.value)
              changed()
            }}
          />
          <TextInput
            label={copy.CURRENCY}
            value={currency}
            maxLength={3}
            w={140}
            onChange={(e) => {
              setCurrency(e.currentTarget.value)
              changed()
            }}
          />
          <Button
            variant="default"
            onClick={() => void send(true)}
            loading={busy === 'preview'}
            disabled={busy !== null}
          >
            {report === null ? copy.PREVIEW : copy.PREVIEW_AGAIN}
          </Button>
        </Group>
      )}

      {busy === 'preview' ? <Text role="status">{copy.PREVIEWING}</Text> : null}

      {report === null ? null : (
        <Stack gap="xs">
          <Text role="status">{copy.summary(report.format, report.items, report.containers)}</Text>

          {targets === null ? null : (
            <Stack gap={4}>
              <Text fw={500}>{copy.COLUMNS}</Text>
              {report.columns.map((c, i) => (
                <NativeSelect
                  key={`${i}-${c.header}`}
                  label={c.header === '' ? `#${i + 1}` : c.header}
                  value={targets[i] ?? 'ignore'}
                  data={copy.TARGETS}
                  onChange={(e) => {
                    const next = [...targets]
                    next[i] = e.currentTarget.value as CsvTarget
                    setTargets(next)
                    changed()
                  }}
                />
              ))}
            </Stack>
          )}

          {report.errors_total === 0 ? null : (
            <Alert color="danger" variant="light" icon={<CircleAlertIcon />}>
              <Stack gap={4}>
                <Text fz="sm">{copy.problems(report.errors_total)}</Text>
                <ul aria-label="Rows with problems">
                  {report.errors.slice(0, LISTED).map((e, i) => (
                    <li key={`${e.row}-${i}`}>{copy.rowProblem(e.row, e.column, e.message)}</li>
                  ))}
                </ul>
                {report.errors_total > LISTED ? (
                  <Text fz="sm">{copy.more(report.errors_total - LISTED)}</Text>
                ) : null}
              </Stack>
            </Alert>
          )}

          {report.preview.length === 0 ? null : (
            <Table.ScrollContainer minWidth={360}>
              <Table aria-label="Preview">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Row</Table.Th>
                    <Table.Th>Name</Table.Th>
                    <Table.Th>Place</Table.Th>
                    <Table.Th>Qty</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {report.preview.slice(0, SAMPLE).map((p) => (
                    <Table.Tr key={p.row}>
                      <Table.Td>{p.row}</Table.Td>
                      <Table.Td>{p.name}</Table.Td>
                      <Table.Td>
                        {p.inside != null ? copy.inside(p.inside) : p.location.join(' › ')}
                      </Table.Td>
                      <Table.Td>{p.quantity}</Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          )}

          {report.errors_total === 0 ? null : (
            <Checkbox
              label={copy.SKIP}
              checked={skip}
              onChange={(e) => setSkip(e.currentTarget.checked)}
            />
          )}
          {stale ? <Text fz="sm">{copy.STALE}</Text> : null}
          <Group>
            <Button
              onClick={() => void send(false)}
              disabled={!canImport}
              loading={busy === 'import'}
            >
              {busy === 'import' ? copy.IMPORTING : copy.importAction(report.items)}
            </Button>
          </Group>
        </Stack>
      )}

      {refusal === null ? null : (
        <Alert role="alert" color="danger" variant="light" icon={<CircleAlertIcon />}>
          {refusal}
        </Alert>
      )}
    </Stack>
  )
}
