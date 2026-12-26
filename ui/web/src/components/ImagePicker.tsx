import { Button, Fieldset, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'
import { useRef, useState } from 'react'

import type { ImageInfo, ImageWrite } from '@/api/types'
import { toImageWrite } from '@/lib/imageWrite'

import { Photo } from './Photo'
import { StatusIcon } from './StatusIcon'

/** What the create form says about the photo it is about to save. */
const DEFAULT_NOTE = 'Nothing is uploaded until you press Save.'

export function ImagePicker({
  current,
  value,
  onPicked,
  onRemoved,
  disabled = false,
  framed = true,
  note = DEFAULT_NOTE,
  alt,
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
  /**
   * The line under the control. The default says what the create form does with the photo --
   * it is resized here and uploaded on Save. `null` drops it, for a surface where neither half
   * of that sentence is true: the find sends the photograph the moment the action is pressed
   * and saves nothing, and `FIND_HINT` above it has already said so.
   */
  note?: ReactNode
  /**
   * The picker draws its own bordered `Fieldset`, legend and all. `false` drops it and returns
   * the contents bare, for a form that has already put this block inside a panel with a heading
   * of its own -- the new-item form does, and a second border and a second "Photo" inside the
   * first read as a second widget rather than as one section (spec, *New item*).
   */
  framed?: boolean
  /**
   * What the photo shows, for a screen reader: the item's name where there is one. Required,
   * because an empty `alt` on the one picture of a thing hides it from anybody not looking.
   */
  alt: string
}) {
  const input = useRef<HTMLInputElement>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  /** The data URL the request body was built from — never an object URL. */
  const [preview, setPreview] = useState<string | null>(null)
  /**
   * What the FORM holds, as a preview, for a photo this component did not pick: the find
   * surface hands one over to the create form, and a picker that drew "Add a photo" over an
   * image the next Save would upload would be saying the opposite of what is about to happen.
   * Derived, never copied into state, for the reason `removed` below is derived.
   */
  const handed =
    value === null || value === undefined
      ? null
      : `data:${value.mime ?? 'image/jpeg'};base64,${value.base64}`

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
  const shown = preview ?? handed

  const body = (
    <Stack gap="sm" align="flex-start">
      {shown === null ? (
        <Photo image={showing} alt={alt} size="full" />
      ) : (
        <img className="hero" src={shown} alt={alt} decoding="async" />
      )}

      {/* A real `<input type="file">`, driven by the Mantine `Button` that LABELS it.
            `FileInput` was the obvious alternative and is not usable here: it renders a button
            and no input at all, which drops `capture="environment"` -- a phone opens the camera
            straight from this control, and that is most of how photos get in -- and leaves
            `userEvent.upload` nothing to upload to. Left bare, the input paints the browser's
            own "Choose File | No file chosen", which is the one element on this form that gives
            away that the page was not designed. So: the platform's control, clipped rather than
            hidden so it keeps its place in the tab order, with the label as the visible button
            and `:focus-within` on the wrapper drawing the ring the clipped input cannot. */}
      {/* Replace and Remove on one row: stacked, they were two more rows between the photograph
          and the Name field on a phone (web audit 2026-12-25, #6). */}
      <Group gap="sm" wrap="wrap">
        <div className="fileInputWrap">
          <Button
            component="label"
            htmlFor="photoFile"
            variant="default"
            disabled={disabled || busy}
          >
            {showing === null && shown === null ? 'Add a photo' : 'Replace the photo'}
          </Button>
          <input
            id="photoFile"
            className="fileInput"
            ref={input}
            type="file"
            // `image/*` last, so a browser that honours the specific types offers those first
            // while one that does not still opens the picker. `capture` makes a phone open the
            // camera.
            accept="image/jpeg,image/png,image/*"
            capture="environment"
            disabled={disabled || busy}
            onChange={(e) => {
              const file = e.target.files?.[0]
              if (file !== undefined) void pick(file)
            }}
          />
        </div>
        {showing === null && shown === null ? null : (
          <Button
            type="button"
            variant="default"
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
          </Button>
        )}
      </Group>
      {busy ? <Text role="status">Resizing the photo…</Text> : null}
      {error === null ? null : (
        <Text size="sm" c="danger" role="alert">
          <StatusIcon name="circle-alert" />
          {error}
        </Text>
      )}

      {note === null ? null : (
        <Text size="sm" c="dimmed">
          {note}
        </Text>
      )}
    </Stack>
  )

  return framed ? (
    <Fieldset legend="Photo" mt="md">
      {body}
    </Fieldset>
  ) : (
    body
  )
}
