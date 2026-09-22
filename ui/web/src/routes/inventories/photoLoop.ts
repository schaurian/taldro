import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import { bytesToBase64 } from '@/lib/base64'
import { MAX_BODY_BYTES } from '@/lib/imageWrite'
import type { ZipEntry } from '@/lib/zip'
import { readEntry } from '@/lib/zip'

/**
 * The photographs of an import, after it: one `PATCH /inventories/{inv}/items/{id}` each, in the
 * order the manifest lists them, never two at once.
 *
 * The server is the only memory this loop trusts. Every run -- the first, a Continue after a
 * dropped connection, a Continue a week later from a new tab -- starts by reading which items
 * already have a photograph and skips them, so a photograph whose upload landed but whose answer
 * was lost is never sent twice, and a run that stops costs a retry of what is left, not a restart.
 */

/** Why a photograph did not arrive, in the order the summary names them. */
export const REASONS = ['trashed', 'tooLarge', 'unsupported', 'unreadable', 'gone'] as const
export type Reason = (typeof REASONS)[number]

export interface Tally {
  /** Photographs the manifest names for items that arrived live: the ones a run may bring. */
  expected: number
  /** Of those, the ones on the server now -- sent by a run or found there already. */
  arrived: number
  /** Every photograph that did not arrive, by reason. `trashed` is not part of `expected`. */
  missed: Record<Reason, number>
}

/** The three fields of a manifest item this loop reads. The server validates the rest. */
export interface ManifestItem {
  id: string
  deleted_at: string | null
  image: string | null
}

export interface PhotoJob {
  /** The item's id in the archive, which is also how the resume record names it. */
  archiveId: string
  /** The item the import made from it, from the answer's id map. */
  itemId: string
  /** The archive entry that holds the photograph, as the manifest names it. */
  entry: string
}

export interface PhotoPlan {
  jobs: PhotoJob[]
  /** Photographs of items that arrived in the trash. `PATCH` refuses a trashed item. */
  trashed: number
  /** Live photographed items the id map does not name. A correct server never leaves one. */
  unmapped: number
}

export type StopReason = 'noAccess' | 'inventoryGone'

export type LoopEnd =
  | { kind: 'finished'; tally: Tally }
  | { kind: 'paused'; tally: Tally; done: number; total: number }
  | { kind: 'stopped'; reason: StopReason; tally: Tally }

export interface PhotoIo {
  /** Every LIVE item of the inventory, and whether it has a photograph. */
  imageState(inv: string): Promise<Map<string, boolean>>
  upload(inv: string, itemId: string, image: { base64: string; mime: string }): Promise<void>
  wait(ms: number): Promise<void>
}

export interface ArchiveSource {
  file: Blob
  entries: ReadonlyMap<string, ZipEntry>
}

/** The API's default `TALDRO_MAX_IMAGE_BYTES`: the largest photograph it stores. */
export const MAX_PHOTO_BYTES = 10 * 1024 * 1024
/** `{"image":{"base64":"…","mime":"image/jpeg"}}` around the payload, generously. */
const ENVELOPE_BYTES = 64
/** One try and two retries, one and two seconds apart unless the server says how long. */
const ATTEMPTS = 3

/**
 * The first retry's delay, doubled for the second. The one test seam in this module (decided
 * question 23): the panel's own `PhotoIo` waits on real timers, and a test that pauses a run would
 * otherwise spend three real seconds doing it. Nothing in the app writes it.
 */
export const retryTiming = { baseMs: 1000 }

export function planPhotos(
  items: readonly ManifestItem[],
  ids: Readonly<Record<string, string>>,
): PhotoPlan {
  const jobs: PhotoJob[] = []
  let trashed = 0
  let unmapped = 0
  for (const item of items) {
    if (item.image === null) continue
    if (item.deleted_at !== null) {
      trashed += 1
      continue
    }
    const itemId = ids[item.id]
    if (itemId === undefined) unmapped += 1
    else jobs.push({ archiveId: item.id, itemId, entry: item.image })
  }
  return { jobs, trashed, unmapped }
}

export function emptyTally(plan: PhotoPlan): Tally {
  return {
    expected: plan.jobs.length + plan.unmapped,
    arrived: 0,
    missed: {
      trashed: plan.trashed,
      tooLarge: 0,
      unsupported: 0,
      unreadable: 0,
      gone: plan.unmapped,
    },
  }
}

/** Advisory: the API sniffs the bytes and stores what they are (API spec section 9). */
export function mimeOf(entry: string): string {
  if (entry.endsWith('.png')) return 'image/png'
  if (entry.endsWith('.webp')) return 'image/webp'
  return 'image/jpeg'
}

type Verdict = 'retry' | 'pause' | Reason | StopReason

/**
 * One failed request, judged. A 404 names what is missing in `details.resource`: an item is one
 * photograph that cannot arrive, anything else -- the inventory, or a member who is no longer
 * one, which the API answers with the same 404 -- ends the run. A 401 pauses rather than stops:
 * the app signs the person out, and the record is still there when they sign back in.
 */
function verdict(e: ApiError): Verdict {
  switch (e.code) {
    case 'payload_too_large':
      return 'tooLarge'
    case 'unsupported_media_type':
      return 'unsupported'
    case 'validation_failed':
      return 'unreadable'
    case 'bad_request':
      return 'gone'
    case 'not_found':
      return e.objectDetail()?.['resource'] === 'item' ? 'gone' : 'inventoryGone'
    case 'forbidden':
      return 'noAccess'
    case 'unauthorized':
      return 'pause'
    default:
      return 'retry'
  }
}

type Outcome<T> = { ok: true; value: T } | { ok: false; verdict: Exclude<Verdict, 'retry'> }

async function attempt<T>(
  run: () => Promise<T>,
  io: PhotoIo,
  signal: AbortSignal,
): Promise<Outcome<T>> {
  for (let n = 1; ; n++) {
    try {
      return { ok: true, value: await run() }
    } catch (thrown) {
      const e = toApiError(thrown)
      const v = verdict(e)
      if (v !== 'retry') return { ok: false, verdict: v }
      if (n >= ATTEMPTS || signal.aborted) return { ok: false, verdict: 'pause' }
      await io.wait(e.retryAfter !== null ? e.retryAfter * 1000 : retryTiming.baseMs * 2 ** (n - 1))
      if (signal.aborted) return { ok: false, verdict: 'pause' }
    }
  }
}

export async function runPhotoLoop(args: {
  inv: string
  plan: PhotoPlan
  archive: ArchiveSource
  io: PhotoIo
  signal: AbortSignal
  onProgress: (done: number, total: number) => void
}): Promise<LoopEnd> {
  const { inv, plan, archive, io, signal } = args
  const tally = emptyTally(plan)
  const total = plan.jobs.length
  let done = 0
  const paused = (): LoopEnd => ({ kind: 'paused', tally, done, total })

  // The rule that makes a retry a retry and not a restart, asked of the server every time.
  const listed = await attempt(() => io.imageState(inv), io, signal)
  if (!listed.ok) {
    return listed.verdict === 'noAccess' || listed.verdict === 'inventoryGone'
      ? { kind: 'stopped', reason: listed.verdict, tally }
      : paused()
  }
  const state = listed.value
  args.onProgress(done, total)

  for (const job of plan.jobs) {
    if (signal.aborted) return paused()
    const has = state.get(job.itemId)
    if (has === true) {
      tally.arrived += 1
    } else if (has === undefined) {
      // Not among the live items: deleted or thrown away since the import made it.
      tally.missed.gone += 1
    } else {
      const entry = archive.entries.get(job.entry)
      if (entry === undefined) {
        tally.missed.unreadable += 1
      } else if (entry.uncompressedSize > MAX_PHOTO_BYTES) {
        tally.missed.tooLarge += 1
      } else {
        let base64: string | null = null
        try {
          base64 = bytesToBase64(await readEntry(archive.file, entry, MAX_PHOTO_BYTES))
        } catch {
          tally.missed.unreadable += 1
        }
        if (base64 !== null) {
          // Never sent when the body would pass the proxy's ceiling: an oversized body is
          // refused by closing the connection, which `fetch` reports as a network failure --
          // and a network failure is retried, so the run would pause on this photograph forever.
          if (base64.length + ENVELOPE_BYTES > MAX_BODY_BYTES) {
            tally.missed.tooLarge += 1
          } else {
            const image = { base64, mime: mimeOf(job.entry) }
            const sent = await attempt(() => io.upload(inv, job.itemId, image), io, signal)
            if (sent.ok) tally.arrived += 1
            else if (sent.verdict === 'pause') return paused()
            else if (sent.verdict === 'noAccess' || sent.verdict === 'inventoryGone') {
              return { kind: 'stopped', reason: sent.verdict, tally }
            } else tally.missed[sent.verdict] += 1
          }
        }
      }
    }
    done += 1
    args.onProgress(done, total)
  }
  return { kind: 'finished', tally }
}

/** The loop's requests, through the app's one API client. */
export function apiPhotoIo(): PhotoIo {
  return {
    async imageState(inv) {
      const state = new Map<string, boolean>()
      let cursor: string | null = null
      for (;;) {
        const query: { limit: number; cursor?: string } =
          cursor === null ? { limit: 1000 } : { limit: 1000, cursor }
        const page = await unwrap(
          api.GET('/api/v1/inventories/{inv}/items', { params: { path: { inv }, query } }),
        )
        for (const item of page.items) state.set(item.id, (item.image ?? null) !== null)
        const next = page.next_cursor ?? null
        if (next === null) return state
        cursor = next
      }
    },
    async upload(inv, id, image) {
      await unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id } },
          body: { image },
        }),
      )
    },
    wait: (ms) => new Promise((resolve) => window.setTimeout(resolve, ms)),
  }
}
