/**
 * A jsdom `<video>` that says whether the camera has produced a frame.
 *
 * jsdom implements neither playback nor decoding, so a `<video>` there reports `readyState`
 * `HAVE_NOTHING` and `videoWidth` 0 for the whole life of the element -- which is exactly what a
 * real camera looks like for the first tens of milliseconds after `play()` resolves. `lib/qr.ts`
 * declines to decode such a frame, because Chrome's `BarcodeDetector.detect()` rejects on one
 * ("Invalid element or state") and `QrScanner` reads a rejection as a decoder that cannot start.
 *
 * So a test that wants a decode to happen has to say the frame arrived, and a test about the
 * moments before it arrived can say that too.
 *
 * The properties are patched on the prototypes rather than on an element: the `<video>` is
 * created by React inside the component and the camera effect reads it in the same commit, so
 * there is no moment in between for a test to reach the instance.
 */
export interface VideoFrames {
  /** Whether the camera is producing frames. Starts `true`. */
  arriving(on: boolean): void
  /** Undo the patch -- `restoreMocks` does not undo a `defineProperty`. */
  restore(): void
}

export function videoFrames(): VideoFrames {
  const patched: [object, string, PropertyDescriptor | undefined][] = []
  let on = true

  const define = (proto: object, name: string, get: () => number) => {
    patched.push([proto, name, Object.getOwnPropertyDescriptor(proto, name)])
    Object.defineProperty(proto, name, { configurable: true, get })
  }

  // 4 is HAVE_ENOUGH_DATA and 0 is HAVE_NOTHING; `lib/qr.ts` decodes from 2 (HAVE_CURRENT_DATA).
  define(HTMLMediaElement.prototype, 'readyState', () => (on ? 4 : 0))
  define(HTMLVideoElement.prototype, 'videoWidth', () => (on ? 640 : 0))
  define(HTMLVideoElement.prototype, 'videoHeight', () => (on ? 480 : 0))

  return {
    arriving(next) {
      on = next
    },
    restore() {
      for (const [proto, name, was] of patched) {
        if (was === undefined) Reflect.deleteProperty(proto, name)
        else Object.defineProperty(proto, name, was)
      }
      patched.length = 0
    },
  }
}
