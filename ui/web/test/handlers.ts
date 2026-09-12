import { HttpResponse, http } from 'msw'

import { inventory, user } from './fixtures'

const base = 'http://localhost/api/v1'

/**
 * The signed-in happy path. A test that wants another answer calls `server.use(...)`.
 *
 * Note the login response carries no `token`: the proxy lifts it out into the sealed cookie, so
 * a fixture that included one would let a component read `data.token`, pass here, and fail in a
 * browser.
 */
export const handlers = [
  http.get(`${base}/me`, () => HttpResponse.json(user)),
  http.post(`${base}/auth/login`, () => HttpResponse.json({ user })),
  http.post(`${base}/auth/logout`, () => new HttpResponse(null, { status: 204 })),
  http.get(`${base}/inventories`, () => HttpResponse.json([inventory])),
]

export { base }
