import { screen } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ENDED_TITLE, LANDING_TITLE } from '@/demo/demoCopy'

import { INVITE_CODE, demoServer, envelope } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

import { validateSignIn } from './routes'

function signedOut() {
  server.use(
    http.get(`${base}/me`, () =>
      HttpResponse.json(envelope('unauthorized', 'no'), { status: 401 }),
    ),
  )
}

function onDemo() {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(demoServer())))
}

describe('the signed-out routes on a demo instance', () => {
  it.each(['/signin', '/register', `/invite/${INVITE_CODE}`])(
    '%s renders the demo landing',
    async (href) => {
      signedOut()
      onDemo()
      await mountAt(href)
      expect(await screen.findByRole('heading', { name: LANDING_TITLE })).toBeInTheDocument()
      expect(screen.queryByLabelText(/password/i)).toBeNull()
    },
  )

  it('/signin?ended=1 renders the ended screen', async () => {
    signedOut()
    onDemo()
    await mountAt('/signin?ended=1')
    expect(await screen.findByRole('heading', { name: ENDED_TITLE })).toBeInTheDocument()
  })
})

describe('the signed-out routes off demo', () => {
  it('/signin still renders the sign-in form, ended or not', async () => {
    signedOut()
    await mountAt('/signin?ended=1')
    expect(await screen.findByRole('button', { name: /sign in/i })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: ENDED_TITLE })).toBeNull()
    expect(screen.queryByRole('heading', { name: LANDING_TITLE })).toBeNull()
  })
})

describe('validateSignIn', () => {
  it('keeps ended=1 as a string or a parsed number and drops anything else', () => {
    expect(validateSignIn({ ended: '1' })).toEqual({ ended: '1' })
    expect(validateSignIn({ ended: 1 })).toEqual({ ended: '1' })
    expect(validateSignIn({ ended: 'yes' })).toEqual({})
    expect(validateSignIn({ next: '/inv/x', ended: '1' })).toEqual({ next: '/inv/x', ended: '1' })
    expect(validateSignIn({ deleted: 1 })).toEqual({ deleted: '1' })
    expect(validateSignIn({ deleted: 'yes' })).toEqual({})
  })
})
