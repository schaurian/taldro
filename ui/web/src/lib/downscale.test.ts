import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { MAX_LONG_SIDE, targetSize } from './downscale'

describe('targetSize', () => {
  it('leaves an image that is already small alone', () => {
    expect(targetSize(800, 600)).toEqual({ width: 800, height: 600 })
    expect(targetSize(2048, 1536)).toEqual({ width: 2048, height: 1536 })
  })

  it('clamps the long side to 2048 and preserves the aspect ratio', () => {
    // A 12 MP phone photo, the case that would 413 on pixels undownscaled.
    expect(targetSize(4032, 3024)).toEqual({ width: 2048, height: 1536 })
    expect(targetSize(3024, 4032)).toEqual({ width: 1536, height: 2048 })
  })

  it('handles a square and an extreme panorama', () => {
    expect(targetSize(5000, 5000)).toEqual({ width: 2048, height: 2048 })
    // The API has no per-side limit, only area, so a panorama is fine as long as it fits.
    const pano = targetSize(16000, 1000)
    expect(pano.width).toBe(2048)
    expect(pano.height).toBe(128)
  })

  it('never rounds a side to zero', () => {
    const thin = targetSize(20000, 3)
    expect(thin.height).toBeGreaterThanOrEqual(1)
  })

  it('always lands under the API 8 000 000 pixel cap', () => {
    // The whole point: the 413 on pixels becomes unreachable by construction.
    for (const [w, h] of [
      [4032, 3024],
      [8000, 6000],
      [12000, 9000],
      [5000, 5000],
      [16000, 1000],
      [1, 20000],
    ] as [number, number][]) {
      const t = targetSize(w, h)
      expect(t.width * t.height).toBeLessThan(8_000_000)
      expect(Math.max(t.width, t.height)).toBeLessThanOrEqual(MAX_LONG_SIDE)
    }
  })
})

/**
 * The worker arm, which until now no test in this suite could reach: jsdom has neither `Worker`
 * nor `OffscreenCanvas`, so `getWorker()` always returned null and `downscale` always took the
 * main-thread path. Stubbing both globals is what makes the branch executable here.
 *
 * It is worth the stub because this is the branch where a photo can be lost with no message at
 * all. A worker that stops answering -- one that fails to LOAD and fires `error` (a purged chunk
 * against a cached index.html, a CSP refusal, a module worker on Firefox 105-113), or one that
 * takes the job and goes silent, which fires nothing -- leaves a `message`-only promise unsettled
 * for ever, and the picker sits on "Resizing the photo…" with its input disabled.
 */
describe('downscale over a worker', () => {
  /** A stub worker: it records what it was built with and answers however the test says. */
  class FakeWorker extends EventTarget {
    static built: FakeWorker[] = []
    /** Listeners added and not removed. A leak shows up here as a non-zero after settlement. */
    live = 0
    constructor(
      readonly url: unknown,
      readonly options: unknown,
    ) {
      super()
      FakeWorker.built.push(this)
    }
    postMessage(job: { id: string }) {
      queueMicrotask(() => {
        reply(this, job)
      })
    }
    terminate() {}
    override addEventListener(
      type: string,
      callback: EventListenerOrEventListenerObject | null,
      options?: AddEventListenerOptions | boolean,
    ) {
      this.live += 1
      super.addEventListener(type, callback, options)
    }
    override removeEventListener(
      type: string,
      callback: EventListenerOrEventListenerObject | null,
      options?: EventListenerOptions | boolean,
    ) {
      this.live -= 1
      super.removeEventListener(type, callback, options)
    }
  }

  /** What the stub worker does with the job it is posted. Set per test. */
  let reply: (w: FakeWorker, job: { id: string }) => void = () => undefined

  const jpeg = () => new Blob([new Uint8Array([1, 2, 3])], { type: 'image/jpeg' })

  /** The bytes the main thread produces, so a resolved promise says WHICH arm did the work. */
  const FALLBACK = new Blob([new Uint8Array([7, 7])], { type: 'image/jpeg' })

  /**
   * Makes `downscaleOnMainThread` succeed. jsdom has no `createImageBitmap` and no real 2d
   * context, so without this the fallback throws and a test could only prove that the promise
   * settled -- never that it settled by doing the work somewhere else, which is the entire
   * difference between falling back and refusing.
   */
  function mainThreadWorks() {
    vi.stubGlobal('createImageBitmap', () =>
      Promise.resolve({ width: 4000, height: 3000, close: () => undefined }),
    )
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockImplementation(
      () => ({ drawImage: () => undefined }) as unknown as CanvasRenderingContext2D,
    )
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation((cb: BlobCallback) => {
      cb(FALLBACK)
    })
  }

  /** What a healthy worker answers. */
  function answers(): (w: FakeWorker, job: { id: string }) => void {
    const blob = new Blob([new Uint8Array([4, 5])], { type: 'image/jpeg' })
    return (w, job) =>
      w.dispatchEvent(
        new MessageEvent('message', {
          data: { id: job.id, ok: true, result: { blob, width: 2048, height: 1536 } },
        }),
      )
  }

  /**
   * A module instance whose worker cache is empty. `downscale.ts` memoises the worker, so a test
   * that shares the module with the previous one is testing the previous one's leftovers.
   */
  async function freshModule() {
    vi.resetModules()
    return import('./downscale')
  }

  beforeEach(() => {
    FakeWorker.built = []
    vi.stubGlobal('OffscreenCanvas', class {})
    vi.stubGlobal('Worker', FakeWorker)
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('does the work on the main thread when the worker errors, rather than refusing', async () => {
    // The photo still arrives. Which resizer ran is not the user's problem, so a worker that
    // failed to load must cost them nothing at all -- not an error, and certainly not a hang.
    mainThreadWorks()
    reply = (w) => w.dispatchEvent(new Event('error'))
    const { downscale } = await freshModule()

    const result = await downscale(jpeg())
    expect(result.blob).toBe(FALLBACK)
    expect(result).toEqual({ blob: FALLBACK, width: 2048, height: 1536 })
    expect(FakeWorker.built).toHaveLength(1)
    expect(FakeWorker.built[0]?.live).toBe(0)
  })

  it('reports a worker error the user can read when the main thread cannot do it either', async () => {
    // No `mainThreadWorks()`: jsdom's missing `createImageBitmap` stands in for the browser that
    // genuinely cannot decode the file. It settles as a refusal the picker can show, rather than
    // a promise nothing ever resolves.
    reply = (w) => w.dispatchEvent(new Event('error'))
    const { downscale } = await freshModule()

    await expect(downscale(jpeg())).rejects.toThrow(/cannot be decoded/i)
    expect(FakeWorker.built[0]?.live).toBe(0)
  })

  it('builds a new worker for the next attempt after one has errored', async () => {
    // The cached worker is dead; keeping it would make every later photo fail the same way.
    reply = (w) => w.dispatchEvent(new Event('error'))
    const { downscale } = await freshModule()

    await expect(downscale(jpeg())).rejects.toThrow(/cannot be decoded/i)
    await expect(downscale(jpeg())).rejects.toThrow(/cannot be decoded/i)
    expect(FakeWorker.built).toHaveLength(2)
  })

  it('settles when the worker cannot be constructed at all', async () => {
    // Firefox 105-113 has `Worker` and `OffscreenCanvas` and refuses `{type:'module'}`, so the
    // feature test passes and the constructor is what fails.
    vi.stubGlobal(
      'Worker',
      class {
        constructor() {
          throw new Error('module workers are not supported')
        }
      },
    )
    const { downscale } = await freshModule()

    // The main-thread path, not the constructor's own message: the user is told about the photo.
    await expect(downscale(jpeg())).rejects.toThrow(/cannot be decoded/i)
  })

  it('resolves a worker answer and leaves no listener behind', async () => {
    reply = answers()
    const { downscale } = await freshModule()

    const result = await downscale(jpeg())
    expect(result.width).toBe(2048)
    // One worker serves every photo, so a listener left behind per attempt is a real leak.
    expect(FakeWorker.built[0]?.live).toBe(0)
  })

  /**
   * The silent worker: it loaded, it took the job, and it never answers. No `error`, no
   * `message`, no `messageerror` -- nothing any listener can hear. Only the clock notices, which
   * is why the timeout exists and why it cannot be replaced by another listener.
   */
  describe('when the worker takes the job and goes silent', () => {
    it('hands the photo to the main thread once the timeout expires', async () => {
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
      try {
        mainThreadWorks()
        reply = () => undefined
        const { downscale, WORKER_TIMEOUT_MS } = await freshModule()

        let settled: unknown = null
        const attempt = downscale(jpeg()).then(
          (r) => {
            settled = r
          },
          (e: unknown) => {
            settled = e
          },
        )

        // Not a moment early: a slow phone must be allowed to finish in the worker.
        await vi.advanceTimersByTimeAsync(WORKER_TIMEOUT_MS - 1)
        expect(settled).toBeNull()

        await vi.advanceTimersByTimeAsync(1)
        await attempt
        // The photo arrives, resized by the other arm -- not an error, and not a hang.
        expect(settled).toEqual({ blob: FALLBACK, width: 2048, height: 1536 })
        expect(FakeWorker.built[0]?.live).toBe(0)
      } finally {
        vi.useRealTimers()
      }
    })

    it('drops the wedged worker so the next photo does not queue behind it', async () => {
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
      try {
        mainThreadWorks()
        reply = () => undefined
        const { downscale, WORKER_TIMEOUT_MS } = await freshModule()

        const first = downscale(jpeg())
        await vi.advanceTimersByTimeAsync(WORKER_TIMEOUT_MS)
        await first

        // A worker that is wedged stays wedged, so the memoised one has to go: otherwise every
        // later photo spends the whole timeout waiting for a worker that will never answer.
        reply = answers()
        const second = await downscale(jpeg())
        expect(second.blob).not.toBe(FALLBACK)
        expect(FakeWorker.built).toHaveLength(2)
      } finally {
        vi.useRealTimers()
      }
    })

    it('disarms the timer when the worker does answer', async () => {
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
      try {
        reply = answers()
        const { downscale, WORKER_TIMEOUT_MS } = await freshModule()

        await downscale(jpeg())
        // Without the `clearTimeout`, this fires against a perfectly healthy worker and throws
        // it away -- so every photo after the first would rebuild one, and the fallback would
        // start running behind answers that had already arrived.
        await vi.advanceTimersByTimeAsync(WORKER_TIMEOUT_MS * 2)

        await downscale(jpeg())
        expect(FakeWorker.built).toHaveLength(1)
      } finally {
        vi.useRealTimers()
      }
    })
  })
})
