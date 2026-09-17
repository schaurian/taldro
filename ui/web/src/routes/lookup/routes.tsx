import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useNavigate, useParams } from '@tanstack/react-router'

import { ScanPage } from '@/routes/lookup/ScanPage'
import { TagRoute } from '@/routes/lookup/TagRoute'
import { ScopedLookupPage } from '@/routes/lookup/ScopedLookupPage'

/**
 * `?tag=` is the whole state of both lookup screens, so a found tag is a URL somebody can send.
 *
 * Like `validateItemsSearch`, this runs a second time inside the component and that is the run
 * that matters: a match's search is its parent's raw search merged with what the validator
 * returned, so a validator can rewrite a key but cannot remove one. A hand-typed `?tag=123`
 * arrives as the NUMBER 123 -- the router JSON-parses each value -- and is dropped here. A tag
 * the app itself writes round-trips whatever it contains, because the same serializer quotes a
 * string that would otherwise parse as something else.
 */
export function validateTagSearch(search: Record<string, unknown>): { tag?: string } {
  return typeof search.tag === 'string' && search.tag !== '' ? { tag: search.tag } : {}
}

/**
 * The scoped lookup, hung off whatever route the composition in `router.tsx` hands us. See
 * `routes/registry.ts` for why the parent arrives as an argument rather than as an import.
 *
 * No role guard, for the reason `trashRoutes` has none: every member may read a lookup, and the
 * writes the screen offers -- Restore on a hit that is in the trash, and the two ways into the
 * create screen on the tag -- are simply not rendered below editor (`ScopedLookupPage` hands
 * `caps.write` down). A redirect would make a bookmarked link bounce with no explanation.
 */
export function lookupRoutes<TParent extends AnyRoute>(parent: TParent) {
  const lookupRoute = createRoute({
    getParentRoute: () => parent,
    path: '/lookup',
    validateSearch: validateTagSearch,
    component: function Lookup() {
      const navigate = useNavigate()
      const { tag } = validateTagSearch(lookupRoute.useSearch())
      return (
        <ScopedLookupPage
          tag={tag ?? ''}
          onTagChange={(t) => {
            // `replace`: a lookup is a correction of the current screen, not a place to come
            // back to, and Back from the third tag somebody tried should leave the screen.
            void navigate({ to: '.', search: t === '' ? {} : { tag: t }, replace: true })
          }}
        />
      )
    },
  })
  return [lookupRoute] as const
}

/**
 * `/scan`, the cross-inventory search. It hangs off the app layout rather than off `/inv/$inv`,
 * beside the account screens, because it belongs to the account: a scanned label answers "where
 * is this", and the answer is not confined to whichever inventory was last on screen.
 */
export function scanRoutes<TParent extends AnyRoute>(parent: TParent) {
  const scanRoute = createRoute({
    getParentRoute: () => parent,
    path: '/scan',
    validateSearch: validateTagSearch,
    component: function Scan() {
      const navigate = useNavigate()
      const { tag } = validateTagSearch(scanRoute.useSearch())
      return (
        <ScanPage
          tag={tag ?? ''}
          onTagChange={(t) => {
            void navigate({ to: '.', search: t === '' ? {} : { tag: t }, replace: true })
          }}
        />
      )
    },
  })
  return [scanRoute] as const
}

/**
 * `/t/<tag>`, the address a printed label carries. A path parameter and not `?tag=`, because it is read by a
 * phone's camera off a 25 mm square and every character costs modules.
 *
 * It needs no guard of its own: `appRoute`'s `beforeLoad` already carries `next`, so a label scanned while
 * signed out lands on sign-in and comes back to the item.
 */
export function tagRoutes<TParent extends AnyRoute>(parent: TParent) {
  const tagRoute = createRoute({
    getParentRoute: () => parent,
    path: '/t/$tag',
    component: function Tag() {
      // `strict: false`, the way the item route reads `$id`: this route is built against a generic parent,
      // so its own params type cannot be resolved here.
      const { tag } = useParams({ strict: false })
      if (tag === undefined) throw new Error('/t/$tag rendered without a tag')
      return <TagRoute tag={tag} />
    },
  })
  return [tagRoute] as const
}
