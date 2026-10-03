import { describe, expect, it } from 'vitest'

import { readEntries, readEntry, writeZip } from '@/lib/zip'
import {
  MAX_IMPORT_BYTES,
  MAX_MANIFEST_BYTES,
  readExport,
  zipManifest,
} from '@/routes/inventories/importArchive'
import * as copy from '@/routes/inventories/importCopy'
import {
  A,
  B,
  C,
  D,
  EXPORTED_AT,
  SOURCE_INVENTORY,
  manifestBytes,
  manifestObject,
  nodeFile,
  plainExport,
} from '../../../test/exportFixture'

async function manifestZip(edit: (doc: Record<string, unknown>) => void) {
  const doc = manifestObject()
  edit(doc)
  const bytes = new Uint8Array(new TextEncoder().encode(JSON.stringify(doc)))
  return writeZip([{ name: 'inventory.json', bytes, deflate: true }])
}

describe('importArchive', () => {
  it('reads the manifest of an export and keeps its bytes exactly as the file holds them', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    expect(e.manifest.inventory).toEqual({ id: SOURCE_INVENTORY, name: 'Home' })
    expect(e.manifest.exported_at).toBe(EXPORTED_AT)
    expect(e.manifest.items.map((i) => i.id)).toEqual([A, B, C, D])
    expect(e.manifestBytes).toEqual(manifestBytes())
    expect(e.entries.size).toBe(4)
  })

  /**
   * Version 2 (#377): purchases in the manifest, receipts beside the photographs. The request
   * still carries inventory.json alone -- receipts go up separately, like photographs.
   */
  it('reads a version 2 export and sends none of its receipts', async () => {
    const doc = manifestObject()
    doc['version'] = 2
    const items = doc['items'] as Record<string, unknown>[]
    items[1]!['purchase'] = { price_minor: 100, currency: 'EUR', receipt: 'receipts/r1.txt' }
    const bytes = new Uint8Array(new TextEncoder().encode(JSON.stringify(doc)))
    const zip = await writeZip([
      { name: 'inventory.json', bytes, deflate: true },
      { name: 'receipts/r1.txt', bytes: new TextEncoder().encode('Summe 1,00'), deflate: false },
    ])
    const e = await readExport(await nodeFile(zip, 'v2.zip'))
    expect(e.manifest.version).toBe(2)
    expect(e.manifest.items[1]?.purchase?.receipt).toBe('receipts/r1.txt')
    const sent = await readEntries(await nodeFile(await zipManifest(e), 'request.zip'))
    expect(sent.map((x) => x.name)).toEqual(['inventory.json'])
  })

  it('zips inventory.json alone, byte for byte, for the request', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    const file = await nodeFile(await zipManifest(e), 'request.zip')
    const entries = await readEntries(file)
    expect(entries.map((x) => x.name)).toEqual(['inventory.json'])
    expect(await readEntry(file, entries[0]!, MAX_MANIFEST_BYTES)).toEqual(manifestBytes())
  })

  it('refuses a manifest-only archive over the ceiling before it is sent', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    await expect(zipManifest(e, 100)).rejects.toThrow(`${copy.TOO_LARGE} ${copy.NOTHING_KEPT}`)
  })

  it.each([
    [
      'a file that is not a zip',
      // `Promise.resolve`, not `async`: an async arrow with nothing to await is a lint error, and
      // every row of this table has to be the same shape for `make()` to be one call.
      () => Promise.resolve(new Uint8Array([1, 2, 3, 4])),
      copy.NOT_A_ZIP,
    ],
    [
      'a zip whose first entry is not the manifest',
      async () =>
        writeZip([{ name: 'hello.txt', bytes: new Uint8Array([104, 105]), deflate: false }]),
      copy.NOT_AN_EXPORT,
    ],
    [
      "another tool's file",
      () => manifestZip((d) => (d['format'] = 'other-tool')),
      copy.NOT_AN_EXPORT,
    ],
    ['a newer version', () => manifestZip((d) => (d['version'] = 3)), copy.TOO_NEW],
    ['a manifest without items', () => manifestZip((d) => delete d['items']), copy.NOT_AN_EXPORT],
  ])(
    'refuses %s before any request, with the sentence the server would say',
    async (_, make, sentence) => {
      const file = await nodeFile(await make(), 'x.zip')
      await expect(readExport(file)).rejects.toThrow(`${sentence} ${copy.NOTHING_KEPT}`)
    },
  )

  /** Two crates, two containers, one number: the API pins its own copy of each. */
  it('holds the two ceilings the API holds', () => {
    expect(MAX_IMPORT_BYTES).toBe(12_582_912)
    expect(MAX_MANIFEST_BYTES).toBe(33_554_432)
  })
})
