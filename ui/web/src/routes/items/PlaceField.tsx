import { Button, Group, Stack, Text } from '@mantine/core'
import { useId } from 'react'

import type { Place } from './place'
import { PLACE_CHANGE, PLACE_LABEL, PLACE_TOP, placePath } from './placeCopy'

/**
 * **Goes in**: where the new item will be created, why, and the one control that changes it.
 *
 * Not a form control of its own: the value is set by a suggestion or by the picker, and a
 * select over every item of an inventory is the control `ItemPicker` exists to replace. The
 * reason is a polite live region, because it arrives while somebody is still typing.
 */
export function PlaceField({
  place,
  onChange,
  disabled,
}: {
  place: Place
  onChange: () => void
  disabled: boolean
}) {
  const id = useId()
  const path = placePath(place.path)
  return (
    <Stack gap={4} data-testid="new.place">
      <Text size="sm" fw={500} id={`${id}-label`}>
        {PLACE_LABEL}
      </Text>
      <Group justify="space-between" wrap="nowrap" gap="sm">
        <Stack gap={0} aria-labelledby={`${id}-label`} id={`${id}-value`}>
          <Text fw={600}>{place.name ?? PLACE_TOP}</Text>
          {path === '' ? null : (
            <Text size="xs" c="dimmed">
              {path}
            </Text>
          )}
        </Stack>
        <Button
          variant="subtle"
          onClick={onChange}
          disabled={disabled}
          aria-describedby={`${id}-value`}
        >
          {PLACE_CHANGE}
        </Button>
      </Group>
      {/* The region is on the page before the reason is: one that appears together with its
          text is not announced by most screen readers. */}
      <div aria-live="polite" data-testid="new.placeLive">
        {place.reason === null ? null : (
          <Text size="sm" c="dimmed" data-testid="new.placeReason">
            {place.reason}
          </Text>
        )}
      </div>
    </Stack>
  )
}
