import { TextInput } from '@mantine/core'

/**
 * The item search field.
 *
 * Label and placeholder are the app's (web parity checklist rows H6, B3): `HomeScreen.kt:423`
 * puts what the box reads INTO the placeholder — "Search names and descriptions" — rather than
 * leaving it as "name or description" under a label that repeats the screen's own name, and
 * `BrowseScreen.kt:310` scopes it to the level you are standing in.
 */
export function SearchBox({
  value,
  onChange,
  label = 'Search',
  placeholder = 'Search names and descriptions',
}: {
  value: string
  onChange: (v: string) => void
  label?: string
  placeholder?: string
}) {
  return (
    <TextInput
      id="itemSearch"
      label={label}
      type="search"
      value={value}
      onChange={(e) => onChange(e.target.value)}
      placeholder={placeholder}
      style={{ flex: '1 1 16rem', minWidth: 0 }}
    />
  )
}
