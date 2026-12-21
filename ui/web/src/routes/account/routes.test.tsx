import { cleanup, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { qk } from '@/api/queryKeys'

import { envelope, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

function countLogouts(): () => number {
  let logouts = 0
  server.use(
    http.post(`${base}/auth/logout`, () => {
      logouts += 1
      return new HttpResponse(null, { status: 204 })
    }),
  )
  return () => logouts
}

describe('account routes', () => {
  it('clears the cookie and lands on /signin after revoking the current token', async () => {
    const logouts = countLogouts()
    const { router } = await mountAt('/account/tokens')

    await userEvent.click(await screen.findByRole('button', { name: 'Sign out Firefox on Linux' }))
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), 'Firefox on Linux')
    await userEvent.click(screen.getByRole('button', { name: /^sign out this browser$/i }))

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(logouts()).toBe(1)
  })

  it('clears the cookie and lands on /signin after deleting the account', async () => {
    const logouts = countLogouts()
    // The proxy's own answer once the account is gone: /me is a 401, whatever the cookie still
    // holds. A fixed 200 here would let the session query put the deleted user straight back
    // into the cache and hide exactly what this asserts.
    let deleted = false
    server.use(
      http.delete(`${base}/me`, () => {
        deleted = true
        return new HttpResponse(null, { status: 204 })
      }),
      http.get(`${base}/me`, () =>
        deleted
          ? HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 })
          : HttpResponse.json(user),
      ),
    )
    const { router, queryClient } = await mountAt('/account')

    await userEvent.click(await screen.findByRole('button', { name: /^delete my account$/i }))
    await userEvent.type(screen.getByLabelText(/^your password$/i), 'hunter2')
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), user.email)
    await userEvent.click(screen.getByRole('button', { name: /^delete account$/i }))

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(logouts()).toBe(1)
    // Coordinator 2026-12-09: Sign in says the account is gone, not that a token was revoked.
    // Mutation: navigate with `search: {}` -> red.
    expect(await screen.findByText('Your account was deleted.')).toBeInTheDocument()
    // And nothing cached belongs to the account that no longer exists.
    await vi.waitFor(() => expect(queryClient.getQueryData(qk.me())).toBeNull())
  })

  /**
   * There are no paid plans (owner, 2026-12-22): the plan page is gone from the real tree, so
   * its old address is an unknown page like any other, and the account page links to no plan.
   * Mutation: register a route at `/account/plan` again (any page with a "Your plan" heading) ->
   * the first `queryByRole` finds it.
   */
  it('has no plan page and no way to one', async () => {
    await mountAt('/account/plan')
    expect(await screen.findByText('Skip to content')).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: /plan/i })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/plan key/i)).not.toBeInTheDocument()
    cleanup()
    await mountAt('/account')
    // `hidden`: the page may open a dialog over itself, which hides the rest from the a11y tree.
    const tokens = await screen.findAllByRole('link', { name: /token/i, hidden: true })
    expect(tokens.length).toBeGreaterThan(0)
    expect(screen.queryByRole('link', { name: /plan/i, hidden: true })).not.toBeInTheDocument()
    expect(screen.queryByText(/your plan|plan key|seats?\b/i)).not.toBeInTheDocument()
  })
})
