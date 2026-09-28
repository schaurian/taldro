# Where does this belong? A new item is offered the box its likes already live in

Design, 2026-09-25. Issue #374. The owner's ask and his three rulings of 2026-09-23 are in the issue; they are
quoted here where they decide something, and every place this design departs from them is marked
**Deviation** with the reason.

A box holds a lot of video cables. Adding another video cable should not mean remembering which box that was:
the new-item form should already say **Goes in: Video cables** before anybody touches the field, and one tap
should be enough to put it somewhere else.

## Goals

- **The place is pre-filled, not offered.** Owner, 2026-09-23: "it should auto-select the box". A new item
  opens with its place already set, with one line saying why; saving without touching it files the item there.
  Changing it is the ordinary picker. No suggestion leaves the field as it is today (the top level).
- **It costs nothing and needs no provider.** Every step runs on this server: the embeddings the search by
  meaning already keeps, the word search, and the item tree. No AI action is spent, no `ai_usage` row is written,
  and the feature works on a self-hosted server with no provider configured and with `TALDRO_EMBEDDINGS=off`.
- **Nothing is moved without the person choosing.** The route only reads. No existing item changes. The form
  is filled in, visibly, before the one tap that writes; a place the person gave or picked is never replaced.
- **Both clients, one wording table**, the web's, which Android maps onto entry by entry.

## Non-goals

- **Tier two of the proposal, the paid AI pick by box name, is not in this release.** Decided below.
- A **"Sort into boxes"** pass for items that have no box (the issue's "later").
- Placement on any create path other than the two named below: Android's Home quick-create panel, the scan
  sheet's create, rapid add and stow keep their current behaviour (follow-ups).
- Learning from refusals. Nothing is recorded; see *The evaluation set*.
- Cross-language placement. See *Known limit*.

## Decisions

### It is not an AI action

A suggestion never calls the provider. The strategy's definition of an AI action
(`docs/strategy/2026-09-18-pricing-and-licence.md`: "one photo autofill or one question to ask taldro") and its
first money rule ("every AI call is covered by a payment already received") apply to provider calls; the search
by meaning is not one and has never been billed. So: no ledger reservation, no allowance check, no limiter, and
**no "AI" in any label** — the owner's naming rule of 2026-09-22 keeps "AI" for controls that spend, and
"by meaning" stays free and unlabelled. The route is available on every server, which is why `GET /server`
gains no flag: an old server answers `404`, and a client reads any failure as "no suggestion".

### Tier two is deferred, and the newest box covers its case

The proposal's tier two ("one paid AI action that reads the box names and picks") would spend an action every
time a new item is typed into an inventory whose likes do not decide — in a young inventory, that is most
items — without a control labelled AI anywhere near it. That breaks the naming rule and the "costs nothing"
goal at once. The owner's own fallback (rule 3, "the box created most recently — the one just added is almost
always the one being filled") answers the young-inventory case tier two was for. **Order in this release:**
(1) the box its likes live in; (3) the newest box; (4) nothing when the inventory has no box. Tier two returns
as a follow-up only if the evaluation set shows rule 3 wrong often enough to pay for, and then behind a control
that says AI. **Deviation** from the owner's order of 2026-09-23; flagged for the coordinator.

### When it appears

- **After an AI draft is applied, and after typing**, whichever happens last: the client asks whenever the
  item's words change (name, description, property values), debounced 500 ms, once they reach three
  characters.
- **Only while the place is open.** A form opened *inside* a box (the web's **New item here**, Android's draft
  screen opened from a place) has a place already; it is never asked about and never replaced. A place the
  person picked in the form is never replaced either — a later answer to earlier words is dropped.
- **Where:** the web's **New item** form, and Android's draft screen (the new-item-from-photo form, which is
  where the owner's cable is photographed). Both show a **Goes in** row with the place, its path, the reason,
  and **Change**.

### How many

**One.** The field is pre-filled, so one place is shown; the picker is one tap away for anything else. A
runner-up would be a second control on a form the owner asked to make calmer.

### How "likes" is computed

1. **The words.** `name`, then brand, then the other property values, then the description — the order
   `ai::find::query_of` already builds and calibrated, extracted as `find::term` and reused, cut to 200
   characters, NUL removed.
2. **The neighbours.** With embeddings: the 8 nearest items by cosine similarity through
   `retrieve::meaning_scored` (scoped twice by inventory, live items only). Without embeddings, or when the
   query cannot be embedded: the word search's 8 best for the **name** alone.
3. **Who votes.** A neighbour votes for its **direct parent** — the innermost box it is in — or for the top
   level. A neighbour that is **itself a box** (holds a live item) does not vote: its words describe its
   contents, and it would vote for the shelf it stands on. A neighbour whose parent is trashed does not vote.
4. **The nearest like decides** (meaning path; revised 2026-09-28, see *The evaluation set*). The nearest
   neighbour must be at least `NEIGHBOUR_FLOOR` (0.86) alike, and at least `NEIGHBOUR_MARGIN` (0.01) more
   alike than the nearest neighbour in any other place; at least two neighbours must exist to compare. The
   answer counts the neighbours in a row, nearest first, that are in that place, out of those plus the first
   one elsewhere: "3 of the 4 things most like this are in it".
5. **The word path** keeps a vote: every neighbour weighs 1, there is no floor (reciprocal-rank scores are
   not similarities), and the place with the most votes wins with **at least two** of them and **more than
   half**.
6. **The top level can win.** When most of the likes are not in a box, the answer is "top level" with its
   reason, which stops rule 3 from filing a thing into the newest box when its kind lives loose.

The answer's reason is the count: "7 of the 8 things most like this are in it". One like is said in the
singular, "The thing most like this is in it" (the nearest thing alone decides, so the API answers 1 of 2),
and every like agreeing is "All 3 things most like this are in it"; the wording is `placeCopy.ts`.

### What a box is, and the newest box

A **box** is an item that holds at least one live item — the definition both clients already use when they
count "1 of them is a box". Rule 3 picks the box **created** most recently, tie-broken by the one **touched**
most recently (its newest live child's `updated_at`), then by id; owner, 2026-09-23.

**Deviation.** The owner wrote that "a box just created for the new cables wins by rule 3 before it has anything
in it". The API has no container marker: an empty box and a torch are the same row, and treating the newest
*item* as a box would file every new thing into whatever was typed last. So an empty box is not a box yet; the
first cable into it is placed by the person (one tap on **Change**, or **New item here** inside the box), and
from then on rule 3 — and soon rule 1 — find it. A "this is a box" marker would close the gap and is a
follow-up for the coordinator to rule on.

### A new inventory

No likes (nothing alike, or nothing at all) → the newest box. No box → no suggestion, and the field says
**Top level** as it does today.

### Never suggested

- A **trashed** box, or a box reached only through trashed neighbours.
- A box of **another inventory**: every statement is scoped to the inventory in the path.
- A box the person **cannot write to**: roles are per inventory and only editors create, so the route is
  `Member<Editor>` and a viewer gets `403`. Inside an inventory an editor may write to every box.
- An empty item (see above), and the new item itself (it does not exist yet).

### Nothing is moved without the person choosing

The route is a read. It writes no row, reserves nothing and moves nothing; a test compares the tables before and
after. The suggestion fills a visible field on a form that has not been saved; **Create item** / **Add** is the
person's act. The two rules the clients enforce, each with a must-run mutation: a place given when the form
opened is never replaced, and a place picked in the form is never replaced.

### Known limit: one language

The search by meaning works within one language (the ask and find designs record it). An English name typed
into a German household scores below the floor against its German likes, so rule 1 abstains and rule 3 answers.
That is a weaker answer, never a confident wrong one. The calibration measures it and records the number.

### The evaluation set

Owner, 2026-09-23: "the accepted/changed pairs are the evaluation set". Every item's current parent **is** the
person's final choice — accepted or changed — so the evaluation needs no recording at all: **leave one out**.
For each item in a box, hide it, run the vote with its own words against the rest, and compare with where it
actually is. `api/tests/placement_calibrate.rs` does exactly that with the real model over a fixture household,
and it is how `NEIGHBOUR_FLOOR` is chosen and later re-checked. No table, no log line, no new data about anybody.

**Revised 2026-09-28.** Leave-one-out alone over a household of near duplicates ("HDMI-Kabel 2 m" beside
"HDMI-Kabel 5 m") chose a rule that never answered a name as a person types it: on staging "Suppentopf",
"Wasserpumpenzange" and "Teddybär" against a kitchen cupboard and a toolbox all got the newest box. The model's
cosines are compressed -- 0.76-0.82 against unrelated things, 0.85-0.90 against the nearest like, and the second
like back in the 0.80s -- so "two likes at or above 0.85" happens only for near duplicates. The calibration now
also asks short typed names, including things that belong in no box (any answer but none is wrong), and the rule
is the lead of the nearest like over the nearest thing elsewhere. The table is in `NEIGHBOUR_FLOOR`'s comment;
at 0.86 / 0.01 it is 29 right, 0 wrong, 69 abstained of 98 German probes, against 19 / 0 / 79 for the old rule.

## The route

```
POST /api/v1/inventories/{inv}/placement        Member<Editor>, the small default body limit
```

```rust
pub struct PlacementRequest { pub name: String, #[serde(default)] pub description: String,
                              #[serde(default)] pub properties: BTreeMap<String, String> }
pub enum PlacementRule { Likes, Top, Newest }                     // lowercase
pub struct PlacementBox { pub id: Uuid, pub name: String, pub number: Option<String>,
                          pub path: Vec<PathEntry> }              // ancestors, root first
pub struct Placement { pub rule: PlacementRule, pub place: Option<PlacementBox>,  // None only for `top`
                       pub likes: u32, pub of: u32 }              // 0 and 0 for `newest`
pub struct PlacementAnswer { pub suggestion: Option<Placement> }  // None: no box in this inventory
```

A POST because the words can be a paragraph; it is safe and idempotent all the same. Empty words are not an
error: they skip rule 1 and answer rule 3. `400`, `401`, `403`, `404`, `413` as every inventory route; `501`
while the contract is published and the implementation is not.

## The clients

- **Web** (`ui/web/src/routes/items/NewPage.tsx`): the *Where and how many* section gains the **Goes in**
  row first. **Change** opens the existing `ItemPicker` with its own title and a third confirm label,
  **Put it here**. The row is not drawn when the form was opened inside a box (the title already says
  **New item here**).
- **Android** (`DraftScreen.kt`): the same row under *What it is*, and **Change** opens an in-screen picker —
  a search field, **Top level**, the rows, **Cancel** and **Put it here — \<name\>** — drawn in the screen's own
  composition rather than a `ModalBottomSheet`, because Maestro cannot reach a second Compose root.
- One wording table: `ui/web/src/routes/items/placeCopy.ts`; `PlaceCopy` in Kotlin maps onto it.

## Testing

API: the vote as a pure function; each scope of the three statements on its own, below the route; the route end
to end with the fake embedder and with embeddings off, with no provider configured; the read-only property; the
contract's `501` and its `403`. Clients: the pure place state, the wiring on the form, the mapping test, a
Compose test of the row and the picker, captures light and dark. Emulator: flows 04, 05 and 22, with 22 asserting
the row is drawn. No new e2e flow: the route spends nothing and 22 already reaches the form.

## Rollout

1. Contract: DTOs, the route answering `501`, `api/openapi.json`, both generated clients, the web schema.
2. API, web and Android in parallel against the contract.
3. The `501` leaves the document, captures, parity rows, the whole gate.
4. No adversary pass is required by the standing rule (no money, no credential, no content leaves), but the
   isolation mutations are must-run in every PR that touches a statement.

## Follow-ups

- A container marker ("this is a box"), which lets rule 3 pick a box before it holds anything.
- Tier two, the AI pick by box name, if the evaluation set earns it, behind a control that says AI.
- Placement on Android's Home quick-create panel, the scan sheet's create, rapid add and stow.
- "Sort into boxes" for items without one.
- Cross-language retrieval, shared with ask and find.
