import { HttpResponse, http } from 'msw'

import type { Role } from '@/api/types'
import {
  aiDraft,
  askAnswer,
  createdToken,
  demoSession,
  envelope,
  imageInfo,
  inventory,
  invite,
  INVITE_CODE,
  invitePreview,
  item,
  LOOKUP_TAG,
  lookupMatch,
  lookupResponse,
  member,
  myAi,
  page,
  printersView,
  receipt,
  receiptAnswer,
  reminderSettings,
  searchResults,
  serverInfo,
  thread,
  threadSummary,
  token,
  trashEntry,
  user,
} from './fixtures'

const base = 'http://localhost/api/v1'

export const members = [member(1, 'owner'), member(2, 'editor'), member(3, 'viewer')]
export const invites = [invite(1), invite(2, { role: 'viewer', max_uses: null, expires_at: null })]
export const tokens = [
  token(1, { name: 'Firefox on Linux', current: true }),
  token(2, { name: 'Pixel 8', last_used_at: null }),
]

/**
 * Two and a half pages of items, so that keyset pagination is exercised rather than described:
 * 250 at the default limit of 100 is two full pages, a short third one, and a `next_cursor` that
 * has to be followed twice.
 */
export const manyItems = Array.from({ length: 250 }, (_, i) => item(i))

/**
 * Two trashed roots, and the pair of numbers the trash screen must not reconcile: `Shelf B` went
 * to the trash with its whole subtree, so its `child_count` (LIVE children) is 0 while its
 * `contains` (descendants trashed by the same operation) is 4. Both are correct and they mean
 * different things -- API spec section 9. `Shelf B` also carries a photo, because a trashed item
 * keeps its image and the row renders it.
 */
export const trashEntries = [
  trashEntry(900, 4, { name: 'Shelf B', child_count: 0, image: imageInfo(item(900).id) }),
  trashEntry(901, 0, { name: 'Loose screw' }),
]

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
  // Label printers (#420): no printer unless a test says so, so every existing form is unchanged.
  http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView())),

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

  // --- import ---
  // `onUnhandledFrame: 'error'` means every endpoint a rendered screen can reach has to be
  // here, and `/inventories` renders the import panel.
  http.post(`${base}/inventories/import`, () =>
    HttpResponse.json(
      {
        inventory: { ...inventory, id: 'inv-imported', name: 'Home' },
        items: 0,
        photos: 0,
        trashed: 0,
        ids: {},
      },
      { status: 201 },
    ),
  ),
  http.get(`${base}/inventories/:inv`, () => HttpResponse.json(inventory)),
  http.patch(`${base}/inventories/:inv`, () => HttpResponse.json(inventory)),
  http.delete(`${base}/inventories/:inv`, () => new HttpResponse(null, { status: 204 })),

  // --- task 05 ---
  http.get(`${base}/inventories/:inv/items`, ({ request }) => {
    const url = new URL(request.url)
    const q = url.searchParams.get('q')
    const parent = url.searchParams.get('parent')
    const limit = Number(url.searchParams.get('limit') ?? '100')
    let all = manyItems
    if (parent === 'root') all = all.filter((i) => i.parent_id === null)
    else if (parent !== null) all = all.filter((i) => i.parent_id === parent)
    if (q !== null && q !== '') {
      const needle = q.toLowerCase()
      all = all.filter(
        (i) =>
          i.name.toLowerCase().includes(needle) || i.description.toLowerCase().includes(needle),
      )
    }
    return HttpResponse.json(page(all, url.searchParams.get('cursor'), limit))
  }),
  http.get(`${base}/inventories/:inv/items/:id`, ({ params }) => {
    const found = manyItems.find((i) => i.id === params.id)
    return found === undefined
      ? HttpResponse.json(
          {
            error: {
              code: 'not_found',
              message: 'no such item',
              details: { resource: 'item' },
              request_id: 'r',
            },
          },
          { status: 404 },
        )
      : HttpResponse.json({ ...found, path: [] })
  }),

  // --- task 06 ---
  // The item writes. `test/setup.ts` listens with `onUnhandledFrame: 'error'`, so a screen
  // that submits anything nobody stubbed blows up on the request rather than on an assertion --
  // and a test that cares about the body overrides one of these with `server.use`.
  // POST is 201 (`api/src/items/handlers.rs`) and DELETE is 204 (`api/src/items/trash.rs`).
  http.post(`${base}/inventories/:inv/items`, async ({ request }) =>
    HttpResponse.json({ ...item(999), ...((await request.json()) as object) }, { status: 201 }),
  ),
  // A `quantity_delta` (#378) is applied to the stored quantity, the way the API applies it in
  // SQL, and is not echoed back: the response is an ItemDto, which has no such field.
  http.patch(`${base}/inventories/:inv/items/:id`, async ({ params, request }) => {
    const { quantity_delta: delta, ...body } = (await request.json()) as {
      quantity_delta?: number
    }
    const was = item(0)
    return HttpResponse.json({
      ...was,
      id: params.id as string,
      ...(delta === undefined ? {} : { quantity: was.quantity + delta }),
      ...body,
    })
  }),
  http.delete(`${base}/inventories/:inv/items/:id`, () => new HttpResponse(null, { status: 204 })),

  // --- task 08 ---
  // The trash listing is a bare array, not a page: `list_trash` has no cursor and no envelope.
  // Restore answers the restored ItemDto (200), and both purges answer 204 -- and the purge of
  // one subtree is DELETE /trash/{id}, NOT DELETE /items/{id}, which is *trashing* and answers
  // 409 not_trashed on something already in the trash.
  http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json(trashEntries)),
  http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) =>
    HttpResponse.json({ ...item(0), id: params.id as string, deleted_at: null }),
  ),
  http.delete(`${base}/inventories/:inv/trash/:id`, () => new HttpResponse(null, { status: 204 })),
  http.delete(`${base}/inventories/:inv/trash`, () => new HttpResponse(null, { status: 204 })),

  // --- task 09 ---
  http.get(`${base}/inventories/:inv/members`, () => HttpResponse.json(members)),
  http.patch(`${base}/inventories/:inv/members/:user`, async ({ params, request }) => {
    const body = (await request.json()) as { role: Role }
    const found = members.find((m) => m.user_id === params.user)
    return HttpResponse.json({ ...(found ?? members[0]!), role: body.role })
  }),
  http.delete(
    `${base}/inventories/:inv/members/:user`,
    () => new HttpResponse(null, { status: 204 }),
  ),
  http.get(`${base}/inventories/:inv/invites`, () => HttpResponse.json(invites)),
  http.post(`${base}/inventories/:inv/invites`, () =>
    HttpResponse.json(invite(9), { status: 201 }),
  ),
  http.delete(
    `${base}/inventories/:inv/invites/:id`,
    () => new HttpResponse(null, { status: 204 }),
  ),

  // --- task 10 ---
  http.get(`${base}/me/tokens`, () => HttpResponse.json(tokens)),
  http.delete(`${base}/me/tokens/:id`, () => new HttpResponse(null, { status: 204 })),
  http.patch(`${base}/me`, async ({ request }) => {
    const body = (await request.json()) as { display_name: string }
    return HttpResponse.json({ ...user, display_name: body.display_name })
  }),
  http.post(`${base}/me/password`, () => new HttpResponse(null, { status: 204 })),
  http.delete(`${base}/me`, () => new HttpResponse(null, { status: 204 })),

  // --- task 11 ---
  // The two lookups answer a miss DIFFERENTLY, and that is the point of having both here: the
  // scoped one is a 404, the cross-inventory one a 200 with an empty `matches`. A handler that
  // made them agree would let a screen that bannerises a successful request pass.
  http.get(`${base}/inventories/:inv/lookup/:tag`, ({ params }) =>
    params.tag === LOOKUP_TAG
      ? HttpResponse.json(item(1, { tags: [LOOKUP_TAG] }))
      : HttpResponse.json(envelope('not_found', 'no item holds that tag', { resource: 'item' }), {
          status: 404,
        }),
  ),
  http.get(`${base}/lookup/:tag`, ({ params }) =>
    HttpResponse.json(lookupResponse(params.tag === LOOKUP_TAG ? [lookupMatch(1)] : [])),
  ),

  // --- auth, email and tokens ---
  // `test/setup.ts` listens with `onUnhandledFrame: 'error'`, so every route a screen can
  // reach has to be here or the screen blows up on the request. The capability document is the
  // one that matters most: from this task on, the sign-in page, the register page, the account
  // page and the signed-in shell all ask for it on mount.
  http.get(`${base}/server`, () => HttpResponse.json(serverInfo())),
  // Not the operator, which is every test's account unless it says otherwise: no Backups card.
  http.get(`${base}/server/backup`, () =>
    HttpResponse.json(envelope('forbidden', 'only the operator'), { status: 403 }),
  ),
  // Only a demo instance answers this; a test about the landing says what it answers.
  http.post(`${base}/demo/session`, () => HttpResponse.json(demoSession(), { status: 201 })),
  // 202 whatever the address is -- the API answers alike for a known, an unknown and an
  // unparseable one, and so does this.
  http.post(`${base}/auth/forgot`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/auth/reset`, () => new HttpResponse(null, { status: 204 })),
  http.post(`${base}/auth/verify`, () => new HttpResponse(null, { status: 204 })),
  http.post(`${base}/me/verification/resend`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/me/email`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/me/tokens`, async ({ request }) =>
    HttpResponse.json(
      { ...createdToken(), ...((await request.json()) as object) },
      { status: 201 },
    ),
  ),

  // --- AI slice 1 ---
  // AI is OFF by default here -- `serverInfo()` defaults `ai` to all-false -- which is a server
  // with no provider configured. Every screen then renders exactly what it rendered before this
  // slice, and a test that wants AI says so with
  // `server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))`.
  http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())),
  http.post(`${base}/inventories/:inv/ai/draft`, () => HttpResponse.json(aiDraft)),

  // --- AI slice 2 ---
  // Like slice 1: everything AI is OFF in `serverInfo()`, `smart_search` included, so every
  // screen renders exactly what it rendered before this slice, and a test that wants ask or
  // meaning says so with
  // `server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))`.
  http.get(`${base}/inventories/:inv/search`, () => HttpResponse.json(searchResults())),
  // #374. Every open New item form asks where the item goes once a name is typed; `null` is "no
  // box in this inventory", which draws Top level -- the form as it was before this feature. A
  // test about the suggestion answers with `placementAnswer()` through `server.use`.
  http.post(`${base}/inventories/:inv/placement`, () => HttpResponse.json({ suggestion: null })),
  // #378. Every open New item form asks whether the item is already here once a name or a tag is
  // typed; nothing matches by default, which draws nothing -- the form as it was before. A test
  // about a hint answers with `dupMatch()` through `server.use`.
  http.post(`${base}/inventories/:inv/duplicates`, () =>
    HttpResponse.json({ results: [{ matches: [] }] }),
  ),
  http.post(`${base}/inventories/:inv/ai/ask`, () => HttpResponse.json(askAnswer())),
  http.get(`${base}/inventories/:inv/ai/threads`, () =>
    HttpResponse.json({ threads: [threadSummary()] }),
  ),
  http.delete(`${base}/inventories/:inv/ai/threads`, () => new HttpResponse(null, { status: 204 })),
  http.get(`${base}/inventories/:inv/ai/threads/:id`, () => HttpResponse.json(thread())),
  http.delete(
    `${base}/inventories/:inv/ai/threads/:id`,
    () => new HttpResponse(null, { status: 204 }),
  ),

  // --- Receipt intake (#377) ---
  // Off in `serverInfo()` like every AI feature; a test about receipts says so with
  // `serverWithReceipts()`. The writes answer what P2's routes answer.
  http.post(`${base}/inventories/:inv/ai/receipt`, () => HttpResponse.json(receiptAnswer())),
  http.post(`${base}/inventories/:inv/receipts`, () =>
    HttpResponse.json(receipt(), { status: 201 }),
  ),
  http.get(`${base}/inventories/:inv/receipts/:id`, () => HttpResponse.json(receipt())),
  http.get(
    `${base}/inventories/:inv/receipts/:id/document`,
    () =>
      new HttpResponse('Baumarkt Süd\nAkkuschrauber 89,99\nSumme 158,47', {
        headers: { 'Content-Type': 'text/plain; charset=utf-8' },
      }),
  ),
  http.delete(
    `${base}/inventories/:inv/receipts/:id`,
    () => new HttpResponse(null, { status: 204 }),
  ),

  // --- Reminders ---
  // No channel offered and no task, so every screen draws what it drew before reminders; a test
  // about them answers with `reminderSettings({ available_channels: [...] })` / `maintenanceTask()`.
  http.get(`${base}/me/reminders`, () => HttpResponse.json(reminderSettings())),
  http.get(`${base}/inventories/:inv/items/:id/maintenance`, () =>
    HttpResponse.json({ tasks: [] }),
  ),
]

export { base }
