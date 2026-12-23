import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  FIND_AGAIN,
  FIND_CREATE,
  FIND_FAILED,
  FIND_LIST_LABEL,
  FIND_MAYBE,
  FIND_NONE_TITLE,
  FIND_NOT_IT,
  FIND_OPTION,
  FIND_TITLE,
  FIND_WORDS_NOTE,
  FIND_WORKING,
  NO_COUNTER,
  findNoneBody,
  findSure,
} from '@/ai/copy'
import { FindByPhoto } from '@/ai/FindByPhoto'
import { dropPhoto, peekPhoto } from '@/ai/photoHandoff'
import type { FindAnswer, ImageWrite } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'

import {
  aiDraft,
  envelope,
  findAnswer,
  findCandidate,
  imageInfo,
  inventory,
  myAi,
} from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

function props(over: Partial<Parameters<typeof FindByPhoto>[0]> = {}) {
  return {
    inv: inventory.id,
    canWrite: true,
    generic: false,
    counter: NO_COUNTER,
    onCreate: vi.fn(),
    ...over,
  }
}

function findHandler(answer: FindAnswer, calls?: { n: number }) {
  return http.post(`${base}/inventories/:inv/ai/find`, () => {
    if (calls !== undefined) calls.n += 1
    return HttpResponse.json(answer)
  })
}

function findFailing(status: number, code: string, details: unknown) {
  return http.post(`${base}/inventories/:inv/ai/find`, () =>
    HttpResponse.json(envelope(code, 'no', details), { status }),
  )
}

/** A file the picker can hand to `toImageWrite`; the canvas behind it is always mocked. */
function pickable(): File {
  return new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' })
}

/**
 * The whole gesture: choose a photograph, then press the action that spends. The label is
 * "Add a photo" the first time and "Replace the photo" once one is showing, so the control is
 * found by either name -- a find that failed keeps its photo on screen.
 */
async function choosePhoto() {
  vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
  await userEvent.upload(screen.getByLabelText(/add a photo|replace the photo/i), pickable())
  await userEvent.click(await screen.findByRole('button', { name: FIND_OPTION }))
}

afterEach(() => {
  dropPhoto()
})

describe('FindByPhoto', () => {
  it('takes a photo, says what it is doing, and names the one it is sure of', async () => {
    server.use(
      findHandler(
        findAnswer({
          sure: true,
          candidates: [
            findCandidate({ name: 'Bohrmaschine', path: [{ id: 'g', name: 'Garage' }] }, 1),
            findCandidate({ name: 'Handsaege' }, 2),
          ],
        }),
      ),
    )
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByRole('heading', { name: findSure('Bohrmaschine') })).toBeVisible()
    expect(screen.getByRole('heading', { name: FIND_TITLE })).toBeVisible()
    // Where it is, out of the candidate's own path -- which is the answer to the question the
    // photograph was asking.
    expect(screen.getByText('in Garage')).toBeVisible()
    // The others are there, and they are behind something.
    expect(screen.queryByText('Handsaege')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: FIND_NOT_IT }))
    expect(screen.getByRole('link', { name: 'Handsaege' })).toBeVisible()
  })

  /**
   * The progress line, which is the only thing on screen between pressing and an answer. It is
   * the action's own label, so a person tabbing the surface hears it on the control they
   * pressed rather than in a second live region beside it (`AiAction`).
   */
  it('says it is looking while the provider thinks', async () => {
    let release: () => void = () => undefined
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.post(`${base}/inventories/:inv/ai/find`, async () => {
        await gate
        return HttpResponse.json(findAnswer({ candidates: [findCandidate()] }))
      }),
    )
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByRole('button', { name: FIND_WORKING })).toBeDisabled()
    release()
    await screen.findByRole('heading', { name: FIND_MAYBE })
  })

  it('lists them all when it is not sure, with the list named and in the API’s order', async () => {
    server.use(
      findHandler(
        findAnswer({
          sure: false,
          candidates: [
            findCandidate({ name: 'Regal A' }, 1),
            findCandidate({ name: 'Regal B' }, 2),
          ],
        }),
      ),
    )
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByRole('heading', { name: FIND_MAYBE })).toBeVisible()
    const list = screen.getByRole('list', { name: FIND_LIST_LABEL })
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(2)
    expect(rows.map((r) => within(r).getByRole('link').textContent)).toEqual(['Regal A', 'Regal B'])
    // Nothing claims one of them: there is no "Looks like" heading and no expander.
    expect(screen.queryByRole('button', { name: FIND_NOT_IT })).not.toBeInTheDocument()
  })

  /**
   * The word path says so. Without embeddings the score is a reciprocal rank, the floor and the
   * margin mean nothing, and nothing is ever `sure` -- so the list is a guess about words and
   * the line under the heading is what says that out loud.
   */
  it('says when the server matched on words alone', async () => {
    server.use(findHandler(findAnswer({ matched: 'words', candidates: [findCandidate()] })))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByText(FIND_WORDS_NOTE)).toBeVisible()
  })

  it('says so when nothing is near, and names what it looked for', async () => {
    server.use(findHandler(findAnswer({ candidates: [], draft: { name: 'Espressomaschine' } })))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByText(FIND_NONE_TITLE)).toBeVisible()
    expect(screen.getByText(findNoneBody('Espressomaschine'))).toBeVisible()
  })

  /**
   * The way forward is in EVERY state, not only the empty one. The measurement is why (spec):
   * an item this inventory does not hold still scores near the nearest thing it does, so
   * "could be one of these" is often the honest way of saying "none of these", and a person
   * looking at three rows that are not it needs the way forward on that screen.
   * Mutation: render `FIND_CREATE` only in the `none` branch -> the `sure` and `maybe` cases
   * fail.
   */
  it.each<[string, FindAnswer]>([
    ['sure', findAnswer({ sure: true, candidates: [findCandidate()] })],
    [
      'maybe',
      findAnswer({ sure: false, candidates: [findCandidate({}, 1), findCandidate({}, 2)] }),
    ],
    ['none', findAnswer({ candidates: [] })],
  ])('offers the way forward in the %s state', async (_name, answer) => {
    server.use(findHandler(answer))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    expect(await screen.findByRole('button', { name: FIND_CREATE })).toBeVisible()
    expect(screen.getByRole('button', { name: FIND_AGAIN })).toBeVisible()
  })

  /**
   * A viewer may look something up and may not create; a control that is not offered is a 403
   * that cannot happen, which is this app's rule everywhere.
   */
  it('offers a viewer the find and not the create', async () => {
    server.use(findHandler(findAnswer({ candidates: [] })))
    await renderWithRouter(<FindByPhoto {...props({ canWrite: false })} />)
    await choosePhoto()

    expect(await screen.findByText(FIND_NONE_TITLE)).toBeVisible()
    expect(screen.queryByRole('button', { name: FIND_CREATE })).not.toBeInTheDocument()
  })

  /**
   * The operator's cap is a sentence the person can act on, in the action's own slot; everything
   * else -- a provider that broke, a timeout, and a `501` -- is one line that makes nobody read a
   * status code. There is no plan and no link to one (2026-12-22).
   * Mutation: drop the `ai_allowance_used` arm of `answerableRefusal` -> the first alert reads
   * the generic failure line.
   */
  it('words the spent cap in its own sentence, and everything else in one line', async () => {
    server.use(findFailing(403, 'forbidden', { reason: 'ai_allowance_used' }))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    const notice = await screen.findByRole('alert')
    expect(notice).toHaveTextContent('Your AI actions are used up.')
    expect(within(notice).queryByRole('link')).not.toBeInTheDocument()

    server.use(findFailing(501, 'not_implemented', null))
    await userEvent.click(screen.getByRole('button', { name: FIND_AGAIN }))
    await choosePhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(FIND_FAILED)
  })

  /**
   * THE money rule of this client (MF9, MUST-RUN). The draft came back WITH the answer -- one
   * provider call, already paid for -- so the hand-off is a navigation carrying an object and
   * not a second request. A second call here would double the cost of every find that ends in
   * a create, which is the flow this feature exists for.
   * Mutation: `onCreate` calls `useDraftFromPhoto` -> `draftCalls` reaches 1 and this fails.
   */
  it('creating from the photo makes no second AI call', async () => {
    const find = { n: 0 }
    let draftCalls = 0
    server.use(
      findHandler(findAnswer({ candidates: [], draft: { name: 'Espressomaschine' } }), find),
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        draftCalls += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    const onCreate = vi.fn()
    await renderWithRouter(<FindByPhoto {...props({ onCreate })} />)
    await choosePhoto()
    await userEvent.click(await screen.findByRole('button', { name: FIND_CREATE }))

    expect(find.n).toBe(1)
    expect(draftCalls).toBe(0)
    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0]?.[0]).toMatchObject({ name: 'Espressomaschine' })
  })

  /**
   * The photograph goes with the draft. The create form needs it -- the whole gesture is "this
   * thing in my hand is not in here yet" -- and it travels in memory rather than in the
   * router's state, because `toImageWrite` answers up to 14 MB and `pushState` throws above
   * about 2 MB (`ai/photoHandoff.ts`).
   * Mutation: drop the `handPhoto` call -> `peekPhoto` answers null and this fails.
   */
  it('hands the photograph over with the draft', async () => {
    server.use(findHandler(findAnswer({ candidates: [] })))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(peekPhoto(inventory.id)).toBeNull()

    await userEvent.click(await screen.findByRole('button', { name: FIND_CREATE }))
    expect(peekPhoto(inventory.id)).toEqual(PHOTO)
  })

  /**
   * The way back, from an answer and from a failure alike: the answer goes, the photograph
   * stays, and the next press is a fresh attempt rather than a second look at a stale one.
   */
  it('clears the answer and keeps the photo for another try', async () => {
    server.use(findHandler(findAnswer({ candidates: [findCandidate({ name: 'Regal A' })] })))
    await renderWithRouter(<FindByPhoto {...props()} />)
    await choosePhoto()

    await screen.findByRole('heading', { name: FIND_MAYBE })
    await userEvent.click(screen.getByRole('button', { name: FIND_AGAIN }))
    expect(screen.queryByRole('heading', { name: FIND_MAYBE })).not.toBeInTheDocument()
    // The photograph is still on screen, and the action is ready to spend on it again.
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeVisible()
    expect(screen.getByRole('button', { name: FIND_OPTION })).toBeEnabled()
  })

  /**
   * Nothing to run on is nothing to press: the action is disabled until a photograph has been
   * chosen, which is `AiAction`'s `onRun === null`.
   */
  it('offers no action before there is a photograph', async () => {
    await renderWithRouter(<FindByPhoto {...props()} />)
    expect(screen.getByRole('button', { name: FIND_OPTION })).toBeDisabled()
  })

  /** The nightly Stryker survivors of #196 in this file. */
  describe('the rest of the surface', () => {
    /**
     * Mutations: `' › '` -> `''` in the trail; `Box64`'s body -> `{}` or `candidate.image ?? null`
     * -> `&& null` -> the row has no photo.
     */
    it('draws a row with its photo and its whole trail', async () => {
      server.use(
        findHandler(
          findAnswer({
            sure: true,
            candidates: [
              findCandidate(
                {
                  name: 'Drill',
                  image: imageInfo(),
                  path: [
                    { id: 'g', name: 'Garage' },
                    { id: 's', name: 'Shelf B' },
                  ],
                },
                1,
              ),
            ],
          }),
        ),
      )
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      const row = (await screen.findByRole('link', { name: 'Drill' })).closest('li') as HTMLElement
      expect(within(row).getByText('in Garage › Shelf B')).toBeInTheDocument()
      expect(within(row).getByRole('img', { name: 'Drill' })).toHaveAttribute(
        'src',
        imageInfo().thumb_url,
      )
    })

    /**
     * Mutations: `path.length === 0` -> `false` -> "in " for a top-level thing;
     * `where === null ? null :` -> `false` -> an empty line under it; `others.length === 0 ?
     * null :` -> `false` -> a "Not it" with nothing behind it.
     */
    it('says nothing about where a top-level thing is, and offers no others when there are none', async () => {
      server.use(
        findHandler(findAnswer({ sure: true, candidates: [findCandidate({ name: 'Drill' }, 1)] })),
      )
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      const row = (await screen.findByRole('link', { name: 'Drill' })).closest('li') as HTMLElement
      expect(row).not.toHaveTextContent(/\bin\b/)
      for (const p of row.querySelectorAll('p')) expect(p.textContent).not.toBe('')
      expect(screen.queryByRole('button', { name: FIND_NOT_IT })).not.toBeInTheDocument()
    })

    /** Mutation: `state.note === null ? null :` -> `false` -> an empty line under the heading. */
    it('draws no note line when the match was not on words alone', async () => {
      server.use(
        findHandler(findAnswer({ candidates: [findCandidate({}, 1), findCandidate({}, 2)] })),
      )
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      const answer = await screen.findByTestId('find.answer')
      const heading = within(answer).getByRole('heading', { name: FIND_MAYBE })
      expect(heading.nextElementSibling?.tagName).toBe('UL')
    })

    /**
     * Mutations: `find.reset()` in `onPicked` dropped -> a new photograph keeps the old answer;
     * `setShowOthers(false)` there -> `true` -> the next answer opens with its others showing.
     */
    it('starts over, others folded, when another photograph is picked', async () => {
      server.use(
        findHandler(
          findAnswer({
            sure: true,
            candidates: [findCandidate({ name: 'Drill' }, 1), findCandidate({ name: 'Saw' }, 2)],
          }),
        ),
      )
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      await userEvent.click(await screen.findByRole('button', { name: FIND_NOT_IT }))
      expect(screen.getByRole('link', { name: 'Saw' })).toBeInTheDocument()

      await userEvent.upload(screen.getByLabelText(/replace the photo/i), pickable())
      await vi.waitFor(() => expect(screen.queryByTestId('find.answer')).not.toBeInTheDocument())
      await userEvent.click(screen.getByRole('button', { name: FIND_OPTION }))
      await screen.findByRole('button', { name: FIND_NOT_IT })
      expect(screen.queryByRole('link', { name: 'Saw' })).not.toBeInTheDocument()
    })

    /** Mutations: `onRemoved`'s body -> `{}`, or either of its two calls dropped. */
    it('forgets the answer and the photograph when the photograph is removed', async () => {
      server.use(findHandler(findAnswer({ candidates: [findCandidate({ name: 'Drill' }, 1)] })))
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      await screen.findByTestId('find.answer')
      await userEvent.click(screen.getByRole('button', { name: /remove the photo/i }))
      expect(screen.queryByTestId('find.answer')).not.toBeInTheDocument()
      expect(screen.getByRole('button', { name: FIND_OPTION })).toBeDisabled()
    })

    /** Mutation: the failure's Find again -> `() => undefined` -> the failure stays. */
    it('clears a failure with Find again', async () => {
      server.use(findFailing(502, 'bad_gateway', { reason: 'ai_provider' }))
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      await screen.findByRole('alert')
      await userEvent.click(screen.getByRole('button', { name: FIND_AGAIN }))
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    /**
     * Mutations: `if (!(await consent.ask('find'))) return` -> `false` -> Not now sends the
     * photograph anyway; `'find'` -> `''` -> the dialog does not say what a find sends.
     */
    it('asks first, says what a find sends, and sends nothing on Not now', async () => {
      const calls = { n: 0 }
      server.use(
        findHandler(findAnswer(), calls),
        http.get(`${base}/me/ai`, () => HttpResponse.json(myAi({ ai_consent_at: null }))),
      )
      await renderWithRouter(<FindByPhoto {...props()} />)
      await choosePhoto()
      const dialog = await screen.findByRole('dialog')
      expect(dialog).toHaveTextContent('the names of some of your items')
      await userEvent.click(within(dialog).getByRole('button', { name: 'Not now' }))
      await new Promise((r) => setTimeout(r, 20))
      expect(calls.n).toBe(0)
    })
  })
})
