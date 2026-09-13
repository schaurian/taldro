import { Link, useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { buildUpdateItem, formOf } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import type { ItemDetail } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { ImagePicker } from '@/components/ImagePicker'
import { ItemPicker } from '@/components/ItemPicker'
import { Photo } from '@/components/Photo'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { QrScanner } from '@/components/QrScanner'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

import { useItemQuery, useTrashItem, useUpdateItem } from './useItem'

/**
 * The trash dialog's second sentence. Three cases rather than one string with a pluralised noun:
 * the browser wire gate read "1 item filed inside go with it" off the real dialog, because only
 * the noun was pluralised and not the verb -- and an item with nothing inside was being told
 * "0 items filed inside go with it", which is a sentence about nothing.
 */
function trashBody(childCount: number): string {
  if (childCount === 0) return 'You can restore it from the trash.'
  if (childCount === 1) {
    return '1 item filed inside goes with it. You can restore both from the trash.'
  }
  return `${childCount} items filed inside go with it. You can restore them from the trash.`
}

export function DetailPage({ id }: { id: string }) {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const detail = useItemQuery(inv, id)
  const update = useUpdateItem(inv, id)
  const trash = useTrashItem(inv)
  const toast = useToast()
  const navigate = useNavigate()

  const [form, setForm] = useState<ItemForm | null>(null)
  const [seeded, setSeeded] = useState<ItemDetail | null>(null)
  /** How many times the form has been seeded. The `ImagePicker`'s key; see below. */
  const [seeds, setSeeds] = useState(0)
  const [picking, setPicking] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [scanning, setScanning] = useState(false)
  const children = useInfiniteItems(inv, id, '')

  /**
   * Re-seed whenever the server body changes, so a save (which invalidates and refetches) leaves
   * the form holding what the server now has rather than what was typed against the old body.
   *
   * Adjusted during render against the body already seeded from, rather than in an effect: React
   * re-runs the body before committing anything, so the form never paints against the old item,
   * and `react-hooks/set-state-in-effect` is right that the effect version is a wasted commit.
   * Same shape, and the same reason, as the search box in `ListPage.tsx`.
   *
   * The comparison is by reference and that is deliberate. React Query's structural sharing
   * hands back the SAME object when a refetch produced a deeply equal body, so a background
   * refresh that changed nothing does not throw away what the user has typed; one that did
   * change something is a different object and does.
   *
   * `seeds` counts the seedings, and is the `ImagePicker`'s key. Every other field on this form
   * shows its form value directly, so a re-seed is visible in the input the moment it happens.
   * The picker shows `form.image` too -- which is why it takes it as `value`, and why whether a
   * removal is pending is derived there rather than held -- but the PREVIEW of a freshly picked
   * photo is a data URL the form does not carry, and that one piece of state a re-seed cannot
   * reach. Without the key the picker goes on showing a photo `form.image` no longer carries,
   * and the next save reports "Saved." for a photo that was never uploaded. Keying on the count
   * rather than on `item.updated_at` because the form re-seeds on ANY difference in the body,
   * and a child added elsewhere changes `child_count` without touching `updated_at`.
   */
  if (detail.isSuccess && detail.data !== seeded) {
    setSeeded(detail.data)
    setForm(formOf(detail.data))
    setSeeds((n) => n + 1)
  }

  const errors = useFieldErrors(update.error)
  const err = update.error === null ? null : toApiError(update.error)
  const taken = err?.code === 'tag_taken' ? err.objectDetail() : null
  const conflict =
    taken !== null && typeof taken.tag === 'string' && typeof taken.item_id === 'string'
      ? { tag: taken.tag, itemId: taken.item_id, inv }
      : null
  const cycle = err?.code === 'cycle'
  const banner = err !== null && errors.size === 0 && conflict === null && !cycle ? err : null

  if (detail.isError && toApiError(detail.error).code === 'not_found') {
    return (
      <EmptyState
        title="That item is not here"
        body="It is in the trash, or it was purged, or it belongs to an inventory you are no longer in."
        action={
          // The second link is the point of this state: a trashed item 404s on this route, so
          // the screen has to say where it went. It could only be written once task 8 had
          // registered `/inv/$inv/trash` -- a `Link`'s `to` is typed against the registered
          // tree, so one to a route that does not exist would not compile, and a plain anchor
          // to it would have been a 404 on top of a 404.
          <p>
            <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
              Back to the items
            </Link>{' '}
            <Link to="/inv/$inv/trash" params={{ inv }}>
              Check the trash
            </Link>
          </p>
        }
      />
    )
  }
  if (detail.isError) {
    // Everything that is not a 404 -- a 403 from a membership that was just revoked, a 500, a
    // dropped connection -- is a state the reader can act on. Without this branch they all fell
    // through to the loading paragraph below and sat there forever, with no message and no way
    // to try again. Same shape as the list screen's banner.
    //
    // `refetch` returns a promise nothing here awaits -- the banner is driven by the query's own
    // state -- so it is discarded explicitly. (`useInfiniteItems` wraps its own `refetch` the
    // same way, which is why the list screen's `onRetry={list.refetch}` reads shorter.)
    return <ErrorBanner error={detail.error} onRetry={() => void detail.refetch()} />
  }
  if (!detail.isSuccess || form === null) {
    return <p>Loading…</p>
  }

  const item = detail.data
  const dirty = Object.keys(buildUpdateItem(item, form)).length > 0

  return (
    <>
      <Breadcrumbs inv={inv} path={item.path} currentName={item.name} />
      <h1 tabIndex={-1}>{item.name}</h1>
      <ErrorBanner error={banner} />
      {cycle ? (
        <p className="fieldError" role="alert">
          That move would put the item inside itself or inside one of its own contents.
        </p>
      ) : null}

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          // Save is disabled while `buildUpdateItem` is empty (see `dirty`), and a disabled
          // default button also cancels HTML's implicit submission -- so a submit only ever
          // carries a non-empty body. The screen has one answer to "nothing changed", the
          // disabled button, rather than a guard here that nothing could reach.
          update.mutate(buildUpdateItem(item, form), { onSuccess: () => toast('Saved.') })
        }}
      >
        <label htmlFor="name">Name</label>
        <input
          id="name"
          type="text"
          required
          maxLength={200}
          readOnly={!caps.write}
          value={form.name}
          onChange={(e) => setForm({ ...form, name: e.target.value })}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />

        <label htmlFor="description">Description</label>
        <textarea
          id="description"
          rows={4}
          maxLength={10000}
          readOnly={!caps.write}
          value={form.description}
          onChange={(e) => setForm({ ...form, description: e.target.value })}
          {...fieldAria(errors, 'description')}
        />
        <FieldError errors={errors} field="description" />

        <label htmlFor="quantity">Quantity</label>
        <input
          id="quantity"
          type="number"
          min={0}
          max={1000000}
          readOnly={!caps.write}
          value={form.quantity}
          onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
          {...fieldAria(errors, 'quantity')}
        />
        <FieldError errors={errors} field="quantity" />

        {caps.write ? (
          <>
            <ImagePicker
              key={seeds}
              current={item.image ?? null}
              value={form.image}
              onPicked={(w) => setForm({ ...form, image: w })}
              onRemoved={() => setForm({ ...form, image: null })}
              disabled={update.isPending}
            />
            <TagInput
              tags={form.tags}
              onChange={(tags) => setForm({ ...form, tags })}
              errors={errors}
              conflict={conflict}
              onScan={() => setScanning(true)}
            />
            <PropertiesEditor
              properties={form.properties}
              onChange={(properties) => setForm({ ...form, properties })}
              errors={errors}
            />
            <button type="submit" disabled={update.isPending || !dirty}>
              {update.isPending ? 'Saving…' : 'Save'}
            </button>
          </>
        ) : (
          <>
            <Photo image={item.image ?? null} alt={item.name} size="full" />
            <ReadOnlyFacts tags={item.tags} properties={item.properties} />
          </>
        )}
      </form>

      <section>
        <h2>Where it lives</h2>
        <p>
          {item.parent_id == null
            ? 'At the top level.'
            : `Inside ${item.path.at(-1)?.name ?? 'another item'}.`}
        </p>
        {caps.write ? (
          <>
            <button type="button" onClick={() => setPicking(true)}>
              Move…
            </button>
            {item.parent_id == null ? null : (
              <button
                type="button"
                onClick={() =>
                  // The one control in the whole UI that sends parent_id: null.
                  update.mutate(
                    { parent_id: null },
                    { onSuccess: () => toast('Moved to the top level.') },
                  )
                }
              >
                Move to the top level
              </button>
            )}
          </>
        ) : null}
      </section>

      <section>
        <h2>Contents ({item.child_count})</h2>
        {children.items.length === 0 ? (
          <p className="muted">Nothing is filed inside this.</p>
        ) : (
          <ul>
            {children.items.map((c) => (
              <li key={c.id}>
                <Link to="/inv/$inv/items/$id" params={{ inv, id: c.id }}>
                  {c.name}
                </Link>
              </li>
            ))}
          </ul>
        )}
        <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: id }}>
          Browse what is inside
        </Link>
      </section>

      {caps.write ? (
        <section className="dangerZone">
          <h2>Trash</h2>
          <p>Everything filed inside this goes to the trash with it. You can restore it later.</p>
          {/* The ellipsis is the screen's word for "this opens a dialog", as on Move… above --
              and it keeps this control's name distinct from the dialog's own confirm button. */}
          <button type="button" className="danger" onClick={() => setConfirming(true)}>
            Move to trash…
          </button>
        </section>
      ) : null}

      {/* Beside the tag editor rather than on its own screen: sticking a QR label on a box and
          scanning it straight into the item is the one-handed flow the tags exist for. The
          scanned text is appended, never substituted -- an item may carry up to 100 tags -- and
          a duplicate is dropped for the reason `TagInput`'s own Add drops one, which is that the
          API answers 422 for two equal tags on one item. */}
      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          setScanning(false)
          const t = text.trim()
          if (t !== '' && !form.tags.includes(t)) setForm({ ...form, tags: [...form.tags, t] })
        }}
      />

      <ItemPicker
        open={picking}
        inv={inv}
        excludeId={id}
        title={`Move ${item.name} into…`}
        onCancel={() => setPicking(false)}
        onPick={(target) => {
          setPicking(false)
          update.mutate({ parent_id: target }, { onSuccess: () => toast('Moved.') })
        }}
      />

      <ConfirmDialog
        open={confirming}
        title={`Move ${item.name} to the trash`}
        body={trashBody(item.child_count)}
        confirmWord={item.name}
        confirmLabel="Move to trash"
        destructive
        busy={trash.isPending}
        error={trash.error}
        onCancel={() => {
          setConfirming(false)
          // A failed delete's error outlives the dialog, so without this the next one opens with
          // the previous attempt's banner already on it. Task 4's SettingsPage has the same bug.
          trash.reset()
        }}
        onConfirm={() =>
          trash.mutate(id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`${item.name} is in the trash.`)
              void navigate({ to: '/inv/$inv/items', params: { inv }, search: { parent: 'root' } })
            },
          })
        }
      />
    </>
  )
}

function ReadOnlyFacts({
  tags,
  properties,
}: {
  tags: string[]
  properties: Record<string, string>
}) {
  return (
    <>
      <h2>Tags</h2>
      {tags.length === 0 ? <p className="muted">None.</p> : <p>{tags.join(', ')}</p>}
      <h2>Properties</h2>
      {Object.keys(properties).length === 0 ? (
        <p className="muted">None.</p>
      ) : (
        <dl>
          {Object.entries(properties).map(([k, v]) => (
            <div key={k}>
              <dt>{k}</dt>
              <dd>{v}</dd>
            </div>
          ))}
        </dl>
      )}
    </>
  )
}
