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
