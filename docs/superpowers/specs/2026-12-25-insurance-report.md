# Insurance report

Status: building (branch `insurance-report`), 2026-12-25.

## Why

What a household most needs from a home inventory is proving a loss to an insurer. AAA, the
California Department of Insurance, the NAIC and United Policyholders all ask for the same facts,
and after the 2025 Los Angeles fires the California insurance commissioner asked for them too:
make, model, serial number, purchase date, price, quantity, age, a receipt, and photos (including
one of the serial plate), organised room by room. taldro already stores all of this. It has no
way to hand it over in one piece: the export is a zip for machines, not a document for an
adjuster.

## What

`GET /api/v1/inventories/{inv}/report?format=pdf|csv[&box=<item id>]`. Any member may call it
(`Member<Viewer>`), because a viewer already reads every field it contains.

- **Scope.** Without `box`, the report covers the whole inventory. With `box`, it covers that item
  and everything below it. If the box is trashed, belongs to another inventory or does not exist,
  the answer is a 404 `not_found`, the same answer every item route gives. Trashed items are never
  in a report.
- **Grouping.** A section is a top-level item (a room or place) and everything below it. Inside a
  section, rows go depth first and each row shows its location below the room (`Shelf › Box 3`).
  A top-level item with nothing inside it is a loose thing, not a room, so it goes in a last section
  called **Not in a room**. With `box`, the report has one section: the box, headed by its full
  path.
- **Rows.** Every live item in scope appears exactly once, with one exception. A container (an item
  with something inside it) that has no purchase is only a place: it appears as the location of its
  contents, not as a row. A container with a purchase, such as a cabinet that cost money, is a row.
- **Columns.** Name, number, brand, model, serial, quantity, purchase date, age, unit price and
  currency, value (unit price × quantity), warranty end, receipt, and a photo (a PDF thumbnail, or
  yes/no in the CSV).
- **Brand, model and serial** live in free-form properties (AI drafts write `brand`, `model` and
  `serial`; people write `Brand` or `Serial number`). A key matches after lower-casing it and
  dropping everything that is not a letter or a digit:
  - brand: `brand`, `make`, `manufacturer`, `marke`, `hersteller`
  - model: `model`, `modell`, `modelnumber`, `modelno`, `type`, `typ`
  - serial: `serial`, `serialnumber`, `serialno`, `sn`, `seriennummer`, `seriennr`.
  The first alias in that order wins.
- **Money.** A stored price is a unit price (receipt intake divides a line total by its quantity),
  so value = price × quantity, computed in `i128`. Totals are kept **per currency** for each section
  and for the whole report. They are never summed across currencies, and they are formatted with
  `ai::receipt::minor_digits`. Items with no price are counted as "not valued", so a total never
  passes for complete when it is not.
- **Age** is whole years and months from the purchase date to the report's date.
- **Receipt.** Editors and owners see `yes` or `no`, which is the receipt-document rule
  (receipt design D6). A viewer cannot open a receipt, and the export leaves receipts out for
  viewers, so for a viewer the column reads `not shown`. It never says `no` to someone who simply
  may not see the receipt.
- **Header.** The inventory name, the scope, and the generated-at timestamp (UTC), on every PDF page
  and in the first CSV lines.

### PDF

The PDF is built with `pdf-writer`, the label printers' writer, so no new crate is needed. Labels
draw text as outlines, which leaves nothing for a reader to copy. The report must stay
searchable, so it embeds the same DejaVu Sans as a real font instead: Type0/CIDFontType2,
Identity-H, a ToUnicode CMap, and a Flate-compressed font file (compressed once per process).
A character with no glyph in DejaVu is printed as `?`. A4 portrait, one line per item, with a
32 pt thumbnail. Photos are the stored 256 px JPEG thumbnails, embedded as they are (DCTDecode),
with their size read from the JPEG header. At most 1 500 thumbnails and 10 MiB of them go in one
PDF. Items after that keep their row, and the summary says that their photos were left out.
Rendering runs in `spawn_blocking`.

### CSV

The CSV is UTF-8 with a BOM (so spreadsheets read umlauts correctly), RFC 4180 quoting, and one
header row. Each section's rows are followed by a `Total` row for each currency, and the file ends
with the report total for each currency. Every text cell is quoted. Wherever a cell could begin,
a `=`, `+`, `-`, `@`, tab or carriage return gets a leading `'` (CSV injection). A cell can begin
at the start of a value, and after a `;`, a tab or a line break, the separators that a spreadsheet
in another locale, or one that ignores quotes, splits on. The quoting is written by hand, with no
new crate.

### Weight

Both formats hold one of the export's slots (`export::Slots`, 3 per process) from the start of
the work until the last byte of the body has been sent, because the finished document stays in
memory while a slow client reads it. If all three slots are taken, the answer is a 503
`export_busy`.

A member gets one report per inventory and format every 10 seconds (429 `rate_limited`). The
cooldown is per format, so "PDF, then CSV" works, and it is separate from the export's minute.
It lives in the process, which is enough for the chart's single replica.

The report's size is bounded by four caps, not by the thumbnail cap alone:
- **Items.** At most 20 000 per report (`MAX_ROWS`). A larger scope is cut there, and the PDF and
  the CSV both say so and suggest reporting one box at a time.
- **Text fields.** Each is capped at 256 characters (`FIELD_MAX`) before layout.
- **Location.** A row's location names at most the 3 nearest containers, after a `…`, so a chain
  of boxes thousands deep (an import can make one) costs constant memory per row.
- **Thumbnails.** The cap above. The first thumbnail it refuses stops further reading.

Brand, model and serial are picked from the properties in SQL. No item's full property map is
loaded. The tree walk uses an explicit stack, and building and rendering run in
`spawn_blocking`. On a demo instance the route is blocked, as the export is (demo spec D7).

### Web

The inventory overview gets an **Insurance report** panel with a PDF link and a CSV link. A box's
detail page, when the box holds something, gets the same two links scoped to that box. They are
plain anchors with `target="_blank"`, like the export link, so the proxy authenticates them and the
browser downloads the file. No blob URLs are used. A demo session gets `DemoLock` buttons instead.
The app (KMP) is not changed in this PR.

## Follow-up (not in this PR)

- **Serial-plate photo.** `item_images` holds one photo per item (primary key `item_id`), so
  there is nowhere to mark a second photo as the serial plate. That needs a model change: an
  `item_photos` table with a `role` (`main` / `serial_plate` / `receipt`), migrating the current
  photo to `main`. The report would then print the serial-plate photo next to the serial. Until
  that change exists, the serial number lives in a property, and the AI draft reads it off the
  photo.
- An app share action that downloads the same URL.

## Tests (must-run mutations)

1. Viewer receipt rule: a viewer gets `not shown` and an editor gets `yes`.
2. Trashed items are excluded.
3. `box` scope covers only the subtree, and another inventory's box is a 404.
4. Totals are per currency and use price × quantity.
5. A non-member gets a 404.

There are also CSV content and grouping tests, a PDF test (`pdf-extract` returns the inventory
name, an umlaut item name and the totals), and web link tests.
