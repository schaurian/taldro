# Plans and capacity on the web — captures

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.** The plan surfaces this describes were
> removed (migration `0027_drop_paid_plans`). Kept as history.

Twenty-one surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server, and no real key: `ui/web/scripts/plans-screenshots.mjs` fulfils every
`/api/v1/**` request itself and throws on one it was not expecting, so a half-loaded screen
cannot be captured. The key typed in PL06 is a key's shape and nothing more.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5186 --strictPort --host 127.0.0.1 &
PLAYWRIGHT_MODULE=<a playwright entry> BASE=http://127.0.0.1:5186 node scripts/plans-screenshots.mjs
```

`--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
resolves to `::1` only, while the script's `BASE` is an IPv4 address. Playwright is deliberately
not a dependency of this package, so `PLAYWRIGHT_MODULE` points at a checkout that has it; a
`playwright-core` entry reached by path is CommonJS, and the script unwraps `.default` for that.

Every shot is **full-page**, and the script scrolls back to the top before it shoots: a click on a
control far down a long form (PL10) otherwise leaves the sticky header and the inventory nav
painted across the middle of the picture. Dates are relative to the day of the capture.

| Capture | Screen | What it has to show |
|---|---|---|
| `PL01-web-{light,dark}.png` | `/account/plan`, Free | "Free, for personal use"; "1 204 of 2 000 items" with a bar; no Seats, no AI; **Enter a plan key** with the free hint. |
| `PL02-web-{light,dark}.png` | `/account/plan`, Teams | "Licensed to Acme GmbH — Teams, 8 seats"; seats, items at 92 %, "1 741 AI actions left until …"; one key held with **Remove key…**; the renewal hint. |
| `PL03-web-{light,dark}.png` | `/account/plan`, in grace | "— expired, grace until …"; "it renews when the invoice is paid"; no "until" on the AI line. |
| `PL04-web-{light,dark}.png` | `/account/plan`, lapsed | "Free, for personal use"; "Acme GmbH’s plan expired on …"; what changed; the key "(expired)". |
| `PL05-web-{light,dark}.png` | `/account/plan`, over the limit | The bar full and the read-only warning: nothing deleted, export works. |
| `PL06-web-{light,dark}.png` | `/account/plan`, a claimed key | "This key is already in use by another account. …", the key still in the field. |
| `PL07-web-{light,dark}.png` | `/account/plan`, removing a key | "Remove this plan key?" and the body that says it can be pasted back. |
| `PL08-web-{light,dark}.png` | `/account/plan`, instance mode | The operator's note; no field, no keys. |
| `PL09-web-{light,dark}.png` | `/account` | The **Plan** card: the About line and **Plan details and key**, above the AI card counting the plan's actions. |
| `PL10-web-{light,dark}.png` | `/inv/{inv}/items/new`, refused | "No room for more items: …" where the create is, **See your plan**, the request id, the form still filled. |
| `PL11-web-{light,dark}.png` | `/inv/{inv}/ask`, spent | "No AI actions left until …" where the counter stands. |
| `PL12-web-{light,dark}.png` | `/invite/{code}`, refused | The joiner's seat sentence where **Join this inventory** is, with the request id and **no** link to a plan that is not theirs. |
| `PL13-web-{light,dark}.png` | `/register?invite=`, refused | The registrant's seat sentence: the invite cannot be used and no account was created. No link. |
| `PL14-web-{light,dark}.png` | `/inv/{inv}/members`, refused | The owner's seat sentence with its numbers, "(8 of 8)", above the rows; the role select unchanged. No link. |
| `PL15-web-{light,dark}.png` | `/inventories`, import refused | The import's own sentence — "This archive holds 1 500 items, and your plan allows 2 000 with 1 204 already in use." — with `NOTHING_KEPT` appended, **See your plan** and the request id, in the import panel where the file was chosen. The plan's notice, not a red alert: the archive is fine, the plan said no. |
| `PL16-web-{light,dark}.png` | `/inv/{inv}/items/new` | The covering plan's count beside **Draft from photo**: "1 741 AI actions left until …" (`/me/ai?inventory=`). |
| `PL17-web-{light,dark}.png` | `/inv/{inv}/items/new`, lapsed | "The plan that paid for AI here has expired, so AI is paused." and **Draft from photo** disabled. |
| `PL18-web-{light,dark}.png` | `/inv/{inv}/items/new`, seats | "Every AI seat on this plan is taken by someone else." |
| `PL19-web-{light,dark}.png` | `/inv/{inv}/ask`, no AI | "The plan covering this inventory does not include AI." |
| `PL20-web-{light,dark}.png` | `/account`, lapsed | The Plan card and the AI card agreeing: "Acme GmbH’s plan expired on …" and "Your plan has expired, so AI is paused." |
| `PL21-web-{light,dark}.png` | `/account`, a plan with no AI | "Licensed to Acme GmbH — Teams, 8 seats" and "Your plan does not include AI." |

The account card asks `GET /me/ai` without a parameter and every surface inside an inventory asks
`?inventory=<id>`; the script answers the two separately (`myAi` and `myAiHere`), which is what
makes PL09/PL20/PL21 and PL16–PL19 able to disagree.

The Android lane captures the same surfaces with the same strings; the table they share is decided
question 1 of `docs/superpowers/plans/2026-09-21-plans-web.md`.

Deliberately not captured: a Home plan's seat line and the not-yet-valid state — both pinned in
`copy.test.ts`; the `501` window (`Plans are not available on this server yet.`), which no server
this lane can reach still answers — it is pinned by `PlanPage.test.tsx` and stays for a newer
client talking to a 0.13.0-or-older self-hosted server.
