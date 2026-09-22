/**
 * `FileReader.readAsDataURL`, never `btoa` over a `Uint8Array`. `btoa` on a binary string is
 * O(n) string concatenation over megabytes and throws above U+00FF when the buffer is
 * mishandled; `FileReader` is the browser's own decoder and gives a string whose payload is
 * exactly the standard base64 the API's `ImageWrite.base64` wants.
 */

/** The marker that ends a data URL's metadata and begins its base64 payload. */
const BASE64_MARKER = ';base64,'

/**
 * Standard base64 and nothing else: the 64 alphabet characters, at most two `=` of padding, and
 * -- enforced separately, because a character class cannot count -- a length that is a multiple
 * of four. No URL-safe `-`/`_`, no line breaks, nothing empty. This is what the API decodes.
 */
const BASE64_PAYLOAD = /^[A-Za-z0-9+/]+={0,2}$/

/**
 * The base64 payload of a data URL. Exported for the unit test.
 *
 * The split is at `;base64,`, not at the first comma. Both give the same answer for everything
 * `readAsDataURL` produces (`data:image/jpeg;base64,...`), and they differ only on a media type
 * that carries a comma inside a parameter -- `data:image/jpeg;name=a,b;base64,QUJD`, where the
 * first comma is part of the metadata and the payload is `QUJD`. `base64.test.ts` asserts that
 * case, which is why the marker rather than the comma decides.
 *
 * What the marker cannot do is tell metadata from payload: the search runs over the whole string,
 * so a data URL that is not base64 at all can carry the marker's eight characters INSIDE its
 * payload and be split at the wrong place -- `data:text/plain,hello;base64,x` ends at the first
 * comma and its payload is `hello;base64,x`, yet the marker hands back `x`. So the split is
 * checked rather than trusted, and a payload that is not standard base64 is refused. `x` is one
 * character where base64 has no group shorter than four, which is what catches that case.
 *
 * A data URL with no marker is refused rather than guessed at for the same reason: a
 * percent-encoded payload sent as `ImageWrite.base64` is a 400 the user cannot act on.
 */
export function payloadOf(dataUrl: string): string {
  if (!dataUrl.startsWith('data:')) throw new Error('not a data URL')
  if (!dataUrl.includes(',')) throw new Error('not a data URL')
  const marker = dataUrl.indexOf(BASE64_MARKER)
  if (marker < 0) throw new Error('the data URL is not base64-encoded')
  const payload = dataUrl.slice(marker + BASE64_MARKER.length)
  if (payload.length % 4 !== 0 || !BASE64_PAYLOAD.test(payload)) {
    throw new Error('the data URL is not base64-encoded')
  }
  return payload
}

export function blobToBase64(blob: Blob): Promise<string> {
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(new Error('The file could not be read.'))
    reader.onload = () => {
      try {
        // `readAsDataURL` always sets a string; the other three read methods set an
        // ArrayBuffer, and `String()` over one of those is `[object ArrayBuffer]` --
        // which `@typescript-eslint/no-base-to-string` is right to refuse.
        const result = reader.result
        if (typeof result !== 'string') throw new Error('The file could not be read.')
        resolve(payloadOf(result))
      } catch (e) {
        reject(e instanceof Error ? e : new Error('The file could not be read.'))
      }
    }
    reader.readAsDataURL(blob)
  })
}

/** A multiple of three, so no chunk but the last is padded and the chunks simply concatenate. */
const CHUNK = 0x3000

/**
 * Standard base64 of bytes already in memory -- a photograph read out of an archive, which has no
 * `Blob` of this page's realm to hand to `FileReader`. `btoa` over one binary string per 12 KiB
 * chunk: the string never grows past the chunk, and `String.fromCharCode` never receives more
 * arguments than an engine accepts.
 */
export function bytesToBase64(bytes: Uint8Array): string {
  const parts: string[] = []
  for (let at = 0; at < bytes.length; at += CHUNK) {
    parts.push(btoa(String.fromCharCode(...bytes.subarray(at, at + CHUNK))))
  }
  return parts.join('')
}
