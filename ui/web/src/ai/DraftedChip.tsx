import { Badge, CloseButton } from '@mantine/core'
import type { ReactNode } from 'react'

import { Sparkles } from '@/components/icons'

import { DRAFTED, draftedClear } from './copy'

/**
 * The "drafted" mark, and its undo, as one control in the field's own wrapper.
 *
 * It returns Mantine's `description` prop rather than a component, so it drops into every field
 * exactly where `draftedMark` used to and the form's markup does not change shape: the chip sits
 * under the label, above the input, inside the field's own wrapper, and is therefore tied to the
 * input by the `aria-describedby` Mantine writes without anybody wiring it.
 *
 * Why one control and not two. Before this, the mark was a word in the `description` slot and
 * the way to drop a drafted value was a separate Remove control somewhere else on the form --
 * two things for one thought ("the model wrote this and I do not want it"), and on the item
 * screen that second control grew until it dominated the row it belonged to (#326). A chip the
 * size of its own word, with the dismiss inside it, cannot.
 *
 * A WORD, an icon and a dismiss, never a tint: status in this app is never carried by colour
 * alone. The monochrome spec (§5) makes every badge a `--muted` chip with `--foreground` text,
 * told apart by icon and wording -- so the sparkle and the word "drafted" are what keep this mark
 * from reading as a tag, not a colour.
 */
export function draftedChip(
  marks: ReadonlySet<string>,
  field: string,
  /** The field's visible label, for the dismiss's accessible name. */
  label: string,
  onClear: () => void,
): { description?: ReactNode } {
  if (!marks.has(field)) return {}
  return {
    description: (
      <Badge
        size="md"
        variant="light"
        radius="sm"
        leftSection={<Sparkles size={12} />}
        tt="none"
        pr={2}
        data-testid={`drafted-${field}`}
        rightSection={
          <CloseButton
            size="xs"
            variant="transparent"
            aria-label={draftedClear(label)}
            onClick={onClear}
          />
        }
      >
        {DRAFTED}
      </Badge>
    ),
  }
}
