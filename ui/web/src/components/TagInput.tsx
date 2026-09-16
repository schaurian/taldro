import { Badge, Button, CloseButton, Fieldset, Group, Text, TextInput } from '@mantine/core'
import { useId, useState } from 'react'

import { AnchorLink } from '@/components/links'

import { FieldError, fieldError } from './FieldErrors'

export function TagInput({
  tags,
  onChange,
  errors,
  conflict,
  onScan,
}: {
  tags: string[]
  onChange: (tags: string[]) => void
  errors: Map<string, string>
  /** A 409 tag_taken, with the holder from `details.item_id`. */
  conflict?: { tag: string; itemId: string; inv: string } | null
  onScan?: () => void
}) {
  const [draft, setDraft] = useState('')
  // Derived, like the properties editor's: two tag inputs on one screen would otherwise share
  // an id, and a duplicate id breaks both `getByLabelText` and the accessible name.
  const uid = useId()

  const add = () => {
    const t = draft.trim()
    // The API trims and stores case-preserved; a duplicate within one item would be a 422, so
    // the editor refuses it locally rather than making the server say so.
    if (t !== '' && !tags.includes(t)) onChange([...tags, t])
    setDraft('')
  }

  return (
    <Fieldset legend="Tags" mt="md">
      <Group component="ul" gap="xs" p={0} mb="sm" style={{ listStyle: 'none' }}>
        {tags.map((t, i) => (
          <li key={t}>
            <Badge
              size="lg"
              variant="light"
              color="teal"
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
        <Button type="button" variant="default" onClick={add} disabled={draft.trim() === ''}>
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

      {conflict == null ? null : (
        <Text size="sm" c="danger" role="alert" mt="xs">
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
      <Text size="sm" c="dimmed" mt="xs">
        Up to 100 tags, each 1 to 128 characters.
      </Text>
    </Fieldset>
  )
}
