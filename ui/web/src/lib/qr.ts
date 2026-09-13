/**
 * QR decoding, two ways. `BarcodeDetector` is native in Chrome, Edge and the Android WebView and
 * costs nothing — the platform decodes the `<video>` element itself. Firefox and Safari have no
 * such thing, so `jsqr` is imported lazily: only on the browsers that need it, and only when the
 * camera is actually started, so the common case downloads no decoder at all.
 *
 * **Not `zxing-wasm`, and this is not a preference.** This app is served with
 * `script-src 'self'` (`ui/server/src/headers.rs`), and a browser refuses to compile ANY
 * WebAssembly under that without `'wasm-unsafe-eval'` -- asked of Chrome 152 against the
 * headers this app actually serves, `new WebAssembly.Module(...)` is a `CompileError` naming
 * that directive. A wasm decoder therefore cannot start on
 * Firefox or on any iPhone — precisely the browsers this branch exists for — and it fails there
 * as a decoder that rejects on every frame rather than as anything legible. `jsqr` is a plain
 * function over the pixels the canvas already holds: no WebAssembly, no second origin to fetch a
 * module from, nothing for a CSP to refuse. Swapping it back means widening the CSP first.
 */

/**
 * `dontInvert` rather than jsQR's default `attemptBoth`: a printed label is dark on light, and
 * the second pass doubles the per-frame cost of the branch that is already the slow one. The
 * frame loop is `requestAnimationFrame`-driven, so that cost is paid on every frame a phone can
 * render.
 */
const JSQR_OPTIONS = { inversionAttempts: 'dontInvert' } as const

export interface QrReader {
  /** One decode attempt against the current video frame. `null` means "no code in view". */
  read(video: HTMLVideoElement): Promise<string | null>
  stop(): void
}

interface DetectorLike {
  detect(source: CanvasImageSource): Promise<{ rawValue: string }[]>
}

export function hasNativeDetector(): boolean {
  return typeof (globalThis as { BarcodeDetector?: unknown }).BarcodeDetector === 'function'
}

/**
 * Whether the camera has actually produced the frame we are about to decode.
 *
 * `play()` resolving is not that: a phone camera takes tens of milliseconds more to deliver its
 * first frame, and until it does the element reports `HAVE_NOTHING`/`HAVE_METADATA` and a
 * `videoWidth` of 0. Handing that to Chrome's `detect()` REJECTS ("Invalid element or state"),
 * and `QrScanner` reads a run of rejections as a decoder that cannot start in this browser — so
 * without this guard a healthy scanner declares itself dead and releases the camera about three
 * animation frames into the wait. The fallback needs it for a different reason: `getImageData`
 * on a 0×0 canvas throws `IndexSizeError`, which would land in the same place.
 *
 * 2 is `HAVE_CURRENT_DATA`: there is a frame at the current position, which is all a decoder
 * wants.
 */
/**
 * Whether the video has a picture in it yet, as opposed to a track that has been granted.
 *
 * Exported because `QrScanner` asks the same question to tell "the camera is warming up" from
 * "looking for a code": a `read()` that answers `null` means either, and the two look identical
 * on screen -- a black box -- while only one of them ever ends. One definition, so the message
 * and the decode can never disagree about which state they are in.
 */
export function hasFrame(video: HTMLVideoElement): boolean {
  return video.readyState >= 2 && video.videoWidth > 0
}

export async function makeQrReader(): Promise<QrReader> {
  if (hasNativeDetector()) {
    const Ctor = (
      globalThis as unknown as {
        BarcodeDetector: new (o: { formats: string[] }) => DetectorLike
      }
    ).BarcodeDetector
    const detector = new Ctor({ formats: ['qr_code'] })
    return {
      async read(video) {
        if (!hasFrame(video)) return null
        // The detector takes the video element directly — no canvas, no copy per frame.
        const found = await detector.detect(video)
        return found[0]?.rawValue ?? null
      },
      stop() {},
    }
  }

  const { default: jsQR } = await import('jsqr')
  // One canvas for the whole session; allocating one per frame is what makes a software scanner
  // feel slow on a phone.
  const canvas = document.createElement('canvas')
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  return {
    // Not `async`: `jsQR` is synchronous, so there is nothing here to await. The interface stays
    // a promise because the native branch genuinely has one.
    read(video) {
      if (ctx === null || !hasFrame(video)) return Promise.resolve(null)
      canvas.width = video.videoWidth
      canvas.height = video.videoHeight
      ctx.drawImage(video, 0, 0)
      const frame = ctx.getImageData(0, 0, canvas.width, canvas.height)
      const found = jsQR(frame.data, frame.width, frame.height, JSQR_OPTIONS)
      return Promise.resolve(found?.data ?? null)
    },
    stop() {
      canvas.width = 0
      canvas.height = 0
    },
  }
}
