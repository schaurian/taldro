import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { IndexPage } from '@/routes/inventories/IndexPage'
import { INVITE_CODE, envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

describe('IndexPage', () => {
  it('lists every inventory with its role and item count', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Kitchen')).toBeInTheDocument()
    expect(screen.getByText(/Owner/)).toBeInTheDocument()
    expect(screen.getByText(/3 items/)).toBeInTheDocument()
  })

  it('creates one and shows it without a manual reload', async () => {
    const made: unknown[] = []
    server.use(
      http.post(`${base}/inventories`, async ({ request }) => {
        made.push(await request.json())
        return HttpResponse.json({ ...inventory, id: 'new-id', name: 'Shed' }, { status: 201 })
      }),
      http.get(`${base}/inventories`, () =>
        HttpResponse.json(
          made.length === 0
            ? [inventory]
            : [inventory, { ...inventory, id: 'new-id', name: 'Shed' }],
        ),
      ),
    )
    await renderWithRouter(<IndexPage />)
    await screen.findByText('Kitchen')
    await userEvent.type(screen.getByLabelText(/new inventory/i), 'Shed')
    await userEvent.click(screen.getByRole('button', { name: /create/i }))
    expect(await screen.findByText('Shed')).toBeInTheDocument()
    expect(made[0]).toEqual({ name: 'Shed' })
  })

  it('offers importing beside creating, because both make an inventory', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByRole('heading', { name: 'Import' })).toBeInTheDocument()
    expect(
      screen.getByText(
        'Restore a zip made by Export inventory, from this server or another one. It becomes a new inventory that only you are in.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('Other members are not brought across; you become the owner.'),
    ).toBeInTheDocument()
  })

  /**
   * Review r2: the list was big underlined teal links with nothing marking where the reader is.
   * Each card is one target with its name in the ink, and the current one carries a checkmark and
   * `aria-current`, as on the apps.
   * Mutation: compare against an id that is never the current one -> no checkmark, no
   * aria-current; put the default underline back -> the stretched link loses `taldro-stretch`.
   */
  it('marks the inventory the reader is in, and makes every card one target', async () => {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([inventory, { ...inventory, id: 'other-id', name: 'Shed' }]),
      ),
    )
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      await renderWithRouter(<IndexPage />)
      const kitchen = await screen.findByRole('link', { name: 'Kitchen' })
      const shed = screen.getByRole('link', { name: 'Shed' })
      expect(kitchen).toHaveAttribute('aria-current', 'true')
      expect(shed).not.toHaveAttribute('aria-current')
      expect(kitchen.closest('li')?.querySelector('svg[data-icon="check"]')).not.toBeNull()
      expect(shed.closest('li')?.querySelector('svg[data-icon="check"]')).toBeNull()
      for (const a of [kitchen, shed]) {
        expect(a).toHaveClass('taldro-stretch')
        expect(a.closest('li')).toHaveClass('taldro-tile')
      }
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })

  /**
   * Review r2, P1-5: native has **Join with a code** and the web did not. The code previews what
   * it opens in the apps' words ("Garage · Can edit"), and Join accepts it and opens the
   * inventory.
   * Mutation: drop the `accept.mutate` call -> nothing is posted and the location stays `/`;
   * render `preview.data.role` raw -> the preview reads "Garage · editor".
   */
  it('joins with a code, previewing what it opens', async () => {
    let accepted: string | null = null
    server.use(
      http.post(`${base}/invites/:code/accept`, ({ params }) => {
        accepted = String(params['code'])
        return HttpResponse.json({ ...inventory, id: 'joined-id', name: 'Garage' })
      }),
    )
    const { router } = await renderWithRouter(<IndexPage />)
    expect(await screen.findByRole('heading', { name: 'Join with a code' })).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Invite code'), INVITE_CODE)
    expect(await screen.findByText('Garage · Can edit')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Join' }))
    await waitFor(() => expect(accepted).toBe(INVITE_CODE))
    await waitFor(() => expect(router.state.location.pathname).toBe('/inv/joined-id'))
  })

  it('says why a code does not open anything', async () => {
    await renderWithRouter(<IndexPage />)
    await userEvent.type(await screen.findByLabelText('Invite code'), 'nope1234')
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.queryByTestId('join.preview')).not.toBeInTheDocument()
  })

  it('offers an empty state rather than a blank page', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText(/no inventories yet/i)).toBeInTheDocument()
  })
})

/** Row S14 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android Inventories screen', () => {
  it('says the role as a word on every card (row S14)', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Owner · 3 items')).toBeInTheDocument()
  })

  it('counts one item in the singular (row S14)', async () => {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([{ ...inventory, role: 'editor', item_count: 1 }]),
      ),
    )
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Can edit · 1 item')).toBeInTheDocument()
  })

  it('says how to get into somebody else’s when there are none (row S14)', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('No inventories yet')).toBeInTheDocument()
    expect(screen.getByText("Create one, or join someone else's with a code.")).toBeInTheDocument()
  })
})

/** Survivors of the nightly Stryker run (#77) on IndexPage.tsx; each test names its mutations. */
describe('IndexPage, at its edges', () => {
  const newName = () => screen.getByLabelText(/new inventory name/i)
  const createButton = () => screen.getByRole('button', { name: /^(create|creating…)$/i })

  /** Mutation: `tabIndex={-1}` -> `+1` (IndexPage.tsx:37). */
  it('lets the title take focus without a stop in the tab order', async () => {
    await renderWithRouter(<IndexPage />)
    expect(screen.getByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
  })

  /** Mutation: the banner's `onRetry` -> `() => undefined` (:40). */
  it('retries a list that failed to load', async () => {
    let fail = true
    server.use(
      http.get(`${base}/inventories`, () =>
        fail
          ? HttpResponse.json(envelope('not_found', 'No list here'), { status: 404 })
          : HttpResponse.json([inventory]),
      ),
    )
    await renderWithRouter(<IndexPage />)
    const banner = await screen.findByText('No list here')
    fail = false
    await userEvent.click(
      within(banner.closest('[role="alert"]') as HTMLElement).getByRole('button', {
        name: 'Retry',
      }),
    )
    expect(await screen.findByRole('link', { name: 'Kitchen' })).toBeInTheDocument()
  })

  /**
   * Nothing in the list and no empty state before it arrives; no empty state beside cards; the
   * cards link to their inventory, in a list without bullets.
   * Mutations: `list.isSuccess`/`length === 0` -> `true` (:42); `list.data ?? []` -> a list with
   * one made-up entry (:58); `{ listStyle: 'none' }` -> `{}` or `''` (:56); the link's
   * `params` -> `{}` (:79).
   */
  it('shows cards, and the empty state only for an empty list', async () => {
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.get(`${base}/inventories`, async () => {
        await held
        return HttpResponse.json([inventory])
      }),
    )
    await renderWithRouter(<IndexPage />)
    const list = screen.getAllByRole('list')[0]!
    expect(within(list).queryByRole('listitem')).not.toBeInTheDocument()
    expect(screen.queryByText('No inventories yet')).not.toBeInTheDocument()
    release()
    const kitchen = await screen.findByRole('link', { name: 'Kitchen' })
    expect(kitchen).toHaveAttribute('href', `/inv/${inventory.id}`)
    expect(screen.queryByText('No inventories yet')).not.toBeInTheDocument()
    expect(kitchen.closest('ul')!.style.listStyle).toBe('none')
  })

  /**
   * The inventory the reader is in has the heavier border; the others do not.
   * Mutations: the current card's style -> `{}` or its colour -> `''` (:72).
   */
  it('draws the current inventory with a heavier border', async () => {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([inventory, { ...inventory, id: 'other-id', name: 'Shed' }]),
      ),
    )
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      await renderWithRouter(<IndexPage />)
      const kitchen = (await screen.findByRole('link', { name: 'Kitchen' })).closest('li')!
      const shed = screen.getByRole('link', { name: 'Shed' }).closest('li')!
      expect(kitchen.style.borderWidth).toBe('2px')
      expect(kitchen.style.borderColor).toBe('var(--foreground)')
      expect(shed.style.borderWidth).toBe('')
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })

  /**
   * Create is off until there is a name that is more than spaces, says it is working while the
   * request is out, keeps the page where it is on submit, and empties the box once it worked.
   * Mutations: `create.isPending || name.trim() === ''` -> `&&`, `name.trim() === ''` -> `false`,
   * `name.trim()` -> `name` (:130); `'Creating…'` -> `''` (:133); `preventDefault()` dropped
   * (:105); the `onSuccess` option -> `{}`, its arrow -> `() => undefined`, `''` -> a word (:106).
   */
  it('creates only a real name, says it is working, and empties the box after', async () => {
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.post(`${base}/inventories`, async () => {
        await held
        return HttpResponse.json({ ...inventory, id: 'new-id', name: 'Shed' }, { status: 201 })
      }),
    )
    await renderWithRouter(<IndexPage />)
    await screen.findByRole('link', { name: 'Kitchen' })
    expect(createButton()).toBeDisabled()
    await userEvent.type(newName(), '   ')
    expect(createButton()).toBeDisabled()
    await userEvent.clear(newName())
    await userEvent.type(newName(), 'Shed')
    expect(createButton()).toBeEnabled()
    expect(fireEvent.submit(createButton().closest('form')!)).toBe(false)
    expect(await screen.findByRole('button', { name: /Creating…/ })).toBeInTheDocument()
    release()
    await waitFor(() => expect(newName()).toHaveValue(''))
  })

  /**
   * A refusal about the name sits on the name field and not in a banner; any other refusal is a
   * banner.
   * Mutations: `errors.size === 0` -> `true`/`false`/`!==` (:113); the field key `'name'` -> `''`
   * (:123).
   */
  it('puts a name refusal on the field and anything else in a banner', async () => {
    let field = true
    server.use(
      http.post(`${base}/inventories`, () =>
        field
          ? HttpResponse.json(
              envelope('validation_failed', 'no', [{ field: 'name', message: 'is too long' }]),
              { status: 422 },
            )
          : HttpResponse.json(envelope('conflict', 'Something else went wrong'), { status: 409 }),
      ),
    )
    await renderWithRouter(<IndexPage />)
    await screen.findByRole('link', { name: 'Kitchen' })
    await userEvent.type(newName(), 'Shed')
    await userEvent.click(createButton())
    await waitFor(() => expect(newName()).toHaveAccessibleDescription(/is too long/))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    field = false
    await userEvent.click(createButton())
    expect(await screen.findByText('Something else went wrong')).toBeInTheDocument()
  })

  /**
   * Join is off for an empty or blank code, sends the code without the spaces around it, keeps
   * the page where it is, and the box does not check spelling.
   * Mutations: `typed === ''` -> `false`, `''` -> a word, `&&` (:207); `code.trim()` -> `code`
   * (:161); `preventDefault()` dropped (:170); `typed === ''` -> `false` / `''` -> a word (:171);
   * `spellCheck={false}` -> `true` (:191).
   */
  it('joins only a real code, trimmed', async () => {
    let accepted: string | null = null
    server.use(
      http.post(`${base}/invites/:code/accept`, ({ params }) => {
        accepted = String(params['code'])
        return HttpResponse.json({ ...inventory, id: 'joined-id', name: 'Garage' })
      }),
    )
    // Every accept that leaves, matched or not: the empty-code guard's mutants send
    // `/invites//accept`, which the handler above never sees.
    const accepts: string[] = []
    const onRequest = ({ request }: { request: Request }) => {
      const path = new URL(request.url).pathname
      if (path.endsWith('/accept')) accepts.push(path)
    }
    server.events.on('request:start', onRequest)
    const { router } = await renderWithRouter(<IndexPage />)
    const box = await screen.findByLabelText('Invite code')
    const join = screen.getByRole('button', { name: 'Join' })
    expect(box).toHaveAttribute('spellcheck', 'false')
    expect(join).toBeDisabled()
    // An empty form submitted anyway (Enter in the box) sends nothing.
    expect(fireEvent.submit(join.closest('form')!)).toBe(false)
    await userEvent.type(box, '   ')
    expect(join).toBeDisabled()
    await userEvent.type(box, `${INVITE_CODE}  `)
    expect(await screen.findByText('Garage · Can edit')).toBeInTheDocument()
    expect(accepted).toBeNull()
    await userEvent.click(join)
    await waitFor(() => expect(accepted).toBe(INVITE_CODE))
    await waitFor(() => expect(router.state.location.pathname).toBe('/inv/joined-id'))
    server.events.removeListener('request:start', onRequest)
    // The empty submit above sent nothing: the one accept is the real code's.
    // Mutations: `typed === ''` -> `false`, `''` -> a word (:171).
    expect(accepts).toEqual([`${new URL(base).pathname}/invites/${INVITE_CODE}/accept`])
  })

  /**
   * The preview and its failure speak for the code that settled, and vanish the moment the box
   * holds something else; a failed Join is forgotten as soon as the code changes.
   * Mutations: `settled === typed` -> `true` (:184, :198); `accept.reset()` dropped (:195).
   */
  it('drops a stale preview, a stale failure and a failed join as the code changes', async () => {
    server.use(
      http.post(`${base}/invites/:code/accept`, () =>
        HttpResponse.json(envelope('gone', 'That code is used up'), { status: 410 }),
      ),
    )
    await renderWithRouter(<IndexPage />)
    const box = await screen.findByLabelText('Invite code')
    await userEvent.type(box, 'nope1234')
    expect(await screen.findByText('no such invite')).toBeInTheDocument()
    await userEvent.type(box, 'x')
    expect(screen.queryByText('no such invite')).not.toBeInTheDocument()

    await userEvent.clear(box)
    await userEvent.type(box, INVITE_CODE)
    expect(await screen.findByTestId('join.preview')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Join' }))
    expect(await screen.findByText('That code is used up')).toBeInTheDocument()
    await userEvent.type(box, 'x')
    expect(screen.queryByTestId('join.preview')).not.toBeInTheDocument()
    expect(screen.queryByText('That code is used up')).not.toBeInTheDocument()
  })
})
