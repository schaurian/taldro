# Task 11: Tag lookup and QR scanning

**Operations 33–34:** `lookup_in_inventory`, `lookup_everywhere`.

The last two operations, and the one place where a value the user chose travels through two hops of
URL path. This task's gate is the live test that settles verification item 1 of the spec: whether
a tag containing `/`, `#` and `%` survives Traefik → proxy → API intact.

**Files:**
- Create: `ui/web/src/lib/qr.ts`, `qr.test.ts`
- Create: `ui/web/src/components/QrScanner.tsx`
- Create: `ui/web/src/routes/lookup/useLookup.ts`, `LookupView.tsx`, `ScopedLookupPage.tsx`, `ScanPage.tsx`
- Create: `ui/web/src/routes/lookup/LookupView.test.tsx`
- Modify: `ui/web/src/components/TagInput.tsx` (wire `onScan`), `src/routes/items/DetailPage.tsx` (pass it), `src/router.tsx`, `ui/web/package.json` (`zxing-wasm` becomes a dependency), `test/handlers.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 4, 5, 6, 7, 8): `api`, `unwrap`, `ApiError`, `toApiError`, `qk`, `useInventory`, `ErrorBanner`, `EmptyState`, `useToast`, `Photo` (7), `TagInput` and `DetailPage` (6, both modified here), `useRestoreItem` (8); `LookupResponse`, `LookupMatch`, `ItemDto` from `types.ts`.
- Produces:
  ```ts
  // lib/qr.ts
  export interface QrReader { read(video: HTMLVideoElement): Promise<string | null>; stop(): void }
  export async function makeQrReader(): Promise<QrReader>
  export function hasNativeDetector(): boolean

  // components/QrScanner.tsx
  export function QrScanner(p: { open: boolean; onRead: (text: string) => void; onClose: () => void }): JSX.Element

  // routes/lookup/useLookup.ts
  export function useScopedLookup(inv: string, tag: string): UseQueryResult<ItemDto, ApiError>
  export function useGlobalLookup(tag: string): UseQueryResult<LookupResponse, ApiError>

  // routes/lookup/LookupView.tsx
  export function LookupView(p: { inv: string | null; tag: string; onTagChange: (t: string) => void }): JSX.Element
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-11-lookup-scan -b ui-11-lookup-scan origin/main
cd .claude/worktrees/ui-11-lookup-scan/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: `lib/qr.ts`**

```ts
/**
 * QR decoding, two ways. `BarcodeDetector` is native in Chrome, Edge and Android WebView and
 * costs nothing; Firefox and Safari have no such thing, so `zxing-wasm` is imported lazily —
 * only on the browsers that need it, and only when the camera is actually started, so the
 * common case never downloads a WebAssembly module.
 */

export interface QrReader {
  /** One decode attempt against the current video frame. `null` means "no code in view". */
  read(video: HTMLVideoElement): Promise<string | null>
  stop(): void
}

interface DetectorLike {
  detect(source: CanvasImageSource): Promise<{ rawValue: string }[]>
}

export function hasNativeDetector(): boolean {
  return typeof (globalThis as { BarcodeDetector?: unknown }).BarcodeDetector === 'function'
}

export async function makeQrReader(): Promise<QrReader> {
  if (hasNativeDetector()) {
    const Ctor = (globalThis as unknown as {
      BarcodeDetector: new (o: { formats: string[] }) => DetectorLike
    }).BarcodeDetector
    const detector = new Ctor({ formats: ['qr_code'] })
    return {
      async read(video) {
        // The detector takes the video element directly — no canvas, no copy per frame.
        const found = await detector.detect(video)
        return found[0]?.rawValue ?? null
      },
      stop() {},
    }
  }

  const { readBarcodesFromImageData } = await import('zxing-wasm/reader')
  // One canvas for the whole session; allocating one per frame is what makes a wasm scanner
  // feel slow on a phone.
  const canvas = document.createElement('canvas')
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  return {
    async read(video) {
      if (ctx === null || video.videoWidth === 0) return null
      canvas.width = video.videoWidth
      canvas.height = video.videoHeight
      ctx.drawImage(video, 0, 0)
      const data = ctx.getImageData(0, 0, canvas.width, canvas.height)
      const results = await readBarcodesFromImageData(data, { formats: ['QRCode'], tryHarder: false })
      return results[0]?.text ?? null
    },
    stop() {
      canvas.width = 0
      canvas.height = 0
    },
  }
}
```

Move `zxing-wasm` from `devDependencies` (where task 9's round-trip test put it) to
`dependencies` in `ui/web/package.json`.

`qr.test.ts` asserts the branch, not the decoding:

```ts
it('uses the native detector when the browser has one', async () => {
  const detect = vi.fn().mockResolvedValue([{ rawValue: 'hello' }])
  vi.stubGlobal('BarcodeDetector', class { detect = detect })
  const reader = await makeQrReader()
  expect(await reader.read({} as HTMLVideoElement)).toBe('hello')
  expect(detect).toHaveBeenCalled()
})

it('falls back to zxing when the browser has none', async () => {
  vi.stubGlobal('BarcodeDetector', undefined)
  expect(hasNativeDetector()).toBe(false)
  // The dynamic import is asserted by the module registry, not by decoding a real frame.
  await expect(makeQrReader()).resolves.toHaveProperty('read')
})

it('returns null rather than throwing when nothing is in view', …)
```

- [ ] **Step 3: `QrScanner.tsx`**

```tsx
import { useEffect, useRef, useState } from 'react'

import { makeQrReader } from '@/lib/qr'

/**
 * The camera never starts without a click, so the permission prompt is always the answer to a
 * deliberate action rather than an ambush on page load. Everything is torn down on close: an
 * abandoned `MediaStream` keeps the camera light on, which is alarming and looks like a bug.
 */
export function QrScanner({
  open,
  onRead,
  onClose,
}: {
  open: boolean
  onRead: (text: string) => void
  onClose: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const video = useRef<HTMLVideoElement>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    const el = dialog.current
    if (el === null) return
    if (open && !el.open) el.showModal()
    if (!open && el.open) el.close()
  }, [open])

  useEffect(() => {
    if (!open) return
    let stream: MediaStream | null = null
    let raf = 0
    let cancelled = false
    let reader: Awaited<ReturnType<typeof makeQrReader>> | null = null

    const start = async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: { ideal: 'environment' } },
          audio: false,
        })
      } catch {
        // A denied prompt and a Permissions-Policy refusal are the same NotAllowedError, so
        // the message names both possibilities rather than guessing.
        setError(
          'The camera is not available. Allow camera access for this site, or type the tag instead.',
        )
        return
      }
      if (cancelled) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      const el = video.current
      if (el === null) return
      el.srcObject = stream
      await el.play().catch(() => undefined)
      reader = await makeQrReader()

      const tick = async () => {
        if (cancelled || reader === null) return
        const text = await reader.read(el).catch(() => null)
        if (text !== null && text !== '') {
          onRead(text)
          return
        }
        raf = requestAnimationFrame(() => void tick())
      }
      void tick()
    }

    void start()
    return () => {
      cancelled = true
      cancelAnimationFrame(raf)
      reader?.stop()
      // Stop every track, not only the first: a device with two cameras hands back two.
      stream?.getTracks().forEach((t) => t.stop())
      const el = video.current
      if (el !== null) el.srcObject = null
    }
  }, [open, onRead])

  return (
    <dialog ref={dialog} aria-labelledby="scanTitle">
      <h2 id="scanTitle">Point the camera at a code</h2>
      {error === null ? (
        // `playsInline` is required or iOS Safari opens the video full screen instead of
        // playing it in the dialog. `muted` is required or autoplay is refused.
        <video ref={video} className="scanner" playsInline muted aria-label="Camera preview" />
      ) : (
        <p className="fieldError" role="alert">
          {error}
        </p>
      )}
      <div className="dialogActions">
        <button type="button" onClick={onClose}>
          Cancel
        </button>
      </div>
    </dialog>
  )
}
```

- [ ] **Step 4: `useLookup.ts` and `LookupView.tsx`**

```ts
// routes/lookup/useLookup.ts
import { useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { ItemDto, LookupResponse } from '@/api/types'

/**
 * Scoped: 200 with the item, or **404** when nothing in this inventory carries the tag.
 * Trashed items are returned too, with `deleted_at` set, so a restore can be offered.
 */
export function useScopedLookup(inv: string, tag: string): UseQueryResult<ItemDto, ApiError> {
  return useQuery<ItemDto, ApiError>({
    queryKey: qk.lookup(inv, tag),
    // openapi-fetch percent-encodes a path parameter, so a tag containing `/`, `#` or `%`
    // leaves the browser as `%2F`, `%23`, `%25` — and the proxy forwards path_and_query()
    // byte-for-byte without re-parsing. Traefik's own normalisation is what step 8 observes.
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/lookup/{tag}', { params: { path: { inv, tag } } })),
    enabled: tag !== '',
    // A 404 is a real answer about this tag. Retrying says nothing new and delays the "no
    // match" message by several seconds.
    retry: (attempt, e) => attempt < 2 && e.code !== 'not_found',
  })
}

/**
 * Cross-inventory: **always 200**, with a possibly empty `matches` array. An empty list is
 * "no match", not an error — the shapes differ between the two endpoints and the UI must too.
 */
export function useGlobalLookup(tag: string): UseQueryResult<LookupResponse, ApiError> {
  return useQuery<LookupResponse, ApiError>({
    queryKey: qk.lookup(null, tag),
    queryFn: () => unwrap(api.GET('/api/v1/lookup/{tag}', { params: { path: { tag } } })),
    enabled: tag !== '',
  })
}
```

```tsx
// routes/lookup/LookupView.tsx
import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { ItemDto } from '@/api/types'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { Photo } from '@/components/Photo'
import { QrScanner } from '@/components/QrScanner'
import { useToast } from '@/components/Toasts'
import { useRestoreItem } from '@/routes/trash/useTrash'

import { useGlobalLookup, useScopedLookup } from './useLookup'

/**
 * One component for both lookups. `inv === null` is the cross-inventory search.
 *
 * The manual field comes first and is focused first, always. The camera is an accelerator, not
 * the interface: it is unavailable on a desktop without a webcam, refused in an insecure
 * context, and useless for an NFC tag whose id somebody read off a label.
 */
export function LookupView({
  inv,
  tag,
  onTagChange,
}: {
  inv: string | null
  tag: string
  onTagChange: (t: string) => void
}) {
  const [typed, setTyped] = useState(tag)
  const [scanning, setScanning] = useState(false)
  const scoped = useScopedLookup(inv ?? '', inv === null ? '' : tag)
  const global = useGlobalLookup(inv === null ? tag : '')
  const restore = useRestoreItem(inv ?? '')
  const toast = useToast()

  const scopedMiss = scoped.isError && toApiError(scoped.error).code === 'not_found'

  return (
    <>
      <h1 tabIndex={-1}>{inv === null ? 'Find a tag anywhere' : 'Find a tag'}</h1>

      <form
        onSubmit={(e) => {
          e.preventDefault()
          onTagChange(typed.trim())
        }}
      >
        <label htmlFor="tag">Tag</label>
        <input
          id="tag"
          type="text"
          autoFocus
          autoComplete="off"
          autoCapitalize="off"
          spellCheck={false}
          value={typed}
          onChange={(e) => setTyped(e.target.value)}
        />
        <button type="submit" disabled={typed.trim() === ''}>
          Look up
        </button>
        <button type="button" onClick={() => setScanning(true)}>
          Scan a code
        </button>
        <p className="hint">
          Type or paste a tag, or scan a QR code. Tags are case-sensitive and stored exactly as
          they were written.
        </p>
      </form>

      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          setScanning(false)
          setTyped(text)
          onTagChange(text)
        }}
      />

      {/* A scoped miss is a 404 and is not an error to bannerise. */}
      <ErrorBanner error={scopedMiss ? null : (scoped.error ?? global.error)} />

      {inv !== null && scopedMiss ? (
        <EmptyState
          title="No item in this inventory carries that tag"
          body={
            <>
              It may be in another inventory —{' '}
              <Link to="/scan" search={{ tag }}>
                search everywhere
              </Link>
              .
            </>
          }
        />
      ) : null}

      {inv !== null && scoped.isSuccess ? (
        <Hit inv={inv} item={scoped.data} onRestore={() => restore.mutate(scoped.data.id, {
          onSuccess: (back) => toast(`${back.name} is back.`),
        })} />
      ) : null}

      {/* The cross-inventory endpoint answers 200 with an empty array for a miss. Treating
          that as an error would put a red banner on a perfectly successful request. */}
      {inv === null && global.isSuccess && global.data.matches.length === 0 ? (
        <EmptyState
          title="No match"
          body="No item in any of your inventories carries that tag."
        />
      ) : null}

      {inv === null && global.isSuccess && global.data.matches.length > 0 ? (
        <ul className="rows" aria-label="Matches">
          {global.data.matches.map((m) => (
            <li key={`${m.inventory.id}:${m.item.id}`}>
              <Photo image={m.item.image ?? null} alt={m.item.name} size="thumb" />
              <div>
                <Link to="/inv/$inv/items/$id" params={{ inv: m.inventory.id, id: m.item.id }}>
                  {m.item.name}
                </Link>
                <p className="muted">
                  in {m.inventory.name}
                  {m.item.deleted_at == null ? null : ' · in the trash'}
                </p>
              </div>
            </li>
          ))}
        </ul>
      ) : null}
    </>
  )
}

function Hit({ inv, item, onRestore }: { inv: string; item: ItemDto; onRestore: () => void }) {
  return (
    <div className="rows">
      <div>
        <Photo image={item.image ?? null} alt={item.name} size="thumb" />
        <div>
          <Link to="/inv/$inv/items/$id" params={{ inv, id: item.id }}>
            {item.name}
          </Link>
          {/* Lookups return trashed items too, with deleted_at set, precisely so a restore can
              be offered right here (API spec section 9). */}
          {item.deleted_at == null ? null : (
            <>
              <p className="muted">This item is in the trash.</p>
              <button type="button" onClick={onRestore}>
                Restore it
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  )
}
```

`ScopedLookupPage` and `ScanPage` are thin: each reads `?tag=` from its route's typed search and
renders `LookupView` with `inv` set or `null`. Both routes declare
`validateSearch: (s) => (typeof s.tag === 'string' && s.tag !== '' ? { tag: s.tag } : {})`, so a
looked-up tag is a shareable URL.

Finally, wire the scanner into the tag editor: pass
`onScan={() => setScanning(true)}` to `TagInput` from `DetailPage`, rendering a `QrScanner` whose
`onRead` appends the scanned text to `form.tags`. That is what makes "stick a QR label on a box and
scan it into the item" a one-handed operation.

- [ ] **Step 5: `LookupView.test.tsx`**

```tsx
it('does not request anything until a tag is submitted', …)

it('renders a scoped hit with a link to the item', …)

it('renders a scoped 404 as "no item carries that tag", not as an error banner', async () => {
  // … assert no role="alert" and a link to /scan carrying the same tag.
})

it('offers Restore on a scoped hit whose deleted_at is set', …)

it('renders an empty cross-inventory matches array as "No match"', async () => {
  server.use(http.get(`${base}/lookup/:tag`, () => HttpResponse.json({ matches: [] })))
  // … assert "No match" and, crucially, no error banner: this was a 200.
})

it('names the inventory each cross-inventory match belongs to', …)

it('percent-encodes a hostile tag on the way into the path', async () => {
  const urls: string[] = []
  server.use(
    http.get(`${base}/inventories/:inv/lookup/:tag`, ({ request }) => {
      urls.push(request.url)
      return HttpResponse.json(item(1))
    }),
  )
  // … submit `a/b#c%d` and assert the request path ends with `/lookup/a%2Fb%23c%25d`.
  // MSW sees what fetch actually sent, so this is the browser-side half of the round trip;
  // step 8 observes the other two hops on live staging.
})

it('keeps the manual field present and focused even when the camera is unavailable', …)
```

- [ ] **Step 6: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): tag lookup, cross-inventory search and QR scanning"
```

- [ ] **Step 7: Gate part one — the hostile tag, end to end**

**This is the step that settles spec verification item 1.** The proxy forwards
`uri.path_and_query()` byte-for-byte and never re-parses, and task 1's `upstream_uri` test proves
that in isolation — but Traefik's own percent-encoding normalisation cannot be verified from a
workstation, only observed.

```bash
API=https://staging.api.taldro.com/api/v1
UI=https://staging.ui.taldro.com/api/v1
TOKEN=…; INV=…
TAG='a/b#c%d e'
ENC="$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1], safe=""))' "$TAG")"
echo "encoded: $ENC"

ID="$(curl -sS -X POST "$API/inventories/$INV/items" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' \
  -d "$(python3 -c 'import json,sys;print(json.dumps({"name":"hostile tag probe","tags":[sys.argv[1]]}))' "$TAG")" \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"

# 1. Straight at the API, which is the control: this must work, or the tag itself is the problem.
curl -sS -o /dev/null -w 'direct api: %{http_code}\n' \
  "$API/inventories/$INV/lookup/$ENC" -H "authorization: Bearer $TOKEN"

# 2. Through Traefik and the proxy, unauthenticated, which is enough to see the path arrive:
#    a 401 means the path reached the API's auth layer; a 404 means it did not survive.
curl -sS -o /dev/null -w 'through ui (no cookie): %{http_code}\n' "$UI/inventories/$INV/lookup/$ENC"
```

Expected: `direct api: 200`, and `through ui (no cookie): 401`. A **404** on the second is the
failure this step exists to catch — it means a hop decoded `%2F` into a real slash and the path
became `/lookup/a/b…`, which matches no route.

Then in the browser, signed in, at `https://staging.ui.taldro.com/inv/$INV/lookup`: paste
`a/b#c%d e` into the field and press **Look up**. The item is found. Devtools → the request path is
`/api/v1/inventories/<inv>/lookup/a%2Fb%23c%25d%20e`.

Finally confirm on the server that the tag arrived unmangled:

```bash
curl -sS "$API/inventories/$INV/items/$ID" -H "authorization: Bearer $TOKEN" \
  | python3 -c 'import json,sys;print(repr(json.load(sys.stdin)["tags"]))'
```

Expected: `['a/b#c%d e']`, byte for byte.

**If the through-the-UI request is a 404**, do not work around it in the page. Apply the fallback,
which is contained and written out here:

- In `useScopedLookup`, call `api.GET('/api/v1/inventories/{inv}/lookup', { params: { path: { inv }, query: { tag } } })`
  — a query parameter, which no proxy normalises — and the same for the global lookup.
- In `ui/server/src/proxy.rs`, before `upstream_uri`, add: when the path ends `/lookup` and the
  query carries exactly one `tag=<value>`, rebuild the URI as `<path>/<value>` with the value's
  percent-encoding **preserved verbatim** (it is already encoded; do not re-encode), and drop the
  parameter. About twenty lines, with a `tests/proxy.rs` case per hostile character.
- Record in the PR that the fallback was needed and what Traefik did, because that is a fact about
  the cluster worth keeping.

- [ ] **Step 8: Gate part two — scanning, on real glass**

1. On `/inv/$INV/lookup`, the tag field is present and focused **before** any camera permission is
   requested. Nothing prompts on page load.
2. Press **Scan a code**. The permission prompt appears now, as the answer to the press.
3. Scan a QR code — task 9's invite QR, or one generated with `qrencode -o /tmp/t.png 'probe-tag'`
   displayed on another screen. The field fills and the lookup runs.
4. Cancel the dialog. **The camera light goes out.** A stream left running here is the most
   visible bug this component can ship.
5. On **Chrome or Edge** (native `BarcodeDetector`): devtools → Network shows **no** `.wasm`
   download. On **Firefox or Safari**: the `zxing-wasm` module downloads, once, at the moment the
   camera starts — not on page load.
6. On a **phone**, the rear camera is used (`facingMode: environment`) and the preview plays
   inline on iOS Safari rather than going full screen.
7. Confirm `Permissions-Policy: camera=(self)` did not break it — this is spec verification item 6.
   A policy refusal surfaces as the same `NotAllowedError` as a denied prompt, so the way to tell
   them apart is that granting permission fixes the second and not the first.
8. `/scan` (cross-inventory): look up a tag that exists in a *different* inventory. It is found and
   the row names that inventory. Look up `no-such-tag-anywhere`: the page says **No match** and
   there is **no** error banner — devtools confirms that request was a **200**.
9. `/inv/$INV/lookup` for a tag on a **trashed** item: it is found, marked as in the trash, and
   **Restore it** works from there.
10. `/inv/$INV/lookup` for a tag that exists only elsewhere: a 404 and the "may be in another
    inventory" link, which carries the tag through to `/scan`.
11. On an item's detail page, press **Scan a code** beside the tag field, scan a code, and Save.
    The PATCH body carries the full tags array including the scanned value.

Clean up:

```bash
curl -sS -X DELETE "$API/inventories/$INV/items/$ID" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
curl -sS -X DELETE "$API/inventories/$INV/trash" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```

Paste both gate parts into the PR, including the exact status codes from step 7.

## Plan defects found

1. **The two lookup endpoints answer differently for a miss, and the UI must too.** Scoped is a
   **404**; cross-inventory is a **200 with an empty `matches` array** (API spec section 9). One
   shared "not found" rendering would either bannerise a successful 200 or swallow a real 404.
   `LookupView` branches on which endpoint it is using, and the tests pin both.
2. **`zxing-wasm` must not load on Chrome.** It is a WebAssembly module of several hundred
   kilobytes, and the browsers that need it are exactly the ones that lack `BarcodeDetector`. A
   static import would ship it to everyone; `makeQrReader` imports it dynamically and only inside
   the fallback branch, which step 8 verifies in the network panel.
3. **Every track must be stopped, and `srcObject` cleared.** Stopping only `getTracks()[0]` leaves
   the camera light on for a device with two cameras, and leaving `srcObject` set keeps a
   reference that some browsers treat as an active capture. Both are in the cleanup.
4. **`playsInline` and `muted` are load-bearing on iOS Safari.** Without `playsInline` the video
   takes over the whole screen instead of playing in the dialog; without `muted`, autoplay is
   refused outright and the preview is a black rectangle.
5. **A `Permissions-Policy` refusal is indistinguishable from a denied prompt.** Both are
   `NotAllowedError` with no further detail, so the error message names both causes rather than
   asserting one — and spec verification item 6 exists because only a real device can tell you
   which it was.
