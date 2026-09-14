import { Button, Group, Paper, Stack, Textarea, TextInput, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { buildCreateItem } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { ImagePicker } from '@/components/ImagePicker'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'

import { useCreateItem } from './useItem'

const EMPTY: ItemForm = {
  name: '',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parentId: null,
  image: undefined,
}

export function NewPage({
  parent,
  tags,
}: {
  parent?: string
  /**
   * The tags the new item should start with, from `?tag=` -- what the lookup screen sends: the
   * scanned label when nothing here carries it, or every tag a trashed item holds. Pre-filled
   * rather than submitted silently: each lands in the tag editor as a removable badge, so they
   * are visible before Create, and a label that is not being reused can be taken off.
   */
  tags?: readonly string[]
}) {
  const { inventory } = useInventory()
  const inv = inventory.id
  const create = useCreateItem(inv)
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<ItemForm>({
    ...EMPTY,
    parentId: parent === undefined || parent === 'root' ? null : parent,
    tags: tags === undefined ? [] : [...tags],
  })
  const errors = useFieldErrors(create.error)

  return (
    <Stack gap="md" maw={640} mx="auto" w="100%">
      <Title order={1} tabIndex={-1}>
        New item
      </Title>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(buildCreateItem(form), {
            onSuccess: (made) => {
              toast(`${made.name} created.`)
              void navigate({
                to: '/inv/$inv/items/$id',
                params: { inv, id: made.id },
                replace: true,
              })
            },
          })
        }}
      >
        <Stack gap="md">
          <ErrorBanner error={errors.size === 0 ? create.error : null} />

          <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
            <Stack gap="md">
              <div>
                <TextInput
                  id="name"
                  label="Name"
                  type="text"
                  required
                  maxLength={200}
                  autoFocus
                  value={form.name}
                  onChange={(e) => setForm({ ...form, name: e.target.value })}
                  {...fieldError(errors, 'name')}
                />
              </div>

              <div>
                <Textarea
                  id="description"
                  label="Description"
                  rows={3}
                  maxLength={10000}
                  value={form.description}
                  onChange={(e) => setForm({ ...form, description: e.target.value })}
                  {...fieldError(errors, 'description')}
                />
              </div>

              <div>
                {/* `TextInput type="number"`, not Mantine's `NumberInput`: `NumberInput` is a
                    text box with `inputMode="numeric"` and its own parser, so the value comes
                    back as a formatted string and the browser's own numeric keypad, min/max and
                    step handling go with it. This is one field where the native control wins. */}
                <TextInput
                  id="quantity"
                  label="Quantity"
                  type="number"
                  min={0}
                  max={1000000}
                  w={160}
                  value={form.quantity}
                  onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
                  {...fieldError(errors, 'quantity')}
                />
              </div>
            </Stack>
          </Paper>

          <ImagePicker
            current={null}
            value={form.image}
            onPicked={(w) => setForm({ ...form, image: w })}
            onRemoved={() => setForm({ ...form, image: undefined })}
            disabled={create.isPending}
          />
          <TagInput
            tags={form.tags}
            onChange={(tags) => setForm({ ...form, tags })}
            errors={errors}
          />
          <PropertiesEditor
            properties={form.properties}
            onChange={(properties) => setForm({ ...form, properties })}
            errors={errors}
          />

          <Group>
            <Button
              type="submit"
              disabled={create.isPending || form.name.trim() === ''}
              loading={create.isPending}
            >
              {create.isPending ? 'Creating…' : 'Create item'}
            </Button>
          </Group>
        </Stack>
      </form>
    </Stack>
  )
}
