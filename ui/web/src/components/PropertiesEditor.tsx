import { useId, useState } from 'react'

import { FieldError, fieldId } from './FieldErrors'

/**
 * A flat object of string keys to string values (API spec section 9). Rendered as rows rather
 * than as a JSON textarea, because the API reports a failure per key (`properties.<key>`) and a
 * textarea has nowhere to put that message.
 */
export function PropertiesEditor({
  properties,
  onChange,
  errors,
}: {
  properties: Record<string, string>
  onChange: (p: Record<string, string>) => void
  errors: Map<string, string>
}) {
  const [newKey, setNewKey] = useState('')
  const [newValue, setNewValue] = useState('')
  // Row ids are derived, not literal: a property key is 1-64 characters with only control
  // characters rejected, so `serial number` and `size%` are legal and neither is a valid HTML
  // `id`. `fieldId` is the same sanitiser the field errors use; `useId` keeps two mounted
  // editors apart -- which is why the add-a-property ids below carry it too.
  const uid = useId()
  const entries = Object.entries(properties)

  const rename = (from: string, to: string) => {
    // Rebuilt in order so renaming a key does not move the row to the end under the reader's
    // cursor. An empty or duplicate key is refused locally; the API would 422 either.
    const next: Record<string, string> = {}
    for (const [k, v] of entries) next[k === from ? to : k] = v
    if (to.trim() === '' || (to !== from && Object.hasOwn(properties, to))) return
    onChange(next)
  }

  return (
    <fieldset>
      <legend>Properties</legend>
      <ul className="propList">
        {/* Rows are keyed by POSITION, not by the property name. The name is the thing being
            edited: keying by it made the first committed character change the row's React key,
            which unmounts the row and mounts a new one -- the input being typed into is replaced
            mid-keystroke, focus falls to <body>, and a rename could never be longer than one
            character. `rename` rebuilds the object in order, so a position survives a rename;
            the rows a removal shifts up are plain re-renders of controlled inputs. */}
        {entries.map(([k, v], i) => (
          <li key={i}>
            <label className="visuallyHidden" htmlFor={`${uid}-k-${fieldId(k)}`}>
              Property name
            </label>
            <input
              id={`${uid}-k-${fieldId(k)}`}
              type="text"
              maxLength={64}
              value={k}
              onChange={(e) => rename(k, e.target.value)}
            />
            <label className="visuallyHidden" htmlFor={`${uid}-v-${fieldId(k)}`}>
              Value of {k}
            </label>
            <input
              id={`${uid}-v-${fieldId(k)}`}
              type="text"
              maxLength={4096}
              value={v}
              onChange={(e) => onChange({ ...properties, [k]: e.target.value })}
              aria-invalid={errors.has(`properties.${k}`) ? 'true' : undefined}
            />
            <button
              type="button"
              aria-label={`Remove property ${k}`}
              onClick={() => {
                const next = { ...properties }
                delete next[k]
                onChange(next)
              }}
            >
              ×
            </button>
            <FieldError errors={errors} field={`properties.${k}`} />
          </li>
        ))}
      </ul>

      <label htmlFor={`${uid}-newKey`}>New property name</label>
      <input
        id={`${uid}-newKey`}
        type="text"
        maxLength={64}
        value={newKey}
        onChange={(e) => setNewKey(e.target.value)}
      />
      <label htmlFor={`${uid}-newValue`}>New property value</label>
      <input
        id={`${uid}-newValue`}
        type="text"
        maxLength={4096}
        value={newValue}
        onChange={(e) => setNewValue(e.target.value)}
      />
      <button
        type="button"
        disabled={newKey.trim() === '' || Object.hasOwn(properties, newKey.trim())}
        onClick={() => {
          onChange({ ...properties, [newKey.trim()]: newValue })
          setNewKey('')
          setNewValue('')
        }}
      >
        Add property
      </button>
      <FieldError errors={errors} field="properties" />
      <p className="hint">
        At most 100. Names are 1 to 64 characters; values may be empty and up to 4096.
      </p>
    </fieldset>
  )
}
