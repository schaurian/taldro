# Task 7: Photos — browser downscale, upload, and plain `<img>` display

**Operation 17:** `get_image` (plus the `image` field on `create_item` and `update_item`).

*"I wanna create pictures and safe it."* This is that task. A 12 MP phone photo would be a 413 on
pixels and an iPhone HEIC a 415, so the browser does the resizing and the cluster decodes nothing.
And because the proxy injects the bearer, displaying an authenticated photo is one line of JSX with
no blob, no object URL and nothing to leak.

**Files:**
- Create: `ui/web/src/lib/downscale.ts`, `downscale.worker.ts`, `base64.ts`, `imageWrite.ts`
- Create: `ui/web/src/components/ImagePicker.tsx`, `Photo.tsx` (global classes in `src/styles/reset.css`, as tasks 1-2 established — there are no `.module.css` files in this repo, and step 6 below appends the rules there)
- Create: `ui/web/src/lib/downscale.test.ts`, `base64.test.ts`, `imageWrite.test.ts`, `src/components/Photo.test.tsx`
- Modify: `ui/web/src/components/ItemCard.tsx` (the reserved box becomes a `Photo`), `src/routes/items/DetailPage.tsx` and `NewPage.tsx` (the picker), `test/fixtures.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (4, 6): `useInventory` (task 4, `@/api/roles`); `ItemForm` (task 6, `@/api/patch`) at the two wiring call sites in step 6; `ImageInfo`, `ImageWrite`, `ItemDto` from `types.ts`. The picker renders its own `.fieldError` rather than `ErrorBanner`, so neither it nor `useToast` is consumed here.
- Produces: `MAX_LONG_SIDE`, `JPEG_QUALITY`, `RETRY_QUALITY`, `Downscaled`, `targetSize`, `downscale`, `downscaleOnMainThread`; `payloadOf`, `blobToBase64`; `MAX_BODY_BYTES`, `ImageTooLargeError`, `ImageUnreadableError`, `toImageWrite`; `ImagePicker`, `Photo`.

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-07-photos -b ui-07-photos origin/main
cd .claude/worktrees/ui-07-photos/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Failing tests**

Create `ui/web/src/lib/downscale.test.ts`. The arithmetic is the part that must be right; the
canvas is the browser's.

```ts
import { describe, expect, it } from 'vitest'

import { MAX_LONG_SIDE, targetSize } from './downscale'

describe('targetSize', () => {
  it('leaves an image that is already small alone', () => {
    expect(targetSize(800, 600)).toEqual({ width: 800, height: 600 })
    expect(targetSize(2048, 1536)).toEqual({ width: 2048, height: 1536 })
  })

  it('clamps the long side to 2048 and preserves the aspect ratio', () => {
    // A 12 MP phone photo, the case that would 413 on pixels undownscaled.
    expect(targetSize(4032, 3024)).toEqual({ width: 2048, height: 1536 })
    expect(targetSize(3024, 4032)).toEqual({ width: 1536, height: 2048 })
  })

  it('handles a square and an extreme panorama', () => {
    expect(targetSize(5000, 5000)).toEqual({ width: 2048, height: 2048 })
    // The API has no per-side limit, only area, so a panorama is fine as long as it fits.
    const pano = targetSize(16000, 1000)
    expect(pano.width).toBe(2048)
    expect(pano.height).toBe(128)
  })

  it('never rounds a side to zero', () => {
    const thin = targetSize(20000, 3)
    expect(thin.height).toBeGreaterThanOrEqual(1)
  })

  it('always lands under the API 8 000 000 pixel cap', () => {
    // The whole point: the 413 on pixels becomes unreachable by construction.
    for (const [w, h] of [
      [4032, 3024], [8000, 6000], [12000, 9000], [5000, 5000], [16000, 1000], [1, 20000],
    ] as [number, number][]) {
      const t = targetSize(w, h)
      expect(t.width * t.height).toBeLessThan(8_000_000)
      expect(Math.max(t.width, t.height)).toBeLessThanOrEqual(MAX_LONG_SIDE)
    }
  })
})
```

Create `ui/web/src/lib/base64.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { payloadOf } from './base64'

describe('payloadOf', () => {
  it('strips the data URL prefix', () => {
    expect(payloadOf('data:image/jpeg;base64,AAECAwQ=')).toBe('AAECAwQ=')
  })

  it('splits on the FIRST comma only', () => {
    // A base64 payload never contains a comma, but a media type parameter can, and splitting
    // on the last comma or joining the rest would corrupt the bytes.
    expect(payloadOf('data:image/jpeg;name=a,b;base64,QUJD')).toBe('QUJD')
  })

  it('refuses a data URL that is not base64-encoded', () => {
    // readAsDataURL always produces base64 for a Blob, but a hand-built URL might not, and a
    // percent-encoded payload sent as base64 is a 400 the user cannot act on.
    expect(() => payloadOf('data:image/jpeg,%FF%D8%FF')).toThrow(/base64/i)
  })

  it('refuses anything that is not a data URL', () => {
    expect(() => payloadOf('blob:http://x/y')).toThrow()
  })
})
```

Create `ui/web/src/lib/imageWrite.test.ts`:

```ts
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { MAX_BODY_BYTES, ImageTooLargeError, ImageUnreadableError, toImageWrite } from './imageWrite'
import * as downscale from './downscale'

function blobOf(bytes: number): Blob {
  return new Blob([new Uint8Array(bytes)], { type: 'image/jpeg' })
}

describe('toImageWrite', () => {
  beforeEach(() => {
    // FileReader in jsdom works on a Blob, so the base64 path is real; only the canvas is not.
    vi.restoreAllMocks()
  })

  it('produces a JPEG ImageWrite from a picked file', async () => {
    vi.spyOn(downscale, 'downscale').mockResolvedValue({
      blob: blobOf(300),
      width: 2048,
      height: 1536,
    })
    const w = await toImageWrite(blobOf(9_000_000))
    expect(w.mime).toBe('image/jpeg')
    expect(typeof w.base64).toBe('string')
    expect(w.base64.length).toBeGreaterThan(0)
    expect(w.base64).not.toContain('data:')
  })

  it('re-encodes once at the lower quality when the first attempt is too big', async () => {
    const spy = vi
      .spyOn(downscale, 'downscale')
      .mockResolvedValueOnce({ blob: blobOf(200), width: 2048, height: 2048 })
      .mockResolvedValueOnce({ blob: blobOf(40), width: 2048, height: 2048 })
    const w = await toImageWrite(blobOf(1000), 120)
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1]?.[1]).toBe(downscale.RETRY_QUALITY)
    expect(w.base64.length).toBeLessThanOrEqual(120)
  })

  it('refuses with a readable error rather than sending a body the API will cut off', async () => {
    // The API's close_on_unread_body turns a rejected oversized body into an opaque TypeError
    // in fetch. Refusing here is strictly better than finding out that way.
    vi.spyOn(downscale, 'downscale').mockResolvedValue({
      blob: blobOf(10_000),
      width: 2048,
      height: 2048,
    })
    await expect(toImageWrite(blobOf(1000), 100)).rejects.toBeInstanceOf(ImageTooLargeError)
  })

  it('reports a decode failure as unreadable, naming what to do about it', async () => {
    // The HEIC-from-Safari case. There is no recovery from the page, so the message has to
    // name the camera setting that fixes it.
    vi.spyOn(downscale, 'downscale').mockRejectedValue(new Error('The source image cannot be decoded.'))
    await expect(toImageWrite(blobOf(1000))).rejects.toBeInstanceOf(ImageUnreadableError)
    await expect(toImageWrite(blobOf(1000))).rejects.toThrow(/Most Compatible/i)
  })

  it('caps the body at the API limit by default', async () => {
    // Integer arithmetic, as in `ui/server/src/config.rs`: 10485760 * 4 / 3 truncates to
    // 13981013 in Rust. In JavaScript the same expression is 14046549.333…, so the literal is
    // what this asserts against.
    expect(MAX_BODY_BYTES).toBe(14_046_549)
  })
})
```

Create `ui/web/src/components/Photo.test.tsx`:

```tsx
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import type { ImageInfo } from '@/api/types'

import { Photo } from './Photo'

const image: ImageInfo = {
  // The shape `api/src/items/model.rs` emits: `?v=<unix nanos>` first, `&size=thumb` appended.
  url: '/api/v1/inventories/i/items/x/image?v=1767225600000000000',
  thumb_url: '/api/v1/inventories/i/items/x/image?v=1767225600000000000&size=thumb',
  mime: 'image/jpeg',
  size: 41234,
  width: 2048,
  height: 1536,
  updated_at: '2026-01-01T00:00:00Z',
}

describe('Photo', () => {
  it('uses thumb_url verbatim, with no fetch and no object URL', () => {
    // The proxy injects the bearer on every /api/v1/** request, and ImageInfo's URLs are
    // already root-relative, so this is the whole image pipeline.
    render(<Photo image={image} alt="Drill" size="thumb" />)
    const img = screen.getByAltText('Drill')
    expect(img).toHaveAttribute('src', image.thumb_url)
    expect(img).toHaveAttribute('loading', 'lazy')
    expect(img).toHaveAttribute('decoding', 'async')
  })

  it('uses url for the full size and does not lazy-load the hero', () => {
    render(<Photo image={image} alt="Drill" size="full" />)
    const img = screen.getByAltText('Drill')
    expect(img).toHaveAttribute('src', image.url)
    expect(img).not.toHaveAttribute('loading', 'lazy')
  })

  it('reserves the box when there is no image, with no alt text to read out', () => {
    const { container } = render(<Photo image={null} alt="Drill" size="thumb" />)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(container.querySelector('[aria-hidden="true"]')).not.toBeNull()
  })

  it('never concatenates a base URL onto the API path', () => {
    render(<Photo image={image} alt="Drill" size="thumb" />)
    expect(screen.getByAltText('Drill').getAttribute('src')).toBe(image.thumb_url)
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -10
```

Expected: unresolved imports for the four `lib` modules and `./Photo` — `Photo.test.tsx` sits beside the component, so that is the specifier that fails.

- [ ] **Step 3: `downscale.ts` and the worker**

```ts
// lib/downscale.ts
/**
 * The browser does the resizing, so the cluster decodes no pixels at all. This satisfies three
 * API constraints at once, by construction rather than by checking:
 *
 *   - output is at most 2048 x 2048 = 4 194 304 px, under the API's 8 000 000 cap, so the
 *     pixel 413 is unreachable;
 *   - output is always a JPEG this code produced, so the WebP/HEIC 415 is unreachable;
 *   - output is typically 200-600 KB, far under the body limit.
 */

export const MAX_LONG_SIDE = 2048
export const JPEG_QUALITY = 0.85
export const RETRY_QUALITY = 0.7

export interface Downscaled {
  blob: Blob
  width: number
  height: number
}

/** Pure, and exported for the unit test: the arithmetic is the part that can be wrong. */
export function targetSize(
  w: number,
  h: number,
  maxLongSide: number = MAX_LONG_SIDE,
): { width: number; height: number } {
  const long = Math.max(w, h)
  if (long <= maxLongSide) return { width: w, height: h }
  const scale = maxLongSide / long
  return {
    // A very wide panorama's short side rounds to 0 without the floor, and a canvas of height
    // 0 throws.
    width: Math.max(1, Math.round(w * scale)),
    height: Math.max(1, Math.round(h * scale)),
  }
}

let worker: Worker | null = null

function getWorker(): Worker | null {
  // OffscreenCanvas is missing on older Safari; the main-thread path below is the fallback.
  if (typeof OffscreenCanvas === 'undefined' || typeof Worker === 'undefined') return null
  worker ??= new Worker(new URL('./downscale.worker.ts', import.meta.url), { type: 'module' })
  return worker
}

export async function downscale(
  file: Blob,
  quality: number = JPEG_QUALITY,
  maxLongSide: number = MAX_LONG_SIDE,
): Promise<Downscaled> {
  const w = getWorker()
  if (w !== null) {
    return new Promise<Downscaled>((resolve, reject) => {
      const id = crypto.randomUUID()
      const onMessage = (e: MessageEvent) => {
        const data = e.data as { id: string; ok: boolean; result?: Downscaled; error?: string }
        if (data.id !== id) return
        w.removeEventListener('message', onMessage)
        if (data.ok && data.result !== undefined) resolve(data.result)
        else reject(new Error(data.error ?? 'The source image cannot be decoded.'))
      }
      w.addEventListener('message', onMessage)
      w.postMessage({ id, file, quality, maxLongSide })
    })
  }
  return downscaleOnMainThread(file, quality, maxLongSide)
}

/** The fallback. Same parameters, same output; a <canvas> instead of an OffscreenCanvas. */
export async function downscaleOnMainThread(
  file: Blob,
  quality: number,
  maxLongSide: number,
): Promise<Downscaled> {
  let bitmap: ImageBitmap
  try {
    // The browser applies EXIF orientation here, which is why nothing rotates pixels by hand.
    bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  } catch {
    throw new Error('The source image cannot be decoded.')
  }
  const { width, height } = targetSize(bitmap.width, bitmap.height, maxLongSide)
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('The source image cannot be decoded.')
  ctx.drawImage(bitmap, 0, 0, width, height)
  bitmap.close()
  const blob = await new Promise<Blob | null>((resolve) =>
    canvas.toBlob(resolve, 'image/jpeg', quality),
  )
  if (blob === null) throw new Error('The source image cannot be decoded.')
  return { blob, width, height }
}
```

```ts
// lib/downscale.worker.ts
/// <reference lib="webworker" />
import { targetSize } from './downscale'

interface Request {
  id: string
  file: Blob
  quality: number
  maxLongSide: number
}

self.addEventListener('message', (e: MessageEvent<Request>) => {
  const { id, file, quality, maxLongSide } = e.data
  void run(file, quality, maxLongSide).then(
    (result) => {
      // The Blob is structured-cloneable; there is nothing to transfer and nothing to revoke.
      self.postMessage({ id, ok: true, result })
    },
    (error: unknown) => {
      self.postMessage({
        id,
        ok: false,
        error: error instanceof Error ? error.message : 'The source image cannot be decoded.',
      })
    },
  )
})

async function run(file: Blob, quality: number, maxLongSide: number) {
  const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  const { width, height } = targetSize(bitmap.width, bitmap.height, maxLongSide)
  const canvas = new OffscreenCanvas(width, height)
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('The source image cannot be decoded.')
  ctx.drawImage(bitmap, 0, 0, width, height)
  bitmap.close()
  const blob = await canvas.convertToBlob({ type: 'image/jpeg', quality })
  return { blob, width, height }
}
```

- [ ] **Step 4: `base64.ts` and `imageWrite.ts`**

```ts
// lib/base64.ts
/**
 * `FileReader.readAsDataURL`, never `btoa` over a `Uint8Array`. `btoa` on a binary string is
 * O(n) string concatenation over megabytes and throws above U+00FF when the buffer is
 * mishandled; `FileReader` is the browser's own decoder and gives a string whose payload is
 * exactly the standard base64 the API's `ImageWrite.base64` wants.
 */

/** Splits a data URL on its FIRST comma. Exported for the unit test. */
export function payloadOf(dataUrl: string): string {
  if (!dataUrl.startsWith('data:')) throw new Error('not a data URL')
  const comma = dataUrl.indexOf(',')
  if (comma < 0) throw new Error('not a data URL')
  const meta = dataUrl.slice(5, comma)
  if (!meta.split(';').includes('base64')) throw new Error('the data URL is not base64-encoded')
  return dataUrl.slice(comma + 1)
}

export function blobToBase64(blob: Blob): Promise<string> {
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(new Error('The file could not be read.'))
    reader.onload = () => {
      try {
        resolve(payloadOf(String(reader.result)))
      } catch (e) {
        reject(e instanceof Error ? e : new Error('The file could not be read.'))
      }
    }
    reader.readAsDataURL(blob)
  })
}
```

```ts
// lib/imageWrite.ts
import type { ImageWrite } from '@/api/types'

import { blobToBase64 } from './base64'
import { JPEG_QUALITY, RETRY_QUALITY, downscale } from './downscale'

/** `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536`, the API's own limit on the two image routes. */
export const MAX_BODY_BYTES = 14_046_549

export class ImageTooLargeError extends Error {
  constructor() {
    super(
      'That photo is still too large after resizing. Try a photo with less detail, or crop it first.',
    )
    this.name = 'ImageTooLargeError'
  }
}

export class ImageUnreadableError extends Error {
  constructor() {
    super(
      'This browser could not read that image. On an iPhone, set Camera → Formats → Most Compatible, or choose a JPEG.',
    )
    this.name = 'ImageUnreadableError'
  }
}

/**
 * File → `ImageWrite`. One retry at the lower quality, then a readable refusal — deliberately
 * not a third attempt: two encodes already cost a second on a phone, and anything that survives
 * both is not a photograph the resizer can help with.
 *
 * Refusing beats sending: the API closes a connection whose oversized body it will not read
 * (`close_on_unread_body`), which arrives in `fetch` as an opaque `TypeError` with nothing to
 * show the user.
 */
export async function toImageWrite(
  file: Blob,
  maxBodyBytes: number = MAX_BODY_BYTES,
): Promise<ImageWrite> {
  for (const quality of [JPEG_QUALITY, RETRY_QUALITY]) {
    let base64: string
    try {
      const { blob } = await downscale(file, quality)
      base64 = await blobToBase64(blob)
    } catch {
      throw new ImageUnreadableError()
    }
    if (base64.length <= maxBodyBytes) {
      // `mime` is advisory and never stored (API spec section 9); the bytes decide the format,
      // and these bytes are a JPEG this code produced.
      return { base64, mime: 'image/jpeg' }
    }
  }
  throw new ImageTooLargeError()
}
```

- [ ] **Step 5: `Photo` and `ImagePicker`**

```tsx
// components/Photo.tsx
import type { ImageInfo } from '@/api/types'

/**
 * The entire image-display pipeline.
 *
 * `ImageInfo.url` and `thumb_url` are already root-relative `/api/v1/...` paths, and the UI
 * container injects `Authorization` on every `/api/v1/**` request — so an authenticated photo is
 * a plain `<img src>`. No fetch, no Blob, no `URL.createObjectURL`, no revoke, no refcount, no
 * LRU, no `useEffect` cleanup and nothing to leak under `StrictMode`. The browser's own HTTP
 * cache handles it, the API's `ETag` plus `Cache-Control: private, max-age=31536000, immutable`
 * makes a revisit a 304, and the `?v=` buster on the URL makes a replaced photo a new URL.
 */
export function Photo({
  image,
  alt,
  size,
}: {
  image: ImageInfo | null
  alt: string
  size: 'thumb' | 'full'
}) {
  if (image === null) {
    // The box is reserved either way, so the grid does not shift as photos arrive. It carries
    // no alt text: an absent photo is not information a screen reader needs read out.
    return <div className={size === 'thumb' ? 'thumb' : 'hero'} aria-hidden="true" />
  }
  if (size === 'thumb') {
    return (
      <img
        className="thumb"
        src={image.thumb_url}
        alt={alt}
        loading="lazy"
        decoding="async"
        width={256}
        height={256}
      />
    )
  }
  return (
    <img
      className="hero"
      src={image.url}
      alt={alt}
      decoding="async"
      width={image.width}
      height={image.height}
    />
  )
}
```

```tsx
// components/ImagePicker.tsx
import { useRef, useState } from 'react'

import type { ImageInfo, ImageWrite } from '@/api/types'
import { toImageWrite } from '@/lib/imageWrite'

import { Photo } from './Photo'

export function ImagePicker({
  current,
  onPicked,
  onRemoved,
  disabled = false,
}: {
  current: ImageInfo | null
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

  return (
    <fieldset>
      <legend>Photo</legend>

      {preview === null ? (
        <Photo image={current} alt="" size="full" />
      ) : (
        <img className="hero" src={preview} alt="" decoding="async" />
      )}

      <label htmlFor="photoFile">{current === null ? 'Add a photo' : 'Replace the photo'}</label>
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

      {current === null && preview === null ? null : (
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => {
            setPreview(null)
            setError(null)
            // The one other place in the UI that sends a null: `image: null` removes the photo.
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
```

- [ ] **Step 6: Wire it into the three screens**

In `ItemCard.tsx`, replace the reserved box:

```tsx
import { Photo } from './Photo'
// …
      <Photo image={item.image ?? null} alt={item.name} size="thumb" />
```

In `DetailPage.tsx`, add the picker inside the `caps.write` branch of the form, above `TagInput`:

```tsx
            <ImagePicker
              current={item.image ?? null}
              onPicked={(w) => setForm({ ...form, image: w })}
              onRemoved={() => setForm({ ...form, image: null })}
              disabled={update.isPending}
            />
```

and, for a viewer, render the photo read-only above `ReadOnlyFacts`. The viewer branch is the
else arm of a ternary holding one element, so it has to be wrapped — replace the arm whole:

```tsx
        ) : (
          <>
            <Photo image={item.image ?? null} alt={item.name} size="full" />
            <ReadOnlyFacts tags={item.tags} properties={item.properties} />
          </>
        )}
```

In `NewPage.tsx`, add the same picker above `TagInput`:

```tsx
        <ImagePicker
          current={null}
          onPicked={(w) => setForm({ ...form, image: w })}
          onRemoved={() => setForm({ ...form, image: undefined })}
          disabled={create.isPending}
        />
```

Note the asymmetry, and it is deliberate: on **create**, removing a not-yet-chosen photo is
`undefined` (absent), because `buildCreateItem` has nothing to remove. On **edit**, it is `null`,
because that is the value that removes a stored photo. `buildUpdateItem` and `buildCreateItem`
already encode the difference; this is the one call site that has to pick the right one.

Add to `ui/web/src/styles/reset.css`, under a `/* --- task 07 --- */` header, then run
`npm run format`: `npm run lint` is `eslint . && prettier --check .`, CSS is not in
`.prettierignore`, and the block below is denser than Prettier's one-declaration-per-line style.

```css
.hero { max-width: 100%; height: auto; aspect-ratio: 4 / 3; object-fit: contain;
        background: color-mix(in srgb, var(--line) 40%, transparent); border-radius: var(--radius) }
img.thumb { object-fit: cover; height: auto }
```

`height: auto` on the thumb is not decoration: `Photo` writes `width={256} height={256}`, which
are presentational hints, and task 5's `.thumb` caps the width but sets no height — in a
`minmax(140px, 1fr)` grid at phone width the image would render 256px tall and narrower, i.e.
distorted. No `.detailLayout` rule: nothing composes that class, here or in task 6.

- [ ] **Step 7: Green, lint, and the grep that matters**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../..
grep -rn 'createObjectURL' ui/web/src || echo "no object URLs: good"
grep -rn 'btoa(' ui/web/src || echo "no btoa: good"
```

Expected: both greps print the "good" line. Both are narrowed on purpose: a bare `blob:` matches
this task's own `blob: Blob` field in `Downscaled`, and a bare `btoa` matches the doc comment in
`lib/base64.ts` that explains why it is not used — neither would ever echo. The scheme itself is
held by the CSP (`img-src 'self' data:`, no `blob:`), and `createObjectURL` by the ESLint rule
task 2 added; this is the belt to those braces, and it is in the gate because the whole photo
design rests on it.

```bash
git add ui && git commit -m "feat(ui): browser downscale, photo upload and plain img display"
```

- [ ] **Step 8: Gate — a real 12 MP photo on staging**

This one needs a phone. The point is that the file which would 413 undownscaled goes through.

On a phone browser at `https://staging.ui.taldro.com`:

1. Create an item, tap **Add a photo**, take a picture with the rear camera (the `capture`
   attribute should open it directly).
2. "Resizing the photo…" appears, then a preview. Press **Create item**.
3. Devtools (or the desktop, via the same account) → the item shows the photo.

On the desktop, with devtools → Network open:

4. Open the item. The request for `.../image?size=thumb&v=…` is a **200** the first time, carries
   `etag` and `Cache-Control: private, max-age=31536000, immutable`, and carries **no**
   `Authorization` header from the browser — the proxy adds it.
5. Navigate away and back. The same request is served from the memory or disk cache, or is a
   **304**. Neither is a second download.
6. In the Network panel, filter on `blob:` — **nothing**. Filter the initiator column for
   `createObjectURL` — nothing. Every image is a document-level `<img>` request.
7. Check the upload: the `POST`/`PATCH` payload's `image.base64` is a few hundred kilobytes, not
   several megabytes, and `image.mime` is `image/jpeg` even though the source may have been HEIC.
8. Confirm the raw photo would have failed, so the downscale is doing real work:
   ```bash
   API=https://staging.api.taldro.com/api/v1
   TOKEN=…; INV=…
   python3 - <<'PY' > /tmp/huge.json
   import base64, json
   # A valid 3000x3000 PNG is 9 000 000 pixels, over the API's 8 000 000 cap.
   from struct import pack
   import zlib
   def chunk(t, d):
       c = t + d
       return pack('>I', len(d)) + c + pack('>I', zlib.crc32(c))
   raw = b'\x00' + b'\xff' * (3000 * 3)
   idat = zlib.compress(raw * 3000, 1)
   png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', pack('>IIBBBBB', 3000, 3000, 8, 2, 0, 0, 0)) \
       + chunk(b'IDAT', idat) + chunk(b'IEND', b'')
   print(json.dumps({"name": "oversize probe", "image": {"base64": base64.b64encode(png).decode(), "mime": "image/png"}}))
   PY
   curl -sS -X POST "$API/inventories/$INV/items" -H "authorization: Bearer $TOKEN" \
     -H 'content-type: application/json' -d @/tmp/huge.json | python3 -m json.tool
   ```
   Expected: `413` with `"code": "payload_too_large"`. That is the failure the browser resizer
   makes unreachable.
9. Replace the photo on the item, then **Remove the photo** and Save. The PATCH payload is
   `{"image":null}` — the second and last legitimate null in this UI.
10. Reload: the photo is gone and the reserved box is there instead, with no layout shift.

Then the HEIC observation, which task 12 repeats on more devices: on an iPhone with
Camera → Formats → **High Efficiency**, pick an existing HEIC from the library. Because the input
carries `capture="environment"` — which is what makes step 8 item 1 open the camera directly —
iOS Safari does not offer the library at all, so remove that attribute from the `#photoFile` node
in Safari's Web Inspector before tapping the label, or run this observation against a local dev
build with `capture` removed, and record which route was used. Record what
happened — it either transcoded and worked, or it raised the "could not read that image" message
naming Most Compatible. Either outcome is a valid result for this task; what is not valid is not
having tried.

Paste steps 1–10 plus the HEIC observation into the PR.

## Plan defects found

1. **`downscale.worker.ts` imports `targetSize` from `downscale.ts`, which imports the worker.**
   That is a cycle Vite resolves (the worker is a separate entry, and `new URL(..., import.meta.url)`
   is not a static import) — but it is fragile. If the build complains, move `targetSize` into its
   own `lib/targetSize.ts` that both import; the test imports it from `downscale.ts` either way
   because that re-exports it.
2. **Removing a photo is `null` on edit and `undefined` on create.** `buildCreateItem` has nothing
   to remove, so `null` there would be a key the API reads as "no image" — harmless but wrong, and
   `undefined` says what is meant. The two call sites in step 6 differ for exactly this reason;
   getting them the same way round is the kind of mistake that produces a 422 nobody can explain.
3. **The file input must be cleared after every pick.** Picking the same file twice fires no
   `change` event otherwise, so a user who resized the wrong photo and re-picked the right one
   sees nothing happen. `input.current.value = ''` in the `finally` block.
4. **`accept` lists the specific types before `image/*`.** A browser that honours the list offers
   JPEG and PNG first; one that does not still opens a full picker. Listing only `image/jpeg,image/png`
   would hide every HEIC from an iPhone's picker entirely, which turns a recoverable failure into
   an unexplained empty file list.
5. **The preview is a `data:` URL, not an object URL.** It costs a little memory and buys the
   invariant that `createObjectURL` appears nowhere — which the CSP (`img-src 'self' data:`, no
   `blob:`) and the ESLint rule both enforce. The data URL already exists: it is what the request
   body was built from.
