import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import type { ImageInfo, ImageWrite } from '@/api/types'
import * as downscale from '@/lib/downscale'

import { imageInfo } from '../../test/fixtures'
import { render } from '../../test/render'

import { ImagePicker } from './ImagePicker'

/** A file the picker can hand to `toImageWrite`; the canvas behind it is always mocked. */
function pickable(): File {
  return new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' })
}

/** `downscale` is the only thing jsdom cannot do; everything below it is the real path. */
function decodesTo(bytes: number[]) {
  return vi.spyOn(downscale, 'downscale').mockResolvedValue({
    blob: new Blob([new Uint8Array(bytes)], { type: 'image/jpeg' }),
    width: 2048,
    height: 1536,
  })
}

/**
 * The picker is controlled: whether a removal is pending is `value`, and the FORM owns that. A
 * test that renders the picker with a frozen `value` is not testing the component the app
 * mounts, so this stands in for `ItemForm` -- it holds `image` the same three ways the form does
 * and can be re-seeded the way a concurrent edit re-seeds it.
 */
function Form({
  current,
  onImage = () => undefined,
}: {
  current: ImageInfo | null
  onImage?: (v: ImageWrite | null | undefined) => void
}) {
  const [image, setImage] = useState<ImageWrite | null | undefined>(undefined)
  const set = (v: ImageWrite | null | undefined) => {
    setImage(v)
    onImage(v)
  }
  return (
    <>
      <ImagePicker
        alt="Cordless drill"
        current={current}
        value={image}
        onPicked={(w) => {
          set(w)
        }}
        onRemoved={() => {
          set(null)
        }}
      />
      {/* What a re-seed does: `formOf` puts `image` back to `undefined` for every field. */}
      <button
        type="button"
        onClick={() => {
          set(undefined)
        }}
      >
        re-seed the form
      </button>
    </>
  )
}

describe('ImagePicker', () => {
  it('previews the picked photo as the data URL the body was built from', async () => {
    // The invariant the whole photo design rests on: the preview is `data:`, never `blob:`,
    // so `URL.createObjectURL` is absent from the app and the CSP can forbid the scheme.
    decodesTo([1, 2, 3])
    const picked: (ImageWrite | null | undefined)[] = []
    const { container } = render(<Form current={null} onImage={(v) => picked.push(v)} />)

    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())

    // `waitFor` from `@testing-library/react`, not vitest's: `onPicked` fires in the same tick
    // as `setPreview`, so a bare vitest wait on the callback wins the race against React's
    // render and finds no <img> at all. This one is act-aware and retries.
    await waitFor(() =>
      expect(container.querySelector('img.hero')).toHaveAttribute(
        'src',
        'data:image/jpeg;base64,AQID',
      ),
    )
    expect(picked).toEqual([{ base64: 'AQID', mime: 'image/jpeg' }])
  })

  it('names the photo after the item, stored or freshly picked', async () => {
    // An empty `alt` hid the one picture of a thing from a screen reader (a11y audit,
    // 2026-10-02). Mutation: `alt=""` on either branch -> the matching query finds no image.
    decodesTo([1, 2, 3])
    render(<Form current={imageInfo()} />)
    expect(screen.getByRole('img', { name: 'Cordless drill' })).toHaveAttribute(
      'src',
      imageInfo().url,
    )

    await userEvent.upload(screen.getByLabelText(/replace the photo/i), pickable())
    await waitFor(() =>
      expect(screen.getByRole('img', { name: 'Cordless drill' })).toHaveAttribute(
        'src',
        'data:image/jpeg;base64,AQID',
      ),
    )
  })

  it('names the camera setting that fixes an image the browser cannot read', async () => {
    // The HEIC-from-Safari case. Nothing on the page can recover from it, so the message has
    // to name the one thing the person holding the phone can actually do.
    vi.spyOn(downscale, 'downscale').mockRejectedValue(
      new Error('The source image cannot be decoded.'),
    )
    const picked: (ImageWrite | null | undefined)[] = []
    render(<Form current={null} onImage={(v) => picked.push(v)} />)

    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())

    expect(await screen.findByRole('alert')).toHaveTextContent(/most compatible/i)
    expect(picked).toEqual([])
  })

  it('stops showing the stored photo the moment Remove is pressed', async () => {
    // Nothing is sent until Save, so the picker is the only feedback that Remove registered.
    const changes: (ImageWrite | null | undefined)[] = []
    const { container } = render(<Form current={imageInfo()} onImage={(v) => changes.push(v)} />)
    expect(container.querySelector('img.hero')).toHaveAttribute('src', imageInfo().url)

    await userEvent.click(screen.getByRole('button', { name: /remove the photo/i }))

    expect(changes).toEqual([null])
    expect(container.querySelector('img.hero')).toBeNull()
    expect(screen.getByLabelText(/add a photo/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /remove the photo/i })).not.toBeInTheDocument()
  })

  it('puts the photo back when a re-seed takes the pending removal away', async () => {
    // The picker must never claim a removal the form is not carrying. `removed` is derived from
    // `value`, so a re-seed -- a concurrent edit hands React Query a new body and `formOf` puts
    // `image` back to `undefined` -- takes the removal off the screen at the same instant it
    // takes it out of the form.
    //
    // Held as the picker's own `useState` instead, the flag survives the re-seed: the screen
    // goes on saying "Add a photo" with no Remove button while the form removes nothing and
    // Save sends no `image` key at all. The photo then survives a removal the user watched
    // succeed, with nothing on screen to say so and no control left to try again.
    const { container } = render(<Form current={imageInfo()} />)
    await userEvent.click(screen.getByRole('button', { name: /remove the photo/i }))
    expect(container.querySelector('img.hero')).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: /re-seed the form/i }))

    expect(container.querySelector('img.hero')).toHaveAttribute('src', imageInfo().url)
    expect(screen.getByLabelText(/replace the photo/i)).toBeInTheDocument()
    // And the way back is on screen: pressing Remove again is a removal the next save carries.
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeInTheDocument()
  })

  it('disables both controls while the form around it is saving', () => {
    render(
      <ImagePicker
        alt="Cordless drill"
        current={imageInfo()}
        value={undefined}
        onPicked={() => undefined}
        onRemoved={() => undefined}
        disabled
      />,
    )
    expect(screen.getByLabelText(/replace the photo/i)).toBeDisabled()
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeDisabled()
  })
})
