# Import: the manifest first, the photographs after it — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **Lane rule — read before dispatching.** Five PRs, at most three build lanes at once. **PR 1** (the contract) runs alone. **PR 2** (web) and **PR 3** (Android) start the moment PR 1 is merged and run in parallel. **PR 4** (the API's cap) is built in parallel with them by the API lane but **merges only after PR 2 and PR 3 are both merged**, because it refuses the archive the clients on `main` send until then. **PR 5** (proxy and chart) is lane B's second PR, after PR 2 and PR 3. The Traefik change is a merge request in the k8s repository, after the release that ships PR 4 and PR 5 is running on prod. PR 1 and PR 4 regenerate `api/openapi.json`, `ui/web/src/api/schema.d.ts` and the Kotlin client; no other lane regenerates them.

**Goal:** Issue #281, owner decision of 2026-09-21. The import ceiling goes **down**, not up. `POST /api/v1/inventories/import` takes an export archive holding `inventory.json` alone, capped at 12 MiB — a measured multiple of the largest realistic Teams manifest, not a guess — and still creates the inventory and every item in one transaction, all or nothing. It answers with the map from the archive's item ids to the new ones. Each photograph then goes over the existing per-item image route, `PATCH /inventories/{inv}/items/{id}` with `image`, one request per photograph, under that route's own limits. The clients drive the loop, and it is resumable: every run first asks the server which items already have their photograph and skips them, so a dropped connection costs a retry, not a restart, and a closed tab or app is continued later with the same file. "All or nothing" holds for the inventory and its items; the client says how many photographs arrived, and how many did not and why. An inventory of any size restores, one photograph at a time, while no single request is ever large again — which is what lets the UI proxy's 100 MiB import path and the edge's 660 s read timeout go back to their defaults.

**Architecture:** The API change is a narrowing. PR 1 adds `ids` to `ImportSummary` (filled from the `BTreeMap` the replay already builds) and stops refusing a manifest whose photographs the archive does not carry, so the new clients work against `main` before anything is refused. PR 4 then lowers `import::MAX_IMPORT_BYTES` to 12 MiB, makes the census refuse any `images/` entry with a sentence that says what to do instead, deletes the photograph replay (`replay::photos`, `Census.images`, `MAX_IMPORT_ENTRIES`, `MAX_TOTAL_UNCOMPRESSED`, `ImportSummary.photos`), and splits the retired numbers into their own replay step so the all-or-nothing test has a failure point after every item row exists. The spool, the census, the manifest parser, the slot, the cooldown, the item-limit hook and the one transaction stay exactly as they are. The web gets `ui/web/src/lib/zip.ts` — a central-directory reader over `Blob.slice` (ZIP64 included) and a one-entry writer over `CompressionStream`, no dependency — plus `importArchive.ts` (read an export, refuse a file that cannot be imported before the cooldown is spent), `photoLoop.ts` (the plan, the loop, the verdicts), `pendingPhotos.ts` (the resume record) and a rewritten `ImportPanel`. Android gets an `ExportArchives` seam (`java.util.zip` on Android, a stub on iOS), `PhotoLoop` and `PendingPhotosStore` in `repo/`, an `ImportResume` platform store, and the photo phase on `InventoriesViewModel` and `ImportBlock`. `ui/server` loses its import body ceiling but keeps the import deadline; the chart loses `ui.config.maxImportBytes`.

**Tech Stack:** Rust 2024 (toolchain 1.94.1), axum 0.8, sqlx 0.8, utoipa 5, `async_zip` 0.0.19 (seek reader, already in the tree), `zip` 3 (dev, the independent implementation tests build fixtures with). Web: React 19, TanStack Router 1.133, TanStack Query 5, Mantine 8, `openapi-fetch` 0.14.1, vitest 3 + msw 2 + jsdom 27; `CompressionStream`/`DecompressionStream` (`deflate-raw`) and `DataView.getBigUint64` from the platform — **no new npm dependency**. App: Kotlin Multiplatform, Compose Multiplatform, Ktor, kotlinx.serialization, `java.util.zip` (Android), Maestro. Chart: Helm 3. Cluster edge: Traefik v3.7.10 (k8s repository).

**Spec:** Issue #281 and its 2026-09-21 owner comment are the scope. `docs/superpowers/specs/2026-09-16-export-design.md` is the archive format (`inventory.json` version 1 first, `images/<item id>.<jpg|png|webp>` after it, ZIP64 when large). `docs/superpowers/plans/2026-09-18-import.md` is the import as built — its decided questions 5 and 6 (the 100 MiB cap, the spool), 7 (the manifest first), 12 (trashed items arrive trashed) and 14 (strictness both ways) are the ones this plan changes, and it says so in its own decided questions. `docs/strategy/2026-09-18-pricing-and-licence.md` gives the item limits the measurement is sized for (2 000 on Free and Home, 20 000 on Teams). CLAUDE.md, *How lanes work*, is the process.

## Coordinator rulings

## Global Constraints

- **Contract first.** **PR 1** is the contract: `ImportSummary.ids`, the operation's new descriptions, the regenerated `api/openapi.json`, `ui/web/src/api/schema.d.ts` and the Kotlin client, and the one fake that builds an `ImportSummary` for the Android tests. The route is already live, so the contract does not answer `501`: it answers the id map for real (one field, filled from a map the handler already holds) and tolerates an archive of `inventory.json` alone (decided question 14). PR 2 and PR 3 start from PR 1 and work against `main`'s real server, not only against fakes.
- **All or nothing for the inventory and its items.** One transaction for the inventory, every item, its tags, its number, the retired numbers and the trash. A failure anywhere in it leaves no inventory and no row. Photographs are outside it by design and say so: the clients report arrived / not arrived / why.
- **The server keeps no import state.** No session table, no pending-photo rows. The id map is answered once; the image state is read from `GET /inventories/{inv}/items` on every run; the resume record lives on the device (decided question 5).
- **No new dependency** on any side. The web's zip reader and writer are ~250 lines over platform streams; Android uses `java.util.zip`; the API already has `async_zip` and `zip`.
- **Mutations.** Every rule ships with a test that fails when the rule is removed, and every task names the mutation and quotes the assertion it breaks. Per PR the lane **runs the ones marked MUST-RUN** — listed per PR below — batched into one script and one build-host call (apply, run the named test, record red or green, revert, next), and lists the rest in the PR body as "not run". The web and the app have no nightly mutation net, so their lists are the generous ones.
- **The emulator runs once per PR, for the affected flows only, at the end of the PR's work.** PR 3: flow `23-import`. PR 4: flow `23-import` once against staging after its merge deploys (Task 17). No other PR touches the app.
- **Nothing heavy runs on the workstation.** Every `cargo`, `gradle`, `npm` and `vitest` gate runs on the build host on the exact pushed commit: `git push`, then `w0-build <branch> '<command>; echo "EXIT=$?"'`, and read both the `sha` line `w0-build` prints and the `EXIT=` line. Never pipe a gate through `tail`. Formatting is `w0-fmt <git-ref> <path>… | git apply`. Only `git`, `helm`, `jq`, `curl`, `python3` one-offs and editors run locally.
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` must list only the paths the PR's tasks name; anything else is removed from the branch first.
- **Builders do not dispatch subagents.** A lane does its own reading, its own gates and its own mutation batch.
- `cargo sqlx prepare` after any `sqlx::query!` change; commit `api/.sqlx/`. `mise run api:openapi`, then `mise run ui:client` and `mise run app:client`, after any DTO or operation change; commit all three artefacts in the same commit as the change.
- **One adversary pass on the merged work before the release that ships it** (Task 18). Import is a data-integrity and a security boundary; green CI and green mutations have already missed one account takeover in this project.
- Five PRs against `main` with conventional titles, squash merge, the merge gate `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the **foreground**, each leaving `main` green and deployable.

## The measurement

Run on 2026-09-21 by the planner (a Python script generating `inventory.json` exactly as `export::archive::write` emits it — compact JSON, `serde_json::to_vec` — and zipping it with Deflate at level 6, the default of `async_zip`, `java.util.zip` and `CompressionStream`). Two item shapes, two kinds of text:

- **typical** — a household item: a 28-character name, 0–120 characters of description, 0–2 properties, 0–2 tags, a number, a parent, a photograph on half of them.
- **generous** — the fullest realistic item, #294's "generous real item": every field the API stores is set — an 80-character name, a 500-character paragraph, six properties (12-character keys, 40-character values), four tags, a number, a parent, a photograph path, one item in ten trashed. It is 1 342 bytes of JSON, exactly the per-item budget `MAX_MANIFEST_BYTES` was sized with.
- **words** is natural text (Zipf-distributed English words, which is what deflate feeds on); **random** fills every text field with high-entropy characters — serial numbers everywhere — as the bound on how badly a manifest can compress.

| shape | text | items | inflated (bytes) | zipped (bytes) | bytes/item inflated | bytes/item zipped |
|---|---|---:|---:|---:|---:|---:|
| typical | words | 2 000 | 898 107 | 168 257 | 449 | 84 |
| typical | words | 20 000 | 9 022 764 | 1 869 709 | 451 | 93 |
| typical | random | 20 000 | 9 045 315 | 3 656 829 | 452 | 183 |
| generous | words | 2 000 | 2 684 497 | 426 197 | 1 342 | 213 |
| **generous** | **words** | **20 000** | **26 835 635** | **4 353 533** | 1 342 | 218 |
| generous | words | 25 000 | 33 542 771 | 5 444 133 | 1 342 | 218 |
| generous | random | 2 000 | 2 685 071 | 1 665 881 | 1 343 | 833 |
| generous | random | 20 000 | 26 848 254 | 16 772 883 | 1 342 | 839 |

**The cap is three times the 20 000-item generous manifest, rounded down to a whole MiB: 3 × 4 353 533 = 13 060 599 bytes → `MAX_IMPORT_BYTES = 12_582_912` (12 MiB).** It is 2.3 times the 25 000-item default limit's 5 444 133 bytes, and it stays under the 13.4 MiB (`Config::body_limit()`, 14 046 549 bytes) every image route already takes — so neither the UI proxy nor the edge needs an exception for this route. What it refuses: only manifests whose text is unnaturally dense — the synthetic generous-random 20 000 (16.0 MiB) is over it, and gets `TOO_LARGE` (the export stays downloadable). For natural text the binding limit is not this cap but the existing `MAX_MANIFEST_BYTES` (32 MiB inflated), which 25 000 generous items reach at 33 542 771 bytes — just under it.

## PRs, lanes and dependencies

```
PR 1  feat/import-id-map-contract     lane A (API)      Task 1
  ├── PR 2  feat/web-import-photos      lane B (web)      Tasks 2–6
  │     └── PR 5  chore/import-proxy-defaults  lane B     Task 16   (after PR 2 AND PR 3)
  ├── PR 3  feat/app-import-photos      lane C (Android)  Tasks 7–12
  └── PR 4  feat/import-manifest-only   lane A (API)      Tasks 13–15 (built in parallel; MERGES after PR 2 AND PR 3)
                    │
PR 4 + PR 5 merged ─┴─> Task 17 flow 23 on staging ─> Task 18 adversary pass ─> release
                                                                                  └─> Task 19 k8s MR: Traefik readTimeout back to default (after prod runs the release)
                                                                                        └─> Task 20 the whole gate and the PR checklist
```

At most three build lanes are ever live: A, B and C during PR 2/3/4; B alone for PR 5 once A and C are done or waiting.

## The must-run mutations

Batched per PR into one script and one `w0-build` call. The test named is the one that goes red; "why decisive" says why nothing else keeps the assertion true.

**PR 1**
1. **The id map points into the new inventory** (Task 1, M1) — in the handler, `ids: built.ids.keys().map(|k| (*k, *k)).collect()` → `the_id_map_names_every_archive_item_and_only_items_of_the_new_inventory` fails on `assert_ne!(item_id, archive_id, "an import never reuses the archive's ids")`. Decisive: the map is built in one place, and the archive's ids are live items of the *source* inventory on this server, so the following `inventory_id` query would also fail.
2. **All or nothing still holds** (Task 1, M2) — in the handler, move `tx.commit().await?;` to directly after `replay::inventory_and_items(...)` and open a second transaction for the rest → `an_archive_that_fails_on_the_last_entry_leaves_nothing_behind` fails on `assert_eq!(after, before, "a failed import must leave the caller's inventories untouched")`. Re-run because Task 1 edits `replay::photos`, the step that test fails in.

**PR 2 (web)**
1. **The request carries `inventory.json` alone** (Task 5, W1) — in `ImportPanel.onImport`, send `new Uint8Array(await file.arrayBuffer())` instead of `body` → `ImportPanel > sends inventory.json alone, then each photograph to the item the id map names` fails on `expect(names).toEqual(['inventory.json'])`. Decisive: the body is built in exactly one place.
2. **A run skips what already arrived** (Task 3, W2) — in `runPhotoLoop`, delete the head `if (has === true) { tally.arrived += 1 } else ` so that an item which has its photograph falls through to the upload → `photoLoop > a run skips every item the server says already has its photograph` fails on `expect(f.sent).toEqual(['item-d'])`. Decisive: `state` is the only input that marks an item done, and the mutation still type-checks, so it is the test and not the compiler that goes red.
3. **A record is only read back for its owner** (Task 3, W3) — in `readPending`, return the parsed record without comparing `record.user` → `pendingPhotos > a record is only ever read back for the person who wrote it` fails on `expect(readPending('someone-else')).toBeNull()`. Decisive: one storage key, one check.
4. **A pause keeps the record** (Task 5, W4) — in `Panel.settle`, call `clearPending(user)` before the `paused` branch returns → `ImportPanel > a pause keeps the record, so the next visit can continue` fails on `expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()` after the remount. Decisive: the remount reads storage, and storage is written once, at the start.
5. **A 403 stops for good** (Task 3, W5) — in `verdict`, return `'retry'` for `forbidden` → `photoLoop > a 403 stops the run and nothing else is sent` fails on `expect(f.attempts).toEqual(['item-a'])` (three attempts, then a pause instead of a stop). Decisive: `forbidden` is matched only there.

**PR 3 (Android)** — the same five rules, in Kotlin.
1. **`inventory.json` alone** (Task 10, A1) — in `InventoriesViewModel.importInventory`, pass `export.bytes` to `imports.import(...)` instead of `zip` → `InventoriesImportTest.theImportSendsTheManifestAloneThenEachPhoto` fails on `assertContentEquals(FakeArchives.zipOf(manifest), sent.bodyBytes)`.
2. **A run skips what already arrived** (Task 8, A2) — in `PhotoLoop.handle`, delete the `true -> arrived += 1` branch and change `false ->` to `true, false ->`, so an item that has its photograph is uploaded again → `PhotoLoopTest.aRunSkipsEveryItemThatAlreadyHasItsPhotograph` fails on `assertEquals(listOf("itm-d"), io.sent)`. It compiles: `when` stays exhaustive.
3. **A record is only read back for its owner** (Task 8, A3) — in `PendingPhotosStore.read`, drop `.takeIf { it.user == user }` → `PendingPhotosStoreTest.aRecordIsOnlyReadBackForThePersonWhoWroteIt` fails on `assertNull(store.read("someone-else"))`.
4. **A pause keeps the record** (Task 10, A4) — in `InventoriesViewModel.runPhotos`, call `pendingPhotos.clear(run.record.user)` in the `LoopEnd.Paused` branch → `InventoriesImportTest.aPauseKeepsTheRecordAndContinueFinishesTheRun` fails on `assertNotNull(g.pending.read(s.owner.id), "a pause keeps the way back")`.
5. **A 403 stops for good** (Task 8, A5) — in `verdictOf`, map `TaldroError.Forbidden` to `Verdict.Retry` → `PhotoLoopTest.aForbiddenStopsTheRunAndNothingElseIsSent` fails on `assertEquals(LoopEnd.Stopped(StopReason.NO_ACCESS, …), end)`.

**PR 4 (API)**
1. **The cap** (Task 13, C1) — in the handler, `spool::to_temp_file(body, MAX_IMPORT_BYTES * 8)` → `a_body_one_byte_over_twelve_mebibytes_is_a_413_and_nothing_is_made` fails on `assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE, …)` (the zeros reach the zip reader and are a 422). Decisive: the test's body is a literal, not the constant, and the spool is the only thing that answers 413.
2. **Photographs in the archive are refused** (Task 13, C2) — in `archive::census`, replace the `Entry::Image` arm's `return Err(...)` with `continue` → `an_archive_that_still_carries_photographs_is_refused_and_names_the_first_one` fails on `.expect(StatusCode::UNPROCESSABLE_ENTITY)` inside `refused` (the import answers 201). Decisive: after Task 14 nothing else reads an image entry.
3. **All or nothing** (Task 14, C3) — in the handler, insert `tx.commit().await?; let mut tx = state.pool.begin().await?;` between `replay::inventory_and_items(...)` and `replay::retired_numbers(...)` → `an_archive_that_fails_after_its_last_item_leaves_nothing_behind` fails on `assert_eq!(after, before, "a failed import must leave the caller's inventories untouched")`. Decisive: the retired-number collision is the only failure in that archive, and it is the step after the commit.
4. **The round trip** (Task 14, C4) — in `replay::retired_numbers`, return `Ok(())` before the loop → `a_seeded_inventory_survives_export_import_photos_export` fails on `assert_eq!(first["retired_numbers"], second["retired_numbers"], "the numbers nobody holds came across")`.

**PR 5 (proxy)**
1. **The import path has the ordinary body ceiling** (Task 16, P1) — in `forward`, `let max_bytes = if parts.uri.path() == IMPORT_PATH { 104_857_600 } else { state.cfg.max_body_bytes };` → `the_import_path_keeps_the_ordinary_body_ceiling` fails on `assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE)`.
2. **The import path keeps its long deadline** (Task 16, P2) — `deadline_for` returns `cfg.upstream_timeout` for every path → `the_import_path_waits_past_the_timeout_that_still_bites_every_other_path` fails on `assert_eq!(status, StatusCode::CREATED, "the import must be allowed to outlast the global timeout: …")`.

## Decided questions

Every one of these was decided while writing this plan. They are not open.

1. **The request is an archive holding `inventory.json` alone — not a full archive with its photographs ignored.** "Ignored" would keep every byte of the photographs in the request only to throw them away, which is the large request this issue removes; and a server that silently dropped photographs would tell a client from before this change "12 items, 0 photos" and lose every picture without a word. So after PR 4 an `images/` entry is a `422` naming the entry, whose message says the photographs go one at a time after the import. The body is still a zip (not bare JSON) because the manifest deflates 6× on natural text (the table above), because the export format stays the one contract the server reads — a manifest-only archive *is* a taldro export, with fewer entries — and because the census, the capped reader and the ratio-bomb defences already exist for exactly this entry and are kept, not rewritten.
2. **The cap is 12 MiB, from the measurement above** — three times the 20 000-item generous manifest, rounded down to the MiB. `MAX_MANIFEST_BYTES` (32 MiB inflated) and the 25 000-item default limit are unchanged.
3. **The server does not accept an old full archive during a transition — because there is nobody to transition.** Import has never shipped in a release: v0.11.0 (2026-09-18) predates #278, and release PR #218 (0.12.0) is still open. Every client that sends a full archive today is `main`'s own web and Android build. The only transition is between PRs on `main`, and the merge order carries it: PR 1 accepts both a full archive and `inventory.json` alone; PR 2 and PR 3 switch the clients; PR 4 refuses photographs in the request only after both are merged. If 0.12.0 is cut before PR 4, that release accepts both shapes, harmlessly; its Android app would then send full archives to a later server, which answers the `422` of question 1 — a sentence, never a silent loss. **Old export files always restore**: the clients unpack them locally (question 4), which is what "old exports must still restore" requires.
4. **The clients unpack the archive themselves.** Web: `ui/web/src/lib/zip.ts` reads the central directory through `Blob.slice` — ZIP64 included, because the export writes ZIP64 past 4 GiB or 65 535 entries, which a photographed Teams inventory reaches — so a multi-gigabyte file is never in the tab's memory; each entry is checked against its CRC-32 and inflated no further than it declares. The one-entry archive the import sends is written by the same module over `CompressionStream('deflate-raw')`. Android: `java.util.zip.ZipInputStream`, one pass over the picked document — the manifest is the first entry (the export writes it first and the census requires it), then the photographs in file order.
5. **Resume: no server state; the client re-derives it.** The two things a run needs are the id map and the items' image state. The image state is the server's and is read on **every** run (`GET /inventories/{inv}/items?limit=1000`, paged, `image != null`) — that read is what makes a retry skip the photograph whose upload landed but whose answer was lost. The id map exists only in the `201` answer, so the client writes it, **before the first photograph**, to a record on the device: the web in `localStorage`, Android in a file in the app's private storage. Why not on the server: the UI is stateless (a static SPA and an auth-proxy shim, no database) and must stay so; an API import session is a table, an expiry, a sweep and a second source of truth for a resume that the device can already do; and making the id map recoverable from item rows would store "this item came from archive item X" on every imported item for ever, provenance nobody asked for. The consequence is stated in the UI's own sentence and here: a run is continued on the **same device**; on another device the person deletes the imported inventory and imports again (a restart). The record holds only what a resume needs and nothing the server could contradict: the owner's user id, the new inventory's id, the source fingerprint (the archive's `inventory.id` and `exported_at`, read from the file, so a resume refuses a different file), and the archive-id → item-id pairs of the photographed live items. Those ids point at server state and copy none of it, exactly like the last-inventory id the web already keeps in `localStorage` (CLAUDE.md: never a token and never server state in page storage). The inventory's name and live item count are read from the inventory list when the record is shown, and a record whose inventory is not in that list — deleted, or left — is simply not offered; the next import replaces it.
6. **One record per device, and it belongs to one person.** A single slot (`taldro.importPhotos.v1` on the web, `import_photos.json` on Android) whose `user` is compared with the signed-in user on every read; another person's record is neither shown nor used, and a new import by anyone replaces it. Two people on one browser each resuming their own half-finished import is not a case worth a keyed store.
7. **Where the loop runs, and what leaving does.** In the import panel (web) and on the Inventories screen (Android), with a progress line — `Uploading photos: 12 of 340.` — and the sentence that leaving pauses. Leaving the page or backing out of the screen stops the loop at its next photograph; the record stays; the next visit offers Continue. On the web the file stays in memory while the panel lives, so Continue after a pause re-sends nothing and asks for nothing; after a reload the person chooses the file again. On Android the `ZipInputStream` stays open across a pause (Continue resumes at the photograph that paused), and after the app was closed Continue opens the picker for the same file. When the run finishes, the web shows the summary in the panel with an "Open {name}" button — a six-second toast cannot carry "2 photos belong to items in the trash" — and Android closes onto the inventory with the summary as the `SessionNotice`, exactly as it does today. An import with no photographs at all behaves as it does today on both.
8. **Photographs of trashed items are not brought across.** `PATCH /inventories/{inv}/items/{id}` answers `404` for a trashed item — `ensure_live_item` — and that rule is not reopened for an import. The alternatives were worse: restore-patch-trash rewrites `deleted_at` and the trash grouping, and a special route contradicts the owner's "the existing per-item image route". A trashed item is on its way out anyway (its archive `deleted_at` is replayed, so the sweep purges it within `TALDRO_TRASH_RETENTION_DAYS` of its original deletion). The client counts these and says so: `1 photo belongs to an item in the trash and was not brought across.` This changes the import plan's round trip, and Task 14's round-trip test states it.
9. **An item whose photograph was restored says it was changed when the photograph arrived.** `PATCH` sets `updated_at = now()` — a photograph is an edit — and the existing route is the one decided on. The import still replays every item's `updated_at` exactly; only items that receive a photograph move forward, and the item screens then read "changed just now". The round-trip test erases `updated_at` for photographed items only, and asserts it moved forward.
10. **The per-photo request.** `PATCH /api/v1/inventories/{inv}/items/{id}` with the body `{"image":{"base64":"…","mime":"…"}}` and no other field — the photograph's stored bytes, base64, never re-encoded or downscaled, because a restore is a copy; `mime` from the entry's extension (advisory; the API sniffs). One at a time, in plan order (web) or file order (Android); nothing depends on the order. Android sends it through `patchBody` + `client.raw`, never through the generated `UpdateItem` call, whose encoder would write the other fields as `null` and move the item to the root.
11. **What a failed photograph does** — one table, both clients:

    | answer | verdict |
    |---|---|
    | `200` | arrived |
    | `413 payload_too_large` | not arrived: too large |
    | `415 unsupported_media_type` (WebP: the export can name it, the API does not store it) | not arrived: format |
    | `422 validation_failed`, entry missing from the file, CRC or read failure | not arrived: unreadable |
    | `404` with `details.resource = "item"`, `400`, an item absent from the live listing | not arrived: gone |
    | `404` for anything else (the inventory is deleted, or the caller is no longer a member — the API answers both with the inventory's 404) | **stop**, forget the record |
    | `403` (demoted to viewer, a read-only token, a read-only inventory over its plan limit) | **stop**, forget the record |
    | `401` | **pause**, keep the record (the app signs the person out; they continue after signing back in) |
    | network failure, `408`, `429`, `5xx` | retry twice (1 s, 2 s, or `Retry-After`), then **pause**, keep the record |
12. **The clients refuse what cannot work before they send it.** Not a zip, no `inventory.json` first, not `taldro-export`, a `version` above 1, a manifest over 32 MiB or a manifest-only zip over 12 MiB — each is the sentence the server would have answered, with `NOTHING_KEPT`, and **no request**, so a file that cannot be imported never spends the one-a-minute cooldown. And a photograph over 10 MiB (the API's default `TALDRO_MAX_IMAGE_BYTES`) is counted "too large" without being sent: an oversized body is refused by closing the connection (`close_on_unread_body`), which a client sees as a network failure, and a network failure is retried — the run would pause on that photograph for ever. A server configured *below* the default refuses larger photographs the same way; that server's photographs above its own limit pause the run, and Forget is the way on. Stated, not built around: the default is what every taldro environment runs.
13. **The id map covers every item the archive carried, trashed ones included,** as a JSON object from the archive's id to the new id. It is the replay's own `BTreeMap<Uuid, Uuid>`; answering the whole of it costs about 80 bytes an item and gives the adversary one complete thing to check. The clients use only the entries of live photographed items.
14. **PR 1 is a contract that changes one behaviour, because the route is live.** A `501` stub would break import on `main` and staging for the lifetime of three lanes. So PR 1 answers `ids` for real and stops refusing a manifest whose photographs the archive does not carry (the import plan's decided question 14, "strict both ways", keeps its other half until PR 4 replaces both with "no photographs in the archive"). An `images/` entry no item claims is still refused in PR 1.
15. **`ImportSummary.photos` is removed in PR 4**, after both clients stopped reading it (PR 1 documents it as deprecated). PR 4 regenerates the three artefacts; the Android test fake and the web's msw answers may go on sending `photos: 0`, which both decoders ignore, so no client file changes for it.
16. **The UI proxy's import path loses its body ceiling and keeps its deadline.** 12 MiB is under the 13.4 MiB every path already has, so `TALDRO_UI_MAX_IMPORT_BYTES`, `DEFAULT_MAX_IMPORT_BYTES` and `ui.config.maxImportBytes` go, and `proxy::limits_for` becomes `proxy::deadline_for`. The 620 s deadline stays, as does the API's own 600 s `IMPORT_TIMEOUT` and Android's 660 s: the deadline never covered only the upload. A 25 000-item replay is database work that can outlast the default 45 s, and a proxy that gives up before the API commits produces the one outcome all-or-nothing cannot survive — the client is told the import failed while the inventory exists, and a retry makes a second one.
17. **The edge goes back to Traefik's default `readTimeout` (60 s).** `--entryPoints.websecure.transport.respondingTimeouts.readTimeout=660s` bounds *reading the request* on every route of every application behind the cluster's shared entrypoint, and it was raised only so a 100 MiB body could arrive. Every request on this path is now at most 13.4 MiB — the bound the photo uploads of every item screen have always had under the 60 s default — and a long replay is not a long read: the timeout stops applying once the body is in. So the flag is removed, in its own merge request in the k8s repository, **after** the release carrying PR 4 and PR 5 runs on prod (both environments share the cluster's Traefik, so the flag can go only once no deployed server still expects a large body) — and after the access log has been checked for any other router that needs the slack, because the flag's own comment claims Nextcloud does; Task 19 checks that rather than inheriting it, keeps the flag with its reason rewritten if another router shows up, and proves the result on staging.
18. **The chart's nginx annotations** (documented help for self-hosters on ingress-nginx) change `proxy-body-size` from `100m` to `14m` — the 13.4 MiB every item photo and AI draft needs, which nginx's 1 MiB default would refuse — and keep `proxy-read-timeout`/`proxy-send-timeout` at `620`, because nginx's read timeout is the gap between two reads from the upstream, and a long replay sends nothing until it is done.
19. **`MAX_IMPORT_ENTRIES` and `MAX_TOTAL_UNCOMPRESSED` are deleted in PR 4**, not kept at new values. The census now refuses the second entry of any archive whatever it is, so the loop never passes index 1 and neither constant can fire; `MAX_MANIFEST_BYTES` on the one entry and the capped reader are the bomb defence, as `a_ratio_bomb_is_refused_before_a_byte_is_extracted` and `a_manifest_over_the_ceiling_is_a_sentence_and_never_a_500` keep proving.
20. **The retired numbers become their own replay step** (`replay::retired_numbers`), called after `inventory_and_items`. It is the last write that can fail on bad input, so the all-or-nothing test gets a failure point after every item row exists — the role the last photograph played before.
21. **The item limit and plans (#186) are not touched here.** `plan::check_items` still runs before the first insert on the manifest's own count; `docs/superpowers/plans/2026-09-21-plans-api.md` will feed it per-plan numbers. The photo loop creates no items. The adversary pass asks the cross-feature questions (Task 18).
22. **The web waits for `/me` before it renders the panel**, because the resume record is per person and a panel that offered an import before it knew whose record to read would have to redraw itself mid-click. `ImportPanel` renders nothing until `useSession()` has answered; `Panel` is keyed on the user id, so a different person gets a fresh panel.
23. **The web's retry delays have one test seam**, `retryTiming.baseMs` in `photoLoop.ts` (1 000 in the app, 0 in the panel tests), because the panel's own `PhotoIo` waits on real timers and a paused-run test would otherwise spend three real seconds per pause.
24. **Flow 23's archive gains photographs.** `import-fixture.sh` gives two of its three items a PNG and adds a fourth item with a PNG that it then trashes; the flow asserts the summary sentence, and a new `import-fixture.sh check` step asserts on the API that exactly two live items of the imported inventory carry a photograph, byte for byte the fixture's.

## Exact copy

The web lane owns this table: every string lives in `ui/web/src/routes/inventories/importCopy.ts`, and `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt` maps onto it character for character and writes none of its own. Rows marked *(unchanged)* are today's strings; the rest are new or changed. `{…}` is an interpolation. `count(n, one, many)` is `1 {one}` for `n = 1` and `{n} {many}` otherwise; both clients write that helper. The two platform-only rows say so.

| Constant / function | String | Where it shows |
|---|---|---|
| `TITLE` *(unchanged)* | `Import` | heading |
| `ACTION` *(unchanged)* | `Import an inventory` | the button |
| `HELPER` *(unchanged)* | `Restore a zip made by Export inventory, from this server or another one. It becomes a new inventory that only you are in.` | under the heading |
| `MEMBERS_NOTE` *(unchanged)* | `Other members are not brought across; you become the owner.` | under `HELPER` |
| `PICK` *(unchanged)* | `Choose a file` | the file button |
| `BUSY` *(unchanged)* | `Importing…` | the button while the import request is in flight |
| `WORKING` *(unchanged)* | `Reading the file and building the inventory. This can take a few minutes.` | status line while the file is read and the import request is in flight |
| `CANCELLED` *(unchanged)* | `No file chosen.` | the chosen-file line |
| `NOTHING_KEPT` *(unchanged)* | `Nothing was created — an import is all or nothing.` | appended to every refusal of the import itself |
| `TOO_LARGE` **(changed)** | `The items in that file come to more than this server takes in one import (12 MB).` | 413, or the client's own check |
| `NOT_A_ZIP` *(unchanged)* | `That file is not a zip archive.` | 415, or the client's own check |
| `NOT_AN_EXPORT` *(unchanged)* | `That zip is not a taldro export.` | 422 `format`, or the client's own check |
| `TOO_NEW` *(unchanged)* | `That export was made by a newer version of taldro than this server runs.` | 422 `version`, or the client's own check |
| `damaged(detail)` *(unchanged)* | `That export file is damaged: {detail}` | any other 422 |
| `SERVER_BUSY` *(unchanged)* | `Another import is running on this server. Try again in a moment.` | 503 |
| `onceAMinute(s)` *(unchanged)* | `You can import once a minute. Try again {when}.` | 429 |
| `TOO_MANY_ITEMS` *(unchanged)* | `That export has more items than this server allows in one inventory.` | 403 `plan_item_limit` |
| `FAILED` *(unchanged)* | `The import did not finish.` | anything else |
| `done(name, items, tally)` **(changed)** | `Imported {name}: {count(items, 'item', 'items')}.` when no photograph was expected; otherwise `Imported {name}: {count(items, 'item', 'items')}, {arrived} of {count(expected, 'photo', 'photos')}.` | first sentence of the summary |
| `missed('trashed', n)` | `1 photo belongs to an item in the trash and was not brought across.` / `{n} photos belong to items in the trash and were not brought across.` | summary |
| `missed('tooLarge', n)` | `1 photo is larger than this server accepts.` / `{n} photos are larger than this server accepts.` | summary |
| `missed('unsupported', n)` | `1 photo is in a format this server does not store.` / `{n} photos are in a format this server does not store.` | summary |
| `missed('unreadable', n)` | `1 photo could not be read from the file.` / `{n} photos could not be read from the file.` | summary |
| `missed('gone', n)` | `1 photo was not uploaded because its item was deleted in the meantime.` / `{n} photos were not uploaded because their items were deleted in the meantime.` | summary |
| `summary(name, items, tally)` | `done(…)` then every non-zero `missed(…)` in the order trashed, tooLarge, unsupported, unreadable, gone, joined by one space | web: the panel after a run; Android: the notice on the screen the import opens |
| `uploading(at, total)` | `Uploading photos: {at} of {total}.` | status line while photographs go up |
| `STAY` | `Leaving pauses the upload; you can continue later with the same file.` | under `uploading` |
| `paused(at, total)` | `The photo upload paused at {at} of {total}: the connection dropped or the server was busy.` | status line after a pause |
| `CONTINUE` | `Continue uploading photos` | the button after a pause, and on an unfinished record |
| `FORGET` | `Stop uploading photos` | the button beside `CONTINUE` |
| `pending(name)` | `Photos for {name} are not all uploaded yet. Choose the file it was imported from to continue.` | status line when a record from an earlier visit exists |
| `wrongFile(name)` | `That is not the file {name} was imported from.` | alert when a resume is given another file |
| `stoppedNoAccess(name)` | `The photo upload stopped: you can no longer change {name}.` | alert, 403 |
| `stoppedGone(name)` | `The photo upload stopped: {name} is gone, or you are no longer a member of it.` | alert, 404 for the inventory |
| `openInventory(name)` *(web only)* | `Open {name}` | the button under the summary |

`{when}` is unchanged: web `whenAgain(seconds)`, Android `AuthCopy.whenAgain(retryAfterSeconds)`.

## File structure

Every path is relative to the repository root.

**Created**

- `ui/web/src/lib/zip.ts` — `ZipEntry`, `ZipError`, `readEntries`, `readEntry`, `writeZip`, `crc32` (Task 2).
- `ui/web/src/lib/zip.test.ts` — the reader against Python-written fixtures, ZIP64, damage, the writer round trip (Task 2).
- `ui/web/test/exportFixture.ts` — the fixture archives as base64, and `nodeFile` (Task 2).
- `ui/web/src/routes/inventories/importCopy.test.ts` — the copy's rules (Task 3).
- `ui/web/src/routes/inventories/photoLoop.ts` — `planPhotos`, `emptyTally`, `runPhotoLoop`, `apiPhotoIo`, `retryTiming` (Task 3).
- `ui/web/src/routes/inventories/pendingPhotos.ts` — `PendingPhotos`, `readPending`, `writePending`, `clearPending` (Task 3).
- `ui/web/src/routes/inventories/photoLoop.test.ts`, `pendingPhotos.test.ts` (Task 3).
- `ui/web/src/routes/inventories/importArchive.ts` — `ExportManifest`, `ExportFile`, `ImportRefusal`, `readExport`, `zipManifest`, `MAX_IMPORT_BYTES`, `MAX_MANIFEST_BYTES` (Task 4).
- `ui/web/src/routes/inventories/importArchive.test.ts` (Task 4).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ExportArchive.kt` — `ArchiveEntry`, `ArchiveUnreadable`, `ArchiveReader`, `ExportArchives`, `MANIFEST_ENTRY`, `expect fun exportArchives()` (Task 7).
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ExportArchive.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/ExportArchive.ios.kt` (Task 7).
- `app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ExportArchivesTest.kt` (Task 7).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImportResume.kt`, `…/androidMain/…/ImportResume.android.kt`, `…/iosMain/…/ImportResume.ios.kt` (Task 8).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportPhotos.kt` — the manifest types, `readExport`, `planPhotos`, `PhotoTally`, `PhotoLoop`, `PhotoIo`, `PendingPhotos`, `PendingPhotosStore` (Task 8).
- `app/shared/src/commonTest/kotlin/com/taldro/app/repo/PhotoLoopTest.kt`, `…/repo/PendingPhotosStoreTest.kt`, `…/fake/FakeArchives.kt` (Task 8).

**Modified**

- `api/src/inventories/import/mod.rs`, `archive.rs`, `replay.rs` — PR 1 (Task 1), PR 4 (Tasks 13–14).
- `api/tests/import.rs`, `api/tests/import_hostile.rs`, `api/tests/openapi.rs` — PR 1, PR 4.
- `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated in PR 1 and PR 4.
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt` — `importSummaryJson` gains `ids` (PR 1).
- `docs/superpowers/specs/2026-09-16-export-design.md` — a section on import as it now works (PR 4, Task 15).
- `ui/web/src/lib/base64.ts`, `base64.test.ts` — `bytesToBase64` (Task 2).
- `ui/web/src/routes/inventories/importCopy.ts` (Task 4), `useImportInventory.ts`, `ImportPanel.tsx`, `ImportPanel.test.tsx` (Task 5).
- `ui/web/test/handlers.ts` — the default import answer gains `ids` (Task 5).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt`, `…/commonTest/…/ui/text/ImportCopyTest.kt` (Task 9).
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/FilePick.android.kt` — `ContentHandle` is `StreamBacked` (Task 7).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt` — `import(ByteArray)`, and it is the `PhotoIo` (Task 8); `…/commonTest/…/repo/ImportRepositoryTest.kt` (Task 8).
- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionNotice.kt`, `…/ui/screens/HomeScreen.kt` (`noticeText`), `…/vm/InventoriesViewModel.kt`, `…/di/AppGraph.kt`, `…/ui/screens/InventoriesScreen.kt`, `…/ui/TestTags.kt` (Tasks 10–11).
- `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` — passes `importResume()` (Task 10).
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, `…/vm/InventoriesImportTest.kt` (Task 10).
- `app/e2e/import-fixture.sh`, `app/e2e/flows/23-import.yaml`, `app/e2e/run.sh` (Task 12).
- `ui/server/src/config.rs`, `ui/server/src/proxy.rs`, `ui/server/tests/proxy.rs`, `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/ui-deployment.yaml`, `deploy/helm/goldens/selfhost.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `deploy/helm/goldens/prod-no-ui.yaml` (Task 16).
- k8s repository: `clusters/main-ha/apps/traefik/application.yaml` (Task 19, its own merge request).

## Conventions for every task

- **Each task names its branch.** Tasks sharing a branch are sequential commits on it; the last task of each PR opens it, waits for `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the **foreground**, confirms `gh pr diff <n> --name-only`, and merges with `gh pr merge --squash`. Start each PR with `git fetch origin && git switch -c <branch> origin/main`.
- **TDD exactly as written:** the failing test first, run it on the build host and watch it fail *for the stated reason*, implement, run again, then name the mutation, then commit. Test code here is complete; adjust only what does not compile, and say so in the PR body.
- **Every cargo, gradle, npm and vitest command runs on the build host**, on the pushed commit: `git push`, then `w0-build <branch> '<command>; echo "EXIT=$?"'`. The expected `EXIT=` is quoted per step.
- **Mutation lines** name the change and the assertion it breaks. MUST-RUN ones are run at the end of the PR in one batch (Tasks 1, 6, 12, 15, 16); the others are listed in the PR body as "not run". **The batch mechanics:** branch `mut/<pr-branch>` off the PR branch, commit one `mutations.sh` there and nothing else, push it. For each mutation the script `git apply`s a patch held in a heredoc, runs the one named test, prints `<id> RED` or `<id> GREEN` from the test's exit code, and `git checkout -- .` before the next. One call: `w0-build mut/<pr-branch> 'bash mutations.sh; echo "EXIT=$?"'`. Every MUST-RUN line must print `RED`. Then `git push origin --delete mut/<pr-branch>`; the script never reaches `main`.
- Doc comments explain *why*, not *what* — the house style on every side.

---

# Part A — PR 1, the contract (lane A)

## Task 1: The id map, and an archive of the manifest alone

**Files:**
- Modify: `api/src/inventories/import/mod.rs` (`ImportSummary.ids`, the operation's descriptions, the handler's answer), `api/src/inventories/import/replay.rs` (`photos` no longer refuses a photograph the archive does not carry)
- Modify: `api/tests/import.rs` (`manifest_only`, two tests), `api/tests/import_hostile.rs` (one test deleted)
- Modify: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt` (`importSummaryJson` gains `ids`)
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/import-id-map-contract` — this task alone; it opens **PR 1** and merges it, because PR 2, PR 3 and PR 4 are blocked on it.

**Interfaces:**
- Produces `inventories::import::ImportSummary { inventory: InventorySummary, items: i64, photos: i64, trashed: i64, ids: BTreeMap<Uuid, Uuid> }` — `ids` serialises as a JSON object, archive item id → new item id, for every item the archive carried; the document shows `type: object, additionalProperties: {type: string, format: uuid}`; the web schema reads `ids: { [key: string]: string }`; the Kotlin model reads `ids: kotlin.collections.Map<kotlin.String, kotlin.String>`.
- Changes `replay::photos(...)`: a manifest `image` whose entry the archive does not carry is skipped (the item is made without it), no longer a `422`.
- Produces, in `api/tests/import.rs`: `fn manifest_only(archive: &[u8]) -> Vec<u8>`.
- Produces, in `Bodies.kt`: `fun importSummaryJson(id: String, name: String, items: Long, photos: Long, trashed: Long, ids: Map<String, String> = emptyMap()): JsonObject`.

- [ ] **Step 1: The failing tests**

Add to `api/tests/import.rs`, after the `entries` helper:

```rust
/// What both clients send from issue #281 on: the export with every photograph taken out,
/// `inventory.json` alone, deflated, written by the `zip` crate -- a different implementation
/// from the `async_zip` that wrote the export and the one that reads it.
fn manifest_only(archive: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let manifest = entries(archive)
        .remove("inventory.json")
        .expect("an export has a manifest");
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        w.start_file::<_, ()>("inventory.json", zip::write::SimpleFileOptions::default())
            .expect("the manifest writes");
        w.write_all(&manifest).expect("the manifest writes");
        w.finish().expect("the archive closes");
    }
    out.into_inner()
}
```

Add at the end of `api/tests/import.rs`, before `fn normalise`:

```rust
/// MUST-RUN mutation target. The id map is how every photograph finds its item after the import,
/// so it names every item the archive carried -- the trashed one too -- by the archive's own id,
/// and points only into the inventory this import made. On this server the archive's ids are
/// live items of the inventory the export came from, which is exactly the inventory a map that
/// echoed them back would send the photographs into.
#[sqlx::test]
async fn the_id_map_names_every_archive_item_and_only_items_of_the_new_inventory(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let box_a = create_item(&app, &s, inv, json!({ "name": "Box A" })).await;
    let inside = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inside", "parent_id": box_a }),
    )
    .await;
    let trashed = create_item(&app, &s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let archive = export_archive(&app, &s, inv).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv = made["inventory"]["id"].as_str().expect("an id").to_owned();
    let ids = made["ids"].as_object().expect("ids is an object");

    let keys: std::collections::BTreeSet<String> = ids.keys().cloned().collect();
    let want: std::collections::BTreeSet<String> = [box_a, inside, trashed]
        .iter()
        .map(|u| u.to_string())
        .collect();
    assert_eq!(
        keys, want,
        "every archive item is mapped, the trashed one included, and nothing else"
    );
    for (archive_id, item_id) in ids {
        let item_id = item_id.as_str().expect("a mapped id is a string");
        assert_ne!(
            item_id, archive_id,
            "an import never reuses the archive's ids"
        );
        let owner: uuid::Uuid = sqlx::query_scalar("select inventory_id from items where id = $1")
            .bind(item_id.parse::<uuid::Uuid>().expect("a uuid"))
            .fetch_one(&app.state.pool)
            .await
            .expect("the mapped item exists");
        assert_eq!(
            owner.to_string(),
            new_inv,
            "every mapped id is an item of the inventory the import made"
        );
    }
}

/// What the clients send from now on: `inventory.json` alone. Every item arrives, with its
/// place in the tree, and no photograph -- the id map in the answer is how each photograph
/// finds its item afterwards, one `PATCH` at a time.
#[sqlx::test]
async fn an_archive_of_the_manifest_alone_imports_every_item_without_photos(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let pic = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    create_item(&app, &s, inv, json!({ "name": "Plain" })).await;
    let archive = export_archive(&app, &s, inv).await;
    assert!(
        entries(&archive).contains_key(&format!("images/{pic}.png")),
        "the fixture export carries the photograph the import will not"
    );

    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            manifest_only(&archive),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 2);
    assert_eq!(made["photos"], 0);
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let new_pic = made["ids"][pic.to_string()]
        .as_str()
        .expect("the photographed item is mapped")
        .to_owned();
    app.get(
        &format!("/inventories/{new_inv}/items/{new_pic}/image"),
        &s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}
```

Delete from `api/tests/import_hostile.rs` the whole test `a_manifest_that_promises_a_photo_the_archive_does_not_carry_is_refused`, with its doc comment. Its rule is the one this PR retires (decided question 14); `a_photo_no_item_claims_is_refused` and `a_manifest_that_names_the_wrong_extension_is_refused` stay until PR 4.

- [ ] **Step 2: Run them and watch them fail**

`git push -u origin feat/import-id-map-contract`, then
`w0-build feat/import-id-map-contract 'cd api && cargo nextest run --test import the_id_map_names an_archive_of_the_manifest_alone; echo "EXIT=$?"'`

Expected: `EXIT=100`. `the_id_map_names_every_archive_item_and_only_items_of_the_new_inventory` panics on `ids is an object` (the answer has no `ids`); `an_archive_of_the_manifest_alone_imports_every_item_without_photos` fails in `expect(StatusCode::CREATED)` with a `422` whose field is `items[0].image` and whose message says the archive does not carry it.

- [ ] **Step 3: Implement**

In `api/src/inventories/import/mod.rs`, add `use std::collections::BTreeMap;` beside `use std::sync::Arc;`, and replace `ImportSummary` with:

```rust
/// What an import made. The inventory so a client can open it; the counts so a client can say
/// one true sentence about what arrived; and the id map, so a client can send each photograph to
/// the item it belongs to afterwards.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ImportSummary {
    pub inventory: InventorySummary,
    /// Live items. A trashed item is counted in `trashed`, not here.
    pub items: i64,
    /// Photographs this request stored from inside the archive. Deprecated: 0 for an archive of
    /// `inventory.json` alone, which is what the clients send, and removed once the import stops
    /// accepting photographs inside the archive (issue #281).
    pub photos: i64,
    pub trashed: i64,
    /// The archive's item id to the id of the item this import made from it, for every item the
    /// archive carried, trashed ones included. The photographs follow the import one request
    /// each -- `PATCH /inventories/{inv}/items/{id}` with `image` -- and this is how each one
    /// finds its item. Never an id the archive used: two servers importing each other's exports
    /// would otherwise collide on a primary key.
    pub ids: BTreeMap<Uuid, Uuid>,
}
```

In the `#[utoipa::path(...)]` of `import_inventory`, replace the `request_body(...)` with:

```rust
    request_body(content = inline(ImportArchive), content_type = "application/zip",
        description = "The zip a GET /inventories/{inv}/export produced, on this server or another one. Send it with inventory.json alone and upload each photograph afterwards with PATCH /inventories/{inv}/items/{id}, using `ids` from the answer; photographs inside the archive are deprecated and will be refused (issue #281)."),
```

In the handler, the final answer becomes:

```rust
    Ok((
        StatusCode::CREATED,
        Json(ImportSummary {
            inventory,
            items: built.items,
            photos,
            trashed: built.trashed,
            ids: built.ids,
        }),
    ))
```

In `api/src/inventories/import/replay.rs`, in `photos`, replace

```rust
        let (entry_index, entry_name) = census.images.get(&item.id).ok_or_else(|| {
            AppError::field(
                &field,
                &format!("names {name:?}, which the archive does not carry"),
            )
        })?;
```

with

```rust
        let Some((entry_index, entry_name)) = census.images.get(&item.id) else {
            // The manifest names a photograph this archive does not carry. From issue #281 on
            // that is what every client sends -- `inventory.json` alone -- and the item is made
            // without it; the id map in the answer is how the photograph finds it afterwards.
            continue;
        };
```

and update the function's doc comment's second paragraph to: "An `images/` entry no item claims is still refused below: an archive that carries a photograph nobody asked for is not one this server wrote."

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt`, replace `importSummaryJson` with:

```kotlin
fun importSummaryJson(
    id: String,
    name: String,
    items: Long,
    photos: Long,
    trashed: Long,
    ids: Map<String, String> = emptyMap(),
): JsonObject =
    buildJsonObject {
        // The inventory's own `item_count` is what the import made live, which is `items` by definition.
        put("inventory", inventoryJson(id, name, itemCount = items.toInt()))
        put("items", items)
        put("photos", photos)
        put("trashed", trashed)
        // Required in the generated model from the id-map contract on: a body without it does not decode.
        put("ids", buildJsonObject { ids.forEach { (from, to) -> put(from, to) } })
    }
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/import-id-map-contract 'cd api && cargo nextest run --test import --test import_hostile --lib inventories::import::; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: Regenerate the document and all three clients**

`w0-build feat/import-id-map-contract 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'` → `EXIT=0`. Copy back **only** `api/openapi.json`, `ui/web/src/api/schema.d.ts` and `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`. Confirm locally:

```bash
python3 -c "import json;d=json.load(open('api/openapi.json'));print(json.dumps(d['components']['schemas']['ImportSummary']['properties']['ids']))"
grep -n 'ids' ui/web/src/api/schema.d.ts | grep -i 'key: string'
grep -n '"ids"' app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ImportSummary.kt
```

Expected: an object schema whose `additionalProperties` is `{"type": "string", "format": "uuid"}`; `ids: { [key: string]: string };`; `@SerialName(value = "ids") @Required val ids: kotlin.collections.Map<kotlin.String, kotlin.String>`. utoipa may also write `propertyNames: {"type": "string", "format": "uuid"}`, as it writes `propertyNames` for `ItemDto.properties`; neither generator reads it. If either client comes out with anything but a string-to-string map, give the field `#[schema(value_type = std::collections::BTreeMap<String, String>)]` and regenerate — the keys and values are UUID strings either way.

- [ ] **Step 6: The mutations**

1. **MUST-RUN (M1).** In the handler, `ids: built.ids.keys().map(|k| (*k, *k)).collect(),` → `the_id_map_names_every_archive_item_and_only_items_of_the_new_inventory` fails on `assert_ne!(item_id, archive_id, "an import never reuses the archive's ids")`.
2. **MUST-RUN (M2).** In the handler, move `tx.commit().await?;` to directly after `let built = replay::inventory_and_items(...).await?;` and add `let mut tx = state.pool.begin().await?;` after it → `an_archive_that_fails_on_the_last_entry_leaves_nothing_behind` fails on `assert_eq!(after, before, "a failed import must leave the caller's inventories untouched")`. This PR edits `replay::photos`, which is where that test's archive fails.
3. In `replay::photos`, restore the `ok_or_else(...)?` refusal → `an_archive_of_the_manifest_alone_imports_every_item_without_photos` fails on `.expect(StatusCode::CREATED)` with a `422`. Not run.

Run the two MUST-RUN ones as one batch, the way *Conventions* describes: `mutations.sh` on the throwaway branch `mut/feat/import-id-map-contract`, each mutation a `git apply` of its patch, then `cargo nextest run --test import <test>`, then `git checkout -- .`; one call, `w0-build mut/feat/import-id-map-contract 'bash mutations.sh; echo "EXIT=$?"'`. Both must read red.

- [ ] **Step 7: The whole gate for PR 1**

`w0-fmt feat/import-id-map-contract api/src/inventories/import/mod.rs api/src/inventories/import/replay.rs api/tests/import.rs api/tests/import_hostile.rs app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt | git apply`, commit if it changed anything, push, then:
`w0-build feat/import-id-map-contract 'mise run api:lint && mise run api:test && mise run api:openapi:check && mise run ui:client:check && mise run app:client:check && mise run ui:check && mise run app:check; echo "EXIT=$?"'` → `EXIT=0`. Both client suites run because both generated clients changed and the Android fake had to follow.

- [ ] **Step 8: Commit, PR, merge**

```bash
git add api/src/inventories/import/mod.rs api/src/inventories/import/replay.rs \
        api/tests/import.rs api/tests/import_hostile.rs \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt \
        api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): the import answers the id map and takes inventory.json alone (#281)"
git push
gh pr create --title "feat(api): the import answers the id map and takes inventory.json alone" --body-file /tmp/pr1.md
```

The body: what changed (the two behaviours and the regenerated contract), the gate's `sha` and `EXIT=0`, the two MUST-RUN mutations with red, mutation 3 "not run", and "Part of #281; plan `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`". Then `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground → `EXIT=0`; `gh pr diff <n> --name-only` lists only the paths staged above (the generated tree counts as one); `gh pr merge --squash`.

---

# Part B — PR 2, the web (lane B)

The web lane owns the wording (the *Exact copy* table); the Android lane maps onto it. Branch for Tasks 2–6: `feat/web-import-photos`, off `main` once PR 1 is merged. Nothing in Part B touches `api/` or a generated file.

## Task 2: A zip reader and writer with no dependency, and base64 of bytes in hand

**Files:**
- Create: `ui/web/src/lib/zip.ts`, `ui/web/src/lib/zip.test.ts`, `ui/web/test/exportFixture.ts`
- Modify: `ui/web/src/lib/base64.ts`, `ui/web/src/lib/base64.test.ts`
- Branch: `feat/web-import-photos`

**Interfaces:**
- Produces `ZipEntry { name: string; method: number; crc32: number; compressedSize: number; uncompressedSize: number; localHeaderOffset: number }` and `class ZipError extends Error`.
- Produces `readEntries(blob: Blob): Promise<ZipEntry[]>` (file order), `readEntry(blob: Blob, entry: ZipEntry, maxBytes: number): Promise<Uint8Array<ArrayBuffer>>`, `writeZip(files: ReadonlyArray<{ name: string; bytes: Uint8Array<ArrayBuffer>; deflate: boolean }>): Promise<Uint8Array<ArrayBuffer>>`, `crc32(bytes: Uint8Array): number`.
- Produces `bytesToBase64(bytes: Uint8Array): string` in `src/lib/base64.ts`.
- Produces, for tests: `A`, `B`, `C`, `D`, `SOURCE_INVENTORY`, `EXPORTED_AT`, `fromBase64`, `pngBytes()`, `manifestBytes()`, `plainExport()`, `zip64Export()`, `manifestObject()`, `nodeFile(bytes, name)` in `ui/web/test/exportFixture.ts`.

**Why no library.** The reader has to work on a `Blob` a slice at a time (a Teams export is gigabytes), which rules out every "unzip the buffer" API; the one library that reads lazily from a `Blob` runs its inflater in a Web Worker started from a `blob:` URL, which this app's CSP forbids and jsdom would not notice (a green suite says nothing about the policy). The platform already has `deflate-raw` in `CompressionStream`/`DecompressionStream` (every browser this SPA supports, and Node, which vitest runs on). What is left is parsing four fixed-layout records and a CRC table — about 250 lines, tested below against archives written by Python's `zipfile`.

- [ ] **Step 1: The failing tests**

Create `ui/web/test/exportFixture.ts`. The base64 below was produced on 2026-09-21 by this script (Python's `zipfile`, which is the independent implementation); it is reproduced here so the fixture can be regenerated, not so it has to be:

```python
# Writes plain.zip and zip64.zip: inventory.json (deflated) then images/{A,C,D}.png (stored).
import io, json, struct, zipfile, zlib
def png1x1():
    def chunk(t, d):
        c = struct.pack('>I', len(d)) + t + d
        return c + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 1, 1, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(b'\x00\x10\x80\xc0')) + chunk(b'IEND', b''))
A, B, C, D = (f'018f4b2c-0000-7000-8000-00000000000{x}' for x in 'abcd')
def item(i, parent, name, number, deleted, photo):
    return {'id': i, 'parent_id': parent, 'name': name, 'description': '', 'quantity': 1,
            'number': number, 'tags': [], 'properties': {}, 'created_at': '2026-09-01T10:00:00Z',
            'updated_at': '2026-09-01T10:00:00Z', 'deleted_at': deleted,
            'image': f'images/{i}.png' if photo else None}
manifest = {'format': 'taldro-export', 'version': 1, 'exported_at': '2026-09-21T10:00:00Z',
            'exported_by': 'Owner',
            'inventory': {'id': '018f4b2c-0000-7000-8000-000000000001', 'name': 'Home',
                          'numbering': 'auto', 'next_number': 3, 'reuse_numbers': False,
                          'created_at': '2026-09-01T10:00:00Z'},
            'members': [{'display_name': 'Owner', 'role': 'owner'}], 'retired_numbers': [],
            'items': [item(A, None, 'Box', '000-001', None, True),
                      item(B, A, 'Lamp', '000-002', None, False),
                      item(C, None, 'Old chair', None, '2026-09-10T10:00:00Z', True),
                      item(D, A, 'Kettle', '000-003', None, True)]}
raw, png = json.dumps(manifest, separators=(',', ':')).encode(), png1x1()
def build(zip64):
    if zip64:
        zipfile.ZIP64_LIMIT, zipfile.ZIP_FILECOUNT_LIMIT = 10, 1   # force every ZIP64 record
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as z:
        when = (2026, 9, 21, 10, 0, 0)
        z.writestr(zipfile.ZipInfo('inventory.json', when), raw, compress_type=zipfile.ZIP_DEFLATED)
        for i in (A, C, D):
            z.writestr(zipfile.ZipInfo(f'images/{i}.png', when), png, compress_type=zipfile.ZIP_STORED)
    return buf.getvalue()
open('plain.zip', 'wb').write(build(False)); open('zip64.zip', 'wb').write(build(True))
```

```ts
/**
 * Export archives for the web's import tests, written by Python's `zipfile` -- an implementation
 * independent of `src/lib/zip.ts` -- with the script in Task 2 of
 * `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`. Four items: A (a box,
 * photographed), B (a lamp inside it, no photograph), C (trashed, photographed) and D (a kettle
 * inside the box, photographed). `plainExport()` is an ordinary archive; `zip64Export()` is the same
 * content with every ZIP64 record forced, which the real export writes past 4 GiB.
 */

export const A = '018f4b2c-0000-7000-8000-00000000000a'
export const B = '018f4b2c-0000-7000-8000-00000000000b'
export const C = '018f4b2c-0000-7000-8000-00000000000c'
export const D = '018f4b2c-0000-7000-8000-00000000000d'
/** The source inventory's id and `exported_at`, as the manifest says them. */
export const SOURCE_INVENTORY = '018f4b2c-0000-7000-8000-000000000001'
export const EXPORTED_AT = '2026-09-21T10:00:00Z'

const PNG_B64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCC'

const MANIFEST_B64 =
  'eyJmb3JtYXQiOiJ0YWxkcm8tZXhwb3J0IiwidmVyc2lvbiI6MSwiZXhwb3J0ZWRfYXQiOiIyMDI2LTA5LTIxVDEwOjAwOjAw' +
  'WiIsImV4cG9ydGVkX2J5IjoiT3duZXIiLCJpbnZlbnRvcnkiOnsiaWQiOiIwMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAw' +
  'MDAwMDAwMDEiLCJuYW1lIjoiSG9tZSIsIm51bWJlcmluZyI6ImF1dG8iLCJuZXh0X251bWJlciI6MywicmV1c2VfbnVtYmVy' +
  'cyI6ZmFsc2UsImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiJ9LCJtZW1iZXJzIjpbeyJkaXNwbGF5X25hbWUi' +
  'OiJPd25lciIsInJvbGUiOiJvd25lciJ9XSwicmV0aXJlZF9udW1iZXJzIjpbXSwiaXRlbXMiOlt7ImlkIjoiMDE4ZjRiMmMt' +
  'MDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhIiwicGFyZW50X2lkIjpudWxsLCJuYW1lIjoiQm94IiwiZGVzY3JpcHRpb24i' +
  'OiIiLCJxdWFudGl0eSI6MSwibnVtYmVyIjoiMDAwLTAwMSIsInRhZ3MiOltdLCJwcm9wZXJ0aWVzIjp7fSwiY3JlYXRlZF9h' +
  'dCI6IjIwMjYtMDktMDFUMTA6MDA6MDBaIiwidXBkYXRlZF9hdCI6IjIwMjYtMDktMDFUMTA6MDA6MDBaIiwiZGVsZXRlZF9h' +
  'dCI6bnVsbCwiaW1hZ2UiOiJpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhLnBuZyJ9LHsiaWQi' +
  'OiIwMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGIiLCJwYXJlbnRfaWQiOiIwMThmNGIyYy0wMDAwLTcwMDAt' +
  'ODAwMC0wMDAwMDAwMDAwMGEiLCJuYW1lIjoiTGFtcCIsImRlc2NyaXB0aW9uIjoiIiwicXVhbnRpdHkiOjEsIm51bWJlciI6' +
  'IjAwMC0wMDIiLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6e30sImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIs' +
  'InVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsImRlbGV0ZWRfYXQiOm51bGwsImltYWdlIjpudWxsfSx7Imlk' +
  'IjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBjIiwicGFyZW50X2lkIjpudWxsLCJuYW1lIjoiT2xkIGNo' +
  'YWlyIiwiZGVzY3JpcHRpb24iOiIiLCJxdWFudGl0eSI6MSwibnVtYmVyIjpudWxsLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6' +
  'e30sImNyZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsInVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAw' +
  'WiIsImRlbGV0ZWRfYXQiOiIyMDI2LTA5LTEwVDEwOjAwOjAwWiIsImltYWdlIjoiaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAw' +
  'MC04MDAwLTAwMDAwMDAwMDAwYy5wbmcifSx7ImlkIjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBkIiwi' +
  'cGFyZW50X2lkIjoiMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhIiwibmFtZSI6IktldHRsZSIsImRlc2Ny' +
  'aXB0aW9uIjoiIiwicXVhbnRpdHkiOjEsIm51bWJlciI6IjAwMC0wMDMiLCJ0YWdzIjpbXSwicHJvcGVydGllcyI6e30sImNy' +
  'ZWF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsInVwZGF0ZWRfYXQiOiIyMDI2LTA5LTAxVDEwOjAwOjAwWiIsImRl' +
  'bGV0ZWRfYXQiOm51bGwsImltYWdlIjoiaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwZC5wbmci' +
  'fV19'

const PLAIN_B64 =
  'UEsDBBQAAAAIAABQNV0F0y5eeAEAADMGAAAOAAAAaW52ZW50b3J5Lmpzb27Vk01LxDAQhv+KvOdU0674kaMnQcGLJ2VZss3s' +
  'GkiTmKa6y9L/Lmm7fiBoi6AYQsoM72Rmnkx3WLlQyQiBKI0KLqONdyGC4YlCrZ2FyBl6J6lFpyx4cZLx86zIb3MueNp3eCda' +
  'biFw82wpgEHbJ7LRhS3EDlpBgOdnq+NlUWacc56dpuMsHfxt5WCwsiIIXLqKktVUSwrariEgm+iSizZx0fshZgyBmpoGRw2x' +
  'kqYmhjKQ/FQ5f195y1DREHS/g9K1N3K7GPLv+wjOJNN1ZjtP6aIOpN4S3s8ZdKSqv2ZsqxIMXgaycZFCbGPMa+8XbgMGRXUZ' +
  'tI/dYwAMj420Ucdt9zR7AOjvTeSiXA/l+OA8haiphti1Y2AwNF59q1FkaK/pK9aVXKeSu299NKbxQ2/XaNl4VMuPqMbSHWBe' +
  'y8pPpVn8Lc1kTAFUfjFLN0YdlA9Sh9EM+vDfbf9Vk/MPmunjVU4eL/Wj8bqiGA1NHbDZv/ldVc9z3r4AUEsDBBQAAAAAAABQ' +
  'NV1WGdc1RQAAAEUAAAAvAAAAaW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwYS5wbmeJUE5HDQoa' +
  'CgAAAA1JSERSAAAAAQAAAAEIAgAAAJB3U94AAAAMSURBVHicYxBoOAAAAfQBUbpjM+UAAAAASUVORK5CYIJQSwMEFAAAAAAA' +
  'AFA1XVYZ1zVFAAAARQAAAC8AAABpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBjLnBuZ4lQTkcN' +
  'ChoKAAAADUlIRFIAAAABAAAAAQgCAAAAkHdT3gAAAAxJREFUeJxjEGg4AAAB9AFRumMz5QAAAABJRU5ErkJgglBLAwQUAAAA' +
  'AAAAUDVdVhnXNUUAAABFAAAALwAAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5niVBO' +
  'Rw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCCUEsBAhQD' +
  'FAAAAAgAAFA1XQXTLl54AQAAMwYAAA4AAAAAAAAAAAAAAIABAAAAAGludmVudG9yeS5qc29uUEsBAhQDFAAAAAAAAFA1XVYZ' +
  '1zVFAAAARQAAAC8AAAAAAAAAAAAAAIABpAEAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGEu' +
  'cG5nUEsBAhQDFAAAAAAAAFA1XVYZ1zVFAAAARQAAAC8AAAAAAAAAAAAAAIABNgIAAGltYWdlcy8wMThmNGIyYy0wMDAwLTcw' +
  'MDAtODAwMC0wMDAwMDAwMDAwMGMucG5nUEsBAhQDFAAAAAAAAFA1XVYZ1zVFAAAARQAAAC8AAAAAAAAAAAAAAIAByAIAAGlt' +
  'YWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nUEsFBgAAAAAEAAQAUwEAAFoDAAAAAA=='

const ZIP64_B64 =
  'UEsDBC0AAAAIAABQNV0F0y5e//////////8OABQAaW52ZW50b3J5Lmpzb24BABAAMwYAAAAAAAB4AQAAAAAAANWTTUvEMBCG' +
  '/4q851TTrviRoydBwYsnZVmyzewaSJOYprrL0v8uabt+IGiLoBhCygzvZGaeTHdYuVDJCIEojQouo413IYLhiUKtnYXIGXon' +
  'qUWnLHhxkvHzrMhvcy542nd4J1puIXDzbCmAQdsnstGFLcQOWkGA52er42VRZpxznp2m4ywd/G3lYLCyIghcuoqS1VRLCtqu' +
  'ISCb6JKLNnHR+yFmDIGamgZHDbGSpiaGMpD8VDl/X3nLUNEQdL+D0rU3crsY8u/7CM4k03VmO0/pog6k3hLezxl0pKq/Zmyr' +
  'EgxeBrJxkUJsY8xr7xduAwZFdRm0j91jAAyPjbRRx233NHsA6O9N5KJcD+X44DyFqKmG2LVjYDA0Xn2rUWRor+kr1pVcp5K7' +
  'b300pvFDb9do2XhUy4+oxtIdYF7Lyk+lWfwtzWRMAVR+MUs3Rh2UD1KH0Qz68N9t/1WT8w+a6eNVTh4v9aPxuqIYDU0dsNm/' +
  '+V1Vz3PevgBQSwMELQAAAAAAAFA1XVYZ1zX//////////y8AFABpbWFnZXMvMDE4ZjRiMmMtMDAwMC03MDAwLTgwMDAtMDAw' +
  'MDAwMDAwMDBhLnBuZwEAEABFAAAAAAAAAEUAAAAAAAAAiVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElE' +
  'QVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCCUEsDBC0AAAAAAABQNV1WGdc1//////////8vABQAaW1hZ2VzLzAxOGY0' +
  'YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwYy5wbmcBABAARQAAAAAAAABFAAAAAAAAAIlQTkcNChoKAAAADUlIRFIA' +
  'AAABAAAAAQgCAAAAkHdT3gAAAAxJREFUeJxjEGg4AAAB9AFRumMz5QAAAABJRU5ErkJgglBLAwQtAAAAAAAAUDVdVhnXNf//' +
  '////////LwAUAGltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nAQAQAEUAAAAAAAAARQAA' +
  'AAAAAACJUE5HDQoaCgAAAA1JSERSAAAAAQAAAAEIAgAAAJB3U94AAAAMSURBVHicYxBoOAAAAfQBUbpjM+UAAAAASUVORK5C' +
  'YIJQSwECLQMtAAAACAAAUDVdBdMuXv//////////DgAUAAAAAAAAAAAAgAEAAAAAaW52ZW50b3J5Lmpzb24BABAAMwYAAAAA' +
  'AAB4AQAAAAAAAFBLAQItAy0AAAAAAABQNV1WGdc1//////////8vABwAAAAAAAAAAACAAf////9pbWFnZXMvMDE4ZjRiMmMt' +
  'MDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDBhLnBuZwEAGABFAAAAAAAAAEUAAAAAAAAAuAEAAAAAAABQSwECLQMtAAAAAAAA' +
  'UDVdVhnXNf//////////LwAcAAAAAAAAAAAAgAH/////aW1hZ2VzLzAxOGY0YjJjLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAw' +
  'MDAwYy5wbmcBABgARQAAAAAAAABFAAAAAAAAAF4CAAAAAAAAUEsBAi0DLQAAAAAAAFA1XVYZ1zX//////////y8AHAAAAAAA' +
  'AAAAAIAB/////2ltYWdlcy8wMThmNGIyYy0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMGQucG5nAQAYAEUAAAAAAAAARQAA' +
  'AAAAAAAEAwAAAAAAAFBLBgYsAAAAAAAAAC0ALQAAAAAAAAAAAAQAAAAAAAAABAAAAAAAAAC7AQAAAAAAAKoDAAAAAAAAUEsG' +
  'BwAAAABlBQAAAAAAAAEAAABQSwUGAAAAAAQABAC7AQAAqgMAAAAA'

export function fromBase64(b64: string): Uint8Array<ArrayBuffer> {
  return Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
}

/** A 1 x 1 PNG: every photograph in both archives. */
export const pngBytes = (): Uint8Array<ArrayBuffer> => fromBase64(PNG_B64)
/** `inventory.json` of both archives, byte for byte. */
export const manifestBytes = (): Uint8Array<ArrayBuffer> => fromBase64(MANIFEST_B64)
export const plainExport = (): Uint8Array<ArrayBuffer> => fromBase64(PLAIN_B64)
export const zip64Export = (): Uint8Array<ArrayBuffer> => fromBase64(ZIP64_B64)

/** The manifest as an object, for a test that needs to say something different in it. */
export function manifestObject(): Record<string, unknown> {
  return JSON.parse(new TextDecoder().decode(manifestBytes())) as Record<string, unknown>
}

/**
 * A `File` in the realm Node's `fetch` brand-checks bodies against. `File` in this environment is
 * jsdom's and the `Request` that `openapi-fetch` builds is Node's, so a jsdom `File` reaches a
 * handler as the thirteen characters `[object File]`; built here, it is the bytes. Every browser
 * sends a real file either way.
 */
export async function nodeFile(bytes: Uint8Array<ArrayBuffer>, name: string): Promise<File> {
  const nodeBuffer = 'node:buffer'
  const { File: NodeFile } = (await import(/* @vite-ignore */ nodeBuffer)) as unknown as {
    File: typeof File
  }
  return new NodeFile([bytes], name, { type: 'application/zip' })
}
```

Create `ui/web/src/lib/zip.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { ZipError, crc32, readEntries, readEntry, writeZip } from '@/lib/zip'
import {
  A,
  C,
  D,
  manifestBytes,
  nodeFile,
  plainExport,
  pngBytes,
  zip64Export,
} from '../../test/exportFixture'

const MB = 1024 * 1024

describe('zip', () => {
  it('reads every entry of an export another implementation wrote, in file order', async () => {
    const file = await nodeFile(plainExport(), 'home.zip')
    const entries = await readEntries(file)
    expect(entries.map((e) => [e.name, e.method])).toEqual([
      ['inventory.json', 8],
      [`images/${A}.png`, 0],
      [`images/${C}.png`, 0],
      [`images/${D}.png`, 0],
    ])
    expect(await readEntry(file, entries[0]!, 32 * MB)).toEqual(manifestBytes())
    expect(await readEntry(file, entries[3]!, 10 * MB)).toEqual(pngBytes())
  })

  /** The export writes ZIP64 past 4 GiB or 65 535 entries: sizes and offsets move to the extra field. */
  it('reads a ZIP64 archive, whose sizes and offsets live in the extra field', async () => {
    const file = await nodeFile(zip64Export(), 'home.zip')
    const entries = await readEntries(file)
    expect(entries.map((e) => e.name)).toEqual([
      'inventory.json',
      `images/${A}.png`,
      `images/${C}.png`,
      `images/${D}.png`,
    ])
    expect(entries[2]!.localHeaderOffset).toBeGreaterThan(0)
    expect(await readEntry(file, entries[0]!, 32 * MB)).toEqual(manifestBytes())
    expect(await readEntry(file, entries[2]!, 10 * MB)).toEqual(pngBytes())
  })

  it('refuses a file that is not a zip', async () => {
    const notZip = await nodeFile(new Uint8Array([0x50, 0x4b, 0x03, 0x04]), 'x.zip')
    await expect(readEntries(notZip)).rejects.toThrow(ZipError)
  })

  /** A damaged photograph is reported as damaged, never uploaded as noise. */
  it('refuses an entry whose bytes do not match their CRC', async () => {
    const bytes = plainExport()
    const entries = await readEntries(await nodeFile(bytes, 'x.zip'))
    const photo = entries[1]!
    bytes[photo.localHeaderOffset + 30 + photo.name.length + 20]! ^= 0xff
    await expect(readEntry(await nodeFile(bytes, 'x.zip'), photo, 10 * MB)).rejects.toThrow(
      'is damaged',
    )
  })

  it('refuses to hold an entry larger than the caller allows', async () => {
    const file = await nodeFile(plainExport(), 'x.zip')
    const [manifest] = await readEntries(file)
    await expect(readEntry(file, manifest!, 100)).rejects.toThrow('larger than it may be')
  })

  /**
   * The one archive the import sends. Checked field by field at the offsets APPNOTE fixes, so this
   * test does not only agree with `readEntries` -- and then read back through it.
   */
  it('writes a one-entry archive whose records say what the format says they must', async () => {
    const manifest = manifestBytes()
    const zip = await writeZip([{ name: 'inventory.json', bytes: manifest, deflate: true }])
    const view = new DataView(zip.buffer)
    expect(view.getUint32(0, true)).toBe(0x04034b50)
    expect(view.getUint16(8, true)).toBe(8)
    expect(view.getUint32(14, true)).toBe(crc32(manifest))
    expect(view.getUint32(22, true)).toBe(manifest.byteLength)
    const end = zip.byteLength - 22
    expect(view.getUint32(end, true)).toBe(0x06054b50)
    expect(view.getUint16(end + 10, true)).toBe(1)
    expect(zip.byteLength).toBeLessThan(manifest.byteLength)

    const file = await nodeFile(zip, 'manifest.zip')
    const [only, ...rest] = await readEntries(file)
    expect(rest).toEqual([])
    expect(only!.name).toBe('inventory.json')
    expect(await readEntry(file, only!, 32 * MB)).toEqual(manifest)
  })

  it('computes CRC-32 exactly as zip does', () => {
    expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926)
  })
})
```

Add to `ui/web/src/lib/base64.test.ts` (import `bytesToBase64` beside the existing imports):

```ts
describe('bytesToBase64', () => {
  const text = (s: string) => new TextEncoder().encode(s)

  it('is standard base64, padding included (RFC 4648 section 10)', () => {
    expect(bytesToBase64(text(''))).toBe('')
    expect(bytesToBase64(text('f'))).toBe('Zg==')
    expect(bytesToBase64(text('fo'))).toBe('Zm8=')
    expect(bytesToBase64(text('foo'))).toBe('Zm9v')
    expect(bytesToBase64(text('foob'))).toBe('Zm9vYg==')
    expect(bytesToBase64(text('fooba'))).toBe('Zm9vYmE=')
    expect(bytesToBase64(text('foobar'))).toBe('Zm9vYmFy')
  })

  /** Across several chunks, so a chunk boundary that padded mid-string would show. */
  it('round-trips bytes longer than one chunk', () => {
    const bytes = Uint8Array.from({ length: 50_001 }, (_, i) => (i * 31) & 255)
    const back = Uint8Array.from(atob(bytesToBase64(bytes)), (c) => c.charCodeAt(0))
    expect(back).toEqual(bytes)
  })
})
```

- [ ] **Step 2: Run them and watch them fail**

`git push -u origin feat/web-import-photos`, then
`w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/lib/zip.test.ts src/lib/base64.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`. `zip.test.ts` fails to import `@/lib/zip` ("Failed to resolve import"); the `bytesToBase64` tests fail with `bytesToBase64 is not a function` (or the import error), while the existing `payloadOf` tests still pass.

- [ ] **Step 3: Implement**

Create `ui/web/src/lib/zip.ts`:

```ts
/**
 * Just enough of the zip format to read an export archive and to write the one-entry archive an
 * import sends, both without a dependency.
 *
 * Reading goes through the central directory and `Blob.slice`, never through the whole file: an
 * export of a large household is gigabytes of photographs, and a browser tab that loaded it whole
 * would be killed before it read the manifest. ZIP64 is read because the export writes it once an
 * archive passes 4 GiB or 65 535 entries, which a photographed inventory reaches.
 *
 * Every size the archive states is a claim. An entry is read at its declared compressed length,
 * inflated no further than its declared size, and checked against its CRC-32 -- so a damaged photo
 * is reported as damaged rather than uploaded as noise, and a manifest that inflates past what it
 * declared stops at the declared size rather than filling the tab's memory.
 */

export interface ZipEntry {
  readonly name: string
  /** 0 is stored, 8 is deflate. The export writes nothing else. */
  readonly method: number
  readonly crc32: number
  readonly compressedSize: number
  readonly uncompressedSize: number
  readonly localHeaderOffset: number
}

export class ZipError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'ZipError'
  }
}

type Bytes = Uint8Array<ArrayBuffer>

const EOCD = 0x06054b50
const ZIP64_LOCATOR = 0x07064b50
const ZIP64_EOCD = 0x06064b50
const CENTRAL = 0x02014b50
const LOCAL = 0x04034b50
const U16_MAX = 0xffff
const U32_MAX = 0xffffffff
const EOCD_LENGTH = 22
const utf8 = new TextDecoder('utf-8')

async function viewOf(blob: Blob, start: number, end: number): Promise<DataView<ArrayBuffer>> {
  if (start < 0 || end > blob.size || start > end) {
    throw new ZipError('the archive is shorter than it says')
  }
  return new DataView(await blob.slice(start, end).arrayBuffer())
}

function u64(view: DataView, at: number): number {
  const n = view.getBigUint64(at, true)
  if (n > BigInt(Number.MAX_SAFE_INTEGER)) throw new ZipError('a size in the archive is too large')
  return Number(n)
}

/** Every entry the central directory lists, in the order the file holds them. */
export async function readEntries(blob: Blob): Promise<ZipEntry[]> {
  const tailLength = Math.min(blob.size, EOCD_LENGTH + U16_MAX)
  const tailStart = blob.size - tailLength
  const tail = await viewOf(blob, tailStart, blob.size)
  let eocd = -1
  for (let i = tailLength - EOCD_LENGTH; i >= 0; i--) {
    if (tail.getUint32(i, true) === EOCD) {
      eocd = i
      break
    }
  }
  if (eocd < 0) throw new ZipError('the file is not a zip archive')

  let count = tail.getUint16(eocd + 10, true)
  let directorySize = tail.getUint32(eocd + 12, true)
  let directoryOffset = tail.getUint32(eocd + 16, true)
  if (count === U16_MAX || directorySize === U32_MAX || directoryOffset === U32_MAX) {
    const locatorAt = tailStart + eocd - 20
    const locator = await viewOf(blob, locatorAt, locatorAt + 20)
    if (locator.getUint32(0, true) !== ZIP64_LOCATOR) {
      throw new ZipError('the archive says it is ZIP64 and has no ZIP64 locator')
    }
    const recordAt = u64(locator, 8)
    const record = await viewOf(blob, recordAt, recordAt + 56)
    if (record.getUint32(0, true) !== ZIP64_EOCD) {
      throw new ZipError('the ZIP64 end record is missing')
    }
    count = u64(record, 32)
    directorySize = u64(record, 40)
    directoryOffset = u64(record, 48)
  }

  const cd = await viewOf(blob, directoryOffset, directoryOffset + directorySize)
  const entries: ZipEntry[] = []
  let at = 0
  for (let n = 0; n < count; n++) {
    if (at + 46 > cd.byteLength || cd.getUint32(at, true) !== CENTRAL) {
      throw new ZipError('the central directory is damaged')
    }
    const method = cd.getUint16(at + 10, true)
    const crc32 = cd.getUint32(at + 16, true)
    let compressedSize = cd.getUint32(at + 20, true)
    let uncompressedSize = cd.getUint32(at + 24, true)
    const nameLength = cd.getUint16(at + 28, true)
    const extraLength = cd.getUint16(at + 30, true)
    const commentLength = cd.getUint16(at + 32, true)
    let localHeaderOffset = cd.getUint32(at + 42, true)
    const nameStart = at + 46
    const extraEnd = nameStart + nameLength + extraLength
    if (extraEnd + commentLength > cd.byteLength) {
      throw new ZipError('the central directory is damaged')
    }
    const name = utf8.decode(new Uint8Array(cd.buffer, cd.byteOffset + nameStart, nameLength))
    // The ZIP64 extra field carries, in this order and only when the 32-bit field is saturated,
    // the uncompressed size, the compressed size and the local header's offset (APPNOTE 4.5.3).
    for (let extra = nameStart + nameLength; extra + 4 <= extraEnd; ) {
      const id = cd.getUint16(extra, true)
      const size = cd.getUint16(extra + 2, true)
      if (id === 0x0001) {
        let field = extra + 4
        if (uncompressedSize === U32_MAX) {
          uncompressedSize = u64(cd, field)
          field += 8
        }
        if (compressedSize === U32_MAX) {
          compressedSize = u64(cd, field)
          field += 8
        }
        if (localHeaderOffset === U32_MAX) localHeaderOffset = u64(cd, field)
      }
      extra += 4 + size
    }
    entries.push({ name, method, crc32, compressedSize, uncompressedSize, localHeaderOffset })
    at = extraEnd + commentLength
  }
  return entries
}

/** One entry's bytes, or a `ZipError` that says why not. Never more than `maxBytes`. */
export async function readEntry(blob: Blob, entry: ZipEntry, maxBytes: number): Promise<Bytes> {
  if (entry.uncompressedSize > maxBytes) throw new ZipError(`${entry.name} is larger than it may be`)
  const header = await viewOf(blob, entry.localHeaderOffset, entry.localHeaderOffset + 30)
  if (header.getUint32(0, true) !== LOCAL) throw new ZipError(`${entry.name} is damaged`)
  const dataStart =
    entry.localHeaderOffset + 30 + header.getUint16(26, true) + header.getUint16(28, true)
  const view = await viewOf(blob, dataStart, dataStart + entry.compressedSize)
  const raw = new Uint8Array(view.buffer, view.byteOffset, view.byteLength)
  let bytes: Bytes
  if (entry.method === 0) bytes = raw
  else if (entry.method === 8) bytes = await inflateRaw(raw, entry.uncompressedSize)
  else throw new ZipError(`${entry.name} is compressed with a method an export does not use`)
  if (bytes.byteLength !== entry.uncompressedSize || crc32(bytes) !== entry.crc32) {
    throw new ZipError(`${entry.name} is damaged`)
  }
  return bytes
}

/** An archive of the given entries: deflated when `deflate` is set, stored otherwise. No ZIP64. */
export async function writeZip(
  files: ReadonlyArray<{ name: string; bytes: Bytes; deflate: boolean }>,
): Promise<Bytes> {
  const encoder = new TextEncoder()
  const locals: Bytes[] = []
  const centrals: Bytes[] = []
  let offset = 0
  for (const file of files) {
    const name: Bytes = new Uint8Array(encoder.encode(file.name))
    const body: Bytes = file.deflate ? await deflateRaw(file.bytes) : file.bytes
    if (file.bytes.byteLength > U32_MAX - 1 || offset > U32_MAX - 1) {
      throw new ZipError('an archive this large needs ZIP64, which this writer does not write')
    }
    const crc = crc32(file.bytes)
    const method = file.deflate ? 8 : 0
    const local = new Uint8Array(30 + name.byteLength)
    const l = new DataView(local.buffer)
    l.setUint32(0, LOCAL, true)
    l.setUint16(4, 20, true)
    l.setUint16(6, 0x0800, true) // the name is UTF-8
    l.setUint16(8, method, true)
    l.setUint16(10, 0, true)
    l.setUint16(12, 0x21, true) // 1980-01-01: a DOS date of zero is not a date
    l.setUint32(14, crc, true)
    l.setUint32(18, body.byteLength, true)
    l.setUint32(22, file.bytes.byteLength, true)
    l.setUint16(26, name.byteLength, true)
    l.setUint16(28, 0, true)
    local.set(name, 30)
    const central = new Uint8Array(46 + name.byteLength)
    const c = new DataView(central.buffer)
    c.setUint32(0, CENTRAL, true)
    c.setUint16(4, 20, true)
    c.setUint16(6, 20, true)
    c.setUint16(8, 0x0800, true)
    c.setUint16(10, method, true)
    c.setUint16(12, 0, true)
    c.setUint16(14, 0x21, true)
    c.setUint32(16, crc, true)
    c.setUint32(20, body.byteLength, true)
    c.setUint32(24, file.bytes.byteLength, true)
    c.setUint16(28, name.byteLength, true)
    c.setUint32(42, offset, true)
    central.set(name, 46)
    locals.push(local, body)
    centrals.push(central)
    offset += local.byteLength + body.byteLength
  }
  const directorySize = centrals.reduce((sum, c) => sum + c.byteLength, 0)
  const end = new Uint8Array(EOCD_LENGTH)
  const e = new DataView(end.buffer)
  e.setUint32(0, EOCD, true)
  e.setUint16(8, files.length, true)
  e.setUint16(10, files.length, true)
  e.setUint32(12, directorySize, true)
  e.setUint32(16, offset, true)
  return concat([...locals, ...centrals, end])
}

function concat(parts: readonly Bytes[]): Bytes {
  const out = new Uint8Array(parts.reduce((sum, p) => sum + p.byteLength, 0))
  let at = 0
  for (const part of parts) {
    out.set(part, at)
    at += part.byteLength
  }
  return out
}

/** Reads a stream to its end, refusing to hold more than `cap` bytes of it. */
async function drain(stream: ReadableStream<Uint8Array>, cap: number): Promise<Bytes> {
  const reader = stream.getReader()
  const chunks: Bytes[] = []
  let total = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    total += value.byteLength
    if (total > cap) {
      await reader.cancel()
      throw new ZipError('an entry inflates to more than it says')
    }
    chunks.push(new Uint8Array(value))
  }
  return concat(chunks)
}

function streamOf(bytes: Bytes): ReadableStream<Bytes> {
  const body = new Response(bytes).body
  if (body === null) throw new ZipError('the bytes could not be read')
  return body
}

function inflateRaw(bytes: Bytes, cap: number): Promise<Bytes> {
  return drain(streamOf(bytes).pipeThrough(new DecompressionStream('deflate-raw')), cap)
}

function deflateRaw(bytes: Bytes): Promise<Bytes> {
  return drain(
    streamOf(bytes).pipeThrough(new CompressionStream('deflate-raw')),
    Number.MAX_SAFE_INTEGER,
  )
}

const CRC_TABLE: Uint32Array = (() => {
  const table = new Uint32Array(256)
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    table[n] = c >>> 0
  }
  return table
})()

/** CRC-32 as zip computes it (the IEEE polynomial, reflected). */
export function crc32(bytes: Uint8Array): number {
  let c = 0xffffffff
  for (const byte of bytes) c = (CRC_TABLE[(c ^ byte) & 0xff] ?? 0) ^ (c >>> 8)
  return (c ^ 0xffffffff) >>> 0
}
```

Append to `ui/web/src/lib/base64.ts`:

```ts
/** A multiple of three, so no chunk but the last is padded and the chunks simply concatenate. */
const CHUNK = 0x3000

/**
 * Standard base64 of bytes already in memory -- a photograph read out of an archive, which has no
 * `Blob` of this page's realm to hand to `FileReader`. `btoa` over one binary string per 12 KiB
 * chunk: the string never grows past the chunk, and `String.fromCharCode` never receives more
 * arguments than an engine accepts.
 */
export function bytesToBase64(bytes: Uint8Array): string {
  const parts: string[] = []
  for (let at = 0; at < bytes.length; at += CHUNK) {
    parts.push(btoa(String.fromCharCode(...bytes.subarray(at, at + CHUNK))))
  }
  return parts.join('')
}
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/lib/zip.test.ts src/lib/base64.test.ts; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations** (none MUST-RUN in this task; the rules here are guarded again end to end by Task 5)

1. In `readEntries`, delete the `if (count === U16_MAX || …)` ZIP64 block → `reads a ZIP64 archive…` fails in `readEntries` with `the central directory is damaged`. Not run.
2. In `readEntry`, drop `|| crc32(bytes) !== entry.crc32` → `refuses an entry whose bytes do not match their CRC` fails on `rejects.toThrow('is damaged')` (it resolves). Not run.
3. In `drain`, drop the `total > cap` refusal → an over-long inflate is no longer caught; `refuses to hold…` still passes (the size check runs first), so this one is guarded only by review — named here so nobody mistakes it for tested. Not run.
4. In `bytesToBase64`, set `CHUNK = 0x3001` → `round-trips bytes longer than one chunk` fails on `expect(back).toEqual(bytes)`. Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/web-import-photos ui/web/src/lib/zip.ts ui/web/src/lib/zip.test.ts ui/web/src/lib/base64.ts ui/web/src/lib/base64.test.ts ui/web/test/exportFixture.ts | git apply`

```bash
git add ui/web/src/lib/zip.ts ui/web/src/lib/zip.test.ts ui/web/src/lib/base64.ts \
        ui/web/src/lib/base64.test.ts ui/web/test/exportFixture.ts
git commit -m "feat(ui): read an export archive and write a one-entry zip, no dependency (#281)"
git push
```

## Task 3: The photo loop and the resume record

**Files:**
- Create: `ui/web/src/routes/inventories/photoLoop.ts`, `ui/web/src/routes/inventories/photoLoop.test.ts`, `ui/web/src/routes/inventories/pendingPhotos.ts`, `ui/web/src/routes/inventories/pendingPhotos.test.ts`
- Branch: `feat/web-import-photos`

**Interfaces:**
- Produces `REASONS`, `Reason = 'trashed' | 'tooLarge' | 'unsupported' | 'unreadable' | 'gone'`, `Tally { expected: number; arrived: number; missed: Record<Reason, number> }`, `ManifestItem { id: string; deleted_at: string | null; image: string | null }`, `PhotoJob { archiveId; itemId; entry }`, `PhotoPlan { jobs; trashed; unmapped }`, `StopReason = 'noAccess' | 'inventoryGone'`, `LoopEnd` (`finished` | `paused` with `done`/`total` | `stopped` with `reason`), `PhotoIo { imageState(inv): Promise<Map<string, boolean>>; upload(inv, itemId, image): Promise<void>; wait(ms): Promise<void> }`, `ArchiveSource { file: Blob; entries: ReadonlyMap<string, ZipEntry> }`, `MAX_PHOTO_BYTES = 10 MiB`, `retryTiming: { baseMs: number }`.
- Produces `planPhotos(items, ids): PhotoPlan`, `emptyTally(plan): Tally`, `mimeOf(entry): string`, `runPhotoLoop({ inv, plan, archive, io, signal, onProgress }): Promise<LoopEnd>`, `apiPhotoIo(): PhotoIo`.
- Produces `PendingPhotos { user: string; inventory: string; source: { inventory: string; exportedAt: string }; ids: Record<string, string> }`, `readPending(user): PendingPhotos | null`, `writePending(record): boolean`, `clearPending(user): void`.
- Consumes `readEntry`, `ZipEntry` (Task 2), `bytesToBase64` (Task 2), `MAX_BODY_BYTES` (`src/lib/imageWrite.ts`), `api`, `unwrap`, `toApiError`, `ApiError`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/inventories/photoLoop.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import type { ErrorCode } from '@/api/errors'
import { bytesToBase64 } from '@/lib/base64'
import { readEntries } from '@/lib/zip'
import type { ZipEntry } from '@/lib/zip'
import { planPhotos, runPhotoLoop } from '@/routes/inventories/photoLoop'
import type {
  ArchiveSource,
  LoopEnd,
  ManifestItem,
  PhotoIo,
} from '@/routes/inventories/photoLoop'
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

function failure(code: ErrorCode, status: number, detail: unknown = null, retryAfter: number | null = null) {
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
```

Create `ui/web/src/routes/inventories/pendingPhotos.test.ts`:

```ts
import { beforeEach, describe, expect, it, vi } from 'vitest'

import {
  clearPending,
  readPending,
  writePending,
} from '@/routes/inventories/pendingPhotos'
import type { PendingPhotos } from '@/routes/inventories/pendingPhotos'
import { A, EXPORTED_AT, SOURCE_INVENTORY } from '../../../test/exportFixture'

const RECORD: PendingPhotos = {
  user: 'owner',
  inventory: 'inv-new',
  source: { inventory: SOURCE_INVENTORY, exportedAt: EXPORTED_AT },
  ids: { [A]: 'item-a' },
}

describe('pendingPhotos', () => {
  beforeEach(() => window.localStorage.clear())

  /** MUST-RUN (W3). One slot per browser, and it is one person's. */
  it('a record is only ever read back for the person who wrote it', () => {
    expect(writePending(RECORD)).toBe(true)
    expect(readPending('owner')).toEqual(RECORD)
    expect(readPending('someone-else')).toBeNull()
  })

  it("clearing for someone else leaves the owner's record where it is", () => {
    writePending(RECORD)
    clearPending('someone-else')
    expect(readPending('owner')).toEqual(RECORD)
    clearPending('owner')
    expect(readPending('owner')).toBeNull()
  })

  it('a record that is not one is ignored rather than trusted', () => {
    window.localStorage.setItem('taldro.importPhotos.v1', '{"user":"owner","ids":[1]}')
    expect(readPending('owner')).toBeNull()
    window.localStorage.setItem('taldro.importPhotos.v1', 'not json')
    expect(readPending('owner')).toBeNull()
  })

  it('a browser that refuses storage costs the later resume, never the run', () => {
    const refuse = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('full', 'QuotaExceededError')
    })
    expect(writePending(RECORD)).toBe(false)
    refuse.mockRestore()
  })
})
```

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/photoLoop.test.ts src/routes/inventories/pendingPhotos.test.ts; echo "EXIT=$?"'` → `EXIT=1`, both files failing to resolve their module under test.

- [ ] **Step 3: Implement**

Create `ui/web/src/routes/inventories/photoLoop.ts`:

```ts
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
```

Create `ui/web/src/routes/inventories/pendingPhotos.ts`:

```ts
/**
 * The one thing the web remembers about an import between visits: which photographs are still
 * owed, and to whom (decided questions 5 and 6).
 *
 * Ids and the file's fingerprint only -- the same kind of pointer as the last-inventory id this
 * app already keeps -- and never a token, a name or a count, which are server state and would go
 * stale here (CLAUDE.md). One slot: a new import by anyone replaces it, and it is read back only
 * for the person who wrote it.
 */
const KEY = 'taldro.importPhotos.v1'

export interface PendingPhotos {
  /** Who started the import. Nobody else is ever offered this record. */
  user: string
  /** The inventory the import made. */
  inventory: string
  /** What the file said about itself, so a resume refuses a different file. */
  source: { inventory: string; exportedAt: string }
  /** Archive item id -> the item it became, for every live item whose photograph is owed. */
  ids: Record<string, string>
}

export function readPending(user: string): PendingPhotos | null {
  let raw: string | null
  try {
    raw = window.localStorage.getItem(KEY)
  } catch {
    return null
  }
  if (raw === null) return null
  let record: unknown
  try {
    record = JSON.parse(raw)
  } catch {
    return null
  }
  return isPending(record) && record.user === user ? record : null
}

/** False when the browser refused: the run still works, only a later visit cannot continue it. */
export function writePending(record: PendingPhotos): boolean {
  try {
    window.localStorage.setItem(KEY, JSON.stringify(record))
    return true
  } catch {
    return false
  }
}

/** Only the owner's own record: clearing for whoever is signed in must not wipe someone else's. */
export function clearPending(user: string): void {
  if (readPending(user) === null) return
  try {
    window.localStorage.removeItem(KEY)
  } catch {
    // Nothing to clear in a browser that refuses storage.
  }
}

function isPending(v: unknown): v is PendingPhotos {
  if (typeof v !== 'object' || v === null) return false
  const r = v as Record<string, unknown>
  const source = r['source']
  const ids = r['ids']
  if (typeof source !== 'object' || source === null) return false
  const s = source as Record<string, unknown>
  return (
    typeof r['user'] === 'string' &&
    typeof r['inventory'] === 'string' &&
    typeof s['inventory'] === 'string' &&
    typeof s['exportedAt'] === 'string' &&
    typeof ids === 'object' &&
    ids !== null &&
    !Array.isArray(ids) &&
    Object.values(ids).every((id) => typeof id === 'string')
  )
}
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/photoLoop.test.ts src/routes/inventories/pendingPhotos.test.ts; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. **MUST-RUN (W2).** In `runPhotoLoop`, delete the head `if (has === true) { tally.arrived += 1 } else ` (leaving `if (has === undefined) …`) → `a run skips every item the server says already has its photograph` fails on `expect(f.sent).toEqual(['item-d'])` (it is `['item-a', 'item-d']`).
2. **MUST-RUN (W3).** In `readPending`, return `isPending(record) ? record : null` → `a record is only ever read back for the person who wrote it` fails on `expect(readPending('someone-else')).toBeNull()`.
3. **MUST-RUN (W5).** In `verdict`, `case 'forbidden': return 'retry'` → `a 403 stops the run and nothing else is sent` fails on `expect(f.attempts).toEqual(['item-a'])` (three attempts, then a pause).
4. In `verdict`, return `'gone'` for every `not_found` → `a 404 for the inventory stops the run…` fails on the first `toEqual` (`finished`, not `stopped`). Not run.
5. In `runPhotoLoop`, drop `if (entry.uncompressedSize > MAX_PHOTO_BYTES)` and the envelope check → no test goes red with a 69-byte fixture; guarded by decided question 12 and review, named so nobody mistakes it for tested. Not run.
6. In `attempt`, set `ATTEMPTS = 1` → `a dropped connection is retried twice…` fails on `expect(f.attempts)…`. Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/web-import-photos ui/web/src/routes/inventories/photoLoop.ts ui/web/src/routes/inventories/photoLoop.test.ts ui/web/src/routes/inventories/pendingPhotos.ts ui/web/src/routes/inventories/pendingPhotos.test.ts | git apply`

```bash
git add ui/web/src/routes/inventories/photoLoop.ts ui/web/src/routes/inventories/photoLoop.test.ts \
        ui/web/src/routes/inventories/pendingPhotos.ts ui/web/src/routes/inventories/pendingPhotos.test.ts
git commit -m "feat(ui): the photo loop an import runs after itself, and the record that resumes it (#281)"
git push
```

## Task 4: The wording, and reading an export before anything is sent

**Files:**
- Modify: `ui/web/src/routes/inventories/importCopy.ts`
- Create: `ui/web/src/routes/inventories/importCopy.test.ts`, `ui/web/src/routes/inventories/importArchive.ts`, `ui/web/src/routes/inventories/importArchive.test.ts`
- Branch: `feat/web-import-photos`

**Interfaces:**
- Changes `TOO_LARGE`; changes `done(name: string, items: number, tally: Tally): string`; adds `STAY`, `CONTINUE`, `FORGET`, `count(n, one, many)`, `missed(reason: Reason, n: number)`, `summary(name, items, tally)`, `uploading(at, total)`, `paused(at, total)`, `pending(name)`, `wrongFile(name)`, `stoppedNoAccess(name)`, `stoppedGone(name)`, `openInventory(name)` — exactly the *Exact copy* table.
- Produces `MAX_MANIFEST_BYTES = 33_554_432`, `MAX_IMPORT_BYTES = 12_582_912`, `ExportManifest`, `ExportFile { file; entries; manifest; manifestBytes }`, `class ImportRefusal extends Error { readonly sentence: string }`, `readExport(file: Blob): Promise<ExportFile>`, `zipManifest(e: ExportFile, limit?: number): Promise<Uint8Array<ArrayBuffer>>`.
- Consumes `Reason`, `Tally`, `REASONS`, `ManifestItem` (Task 3), `readEntries`, `readEntry`, `writeZip` (Task 2).

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/inventories/importCopy.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import * as copy from '@/routes/inventories/importCopy'
import type { Reason, Tally } from '@/routes/inventories/photoLoop'

function tally(expected = 0, arrived = 0, missed: Partial<Record<Reason, number>> = {}): Tally {
  return {
    expected,
    arrived,
    missed: { trashed: 0, tooLarge: 0, unsupported: 0, unreadable: 0, gone: 0, ...missed },
  }
}

describe('importCopy', () => {
  it('says what an import made in one sentence, singular at one', () => {
    expect(copy.done('Home', 1, tally())).toBe('Imported Home: 1 item.')
    expect(copy.done('Home', 12, tally(1, 0))).toBe('Imported Home: 12 items, 0 of 1 photo.')
    expect(copy.done('Home', 3, tally(2, 2))).toBe('Imported Home: 3 items, 2 of 2 photos.')
  })

  it.each([
    ['trashed', '1 photo belongs to an item in the trash and was not brought across.', '2 photos belong to items in the trash and were not brought across.'],
    ['tooLarge', '1 photo is larger than this server accepts.', '2 photos are larger than this server accepts.'],
    ['unsupported', '1 photo is in a format this server does not store.', '2 photos are in a format this server does not store.'],
    ['unreadable', '1 photo could not be read from the file.', '2 photos could not be read from the file.'],
    ['gone', '1 photo was not uploaded because its item was deleted in the meantime.', '2 photos were not uploaded because their items were deleted in the meantime.'],
  ] as const)('says why %s photographs did not arrive, one and many', (reason, one, two) => {
    expect(copy.missed(reason, 1)).toBe(one)
    expect(copy.missed(reason, 2)).toBe(two)
  })

  it('names only the reasons that happened, in a fixed order, after the first sentence', () => {
    expect(copy.summary('Home', 3, tally(2, 1, { gone: 1, trashed: 2 }))).toBe(
      'Imported Home: 3 items, 1 of 2 photos. 2 photos belong to items in the trash and were not brought across. 1 photo was not uploaded because its item was deleted in the meantime.',
    )
    expect(copy.summary('Home', 3, tally(2, 2))).toBe('Imported Home: 3 items, 2 of 2 photos.')
  })

  it('says every other line of the table exactly', () => {
    expect(copy.TOO_LARGE).toBe(
      'The items in that file come to more than this server takes in one import (12 MB).',
    )
    expect(copy.STAY).toBe('Leaving pauses the upload; you can continue later with the same file.')
    expect(copy.CONTINUE).toBe('Continue uploading photos')
    expect(copy.FORGET).toBe('Stop uploading photos')
    expect(copy.uploading(12, 340)).toBe('Uploading photos: 12 of 340.')
    expect(copy.paused(12, 340)).toBe(
      'The photo upload paused at 12 of 340: the connection dropped or the server was busy.',
    )
    expect(copy.pending('Home')).toBe(
      'Photos for Home are not all uploaded yet. Choose the file it was imported from to continue.',
    )
    expect(copy.wrongFile('Home')).toBe('That is not the file Home was imported from.')
    expect(copy.stoppedNoAccess('Home')).toBe(
      'The photo upload stopped: you can no longer change Home.',
    )
    expect(copy.stoppedGone('Home')).toBe(
      'The photo upload stopped: Home is gone, or you are no longer a member of it.',
    )
    expect(copy.openInventory('Home')).toBe('Open Home')
  })
})
```

Create `ui/web/src/routes/inventories/importArchive.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { readEntries, readEntry, writeZip } from '@/lib/zip'
import {
  MAX_IMPORT_BYTES,
  MAX_MANIFEST_BYTES,
  readExport,
  zipManifest,
} from '@/routes/inventories/importArchive'
import * as copy from '@/routes/inventories/importCopy'
import {
  A,
  B,
  C,
  D,
  EXPORTED_AT,
  SOURCE_INVENTORY,
  manifestBytes,
  manifestObject,
  nodeFile,
  plainExport,
} from '../../../test/exportFixture'

async function manifestZip(edit: (doc: Record<string, unknown>) => void) {
  const doc = manifestObject()
  edit(doc)
  const bytes = new Uint8Array(new TextEncoder().encode(JSON.stringify(doc)))
  return writeZip([{ name: 'inventory.json', bytes, deflate: true }])
}

describe('importArchive', () => {
  it('reads the manifest of an export and keeps its bytes exactly as the file holds them', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    expect(e.manifest.inventory).toEqual({ id: SOURCE_INVENTORY, name: 'Home' })
    expect(e.manifest.exported_at).toBe(EXPORTED_AT)
    expect(e.manifest.items.map((i) => i.id)).toEqual([A, B, C, D])
    expect(e.manifestBytes).toEqual(manifestBytes())
    expect(e.entries.size).toBe(4)
  })

  it('zips inventory.json alone, byte for byte, for the request', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    const file = await nodeFile(await zipManifest(e), 'request.zip')
    const entries = await readEntries(file)
    expect(entries.map((x) => x.name)).toEqual(['inventory.json'])
    expect(await readEntry(file, entries[0]!, MAX_MANIFEST_BYTES)).toEqual(manifestBytes())
  })

  it('refuses a manifest-only archive over the ceiling before it is sent', async () => {
    const e = await readExport(await nodeFile(plainExport(), 'home.zip'))
    await expect(zipManifest(e, 100)).rejects.toThrow(`${copy.TOO_LARGE} ${copy.NOTHING_KEPT}`)
  })

  it.each([
    ['a file that is not a zip', async () => new Uint8Array([1, 2, 3, 4]), copy.NOT_A_ZIP],
    [
      'a zip whose first entry is not the manifest',
      async () => writeZip([{ name: 'hello.txt', bytes: new Uint8Array([104, 105]), deflate: false }]),
      copy.NOT_AN_EXPORT,
    ],
    ["another tool's file", () => manifestZip((d) => (d['format'] = 'other-tool')), copy.NOT_AN_EXPORT],
    ['a newer version', () => manifestZip((d) => (d['version'] = 2)), copy.TOO_NEW],
    ['a manifest without items', () => manifestZip((d) => delete d['items']), copy.NOT_AN_EXPORT],
  ])('refuses %s before any request, with the sentence the server would say', async (_, make, sentence) => {
    const file = await nodeFile(await make(), 'x.zip')
    await expect(readExport(file)).rejects.toThrow(`${sentence} ${copy.NOTHING_KEPT}`)
  })

  /** Two crates, two containers, one number: the API pins its own copy of each. */
  it('holds the two ceilings the API holds', () => {
    expect(MAX_IMPORT_BYTES).toBe(12_582_912)
    expect(MAX_MANIFEST_BYTES).toBe(33_554_432)
  })
})
```

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/importCopy.test.ts src/routes/inventories/importArchive.test.ts; echo "EXIT=$?"'` → `EXIT=1`: `importArchive.test.ts` cannot resolve its module; in `importCopy.test.ts`, `copy.missed is not a function` and `done` answers `Imported Home: 1 items, [object Object] photos.`

- [ ] **Step 3: Implement**

Replace `ui/web/src/routes/inventories/importCopy.ts` with:

```ts
// Every user-visible string of the import, in one place, so the Android lane has one file to
// diff against and the two products cannot drift into saying different things about the same
// failure. The "Exact copy" table of `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`
// is this file in Markdown; a change here is a change to that table and to `ImportCopy.kt` with it.

import { retryAfterSeconds } from '@/auth/copy'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'

import { REASONS } from './photoLoop'
import type { Reason, Tally } from './photoLoop'

export const TITLE = 'Import'
export const ACTION = 'Import an inventory'
export const HELPER =
  'Restore a zip made by Export inventory, from this server or another one. It becomes a new inventory that only you are in.'
export const MEMBERS_NOTE = 'Other members are not brought across; you become the owner.'
export const PICK = 'Choose a file'
export const BUSY = 'Importing…'
export const WORKING = 'Reading the file and building the inventory. This can take a few minutes.'
export const CANCELLED = 'No file chosen.'
export const NOTHING_KEPT = 'Nothing was created — an import is all or nothing.'
export const TOO_LARGE =
  'The items in that file come to more than this server takes in one import (12 MB).'
export const NOT_A_ZIP = 'That file is not a zip archive.'
export const NOT_AN_EXPORT = 'That zip is not a taldro export.'
export const TOO_NEW = 'That export was made by a newer version of taldro than this server runs.'
export const SERVER_BUSY = 'Another import is running on this server. Try again in a moment.'
export const TOO_MANY_ITEMS = 'That export has more items than this server allows in one inventory.'
export const FAILED = 'The import did not finish.'
export const STAY = 'Leaving pauses the upload; you can continue later with the same file.'
export const CONTINUE = 'Continue uploading photos'
export const FORGET = 'Stop uploading photos'

export function damaged(detail: string): string {
  return `That export file is damaged: ${detail}`
}

/** `1 item`, `3 items`: the one plural rule of this table, and Android's `ImportCopy.count`. */
export function count(n: number, one: string, many: string): string {
  return n === 1 ? `1 ${one}` : `${n} ${many}`
}

export function done(name: string, items: number, tally: Tally): string {
  const made = `Imported ${name}: ${count(items, 'item', 'items')}`
  if (tally.expected === 0) return `${made}.`
  return `${made}, ${tally.arrived} of ${count(tally.expected, 'photo', 'photos')}.`
}

export function missed(reason: Reason, n: number): string {
  const one = n === 1
  switch (reason) {
    case 'trashed':
      return one
        ? '1 photo belongs to an item in the trash and was not brought across.'
        : `${n} photos belong to items in the trash and were not brought across.`
    case 'tooLarge':
      return one
        ? '1 photo is larger than this server accepts.'
        : `${n} photos are larger than this server accepts.`
    case 'unsupported':
      return one
        ? '1 photo is in a format this server does not store.'
        : `${n} photos are in a format this server does not store.`
    case 'unreadable':
      return one
        ? '1 photo could not be read from the file.'
        : `${n} photos could not be read from the file.`
    case 'gone':
      return one
        ? '1 photo was not uploaded because its item was deleted in the meantime.'
        : `${n} photos were not uploaded because their items were deleted in the meantime.`
  }
}

/** What arrived, then why the rest did not, in the order `REASONS` gives -- only what happened. */
export function summary(name: string, items: number, tally: Tally): string {
  const why = REASONS.filter((r) => tally.missed[r] > 0).map((r) => missed(r, tally.missed[r]))
  return [done(name, items, tally), ...why].join(' ')
}

export function uploading(at: number, total: number): string {
  return `Uploading photos: ${at} of ${total}.`
}

export function paused(at: number, total: number): string {
  return `The photo upload paused at ${at} of ${total}: the connection dropped or the server was busy.`
}

export function pending(name: string): string {
  return `Photos for ${name} are not all uploaded yet. Choose the file it was imported from to continue.`
}

export function wrongFile(name: string): string {
  return `That is not the file ${name} was imported from.`
}

export function stoppedNoAccess(name: string): string {
  return `The photo upload stopped: you can no longer change ${name}.`
}

export function stoppedGone(name: string): string {
  return `The photo upload stopped: ${name} is gone, or you are no longer a member of it.`
}

/** Web only: Android closes onto the inventory itself when the run ends. */
export function openInventory(name: string): string {
  return `Open ${name}`
}
```

…followed, unchanged, by today's `whenAgain`, `onceAMinute` and `importFailure` (with their doc comments), which move below the new functions without an edit.

Create `ui/web/src/routes/inventories/importArchive.ts`:

```ts
import { readEntries, readEntry, writeZip } from '@/lib/zip'
import type { ZipEntry } from '@/lib/zip'

import * as copy from './importCopy'
import type { ManifestItem } from './photoLoop'

/** The API's `import::MAX_MANIFEST_BYTES`: the most `inventory.json` it reads, inflated. */
export const MAX_MANIFEST_BYTES = 33_554_432

/**
 * The API's `import::MAX_IMPORT_BYTES`: the most it takes in one import request (12 MiB, measured
 * -- decided question 2). Checked here so a file that cannot be imported does not spend the
 * one-a-minute cooldown finding out. The API pins its own copy; the two ship as two containers.
 */
export const MAX_IMPORT_BYTES = 12_582_912

export interface ExportManifest {
  format: 'taldro-export'
  version: 1
  exported_at: string
  inventory: { id: string; name: string }
  items: ManifestItem[]
}

export interface ExportFile {
  file: Blob
  entries: ReadonlyMap<string, ZipEntry>
  manifest: ExportManifest
  /** `inventory.json` exactly as the file holds it: sent byte for byte, never re-serialised. */
  manifestBytes: Uint8Array<ArrayBuffer>
}

/** A file refused before any request, with the sentence the server would have answered. */
export class ImportRefusal extends Error {
  readonly sentence: string

  constructor(sentence: string) {
    super(sentence)
    this.name = 'ImportRefusal'
    this.sentence = sentence
  }
}

function refuse(sentence: string): ImportRefusal {
  return new ImportRefusal(`${sentence} ${copy.NOTHING_KEPT}`)
}

/**
 * The file the person chose, read as an export: its entries from the central directory, its
 * manifest from the first entry. Nothing but the manifest is read here -- the photographs are
 * read one at a time, later, by the loop -- so a file of any size costs one manifest of memory.
 */
export async function readExport(file: Blob): Promise<ExportFile> {
  let list: ZipEntry[]
  try {
    list = await readEntries(file)
  } catch {
    throw refuse(copy.NOT_A_ZIP)
  }
  const first = list[0]
  if (first === undefined || first.name !== 'inventory.json') throw refuse(copy.NOT_AN_EXPORT)
  if (first.uncompressedSize > MAX_MANIFEST_BYTES) throw refuse(copy.TOO_LARGE)
  let manifestBytes: Uint8Array<ArrayBuffer>
  try {
    manifestBytes = await readEntry(file, first, MAX_MANIFEST_BYTES)
  } catch {
    throw refuse(copy.damaged('inventory.json: cannot be read'))
  }
  return {
    file,
    entries: new Map(list.map((e) => [e.name, e])),
    manifest: parseManifest(manifestBytes),
    manifestBytes,
  }
}

/** The request body: `inventory.json` alone, deflated. `limit` is the API's, and a test seam. */
export async function zipManifest(
  e: ExportFile,
  limit: number = MAX_IMPORT_BYTES,
): Promise<Uint8Array<ArrayBuffer>> {
  const zip = await writeZip([{ name: 'inventory.json', bytes: e.manifestBytes, deflate: true }])
  if (zip.byteLength > limit) throw refuse(copy.TOO_LARGE)
  return zip
}

/**
 * Only what the client reads, checked: the two gate fields, the fingerprint, and each item's id,
 * trash date and photograph. The server validates the rest and says so in its own sentence.
 */
function parseManifest(bytes: Uint8Array): ExportManifest {
  let doc: unknown
  try {
    doc = JSON.parse(new TextDecoder().decode(bytes))
  } catch {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  if (typeof doc !== 'object' || doc === null) throw refuse(copy.NOT_AN_EXPORT)
  const d = doc as Record<string, unknown>
  const version = d['version']
  if (d['format'] !== 'taldro-export' || typeof version !== 'number' || version < 1) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  if (version > 1) throw refuse(copy.TOO_NEW)
  const exportedAt = d['exported_at']
  const inventory = d['inventory']
  const items = d['items']
  if (typeof exportedAt !== 'string' || typeof inventory !== 'object' || inventory === null) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  const inv = inventory as Record<string, unknown>
  const id = inv['id']
  const name = inv['name']
  if (typeof id !== 'string' || typeof name !== 'string' || !isItems(items)) {
    throw refuse(copy.NOT_AN_EXPORT)
  }
  return { format: 'taldro-export', version: 1, exported_at: exportedAt, inventory: { id, name }, items }
}

function isItems(v: unknown): v is ManifestItem[] {
  return Array.isArray(v) && v.every(isItem)
}

function isItem(v: unknown): v is ManifestItem {
  if (typeof v !== 'object' || v === null) return false
  const i = v as Record<string, unknown>
  const deleted = i['deleted_at']
  const image = i['image']
  return (
    typeof i['id'] === 'string' &&
    (deleted === null || typeof deleted === 'string') &&
    (image === null || typeof image === 'string')
  )
}
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/importCopy.test.ts src/routes/inventories/importArchive.test.ts; echo "EXIT=$?"'` → `EXIT=0`. (`ImportPanel.test.tsx` is red from here until Task 5 rewrites it: it still calls `done` with three numbers. Nothing else imports `done`.)

- [ ] **Step 5: The mutations**

1. In `summary`, drop the `.filter(...)` → `names only the reasons that happened…` fails on its second `toBe` (five zero-count sentences appended). Not run.
2. In `zipManifest`, drop the `limit` check → `refuses a manifest-only archive over the ceiling before it is sent` fails on `rejects.toThrow(...)` (it resolves). Not run.
3. In `parseManifest`, drop `if (version > 1) throw refuse(copy.TOO_NEW)` → the `a newer version` row fails on `rejects.toThrow('That export was made by a newer version…')`. Not run.
4. In `readExport`, drop the `first.name !== 'inventory.json'` clause → the `a zip whose first entry is not the manifest` row fails (it rejects later, with `That zip is not a taldro export.` only if the JSON parse fails — `hi` is not JSON, so it rejects with the same sentence: **this mutation survives**, and it is listed as the case where the JSON parse is the backstop). Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/web-import-photos ui/web/src/routes/inventories/importCopy.ts ui/web/src/routes/inventories/importCopy.test.ts ui/web/src/routes/inventories/importArchive.ts ui/web/src/routes/inventories/importArchive.test.ts | git apply`

```bash
git add ui/web/src/routes/inventories/importCopy.ts ui/web/src/routes/inventories/importCopy.test.ts \
        ui/web/src/routes/inventories/importArchive.ts ui/web/src/routes/inventories/importArchive.test.ts
git commit -m "feat(ui): the import's wording for photographs, and refusals before the request (#281)"
git push
```

## Task 5: The panel runs the photographs after the import

**Files:**
- Modify: `ui/web/src/routes/inventories/useImportInventory.ts`, `ui/web/src/routes/inventories/ImportPanel.tsx`, `ui/web/src/routes/inventories/ImportPanel.test.tsx`, `ui/web/test/handlers.ts`
- Branch: `feat/web-import-photos`

**Interfaces:**
- Changes `useImportInventory(): UseMutationResult<ImportSummary, ApiError, Uint8Array<ArrayBuffer>>` — the variable is the request body (`zipManifest`'s bytes), no longer a `File`.
- `ImportPanel()` renders `null` until `useSession()` answers, then `<Panel key={user} user={user} />`.
- Consumes everything from Tasks 2–4, `useInventories` (`./useInventories`), `useSession` (`@/auth/useSession`), `useToast`.

- [ ] **Step 1: The failing tests**

In `ui/web/test/handlers.ts`, the default import answer gains the id map (the schema requires it since PR 1):

```ts
  http.post(`${base}/inventories/import`, () =>
    HttpResponse.json(
      {
        inventory: { ...inventory, id: 'inv-imported', name: 'Home' },
        items: 0,
        photos: 0,
        trashed: 0,
        ids: {},
      },
      { status: 201 },
    ),
  ),
```

Replace `ui/web/src/routes/inventories/ImportPanel.test.tsx` with:

```tsx
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { bytesToBase64 } from '@/lib/base64'
import { readEntries, readEntry, writeZip } from '@/lib/zip'
import { ImportPanel } from '@/routes/inventories/ImportPanel'
import * as copy from '@/routes/inventories/importCopy'
import { readPending, writePending } from '@/routes/inventories/pendingPhotos'
import type { PendingPhotos } from '@/routes/inventories/pendingPhotos'
import { retryTiming } from '@/routes/inventories/photoLoop'
import {
  A,
  B,
  C,
  D,
  EXPORTED_AT,
  SOURCE_INVENTORY,
  manifestBytes,
  manifestObject,
  nodeFile,
  plainExport,
  pngBytes,
} from '../../../test/exportFixture'
import { envelope, inventory, item, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const NEW_INV = '44444444-4444-7444-8444-444444444444'
const MADE = { ...inventory, id: NEW_INV, name: 'Home', item_count: 3 }
const IDS = { [A]: 'item-a', [B]: 'item-b', [C]: 'item-c', [D]: 'item-d' }
const IMAGE = {
  url: '/x',
  thumb_url: '/x?size=thumb',
  mime: 'image/png',
  width: 1,
  height: 1,
  size: 69,
  updated_at: '2026-09-21T10:00:00Z',
}
const SUMMARY =
  'Imported Home: 3 items, 2 of 2 photos. 1 photo belongs to an item in the trash and was not brought across.'
const RECORD: PendingPhotos = {
  user: user.id,
  inventory: NEW_INV,
  source: { inventory: SOURCE_INVENTORY, exportedAt: EXPORTED_AT },
  ids: { [A]: 'item-a', [D]: 'item-d' },
}

/**
 * The server the panel talks to, with the inventory the import makes already in it: its three live
 * items (the fixture's A, B and D -- C arrives in the trash) and which of them have a photograph.
 * `patch` may answer a PATCH itself; `undefined` lets it land.
 */
function fakeServer(
  opts: {
    has?: string[]
    patch?: (id: string, attempt: number) => Response | undefined
    importAnswer?: () => Response
  } = {},
) {
  const images = new Set(opts.has ?? [])
  const tries = new Map<string, number>()
  const patched: string[] = []
  const bodies: unknown[] = []
  const listed: number[] = []
  let sent: ArrayBuffer | null = null
  server.use(
    http.get(`${base}/inventories`, () => HttpResponse.json([inventory, MADE])),
    http.post(`${base}/inventories/import`, async ({ request }) => {
      sent = await request.arrayBuffer()
      return (
        opts.importAnswer?.() ??
        HttpResponse.json(
          { inventory: MADE, items: 3, photos: 0, trashed: 1, ids: IDS },
          { status: 201 },
        )
      )
    }),
    http.get(`${base}/inventories/${NEW_INV}/items`, () => {
      listed.push(1)
      return HttpResponse.json({
        items: ['item-a', 'item-b', 'item-d'].map((id, n) =>
          item(n, { id, image: images.has(id) ? IMAGE : null }),
        ),
        next_cursor: null,
      })
    }),
    http.patch(`${base}/inventories/${NEW_INV}/items/:id`, async ({ params, request }) => {
      const id = String(params['id'])
      const n = (tries.get(id) ?? 0) + 1
      tries.set(id, n)
      patched.push(id)
      bodies.push(await request.json())
      const answer = opts.patch?.(id, n)
      if (answer !== undefined) return answer
      images.add(id)
      return HttpResponse.json(item(0, { id, image: IMAGE }))
    }),
  )
  return { patched, bodies, images, listed, sent: () => sent }
}

async function choose(bytes: Uint8Array<ArrayBuffer> = plainExport()) {
  await userEvent.upload(
    await screen.findByLabelText(copy.PICK),
    await nodeFile(bytes, 'home-2026-09-21.zip'),
  )
}

async function importIt(bytes: Uint8Array<ArrayBuffer> = plainExport()) {
  await choose(bytes)
  await userEvent.click(screen.getByRole('button', { name: copy.ACTION }))
}

function fails(status: number, code: string, details: unknown) {
  server.use(
    http.post(`${base}/inventories/import`, () =>
      HttpResponse.json(envelope(code, 'whatever the API would have said', details), { status }),
    ),
  )
}

describe('ImportPanel', () => {
  beforeEach(() => {
    window.localStorage.clear()
    retryTiming.baseMs = 0
  })
  afterEach(() => {
    retryTiming.baseMs = 1000
  })

  /** MUST-RUN (W1). The whole point of issue #281: no request carries a photograph. */
  it('sends inventory.json alone, then each photograph to the item the id map names', async () => {
    const api = fakeServer()
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    const request = await nodeFile(new Uint8Array(api.sent()!), 'sent.zip')
    const entries = await readEntries(request)
    const names = entries.map((e) => e.name)
    expect(names).toEqual(['inventory.json'])
    expect(await readEntry(request, entries[0]!, 1 << 25)).toEqual(manifestBytes())
    expect(api.patched).toEqual(['item-a', 'item-d'])
    const photo = { image: { base64: bytesToBase64(pngBytes()), mime: 'image/png' } }
    expect(api.bodies).toEqual([photo, photo])
    expect(readPending(user.id)).toBeNull()
  })

  it('opens what it made from the summary', async () => {
    fakeServer()
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt()
    await userEvent.click(await screen.findByRole('button', { name: copy.openInventory('Home') }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${NEW_INV}`))
  })

  it('an import without photographs opens what it made at once, as it always did', async () => {
    fakeServer({
      importAnswer: () =>
        HttpResponse.json({ inventory: MADE, items: 3, photos: 0, trashed: 1, ids: IDS }, { status: 201 }),
    })
    const doc = manifestObject()
    for (const i of doc['items'] as { image: string | null }[]) i.image = null
    const bare = await writeZip([
      { name: 'inventory.json', bytes: new Uint8Array(new TextEncoder().encode(JSON.stringify(doc))), deflate: true },
    ])
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt(bare)
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${NEW_INV}`))
    expect(await screen.findByText('Imported Home: 3 items.')).toBeInTheDocument()
  })

  it('says what is happening while the request is in flight and disables the button', async () => {
    fakeServer({
      importAnswer: () => {
        throw new Error('unreachable')
      },
    })
    server.use(
      http.post(`${base}/inventories/import`, async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    await importIt()
    expect(await screen.findByText(copy.WORKING)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: copy.BUSY })).toBeDisabled()
  })

  it('a dropped connection pauses the run, and Continue sends only what did not arrive', async () => {
    let healed = false
    const api = fakeServer({
      patch: (id) => (id === 'item-d' && !healed ? HttpResponse.error() : undefined),
    })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByText(copy.paused(1, 2))).toBeInTheDocument()
    expect(api.patched).toEqual(['item-a', 'item-d', 'item-d', 'item-d'])
    healed = true
    await userEvent.click(screen.getByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    expect(api.patched.filter((id) => id === 'item-a')).toHaveLength(1)
    expect([...api.images].sort()).toEqual(['item-a', 'item-d'])
  })

  /** MUST-RUN (W4). A closed tab is a pause, and the next visit is offered the rest. */
  it('a pause keeps the record, so the next visit can continue', async () => {
    fakeServer({ patch: (id) => (id === 'item-d' ? HttpResponse.error() : undefined) })
    const first = await renderWithRouter(<ImportPanel />)
    await importIt()
    await screen.findByText(copy.paused(1, 2))
    first.unmount()
    cleanup()

    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()
    expect(readPending(user.id)).toEqual(RECORD)
  })

  it('Continue after a reload needs the same file and skips what already arrived', async () => {
    writePending(RECORD)
    const api = fakeServer({ has: ['item-a'] })
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()
    expect(screen.getByRole('button', { name: copy.CONTINUE })).toBeDisabled()

    await choose()
    await userEvent.click(screen.getByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    expect(api.patched).toEqual(['item-d'])
    expect(api.sent()).toBeNull()
    expect(readPending(user.id)).toBeNull()
  })

  it('a different file is refused for a resume, and nothing is sent', async () => {
    writePending({ ...RECORD, source: { ...RECORD.source, exportedAt: '2026-01-01T00:00:00Z' } })
    const api = fakeServer()
    await renderWithRouter(<ImportPanel />)
    await choose()
    await userEvent.click(await screen.findByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByRole('alert')).toHaveTextContent(copy.wrongFile('Home'))
    expect(api.patched).toEqual([])
    expect(api.listed).toEqual([])
  })

  it("another person's unfinished import is not offered", async () => {
    writePending({ ...RECORD, user: 'someone-else' })
    fakeServer()
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeInTheDocument()
    expect(screen.queryByText(copy.pending('Home'))).not.toBeInTheDocument()
  })

  it('a record whose inventory is gone from the list is not offered', async () => {
    writePending(RECORD)
    fakeServer()
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([inventory])))
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeInTheDocument()
    expect(screen.queryByText(copy.pending('Home'))).not.toBeInTheDocument()
  })

  it('a 403 stops the run, says so, and forgets it', async () => {
    const api = fakeServer({
      patch: () => HttpResponse.json(envelope('forbidden', 'editor required'), { status: 403 }),
    })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByRole('alert')).toHaveTextContent(copy.stoppedNoAccess('Home'))
    expect(api.patched).toEqual(['item-a'])
    expect(readPending(user.id)).toBeNull()
  })

  it('a file that is not an export is refused before any request', async () => {
    const posted = vi.fn()
    server.use(
      http.post(`${base}/inventories/import`, () => {
        posted()
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    await importIt(new Uint8Array([0x50, 0x4b, 0x03, 0x04]))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(copy.NOT_A_ZIP)
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(posted).not.toHaveBeenCalled()
  })

  /** Every failure the API can send, as the sentence a person reads. The table is the test. */
  it.each([
    [413, 'payload_too_large', {}, copy.TOO_LARGE],
    [415, 'unsupported_media_type', {}, copy.NOT_A_ZIP],
    [422, 'validation_failed', [{ field: 'format', message: 'is not a taldro export' }], copy.NOT_AN_EXPORT],
    [422, 'validation_failed', [{ field: 'version', message: 'says 2' }], copy.TOO_NEW],
    [503, 'unavailable', {}, copy.SERVER_BUSY],
    [403, 'forbidden', { reason: 'plan_item_limit' }, copy.TOO_MANY_ITEMS],
    [500, 'internal', {}, copy.FAILED],
  ])('renders %i %s as its own sentence', async (status, code, details, sentence) => {
    fails(status, code, details)
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(sentence)
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(router.state.location.pathname).toBe('/')
  })

  it('renders a 422 that names an entry as a damaged-file sentence with the entry in it', async () => {
    fails(422, 'validation_failed', [{ field: 'items[3].name', message: 'is empty' }])
    await renderWithRouter(<ImportPanel />)
    await importIt()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'That export file is damaged: items[3].name: is empty',
    )
  })

  it('counts a 429 down in seconds', async () => {
    fails(429, 'rate_limited', { retry_after_seconds: 42 })
    await renderWithRouter(<ImportPanel />)
    await importIt()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'You can import once a minute. Try again in 42 seconds.',
    )
  })

  it('leaves the form usable after a failure, with the file still chosen', async () => {
    fails(503, 'unavailable', {})
    await renderWithRouter(<ImportPanel />)
    await importIt()
    await screen.findByRole('alert')
    expect(screen.getByRole('button', { name: copy.ACTION })).toBeEnabled()
    expect(screen.getByText('home-2026-09-21.zip')).toBeInTheDocument()
    expect(screen.queryByText(copy.WORKING)).not.toBeInTheDocument()
  })

  it('does nothing at all until a file is chosen', async () => {
    const posted = vi.fn()
    server.use(
      http.post(`${base}/inventories/import`, () => {
        posted()
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeDisabled()
    expect(screen.getByText(copy.CANCELLED)).toBeInTheDocument()
    expect(posted).not.toHaveBeenCalled()
  })
})
```

(The "in flight" test registers `fakeServer` for the listing and inventories routes and then overrides the import route with the infinite delay; `server.use` prepends, so the later handler wins.)

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/ImportPanel.test.tsx src/routes/inventories/IndexPage.test.tsx; echo "EXIT=$?"'` → `EXIT=1`. The current panel posts the whole file, so the first test fails on `expect(names).toEqual(['inventory.json'])` (four entries), every photo test times out in `findByText`, and `a file that is not an export…` fails on `expect(posted).not.toHaveBeenCalled()`. `IndexPage.test.tsx` passes.

- [ ] **Step 3: Implement**

In `ui/web/src/routes/inventories/useImportInventory.ts`, replace the doc comment's first paragraph and the function signature so the file reads:

```ts
/**
 * `POST /api/v1/inventories/import` with a one-entry archive -- `inventory.json` alone, from
 * `zipManifest` -- as the body. The photographs never travel here (issue #281).
 *
 * The body is bytes in hand, passed as a `Uint8Array`: a `BodyInit` in every browser and in the
 * Node `fetch` the tests run on, where a jsdom `Blob` would arrive as the text `[object Blob]`.
 * Two overrides, and both are load-bearing. `openapi-fetch` JSON-stringifies every body that is
 * not `FormData`, and it sets `Content-Type: application/json` on the same rule; the API answers
 * `415` to either. The document types the body as `string` because that is how
 * openapi-typescript renders `format: binary`, so the bytes go through a cast; the panel's tests
 * read the body the server actually received back as a zip, which is what keeps the cast honest.
 *
 * No `retry`, from `makeQueryClient`'s mutation defaults: an import is not idempotent, and a
 * retried one is a second cooldown refusal at best.
 */
export function useImportInventory(): UseMutationResult<
  ImportSummary,
  ApiError,
  Uint8Array<ArrayBuffer>
> {
  const qc = useQueryClient()
  return useMutation<ImportSummary, ApiError, Uint8Array<ArrayBuffer>>({
    mutationFn: (zip) =>
      unwrap(
        api.POST('/api/v1/inventories/import', {
          body: zip as unknown as string,
          bodySerializer: (b: unknown) => b as BodyInit,
          headers: { 'Content-Type': 'application/zip' },
        }),
      ),
    onSuccess: async (made) => {
      // The new inventory is already in hand, so the screen it opens does not have to fetch it
      // back before it can paint a name.
      qc.setQueryData(qk.inventory(made.inventory.id), made.inventory)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
```

Replace `ui/web/src/routes/inventories/ImportPanel.tsx` with:

```tsx
import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useEffect, useRef, useState } from 'react'

import { useSession } from '@/auth/useSession'
import { useToast } from '@/components/Toasts'

import { ImportRefusal, readExport, zipManifest } from './importArchive'
import type { ExportFile } from './importArchive'
import * as copy from './importCopy'
import { clearPending, readPending, writePending } from './pendingPhotos'
import type { PendingPhotos } from './pendingPhotos'
import { apiPhotoIo, emptyTally, planPhotos, runPhotoLoop } from './photoLoop'
import type { LoopEnd, PhotoPlan } from './photoLoop'
import { useImportInventory } from './useImportInventory'
import type { ImportSummary } from './useImportInventory'
import { useInventories } from './useInventories'

type Phase =
  | { kind: 'idle' }
  | { kind: 'building' }
  | { kind: 'uploading'; at: number; total: number }
  | { kind: 'paused'; at: number; total: number }
  | { kind: 'finished'; sentence: string; inventory: string; name: string }
  | { kind: 'refused'; sentence: string }

/** One photo run: everything a Continue after a pause needs, so it asks for nothing twice. */
interface Run {
  record: PendingPhotos
  name: string
  items: number
  archive: ExportFile
  plan: PhotoPlan
}

/**
 * Import beside Create, on the page where inventories are made.
 *
 * It does not belong on an inventory's Settings screen: that screen reads `useInventory()` from
 * a context that throws without an inventory scope, and an import produces a DIFFERENT
 * inventory. This is also the first-run restore case, reachable with no inventory at all.
 *
 * It renders once `/me` has answered (decided question 22): the record of an unfinished photo
 * upload is one person's, and a panel that offered an import before it knew whose record to read
 * would redraw itself under the cursor. Keyed on the user, so another person gets a fresh panel.
 */
export function ImportPanel() {
  const session = useSession()
  const user = session.data?.id
  if (user === undefined) return null
  return <Panel key={user} user={user} />
}

function Panel({ user }: { user: string }) {
  const navigate = useNavigate()
  const toast = useToast()
  const post = useImportInventory()
  const inventories = useInventories()
  const [file, setFile] = useState<File | null>(null)
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' })
  const [pending, setPending] = useState<PendingPhotos | null>(() => readPending(user))
  const [wrongFile, setWrongFile] = useState(false)
  const run = useRef<Run | null>(null)
  const mounted = useRef<AbortSignal | null>(null)

  useEffect(() => {
    const lifetime = new AbortController()
    mounted.current = lifetime.signal
    // Leaving the page is a pause: the loop sees this at its next photograph and the record stays.
    return () => lifetime.abort()
  }, [])

  // A record is offered only while its inventory is one of this person's: deleted, or left, and
  // there is nothing to continue into (decided question 5).
  const owed =
    pending === null ? undefined : inventories.data?.find((i) => i.id === pending.inventory)
  const working = phase.kind === 'building' || phase.kind === 'uploading'

  async function upload(r: Run) {
    const signal = mounted.current
    if (signal === null || signal.aborted) return
    run.current = r
    setPending(null)
    setWrongFile(false)
    setPhase({ kind: 'uploading', at: 0, total: r.plan.jobs.length })
    const end = await runPhotoLoop({
      inv: r.record.inventory,
      plan: r.plan,
      archive: r.archive,
      io: apiPhotoIo(),
      signal,
      onProgress: (at, total) => {
        if (!signal.aborted) setPhase({ kind: 'uploading', at, total })
      },
    })
    if (signal.aborted) return
    settle(r, end)
  }

  function settle(r: Run, end: LoopEnd) {
    if (end.kind === 'paused') {
      // The record stays: a pause is the case it exists for.
      setPhase({ kind: 'paused', at: end.done, total: end.total })
      return
    }
    clearPending(user)
    run.current = null
    if (end.kind === 'finished') {
      setPhase({
        kind: 'finished',
        sentence: copy.summary(r.name, r.items, end.tally),
        inventory: r.record.inventory,
        name: r.name,
      })
    } else {
      setPhase({
        kind: 'refused',
        sentence:
          end.reason === 'noAccess' ? copy.stoppedNoAccess(r.name) : copy.stoppedGone(r.name),
      })
    }
  }

  async function onImport() {
    if (file === null || working) return
    setPhase({ kind: 'building' })
    let archive: ExportFile
    let body: Uint8Array<ArrayBuffer>
    try {
      archive = await readExport(file)
      body = await zipManifest(archive)
    } catch (e) {
      setPhase({
        kind: 'refused',
        sentence: e instanceof ImportRefusal ? e.sentence : `${copy.FAILED} ${copy.NOTHING_KEPT}`,
      })
      return
    }
    let made: ImportSummary
    try {
      made = await post.mutateAsync(body)
    } catch (e) {
      setPhase({ kind: 'refused', sentence: copy.importFailure(e) })
      return
    }
    const plan = planPhotos(archive.manifest.items, made.ids)
    if (plan.jobs.length === 0 && plan.trashed === 0 && plan.unmapped === 0) {
      // No photograph in the file: nothing to wait for, exactly as before photographs had a phase.
      toast(copy.summary(made.inventory.name, made.items, emptyTally(plan)))
      void navigate({ to: '/inv/$inv', params: { inv: made.inventory.id } })
      return
    }
    const record: PendingPhotos = {
      user,
      inventory: made.inventory.id,
      source: { inventory: archive.manifest.inventory.id, exportedAt: archive.manifest.exported_at },
      ids: Object.fromEntries(plan.jobs.map((j) => [j.archiveId, j.itemId])),
    }
    // Before the first photograph: a tab closed during it still leaves the way back.
    writePending(record)
    await upload({ record, name: made.inventory.name, items: made.items, archive, plan })
  }

  async function onContinue() {
    if (working) return
    if (run.current !== null) {
      await upload(run.current)
      return
    }
    if (pending === null || owed === undefined || file === null) return
    setPhase({ kind: 'building' })
    let archive: ExportFile | null
    try {
      archive = await readExport(file)
    } catch {
      archive = null
    }
    if (
      archive === null ||
      archive.manifest.inventory.id !== pending.source.inventory ||
      archive.manifest.exported_at !== pending.source.exportedAt
    ) {
      setWrongFile(true)
      setPhase({ kind: 'idle' })
      return
    }
    await upload({
      record: pending,
      name: owed.name,
      items: owed.item_count,
      archive,
      plan: planPhotos(archive.manifest.items, pending.ids),
    })
  }

  function onForget() {
    clearPending(user)
    run.current = null
    setPending(null)
    setWrongFile(false)
    setPhase({ kind: 'idle' })
  }

  const continuing = owed !== undefined || phase.kind === 'paused'

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)" maw={480}>
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {copy.TITLE}
        </Title>
        <Text c="dimmed">{copy.HELPER}</Text>
        <Text c="dimmed" fz="sm">
          {copy.MEMBERS_NOTE}
        </Text>

        {owed === undefined ? null : <Text role="status">{copy.pending(owed.name)}</Text>}

        {/* `ImagePicker`'s pattern, for `ImagePicker`'s reasons: Mantine's `FileInput` renders a
            button and no `<input>` at all, so there is nothing for `userEvent.upload` -- or for
            a keyboard -- to reach. A real input, clipped rather than hidden, labelled by the
            visible button. */}
        <div className="fileInputWrap">
          <Button component="label" htmlFor="importFile" variant="default" disabled={working}>
            {copy.PICK}
          </Button>
          <input
            id="importFile"
            className="fileInput"
            type="file"
            accept=".zip,application/zip"
            disabled={working}
            onChange={(e) => {
              setFile(e.target.files?.[0] ?? null)
              setWrongFile(false)
            }}
          />
        </div>

        {file === null ? (
          <Text fz="sm" c="dimmed">
            {copy.CANCELLED}
          </Text>
        ) : (
          <Text fz="sm">{file.name}</Text>
        )}

        {continuing ? (
          <Group>
            <Button
              onClick={() => void onContinue()}
              disabled={working || (phase.kind !== 'paused' && file === null)}
            >
              {copy.CONTINUE}
            </Button>
            <Button variant="default" onClick={onForget} disabled={working}>
              {copy.FORGET}
            </Button>
          </Group>
        ) : (
          <Group>
            <Button
              onClick={() => void onImport()}
              disabled={file === null || working}
              loading={phase.kind === 'building'}
            >
              {phase.kind === 'building' ? copy.BUSY : copy.ACTION}
            </Button>
          </Group>
        )}

        {/* Polite live regions, one at a time: the phase decides which line is up. */}
        {phase.kind === 'building' ? <Text role="status">{copy.WORKING}</Text> : null}
        {phase.kind === 'uploading' ? (
          <>
            <Text role="status">{copy.uploading(phase.at, phase.total)}</Text>
            <Text c="dimmed" fz="sm">
              {copy.STAY}
            </Text>
          </>
        ) : null}
        {phase.kind === 'paused' ? (
          <Text role="status">{copy.paused(phase.at, phase.total)}</Text>
        ) : null}
        {phase.kind === 'finished' ? (
          <Stack gap="xs">
            <Text role="status">{phase.sentence}</Text>
            <Group>
              <Button
                variant="light"
                onClick={() => void navigate({ to: '/inv/$inv', params: { inv: phase.inventory } })}
              >
                {copy.openInventory(phase.name)}
              </Button>
            </Group>
          </Stack>
        ) : null}

        {/* Deliberately not `ErrorBanner`: that renders `error.message`, the API's own words, and
            this panel's whole point is the one sentence. */}
        {phase.kind === 'refused' ? (
          <Alert role="alert" color="red" variant="light">
            {phase.sentence}
          </Alert>
        ) : null}
        {wrongFile && owed !== undefined ? (
          <Alert role="alert" color="red" variant="light">
            {copy.wrongFile(owed.name)}
          </Alert>
        ) : null}
      </Stack>
    </Paper>
  )
}
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/web-import-photos 'cd ui/web && npx vitest run src/routes/inventories/ImportPanel.test.tsx src/routes/inventories/IndexPage.test.tsx; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. **MUST-RUN (W1).** In `onImport`, `made = await post.mutateAsync(new Uint8Array(await file.arrayBuffer()))` → `sends inventory.json alone, then each photograph…` fails on `expect(names).toEqual(['inventory.json'])`.
2. **MUST-RUN (W4).** In `settle`, move `clearPending(user)` above `if (end.kind === 'paused')` → `a pause keeps the record, so the next visit can continue` fails on `expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()`.
3. In `onContinue`, drop the `exported_at` comparison → `a different file is refused for a resume…` still passes only if the inventory ids differ; with the fixture's ids equal it fails on `toHaveTextContent(copy.wrongFile('Home'))`. Not run.
4. In `Panel`, compute `owed` without the list lookup (`pending === null ? undefined : { name: '?', item_count: 0, id: pending.inventory }`) → `a record whose inventory is gone from the list is not offered` fails on `queryByText(...)).not.toBeInTheDocument()`. Not run.
5. In `upload`, drop `if (signal.aborted) return` after the loop → no test goes red (the unmounted panel's `setState` is a no-op in React 19); named, not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/web-import-photos ui/web/src/routes/inventories/useImportInventory.ts ui/web/src/routes/inventories/ImportPanel.tsx ui/web/src/routes/inventories/ImportPanel.test.tsx ui/web/test/handlers.ts | git apply`

```bash
git add ui/web/src/routes/inventories/useImportInventory.ts ui/web/src/routes/inventories/ImportPanel.tsx \
        ui/web/src/routes/inventories/ImportPanel.test.tsx ui/web/test/handlers.ts
git commit -m "feat(ui): import sends the manifest, then each photograph, resumably (#281)"
git push
```

## Task 6: PR 2 — the web gate, the mutation batch, the merge

**Branch:** `feat/web-import-photos`.

- [ ] **Step 1: The whole web gate on the pushed commit**

`w0-build feat/web-import-photos 'mise run ui:client:check && mise run ui:check && cd ui/web && npm run csp:smoke; echo "EXIT=$?"'` → `EXIT=0` (`vite build`, `eslint` + `prettier --check`, `tsc --noEmit`, `vitest run`, and the CSP smoke — the zip module uses no worker and no `blob:` URL, and the smoke is what says so under the real policy).

- [ ] **Step 2: The MUST-RUN batch**

One `mutations.sh` on `mut/feat/web-import-photos` with W1–W5 (Task 3 Step 5 items 1–3, Task 5 Step 5 items 1–2), each running only its own test file with `npx vitest run <file> -t '<test name>'`. One call; all five print `RED`.

- [ ] **Step 3: The PR**

`gh pr create --title "feat(ui): import sends inventory.json, then each photograph, resumably" --body-file /tmp/pr2.md` — the body: what the person sees now (the progress line, pause and Continue, the summary with its reasons, the resume after a reload), decided questions 4–7 and 11–12 in one line each, the gate's `sha` and `EXIT=0`, W1–W5 with `RED`, the "not run" list, and "Part of #281". Then `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground → `EXIT=0`. `gh pr diff <n> --name-only` must list exactly: `ui/web/src/lib/zip.ts`, `ui/web/src/lib/zip.test.ts`, `ui/web/src/lib/base64.ts`, `ui/web/src/lib/base64.test.ts`, `ui/web/test/exportFixture.ts`, `ui/web/test/handlers.ts`, and under `ui/web/src/routes/inventories/`: `photoLoop.ts`, `photoLoop.test.ts`, `pendingPhotos.ts`, `pendingPhotos.test.ts`, `importCopy.ts`, `importCopy.test.ts`, `importArchive.ts`, `importArchive.test.ts`, `useImportInventory.ts`, `ImportPanel.tsx`, `ImportPanel.test.tsx`. Then `gh pr merge --squash`.

---

# Part C — PR 3, Android (lane C)

Branch for Tasks 7–12: `feat/app-import-photos`, off `main` once PR 1 is merged. The wording is the web's (*Exact copy*); this lane writes none of its own. Nothing here touches `api/`, `ui/` or a generated file.

## Task 7: The archive seam — `java.util.zip` on Android, a stub on iOS

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ExportArchive.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ExportArchive.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/ExportArchive.ios.kt`, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ExportArchivesTest.kt`
- Modify: `app/shared/src/androidMain/kotlin/com/taldro/app/platform/FilePick.android.kt`
- Branch: `feat/app-import-photos`

**Interfaces:**
- Produces `const val MANIFEST_ENTRY = "inventory.json"`, `class ArchiveEntry(val name: String, val bytes: ByteArray?)`, `class ArchiveUnreadable(message: String) : Exception`, `interface ArchiveReader { suspend fun next(maxBytes: Int): ArchiveEntry?; suspend fun close() }`, `interface ExportArchives { fun open(handle: FileHandle): ArchiveReader; fun manifestOnly(manifest: ByteArray): ByteArray }`, `expect fun exportArchives(): ExportArchives`.
- Android: `internal interface StreamBacked { val stream: InputStream }`; `ContentHandle` implements it.
- Consumes `FileHandle` (`platform/FilePick.kt`), `RecordingSource` (commonTest).

- [ ] **Step 1: The failing test**

Create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ExportArchivesTest.kt`:

```kotlin
package com.taldro.app.platform

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportArchivesTest {
    private val manifest = """{"format":"taldro-export","version":1}""".encodeToByteArray()
    private val photo = ByteArray(300) { (it * 7).toByte() }

    /** An export as the API writes one: the manifest deflated, then a photograph stored. */
    private fun export(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
            val stored =
                ZipEntry("images/a.png").apply {
                    method = ZipEntry.STORED
                    size = photo.size.toLong()
                    compressedSize = photo.size.toLong()
                    crc = CRC32().apply { update(photo) }.value
                }
            zip.putNextEntry(stored)
            zip.write(photo)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun anExportIsReadEntryByEntryInFileOrder() =
        runTest {
            val reader = exportArchives().open(RecordingSource(export()))
            val first = reader.next(1024)!!
            assertEquals(MANIFEST_ENTRY, first.name)
            assertContentEquals(manifest, first.bytes)
            val second = reader.next(1024)!!
            assertEquals("images/a.png", second.name)
            assertContentEquals(photo, second.bytes)
            assertNull(reader.next(1024), "and then the end")
            reader.close()
        }

    /** A photograph over the cap is named, so the loop can count it, and never held. */
    @Test
    fun anEntryLargerThanTheCallerHoldsIsNamedButNotRead() =
        runTest {
            val reader = exportArchives().open(RecordingSource(export()))
            reader.next(1024)
            val big = reader.next(100)!!
            assertEquals("images/a.png", big.name)
            assertNull(big.bytes)
            assertNull(reader.next(1024))
            reader.close()
        }

    @Test
    fun aFileThatIsNotAZipHasNoEntries() =
        runTest {
            val reader = exportArchives().open(RecordingSource("hello, not a zip".encodeToByteArray()))
            assertNull(reader.next(1024))
            reader.close()
        }

    /** The import's request body: `inventory.json` alone, deflated, byte for byte. */
    @Test
    fun theRequestBodyHoldsTheManifestAloneByteForByte() {
        val body = exportArchives().manifestOnly(manifest)
        ZipInputStream(ByteArrayInputStream(body)).use { zip ->
            val entry = zip.nextEntry!!
            assertEquals(MANIFEST_ENTRY, entry.name)
            assertEquals(ZipEntry.DEFLATED, entry.method)
            assertContentEquals(manifest, zip.readBytes())
            assertNull(zip.nextEntry, "inventory.json alone")
        }
    }

    @Test
    fun closingClosesTheHandleAndIsIdempotent() =
        runTest {
            val source = RecordingSource(export())
            val reader = exportArchives().open(source)
            reader.close()
            reader.close()
            assertTrue(source.closed)
        }
}
```

- [ ] **Step 2: Run it and watch it fail**

`git push -u origin feat/app-import-photos`, then
`w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.platform.ExportArchivesTest"; echo "EXIT=$?"'` → `EXIT=1`: `Unresolved reference: exportArchives`, `MANIFEST_ENTRY`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ExportArchive.kt`:

```kotlin
package com.taldro.app.platform

/**
 * The zip format, on each platform's own library (import plan of 2026-09-21, decided question 4).
 *
 * An import reads the export the person chose -- its manifest first, then its photographs one at
 * a time -- and sends a zip of the manifest alone. Both halves stream: a Teams export is gigabytes
 * and a phone's heap is not, so nothing here ever holds more than one entry.
 */
const val MANIFEST_ENTRY: String = "inventory.json"

/** One entry of an export, in file order. [bytes] is null when the entry is larger than the caller holds. */
class ArchiveEntry(
    val name: String,
    val bytes: ByteArray?,
)

/** The file stopped being a zip part of the way through. */
class ArchiveUnreadable(
    message: String,
) : Exception(message)

/** A single pass over an export archive, one entry in memory at a time. */
interface ArchiveReader {
    /** The next entry, or null at the end -- including at once, for a file that is not a zip at all. */
    suspend fun next(maxBytes: Int): ArchiveEntry?

    /** Closes the reader and the file handle under it. Idempotent. */
    suspend fun close()
}

interface ExportArchives {
    fun open(handle: FileHandle): ArchiveReader

    /** A zip holding [manifest] alone, byte for byte, as `inventory.json`, deflated: the import's request body. */
    fun manifestOnly(manifest: ByteArray): ByteArray
}

/** Android: `java.util.zip`. iOS: a stub, because iOS has no document picker to hand it a file yet. */
expect fun exportArchives(): ExportArchives
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ExportArchive.android.kt`:

```kotlin
package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

actual fun exportArchives(): ExportArchives = ZipExportArchives

/**
 * A handle whose platform stream can be read directly. The picker's `ContentHandle` is one; a test's
 * in-memory source is not, and goes through [HandleStream].
 */
internal interface StreamBacked {
    val stream: InputStream
}

private const val CHUNK = 64 * 1024

internal object ZipExportArchives : ExportArchives {
    override fun open(handle: FileHandle): ArchiveReader = ZipArchiveReader(handle)

    override fun manifestOnly(manifest: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}

/**
 * `ZipInputStream`, because a `content://` document is a stream and not a file: `ZipFile` would need
 * the whole export copied into the app's storage first. It reads the export's data-descriptor
 * manifest and its ZIP64 records, and it answers "no entry" rather than throwing for a file that is
 * not a zip, which [readExport] turns into its sentence.
 */
private class ZipArchiveReader(
    private val handle: FileHandle,
) : ArchiveReader {
    private val zip = ZipInputStream((handle as? StreamBacked)?.stream ?: HandleStream(handle))
    private var closed = false

    override suspend fun next(maxBytes: Int): ArchiveEntry? =
        withContext(Dispatchers.IO) {
            val entry = unreadable { zip.nextEntry } ?: return@withContext null
            if (entry.size > maxBytes) return@withContext ArchiveEntry(entry.name, null)
            val out = ByteArrayOutputStream(if (entry.size in 0..maxBytes) entry.size.toInt() else CHUNK)
            val buffer = ByteArray(CHUNK)
            var total = 0L
            while (true) {
                val n = unreadable { zip.read(buffer) }
                if (n < 0) break
                total += n
                // A declared size is a claim, and a data-descriptor entry declares nothing at all.
                if (total > maxBytes) return@withContext ArchiveEntry(entry.name, null)
                out.write(buffer, 0, n)
            }
            ArchiveEntry(entry.name, out.toByteArray())
        }

    override suspend fun close() {
        if (closed) return
        closed = true
        withContext(NonCancellable + Dispatchers.IO) { runCatching { zip.close() } }
        handle.close()
    }

    private inline fun <T> unreadable(read: () -> T): T =
        try {
            read()
        } catch (e: IOException) {
            throw ArchiveUnreadable(e.message ?: "the file is not a zip archive")
        }
}

/** [FileHandle] as a blocking stream, for a handle that is not [StreamBacked]. Only ever read on `Dispatchers.IO`. */
private class HandleStream(
    private val handle: FileHandle,
) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        val chunk = ByteArray(len)
        val n = runBlocking { handle.read(chunk) }
        if (n > 0) chunk.copyInto(b, off, 0, n)
        return n
    }
}
```

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/ExportArchive.ios.kt`:

```kotlin
package com.taldro.app.platform

/**
 * iOS ships in a later version, and no iOS screen reaches this: `rememberFilePicker` answers
 * "cancelled" there (`FilePick.ios.kt`), so there is never a handle to open or a manifest to send.
 */
actual fun exportArchives(): ExportArchives = IosExportArchives

private object IosExportArchives : ExportArchives {
    override fun open(handle: FileHandle): ArchiveReader = throw ArchiveUnreadable("iOS does not read export archives yet")

    override fun manifestOnly(manifest: ByteArray): ByteArray = throw ArchiveUnreadable("iOS does not write import archives yet")
}
```

In `app/shared/src/androidMain/kotlin/com/taldro/app/platform/FilePick.android.kt`, `ContentHandle` becomes `StreamBacked`: change `private val stream: InputStream,` to `override val stream: InputStream,` and `) : FileHandle {` to `) : FileHandle, StreamBacked {`. Nothing else in the file changes.

- [ ] **Step 4: Run it and watch it pass, and compile iOS**

`w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.platform.ExportArchivesTest" :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`. The two Apple compile tasks are the only gate that catches a missing `actual`.

- [ ] **Step 5: The mutations** (none MUST-RUN; the rules are exercised end to end by Tasks 10 and 12)

1. In `ZipArchiveReader.next`, drop the `total > maxBytes` return → `anEntryLargerThanTheCallerHoldsIsNamedButNotRead` still passes (the declared size catches the stored photo); the read-loop check guards only data-descriptor entries and is named here as review-guarded. Not run.
2. In `manifestOnly`, write a second entry → `theRequestBodyHoldsTheManifestAloneByteForByte` fails on `assertNull(zip.nextEntry, "inventory.json alone")`. Not run.
3. In `close`, drop the `closed` guard → `closingClosesTheHandleAndIsIdempotent` still passes (`RecordingSource.close` is idempotent); named, not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/app-import-photos app/shared/src/commonMain/kotlin/com/taldro/app/platform/ExportArchive.kt app/shared/src/androidMain/kotlin/com/taldro/app/platform/ExportArchive.android.kt app/shared/src/iosMain/kotlin/com/taldro/app/platform/ExportArchive.ios.kt app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ExportArchivesTest.kt app/shared/src/androidMain/kotlin/com/taldro/app/platform/FilePick.android.kt | git apply`

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/ExportArchive.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/ExportArchive.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/ExportArchive.ios.kt \
        app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ExportArchivesTest.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/FilePick.android.kt
git commit -m "feat(app): read an export archive and write the manifest-only zip (#281)"
git push
```

## Task 8: The photo loop, the resume record, and the repository behind them

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportPhotos.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImportResume.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ImportResume.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/ImportResume.ios.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeArchives.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/repo/PhotoLoopTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/repo/PendingPhotosStoreTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/repo/ImportRepositoryTest.kt`
- Branch: `feat/app-import-photos`

**Interfaces:**
- Produces in `repo/ImportPhotos.kt`: `MAX_MANIFEST_BYTES`, `MAX_IMPORT_BYTES`, `MAX_PHOTO_BYTES`; `@Serializable ManifestItem(id, deletedAt, image)`, `ManifestInventory(id, name)`, `ExportManifest(format, version, exportedAt, inventory, items)`; `enum class ExportProblem { NOT_A_ZIP, NOT_AN_EXPORT, TOO_NEW, TOO_LARGE }`; `sealed interface ExportRead { class Ok(manifest, bytes); data class Refused(problem) }`; `suspend fun readExport(reader: ArchiveReader): ExportRead`; `enum class PhotoReason { TRASHED, TOO_LARGE, UNSUPPORTED, UNREADABLE, GONE }`; `data class PhotoTally(expected: Long, arrived: Long, missed: Map<PhotoReason, Long>)` with `missed(reason)` and `NONE`; `PhotoJob`, `PhotoPlan(jobs, trashed, unmapped)` with `isEmpty`; `fun planPhotos(items, ids): PhotoPlan`; `enum class StopReason { NO_ACCESS, INVENTORY_GONE }`; `sealed interface LoopEnd { Finished; Paused(done, total); Stopped(reason) }`; `interface PhotoIo`; `fun mimeOf(entry): String`; `class PhotoLoop(inventoryId, plan, archive, io) { fun tally(): PhotoTally; suspend fun run(onProgress: (Int, Int) -> Unit): LoopEnd }`; `@Serializable PendingPhotos(user, inventoryId, sourceInventory, exportedAt, ids)`; `class PendingPhotosStore(resume: ImportResume) { suspend fun read(user): PendingPhotos?; suspend fun write(record); suspend fun clear(user) }`.
- Produces in `platform/ImportResume.kt`: `interface ImportResume { suspend fun read(): String?; suspend fun write(record: String); suspend fun clear() }` with `InMemory`, and `expect fun importResume(): ImportResume`.
- Changes `ImportRepository(client: TaldroClient, page: Long = 1000)`: `suspend fun import(archive: ByteArray): ApiResult<ImportSummary>`, and it implements `PhotoIo`.
- Produces for tests in `fake/FakeArchives.kt`: `FakeArchives(entries)` with `zipOf(manifest)`, `FakeReader`, `SOURCE_INVENTORY`, `EXPORTED_AT`, `FIXTURE_ITEMS`, `PNG`, `manifestOf(items, exportedAt, version)`, `fixtureEntries(manifest)`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeArchives.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.ArchiveEntry
import com.taldro.app.platform.ArchiveReader
import com.taldro.app.platform.ExportArchives
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.MANIFEST_ENTRY
import com.taldro.app.repo.ManifestItem
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

const val SOURCE_INVENTORY: String = "018f4b2c-0000-7000-8000-000000000001"
const val EXPORTED_AT: String = "2026-09-21T10:00:00Z"

/** The web fixture's four items, by the same letters: A photographed, B not, C trashed and photographed, D photographed. */
val FIXTURE_ITEMS: List<ManifestItem> =
    listOf(
        ManifestItem("arc-a", null, "images/arc-a.png"),
        ManifestItem("arc-b", null, null),
        ManifestItem("arc-c", "2026-09-10T10:00:00Z", "images/arc-c.png"),
        ManifestItem("arc-d", null, "images/arc-d.png"),
    )

/** Not a real PNG: nothing in these tests decodes it, and the fake server stores "has an image". */
val PNG: ByteArray = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3)

fun manifestOf(
    items: List<ManifestItem>,
    exportedAt: String = EXPORTED_AT,
    version: Int = 1,
): ByteArray =
    buildJsonObject {
        put("format", "taldro-export")
        put("version", version)
        put("exported_at", exportedAt)
        put("exported_by", "Owner")
        putJsonObject("inventory") {
            put("id", SOURCE_INVENTORY)
            put("name", "Home")
        }
        putJsonArray("items") {
            items.forEach { item ->
                addJsonObject {
                    put("id", item.id)
                    put("deleted_at", item.deletedAt)
                    put("image", item.image)
                }
            }
        }
    }.toString().encodeToByteArray()

/** The export as a list of entries, manifest first, photographs in file order. */
fun fixtureEntries(manifest: ByteArray = manifestOf(FIXTURE_ITEMS)): List<Pair<String, ByteArray>> =
    listOf(
        MANIFEST_ENTRY to manifest,
        "images/arc-a.png" to PNG,
        "images/arc-c.png" to PNG,
        "images/arc-d.png" to PNG,
    )

/** An archive that is a list. What `manifestOnly` returns is the manifest behind a marker, so a test can see what was sent. */
class FakeArchives(
    private val entries: List<Pair<String, ByteArray>>,
) : ExportArchives {
    val readers = mutableListOf<FakeReader>()

    override fun open(handle: FileHandle): ArchiveReader = FakeReader(entries, handle).also { readers += it }

    override fun manifestOnly(manifest: ByteArray): ByteArray = zipOf(manifest)

    companion object {
        private val MARK = "manifest-only:".encodeToByteArray()

        fun zipOf(manifest: ByteArray): ByteArray = MARK + manifest
    }
}

class FakeReader(
    private val entries: List<Pair<String, ByteArray>>,
    private val handle: FileHandle?,
) : ArchiveReader {
    private var at = 0
    var closed = false
        private set

    override suspend fun next(maxBytes: Int): ArchiveEntry? {
        val (name, bytes) = entries.getOrNull(at) ?: return null
        at += 1
        return ArchiveEntry(name, bytes.takeIf { it.size <= maxBytes })
    }

    override suspend fun close() {
        if (closed) return
        closed = true
        handle?.close()
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/repo/PhotoLoopTest.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.fake.FIXTURE_ITEMS
import com.taldro.app.fake.FakeReader
import com.taldro.app.fake.PNG
import com.taldro.app.fake.fixtureEntries
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PhotoLoopTest {
    private val ids = mapOf("arc-a" to "itm-a", "arc-b" to "itm-b", "arc-c" to "itm-c", "arc-d" to "itm-d")

    /** The server as the loop sees it: which live items there are, and which have a photograph. */
    private class FakeIo(
        has: Set<String> = emptySet(),
        private val live: List<String> = listOf("itm-a", "itm-b", "itm-d"),
        private val listing: TaldroError? = null,
        private val fail: (String, Int) -> TaldroError? = { _, _ -> null },
    ) : PhotoIo {
        private val has = has.toMutableSet()
        private val tries = mutableMapOf<String, Int>()
        val attempts = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val waits = mutableListOf<Long>()

        override suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>> =
            listing?.let { ApiResult.Err(it) } ?: ApiResult.Ok(live.associateWith { it in has }, null)

        override suspend fun upload(
            inventoryId: String,
            itemId: String,
            bytes: ByteArray,
            mime: String,
        ): ApiResult<Unit> {
            attempts += itemId
            val n = (tries[itemId] ?: 0) + 1
            tries[itemId] = n
            fail(itemId, n)?.let { return ApiResult.Err(it) }
            sent += itemId
            has += itemId
            return ApiResult.Ok(Unit, null)
        }

        override suspend fun wait(millis: Long) {
            waits += millis
        }
    }

    private fun loop(
        io: PhotoIo,
        entries: List<Pair<String, ByteArray>> = fixtureEntries().drop(1),
    ) = PhotoLoop("inv-new", planPhotos(FIXTURE_ITEMS, ids), FakeReader(entries, handle = null), io)

    /** Two photographs expected; the trashed one always counted apart. */
    private fun tally(
        arrived: Long,
        vararg missed: Pair<PhotoReason, Long>,
    ): PhotoTally {
        val counts = mapOf(PhotoReason.TRASHED to 1L) + missed
        return PhotoTally(2, arrived, PhotoReason.entries.associateWith { counts[it] ?: 0L })
    }

    private val network = TaldroError.Network(Exception("the connection dropped"))

    @Test
    fun theLivePhotographedItemsArePlannedAndTheTrashedOneIsCountedApart() {
        val plan = planPhotos(FIXTURE_ITEMS, ids)
        assertEquals(
            listOf(PhotoJob("arc-a", "itm-a", "images/arc-a.png"), PhotoJob("arc-d", "itm-d", "images/arc-d.png")),
            plan.jobs,
        )
        assertEquals(1, plan.trashed)
        assertEquals(0, plan.unmapped)
        assertEquals(1, planPhotos(FIXTURE_ITEMS, mapOf("arc-a" to "itm-a")).unmapped)
    }

    @Test
    fun everyPhotographGoesOnceToTheItemTheMapNames() =
        runTest {
            val io = FakeIo()
            val progress = mutableListOf<Pair<Int, Int>>()
            val end = loop(io).run { done, total -> progress += done to total }
            assertEquals(LoopEnd.Finished(tally(2)), end)
            assertEquals(listOf("itm-a", "itm-d"), io.sent)
            assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        }

    /** MUST-RUN (A2). The rule that makes a retry a retry and not a restart. */
    @Test
    fun aRunSkipsEveryItemThatAlreadyHasItsPhotograph() =
        runTest {
            val io = FakeIo(has = setOf("itm-a"))
            val end = loop(io).run { _, _ -> }
            assertEquals(listOf("itm-d"), io.sent)
            assertEquals(LoopEnd.Finished(tally(2)), end)
        }

    @Test
    fun aDroppedConnectionIsRetriedTwiceThenPausesAndContinueResumesThere() =
        runTest {
            val io = FakeIo(fail = { id, n -> if (id == "itm-d" && n <= 3) network else null })
            val photos = loop(io)
            assertEquals(LoopEnd.Paused(tally(1), done = 1, total = 2), photos.run { _, _ -> })
            assertEquals(listOf(1_000L, 2_000L), io.waits)

            assertEquals(LoopEnd.Finished(tally(2)), photos.run { _, _ -> })
            assertEquals(listOf("itm-a", "itm-d", "itm-d", "itm-d", "itm-d"), io.attempts)
            assertEquals(listOf("itm-a", "itm-d"), io.sent)
        }

    /** MUST-RUN (A5). Demoted to viewer, a read-only token, an inventory over its plan: never retried. */
    @Test
    fun aForbiddenStopsTheRunAndNothingElseIsSent() =
        runTest {
            val forbidden = TaldroError.Forbidden(403, "editor required", null)
            val io = FakeIo(fail = { id, _ -> if (id == "itm-a") forbidden else null })
            val end = loop(io).run { _, _ -> }
            assertEquals(LoopEnd.Stopped(StopReason.NO_ACCESS, tally(0)), end)
            assertEquals(listOf("itm-a"), io.attempts)
        }

    @Test
    fun aNotFoundForTheInventoryStopsTheRunAndOneForAnItemCostsOnlyThatItem() =
        runTest {
            val gone = TaldroError.NotFound("inventory", 404, "gone", null)
            val stopped = loop(FakeIo(fail = { id, _ -> if (id == "itm-a") gone else null })).run { _, _ -> }
            assertEquals(LoopEnd.Stopped(StopReason.INVENTORY_GONE, tally(0)), stopped)

            val one = TaldroError.NotFound("item", 404, "gone", null)
            val finished = loop(FakeIo(fail = { id, _ -> if (id == "itm-a") one else null })).run { _, _ -> }
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.GONE to 1L)), finished)
        }

    @Test
    fun aListingTheInventoryRefusesStopsTheRunBeforeAPhotographIsRead() =
        runTest {
            val io = FakeIo(listing = TaldroError.NotFound("inventory", 404, "gone", null))
            assertEquals(LoopEnd.Stopped(StopReason.INVENTORY_GONE, tally(0)), loop(io).run { _, _ -> })
            assertEquals(emptyList<String>(), io.attempts)
        }

    @Test
    fun whyEachPhotographThatDidNotArriveDidNot() =
        runTest {
            val unsupported = TaldroError.UnsupportedMedia(415, "webp", null)
            val io = FakeIo(live = listOf("itm-a", "itm-b"), fail = { id, _ -> if (id == "itm-a") unsupported else null })
            val end = loop(io).run { _, _ -> }
            assertEquals(LoopEnd.Finished(tally(0, PhotoReason.UNSUPPORTED to 1L, PhotoReason.GONE to 1L)), end)
        }

    @Test
    fun aPhotographTheFileDoesNotCarryIsUnreadableAndNeverSent() =
        runTest {
            val io = FakeIo()
            val end = loop(io, fixtureEntries().drop(1).filter { it.first != "images/arc-d.png" }).run { _, _ -> }
            assertEquals(listOf("itm-a"), io.sent)
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.UNREADABLE to 1L)), end)
        }

    @Test
    fun aPhotographOverTheCapIsTooLargeAndNeverSent() =
        runTest {
            val io = FakeIo()
            val big = ByteArray(MAX_PHOTO_BYTES + 1)
            val entries = listOf("images/arc-a.png" to big, "images/arc-c.png" to PNG, "images/arc-d.png" to PNG)
            val end = loop(io, entries).run { _, _ -> }
            assertEquals(listOf("itm-d"), io.sent)
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.TOO_LARGE to 1L)), end)
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/repo/PendingPhotosStoreTest.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.fake.EXPORTED_AT
import com.taldro.app.fake.SOURCE_INVENTORY
import com.taldro.app.platform.ImportResume
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PendingPhotosStoreTest {
    private val record = PendingPhotos("owner", "inv-new", SOURCE_INVENTORY, EXPORTED_AT, mapOf("arc-a" to "itm-a"))

    /** MUST-RUN (A3). One record per device, and it is one person's. */
    @Test
    fun aRecordIsOnlyReadBackForThePersonWhoWroteIt() =
        runTest {
            val store = PendingPhotosStore(ImportResume.InMemory())
            store.write(record)
            assertEquals(record, store.read("owner"))
            assertNull(store.read("someone-else"))
        }

    @Test
    fun clearingForSomeoneElseLeavesTheOwnersRecordWhereItIs() =
        runTest {
            val store = PendingPhotosStore(ImportResume.InMemory())
            store.write(record)
            store.clear("someone-else")
            assertEquals(record, store.read("owner"))
            store.clear("owner")
            assertNull(store.read("owner"))
        }

    @Test
    fun aRecordThatIsNotOneIsIgnoredRatherThanTrusted() =
        runTest {
            assertNull(PendingPhotosStore(ImportResume.InMemory("not json")).read("owner"))
        }
}
```

Replace `app/shared/src/commonTest/kotlin/com/taldro/app/repo/ImportRepositoryTest.kt` with:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ImportRepositoryTest {
    @Test
    fun theManifestZipGoesUpUntouchedAndTheIdMapComesBack() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            g.signedIn(owner, g.server.addInventory("Home", owner).id)
            g.server.respond(
                "POST",
                "/inventories/import",
                201,
                importSummaryJson("inv-new", "Home", 12, 0, 1, ids = mapOf("arc-a" to "itm-a")),
            )
            // Larger than one 64 KiB chunk, so "the bytes arrive untouched" is about the chunking.
            val bytes = ByteArray(200_000) { (it % 251).toByte() }

            val ok = assertIs<ApiResult.Ok<ImportSummary>>(g.graph.imports.import(bytes))
            assertEquals(mapOf("arc-a" to "itm-a"), ok.value.ids)
            val sent = g.server.lastRequest("POST", "/inventories/import")
            assertContentEquals(bytes, sent.bodyBytes)
            assertEquals("application/zip", sent.contentType)
            g.close()
        }

    /** The deadlines nest outward (decided question 16): the API 600 s, the proxy 620 s, this call 660 s. */
    @Test
    fun theImportGetsItsOwnElevenMinutesAndNoOtherCallDoes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            g.signedIn(owner, g.server.addInventory("Home", owner).id)
            g.server.respond("POST", "/inventories/import", 201, importSummaryJson("inv-new", "Home", 1, 0, 0))

            g.graph.imports.import(ByteArray(8))
            g.graph.inventories.list()

            assertTrue(TaldroClient.UPLOAD_TIMEOUT_MS > 600_000L)
            assertEquals(TaldroClient.UPLOAD_TIMEOUT_MS, g.server.lastRequest("POST", "/inventories/import").requestTimeoutMillis)
            assertNotEquals(TaldroClient.UPLOAD_TIMEOUT_MS, g.server.lastRequest("GET", "/inventories").requestTimeoutMillis)
            g.close()
        }

    @Test
    fun theImageStateReadsEveryLivePage() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val made = g.server.addInventory("Restored", owner)
            val a = g.server.addItem(made.id, "Box", withImage = true)
            val b = g.server.addItem(made.id, "Lamp")
            val c = g.server.addItem(made.id, "Old chair", withImage = true)
            g.server.trashItem(made.id, c.id)
            val d = g.server.addItem(made.id, "Kettle")
            g.signedIn(owner, made.id)

            val state = ImportRepository(g.graph.client, page = 2).imageState(made.id)

            assertEquals(ApiResult.Ok(mapOf(a.id to true, b.id to false, d.id to false), null), state)
            assertEquals(2, g.server.count("GET", "/inventories/${made.id}/items"), "three live items at two a page")
            g.close()
        }

    /** A photograph is `image` and nothing else: the generated `UpdateItem` would write the rest as null and move the item. */
    @Test
    fun aPhotographGoesUpAsAPatchOfTheImageAlone() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val made = g.server.addInventory("Restored", owner)
            val box = g.server.addItem(made.id, "Box")
            val inside = g.server.addItem(made.id, "Lamp", parentId = box.id)
            g.signedIn(owner, made.id)

            val result = g.graph.imports.upload(made.id, inside.id, byteArrayOf(1, 2, 3), "image/png")

            assertIs<ApiResult.Ok<Unit>>(result)
            val sent = g.server.lastRequest("PATCH", "/inventories/${made.id}/items/${inside.id}")
            assertEquals(setOf("image"), sent.body!!.jsonObject.keys)
            assertEquals(box.id, g.server.item(made.id, inside.id)!!.parentId, "the item did not move")
            assertTrue(g.server.item(made.id, inside.id)!!.image != null)
            g.close()
        }
}
```

(`g.server.count` counts one exact route; the query string is recorded apart from the path.)

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.repo.*"; echo "EXIT=$?"'` → `EXIT=1`: unresolved `PhotoLoop`, `planPhotos`, `PendingPhotosStore`, `ImportResume`, and `import(ByteArray)` does not match `import(FileHandle)`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImportResume.kt`:

```kotlin
package com.taldro.app.platform

/**
 * Where the app keeps the one record of an unfinished photo upload between two runs (import plan of
 * 2026-09-21, decided question 5): on Android a file of its own in the app's private storage --
 * never the session's DataStore, which a sign-out wipes, and never `SharedPreferences`, which would
 * load a Teams-sized id map on every start. Suspending, because it is disk I/O and the view model
 * calls it from the main dispatcher.
 */
interface ImportResume {
    suspend fun read(): String?

    suspend fun write(record: String)

    suspend fun clear()

    /** What tests and iOS get: nothing reaches disk. */
    class InMemory(
        private var stored: String? = null,
    ) : ImportResume {
        override suspend fun read(): String? = stored

        override suspend fun write(record: String) {
            stored = record
        }

        override suspend fun clear() {
            stored = null
        }
    }
}

expect fun importResume(): ImportResume
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ImportResume.android.kt`:

```kotlin
package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val FILE = "import_photos.json"

actual fun importResume(): ImportResume = FileImportResume(File(PlatformContext.context.filesDir, FILE))

private class FileImportResume(
    private val file: File,
) : ImportResume {
    override suspend fun read(): String? =
        withContext(Dispatchers.IO) { runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() }

    /** Written aside and renamed over, so a process killed mid-write leaves the old record or the new one, never half. */
    override suspend fun write(record: String) {
        withContext(Dispatchers.IO) {
            val next = File(file.parentFile, "$FILE.next")
            next.writeText(record)
            if (!next.renameTo(file)) {
                file.delete()
                next.renameTo(file)
            }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { file.delete() }
    }
}
```

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/ImportResume.ios.kt`:

```kotlin
package com.taldro.app.platform

/** iOS has no import yet (`FilePick.ios.kt` answers "cancelled"), so there is never a record to keep. */
actual fun importResume(): ImportResume = ImportResume.InMemory()
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportPhotos.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ArchiveEntry
import com.taldro.app.platform.ArchiveReader
import com.taldro.app.platform.ArchiveUnreadable
import com.taldro.app.platform.ImportResume
import com.taldro.app.platform.MANIFEST_ENTRY
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The API's `import::MAX_MANIFEST_BYTES`: the most `inventory.json` it reads, inflated. */
const val MAX_MANIFEST_BYTES: Int = 33_554_432

/** The API's `import::MAX_IMPORT_BYTES` (12 MiB, decided question 2): checked before the request spends the cooldown. */
const val MAX_IMPORT_BYTES: Int = 12_582_912

/** The API's default `TALDRO_MAX_IMAGE_BYTES`; a larger photograph is counted, never sent (decided question 12). */
const val MAX_PHOTO_BYTES: Int = 10 * 1024 * 1024

private const val ATTEMPTS = 3
private const val RETRY_BASE_MS = 1_000L
private const val FORMAT = "taldro-export"

private val lenient = Json { ignoreUnknownKeys = true }

// ------------------------------------------------------------------ the manifest, as far as the app reads it

@Serializable
data class ManifestItem(
    val id: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val image: String? = null,
)

@Serializable
data class ManifestInventory(
    val id: String,
    val name: String,
)

@Serializable
data class ExportManifest(
    val format: String,
    val version: Int,
    @SerialName("exported_at") val exportedAt: String,
    val inventory: ManifestInventory,
    val items: List<ManifestItem>,
)

/** Why a file is refused before any request (decided question 12). The words are `ImportCopy.refusal`'s. */
enum class ExportProblem { NOT_A_ZIP, NOT_AN_EXPORT, TOO_NEW, TOO_LARGE }

sealed interface ExportRead {
    /** [bytes] is `inventory.json` exactly as the file holds it: sent byte for byte, never re-serialised. */
    class Ok(
        val manifest: ExportManifest,
        val bytes: ByteArray,
    ) : ExportRead

    data class Refused(
        val problem: ExportProblem,
    ) : ExportRead
}

/** The archive's first entry, read as its manifest. The reader is left at the first photograph. */
suspend fun readExport(reader: ArchiveReader): ExportRead {
    val first =
        try {
            reader.next(MAX_MANIFEST_BYTES)
        } catch (unreadable: ArchiveUnreadable) {
            null
        } ?: return ExportRead.Refused(ExportProblem.NOT_A_ZIP)
    if (first.name != MANIFEST_ENTRY) return ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
    val bytes = first.bytes ?: return ExportRead.Refused(ExportProblem.TOO_LARGE)
    val manifest =
        runCatching { lenient.decodeFromString(ExportManifest.serializer(), bytes.decodeToString()) }.getOrNull()
            ?: return ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
    return when {
        manifest.format != FORMAT || manifest.version < 1 -> ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
        manifest.version > 1 -> ExportRead.Refused(ExportProblem.TOO_NEW)
        else -> ExportRead.Ok(manifest, bytes)
    }
}

// ------------------------------------------------------------------ the plan and the tally

enum class PhotoReason { TRASHED, TOO_LARGE, UNSUPPORTED, UNREADABLE, GONE }

data class PhotoTally(
    /** Photographs the manifest names for items that arrived live: the ones a run may bring. */
    val expected: Long,
    /** Of those, the ones on the server now -- sent by a run or found there already. */
    val arrived: Long,
    /** Every photograph that did not arrive, by reason; TRASHED is not part of [expected]. */
    val missed: Map<PhotoReason, Long>,
) {
    fun missed(reason: PhotoReason): Long = missed[reason] ?: 0L

    companion object {
        val NONE: PhotoTally = PhotoTally(0, 0, PhotoReason.entries.associateWith { 0L })
    }
}

data class PhotoJob(
    val archiveId: String,
    val itemId: String,
    val entry: String,
)

data class PhotoPlan(
    val jobs: List<PhotoJob>,
    /** Photographs of items that arrived in the trash: `PATCH` refuses a trashed item (decided question 8). */
    val trashed: Int,
    /** Live photographed items the id map does not name. A correct server never leaves one. */
    val unmapped: Int,
) {
    val isEmpty: Boolean get() = jobs.isEmpty() && trashed == 0 && unmapped == 0

    internal val byEntry: Map<String, List<PhotoJob>> = jobs.groupBy { it.entry }
}

fun planPhotos(
    items: List<ManifestItem>,
    ids: Map<String, String>,
): PhotoPlan {
    val jobs = mutableListOf<PhotoJob>()
    var trashed = 0
    var unmapped = 0
    for (item in items) {
        val entry = item.image ?: continue
        if (item.deletedAt != null) {
            trashed += 1
            continue
        }
        val itemId = ids[item.id]
        if (itemId == null) unmapped += 1 else jobs += PhotoJob(item.id, itemId, entry)
    }
    return PhotoPlan(jobs, trashed, unmapped)
}

/** Advisory: the API sniffs the bytes and stores what they are. */
fun mimeOf(entry: String): String =
    when {
        entry.endsWith(".png") -> "image/png"
        entry.endsWith(".webp") -> "image/webp"
        else -> "image/jpeg"
    }

// ------------------------------------------------------------------ the loop

enum class StopReason { NO_ACCESS, INVENTORY_GONE }

sealed interface LoopEnd {
    val tally: PhotoTally

    data class Finished(
        override val tally: PhotoTally,
    ) : LoopEnd

    data class Paused(
        override val tally: PhotoTally,
        val done: Int,
        val total: Int,
    ) : LoopEnd

    data class Stopped(
        val reason: StopReason,
        override val tally: PhotoTally,
    ) : LoopEnd
}

/** The loop's three requests. [ImportRepository] is the real one. */
interface PhotoIo {
    /** Every LIVE item of the inventory, and whether it has a photograph. */
    suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>>

    suspend fun upload(
        inventoryId: String,
        itemId: String,
        bytes: ByteArray,
        mime: String,
    ): ApiResult<Unit>

    suspend fun wait(millis: Long)
}

private sealed interface Verdict {
    data object Retry : Verdict

    data object Pause : Verdict

    data class Miss(
        val reason: PhotoReason,
    ) : Verdict

    data class Stop(
        val reason: StopReason,
    ) : Verdict
}

private sealed interface Outcome<out T> {
    data class Ok<T>(
        val value: T,
    ) : Outcome<T>

    data class Failed(
        val verdict: Verdict,
    ) : Outcome<Nothing>
}

/** Decided question 11's table. The web's `verdict` in `photoLoop.ts` says the same thing. */
private fun verdictOf(error: TaldroError): Verdict =
    when (error) {
        is TaldroError.PayloadTooLarge -> Verdict.Miss(PhotoReason.TOO_LARGE)
        is TaldroError.UnsupportedMedia -> Verdict.Miss(PhotoReason.UNSUPPORTED)
        is TaldroError.Validation -> Verdict.Miss(PhotoReason.UNREADABLE)
        is TaldroError.BadRequest -> Verdict.Miss(PhotoReason.GONE)
        is TaldroError.NotFound ->
            if (error.resource == "item") Verdict.Miss(PhotoReason.GONE) else Verdict.Stop(StopReason.INVENTORY_GONE)
        is TaldroError.Forbidden -> Verdict.Stop(StopReason.NO_ACCESS)
        is TaldroError.Unauthorized -> Verdict.Pause
        else -> Verdict.Retry
    }

/**
 * The photographs of one import, one `PATCH` each, in the order the file holds them, through one open
 * archive (decided questions 7, 10 and 11).
 *
 * The server is the only memory a run trusts: every [run] starts by reading which items already have a
 * photograph, so an upload that landed but whose answer was lost is never sent twice. The archive stays
 * open across a pause -- [carried] is the photograph the pause interrupted -- so Continue resumes where
 * the run stopped and asks the person for nothing.
 */
class PhotoLoop(
    private val inventoryId: String,
    private val plan: PhotoPlan,
    private val archive: ArchiveReader,
    private val io: PhotoIo,
) {
    private val total = plan.jobs.size
    private var done = 0
    private var arrived = 0L
    private val missed =
        mutableMapOf(
            PhotoReason.TRASHED to plan.trashed.toLong(),
            PhotoReason.GONE to plan.unmapped.toLong(),
        )
    private val handled = mutableSetOf<String>()
    private var carried: ArchiveEntry? = null
    private var exhausted = false

    fun tally(): PhotoTally =
        PhotoTally(total.toLong() + plan.unmapped, arrived, PhotoReason.entries.associateWith { missed[it] ?: 0L })

    suspend fun run(onProgress: (done: Int, total: Int) -> Unit): LoopEnd {
        val state =
            when (val listed = attempt { io.imageState(inventoryId) }) {
                is Outcome.Ok -> listed.value
                is Outcome.Failed -> {
                    val verdict = listed.verdict
                    return if (verdict is Verdict.Stop) LoopEnd.Stopped(verdict.reason, tally()) else paused()
                }
            }
        onProgress(done, total)
        while (!exhausted && handled.size < total) {
            val entry = carried ?: nextEntry()
            if (entry == null) {
                exhausted = true
                break
            }
            carried = null
            for (job in plan.byEntry[entry.name].orEmpty()) {
                if (job.archiveId in handled) continue
                val end = handle(job, entry, state)
                if (end != null) return end
                handled += job.archiveId
                done += 1
                onProgress(done, total)
            }
        }
        // Whatever the file never carried: a manifest naming a photograph the archive does not hold.
        for (job in plan.jobs) {
            if (job.archiveId in handled) continue
            bump(PhotoReason.UNREADABLE)
            handled += job.archiveId
            done += 1
            onProgress(done, total)
        }
        return LoopEnd.Finished(tally())
    }

    /** Null when the job is settled either way; an end when the run pauses or stops on it. */
    private suspend fun handle(
        job: PhotoJob,
        entry: ArchiveEntry,
        state: Map<String, Boolean>,
    ): LoopEnd? {
        when (state[job.itemId]) {
            true -> arrived += 1
            // Not among the live items: deleted or thrown away since the import made it.
            null -> bump(PhotoReason.GONE)
            false -> {
                val bytes = entry.bytes
                if (bytes == null) {
                    bump(PhotoReason.TOO_LARGE)
                } else {
                    when (val sent = attempt { io.upload(inventoryId, job.itemId, bytes, mimeOf(job.entry)) }) {
                        is Outcome.Ok -> arrived += 1
                        is Outcome.Failed ->
                            when (val verdict = sent.verdict) {
                                Verdict.Pause, Verdict.Retry -> {
                                    carried = entry
                                    return paused()
                                }
                                is Verdict.Stop -> return LoopEnd.Stopped(verdict.reason, tally())
                                is Verdict.Miss -> bump(verdict.reason)
                            }
                    }
                }
            }
        }
        return null
    }

    private suspend fun nextEntry(): ArchiveEntry? =
        try {
            archive.next(MAX_PHOTO_BYTES)
        } catch (unreadable: ArchiveUnreadable) {
            // A file that stops being a zip part of the way: what was not reached is counted unreadable.
            null
        }

    private fun paused(): LoopEnd = LoopEnd.Paused(tally(), done, total)

    private fun bump(reason: PhotoReason) {
        missed[reason] = (missed[reason] ?: 0L) + 1
    }

    private suspend fun <T> attempt(call: suspend () -> ApiResult<T>): Outcome<T> {
        var n = 1
        while (true) {
            when (val result = call()) {
                is ApiResult.Ok -> return Outcome.Ok(result.value)
                is ApiResult.Err -> {
                    val verdict = verdictOf(result.error)
                    if (verdict != Verdict.Retry) return Outcome.Failed(verdict)
                    if (n >= ATTEMPTS) return Outcome.Failed(Verdict.Pause)
                    io.wait(RETRY_BASE_MS shl (n - 1))
                    n += 1
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the resume record

/**
 * The one thing the app remembers about an import between runs (decided questions 5 and 6): which
 * photographs are still owed, and to whom. Ids and the file's fingerprint only; the inventory's name and
 * item count are read from the inventory list when the record is offered.
 */
@Serializable
data class PendingPhotos(
    val user: String,
    val inventoryId: String,
    val sourceInventory: String,
    val exportedAt: String,
    /** Archive item id -> the item it became, for every live item whose photograph is owed. */
    val ids: Map<String, String>,
)

/** One slot per device. A new import by anyone replaces it; it is read back only for the person who wrote it. */
class PendingPhotosStore(
    private val resume: ImportResume,
) {
    suspend fun read(user: String): PendingPhotos? {
        val raw = resume.read() ?: return null
        val record = runCatching { lenient.decodeFromString(PendingPhotos.serializer(), raw) }.getOrNull()
        return record?.takeIf { it.user == user }
    }

    suspend fun write(record: PendingPhotos) = resume.write(lenient.encodeToString(PendingPhotos.serializer(), record))

    /** Only the owner's own record: clearing for whoever is signed in must not wipe someone else's. */
    suspend fun clear(user: String) {
        if (read(user) != null) resume.clear()
    }
}
```

Replace `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt` with:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.map
import com.taldro.app.net.patchBody
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.ZIP_MIME
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The import's three requests, against an inventory named explicitly -- never the active one, which the
 * person may switch while photographs are still going up.
 *
 * `POST /inventories/import` takes the manifest-only zip `ExportArchives.manifestOnly` wrote, never the file
 * the person chose (issue #281). Nothing is cached and the import is never retried: it spends a one-minute
 * per-user cooldown and a second attempt is the person's to make. The photographs are [PhotoLoop]'s.
 */
class ImportRepository(
    private val client: TaldroClient,
    private val page: Long = PAGE,
) : PhotoIo {
    /**
     * The whole picked file, as before issue #281. Kept for exactly one commit, so `InventoriesViewModel`
     * compiles until Task 10 moves it onto [import] with the manifest-only zip; Task 10 deletes it.
     */
    suspend fun import(handle: FileHandle): ApiResult<ImportSummary> =
        try {
            client.upload(
                path = "inventories/import",
                mediaType = ZIP_MIME,
                size = handle.size,
                read = handle::read,
                decode = ImportSummary.serializer(),
            )
        } finally {
            handle.close()
        }

    suspend fun import(archive: ByteArray): ApiResult<ImportSummary> {
        var offset = 0
        return client.upload(
            path = "inventories/import",
            mediaType = ZIP_MIME,
            size = archive.size.toLong(),
            read = { into ->
                if (offset >= archive.size) {
                    -1
                } else {
                    val n = minOf(into.size, archive.size - offset)
                    archive.copyInto(into, 0, offset, offset + n)
                    offset += n
                    n
                }
            },
            decode = ImportSummary.serializer(),
        )
    }

    override suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>> {
        val state = mutableMapOf<String, Boolean>()
        var cursor: String? = null
        while (true) {
            val listed =
                client.call { items.listItems(inventoryId, parent = null, q = null, limit = page, cursor = cursor) }
            val found =
                when (listed) {
                    is ApiResult.Ok -> listed.value
                    is ApiResult.Err -> return listed
                }
            found.items.forEach { state[it.id] = it.image != null }
            cursor = found.nextCursor ?: return ApiResult.Ok(state, null)
        }
    }

    /**
     * `image` and nothing else, through `patchBody` + `raw` exactly as `ItemRepository.send` does (decided
     * question 10): the generated `updateItem` would encode every other field as `null`, and a `null`
     * `parent_id` moves the item to the root.
     */
    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun upload(
        inventoryId: String,
        itemId: String,
        bytes: ByteArray,
        mime: String,
    ): ApiResult<Unit> {
        val payload =
            patchBody(client.json, UpdateItem(image = ImageWrite(base64 = Base64.Default.encode(bytes), mime = mime)), emptySet())
        return client
            .raw(
                {
                    patch("inventories/$inventoryId/items/$itemId") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                },
                ItemDto.serializer(),
            ).map { }
    }

    override suspend fun wait(millis: Long) = delay(millis)

    private companion object {
        const val PAGE = 1_000L
    }
}
```

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.repo.*" :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`. The old `import(FileHandle)` overload keeps `InventoriesViewModel` and its test compiling until Task 10.

- [ ] **Step 5: The mutations**

1. **MUST-RUN (A2).** In `PhotoLoop.handle`, delete the `true -> arrived += 1` branch and change `false ->` to `true, false ->` → `aRunSkipsEveryItemThatAlreadyHasItsPhotograph` fails on `assertEquals(listOf("itm-d"), io.sent)`.
2. **MUST-RUN (A3).** In `PendingPhotosStore.read`, return `record` without `.takeIf { it.user == user }` → `aRecordIsOnlyReadBackForThePersonWhoWroteIt` fails on `assertNull(store.read("someone-else"))`.
3. **MUST-RUN (A5).** In `verdictOf`, `is TaldroError.Forbidden -> Verdict.Retry` → `aForbiddenStopsTheRunAndNothingElseIsSent` fails on `assertEquals(LoopEnd.Stopped(StopReason.NO_ACCESS, tally(0)), end)` (a `Paused` after three attempts).
4. In `ImportRepository.imageState`, return after the first page → `theImageStateReadsEveryLivePage` fails on the map (`d` missing) and on the count. Not run.
5. In `ImportRepository.upload`, send `items.updateItem(inventoryId, itemId, UpdateItem(image = …))` through `client.call` → `aPhotographGoesUpAsAPatchOfTheImageAlone` fails on `assertEquals(setOf("image"), …keys)` or on the parent assertion. Not run.
6. In `PhotoLoop.run`, drop the "whatever the file never carried" loop → `aPhotographTheFileDoesNotCarryIsUnreadableAndNeverSent` fails on the tally (`UNREADABLE` 0, `Finished` with `done` short). Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/app-import-photos <every path in Files> | git apply`, then

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportPhotos.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImportResume.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/ImportResume.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/ImportResume.ios.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeArchives.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/repo/PhotoLoopTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/repo/PendingPhotosStoreTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/repo/ImportRepositoryTest.kt
git commit -m "feat(app): the photo loop, its resume record, and the import's requests (#281)"
git push
```

## Task 9: The wording, mapped onto the web's table

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt`
- Branch: `feat/app-import-photos`

**Interfaces:**
- Changes `ImportCopy.TOO_LARGE` and `ImportCopy.done(name: String, items: Long, tally: PhotoTally): String`.
- Adds `STAY`, `CONTINUE`, `FORGET`, `count(n: Long, one: String, many: String)`, `missed(reason: PhotoReason, n: Long)`, `summary(name, items, tally)`, `uploading(at: Int, total: Int)`, `paused(at: Int, total: Int)`, `pending(name)`, `wrongFile(name)`, `stoppedNoAccess(name)`, `stoppedGone(name)`, `refusal(problem: ExportProblem)`.
- Consumes `PhotoTally`, `PhotoReason`, `ExportProblem` (Task 8).

- [ ] **Step 1: The failing tests**

In `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt`:
- in `everyStringIsTheOneTheWebShows`, the `TOO_LARGE` assertion's expected string becomes `"The items in that file come to more than this server takes in one import (12 MB)."`;
- the line `assertEquals("Imported Home: 12 items, 3 photos.", ImportCopy.done("Home", 12, 3))` is deleted (its replacement is below);
- add these imports and tests:

```kotlin
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
```

```kotlin
    private fun tally(
        expected: Long,
        arrived: Long,
        vararg missed: Pair<PhotoReason, Long>,
    ) = PhotoTally(expected, arrived, PhotoReason.entries.associateWith { r -> missed.toMap()[r] ?: 0L })

    @Test
    fun whatAnImportMadeIsOneSentenceSingularAtOne() {
        assertEquals("Imported Home: 1 item.", ImportCopy.done("Home", 1, tally(0, 0)))
        assertEquals("Imported Home: 12 items, 0 of 1 photo.", ImportCopy.done("Home", 12, tally(1, 0)))
        assertEquals("Imported Home: 3 items, 2 of 2 photos.", ImportCopy.done("Home", 3, tally(2, 2)))
    }

    @Test
    fun everyReasonHasItsOneAndItsMany() {
        val lines =
            mapOf(
                PhotoReason.TRASHED to
                    ("1 photo belongs to an item in the trash and was not brought across." to
                        "2 photos belong to items in the trash and were not brought across."),
                PhotoReason.TOO_LARGE to
                    ("1 photo is larger than this server accepts." to "2 photos are larger than this server accepts."),
                PhotoReason.UNSUPPORTED to
                    ("1 photo is in a format this server does not store." to
                        "2 photos are in a format this server does not store."),
                PhotoReason.UNREADABLE to
                    ("1 photo could not be read from the file." to "2 photos could not be read from the file."),
                PhotoReason.GONE to
                    ("1 photo was not uploaded because its item was deleted in the meantime." to
                        "2 photos were not uploaded because their items were deleted in the meantime."),
            )
        for ((reason, words) in lines) {
            assertEquals(words.first, ImportCopy.missed(reason, 1))
            assertEquals(words.second, ImportCopy.missed(reason, 2))
        }
    }

    @Test
    fun theSummaryNamesOnlyTheReasonsThatHappenedInTheWebsOrder() {
        assertEquals(
            "Imported Home: 3 items, 1 of 2 photos. 2 photos belong to items in the trash and were not brought " +
                "across. 1 photo was not uploaded because its item was deleted in the meantime.",
            ImportCopy.summary("Home", 3, tally(2, 1, PhotoReason.GONE to 1L, PhotoReason.TRASHED to 2L)),
        )
        assertEquals("Imported Home: 3 items, 2 of 2 photos.", ImportCopy.summary("Home", 3, tally(2, 2)))
    }

    @Test
    fun thePhotoLinesAreTheWebsLines() {
        assertEquals("Leaving pauses the upload; you can continue later with the same file.", ImportCopy.STAY)
        assertEquals("Continue uploading photos", ImportCopy.CONTINUE)
        assertEquals("Stop uploading photos", ImportCopy.FORGET)
        assertEquals("Uploading photos: 12 of 340.", ImportCopy.uploading(12, 340))
        assertEquals(
            "The photo upload paused at 12 of 340: the connection dropped or the server was busy.",
            ImportCopy.paused(12, 340),
        )
        assertEquals(
            "Photos for Home are not all uploaded yet. Choose the file it was imported from to continue.",
            ImportCopy.pending("Home"),
        )
        assertEquals("That is not the file Home was imported from.", ImportCopy.wrongFile("Home"))
        assertEquals("The photo upload stopped: you can no longer change Home.", ImportCopy.stoppedNoAccess("Home"))
        assertEquals(
            "The photo upload stopped: Home is gone, or you are no longer a member of it.",
            ImportCopy.stoppedGone("Home"),
        )
    }

    @Test
    fun aRefusalBeforeTheRequestIsTheSentenceTheServerWouldSay() {
        assertEquals("${ImportCopy.NOT_A_ZIP} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.NOT_A_ZIP))
        assertEquals("${ImportCopy.NOT_AN_EXPORT} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.NOT_AN_EXPORT))
        assertEquals("${ImportCopy.TOO_NEW} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.TOO_NEW))
        assertEquals("${ImportCopy.TOO_LARGE} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.TOO_LARGE))
    }
```

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.text.ImportCopyTest"; echo "EXIT=$?"'` → `EXIT=1`: unresolved `missed`, `summary`, `refusal`, `STAY` …, and `done` has no `PhotoTally` overload.

- [ ] **Step 3: Implement**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt`: point the KDoc at `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`'s table; add the three imports above; set

```kotlin
    const val TOO_LARGE: String = "The items in that file come to more than this server takes in one import (12 MB)."
    const val STAY: String = "Leaving pauses the upload; you can continue later with the same file."
    const val CONTINUE: String = "Continue uploading photos"
    const val FORGET: String = "Stop uploading photos"
```

and replace `done(name, items, photos)` with:

```kotlin
    /** `1 item`, `3 items`: the web's `count`, the one plural rule of the table. */
    fun count(
        n: Long,
        one: String,
        many: String,
    ): String = if (n == 1L) "1 $one" else "$n $many"

    fun done(
        name: String,
        items: Long,
        tally: PhotoTally,
    ): String {
        val made = "Imported $name: ${count(items, "item", "items")}"
        return if (tally.expected == 0L) "$made." else "$made, ${tally.arrived} of ${count(tally.expected, "photo", "photos")}."
    }

    fun missed(
        reason: PhotoReason,
        n: Long,
    ): String {
        val one = n == 1L
        return when (reason) {
            PhotoReason.TRASHED ->
                if (one) {
                    "1 photo belongs to an item in the trash and was not brought across."
                } else {
                    "$n photos belong to items in the trash and were not brought across."
                }
            PhotoReason.TOO_LARGE ->
                if (one) "1 photo is larger than this server accepts." else "$n photos are larger than this server accepts."
            PhotoReason.UNSUPPORTED ->
                if (one) {
                    "1 photo is in a format this server does not store."
                } else {
                    "$n photos are in a format this server does not store."
                }
            PhotoReason.UNREADABLE ->
                if (one) "1 photo could not be read from the file." else "$n photos could not be read from the file."
            PhotoReason.GONE ->
                if (one) {
                    "1 photo was not uploaded because its item was deleted in the meantime."
                } else {
                    "$n photos were not uploaded because their items were deleted in the meantime."
                }
        }
    }

    /** What arrived, then why the rest did not, in `PhotoReason`'s order -- the web's `REASONS` order. */
    fun summary(
        name: String,
        items: Long,
        tally: PhotoTally,
    ): String =
        (listOf(done(name, items, tally)) + PhotoReason.entries.filter { tally.missed(it) > 0 }.map { missed(it, tally.missed(it)) })
            .joinToString(" ")

    fun uploading(
        at: Int,
        total: Int,
    ): String = "Uploading photos: $at of $total."

    fun paused(
        at: Int,
        total: Int,
    ): String = "The photo upload paused at $at of $total: the connection dropped or the server was busy."

    fun pending(name: String): String =
        "Photos for $name are not all uploaded yet. Choose the file it was imported from to continue."

    fun wrongFile(name: String): String = "That is not the file $name was imported from."

    fun stoppedNoAccess(name: String): String = "The photo upload stopped: you can no longer change $name."

    fun stoppedGone(name: String): String = "The photo upload stopped: $name is gone, or you are no longer a member of it."

    /** A file refused before any request: the sentence the server would have answered, and the promise with it. */
    fun refusal(problem: ExportProblem): String {
        val sentence =
            when (problem) {
                ExportProblem.NOT_A_ZIP -> NOT_A_ZIP
                ExportProblem.NOT_AN_EXPORT -> NOT_AN_EXPORT
                ExportProblem.TOO_NEW -> TOO_NEW
                ExportProblem.TOO_LARGE -> TOO_LARGE
            }
        return "$sentence $NOTHING_KEPT"
    }
```

`damaged`, `onceAMinute`, `failure` and `validation` are unchanged.

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.text.ImportCopyTest"; echo "EXIT=$?"'` → `EXIT=0`. (`InventoriesViewModel` and `HomeScreen.noticeText` still call the old `done(name, items, photos)` — keep a one-commit bridge `fun done(name: String, items: Long, photos: Long): String = "Imported $name: $items items, $photos photos."` if they do not compile, and delete it in Task 10.)

- [ ] **Step 5: The mutations**

1. In `summary`, drop the `.filter { tally.missed(it) > 0 }` → `theSummaryNamesOnlyTheReasonsThatHappenedInTheWebsOrder` fails on its second `assertEquals`. Not run.
2. In `count`, compare `n == 0L` → `whatAnImportMadeIsOneSentenceSingularAtOne` fails on `"Imported Home: 1 item."`. Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/app-import-photos app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt | git apply`

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt
git commit -m "feat(app): the import's wording for photographs, from the web's table (#281)"
git push
```

## Task 10: The Inventories view model runs the photographs after the import

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionNotice.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt` (`noticeText`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt` (the `FileHandle` overload goes), `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesImportTest.kt`
- Branch: `feat/app-import-photos`

**Interfaces:**
- Changes `InventoriesViewModel(session, repo, active, imports, pendingPhotos: PendingPhotosStore = PendingPhotosStore(ImportResume.InMemory()), archives: ExportArchives = exportArchives(), scope: CoroutineScope? = null)` — the defaults keep every existing construction compiling.
- Adds to `InventoriesUiState`: `photosRunning: Boolean = false`, `photosPaused: Boolean = false`, `pendingName: String? = null`.
- Adds `InventoriesViewModel.continuePhotos(picker: FilePicker): Job` and `forgetPhotos(): Job`; `importInventory()` keeps its signature.
- Changes `SessionNotice.Imported(inventoryName: String, items: Long, tally: PhotoTally)`; `noticeText` renders `ImportCopy.summary(...)`.
- Adds `AppGraph(…, importResume: ImportResume = ImportResume.InMemory())` and `AppGraph.pendingPhotos: PendingPhotosStore`; `TestGraph(…, importResume: ImportResume = ImportResume.InMemory())` and `TestGraph.pending`.
- Deletes `ImportRepository.import(handle: FileHandle)`.

- [ ] **Step 1: The failing tests**

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, add the constructor parameter `val importResume: ImportResume = ImportResume.InMemory(),` after `speakPreference`, pass `importResume = importResume,` to `AppGraph(...)`, and add beside `session`/`active`:

```kotlin
    val pending get() = graph.pendingPhotos
```

Replace `app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesImportTest.kt` with:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.SessionNotice
import com.taldro.app.fake.EXPORTED_AT
import com.taldro.app.fake.FIXTURE_ITEMS
import com.taldro.app.fake.FakeArchives
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.SOURCE_INVENTORY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.fieldDetails
import com.taldro.app.fake.fixtureEntries
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.fake.manifestOf
import com.taldro.app.net.FieldError
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ExportArchives
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.RecordingSource
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.PendingPhotos
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
import com.taldro.app.ui.screens.noticeText
import com.taldro.app.ui.text.ImportCopy
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InventoriesImportTest {
    private val path = "/inventories/import"
    private val summary =
        "Imported Restored: 3 items, 2 of 2 photos. 1 photo belongs to an item in the trash and was not brought across."

    private class FakePicker(
        private val handle: FileHandle?,
    ) : FilePicker {
        var askedFor: String? = null
        var opened = 0

        override suspend fun open(mimeType: String): FileHandle? {
            askedFor = mimeType
            opened += 1
            return handle
        }
    }

    /** The server once the import has run: `Restored`, the fixture's A, B and D live and C in the trash. */
    private class Made(
        val owner: FakeTaldroServer.FakeUser,
        val inventory: InventorySummary,
        val a: ItemDto,
        val b: ItemDto,
        val c: ItemDto,
        val d: ItemDto,
    ) {
        val ids: Map<String, String> get() = mapOf("arc-a" to a.id, "arc-b" to b.id, "arc-c" to c.id, "arc-d" to d.id)

        fun record(
            user: String = owner.id,
            exportedAt: String = EXPORTED_AT,
        ) = PendingPhotos(user, inventory.id, SOURCE_INVENTORY, exportedAt, mapOf("arc-a" to a.id, "arc-d" to d.id))
    }

    private suspend fun made(
        g: TestGraph,
        aHasPhoto: Boolean = false,
    ): Made {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val inventory = g.server.addInventory("Restored", owner)
        val a = g.server.addItem(inventory.id, "Box", withImage = aHasPhoto)
        val b = g.server.addItem(inventory.id, "Lamp")
        val c = g.server.addItem(inventory.id, "Old chair")
        g.server.trashItem(inventory.id, c.id)
        val d = g.server.addItem(inventory.id, "Kettle")
        g.signedIn(owner, home.id)
        val m = Made(owner, inventory, a, b, c, d)
        g.server.respond("POST", path, 201, importSummaryJson(inventory.id, "Restored", 3, 0, 1, ids = m.ids))
        return m
    }

    private fun TestScope.vm(
        g: TestGraph,
        archives: ExportArchives = FakeArchives(fixtureEntries()),
    ): InventoriesViewModel {
        val vm =
            InventoriesViewModel(
                g.session,
                g.graph.inventories,
                g.active,
                g.graph.imports,
                pendingPhotos = g.pending,
                archives = archives,
                scope = g.scope,
            )
        advanceUntilIdle()
        return vm
    }

    private fun events(
        g: TestGraph,
        vm: InventoriesViewModel,
    ): List<InventoriesEvent> {
        val seen = mutableListOf<InventoriesEvent>()
        g.scope.launch { vm.events.collect { seen += it } }
        return seen
    }

    /** Every item id that received a PATCH, refused ones included, in order. */
    private fun patched(g: TestGraph): List<String> =
        g.server.calls().filter { it.startsWith("PATCH ") }.map { it.substringAfterLast('/') }

    private fun tally(arrived: Long) =
        PhotoTally(2, arrived, PhotoReason.entries.associateWith { if (it == PhotoReason.TRASHED) 1L else 0L })

    /** MUST-RUN (A1). No request carries a photograph: the import is the manifest, and each photograph is its own PATCH. */
    @Test
    fun theImportSendsTheManifestAloneThenEachPhoto() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            val vm = vm(g)
            val seen = events(g, vm)
            val picker = FakePicker(RecordingSource(ByteArray(8)))

            vm.chooseImportFile(picker)
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ZIP_MIME, picker.askedFor)
            val sent = g.server.lastRequest("POST", path)
            assertContentEquals(FakeArchives.zipOf(manifestOf(FIXTURE_ITEMS)), sent.bodyBytes, "inventory.json alone, never the file")
            assertEquals(listOf(m.a.id, m.d.id), patched(g))
            assertEquals(SessionNotice.Imported("Restored", 3, tally(2)), g.session.notice.value)
            assertEquals(summary, noticeText(g.session.notice.value))
            assertEquals(m.inventory.id, g.active.id, "the new inventory is the active one")
            assertTrue(seen.contains(InventoriesEvent.Selected), "and the screen closes onto it")
            assertNull(g.pending.read(m.owner.id), "a finished run leaves no record")
            g.close()
        }

    @Test
    fun nothingIsUploadedUntilTheChosenFileIsConfirmed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()

            assertEquals("home-2026-09-18.zip", vm.uiState.value.importFile)
            assertEquals(0, g.server.count("POST", path), "choosing a file uploads nothing")
            vm.importInventory()
            advanceUntilIdle()
            assertEquals(1, g.server.count("POST", path), "and confirming it uploads it once")
            g.close()
        }

    @Test
    fun cancellingThePickerCostsNothingAndAStaleConfirmSendsNothing() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(null))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.importBusy)
            assertNull(vm.uiState.value.importFile)
            assertEquals(0, g.server.count("POST", path))
            g.close()
        }

    @Test
    fun aFileThatIsNotAnExportIsRefusedBeforeAnyRequest() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val archives = FakeArchives(listOf("hello.txt" to "hi".encodeToByteArray()))
            val vm = vm(g, archives)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ImportCopy.refusal(ExportProblem.NOT_AN_EXPORT), vm.uiState.value.importError)
            assertEquals(0, g.server.count("POST", path), "the cooldown was not spent on a file that could never import")
            assertTrue(archives.readers.single().closed, "and the picked file is released")
            g.close()
        }

    @Test
    fun aFailureIsOneSentenceAndNothingIsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            g.server.fail("POST", path, status = 422, code = "validation_failed", message = "bad", details = fieldDetails("format" to "x"))
            val vm = vm(g)
            val seen = events(g, vm)
            val before = g.active.id

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(
                ImportCopy.failure(TaldroError.Validation(listOf(FieldError("format", "x")), 422, "bad", null)),
                vm.uiState.value.importError,
            )
            assertFalse(vm.uiState.value.importBusy)
            assertEquals(before, g.active.id, "a failed import selects nothing")
            assertFalse(seen.contains(InventoriesEvent.Selected))
            assertEquals(emptyList<String>(), patched(g))
            g.close()
        }

    /** MUST-RUN (A4). A pause is the case the record exists for; Continue resumes without asking for the file. */
    @Test
    fun aPauseKeepsTheRecordAndContinueFinishesTheRun() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.server.failNetwork("PATCH", "/inventories/${m.inventory.id}/items/${m.d.id}", times = 3)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.photosPaused)
            assertEquals(ImportCopy.paused(1, 2), vm.uiState.value.importStatus)
            assertNotNull(g.pending.read(m.owner.id), "a pause keeps the way back")

            val again = FakePicker(null)
            vm.continuePhotos(again)
            advanceUntilIdle()

            assertEquals(0, again.opened, "the archive stayed open: Continue asks for nothing")
            assertEquals(summary, noticeText(g.session.notice.value))
            assertEquals(1, patched(g).count { it == m.a.id }, "what arrived is never sent twice")
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun aRecordFromAnEarlierRunIsOfferedAndContinueSkipsWhatArrived() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g, aHasPhoto = true)
            g.pending.write(m.record())
            val vm = vm(g)
            assertEquals("Restored", vm.uiState.value.pendingName)

            val picker = FakePicker(RecordingSource(ByteArray(8)))
            vm.continuePhotos(picker)
            advanceUntilIdle()

            assertEquals(1, picker.opened, "after a restart, Continue asks for the same file")
            assertEquals(listOf(m.d.id), patched(g))
            assertEquals(0, g.server.count("POST", path), "a resume is not a second import")
            assertEquals(summary, noticeText(g.session.notice.value))
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun aDifferentFileIsRefusedForAResumeAndNothingIsSent() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.pending.write(m.record(exportedAt = "2026-01-01T00:00:00Z"))
            val vm = vm(g)

            vm.continuePhotos(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()

            assertEquals(ImportCopy.wrongFile("Restored"), vm.uiState.value.importError)
            assertEquals(emptyList<String>(), patched(g))
            assertNotNull(g.pending.read(m.owner.id), "a wrong file is a retry, not a reason to forget")
            g.close()
        }

    @Test
    fun anotherPersonsRecordIsNotOffered() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.pending.write(m.record(user = "someone-else"))
            val vm = vm(g)
            assertNull(vm.uiState.value.pendingName)
            g.close()
        }

    @Test
    fun aForbiddenStopsTheRunSaysSoAndForgetsIt() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.server.fail("PATCH", "/inventories/${m.inventory.id}/items/${m.a.id}", status = 403, code = "forbidden")
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ImportCopy.stoppedNoAccess("Restored"), vm.uiState.value.importError)
            assertEquals(listOf(m.a.id), patched(g))
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun theStatusLineSaysWhatIsHappeningWhileTheImportRuns() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val gate = g.server.gate("POST", path, exact = true)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.importBusy)
            assertEquals(ImportCopy.WORKING, vm.uiState.value.importStatus)
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.importBusy)
            g.close()
        }
}
```

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.InventoriesImportTest"; echo "EXIT=$?"'` → `EXIT=1`: unresolved `pendingPhotos`/`archives` parameters, `continuePhotos`, `pendingName`, `graph.pendingPhotos`, and `SessionNotice.Imported` has no `PhotoTally` constructor.

- [ ] **Step 3: Implement**

`app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionNotice.kt` — `Imported` carries the tally (the words stay in `ImportCopy`):

```kotlin
    /**
     * The import's summary, on the screen the import OPENS: an import ends by selecting what it made and
     * closing Inventories onto it, so the sentence cannot be said on the screen that started it. The numbers
     * and not the sentence, because the words belong in `ImportCopy` with the web's: `noticeText` renders them.
     */
    data class Imported(
        val inventoryName: String,
        val items: Long,
        val tally: PhotoTally,
    ) : SessionNotice
```

with `import com.taldro.app.repo.PhotoTally` at the top. In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt`, `noticeText`'s branch becomes:

```kotlin
        is SessionNotice.Imported -> ImportCopy.summary(notice.inventoryName, notice.items, notice.tally)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`: add the constructor parameter `importResume: ImportResume = ImportResume.InMemory(),` after `lastBaseUrl`; add beside `imports`:

```kotlin
    /** The one record of an unfinished photo upload (import plan of 2026-09-21, decided question 5). */
    val pendingPhotos: PendingPhotosStore = PendingPhotosStore(importResume)
```

and `inventoriesViewModel()` becomes:

```kotlin
    fun inventoriesViewModel(): InventoriesViewModel =
        InventoriesViewModel(session, inventories, activeInventory, imports, pendingPhotos, exportArchives())
```

In `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, pass `importResume = importResume(),` after `lastBaseUrl = lastBaseUrl(),` (import `com.taldro.app.platform.importResume`).

In `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt`, delete the transitional `import(handle: FileHandle)` overload and its `FileHandle` import.

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt`:

1. Add to `InventoriesUiState`, after `importError`:

```kotlin
    /** Photographs are going up: the `STAY` line shows under the progress. */
    val photosRunning: Boolean = false,
    /** A run paused on this screen: Continue resumes it, with the archive still open. */
    val photosPaused: Boolean = false,
    /** An unfinished upload from an earlier run of the app, by its inventory's name (`ImportCopy.pending`). */
    val pendingName: String? = null,
```

2. The constructor gains, before `scope`:

```kotlin
    private val pendingPhotos: PendingPhotosStore = PendingPhotosStore(ImportResume.InMemory()),
    private val archives: ExportArchives = exportArchives(),
```

3. Beside `picked`, add:

```kotlin
    /** The run whose photographs are going up, kept across a pause so Continue asks for nothing (decided question 7). */
    private var photoRun: PhotoRun? = null

    /** A record from an earlier run of the app, until a run starts from it or it is forgotten. */
    private var pending: PendingPhotos? = null

    private class PhotoRun(
        val loop: PhotoLoop,
        val reader: ArchiveReader,
        val record: PendingPhotos,
        val name: String,
        val items: Long,
        /** The import's own answer when the run follows it; null for a run continued from a record. */
        val made: InventorySummary?,
    )
```

4. In `init`, the `combine` block's `copy(...)` gains `pendingName = pendingNameIn(list),`, and a second launch reads the record once:

```kotlin
        this.scope.launch {
            val user = session.current.value?.userId ?: return@launch
            pending = pendingPhotos.read(user)
            _uiState.update { it.copy(pendingName = pendingNameIn(session.inventories.value)) }
        }
```

with

```kotlin
    /** Offered only while its inventory is one of this person's: deleted or left, there is nothing to continue. */
    private fun pendingNameIn(list: List<InventorySummary>): String? =
        pending?.let { record -> list.firstOrNull { it.id == record.inventoryId }?.name }
```

5. Replace `importInventory()` (keep its KDoc's first two paragraphs, and add "The request is the manifest alone; the photographs follow, one `PATCH` each, on this screen." to the third) with:

```kotlin
    fun importInventory() =
        busy {
            val handle = picked ?: return@busy
            picked = null
            val user = session.current.value?.userId
            if (user == null) {
                handle.close()
                return@busy
            }
            _uiState.update { it.copy(importBusy = true, importStatus = ImportCopy.WORKING, importError = null) }
            val reader = archives.open(handle)
            val export =
                when (val read = readExport(reader)) {
                    is ExportRead.Ok -> read
                    is ExportRead.Refused -> {
                        reader.close()
                        refuse(ImportCopy.refusal(read.problem))
                        return@busy
                    }
                }
            val zip = archives.manifestOnly(export.bytes)
            if (zip.size > MAX_IMPORT_BYTES) {
                reader.close()
                refuse(ImportCopy.refusal(ExportProblem.TOO_LARGE))
                return@busy
            }
            when (val result = imports.import(zip)) {
                // One sentence, and the API's own words are never shown: see `ImportCopy.failure`.
                is ApiResult.Err -> {
                    reader.close()
                    refuse(ImportCopy.failure(result.error))
                }
                is ApiResult.Ok -> {
                    val made = result.value
                    val plan = planPhotos(export.manifest.items, made.ids)
                    if (plan.isEmpty) {
                        reader.close()
                        finish(made.inventory, made.inventory.id, made.inventory.name, made.items, PhotoTally.NONE)
                        return@busy
                    }
                    val record =
                        PendingPhotos(
                            user = user,
                            inventoryId = made.inventory.id,
                            sourceInventory = export.manifest.inventory.id,
                            exportedAt = export.manifest.exportedAt,
                            ids = plan.jobs.associate { it.archiveId to it.itemId },
                        )
                    // Before the first photograph: an app closed during it still leaves the way back.
                    pendingPhotos.write(record)
                    photoRun =
                        PhotoRun(
                            PhotoLoop(made.inventory.id, plan, reader, imports),
                            reader,
                            record,
                            made.inventory.name,
                            made.items,
                            made.inventory,
                        )
                    runPhotos()
                }
            }
        }

    /**
     * Continue: the paused run on this screen, with its archive still open -- or, after the app was closed,
     * the record, which needs the same file again and refuses any other (decided question 5).
     */
    fun continuePhotos(picker: FilePicker) =
        busy {
            if (photoRun != null) {
                runPhotos()
                return@busy
            }
            val record = pending ?: return@busy
            val inventory = session.inventories.value.firstOrNull { it.id == record.inventoryId } ?: return@busy
            val handle = picker.open(ZIP_MIME) ?: return@busy
            _uiState.update { it.copy(importBusy = true, importStatus = ImportCopy.WORKING, importError = null) }
            val reader = archives.open(handle)
            val read = readExport(reader)
            if (read !is ExportRead.Ok ||
                read.manifest.inventory.id != record.sourceInventory ||
                read.manifest.exportedAt != record.exportedAt
            ) {
                reader.close()
                _uiState.update {
                    it.copy(importBusy = false, importStatus = null, importError = ImportCopy.wrongFile(inventory.name))
                }
                return@busy
            }
            pending = null
            photoRun =
                PhotoRun(
                    PhotoLoop(record.inventoryId, planPhotos(read.manifest.items, record.ids), reader, imports),
                    reader,
                    record,
                    inventory.name,
                    inventory.itemCount,
                    made = null,
                )
            runPhotos()
        }

    /** Stop: the rest of the photographs are not coming, and nothing is kept that would offer them again. */
    fun forgetPhotos() =
        busy {
            val user = session.current.value?.userId ?: return@busy
            photoRun?.reader?.close()
            photoRun = null
            pending = null
            pendingPhotos.clear(user)
            _uiState.update {
                it.copy(photosPaused = false, photosRunning = false, pendingName = null, importStatus = null, importError = null)
            }
        }

    private suspend fun runPhotos() {
        val run = photoRun ?: return
        _uiState.update {
            it.copy(
                importBusy = true,
                photosRunning = true,
                photosPaused = false,
                pendingName = null,
                importError = null,
                importStatus = ImportCopy.uploading(0, 0),
            )
        }
        val end = run.loop.run { at, total -> _uiState.update { it.copy(importStatus = ImportCopy.uploading(at, total)) } }
        when (end) {
            // The record stays: a pause is the case it exists for.
            is LoopEnd.Paused ->
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        photosRunning = false,
                        photosPaused = true,
                        importStatus = ImportCopy.paused(end.done, end.total),
                    )
                }
            is LoopEnd.Finished -> {
                release(run)
                finish(run.made, run.record.inventoryId, run.name, run.items, end.tally)
            }
            is LoopEnd.Stopped -> {
                release(run)
                val sentence =
                    if (end.reason == StopReason.NO_ACCESS) ImportCopy.stoppedNoAccess(run.name) else ImportCopy.stoppedGone(run.name)
                _uiState.update {
                    it.copy(importBusy = false, photosRunning = false, photosPaused = false, importStatus = null, importError = sentence)
                }
            }
        }
    }

    /** A run that will not be continued: its archive closed and its record gone. */
    private suspend fun release(run: PhotoRun) {
        photoRun = null
        pending = null
        run.reader.close()
        pendingPhotos.clear(run.record.user)
    }

    /**
     * The end every import reaches, with or without photographs: the new inventory becomes the active one and
     * the screen closes onto it with the summary, exactly as `create` and `join` end.
     */
    private suspend fun finish(
        made: InventorySummary?,
        inventoryId: String,
        name: String,
        items: Long,
        tally: PhotoTally,
    ) {
        _uiState.update {
            it.copy(
                importBusy = false,
                photosRunning = false,
                photosPaused = false,
                importFile = null,
                importStatus = ImportCopy.summary(name, items, tally),
            )
        }
        if (made != null) {
            session.selectInventory(made)
        } else {
            try {
                session.selectInventory(inventoryId)
            } catch (gone: InventoryGone) {
                // Deleted while its last photograph went up: the summary still says what happened.
            }
        }
        // The sentence has to outlive this screen, which `Selected` closes: see `SessionNotice.Imported`.
        session.announce(SessionNotice.Imported(name, items, tally))
        _events.emit(InventoriesEvent.Selected)
    }

    private fun refuse(sentence: String) =
        _uiState.update { it.copy(importBusy = false, importFile = null, importStatus = null, importError = sentence) }
```

6. `onCleared` also releases an open archive:

```kotlin
    override fun onCleared() {
        val handle = picked
        picked = null
        val reader = photoRun?.reader
        photoRun = null
        if (handle != null || reader != null) {
            CoroutineScope(NonCancellable).launch {
                handle?.close()
                reader?.close()
            }
        }
        super.onCleared()
    }
```

The imports this adds: `com.taldro.app.platform.ArchiveReader`, `ExportArchives`, `ImportResume`, `exportArchives`; `com.taldro.app.repo.ExportProblem`, `ExportRead`, `LoopEnd`, `MAX_IMPORT_BYTES`, `PendingPhotos`, `PendingPhotosStore`, `PhotoLoop`, `PhotoTally`, `StopReason`, `planPhotos`, `readExport`.

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/app-import-photos 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.*" --tests "com.taldro.app.repo.*" --tests "com.taldro.app.ui.*"; echo "EXIT=$?"'` → `EXIT=0` (`InventoriesViewModelTest` still constructs the view model without the two new parameters, which is what the defaults are for).

- [ ] **Step 5: The mutations**

1. **MUST-RUN (A1).** In `importInventory`, `imports.import(export.bytes)` instead of `imports.import(zip)` → `theImportSendsTheManifestAloneThenEachPhoto` fails on `assertContentEquals(FakeArchives.zipOf(manifestOf(FIXTURE_ITEMS)), sent.bodyBytes, …)`.
2. **MUST-RUN (A4).** In `runPhotos`, call `pendingPhotos.clear(run.record.user)` inside the `LoopEnd.Paused` branch → `aPauseKeepsTheRecordAndContinueFinishesTheRun` fails on `assertNotNull(g.pending.read(m.owner.id), "a pause keeps the way back")`.
3. In `continuePhotos`, drop the `exportedAt` comparison → `aDifferentFileIsRefusedForAResumeAndNothingIsSent` fails on `assertEquals(ImportCopy.wrongFile("Restored"), …)`. Not run.
4. In `pendingNameIn`, drop the inventory-list lookup (`pending?.let { "?" }`) → no test here goes red (the record's inventory is always in the list); named, not run.
5. In `importInventory`, skip `archives.manifestOnly` size check → no test (the fake zip is tiny); guarded by the API's own 413 and `importArchive.test.ts`'s web twin; named, not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/app-import-photos <every path in Files> | git apply`, then

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionNotice.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/ImportRepository.kt \
        app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesImportTest.kt
git commit -m "feat(app): import sends the manifest, then each photograph, resumably (#281)"
git push
```

## Task 11: The import block shows the photo phase

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt` (`ImportBlock`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Branch: `feat/app-import-photos`

**Interfaces:**
- Adds `Tags.INVENTORIES_IMPORT_PENDING = "inventories.importPending"`, `INVENTORIES_IMPORT_CONTINUE = "inventories.importContinue"`, `INVENTORIES_IMPORT_FORGET = "inventories.importForget"` (and to the tag list the uniqueness test reads, after `INVENTORIES_IMPORT_ERROR`).
- Consumes `InventoriesUiState.photosRunning`, `photosPaused`, `pendingName`; `vm.continuePhotos(picker)`, `vm.forgetPhotos()`.

This task has no new unit test of its own: the composable renders state that Task 10's tests pin, and flow 23 (Task 12) drives it on the device. The tag list's existing uniqueness test covers the three new tags.

- [ ] **Step 1: Implement**

In `TestTags.kt`, after `INVENTORIES_IMPORT_ERROR`:

```kotlin
    const val INVENTORIES_IMPORT_PENDING = "inventories.importPending"
    const val INVENTORIES_IMPORT_CONTINUE = "inventories.importContinue"
    const val INVENTORIES_IMPORT_FORGET = "inventories.importForget"
```

and the same three names after `INVENTORIES_IMPORT_ERROR,` in the list further down.

In `InventoriesScreen.kt`, `ImportBlock`'s KDoc gains one paragraph — "**After the import, the photographs.** The block stays up while they go up one at a time, with the progress line and the sentence that leaving pauses; a pause or an unfinished record from an earlier run shows Continue and Stop instead of the two import taps. Continue on a record opens the picker for the same file (decided question 7)." — and the body between the `MEMBERS_NOTE` text and the `importStatus` line becomes:

```kotlin
        val continuing = state.pendingName != null || state.photosPaused
        if (continuing) {
            state.pendingName?.let { name ->
                Text(
                    text = ImportCopy.pending(name),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_PENDING),
                )
            }
            OutlinedButton(
                onClick = { vm.continuePhotos(picker) },
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_IMPORT_CONTINUE),
            ) { Text(ImportCopy.CONTINUE) }
            TextButton(
                onClick = { vm.forgetPhotos() },
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_IMPORT_FORGET),
            ) { Text(ImportCopy.FORGET) }
        } else {
            TextButton(
                onClick = { vm.chooseImportFile(picker) },
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_IMPORT_PICK),
            ) { Text(ImportCopy.PICK) }
            Text(
                text = state.importFile ?: ImportCopy.CANCELLED,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_FILE),
            )
            OutlinedButton(
                onClick = vm::importInventory,
                // Nothing chosen, nothing to send. The view model refuses anyway: a disabled button is a
                // courtesy and never the guard.
                enabled = !state.busy && state.importFile != null,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_IMPORT),
            ) { Text(if (state.importBusy) ImportCopy.BUSY else ImportCopy.ACTION) }
        }
```

and after the `importStatus` text:

```kotlin
        if (state.photosRunning) {
            Text(
                ImportCopy.STAY,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
```

- [ ] **Step 2: The gate for the screen**

`w0-fmt feat/app-import-photos app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt | git apply`, push, then `w0-build feat/app-import-photos 'mise run app:lint && cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 3: The mutation**

1. Show the import taps even while `photosPaused` (make `continuing = state.pendingName != null`) → flow 23 is unaffected (it never pauses); the paused screen would offer a second import beside a half-uploaded first. Guarded by review and by Task 10's state tests; named, not run.

- [ ] **Step 4: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt
git commit -m "feat(app): the Inventories screen shows the photo phase and Continue (#281)"
git push
```

## Task 12: Flow 23 brings photographs across, and PR 3

**Files:**
- Modify: `app/e2e/import-fixture.sh`, `app/e2e/flows/23-import.yaml`, `app/e2e/run.sh`
- Branch: `feat/app-import-photos`

**Interfaces:**
- `import-fixture.sh push` now builds an archive of three live items (two photographed) and one trashed, photographed item, and writes `E2E_IMPORT_PHOTOS=2` to `env.pass1`.
- New `import-fixture.sh check`: after flow 23, asserts on the API that exactly `E2E_IMPORT_PHOTOS` live items of the imported inventory carry a photograph, byte for byte the fixture's PNG.
- `run.sh` step 4c runs `check` when flow 23 was selected.

- [ ] **Step 1: The fixture gains photographs**

In `app/e2e/import-fixture.sh`, beside `IMPORT_ITEMS=3`:

```bash
# A 1 x 1 PNG the API decodes and stores byte for byte. Two of the three items carry it, and a fourth
# item that carries it is thrown away before the export -- so the archive holds what flow 23 must bring
# across (two photographs) and what it must say it did not (one, in the trash; decided question 8).
PNG_B64='iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCC'
IMPORT_PHOTOS=2
```

and in `push()`, the item loop becomes:

```bash
  local n id ids=()
  for n in one two three; do
    id="$(api POST "/inventories/$inv/items" "$token" \
      "$(jq -nc --arg n "e2e import $n" --arg t "e2e-import-$n-$RUN_ID" '{name:$n,tags:[$t]}')" | jq -r .id)"
    ids+=("$id")
  done
  local photo
  photo="$(jq -nc --arg b "$PNG_B64" '{image:{base64:$b,mime:"image/png"}}')"
  api PATCH "/inventories/$inv/items/${ids[0]}" "$token" "$photo" >/dev/null
  api PATCH "/inventories/$inv/items/${ids[1]}" "$token" "$photo" >/dev/null
  id="$(api POST "/inventories/$inv/items" "$token" "$(jq -nc '{name:"e2e import gone"}')" | jq -r .id)"
  api PATCH "/inventories/$inv/items/$id" "$token" "$photo" >/dev/null
  api DELETE "/inventories/$inv/items/$id" "$token" >/dev/null
```

The Python check after the export additionally asserts the archive's shape — the flow's sentence depends on it:

```python
photographed = [i for i in live if i.get("image")]
trashed_photos = [i for i in doc.get("items", []) if i.get("deleted_at") is not None and i.get("image")]
if len(photographed) != 2 or len(trashed_photos) != 1:
    raise SystemExit(f"the fixture holds {len(photographed)} live and {len(trashed_photos)} trashed photographs, not 2 and 1")
```

(inserted before `print(len(live))`), and the lines written to `env.pass1` gain `echo "E2E_IMPORT_PHOTOS=$IMPORT_PHOTOS"` in place of `echo "E2E_IMPORT_PHOTOS=0"`. The header comment's "no photographs, a few KiB" becomes "two photographs of 69 bytes and one in the trash, a few KiB".

Add the subcommand, before the `case`:

```bash
# After flow 23: the photographs the app says it brought across are on the server, byte for byte. The
# notice is the app's claim; this is the API's answer to it.
check() {
  load_env
  local token id items with_photo item
  token="$(user_token)"
  id="$(api GET /inventories "$token" |
    jq -r --arg n "$E2E_IMPORT_NAME" '[.[] | select(.role == "owner") | select(.name == $n) | .id] | first // empty')"
  [ -n "$id" ] || die "import: no inventory called $E2E_IMPORT_NAME after flow 23"
  items="$(api GET "/inventories/$id/items?limit=1000" "$token")"
  with_photo="$(printf '%s' "$items" | jq '[.items[] | select(.image != null)] | length')"
  [ "$with_photo" -eq "$E2E_IMPORT_PHOTOS" ] ||
    die "import: $with_photo live items carry a photograph, expected $E2E_IMPORT_PHOTOS"
  mkdir -p "$OUT_DIR/import"
  printf '%s' "$PNG_B64" | base64 -d >"$OUT_DIR/import/fixture.png"
  for item in $(printf '%s' "$items" | jq -r '.items[] | select(.image != null) | .id'); do
    curl -sS -f -H "Authorization: Bearer $token" -o "$OUT_DIR/import/$item.png" \
      "$API/inventories/$id/items/$item/image" || die "import: could not read the photograph of $item"
    cmp -s "$OUT_DIR/import/$item.png" "$OUT_DIR/import/fixture.png" ||
      die "import: the photograph of $item is not the fixture's bytes"
  done
  log "import: $with_photo photographs arrived byte for byte"
}
```

and the `case` gains `check) check ;;`, the usage line `import-fixture.sh push|check|cleanup`, and the header's usage block the line `#   import-fixture.sh check      asserts the photographs flow 23 restored are on the server`.

In `app/e2e/run.sh`, after step 4b:

```bash
# 4c. Flow 23 restored photographs through the app; this asks the API whether they arrived, byte for
# byte. Gated on the selection for the same reason step 3b is.
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/23-'; then
  log "step 4c: import-fixture.sh check"
  "$E2E_DIR/import-fixture.sh" check || STATUS=$?
fi
```

- [ ] **Step 2: The flow says the new sentence**

In `app/e2e/flows/23-import.yaml`, the comment above the `scan.root` wait gains: "Between the tap and that screen the import block shows the photo phase -- `Uploading photos: n of 2.` -- and the Inventories screen stays up until the last photograph has gone; only then does it close onto what it made." The notice assertion becomes:

```yaml
# The summary is the archive's own shape: three live items, both live photographs brought across, and
# the trashed one's photograph named as not brought across (decided question 8).
- assertVisible:
    id: "scan.notice"
    text: "Imported ${E2E_IMPORT_NAME}: ${E2E_IMPORT_ITEMS} items, ${E2E_IMPORT_PHOTOS} of ${E2E_IMPORT_PHOTOS} photos. 1 photo belongs to an item in the trash and was not brought across."
```

- [ ] **Step 3: The whole app gate, then the emulator once**

`w0-fmt` over every path Tasks 7–11 touched, commit if it changed anything, push, then:
`w0-build feat/app-import-photos 'mise run app:client:check && mise run app:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`.

Then the one emulator run for this PR — flow 23 only, against staging, which has PR 1 and therefore takes `inventory.json` alone:
`w0-build feat/app-import-photos 'bash app/e2e/test-lib.sh && mise run app:e2e -- --flows 23; echo "EXIT=$?"'` → `EXIT=0`, with `step 4c: import-fixture.sh check` and `import: 2 photographs arrived byte for byte` in its log. Wait for the build host's emulator lock rather than breaking it; if a pre-release run holds it, queue.

- [ ] **Step 4: The MUST-RUN batch**

One `mutations.sh` on `mut/feat/app-import-photos`: A1 and A4 (Task 10 Step 5), A2, A3 and A5 (Task 8 Step 5), each running `./gradlew --no-daemon :shared:testDebugUnitTest --tests "<class>.<method>"`. One call; all five print `RED`.

- [ ] **Step 5: Commit, PR, merge**

```bash
git add app/e2e/import-fixture.sh app/e2e/flows/23-import.yaml app/e2e/run.sh
git commit -m "test(e2e): flow 23 brings photographs across and the API confirms them (#281)"
git push
gh pr create --title "feat(app): import sends inventory.json, then each photograph, resumably" --body-file /tmp/pr3.md
```

The body: what the person sees now, decided questions 4–8 and 10–12 in a line each, the gate's `sha` and `EXIT=0`, the emulator run's id and `EXIT=0`, A1–A5 with `RED`, the "not run" list, "Part of #281". Then `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground → `EXIT=0`; `gh pr diff <n> --name-only` lists only the paths of Tasks 7–12; `gh pr merge --squash`.

---

# Part D — PR 4, the cap (lane A)

Branch for Tasks 13–15: `feat/import-manifest-only`, off `main` after PR 1. Built while PR 2 and PR 3 are in flight; **merged only after both are merged** (Task 15, Step 5), because from this PR on the server refuses the archive `main`'s clients sent before them.

## Task 13: Photographs are refused, and the body is capped at 12 MiB

**Files:**
- Modify: `api/src/inventories/import/mod.rs`, `api/src/inventories/import/archive.rs`, `api/src/inventories/import/replay.rs`
- Modify: `api/tests/import.rs`, `api/tests/import_hostile.rs`
- Branch: `feat/import-manifest-only`

**Interfaces:**
- Changes `import::MAX_IMPORT_BYTES` to `12_582_912`; deletes `import::MAX_IMPORT_ENTRIES` and `import::MAX_TOTAL_UNCOMPRESSED`; adds `pub const PHOTOGRAPHS_GO_SEPARATELY: &str`.
- Changes `archive::open(file: tokio::fs::File) -> AppResult<(Archive, Census)>` (no image cap) and `Census { manifest_size: u64 }` (no `images`).
- Deletes `replay::photos`. The handler answers `photos: 0` until Task 14 removes the field.

- [ ] **Step 1: The failing tests**

In `api/tests/import_hostile.rs`, delete `a_body_over_the_cap_is_a_413_and_the_rest_of_it_is_never_read`, `a_photograph_entry_that_is_not_a_photograph_is_refused_and_named`, `a_photo_no_item_claims_is_refused` and `a_manifest_that_names_the_wrong_extension_is_refused` (with their doc comments), and add:

```rust
/// MUST-RUN mutation target. The ceiling, as a literal: a test that read the constant would
/// follow it anywhere, and the rule is "12 MiB" (decided question 2), not "whatever the constant
/// says". Twelve MiB and one byte of zeros is refused as too large before a byte of it is read as
/// a zip; at any larger ceiling the same body reaches the archive reader and is a 422 instead.
#[sqlx::test]
async fn a_body_one_byte_over_twelve_mebibytes_is_a_413_and_nothing_is_made(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let before = app.get("/inventories", &s.token).await.json();
    let res = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            vec![0u8; 12 * 1024 * 1024 + 1],
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "got {}: {}",
        res.status,
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");
    assert_eq!(app.get("/inventories", &s.token).await.json(), before);

    // Exactly twelve MiB is not refused for its size: it reaches the reader, which says what is
    // wrong with it. The boundary is where an off-by-one would live.
    let s2 = fresh_user(&app, &s).await;
    let res = app
        .post_bytes(
            "/inventories/import",
            &s2.token,
            "application/zip",
            vec![0u8; 12 * 1024 * 1024],
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "got {}: {}",
        res.status,
        res.text()
    );
}

/// MUST-RUN mutation target. An archive that still carries photographs is what a client from
/// before issue #281 sends. It is refused, naming the first photograph and saying what to do
/// instead, rather than imported without them: "12 items, 0 photos" would lose every picture
/// without a word (decided question 1).
#[sqlx::test]
async fn an_archive_that_still_carries_photographs_is_refused_and_names_the_first_one(
    pool: sqlx::PgPool,
) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = "018f4b2c-0000-7000-8000-000000000002";
    let entry = format!("images/{id}.png");
    let body = zip_of(&[
        ("inventory.json", manifest(&item_with_image(id, &entry)).as_bytes()),
        (&entry, &png_bytes()),
    ]);
    let res = refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
    let fields = field_messages(&res);
    assert_eq!(
        fields.first().map(|(f, _)| f.as_str()),
        Some(entry.as_str()),
        "the refusal names the photograph: {fields:?}"
    );
    assert!(
        fields[0].1.contains("one at a time"),
        "and says what to do instead: {fields:?}"
    );

    // A photograph no item claims is the same refusal, not a different one.
    let s2 = fresh_user(&app, &s).await;
    let stray = zip_of(&[
        ("inventory.json", manifest("").as_bytes()),
        (&entry, &png_bytes()),
    ]);
    refused(
        &app,
        &s2,
        stray,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}
```

In `a_ratio_bomb_is_refused_before_a_byte_is_extracted`, the fixture comment becomes "500 MiB of zeros deflates to a few hundred kilobytes, and declares far more than `MAX_MANIFEST_BYTES`." (the test itself is unchanged).

In `api/tests/import.rs`:
- delete `a_photograph_arrives_byte_for_byte_with_a_fresh_thumbnail` (a photograph now arrives by `PATCH`, whose own tests prove the bytes and the thumbnail; the round trip below proves the import's half);
- replace `the_size_limits_are_the_numbers_the_pod_was_sized_for` and its doc comment with:

```rust
/// Every size rule the import has left, pinned as a literal, each with the reason it is that
/// number: the body from the measurement in the import plan of 2026-09-21, the manifest from the
/// per-item budget, the item floor from the default limit.
#[test]
// Constants are what this test is about: clippy's "assertion has a constant value" is right in
// general and exactly wrong here, where the value being constant is the property under test.
#[allow(clippy::assertions_on_constants)]
fn the_size_limits_are_the_numbers_the_pod_was_sized_for() {
    assert_eq!(
        import::MAX_IMPORT_BYTES,
        12_582_912,
        "12 MiB: three times the measured 20 000-item manifest, rounded down"
    );
    assert_eq!(
        import::MAX_MANIFEST_BYTES,
        33_554_432,
        "32 MiB: 1 342 bytes for each of the 25 000 items the default limit admits"
    );
    assert_eq!(
        taldro::config::DEFAULT_IMPORT_ITEM_LIMIT,
        25_000,
        "the floor that keeps one import from holding the server"
    );
    // Under the 13.4 MiB every image route takes: no proxy and no edge needs an exception for it.
    assert!(import::MAX_IMPORT_BYTES < taldro::config::Config::for_tests().body_limit());
}
```

- replace `a_seeded_inventory_survives_export_import_export` with the round trip as the clients now run it:

```rust
/// MUST-RUN mutation target, and issue #207's acceptance test as issue #281 reshaped it: export,
/// import `inventory.json` alone, send each photograph of a live item to the item the id map
/// names -- exactly what the clients do -- and export again. The two documents are equal apart
/// from the ids, the envelope, and the two stated rules: a trashed item's photograph is not
/// brought across (decided question 8), and an item whose photograph arrived says it was changed
/// when it did (decided question 9).
#[sqlx::test]
async fn a_seeded_inventory_survives_export_import_photos_export(pool: PgPool) {
    use base64::Engine as _;
    use time::format_description::well_known::Rfc3339;

    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let png = || json!({ "base64": png_base64(), "mime": "image/png" });

    // A box, a child in it, a trashed item, a live and a trashed photograph, a retired number, a
    // custom number, properties and tags. Everything the format can carry.
    let box_a = create_item(&app, &s, inv, json!({ "name": "Box A", "tags": ["shelf-3"] })).await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inside A", "parent_id": box_a, "description": "long",
                "quantity": 4, "properties": { "colour": "blue" } }),
    )
    .await;
    create_item(&app, &s, inv, json!({ "name": "Numbered", "number": "shelf-9" })).await;
    let trashed = create_item(&app, &s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    create_item(&app, &s, inv, json!({ "name": "Pic", "image": png() })).await;
    let trashed_pic = create_item(&app, &s, inv, json!({ "name": "Trashed pic", "image": png() })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed_pic}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let doomed = create_item(&app, &s, inv, json!({ "name": "Doomed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let first = export_archive(&app, &s, inv).await;
    let a = entries(&first);
    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            manifest_only(&first),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv: uuid::Uuid = made["inventory"]["id"].as_str().unwrap().parse().unwrap();

    // The client's half: every photograph of a live item, one PATCH each, to the mapped item.
    let manifest: serde_json::Value = serde_json::from_slice(&a["inventory.json"]).unwrap();
    let mut sent = 0;
    for item in manifest["items"].as_array().unwrap() {
        let Some(entry) = item["image"].as_str() else {
            continue;
        };
        if !item["deleted_at"].is_null() {
            continue;
        }
        let target = made["ids"][item["id"].as_str().unwrap()]
            .as_str()
            .expect("every item is mapped")
            .to_owned();
        let image = base64::engine::general_purpose::STANDARD.encode(&a[entry]);
        app.patch(
            &format!("/inventories/{new_inv}/items/{target}"),
            &s.token,
            json!({ "image": { "base64": image, "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::OK);
        sent += 1;
    }
    assert_eq!(sent, 1, "one live photograph in the seed");

    let second = export_archive(&app, &s, new_inv).await;
    let b = entries(&second);
    let photos = |e: &std::collections::BTreeMap<String, Vec<u8>>| -> Vec<Vec<u8>> {
        e.iter()
            .filter(|(k, _)| *k != "inventory.json")
            .map(|(_, v)| v.clone())
            .collect()
    };
    assert_eq!(photos(&a).len(), 2, "the source has a live and a trashed photograph");
    assert_eq!(
        photos(&b),
        vec![png_bytes()],
        "the live photograph arrived byte for byte, and only it"
    );

    let mut first: serde_json::Value = serde_json::from_slice(&a["inventory.json"]).unwrap();
    let mut second: serde_json::Value = serde_json::from_slice(&b["inventory.json"]).unwrap();
    assert_eq!(
        first["retired_numbers"], second["retired_numbers"],
        "the numbers nobody holds came across"
    );
    // Decided question 9, made visible before `normalise` erases it: the photographed item moved.
    let pic_updated = |doc: &serde_json::Value| {
        let at = doc["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|i| i["name"] == "Pic")
            .expect("Pic is in the document")["updated_at"]
            .as_str()
            .unwrap()
            .to_owned();
        time::OffsetDateTime::parse(&at, &Rfc3339).expect("an RFC 3339 time")
    };
    assert!(
        pic_updated(&second) > pic_updated(&first),
        "a photograph arrives as an edit"
    );
    // Decided question 8: a trashed item's photograph is not brought across.
    for item in first["items"].as_array_mut().unwrap() {
        if !item["deleted_at"].is_null() {
            item["image"] = json!(null);
        }
    }
    normalise(&mut first);
    normalise(&mut second);
    assert_eq!(
        first, second,
        "the two documents differ by more than ids, the envelope and the two stated rules"
    );
}
```

- in `normalise`, add before `item["image"] = json!(!item["image"].is_null());`:

```rust
        // Decided question 9: a photograph arrives by PATCH after the import, and a PATCH is an
        // edit. Asserted to have moved forward before this erases it.
        if !item["image"].is_null() {
            item["updated_at"] = json!(null);
        }
```

  and add to its doc comment's list of what is erased: "the `updated_at` of an item with a photograph".

In `api/src/inventories/import/archive.rs`'s tests: delete `entries_that_each_fit_but_together_do_not_are_refused_from_the_directory`; in `an_entry_that_holds_more_than_it_declared_is_refused` call `open(spooled(bytes).await)`; in `a_thousand_malformed_archives_are_all_sentences_and_none_is_a_crash` make `good` `lying_zip(&["inventory.json"], 1024)` and call `open(file)`; and add:

```rust
    /// The census admits one entry, the manifest. A photograph after it is refused from the
    /// central directory, before a byte of it is read, with the sentence that tells a client what
    /// to do instead (decided question 1).
    #[tokio::test]
    async fn a_photograph_in_the_archive_is_refused_from_the_directory() {
        let name = "images/018f4b2c-0000-7000-8000-000000000001.png";
        let bytes = lying_zip(&["inventory.json", name], 1);
        let Err(err) = open(spooled(bytes).await).await else {
            panic!("a photograph in the archive is refused");
        };
        let crate::error::AppError::Validation(fields) = err else {
            panic!("a 422 naming the entry");
        };
        assert_eq!(fields[0].field, name);
        assert_eq!(
            fields[0].message,
            crate::inventories::import::PHOTOGRAPHS_GO_SEPARATELY
        );
    }
```

- [ ] **Step 2: Run them and watch them fail**

`git push -u origin feat/import-manifest-only`, then
`w0-build feat/import-manifest-only 'cd api && cargo nextest run --test import --test import_hostile --lib inventories::import::; echo "EXIT=$?"'` → `EXIT` non-zero, and the failure is the build: the lib tests call `open` with one argument and name `PHOTOGRAPHS_GO_SEPARATELY`, neither of which exists yet. Once Step 3 makes them compile and before it changes the constant, `a_body_one_byte_over_twelve_mebibytes…` fails on the 413 (a 422: the 100 MiB ceiling admits the body) and `an_archive_that_still_carries_photographs…` fails in `refused` (a 201) — which is worth seeing once, by applying the constant and the census change as two separate commits.

- [ ] **Step 3: Implement**

In `api/src/inventories/import/mod.rs`, replace `MAX_IMPORT_BYTES`, `MAX_IMPORT_ENTRIES` and `MAX_TOTAL_UNCOMPRESSED` (with their doc comments) by:

```rust
/// The body ceiling: 12 MiB of `inventory.json`, zipped. Measured, not guessed (issue #281; the
/// import plan of 2026-09-21, "The measurement"): the fullest realistic item -- every field this
/// API stores set, a two-line name, a paragraph, six properties, four tags -- is 1 342 bytes of
/// JSON, and 20 000 of them, the Teams limit, zip to 4 353 533 bytes. Twelve MiB is three times
/// that rounded down to the MiB, 2.3 times the 25 000-item default limit's 5 444 133 bytes, and
/// under the 13.4 MiB every image route already takes, so neither the UI proxy nor the edge needs
/// an exception for this route. Not configurable, for the reason [`crate::config::SMALL_BODY_LIMIT`]
/// is not. Photographs are never in this body: they follow, one `PATCH /inventories/{inv}/items/{id}`
/// each, which is what lets an inventory of any size restore without one large request.
pub const MAX_IMPORT_BYTES: usize = 12_582_912;

/// The sentence an archive that still carries photographs earns: what a client from before issue
/// #281 sends, told what to do instead rather than imported without its pictures.
pub const PHOTOGRAPHS_GO_SEPARATELY: &str = "is a photograph: an import takes inventory.json alone, \
     and each photograph is uploaded to its item afterwards, one at a time";
```

In `MAX_MANIFEST_BYTES`'s doc comment, the peak-memory paragraph's last sentences become: "The body itself is never in memory; it is spooled to `/tmp`, and it is at most 12 MiB. So an import stays well inside the pod's 256 MiB while the single slot is held." Delete its last paragraph's claim that the manifest "is the one entry a ratio bomb can hide in" and write instead: "It is the only entry an archive may have, and the one a ratio bomb would hide in; the census refuses an over-size manifest from the central directory, before a byte of it is extracted." `IMPORT_TIMEOUT`'s doc: "Ten minutes: the rebuild of up to [`crate::config::DEFAULT_IMPORT_ITEM_LIMIT`] items, which is database work that can outlast the 30 s every other route has — the body itself is at most 12 MiB." `SLOTS`'s doc: "Two 100 MiB spools" → "two spools and two rebuilds".

In the handler:

```rust
    let file = spool::to_temp_file(body, MAX_IMPORT_BYTES).await?;
    let (mut archive, census) = archive::open(file).await?;
```

delete `let max_image_bytes = state.config.max_image_bytes;` (nothing reads it any more, and clippy's `-D warnings` would stop the gate on it), the `let photos = replay::photos(...)` call and `photos,` from the `tracing::info!`, and answer `photos: 0,` (Task 14 removes the field).

In `api/src/inventories/import/archive.rs`: `use crate::inventories::import::{MAX_MANIFEST_BYTES, PHOTOGRAPHS_GO_SEPARATELY};`; `Census` keeps only `manifest_size` (and its doc); `open` and `census` lose the `max_image_bytes` parameter; in `census`, delete the `entries.len() > MAX_IMPORT_ENTRIES` check, the `images` map and the `total`/`MAX_TOTAL_UNCOMPRESSED` sum, and the `Entry::Image` arm becomes:

```rust
            // One entry is admitted: the manifest. Whatever comes second is refused here, from the
            // central directory, so this loop never passes index 1 and a directory of a hundred
            // thousand entries costs no more than two (decided question 19).
            Entry::Image { .. } => {
                return Err(AppError::field(&name, PHOTOGRAPHS_GO_SEPARATELY));
            }
```

The module doc's first paragraph gains: "Since issue #281 the only entry an import archive may hold is `inventory.json`; a photograph is refused by name, before a byte of it is read." The `lying_zip` test helper and `seen` (duplicate names) stay.

In `api/src/inventories/import/replay.rs`, delete `photos` and its doc comment, and the imports only it used (`BTreeSet`, `crate::capacity::Budget`, `crate::images`, `crate::inventories::import::archive::{Archive, Census}`, `crate::items::model::ImageWrite`). The module doc's last paragraph becomes: "Every write is inside the caller's transaction, and the caller commits once at the end. Nothing here waits on the network: the body is spooled before the transaction opens, and the photographs are not in it."

- [ ] **Step 4: Run them and watch them pass**

`w0-build feat/import-manifest-only 'cd api && cargo nextest run --test import --test import_hostile --lib inventories::import::; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. **MUST-RUN (C1).** In the handler, `spool::to_temp_file(body, MAX_IMPORT_BYTES * 8)` → `a_body_one_byte_over_twelve_mebibytes_is_a_413_and_nothing_is_made` fails on `assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE, …)` (a 422).
2. **MUST-RUN (C2).** In `census`, the `Entry::Image` arm becomes `Entry::Image { .. } => continue,` → `an_archive_that_still_carries_photographs_is_refused_and_names_the_first_one` fails in `refused` on `.expect(StatusCode::UNPROCESSABLE_ENTITY)` (a 201).
3. `MAX_IMPORT_BYTES = 104_857_600` → both the pin (`the_size_limits…`) and C1's test go red. Not run (C1 covers the enforcement).
4. In `census`, drop the `index != 0` manifest check → `the_manifest_must_be_the_first_entry` still passes (an image at index 0 is now refused as a photograph first). Named: the photograph rule backs it; not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/import-manifest-only api/src/inventories/import/mod.rs api/src/inventories/import/archive.rs api/src/inventories/import/replay.rs api/tests/import.rs api/tests/import_hostile.rs | git apply`

```bash
git add api/src/inventories/import/mod.rs api/src/inventories/import/archive.rs \
        api/src/inventories/import/replay.rs api/tests/import.rs api/tests/import_hostile.rs
git commit -m "feat(api): an import takes inventory.json alone, at most 12 MiB (#281)"
git push
```

## Task 14: The retired numbers as the last step, and the contract without `photos`

**Files:**
- Modify: `api/src/inventories/import/replay.rs`, `api/src/inventories/import/mod.rs`, `api/tests/import.rs`, `api/tests/openapi.rs`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/import-manifest-only`

**Interfaces:**
- Changes `replay::Built` — gains `pub next_number: i32` (one past the highest number the items hold).
- Produces `replay::retired_numbers(tx: &mut PgTransaction<'_>, inventory_id: Uuid, doc: &ImportDocument, highest: i32) -> AppResult<()>` — the retired-number inserts and the `next_number` update, moved out of `inventory_and_items` unchanged (same SQL, so `api/.sqlx/` does not change).
- Changes `ImportSummary` — `photos` removed. The operation's descriptions say what the route does now.

- [ ] **Step 1: The failing test**

In `api/tests/import.rs`, replace `an_archive_that_fails_on_the_last_entry_leaves_nothing_behind` (its archive's broken photograph is now refused by the census, before any insert, so it no longer tests a late failure) with:

```rust
/// MUST-RUN mutation target, and the promise the clients repeat to a person in one sentence:
/// "nothing was created -- an import is all or nothing".
///
/// Fifty good items, and one retired number equal to the last item's number: the collision is the
/// last write the replay makes (decided question 20), after every item row, tag and number exists.
/// If the transaction were committed anywhere before it, this is the test that finds it.
#[sqlx::test]
async fn an_archive_that_fails_after_its_last_item_leaves_nothing_behind(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for n in 0..50 {
        create_item(
            &app,
            &s,
            inv,
            json!({ "name": format!("Thing {n}"), "tags": [format!("t{n}")],
                    "number": format!("n-{n:03}") }),
        )
        .await;
    }
    let archive = export_archive(&app, &s, inv).await;
    let broken = manifest_only(&rewrite_manifest(&archive, |doc| {
        doc["retired_numbers"] = json!(["n-049"]);
    }));

    let before = app.get("/inventories", &s.token).await.json();
    let before_items: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&app.state.pool)
        .await
        .unwrap();

    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", broken)
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "a number claimed twice is a 422: {}",
        res.text()
    );
    assert!(
        field_messages(&res)
            .iter()
            .any(|(field, _)| field == "retired_numbers[0]"),
        "the failure names the retired number: {:?}",
        field_messages(&res)
    );

    let after = app.get("/inventories", &s.token).await.json();
    assert_eq!(
        after, before,
        "a failed import must leave the caller's inventories untouched"
    );
    let after_items: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&app.state.pool)
        .await
        .unwrap();
    assert_eq!(after_items, before_items, "not one item row survives a failed import");
    let orphan_tags: i64 = sqlx::query_scalar(
        "select count(*) from item_tags where inventory_id not in (select id from inventories)",
    )
    .fetch_one(&app.state.pool)
    .await
    .unwrap();
    assert_eq!(orphan_tags, 0);
}
```

and delete the helper `replace_entry`, which only the old test used (clippy's dead-code lint would fail the gate otherwise).

In `api/tests/openapi.rs`, in `capacity_statuses_are_documented_where_they_are_reachable`, move `("post", "/api/v1/inventories/import"),` from the end of `budgeted` to its front and change `for (method, path) in &budgeted[7..]` to `for (method, path) in &budgeted[8..]`: the import still documents its `503` (the slot) with `Retry-After`, and no longer decodes a photograph, so it leaves the slice that must name the pixel budget. Add to `api/tests/import.rs`:

```rust
/// The contract says what the route does now: 12 MiB, `inventory.json` alone, no photograph and so
/// no pixel budget, and no `photos` count in the answer.
#[sqlx::test]
async fn the_document_describes_an_import_of_the_manifest_alone(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let op = &doc["paths"]["/api/v1/inventories/import"]["post"];
    let too_large = op["responses"]["413"]["description"].as_str().unwrap_or_default();
    assert!(too_large.contains("12 MiB"), "{too_large}");
    assert!(!too_large.contains("pixels"), "{too_large}");
    assert!(op["requestBody"]["description"]
        .as_str()
        .unwrap_or_default()
        .contains("inventory.json alone"));
    let summary = &doc["components"]["schemas"]["ImportSummary"];
    assert!(summary["properties"]["photos"].is_null(), "the photos count is gone");
    assert!(summary["properties"]["ids"].is_object());
}
```

- [ ] **Step 2: Run them and watch them fail**

`git push`, then `w0-build feat/import-manifest-only 'cd api && cargo nextest run --test import --test openapi; echo "EXIT=$?"'` → non-zero: `an_archive_that_fails_after_its_last_item_leaves_nothing_behind` **passes already** (the transaction is one; this test is the net for the split below, and C3 is what proves it), `the_document_describes_an_import_of_the_manifest_alone` fails on `too_large.contains("12 MiB")`, and `capacity_statuses…` fails on the pixel assertion only after Step 3 changes the 413 text — run it again then.

- [ ] **Step 3: Implement**

In `api/src/inventories/import/replay.rs`: `Built` gains

```rust
    /// One past the highest number the items hold: where [`retired_numbers`] carries on from.
    pub next_number: i32,
```

In `inventory_and_items`, cut the whole "The numbers nobody holds" loop and the final `update inventories set next_number = greatest(...)` statement (with their comments), and return `next_number: highest_number` in `Built`. Add below it:

```rust
/// The numbers nobody holds, because their item was purged -- and the counter carried past every
/// number the archive used. A step of its own, after `inventory_and_items`, because it is the last
/// write an import makes that can fail on what the archive says (decided question 20): every item
/// row exists by the time it runs, so a collision here is the late failure all-or-nothing is
/// proved against. An ordinary purge leaves exactly this row behind (`kind = 'number'`, `item_id`
/// null), which is how the export produced the list in the first place.
pub async fn retired_numbers(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    doc: &ImportDocument,
    highest: i32,
) -> AppResult<()> {
    let mut highest_number = highest;
    for (n, tag) in doc.retired_numbers.iter().enumerate() {
        let mut v = Validator::new();
        let tag = v.text(
            &format!("retired_numbers[{n}]"),
            tag,
            numbers::NUMBER_MIN,
            numbers::NUMBER_MAX,
        );
        v.finish()?;
        sqlx::query!(
            "insert into item_tags (inventory_id, tag, item_id, kind)
             values ($1, $2, null, 'number')",
            inventory_id,
            tag
        )
        .execute(&mut **tx)
        .await
        .map_err(|e| {
            if is_unique_violation(&e) {
                AppError::field(
                    &format!("retired_numbers[{n}]"),
                    &format!("{tag:?} is claimed twice in this archive"),
                )
            } else {
                AppError::from(e)
            }
        })?;
        if let Some(parsed) = numbers::parse_number(&tag) {
            highest_number =
                highest_number.max(i32::try_from(parsed).unwrap_or(0).saturating_add(1));
        }
    }

    // The counter never goes backwards past what the archive actually used. A real export is
    // already consistent, so this is a no-op and the round trip is exact; a hand-edited archive
    // is repaired rather than refused, because the invariant the fuzz job checks after every run
    // -- one number per item, every number inside the space, nothing reissued -- matters more
    // than honouring a counter somebody typed.
    sqlx::query!(
        "update inventories set next_number = greatest(next_number, $2) where id = $1",
        inventory_id,
        highest_number.min(numbers::NUMBER_SPACE as i32)
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}
```

In the handler, between `inventory_and_items` and `trash`:

```rust
    let built = replay::inventory_and_items(&mut tx, current.id, &doc, &order).await?;
    replay::retired_numbers(&mut tx, built.inventory_id, &doc, built.next_number).await?;
    replay::trash(&mut tx, &doc, &built.ids).await?;
```

Remove `photos` from `ImportSummary` (field and doc) and `photos: 0,` from the answer; the struct's doc comment becomes "The inventory so a client can open it; the counts so a client can say one true sentence about what arrived; the id map, so a client can send each photograph to its item afterwards." In the `#[utoipa::path]`:

```rust
    request_body(content = inline(ImportArchive), content_type = "application/zip",
        description = "The zip a GET /inventories/{inv}/export produced, on this server or another one, holding inventory.json alone: at most 12 MiB. Each photograph is uploaded afterwards with PATCH /inventories/{inv}/items/{id}, to the item `ids` names; an archive that still carries a photograph is a 422."),
    responses((status = 201, description = "The new inventory, what arrived in it, and the archive's item ids mapped to the new ones", body = ImportSummary),
              (status = 400, description = "bad_request: the request could not be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a read-only token, or the archive holds more items than this server allows (details.reason)", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body is over 12 MiB", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the body is not declared as a zip", body = ErrorBody),
              (status = 422, description = "validation_failed: the archive is not a taldro export, is damaged, carries more than inventory.json, or contradicts itself; details names the entry, or `format`, or `version`", body = ErrorBody),
              (status = 429, description = "rate_limited: one import per user per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 503, description = "unavailable: another import is running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
```

- [ ] **Step 4: Regenerate, then run the tests and watch them pass**

`w0-build feat/import-manifest-only 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'` → `EXIT=0`; copy back only `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`. Confirm no client reads the field any more: `grep -rn '\.photos\b' ui/web/src app/shared/src/commonMain` → nothing. Push, then
`w0-build feat/import-manifest-only 'cd api && cargo nextest run --test import --test import_hostile --test openapi --lib inventories::import:: && cargo sqlx prepare --check; echo "EXIT=$?"'` → `EXIT=0` (`.sqlx` unchanged: the moved statements are byte-identical).

- [ ] **Step 5: The mutations**

1. **MUST-RUN (C3).** In the handler, insert `tx.commit().await?; let mut tx = state.pool.begin().await?;` between `replay::inventory_and_items(...)` and `replay::retired_numbers(...)` → `an_archive_that_fails_after_its_last_item_leaves_nothing_behind` fails on `assert_eq!(after, before, "a failed import must leave the caller's inventories untouched")`.
2. **MUST-RUN (C4).** In `replay::retired_numbers`, `return Ok(());` as its first statement → `a_seeded_inventory_survives_export_import_photos_export` fails on `assert_eq!(first["retired_numbers"], second["retired_numbers"], "the numbers nobody holds came across")`.
3. Restore the 413 description's "or a photograph in it is over the 8 000 000 pixels…" clause → `the_document_describes_an_import_of_the_manifest_alone` fails on `!too_large.contains("pixels")`. Not run.
4. Make `create_owned` insert the membership with `Role::Editor` → `the_importer_owns_what_the_import_made` fails on `assert_eq!(body["role"], "owner")` (the import plan's must-run 4; this PR does not touch it). Not run.

- [ ] **Step 6: Format and commit**

`w0-fmt feat/import-manifest-only api/src/inventories/import/replay.rs api/src/inventories/import/mod.rs api/tests/import.rs api/tests/openapi.rs | git apply`

```bash
git add api/src/inventories/import/replay.rs api/src/inventories/import/mod.rs \
        api/tests/import.rs api/tests/openapi.rs api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): the retired numbers are the import's last step; the contract drops photos (#281)"
git push
```

## Task 15: The web's archive proved against this reader, the documents, and PR 4

**Files:**
- Modify: `api/tests/import.rs`, `docs/superpowers/specs/2026-09-16-export-design.md`, `docs/superpowers/plans/2026-09-18-import.md` (one ruling line)
- Branch: `feat/import-manifest-only`

- [ ] **Step 1: The web client's exact bytes, imported**

Add to `api/tests/import.rs`:

```rust
/// The web writes the import's one-entry archive itself (`ui/web/src/lib/zip.ts`, no dependency).
/// These are that writer's exact bytes for the web fixture's manifest, produced on 2026-09-21 and
/// pinned here, so the layout it chose -- the UTF-8 flag, a 1980 date, sizes in the local header
/// and no data descriptor, `deflate-raw` from `CompressionStream` -- is proved against this
/// server's reader and not only against its own. Android's is `java.util.zip`'s, which flow 23
/// sends through the real server on every run.
#[sqlx::test]
async fn the_web_clients_one_entry_archive_is_one_this_server_reads(pool: PgPool) {
    use base64::Engine as _;
    const WEB_ZIP: &[&str] = &[
    "UEsDBBQAAAgIAAAAIQAF0y5eeAEAADMGAAAOAAAAaW52ZW50b3J5Lmpzb27Vk01LxDAQhv+KvOdU0674kaMnQcGL",
    "J2VZss3sGkiTmKa6y9L/Lmm7fiBoi6AYQsoM72Rmnkx3WLlQyQiBKI0KLqONdyGC4YlCrZ2FyBl6J6lFpyx4cZLx",
    "86zIb3MueNp3eCdabiFw82wpgEHbJ7LRhS3EDlpBgOdnq+NlUWacc56dpuMsHfxt5WCwsiIIXLqKktVUSwrariEg",
    "m+iSizZx0fshZgyBmpoGRw2xkqYmhjKQ/FQ5f195y1DREHS/g9K1N3K7GPLv+wjOJNN1ZjtP6aIOpN4S3s8ZdKSq",
    "v2ZsqxIMXgaycZFCbGPMa+8XbgMGRXUZtI/dYwAMj420Ucdt9zR7AOjvTeSiXA/l+OA8haiphti1Y2AwNF59q1Fk",
    "aK/pK9aVXKeSu299NKbxQ2/XaNl4VMuPqMbSHWBey8pPpVn8Lc1kTAFUfjFLN0YdlA9Sh9EM+vDfbf9Vk/MPmunj",
    "VU4eL/Wj8bqiGA1NHbDZv/ldVc9z3r4AUEsBAhQAFAAACAgAAAAhAAXTLl54AQAAMwYAAA4AAAAAAAAAAAAAAAAA",
    "AAAAAGludmVudG9yeS5qc29uUEsFBgAAAAABAAEAPAAAAKQBAAAAAA==",
    ];
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let body = base64::engine::general_purpose::STANDARD
        .decode(WEB_ZIP.concat())
        .expect("the pinned archive is base64");
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", body)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 3, "A, B and D arrive live");
    assert_eq!(made["trashed"], 1, "C arrives in the trash");
    assert_eq!(made["ids"].as_object().expect("ids").len(), 4);
}
```

Run: `w0-build feat/import-manifest-only 'cd api && cargo nextest run --test import the_web_clients; echo "EXIT=$?"'` → `EXIT=0`. (It is green on arrival: it pins an agreement between two implementations rather than driving new code, and it goes red the day either side changes its layout in a way the other does not read. No mutation is named for it.)

- [ ] **Step 2: The documents**

Append to `docs/superpowers/specs/2026-09-16-export-design.md`:

```markdown
## Import, as it now works (issue #281)

`POST /api/v1/inventories/import` takes an archive in this format holding **`inventory.json` alone** — at most
12 MiB, three times the measured zipped manifest of a 20 000-item inventory — and creates the inventory and every
item in one transaction, all or nothing. It answers with `ids`, the archive's item ids mapped to the new ones. An
archive that still carries an `images/` entry is refused with a `422` naming it. The clients read the export the
person chose, send its manifest, then upload each photograph of a live item to the item `ids` names, one
`PATCH /inventories/{inv}/items/{id}` each, resumably: every run first reads which items already have their
photograph and skips them. Photographs of items in the trash are not brought across, and an item whose photograph
arrived carries the time it arrived as its `updated_at`. The plan is
`docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`.
```

In `docs/superpowers/plans/2026-09-18-import.md`, append to its *Coordinator rulings* list:

```markdown
6. **Superseded in part by `2026-09-21-import-manifest-then-photos.md` (issue #281).** The body is `inventory.json`
   alone, capped at 12 MiB; photographs follow one `PATCH` each. Decided questions 5 and 14, the photograph replay
   and must-run 3 (the ratio sum) no longer describe the code; the rest stand.
```

- [ ] **Step 3: The whole API gate**

`w0-fmt feat/import-manifest-only api/tests/import.rs | git apply`, commit, push, then
`w0-build feat/import-manifest-only 'mise run api:lint && mise run api:test && mise run api:openapi:check && mise run ui:client:check && mise run app:client:check && mise run ui:check && mise run app:check; echo "EXIT=$?"'` → `EXIT=0`. Both client suites run because both generated clients changed.

- [ ] **Step 4: The MUST-RUN batch**

One `mutations.sh` on `mut/feat/import-manifest-only` with C1–C4 (Task 13 Step 5 items 1–2, Task 14 Step 5 items 1–2), each running `cargo nextest run --test <file> <test>`. One call; all four print `RED`.

- [ ] **Step 5: Wait for the clients, then merge**

```bash
git add api/tests/import.rs docs/superpowers/specs/2026-09-16-export-design.md docs/superpowers/plans/2026-09-18-import.md
git commit -m "docs: import takes the manifest first and the photographs after it (#281)"
git push
gh pr create --title "feat(api): an import takes inventory.json alone, at most 12 MiB; photographs follow" --body-file /tmp/pr4.md
```

Do **not** merge until `gh pr view <PR 2> --json state -q .state` and `gh pr view <PR 3> --json state -q .state` both say `MERGED`. Then `git fetch origin && git rebase origin/main`, regenerate the three artefacts again if `api/openapi.json` conflicts (PR 2 and PR 3 do not touch it, so it should not), push, re-run Step 3's gate on the rebased commit, then `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground → `EXIT=0`, `gh pr diff <n> --name-only` lists only the API paths, the three generated artefacts and the two documents, and `gh pr merge --squash`. The body: the measurement table's two decisive rows and the cap, decided questions 1–3 and 19–20 in a line each, C1–C4 `RED`, the "not run" list, "Part of #281".

---

# Part E — PR 5, the proxy and the chart go back to their defaults (lane B)

## Task 16: The import path loses its body ceiling and keeps its deadline

**Files:**
- Modify: `ui/server/src/config.rs`, `ui/server/src/proxy.rs`, `ui/server/tests/proxy.rs`
- Modify: `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/ui-deployment.yaml`, `deploy/helm/goldens/selfhost.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `deploy/helm/goldens/prod-no-ui.yaml`
- Branch: `chore/import-proxy-defaults`, off `main` **after PR 2 and PR 3 are merged** (from then on no client sends more than 12 MiB to this path). It does not wait for PR 4.

**Interfaces:**
- Deletes `config::DEFAULT_MAX_IMPORT_BYTES`, `Config::max_import_bytes` and the `TALDRO_UI_MAX_IMPORT_BYTES` variable (a deployment that still sets it is ignored, like any unknown variable).
- Replaces `proxy::limits_for(method, path, cfg) -> (usize, Duration)` with `proxy::deadline_for(method: &Method, path: &str, cfg: &Config) -> std::time::Duration`; `forward` uses `state.cfg.max_body_bytes` for every path.
- Keeps `proxy::IMPORT_PATH` and `proxy::IMPORT_UPSTREAM_TIMEOUT` (620 s).
- Chart: deletes `ui.config.maxImportBytes` and the `TALDRO_UI_MAX_IMPORT_BYTES` env entry; both ingress `proxy-body-size` annotations become `14m`; the two `620` timeouts stay.

- [ ] **Step 1: The failing tests**

In `ui/server/tests/proxy.rs`, replace the first test of the import section with:

```rust
/// One path, and only one, gets the import's deadline (decided question 16). A pure function,
/// because the alternative is asserting a ten-minute timeout by waiting for it.
///
/// Mutation: drop the `method == Method::POST` clause in `deadline_for` -> fails on the
/// `(Method::GET, IMPORT_PATH)` row. Mutation: return `IMPORT_UPSTREAM_TIMEOUT` for every path ->
/// fails on the first other row.
#[test]
fn only_a_post_to_the_import_path_gets_the_import_deadline() {
    use axum::http::Method;
    let cfg = test_config();
    assert_eq!(
        taldro_ui::proxy::deadline_for(&Method::POST, taldro_ui::proxy::IMPORT_PATH, &cfg),
        taldro_ui::proxy::IMPORT_UPSTREAM_TIMEOUT
    );
    for (method, path) in [
        (Method::GET, taldro_ui::proxy::IMPORT_PATH),
        (Method::POST, "/api/v1/inventories"),
        (Method::POST, "/api/v1/inventories/import/extra"),
        (Method::POST, "/api/v1/inventories/import/"),
        (Method::PATCH, "/api/v1/inventories/import"),
    ] {
        assert_eq!(
            taldro_ui::proxy::deadline_for(&method, path, &cfg),
            cfg.upstream_timeout,
            "{method} {path}"
        );
    }
}
```

delete `the_import_ceiling_is_the_hundred_mebibytes_the_api_accepts`, replace `an_import_body_over_the_import_ceiling_is_refused_before_upstream_sees_it` with:

```rust
/// MUST-RUN mutation target (P1). The import path has no ceiling of its own any more: 12 MiB of
/// manifest is under the one every path has, so a body over `max_body_bytes` is refused here,
/// before the upstream connection opens, on the import path exactly as on every other -- and the
/// hundred megabytes this path used to let through reach nobody.
#[tokio::test]
async fn the_import_path_keeps_the_ordinary_body_ceiling() {
    let h = harness_with(|mut c| {
        c.max_body_bytes = 64;
        c
    })
    .await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories/import"))
        .respond_with(ResponseTemplate::new(201).set_body_string("{}"))
        .mount(&h.upstream)
        .await;

    let (status, _, body) = send(&h.app, import_post(vec![b'z'; 128])).await;
    assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"payload_too_large""#));
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty(),
        "the oversized body reached upstream"
    );
}
```

and in `the_ordinary_ceiling_still_governs_every_other_route`, delete the line `c.max_import_bytes = 256;` and the mutation line of its doc comment ("make `limits_for` return the import pair…"), which no longer names anything. `the_import_deadline_is_outside_the_apis_own` and `the_import_path_waits_past_the_timeout_that_still_bites_every_other_path` stay as they are; the second's doc gains "MUST-RUN mutation target (P2)."

- [ ] **Step 2: Run them and watch them fail**

`git push -u origin chore/import-proxy-defaults`, then `w0-build chore/import-proxy-defaults 'cd ui/server && cargo nextest run --test proxy; echo "EXIT=$?"'` → non-zero: `deadline_for` does not exist.

- [ ] **Step 3: Implement**

In `ui/server/src/config.rs`: delete `DEFAULT_MAX_IMPORT_BYTES` and its doc comment, the `max_import_bytes` field and its doc, its `.field(...)` line in `Debug`, the `TALDRO_UI_MAX_IMPORT_BYTES` parse block and the `max_import_bytes,` in the `Ok(Self { … })`. In `DEFAULT_UPSTREAM_TIMEOUT`'s doc, "(its body limit is ~13.4 MiB)" stays true and now holds for every path.

In `ui/server/src/proxy.rs`, replace the `IMPORT_UPSTREAM_TIMEOUT` doc comment and `limits_for` with:

```rust
/// How long the import may take, upstream. Its body is small now -- `inventory.json` alone, at
/// most 12 MiB, under the ceiling every path has -- but the rebuild behind it is not: a
/// 25 000-item replay is database work that can outlast the ordinary deadline, and a proxy that
/// gives up before the API commits tells a person the import failed while the inventory exists,
/// so a retry makes a second one (import plan of 2026-09-21, decided question 16). Deliberately
/// *outside* the API's own 600 s, so a slow import is answered by the API's own `408` document,
/// with its code and its request id, rather than by this proxy's bare 504.
pub const IMPORT_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(620);

/// The upstream deadline for one request: the import's for a `POST` to the import path, the
/// configured one for everything else. Keyed on the exact method and path: 620 s on every route
/// would let one wedged upstream hold a browser connection for ten minutes, which is the thing the
/// configured timeout exists to stop. The body ceiling is no longer per path -- every request,
/// the import included, has `max_body_bytes`.
pub fn deadline_for(method: &Method, path: &str, cfg: &Config) -> std::time::Duration {
    if method == Method::POST && path == IMPORT_PATH {
        IMPORT_UPSTREAM_TIMEOUT
    } else {
        cfg.upstream_timeout
    }
}
```

and in `forward`:

```rust
    // Read off the INBOUND method and path, before `parts.uri` is replaced with the upstream one.
    // One import route keeps its own deadline; every path, that one included, has the one ceiling.
    let max_bytes = state.cfg.max_body_bytes;
    let wait = deadline_for(&parts.method, parts.uri.path(), &state.cfg);
```

In `deploy/helm/taldro/templates/ui-deployment.yaml`, delete the two lines `- name: TALDRO_UI_MAX_IMPORT_BYTES` / `value: {{ .Values.ui.config.maxImportBytes | int64 | quote }}`. In `deploy/helm/taldro/values.yaml`: delete `maxImportBytes: 104857600` and the three comment lines above it; in both `ingress.annotations` and `ui.ingress.annotations`, `nginx.ingress.kubernetes.io/proxy-body-size: 100m` becomes `14m`; the API ingress's comment becomes:

```yaml
  # ingress-nginx defaults to a 1 MiB body and 60 s proxy timeouts. Every request this API takes is
  # at most 13.4 MiB -- an item photograph, an AI draft, an import's inventory.json (12 MiB) -- so
  # the body size is 14m; and an import's rebuild can take minutes with nothing sent upstream-side
  # until it is done, which nginx's read timeout counts, so both timeouts are 620 s, outside the
  # API's own 600 s so its 408 is what a slow import gets. These are for self-hosters on
  # ingress-nginx and an environment's own annotations merge over them.
  #
  # They do NOTHING on the cluster taldro.com runs on, which is Traefik v3: Traefik takes no body
  # limit from an nginx annotation, and its read timeout is static configuration on the entrypoint
  # -- left at its 60 s default since no request here is large (import plan of 2026-09-21,
  # decided question 17).
```

and the UI ingress's comment: "The same three, for the same reason, on the host the web UI is served from: the browser's requests go through this ingress and then through the UI proxy."

Regenerate the three goldens with the commands `scripts/chart-lint.sh` documents (they run `helm` only, which runs locally):

```bash
for env in staging prod; do
  helm template "taldro-$env" deploy/helm/taldro -f "deploy/helm/examples/$env.yaml" \
    --namespace "taldro-$env" --set ui.enabled=false \
    | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' \
    > "deploy/helm/goldens/$env-no-ui.yaml"
done
helm template taldro deploy/helm/taldro -f deploy/helm/examples/selfhost.yaml --namespace taldro \
  --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey \
  | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' > deploy/helm/goldens/selfhost.yaml
git diff --stat deploy/helm/goldens
```

Expected: `staging-no-ui.yaml` and `prod-no-ui.yaml` change only `proxy-body-size: 100m` → `14m`; `selfhost.yaml` changes that twice and loses the two `TALDRO_UI_MAX_IMPORT_BYTES` lines. `bundled.yaml` does not change; if it does, stop and find out why.

- [ ] **Step 4: Run them and watch them pass**

`w0-build chore/import-proxy-defaults 'cd ui/server && cargo nextest run && cargo clippy --all-targets -- -D warnings && cd ../.. && mise run chart:lint; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations — the MUST-RUN batch**

1. **MUST-RUN (P1).** In `forward`, `let max_bytes = if parts.uri.path() == IMPORT_PATH { 104_857_600 } else { state.cfg.max_body_bytes };` → `the_import_path_keeps_the_ordinary_body_ceiling` fails on `assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE)` (a 201 from the mock).
2. **MUST-RUN (P2).** `deadline_for` returns `cfg.upstream_timeout` unconditionally → `the_import_path_waits_past_the_timeout_that_still_bites_every_other_path` fails on `assert_eq!(status, StatusCode::CREATED, "the import must be allowed to outlast the global timeout: …")` (a 504).
3. `IMPORT_UPSTREAM_TIMEOUT` set to 600 s → `the_import_deadline_is_outside_the_apis_own` fails. Not run.

One `mutations.sh` on `mut/chore/import-proxy-defaults` with P1 and P2, one call; both print `RED`.

- [ ] **Step 6: Commit, PR, merge**

`w0-fmt chore/import-proxy-defaults ui/server/src/config.rs ui/server/src/proxy.rs ui/server/tests/proxy.rs | git apply`, then

```bash
git add ui/server/src/config.rs ui/server/src/proxy.rs ui/server/tests/proxy.rs \
        deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/ui-deployment.yaml \
        deploy/helm/goldens/selfhost.yaml deploy/helm/goldens/staging-no-ui.yaml deploy/helm/goldens/prod-no-ui.yaml
git commit -m "chore(ui): the import path keeps its deadline and loses its 100 MiB ceiling (#281)"
git push
gh pr create --title "chore(ui): the import path keeps its deadline and loses its 100 MiB ceiling" --body-file /tmp/pr5.md
```

Body: decided questions 16 and 18, the gate's `sha` and `EXIT=0`, P1–P2 `RED`, "not run" item 3, and "the Traefik half is a k8s merge request after the release (Task 19)". `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground → `EXIT=0`; `gh pr diff <n> --name-only` lists exactly the eight paths above; `gh pr merge --squash`.

---

# Part F — proof, review, release, edge

## Task 17: Flow 23 against the capped server (PR 4's emulator run) and a staging smoke

**When:** after PR 4 is merged and staging runs its image (the `sha-*` tag of PR 4's merge commit on `staging.api.taldro.com`; `curl -sS https://staging.api.taldro.com/api/v1/server | jq -r .version` names it).

- [ ] **Step 1: The server says the new rules, on staging**

With a throwaway staging account's token in `$T` (the e2e seed's user, or one made for this and deleted after), locally:

```bash
python3 - <<'PY'
import io, zipfile
buf = io.BytesIO()
with zipfile.ZipFile(buf, 'w') as z:
    z.writestr('inventory.json', '{"format":"taldro-export","version":1}')
    z.writestr('images/018f4b2c-0000-7000-8000-000000000001.png', b'x')
open('/tmp/with-photo.zip', 'wb').write(buf.getvalue())
PY
curl -sS -H "Authorization: Bearer $T" -H 'Content-Type: application/zip' --data-binary @/tmp/with-photo.zip \
  https://staging.api.taldro.com/api/v1/inventories/import | jq '.error.code, .error.details'
head -c $((12*1024*1024+1)) /dev/zero > /tmp/over.bin
curl -sS -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $T" -H 'Content-Type: application/zip' \
  --data-binary @/tmp/over.bin https://staging.api.taldro.com/api/v1/inventories/import
```

Expected: `"validation_failed"` with `details` naming `images/018f4b2c-….png` and "one at a time" (the first request spends the account's one-a-minute cooldown, so wait 60 s before the second); then `413`. Delete the three temp files.

- [ ] **Step 2: Flow 23, once**

`w0-build main 'bash app/e2e/test-lib.sh && mise run app:e2e -- --flows 23; echo "EXIT=$?"'` → `EXIT=0`, `import: 2 photographs arrived byte for byte` in the log. This is PR 4's one emulator run: the app from PR 3 against the server from PR 4.

## Task 18: One adversary pass on the merged work, before the release

**Who:** the coordinator dispatches one `adversary` agent on `main` after PR 2–5 are merged and Task 17 is green. Import is a data-integrity and a security boundary (Global Constraints). The adversary reads PRs 1–5 and this plan, runs the named MUST-RUN mutations of its choosing again plus one of its own, and must answer, with evidence:

1. **An image uploaded against an id-map entry from another inventory.** Can any request — a crafted `PATCH /inventories/A/items/<an item of B>`, an id map an archive could influence, a resume record edited in `localStorage` or in the app's `import_photos.json` — write a photograph into an inventory other than the one the import made, or into one the caller cannot edit? (Expected: the path's inventory scopes the item, `ensure_live_item` answers 404, the id map's values are fresh rows of the new inventory, the record is read only for its owner.)
2. **Resume after the inventory was deleted, or after the member was removed, demoted to viewer, or locked read-only by a plan limit.** Does every path stop (403 → "you can no longer change", 404 → "gone or no longer a member"), forget the record, and write nothing? Does a resume after a *different* user signs in on the same browser or phone offer anything?
3. **Item limits and plans (#186; `docs/superpowers/plans/2026-09-21-plans-api.md`).** Does an import let an account exceed its plan's item limit? `plan::check_items` still reads `Config::import_item_limit` (default 25 000) — confirm the plans-api plan feeds it the plan's own number, and that an inventory made read-only by its limit refuses the photo `PATCH`es (the loop's `noAccess` stop) rather than accepting them.
4. **A manifest that references images it never uploads** — or references the same entry twice, an entry outside `images/`, or an entry the archive does not hold. Nothing on the server waits for a photograph; confirm no state is left that expects one, that the clients read only named zip entries (never a path), and that the summary counts each case as the table in decided question 11 says.
5. **The cap and the census.** 12 MiB + 1 → 413 before the reader; a deflate bomb in `inventory.json` → refused from the declared size; a second entry of any kind → refused before a byte of it is read; a chunked body with no `Content-Length` counted by the spool.
6. **The edge and the slot.** With Traefik back at 60 s (Task 19), a client trickling a 12 MiB body holds the one import slot for at most the edge's read timeout — confirm on staging after Task 19, or say why not.
7. **What the devices keep.** The web record holds ids and the file's fingerprint only — no token, no name, no count (CLAUDE.md). Android's `import_photos.json` lives in the app's private files: does the app's backup configuration (`android:allowBackup`, `dataExtractionRules`) carry it to another device, and if so, is that harmless (the owner check, the fingerprint check, the server's scoping)?

Findings go to the coordinator; fixes are their own PRs, each with a test that fails without it; the release waits for them.

## Task 19: The release, then the edge back to its default

- [ ] **Step 1: The release**

The release-please PR that carries PR 1–5 (and the adversary's fixes) is merged by the owner's usual process; prod runs it (`curl -sS https://api.taldro.com/api/v1/server | jq -r .version`). Until then the Traefik flag stays: a deployed server that still takes 100 MiB must still be reachable.

- [ ] **Step 2: Check that no other router still needs the slack**

The flag's own comment in `clusters/main-ha/apps/traefik/application.yaml` (k8s repository, commit `52d1bd2`) says other large-upload routes on the cluster "want the same slack". That was written for taldro's sake; check it rather than inherit it. From the Traefik JSON access log (enabled in the same file), list the requests on `websecure` since 2026-09-19 that carried a body and took over 60 s:

```bash
kubectl -n traefik logs deploy/traefik --since=168h \
  | jq -r 'select(.entryPointName=="websecure" and (.RequestMethod=="PUT" or .RequestMethod=="POST" or .RequestMethod=="PATCH") and (.RequestContentSize // 0) > 0 and (.Duration // 0) > 60000000000) | [.RouterName, .RequestMethod, .RequestPath, (.Duration/1e9|floor), .RequestContentSize] | @tsv' \
  | sort | uniq -c | sort -rn | head -50
```

(Or the same filter in the cluster's log store, if pod logs do not reach back that far.) `Duration` includes the backend's time, so this is a superset of slow reads. **If nothing but taldro's import appears**, the flag goes (Step 3). **If another router appears** (Nextcloud's WebDAV `PUT`s are the likely one), the flag stays: rewrite its comment to name that router and its evidence as the reason and take taldro out of it — in the same merge request — and record the numbers in this plan's Task 20 checklist.

- [ ] **Step 3: The merge request**

In the k8s repository (GitLab; its checkout is the one CLAUDE.md *Deploy* names), on a branch `traefik-read-timeout-default`: delete the line `- "--entryPoints.websecure.transport.respondingTimeouts.readTimeout=660s"` and the comment block above it (from "How long a client may take to send its request" to "wants the same slack."), and replace them with one comment line: `# readTimeout stays at Traefik v3's 60s default: taldro's import no longer takes a large body (taldro issue #281).` Commit `fix(traefik): websecure read timeout back to the 60s default`, push, open the merge request (`glab mr create`, or `git push -o merge_request.create -o merge_request.target=main` when `glab` is unavailable), merge it once its pipeline passes, and let ArgoCD sync Traefik.

- [ ] **Step 4: Prove it on staging**

1. The edge is back at 60 s — the before-half of the import plan's ruling 3, in reverse: `curl --limit-rate 50K` a 4 MiB manifest-only zip to `https://staging.api.taldro.com/api/v1/inventories/import`; it must now be cut at the edge after about 60 s (a transport error, no taldro error document). The floor this sets is stated in the PR 5 body: a request of the cap's size needs about 1.7 Mbit/s to arrive inside 60 s; the measured 20 000-item generous manifest (4.2 MiB) needs about 0.6 Mbit/s.
2. A real restore through the web on staging: export an inventory with photographs from `https://staging.ui.taldro.com`, import the file through the import panel, watch the progress line reach the end, and open the imported inventory; its photographs are there. Screenshot the summary line into the Task 20 checklist.

## Task 20: The whole gate, and the PR checklist

- [ ] **Step 1: The whole gate on `main`**

`w0-build main 'mise run check; echo "EXIT=$?"'` → `EXIT=0` — everything CI runs, on the commit that has all five PRs.

- [ ] **Step 2: The checklist** — every line true, with its link:

- [ ] PR 1 merged; its body records M1–M2 `RED`.
- [ ] PR 2 merged; W1–W5 `RED`; the CSP smoke passed.
- [ ] PR 3 merged; A1–A5 `RED`; flow 23 green once, with `import: 2 photographs arrived byte for byte`.
- [ ] PR 4 merged **after** PR 2 and PR 3; C1–C4 `RED`; the web writer's pinned archive imports.
- [ ] PR 5 merged; P1–P2 `RED`; `mise run chart:lint` green with the regenerated goldens.
- [ ] Task 17: staging refuses a photograph in the archive with the "one at a time" sentence and a 12 MiB + 1 body with 413; flow 23 green against it.
- [ ] Task 18: the adversary's answers to all seven questions, and every finding fixed or ruled on.
- [ ] Task 19: the release on prod; the access-log check's result; the k8s merge request merged (or the flag kept with its comment rewritten, and why); the staging proof.
- [ ] `gh pr diff --name-only` of every PR held only its tasks' paths.
- [ ] Issue #281 closed with a comment linking this plan and PRs 1–5 (issues are the index, not the content).

---
