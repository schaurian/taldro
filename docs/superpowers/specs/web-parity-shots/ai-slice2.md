# AI slice 2 on the web — captures

Four surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server, no AI action spent: `ui/web/scripts/ai-ask-screenshots.mjs` fulfils every
`/api/v1/**` request itself and throws on one it was not expecting, so a half-loaded screen
cannot be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
PLAYWRIGHT_MODULE=<a playwright-core entry> node scripts/ai-ask-screenshots.mjs
```

`--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
resolves to `::1` only, while the script's `BASE` is an IPv4 address. Playwright is deliberately
not a dependency of this package, so `PLAYWRIGHT_MODULE` points at a checkout that has it; a
`playwright-core` entry reached by path is CommonJS, and the script unwraps `.default` for that.

Every shot is **full-page**: each of these surfaces has to show both its top (the heading, the
conversation) and its bottom (the thread list and its privacy paragraph, or the by-meaning
section under the grid), and no viewport holds both.

| Capture | Screen | What it has to show |
|---|---|---|
| `AI04-web-{light,dark}.png` | `/inv/{inv}/ask` | A fresh conversation: the empty-conversation line, the labelled question box with its placeholder, **Ask** with "12 free AI actions left", "Earlier conversations" with two rows each carrying a "Last used …" line and a **Delete this conversation**, the privacy paragraph (which contains **no digits**), and **Delete all conversations**. |
| `AI05-web-{light,dark}.png` | `/inv/{inv}/ask`, after a question | The question under "You" in its own panel, the answer under "taldro" with its line break intact, and the two items the answer cited as links. **No button anywhere inside the conversation** — the chat performs no actions. |
| `AI06-web-{light,dark}.png` | `/inv/{inv}/ask`, after a `502 bad_gateway` | "No answer this time", **the question still in the box**, and a page that is still usable. |
| `AI07-web-{light,dark}.png` | `/inv/{inv}/items?q=something to make holes` | A term with no word match at all, and "Also matching by meaning" beneath the (empty) grid, with "matched by meaning" under every card. The "Nothing matches" empty state is correctly absent: it gives way whenever the meaning section has hits. |

The Android lane captures the same surfaces with the same strings; the two sets are meant to be
read side by side, and the wording table they share is in
`docs/superpowers/plans/2026-09-18-ai-slice2-web.md`.

The inventory nav in these captures carries the Android words — **Ask taldro**, **Inventory
settings**, **People**, **Invite codes**.

Deliberately not captured, because they are not built in this slice:
- Any microphone or spoken-answer control. The web ships typing only in this release, and a test
  asserts no string in `ai/copy.ts` mentions voice, a microphone or speaking.
- A conversation whose cited items the server hydrated to **nothing** — every item since deleted,
  trashed or moved out of reach. That draws no links, and it is a state rather than a surface.
