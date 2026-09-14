import { Badge, Text, TextInput, VisuallyHidden } from '@mantine/core'

import { AnchorLink } from '@/components/links'
import { NUMBER_MAX_LENGTH } from '@/lib/itemNumber'

import { fieldError } from './FieldErrors'

/**
 * The item's number, as a badge and as a field.
 *
 * Every item added gets one, `000-000` upwards, unless the inventory's numbering is off or the
 * request carried a number of its own — the owner's "every item added gets a number uniq id",
 * API spec section 9. It is not a tag and is never in `tags`, but it shares the tags' namespace,
 * which is why the two refuse each other with the same 409.
 */

/** Tabular figures, so a column of numbers lines up digit under digit. */
export const tabularNums = { fontVariantNumeric: 'tabular-nums' } as const

/**
 * The number beside the item's name. Nothing at all when the item has none — an empty badge, or
 * one reading `№ —`, would make "not numbered" look like a number.
 *
 * Outlined rather than the tags' filled teal: the two sit within a few centimetres of each other
 * on the detail screen and mean different things, and a number that reads as one more tag is
 * exactly the confusion the API's own wording works to avoid.
 */
export function ItemNumberBadge({ number }: { number: string | null | undefined }) {
  if (number == null || number === '') return null
  return (
    <Badge size="lg" variant="outline" color="teal" radius="sm" tt="none">
      <VisuallyHidden>Number </VisuallyHidden>
      <Text span ff="monospace" fz="sm" style={tabularNums}>
        № {number}
      </Text>
    </Badge>
  )
}

/**
 * The number on a list tile: dimmed metadata rather than a badge, because a grid of numbered
 * tiles with a badge on each reads as a wall of chips and the name is what is being scanned for.
 */
export function ItemNumberLine({ number }: { number: string | null | undefined }) {
  if (number == null || number === '') return null
  return (
    <Text size="xs" c="dimmed">
      <VisuallyHidden>Number </VisuallyHidden>
      <Text span ff="monospace" fz="xs" style={tabularNums}>
        № {number}
      </Text>
    </Text>
  )
}

/**
 * The number's editor: one text box, plus the two conflicts that belong to it rather than to the
 * page.
 *
 * The box is text and not a masked `000-000` control on purpose. Any text up to 64 characters is
 * a valid number — "the label someone already printed", in the spec's words — so a control that
 * only accepted six digits would refuse the case the feature exists for.
 */
export function ItemNumberField({
  id = 'number',
  value,
  onChange,
  errors,
  description,
  conflict,
  retired,
  readOnly = false,
}: {
  id?: string
  value: string
  onChange: (v: string) => void
  errors: Map<string, string>
  /** The helper line under the box, when there is one to say. */
  description?: string
  /** A 409 tag_taken about this number, with the live holder from `details.item_id`. */
  conflict?: { tag: string; itemId: string; inv: string } | null
  /** A 409 number_retired about this number: `details.tag`, which belonged to a deleted item. */
  retired?: string | null
  readOnly?: boolean
}) {
  return (
    <div>
      <TextInput
        id={id}
        label="Number"
        type="text"
        autoComplete="off"
        autoCapitalize="off"
        spellCheck={false}
        maxLength={NUMBER_MAX_LENGTH}
        readOnly={readOnly}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        // The theme's monospace stack and tabular figures, so `000-042` in the box looks like
        // `000-042` on the label. Never a font literal: `docs/design-tokens.md` owns the stack.
        styles={{
          input: {
            fontFamily: 'var(--mantine-font-family-monospace)',
            fontVariantNumeric: 'tabular-nums',
          },
        }}
        {...(description === undefined ? {} : { description })}
        {...fieldError(errors, 'number')}
      />

      {conflict == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <Text span ff="monospace" fz="sm" style={tabularNums}>
            {conflict.tag}
          </Text>{' '}
          already belongs to{' '}
          <AnchorLink
            to="/inv/$inv/items/$id"
            params={{ inv: conflict.inv, id: conflict.itemId }}
            size="sm"
          >
            another item
          </AnchorLink>
          . A number, like a tag, is on one item per inventory.
        </Text>
      )}

      {retired == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <Text span ff="monospace" fz="sm" style={tabularNums}>
            {retired}
          </Text>{' '}
          belonged to an item that was deleted; numbers of deleted items stay taken here. An owner
          can change that in the inventory&rsquo;s settings.
        </Text>
      )}
    </div>
  )
}
