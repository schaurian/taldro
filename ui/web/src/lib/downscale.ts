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

/**
 * How long a worker may stay silent before the main thread does the job itself.
 *
 * Generous on purpose: resizing a 12 MP photo on a cheap phone is a second or two, and this
 * budget covers two of them plus a cold worker start, so a slow device never pays for the
 * fallback. It exists for the worker that is not slow but wedged -- see `onFallback` below --
 * where the alternative is a promise that never settles at all.
 */
export const WORKER_TIMEOUT_MS = 20_000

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
  try {
    worker ??= new Worker(new URL('./downscale.worker.ts', import.meta.url), { type: 'module' })
  } catch {
    // Having `Worker` is not having MODULE workers: Firefox 105-113 has both globals the test
    // above asks for and throws here. Which resizer ran is not the user's problem, so this is a
    // fallback and not a refusal.
    return null
  }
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
      const done = () => {
        // Without this a worker that answered normally still leaves a timer armed, and it fires
        // later against a perfectly healthy worker and throws it away.
        clearTimeout(timer)
        w.removeEventListener('message', onMessage)
        w.removeEventListener('messageerror', onFallback)
        w.removeEventListener('error', onFallback)
      }
      const onMessage = (e: MessageEvent) => {
        const data = e.data as { id: string; ok: boolean; result?: Downscaled; error?: string }
        if (data.id !== id) return
        done()
        if (data.ok && data.result !== undefined) resolve(data.result)
        else reject(new Error(data.error ?? 'The source image cannot be decoded.'))
      }
      /**
       * The two ways a worker stops answering, both of which leave a `message`-only promise
       * unsettled for ever -- the picker stuck on "Resizing the photo…" with its input disabled
       * and nothing to read, which is worse than any error because the person holding the phone
       * cannot even tell that it failed.
       *
       *   - it fails to LOAD and fires `error`: a purged chunk against a cached index.html, a
       *     CSP that refuses the worker script, a module worker on a browser that has `Worker`
       *     but not `{type:'module'}`;
       *   - it loads, takes the job and goes silent: no event of any kind ever arrives, so only
       *     the clock can notice.
       *
       * A decode failure is NOT either of these; the worker catches those and posts `ok:false`.
       * So this really is "the worker itself is gone", and the main thread -- the same path
       * older Safari takes for every photo -- can do the work instead. It falls back rather
       * than rejecting, because the user asked for a photo, not for a diagnosis.
       */
      const onFallback = () => {
        done()
        // That worker is dead and it is memoised, so every later photo would fail with it.
        if (worker === w) worker = null
        void downscaleOnMainThread(file, quality, maxLongSide).then(resolve, reject)
      }
      w.addEventListener('message', onMessage)
      w.addEventListener('messageerror', onFallback)
      w.addEventListener('error', onFallback)
      // Declared after the handlers that close over it, and read only from `done` -- which
      // nothing can call before an event or this very timer, both of which are later than this
      // line. The alternative is a `let` that is written exactly once, which is not one.
      const timer = setTimeout(onFallback, WORKER_TIMEOUT_MS)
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
