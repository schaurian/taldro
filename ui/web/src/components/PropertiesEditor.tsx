import { ActionIcon, Button, Fieldset, Group, Stack, Text, TextInput, Title } from '@mantine/core'
import { useId, useState } from 'react'

import { draftedMark } from '@/ai/draftState'
import { TrashIcon } from '@/routes/items/status'

import { FieldError, fieldError, fieldId } from './FieldErrors'

/**
 * A flat object of string keys to string values (API spec section 9). Rendered as rows rather
 * than as a JSON textarea, because the API reports a failure per key (`properties.<key>`) and a
 * textarea has nowhere to put that message.
 *
 * The row labels are `aria-label` rather than Mantine's visible `label`: a visible "Property
 * name" over every row of a twenty-property item is twenty lines of the same word, and the
 * column header the rows already read as says it once. Screen readers and `getByLabelText` see
 * exactly what they saw when this used a visually hidden `<label>`.
 */
/** Hoisted so an editor with no marks does not allocate a Set on every render. */
const EMPTY_MARKS: ReadonlySet<string> = new Set<string>()

/** The API's cap on properties per item. */
export const MAX_PROPERTIES = 100
export const PROPERTIES_FULL = 'An item can have at most 100 details.'

export function PropertiesEditor({
  properties,
  onChange,
  errors,
  drafted,
  framed = true,
}: {
  properties: Record<string, string>
  onChange: (p: Record<string, string>) => void
  errors: Map<string, string>
  /**
   * The `properties.<key>` entries of `DraftState.marks`. A row in here still holds what an AI
   * draft put there and nobody has changed it since, and says so in Mantine's description slot
   * -- real text, inside the input's wrapper, in the field's own `aria-describedby`.
   */
  drafted?: ReadonlySet<string>
  /**
   * The editor draws its own bordered `Fieldset`, legend and all. `false` drops it and gives the
   * group a plain heading instead, for a form that has already put this block inside a panel of
   * its own -- the new-item form does, and a border inside a border at the same radius reads as
   * two widgets rather than one section (spec, *New item*).
   */
  framed?: boolean
}) {
  const marks = drafted ?? EMPTY_MARKS
  const [newKey, setNewKey] = useState('')
  const [newValue, setNewValue] = useState('')
  // Row ids are derived, not literal: a property key is 1-64 characters with only control
  // characters rejected, so `serial number` and `size%` are legal and neither is a valid HTML
  // `id`. `fieldId` is the same sanitiser the field errors use; `useId` keeps two mounted
  // editors apart -- which is why the add-a-property ids below carry it too.
  const uid = useId()
  const entries = Object.entries(properties)
  const full = entries.length >= MAX_PROPERTIES

  const rename = (from: string, to: string) => {
    // Rebuilt in order so renaming a key does not move the row to the end under the reader's
    // cursor. An empty or duplicate key is refused locally; the API would 422 either.
    const next: Record<string, string> = {}
    for (const [k, v] of entries) next[k === from ? to : k] = v
    if (to.trim() === '' || (to !== from && Object.hasOwn(properties, to))) return
    onChange(next)
  }

  const body = (
    <>
      <Stack component="ul" gap="xs" p={0} style={{ listStyle: 'none' }}>
        {/* Rows are keyed by POSITION, not by the property name. The name is the thing being
            edited: keying by it made the first committed character change the row's React key,
            which unmounts the row and mounts a new one -- the input being typed into is replaced
            mid-keystroke, focus falls to <body>, and a rename could never be longer than one
            character. `rename` rebuilds the object in order, so a position survives a rename;
            the rows a removal shifts up are plain re-renders of controlled inputs. */}
        {entries.map(([k, v], i) => (
          <li key={i}>
            <Group gap="xs" align="center" wrap="nowrap">
              <TextInput
                id={`${uid}-k-${fieldId(k)}`}
                aria-label="Property name"
                type="text"
                maxLength={64}
                value={k}
                onChange={(e) => rename(k, e.target.value)}
                style={{ flex: '1 1 8rem', minWidth: 0 }}
              />
              <TextInput
                id={`${uid}-v-${fieldId(k)}`}
                aria-label={`Value of ${k}`}
                type="text"
                maxLength={4096}
                value={v}
                onChange={(e) => onChange({ ...properties, [k]: e.target.value })}
                // Mantine's own slot: it writes `aria-invalid` and an `aria-describedby` that
                // points at the message it renders, and both override anything spread in from
                // here (`core/Input/Input.mjs`). Rendering the message any other way would
                // leave it unassociated with the row it is about.
                {...fieldError(errors, `properties.${k}`)}
                {...draftedMark(marks, `properties.${k}`)}
                style={{ flex: '2 1 10rem', minWidth: 0 }}
              />
              <ActionIcon
                variant="subtle"
                color="danger"
                size="lg"
                aria-label={`Remove property ${k}`}
                onClick={() => {
                  const next = { ...properties }
                  delete next[k]
                  onChange(next)
                }}
              >
                {/* An inline destructive control carries `Trash2`, never the red alone (section 3). */}
                <TrashIcon />
              </ActionIcon>
            </Group>
          </li>
        ))}
      </Stack>

      <Group gap="xs" align="flex-end" mt="sm" wrap="wrap">
        <TextInput
          id={`${uid}-newKey`}
          label="New property name"
          type="text"
          maxLength={64}
          value={newKey}
          onChange={(e) => setNewKey(e.target.value)}
          style={{ flex: '1 1 8rem', minWidth: 0 }}
        />
        <TextInput
          id={`${uid}-newValue`}
          label="New property value"
          type="text"
          maxLength={4096}
          value={newValue}
          onChange={(e) => setNewValue(e.target.value)}
          style={{ flex: '2 1 10rem', minWidth: 0 }}
        />
        <Button
          type="button"
          variant="default"
          disabled={full || newKey.trim() === '' || Object.hasOwn(properties, newKey.trim())}
          onClick={() => {
            onChange({ ...properties, [newKey.trim()]: newValue })
            setNewKey('')
            setNewValue('')
          }}
        >
          {/* `ItemScreen.kt:814` -- what the reader is adding is a detail about the thing, not
              a "property" of a record. Parity row I12. */}
          Add detail
        </Button>
      </Group>
      <FieldError errors={errors} field="properties" />
      {/* Said when it is reached, not before; the inputs' `maxLength` already holds the lengths. */}
      {full ? (
        <Text size="sm" c="danger" role="alert" mt="xs">
          {PROPERTIES_FULL}
        </Text>
      ) : null}
    </>
  )

  return framed ? (
    <Fieldset legend="Properties" mt="md">
      {body}
    </Fieldset>
  ) : (
    <div>
      <Title order={3} fz="md" mb="xs">
        Properties
      </Title>
      {body}
    </div>
  )
}
