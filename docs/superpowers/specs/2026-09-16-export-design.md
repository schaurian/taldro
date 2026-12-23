# Export an inventory as a file

Design, 2026-09-16. Roadmap issue #141. Bounded: one endpoint, one button per client.

## Goal
Any member can download a complete, self-describing copy of an inventory — items, hierarchy, numbers, tags, trash and
photos — as one zip file, so the data is never locked in.

## Non-goals
Import (own issue if ever wanted); scheduled exports; partial exports; formats other than the zip.

## API
`GET /api/v1/inventories/{inv}/export` — any member (viewers already read everything); read-only tokens allowed.
The one exception is the stored receipts (#575): only editors' and owners' exports carry them.
Streams `application/zip`, `Content-Disposition: attachment; filename="<slug of inventory name>-<YYYY-MM-DD>.zip"`.
No size limit; the zip is streamed entry by entry from row streams, never buffered whole (photos live in
`item_images.bytes`, so they are read row by row).

Zip layout:
```
inventory.json
images/<item id>.<jpg|png|webp>      one per item that has a photo; extension from the stored content type
```
`inventory.json`, version 1:
```json
{ "format": "taldro-export", "version": 1, "exported_at": "…", "exported_by": "<display name>",
  "inventory": { "id", "name", "numbering", "next_number", "reuse_numbers", "created_at" },
  "members": [ { "display_name", "role" } ],
  "items": [ { "id", "parent_id", "name", "description", "quantity", "number", "tags": ["…"],
               "created_at", "updated_at", "deleted_at", "image": "images/<id>.jpg" } ] }
```
Trashed items are included with `deleted_at` set. Retired numbers (numbers whose item was purged) are included as
`"retired_numbers": ["000-012", …]` so the numbering state is complete. Emails of members are not exported.

Cooldown: one export per member per inventory per 60 s → `429 rate_limited` with `details.retry_after_seconds`.
Per member, not per inventory (2026-12-23): keyed on the inventory alone, a viewer or a read-only token exporting
once a minute kept the owner out with 429 for as long as it kept going.

Bounds (adversarial review, 2026-09-25): at most 3 exports stream at once per process — the fourth is
`503 unavailable` with `details.reason: export_busy` and `Retry-After`, and spends no cooldown; a write the client
does not drain for 60 s ends the export. An export that fails after its head has gone out ends its body with an
error (the connection is cut), never a clean end, so no client saves a truncated zip as a finished file.

`inventory.json` is read from one REPEATABLE READ snapshot (2026-12-23): a box trashed and restored while the pages
were being read used to produce a live item inside a trashed box, which the trash cannot hold. An archive that still
says so (an older export, or a hand edit) imports that item into the trash with its box, in the box's deletion group.
The photos and receipts after the document are read row by row outside the snapshot, so a photo can be missing for an
item deleted meanwhile. An archive whose child names a parent the archive does not carry (an older export, or a hand
edit) imports that item at the top level and counts it in the summary's `detached`; a loop is still refused.

`inventory.default_warranty_months` (0–120) is exported from 2026-12-23 on, inside version 2 as an optional field:
an archive without it imports with the default, 24.

## Clients
- Web: Settings → *Export inventory* → the browser downloads the file (a plain link, no JS blob).
- Android: Settings → *Export inventory* → system file picker (`ACTION_CREATE_DOCUMENT`) with the suggested filename,
  streamed to the chosen location; progress in a snackbar; errors as usual.
Same label and helper text on both: *"Everything in this inventory as one zip file: items, photos, numbers, trash."*

## Testing
- API: a seeded inventory (nested boxes, a trashed item, an item with a photo, a retired number) round-trips: every
  item id and image byte-for-byte in the archive; `inventory.json` validates against a JSON schema kept in
  `api/tests/fixtures/export.schema.json`; a viewer can export; an outsider gets 404; the cooldown returns 429.
  Mutation: drop the trashed-item branch → the round-trip test fails on the missing `deleted_at` item.
- Web: the link points at the right URL and carries the session; Android: e2e flow `18-export` saves a file and
  the harness unzips it and checks `inventory.json`.
- Fuzz: the route is a GET; no holdout needed.

## Deviations, as built
- `inventory.json` items also carry `properties`. The field list above omits it, but `items.properties` is user data
  the API stores, validates and renders on every item screen; an export without it is not the complete copy the goal
  asks for. It is in `api/tests/fixtures/export.schema.json` and in the round-trip test.
- Android shows a persistent status line (`settings.exportStatus`), not a snackbar. The app has no `SnackbarHost` and
  no dialogs (app spec 3.3); a message that removes itself cannot be read by someone who looked away, nor asserted by
  a Maestro flow without a race.

## Rollout
One API PR, one PR per client. No configuration.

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
