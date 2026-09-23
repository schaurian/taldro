# Find by photo on the web — captures

Issue #342, PR F3. Six surfaces, light and dark, from the production bundle with fixture
responses. No API, no account, no server and no provider: `ui/web/scripts/find-screenshots.mjs`
fulfils every `/api/v1/**` request itself and throws on one it was not expecting, so a
half-loaded screen cannot be captured, and no AI action is spent to produce any of these.

The photograph in FP02–FP06 is drawn in the browser — a canvas, encoded as a JPEG and handed to
the file input — so the picker runs its real resize over real bytes and the preview in the frame
is the `data:` URL the request body would have been built from. No binary fixture lives in the
repository, and no object URL is created anywhere (the CSP forbids `blob:` in `img-src`, and
ESLint forbids `URL.createObjectURL`).

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
PLAYWRIGHT_MODULE=<a playwright entry> node scripts/find-screenshots.mjs
```

`--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
resolves to `::1` only, while the script's `BASE` is an IPv4 address. Playwright is deliberately
not a dependency of this package, so `PLAYWRIGHT_MODULE` points at a checkout that has it; a
`playwright-core` entry reached by path is CommonJS, and the script unwraps `.default` for that.

Every shot is **full-page**: each of these surfaces has to show the tag form above it and the
answer below, and no viewport holds both.

| Capture | Screen | What it has to show |
|---|---|---|
| `FP01-web-{light,dark}.png` | `/inv/{inv}/lookup` | The tag form, and under it **AI photo** with its one-line hint. The option, closed. |
| `FP02-web-{light,dark}.png` | the find working | The photograph on screen and the action reading "Looking for it in this inventory…", disabled while it is in flight. |
| `FP03-web-{light,dark}.png` | `sure` | "Found with AI", **Looks like: Bohrmaschine**, one row with its number and its place, **Not it?** closed over the other two, and the way forward. |
| `FP04-web-{light,dark}.png` | not sure | **Could be one of these**, two rows in the API's order, the list named "Things this could be", no claim about any of them. |
| `FP05-web-{light,dark}.png` | nothing | **Nothing you have matches** and "Nothing in this inventory is close to Espressomaschine." — the drafted name, so the person can tell a bad photograph from a missing item — with **Create it from this photo**. |
| `FP06-web-{light,dark}.png` | a refusal | The plan's own sentence where the action is, in the `pending` colour with **See your plan** and the request id — an explanation, not a failure. |

In `FP06` the counter beside the action still reads "12 free AI actions left" while the notice
says the plan has none: the script answers `GET /me/ai` from one fixture and never changes it,
where the app re-reads that endpoint after every find (`useFindByPhoto`'s `onSettled`). The two
lines disagree in the capture and cannot in the app.

The Android half of these rows (`FP0*-android-*.png`) belongs to PR F4/F5, which mirrors the same
six surfaces from `FindPanel.kt`; the parity rows comparing the two are written there.
