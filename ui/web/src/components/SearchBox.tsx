import { TextInput } from '@mantine/core'

export function SearchBox({
  value,
  onChange,
  label = 'Search this inventory',
}: {
  value: string
  onChange: (v: string) => void
  label?: string
}) {
  return (
    <TextInput
      id="itemSearch"
      label={label}
      type="search"
      value={value}
      onChange={(e) => onChange(e.target.value)}
      placeholder="name or description"
      style={{ flex: '1 1 16rem', minWidth: 0 }}
    />
  )
}
