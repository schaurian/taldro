# Find by photo: Look up takes a photo and finds the item(s) you already have

Design, 2026-09-22. Issue #342. Owner decisions recorded as **Decision**; a decision the owner made on
2026-09-22 and a measurement made for this document are marked as such.

You are standing in the hardware aisle holding a drill bit set. Do you already own one? Today the only way to
answer that is to remember what you called it and type a word the app happens to hold. This feature makes the
photograph the question: point the phone at the thing, and taldro says whether it is already yours and where.

## Goals

- **Look up gains a Photo option**, beside tag, number and QR, on Android and on the web. It answers with the
  item(s) you already have, or says honestly that nothing does.
- **One AI action per look-up**, on the same ledger, the same allowance and the same brake as a draft. Nothing
  about money is new: the route asks the existing reservation path and owns one word, `find`.
- **The same wording on both clients.** The web owns the table; Android maps onto it entry by entry.
- **Nothing new leaves the server.** The photograph goes to the configured provider exactly as a draft's does,
  and is not stored; the matching runs on this server's own embeddings.
- **When nothing matches, the photograph is not wasted:** the same draft opens the new-item form, prefilled,
  with no second provider call.

Two rules the owner gave on 2026-09-22 ride with this work because they touch the same wording table and the
same screen, and splitting them would mean two tables:

- **Call AI if it's AI.** Every control whose action spends an AI action carries "AI" in its visible label.
- **New item should look better,** and its AI controls should read as one clear action rather than a plain
  button with a counter beside it.

## Non-goals

- **Image-to-image similarity** — a CLIP-class model over the photographs items already carry. It is the
  obvious next step and it is not this release: it needs a second model in the image, a second vector column, a
  backfill over every stored photograph, and a calibration of its own. Recorded as the follow-up.
- Drafting a *location* from the photograph; `api/src/ai/draft.rs` refuses one on purpose and nothing here
  changes that.
- Finding across inventories. A look-up is scoped to one inventory, as `POST /inventories/{inv}/ai/ask` is.
- Routing a drafted barcode or serial straight to the tag lookup before spending a search. Worth doing;
  a follow-up, because it changes what the route answers and was not decided here.
- Teaching the matcher anything. Nothing is stored, nothing is fed back, no example is kept.

## The flow

1. Look up (Home's **Look up** on Android, `/inv/{inv}/lookup` on the web) offers **AI photo** beside the tag
   field and **Scan a QR code**. The option exists only when `GET /server` says `ai.find`.
2. The person takes or picks a photograph. The client compresses it exactly as it does for a new item's photo.
3. `POST /inventories/{inv}/ai/find` — one multipart-free JSON body carrying the same `image` object item
   create takes, the same limits, the same 415 and the same pixel 413.
4. The server drafts the item in **one** provider call — the draft's rules and the draft's photograph, in
   this route's own user turn and under this route's own schema, which also asks what **this inventory**
   would call the thing (see *The draft names the thing in the inventory's language too*, 2026-09-23) —
   builds a search term per name, runs the inventory's own **search by meaning** for each and keeps every
   item's best score, and answers with the draft, the candidates and whether it is sure.
5. The client shows one of three states (below) and, in every one of them, offers **Create it from this photo**,
   which opens the new-item form with the draft already applied. No second AI call: the draft came back with
   the answer.

### The three states

| State | When | Heading | What is shown |
|---|---|---|---|
| **Sure** | `sure` is true | **Looks like: \<name\>** | The one item, as an item row with its place. The rest of the candidates are behind **Not it?** |
| **Not sure** | candidates, `sure` false | **Could be one of these** | Every candidate, best first, as item rows with their places |
| **Nothing** | no candidates | **Nothing you have matches** | The drafted name, and **Create it from this photo** as the one action |

**Decision (2026-09-22):** the result surface is titled **Found with AI**, and the Look up option is
**AI photo** — the naming rule above.

**Create it from this photo** is offered in all three states, not only the third. The measurement below is
why: with the model this server ships, an item the inventory does *not* have still scores close to the nearest
thing it does, so "Nothing you have matches" is rare and "Could be one of these" is often the honest way of
saying "none of these". A person looking at three rows that are not it needs the way forward on that screen.

## The route

```
POST /api/v1/inventories/{inv}/ai/find
```

`Member<Viewer>`, like `ai/ask` and unlike `ai/draft`: finding what you already own is reading, and a viewer
may already spend the covering plan's allowance by asking a question. The **write** that follows — *Create it
from this photo* — is gated by `caps.write` on the client and by the item routes on the server, exactly as the
lookup screen already gates its create actions.

It sits on the image-limit router beside `draft` (`ai::routes(image_body_limit)`), because it carries the same
photograph.

**Request**

```rust
/// One photograph. The same `image` object item create and update take, and the same object
/// `DraftRequest` takes: a client that already compresses a JPEG for an item sends exactly that.
pub struct FindRequest { pub image: ImageWrite }
```

**Response `200`**

```rust
pub struct FindAnswer {
    /// The draft the provider made of the photograph -- the same object `POST …/ai/draft`
    /// returns, from the same call. What "Create it from this photo" fills the form with.
    pub draft: AiDraft,
    /// The items this inventory holds that the draft is nearest to, best first, at most five.
    pub candidates: Vec<FindCandidate>,
    /// One candidate stands clear of the rest and is worth naming. Never true on the word path.
    pub sure: bool,
    /// Which half found these: `meaning` (the embeddings) or `words` (the fallback).
    pub matched: FindMatch,
}

pub struct FindCandidate {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. Cosine similarity when `matched` is `meaning`, a reciprocal-rank score when
    /// it is `words`; comparable inside one answer and meaningless between two.
    pub score: f32,
}

pub enum FindMatch { Meaning, Words }   // serialised lowercase
```

`FindCandidate` flattens a whole `ItemDto`, as `SearchHit` does and for the same reason: the result list is the
item row both clients already draw, so what a person sees here is byte for byte what they see in the list, and
the two cannot drift. `item_id`, `name`, `number` and `image.thumb_url` — everything the result needs — are
fields of that object.

`GET /api/v1/server` gains **`ai.find: bool`**: whether this route exists on this server. It is
`provider configured` today, the same value as `ai.drafts`, and it is a field of its own so that the Look up
screen depends on *find* and not on *drafts* — the two are gated separately the first time anything (a plan, a
provider without vision, an operator switch) gates one and not the other, and that day should not be a change
in three clients. `ai.smart_search` already says whether the meaning half exists; a client may use it to
explain a thinner answer, and does not need it to draw the button.

### What the server does, in order

Every cheap refusal is before the expensive call, exactly as `draft` orders them:

1. No provider → `503 unavailable`, `details.reason = "ai_disabled"`.
2. The **draft's own per-minute limiter** (`state.ai_limiter`, `TALDRO_AI_DRAFTS_PER_MIN`) → `429`.
   **Decision:** no new limiter and no new environment variable. A find is the draft's provider call with the
   draft's prompt at the draft's price; a person alternating the two is one person photographing at one rate,
   and two independent buckets of twenty would let them photograph forty times a minute. One brake on one
   phone is what the limiter is for, and a self-hoster has nothing new to learn.
3. The image is decoded and probed off the runtime — the item rules, so nothing is reserved for a file this
   API would not store. Not a full decode: a find stores nothing.
4. `ledger::reserve(&state, user, Some(inv), Kind::Find)` — the taste, the plan's allowance, the seat, the
   instance's daily cap, all of it, unchanged. This route writes **no money code**.
5. The provider call: `find::request(&photo, &user)` — `prompt::SYSTEM` unchanged, `find::user_turn(&names)`
   carrying the sample, `prompt::find_schema()` (the draft's plus `alternatives`), `schema_name = "find"`.
   One call, at the draft's price plus 386 input tokens; a "maybe" adds the gate's second call (step 9).
6. `ledger::settle_answer(…)` reads the answer once, in the one function draft and ask settle through, and
   `ledger::settle_failure(…)` decides what a failure does to the reservation — #293's rule, released only
   when the provider never accepted the request; #299/#313's `unparsed` and `degenerate` outcomes.
7. `draft::normalise(…)` — the same rules, including the refusal of a drafted location — and
   `find::normalise_alternatives(…)` beside it, which holds the extra names to the rules a name is held to.
8. The queries (`find::terms_of`), the searches, the best score per item, the candidates, the `sure` rule.
9. Only when that answer is "maybe" on the meaning path: the absence gate (*Absence*, below) — a second
   provider call under the same action (`ledger::attach`), with its own 8 s timeout, that can only turn the
   "maybe" into "nothing".

The **item-limit guard does not apply to this route.** Finding what you already have must keep working when
the covering plan is full; the refusal belongs where the create is. `ai/find` is therefore not in the guarded
route table, and that is a rule with a test.

### From the draft to a search term

```rust
/// The draft as a search term: what a person would say about the thing, in that order.
///
/// Name, brand, then the other property values, then the description. Not the tags (a model's
/// category guess, and not measured), not the serial and not the barcode -- a serial in a search
/// term pulls the nearest number-shaped noise and answers nothing.
pub fn query_of(draft: &AiDraft) -> String
```

Cut to `search::QUERY_MAX` (200 characters, on a char boundary) so the word half's `ilike` pattern stays
bounded and both halves see the same text a typed search would. `normalise` has already stripped NUL from
every field it returns, so the term cannot carry one.

### The draft names the thing in the inventory's language too (2026-09-23, #342)

**The finding.** On staging (`sha-d451827`, the smoke inventory `Haushalt (AI slice 2 smoke)`, German
items) four real photographs all answered `200` and all answered `sure: false` — and **three of the four
things that inventory holds came back with no candidate at all**. The provider drafts `cordless drill`;
the item is `Bohrmaschine`; the shipped embedder scores that pair at **0.8018**, under the `FLOOR` of 0.82.
The same thing said in German scores 0.8835 and would be `sure`. The design's own *Follow-ups* named this
as "cross-language retrieval, the limit this design shares with ask taldro"; it is not a limit anyone can
live with on a German household's inventory, so it is fixed here.

**The change.** The find call — still **one** provider call, at the draft's price — also asks the provider
to name the thing the way THIS inventory names things:

- the request carries a sample of the inventory's own item names: `retrieve::recent_names`, **names only**,
  **live only**, **the twelve most recently touched** (`find::SAMPLE_NAMES`), in the user turn;
- the response schema is the draft's schema **plus one field**, `alternatives: [string]`, required, last
  (`prompt::find_schema`). Closed object throughout, #250's rule. The **draft route's own schema and prompt
  are byte-identical to what they were** and `AiDraft`'s wire shape does not change — the alternatives are
  a search term and they die in the handler, so neither generated client nor `api/openapi.json` moves;
- `find::normalise_alternatives` holds the answer to the item rules a name is held to (NUL and control
  characters out, trimmed, cut to `NAME_MAX`), drops the drafted name repeated and duplicates, and caps at
  four (`find::MAX_ALTERNATIVES`);
- `find::terms_of` makes one search term per surviving name, **in `query_of`'s shape with the first word
  swapped** (`query_named`), so every term's score lands on the scale the `sure` rule was calibrated
  against. Each term is embedded and asked separately and **each item keeps its best score** — a thing has
  one best answer, not an average of the words that found it.

**The cost, measured** (`POST /v1/messages/count_tokens`, `claude-sonnet-5`, as #313 measured):
**+386 input tokens per find**, whatever the photograph — +142 for the schema's new field and its
description, +160 for the instruction, +84 for the twelve names — and about **+45 output tokens** for the
list itself (measured over 35 real answers). Against a 1024×768 photograph that is 2 670 input tokens
instead of 2 284. Money is otherwise untouched: one action, one reservation, one settle, #293's rule.

**Privacy.** The twelve names go to the provider. That is inside this spec's data flow and strictly thinner
than what is already there: *Ask taldro* (#282) sends up to forty items' **name, description, path,
quantity and timestamp** to the same provider. A find sends a dozen names and nothing else — no
description, no property, no id, no path, no quantity — scoped to the one inventory being searched and
excluding the trash. It is not a list the model picks an item from; it is how it learns what language the
inventory is written in. The Settings paragraph needs no new sentence: photographs and questions already go
to the configured provider and nothing is stored there.

**Correction (2026-10-02):** "Nothing is stored there" was false; Anthropic deletes API data within 30 days. The paragraph now reads "Photos and questions are sent to Anthropic to draft items and answer questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic." (own endpoint: "…sent to your own AI endpoint… What it keeps depends on that endpoint."); `ui/web/src/ai/copy.ts::privacyCopy` is the wording.

**The measurement** (`api/tests/fixtures/find_calibration_alternatives.json` — the same 35 terms and 17
passages, with the alternatives a REAL provider gave for each; 35 calls, **0.1175 USD**):

| | sure and right | sure and wrong | empty | best candidate is the right one |
|---|---|---|---|---|
| before, `FLOOR` 0.82 (what shipped) | 11 | 0 | 7 | 23/24 |
| before, `FLOOR` 0.79 | 11 | 0 | 0 | 23/24 |
| **after, `FLOOR` 0.79** | **15** | **0** | **0** | **24/24** |

Four more confident, correct answers, and **every one of the four is an English draft of a German item** —
`screwdriver-en`, `saw-en`, `ladder-en`, `torch-en`. `container-en`'s best candidate stops being the wrong
one (`Aktenordner`, 0.8100) and becomes the right one (`Regal A`, 0.8267). Nothing is bought on the other
side: not one of the eleven photographs of a thing the inventory does not hold, or could honestly hold two
of, is answered `sure`, and the absent ones move by hundredths (`none-shoe-en` 0.7967 → 0.7993).

**Why `query_named` and not the bare name.** Measured both ways over the same 35 (`find_calibrate.rs`,
`FIND_CALIBRATION_ALTERNATIVE_SHAPE`): the bare alternative gives **13 sure / 0 false-sure / 0 empty and
22/24**, which is *worse than doing nothing* on the retrieval itself — a bare name scores every item of a
seventeen-item inventory into the high 0.8s and two photographs that were already found stop being found.
The drafted shape gives 15 and 24/24.

**Not done here, on purpose.** The word half (`TALDRO_EMBEDDINGS=off`) still searches the drafted term
alone: its scores are reciprocal-rank scores and a best-of across several such lists is a number nothing
has measured. See *Follow-ups*.

### Matching

**With embeddings on** (`ai.smart_search`), the candidates come from the **meaning half alone**, scored by
cosine similarity:

```rust
/// The nearest items and how near, scoped twice over exactly as `meaning` is.
pub async fn meaning_scored(
    pool: &PgPool, inventory_id: Uuid, query_vector: &[f32], limit: i64,
) -> AppResult<Vec<(Uuid, f32)>>   // 1 - (text_vec <=> $2::text::vector)
```

Not the fused list `GET /search` uses. `retrieve::fuse` is reciprocal-rank fusion, whose scores are
`1/(60+rank)` — 0.0164 for the first and 0.0161 for the second — and a margin rule on those numbers is a
rule about nothing. The two orderings cannot be put on one scale; that is the argument `api/src/ai/retrieve.rs`
already makes about weighting them, and it applies with more force here, where the answer is a claim rather
than a list. The measurement below shows the meaning half finds an exact German name anyway: `Bohrmaschine`
against a German draft scores 0.93 and wins by 0.08.

**With embeddings off** (`TALDRO_EMBEDDINGS=off`), the route still works: `retrieve::hits` with no embedder is
the word list and nothing else. `matched` is `words`, the scores are the reciprocal-rank ones, the floor and
the margin are not applied — they are calibrated for cosine similarity and mean nothing here — and **`sure` is
never true**. A self-hosted instance without pgvector gets "Could be one of these" and never a false
"Looks like".

### The `sure` rule, and the numbers behind it

```rust
/// At most this many candidates in one answer.
pub const CANDIDATES: usize = 5;
/// Below this cosine similarity nothing is offered at all. 0.82 until 2026-09-23; see below.
pub const FLOOR: f32 = 0.79;
/// `sure` needs the best candidate at least this near…
pub const SURE_FLOOR: f32 = 0.87;
/// …and this far clear of the second.
pub const SURE_MARGIN: f32 = 0.040;
/// A candidate this far behind the best is not part of the same question.
pub const SPREAD: f32 = 0.03;
```

Given the scored list, best first:

1. Drop everything below `FLOOR`; keep at most `CANDIDATES`.
2. Cut the tail that is more than `SPREAD` behind the best — **but never below two**, because "could be one of
   these" is a comparison and a comparison of one is a claim.
3. Empty → **Nothing you have matches**.
4. `sure` = `best.score >= SURE_FLOOR` **and** (`candidates.len() == 1` or `best.score - second.score >= SURE_MARGIN`).

**These four numbers belong to `intfloat/multilingual-e5-small@614241f6` and to nothing else.** They live
beside `MODEL_ID`, and a model change is a recalibration as well as a migration.

**What was measured, 2026-09-22.** Staging's smoke inventory `Haushalt (AI slice 2 smoke)`
(`01a0bb07-9bbe-7683-a56c-059543267492`): 17 items, German names and descriptions, no properties, no tags, no
photographs. The shipped model and the shipped text shapes (`passage_text`, `query_text`, mean pooling over the
attention mask, L2 normalisation — the arithmetic of `api/src/ai/embed/bert.rs`) were run over the inventory's
17 passages and over **35 search terms** built the way `query_of` builds one: 24 from drafts of items the
inventory *has* (12 items, German and English, plus one container and one brand-less drill), 8 from items it
does *not* have (coffee machine, bicycle helmet, banana, running shoe, acoustic guitar), and 3 deliberately
ambiguous ("a cordless power tool", "a metal shelf"). Cosine similarity is what pgvector's `1 - (a <=> b)`
returns.

**Cost: 0.00 USD of the 0.30 USD budget.** No provider call was needed: the draft half is the existing prompt,
unchanged, and what had to be calibrated is the retrieval half, which needs no provider and wrote no row on
staging.

| Group | n | best score | margin (best − second) |
|---|---|---|---|
| Items the inventory has, top-1 correct (23 of 24) | 24 | 0.839 – 0.964 | 0.010 – 0.121 |
| Items the inventory does **not** have | 8 | 0.813 – **0.895** | 0.001 – **0.0289** |
| Deliberately ambiguous | 3 | 0.852 – 0.908 | 0.019 – **0.0362** |

Read the second column first, because it is the finding that shapes the whole design: **an absolute score
cannot tell an item you own from one you do not.** A coffee machine scores 0.867 against a laser printer and a
bicycle helmet 0.895 against a torch, while a correct English draft of a German candle scores 0.841. The
floor is therefore a weak filter, and it is not what carries the answer.

> **Superseded for `FLOOR` only, 2026-09-23.** The numbers in this paragraph and the two tables above are the
> 2026-09-22 measurement, made by hand before `find_calibrate.rs` existed. The committed fixture
> `api/tests/fixtures/find_calibration.json` is the re-measurement made by that harness on 2026-09-23 and it
> is what `api/tests/find_rule.rs` asserts; on it, 0.82 emptied the list for **seven** of the 35 photographs,
> **three of them correct English drafts of German items**. `FLOOR` is therefore **0.79** and not 0.82 — see
> *The draft names the thing in the inventory's language too* above, and `find::FLOOR`, for the table. Nothing
> in it moves `SURE_FLOOR` or `SURE_MARGIN`: the count of confident answers is identical at 0.82, 0.80 and
> 0.79, which is the measurement saying the floor was never the number carrying the claim.

**The margin is.** At 0.040 the rule is `sure` for 13 of the 24 queries whose item the inventory holds, every
one of them correct, and `sure` for **none** of the 8 absent items and **none** of the 3 ambiguous ones. The
headroom is 0.0111 above the highest margin an absent item produced and 0.0038 above the highest an ambiguous
one did. `SURE_FLOOR` at 0.87 is the second, independent guard: it costs one true "Looks like" out of 24 (a
correct English screwdriver at 0.866) and it is cheap insurance against a small inventory where two poor
matches happen to be far apart.

**Why the description is in the search term.** The decided shape was "name + brand + the property values". It
was measured both ways. Without the description: 22 of 24 top-1 correct, and the highest margin an absent item
produced is **0.0364** against a 0.040 threshold — 0.0036 of headroom, which is not a rule, it is a
coincidence. With it: 23 of 24, and 0.0289 — three times the headroom on exactly the error that costs trust,
a confident "Looks like" for something you do not own. The description is part of the same draft and costs
nothing.

**A known limit, written down rather than fixed here.** Every English draft still found its German item, but
the margins are systematically smaller: eight of the ten correct-but-not-sure results are English drafts of
German items. The practical effect of photographing a German household with an English-speaking model is
"Could be one of these" where a German draft would have said "Looks like" — a weaker answer, never a wrong
one. That is the same limit the ask design records, and the same fix would fix both.

### Absence: measured (2026-09-28), then gated (2026-10-03, #408)

**The finding.** An adversary pass before 0.17.0 (MEDIUM) showed that with embeddings on, **Nothing you have
matches** is practically unreachable. Every absent photograph in `find_calibration_alternatives.json` comes
back as "Could be one of these" with 4–5 rows. A second cause turned up in an inventory whose names all share
a prefix (the e2e flows' `e2e …`): the provider copies the prefix onto the name it is asked for (`e2e TV`),
and that lifts every item.

**Re-measured on w0 with the real model.** The two Haushalt fixtures reproduce byte-identical. A third
fixture, `api/tests/fixtures/find_calibration_e2e.json`, covers the same-prefix inventory: 16 items as
`app/e2e/seed.sh` and the flows create them, and ten photographs each measured three ways (drafted term
alone, `+prefix`, `+plain`).

| | absent photographs: best | absent: margin | present and correct: lowest margins |
|---|---|---|---|
| Haushalt, with alternatives (production) | 0.7993 – 0.8707 | 0.0005 – **0.0138** | 0.0014 (`container-de`), **0.0156** (`container-en`), 0.0160 |
| Haushalt, drafted term alone | 0.7967 – 0.8707 | 0.0005 – 0.0148 | 0.0022, 0.0033, 0.0099 |
| e2e inventory, `+prefix` | 0.8334 – 0.8770 | 0.0003 – 0.0066 | — |
| e2e inventory, `+plain` | 0.7941 – 0.8310 | 0.0000 – 0.0075 | — |

**What was considered, and why none of it ships.** The target was at least 0.005 of headroom on both
sides, and never a wrong `sure`.

- **A margin rule** (best − second below ~0.015 → no candidates) has **0.0018** of headroom on the production
  path: 0.0138 against 0.0156. It also loses `container-de` and `ambiguous-tool-de`. With no alternatives,
  which the prompt allows, the two classes overlap completely. Best − third, best − sixth and best − the
  mean of the next five do no better (≤ 0.0020, or overlapping).
- **Keeping the inventory's wording out of the alternatives** removes the prefix lift (0.027–0.046 on every
  e2e row) but not the noise: without the prefix every absent e2e photo still scores 0.79–0.83 and none
  becomes "nothing". The instruction is also what made four English drafts of German items `sure` (above),
  so dropping it costs exactly what #342 bought.
- **Dropping `max(2)`** moves no absent verdict, because every absent margin is inside `SPREAD`. As `decide`
  is written it would make `jars-en` `sure` through the one-candidate branch at a margin below
  `SURE_MARGIN`.
- **A floor on the word path** has nothing to stand on. Those are reciprocal-rank scores, and every
  word-path hit is already a literal substring match.

**So `decide` is unchanged.** What holds is the claim: not one of the 30 e2e rows is `sure`, even the
`+prefix` rows at up to 0.8770 (`find_rule.rs`, `the_same_prefix_inventory_is_never_sure`). The honest
answer to an absent photograph stays "Could be one of these", with **Create it from this photo** on the same
screen. That is why *The three states* offers it in all three. #408 lists the options that remain: a
per-inventory baseline over all scores, a reranker, and wording for a flat list.

#### The absence gate (2026-10-03, #408, shipped)

**The rule.** Only when `decide` answers "maybe" on the meaning path, the photograph goes back to the provider
with the names of the floored top five (`find::verify_shown`: at or above `FLOOR`, at most `CANDIDATES`, best
first, before the spread cut) and one question (`find::VERIFY_SYSTEM`): is one of these entries the thing,
answer its number or 0 for none. Names only, numbered; no description, path or id.

- **0 (none)** → the answer is "nothing": no candidates, `sure` false, and the draft still comes back, so
  **Create it from this photo** works as before.
- **Any pick** → the shipped list is returned **unchanged**: never narrowed to the pick, never made `sure`.
  The verifier is good at "is any of these it?" and unreliable at "which one?" (#485: a pick-as-answer made
  4–5 wrong `sure`, overriding a correct one on a drill/driver).
- **Any failure** — a timeout, a provider error, prose, a number outside the list — keeps the "maybe". The
  gate fails open to the answer every find gave before it, never to "nothing".
- A `sure`, an empty answer and the word path (`TALDRO_EMBEDDINGS=off`) never make the call.

**Money.** The second call is a further call of the same reserved action: `ledger::attach` writes a row with
its own tokens and cost under the first row's `action_id`, so a verified find is still **one action** and
moves every allowance by one. A failure the provider reported tokens for is attached the same way; a timeout
reports none and adds no row. About $0.003 per verified find (1 454 in / 8 out tokens at $2/$10).

**Time.** `find::VERIFY_TIMEOUT` is 8 s, fixed. The route's deadline is `TALDRO_AI_TIMEOUT + FIND_MARGIN` (15 s,
#379), and a compile-time assertion keeps `VERIFY_TIMEOUT + AI_ROUTE_MARGIN` (5 s for the upload and the
search) inside `FIND_MARGIN`. A slow local model that cannot answer in 8 s gets the shipped "maybe".

**Chosen after one run, confirmed on a fresh one.** The gate was defined after run 1 of #485 (24 photographs,
41 cases: absent → nothing 16/17, present kept 24/24, wrong sure 0), so it was confirmed on a new set written
and committed before any run: `ai/eval/find/fresh.json`, 33 new absent Commons photographs run against both
calibration households (66 cases) and 23 new photographs of things Haushalt holds. `ai_eval --find-fresh` runs
the whole find path: the real find call, the shipped terms, the shipped e5 embedder over the committed
passages, `decide`, and the gate. Bar fixed beforehand: absent → nothing ≥ 80 %, present kept (the same
answer as the shipped rule) ≥ 95 %, wrong sure 0. One run of `claude-sonnet-5`, no tuning:

| | absent → nothing | present kept | wrong sure | verify calls |
|---|---|---|---|---|
| shipped rule alone | 1/66 | — | 0 | 0 |
| absence gate | **66/66 (100 %)** | **23/23 (100 %)** | **0** | 88 of 89 (0 failed) |

Verify call p50 1.5 s, p95 1.8 s. Every case but one was a "maybe" on this set, so the gate runs on almost
every find of a real photograph; its cost is the line above. The table and log are in `ai/eval/find/results/`.

## Money, limits and refusals

One AI action per call, under its own word.

- **`ai_usage.kind` gains `find`.** `0006_ai_usage.sql` admits `('draft','ask')`; the migration replaces that
  constraint with `('draft','ask','find')`. Additive, and it takes the next free number at the time it is
  written (`0011` is on `main` and the plans lane holds `0012`).
- **The reservation path is the draft's, untouched:** `ledger::reserve` decides who pays — the taste for an
  account no plan covers, the covering plan's allowance through `plan::charge` once PR 7 of the plans API plan
  lands, the AI seat, the instance's daily cap — and `settle_answer` / `settle_failure` decide what the answer
  or the failure did to it. An action is released only when the provider never accepted the request.
- **The brake is the draft's** (see above).
- **`GET /me/ai` needs no change.** One allowance covers drafts, questions and finds; the counter beside the
  Look up option is the one both clients already compute from `MyAi`.

| Situation | Answer | What both clients already say |
|---|---|---|
| No provider on this server | `503` `unavailable`, `reason: ai_disabled` | the option is not drawn (`ai.find` is false) |
| The plan sells no AI | `403` `forbidden`, `reason: plan_no_ai` | `PlanCopy` / `plan/copy.ts` (#330, #337) |
| The allowance is spent | `403`, `reason: plan_allowance_used` (+ `resets_at`) | the same |
| The plan lapsed | `403`, `reason: plan_expired` | the same |
| The AI seats are taken | `403`, `reason: plan_seats_used` | the same |
| The lifetime taste is spent | `403`, `reason: ai_allowance_used` | "Your free AI actions are used up." |
| The address is unconfirmed | `403`, `reason: email_unverified` | "Confirm your email address to use AI." |
| The provider failed or timed out | `502`, `reason: ai_provider` | one line: **No match this time** |
| Too many per minute | `429` + `Retry-After` | the same one line |
| The image is too large / not an image | `413` / `415` | the picker's own words |

The item limit is deliberately absent: see above.

## Privacy

Exactly the draft's, and the Settings paragraph already says it: *"Photos and questions are sent to the
configured AI provider to draft items and answer questions. Nothing is stored there."* The photograph reaches
`ai/find` in the request body, is decoded to bytes in memory, is sent to the provider that a draft already
goes to, and is dropped when the handler returns. **Nothing writes it:** no thumbnail is made, no item is
created, no row holds it, and the `ai_usage` row holds tokens and a cost and no content. The egress is one the
operator already allowed. The search runs on this server's own embeddings and leaves it not at all.

**Correction (2026-10-02):** "Nothing is stored there" was false; Anthropic deletes API data within 30 days. The paragraph now reads "Photos and questions are sent to Anthropic to draft items and answer questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic." (own endpoint: "…sent to your own AI endpoint… What it keeps depends on that endpoint."); `ui/web/src/ai/copy.ts::privacyCopy` is the wording.

The provider's prose about a failure is logged and never echoed, as everywhere else in `api/src/ai/`.

## Naming: call AI if it's AI

**Owner decision, 2026-09-22.** Every control whose action spends an AI action — goes to the provider and
costs somebody money — carries "AI" in its visible label, on both clients. The **local** search by meaning
does not: it is free, it needs no provider, nothing leaves the server, and it keeps "by meaning".

| id | Control | Was | Is |
|---|---|---|---|
| `draft.action` | The create form's draft button | Draft from photo | **AI draft from photo** |
| `draft.switch` | The Settings switch that drafts automatically | Draft items from photos automatically | **AI draft from photos automatically** |
| `ask.entry` | The way in to the chat, from the nav and from Home | Ask taldro | **Ask AI** |
| `ask.heading` | The chat screen's own name | Ask taldro | **Ask taldro** (unchanged) |
| `ask.send` | The button that sends a question | Ask | **Ask AI** |
| `find.option` | The new Look up option | — | **AI photo** |
| `find.heading` | The result surface | — | **Found with AI** |

**Decision:** the screen keeps the name **Ask taldro** and its entry says **Ask AI**. The entry is the control
that spends; the screen is a place, and "Ask taldro" is what the spec, both clients, the threads list and the
privacy paragraph have called it since slice 2. Renaming a place to satisfy a rule about controls would cost
five strings and buy nothing.

The rule is kept by a test rather than by care: both copy tables export the spending controls as a named map,
and a table-driven test asserts every label in it contains `AI`.

## New item: one clear AI action, and a form that looks like one

**Owner decision, 2026-09-22.** The new-item form's AI controls are today a plain outline button with a
counter and a "generic model" note loose beside it, and the form around it is a stack of undifferentiated
fields. Both get a pass, on the web first and on Android mirroring it. This is independent of the route above
and ships before it.

- **One AI action, not a button in a row of text.** The draft control becomes a single full-width action on
  the photo block it belongs to — **AI draft from photo** — with what is left of the allowance and the
  "generic model" note as its own quiet second line beneath it, not as siblings competing for the same row.
  While it runs, the action itself carries the progress; the live region stays where it is.
- **The drafted marks become chips, and a chip is how you undo it.** Today "drafted" is a word in Mantine's
  `description` slot and the way to drop a drafted value is a separate Remove control. One chip per drafted
  field, in the field's own label row, carrying the word and the dismiss; dismissing clears the field and the
  mark in one gesture.
- **The form gets structure:** the photo and its AI action, then what the thing is (name, description), then
  where and how many, then the details (properties, tags). Section headings, not cards — the app's surfaces
  are already `--taldro-surface` panels and another radius inside one reads as a second app.
- **The palette does not move.** Teal (`teal[7]` light, `teal[4]` dark) stays the one accent; the AI action is
  the filled one and everything else on the form is quiet. The item screen's property rows were fixed this
  morning in #326 and this form adopts that treatment rather than inventing a second.
- Light and dark captures, before and after, on both clients.

The find-by-photo result's **Create it from this photo** lands on this form, so the two changes meet: the
hand-off must arrive on the improved layout with its drafted chips already showing.

## Testing

**API.** The `FakeProvider` already in `api/src/ai/fake.rs` serves `CANNED_DRAFT`, so the whole route is
deterministic and free. Unit tests, without a database, for `query_of` and for the pure `sure`/cut function
over synthetic scores — the floor, the margin, the spread, the never-below-two rule, the singleton, and the
word path's `sure = false`. Integration tests, on `#[sqlx::test]`, for: one row in `ai_usage` per call with
`kind = 'find'` whatever the outcome; a candidate from another inventory is impossible (the query is scoped
twice and `hydrate` a third time); the image never reaches any table; every refusal above; the route absent
from the item-limit guard's table; `501` until the implementation lands. A fixture of the 35 measured terms
against the 17 measured passages, with the model's own vectors recorded, keeps the thresholds honest: the
calibration is a test, not a comment.

**Clients.** Component tests with fakes for the three states, the counter, the refusals and the hand-off;
the table-driven naming test on both copy tables; screenshots light and dark for every new surface, and the
parity rows that pin the two clients to one wording. A real-browser pass under the real CSP for the web, as
#225 established — jsdom enforces no policy, and this surface posts an image.

**Android e2e.** A new flow, **opt-in exactly as `22-photo-draft` is**: it calls a real provider, it costs
about a cent, it signs in as the staging owner (exempt from the taste and from the daily cap), and it is left
out of the default selection with one loud line when `.env.e2e` carries no owner credentials. It asserts
structure and never wording — a model's words differ on every run.

## Rollout

1. The naming pass and the new-item design pass, on both clients. They touch no API and can ship at once.
2. The contract: the DTOs, the route answering `501`, `ai.find`, the regenerated `api/openapi.json`, both
   generated clients and the web schema. Client lanes start here.
3. The API implementation. Verified on staging against the smoke inventory: a photograph of something the
   inventory holds, one that it does not, and one with `TALDRO_EMBEDDINGS=off` behaviour asserted by test.
4. Web and Android, in parallel against the contract.
5. Captures, parity rows, the opt-in e2e flow, the whole gate.
6. **One adversary pass** before the release (the standing rule for a security-relevant feature): money — an
   action is always counted; privacy — the image never persists; isolation — a candidate can only ever be an
   item of the caller's own inventory.
7. Release.

## Follow-ups

- **Image-to-image similarity** (the non-goal above): match the photograph against the photographs items
  already carry. The single largest improvement available to this feature.
- **A drafted barcode or serial short-circuits the search** into the existing tag lookup, which is exact.
- **Tags in the search term**, measured rather than assumed.
- **A nameless draft should settle `degenerate`, not `ok`** — in `ai/draft` and `ai/find` together, so the two
  handlers cannot drift.
- **Cross-language retrieval on the WORD half.** The meaning half is answered (2026-09-23, above): the
  provider names the thing in the inventory's language and every name is searched. `TALDRO_EMBEDDINGS=off`
  still searches the drafted term alone, because a best-of across several reciprocal-rank lists is a number
  nothing has measured. An `ilike` for a German alternative name would be exact and free; measure it first.
- **Image-to-image similarity is still the largest improvement available**, and it is the one thing the
  alternatives cannot reach: a photograph of a thing whose name nobody would guess.
