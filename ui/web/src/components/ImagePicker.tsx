import { useRef, useState } from 'react'

import type { ImageInfo, ImageWrite } from '@/api/types'
import { toImageWrite } from '@/lib/imageWrite'

import { Photo } from './Photo'

export function ImagePicker({
  current,
  value,
  onPicked,
  onRemoved,
  disabled = false,
}: {
  /** The photo the server has stored, if any. */
  current: ImageInfo | null
  /**
   * The form's `image`, which is the whole truth about what the next save will do: `undefined`
   * leaves the stored photo alone, `null` removes it, an `ImageWrite` replaces it.
   */
  value: ImageWrite | null | undefined
  onPicked: (w: ImageWrite) => void
  onRemoved: () => void
  disabled?: boolean
}) {
  const input = useRef<HTMLInputElement>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  /** The data URL the request body was built from — never an object URL. */
  const [preview, setPreview] = useState<string | null>(null)

  const pick = async (file: File) => {
    setBusy(true)
    setError(null)
    try {
      const w = await toImageWrite(file)
      setPreview(`data:image/jpeg;base64,${w.base64}`)
      onPicked(w)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'That photo could not be used.')
      setPreview(null)
    } finally {
      setBusy(false)
      // Clear the input, or picking the same file twice fires no change event.
      if (input.current !== null) input.current.value = ''
    }
  }

  /**
   * Derived from the form, never held here. A `useState` flag set by Remove is a SECOND copy of
   * what `value` already says, and the two come apart the moment anything re-seeds the form --
   * a concurrent edit makes React Query hand back a new body, `formOf` puts `image` back to
   * `undefined`, and a flag of our own would still read "removed". The picker would then show
   * "Add a photo" with no Remove button while the form removes nothing and Save sends no `image`
   * key at all: the photo survives a removal the user watched succeed, silently, in the
   * direction that loses what they asked for. Derived, the screen cannot say anything the next
   * save will not do.
   */
  const removed = value === null
  const showing = removed ? null : current

  return (
    <fieldset>
      <legend>Photo</legend>

      {preview === null ? (
        <Photo image={showing} alt="" size="full" />
      ) : (
        <img className="hero" src={preview} alt="" decoding="async" />
      )}

      <label htmlFor="photoFile">{showing === null ? 'Add a photo' : 'Replace the photo'}</label>
      <input
        id="photoFile"
        ref={input}
        type="file"
        // `image/*` last, so a browser that honours the specific types offers those first while
        // one that does not still opens the picker. `capture` makes a phone open the camera.
        accept="image/jpeg,image/png,image/*"
        capture="environment"
        disabled={disabled || busy}
        onChange={(e) => {
          const file = e.target.files?.[0]
          if (file !== undefined) void pick(file)
        }}
      />
      {busy ? <p role="status">Resizing the photo…</p> : null}
      {error === null ? null : (
        <p className="fieldError" role="alert">
          {error}
        </p>
      )}

      {showing === null && preview === null ? null : (
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => {
            setPreview(null)
            setError(null)
            // The one other place in the UI that sends a null: `image: null` removes the photo.
            // This is also what makes `removed` above true -- there is nothing else to set.
            onRemoved()
          }}
        >
          Remove the photo
        </button>
      )}
      <p className="hint">
        Photos are resized in your browser to 2048 px and saved as JPEG. Nothing is uploaded until
        you press Save.
      </p>
    </fieldset>
  )
}
