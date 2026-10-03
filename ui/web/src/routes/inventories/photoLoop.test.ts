import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import type { ErrorCode } from '@/api/errors'
import { bytesToBase64 } from '@/lib/base64'
import { readEntries } from '@/lib/zip'
import type { ZipEntry } from '@/lib/zip'
import { writeZip } from '@/lib/zip'
import { planPhotos, planReceipts, runPhotoLoop } from '@/routes/inventories/photoLoop'
import type { ArchiveSource, LoopEnd, ManifestItem, PhotoIo } from '@/routes/inventories/photoLoop'
import {
  A,
  B,
  C,
  D,
  manifestObject,
  nodeFile,
  plainExport,
  pngBytes,
} from '../../../test/exportFixture'

const IDS = { [A]: 'item-a', [B]: 'item-b', [C]: 'item-c', [D]: 'item-d' }
const items = (): ManifestItem[] => manifestObject()['items'] as ManifestItem[]
const NONE = { trashed: 1, tooLarge: 0, unsupported: 0, unreadable: 0, gone: 0 }

function failure(
  code: ErrorCode,
  status: number,
  detail: unknown = null,
  retryAfter: number | null = null,
) {
  return new ApiError({ status, code, message: code, detail, retryAfter })
}

async function archive(without: string | null = null): Promise<ArchiveSource> {
  const file = await nodeFile(plainExport(), 'home.zip')
  const listed = (await readEntries(file)).filter((e) => e.name !== without)
  return { file, entries: new Map<string, ZipEntry>(listed.map((e) => [e.name, e])) }
}

/** The server, as the loop sees it: which live items there are, which have a photograph. */
function fakeIo(
  opts: {
    has?: string[]
    live?: string[]
    fail?: (id: string, attempt: number) => ApiError | null
    listing?: ApiError
  } = {},
) {
  const has = new Set(opts.has ?? [])
  const live = opts.live ?? ['item-a', 'item-b', 'item-d']
  const tries = new Map<string, number>()
  const attempts: string[] = []
  const sent: string[] = []
  const images: string[] = []
  const waits: number[] = []
  const io: PhotoIo = {
    imageState: () =>
      opts.listing !== undefined
        ? Promise.reject(opts.listing)
        : Promise.resolve(new Map(live.map((id) => [id, has.has(id)]))),
    upload: (_inv, id, image) => {
      attempts.push(id)
      const n = (tries.get(id) ?? 0) + 1
      tries.set(id, n)
      const refusal = opts.fail?.(id, n) ?? null
      if (refusal !== null) return Promise.reject(refusal)
      sent.push(id)
      images.push(image.base64)
      has.add(id)
      return Promise.resolve()
    },
    wait: (ms) => {
      waits.push(ms)
      return Promise.resolve()
    },
  }
  return { io, attempts, sent, images, waits }
}

async function run(
  io: PhotoIo,
  opts: { without?: string; signal?: AbortSignal; progress?: [number, number][] } = {},
): Promise<LoopEnd> {
  return runPhotoLoop({
    inv: 'inv-new',
    plan: planPhotos(items(), IDS),
    archive: await archive(opts.without ?? null),
    io,
    signal: opts.signal ?? new AbortController().signal,
    onProgress: (done, total) => opts.progress?.push([done, total]),
  })
}

describe('photoLoop', () => {
  it('plans the live photographed items and counts the trashed one apart', () => {
    const plan = planPhotos(items(), IDS)
    expect(plan.jobs).toEqual([
      { archiveId: A, itemId: 'item-a', entry: `images/${A}.png` },
      { archiveId: D, itemId: 'item-d', entry: `images/${D}.png` },
    ])
    expect(plan.trashed).toBe(1)
    expect(plan.unmapped).toBe(0)
    expect(planPhotos(items(), { [A]: 'item-a' }).unmapped).toBe(1)
  })

  it('sends every photograph once, byte for byte, to the item the id map names', async () => {
    const f = fakeIo()
    const progress: [number, number][] = []
    const end = await run(f.io, { progress })
    expect(f.sent).toEqual(['item-a', 'item-d'])
    expect(f.images).toEqual([bytesToBase64(pngBytes()), bytesToBase64(pngBytes())])
    expect(progress).toEqual([
      [0, 2],
      [1, 2],
      [2, 2],
    ])
    expect(end).toEqual({ kind: 'finished', tally: { expected: 2, arrived: 2, missed: NONE } })
  })

  /** MUST-RUN (W2). The rule that makes a retry a retry and not a restart. */
  it('a run skips every item the server says already has its photograph', async () => {
    const f = fakeIo({ has: ['item-a'] })
    const end = await run(f.io)
    expect(f.sent).toEqual(['item-d'])
    expect(end).toEqual({ kind: 'finished', tally: { expected: 2, arrived: 2, missed: NONE } })
  })

  it('a dropped connection is retried twice, then the run pauses where it stopped', async () => {
    const f = fakeIo({ fail: (id) => (id === 'item-d' ? failure('network', 0) : null) })
    const end = await run(f.io)
    expect(f.attempts).toEqual(['item-a', 'item-d', 'item-d', 'item-d'])
    expect(f.waits).toEqual([1000, 2000])
    expect(end).toEqual({
      kind: 'paused',
      done: 1,
      total: 2,
      tally: { expected: 2, arrived: 1, missed: NONE },
    })
  })

  it('a busy server that recovers costs the wait it asked for, not a pause', async () => {
    const f = fakeIo({
      fail: (id, n) => (id === 'item-a' && n === 1 ? failure('unavailable', 503, null, 1) : null),
    })
    const end = await run(f.io)
    expect(f.waits).toEqual([1000])
    expect(end.kind).toBe('finished')
  })

  /** MUST-RUN (W5). Demoted to viewer, a read-only token, an inventory over its plan: never retried. */
  it('a 403 stops the run and nothing else is sent', async () => {
    const f = fakeIo({ fail: (id) => (id === 'item-a' ? failure('forbidden', 403) : null) })
    const end = await run(f.io)
    expect(f.attempts).toEqual(['item-a'])
    expect(end).toEqual({
      kind: 'stopped',
      reason: 'noAccess',
      tally: { expected: 2, arrived: 0, missed: NONE },
    })
  })

  it('a 404 for the inventory stops the run; a 404 for one item costs only that item', async () => {
    const gone = fakeIo({
      fail: (id) => (id === 'item-a' ? failure('not_found', 404, { resource: 'inventory' }) : null),
    })
    expect(await run(gone.io)).toEqual({
      kind: 'stopped',
      reason: 'inventoryGone',
      tally: { expected: 2, arrived: 0, missed: NONE },
    })

    const one = fakeIo({
      fail: (id) => (id === 'item-a' ? failure('not_found', 404, { resource: 'item' }) : null),
    })
    expect(await run(one.io)).toEqual({
      kind: 'finished',
      tally: { expected: 2, arrived: 1, missed: { ...NONE, gone: 1 } },
    })
  })

  it('a listing the inventory refuses stops the run before a photograph is read', async () => {
    const f = fakeIo({ listing: failure('not_found', 404, { resource: 'inventory' }) })
    expect((await run(f.io)).kind).toBe('stopped')
    expect(f.attempts).toEqual([])
  })

  it('says why each photograph that did not arrive did not', async () => {
    const f = fakeIo({
      live: ['item-a', 'item-b'],
      fail: (id) => (id === 'item-a' ? failure('unsupported_media_type', 415) : null),
    })
    expect(await run(f.io)).toEqual({
      kind: 'finished',
      tally: { expected: 2, arrived: 0, missed: { ...NONE, unsupported: 1, gone: 1 } },
    })
  })

  it('a photograph missing from the file is counted unreadable and never sent', async () => {
    const f = fakeIo()
    const end = await run(f.io, { without: `images/${D}.png` })
    expect(f.sent).toEqual(['item-a'])
    expect(end).toEqual({
      kind: 'finished',
      tally: { expected: 2, arrived: 1, missed: { ...NONE, unreadable: 1 } },
    })
  })

  it('a run whose page is gone pauses before its first photograph', async () => {
    const f = fakeIo()
    const gone = new AbortController()
    gone.abort()
    expect((await run(f.io, { signal: gone.signal })).kind).toBe('paused')
    expect(f.attempts).toEqual([])
  })
})

describe('the receipts of an import (#377)', () => {
  /**
   * Two items whose purchases name one receipt: it goes up ONCE, and both purchases are written
   * pointing at the same new id, every other field kept. A third item already holding a receipt
   * on the server (a resumed run) is not touched.
   * Mutation: upload per item instead of per entry -> two uploads.
   */
  it('two items sharing one receipt upload it once and point both at it', async () => {
    const manifest: ManifestItem[] = [
      {
        id: A,
        deleted_at: null,
        image: null,
        purchase: { price_minor: 100, currency: 'EUR', receipt: 'receipts/r1.pdf' },
      },
      {
        id: B,
        deleted_at: null,
        image: null,
        purchase: { price_minor: 200, currency: 'EUR', receipt: 'receipts/r1.pdf' },
      },
      {
        id: D,
        deleted_at: null,
        image: null,
        purchase: { shop: 'Markt', receipt: 'receipts/r2.txt' },
      },
      {
        id: C,
        deleted_at: '2026-09-10T10:00:00Z',
        image: null,
        purchase: { receipt: 'receipts/r1.pdf' },
      },
    ]
    const zip = await writeZip([
      { name: 'receipts/r1.pdf', bytes: new TextEncoder().encode('%PDF-1.4 x'), deflate: false },
      { name: 'receipts/r2.txt', bytes: new TextEncoder().encode('Summe'), deflate: false },
    ])
    const file = await nodeFile(zip, 'r.zip')
    const entries = new Map<string, ZipEntry>((await readEntries(file)).map((e) => [e.name, e]))
    const uploads: string[] = []
    const attached: [string, unknown][] = []
    const { io } = fakeIo({ live: ['item-a', 'item-b', 'item-d'] })
    io.receiptState = () =>
      Promise.resolve(
        new Map([
          ['item-a', false],
          ['item-b', false],
          ['item-d', true],
        ]),
      )
    io.uploadReceipt = (_inv, source) => {
      uploads.push(source.kind)
      return Promise.resolve('rcpt-new')
    }
    io.attachReceipt = (_inv, id, purchase) => {
      attached.push([id, purchase])
      return Promise.resolve()
    }
    const receipts = planReceipts(manifest, IDS)
    expect(receipts.map((r) => [r.entry, r.items.length])).toEqual([
      ['receipts/r1.pdf', 2],
      ['receipts/r2.txt', 1],
    ])
    const end = await runPhotoLoop({
      inv: 'inv-new',
      plan: { jobs: [], trashed: 0, unmapped: 0 },
      archive: { file, entries },
      io,
      signal: new AbortController().signal,
      onProgress: () => {},
      receipts,
    })
    expect(end.kind).toBe('finished')
    expect(uploads).toEqual(['pdf'])
    expect(attached).toEqual([
      [
        'item-a',
        expect.objectContaining({
          price_minor: 100,
          currency: 'EUR',
          shop: null,
          receipt_id: 'rcpt-new',
        }),
      ],
      [
        'item-b',
        expect.objectContaining({ price_minor: 200, currency: 'EUR', receipt_id: 'rcpt-new' }),
      ],
    ])
  })
})
