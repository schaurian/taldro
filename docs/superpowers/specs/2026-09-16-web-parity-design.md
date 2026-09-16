# Web parity pass (redesign step 9)

Design, 2026-09-16. Roadmap issue #143. Bounded: no new features, no new endpoints.

## Goal
Every screen, state and action the Android app has after redesign steps 1–8 exists on the web with the same
wording, order and behaviour, adapted only where a mouse and a wide screen genuinely differ from a phone.

## Method
1. **Inventory of surfaces.** A table in `docs/superpowers/specs/web-parity-checklist.md`, one row per Android
   surface → web counterpart: home, browse (list and cards, scope buttons, sort/view chips, pick mode and pick bar,
   breadcrumb), item (header, count control, number badge, photo, locate row, actions), resolve sheet (every
   `Resolution` arm: here, elsewhere, several, unknown, retired, trashed), create (panel and sheet variants, number
   field and helper), move, trash (list, restore, purge, empty), settings (inventory name, numbering block, people,
   invites, tokens, account), status bar / banners, error copy.
2. **Per row, four checks:** wording (identical strings — the web keeps its own catalogue until #142, so the
   Android copy tables are the reference), states (empty, loading, error, disabled), action order and primary
   action, dark theme.
3. **Fix in groups**, one PR each: home + browse; item + resolve; create + move + trash; settings + people + account.
   Each PR carries side-by-side screenshots (Android light/dark next to web light/dark) for every row it touches.
4. **Adversary pass** at the end lists any remaining divergence with the row it belongs to; the owner decides
   whether a remaining difference is intentional (recorded in the checklist as *intentional: <reason>*).

## Rules
- Behaviour is decided by the Android implementation; if the web is better somewhere, that becomes an Android
  issue, not a web exception.
- No new components without an Android counterpart. Keyboard equivalents for every gesture (long-press → context
  menu button, swipe → visible button).
- The shared error-code table (`ERROR_CODES`) is the single source for error copy on the web.

## Done when
The checklist has no open rows; screenshots exist for every row; the adversary report is empty or every entry is
marked intentional.
