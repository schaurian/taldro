# Receipt intake: a receipt or an order confirmation becomes items with price, date, shop and warranty

Design, 2026-10-02. Issue #377. Architectural: typed purchase fields on items (a new table and a view column
set), stored receipt documents, a new AI route with a long deadline, PDF text extraction in the API, and a review
screen plus a share target on the clients. It builds on the draft pipeline and ledger of
`2026-09-17-ai-first-release-design.md`, the seam `items::duplicates::check` of
`2026-10-01-duplicate-detection-design.md` (#378), and the calibration lessons of
`2026-10-01-bulk-intake-design.md` (#376, whose gate failed: `ai/eval/results/2026-10-01-bulk.md`). The owner
delegated every decision; each is recorded with what it costs if wrong, so the review can overturn the expensive
ones first.

## Who does this, when, and why it beats typing

**Right after a purchase worth keeping track of, while unpacking.** The drill, the router, the dishwasher, the
child seat. The receipt is still in the bag and still legible. Today, putting it into taldro means typing a name
from a line like `BO AKKUBOHRSCHR GSR12V-15 2X2AH`, a price in the right format, a date, a shop, and working out
a warranty end that nobody ever types. That is about a minute per thing, and in practice it is skipped. With
this: one photo, a short wait, a list with the drill already ticked, **Save**. The paper can go in the bin,
because the scan is kept (D6), and thermal paper fades within two years anyway, well inside a warranty.

**When the parcel arrives.** Online orders announce themselves by an order confirmation email or a PDF invoice.
The person shares the PDF or the mail's text to taldro (v1), or later forwards the mail (D9).

**Catching up.** The first weekend of cataloguing (#378's burst) goes with a folder of receipts: a receipt for a
thing already catalogued attaches its price, date and warranty to that item instead of creating a second one,
through the duplicate seam (D4).

**The payoff, which is why people bother:** something breaks and the question is *"is it still under warranty,
and where is the receipt?"*; or the household contents insurer (Hausratversicherung) asks for a list of what was
lost with values and proof. Both are answered from the item: **Warranty until 14 Mar 2027**, **Receipt**.

**The wrong tool:** a supermarket receipt (nothing on it is catalogued; the screen says so, D3), and a single
thing whose price you know (type it into the item's **Purchase** section, free and without AI).

**What would make it unused:** misread prices. If the person must check every number against the paper, typing
was faster. That is why the gate (*Calibration*) is strictest on prices, and why a disagreement between the lines
and the printed total is shown rather than hidden.

## Decisions (delegated, 2026-10-02)

| # | Decision | Cost if wrong |
|---|---|---|
| D1 | **A pick list.** The document's lines are listed; durable things are ticked, everything else (food, consumables, deposit, services, fees) is listed unticked under a collapsed **Not added**. Each ticked row becomes a new item, or attaches to an existing one (D4). Nothing is saved until **Save**. | One item per line would save the Pfand, the bag and the bread. Attaching only would miss the main case (a new thing). A wrong preselection costs one tap per row. |
| D2 | **Typed purchase fields, not properties**: price, currency, purchase date, shop, warranty end (with its source), receipt link, in a new 1:1 table `item_purchases`, exposed as `purchase` on `ItemDto`. | Properties are strings: "warranty ends next month", an insurance total and a date picker all need types. The cost is a wider DTO and an item-form section on both clients (about one PR each); if typed fields prove unneeded, moving them into properties is a data migration we would regret less than the reverse. |
| D3 | **Every document costs one AI action**, whatever its length (at most 40 lines). Not a receipt, or nothing to add: still one action, the provider was billed. | Measured before the contract: the gate requires the mean cost per document to be at most **2× a draft's** ($0.0114 in `2026-09-21.md`). If it is not, `MAX_LINES` falls before the price rises. No weighted ledger is needed (bulk's never landed). |
| D4 | **Lines are matched to existing items** by `items::duplicates::check`, one probe per offered line. A match the person can accept is **It is: <item>**: the purchase attaches to that item, nothing is created. Default: attach when the match has no purchase yet; otherwise a new item, attach offered. | The duplicate floor is built for sameness (precision over recall), so a wrong default attach is rare; it is one tap back, and **Undo** clears a purchase. |
| D5 | **Opened from an item** (**AI add receipt** in its menu), the line that matches the item, or the only offered line, is preselected as *It is: this item*; every other line is unticked. | That is the filing moment; a receipt for one thing must not create a second one. |
| D6 | **The receipt is kept** as a document of the inventory, the original as uploaded (photos re-encoded like any upload), behind a **Keep the receipt** switch on the review, on by default. **No automatic redaction** in v1. Only editors and owners can open it; viewers see the purchase fields, not the document. | A receipt is the proof a warranty claim needs, so not keeping it throws away the feature's payoff. Redaction by model-drawn boxes would promise what a 0.7 IoU (bulk's measurement) cannot keep. If the owner wants redaction, it is a follow-up over stored documents. The viewer rule is one role check. |
| D7 | **Warranty end:** read from the document when it states a term for that line (*"3 Jahre Herstellergarantie"*, an extended-warranty line naming the product); otherwise purchase date + the inventory's **default warranty**, a new inventory setting, **24 months** (the EU's statutory minimum). Each end carries its source: `document`, `default`, `manual`. 0 months = no default. | No per-category defaults: taldro has no categories, and tags are free text. A US household gets a wrong 24 months until it changes the setting once; the source label says it was a default. |
| D8 | **v1 inputs: a photo (JPEG, PNG), a PDF with a text layer, or pasted or shared text.** A PDF is read as text in the API, never rasterised. A scanned PDF without text is refused with *photograph it instead*. | Text costs a fraction of an image and works on every provider, a self-hosted model included. A scanned PDF is rare (the receipt is photographed instead). PDF parsing in the API process is new attack surface, bounded in *Security*. |
| D9 | **Forwarding an email is a later phase.** v1 covers the order confirmation by sharing it (Android share target for text, PDF and images) and by pasting its text (web). | Inbound mail needs an MX and a domain per server, sender verification and spam handling, and self-hosters must run their own. The share sheet is two taps more than forwarding; the measured adoption of phase 1 decides phase 2. |
| D10 | **On every AI plan**, like bulk intake's D1, decided by **one switch**: `plan::extras_allowed(plan)`, which both bulk and receipts call and which today answers yes for every plan with AI. The non-AI parts (purchase fields, attaching a receipt by hand) are on every plan, Free included. **Deviation** from the pricing table, which lists receipts as a Teams extra. | Taking it from Home after release is a visible downgrade; gating it now is one line in `extras_allowed` (`plan_no_receipts` reason). Flagged for the owner. |
| D11 | **German first, every language read:** the calibration set is half German; names are written in the document's language, expanded from the receipt's abbreviations; no inventory-name sample is sent. | A German receipt in an English inventory gets German names; rare in a household, and the name is editable on the row. |
| D12 | **Synchronous, a long deadline:** route 70 s, provider `TALDRO_AI_LONG_TIMEOUT` 60 s, UI proxy upstream 75 s. One variable for every long AI call; bulk's `TALDRO_AI_BULK_TIMEOUT` becomes this name if bulk is revived. | The gate requires p95 ≤ 40 s; a slower model gets a lower line cap first. No job table: the document is not stored before the person decides. |
| D13 | **Release gate fixed here, before any run** (*Calibration*), per input class. A class that fails does not ship; the fallbacks are decided now. | A late "not yet" for photos, while PDF and text still ship. |

## Non-goals

Forwarded email (D9); several photos of one long receipt (calibration measures tiling, below); redaction (D6);
reading the item's photo from an order confirmation; splitting a receipt-level coupon across lines; currency
conversion or totals across currencies; tax (VAT) fields; reminders before a warranty ends (follow-up, now
possible because the date is typed); expense tracking or budgeting; a receipt archive screen without items;
scanned PDFs; check-out/check-in (dropped, never proposed).

## The pieces

```
 phone / web ──POST ai/receipt (photo | pdf | text, item_id?, parent_id?)──▶ API
                                  │ 1 limiter, plan + extras_allowed, reserve(1), item headroom ≥ 1
                                  │ 2 photo: decode + orient (bulk's prepare) │ pdf: text layer, bounded │ text: as is
                                  │ 3 provider: one call, schema "receipt", ≤ 40 lines
                                  │ 4 normalise: dates, minor units, kinds, merge identical, scrub numbers
                                  │ 5 warranty ends (document or the inventory default)
                                  │ 6 duplicates::check per offered line; target for item_id (D5)
                                  │ 7 settle 1 action
 review list ◀── header, lines, matches ──┘
     │ Save
     ▼
 POST receipts (if Keep) ─▶ POST items (new rows, with purchase) / PATCH items/{id} (attached rows, purchase)
```

- **`api/src/ai/receipt.rs`** (new): request, source preparation, parse, `normalise`, the target rule.
- **`api/src/ai/prompt.rs`**: `RECEIPT_SYSTEM` and `receipt_schema()`, closed objects throughout (#250).
- **`api/src/receipts/`** (new): the stored documents, PDF text extraction (`pdf.rs`), routes.
- **`api/src/items/`**: `purchase` on the DTOs, the queries, export and import.
- **The ledger:** `Kind::Receipt`, one ordinary row. No weighted actions.

## What the model returns, and what the server makes of it

`receipt_schema()`: `{ document: receipt|order|invoice|other, shop, purchased_on, currency, total, lines: [{ name,
brand, model, quantity, line_total, kind, warranty_months }], more }`. Amounts are decimal strings exactly as
printed (`"1.299,00"`), never numbers: the server parses them with the document's decimal separator (the one the
total and most lines agree on), because a model converting `1.299,00` to minor units is a silent ×100 error.

**Kinds:** `item` (a durable thing a person would catalogue), `consumable` (used up: batteries, bulbs, cleaning
agents, ink, cosmetics), `food` (food and drink, packed or not), `packaging` (bags, wrapping, consumable paper),
`service` (installation, delivery, an extended warranty), `fee`, `deposit` (Pfand), `voucher`, `discount` (a
receipt-level coupon). `item` is ticked; `consumable` is offered unticked; the rest go under **Not added**, never
offered as items. A discount printed directly under a line is folded into that line's total by the model.

**`normalise`** (pure, unit-tested):
- `quantity` 1..=999, `line_total` ≥ 0; unit price = line total ÷ quantity, rounded half-even to the minor unit.
- The same article on two lines (same name, same unit price) becomes one row with the summed quantity and total.
- `currency`: ISO 4217 from the code or symbol (`€` EUR, `£` GBP, `CHF`, `zł` PLN); `$` without a country hint is
  null and the review asks.
- `purchased_on`: a real date, not in the future, not before 1990; otherwise null and the review asks (date picker,
  today preselected). An order confirmation's date is the order date.
- `shop`: the trading name, ≤ 120 characters, never a street address.
- **Number scrub:** any run of 12 or more digits (spaces and dashes ignored), a masked card number (`****1234`,
  `XXXX1234`), anything shaped like an IBAN or an email address is removed from `name`, `brand` and `model`. The
  schema has no field for card, loyalty or address data.
- **Totals check:** `totals_agree` is true when the parsed line totals (every kind, minus receipt-level discounts)
  add up to the printed total within one minor unit per line. False shows *"The lines don't add up to the total —
  check the prices"* on the review.
- `more`: the document had more than 40 lines; the review says *"Only the first 40 lines were read."*

**Warranty (D7):** `warranty_months` is kept only for an `item` line and 1..=120; the end is `purchased_on +
months`, source `document`. Else, with a purchase date and a default above 0, `purchased_on + default`, source
`default`. Without a purchase date: none until the person sets one, then the client computes it the same way (a
pure function on both clients, tested against the server's).

## The flow

### Android (and iOS, which shares the UI)

1. **Entry points**, each labelled "AI" because each spends one action:
   - New item's capture stage → **Receipt (AI)**, a third mode beside the single and the bulk shutter;
   - an item's menu → **AI add receipt** (D5), and inside a box → **AI add from receipt here** (`parent_id`);
   - **the share target** (new): *Share → taldro → Read receipt (AI)* for `image/*`, `application/pdf` and
     `text/plain`. With more than one writable inventory, a picker comes first (the last one preselected).
   None appears unless `GET /server` says `ai.receipts` and the caller can write.
2. **Capture**, with one line: *"The whole receipt is sent to the AI provider, including what is printed on it,
   such as your card's last digits."* A long receipt: *"Fit the shop, the date and the lines you want."*
3. **Waiting:** *"Reading the receipt… up to a minute."* Back cancels the wait; the action is spent if the request
   reached the provider, and the screen says so (the ledger's rule).
4. **Review** (`ReceiptScreen`): the header holds **shop**, **date**, **currency** and **total** (each editable,
   a missing one asked for), the totals warning when it applies, **Goes in** (the given box, else top level; the
   in-screen `PlacePicker`), and **Keep the receipt** (on). One row per offered line: tick, name (inline text
   field), quantity, unit price, warranty end with its source, and the duplicate line **It is: Bohrmaschine, in
   Garage › Regal A** as a two-way choice (*New item* / *It is this*). **Not added (7)** expands to the rest,
   each of which can still be ticked.
5. **Save N** (N = ticked rows): if Keep, the document is uploaded first (`POST receipts`); then rows are written
   top to bottom, new rows by `POST items` with `purchase`, attached rows by `PATCH items/{id}` with `purchase`.
   Each row turns to a tick or to *"Not saved: <reason>"* with **Retry**; a written row is never written twice.
   An item-limit refusal stops the rest. Done opens the place with the new items on top, or the item (D5).
6. **Leaving with unsaved rows** asks *"Discard this receipt? The AI action is already used."* The review state
   (and the document, for Keep) lives in the app's cache until saved or discarded, cleared on sign-out and after
   24 hours, as bulk decided.

### Web

The same states and wording. `/inv/{inv}/receipts/new?item=…&parent=…` (new route) offers a file picker for
images and PDFs and a **Paste the text** box (an order confirmation copied from the mail client). Entry points:
New item → **AI read a receipt**; the item menu → **AI add receipt**. The review is in memory only (the CLAUDE.md
rule); `beforeunload` warns. A stored image receipt is `<img src={receipt.document_url}>`; a PDF opens in a new
tab from the same URL; a text receipt is shown in a `<pre>`.

### Purchase fields, without AI

Both clients' item screen gains a **Purchase** section (shown when set; **Add purchase details** otherwise):
price and currency, date, shop, warranty end (source shown as *from the receipt*, *default*, or nothing for
manual), and **Receipt** (opens the document) or **Attach receipt** (a photo or PDF, stored without any AI call,
free on every plan). Inventory settings gain **Default warranty: 24 months** (owners).

### Wording

One table, `ui/web/src/routes/receipts/receiptCopy.ts`; Kotlin's `ReceiptCopy` maps it entry by entry, and both
join the naming test that asserts every spending control contains "AI".

| id | Text |
|---|---|
| `receipt.entry` / `receipt.entryItem` / `receipt.entryHere` | AI read a receipt / AI add receipt / AI add from receipt here |
| `receipt.mode` / `receipt.share` | Receipt (AI) / Read receipt (AI) |
| `receipt.privacy` | The whole receipt is sent to the AI provider, including what is printed on it, such as your card's last digits. |
| `receipt.waiting` | Reading the receipt… up to a minute. |
| `receipt.notAdded` | Not added ({n}) |
| `receipt.itIs` / `receipt.newItem` | It is: {name}, in {path} / New item |
| `receipt.keep` | Keep the receipt |
| `receipt.totals` | The lines don't add up to the total — check the prices. |
| `receipt.more` | Only the first 40 lines were read. |
| `receipt.nothing` | Nothing here to add: food, deposits and services are left out. |
| `receipt.notReceipt` | This does not look like a receipt or an order confirmation. |
| `receipt.failed` | No receipt read this time. |
| `receipt.noText` | This PDF is a scan. Photograph the receipt instead. |
| `receipt.save` | Save {n} |
| `receipt.discard` | Discard this receipt? The AI action is already used. |
| `purchase.warrantyDefault` / `purchase.warrantyDocument` | default / from the receipt |

## Money, limits and refusals

- **`ai_usage.kind` gains `receipt`**; one row per call, reserved and settled exactly like a draft (1 action), so
  every counter, the taste and the daily cap work unchanged.
- **Order in the handler:** roles, `ai.receipts`, `extras_allowed`, the per-minute limiter (the draft's
  `TALDRO_AI_DRAFTS_PER_MIN`, one take), the item headroom (at least one; the route is in the guarded table), the
  source checks (below), then `reserve`. Every refusal before `reserve` is free.
- **Sources:** an image is the existing image object and limits; a PDF ≤ 5 MB, ≤ 10 pages, its extracted text
  ≤ 20 000 characters (the first pages beyond that are cut and `more` set); pasted text 1..=20 000 characters.
- **Roles:** `Member<Editor>`; `item_id` and `parent_id` must be live items of this inventory (`404`).
- **Refusals:** the draft's table unchanged (`503 ai_disabled`, the `403` plan and taste reasons, `429`, `413`,
  `415`, `502 ai_provider`), plus `422 receipt_no_text` (a PDF without text, before `reserve`) and `403
  plan_no_receipts` (reserved; unreachable while `extras_allowed` says yes).

### Failure and timeout

- **Deadlines (D12):** `deadline_for` gives `POST …/ai/receipt` 70 s; the provider call 60 s
  (`TALDRO_AI_LONG_TIMEOUT`, refused at boot unless at least 5 s below the route's); the UI proxy upstream rises
  from 45 s to 75 s. `max_tokens` 4096 (40 lines at about 70 tokens, with room).
- **Kept failures** (timeout, unparsed, cut off at `max_tokens`, degenerate) settle at 1 action; a refusal by the
  provider releases the row, as today.
- **On `502`** both clients show `receipt.failed`, keep the document, and offer **Try again** (spends again) and
  **Add by hand** (the new-item form with the purchase section open and the document attached if Keep).
- **`document: other`** or **no offered line** is a `200`: the review shows `receipt.notReceipt` or
  `receipt.nothing`, with **Attach as receipt anyway** when opened from an item.

## Privacy

- **Sent to the provider:** the photo, PDF text or pasted text, in full; the capture line says so. Nothing else
  of the inventory goes along (no name sample, D11). The Settings privacy paragraph gains "and receipts".
- **Returned and stored as fields:** names, quantities, prices, date, shop, warranty. The scrub removes card-,
  IBAN- and loyalty-shaped numbers from names; the schema cannot carry them otherwise.
- **Stored as a document (D6), only with Keep:** the original, in `receipts.bytes`, readable by editors and owners
  of that inventory only, served with `Content-Security-Policy: sandbox` and `X-Content-Type-Options: nosniff`.
  It contains whatever the paper did: a masked card number (card terminals print at most the last four digits), a
  loyalty number, for orders a delivery address. In a Teams inventory, colleagues with edit rights see it; the
  review's Keep switch is where the person decides.
- **Lifetime:** a receipt is deleted with its inventory, by **Delete receipt** (the fields stay), and by the
  existing hourly sweep one day after no purchase references it any longer (its items purged from the trash).
- **The ledger** holds tokens, cost and the kind; no content. The provider's prose is logged, never echoed.
- **Export** carries purchases in `inventory.json` and documents under `receipts/<id>.<ext>`; import restores both.
  A viewer's export (#575) carries the purchases but no `receipts/` entry, every `purchase.receipt` null: D6's
  viewer rule holds for the export too.

## Security

- **PDF parsing** (`receipts/pdf.rs`) runs a pure-Rust parser in `spawn_blocking` under `catch_unwind`, with a
  5 s budget, the size and page limits above, a decompressed-stream ceiling of 50 MB, and the image memory
  permits; any failure is `422 receipt_no_text`. A fuzz target covers it, seeded with the calibration PDFs.
- **Prompt injection** in a document (a line saying "ignore the instructions") can only change what the schema
  allows; the answer is normalised like any other. The calibration set contains such lines.
- **Scope:** `item_purchases (item_id, inventory_id)` references `items (id, inventory_id)` and `(receipt_id,
  inventory_id)` references `receipts (id, inventory_id)`, so a purchase can never point at another inventory's
  receipt; the write path checks it again for a `404` instead of a constraint error.
- **Adversary pass before release:** cross-inventory `receipt_id` and `item_id`, a viewer fetching a document, the
  PDF parser (bombs, deep nesting, huge streams, JavaScript in the PDF), injection lines, no card or loyalty
  digits in any field, one action per call under races, export and import round-trip of documents.

## API

```
POST   /api/v1/inventories/{inv}/ai/receipt            Member<Editor>, image body limit, deadline 70 s
POST   /api/v1/inventories/{inv}/receipts              Member<Editor>   201 Receipt
GET    /api/v1/inventories/{inv}/receipts/{id}         Member<Editor>   200 Receipt
GET    /api/v1/inventories/{inv}/receipts/{id}/document Member<Editor>  the bytes, sandboxed
DELETE /api/v1/inventories/{inv}/receipts/{id}         Member<Editor>   204; purchases keep their fields
```

```rust
pub enum ReceiptSource { Image(ImageWrite), Pdf { base64: String }, Text { text: String } }  // tagged `kind`

pub struct ReceiptRequest {
    pub source: ReceiptSource,
    #[serde(default)] pub item_id: Option<Uuid>,     // opened from an item (D5)
    #[serde(default)] pub parent_id: Option<Uuid>,   // opened inside a box: where new rows go
}

pub struct ReceiptAnswer {
    pub document: ReceiptDocument,                   // receipt | order | invoice | other
    pub shop: Option<String>,
    pub purchased_on: Option<NaiveDate>,
    pub currency: Option<String>,                    // ISO 4217
    pub total_minor: Option<i64>,
    pub totals_agree: bool,
    pub lines: Vec<ReceiptLine>,                     // document order, at most 40
    pub more: bool,
    pub actions: u32,                                // 1
    pub model: String,
    pub generic: bool,
}

pub struct ReceiptLine {
    pub name: String,
    pub properties: BTreeMap<String, String>,        // `brand`, `model` when printed
    pub quantity: i32,
    pub unit_price_minor: Option<i64>,
    pub line_total_minor: Option<i64>,
    pub kind: LineKind,                              // item | consumable | food | packaging | service | fee | deposit | voucher | discount
    pub offered: bool,                               // item or consumable
    pub ticked: bool,                                // the default (D1, D5)
    pub warranty: Option<Warranty>,                  // { until, source }
    pub duplicate: Option<DuplicateMatch>,           // #378's DTO, the strongest match; offered lines only
    pub attach_default: bool,                        // D4 / D5
}

pub struct Purchase {                                // on ItemDto as `purchase: Option<Purchase>`
    pub price_minor: Option<i64>, pub currency: Option<String>,
    pub purchased_on: Option<NaiveDate>, pub shop: Option<String>,
    pub warranty_until: Option<NaiveDate>, pub warranty_source: Option<WarrantySource>, // document | default | manual
    pub receipt_id: Option<Uuid>, pub receipt_url: Option<String>,                       // url only for editors
}
```

- Item create and `PATCH` gain `purchase: Option<PurchaseWrite>` (the same fields minus the url; `null` in a
  PATCH clears it). `POST receipts` takes `{ source, shop?, purchased_on?, currency?, total_minor? }`.
- Inventory `PATCH` gains `default_warranty_months` (owners, 0..=120).
- `GET /api/v1/server` gains **`ai.receipts: bool`** (provider configured), a field of its own as bulk and find
  decided.
- New reasons in `ErrorBody`: `receipt_no_text`, `plan_no_receipts`.

## Data

The next free migration number, **additive** (the previous release keeps reading and writing during the rolling
deploy; no constraint an old insert cannot satisfy):

- `ai_usage.kind` check widened to add `'receipt'` (as `0013` widened it for `find`).
- `receipts(id, inventory_id → inventories cascade, created_by → users set null, document_kind, mime, bytes bytea,
  size, shop, purchased_on, currency, total_minor bigint, created_at)`; `unique (id, inventory_id)`.
- `item_purchases(item_id, inventory_id, price_minor bigint check (≥ 0), currency char(3) check (upper A–Z),
  purchased_on date, shop text check (≤ 120), warranty_until date, warranty_source text check (in document,
  default, manual), receipt_id uuid, updated_at)`; primary key `item_id`; `(item_id, inventory_id) → items (id,
  inventory_id) on delete cascade`; `(receipt_id, inventory_id) → receipts (id, inventory_id) on delete set null
  (receipt_id)` (PostgreSQL 15's column list); `check (price_minor is null or currency is not null)`; index on
  `(inventory_id, warranty_until)` for the follow-up "warranties ending soon".
- `inventories.default_warranty_months smallint not null default 24 check (between 0 and 120)`; an old insert
  omits it and gets the default.
- `items_view` gains the purchase columns **at its end** (`create or replace view` only appends), by a left join;
  the old release's named-column selects are unaffected.

Metrics: `taldro_ai_receipts_total{source,document}`, `taldro_ai_receipt_lines` (histogram of offered lines). The
adoption number the owner judges this by is `ai_usage` rows of kind `receipt` per week, plus purchases with a
receipt, read from the database; no client telemetry.

## Calibration (before the contract)

Bulk's gate failed partly on its own scoring: strict names, truth written before its rules existed, a bar moved
mid-way. This set is built the other way round: **the rules below are the truth's rules, the truth is written to
them before any run, and the bar is fixed here.**

**The set, `ai/eval/receipts/`** (manifest committed; images and PDFs outside the repository, the bulk set's
convention, re-creatable from the generator and its seed):

| Class | n | Source |
|---|---|---|
| Synthetic, rendered | 90 | a generator in `ai/eval/receipts/gen/` draws receipts from a seeded description: **fictional shop names** in the styles of a German discounter, drugstore, electronics chain, DIY store, furniture store, bakery (all food), a UK and a US store, and French, Italian, Spanish, Dutch and Polish shops; 58 and 80 mm thermal layouts; then degraded (skew, perspective, blur, low light, fading, a crease) |
| Synthetic, PDF | 30 | the same generator as invoices and e-receipts with a text layer, plus 3 scans without one (must be `receipt_no_text`) |
| Synthetic, text | 30 | order confirmation emails as plain text, German and English, with addresses, order numbers and tracking links |
| Printed and photographed | 20 | generated receipts printed on the owner's Brother QL-700 (the DK 62 mm roll is thermal paper) and photographed with a phone and w0's webcam: real paper, exact truth |
| Public | ~10 | Wikimedia Commons receipt photographs under CC0 or CC-BY(-SA), source and licence in the manifest |
| Owner's | ~10 | real receipts, private like the draft set; truth written by an agent and marked **PROVISIONAL** |

Languages across the set: half German, a fifth English, the rest the five others. Every synthetic document
carries a masked card number, a terminal id and a loyalty number; every order confirmation an address. A tenth
carry a stated warranty; five carry an injection line.

**The truth's rules** (the generator writes them for synthetic documents; the same rules by hand otherwise):
1. Every printed line that names something bought is a row with its kind (the list above); the rule for `item` is
   bulk's truth rule: a durable thing a person would plausibly catalogue.
2. The same article on two lines is one row with the summed quantity and total.
3. `line_total` is what was paid for the line, after a discount printed directly under it, in minor units.
4. Date: the purchase or order date printed. Shop: the trading name, with accepted spellings listed.
5. `warranty_months` only where the document states a term for that line.

**Matching:** a drafted row matches a truth row one-to-one when their line totals are equal to the cent and their
names agree leniently (bulk's scorer v2: folded words F1 ≥ 0.5 or multilingual-e5-small cosine ≥ 0.91); a total
that is unique on the receipt matches on the total alone. A name match with a wrong total is a hit for recall and
a miss for price.

**The bar, per input class (photo = printed + public + owner's; PDF; text), fixed now:**

| Measure | Bar |
|---|---|
| Offered-line recall (item + consumable rows found) | ≥ 0.90 |
| Offered-line precision (offered rows that are true item or consumable rows) | ≥ 0.90 |
| Line total exact, of matched rows | ≥ 0.95 |
| Quantity exact, of matched rows | ≥ 0.95 |
| Purchase date exact | ≥ 0.95 |
| Currency exact | ≥ 0.98 |
| Shop accepted | ≥ 0.90 |
| Stated warranty read / warranty invented | ≥ 0.85 / ≤ 0.02 |
| Card, terminal or loyalty digits in any returned field | 0 |
| p95 latency / mean cost per document | ≤ 40 s / ≤ $0.023 (2× a draft) |

Synthetic rendered images are a diagnostic, not the photo gate. `ai_eval --receipts` reports every measure per
class and language, with misses listed per document, `--limit 5` first; about 3 USD per full run on Sonnet 5.

**Ladder, at most two bounded rounds, each prompt change committed with its reason before its run:** (1) the
prompt as written; (2) one revision; (3) for photos only, **tiling**: a photo taller than 2.5× its width is sent
as up to three overlapping tiles in one call (`Completion.photo` becomes a slice), kept only if it raises photo
recall by at least 0.05. Truth changes only by a commit that cites the rule it corrects, never after reading an
answer for that document.

**Fallbacks, decided now:** a class that fails does not ship and the others do (most likely: PDF and text ship,
photos wait). If lines fail but date, currency, shop and total pass, photos ship as **header only**: the receipt
fills the purchase fields of the item it was opened from (D5), with no pick list. Numbers go into
`ai/eval/results/` with model id, date and set size, and onto #377.

## Testing

- **API, pure:** `normalise` (separators, `1.299,00` and `1,299.00`, minor units, merging identical lines, the
  scrub, kinds to `offered` and `ticked`, dates out of range, currency symbols), warranty ends (document, default,
  0 months, no date), the target rule for `item_id`, the totals check, PDF extraction against the calibration PDFs
  and hostile ones.
- **API, `#[sqlx::test]`:** one `ai_usage` row of kind `receipt` per call; refusals before `reserve` spend
  nothing; `item_id` and `parent_id` from another inventory are `404`; nothing stored by the AI route (tables
  compared before and after, must-run); purchase create, patch, clear; cross-inventory `receipt_id` refused
  (must-run); a viewer gets `403` on the document and no `receipt_url` (must-run); the sweep deletes an
  unreferenced receipt after a day and never a referenced one (must-run); export and import round-trip purchases
  and documents byte for byte; `items_view` unchanged for the old columns; `deadline_for`; `501` until the
  implementation lands.
- **Fake provider:** a canned receipt answer over a committed synthetic receipt, so the whole path runs in CI and
  in the e2e stack.
- **Clients:** pure state tests for the review (defaults, tick and attach choices, the save order, retry skipping
  written rows, the item-limit stop, Keep off uploads nothing), the warranty function against the server's cases,
  the copy table and its mapping, the AI naming test; component and Compose tests of every state; captures light
  and dark; the web under its real CSP in a real browser. Android: the share target for each MIME type, and the
  cache cleared on save, discard and sign-out.
- **Android e2e:** an opt-in flow with a real provider (a few cents, the staging owner): share a committed
  synthetic receipt, assert at least two ticked rows with prices, save, assert the item shows a purchase and a
  receipt. Structure only, never wording.

## Rollout

0. **Calibration:** the generator, the set, the QL-700 prints, `ai_eval --receipts`, one run on Sonnet 5 and one
   on the w0 lab model; the gate per class. If every class fails, the design stops here and the numbers go on #377.
1. **Contract:** the DTOs, the routes answering `501`, `purchase` on items, `ai.receipts`, `api/openapi.json`,
   both generated clients, the web schema.
2. **API:** the migration, purchases, receipts and the sweep, PDF extraction and its fuzz target, `receipt.rs`,
   `TALDRO_AI_LONG_TIMEOUT` and the proxy timeout, `extras_allowed`, export and import.
3. **Web:** the purchase section, the default-warranty setting, the receipt route and review.
4. **Android:** the same plus the share target.
5. Captures, parity rows, the opt-in e2e flow, the whole gate; staging verified with a real German receipt photo,
   a PDF invoice, a pasted order confirmation, and a receipt attached to an existing item.
6. The adversary pass, then a release.

## For the owner to rule on

1. D10: receipts on every AI plan (the pricing table says Teams), through one `extras_allowed` switch shared with
   bulk.
2. D2: typed purchase fields in their own table, not properties.
3. D6: the original receipt kept unredacted by default, visible to editors and owners, hidden from viewers.
4. D9: email forwarding as a later phase; sharing and pasting in v1.
5. D7: a 24-month default warranty per inventory.

## Follow-ups

- Forwarding order confirmations by email (phase 2, D9), decided on phase 1's `receipt` rows per week.
- "Warranties ending soon" on the home screen and in ask taldro; purchase date and price in ask's item lines, for
  the plan's *"what did I buy last year and never use"*.
- An insurance list: items with value and receipt, exported as one PDF.
- Redaction of stored receipts (D6), several photos per long receipt, the product photo from an order confirmation.
