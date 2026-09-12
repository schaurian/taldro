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
    <>
      <label htmlFor="itemSearch">{label}</label>
      <input
        id="itemSearch"
        type="search"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder="name or description"
      />
    </>
  )
}
