import { Switch } from '@mantine/core'

import { PRINT_SWITCH } from './printCopy'
import { usePrintOnSave } from './printPrefs'
import { usePrinters } from './usePrinters'

/** **Print label** on New item: only when the inventory has a printer (spec *Printing*). */
export function PrintSwitch({ inv, disabled }: { inv: string; disabled?: boolean }) {
  const printers = usePrinters(inv).data?.printers ?? []
  const [on, setOn] = usePrintOnSave()
  if (!(printers.length > 0)) return null
  return (
    <Switch
      label={PRINT_SWITCH}
      checked={on}
      disabled={disabled}
      onChange={(e) => setOn(e.currentTarget.checked)}
      data-testid="new.printLabel"
    />
  )
}
