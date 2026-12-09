import { Badge, Button, CloseButton, Fieldset, Group, Text, TextInput, Title } from '@mantine/core'
import { useId, useState } from 'react'

import { AnchorLink } from '@/components/links'

import { FieldError, fieldError } from './FieldErrors'
import { StatusIcon } from './StatusIcon'

/** The API's cap on tags per item (API spec, `tags`). */
export const MAX_TAGS = 100
export const TAGS_FULL = 'An item can have at most 100 tags.'

export function TagInput({
  tags,
  onChange,
  errors,
  conflict,
  onScan,
  suggested,
  onAccept,
  framed = true,
}: {
  tags: string[]
  onChange: (tags: string[]) => void
  errors: Map<string, string>
  /** A 409 tag_taken, with the holder from `details.item_id`. */
  conflict?: { tag: string; itemId: string; inv: string } | null
  onScan?: () => void
  /**
   * Tags an AI draft proposed. They are OFFERED, never applied: a tag is unique per inventory
   * and shares its namespace with item numbers, so a guess applied silently either fails the
   * whole create with a 409 `tag_taken` on the second identical box, or takes a printed label
   * off something sitting in the trash (`api/src/items/tags.rs::replace_tags`). Neither is a
   * thing an unconfirmed guess may do.
   */
  suggested?: readonly string[]
  onAccept?: (tag: string) => void
  /**
   * The editor draws its own bordered `Fieldset`, legend and all. `false` drops it and gives the
   * group a plain heading instead, for a form that has already put this block inside a panel of
   * its own -- the new-item form does, and a border inside a border at the same radius reads as
   * two widgets rather than one section (spec, *New item*).
   */
  framed?: boolean
}) {
  const [draft, setDraft] = useState('')
  // Derived, like the properties editor's: two tag inputs on one screen would otherwise share
  // an id, and a duplicate id breaks both `getByLabelText` and the accessible name.
  const uid = useId()

  const full = tags.length >= MAX_TAGS
  const add = () => {
    if (full) return
    const t = draft.trim()
    // The API trims and stores case-preserved; a duplicate within one item would be a 422, so
    // the editor refuses it locally rather than making the server say so.
    if (t !== '' && !tags.includes(t)) onChange([...tags, t])
    setDraft('')
  }

  const body = (
    <>
      <Group component="ul" gap="xs" p={0} mb="sm" style={{ listStyle: 'none' }}>
        {tags.map((t, i) => (
          <li key={t}>
            <Badge
              size="lg"
              variant="light"
              color="kraft"
              radius="sm"
              tt="none"
              pr={4}
              rightSection={
                <CloseButton
                  size="sm"
                  variant="transparent"
                  aria-label={`Remove tag ${t}`}
                  onClick={() => onChange(tags.filter((x) => x !== t))}
                />
              }
            >
              <Text span ff="monospace" fz="sm">
                {t}
              </Text>
            </Badge>
            {/* The API reports a per-tag validation failure as `tags[i]`. */}
            <FieldError errors={errors} field={`tags[${i}]`} />
          </li>
        ))}
      </Group>

      <Group align="flex-end" gap="sm" wrap="wrap">
        <TextInput
          id={`${uid}-draft`}
          label="Tag"
          type="text"
          maxLength={128}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              // Otherwise Enter submits the whole form, saving an item whose tag was never added.
              e.preventDefault()
              add()
            }
          }}
          style={{ flex: '1 1 14rem', minWidth: 0 }}
          {...fieldError(errors, 'tags')}
        />
        <Button
          type="button"
          variant="default"
          onClick={add}
          disabled={full || draft.trim() === ''}
        >
          Add
        </Button>
        {onScan === undefined ? null : (
          <Button type="button" variant="default" onClick={onScan}>
            {/* `ItemScreen.kt:917`. The app's tag block offers NFC beside it; a browser has no
                NFC, so naming the one format the camera can read is the honest label. */}
            Scan QR code
          </Button>
        )}
      </Group>

      {suggested === undefined || suggested.length === 0 ? null : (
        <Group gap="xs" mt="sm" align="center" wrap="wrap">
          <Text size="sm" c="dimmed">
            Suggested:
          </Text>
          {suggested.map((t) => (
            // The visible label is the tag itself, under a heading that says what the row is;
            // the accessible name spells out what pressing it does, the same way the badge's
            // close button reads "Remove tag <t>".
            <Button
              key={t}
              type="button"
              size="compact-sm"
              variant="light"
              aria-label={`Add tag ${t}`}
              onClick={() => onAccept?.(t)}
            >
              <Text span ff="monospace" fz="sm">
                {t}
              </Text>
            </Button>
          ))}
        </Group>
      )}

      {conflict == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
          <StatusIcon name="circle-alert" />
          <Text span ff="monospace" fz="sm">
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
          . A tag can only be on one item per inventory.
        </Text>
      )}
      {/* The limit is said when it is reached, not before: a reader with three tags has no use
          for the number, and the input's own `maxLength` already stops a tag at 128. */}
      {full ? (
        <Text size="sm" c="danger" role="alert" mt="xs">
          {TAGS_FULL}
        </Text>
      ) : null}
    </>
  )

  return framed ? (
    <Fieldset legend="Tags" mt="md">
      {body}
    </Fieldset>
  ) : (
    <div>
      <Title order={3} fz="md" mb="xs">
        Tags
      </Title>
      {body}
    </div>
  )
}
