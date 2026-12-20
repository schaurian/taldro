import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ThreadList } from '@/ai/ThreadList'

import { envelope, inventory, serverWithAi, threadSummary } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const inv = inventory.id

/** The list only asks when the server answers questions, so every test here says so. */
function withAsk() {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
}

describe('ThreadList', () => {
  /**
   * The sentence beside the list is the whole privacy story of this feature, and it states NO
   * number of days: the retention is a server setting no endpoint publishes, and a page that
   * printed "30 days" would be stating something it cannot read. It says who can see them, why
   * they are kept, that they go away, and what you can do now -- and the two actions it names
   * are buttons on this very screen.
   * Mutation: drop the paragraph -> the `getByText` fails.
   */
  it('says in one plain sentence what is kept and what you can do about it', async () => {
    withAsk()
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const sentence = await screen.findByText(/Only you can see these conversations\./)
    expect(sentence).toHaveTextContent('deleted after a while without use')
    expect(sentence.textContent ?? '').not.toMatch(/\d/)
    expect(
      await screen.findByRole('button', { name: 'Delete all conversations' }),
    ).toBeInTheDocument()
  })

  /** Each row opens its conversation; the row is a link, so it is a middle-click and a bookmark. */
  it('lists the conversations, newest use first, each one a link', async () => {
    withAsk()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({
          threads: [
            threadSummary({
              id: 'T1',
              title: 'where is the drill?',
              updated_at: '2026-09-18T09:59:00Z',
            }),
            threadSummary({
              id: 'T2',
              title: 'how many hammers?',
              updated_at: '2026-09-11T09:00:00Z',
            }),
          ],
        }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const list = await screen.findByRole('list', { name: 'Earlier conversations' })
    // `findAllBy*`: the `<ul>` is rendered before its data arrives, so waiting for the container
    // proves nothing -- the rows are what this test is about.
    const links = await within(list).findAllByRole('link')
    expect(links[0]).toHaveTextContent('where is the drill?')
    expect(links[0]).toHaveAttribute('href', `/inv/${inv}/ask/T1`)
    expect(links[1]).toHaveTextContent('how many hammers?')
    expect(within(list).getAllByText(/^Last used /)).toHaveLength(2)
  })

  /** Nothing yet is a sentence, not an empty list with a heading over it. */
  it('says so when there are none', async () => {
    withAsk()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () => HttpResponse.json({ threads: [] })),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    expect(await screen.findByText('No conversations yet.')).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: 'Delete all conversations' }),
    ).not.toBeInTheDocument()
  })

  /**
   * One conversation, gone, with no confirmation: it is one row, it is the person's own words,
   * and the app confirms what is destructive and irreversible for OTHERS -- an inventory, a
   * member, the trash -- not every delete.
   * Mutation: drop the mutation call -> `deleted` stays null.
   */
  it('deletes one conversation', async () => {
    withAsk()
    let deleted: string | null = null
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({ threads: [threadSummary({ id: 'T1' })] }),
      ),
      http.delete(`${base}/inventories/:inv/ai/threads/:id`, ({ params }) => {
        deleted = String(params['id'])
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete this conversation' }))
    await waitFor(() => expect(deleted).toBe('T1'))
  })

  /**
   * The per-row delete is an icon with an accessible name, not a worded button: the words were cut
   * off beside a conversation title at 390 px.
   * Mutation: render the words as the button's text again -> its text content is not empty.
   */
  it('deletes a row with an icon that still has a name', async () => {
    withAsk()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({ threads: [threadSummary({ id: 'T1' })] }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const button = await screen.findByRole('button', { name: 'Delete this conversation' })
    expect(button).toHaveTextContent(/^$/)
    expect(button.querySelector('svg')).not.toBeNull()
  })

  /**
   * All of them IS confirmed, because it is the one action here that cannot be undone and cannot
   * be judged from one row. It uses the app's own `ConfirmDialog`, which is the only modal this
   * app opens.
   * Mutation: call the mutation straight from the button -> `calls` is 1 before the confirm and
   * the first assertion fails.
   */
  it('confirms before deleting all of them', async () => {
    withAsk()
    let calls = 0
    server.use(
      http.delete(`${base}/inventories/:inv/ai/threads`, () => {
        calls += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete all conversations' }))
    expect(calls).toBe(0)
    expect(
      await screen.findByText(/Every conversation you have had about this inventory/),
    ).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Delete them all' }))
    await waitFor(() => expect(calls).toBe(1))
  })

  /**
   * A list that failed to load says so and can be asked again from the banner.
   * Mutation: the banner's `onRetry` -> `() => undefined` (ThreadList.tsx:49) -> Retry does
   * nothing and the list never arrives.
   */
  it('retries a list that failed to load', async () => {
    withAsk()
    let fail = true
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        fail
          ? HttpResponse.json(envelope('not_found', 'No list here'), { status: 404 })
          : HttpResponse.json({
              threads: [threadSummary({ id: 'T1', title: 'where is the drill?' })],
            }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const banner = await screen.findByRole('alert')
    fail = false
    await userEvent.click(within(banner).getByRole('button', { name: 'Retry' }))
    expect(await screen.findByRole('link', { name: 'where is the drill?' })).toBeInTheDocument()
  })

  /**
   * A single delete that fails says so.
   * Mutation: `removeOne.error ?? removeAll.error` -> `&&` (ThreadList.tsx:50) -> the failure of
   * one delete is silent.
   */
  it('says so when deleting one conversation fails', async () => {
    withAsk()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({ threads: [threadSummary({ id: 'T1' })] }),
      ),
      http.delete(`${base}/inventories/:inv/ai/threads/:id`, () =>
        HttpResponse.json(envelope('not_found', 'That conversation is gone'), { status: 404 }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete this conversation' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('That conversation is gone')
  })

  /**
   * The open conversation stands out in the list, in weight; the list carries no bullets.
   * Mutations: `t.id === openId` -> `true`/`false`/`!==` (ThreadList.tsx:75); the list's
   * `{ listStyle: 'none' }` -> `{}` or `''` (:60).
   */
  it('marks the open conversation, in a list without bullets', async () => {
    withAsk()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({
          threads: [
            threadSummary({ id: 'T1', title: 'first' }),
            threadSummary({ id: 'T2', title: 'second' }),
          ],
        }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId="T2" />)
    const open = await screen.findByRole('link', { name: 'second' })
    const other = screen.getByRole('link', { name: 'first' })
    expect(getComputedStyle(open).fontWeight).toBe('700')
    expect(getComputedStyle(other).fontWeight).toBe('500')
    expect(screen.getByRole('list', { name: 'Earlier conversations' }).style.listStyle).toBe('none')
  })

  /**
   * The delete-all dialog closes once the delete has gone through, and Cancel closes it without
   * one.
   * Mutations: the `onSuccess` option -> `{}` / `() => undefined` / `setConfirming(true)`
   * (ThreadList.tsx:130); `onCancel` -> `() => undefined` / `setConfirming(true)` (:132).
   */
  it('closes the delete-all dialog on success and on cancel', async () => {
    withAsk()
    let calls = 0
    server.use(
      http.delete(`${base}/inventories/:inv/ai/threads`, () => {
        calls += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const all = await screen.findByRole('button', { name: 'Delete all conversations' })

    await userEvent.click(all)
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
    await waitFor(() =>
      expect(screen.queryByText(/Every conversation you have had/)).not.toBeInTheDocument(),
    )
    expect(calls).toBe(0)

    await userEvent.click(all)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete them all' }))
    await waitFor(() => expect(calls).toBe(1))
    await waitFor(() =>
      expect(screen.queryByText(/Every conversation you have had/)).not.toBeInTheDocument(),
    )
  })
})
