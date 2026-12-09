import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, lookupKeys, qk } from '@/api/queryKeys'
import type { CreateItem, ItemDetail, ItemDto, UpdateItem } from '@/api/types'

export function useItemQuery(inv: string, id: string): UseQueryResult<ItemDetail, ApiError> {
  return useQuery<ItemDetail, ApiError>({
    queryKey: qk.item(inv, id),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id } } })),
    // No `staleTime` or `retry` override: `makeQueryClient()` (task 2) already sets
    // `staleTime: 0` for exactly this reason — the body is the `before` of the next PATCH, and
    // a stale one produces a patch against values the server no longer has, which is how a
    // "nothing changed" save silently reverts somebody else's edit. Its `retry` is
    // `isRetryable(toApiError(error))`, which excludes every 4xx, `not_found` among them; a
    // local `e.code !== 'not_found'` would be weaker, retrying a 403 three times.
    //
    // An empty id is "no item to ask about", not an item: `GET .../items/` is a route that does
    // not exist, and the lookup screen calls this with one whenever the hit is trashed (there is
    // nothing to fetch -- `get_item` runs with `include_trashed = false`).
    enabled: id !== '',
  })
}

export function useCreateItem(inv: string): UseMutationResult<ItemDto, ApiError, CreateItem> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, CreateItem>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/items', { params: { path: { inv } }, body })),
    onSuccess: async () => {
      // REMOVED, not just invalidated. A create can take a tag from a trashed item (the API's
      // yield, `api/src/items/tags.rs::replace_tags`), and the screen it most likely came from is
      // the lookup of that tag. Invalidating marks the cached answer stale but keeps its body, so
      // Back from the new item painted "This item is in the trash." -- with live Restore and
      // create buttons -- until the refetch landed: the one answer the owner's rule says the tag
      // must not give any more. With no body left, the lookup shows nothing until the true one.
      for (const queryKey of lookupKeys(inv)) qc.removeQueries({ queryKey })
      await invalidateInventory(qc, inv)
    },
  })
}

export function useUpdateItem(
  inv: string,
  id: string,
): UseMutationResult<ItemDto, ApiError, UpdateItem> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, UpdateItem>({
    mutationFn: (body) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id } },
          body,
        }),
      ),
    // The response is an ItemDto, which has no `path`; the detail screen needs ItemDetail. So
    // invalidate rather than seeding the cache with a body that is missing a field the screen
    // reads. A move also changes two parents' child counts, which invalidateInventory covers.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

/**
 * **Put things in this** (review r1 parity): move ANOTHER, existing item into the one on screen --
 * the apps' stow, by picking rather than scanning. The id is a mutation variable for the reason
 * `useAttachTag`'s is: the thing is chosen after the hook is called. A descendant of the target is
 * refused by the API with a 409 `cycle`, which the caller words.
 */
export function usePutInto(
  inv: string,
): UseMutationResult<ItemDto, ApiError, { id: string; into: string }> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, { id: string; into: string }>({
    mutationFn: ({ id, into }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id } },
          body: { parent_id: into },
        }),
      ),
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

/**
 * Put one more tag on an item that already exists — the web's `ScanInput.Attach`
 * (`ResolveSheet.kt:993`, web parity row R13).
 *
 * The id is a mutation VARIABLE rather than a hook argument, because the item is chosen after
 * the hook has been called: the reader picks it out of a list. The tags come with it, because
 * `PATCH` replaces the whole array and the picker's rows are full `ItemDto`s that already carry
 * the ones the item holds.
 *
 * The lookup answers are REMOVED rather than invalidated, for the reason `useCreateItem` removes
 * them: the cached answer for this tag is "nothing here carries it", and an invalidated one
 * keeps that body — with its create and attach controls — on screen until the refetch lands.
 */
export function useAttachTag(
  inv: string,
): UseMutationResult<ItemDto, ApiError, { id: string; tags: string[] }> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, { id: string; tags: string[] }>({
    mutationFn: ({ id, tags }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id } },
          body: { tags },
        }),
      ),
    onSuccess: async () => {
      for (const queryKey of lookupKeys(inv)) qc.removeQueries({ queryKey })
      await invalidateInventory(qc, inv)
    },
  })
}

/**
 * Add to (or, with a negative delta, take from) an item's quantity RELATIVELY (#378, ruling 2):
 * `PATCH { quantity_delta }`, applied in SQL as `quantity + delta`, so two people adding at once
 * both count. **Add** on a duplicate hint and **Undo** on the item's screen both go through here,
 * and neither ever sends an absolute `quantity`.
 */
export function useAddToQuantity(
  inv: string,
): UseMutationResult<ItemDto, ApiError, { id: string; delta: number }> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, { id: string; delta: number }>({
    mutationFn: ({ id, delta }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id } },
          body: { quantity_delta: delta },
        }),
      ),
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

export function useTrashItem(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id } } }),
      ),
    // Trashing takes the whole live subtree with it (API spec section 9), so every list in
    // this inventory is now wrong, not only this item's.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}
