import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useEffect, useRef, useState } from 'react'

import { toApiError } from '@/api/errors'
import type { ApiError } from '@/api/errors'
import { useSession } from '@/auth/useSession'
import { useToast } from '@/components/Toasts'
import { PlanNotice } from '@/plan/PlanNotice'
import { offersPlanLink } from '@/plan/copy'
import { receiptImportMissed } from '@/routes/receipts/receiptCopy'
import { DemoLock } from '@/demo/DemoLock'
import { useDemo } from '@/demo/useDemo'

import { ImportRefusal, readExport, zipManifest } from './importArchive'
import type { ExportFile } from './importArchive'
import * as copy from './importCopy'
import { clearPending, readPending, writePending } from './pendingPhotos'
import type { PendingPhotos } from './pendingPhotos'
import { apiPhotoIo, emptyTally, planPhotos, planReceipts, runPhotoLoop } from './photoLoop'
import type { LoopEnd, PhotoPlan } from './photoLoop'
import { useImportInventory } from './useImportInventory'
import type { ImportSummary } from './useImportInventory'
import { useInventories } from './useInventories'
import { CircleAlertIcon } from './icons'

type Phase =
  | { kind: 'idle' }
  | { kind: 'building' }
  | { kind: 'uploading'; at: number; total: number }
  | { kind: 'paused'; at: number; total: number }
  | { kind: 'finished'; sentence: string; inventory: string; name: string }
  /**
   * `error` is the API's own refusal when there was one, and `null` when this panel refused the
   * file itself or the photo run stopped. It is not for the words -- `sentence` holds those --
   * but for `offersPlanLink`, so a plan refusal keeps the way to the plan that #357 gave it.
   */
  | { kind: 'refused'; sentence: string; error: ApiError | null }

/** One photo run: everything a Continue after a pause needs, so it asks for nothing twice. */
interface Run {
  record: PendingPhotos
  name: string
  items: number
  archive: ExportFile
  plan: PhotoPlan
}

/**
 * Import beside Create, on the page where inventories are made.
 *
 * It does not belong on an inventory's Settings screen: that screen reads `useInventory()` from
 * a context that throws without an inventory scope, and an import produces a DIFFERENT
 * inventory. This is also the first-run restore case, reachable with no inventory at all.
 *
 * It renders once `/me` has answered (decided question 22): the record of an unfinished photo
 * upload is one person's, and a panel that offered an import before it knew whose record to read
 * would redraw itself under the cursor. Keyed on the user, so another person gets a fresh panel.
 */
export function ImportPanel() {
  const session = useSession()
  const user = session.data?.id
  if (user === undefined) return null
  return <Panel key={user} user={user} />
}

function Panel({ user }: { user: string }) {
  const demo = useDemo() !== null
  const navigate = useNavigate()
  const toast = useToast()
  const post = useImportInventory()
  const inventories = useInventories()
  const [file, setFile] = useState<File | null>(null)
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' })
  const [pending, setPending] = useState<PendingPhotos | null>(() => readPending(user))
  const [wrongFile, setWrongFile] = useState(false)
  const run = useRef<Run | null>(null)
  const mounted = useRef<AbortSignal | null>(null)

  useEffect(() => {
    const lifetime = new AbortController()
    mounted.current = lifetime.signal
    // Leaving the page is a pause: the loop sees this at its next photograph and the record stays.
    return () => lifetime.abort()
  }, [])

  // A record is offered only while its inventory is one of this person's: deleted, or left, and
  // there is nothing to continue into (decided question 5).
  const owed =
    pending === null ? undefined : inventories.data?.find((i) => i.id === pending.inventory)
  const working = phase.kind === 'building' || phase.kind === 'uploading'

  async function upload(r: Run) {
    const signal = mounted.current
    if (signal === null || signal.aborted) return
    run.current = r
    setPending(null)
    setWrongFile(false)
    setPhase({ kind: 'uploading', at: 0, total: r.plan.jobs.length })
    const end = await runPhotoLoop({
      inv: r.record.inventory,
      plan: r.plan,
      archive: r.archive,
      io: apiPhotoIo(),
      signal,
      // Receipts (#377): each once, after the photographs, for the items the record names.
      receipts: planReceipts(r.archive.manifest.items, r.record.ids),
      onProgress: (at, total) => {
        if (!signal.aborted) setPhase({ kind: 'uploading', at, total })
      },
    })
    if (signal.aborted) return
    settle(r, end)
  }

  function settle(r: Run, end: LoopEnd) {
    if (end.kind === 'paused') {
      // The record stays: a pause is the case it exists for.
      setPhase({ kind: 'paused', at: end.done, total: end.total })
      return
    }
    clearPending(user)
    run.current = null
    if (end.kind === 'finished') {
      setPhase({
        kind: 'finished',
        sentence:
          end.receiptsMissed === undefined
            ? copy.summary(r.name, r.items, end.tally)
            : `${copy.summary(r.name, r.items, end.tally)} ${receiptImportMissed(end.receiptsMissed)}`,
        inventory: r.record.inventory,
        name: r.name,
      })
    } else {
      setPhase({
        kind: 'refused',
        sentence:
          end.reason === 'noAccess' ? copy.stoppedNoAccess(r.name) : copy.stoppedGone(r.name),
        error: null,
      })
    }
  }

  async function onImport() {
    if (file === null || working) return
    setPhase({ kind: 'building' })
    let archive: ExportFile
    let body: Uint8Array<ArrayBuffer>
    try {
      archive = await readExport(file)
      body = await zipManifest(archive)
    } catch (e) {
      setPhase({
        kind: 'refused',
        sentence: e instanceof ImportRefusal ? e.sentence : `${copy.FAILED} ${copy.NOTHING_KEPT}`,
        error: null,
      })
      return
    }
    let made: ImportSummary
    try {
      made = await post.mutateAsync(body)
    } catch (e) {
      const failure = toApiError(e)
      setPhase({ kind: 'refused', sentence: copy.importFailure(failure), error: failure })
      return
    }
    const plan = planPhotos(archive.manifest.items, made.ids)
    const receipts = planReceipts(archive.manifest.items, made.ids)
    if (
      plan.jobs.length === 0 &&
      plan.trashed === 0 &&
      plan.unmapped === 0 &&
      receipts.length === 0
    ) {
      // No photograph in the file: nothing to wait for, exactly as before photographs had a phase.
      toast(copy.summary(made.inventory.name, made.items, emptyTally(plan)))
      void navigate({ to: '/inv/$inv', params: { inv: made.inventory.id } })
      return
    }
    const record: PendingPhotos = {
      user,
      inventory: made.inventory.id,
      source: {
        inventory: archive.manifest.inventory.id,
        exportedAt: archive.manifest.exported_at,
      },
      ids: Object.fromEntries<string>([
        ...plan.jobs.map((j): [string, string] => [j.archiveId, j.itemId]),
        ...receipts.flatMap((r) => r.items.map((i): [string, string] => [i.archiveId, i.itemId])),
      ]),
    }
    // Before the first photograph: a tab closed during it still leaves the way back.
    writePending(record)
    await upload({ record, name: made.inventory.name, items: made.items, archive, plan })
  }

  async function onContinue() {
    if (working) return
    if (run.current !== null) {
      await upload(run.current)
      return
    }
    if (pending === null || owed === undefined || file === null) return
    setPhase({ kind: 'building' })
    let archive: ExportFile | null
    try {
      archive = await readExport(file)
    } catch {
      archive = null
    }
    if (
      archive === null ||
      archive.manifest.inventory.id !== pending.source.inventory ||
      archive.manifest.exported_at !== pending.source.exportedAt
    ) {
      setWrongFile(true)
      setPhase({ kind: 'idle' })
      return
    }
    await upload({
      record: pending,
      name: owed.name,
      items: owed.item_count,
      archive,
      plan: planPhotos(archive.manifest.items, pending.ids),
    })
  }

  function onForget() {
    clearPending(user)
    run.current = null
    setPending(null)
    setWrongFile(false)
    setPhase({ kind: 'idle' })
  }

  const continuing = owed !== undefined || phase.kind === 'paused'

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)" maw={480}>
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {copy.TITLE}
        </Title>
        <Text c="dimmed">{copy.HELPER}</Text>
        <Text c="dimmed" fz="sm">
          {copy.MEMBERS_NOTE}
        </Text>

        {owed === undefined ? null : <Text role="status">{copy.pending(owed.name)}</Text>}

        {/* `ImagePicker`'s pattern, for `ImagePicker`'s reasons: Mantine's `FileInput` renders a
            button and no `<input>` at all, so there is nothing for `userEvent.upload` -- or for
            a keyboard -- to reach. A real input, clipped rather than hidden, labelled by the
            visible button. */}
        <div className="fileInputWrap">
          <DemoLock>
            <Button component="label" htmlFor="importFile" variant="default" disabled={working}>
              {copy.PICK}
            </Button>
          </DemoLock>
          <input
            id="importFile"
            className="fileInput"
            type="file"
            accept=".zip,application/zip"
            // A demo imports nothing (spec D7); the label above carries the reason.
            disabled={working || demo}
            onChange={(e) => {
              setFile(e.target.files?.[0] ?? null)
              setWrongFile(false)
            }}
          />
        </div>

        {file === null ? (
          <Text fz="sm" c="dimmed">
            {copy.CANCELLED}
          </Text>
        ) : (
          <Text fz="sm">{file.name}</Text>
        )}

        {continuing ? (
          <Group>
            <Button
              onClick={() => void onContinue()}
              disabled={working || (phase.kind !== 'paused' && file === null)}
            >
              {copy.CONTINUE}
            </Button>
            <Button variant="default" onClick={onForget} disabled={working}>
              {copy.FORGET}
            </Button>
          </Group>
        ) : (
          <Group>
            <Button
              onClick={() => void onImport()}
              disabled={file === null || working}
              loading={phase.kind === 'building'}
            >
              {phase.kind === 'building' ? copy.BUSY : copy.ACTION}
            </Button>
          </Group>
        )}

        {/* Polite live regions, one at a time: the phase decides which line is up. */}
        {phase.kind === 'building' ? <Text role="status">{copy.WORKING}</Text> : null}
        {phase.kind === 'uploading' ? (
          <>
            <Text role="status">{copy.uploading(phase.at, phase.total)}</Text>
            <Text c="dimmed" fz="sm">
              {copy.STAY}
            </Text>
          </>
        ) : null}
        {phase.kind === 'paused' ? (
          <Text role="status">{copy.paused(phase.at, phase.total)}</Text>
        ) : null}
        {phase.kind === 'finished' ? (
          <Stack gap="xs">
            <Text role="status">{phase.sentence}</Text>
            <Group>
              <Button
                variant="default"
                onClick={() => void navigate({ to: '/inv/$inv', params: { inv: phase.inventory } })}
              >
                {copy.openInventory(phase.name)}
              </Button>
            </Group>
          </Stack>
        ) : null}

        {/* Deliberately not `ErrorBanner`: that renders `error.message`, the API's own words, and
            this panel's whole point is the one sentence.

            A plan refusal is not a failure of the file, so it is `PlanNotice` -- the same
            explanation, in the same colour, with the same way to the plan that every other plan
            refusal in this app offers (#357). `offersPlanLink` decides, so the import cannot
            disagree with the rest of the app about whose plan is the lever: the plan's own limit
            yes, a read-only token or this SERVER's cap on one import (`plan_item_limit`, which no
            plan changes) no. The sentence is `importFailure`'s either way. */}
        {phase.kind !== 'refused' ? null : phase.error !== null && offersPlanLink(phase.error) ? (
          <PlanNotice line={phase.sentence} link requestId={phase.error.requestId} />
        ) : (
          <Alert role="alert" color="danger" variant="light" icon={<CircleAlertIcon />}>
            {phase.sentence}
          </Alert>
        )}
        {wrongFile && owed !== undefined ? (
          <Alert role="alert" color="danger" variant="light" icon={<CircleAlertIcon />}>
            {copy.wrongFile(owed.name)}
          </Alert>
        ) : null}
      </Stack>
    </Paper>
  )
}
