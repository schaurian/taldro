import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useNavigate, useParams, useRouterState } from '@tanstack/react-router'

import { DetailPage } from '@/routes/items/DetailPage'
import { ItemsView, SORTS } from '@/routes/items/ListPage'
import type { ItemsSearch, SortKey } from '@/routes/items/ListPage'
import { NewPage } from '@/routes/items/NewPage'

/**
 * Typed and validated, so a hand-edited URL cannot put an arbitrary string into a query the API
 * answers 400 for, and so every screen state is a bookmark.
 *
 * It runs a second time inside the component, and that is the run that bites: a match's search
 * is its parent's raw search merged with what `validateSearch` returned, so a validator can
 * rewrite a key but cannot remove one. `?sort=bogus` reaches the component whatever this says
 * about it, and the sort switch has no case for it. Same shape as `validateNext` in
 * `routes/auth/routes.tsx`, for the same reason.
 */
export function validateItemsSearch(search: Record<string, unknown>): ItemsSearch {
  return {
    ...(typeof search.parent === 'string' && search.parent !== '' ? { parent: search.parent } : {}),
    ...(typeof search.q === 'string' && search.q !== '' ? { q: search.q } : {}),
    ...(typeof search.sort === 'string' && (SORTS as string[]).includes(search.sort)
      ? { sort: search.sort as SortKey }
      : {}),
  }
}

/**
 * `/items/new` carries the level the create screen was opened at, so an item made from inside
 * something lands there rather than at the top. `root` and an absent key both mean the top
 * level, which is what the POST body's absent `parent_id` means (`api/patch.ts`).
 *
 * `?tag=` is the other way in: the lookup screen sends a reader here holding the tag that was
 * just scanned, so the label in their hand is on the new item without being typed again. The
 * API binds a tag even when a TRASHED item still holds it -- the trashed one silently yields it
 * and stays in the trash without it (`api/src/items/tags.rs::replace_tags`), which is what makes
 * "create a new one and the old is not found any more" a single POST rather than a purge.
 *
 * One tag or a list. A single string is a label somebody scanned or typed; a list is every tag a
 * trashed item holds -- its NFC id, its QR payload, its printed number -- because the owner's
 * rule is that the old item is not found "with the NFC or QR code or number", and moving only
 * the one that was scanned would leave it findable by the other two. Blanks, non-strings and
 * repeats are dropped (a repeated tag in one POST is a 422), and a list that ends up empty is no
 * key at all. A lone number or boolean is the router's parse of a hand-built link and is turned back
 * into its text (an EAN-13 barcode is all digits); inside a list it is still dropped.
 *
 * `?number=` is the third, and it is NOT one of the tags: the lookup screen sends it when a
 * retired number may be claimed again, and it seeds the number box. Putting it through `tag`
 * instead would claim the string as a tag, which is a different thing the API stores in a
 * different place. Like `?tag=`, a hand-typed `?number=42` arrives as the NUMBER 42 -- the
 * router JSON-parses each value -- and is dropped here; a link the app writes round-trips
 * because the same serializer quotes it.
 */
export function validateNewItemSearch(search: Record<string, unknown>): {
  parent?: string
  tag?: string | string[]
  number?: string
} {
  return {
    ...(typeof search.parent === 'string' && search.parent !== '' ? { parent: search.parent } : {}),
    ...tagSearch(search.tag),
    ...(typeof search.number === 'string' && search.number.trim() !== ''
      ? { number: search.number.trim() }
      : {}),
  }
}

function tagSearch(raw: unknown): { tag?: string | string[] } {
  // A hand-built `?tag=4006381333931` (an EAN-13 on a product) or `?tag=true` reaches here as the number or
  // the boolean the router JSON-parsed it into. It was a label somebody scanned, so it goes back to its text
  // rather than being dropped — which lost the tag the reader came here to put on the new item.
  if (typeof raw === 'number' && Number.isFinite(raw)) return { tag: String(raw) }
  if (typeof raw === 'boolean') return { tag: String(raw) }
  if (typeof raw === 'string') return raw.trim() === '' ? {} : { tag: raw.trim() }
  if (!Array.isArray(raw)) return {}
  const trimmed = raw.filter((t): t is string => typeof t === 'string').map((t) => t.trim())
  const tags = [...new Set(trimmed)].filter((t) => t !== '')
  return tags.length === 0 ? {} : { tag: tags }
}

/**
 * The item screens, hung off whatever route the composition in `router.tsx` hands us. See
 * `routes/registry.ts` for why the parent arrives as an argument rather than as an import.
 */
export function itemRoutes<TParent extends AnyRoute>(parent: TParent) {
  const itemsRoute = createRoute({
    getParentRoute: () => parent,
    path: '/items',
    validateSearch: validateItemsSearch,
    component: function ListPage() {
      const navigate = useNavigate()
      const search = validateItemsSearch(itemsRoute.useSearch())
      return (
        <ItemsView
          search={search}
          onSearchChange={(next) => {
            // `replace`, so typing a search term does not fill the Back stack with one entry
            // per settled keystroke. `resetScroll: false`, because a sort, a scope or a term
            // changes the list in place: with scroll restoration on (router.tsx) the default
            // would throw the reader to the top of the page on every one (web audit #1).
            void navigate({ to: '.', search: next, replace: true, resetScroll: false })
          }}
        />
      )
    },
  })

  const itemNewRoute = createRoute({
    getParentRoute: () => parent,
    path: '/items/new',
    validateSearch: validateNewItemSearch,
    component: function New() {
      // Re-validated at the point of use, for the reason `validateItemsSearch` is: a match's
      // search is its parent's raw search merged with what the validator returned, so a
      // validator can rewrite a key but never remove one.
      const { parent: from, tag, number } = validateNewItemSearch(itemNewRoute.useSearch())
      /**
       * The fourth way this screen is seeded: a draft handed over by **Create it from this
       * photo** on the Look up screen (#342).
       *
       * In the router's `state` and NOT in the search string (Decided question 4): a draft is
       * prose, and a URL carrying it would be unreadable, would sit in the history and would be
       * in every log a browser keeps. `state` is in memory and goes when the tab does. Read
       * here, where this route already reads everything else the router says, and handed to the
       * form as a prop like the other three.
       */
      const handed = useRouterState({ select: (s) => s.location.state.draft })
      // **Add by hand** from a receipt that could not be read (#377).
      const purchase = useRouterState({ select: (s) => s.location.state.receiptPurchase })
      return (
        <NewPage
          {...(from === undefined ? {} : { parent: from })}
          {...(tag === undefined ? {} : { tags: typeof tag === 'string' ? [tag] : tag })}
          {...(number === undefined ? {} : { number })}
          {...(handed === undefined ? {} : { draft: handed })}
          {...(purchase === undefined ? {} : { purchase })}
        />
      )
    },
  })

  const itemDetailRoute = createRoute({
    getParentRoute: () => parent,
    path: '/items/$id',
    component: function Detail() {
      // `strict: false`, the way `useInventoryScope` reads `$inv`: this route is built against a
      // generic parent, so `itemDetailRoute.useParams()` cannot resolve its own params type here
      // and hands back a union with no `id` on it. The registered tree's params do have one, and
      // it is undefined only on a route that is not this one -- which is a programming error, not
      // a state, so it says so rather than rendering a screen with no item.
      const { id } = useParams({ strict: false })
      if (id === undefined) throw new Error('items/$id rendered without an id')
      return <DetailPage id={id} />
    },
  })

  // `/items/new` before `/items/$id`: `new` is a perfectly good value for `$id`, and the wrong
  // order makes the create screen unreachable while the detail screen 404s on the literal string
  // `new` -- which reads as a missing item rather than as a routing mistake.
  return [itemsRoute, itemNewRoute, itemDetailRoute] as const
}
