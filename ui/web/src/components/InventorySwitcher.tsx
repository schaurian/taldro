import { useNavigate } from '@tanstack/react-router'

import { useInventories } from '@/routes/inventories/useInventories'

/**
 * A plain <select>. There is no custom listbox here on purpose: the native control gets the
 * platform's keyboard handling, its mobile picker, and its screen-reader behaviour, none of
 * which a hand-rolled one gets for free.
 */
export function InventorySwitcher({ current }: { current?: string }) {
  const navigate = useNavigate()
  const list = useInventories()
  if (!list.isSuccess || list.data.length === 0) return null
  return (
    <>
      <label className="visuallyHidden" htmlFor="invSwitch">
        Inventory
      </label>
      <select
        id="invSwitch"
        value={current ?? ''}
        onChange={(e) => {
          const id = e.target.value
          if (id !== '') void navigate({ to: '/inv/$inv', params: { inv: id } })
        }}
      >
        {current === undefined ? <option value="">Choose an inventory…</option> : null}
        {list.data.map((i) => (
          <option key={i.id} value={i.id}>
            {i.name}
          </option>
        ))}
      </select>
    </>
  )
}
