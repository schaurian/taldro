import { NativeSelect } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'

import { useInventories } from '@/routes/inventories/useInventories'

/**
 * `NativeSelect`, not `Select`. Mantine's `Select` is a custom combobox, and the native control
 * is what gets the platform's keyboard handling, its full-screen picker on a phone and its
 * screen-reader behaviour -- none of which a hand-rolled listbox gets for free, and the phone
 * picker is the one that matters here. `NativeSelect` is a real `<select>` with Mantine's
 * chrome on it, which is exactly the trade this app wants.
 *
 * The label is `aria-label` rather than a visually hidden `<label>`: in a 60px header there is
 * no room for a visible one, and `getByLabelText('Inventory')`, `getByRole('combobox', { name:
 * 'Inventory' })` and a screen reader all resolve it identically.
 */
export function InventorySwitcher({ current }: { current?: string }) {
  const navigate = useNavigate()
  const list = useInventories()
  if (!list.isSuccess || list.data.length === 0) return null
  return (
    <NativeSelect
      id="invSwitch"
      aria-label="Inventory"
      size="md"
      value={current ?? ''}
      onChange={(e) => {
        const id = e.target.value
        if (id !== '') void navigate({ to: '/inv/$inv', params: { inv: id } })
      }}
    >
      {/* Short: at 390px the header leaves this select about 170px, and "Choose an inventory…"
          was cut to "Choose an invento". */}
      {current === undefined ? <option value="">Inventories…</option> : null}
      {list.data.map((i) => (
        <option key={i.id} value={i.id}>
          {i.name}
        </option>
      ))}
    </NativeSelect>
  )
}
