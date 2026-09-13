import { Link } from '@tanstack/react-router'
import { useId, useState } from 'react'

import { FieldError, fieldAria } from './FieldErrors'

export function TagInput({
  tags,
  onChange,
  errors,
  conflict,
  onScan,
}: {
  tags: string[]
  onChange: (tags: string[]) => void
  errors: Map<string, string>
  /** A 409 tag_taken, with the holder from `details.item_id`. */
  conflict?: { tag: string; itemId: string; inv: string } | null
  onScan?: () => void
}) {
  const [draft, setDraft] = useState('')
  // Derived, like the properties editor's: two tag inputs on one screen would otherwise share
  // an id, and a duplicate id breaks both `getByLabelText` and the accessible name.
  const uid = useId()

  const add = () => {
    const t = draft.trim()
    // The API trims and stores case-preserved; a duplicate within one item would be a 422, so
    // the editor refuses it locally rather than making the server say so.
    if (t !== '' && !tags.includes(t)) onChange([...tags, t])
    setDraft('')
  }

  return (
    <fieldset>
      <legend>Tags</legend>
      <ul className="tagList">
        {tags.map((t, i) => (
          <li key={t}>
            <code>{t}</code>
            <button
              type="button"
              aria-label={`Remove tag ${t}`}
              onClick={() => onChange(tags.filter((x) => x !== t))}
            >
              ×
            </button>
            {/* The API reports a per-tag validation failure as `tags[i]`. */}
            <FieldError errors={errors} field={`tags[${i}]`} />
          </li>
        ))}
      </ul>

      <label htmlFor={`${uid}-draft`}>Add a tag</label>
      <input
        id={`${uid}-draft`}
        type="text"
        maxLength={128}
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            // Otherwise Enter submits the whole form, saving an item whose tag was never added.
            e.preventDefault()
            add()
          }
        }}
        {...fieldAria(errors, 'tags')}
      />
      <button type="button" onClick={add} disabled={draft.trim() === ''}>
        Add
      </button>
      {onScan === undefined ? null : (
        <button type="button" onClick={onScan}>
          Scan a code
        </button>
      )}
      <FieldError errors={errors} field="tags" />

      {conflict == null ? null : (
        <p className="fieldError" role="alert">
          <code>{conflict.tag}</code> already belongs to{' '}
          <Link to="/inv/$inv/items/$id" params={{ inv: conflict.inv, id: conflict.itemId }}>
            another item
          </Link>
          . A tag can only be on one item per inventory.
        </p>
      )}
      <p className="hint">Up to 100 tags, each 1 to 128 characters.</p>
    </fieldset>
  )
}
