import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { ACTION_HEADER, ASK_SEND } from '@/ai/copy'
import { AskPage } from '@/ai/AskPage'

import { askAnswer, inventory, myAi, proposalView, serverWithAi, thread } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const inv = inventory.id

function withAsk(over: Parameters<typeof serverWithAi>[0] = {}) {
  server.use(
    http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true, ...over }))),
  )
}

function refuse(status: number, code: string, details: Record<string, unknown> | null = null) {
  server.use(
    http.post(`${base}/inventories/:inv/ai/ask`, () =>
      HttpResponse.json({ error: { code, message: 'no', details, request_id: 'r' } }, { status }),
    ),
  )
}

/**
 * An existing, EMPTY conversation.
 *
 * Three tests below assert on the page AFTER an answer, and a first question navigates to
 * `/inv/$inv/ask/$threadId` -- where `renderWithRouter`'s stub tree renders `null`, so the page
 * they are asserting on is gone. Asking inside a thread that already exists is the same code
 * path minus that one navigation, and the navigation itself has its own test.
 */
function withOpenThread() {
  server.use(
    http.get(`${base}/inventories/:inv/ai/threads/:id`, () =>
      HttpResponse.json(thread({ messages: [] })),
    ),
  )
  return thread().id
}

async function ask(question: string) {
  const box = await screen.findByLabelText('Your question')
  await userEvent.type(box, question)
  await userEvent.click(screen.getByRole('button', { name: ASK_SEND }))
  return box
}

describe('AskPage', () => {
  /**
   * **MUST-RUN mutation MW1 (the page half).** A server whose `ai.ask` is false has no chat, and
   * the page draws NOTHING -- not a disabled box, not an explanation of a feature that is not
   * installed -- and asks the server nothing. `useAi()` reads as `NO_AI` while loading and after
   * a failure, so this is also what a broken capability query renders.
   * Mutation: delete `if (!ai.ask) return null` -> `queryByLabelText` finds the box and this
   * fails on the first assertion.
   */
  it('shows nothing about asking, and asks nothing, on a server without it', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () => {
        calls += 1
        return HttpResponse.json({ threads: [] })
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await new Promise((r) => setTimeout(r, 20))
    expect(screen.queryByLabelText('Your question')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: ASK_SEND })).not.toBeInTheDocument()
    expect(screen.queryByRole('log')).not.toBeInTheDocument()
    expect(calls).toBe(0)
  })

  /**
   * The whole loop: the question appears as a turn, the pending line shows while the provider
   * thinks, the answer replaces it, and the items it cited are links to those items.
   * Mutation: render the answer without appending the question turn -> the `You` assertion fails.
   */
  it('turns a question into an answer with the items it rests on', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
    await ask('where is the drill?')

    expect(
      await screen.findByText('The cordless drill is in the Garage, on the second shelf.'),
    ).toBeInTheDocument()
    // Scoped to the transcript: the thread list beside it titles a conversation with its first
    // question, so the same words legitimately appear twice on this page.
    expect(within(screen.getByRole('log')).getByText('where is the drill?')).toBeInTheDocument()
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cordless drill' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items/33333333-3333-7333-8333-333333333333`,
    )
  })

  /**
   * The answer's thread becomes the URL, so a conversation is a link somebody can bookmark, send
   * to their phone and press Back out of -- which is the reason threads are on the server at all.
   * `replace`, so one Back leaves the feature rather than walking back through every question.
   * Mutation: drop the navigate -> the pathname assertion fails.
   */
  it('puts the conversation in the URL once it exists', async () => {
    withAsk()
    const { router } = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await ask('where is the drill?')
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/inv/${inv}/ask/44444444-4444-7444-8444-444444444444`,
      ),
    )
  })

  /**
   * An open conversation is read back from the server and continued in the same box -- and it
   * draws the SAME links a fresh answer does. `ThreadMessage` carries `items`, hydrated at read
   * time under the caller's own membership, so a conversation reopened a month later points at
   * where things are now.
   * Mutation: `turnsOfThread` returning `items: []` -> the `Cordless drill` link assertion fails
   * and a reopened conversation silently loses every link it had.
   */
  it('opens a conversation that already exists, with its links', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={thread().id} />)
    const log = await screen.findByRole('log')
    expect(await within(log).findByText('where is the drill?')).toBeInTheDocument()
    expect(
      screen.getByText('The cordless drill is in the Garage, on the second shelf.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('group', { name: 'Items this answer is about' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cordless drill' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items/33333333-3333-7333-8333-333333333333`,
    )
    expect(screen.getByRole('link', { name: 'New conversation' })).toHaveAttribute(
      'href',
      `/inv/${inv}/ask`,
    )
  })

  /**
   * A follow-up carries the thread, which is what makes it a follow-up rather than a new
   * question about nothing.
   * Mutation: never send `thread_id` -> the body assertion fails.
   */
  it('continues the conversation it is in', async () => {
    withAsk()
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(askAnswer({ answer: 'In the same box.' }))
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={thread().id} />)
    const log = await screen.findByRole('log')
    await within(log).findByText('where is the drill?')
    await ask('and the bits?')
    await screen.findByText('In the same box.')
    expect(bodies[0]).toEqual({ question: 'and the bits?', thread_id: thread().id })
    // And the turns that were already there are still there.
    expect(within(log).getByText('where is the drill?')).toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MW4.** The question is never lost. A provider that broke, a rate limit,
   * an offline browser -- whatever the failure, the words the person typed are still in the box,
   * so trying again is one click and not one retyping. This is the difference between an error
   * and an insult.
   * Mutation: clear `typed` in the mutation's `onSettled` -> `toHaveValue` reads `''`.
   */
  it('keeps the question in the box when the answer fails', async () => {
    withAsk()
    refuse(502, 'bad_gateway', { reason: 'ai_provider' })
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const box = await ask('where is the drill?')

    expect(await screen.findByRole('alert')).toHaveTextContent('No answer this time')
    expect(box).toHaveValue('where is the drill?')
    expect(box).toHaveFocus()
  })

  /**
   * **MUST-RUN mutation MW5.** Nothing of a conversation reaches page storage. A thread is server
   * state, and CLAUDE.md's rule is that no token and no server state goes into page storage; the
   * one carve-out is a per-browser UI preference, which a question is not. The URL and
   * react-query's in-memory cache are the whole of where a conversation lives in this client.
   * Mutation: `sessionStorage.setItem('taldro.pendingQuestion', typed)` before sending -> the
   * `sessionStorage` assertion reads 1.
   */
  it('puts nothing of a conversation into page storage', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
    await ask('where is the drill?')
    await screen.findByText('The cordless drill is in the Garage, on the second shelf.')

    expect(window.sessionStorage.length).toBe(0)
    for (let i = 0; i < window.localStorage.length; i += 1) {
      const key = window.localStorage.key(i)
      expect(['taldro.autoDraft', 'taldro.lastInventory']).toContain(key)
    }
  })

  /**
   * Every failure is a plain sentence, and exactly two of them are their own sentence because
   * there is something the person can go and do. Nothing here makes anybody read a status code.
   * Mutation: drop the `askFailureLine` call and render `error.message` -> every arm fails.
   */
  it('has a plain sentence for every way this can fail', async () => {
    for (const [status, code, details, line] of [
      [403, 'forbidden', { reason: 'ai_allowance_used' }, 'Your AI actions are used up.'],
      [403, 'forbidden', { reason: 'email_unverified' }, 'Confirm your email address to use AI.'],
      [429, 'rate_limited', { retry_after_seconds: 9 }, 'No answer this time'],
      [503, 'unavailable', { reason: 'ai_busy' }, 'No answer this time'],
      [502, 'bad_gateway', { reason: 'ai_provider' }, 'No answer this time'],
    ] as const) {
      withAsk()
      refuse(status, code, details)
      const r = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      await ask('where is the drill?')
      expect(await screen.findByRole('alert')).toHaveTextContent(line)
      r.unmount()
    }
  })

  /**
   * The counter beside the action, because a question spends one AI action exactly as a draft
   * does, and the action is where somebody decides whether to spend it. `null` is "no counter" --
   * an `all` server or an exempted address -- and is not zero.
   * Mutation: render `aiActionsLeft(remaining ?? 0)` -> the second half finds "0 AI actions
   * left" and fails.
   */
  it('counts the free actions down beside the question', async () => {
    withAsk()
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 3 })),
      ),
    )
    const first = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    expect(await screen.findByText('3 AI actions left')).toBeInTheDocument()
    first.unmount()

    withAsk()
    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await screen.findByLabelText('Your question')
    expect(screen.queryByText(/AI action/i)).not.toBeInTheDocument()
  })

  /**
   * Focus comes back to the box after an answer, because the next thing a person does is ask
   * another question and a keyboard user must not have to Tab back through the transcript to get
   * there. The box is also where focus starts.
   * Mutation: drop the `.focus()` in `onSettled` -> `toHaveFocus` fails after the answer.
   */
  it('gives the box the focus to start with, and back after an answer', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
    const box = await screen.findByLabelText('Your question')
    expect(box).toHaveFocus()
    await ask('where is the drill?')
    await screen.findByText('The cordless drill is in the Garage, on the second shelf.')
    expect(box).toHaveFocus()
  })

  /** An empty box sends nothing: a blank question is a 422 and one spent moment for nothing. */
  it('refuses to send an empty question', async () => {
    withAsk()
    let calls = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, () => {
        calls += 1
        return HttpResponse.json(askAnswer())
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const send = await screen.findByRole('button', { name: ASK_SEND })
    expect(send).toBeDisabled()
    await userEvent.click(send)
    expect(calls).toBe(0)
  })

  // --- ask actions (#460) ---

  /** The ask answers with a proposal; confirm is counted, and answers the done view. */
  function withProposal() {
    const calls = { asks: 0, confirms: 0 }
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, () => {
        calls.asks += 1
        return HttpResponse.json(askAnswer({ proposal: proposalView() }))
      }),
      http.post(`${base}/inventories/:inv/ai/proposals/:id/confirm`, () => {
        calls.confirms += 1
        return HttpResponse.json(
          proposalView({
            state: 'confirmed',
            change: {
              change_id: '66666666-6666-7666-8666-666666666666',
              count: 1,
              undo_until: '2099-01-01T00:00:00Z',
              left: [],
            },
          }),
        )
      }),
    )
    return calls
  }

  /**
   * **MUST-RUN mutation MW1.** Nothing changes before the tap: an answer that carries a proposal
   * draws the card and sends nothing until **Do it** is pressed -- through the real page, not a
   * wrapper, so a mount-time effect anywhere on the way would be caught by the flush.
   * Mutation: `ProposalCard` confirms in a `useEffect` on mount -> `confirms` reads 1 after the
   * flush and the first count assertion fails.
   */
  it('an answer with a proposal sends no confirm until Do it is clicked', async () => {
    withAsk()
    const calls = withProposal()
    await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
    await ask('move the drill to the attic')
    expect(await screen.findByText(ACTION_HEADER)).toBeInTheDocument()
    await act(() => new Promise((r) => setTimeout(r, 50)))
    expect(calls.confirms).toBe(0)
    await userEvent.click(screen.getByRole('button', { name: 'Do it' }))
    await waitFor(() => expect(calls.confirms).toBe(1))
    expect(await screen.findByText('Done — 1 change.')).toBeInTheDocument()
  })

  /**
   * MW5. Enter in the question box asks; it is never the card's default button.
   * Mutation: render the card inside an ask `<form>` with Do it `type="submit"` -> Enter submits
   * the form and `confirms` reads 1.
   */
  it('Enter in the question box asks and never confirms', async () => {
    withAsk()
    const calls = withProposal()
    await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
    await ask('move the drill to the attic')
    expect(await screen.findByText(ACTION_HEADER)).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Your question'), 'and the charger{Enter}')
    await waitFor(() => expect(calls.asks).toBe(2))
    await act(() => new Promise((r) => setTimeout(r, 50)))
    expect(calls.confirms).toBe(0)
  })

  /** The card is read back from the stored proposal: a reload draws it exactly as it ended. */
  it('a reloaded thread draws the same card', async () => {
    withAsk()
    const done = proposalView({
      state: 'confirmed',
      change: {
        change_id: '66666666-6666-7666-8666-666666666666',
        count: 3,
        undo_until: '2099-01-01T00:00:00Z',
        left: [],
      },
    })
    const t = thread()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads/:id`, () =>
        HttpResponse.json({
          ...t,
          messages: t.messages.map((m) => (m.role === 'user' ? m : { ...m, proposal: done })),
        }),
      ),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={t.id} />)
    expect(await screen.findByText('Done — 3 changes.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Undo' })).toBeInTheDocument()
    expect(screen.queryByText(ACTION_HEADER)).not.toBeInTheDocument()
  })

  /**
   * Review #5: Ask says who answers, beside the send button, every time and not only in the
   * one-off consent dialog.
   * Mutation: drop `<AiDisclosure>` from `AskPage` -> the test id is missing and this fails.
   */
  it('says who answers, beside the send button', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const line = await screen.findByTestId('ask.disclosure')
    expect(line.textContent).toContain('Anthropic')
  })

  /** The nightly Stryker survivors of #196 in this file. */
  describe('the rest of the page', () => {
    function counting(answer = askAnswer()) {
      const bodies: unknown[] = []
      server.use(
        http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
          bodies.push(await request.json())
          return HttpResponse.json(answer)
        }),
      )
      return bodies
    }

    /**
     * Mutations: `typed.trim()` -> `typed` -> blanks are a question and the spaces go with it;
     * the send guard `question === ''` -> `false` or `'Stryker was here!'`, or `||` -> `&&` ->
     * Enter in an empty box sends a blank question.
     */
    it('sends the question trimmed, and nothing for a box of blanks', async () => {
      withAsk()
      const bodies = counting()
      await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
      const box = await screen.findByLabelText('Your question')
      await userEvent.type(box, '   {Enter}')
      expect(screen.getByRole('button', { name: ASK_SEND })).toBeDisabled()
      await userEvent.clear(box)
      await userEvent.type(box, '  where is the drill?  {Enter}')
      await vi.waitFor(() => expect(bodies).toHaveLength(1))
      expect(bodies[0]).toEqual({ question: 'where is the drill?', thread_id: thread().id })
    })

    /** Mutation: the send guard's `asking.isPending` dropped (`||` -> `&&`) -> Enter twice, two asks. */
    it('sends once while an answer is on its way', async () => {
      withAsk()
      let calls = 0
      server.use(
        http.post(`${base}/inventories/:inv/ai/ask`, async () => {
          calls += 1
          await delay('infinite')
          return HttpResponse.json(askAnswer())
        }),
      )
      await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
      const box = await screen.findByLabelText('Your question')
      await userEvent.type(box, 'where?{Enter}')
      await vi.waitFor(() => expect(calls).toBe(1))
      await userEvent.type(box, '{Enter}')
      await new Promise((r) => setTimeout(r, 20))
      expect(calls).toBe(1)
    })

    /**
     * Mutations: `threadId === null ? { question } : ...` -> `false`, or `{ question }` -> `{}`
     * -> a first question carries `thread_id: null`, or nothing at all.
     */
    it('asks a first question without a thread', async () => {
      withAsk()
      const bodies = counting()
      await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      await ask('where is the drill?')
      await vi.waitFor(() => expect(bodies).toHaveLength(1))
      expect(bodies[0]).toEqual({ question: 'where is the drill?' })
    })

    /** Mutation: `setTyped('')` -> `setTyped('Stryker was here!')` after an answer. */
    it('empties the box once the answer is in', async () => {
      withAsk()
      await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
      const box = await ask('where is the drill?')
      await screen.findByText('The cordless drill is in the Garage, on the second shelf.')
      expect(box).toHaveValue('')
    })

    /**
     * Mutation: drop `setSeq(n)` -> the second question and answer reuse the first one's keys,
     * which React reports and may draw wrongly.
     */
    it('keeps every turn of two questions apart', async () => {
      withAsk()
      const errors = vi.spyOn(console, 'error')
      server.use(
        http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
          const { question } = (await request.json()) as { question: string }
          return HttpResponse.json(askAnswer({ answer: `About ${question}.` }))
        }),
      )
      await renderWithRouter(<AskPage inv={inv} threadId={withOpenThread()} />)
      await ask('drill')
      await screen.findByText('About drill.')
      await ask('saw')
      await screen.findByText('About saw.')
      const log = screen.getByRole('log')
      expect(within(log).getByText('drill')).toBeInTheDocument()
      expect(within(log).getByText('About drill.')).toBeInTheDocument()
      expect(errors.mock.calls.flat().join(' ')).not.toMatch(/same key/)
    })

    /** Mutation: `replace: true` -> `false` -> Back walks through every question asked. */
    it('replaces the history entry when the conversation gets its URL', async () => {
      withAsk()
      const { router } = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      const before = router.history.length
      await ask('where is the drill?')
      await waitFor(() => expect(router.state.location.pathname).toContain('/ask/'))
      expect(router.history.length).toBe(before)
    })

    /**
     * Mutations: `tabIndex={-1}` -> `+1`; `threadId === null ? null : link` -> `false` -> a
     * "New conversation" link on the page that is already a new conversation.
     */
    it('lets the router focus its heading, and offers no new conversation from a new one', async () => {
      withAsk()
      await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      expect(await screen.findByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
      expect(screen.queryByRole('link', { name: 'New conversation' })).not.toBeInTheDocument()
    })

    /** Mutation: drop `e.preventDefault()` on Enter -> the newline lands in the box as well. */
    it('sends on Enter without leaving a newline behind', async () => {
      withAsk()
      refuse(502, 'bad_gateway', { reason: 'ai_provider' })
      await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      const box = await screen.findByLabelText('Your question')
      await userEvent.type(box, 'where is the drill?{Enter}')
      await screen.findByRole('alert')
      expect(box).toHaveValue('where is the drill?')
    })

    /** Mutation: `counter.text === null ? null :` -> `false` -> an empty line beside Send. */
    it('draws no empty line beside Send when there is no counter', async () => {
      withAsk()
      server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
      await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      const send = await screen.findByRole('button', { name: ASK_SEND })
      await new Promise((r) => setTimeout(r, 20))
      expect(send.parentElement?.querySelector('p')).toBeNull()
    })
  })
})
