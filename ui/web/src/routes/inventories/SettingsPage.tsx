import { useState } from 'react'

import { useInventory } from '@/api/roles'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'

import { useDeleteInventory, useRenameInventory } from './useInventories'

export function SettingsPage({ onDeleted }: { onDeleted: () => void }) {
  const { inventory, caps } = useInventory()
  const rename = useRenameInventory(inventory.id)
  const del = useDeleteInventory()
  const toast = useToast()
  const [name, setName] = useState(inventory.name)
  const [confirming, setConfirming] = useState(false)
  const errors = useFieldErrors(rename.error)

  if (!caps.admin) {
    return (
      <>
        <h1 tabIndex={-1}>{inventory.name}</h1>
        <p>Only an owner can change or delete this inventory.</p>
        <p className="muted">You are {inventory.role} here.</p>
      </>
    )
  }

  return (
    <>
      <h1 tabIndex={-1}>{inventory.name} settings</h1>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          rename.mutate(name, { onSuccess: (u) => toast(`Renamed to ${u.name}.`) })
        }}
      >
        <h2>Name</h2>
        <ErrorBanner error={errors.size === 0 ? rename.error : null} />
        <label htmlFor="invName">Name</label>
        <input
          id="invName"
          type="text"
          required
          maxLength={100}
          value={name}
          onChange={(e) => setName(e.target.value)}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />
        <button type="submit" disabled={rename.isPending}>
          {rename.isPending ? 'Saving…' : 'Save'}
        </button>
      </form>

      <section className="dangerZone">
        <h2>Danger zone</h2>
        <p>
          Deleting removes every item, tag, photo and invite in this inventory, for every member. It
          cannot be undone and the trash does not hold it.
        </p>
        <button type="button" className="danger" onClick={() => setConfirming(true)}>
          Delete this inventory
        </button>
      </section>

      <ConfirmDialog
        open={confirming}
        title={`Delete ${inventory.name}`}
        body="Every item, tag, photo and invite goes with it, for every member. This cannot be undone."
        confirmWord={inventory.name}
        confirmLabel="Delete inventory"
        destructive
        busy={del.isPending}
        error={del.error}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          del.mutate(inventory.id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`Deleted ${inventory.name}.`)
              onDeleted()
            },
          })
        }
      />
    </>
  )
}
