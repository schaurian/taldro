import {
  Anchor,
  Button,
  Group,
  Modal,
  NativeSelect,
  Paper,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import type { ReactNode } from 'react'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { fromResponse } from '@/api/errors'
import { invalidateInventory, qk } from '@/api/queryKeys'
import type { ItemDetail, PurchaseWrite, Receipt, ReceiptSource } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { blobToBase64 } from '@/lib/base64'
import { toImageWrite } from '@/lib/imageWrite'
import { CURRENCIES, formatMoney } from '@/routes/receipts/money'
import {
  PURCHASE_ADD,
  PURCHASE_ATTACH,
  PURCHASE_CANCEL,
  PURCHASE_CURRENCY,
  PURCHASE_DATE,
  PURCHASE_DELETE_CONFIRM,
  PURCHASE_DELETE_RECEIPT,
  PURCHASE_EDIT,
  PURCHASE_PRICE,
  PURCHASE_RECEIPT,
  PURCHASE_REMOVE,
  PURCHASE_SAVE,
  PURCHASE_SHOP,
  PURCHASE_TITLE,
  PURCHASE_WARRANTY_DEFAULT,
  PURCHASE_WARRANTY_DOCUMENT,
  PURCHASE_WARRANTY_UNTIL,
  purchaseWarranty,
} from '@/routes/receipts/receiptCopy'
import { purchaseWriteOf } from '@/routes/receipts/receiptState'
import { formatDay } from '@/routes/receipts/warranty'
import { DemoLock } from '@/demo/DemoLock'
import { useDemo } from '@/demo/useDemo'

import { draftOf, withDate, withWarranty, writeOf } from './purchaseForm'
import type { PurchaseDraft } from './purchaseForm'
import { TrashIcon } from './status'

const RECEIPT_ACCEPT = 'image/png,image/jpeg,application/pdf'

/** A chosen file as a receipt source: a photo resized like an item photo, a PDF as it is. */
export async function receiptSourceOf(file: File): Promise<ReceiptSource> {
  if (file.type === 'application/pdf') return { kind: 'pdf', base64: await blobToBase64(file) }
  const w = await toImageWrite(file)
  return { kind: 'image', base64: w.base64, mime: w.mime ?? 'image/jpeg' }
}

function sourceLabel(source: string | null | undefined): string | null {
  if (source === 'document') return PURCHASE_WARRANTY_DOCUMENT
  if (source === 'default') return PURCHASE_WARRANTY_DEFAULT
  return null
}

/** The fields, shared by the item screen and New item. Errors are `purchase.<field>`. */
export function PurchaseFields({
  draft,
  onChange,
  months,
  errors,
  disabled,
}: {
  draft: PurchaseDraft
  onChange: (d: PurchaseDraft) => void
  months: number
  errors: Map<string, string>
  disabled: boolean
}) {
  const currencies: string[] = (CURRENCIES as readonly string[]).includes(draft.currency)
    ? [...CURRENCIES]
    : [draft.currency, ...CURRENCIES]
  const label = sourceLabel(draft.warrantySource)
  return (
    <Stack gap="sm">
      <Group grow align="flex-start">
        <TextInput
          label={PURCHASE_PRICE}
          inputMode="decimal"
          value={draft.price}
          disabled={disabled}
          onChange={(e) => onChange({ ...draft, price: e.target.value })}
          {...fieldError(errors, 'purchase.price_minor')}
        />
        <NativeSelect
          label={PURCHASE_CURRENCY}
          value={draft.currency}
          disabled={disabled}
          data={currencies}
          onChange={(e) => onChange({ ...draft, currency: e.target.value })}
          {...fieldError(errors, 'purchase.currency')}
        />
      </Group>
      <TextInput
        label={PURCHASE_DATE}
        type="date"
        value={draft.date}
        disabled={disabled}
        onChange={(e) => onChange(withDate(draft, e.target.value, months))}
        {...fieldError(errors, 'purchase.purchased_on')}
      />
      <TextInput
        label={PURCHASE_SHOP}
        maxLength={120}
        value={draft.shop}
        disabled={disabled}
        onChange={(e) => onChange({ ...draft, shop: e.target.value })}
        {...fieldError(errors, 'purchase.shop')}
      />
      <TextInput
        label={PURCHASE_WARRANTY_UNTIL}
        type="date"
        value={draft.warrantyUntil}
        disabled={disabled}
        {...(label === null ? {} : { description: label })}
        onChange={(e) => onChange(withWarranty(draft, e.target.value))}
        {...fieldError(errors, 'purchase.warranty_until')}
      />
    </Stack>
  )
}

/** The item screen's Purchase (#377): shown when set, **Add purchase details** otherwise. */
export function PurchaseSection({
  inv,
  item,
  canWrite,
  months,
  receiptAi = null,
}: {
  inv: string
  item: ItemDetail
  canWrite: boolean
  months: number
  /** The item screen's "AI add receipt", drawn beside Add / Edit purchase where it belongs. */
  receiptAi?: ReactNode
}) {
  const qc = useQueryClient()
  const demo = useDemo() !== null
  const p = item.purchase ?? null
  const [editing, setEditing] = useState<PurchaseDraft | null>(null)
  const [deleting, setDeleting] = useState(false)

  const write = useMutation<unknown, ApiError, PurchaseWrite | null>({
    mutationFn: (purchase) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id: item.id } },
          body: { purchase },
        }),
      ),
    onSuccess: async () => {
      setEditing(null)
      await invalidateInventory(qc, inv)
    },
  })
  /** **Attach receipt**: stored, then pointed at. Free: no `ai/` route is called. */
  const attach = useMutation<unknown, ApiError, File>({
    mutationFn: async (file) => {
      const made = await unwrap(
        api.POST('/api/v1/inventories/{inv}/receipts', {
          params: { path: { inv } },
          body: { source: await receiptSourceOf(file) },
        }),
      )
      return unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id: item.id } },
          body: { purchase: { ...purchaseWriteOf(p), receipt_id: made.id } },
        }),
      )
    },
    onSuccess: async () => invalidateInventory(qc, inv),
  })
  const remove = useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/receipts/{id}', { params: { path: { inv, id } } }),
      ),
    onSuccess: async () => {
      setDeleting(false)
      await invalidateInventory(qc, inv)
    },
  })
  const errors = useFieldErrors(write.error)
  const attachInput = useId()

  // A viewer sees what was bought, never the receipt, and has nothing to add.
  if (p === null && !canWrite) return null
  const receiptId = p?.receipt_id ?? null
  const busy = write.isPending || attach.isPending || remove.isPending

  return (
    <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {PURCHASE_TITLE}
        </Title>
        <ErrorBanner error={errors.size === 0 ? (write.error ?? attach.error) : attach.error} />

        {editing !== null ? (
          <form
            noValidate
            onSubmit={(e) => {
              e.preventDefault()
              const w = writeOf(editing)
              if (w !== null) write.mutate(w)
            }}
          >
            <Stack gap="sm">
              <PurchaseFields
                draft={editing}
                onChange={setEditing}
                months={months}
                errors={errors}
                disabled={busy}
              />
              <Group>
                <Button
                  type="submit"
                  loading={write.isPending}
                  disabled={writeOf(editing) === null}
                >
                  {PURCHASE_SAVE}
                </Button>
                <Button type="button" variant="default" onClick={() => setEditing(null)}>
                  {PURCHASE_CANCEL}
                </Button>
                {p === null ? null : (
                  <Button
                    type="button"
                    variant="subtle"
                    color="danger"
                    leftSection={<TrashIcon />}
                    onClick={() => write.mutate(null)}
                    disabled={busy}
                  >
                    {PURCHASE_REMOVE}
                  </Button>
                )}
              </Group>
            </Stack>
          </form>
        ) : p === null ? (
          <Group>
            <Button variant="default" onClick={() => setEditing(draftOf(null))}>
              {PURCHASE_ADD}
            </Button>
            {receiptAi}
          </Group>
        ) : (
          <>
            <PurchaseFacts purchase={p} />
            {canWrite ? (
              <Group>
                <Button variant="default" onClick={() => setEditing(draftOf(p))}>
                  {PURCHASE_EDIT}
                </Button>
                {receiptAi}
              </Group>
            ) : null}
          </>
        )}

        {/* The receipt: editors and owners only -- the document route refuses anyone else. */}
        {canWrite && receiptId !== null ? (
          <Group gap="sm">
            <ReceiptLink inv={inv} id={receiptId} />
            <Button
              variant="subtle"
              color="danger"
              leftSection={<TrashIcon />}
              onClick={() => setDeleting(true)}
              disabled={busy}
            >
              {PURCHASE_DELETE_RECEIPT}
            </Button>
          </Group>
        ) : null}
        {canWrite && receiptId === null ? (
          <div className="fileInputWrap">
            <DemoLock>
              <Button component="label" htmlFor={attachInput} variant="default" disabled={busy}>
                {PURCHASE_ATTACH}
              </Button>
            </DemoLock>
            <input
              id={attachInput}
              className="fileInput"
              type="file"
              accept={RECEIPT_ACCEPT}
              // The label above is the visible control; the input is what a click opens, so a
              // demo (spec D7: no receipts) disables both.
              disabled={busy || demo}
              onChange={(e) => {
                const f = e.currentTarget.files?.[0]
                if (f !== undefined) attach.mutate(f)
              }}
            />
          </div>
        ) : null}
      </Stack>
      <ConfirmDialog
        open={deleting}
        title={PURCHASE_DELETE_RECEIPT}
        body={PURCHASE_DELETE_CONFIRM}
        confirmLabel={PURCHASE_DELETE_RECEIPT}
        destructive
        busy={remove.isPending}
        error={remove.error}
        onCancel={() => {
          setDeleting(false)
          remove.reset()
        }}
        onConfirm={() => {
          if (receiptId !== null) remove.mutate(receiptId)
        }}
      />
    </Paper>
  )
}

function PurchaseFacts({ purchase: p }: { purchase: NonNullable<ItemDetail['purchase']> }) {
  const label = sourceLabel(p.warranty_source)
  const rows: [string, string][] = []
  if (p.price_minor != null)
    rows.push([PURCHASE_PRICE, formatMoney(p.price_minor, p.currency ?? null)])
  if (p.purchased_on != null) rows.push([PURCHASE_DATE, formatDay(p.purchased_on)])
  if (p.shop != null) rows.push([PURCHASE_SHOP, p.shop])
  return (
    <Stack gap={4}>
      <dl style={{ margin: 0 }}>
        {rows.map(([k, v]) => (
          <div key={k}>
            <Text component="dt" fw={600} size="sm">
              {k}
            </Text>
            <Text component="dd" ml={0} mb="xs">
              {v}
            </Text>
          </div>
        ))}
      </dl>
      {p.warranty_until == null ? null : (
        <Text>
          {purchaseWarranty(formatDay(p.warranty_until))}
          {label === null ? '' : ` (${label})`}
        </Text>
      )}
    </Stack>
  )
}

/**
 * **Receipt**, by kind (Decided question 8): an image in a dialog through a plain `<img src>`, a
 * PDF as a download (the document is sandboxed and Chromium renders no PDF in a sandbox), text in
 * a `<pre>` read through the API. Never an object URL.
 */
function ReceiptLink({ inv, id }: { inv: string; id: string }) {
  const [open, setOpen] = useState(false)
  const meta = useQuery<Receipt, ApiError>({
    queryKey: qk.receipt(inv, id),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/receipts/{id}', { params: { path: { inv, id } } })),
  })
  const kind = meta.data?.document_kind
  const text = useQuery<string, ApiError>({
    queryKey: qk.receiptText(inv, id),
    queryFn: async () => {
      const r = await api.GET('/api/v1/inventories/{inv}/receipts/{id}/document', {
        params: { path: { inv, id } },
        parseAs: 'text',
      })
      if (!r.response.ok) throw fromResponse(r.error, r.response)
      return r.data as unknown as string
    },
    enabled: open && kind === 'text',
  })
  if (meta.data === undefined) return null
  const url = meta.data.document_url
  if (kind === 'pdf') {
    return (
      <Anchor href={url} download>
        {PURCHASE_RECEIPT}
      </Anchor>
    )
  }
  return (
    <>
      <Button variant="default" onClick={() => setOpen(true)}>
        {PURCHASE_RECEIPT}
      </Button>
      <Modal
        opened={open}
        onClose={() => setOpen(false)}
        title={PURCHASE_RECEIPT}
        size="lg"
        transitionProps={{ duration: 0 }}
        closeButtonProps={{ 'aria-label': 'Close' }}
      >
        {kind === 'image' ? (
          <img src={url} alt={PURCHASE_RECEIPT} style={{ maxWidth: '100%' }} />
        ) : (
          <pre style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{text.data ?? ''}</pre>
        )}
      </Modal>
    </>
  )
}
