# Bulk intake: one photograph of a shelf becomes several drafted items

Design, 2026-10-01. Issue #376. Architectural: a new AI route, a weighted ledger row (one call can spend several
actions), server-side crops, and a review screen on both clients. It builds on the draft pipeline of
`2026-09-17-ai-first-release-design.md`, the inventory-language sample of `2026-09-22-find-by-photo-design.md`
and the placement vote of `2026-09-25-where-does-this-belong-design.md`. The owner delegated every decision
("You decide anything"); each one below says what it costs if it is wrong, so the review can overturn the
expensive ones first.

## Who presses this, and why it beats one at a time

**The person cataloguing.** The plan's bar, item 1: *"A garage is catalogued shelf by shelf from photos in an
afternoon."* Today that is one photo, one draft wait, one form, one save per thing — about 15 seconds and five
taps each when everything goes well, so a twelve-thing shelf is three to four minutes of the same motion, and a
garage is two hundred of them. Most households give up before the second shelf. With this, the shelf is one
photo, about half a minute of waiting, and a list where the default is "keep": a minute per shelf.

**The person unpacking a box into storage.** Tap the box's tag, the box opens, **AI add several**, photograph the
open box from above, save. The box is already known, so nothing asks where the things go. This is the flow the
product line "tap the box, photograph the thing" was always pointing at, and it is the second most likely use.

**When it is the wrong tool, and the screen says so by being one tap from the right one:** a single valuable
thing (its own photo is better, and its serial is read only by the single draft), forty identical screws (that
is one item with a quantity, which this drafts as one row anyway), a shelf photographed from across the room
(nothing is legible; the answer says *photograph closer*).

**What would make it unused:** a list that misses half the shelf, or invents things, so the review is longer
than adding by hand. That is why the release is gated on measured recall and precision (*Testing*), not on
green CI.

## Decisions (delegated, 2026-10-01)

| # | Decision | Cost if wrong |
|---|---|---|
| D1 | **Available wherever AI drafts are**, on every plan that has AI (Home, Teams, the taste, a self-hoster's own model). **Deviation** from the pricing table, which lists bulk intake as a Teams extra: the plan's bar is a *household* garage, and at a price per drafted item (D2) a bulk photo costs us what the same items drafted one by one cost. | Taking it away from Home after release is a downgrade people notice. Gating it now is one check in `reserve` (`plan_no_bulk`). Flagged for the owner. |
| D2 | **One AI action per item drafted**, at least one per photo. A twelve-thing shelf is twelve actions, exactly what twelve single drafts cost. Zero found is one action (the provider billed the call). | If households find it expensive, cheaper is a constant (`ACTIONS_PER_ITEM`, rounding) and a ledger re-weighting, not a migration. Per photo would have made a shelf ~2.5 actions' worth of tokens for one action, breaking the allowance formula. |
| D3 | **The cap is what the person can afford:** `cap = min(12, actions left, item headroom)`, sent to the provider as "at most N". With five actions left a shelf drafts five and says there is more. | Twelve is set by the review list and the timeout; the calibration may lower it. Raising it later is a constant and the deadline. |
| D4 | **Review list: keep, edit, drop per row; keep is the default.** Nothing is saved until **Save N items**. | Defaulting to drop would make a 12-row list 12 extra taps; defaulting to keep risks a junk item saved, which the trash undoes. |
| D5 | **One place for the whole batch**, in the review header; a row whose own likes live elsewhere offers **Put this one in X**. Opened inside a box, the place is that box and is never replaced. | Per-item placement as the default would scatter a shelf's contents by vocabulary. One header control is reversible per row. |
| D6 | **The server crops each item from the photograph** (the provider's box, padded) and returns the crop; the client saves it as the item's photo. No crop when the box is missing or tiny. | Crops are worse photos than dedicated ones. The person can retake per row; find-by-photo uses names, not pixels, today. |
| D7 | **Identical things are one row with a quantity** ("Jam jar ×4"), never four rows. | A person wanting four separate items edits the quantity to 1 and adds three; rare in a household. |
| D8 | **No serials or barcodes in bulk drafts.** At shelf distance they are unreadable, and an invented serial is the error the draft prompt exists to prevent. | A row's **Edit** with its own photo runs the single draft, which reads them. |
| D9 | **Synchronous, one request, a longer deadline:** route 70 s, provider `TALDRO_AI_BULK_TIMEOUT` 60 s, UI proxy upstream 75 s. No job table, no polling. | If calibration p95 exceeds 40 s, the cap drops before the deadline grows. A job table would mean storing the photo; avoided on purpose. |
| D10 | **Labels: a "Print a label for each" switch, off by default**, shown only when the inventory has a printer. | A household rarely labels every jar on a shelf; boxes, yes. One tap either way; remembered per device. |
| D11 | **Duplicates (#378) get a seam, not a feature:** a reserved optional field per row and one pipeline step. | None until #378 lands; then a field and a step, no contract break. |
| D12 | **The inventory's own names go along** (twelve recent names, as find does) so drafts are named in the inventory's language. | ~+250 input tokens per photo. Without it, a German household gets an English shelf (the find measurement). |
| D13 | **Release gate: recall ≥ 0.70 and precision ≥ 0.85** on the calibration set, per item, at the shipped cap. Below it, it does not ship. | A late "not yet"; a feature that misses a third of the shelf is one nobody presses twice. |

## Non-goals

Saving without review; inferring shelves or boxes as new containers from the photo ("this is a shelf with three
bins"); several photos or video of one shelf; a second pass "for the rest" of the same photo (photograph closer
instead); serials and barcodes (D8); storing the shelf photograph anywhere; a server-side batch create (the
client creates item by item, below); duplicate detection itself (#378); receipts; check-out/check-in; reading a
taldro QR label visible in the photo to set the place (a follow-up).

## The pieces

```
 phone / web ──POST ai/bulk (photo, parent?)──▶ API
                                              │ 1 limiter, decode + orient, cap, reserve(cap actions)
                                              │ 2 provider: one call, schema "bulk", ≤ cap detections
                                              │ 3 normalise each like a draft, boxes clamped
                                              │ 4 crop each box from the oriented photo (JPEG)
                                              │ 5 placement vote per detection + batch place (local)
                                              │ 6 duplicates (#378): no-op today
                                              │ 7 settle: actions = max(1, detections)
 review list ◀── detections, crops, place ────┘
     │ Save N items
     ▼
 POST items (one per kept row, with its crop) ─▶ POST items/{id}/print (if the switch is on)
```

- **`api/src/ai/bulk.rs`** (new): the request, the parse, `normalise`, the crop. It reuses `draft::normalise` per
  detection so a bulk draft obeys every rule a single draft does, including the refusal of a drafted location.
- **`api/src/ai/prompt.rs`**: `BULK_SYSTEM` adds what to skip and how to box to the draft's rules; `bulk_schema()`
  is `{ detections: [draft fields minus serial and barcode, plus quantity and box], more }`, closed objects
  throughout (#250).
- **The ledger** learns that one row can be several actions (*Data*). That is the only money change.
- **The placement vote** (`placement::suggest`) is called per detection, in process, at no cost.

## The flow

### Android (and iOS, which shares the UI)

1. **Entry points**, all labelled with "AI" (they spend):
   - the box screen (`ItemScreen`, any item) → **AI add several here** — the batch place is this item;
   - the new-item capture stage (`DraftScreen`) → a second shutter mode beside the single one, **Several (AI)**.
   Neither appears unless `GET /server` says `ai.bulk` and the caller can write.
2. **Capture.** The camera, with one line under it: *"Everything in the photo is sent to the AI provider."* The
   photo is compressed as every photo is (JPEG, 2048 px, q85).
3. **Waiting.** The photo stays on screen with a hairline and *"Looking for things… up to a minute."* Back cancels
   the wait; the action is spent if the request reached the provider (the ledger's rule), and the screen says so.
4. **Review** (`BulkScreen`, new): the header shows **Found N things** (or the *zero / more* states below), the
   batch place as a **Goes in** row with **Change** (the existing in-screen `PlacePicker`), and the label switch
   when a printer exists. Below, one row per detection: the crop (or the shelf photo dimmed when there is none),
   the name as an inline text field, the quantity stepper, and a drop control. A row whose own likes point
   elsewhere has one quiet line, **Usually in: Video cables — Put this one there**. **Edit** opens the existing
   `DraftForm` for that row, prefilled with its drafted chips and its crop; its own **Retake photo** replaces the
   crop with a fresh photo (and offers the single **AI draft from photo**, one action, for serials).
5. **Save N items** (N counts kept rows) creates them one by one, top to bottom. Each row turns to a tick or to
   *"Not saved: <reason>"* with **Retry**. A row is never created twice: once a row has an id, a retry skips it.
   An item-limit refusal stops the rest and shows the plan copy. When everything is saved the app opens the
   batch place with the new items at the top.
6. **Leaving with unsaved rows** asks *"Discard N drafted items? The AI actions are already used."* The review
   state, crops included, lives in the app's cache directory until saved or discarded, so process death does not
   lose a paid list; the cache is cleared on save, discard, sign-out, and after 24 hours.

### Web

The same states and wording, with a file picker instead of a camera (a phone photo dragged in from the desktop
is the common case):

- `/inv/{inv}/items/new` gains **AI add several from one photo** beside **AI draft from photo**; a box's page
  (`DetailPage`) gains **AI add several here** in the menu that holds **New item here**.
- `/inv/{inv}/items/several?parent=…` (new route) is the capture, the wait and the review. Crops are shown as
  `data:` URLs from the response (the CSP's `img-src 'self' data:`; never `createObjectURL`). **Edit** opens a
  side panel with the existing `NewPage` form body, not a navigation, so the list survives.
- Leaving with unsaved rows triggers the browser's own `beforeunload` prompt. Nothing is kept in page storage:
  the review is in memory only (the CLAUDE.md rule), so a reload loses it, and the prompt says so.

### Wording

One table, `ui/web/src/routes/items/bulkCopy.ts`; Kotlin's `BulkCopy` maps onto it entry by entry, and both join
the naming test that asserts every spending control contains "AI".

| id | Text |
|---|---|
| `bulk.entry` | AI add several |
| `bulk.entryHere` | AI add several here |
| `bulk.mode` | Several (AI) |
| `bulk.privacy` | Everything in the photo is sent to the AI provider. |
| `bulk.waiting` | Looking for things… up to a minute. |
| `bulk.found` | Found {n} things / Found 1 thing |
| `bulk.more` | There is more in this photo than one pass drafts. Save these, then photograph the rest closer. |
| `bulk.moreAllowance` | You have {n} AI actions left, so {n} were drafted. |
| `bulk.none` | Nothing to add was found in this photo. |
| `bulk.failed` | No items this time. |
| `bulk.save` | Save {n} items |
| `bulk.labels` | Print a label for each |
| `bulk.usually` | Usually in: {place} |
| `bulk.discard` | Discard {n} drafted items? The AI actions are already used. |

## Zero, one, too many

| Answer | What the person sees | Charged |
|---|---|---|
| **Zero** detections | `bulk.none`, the photo, **Try again** (spends again) and **Add one item** (the single flow with this photo, which drafts it as one thing). | 1 action |
| **One** | The review list with one row. Not a hand-off to the single form: the same screen every time is learnable, and the row's **Edit** is that form. | 1 action |
| **2 … cap** | The list. | one per row |
| **More than the cap** (`more: true`) | The list, and `bulk.more` (or `bulk.moreAllowance` when the cap was the allowance) above it. | cap |
| **The provider answered more rows than asked** | The first `cap` in reading order are kept, `more` is set; nothing is charged beyond the cap. | cap |

What counts as a thing is in the prompt: distinct objects a person would catalogue; not the shelf, the furniture,
the wall, packaging around something else, people, pets, screens' contents or papers' text; not something so small
or hidden it cannot be named beyond "object". A closed container whose contents are not visible is drafted as the
container (it may become a box later). Identical things side by side are one detection with a quantity (D7).
Reading order is top to bottom, then left to right, so the list matches the shelf.

## Crops

- **The bounding box.** Each detection carries `bbox: [x0, y0, x1, y1]` in thousandths of the image the provider was sent
  (0–1000, integers). Normalised coordinates are what Claude, Qwen and Gemini all produce reliably; pixel
  coordinates depend on how each provider resizes. The calibration verifies the convention per provider before
  the contract PR (*Rollout*, step 0).
- **The photo the provider sees is the photo that is cropped.** The server decodes the upload once, applies its
  EXIF orientation, re-encodes it (JPEG q85, the same 2048 px), and sends those bytes; crops are cut from the same
  decoded bitmap. A rotated phone photo can therefore never have its boxes applied to the wrong axis.
- **The crop:** the box padded by 10 % of its size on every side, clamped to the photo, re-encoded as JPEG q85 at
  most 1024 px on the long edge. A box that is inverted, empty, or under 64 px on its short edge after padding
  gives **no crop** (the row shows the shelf photo, dimmed, and **Retake photo**). Boxes may overlap; each crop is
  independent.
- **Memory.** The decode takes permits from the existing image memory budget (`images::decode::max_cost_mib`), as
  an item photo's does. Twelve crops of ≤ 1024 px at q85 are about 1.5 MB, returned base64 in the answer.
- **Saved as the item's photo** by the client's ordinary create (`image` on `POST items`), so the server
  validates it like any upload and makes its thumbnail the usual way. The crop is never written by the bulk
  route itself.

## Place

The batch place, in this order (the server computes it; the client only shows and changes it):

1. **`parent_id` in the request** (opened inside a box): that place, rule `given`. The client never replaces it,
   and neither does the vote — the placement design's first must-run rule, carried over.
2. **The vote across detections:** `placement::suggest` runs once per detection with its drafted words. When at
   least half of the detections that got a `likes` answer name the same place, that place, rule `likes`.
3. **The newest box** (placement rule 3): the box just made is usually the one being filled.
4. **The top level.**

Each detection also carries its own `placement` when its rule is `likes` and its place differs from the batch
place; that is the **Usually in** line. Placement is free and local (no AI action, no provider), exactly as in
its own design; here it only runs inside a call that already spent.

## Money, limits and refusals

- **`ai_usage.kind` gains `bulk`**, and a row gains **`actions`** (default 1). Every counter that read `count(*)`
  reads `sum(actions)`: the taste per account, the instance's daily cap, the plan allowance in
  `plan::allowance` and `plan::charge`. Draft, ask and find rows stay 1 and their behaviour is byte-identical.
- **Reservation:** after the cheap refusals, the handler computes `cap` (D3) and calls
  `ledger::reserve_weighted(…, Kind::Bulk, cap)`, which inserts one row with `actions = cap` under the same locks
  as every reservation, so a concurrent draft or bulk sees it. `cap = 0` (no actions left, or the plan full of
  items) refuses exactly as a draft would, before the provider is dialled.
- **Settle:** `actions = max(1, detections kept after normalise)`. A failure the ledger keeps (timeout, unparsed,
  degenerate) settles at **1** — the call was billed and its size is unknown; a release (the provider never
  accepted) deletes the row as today.
- **The per-minute limiter** is the draft's (`TALDRO_AI_DRAFTS_PER_MIN`), one take per call, as find decided:
  one brake per phone, no new variable.
- **Item limit:** the route is in the guarded table (it exists to create items) and the cap includes the
  headroom, so a bulk can never draft more than the plan can store.
- **Roles:** `Member<Editor>`, like `ai/draft`.
- **Limits:** the photo is the existing image object and limits (`TALDRO_MAX_IMAGE_BYTES`, 8 000 000 pixels, PNG
  or JPEG); at most 12 detections; `parent_id` must be a live item of this inventory (`404` otherwise).
- **Refusals** are find's table unchanged (`503 ai_disabled`, the `403` plan and taste reasons, `429`, `413`,
  `415`, `502 ai_provider`), plus `404` for a foreign or trashed `parent_id`.

### Failure and timeout

- **Deadlines (D9):** `deadline_for` gives `POST …/ai/bulk` 70 s; the provider call has `TALDRO_AI_BULK_TIMEOUT`
  (default 60 s, refused at boot unless at least 5 s below the route's 70 s, the same reasoning as
  `TALDRO_AI_TIMEOUT` and the 30 s request deadline); the UI proxy's `DEFAULT_UPSTREAM_TIMEOUT` rises from 45 s
  to 75 s so the API, not the proxy, writes the answer a browser sees. Every other route keeps its own deadline.
- **`max_tokens`** for the bulk call is 4096: twelve detections at about 150 tokens each plus the envelope, with
  room; a cut-off answer is `unparsed` and charged 1.
- **On `502`** both clients show `bulk.failed`, keep the photo, and offer **Try again** and **Add one item**.
- **A timeout at the client** (network gone) is indistinguishable from a slow answer; the client says
  `bulk.failed` and the ledger has already decided the charge.

## Privacy

- A shelf photo carries more of a home than a photo of one thing: people in the background, letters on a desk, a
  screen. It goes to the configured provider exactly as a draft's photo does, and the capture screen says so in
  one line (`bulk.privacy`). The Settings paragraph is unchanged; it already says photos are sent and nothing is
  stored there. **Correction (2026-10-02):** "Nothing is stored there" was false; Anthropic deletes API data within 30 days. The paragraph now reads "Photos and questions are sent to Anthropic to draft items and answer questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic." (own endpoint: "…sent to your own AI endpoint… What it keeps depends on that endpoint."); `ui/web/src/ai/copy.ts::privacyCopy` is the wording.
- **Nothing is stored by the route:** the photo and the crops live in memory for the handler and in the response.
  The crops reach the database only as the photos of items the person chose to save. The `ai_usage` row holds
  tokens, cost and the action count, no content.
- **Twelve recent names** of the inventory go with the photo (D12), names only, live only — the find route's
  sample, already accepted there and strictly thinner than what ask sends.
- **Android's cache** of an unsaved review (crops included) is app-private, cleared on save, discard, sign-out and
  after 24 hours. The web keeps nothing outside memory.
- The provider's prose about a failure is logged and never echoed, as everywhere in `api/src/ai/`.

## Labels and duplicates

- **Labels (D10):** when the inventory has a printer, the review footer shows **Print a label for each**, off by
  default and remembered per device separately from the new-item switch. With it on, each saved item gets the
  existing `POST …/items/{id}/print` after its create, in order; the queue ceiling (500) and every print rule are
  the printing design's. One note at the end: *"12 labels sent to Werkstatt"*. A printing failure never fails a
  save.
- **Duplicates (#378), the seam:** step 6 of the pipeline runs after placement, per detection, with the
  detection's drafted words and the same embeddings placement already computed. Today it does nothing. The
  `BulkDetection` DTO reserves one optional field, `duplicate`, whose type #378 defines; until then it is always
  absent and both clients ignore unknown fields. The review row has one line reserved under the name for it
  ("You may already have this: …"). Within one photo, identical things are already one row (D7), so #378 only
  has to answer *against the inventory*.

## API

```
POST /api/v1/inventories/{inv}/ai/bulk        Member<Editor>, the image body limit, deadline 70 s
```

```rust
pub struct BulkRequest {
    pub image: ImageWrite,
    /// Opened inside a box: the batch place, never replaced. A live item of this inventory.
    #[serde(default)] pub parent_id: Option<Uuid>,
}

pub struct BulkAnswer {
    /// Reading order: top to bottom, then left to right. At most `cap`.
    pub detections: Vec<BulkDetection>,
    /// The provider saw more things than it was allowed to draft.
    pub more: bool,
    /// What set the cap: `photo` (12), `allowance` (actions left), `items` (the plan's headroom).
    pub capped_by: BulkCap,
    /// The actions this call spent, as settled.
    pub actions: u32,
    /// The batch place; `None` only when the inventory has no box and nothing votes (top level).
    pub place: Option<Placement>,          // placement's DTO, plus rule `given`
    pub model: String,
    pub generic: bool,
}

pub struct BulkDetection {
    /// The draft's own DTO and rules; `serial` and `barcode` always null (D8).
    pub draft: AiDraft,
    /// 1..=99. Identical things side by side are one detection.
    pub quantity: i32,
    /// Thousandths of the oriented photo, x0 < x1, y0 < y1; `None` when the provider gave none usable.
    pub bbox: Option<[u16; 4]>,
    /// The crop as JPEG; `None` with `bbox` missing or too small.
    pub crop: Option<BulkCrop>,            // { base64, mime: "image/jpeg", width, height }
    /// Its own likes answer, only when it differs from `place`.
    pub placement: Option<Placement>,
    // Reserved for #378: `duplicate: Option<…>`, never serialised until that design defines it.
}

pub enum BulkCap { Photo, Allowance, Items }   // lowercase
```

`GET /api/v1/server` gains **`ai.bulk: bool`** (`provider configured`, a field of its own for the reason find
gave: the first gate that splits them should not be a change in three clients). `PlacementRule` gains `given`.
Errors use the existing `ErrorBody`; no new reason codes.

## Data

The next free migration number, additive (the previous release keeps working during the rolling deploy):

- `ai_usage.kind` check widened to `('draft','ask','find','bulk')`.
- `ai_usage.actions smallint not null default 1 check (actions between 1 and 50)`.

During the rolling deploy the old release counts a bulk row as one action for a few minutes; that is an
under-count bounded by the deploy window and by the per-minute limiter, and it cannot happen at all before the
new release has written a `bulk` row. No other table. Nothing about a detection is stored.

Metrics: `taldro_ai_bulk_detections` (histogram of detections per call), `taldro_ai_bulk_capped_total{by}`. The
adoption number the owner judges this by is `ai_usage` rows of kind `bulk` per week and their `sum(actions)`,
read from the ledger that already exists; no client telemetry.

## Testing

**The calibration set (before the contract).** `ai/eval/bulk/`: a manifest of **40 photographs** — shelves,
open boxes from above, drawers, a garage wall, a pantry — each with the things a careful person would catalogue
(`name`, `quantity`, and a box in thousandths). Sources, which the owner allowed agents to download:

- **Wikimedia Commons** (CC0, CC-BY, CC-BY-SA) searched for shelves, pantries, toolboxes, garages and drawers;
- **Open Images V7** (CC-BY 2.0 images with human-drawn boxes), for scenes whose boxes can be checked against an
  independent annotation;
- **About ten of the owner's own household** where available, kept private like the draft set.

The photographs stay outside the repository (`~/Pictures/taldro-eval/bulk/`, the draft set's convention); the
committed manifest holds each source URL, author, licence and the truth, so anyone can re-download them. Truth
written by an agent is marked **PROVISIONAL**, as the draft set's is (#185, 2026-09-21).

`ai_eval --bulk` scores, per model: **recall** and **precision** per thing (a drafted row matches a truth row by
name token F1 ≥ 0.5 and box IoU ≥ 0.3, one-to-one, greedy by IoU), **quantity exact**, **box IoU** of matches,
**crop contains the thing** (IoU of the padded crop over the truth box ≥ 0.9), **latency p50/p95**, **tokens and
cost per photo and per detection**. It decides, in this order: the box convention per provider (thousandths
vs. pixels), the cap (12 unless p95 latency > 40 s), the padding, the prompt's skip list, and D13's gate. Budget:
about 3 USD per full run on Sonnet 5; `--limit 5` first, as the README demands. Numbers go into
`ai/eval/results/` with model id, date and set size.

**API.** The `FakeProvider` gains a canned bulk answer with known boxes over a synthetic test image (coloured
rectangles at known positions), so crops are asserted by their pixels: each crop's dominant colour is its
rectangle's. Unit tests: `bulk::normalise` (the cap, over-long answers truncated with `more`, inverted and
out-of-range boxes dropped to `None`, serials and barcodes nulled, quantity clamped, every draft rule via
`draft::normalise`); the crop (padding, clamping, the 64 px floor, the 1024 px ceiling); EXIF orientation (a
photo tagged rotate-90 crops the same rectangle as its upright twin). `#[sqlx::test]`: one `ai_usage` row per
call with `kind = 'bulk'` and `actions` as settled; the cap from the allowance, the taste and the item headroom;
two concurrent bulks against an allowance of 10 never spend more than 10 (must-run); a kept failure settles 1, a
released one deletes; draft/ask/find counters unchanged by the `sum(actions)` change (must-run); `parent_id` from
another inventory is `404`; placement and the batch vote scoped to the inventory (must-run); nothing of the photo
or the crops in any table after the call; `501` until the implementation lands; `deadline_for` for the path.

**Clients.** Pure state tests for the review (keep/drop/edit, the place rules — a given place is never replaced,
must-run on both — save order, retry skipping created rows, the item-limit stop); the copy table, its Kotlin
mapping and the AI naming test; Compose and component tests of every state; captures light and dark. Web: a
real-browser pass under the real CSP (`data:` crops, no blob). Android: the cache cleared on save, discard and
sign-out.

**Android e2e.** A new flow, opt-in like `22-photo-draft` (a real provider, about five cents, the staging owner's
credentials): a committed shelf photograph with known contents, assert at least three rows with crops, save,
assert the box holds them. Structure only, never wording.

**Adversary pass before release** (money and privacy): the weighted reservation (races, a bulk racing a draft at
the last action, settle never above the reservation), the photo and crops never persisting, `parent_id` and the
vote isolated to the inventory, the cap obeyed when the provider ignores it.

## Rollout

0. **Calibration first**, before any contract: the set, `ai_eval --bulk`, one measured run on Sonnet 5 and one on
   the w0 lab model (generic path). If D13's gate fails at every cap, this design stops here and the numbers go
   on #376.
1. **Contract:** DTOs, the route answering `501`, `ai.bulk`, `PlacementRule::given`, `api/openapi.json`, both
   generated clients, the web schema.
2. **API:** the migration, the weighted ledger, `bulk.rs`, crops, the deadline and `TALDRO_AI_BULK_TIMEOUT`, the
   proxy timeout.
3. **Web** and **Android** in parallel against the contract.
4. Captures, parity rows, the opt-in e2e flow, the whole gate; staging verified with three real photos (a shelf,
   an open box via its tag, a photo of one thing).
5. The adversary pass, then a release.

## Follow-ups

- Reading a taldro QR label visible in the photo to set the batch place.
- A "this is a box" marker so a drafted closed container can become a place in the same review.
- Image-to-image find over crops (find's own largest follow-up, which these crops would feed).
- Duplicate detection's verdict in the reserved field (#378).
- Revisit D1 and D2 with the first month of `bulk` rows: who uses it, on which plan, how many actions per photo.
