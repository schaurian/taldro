import { readEntries, readEntry, writeZip } from '@/lib/zip'
import type { ZipEntry } from '@/lib/zip'

import * as copy from './importCopy'
import type { ManifestItem } from './photoLoop'

/** The API's `import::MAX_MANIFEST_BYTES`: the most `inventory.json` it reads, inflated. */
export const MAX_MANIFEST_BYTES = 33_554_432

/**
 * The API's `import::MAX_IMPORT_BYTES`: the most it takes in one import request (12 MiB, measured
 * -- decided question 2). Checked here so a file that cannot be imported does not spend the
 * one-a-minute cooldown finding out. The API pins its own copy; the two ship as two containers.
 */
export const MAX_IMPORT_BYTES = 12_582_912

export interface ExportManifest {
  format: 'taldro-export'
  /** 2 since #377: items may carry a purchase and the archive its receipts. */
  version: 1 | 2
  exported_at: string
  inventory: { id: string; name: string }
  items: ManifestItem[]
}

export interface ExportFile {
  file: Blob
  entries: ReadonlyMap<string, ZipEntry>
  manifest: ExportManifest
  /** `inventory.json` exactly as the file holds it: sent byte for byte, never re-serialised. */
  manifestBytes: Uint8Array<ArrayBuffer>
}

/** A file refused before any request, with the sentence the server would have answered. */
export class ImportRefusal extends Error {
  readonly sentence: string

  constructor(sentence: string) {
    super(sentence)
    this.name = 'ImportRefusal'
    this.sentence = sentence
  }
}

function refuse(sentence: string): ImportRefusal {
  return new ImportRefusal(`${sentence} ${copy.NOTHING_KEPT}`)
}

/**
 * The file the person chose, read as an export: its entries from the central directory, its
 * manifest from the first entry. Nothing but the manifest is read here -- the photographs are
 * read one at a time, later, by the loop -- so a file of any size costs one manifest of memory.
 */
export async function readExport(file: Blob): Promise<ExportFile> {
  let list: ZipEntry[]
  try {
    list = await readEntries(file)
  } catch {
    throw refuse(copy.NOT_A_ZIP)
  }
  const first = list[0]
  if (first === undefined || first.name !== 'inventory.json') throw refuse(copy.NOT_AN_EXPORT)
  if (first.uncompressedSize > MAX_MANIFEST_BYTES) throw refuse(copy.TOO_LARGE)
  let manifestBytes: Uint8Array<ArrayBuffer>
  try {
    manifestBytes = await readEntry(file, first, MAX_MANIFEST_BYTES)
  } catch {
    throw refuse(copy.damaged('inventory.json: cannot be read'))
  }
  return {
    file,
    entries: new Map(list.map((e) => [e.name, e])),
    manifest: parseManifest(manifestBytes),
    manifestBytes,
  }
}

/** The request body: `inventory.json` alone, deflated. `limit` is the API's, and a test seam. */
export async function zipManifest(
  e: ExportFile,
  limit: number = MAX_IMPORT_BYTES,
): Promise<Uint8Array<ArrayBuffer>> {
  const zip = await writeZip([{ name: 'inventory.json', bytes: e.manifestBytes, deflate: true }])
  if (zip.byteLength > limit) throw refuse(copy.TOO_LARGE)
  return zip
}

/**
 * Only what the client reads, checked: the two gate fields, the fingerprint, and each item's id,
 * trash date and photograph. The server validates the rest and says so in its own sentence.
 */
function parseManifest(bytes: Uint8Array): ExportManifest {
  let doc: unknown
  try {
    doc = JSON.parse(new TextDecoder().decode(bytes))
  } catch {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  if (typeof doc !== 'object' || doc === null) throw refuse(copy.NOT_AN_EXPORT)
  const d = doc as Record<string, unknown>
  const version = d['version']
  if (d['format'] !== 'taldro-export' || typeof version !== 'number' || version < 1) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  if (version > 2) throw refuse(copy.TOO_NEW)
  const exportedAt = d['exported_at']
  const inventory = d['inventory']
  const items = d['items']
  if (typeof exportedAt !== 'string' || typeof inventory !== 'object' || inventory === null) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  const inv = inventory as Record<string, unknown>
  const id = inv['id']
  const name = inv['name']
  if (typeof id !== 'string' || typeof name !== 'string' || !isItems(items)) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  return {
    format: 'taldro-export',
    version: version === 2 ? 2 : 1,
    exported_at: exportedAt,
    inventory: { id, name },
    items,
  }
}

function isItems(v: unknown): v is ManifestItem[] {
  return Array.isArray(v) && v.every(isItem)
}

function isItem(v: unknown): v is ManifestItem {
  if (typeof v !== 'object' || v === null) return false
  const i = v as Record<string, unknown>
  const deleted = i['deleted_at']
  const image = i['image']
  return (
    typeof i['id'] === 'string' &&
    (deleted === null || typeof deleted === 'string') &&
    (image === null || typeof image === 'string')
  )
}
