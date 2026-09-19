# AI slice 1 on the web — captures

Three surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server: `ui/web/scripts/ai-screenshots.mjs` fulfils every `/api/v1/**` request itself
and throws on one it was not expecting, so a half-loaded screen cannot be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
PLAYWRIGHT_MODULE=<a playwright-core entry> node scripts/ai-screenshots.mjs
```

`--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
resolves to `::1` only, while the script's `BASE` is an IPv4 address. Playwright is deliberately
not a dependency of this package, so `PLAYWRIGHT_MODULE` points at a checkout that has it; a
`playwright-core` entry reached by path is CommonJS, and the script unwraps `.default` for that.

The photograph is drawn in the page on a `<canvas>` rather than shipped as a binary: the picker's
own downscaler has to be able to decode it, and it is handed to the file input through a
`DataTransfer`. `URL.createObjectURL` is banned in this app and a capture script must not be the
one place it reappears.

| Capture | Screen | What it has to show |
|---|---|---|
| `AI01-web-{light,dark}.png` | `/account` | The **AI** card: the switch "Draft items from photos automatically" on, "12 free AI actions left", and the privacy paragraph ending "Provider: Anthropic." No "generic model" label — this server is not a generic one. The heading and the counter are slice 2's wording: one question is one AI action against the same allowance a draft spends, so the line names neither. |
| `AI02-web-{light,dark}.png` | `/inv/{inv}/items/new`, after an automatic draft | Every drafted field carrying the word "drafted" under its label — name, description and all six properties including `serial`; the photo; "Draft from photo" with the counter beside it; and the three suggested tags **offered** as `tool`, `power`, `cordless` buttons under "Suggested:", none of them applied. Quantity is still 1 and the number is still empty: a draft proposes neither. |
| `AI03-web-{light,dark}.png` | `/inv/{inv}/items/new`, after a `502 bad_gateway` | The single line "No draft this time", the photo still attached, and a form that is still usable. |

`AI01` and `AI03` scroll their subject into the frame before the shot — the AI card sits below the
password card, and the failure line below the photo — and `AI02` is a **full-page** capture,
because no viewport holds both the marks at the top of the form and the suggestions at the bottom.

The Android lane captures the same three surfaces with the same strings; the two sets are meant to
be read side by side.

Deliberately not captured, because they are not built in this slice: the ask-taldro chat
(`ai.ask` is `false` in this release), and any AI on the item **detail** form.

**Re-captured 2026-09-19** (AI slice 2's capture task): the counter now reads *actions* rather
than *drafts*, the card's heading is `AI`, and `AI02`/`AI03` carry the inventory nav's Android
words — **People**, **Invite codes**, **Inventory settings**. The script's `server` fixture also
gained `smart_search`, which `AiInfo` has required since slice 2.
