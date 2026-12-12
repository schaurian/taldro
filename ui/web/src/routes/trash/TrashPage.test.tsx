import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { TrashPage, trashCountLine, trashRetentionLine } from '@/routes/trash/TrashPage'

import { envelope, inventory, item, serverInfo, trashEntry } from '../../../test/fixtures'
import { base, trashEntries } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/**
 * The screen needs an inventory scope for `caps`, a QueryClient and the ToastProvider -- the
 * toast is where a restore says where the item actually landed. `renderWithRouter` supplies all
 * three, and a router besides, which this screen does not need today but the shell around it
 * always has; the scope goes inside the node it mounts, because context flows down.
 */
function wrapAs(role: Role, node: ReactNode) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
      {node}
    </InventoryContext.Provider>,
  )
}

/** The `<li>` a row's name sits in, which is where that row's own controls are. */
function rowOf(name: HTMLElement): HTMLElement {
  const li = name.closest('li')
  if (li === null) throw new Error('the row is not in a list item')
  return li
}

/**
 * The dialog a control belongs to, for asserting WHERE a failure is reported.
 *
 * `[role="dialog"]`, not the `dialog` element: the confirm is a Mantine `Modal` now, which is a
 * portalled div carrying the role rather than the native element.
 */
function dialogOf(control: HTMLElement): HTMLElement {
  const dialog = control.closest<HTMLElement>('[role="dialog"]')
  if (dialog === null) throw new Error('that control is not inside a dialog')
  return dialog
}

/** Opens one row's purge confirmation and confirms it, name typed. */
async function purgeRow(name: string) {
  const row = rowOf(await screen.findByText(name))
  await userEvent.click(within(row).getByRole('button', { name: /delete forever/i }))
  await userEvent.type(screen.getByLabelText(new RegExp(`type ${name} to confirm`, 'i')), name)
  await userEvent.click(screen.getByRole('button', { name: /^delete forever$/i }))
}

describe('TrashPage', () => {
  it('lists each trashed root with what went with it', async () => {
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('Shelf B')).toBeInTheDocument()
    // `contains`, never `child_count`: the shelf's live children are 0 because they went to the
    // trash with it, and printing that number would read as "nothing inside".
    expect(screen.getByText(/4 things inside it went with it/)).toBeInTheDocument()
    expect(screen.getByText('Loose screw')).toBeInTheDocument()
    // And the name is not a link: `get_item` is called with `include_trashed = false`, so the
    // detail route 404s for every row here and the link would lead straight back.
    expect(within(rowOf(screen.getByText('Shelf B'))).queryByRole('link')).not.toBeInTheDocument()
  })

  it('renders the photo a trashed item still has', async () => {
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByRole('img', { name: 'Shelf B' })).toHaveAttribute(
      'src',
      trashEntries[0]!.item.image!.thumb_url,
    )
  })

  it('explains that the listing shows subtree roots only', async () => {
    // Otherwise "I trashed 5 things and the trash shows 2" reads as data loss.
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText(/only the top of each group/i)).toBeInTheDocument()
  })

  /**
   * Review r1, #10: "removed automatically after a while" became the server's own number.
   * Mutation: hard-code 30 in `trashRetentionLine` -> the 45 is not found.
   */
  it('says how many days the server keeps the trash', async () => {
    server.use(
      http.get(`${base}/server`, () =>
        HttpResponse.json(serverInfo({ retention: { trash_days: 45, ask_thread_days: 30 } })),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText(/removed for good after 45 days\./)).toBeInTheDocument()
  })

  it('says the trash keeps things until emptied where the server never removes them', () => {
    expect(trashRetentionLine(0)).toBe('Trashed items stay until you empty the trash.')
    expect(trashRetentionLine(null)).toBe('Trashed items are removed automatically after a while.')
  })

  it('restores a row and removes it from the list', async () => {
    let restored: string | null = null
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) => {
        restored = params.id as string
        return HttpResponse.json({ ...trashEntries[1]!.item, deleted_at: null })
      }),
      // After the restore the listing no longer carries it.
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json(restored === null ? trashEntries : [trashEntries[0]!]),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Loose screw'))
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    await screen.findByText(/restored/i)
    expect(restored).toBe(trashEntries[1]!.item.id)
    // The invalidation is the point: a row that stays on screen invites a second press, which
    // is a 409 on an item that is already live.
    await waitFor(() => expect(screen.queryByText('Loose screw')).not.toBeInTheDocument())
  })

  it('says where a restore put things, because it is not always where they were', async () => {
    // API spec section 9: a restore reattaches the subtree to its nearest LIVE ancestor, so an
    // item whose own container is still in the trash comes back somewhere else entirely. That
    // is the branch this test's NAME promises, and reaching it takes a handler that answers
    // with a parent: `item()` defaults `parent_id` to null and every other restore in this file
    // takes the default, so without this the suite only ever rendered the top-level wording --
    // which contains the phrase "nearest surviving container" itself, so the regex that used to
    // stand here passed on the opposite case and proved nothing about this one.
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) =>
        HttpResponse.json({
          ...item(0),
          id: params.id as string,
          deleted_at: null,
          parent_id: trashEntries[0]!.item.id,
        }),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Loose screw'))
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(
      await screen.findByText(/has been restored into its nearest surviving container/i),
    ).toBeInTheDocument()
    // And it does not claim the top level, which is where the other branch would have put it.
    expect(screen.queryByText(/top level/i)).not.toBeInTheDocument()
  })

  it('says a restore landed at the top level, and why that is not where it was', async () => {
    // The other branch: `parent_id` comes back null, which means every container this item was
    // filed in is still in the trash. "Restored" on its own would read as the app having lost
    // the filing, so the sentence says where it went AND why that is not where it was.
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Loose screw'))
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(await screen.findByText(/has been restored to the top level/i)).toBeInTheDocument()
    expect(screen.getByText(/may still be in the trash/i)).toBeInTheDocument()
  })

  it('greys out the Restore of the row being restored, and no other', async () => {
    // `restore` is one mutation for the whole list, so disabling on the bare `isPending` takes
    // every Restore on the screen down together. The two-row fixture makes that invisible and a
    // real trash makes it read as a freeze, so both rows are asserted here, mid-request.
    let release: () => void = () => undefined
    const held = new Promise<void>((resolve) => {
      release = () => resolve()
    })
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, async ({ params }) => {
        await held
        return HttpResponse.json({ ...item(0), id: params.id as string, deleted_at: null })
      }),
    )
    await wrapAs('owner', <TrashPage />)
    const screw = rowOf(await screen.findByText('Loose screw'))
    const shelf = rowOf(screen.getByText('Shelf B'))
    await userEvent.click(within(screw).getByRole('button', { name: /restore/i }))
    await waitFor(() =>
      expect(within(screw).getByRole('button', { name: /restore/i })).toBeDisabled(),
    )
    expect(within(shelf).getByRole('button', { name: /restore/i })).toBeEnabled()
    release()
    // Settled before the test ends, rather than leaving a request in flight across teardown.
    await screen.findByText(/has been restored/i)
  })

  it('counts a subtree of one and a trash of one group in the singular', async () => {
    // `wentWithIt`, `purgeBody` and `emptyBody` were each split into cases to get exactly this
    // wording right -- one pluralised noun produces "1 item filed inside go too", and a subtree
    // of one told about nothing understates what the confirm is about to destroy. The fixture
    // the rest of this file uses reaches none of those cases: it has `contains` of 4 and 0, and
    // two groups, so all three singular branches shipped without ever having been rendered.
    server.use(
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json([trashEntry(902, 1, { name: 'Drawer C' })]),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Drawer C'))
    expect(within(row).getByText(/1 thing inside it went with it/)).toBeInTheDocument()

    await userEvent.click(within(row).getByRole('button', { name: /delete forever/i }))
    expect(
      screen.getByText(/1 item filed inside goes too\. This cannot be undone\./i),
    ).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))

    await userEvent.click(screen.getByRole('button', { name: /empty the trash/i }))
    expect(
      screen.getByText(/^One group, and everything filed inside it, is removed permanently\./i),
    ).toBeInTheDocument()
  })

  it('treats a 409 not_trashed as a stale list, not as an error banner', async () => {
    // Someone else restored it in another tab. The list is wrong, not the request.
    //
    // The listing changes its answer once the 409 has been raised, which is what the other tab
    // did to it. Asserting the toast alone was not enough: the toast says IN WORDS that the list
    // has been refreshed, and deleting `refreshStale()` from the mutation's `onError` left that
    // sentence over a screen still showing the row -- with every test green, because none of
    // them asked the listing a second question.
    let raised = false
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, () => {
        raised = true
        return HttpResponse.json(envelope('not_trashed', 'that item is live'), { status: 409 })
      }),
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json(raised ? [trashEntries[0]!] : trashEntries),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Loose screw'))
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(await screen.findByText(/already been restored/i)).toBeInTheDocument()
    // The refresh the toast promises, and the reason it is promised: a dead row left on screen
    // invites a second press, which is another 409 on an item that is already live.
    await waitFor(() => expect(screen.queryByText('Loose screw')).not.toBeInTheDocument())
    // `ErrorBanner` is the only `role="alert"` on this screen, and this is not one.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('purges one row only after its name is typed', async () => {
    let purged = 0
    server.use(
      http.delete(`${base}/inventories/:inv/trash/:id`, () => {
        purged += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Shelf B'))
    await userEvent.click(within(row).getByRole('button', { name: /delete forever/i }))
    // What the confirmation has to say out loud: the blast radius is the whole subtree.
    expect(screen.getByText(/4 items filed inside go too/i)).toBeInTheDocument()
    const confirm = screen.getByRole('button', { name: /^delete forever$/i })
    expect(confirm).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/type Shelf B to confirm/i), 'Shelf B')
    await userEvent.click(confirm)
    await screen.findByText(/gone for good/i)
    // Not inside a `waitFor`: that one passes the moment the counter first reaches 1, so a
    // duplicate DELETE a tick later would go unnoticed.
    expect(purged).toBe(1)
  })

  it('reports a restore that really fails in the page banner', async () => {
    // Restore is the only mutation here with no dialog of its own, so the page is where its
    // failure belongs -- and the row stays, because nothing came back.
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, () =>
        HttpResponse.json(envelope('internal', 'the screw could not be restored'), { status: 500 }),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    const row = rowOf(await screen.findByText('Loose screw'))
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent(/could not be restored/i)
    expect(banner.closest('[role="dialog"]')).toBeNull()
    expect(screen.getByText('Loose screw')).toBeInTheDocument()
    // A failure is not a stale row: nothing is announced in the live region.
    expect(
      within(screen.getByRole('status')).queryByText(/already been restored/i),
    ).not.toBeInTheDocument()
  })

  it('treats a 404 on a purge as a stale row: the dialog closes and the toast says why', async () => {
    // The case deviation 4 exists for. Staging answers a purge of something already purged --
    // and a trash of something already trashed -- with 404 `not_found`, NOT the 409
    // `not_trashed` the brief predicted, so `isStaleRow` covers both codes. Without this test
    // narrowing the predicate back to `not_trashed` would leave all the other tests green and
    // put a red banner over the commonest race on the screen.
    // Same shape as the 409 above, for the same reason: the listing answers differently once
    // the purge has been refused, so the row can only leave the screen if the mutation's
    // `onError` actually refetched it.
    let refused = false
    server.use(
      http.delete(`${base}/inventories/:inv/trash/:id`, () => {
        refused = true
        return HttpResponse.json(envelope('not_found', 'no such trashed item'), { status: 404 })
      }),
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json(refused ? [trashEntries[1]!] : trashEntries),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    await purgeRow('Shelf B')
    // The app's one live region -- the toasts -- says what happened, and the dialog is gone:
    // there is nothing left to confirm, because what it would destroy is destroyed already.
    expect(
      await within(screen.getByRole('status')).findByText(/already been restored/i),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^delete forever$/i })).not.toBeInTheDocument()
    // And the list caught up with what the toast says about it.
    await waitFor(() => expect(screen.queryByText('Shelf B')).not.toBeInTheDocument())
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('keeps the purge dialog open, with the failure on it, when the purge really fails', async () => {
    // The other half of the branch above: a failure the reader CAN act on stays put, beside the
    // control that produced it, and the row stays in the trash because nothing was destroyed.
    server.use(
      http.delete(`${base}/inventories/:inv/trash/:id`, () =>
        HttpResponse.json(envelope('internal', 'the shelf could not be removed'), { status: 500 }),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    await purgeRow('Shelf B')
    // `findByRole`, singular: one failed request raises exactly one banner. The page-level one
    // and the dialog's own would both be `role="alert"`, and two would fail this line.
    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent(/could not be removed/i)
    const confirm = screen.getByRole('button', { name: /^delete forever$/i })
    expect(dialogOf(confirm)).toContainElement(banner)
    // And nothing was announced: this is a failure, not a stale row.
    expect(
      within(screen.getByRole('status')).queryByText(/already been restored/i),
    ).not.toBeInTheDocument()
    expect(screen.getByText('Shelf B')).toBeInTheDocument()
  })

  it('empties the trash only after the word is typed', async () => {
    let emptied = 0
    server.use(
      http.delete(`${base}/inventories/:inv/trash`, () => {
        emptied += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await wrapAs('owner', <TrashPage />)
    await userEvent.click(await screen.findByRole('button', { name: /empty the trash/i }))
    const confirm = screen.getByRole('button', { name: /^empty the trash$/i })
    // The one irreversible control that takes everything at once. It is armed by typing, like
    // every other destructive control in this app.
    expect(confirm).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/type empty to confirm/i), 'empty')
    await userEvent.click(confirm)
    await screen.findByText(/the trash has been emptied/i)
    expect(emptied).toBe(1)
  })

  it('keeps the empty-the-trash dialog open, with the failure on it, when it fails', async () => {
    server.use(
      http.delete(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json(envelope('internal', 'the trash could not be emptied'), { status: 500 }),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    await userEvent.click(await screen.findByRole('button', { name: /empty the trash/i }))
    await userEvent.type(screen.getByLabelText(/type empty to confirm/i), 'empty')
    await userEvent.click(screen.getByRole('button', { name: /^empty the trash$/i }))
    // Singular again: the dialog owns this failure, and nothing was destroyed, so the list and
    // the confirmation both stay exactly where they were.
    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent(/could not be emptied/i)
    expect(dialogOf(screen.getByRole('button', { name: /^empty the trash$/i }))).toContainElement(
      banner,
    )
    expect(screen.getByText('Shelf B')).toBeInTheDocument()
  })

  it('shows a viewer the list and no destructive control at all', async () => {
    await wrapAs('viewer', <TrashPage />)
    await screen.findByText('Shelf B')
    expect(screen.queryByRole('button', { name: /restore/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete forever/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /empty the trash/i })).not.toBeInTheDocument()
  })

  it('offers an empty state rather than a bare heading', async () => {
    server.use(http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json([])))
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText(/the trash is empty/i)).toBeInTheDocument()
    // And nothing to empty: the control that destroys everything is not offered over nothing.
    expect(screen.queryByRole('button', { name: /empty the trash/i })).not.toBeInTheDocument()
  })
})

/** Rows T2, T3 and T5 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android Trash screen', () => {
  it('counts what is in the trash in plain words (row T2, design review r2)', async () => {
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('2 things')).toBeInTheDocument()
    expect(screen.queryByText(/the server lists at most/)).not.toBeInTheDocument()
  })

  // Mutation: drop the `n >= TRASH_CAP` line of trashCountLine -> "1000 things".
  it('says "1000+ things" at the listing cap, where the list may be cut', () => {
    expect(trashCountLine(true, 1000)).toBe('1000+ things')
    expect(trashCountLine(true, 999)).toBe('999 things')
    expect(trashCountLine(true, 1)).toBe('1 thing')
  })

  it('says nothing it does not know yet (row T2)', async () => {
    let release = () => {}
    const held = new Promise<void>((resolve) => {
      release = () => resolve()
    })
    server.use(
      http.get(`${base}/inventories/:inv/trash`, async () => {
        await held
        return HttpResponse.json(trashEntries)
      }),
    )
    await wrapAs('owner', <TrashPage />)
    // "0 things" before the first answer would be a claim about a listing nobody has seen.
    expect(screen.getByText('Looking in the trash…')).toBeInTheDocument()
    expect(screen.queryByText(/the server lists at most/)).not.toBeInTheDocument()
    release()
    await screen.findByText('Shelf B')
  })

  it('says the count and nothing else over an empty trash (row T2)', async () => {
    server.use(http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json([])))
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('0 things')).toBeInTheDocument()
    expect(screen.queryByText(/the server lists at most/)).not.toBeInTheDocument()
    // Release polish: the note about grouped rows explains rows; over an empty trash there are
    // none. Mutation (TE1): render the note unconditionally -> fails.
    expect(screen.queryByText(/removed automatically/)).not.toBeInTheDocument()
  })

  it('dates a row the way the app does (row T3)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json([
          trashEntry(903, 4, { name: 'Crate', deleted_at: '2026-03-01T09:00:00Z' }),
        ]),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    expect(
      await screen.findByText('4 things inside it went with it · removed 1 Mar'),
    ).toBeInTheDocument()
  })

  it('says only when, for a row that took nothing with it (row T3)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json([
          trashEntry(904, 0, { name: 'Screw', deleted_at: '2026-03-01T09:00:00Z' }),
        ]),
      ),
    )
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('removed 1 Mar')).toBeInTheDocument()
  })

  it('says where a trashed thing lands, in the app’s words (row T5)', async () => {
    server.use(http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json([])))
    await wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('The trash is empty')).toBeInTheDocument()
    expect(
      screen.getByText('Anything you remove lands here first, with everything that was inside it.'),
    ).toBeInTheDocument()
  })
})
