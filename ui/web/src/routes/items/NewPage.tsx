import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { buildCreateItem } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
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

export function NewPage({ parent }: { parent?: string }) {
  const { inventory } = useInventory()
  const inv = inventory.id
  const create = useCreateItem(inv)
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<ItemForm>({
    ...EMPTY,
    parentId: parent === undefined || parent === 'root' ? null : parent,
  })
  const errors = useFieldErrors(create.error)

  return (
    <>
      <h1 tabIndex={-1}>New item</h1>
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
        <ErrorBanner error={errors.size === 0 ? create.error : null} />

        <label htmlFor="name">Name</label>
        <input
          id="name"
          type="text"
          required
          maxLength={200}
          autoFocus
          value={form.name}
          onChange={(e) => setForm({ ...form, name: e.target.value })}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />

        <label htmlFor="description">Description</label>
        <textarea
          id="description"
          rows={3}
          maxLength={10000}
          value={form.description}
          onChange={(e) => setForm({ ...form, description: e.target.value })}
          {...fieldAria(errors, 'description')}
        />
        <FieldError errors={errors} field="description" />

        <label htmlFor="quantity">Quantity</label>
        <input
          id="quantity"
          type="number"
          min={0}
          max={1000000}
          value={form.quantity}
          onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
          {...fieldAria(errors, 'quantity')}
        />
        <FieldError errors={errors} field="quantity" />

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

        <button type="submit" disabled={create.isPending || form.name.trim() === ''}>
          {create.isPending ? 'Creating…' : 'Create item'}
        </button>
      </form>
    </>
  )
}
