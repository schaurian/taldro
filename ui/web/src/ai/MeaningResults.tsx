import { SimpleGrid, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ItemDto, SearchHit, SearchResults } from '@/api/types'
import { ItemCard } from '@/components/ItemCard'

import { MEANING_FAILED, MEANING_HEADING, MEANING_MARK } from './copy'

/**
 * The hits worth drawing under the word matches: the ones the SERVER labelled `meaning`, minus
 * anything the grid above is already showing.
 *
 * The server labels an item found both ways `word`, deliberately -- it is the stronger statement
 * to a person reading the result -- so the filter is a filter and not a set difference. The
 * `shown` pass is still needed because the two lists are different queries: the grid may be
 * scoped to one level while the search is not, so an item can be in both with either label.
 */
export function meaningHits(
  results: SearchResults | undefined,
  shown: readonly string[],
): SearchHit[] {
  if (results === undefined) return []
  return results.hits.filter((h) => h.matched === 'meaning' && !shown.includes(h.id))
}

/**
 * "Also matching by meaning": the second section of the item list, on a server that computes
 * embeddings.
 *
 * It renders nothing at all when there is nothing to render, which is what makes a server
 * without the capability, a server with it and no close match, and a term nobody typed all look
 * the same -- like the item list did before this slice.
 *
 * A failure is QUIET: one dimmed line, no `role="alert"`, no retry button. The word list above
 * is a different query and is still working, so an alarm over a working search would be about
 * the wrong thing. That is the one deliberate exception to this app's "every failure is an
 * alert" rule, and it is an exception because this section is an enhancement to a result the
 * person already has.
 */
export function MeaningResults({
  inv,
  hits,
  failed,
}: {
  inv: string
  hits: SearchHit[]
  failed: boolean
}): ReactNode {
  if (hits.length === 0) {
    return failed ? (
      <Text c="dimmed" size="sm" mt="md">
        {MEANING_FAILED}
      </Text>
    ) : null
  }

  return (
    <Stack gap="sm" mt="lg">
      <Title order={2} fz="md">
        {MEANING_HEADING}
      </Title>
      <SimpleGrid
        component="ul"
        aria-label={MEANING_HEADING}
        cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}
        spacing="sm"
        p={0}
        style={{ listStyle: 'none' }}
      >
        {hits.map((h) => (
          <Stack key={h.id} gap={4}>
            {/* A `SearchHit` IS an `ItemDto` plus `path`, `score` and `matched`; the cast is the
                generated intersection, not a reshape -- the hit is passed through whole. */}
            <ItemCard inv={inv} item={h as ItemDto} />
            {/* A word under the card, not a colour on it. "Status is never carried by colour
                alone" (web design spec, section 11) and the mark is the only thing that tells a
                reader why this row is here rather than in the grid above. */}
            <Text c="dimmed" size="xs">
              {MEANING_MARK}
            </Text>
          </Stack>
        ))}
      </SimpleGrid>
    </Stack>
  )
}
