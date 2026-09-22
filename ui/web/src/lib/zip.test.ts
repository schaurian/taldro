import { describe, expect, it } from 'vitest'

import { ZipError, crc32, readEntries, readEntry, writeZip } from '@/lib/zip'
import {
  A,
  C,
  D,
  manifestBytes,
  nodeFile,
  plainExport,
  pngBytes,
  zip64Export,
} from '../../test/exportFixture'

const MB = 1024 * 1024

describe('zip', () => {
  it('reads every entry of an export another implementation wrote, in file order', async () => {
    const file = await nodeFile(plainExport(), 'home.zip')
    const entries = await readEntries(file)
    expect(entries.map((e) => [e.name, e.method])).toEqual([
      ['inventory.json', 8],
      [`images/${A}.png`, 0],
      [`images/${C}.png`, 0],
      [`images/${D}.png`, 0],
    ])
    expect(await readEntry(file, entries[0]!, 32 * MB)).toEqual(manifestBytes())
    expect(await readEntry(file, entries[3]!, 10 * MB)).toEqual(pngBytes())
  })

  /** The export writes ZIP64 past 4 GiB or 65 535 entries: sizes and offsets move to the extra field. */
  it('reads a ZIP64 archive, whose sizes and offsets live in the extra field', async () => {
    const file = await nodeFile(zip64Export(), 'home.zip')
    const entries = await readEntries(file)
    expect(entries.map((e) => e.name)).toEqual([
      'inventory.json',
      `images/${A}.png`,
      `images/${C}.png`,
      `images/${D}.png`,
    ])
    expect(entries[2]!.localHeaderOffset).toBeGreaterThan(0)
    expect(await readEntry(file, entries[0]!, 32 * MB)).toEqual(manifestBytes())
    expect(await readEntry(file, entries[2]!, 10 * MB)).toEqual(pngBytes())
  })

  it('refuses a file that is not a zip', async () => {
    const notZip = await nodeFile(new Uint8Array([0x50, 0x4b, 0x03, 0x04]), 'x.zip')
    await expect(readEntries(notZip)).rejects.toThrow(ZipError)
  })

  /** A damaged photograph is reported as damaged, never uploaded as noise. */
  it('refuses an entry whose bytes do not match their CRC', async () => {
    const bytes = plainExport()
    const entries = await readEntries(await nodeFile(bytes, 'x.zip'))
    const photo = entries[1]!
    bytes[photo.localHeaderOffset + 30 + photo.name.length + 20]! ^= 0xff
    await expect(readEntry(await nodeFile(bytes, 'x.zip'), photo, 10 * MB)).rejects.toThrow(
      'is damaged',
    )
  })

  it('refuses to hold an entry larger than the caller allows', async () => {
    const file = await nodeFile(plainExport(), 'x.zip')
    const [manifest] = await readEntries(file)
    await expect(readEntry(file, manifest!, 100)).rejects.toThrow('larger than it may be')
  })

  /**
   * The one archive the import sends. Checked field by field at the offsets APPNOTE fixes, so this
   * test does not only agree with `readEntries` -- and then read back through it.
   */
  it('writes a one-entry archive whose records say what the format says they must', async () => {
    const manifest = manifestBytes()
    const zip = await writeZip([{ name: 'inventory.json', bytes: manifest, deflate: true }])
    const view = new DataView(zip.buffer)
    expect(view.getUint32(0, true)).toBe(0x04034b50)
    expect(view.getUint16(8, true)).toBe(8)
    expect(view.getUint32(14, true)).toBe(crc32(manifest))
    expect(view.getUint32(22, true)).toBe(manifest.byteLength)
    const end = zip.byteLength - 22
    expect(view.getUint32(end, true)).toBe(0x06054b50)
    expect(view.getUint16(end + 10, true)).toBe(1)
    expect(zip.byteLength).toBeLessThan(manifest.byteLength)

    const file = await nodeFile(zip, 'manifest.zip')
    const [only, ...rest] = await readEntries(file)
    expect(rest).toEqual([])
    expect(only!.name).toBe('inventory.json')
    expect(await readEntry(file, only!, 32 * MB)).toEqual(manifest)
  })

  it('computes CRC-32 exactly as zip does', () => {
    expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926)
  })
})
