import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { makeQrReader } from './qr'
import { qrSvgPath } from './qrcode'

/**
 * The fallback branch, driven end to end by a real decoder.
 *
 * `qr.test.ts` asserts WHICH decoder `makeQrReader` picks and when it declines to decode at all.
 * This file asserts that the branch Firefox and iOS Safari take -- every iPhone scanning a label
 * on a box -- actually reads a QR code: the real `jsqr`, never a stub, over the pixels a real
 * encoder produced. Task 9's `qrSvgPath` draws the code and `jsqr` reads it back, so neither
 * side is checked against its own output; the encoder is independently pinned against
 * `libqrencode` goldens in `qrcode.test.ts`, and the decoder is a different implementation
 * altogether.
 *
 * A separate file from `qr.test.ts` only because the canvas stub here has to hand back a real
 * frame rather than an empty one.
 */

/** Pixels per QR module. Enough that `jsqr` locates the finder patterns the way a camera does. */
const SCALE = 6

/**
 * The tag the live gate pushed through Traefik and the proxy: a slash, a hash, a percent and a
 * space. A QR code carries it in byte mode, so a round trip that survives this survives a tag.
 */
const HOSTILE = 'a/b#c%d e'

/** Draw what `qrSvgPath` produced into a frame's worth of RGBA pixels: black modules on white. */
function frameOf(text: string): ImageData {
  const { d, size } = qrSvgPath(text)
  const side = size * SCALE
  // Opaque white everywhere, including the four-module quiet zone `qrSvgPath` leaves around the
  // symbol -- without which no decoder in the world finds it.
  const data = new Uint8ClampedArray(side * side * 4).fill(255)
  for (const run of d.matchAll(/M(\d+) (\d+)h(\d+)v1h-\d+z/g)) {
    const x = Number(run[1]) * SCALE
    const y = Number(run[2]) * SCALE
    const width = Number(run[3]) * SCALE
    for (let dy = 0; dy < SCALE; dy += 1) {
      for (let dx = 0; dx < width; dx += 1) {
        const i = ((y + dy) * side + x + dx) * 4
        data[i] = 0
        data[i + 1] = 0
        data[i + 2] = 0
      }
    }
  }
  return { data, width: side, height: side } as unknown as ImageData
}

/** A frame with nothing in it, which is what almost every frame of a scan actually is. */
function blankFrame(side = 240): ImageData {
  return {
    data: new Uint8ClampedArray(side * side * 4).fill(255),
    width: side,
    height: side,
  } as unknown as ImageData
}

/** A `<video>` playing `frame`, or one the camera has not produced a frame for yet. */
function video(frame: ImageData, readyState = 4): HTMLVideoElement {
  const arrived = readyState >= 2
  return {
    readyState,
    videoWidth: arrived ? frame.width : 0,
    videoHeight: arrived ? frame.height : 0,
  } as HTMLVideoElement
}

describe('makeQrReader, the fallback decoder', () => {
  /** Every canvas a reader allocated, in order; one per `makeQrReader()`. */
  let canvases: HTMLCanvasElement[] = []
  let drawImage = vi.fn()
  /** What `getImageData` hands back -- the frame under the camera, as the test sets it. */
  let frame: ImageData = blankFrame()

  beforeEach(() => {
    vi.stubGlobal('BarcodeDetector', undefined)
    canvases = []
    drawImage = vi.fn()
    frame = blankFrame()
    // jsdom has no 2d context without the `canvas` package. The copy it would perform is not
    // what any of this asserts -- the decoding is -- so the context is stubbed and the frame is
    // handed over directly. The canvas asking for a context is recorded so `stop()` can be
    // observed on the element the reader actually allocated.
    const proto = HTMLCanvasElement.prototype
    vi.spyOn(proto, 'getContext').mockImplementation(function (this: HTMLCanvasElement) {
      canvases.push(this)
      return { drawImage, getImageData: () => frame } as unknown as CanvasRenderingContext2D
    })
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('reads back a code this app encoded', async () => {
    const reader = await makeQrReader()
    frame = frameOf(HOSTILE)

    expect(await reader.read(video(frame))).toBe(HOSTILE)
    // Through the canvas, not straight off the element: this branch has no native detector to
    // hand a `<video>` to.
    expect(drawImage).toHaveBeenCalledTimes(1)
  })

  it('decodes with WebAssembly refused, the way the deployed CSP refuses it', async () => {
    // `ui/server` serves `script-src 'self'` with no `'wasm-unsafe-eval'`, and a browser will
    // not compile ANY WebAssembly without that token. The decoder that shipped here first was
    // `zxing-wasm`, so this branch could not start on Firefox or on any iPhone -- the two
    // browsers that are the entire reason the branch exists. A decoder that never touches
    // `WebAssembly` cannot be refused by a CSP, and this is the pin that keeps it that way.
    vi.stubGlobal(
      'WebAssembly',
      new Proxy(
        {},
        {
          get() {
            throw new Error("CSP: script-src 'self' refuses WebAssembly compilation")
          },
        },
      ),
    )
    const reader = await makeQrReader()
    frame = frameOf('probe-tag')

    expect(await reader.read(video(frame))).toBe('probe-tag')
  })

  it('answers null for a frame with no code in it', async () => {
    const reader = await makeQrReader()

    // Almost every frame takes this path. Throwing here would put an error on screen once per
    // animation frame; `QrScanner` reads a rejection as the decoder being broken.
    expect(await reader.read(video(blankFrame()))).toBeNull()
  })

  it('decodes nothing until the camera has produced a frame', async () => {
    const reader = await makeQrReader()
    frame = frameOf('probe-tag')

    // `getImageData(0, 0, 0, 0)` throws IndexSizeError, which the scanner would then read as a
    // dead decoder -- the same trap the native branch has, for the same reason.
    expect(await reader.read(video(frame, 0))).toBeNull()
    expect(await reader.read(video(frame, 1))).toBeNull()
    expect(drawImage).not.toHaveBeenCalled()
  })

  it('releases the frame buffer when it stops', async () => {
    const reader = await makeQrReader()
    frame = frameOf('probe-tag')
    await reader.read(video(frame))
    const canvas = canvases[0]!
    expect(canvas.width).toBe(frame.width)

    reader.stop()
    // Left at the frame's size the canvas keeps a frame's worth of pixels alive for as long as
    // the page.
    expect(canvas.width).toBe(0)
  })
})
