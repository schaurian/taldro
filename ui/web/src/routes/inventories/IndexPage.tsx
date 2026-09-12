import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

import { useCreateInventory, useInventories } from './useInventories'

export function IndexPage() {
  const list = useInventories()
  const create = useCreateInventory()
  const [name, setName] = useState('')
  const errors = useFieldErrors(create.error)

  return (
    <>
      <h1 tabIndex={-1}>Your inventories</h1>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      {list.isSuccess && list.data.length === 0 ? (
        <EmptyState
          title="No inventories yet"
          body="Create one below, or accept an invite to somebody else's."
        />
      ) : null}

      <ul className="cardGrid">
        {(list.data ?? []).map((i) => (
          <li key={i.id}>
            <Link to="/inv/$inv" params={{ inv: i.id }}>
              <strong>{i.name}</strong>
            </Link>
            <p className="muted">
              {i.role} · {i.item_count} items
            </p>
          </li>
        ))}
      </ul>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(name, { onSuccess: () => setName('') })
        }}
      >
        <h2>New inventory</h2>
        <ErrorBanner error={errors.size === 0 ? create.error : null} />
        <label htmlFor="newInv">New inventory name</label>
        <input
          id="newInv"
          type="text"
          required
          maxLength={100}
          value={name}
          onChange={(e) => setName(e.target.value)}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />
        <button type="submit" disabled={create.isPending || name.trim() === ''}>
          {create.isPending ? 'Creating…' : 'Create'}
        </button>
      </form>
    </>
  )
}
