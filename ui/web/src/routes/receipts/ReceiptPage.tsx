import { Button, Group, Stack, Text, Textarea, Title } from '@mantine/core'
import { useQueryClient } from '@tanstack/react-query'
import { useBlocker, useNavigate } from '@tanstack/react-router'
import { useId, useRef, useState } from 'react'

import { useAiConsent } from '@/ai/consent'
import { useReadReceipt } from '@/ai/useAi'
import { api, unwrap } from '@/api/client'
import { toApiError } from '@/api/errors'
import type { ApiError } from '@/api/errors'
import { invalidateInventory } from '@/api/queryKeys'
import { useInventory } from '@/api/roles'
import type { PurchaseWrite, ReceiptAnswer, ReceiptInputs, ReceiptSource } from '@/api/types'
import { useAi } from '@/api/useServerInfo'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemPicker } from '@/components/ItemPicker'
import { blobToBase64 } from '@/lib/base64'
import { toImageWrite } from '@/lib/imageWrite'
import { planRefusalLine } from '@/plan/copy'
import { useItemQuery } from '@/routes/items/useItem'
import { choose, initialPlace } from '@/routes/items/place'
import { PLACE_PICK_CONFIRM, PLACE_PICK_TITLE } from '@/routes/items/placeCopy'

import {
  RECEIPT_ATTACH_ANYWAY,
  RECEIPT_BACK,
  RECEIPT_BY_HAND,
  RECEIPT_DISCARD,
  RECEIPT_DISCARD_YES,
  RECEIPT_FAILED,
  RECEIPT_HEADER_ONLY,
  RECEIPT_KEEP_EDITING,
  RECEIPT_LONG,
  RECEIPT_NO_TEXT,
  RECEIPT_NOT_RECEIPT,
  RECEIPT_NOTHING,
  RECEIPT_PASTE,
  RECEIPT_PASTE_HINT,
  RECEIPT_PICK,
  RECEIPT_PRIVACY,
  RECEIPT_READ,
  RECEIPT_STOPPED,
  RECEIPT_TITLE,
  RECEIPT_TRY_AGAIN,
  RECEIPT_WAITING,
  PURCHASE_SAVE,
  receiptSave,
} from './receiptCopy'
import { ReceiptReview } from './ReceiptReview'
import {
  applyResult,
  initialReview,
  planSave,
  purchaseFor,
  purchaseWriteOf,
  unsavedCount,
} from './receiptState'
import type { Review, StepResult } from './receiptState'
import { defaultWarranty } from './warranty'
import { ErrorNote, ErrorText, WarningNote } from '@/routes/items/status'

/** What a server that publishes nothing reads: nothing. */
const NO_INPUTS: ReceiptInputs = { photo: 'off', pdf: false, text: false, max_lines: 40 }
const TEXT_MAX_CHARS = 20_000

/** The failures that mean "try again or type it in": the provider, a timeout, the network. */
function isFailedRead(e: ApiError): boolean {
  return ['bad_gateway', 'timeout', 'network', 'unavailable', 'internal'].includes(e.code)
}

/** `{reason}` in `receipt.notSaved`: the plan's sentence when it is the plan, else the API's. */
function reasonText(e: ApiError): string {
  return planRefusalLine(e, null) ?? e.message
}

/**
 * `/inv/$inv/receipts/new?item=&parent=` (#377): read a receipt with AI and turn its lines into
 * items, each new or attached to one that is already here, every one with its purchase.
 */
export function ReceiptPage({ item, parent }: { item?: string; parent?: string }) {
  const { caps } = useInventory()
  const ai = useAi()
  if (!caps.write) {
    return (
      <EmptyState
        title="Viewer in this inventory"
        body="Only an editor can add things here. Ask an owner to make you an editor."
      />
    )
  }
  if (ai.receipts !== true) {
    return <EmptyState title={RECEIPT_TITLE} body={RECEIPT_FAILED} />
  }
  return (
    <ReceiptFlow
      inputs={ai.receipt_inputs ?? NO_INPUTS}
      {...(item === undefined ? {} : { item })}
      {...(parent === undefined ? {} : { parent })}
    />
  )
}

type Phase =
  | { kind: 'choose'; stopped: boolean }
  | { kind: 'reading' }
  | { kind: 'failed'; error: ApiError }
  | { kind: 'review'; answer: ReceiptAnswer }

function ReceiptFlow({
  inputs,
  item,
  parent,
}: {
  inputs: ReceiptInputs
  item?: string
  parent?: string
}) {
  const { inventory } = useInventory()
  const inv = inventory.id
  const qc = useQueryClient()
  const navigate = useNavigate()
  const ids = useId()
  const { read, abort } = useReadReceipt(inv)
  const consent = useAiConsent()
  const target = useItemQuery(inv, item ?? '')

  const [source, setSource] = useState<ReceiptSource | null>(null)
  const [pasted, setPasted] = useState('')
  const [fileError, setFileError] = useState<string | null>(null)
  const [phase, setPhase] = useState<Phase>({ kind: 'choose', stopped: false })
  const [review, setReview] = useState<Review | null>(null)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState<ApiError | null>(null)
  const [place, setPlace] = useState(() => initialPlace(parent))
  const [picking, setPicking] = useState(false)
  /** Set once the flow has finished, so the navigation away is not asked about. */
  const finished = useRef(false)

  const months = inventory.default_warranty_months ?? 24
  const headerMode = inputs.photo === 'header'
  const photos = inputs.photo === 'lines' || (headerMode && item !== undefined)
  const accept = [photos ? 'image/png,image/jpeg' : null, inputs.pdf ? 'application/pdf' : null]
    .filter((a) => a !== null)
    .join(',')

  const unsaved = review === null ? 0 : unsavedCount(review)
  /** Read by the blocker at the moment of leaving, never a value from an earlier render. */
  const guard = useRef(false)
  // The latest-value ref pattern, which react-hooks 7's `refs` rule flags: the blocker reads it
  // when the user leaves, so it has to hold this render's value, not one effect later.
  // eslint-disable-next-line react-hooks/refs -- see above
  guard.current = phase.kind === 'review' && unsaved > 0
  const blocker = useBlocker({
    shouldBlockFn: () => !finished.current && guard.current,
    enableBeforeUnload: () => !finished.current && guard.current,
    withResolver: true,
  })

  const targetMatch =
    item !== undefined && target.data !== undefined
      ? { id: item, name: target.data.name, path: target.data.path }
      : undefined

  const runRead = async (src: ReceiptSource) => {
    // The permission first (App Store 5.1.2(i)): on Not now nothing is sent and the page stays
    // where it was.
    if (!(await consent.ask('receipt'))) return
    setPhase({ kind: 'reading' })
    read.reset()
    read.mutate(
      {
        source: src,
        ...(item === undefined ? {} : { item_id: item }),
        ...(place.parentId === null ? {} : { parent_id: place.parentId }),
      },
      {
        onSuccess: (answer) => {
          setReview(
            initialReview(answer, src, {
              ...(targetMatch === undefined ? {} : { item: targetMatch }),
              parentId: place.parentId,
              defaultWarrantyMonths: months,
            }),
          )
          setPhase({ kind: 'review', answer })
        },
        onError: (e) => {
          // A Back already moved the page on; the aborted request's failure is not news.
          setPhase((p) => (p.kind === 'reading' ? { kind: 'failed', error: e } : p))
        },
      },
    )
  }

  const pick = async (file: File | undefined) => {
    setFileError(null)
    if (file === undefined) return
    try {
      if (file.type === 'application/pdf') {
        setSource({ kind: 'pdf', base64: await blobToBase64(file) })
      } else {
        const w = await toImageWrite(file)
        setSource({ kind: 'image', base64: w.base64, mime: w.mime ?? 'image/jpeg' })
      }
    } catch (e) {
      setSource(null)
      setFileError(e instanceof Error ? e.message : String(e))
    }
  }

  const done = async (r: Review) => {
    await invalidateInventory(qc, inv)
    if (unsavedCount(r) > 0) return
    finished.current = true
    if (item !== undefined) {
      void navigate({ to: '/inv/$inv/items/$id', params: { inv, id: item } })
    } else {
      void navigate({
        to: '/inv/$inv/items',
        params: { inv },
        search: { parent: r.parentId ?? 'root' },
      })
    }
  }

  /** Every step of `planSave`, one at a time; a refusal of the item limit stops the rest. */
  const save = async (start: Review) => {
    setSaving(true)
    let r = start
    for (const step of planSave(r)) {
      let result: StepResult
      try {
        if (step.kind === 'upload') {
          const made = await unwrap(
            api.POST('/api/v1/inventories/{inv}/receipts', {
              params: { path: { inv } },
              body: {
                source: r.source,
                shop: r.header.shop,
                purchased_on: r.header.purchasedOn,
                currency: r.header.currency,
                total_minor:
                  r.header.totalMinor === null || r.header.totalMinor < 0
                    ? null
                    : r.header.totalMinor,
              },
            }),
          )
          result = { ok: true, id: made.id }
        } else {
          const row = r.rows[step.row]
          if (row === undefined) continue
          const purchase = purchaseFor(r, row, r.receiptId)
          if (step.kind === 'create') {
            const made = await unwrap(
              api.POST('/api/v1/inventories/{inv}/items', {
                params: { path: { inv } },
                body: {
                  name: row.name.trim(),
                  quantity: row.quantity,
                  properties: row.line.properties,
                  purchase,
                  ...(r.parentId === null ? {} : { parent_id: r.parentId }),
                },
              }),
            )
            result = { ok: true, id: made.id }
          } else {
            await unwrap(
              api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
                params: { path: { inv, id: step.itemId } },
                body: { purchase },
              }),
            )
            result = { ok: true }
          }
        }
      } catch (thrown) {
        const e = toApiError(thrown)
        const stop =
          e.code === 'forbidden' && e.objectDetail()?.['reason'] === 'plan_items_exceeded'
        result = { ok: false, error: reasonText(e), stop }
      }
      r = applyResult(r, step, result)
      setReview(r)
      // Without the receipt there is nothing to point the purchases at: stop and say so.
      if (!result.ok && step.kind === 'upload') break
      // The item limit: every later create would be refused the same way.
      if (!result.ok && result.stop) break
    }
    setSaving(false)
    await done(r)
  }

  /** Header mode, and **Attach as receipt anyway**: the item's own purchase, no AI. */
  const saveToItem = async (header: PurchaseWrite) => {
    if (item === undefined || review === null) return
    setSaving(true)
    setSaveError(null)
    try {
      let receiptId: string | null = null
      if (review.keep) {
        const made = await unwrap(
          api.POST('/api/v1/inventories/{inv}/receipts', {
            params: { path: { inv } },
            body: { source: review.source },
          }),
        )
        receiptId = made.id
      }
      await unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id: item } },
          body: {
            purchase: { ...header, ...(receiptId === null ? {} : { receipt_id: receiptId }) },
          },
        }),
      )
      finished.current = true
      await invalidateInventory(qc, inv)
      void navigate({ to: '/inv/$inv/items/$id', params: { inv, id: item } })
    } catch (e) {
      setSaveError(toApiError(e))
    } finally {
      setSaving(false)
    }
  }

  const title = (
    <Title order={1} tabIndex={-1}>
      {RECEIPT_TITLE}
    </Title>
  )

  if (phase.kind === 'reading') {
    return (
      <Stack gap="md" w="100%">
        {title}
        <Text role="status">{RECEIPT_WAITING}</Text>
        <Group>
          <Button
            variant="default"
            onClick={() => {
              abort()
              setPhase({ kind: 'choose', stopped: true })
            }}
          >
            {RECEIPT_BACK}
          </Button>
        </Group>
      </Stack>
    )
  }

  if (phase.kind === 'failed') {
    const e = phase.error
    const noText = e.code === 'receipt_no_text'
    const failed = !noText && isFailedRead(e)
    return (
      <Stack gap="md" w="100%">
        {title}
        {consent.dialog}
        {noText ? (
          <ErrorNote>{RECEIPT_NO_TEXT}</ErrorNote>
        ) : failed ? (
          <ErrorNote>{RECEIPT_FAILED}</ErrorNote>
        ) : (
          <ErrorBanner error={e} planContext="ai" />
        )}
        <Group>
          {failed && source !== null ? (
            <Button onClick={() => void runRead(source)}>{RECEIPT_TRY_AGAIN}</Button>
          ) : null}
          {failed ? (
            <Button
              variant="default"
              onClick={() => {
                finished.current = true
                void navigate({
                  to: '/inv/$inv/items/new',
                  params: { inv },
                  search: place.parentId === null ? {} : { parent: place.parentId },
                  state: (prev) => ({ ...prev, receiptPurchase: {} }),
                })
              }}
            >
              {RECEIPT_BY_HAND}
            </Button>
          ) : null}
          <Button variant="default" onClick={() => setPhase({ kind: 'choose', stopped: false })}>
            {RECEIPT_BACK}
          </Button>
        </Group>
      </Stack>
    )
  }

  if (phase.kind === 'review' && review !== null) {
    const answer = phase.answer
    const offered = answer.lines.some((l) => l.offered)
    const isHeader = headerMode && review.source.kind === 'image'
    const header = review.header
    const headerPurchase: PurchaseWrite = (() => {
      const w = defaultWarranty(header.purchasedOn, months)
      return {
        ...(header.totalMinor === null || header.totalMinor < 0
          ? {}
          : { price_minor: header.totalMinor }),
        currency: header.currency,
        purchased_on: header.purchasedOn,
        shop: header.shop,
        warranty_until: w?.until ?? null,
        warranty_source: w?.source ?? null,
      }
    })()
    const nothing = answer.document === 'other' || (!offered && !isHeader)
    const priced = review.rows.some((r) => r.ticked && r.unitPriceMinor !== null)
    const blocked = saving || unsaved === 0 || (priced && review.header.currency === null)

    return (
      <Stack gap="md" w="100%">
        {title}
        {nothing ? (
          <>
            <WarningNote role="status">
              {answer.document === 'other' ? RECEIPT_NOT_RECEIPT : RECEIPT_NOTHING}
            </WarningNote>
            {item !== undefined ? (
              <Group>
                <Button
                  onClick={() =>
                    void saveToItem({
                      ...purchaseWriteOf(target.data?.purchase),
                    })
                  }
                  loading={saving}
                >
                  {RECEIPT_ATTACH_ANYWAY}
                </Button>
              </Group>
            ) : null}
            <ErrorBanner error={saveError} />
          </>
        ) : isHeader ? (
          <>
            <Text>{RECEIPT_HEADER_ONLY}</Text>
            <ReceiptReview
              review={{ ...review, rows: [] }}
              onChange={(r) => setReview({ ...r, rows: review.rows })}
              more={false}
              maxLines={inputs.max_lines}
              totalsAgree
              place={place}
              onPickPlace={() => setPicking(true)}
              showPlace={false}
              busy={saving}
              onRetry={() => undefined}
            />
            <ErrorBanner error={saveError} />
            <Group>
              <Button onClick={() => void saveToItem(headerPurchase)} loading={saving}>
                {PURCHASE_SAVE}
              </Button>
            </Group>
          </>
        ) : (
          <>
            <ReceiptReview
              review={review}
              onChange={setReview}
              more={answer.more}
              maxLines={inputs.max_lines}
              totalsAgree={answer.totals_agree}
              place={place}
              onPickPlace={() => setPicking(true)}
              showPlace={item === undefined}
              busy={saving}
              onRetry={() => void save(review)}
            />
            <Group>
              <Button
                onClick={() => void save(review)}
                disabled={blocked}
                loading={saving}
                data-testid="receipt.save"
              >
                {receiptSave(unsaved)}
              </Button>
            </Group>
          </>
        )}
        <ItemPicker
          open={picking}
          inv={inv}
          title={PLACE_PICK_TITLE}
          confirmLabel={PLACE_PICK_CONFIRM}
          onPick={(id, picked) => {
            const next = choose(place, id, picked?.name ?? null)
            setPlace(next)
            setReview({ ...review, parentId: next.parentId })
            setPicking(false)
          }}
          onCancel={() => setPicking(false)}
        />
        <ConfirmDialog
          open={blocker.status === 'blocked'}
          title={RECEIPT_DISCARD}
          body={null}
          confirmLabel={RECEIPT_DISCARD_YES}
          cancelLabel={RECEIPT_KEEP_EDITING}
          destructive
          onConfirm={() => blocker.proceed?.()}
          onCancel={() => blocker.reset?.()}
        />
      </Stack>
    )
  }

  // --- choose ---
  const canRead = source !== null
  return (
    <Stack gap="md" w="100%">
      {title}
      {consent.dialog}
      {phase.kind === 'choose' && phase.stopped ? (
        <Text role="status">{RECEIPT_STOPPED}</Text>
      ) : null}
      {/* The apps' order: what happens to the receipt first, then the picture and its advice,
          then the paste box. */}
      <Text size="sm">{RECEIPT_PRIVACY}</Text>
      {accept === '' ? null : (
        <Stack gap={4}>
          {/* `ImportPanel`'s pattern: a real input, clipped, labelled by the visible button. */}
          <div className="fileInputWrap">
            <Button component="label" htmlFor={`${ids}-file`} variant="default">
              {RECEIPT_PICK}
            </Button>
            <input
              id={`${ids}-file`}
              className="fileInput"
              type="file"
              accept={accept}
              onChange={(e) => void pick(e.currentTarget.files?.[0])}
            />
          </div>
          {/* Under the control it is about, as `ReceiptScreen.kt::ChooseStage` has it: "Fit the
              shop, the date…" is advice on the picture being chosen, and it sat under the paste
              box (design review r2). */}
          <Text size="sm" c="dimmed">
            {RECEIPT_LONG}
          </Text>
          {fileError === null ? null : <ErrorText role="alert">{fileError}</ErrorText>}
        </Stack>
      )}
      {inputs.text ? (
        <Textarea
          label={RECEIPT_PASTE}
          description={RECEIPT_PASTE_HINT}
          autosize
          minRows={4}
          maxRows={14}
          maxLength={TEXT_MAX_CHARS}
          value={pasted}
          onChange={(e) => {
            const t = e.currentTarget.value
            setPasted(t)
            setSource(t.trim() === '' ? null : { kind: 'text', text: t })
          }}
        />
      ) : null}
      <Group>
        <Button disabled={!canRead} onClick={() => source !== null && void runRead(source)}>
          {RECEIPT_READ}
        </Button>
      </Group>
    </Stack>
  )
}
