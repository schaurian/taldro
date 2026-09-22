/**
 * Export archives for the web's import tests, written by Python's `zipfile` -- an implementation
 * independent of `src/lib/zip.ts` -- with the script in Task 2 of
 * `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`. Four items: A (a box,
 * photographed), B (a lamp inside it, no photograph), C (trashed, photographed) and D (a kettle
 * inside the box, photographed). `plainExport()` is an ordinary archive; `zip64Export()` is the same
 * content with every ZIP64 record forced, which the real export writes past 4 GiB.
 */

export const A = '018f4b2c-0000-7000-8000-00000000000a'
export const B = '018f4b2c-0000-7000-8000-00000000000b'
export const C = '018f4b2c-0000-7000-8000-00000000000c'
export const D = '018f4b2c-0000-7000-8000-00000000000d'
/** The source inventory's id and `exported_at`, as the manifest says them. */
export const SOURCE_INVENTORY = '018f4b2c-0000-7000-8000-000000000001'
export const EXPORTED_AT = '2026-09-21T10:00:00Z'

const PNG_B64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCC'

const MANIFEST_B64 =
  'eyJmb3JtYXQiOiJ0YWxkcm8tZXhwb3J0IiwidmVyc2lvbiI6MSwiZXhwb3J0ZWRfYXQiOiIyMDI2LTA5LTIxVDEwOjAwOjAw' +
  'WiIsImV4cG9ydGVkX2J5IjoiT3duZXIiLCJpbnZlbnRvcnkiOnsiaWQiOiIwMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAw' +
  'MDAwMDAwMDEiLCJuYW1lIjoiSG9tZSIsIm51bWJlcmluZyI6ImF1dG8iLCJuZXh0X251bWJlciI6MywicmV1c2VfbnVtYmVy' +
  'cyI6ZmFsc2UsImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiJ9LCJtZW1iZXJzIjpbeyJkaXNwbGF5X25hbWUi' +
  'OiJPd25lciIsInJvbGUiOiJvd25lciJ9XSwicmV0aXJlZF9udW1iZXJzIjpbXSwiaXRlbXMiOlt7ImlkIjoiMDE4ZjRiMmMt' +
  'MDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhIiwicGFyZW50X2lkIjpudWxsLCJuYW1lIjoiQm94IiwiZGVzY3JpcHRpb24i' +
  'OiIiLCJxdWFudGl0eSI6MSwibnVtYmVyIjoiMDAwLTAwMSIsInRhZ3MiOltdLCJwcm9wZXJ0aWVzIjp7fSwiY3JlYXRlZF9h' +
  'dCI6IjIwMjYtMDktMDFUMTA6MDA6MDBaIiwidXBkYXRlZF9hdCI6IjIwMjYtMDktMDFUMTA6MDA6MDBaIiwiZGVsZXRlZF9h' +
  'dCI6bnVsbCwiaW1hZ2UiOiJpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhLnBuZyJ9LHsiaWQi' +
  'OiIwMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGIiLCJwYXJlbnRfaWQiOiIwMThmNGIyYy0wMDAwLTcwMDAt' +
  'ODAwMC0wMDAwMDAwMDAwMGEiLCJuYW1lIjoiTGFtcCIsImRlc2NyaXB0aW9uIjoiIiwicXVhbnRpdHkiOjEsIm51bWJlciI6' +
  'IjAwMC0wMDIiLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6e30sImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIs' +
  'InVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsImRlbGV0ZWRfYXQiOm51bGwsImltYWdlIjpudWxsfSx7Imlk' +
  'IjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBjIiwicGFyZW50X2lkIjpudWxsLCJuYW1lIjoiT2xkIGNo' +
  'YWlyIiwiZGVzY3JpcHRpb24iOiIiLCJxdWFudGl0eSI6MSwibnVtYmVyIjpudWxsLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6' +
  'e30sImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsInVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAw' +
  'WiIsImRlbGV0ZWRfYXQiOiIyMDI2LTA5LTEwVDEwOjAwOjAwWiIsImltYWdlIjoiaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAw' +
  'MC04MDAwLTAwMDAwMDAwMDAwYy5wbmcifSx7ImlkIjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBkIiwi' +
  'cGFyZW50X2lkIjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhIiwibmFtZSI6IktldHRsZSIsImRlc2Ny' +
  'aXB0aW9uIjoiIiwicXVhbnRpdHkiOjEsIm51bWJlciI6IjAwMC0wMDMiLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6e30sImNy' +
  'ZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsInVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsImRl' +
  'bGV0ZWRfYXQiOm51bGwsImltYWdlIjoiaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwZC5wbmci' +
  'fV19'

const PLAIN_B64 =
  'UEsDBBQAAAAIAABQNV0F0y5eeAEAADMGAAAOAAAAaW52ZW50b3J5Lmpzb27Vk01LxDAQhv+KvOdU0674kaMnQcGLJ2VZss3s' +
  'GkiTmKa6y9L/Lmm7fiBoi6AYQsoM72Rmnkx3WLlQyQiBKI0KLqONdyGC4YlCrZ2FyBl6J6lFpyx4cZLx86zIb3MueNp3eCda' +
  'biFw82wpgEHbJ7LRhS3EDlpBgOdnq+NlUWacc56dpuMsHfxt5WCwsiIIXLqKktVUSwrariEgm+iSizZx0fshZgyBmpoGRw2x' +
  'kqYmhjKQ/FQ5f195y1DREHS/g9K1N3K7GPLv+wjOJNN1ZjtP6aIOpN4S3s8ZdKSqv2ZsqxIMXgaycZFCbGPMa+8XbgMGRXUZ' +
  'tI/dYwAMj420Ucdt9zR7AOjvTeSiXA/l+OA8haiphti1Y2AwNF59q1FkaK/pK9aVXKeSu299NKbxQ2/XaNl4VMuPqMbSHWBe' +
  'y8pPpVn8Lc1kTAFUfjFLN0YdlA9Sh9EM+vDfbf9Vk/MPmunjVU4eL/Wj8bqiGA1NHbDZv/ldVc9z3r4AUEsDBBQAAAAAAABQ' +
  'NV1WGdc1RQAAAEUAAAAvAAAAaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwYS5wbmeJUE5HDQoa' +
  'CgAAAA1JSERSAAAAAQAAAAEIAgAAAJB3U94AAAAMSURBVHicYxBoOAAAAfQBUbpjM+UAAAAASUVORK5CYIJQSwMEFAAAAAAA' +
  'AFA1XVYZ1zVFAAAARQAAAC8AAABpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBjLnBuZ4lQTkcN' +
  'ChoKAAAADUlIRFIAAAABAAAAAQgCAAAAkHdT3gAAAAxJREFUeJxjEGg4AAAB9AFRumMz5QAAAABJRU5ErkJgglBLAwQUAAAA' +
  'AAAAUDVdVhnXNUUAAABFAAAALwAAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5niVBO' +
  'Rw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCCUEsBAhQD' +
  'FAAAAAgAAFA1XQXTLl54AQAAMwYAAA4AAAAAAAAAAAAAAIABAAAAAGludmVudG9yeS5qc29uUEsBAhQDFAAAAAAAAFA1XVYZ' +
  '1zVFAAAARQAAAC8AAAAAAAAAAAAAAIABpAEAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGEu' +
  'cG5nUEsBAhQDFAAAAAAAAFA1XVYZ1zVFAAAARQAAAC8AAAAAAAAAAAAAAIABNgIAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcw' +
  'MDAtODAwMC0wMDAwMDAwMDAwMGMucG5nUEsBAhQDFAAAAAAAAFA1XVYZ1zVFAAAARQAAAC8AAAAAAAAAAAAAAIAByAIAAGlt' +
  'YWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nUEsFBgAAAAAEAAQAUwEAAFoDAAAAAA=='

const ZIP64_B64 =
  'UEsDBC0AAAAIAABQNV0F0y5e//////////8OABQAaW52ZW50b3J5Lmpzb24BABAAMwYAAAAAAAB4AQAAAAAAANWTTUvEMBCG' +
  '/4q851TTrviRoydBwYsnZVmyzewaSJOYprrL0v8uabt+IGiLoBhCygzvZGaeTHdYuVDJCIEojQouo413IYLhiUKtnYXIGXon' +
  'qUWnLHhxkvHzrMhvcy542nd4J1puIXDzbCmAQdsnstGFLcQOWkGA52er42VRZpxznp2m4ywd/G3lYLCyIghcuoqS1VRLCtqu' +
  'ISCb6JKLNnHR+yFmDIGamgZHDbGSpiaGMpD8VDl/X3nLUNEQdL+D0rU3crsY8u/7CM4k03VmO0/pog6k3hLezxl0pKq/Zmyr' +
  'EgxeBrJxkUJsY8xr7xduAwZFdRm0j91jAAyPjbRRx233NHsA6O9N5KJcD+X44DyFqKmG2LVjYDA0Xn2rUWRor+kr1pVcp5K7' +
  'b300pvFDb9do2XhUy4+oxtIdYF7Lyk+lWfwtzWRMAVR+MUs3Rh2UD1KH0Qz68N9t/1WT8w+a6eNVTh4v9aPxuqIYDU0dsNm/' +
  '+V1Vz3PevgBQSwMELQAAAAAAAFA1XVYZ1zX//////////y8AFABpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAw' +
  'MDAwMDAwMDBhLnBuZwEAEABFAAAAAAAAAEUAAAAAAAAAiVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElE' +
  'QVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCCUEsDBC0AAAAAAABQNV1WGdc1//////////8vABQAaW1hZ2VzLzAxOGY0' +
  'YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwYy5wbmcBABAARQAAAAAAAABFAAAAAAAAAIlQTkcNChoKAAAADUlIRFIA' +
  'AAABAAAAAQgCAAAAkHdT3gAAAAxJREFUeJxjEGg4AAAB9AFRumMz5QAAAABJRU5ErkJgglBLAwQtAAAAAAAAUDVdVhnXNf//' +
  '////////LwAUAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nAQAQAEUAAAAAAAAARQAA' +
  'AAAAAACJUE5HDQoaCgAAAA1JSERSAAAAAQAAAAEIAgAAAJB3U94AAAAMSURBVHicYxBoOAAAAfQBUbpjM+UAAAAASUVORK5C' +
  'YIJQSwECLQMtAAAACAAAUDVdBdMuXv//////////DgAUAAAAAAAAAAAAgAEAAAAAaW52ZW50b3J5Lmpzb24BABAAMwYAAAAA' +
  'AAB4AQAAAAAAAFBLAQItAy0AAAAAAABQNV1WGdc1//////////8vABwAAAAAAAAAAACAAf////9pbWFnZXMvMDE4ZjRiMmMt' +
  'MDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhLnBuZwEAGABFAAAAAAAAAEUAAAAAAAAAuAEAAAAAAABQSwECLQMtAAAAAAAA' +
  'UDVdVhnXNf//////////LwAcAAAAAAAAAAAAgAH/////aW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAw' +
  'MDAwYy5wbmcBABgARQAAAAAAAABFAAAAAAAAAF4CAAAAAAAAUEsBAi0DLQAAAAAAAFA1XVYZ1zX//////////y8AHAAAAAAA' +
  'AAAAAIAB/////2ltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nAQAYAEUAAAAAAAAARQAA' +
  'AAAAAAAEAwAAAAAAAFBLBgYsAAAAAAAAAC0ALQAAAAAAAAAAAAQAAAAAAAAABAAAAAAAAAC7AQAAAAAAAKoDAAAAAAAAUEsG' +
  'BwAAAABlBQAAAAAAAAEAAABQSwUGAAAAAAQABAC7AQAAqgMAAAAA'

export function fromBase64(b64: string): Uint8Array<ArrayBuffer> {
  return Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
}

/** A 1 x 1 PNG: every photograph in both archives. */
export const pngBytes = (): Uint8Array<ArrayBuffer> => fromBase64(PNG_B64)
/** `inventory.json` of both archives, byte for byte. */
export const manifestBytes = (): Uint8Array<ArrayBuffer> => fromBase64(MANIFEST_B64)
export const plainExport = (): Uint8Array<ArrayBuffer> => fromBase64(PLAIN_B64)
export const zip64Export = (): Uint8Array<ArrayBuffer> => fromBase64(ZIP64_B64)

/** The manifest as an object, for a test that needs to say something different in it. */
export function manifestObject(): Record<string, unknown> {
  return JSON.parse(new TextDecoder().decode(manifestBytes())) as Record<string, unknown>
}

/**
 * A `File` in the realm Node's `fetch` brand-checks bodies against. `File` in this environment is
 * jsdom's and the `Request` that `openapi-fetch` builds is Node's, so a jsdom `File` reaches a
 * handler as the thirteen characters `[object File]`; built here, it is the bytes. Every browser
 * sends a real file either way.
 */
export async function nodeFile(bytes: Uint8Array<ArrayBuffer>, name: string): Promise<File> {
  const nodeBuffer = 'node:buffer'
  const { File: NodeFile } = (await import(/* @vite-ignore */ nodeBuffer)) as unknown as {
    File: typeof File
  }
  return new NodeFile([bytes], name, { type: 'application/zip' })
}
