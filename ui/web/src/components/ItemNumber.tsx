import { Badge, Text, TextInput, VisuallyHidden } from '@mantine/core'

import { AnchorLink } from '@/components/links'
import { NUMBER_MAX_LENGTH } from '@/lib/itemNumber'

import { fieldError } from './FieldErrors'
import { StatusIcon } from './StatusIcon'

/**
 * The item's number, as a badge and as a field.
 *
 * Every item added gets one, `000-000` upwards, unless the inventory's numbering is off or the
 * request carried a number of its own — the owner's "every item added gets a number uniq id",
 * API spec section 9. It is not a tag and is never in `tags`, but it shares the tags' namespace,
 * which is why the two refuse each other with the same 409.
 */

/**
 * What an EMPTY box does, in the app's words (`ItemScreen.kt:454`, web parity row I4). Exported
 * rather than defaulted, because the CREATE screen's box says something else entirely -- what
 * number an empty one will be given -- and a default here would put both sentences on it.
 */
export const NUMBER_CLEAR_HELP = 'Leave it empty to take the number off this item'

/** Tabular figures, so a column of numbers lines up digit under digit. */
export const tabularNums = { fontVariantNumeric: 'tabular-nums' } as const

/**
 * The number beside the item's name. Nothing at all when the item has none — an empty badge, or
 * one reading `№ —`, would make "not numbered" look like a number.
 *
 * Outlined kraft rather than the tags' filled kraft (the decorative tertiary, never a state, told
 * apart by fill and outline): the two sit within a few centimetres of each other on the detail
 * screen and mean different things, and a number that reads as one more tag is exactly the
 * confusion the API's own wording works to avoid.
 */
export function ItemNumberBadge({ number }: { number: string | null | undefined }) {
  if (number == null || number === '') return null
  return (
    <Badge size="lg" variant="outline" color="kraft" radius="sm" tt="none">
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
/**
 * The tail of `numberRetiredMessage`, as a plain string rather than as JSX text: the sentence
 * carries an apostrophe, and the app's is the typewriter one, which JSX text would have to
 * escape and which the two halves then spell differently.
 */
const RETIRED_TAIL =
  "belonged to an item that was deleted; an owner can change that in the inventory's settings"

/**
 * `ui/text/ItemNumber.kt::NUMBERS_EXHAUSTED_MESSAGE`. Both ways out are named because neither is
 * obvious and one of them is a setting on another screen (web parity row C7).
 */
export const NUMBERS_EXHAUSTED_MESSAGE =
  'Every number up to 999-999 is used — give this item a number, ' +
  "or an owner can switch numbering off in the inventory's settings"

export function ItemNumberField({
  id = 'number',
  value,
  onChange,
  errors,
  description,
  conflict,
  retired,
  exhausted = false,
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
  /** A 409 numbers_exhausted: the counter has walked the whole range and has none left. */
  exhausted?: boolean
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

      {/* `ui/text/ItemNumber.kt::numberTakenMessage`, word for word -- with the holder as a link,
          which is the one thing the web adds and the checklist records as intentional (row I5). */}
      {conflict == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <StatusIcon name="circle-alert" />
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
        </Text>
      )}

      {/* `ui/text/ItemNumber.kt::numberRetiredMessage`. No link: the item that held the number
          is gone, and the only thing to do about it is a setting on another screen. */}
      {/* No `details.tag` on this one -- the refusal is about the COUNTER, not about a string
          somebody typed -- so it has no number to name and says what to do instead. */}
      {exhausted ? (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <StatusIcon name="circle-alert" />
          {NUMBERS_EXHAUSTED_MESSAGE}
        </Text>
      ) : null}

      {retired == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <StatusIcon name="circle-alert" />
          <Text span ff="monospace" fz="sm" style={tabularNums}>
            {retired}
          </Text>{' '}
          {RETIRED_TAIL}
        </Text>
      )}
    </div>
  )
}
