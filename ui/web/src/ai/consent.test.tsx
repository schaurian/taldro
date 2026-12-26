import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { AiSettings } from '@/ai/AiSettings'
import { AskPage } from '@/ai/AskPage'
import {
  AI_CONSENT_ALLOW,
  AI_CONSENT_LABEL,
  AI_CONSENT_NOT_NOW,
  AI_CONSENT_TITLE,
  ASK_SEND,
  DRAFT_ACTION,
} from '@/ai/copy'
import { dropPhoto } from '@/ai/photoHandoff'
import { InventoryContext, caps } from '@/api/roles'
import type { ImageWrite } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'
import { NewPage } from '@/routes/items/NewPage'

import {
  HOSTED_LEGAL,
  aiDraft,
  askAnswer,
  inventory,
  myAi,
  serverWithAi,
} from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

/** An account that has not allowed AI yet, and a server that records what it was sent. */
function notConsented() {
  const sent = { drafts: 0, asks: 0, grants: 0, revokes: 0 }
  let consentedAt: string | null = null
  server.use(
    http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))),
    http.get(`${base}/me/ai`, () => HttpResponse.json(myAi({ ai_consent_at: consentedAt }))),
    http.put(`${base}/me/ai-consent`, () => {
      sent.grants += 1
      consentedAt = '2026-10-13T10:00:00Z'
      return new HttpResponse(null, { status: 204 })
    }),
    http.delete(`${base}/me/ai-consent`, () => {
      sent.revokes += 1
      consentedAt = null
      return new HttpResponse(null, { status: 204 })
    }),
    http.post(`${base}/inventories/:inv/ai/draft`, () => {
      sent.drafts += 1
      return HttpResponse.json(aiDraft)
    }),
    http.post(`${base}/inventories/:inv/ai/ask`, () => {
      sent.asks += 1
      return HttpResponse.json(askAnswer())
    }),
  )
  return sent
}

async function pickPhoto(): Promise<void> {
  vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
  await userEvent.upload(
    screen.getByLabelText(/add a photo/i),
    new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' }),
  )
  await screen.findByRole('button', { name: /remove the photo/i })
}

function mountNewPage() {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
      <NewPage />
    </InventoryContext.Provider>,
  )
}

afterEach(() => {
  dropPhoto()
  window.localStorage.clear()
})

describe('the permission to send content to the AI provider', () => {
  /**
   * **MUST-RUN (privacy).** The automatic draft is ON by default, so a picked photo used to go to
   * Anthropic without a click. Now it asks first, says what goes where, and on **Not now** sends
   * NOTHING -- and does not ask again for the next photo on the same form.
   * Mutation: in `NewPage.runDraft`, drop `if (!(await consent.ask('draft', { auto }))) return`
   * -> `findByRole('dialog')` times out (the draft is sent instead) and `drafts` is 1.
   */
  it('asks before the automatic draft, and Not now sends nothing', async () => {
    const sent = notConsented()
    await mountNewPage()
    // Asked at the first draft, which the pick is -- never on opening the form (audit #6).
    await screen.findByLabelText(/^name$/i)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await pickPhoto()

    const dialog = await screen.findByRole('dialog', { name: AI_CONSENT_TITLE })
    expect(dialog).toHaveTextContent('To draft this item, taldro sends the photo to Anthropic.')
    expect(dialog).toHaveTextContent(/an AI provider in the USA/)
    expect(dialog).toHaveTextContent(/deletes what it receives within 30 days/)
    expect(within(dialog).getByRole('link', { name: 'Privacy policy' })).toHaveAttribute(
      'href',
      HOSTED_LEGAL.privacy_url,
    )
    await userEvent.click(within(dialog).getByRole('button', { name: AI_CONSENT_NOT_NOW }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(sent).toEqual({ drafts: 0, asks: 0, grants: 0, revokes: 0 })
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('')
    // Web audit #4: the dialog closes onto Name, not onto `<body>`. Mutation: drop
    // `returnFocusTo` from `useAiConsent` in NewPage -> focus goes back to the file input.
    await waitFor(() => expect(screen.getByLabelText(/^name$/i)).toHaveFocus())
  })

  /**
   * Allow is recorded on the server first and only then is the photo sent; the button the person
   * pressed still works after a Not now.
   * Mutation: in `useAiConsent.allow`, resolve `true` without `set.mutate(true, …)` -> `grants`
   * stays 0.
   */
  it('sends the photo once the person allows it, and records the permission first', async () => {
    const sent = notConsented()
    window.localStorage.setItem('taldro.autoDraft', 'off')
    await mountNewPage()
    await pickPhoto()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await userEvent.click(await screen.findByRole('button', { name: DRAFT_ACTION }))
    const dialog = await screen.findByRole('dialog', { name: AI_CONSENT_TITLE })
    await userEvent.click(within(dialog).getByRole('button', { name: AI_CONSENT_ALLOW }))

    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(sent.grants).toBe(1)
    expect(sent.drafts).toBe(1)
  })

  /**
   * An account that has allowed AI is never asked: the dialog is a first-use question.
   * Mutation: in `useAiConsent.ask`, drop `if (granted) return true` -> the dialog opens and
   * `queryByRole('dialog')` finds it.
   */
  it('does not ask an account that has already allowed AI', async () => {
    const sent = notConsented()
    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await mountNewPage()
    await pickPhoto()
    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(sent.drafts).toBe(1)
  })

  /**
   * A question is content too: on Not now it is not sent and stays in the box.
   * Mutation: in `AskPage.send`, drop the `consent.ask('ask')` line -> `asks` is 1.
   */
  it('asks before a question is sent, and Not now keeps it unsent', async () => {
    const sent = notConsented()
    await renderWithRouter(<AskPage inv={inventory.id} threadId={null} />)
    const box = await screen.findByLabelText('Your question')
    await userEvent.type(box, 'Where is the drill?')
    await userEvent.click(screen.getByRole('button', { name: ASK_SEND }))

    const dialog = await screen.findByRole('dialog', { name: AI_CONSENT_TITLE })
    expect(dialog).toHaveTextContent(
      'To answer, taldro sends your question and the items it may be about to Anthropic.',
    )
    await userEvent.click(within(dialog).getByRole('button', { name: AI_CONSENT_NOT_NOW }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(sent.asks).toBe(0)
    expect(box).toHaveValue('Where is the drill?')
  })

  /**
   * The account card's switch shows the permission and takes it back (or gives it) on the
   * server -- the same `ai_consent_at` the dialog writes.
   * Mutation: `onChange={() => setConsent.mutate(true)}` -> turning it off sends no DELETE and
   * `revokes` stays 0.
   */
  it('shows the permission in Account and lets it be taken back and given again', async () => {
    const sent = notConsented()
    server.use(
      http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())),
      http.delete(`${base}/me/ai-consent`, () => {
        sent.revokes += 1
        server.use(
          http.get(`${base}/me/ai`, () => HttpResponse.json(myAi({ ai_consent_at: null }))),
        )
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', { name: AI_CONSENT_LABEL })
    expect(toggle).toBeChecked()

    await userEvent.click(toggle)
    await waitFor(() => expect(sent.revokes).toBe(1))
    await waitFor(() => expect(toggle).not.toBeChecked())

    await userEvent.click(toggle)
    await waitFor(() => expect(sent.grants).toBe(1))
  })
})
