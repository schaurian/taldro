import { screen, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ASK_HEADING } from '@/ai/copy'

import { inventory, serverWithAi, thread } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

const inv = inventory.id

describe('the ask routes', () => {
  it('mounts a fresh conversation at /ask', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inv}/ask`)
    expect(await screen.findByRole('heading', { level: 1, name: ASK_HEADING })).toBeInTheDocument()
    expect(await screen.findByLabelText('Your question')).toBeInTheDocument()
  })

  /**
   * And the id in the path reaches the page, which is what makes a conversation a link.
   * Mutation: read the param with the wrong name -> the stored question never appears.
   */
  it('opens the conversation the path names', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inv}/ask/${thread().id}`)
    // Scoped to the transcript: the thread's own title in the list beside it is the first
    // question, so the same words are on screen twice by design.
    const log = await screen.findByRole('log')
    expect(await within(log).findByText('where is the drill?')).toBeInTheDocument()
  })
})
