/**
 * Just enough of the zip format to read an export archive and to write the one-entry archive an
 * import sends, both without a dependency.
 *
 * Reading goes through the central directory and `Blob.slice`, never through the whole file: an
 * export of a large household is gigabytes of photographs, and a browser tab that loaded it whole
 * would be killed before it read the manifest. ZIP64 is read because the export writes it once an
 * archive passes 4 GiB or 65 535 entries, which a photographed inventory reaches.
 *
 * Every size the archive states is a claim. An entry is read at its declared compressed length,
 * inflated no further than its declared size, and checked against its CRC-32 -- so a damaged photo
 * is reported as damaged rather than uploaded as noise, and a manifest that inflates past what it
 * declared stops at the declared size rather than filling the tab's memory.
 */

export interface ZipEntry {
  readonly name: string
  /** 0 is stored, 8 is deflate. The export writes nothing else. */
  readonly method: number
  readonly crc32: number
  readonly compressedSize: number
  readonly uncompressedSize: number
  readonly localHeaderOffset: number
}

export class ZipError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'ZipError'
  }
}

type Bytes = Uint8Array<ArrayBuffer>

const EOCD = 0x06054b50
const ZIP64_LOCATOR = 0x07064b50
const ZIP64_EOCD = 0x06064b50
const CENTRAL = 0x02014b50
const LOCAL = 0x04034b50
const U16_MAX = 0xffff
const U32_MAX = 0xffffffff
const EOCD_LENGTH = 22
const utf8 = new TextDecoder('utf-8')

async function viewOf(blob: Blob, start: number, end: number): Promise<DataView<ArrayBuffer>> {
  if (start < 0 || end > blob.size || start > end) {
    throw new ZipError('the archive is shorter than it says')
  }
  return new DataView(await blob.slice(start, end).arrayBuffer())
}

function u64(view: DataView, at: number): number {
  const n = view.getBigUint64(at, true)
  if (n > BigInt(Number.MAX_SAFE_INTEGER)) throw new ZipError('a size in the archive is too large')
  return Number(n)
}

/** Every entry the central directory lists, in the order the file holds them. */
export async function readEntries(blob: Blob): Promise<ZipEntry[]> {
  const tailLength = Math.min(blob.size, EOCD_LENGTH + U16_MAX)
  const tailStart = blob.size - tailLength
  const tail = await viewOf(blob, tailStart, blob.size)
  let eocd = -1
  for (let i = tailLength - EOCD_LENGTH; i >= 0; i--) {
    if (tail.getUint32(i, true) === EOCD) {
      eocd = i
      break
    }
  }
  if (eocd < 0) throw new ZipError('the file is not a zip archive')

  let count = tail.getUint16(eocd + 10, true)
  let directorySize = tail.getUint32(eocd + 12, true)
  let directoryOffset = tail.getUint32(eocd + 16, true)
  if (count === U16_MAX || directorySize === U32_MAX || directoryOffset === U32_MAX) {
    const locatorAt = tailStart + eocd - 20
    const locator = await viewOf(blob, locatorAt, locatorAt + 20)
    if (locator.getUint32(0, true) !== ZIP64_LOCATOR) {
      throw new ZipError('the archive says it is ZIP64 and has no ZIP64 locator')
    }
    const recordAt = u64(locator, 8)
    const record = await viewOf(blob, recordAt, recordAt + 56)
    if (record.getUint32(0, true) !== ZIP64_EOCD) {
      throw new ZipError('the ZIP64 end record is missing')
    }
    count = u64(record, 32)
    directorySize = u64(record, 40)
    directoryOffset = u64(record, 48)
  }

  const cd = await viewOf(blob, directoryOffset, directoryOffset + directorySize)
  const entries: ZipEntry[] = []
  let at = 0
  for (let n = 0; n < count; n++) {
    if (at + 46 > cd.byteLength || cd.getUint32(at, true) !== CENTRAL) {
      throw new ZipError('the central directory is damaged')
    }
    const method = cd.getUint16(at + 10, true)
    const crc32 = cd.getUint32(at + 16, true)
    let compressedSize = cd.getUint32(at + 20, true)
    let uncompressedSize = cd.getUint32(at + 24, true)
    const nameLength = cd.getUint16(at + 28, true)
    const extraLength = cd.getUint16(at + 30, true)
    const commentLength = cd.getUint16(at + 32, true)
    let localHeaderOffset = cd.getUint32(at + 42, true)
    const nameStart = at + 46
    const extraEnd = nameStart + nameLength + extraLength
    if (extraEnd + commentLength > cd.byteLength) {
      throw new ZipError('the central directory is damaged')
    }
    const name = utf8.decode(new Uint8Array(cd.buffer, cd.byteOffset + nameStart, nameLength))
    // The ZIP64 extra field carries, in this order and only when the 32-bit field is saturated,
    // the uncompressed size, the compressed size and the local header's offset (APPNOTE 4.5.3).
    for (let extra = nameStart + nameLength; extra + 4 <= extraEnd; ) {
      const id = cd.getUint16(extra, true)
      const size = cd.getUint16(extra + 2, true)
      if (id === 0x0001) {
        let field = extra + 4
        if (uncompressedSize === U32_MAX) {
          uncompressedSize = u64(cd, field)
          field += 8
        }
        if (compressedSize === U32_MAX) {
          compressedSize = u64(cd, field)
          field += 8
        }
        if (localHeaderOffset === U32_MAX) localHeaderOffset = u64(cd, field)
      }
      extra += 4 + size
    }
    entries.push({ name, method, crc32, compressedSize, uncompressedSize, localHeaderOffset })
    at = extraEnd + commentLength
  }
  return entries
}

/** One entry's bytes, or a `ZipError` that says why not. Never more than `maxBytes`. */
export async function readEntry(blob: Blob, entry: ZipEntry, maxBytes: number): Promise<Bytes> {
  if (entry.uncompressedSize > maxBytes)
    throw new ZipError(`${entry.name} is larger than it may be`)
  const header = await viewOf(blob, entry.localHeaderOffset, entry.localHeaderOffset + 30)
  if (header.getUint32(0, true) !== LOCAL) throw new ZipError(`${entry.name} is damaged`)
  const dataStart =
    entry.localHeaderOffset + 30 + header.getUint16(26, true) + header.getUint16(28, true)
  const view = await viewOf(blob, dataStart, dataStart + entry.compressedSize)
  const raw = new Uint8Array(view.buffer, view.byteOffset, view.byteLength)
  let bytes: Bytes
  if (entry.method === 0) bytes = raw
  else if (entry.method === 8) bytes = await inflateRaw(raw, entry.uncompressedSize)
  else throw new ZipError(`${entry.name} is compressed with a method an export does not use`)
  if (bytes.byteLength !== entry.uncompressedSize || crc32(bytes) !== entry.crc32) {
    throw new ZipError(`${entry.name} is damaged`)
  }
  return bytes
}

/** An archive of the given entries: deflated when `deflate` is set, stored otherwise. No ZIP64. */
export async function writeZip(
  files: ReadonlyArray<{ name: string; bytes: Bytes; deflate: boolean }>,
): Promise<Bytes> {
  const encoder = new TextEncoder()
  const locals: Bytes[] = []
  const centrals: Bytes[] = []
  let offset = 0
  for (const file of files) {
    const name: Bytes = new Uint8Array(encoder.encode(file.name))
    const body: Bytes = file.deflate ? await deflateRaw(file.bytes) : file.bytes
    if (file.bytes.byteLength > U32_MAX - 1 || offset > U32_MAX - 1) {
      throw new ZipError('an archive this large needs ZIP64, which this writer does not write')
    }
    const crc = crc32(file.bytes)
    const method = file.deflate ? 8 : 0
    const local = new Uint8Array(30 + name.byteLength)
    const l = new DataView(local.buffer)
    l.setUint32(0, LOCAL, true)
    l.setUint16(4, 20, true)
    l.setUint16(6, 0x0800, true) // the name is UTF-8
    l.setUint16(8, method, true)
    l.setUint16(10, 0, true)
    l.setUint16(12, 0x21, true) // 1980-01-01: a DOS date of zero is not a date
    l.setUint32(14, crc, true)
    l.setUint32(18, body.byteLength, true)
    l.setUint32(22, file.bytes.byteLength, true)
    l.setUint16(26, name.byteLength, true)
    l.setUint16(28, 0, true)
    local.set(name, 30)
    const central = new Uint8Array(46 + name.byteLength)
    const c = new DataView(central.buffer)
    c.setUint32(0, CENTRAL, true)
    c.setUint16(4, 20, true)
    c.setUint16(6, 20, true)
    c.setUint16(8, 0x0800, true)
    c.setUint16(10, method, true)
    c.setUint16(12, 0, true)
    c.setUint16(14, 0x21, true)
    c.setUint32(16, crc, true)
    c.setUint32(20, body.byteLength, true)
    c.setUint32(24, file.bytes.byteLength, true)
    c.setUint16(28, name.byteLength, true)
    c.setUint32(42, offset, true)
    central.set(name, 46)
    locals.push(local, body)
    centrals.push(central)
    offset += local.byteLength + body.byteLength
  }
  const directorySize = centrals.reduce((sum, c) => sum + c.byteLength, 0)
  const end = new Uint8Array(EOCD_LENGTH)
  const e = new DataView(end.buffer)
  e.setUint32(0, EOCD, true)
  e.setUint16(8, files.length, true)
  e.setUint16(10, files.length, true)
  e.setUint32(12, directorySize, true)
  e.setUint32(16, offset, true)
  return concat([...locals, ...centrals, end])
}

function concat(parts: readonly Bytes[]): Bytes {
  const out = new Uint8Array(parts.reduce((sum, p) => sum + p.byteLength, 0))
  let at = 0
  for (const part of parts) {
    out.set(part, at)
    at += part.byteLength
  }
  return out
}

/** Reads a stream to its end, refusing to hold more than `cap` bytes of it. */
async function drain(stream: ReadableStream<Uint8Array>, cap: number): Promise<Bytes> {
  const reader = stream.getReader()
  const chunks: Bytes[] = []
  let total = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    total += value.byteLength
    if (total > cap) {
      await reader.cancel()
      throw new ZipError('an entry inflates to more than it says')
    }
    chunks.push(new Uint8Array(value))
  }
  return concat(chunks)
}

function streamOf(bytes: Bytes): ReadableStream<Bytes> {
  const body = new Response(bytes).body
  if (body === null) throw new ZipError('the bytes could not be read')
  return body
}

function inflateRaw(bytes: Bytes, cap: number): Promise<Bytes> {
  return drain(streamOf(bytes).pipeThrough(new DecompressionStream('deflate-raw')), cap)
}

function deflateRaw(bytes: Bytes): Promise<Bytes> {
  return drain(
    streamOf(bytes).pipeThrough(new CompressionStream('deflate-raw')),
    Number.MAX_SAFE_INTEGER,
  )
}

const CRC_TABLE: Uint32Array = (() => {
  const table = new Uint32Array(256)
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    table[n] = c >>> 0
  }
  return table
})()

/** CRC-32 as zip computes it (the IEEE polynomial, reflected). */
export function crc32(bytes: Uint8Array): number {
  let c = 0xffffffff
  for (const byte of bytes) c = (CRC_TABLE[(c ^ byte) & 0xff] ?? 0) ^ (c >>> 8)
  return (c ^ 0xffffffff) >>> 0
}
