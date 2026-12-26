import { useInfiniteQuery } from '@tanstack/react-query'
import { useCallback, useMemo } from 'react'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { ItemDto, ItemsPage } from '@/api/types'

/** The API's default and a sensible grid page. Its maximum is 1000. */
export const PAGE_SIZE = 100

export interface InfiniteItems {
  items: ItemDto[]
  hasNextPage: boolean
  isFetchingNextPage: boolean
  fetchNextPage: () => void
  status: 'pending' | 'error' | 'success'
  error: ApiError | null
  refetch: () => void
}

/**
 * `parent` follows the API exactly (spec section 9):
 *   undefined -> the parameter is omitted, and the API returns every live item, flat
 *   'root'    -> items with no parent
 *   a uuid    -> that item's direct live children
 *
 * Pagination is keyset: `cursor` is the id of the last item of the previous page, and the page
 * carries `next_cursor` when more exist. There is no offset and no total.
 */
export function useInfiniteItems(
  inv: string,
  parent: string | undefined,
  q: string,
): InfiniteItems {
  const query = useInfiniteQuery<
    ItemsPage,
    ApiError,
    ItemsPage[],
    readonly unknown[],
    string | null
  >({
    queryKey: qk.items(inv, parent ?? '', q),
    initialPageParam: null,
    queryFn: ({ pageParam }) =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/items', {
          params: {
            path: { inv },
            query: {
              limit: PAGE_SIZE,
              // Omit, never send an empty value. `parent=` is not "no parent filter": staging
              // answers it 400 (checked against the deployed API, not read off the spec), so
              // the flat listing is the absent key and nothing else. `q=` happens to be a 200
              // today, and is omitted for the same reason rather than on the strength of that.
              ...(parent === undefined ? {} : { parent }),
              ...(q === '' ? {} : { q }),
              ...(pageParam === null ? {} : { cursor: pageParam }),
            },
          },
        }),
      ),
    // `next_cursor` null means the end, whatever the page length was. A full page with a null
    // cursor is the last page, and inferring "more" from the length would loop for ever.
    getNextPageParam: (last) => last.next_cursor ?? undefined,
    select: (d) => d.pages,
  })

  /**
   * Stable across renders, and that is load-bearing rather than tidy.
   *
   * The list screen watches a sentinel with an `IntersectionObserver` whose effect depends on
   * this function. A fresh closure per render rebuilds that observer on every render -- and a
   * newly created observer reports a target that is already in view immediately, so the render
   * caused by the FIRST request makes the observer ask for the same page again. React Query's
   * `fetchNextPage` defaults to `cancelRefetch: true`, so the in-flight request is aborted and
   * reissued: two requests per page, every page. Verified in a browser against staging before
   * this was wrapped; `useInfiniteItems.test.tsx` pins the identity and the ListPage suite pins
   * the consequence.
   */
  const { fetchNextPage, refetch } = query
  const fetchNext = useCallback(() => {
    void fetchNextPage()
  }, [fetchNextPage])
  const refetchAll = useCallback(() => {
    void refetch()
  }, [refetch])

  // One array per set of pages, not per render: the list sorts and renders off its identity
  // (`useMemo` in ListPage, memoised rows), and a fresh `flatMap` every render defeated both.
  const items = useMemo(() => (query.data ?? []).flatMap((p) => p.items), [query.data])

  return {
    items,
    hasNextPage: query.hasNextPage,
    isFetchingNextPage: query.isFetchingNextPage,
    fetchNextPage: fetchNext,
    status: query.status,
    error: query.error === null ? null : toApiError(query.error),
    refetch: refetchAll,
  }
}
