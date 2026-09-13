# Task 12: Hardening, the coverage audit, and the production cutover

No new operations. This task proves that all 34 are reachable, closes the three verification items
that could only be observed, adds the release pipeline's UI leg, and turns the UI on at
`ui.taldro.com`.

**Files:**
- Create: `ui/web/playwright.config.ts`, `ui/web/e2e/smoke.spec.ts`, `ui/web/e2e/README.md`
- Create: `docs/superpowers/plans/2026-09-12-taldro-web/audit.md` (the written 34-operation audit)
- Modify: `.github/workflows/release.yml` (the UI image leg and its smoke test)
- Modify: `ui/web/package.json` (`test:e2e`), `.mise.toml` (`ui:e2e`)
- Modify: `docs/superpowers/specs/2026-09-10-taldro-api-design.md` (strike "There is no web UI in this version")
- Modify: `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` (record the UI in sections 3 and 6)
- Modify (k8s repo): `~/Sync/code/k8s/clusters/main-ha/apps/taldro-prod/application.yaml`
- Modify: whatever the responsive, dark-mode and keyboard passes turn up

**Interfaces:**
- Consumes: everything from tasks 1–11.
- Produces: `ui/web/e2e/smoke.spec.ts` (one Playwright flow behind `UI_E2E=1`); the `release.yml`
  `publish` job's UI image steps; the prod ArgoCD `ui:` block; the audit document.

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-12-hardening -b ui-12-hardening origin/main
cd .claude/worktrees/ui-12-hardening/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: The 34-operation audit against staging**

Write `docs/superpowers/plans/2026-09-12-taldro-web/audit.md` as a table with one row per
operation, filled in **from the devtools network log while performing each action in a browser** —
not from reading the code. Seed a dedicated inventory first so the audit is reproducible:

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…
INV="$(curl -sS -X POST "$API/inventories" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"name":"web-audit"}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"
echo "audit inventory: $INV"
```

Columns: **#**, **operationId**, **method and path as observed**, **the control pressed**, **status
observed**, **notes**. Every row must name a control a person pressed and a status a server
returned. A row whose evidence is "the code calls it" fails the audit.

The 34 rows, in the spec's order, with the control each one is reached by:

| # | operationId | Control |
|---|---|---|
| 1 | `login` | `/signin` → **Sign in** |
| 2 | `logout` | header → **Sign out** |
| 3 | `me` | any page load; `/account` |
| 4 | `register` | `/register` → **Create account** |
| 5 | `preview_invite` | `/invite/<code>` on load, signed out |
| 6 | `accept_invite` | `/invite/<code>` → **Join this inventory** |
| 7 | `list_inventories` | `/inventories`; the header switcher |
| 8 | `create_inventory` | `/inventories` → **Create** |
| 9 | `get_inventory` | any `/inv/<id>/…` load |
| 10 | `update_inventory` | `/inv/<id>/settings` → **Save** |
| 11 | `delete_inventory` | `/inv/<id>/settings` → **Delete inventory** |
| 12 | `list_items` | `/inv/<id>/items`; **Load more**; the search box; the move picker |
| 13 | `create_item` | `/inv/<id>/items/new` → **Create item** |
| 14 | `get_item` | `/inv/<id>/items/<id>` load |
| 15 | `update_item` | **Save**; **Move…**; **Move to the top level**; **Remove the photo** |
| 16 | `delete_item` | detail → **Move to trash** |
| 17 | `get_image` | the grid thumbnails and the detail hero |
| 18 | `list_trash` | `/inv/<id>/trash` load |
| 19 | `restore_item` | trash row → **Restore**; a trashed lookup hit → **Restore it** |
| 20 | `purge_item` | trash row → **Delete forever** |
| 21 | `purge_all` | `/inv/<id>/trash` → **Empty the trash** |
| 22 | `list_members` | `/inv/<id>/members` load |
| 23 | `update_member` | the per-row role select |
| 24 | `remove_member` | row → **Remove**; **Leave this inventory** |
| 25 | `list_invites` | `/inv/<id>/invites` load |
| 26 | `create_invite` | **Create invite** |
| 27 | `revoke_invite` | row → **Revoke** |
| 28 | `update_me` | `/account` → **Save** |
| 29 | `change_password` | `/account` → **Change password** |
| 30 | `delete_me` | `/account` → **Delete my account** (throwaway account only) |
| 31 | `list_tokens` | `/account/tokens` load |
| 32 | `revoke_token` | row → **Revoke** |
| 33 | `lookup_in_inventory` | `/inv/<id>/lookup` → **Look up** |
| 34 | `lookup_everywhere` | `/scan` → **Look up** |

Cross-check the count mechanically rather than by eye, so the audit cannot quietly be 33 rows:

```bash
python3 - <<'PY'
import json, re, pathlib
doc = json.load(open('api/openapi.json'))
ops = {o['operationId'] for p in doc['paths'].values() for m, o in p.items()
       if m in ('get', 'post', 'patch', 'put', 'delete')}
audit = pathlib.Path('docs/superpowers/plans/2026-09-12-taldro-web/audit.md').read_text()
covered = {o for o in ops if re.search(rf'`{re.escape(o)}`', audit)}
print(f'{len(ops)} operations, {len(covered)} in the audit')
missing = sorted(ops - covered)
assert not missing, f'missing from the audit: {missing}'
print('all operations are in the audit')
PY
```

Expected: `34 operations, 34 in the audit` then `all operations are in the audit`.

- [ ] **Step 3: The three observations that could not be reasoned about, and task 7's device gate**

**Verification item 2 — HEIC from iOS Safari.** On a real iPhone, Camera → Formats set to **High
Efficiency**, at `https://staging.ui.taldro.com`:

- take a photo through `<input capture>`, and
- pick an existing HEIC from the library — `capture="environment"` sends iOS Safari straight to
  the camera and the library is never offered, so delete that attribute on the `#photoFile` node
  in Safari's Web Inspector first (or use a dev build without it) and say which route was used.

Record, in the audit, exactly what happened for each: it either transcoded transparently and
uploaded a JPEG, or `createImageBitmap` threw and the picker showed the "Most Compatible" message.
Repeat with Formats set to **Most Compatible** as the control. Also check **Android Chrome**, which
should be uneventful, and record that it was.

**Verification item 3 — the proxy streams rather than buffers.** A 10 MiB body through a pod
limited to 128 Mi:

```bash
kubectl -n taldro-staging top pod -l app.kubernetes.io/component=ui
python3 - <<'PY' > /tmp/big.json
import base64, json, os
# ~10 MiB of incompressible bytes wrapped in a body shaped like an image write. The API will
# refuse it (not a JPEG or PNG) -- the point is what the *proxy* does while it passes through.
raw = os.urandom(10 * 1024 * 1024)
print(json.dumps({"name": "stream probe", "image": {"base64": base64.b64encode(raw).decode(), "mime": "image/jpeg"}}))
PY
# Watch the pod's memory in one shell while this runs in another.
curl -sS -X POST "https://staging.ui.taldro.com/api/v1/inventories/$INV/items" \
  -H "origin: https://staging.ui.taldro.com" -H 'content-type: application/json' \
  -b "__Host-taldro_session=$COOKIE" --data-binary @/tmp/big.json \
  -o /dev/null -w 'status %{http_code}, uploaded %{size_upload} bytes\n'
kubectl -n taldro-staging top pod -l app.kubernetes.io/component=ui
```

Expected: a 415 or 413 from the **API** (it is not a real image), and the UI pod's RSS **within a
few MiB of where it started** — certainly not up by 13 MiB. If memory tracks the body, the proxy is
buffering somewhere it should not be; find it before this task closes. Record both `top` readings.

**Verification item 6 — the camera under `Permissions-Policy`.** Already observed in task 11 step
8; re-confirm here on the second device and record it, because a policy refusal and a denied prompt
are the same error and only two devices make the distinction convincing.

**Task 7's device gate — the seven observations `07-photos.md` step 8 could not run.** Task 7 shipped
with step 8 (`docs/superpowers/plans/2026-09-12-taldro-web/07-photos.md:713`) still unticked: while it
was being built, staging ran `sha-52dc487` (task 5), so no deployment carried the photo UI, and the
only gate over the browser half of that change never ran. That half is `downscale()`'s worker arm,
`downscaleOnMainThread` and `downscale.worker.ts` — roughly 130 lines that jsdom cannot execute and no
unit test decodes a pixel of. Task 7's scripted probe did cover step 8 items **5** (the 304 on
`If-None-Match`), **8** (`413 payload_too_large` on an undownscaled 3000×3000 PNG) and **9** (the
`{"image":null}` round trip) live against the API, so those three are not repeated here. The seven
below are what is left, quoted verbatim from step 8. Run them against a deployment that actually
carries task 7 — check what is deployed first:

```bash
kubectl --context admin@k8s get deploy -n taldro-staging \
  -o custom-columns='NAME:.metadata.name,IMAGE:.spec.template.spec.containers[0].image'
```

and only then tick step 8 in `07-photos.md`.

On a phone browser at `https://staging.ui.taldro.com`:

- [ ] **step 8 item 1** — "Create an item, tap **Add a photo**, take a picture with the rear camera
  (the `capture` attribute should open it directly)."
- [ ] **step 8 item 2** — "Resizing the photo…" appears, then a preview. Press **Create item**.
- [ ] **step 8 item 3** — "Devtools (or the desktop, via the same account) → the item shows the photo."

On the desktop, with devtools → Network open:

- [ ] **step 8 item 4** — "Open the item. The request for `.../image?size=thumb&v=…` is a **200** the
  first time, carries `etag` and `Cache-Control: private, max-age=31536000, immutable`, and carries
  **no** `Authorization` header from the browser — the proxy adds it." Only the "no `Authorization`
  header from the browser" half is outstanding; the 200, the `etag` and the cache-control were
  established live by task 7's scripted probe.
- [ ] **step 8 item 6** — "In the Network panel, filter on `blob:` — **nothing**. Filter the initiator
  column for `createObjectURL` — nothing. Every image is a document-level `<img>` request."
- [ ] **step 8 item 7** — "Check the upload: the `POST`/`PATCH` payload's `image.base64` is a few
  hundred kilobytes, not several megabytes, and `image.mime` is `image/jpeg` even though the source
  may have been HEIC."
- [ ] **step 8 item 10** — "Reload: the photo is gone and the reserved box is there instead, with no
  layout shift."
- [ ] **step 8's HEIC observation**, which that brief says is not optional — "Either outcome is a valid
  result for this task; what is not valid is not having tried." It is **Verification item 2** at the
  top of this step, which already carries it in a fuller form (both routes into the picker, the Most
  Compatible control, Android Chrome). Running that item satisfies this one; record the result in the
  audit whichever way it goes.

- [ ] **Step 4: Responsive, dark mode, keyboard and screen reader**

Walk every one of the fifteen routes at **390 × 844** (a phone), **768 × 1024** and **1440 × 900**,
in light and dark, and fix what you find. The rules the spec fixes, restated as things to check:

- **No horizontal scroll at any width.** `document.documentElement.scrollWidth <= clientWidth` on
  every route at 390 px. Run it in the console rather than eyeballing it.
- **Touch targets at least 44 × 44 px** on the phone width. The tag chips' × buttons and the
  properties editor's row × buttons are the two that are easy to get wrong.
- **Tables become stacked rows** below 640 px — members, invites, tokens and trash all use
  `.rows`, so check each renders as a stack rather than clipping.
- **16 px minimum font size on every input**, or iOS Safari zooms the page when one is focused.
- **Contrast** at least 4.5:1 for text and 3:1 for UI boundaries, in both themes. Check each token
  pair from `tokens.css`, not each screen.
- **`prefers-reduced-motion`**: with it on, no transition or animation runs.
- **Keyboard only, no mouse, on every route**: Tab reaches every control in a sensible order, the
  skip link is first and works, `:focus-visible` is always visible, `Escape` closes every dialog,
  and no focus trap exists outside a `<dialog>`.
- **Focus on navigation**: after a route change, focus is on the new `<h1>` — press Tab
  immediately after navigating and confirm the next stop is inside the new page, not back at the
  header.
- **A screen reader on the three hardest surfaces**: the item detail form (field errors must be
  announced via `aria-describedby`), the trash confirm dialog (the typed-word requirement must be
  announced), and the toast region (one `role="status"`, announcements not interleaving). Orca or
  VoiceOver; note which was used.

Record each finding and its fix in the PR. "Nothing found" on a whole pass is a signal the pass was
not actually done.

- [ ] **Step 5: The Playwright smoke flow**

One flow, the shape of a real use: sign in → create an item with a photo → find it by its tag.
Behind a flag and **not** in the default CI job, because a browser download on a `maxRunners: 1`
scale set buys little over the MSW tests and costs minutes on every PR.

```ts
// ui/web/playwright.config.ts
import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  // Opt-in only: `UI_E2E=1 npm run test:e2e`. Without it there are zero tests and the command
  // is a no-op, which is what keeps it out of every other gate by accident.
  testIgnore: process.env.UI_E2E === '1' ? [] : ['**/*'],
  timeout: 60_000,
  retries: 0,
  use: {
    baseURL: process.env.UI_E2E_BASE_URL ?? 'https://staging.ui.taldro.com',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: devices['Desktop Chrome'] }],
})
```

```ts
// ui/web/e2e/smoke.spec.ts
import { expect, test } from '@playwright/test'

const email = process.env.UI_E2E_EMAIL ?? ''
const password = process.env.UI_E2E_PASSWORD ?? ''

test('sign in, create an item with a photo, find it by its tag', async ({ page }) => {
  test.skip(email === '' || password === '', 'UI_E2E_EMAIL and UI_E2E_PASSWORD are required')
  const tag = `e2e-${Date.now()}`

  await page.goto('/signin')
  await page.getByLabel(/email/i).fill(email)
  await page.getByLabel(/password/i).fill(password)
  await page.getByRole('button', { name: /sign in/i }).click()
  await expect(page).toHaveURL(/\/inventories|\/inv\//)

  // The invariant the whole session design exists for, asserted in a real browser.
  expect(await page.evaluate(() => document.cookie)).toBe('')

  await page.getByRole('link', { name: /new item/i }).click()
  await page.getByLabel(/^name/i).fill(`e2e widget ${tag}`)
  // A small real JPEG from the repository, so the downscale path runs rather than being stubbed.
  await page.getByLabel(/add a photo/i).setInputFiles('e2e/fixture.jpg')
  await expect(page.getByText(/resizing/i)).toBeHidden({ timeout: 20_000 })
  await page.getByLabel(/add a tag/i).fill(tag)
  await page.getByRole('button', { name: /^add$/i }).click()
  await page.getByRole('button', { name: /create item/i }).click()

  await expect(page.getByRole('heading', { name: `e2e widget ${tag}` })).toBeVisible()
  await expect(page.getByAltText(`e2e widget ${tag}`)).toBeVisible()

  await page.getByRole('link', { name: /look up/i }).click()
  await page.getByLabel(/^tag/i).fill(tag)
  await page.getByRole('button', { name: /look up/i }).click()
  await expect(page.getByRole('link', { name: `e2e widget ${tag}` })).toBeVisible()

  // Leave nothing behind.
  await page.getByRole('link', { name: `e2e widget ${tag}` }).click()
  await page.getByRole('button', { name: /move to trash/i }).click()
  await page.getByLabel(/type .* to confirm/i).fill(`e2e widget ${tag}`)
  await page.getByRole('button', { name: /^move to trash$/i }).click()
  await page.getByRole('link', { name: /trash/i }).click()
  await page.getByRole('button', { name: /empty the trash/i }).click()
  await page.getByLabel(/type empty to confirm/i).fill('empty')
  await page.getByRole('button', { name: /^empty the trash$/i }).click()
})
```

Add `"test:e2e": "playwright test"` to `package.json`, `@playwright/test` to `devDependencies`, a
small `e2e/fixture.jpg`, and a mise task:

```toml
[tasks."ui:e2e"]
description = "Playwright smoke flow against staging (needs UI_E2E=1 and credentials)"
dir = "ui/web"
env = { UI_E2E = "1" }
run = "npx playwright test"
```

`ui/web/e2e/README.md` says how to run it, that credentials come from the Bitwarden item "taldro
staging seed owner", and that it is deliberately not in CI.

- [ ] **Step 6: The release pipeline's UI leg**

Add to `.github/workflows/release.yml`'s `publish` job, **before** the `Package and push the
release chart` step, so no chart is published naming a UI tag that does not exist:

```yaml
      - uses: docker/build-push-action@10e90e3645eae34f1e60eeb005ba3a3d33f178e8 # v6.19.2
        with:
          context: .
          file: deploy/Dockerfile.ui
          push: true
          platforms: linux/amd64
          tags: ${{ env.UI_IMAGE }}:${{ needs.release-please.outputs.tag_name }}
          build-args: TALDRO_VERSION=${{ needs.release-please.outputs.tag_name }}
          cache-from: type=gha,scope=taldro-ui
          cache-to: type=gha,scope=taldro-ui,mode=max
          provenance: false
      # Mirrors the API's smoke test: pull back what was pushed and ask it what it is. If the
      # build arg stops reaching the binary the release fails here rather than shipping an image
      # that lies about its own version.
      - name: Smoke-test the published UI image
        run: |
          docker run --rm "${UI_IMAGE}:${TAG}" --version | grep -Fqx "taldro-ui ${TAG}"
          echo "published ui image reports ${TAG}"
          docker run -d --name ui-smoke -p 18080:8080 \
            -e TALDRO_UI_API_URL=http://127.0.0.1:1 \
            -e TALDRO_UI_PUBLIC_ORIGIN=http://localhost:18080 \
            -e TALDRO_UI_COOKIE_KEY="$(head -c 64 /dev/urandom | base64 -w0)" \
            "${UI_IMAGE}:${TAG}"
          for i in $(seq 1 30); do curl -fsS http://localhost:18080/healthz >/dev/null && break; sleep 1; done
          curl -fsS http://localhost:18080/healthz | grep -Fq "taldro-ui ${TAG}"
          # The bundle is really embedded: a shell-less distroless image cannot tell us any
          # other way, and an empty ui/web/dist would otherwise ship silently.
          curl -fsS http://localhost:18080/ | grep -Fq '<div id="root">'
          # The security headers are present, which is the one thing no unit test can prove
          # about the shipped artefact.
          curl -fsSI http://localhost:18080/ | grep -Fqi 'content-security-policy:'
          curl -fsSI http://localhost:18080/ | grep -Fqi 'x-content-type-options: nosniff'
          docker rm -f ui-smoke
        env:
          TAG: ${{ needs.release-please.outputs.tag_name }}
```

and add `UI_IMAGE: ghcr.io/schaurian/taldro-ui` to `release.yml`'s top-level `env:`.

```bash
mise run --skip-tools workflows:lint
```

- [ ] **Step 7: The specs**

In `docs/superpowers/specs/2026-09-10-taldro-api-design.md`, section 1, replace:

> The first client is a Kotlin Multiplatform app (Android first, iOS later).
> There is no web UI in this version.

with:

> The first client is a Kotlin Multiplatform app (Android first, iOS later). A
> web UI was added on 2026-09-12: a React SPA served by a separate `ui`
> container that reverse-proxies `/api/v1/**` same-origin and swaps an
> httpOnly cookie for the bearer, so the API itself is unchanged by it. See
> `docs/superpowers/specs/2026-09-12-taldro-web-design.md`.

and in the "Explicitly out of scope for v1" list immediately below it, replace `web UI, ` with
nothing and add a trailing sentence:

> CORS stays out of scope, and deliberately: the web UI is same-origin behind
> its own proxy for the reason recorded in section 15 of the web design.

In `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md`:

- Section 3, `ci.yml`: add the `ui` job to the job list, and the `ui` output to the `changes`
  job's areas.
- Section 3, `build.yml`: add `ui-image`, and that `chart` gates on both images so one
  `appVersion` can name both.
- Section 3, `release.yml`: add the UI image build and its `--version` plus CSP smoke test.
- Section 6, the environments table: add the UI host row (`staging.ui.taldro.com` /
  `ui.taldro.com`) and note that the two reserved `ui` DNS records now have Ingresses.
- Section 6, "Secrets in the k8s repository": add `TALDRO_UI_COOKIE_KEY` to the
  `taldro-staging` / `taldro-prod` row's key list.
- Section 6, "Helm chart": note the second workload, `ui.enabled: false` by default, and the
  `chart-lint.sh` golden that proves the API-only render is unchanged.

- [ ] **Step 8: The production cutover**

**Only after** steps 2–7 are done and the audit shows all 34 exercised on staging.

First confirm the guard is doing its job — that the released chart renders exactly today's
API-only objects when the flag is off, which is what has kept prod safe throughout:

```bash
mise run chart:lint
```

Then release, and only then turn prod on. The order matters: the `ui:` block names an image tag
that must already exist in the registry.

```bash
# 1. Merge the release-please PR. That builds and pushes ghcr.io/schaurian/taldro-ui:vX.Y.Z
#    alongside the API image and publishes the `taldro` chart with appVersion vX.Y.Z.
# 2. Confirm both images carry the tag before touching prod's values:
TAG=vX.Y.Z
docker manifest inspect "ghcr.io/schaurian/taldro-api:$TAG" >/dev/null && echo "api image ok"
docker manifest inspect "ghcr.io/schaurian/taldro-ui:$TAG" >/dev/null && echo "ui image ok"
```

Then add the `ui:` block to `~/Sync/code/k8s/clusters/main-ha/apps/taldro-prod/application.yaml`'s
raw `values:` string — the same shape as staging's, with `ui.taldro.com` and
`taldro-prod-ui-tls`:

```yaml
        ui:
          enabled: true
          config:
            publicOrigin: https://ui.taldro.com
          ingress:
            enabled: true
            className: traefik
            annotations:
              traefik.ingress.kubernetes.io/router.entrypoints: websecure
              cert-manager.io/cluster-issuer: letsencrypt-prod
            hosts:
              - host: ui.taldro.com
                paths:
                  - path: /
                    pathType: Prefix
            tls:
              - hosts:
                  - ui.taldro.com
                secretName: taldro-prod-ui-tls
```

```bash
cd ~/Sync/code/k8s
git pull --ff-only
$EDITOR clusters/main-ha/apps/taldro-prod/application.yaml
git add clusters/main-ha/apps/taldro-prod/application.yaml
git commit -m "feat(taldro): enable the web UI on ui.taldro.com"
git push
cd -
```

Wait for ArgoCD (~75 s after the push, per the rollback rehearsal recorded in that file), then:

```bash
kubectl -n taldro-prod get deploy taldro-prod-ui -o jsonpath='{.spec.template.spec.containers[0].image}{"\n"}'
kubectl -n taldro-prod get certificate taldro-prod-ui-tls
kubectl -n taldro-prod get networkpolicy
curl -sSI https://ui.taldro.com/ | head -1
curl -sS https://ui.taldro.com/healthz
curl -sS -o /dev/null -w '%{http_code}\n' https://ui.taldro.com/api/v1/me
# The operational routes must NOT be reachable on the UI host.
for p in /docs /metrics /openapi.json /readyz; do
  printf '%s -> ' "$p"
  curl -sS -o /dev/null -w '%{content_type}\n' "https://ui.taldro.com$p"
done
# The API host is unchanged, which is what the Android app depends on.
curl -sS -o /dev/null -w 'api.taldro.com/readyz: %{http_code}\n' https://api.taldro.com/readyz
```

Expected: the image is `ghcr.io/schaurian/taldro-ui:vX.Y.Z` and the same tag as the API
Deployment's; the Certificate is `READY: True`; **four** NetworkPolicies; `HTTP/2 200`;
`ok taldro-ui vX.Y.Z`; `401`; each operational path answering `text/html` (the SPA shell, i.e. not
proxied); and `api.taldro.com/readyz: 200`.

Then sign in at `https://ui.taldro.com` with a real account and walk one item end to end: create,
photograph, tag, find by tag, trash, restore. Confirm `document.cookie` is empty, the cookie is
HttpOnly+Secure+SameSite=Strict, and the CSP header is present.

Roll back, if it comes to that, the way the runbook already says: pin `targetRevision` to the
previous chart version and push, or — a smaller hammer that exists only because of this design —
set `ui.enabled: false` in prod's values, which removes the UI workload and leaves the API
untouched.

- [ ] **Step 9: Gate**

```bash
mise run ui:check
mise run chart:lint
mise run --skip-tools workflows:lint
UI_E2E=1 UI_E2E_EMAIL=… UI_E2E_PASSWORD=… mise run ui:e2e
python3 - <<'PY'
import json, re, pathlib
doc = json.load(open('api/openapi.json'))
ops = {o['operationId'] for p in doc['paths'].values() for m, o in p.items()
       if m in ('get','post','patch','put','delete')}
audit = pathlib.Path('docs/superpowers/plans/2026-09-12-taldro-web/audit.md').read_text()
missing = sorted(o for o in ops if not re.search(rf'`{re.escape(o)}`', audit))
assert not missing, missing
print(f'audit covers all {len(ops)} operations')
PY
grep -rn 'createObjectURL\|sessionStorage' ui/web/src || echo "no object URLs, no session storage"
```

Expected: everything green, `1 passed` from Playwright, `audit covers all 34 operations`, and the
grep's "good" line.

The task — and the plan — is done when `https://ui.taldro.com` is live with a valid certificate,
the audit table shows all 34 operations exercised against staging with observed status codes, and
`api.taldro.com` plus the Android app are demonstrably unaffected.

## Plan defects found

1. **The prod `ui:` block must land *after* the release, not before.** ArgoCD resolves prod's chart
   from the registry and the UI Deployment's image tag comes from the chart's `appVersion`. Adding
   `ui.enabled: true` to prod's values before a release that pushed a `taldro-ui:vX.Y.Z` image
   would produce a Deployment referencing a tag that does not exist — `ImagePullBackOff` on a
   healthy cluster, with `selfHeal` retrying it for ever. Step 8 checks both manifests exist first.
2. **`release.yml` has no `UI_IMAGE` in its `env:`.** `build.yml` gained one in task 1;
   `release.yml` is a separate workflow with its own `env:` block and does not inherit it. Missing
   it makes the tag `:vX.Y.Z` with an empty repository, which pushes to a name nobody owns.
3. **The release smoke test needs a cookie key.** Task 2 made `TALDRO_UI_COOKIE_KEY` required at
   startup, so the `docker run` in the smoke step must supply one — a throwaway from
   `/dev/urandom` is right here, since the container is discarded seconds later.
4. **Playwright must be inert without the flag.** A `testIgnore` that does not depend on `UI_E2E`
   would make `npx playwright test` try to run against staging from any machine that happens to
   have the package installed, including a CI job that only meant to lint. The config ignores every
   file unless the flag is set, so the default is zero tests rather than a failed connection.
5. **The streaming check needs a body the API will reject.** Sending a real 10 MiB JPEG would
   succeed and store it, which is a different measurement (and litter). Random bytes labelled as an
   image are refused by the sniffer with a 415 — after traversing the proxy in full, which is
   exactly what the measurement is about.
