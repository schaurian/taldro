# Duplicate detection: the new-item form says when you already have it

Design, 2026-10-01. Issue #378. The owner delegated every decision; each one below is recorded with **what it
costs if wrong**, and the owner reviews afterwards. It reuses the words, the embeddings and the scoped query of
find by photo (`2026-09-22-find-by-photo-design.md`, #342) and the shape of "where does this belong"
(`2026-09-25-where-does-this-belong-design.md`, #374, revised by #414). Nothing in it calls a provider.

## What it is for, and when it is noise

You photograph the cordless drill on the workbench. The form fills in **Akku-Bohrschrauber**, and under the name
one quiet line says *You may already have this: Bohrmaschine, in Garage › Regal A*. You tap it, see it is the same
drill you catalogued last Sunday, and throw the draft away. Or it is a second pack of AA batteries, and the line
offers **Add 1 to it** instead of a second row.

The adoption question decides the whole design, so it comes first. In a household the warning helps in three
moments, in this order of how often they happen:

1. **Cataloguing twice.** The first weekend is a burst of hundreds of items, often by two people, often shelf by
   shelf with overlapping photos, and later bulk intake (#376) makes overlap routine. Re-entering the same physical
   thing is the most common duplicate there is, and the one that silently corrupts the inventory: "where is the
   drill" then has two answers.
2. **Consumables and multiples.** Batteries, screws, light bulbs, cable ties. A second identical thing is
   *intended*, but it belongs in the quantity of the row you have, not in a new row. The hint's job here is the
   **Add to quantity** action, not a warning.
3. **Buying a second one you already own.** The case people name first, and the one this feature serves least:
   by the time the drill is on the New item form it is already bought. Asking *before* buying is find by photo's
   job (Look up → **AI photo**), and it already answers it. This feature does not try to replace it.

It is **noise** when it fires on likeness rather than sameness: adding the fourth HDMI cable to a box of cables,
a 13 mm spanner beside the 10 mm one, a second "Kiste" in a house full of boxes. #414 measured why that is the
default failure of this model: a short name scores 0.85–0.90 against its nearest *like*. A hint that appears on
every cable teaches people to ignore it within a day, and then it is worse than nothing. **So the rule is built
for sameness, and a missed duplicate is the error it is allowed to make.**

**Decision:** precision over recall. **If wrong** (households want "you have similar things" too): the threshold
is a constant and the calibration table already holds the lower cells; loosening it is one PR.

## Goals

- **A quiet hint on the new-item form**, never a dialog and never a blocked save: what matches, where it is,
  **Open**, **Dismiss**, and **Add to quantity** when that is the sensible outcome.
- **Free and local.** No provider call, no AI action, no `ai_usage` row, no ledger, no limiter; it runs on a
  self-hosted server with no provider and degrades, not disappears, with `TALDRO_EMBEDDINGS=off`.
- **No "AI" in any string it adds** (the owner's naming rule of 2026-09-22 keeps "AI" for controls that spend).
- **Certain where the data is certain:** a tag, a serial or a barcode already held is said as a fact.
- **One route that takes a batch**, so bulk intake (#376) plugs in without a second contract.
- **Both clients, one wording table**, the web's, which Android maps onto entry by entry.

## Non-goals

- **Photo-to-photo comparison.** No image model exists in the image yet; find by photo recorded image-to-image
  similarity as its follow-up and this feature inherits it the day it lands (a sixth signal, below).
- **A sweep of the existing inventory** ("find duplicates in what I have"), merging two rows, or moving photos
  and tags between them. A follow-up once the hint has shown which signals people trust.
- **Import.** `POST /inventories/import` restores an export into a *new* inventory; there is nothing in it to
  collide with. Decided under *The moments*.
- **Within-batch duplicates** in bulk intake (two drafts of the same thing from overlapping photos). The seam is
  here; the rule for drafts against each other is #376's.
- Learning from dismissals. Nothing is recorded; see *Dismissal*.
- Check-out/check-in or any state about where a thing currently is; never proposed here.

## The moments

| Moment | Runs | Why |
|---|---|---|
| **New item, while the words change** (web `NewPage.tsx`, Android `DraftScreen.kt`) | yes | the one place a duplicate is about to be written |
| **After an AI draft is applied** | yes — it is the same trigger: the draft changes the words | the burst moment; most re-entries are photographed |
| **A tag typed or scanned into the form** | yes, immediately | an exact signal, today found only at save as `409 tag_taken` |
| Scanning a known tag or barcode from Home or Look up | already handled | lookup opens the item that holds it; no form is reached |
| **Bulk intake (#376)** | yes, through the batch shape | overlap between shelf photos is the common case |
| **Import** | **no** | it creates a new, empty inventory; a second import is a second, visible, deletable inventory |
| Android's Home quick-create, the scan sheet's create, rapid add, stow | not in this release | the same follow-up placement recorded; rapid add is a deliberate fast lane |
| Editing an existing item | no | a rename is not a new thing |

**Trigger, decided:** the placement trigger, reused. The client asks whenever name, description, property values
or tags change, debounced 500 ms, once the name reaches three characters; a tag change asks at once. An answer
to words that have since changed is dropped. **If wrong** (too chatty on slow phones): the debounce is a client
constant on both sides.

**Placement and duplicates fire on the same pause.** They stay two routes (different questions, different
consumers, and #376 wants only one of them), and each embeds the same words once: one extra CPU forward pass per
pause. **If wrong** (measured CPU matters on the hosted replicas): fold both into one request later; the DTOs do
not change.

## The signals

Five, strongest first. A match carries the strongest signal that found it.

| Signal | Matches when | Strength | Works without embeddings |
|---|---|---|---|
| `tag` | a tag in the form is held by a live item of this inventory | certain: the same physical thing | yes |
| `serial` | the `serial` property equals a live item's, normalised | certain: the same physical thing | yes |
| `barcode` | the `barcode` property, or a tag, equals a live item's barcode property or tag, digits only | certain: the same *product* | yes |
| `name` | the name equals a live item's name, normalised | likely | yes |
| `meaning` | cosine similarity ≥ `DUP_FLOOR` (below) | likely | no |

- **Normalised** means: trimmed, Unicode case-folded, inner whitespace collapsed; for `serial` also without
  spaces, `-`, `/` and `.`; for `barcode` digits only, 8 to 14 of them (EAN-8, UPC-A, EAN-13, GTIN-14), a
  leading-zero-padded UPC-A equal to its EAN-13. `serial` and `barcode` are properties because the item model has
  no fields for them (`draftState.ts`); a scanned product barcode can also be a tag (labels and printers specs),
  so both places are read.
- **Tags are already unique per inventory** (`item_tags` primary key `(inventory_id, tag)`): today the save
  answers `409 tag_taken`. The hint says the same thing before the person finishes the form, and offers the
  better outcome.
- **`barcode` is the same product, not the same thing.** Two packs of the same AA batteries share an EAN. That
  is exactly the case where **Add to quantity** is right, so the barcode hint leads with it.
- **The words for `meaning`** are `ai::find::term` (name, brand, other property values, description), the shape
  find and placement were calibrated in, **minus the `serial` and `barcode` values**: `term` takes every property
  value, and a serial in a nearest-neighbour term pulls number-shaped noise (find's own finding). Embedded as a
  `query: `, against the stored `passage: ` rows, through `retrieve::meaning_scored` (scoped twice, current
  model only), the 8 nearest.
- **Tags are not words here.** An identifier string means nothing to the model.

**Vetoes**, applied to `name` and `meaning` only (never to the certain signals):

- **A disagreeing property.** Both the form and the candidate carry the same key and the normalised values
  differ → not a duplicate. `length: 2 m` against `length: 5 m` is a sibling, and this is the cheap,
  deterministic answer to the sibling problem the model cannot see. `serial` disagreeing vetoes too: two
  drills with two serials are two drills.
- **A box.** An item that holds a live item (the definition both clients and placement use) is a candidate only
  through `tag`, `serial` and `barcode`. Its passage describes its contents (#374's finding); "Kabel" the box is
  not "Kabel" the cable.
- **Trashed items** are never candidates. Restoring from the trash is a different feature.

**Decision:** photographs are not a signal in this release. **If wrong** (things with poor names are missed):
nothing here changes when image similarity lands; it becomes a sixth signal under the same contract.

## The threshold, and how it is found

**Why not find's or placement's numbers.** Find asks "which of these is it" and settles it with a margin over
the second; placement asks "where do its likes live" (0.86, lead 0.01). Duplicates ask "is this *the same*
thing", and a margin is the wrong shape for it: when the inventory already holds two packs of AA batteries, the
third pack's best and second-best are both the right answer and their margin is near zero. #408 showed what
margins and absolute floors can and cannot separate on this model: present and absent things bunch inside
0.79–0.88. The one region it has not measured is the top of the scale, where the evidence so far is
encouraging: an exact German name scores **0.93** against its own item in find's fixture and wins by 0.08,
while #414's nearest *likes* sit at 0.85–0.90.

**The rule, decided:** `meaning` matches when the cosine is ≥ `DUP_FLOOR` and no veto applies. No margin. Up to
three matches, best first. **`DUP_FLOOR` is not chosen here; it is measured**, under these acceptance criteria,
before the API PR:

1. **Zero wrong hints** on the *different thing* and *absent* classes (below), with at least **0.005** of
   headroom between the highest such score and the floor.
2. **At most one in five** siblings hinted, after vetoes (a sibling without distinguishing properties is a mild
   false positive: the hint shows a thing of the same kind, with **Dismiss**).
3. Among the cells that pass, the one that catches the most re-entries, on a plateau (its neighbours at ±0.005
   also pass), as #414 chose.

**The fallback, decided now so nobody has to decide it under pressure:** if no cell passes, **the `meaning`
signal does not ship**; the feature ships with the four exact signals, and the harness stays in the tree for the
next model. **If wrong** (the owner prefers some noise over no meaning signal): one constant and one PR.

**Provisional value** for the contract PR and the unit tests: `DUP_FLOOR = 0.91`, marked provisional in its
comment. Like every number here it belongs to `intfloat/multilingual-e5-small@614241f6` and to nothing else.

### The test set the agents build

`api/tests/fixtures/duplicates_calibration.json` and `api/tests/duplicates_calibrate.rs` (`#[ignore]`d, real
model, w0), in the shape of `placement_calibrate.rs`: probes through the handler's own path against the stored
passages. **No provider call is needed**, so it costs nothing. The households are the ones already committed or
reproducible: find's *Haushalt* (17 items), find's e2e inventory (16, the shared-prefix trap), and placement's
three (cables, batteries, tools, kitchen, first aid, Christmas; the kitchen cupboard and toolbox; the shelf of
near duplicates). At least **150 probes**, about half German and half English, each labelled:

| Class | n ≥ | Example | Correct answer |
|---|---|---|---|
| **A re-entry, same words** | 30 | "Bohrmaschine" against Bohrmaschine | hint that item |
| **B re-entry, other words** | 40 | "Akku-Bohrschrauber Bosch", "cordless drill", a typo, brand added or dropped, a drafted description where the stored one is empty | hint that item |
| **C sibling** | 30 | "HDMI-Kabel 5 m" against "HDMI-Kabel 2 m"; AA against AAA; 13 mm against 10 mm spanner — once with the distinguishing property, once with it only in the name | no hint (≤ 20 % tolerated) |
| **D different thing, same kind** | 25 | "Wasserpumpenzange" against Kombizange; "Suppentopf" against Kochtopf | no hint |
| **E absent** | 25 | find's coffee machine, helmet, banana, shoe, guitar; placement's 11 belong-nowhere names | no hint |

Each probe is measured three ways, because all three reach the route: the **typed name alone**, the **typed name
with properties**, and the **full drafted term** (find's shape). The harness also records the **probe embedded as
a passage** for class A and B: #414 found it far worse for placement, and sameness is a symmetric question where
it might not be; it is measured, not assumed. The output is the table `DUP_FLOOR`'s comment carries — right,
wrong, missed per class and shape, from 0.86 to 0.96 in steps of 0.005 — exactly as `NEIGHBOUR_FLOOR`'s does.

The same fixture, with the vectors recorded, becomes `api/tests/duplicates_rule.rs` (not ignored): the rule over
recorded scores, so a moved threshold or a removed veto is a red test in CI without the model.

## The hint

On the web under the **Name** field, on Android under *What it is*: one row per match, at most three, the
strongest first. Never a dialog, never a colour of alarm, never in the way of **Create item**.

| id | When | Text |
|---|---|---|
| `dup.same` | `tag` or `serial` | **You already have this:** \<name\>, in \<path\> |
| `dup.product` | `barcode` | **You already have one of these:** \<name\>, in \<path\> |
| `dup.maybe` | `name` or `meaning` | **You may already have this:** \<name\>, in \<path\> |
| `dup.open` | every row | **Open** |
| `dup.add` | `add_offer` (below) | **Add \<n\> to it** (n is the form's quantity) |
| `dup.added` | after **Add** | **Added to \<name\>** — **Undo** |
| `dup.dismiss` | every row | ✕, labelled **Not the same** |

- **Open** shows the existing item without losing the form: a new tab on the web; on Android the item screen
  pushed over the draft screen, which keeps its state on the back stack.
- **Dismiss** removes that row for the rest of this form.
- **Never blocking.** Saving with a hint showing saves a new item, as it does today. The one exception is
  pre-existing: a tag held by another item is still `409 tag_taken` at save, now with the hint already
  explaining why.
- The thumbnail of the match, when it has a photo, is the row's leading image (`<img src={thumb_url}>`, the
  same item row both clients draw for find).

**Decision:** "Not the same" rather than a bare ✕ label, so the action says what it means. **If wrong** (it
reads as an accusation): one string in the table.

### Add to quantity

Shown when the server's `add_offer` is true: the signal is `barcode`, `name` or `meaning`, **and neither the form
nor the match carries a `serial`** (a serial is one physical thing; a second one is a second row). Never for
`tag` or `serial`: those are the *same* thing, and adding it again would double it.

**Add \<n\> to it** writes `quantity = match.quantity + n` with the existing
`PATCH /inventories/{inv}/items/{id}`, closes the form without creating anything, and shows **Added to \<name\>**
with **Undo** (a second PATCH back). The draft's photograph, if any, is not attached to the existing item: the
existing item's own photo is the one people chose.

**Decision:** the existing absolute PATCH, no new write route. **If wrong:** two people adding to the same row in
the same second lose one increment, visibly, in a household. A relative `quantity_delta` on PATCH is the fix,
small and additive, if the owner wants it before Teams.

## Dismissal

**Decision: per form, in memory, nothing stored.** A dismissed match stays dismissed until the form closes; a
new form asks afresh. No table of "not a duplicate" pairs: a pair would be keyed by an item that does not exist
yet and by words that change on every keystroke, and keeping it would be the first piece of state this feature
writes. **If wrong** (the same false hint returns every time a household adds another of a kind): a per-item
"never suggest this one" flag is the smallest persistent form, on the *existing* item, and it waits for a
complaint rather than being built for one.

## Cost

Free on every plan, every server, every role that can create. One embedding of a few words on this server's CPU
and one indexed vector query; no provider, no allowance, no ledger, no item-limit guard (the route reads; the
create it precedes is guarded where it always was). This is why no string says "AI" and why `GET /server` gains
no flag: an old server answers `404` and a client reads any failure as "no hint", as placement does.

## Performance

- **One probe:** one `embed_query` on `spawn_blocking` (the forward pass placement already runs per pause), one
  `meaning_scored` (HNSW index `item_embeddings_text_idx`, limit 8), and **one** SQL statement for the exact
  signals and names (tags by the primary key; serial, barcode and name by a scan of the inventory's live
  items — at most 20 000 rows on Teams, no new index until the API PR's measurement says one is needed).
  **Budget: p95 under 150 ms on staging**, measured in the API PR and written into it.
- **A batch:** at most **50 probes** per request (`DUPLICATE_BATCH`), embedded on one blocking task (the
  `Embedder` trait gains a batched `embed_queries` if the measurement asks for it), one meaning query each, one
  exact statement for all. **Budget: under 2 s** for 50 on staging.
- **Embeddings off or failing:** the exact signals and `name` answer; `meaning` is absent; a failed embedding is
  `taldro_embedding_failures_total`, never an error.
- Metrics, no content: `taldro_duplicate_hints_total{signal}` per match returned, and
  `taldro_duplicate_probes_total{answered}` (`yes`/`no`). The ratio is the adoption number the owner judges by:
  how often a create is preceded by a hint at all. Whether the hint was *used* is visible in the clients only
  and is not measured in this release.

## The route

```
POST /api/v1/inventories/{inv}/duplicates        Member<Editor>, the small default body limit
```

```rust
pub struct DuplicateRequest { pub probes: Vec<DuplicateProbe> }          // 1..=DUPLICATE_BATCH (50)

pub struct DuplicateProbe {
    pub name: String,
    #[serde(default)] pub description: String,
    #[serde(default)] pub properties: BTreeMap<String, String>,
    #[serde(default)] pub tags: Vec<String>,
}

pub struct DuplicateAnswer { pub results: Vec<DuplicateResult> }          // same order as `probes`

pub struct DuplicateResult { pub matches: Vec<DuplicateMatch> }           // at most 3, strongest first

pub struct DuplicateMatch {
    #[serde(flatten)] pub item: ItemDto,       // the row both clients already draw
    pub path: Vec<PathEntry>,                  // ancestors, root first
    pub signal: DuplicateSignal,
    /// Whether "Add n to it" is offered. Decided here so the two clients cannot drift.
    pub add_offer: bool,
}

pub enum DuplicateSignal { Tag, Serial, Barcode, Name, Meaning }        // lowercase
```

- **No score on the wire.** The decision is the server's; a client that sees a number will start thresholding
  it. Find exposes one for ranking; this answer is already ranked.
- **A POST** because the words can be a paragraph and a batch is fifty of them; safe and idempotent all the
  same, and it writes nothing (a test compares the tables before and after).
- **`Member<Editor>`:** only people who can create are about to create. A viewer gets `403`.
- `400`, `401`, `403`, `404`, `413`, and `422` for an empty or over-long `probes`; `501` while the contract is
  published and the implementation is not.
- **Scope:** every statement is scoped to the inventory in the path — the exact query by `inventory_id`, the
  meaning query twice as `meaning_scored` already is, and the hydration a third time.

### The seam for bulk intake (#376)

Bulk intake has two options and either works without changing this contract: its client calls this route with
up to 50 drafts as probes, or its server route calls `items::duplicates::check(&state, inventory_id, &probes)`,
the function this route is a thin wrapper around. The answer is per probe and against the **stored** inventory
only. Whether two drafts of one batch are the same thing is #376's rule to write; the pure pieces it would reuse
(`normalise_serial`, `normalise_barcode`, `normalise_name`, the veto) are `pub` in the same module.

## The clients

- **Web:** `ui/web/src/routes/items/NewPage.tsx` gains the hint rows under **Name**; a pure state module beside
  placement's (`duplicateState.ts`: which answer is current, which rows are dismissed, whether **Add** is
  shown); the wording table `ui/web/src/routes/items/duplicateCopy.ts`.
- **Android:** `DraftScreen.kt` (and the shared Compose UI for iOS), the same rows under *What it is*;
  `DuplicateCopy` in Kotlin maps onto the web table entry by entry, with the parity test both clients already use.
- **Naming test:** both copy tables join the table-driven test that keeps "AI" in spending controls — this time
  as its inverse: every `dup.*` string is asserted **not** to contain `AI`.

## Testing

**API.** The pure rule without a database: each signal, each normalisation (EAN-13 vs zero-padded UPC-A, serial
with dashes, case-folded names), each veto, the box rule, the strongest-signal-wins order, the cap of three,
`add_offer` in every combination. On `#[sqlx::test]`: each signal end to end with the fake embedder; embeddings
off; a trashed item never matches; the read-only property; the batch order and its limits; the contract's `501`
and `403`; `duplicates_rule.rs` over the recorded calibration scores. **Scope**, below the route as
`find_scope.rs` does it: the exact statement's inventory predicate removed alone goes red.

**Must-run mutations** (named per PR in the plan): drop the inventory scope of the exact statement; drop the
disagreeing-property veto; lower `DUP_FLOOR` to placement's 0.86; offer **Add** on a `serial` match; let a box
match by meaning; let a trashed item match.

**Clients.** The pure state (a stale answer dropped, dismissal per row, **Add** and **Undo**), the wiring on
the form, **Open** keeping the form, the mapping test, a Compose test of the rows, captures light and dark of
`dup.same`, `dup.product`, `dup.maybe` and `dup.added`. A real-browser pass under the CSP for **Open** in a new
tab.

**Emulator.** Flow `04-create-item-properties` gains a second create of the same name and asserts the
`dup.maybe` row is drawn and that **Add 1 to it** raises the first item's quantity.
Flow `13-create-and-tag` types a tag another item holds into a new item and asserts `dup.same` before the
save. (Scanning a *known* barcode never reaches the form: lookup opens the item that holds it, which is the
duplicate check the scan moment already has.) No new flow, no provider, no cost.

**Staging, by the lane, not handed to the owner:** in the owner's staging inventory, re-enter three things he
has, add a second of a consumable, add three siblings and three absent things; record which hinted.

## Rollout

1. **Calibration first.** The fixture, the ignored harness, the table, the chosen `DUP_FLOOR` or the decision
   that `meaning` does not ship. Docs-and-tests PR, w0, no cost. Everything after it depends on the answer.
2. **Contract:** DTOs, the route answering `501`, `api/openapi.json`, both generated clients, the web schema.
3. **API**, then **web ‖ Android** against the contract.
4. The `501` leaves the document, captures, parity rows, the two emulator flows, the whole gate.
5. **No adversary pass is required** by the standing rule (no money, no credential, nothing leaves the server,
   and an editor already reads every name the hint shows), but the isolation mutations are must-run in every PR
   that touches a statement. Ships in the next minor after the label printers' 0.18.0.

## Decisions, and what each costs if wrong

| Decision | If wrong |
|---|---|
| Precision over recall; sameness, not likeness | duplicates by other words are missed; loosen `DUP_FLOOR` from the recorded table |
| No margin rule; a floor plus vetoes | a dense kind (ten cables) shows three hints; the property veto and the cap bound it |
| `DUP_FLOOR` measured, exact-only fallback | without a passing cell the feature is exact-only until a better model |
| Import does not run it | someone importing twice has two inventories, both visible and deletable |
| Placement and duplicates stay two routes | one extra forward pass per pause; merge later without a DTO change |
| No photo signal | poorly named things are missed until image similarity lands |
| Boxes match only exactly | a box re-entered under a new name is missed; boxes are few and rarely re-entered |
| Absolute PATCH for **Add** | a rare lost increment between two people; `quantity_delta` fixes it |
| Dismissal per form, nothing stored | a recurring false hint costs a tap each time |
| No score on the wire | a client wanting finer wording needs a contract change |
| Free, no "AI", no `/server` flag | none known; the same choice placement made |

## For the owner to rule on

1. **Persistent dismissal** (a per-item "never suggest this one"), deferred until a recurring false hint is
   reported. Rule now if you already know you want it.
2. **A relative quantity increment** on PATCH for **Add**, before Teams, where two people on one stockroom row
   is ordinary.
3. **The exact-only fallback** if the calibration finds no passing cell: shipping without the meaning signal is
   the decision here; say so if you would rather ship a looser one with some noise.

## Follow-ups

- Image-to-image similarity as a sixth signal (shared with find).
- A sweep of the existing inventory for pairs, with merge.
- The hint on Android's quick-create, the scan sheet's create, rapid add and stow.
- Within-batch duplicates in bulk intake (#376).
- Whether a hint was used — a client-side count, once there is a privacy-clean way to report it.
