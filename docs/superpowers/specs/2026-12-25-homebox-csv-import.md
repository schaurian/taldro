# Import from Homebox and from a spreadsheet (CSV)

2026-12-25. Owner: "Do it improve it with a bunch of subagents." / "Do some research aswell".

## Why

Homebox (the sysadminsmedia fork, ~8.2k stars) has the largest self-hosted home-inventory user
base, and the closest rival leads with "imports from Homebox". A person moving to taldro has a
Homebox CSV export or a spreadsheet; today taldro imports only its own export archive.

## Research: what Homebox exports

Source of truth: `backend/internal/core/services/reporting/` in sysadminsmedia/homebox (main,
read 2026-12-25): `io_row.go` (`ExportCSVRow`), `io_sheet.go`, `import.go`, `csv_formula.go`.

- One CSV file (comma; Homebox's reader also takes TAB, picked from the header line). First line
  is the header. Every row has exactly as many cells as the header.
- Columns, by header name (order is not fixed): `HB.import_ref`, `HB.parent_import_ref`,
  `HB.location`, `HB.labels` (newer: `HB.tags`, same meaning), `HB.asset_id`, `HB.archived`,
  `HB.url`, `HB.name`, `HB.quantity`, `HB.description`, `HB.insured`, `HB.notes`,
  `HB.purchase_price`, `HB.purchase_from`, `HB.purchase_date` (older: `HB.purchase_time`),
  `HB.manufacturer`, `HB.model_number`, `HB.serial_number`, `HB.lifetime_warranty`,
  `HB.warranty_expires`, `HB.warranty_details`, `HB.sold_to`, `HB.sold_price`,
  `HB.sold_date` (older: `HB.sold_time`), `HB.sold_notes`, and `HB.field.<Name>` per custom field
  (a name repeats as several columns when an item has the field more than once).
- `HB.location` is a path, `Home / Garage / Shelf`, split on `/` and trimmed. `HB.labels` is split
  on `;` and trimmed. Dates are `YYYY-MM-DD` (reader also takes `MM/DD/YYYY`, `YYYY/MM/DD`,
  RFC 3339); an unset date is empty. Numbers are plain floats (`12.5`, `0`). Booleans are
  `true`/`false`.
- Text cells that start with `= + - @ TAB CR` are written with a leading `'` (formula injection
  guard) and Homebox strips it on read.
- Attachments and photographs are NOT in the CSV; Homebox has no other export. `HB.url` is a link
  back into the Homebox instance. So photographs are out of scope: they cannot be read from the file.

## Mapping into taldro

taldro has no separate "locations": places are items that contain items. A taldro **tag** is a
scannable NFC/QR identifier, unique within an inventory — not a label. So:

| Homebox | taldro |
|---|---|
| `HB.location` path `A / B / C` | three nested container items `A` ⊃ `B` ⊃ `C`, made once per distinct path; the item goes inside `C`. No location: top level |
| `HB.parent_import_ref` naming another row's `HB.import_ref` | the item goes inside that item (wins over the location) |
| `HB.name` | name |
| `HB.description`, `HB.notes` | description; notes appended after a blank line |
| `HB.quantity` | quantity (must be a whole number; empty = 1) |
| `HB.asset_id` | number (`000-001` is taldro's own shape); empty, `0` or `000-000` = none |
| `HB.labels` / `HB.tags` | property `Labels` = `a; b; c` (labels are not scannable tags) |
| `HB.purchase_price` (≠ 0), currency from the request | purchase price |
| `HB.purchase_date`, `HB.purchase_from` | purchase date, shop |
| `HB.warranty_expires` | purchase `warranty_until`, source `manual` |
| `HB.manufacturer`, `HB.model_number`, `HB.serial_number` | properties `Manufacturer`, `Model number`, `Serial number` |
| `HB.lifetime_warranty`, `HB.warranty_details` | properties `Warranty` = `Lifetime`, `Warranty details` |
| `HB.insured`, `HB.archived` (true) | properties `Insured` = `Yes`, `Archived` = `Yes` (never the trash: the trash is purged) |
| `HB.sold_to`, `HB.sold_price`, `HB.sold_date`, `HB.sold_notes` | properties `Sold to`, `Sold price`, `Sold on`, `Sold notes` |
| `HB.field.<Name>` | property `<Name>`; repeated columns joined with `; ` |
| `HB.url`, `HB.import_ref` | not stored |

A leading `'` before a formula character is stripped, as Homebox does.

## Generic CSV

Comma, semicolon or TAB, picked from the header line (the one of the three that occurs most
outside quotes). UTF-8, an optional BOM is dropped. One target per column, given by the client as
`columns` (comma-separated, in column order) or guessed from the header:

`name` (required, exactly one), `location` (path split on `>`, e.g. `Garage > Shelf 2 > Box A`),
`description`, `quantity`, `number`, `tags` (scannable tags, split on `;`, unique in the file),
`price`, `currency`, `purchased_on`, `shop`, `warranty_until`, `property` (the header is the key),
`ignore`. Every single-valued target at most once.

Guesses (case-insensitive header): name/item/title → `name`; location/place/room/where/path →
`location`; description/notes → `description`; quantity/qty/count → `quantity`; number/asset id →
`number`; price/purchase price/cost → `price`; currency → `currency`; purchase date/purchased/
bought/date → `purchased_on`; shop/store/vendor/seller/purchased from → `shop`; warranty/warranty
until/warranty expires → `warranty_until`; empty header → `ignore`; anything else → `property`.
A header called `tags` or `labels` is guessed `property`: spreadsheets mean labels by it.

Values: prices `12.50`, `12,50`, `1.234,56`, `€ 12.50` (at most two decimals; minor units);
dates `YYYY-MM-DD`, `YYYY/MM/DD`, `DD.MM.YYYY`, RFC 3339, or `a/b/YYYY` only when one of a, b is
over 12 (otherwise ambiguous, a row error naming the fix).

## API

`POST /api/v1/inventories/import/csv`, body `text/csv` (also `text/plain`,
`text/tab-separated-values`, `application/vnd.ms-excel`, `application/octet-stream`), query:

- `format`: `homebox` | `generic` | absent = homebox when the header has `HB.name`, else generic.
- `dry_run` (default false): validate and answer the report, write nothing, take no cooldown.
- `name`: the new inventory's name (default `Homebox` / `Spreadsheet import`).
- `currency`: three capital letters, for rows with a price and no currency column.
- `columns`: generic only, see above.
- `skip_invalid` (default false): import the valid rows and skip the rest.

Like the archive import it always makes a NEW inventory owned by the caller (any signed-in user;
a read-only token is a 403; a demo refuses it), numbering `auto`, counter 0 (the counter walks past
every imported number). Everything is one transaction through `import::replay` — the same
validators (`validate.rs`: control and invisible characters, lengths), tag/number claims, trash
invariant (nothing is trashed) and `next_number` handling as the archive import.

Response `CsvImportReport` (200 for a dry run, 201 for an import): `dry_run`, `format`,
`columns` (each header with its target), `rows`, `items` (rows that will be / were imported),
`containers` (places made from location paths), `skipped`, `errors_total`, `errors` (first 200:
`row` = line number in the file, header = 1; `column`; `message`), `preview` (first 50 rows:
name, location path, quantity, number), `inventory` (after an import).

## Limits and errors

- Body at most 8 MiB (`MAX_CSV_BYTES`): 413. Not UTF-8, empty, header only, no `HB.name` for
  homebox, no `name` column, bad `columns`: 422 naming `file`, `format` or `columns`.
- Rows plus containers over `TALDRO_IMPORT_ITEM_LIMIT`: 403 `plan_item_limit`, before any write.
- A non-dry-run with row errors and `skip_invalid=false`: 422, details name `row N: <column>`;
  nothing is written.
- Per-row errors: wrong cell count, a value that fails taldro's validation, a non-whole quantity,
  a bad price/date/currency, a price without currency, a number or tag used twice in the file, an
  `HB.parent_import_ref` loop. A skipped row's children fall back to their own location.
- One import (CSV or archive) per user per minute (shared cooldown), one at a time per process;
  the long import deadline (600 s API, 620 s UI proxy) applies to this path too.

## Web

The existing Import panel gains a "From Homebox or a spreadsheet" section: pick a `.csv`, name
the inventory, currency, Preview (dry run) → counts, column targets (editable for a generic CSV),
row errors, a sample; "Skip rows with errors" when there are any; Import → opens the new
inventory. The app (KMP) is out of scope this round.
