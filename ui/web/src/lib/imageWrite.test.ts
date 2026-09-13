import { beforeEach, describe, expect, it, vi } from 'vitest'

import * as downscale from './downscale'
import {
  MAX_BODY_BYTES,
  ImageTooLargeError,
  ImageUnreadableError,
  toImageWrite,
} from './imageWrite'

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
    vi.spyOn(downscale, 'downscale').mockRejectedValue(
      new Error('The source image cannot be decoded.'),
    )
    await expect(toImageWrite(blobOf(1000))).rejects.toBeInstanceOf(ImageUnreadableError)
    await expect(toImageWrite(blobOf(1000))).rejects.toThrow(/Most Compatible/i)
  })

  // Not `async`: `@typescript-eslint/require-await` (in `recommendedTypeChecked`) rejects an
  // async function with nothing to await, and this one only reads a constant.
  it('caps the body at the API limit by default', () => {
    // Integer arithmetic, as in `ui/server/src/config.rs`: 10485760 * 4 / 3 truncates to
    // 13981013 in Rust. In JavaScript the same expression is 14046549.333…, so the literal is
    // what this asserts against.
    expect(MAX_BODY_BYTES).toBe(14_046_549)
  })
})
