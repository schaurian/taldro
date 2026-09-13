import { afterEach, describe, expect, it, vi } from 'vitest'

import { hasNativeDetector, makeQrReader } from './qr'

/**
 * A stand-in for the platform's `BarcodeDetector`. Everything here asserts WHICH decoder
 * `makeQrReader` picked, and when it declines to decode at all. That a QR symbol decodes is
 * `qr.fallback.test.ts`'s subject, where a real decoder reads a real code.
 */
function stubDetector(found: { rawValue: string }[]) {
  const detect = vi.fn().mockResolvedValue(found)
  vi.stubGlobal(
    'BarcodeDetector',
    class {
      detect = detect
    },
  )
  return detect
}

/**
 * A `<video>` reporting how far the camera has got. `readyState` 2 is HAVE_CURRENT_DATA -- there
 * is a frame to decode; 0 and 1 are the tens of milliseconds after `play()` when there is not,
 * and `videoWidth` is 0 for all of that time.
 */
function frame(readyState: number, videoWidth = 640): HTMLVideoElement {
  return { readyState, videoWidth, videoHeight: videoWidth === 0 ? 0 : 480 } as HTMLVideoElement
}

/** A frame the camera has actually produced. */
const ready = () => frame(4)

describe('makeQrReader', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('uses the native detector when the browser has one', async () => {
    const detect = stubDetector([{ rawValue: 'hello' }])
    expect(hasNativeDetector()).toBe(true)
    const reader = await makeQrReader()
    expect(await reader.read(ready())).toBe('hello')
    // Handed the video element itself: no canvas and no per-frame copy on this path.
    expect(detect).toHaveBeenCalledTimes(1)
  })

  it('does not hand the native detector a frame the camera has not produced yet', async () => {
    const detect = stubDetector([{ rawValue: 'hello' }])
    const reader = await makeQrReader()

    // Chrome's `detect()` REJECTS for a video below HAVE_CURRENT_DATA -- "Invalid element or
    // state" -- and `QrScanner` reads a rejection as a decoder that cannot start in this
    // browser, stops the loop and releases the camera. The first frames after `play()` are
    // always below it, so without this guard a healthy Chrome scanner declares itself dead
    // roughly three animation frames (~50 ms) into a phone camera's first-frame latency.
    expect(await reader.read(frame(0, 0))).toBeNull()
    expect(await reader.read(frame(1, 0))).toBeNull()
    // And a video that reports a readiness but no size yet: `detect` rejects on that too.
    expect(await reader.read(frame(4, 0))).toBeNull()
    expect(detect).not.toHaveBeenCalled()
  })

  it('falls back to the bundled decoder when the browser has none', async () => {
    vi.stubGlobal('BarcodeDetector', undefined)
    // jsdom's canvas throws "not implemented" without the `canvas` package, and a real 2d
    // context is not what this asserts. Same stub as `lib/downscale.test.ts`.
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockImplementation(
      () => ({ drawImage: () => undefined }) as unknown as CanvasRenderingContext2D,
    )
    expect(hasNativeDetector()).toBe(false)
    // The dynamic import is asserted by the module registry, not by decoding a real frame: a
    // reader comes back at all only if `import('jsqr')` resolved.
    await expect(makeQrReader()).resolves.toHaveProperty('read')
  })

  it('returns null rather than throwing when nothing is in view', async () => {
    stubDetector([])
    const reader = await makeQrReader()
    // Every frame with no code in it takes this path, which is almost all of them. Throwing
    // here would put an error on screen once per animation frame.
    expect(await reader.read(ready())).toBeNull()
    reader.stop()
  })

  it('survives a detector that rejects, because the caller decides what a failure means', async () => {
    const detect = vi.fn().mockRejectedValue(new Error('camera went away'))
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = detect
      },
    )
    const reader = await makeQrReader()
    await expect(reader.read(ready())).rejects.toThrow('camera went away')
  })
})
