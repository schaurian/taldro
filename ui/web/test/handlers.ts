import { HttpResponse, http } from 'msw'

import { INVITE_CODE, inventory, invitePreview, user } from './fixtures'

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

  // --- task 03 ---
  http.get(`${base}/invites/:code`, ({ params }) =>
    params.code === INVITE_CODE
      ? HttpResponse.json(invitePreview)
      : HttpResponse.json(
          {
            error: {
              code: 'not_found',
              message: 'no such invite',
              details: { resource: 'invite' },
              request_id: 'r',
            },
          },
          { status: 404 },
        ),
  ),
  http.post(`${base}/invites/:code/accept`, () => HttpResponse.json(inventory)),
  http.post(`${base}/auth/register`, () => HttpResponse.json({ user, inventory }, { status: 201 })),

  // --- task 04 ---
  http.post(`${base}/inventories`, () => HttpResponse.json(inventory, { status: 201 })),
  http.get(`${base}/inventories/:inv`, () => HttpResponse.json(inventory)),
  http.patch(`${base}/inventories/:inv`, () => HttpResponse.json(inventory)),
  http.delete(`${base}/inventories/:inv`, () => new HttpResponse(null, { status: 204 })),
]

export { base }
