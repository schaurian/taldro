import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { KeyForm } from '@/plan/KeyForm'
import { KEY_CLAIMED, KEY_HINT_FREE, KEY_SIGNATURE } from '@/plan/copy'

import { PLAN_KEY, envelope, teamsPlan } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

/** Anything, as text, without throwing on a value JSON cannot hold. */
function asText(v: unknown): string {
  if (typeof v === 'string') return v
  try {
    return JSON.stringify(v) ?? String(v)
  } catch {
    return String(v)
  }
}

/**
 * jsdom has no IndexedDB, so nothing could be FOUND there afterwards. What can be checked is that
 * nothing opens a database at all: every IndexedDB write starts with `indexedDB.open`, and this
 * app has no reason to call it.
 */
function watchIndexedDb() {
  const open = vi.fn(() => ({}))
  const idb = {
    open,
    deleteDatabase: vi.fn(),
    databases: vi.fn(() => Promise.resolve([])),
    cmp: vi.fn(),
  }
  vi.stubGlobal('indexedDB', idb)
  return { idb, open }
}

/** Every page storage jsdom has, cookies included, searched for the key -- names AND values. */
function storedAnywhere(key: string): string[] {
  const found: string[] = []
  const stores = [
    ['localStorage', window.localStorage],
    ['sessionStorage', window.sessionStorage],
  ] as const
  for (const [name, store] of stores) {
    for (let i = 0; i < store.length; i += 1) {
      const k = store.key(i) ?? ''
      if (k.includes(key) || (store.getItem(k) ?? '').includes(key)) found.push(`${name}:${k}`)
    }
  }
  if (document.cookie.includes(key)) found.push('cookie')
  return found
}

function refuseKey(status: number, code: string, details: Record<string, unknown> | null) {
  server.use(
    http.post(`${base}/me/plan/redeem`, () =>
      HttpResponse.json(envelope(code, 'the API said this', details), { status }),
    ),
  )
}

async function paste(text: string) {
  const field = screen.getByLabelText('Plan key')
  await userEvent.click(field)
  await userEvent.paste(text)
  return field
}

describe('KeyForm', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  /**
   * A key arrives by mail, and mail clients wrap long lines and indent quoted ones. Every
   * whitespace character goes -- not only the ends -- and the field shows what will be sent.
   * Mutation: `raw.trim()` instead of removing every whitespace -> the field keeps the inner line
   * break and the `toHaveValue` assertion fails.
   */
  it('removes the spaces and line breaks a mail client put into the key', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/plan/redeem`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(teamsPlan())
      }),
    )
    await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />)
    const wrapped = `  ${PLAN_KEY.slice(0, 30)}\n    ${PLAN_KEY.slice(30)} \r\n`
    const field = await paste(wrapped)
    expect(field).toHaveValue(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    await waitFor(() => expect(bodies).toEqual([{ key: PLAN_KEY }]))
  })

  /**
   * **MUST-RUN mutations MB1 and MB2.** The key is in the request body and nowhere else: not in
   * any page storage (IndexedDB is never even opened), not in the address or the history state,
   * not in the log, not in the query cache -- and not left in the mutation cache once it has done
   * its job.
   *
   * MB1: write the key to `sessionStorage` before sending ("to survive a reload") ->
   * `expect(storedAnywhere(PLAN_KEY)).toEqual([])` reads `['sessionStorage:taldro.planKey']`.
   * Nothing else in the app writes `sessionStorage` at all.
   *
   * MB2: delete `redeem.reset()` from the success path -> the final `waitFor` times out with the
   * key still in the mutation's `variables`. `gcTime: 0` only starts once the LAST observer lets
   * go, and the form's observer stays subscribed for as long as the form is mounted unless
   * `reset()` releases it -- nothing else does.
   */
  it('keeps the key out of page storage, the address, the log and the caches', async () => {
    window.sessionStorage.clear()
    const { idb, open } = watchIndexedDb()
    // The stand-in is the one the page sees, however it spells it.
    expect(window.indexedDB).toBe(idb)
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) =>
      vi.spyOn(console, m),
    )
    const qc = makeQueryClient()
    const { router } = await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />, qc)

    const field = await paste(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    expect(await screen.findByText('Plan key accepted.')).toBeInTheDocument()

    // The field lets go of it the moment it has done its job.
    expect(field).toHaveValue('')
    // Page storage, cookies included -- and nothing at all in sessionStorage.
    expect(storedAnywhere(PLAN_KEY)).toEqual([])
    expect(window.sessionStorage.length).toBe(0)
    // IndexedDB: never opened.
    expect(open).not.toHaveBeenCalled()
    // The address and the history state: the router's and the window's.
    expect(router.state.location.href).not.toContain(PLAN_KEY)
    expect(asText(router.state.location.state)).not.toContain(PLAN_KEY)
    expect(window.location.href).not.toContain(PLAN_KEY)
    expect(asText(window.history.state)).not.toContain(PLAN_KEY)
    // The log.
    for (const spy of spies) {
      for (const call of spy.mock.calls) expect(call.map(asText).join(' ')).not.toContain(PLAN_KEY)
    }
    // The caches: the answer is kept (it names the key by `key_id`); the key is not.
    expect(
      asText(
        qc
          .getQueryCache()
          .getAll()
          .map((q) => q.state.data),
      ),
    ).not.toContain(PLAN_KEY)
    await waitFor(() =>
      expect(
        asText(
          qc
            .getMutationCache()
            .getAll()
            .map((m) => m.state.variables ?? null),
        ),
      ).not.toContain(PLAN_KEY),
    )
  })

  /**
   * A refused key stays in the field -- fixing a truncated paste is one edit, the question box's
   * rule on the ask page -- and still reaches no storage, no address and no log.
   * Mutation: clear the field on error -> `toHaveValue(PLAN_KEY)` fails.
   */
  it('keeps a refused key in the field to fix, and still stores it nowhere', async () => {
    window.sessionStorage.clear()
    refuseKey(403, 'forbidden', { reason: 'plan_key_signature' })
    const { router } = await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />)
    const field = await paste(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(KEY_SIGNATURE)
    expect(field).toHaveValue(PLAN_KEY)
    expect(storedAnywhere(PLAN_KEY)).toEqual([])
    expect(router.state.location.href).not.toContain(PLAN_KEY)
  })

  /**
   * The component prints the table's line for the reason, never the API's own message. The
   * whole table is pinned in `copy.test.ts`; this pins that the form reads it.
   * Mutation: render `redeem.error.message` -> both assertions read "the API said this".
   */
  it('tells a key it cannot verify and a key someone else holds apart', async () => {
    refuseKey(403, 'forbidden', { reason: 'plan_key_signature' })
    const first = await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />)
    await paste(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(KEY_SIGNATURE)
    first.unmount()

    refuseKey(409, 'conflict', { reason: 'plan_key_claimed' })
    await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />)
    await paste(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(KEY_CLAIMED)
    expect(screen.queryByText('the API said this')).not.toBeInTheDocument()
  })

  /**
   * The browser is asked not to remember, correct or spell-check the key -- enhanced
   * spell-checking sends field text to a cloud service -- and the field has no `name` inside a
   * POST form, so even a native submit could not put it in an address.
   * Mutation: drop `spellCheck={false}` -> the `spellcheck` assertion fails.
   */
  it('asks the browser not to remember, correct or spell-check the key', async () => {
    await renderWithRouter(<KeyForm hint={KEY_HINT_FREE} />)
    const field = screen.getByLabelText('Plan key')
    expect(field).toHaveAttribute('spellcheck', 'false')
    expect(field).toHaveAttribute('autocomplete', 'off')
    expect(field).toHaveAttribute('autocapitalize', 'off')
    expect(field).not.toHaveAttribute('name')
    expect(field.closest('form')).toHaveAttribute('method', 'post')
  })
})
