import { Group, Text } from '@mantine/core'

import type { PathEntry } from '@/api/types'
import { AnchorLink } from '@/components/links'

/**
 * `path` comes from `GET /items/{id}`, which carries the full ancestor chain root-first. That
 * is what makes a deep link render a complete trail without walking parents one request at a
 * time — and it is the only reason the list screen fetches the level item at all.
 *
 * Mantine has a `Breadcrumbs` component and it is deliberately not used: it renders a flat row of
 * divs with separator nodes between them, and this trail is an ordered list inside a navigation
 * landmark, which is what a screen reader needs to say "2 of 4". `Group` supplies the layout;
 * the semantics stay.
 */
export function Breadcrumbs({
  inv,
  path,
  currentName,
  rootName = 'Top level',
}: {
  inv: string
  path: PathEntry[]
  currentName?: string
  /**
   * The first crumb's words. `BrowseScreen.kt::BackBar` names the INVENTORY at the root of the
   * trail, not the level below it (web parity checklist row B1) — "Kitchen / Garage / Shelf B"
   * says where you are; "Top level / Garage / Shelf B" names a concept nobody filed anything in.
   *
   * The default keeps the old words, so a caller that has no inventory name to hand — and a
   * trail rendered outside an `/inv/$inv` route — still reads as something.
   */
  rootName?: string
}) {
  // The separator ENDS a crumb rather than starting the next: a trail that wraps at 390px then
  // breaks after a "/" instead of starting its second line with one (review r1, P3).
  const sep = (
    <Text span c="dimmed" aria-hidden mx={6}>
      /
    </Text>
  )
  const last = currentName === undefined ? path.length - 1 : path.length
  return (
    <nav aria-label="Breadcrumb">
      <Group component="ol" gap={0} my="xs" p={0} style={{ listStyle: 'none' }}>
        <Text component="li" size="sm">
          <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
            {rootName}
          </AnchorLink>
          {last >= 0 ? sep : null}
        </Text>
        {path.map((p, i) => (
          <Text component="li" size="sm" key={p.id}>
            <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: p.id }}>
              {p.name}
            </AnchorLink>
            {i < last ? sep : null}
          </Text>
        ))}
        {currentName === undefined ? null : (
          <Text component="li" size="sm" aria-current="page" c="dimmed">
            {currentName}
          </Text>
        )}
      </Group>
    </nav>
  )
}
