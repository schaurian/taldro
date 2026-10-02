# The draft evaluation set

Measurement, not training. Nothing here is ever sent anywhere but the provider under test, and
nothing that comes back is kept beyond the run.

## What a set looks like

A directory, outside this repository, of photographs with the right answers beside them:

    drill.jpg      drill.json
    kettle.jpg     kettle.json
    ...

Each `NAME.json` is what a careful person would have typed:

```json
{ "name": "Cordless drill", "properties": { "brand": "Bosch", "colour": "green" } }
```

Only `name` and `properties` are scored. A photograph whose truth names no property is left out of
the property means rather than counted as perfect.

**The brand.** The owner's convention (#185, 2026-09-21): a draft puts the brand in the name when it
helps tell things apart ("Bosch cordless drill"), and always carries it as a `brand` property when
one is identifiable. A truth keeps a generic name and the brand as a property. Both are right, so
the two name metrics take the truth's `brand` out of both names first -- whole words, case aside --
and "Bosch cordless drill" against "Cordless drill" with brand Bosch scores as exact. Only the
truth's brand goes: a draft that names the wrong maker keeps it in the name and loses for it.
Names are compared word for word (letters and digits; "Black & Decker" and "BLACK+DECKER" are the
same two words), not character for character.

The `brand` column is exact match of the `brand` property, over the photographs whose truth names a
brand. A draft that names a brand where the truth names none is counted apart, because the truth
may be the one that missed a printed logo.

A few dozen photographs are enough to tell two providers apart; a few hundred are enough to quote.
The owner's household set is private and is not in this repository, and never will be.

## Running it

```bash
export TALDRO_AI_PROVIDER=anthropic TALDRO_AI_API_KEY=... \
       TALDRO_AI_PRICE_INPUT_PER_MTOK=2 TALDRO_AI_PRICE_OUTPUT_PER_MTOK=10
cargo run --bin ai_eval -- --photos ~/photos/eval --model claude-sonnet-5 > sonnet-5.tsv
cargo run --bin ai_eval -- --photos ~/photos/eval --limit 10        # a cheap smoke run first
```

Per-photo scores go to stdout as TSV; the summary goes to stderr. **Every run spends real money at
the provider** — run `--limit 10` first and read the mean cost before the whole set.

`ai_eval` is not in the deployed image: `deploy/Dockerfile` builds `--bin taldro` and nothing else.

## What the numbers are for

`mean cost / draft` is the figure the price list waits for: multiply it by the drafts a plan
includes and that is the floor under the plan. `name token F1` is what separates a cheap model
from a wrong one; `name exact` is the hard number to quote. Numbers from a run go into the docs
with the model id, the date and the size of the set beside them — a figure without those three is
not a measurement.

## Bulk set

Bulk intake (issue #376) is measured on its own set: one photograph of a shelf, a drawer, an open
box or a wall, and every thing in it a careful person would catalogue, each with its box.
`ai/eval/bulk/manifest.json` is the set: per photograph its file name, source, URL, page, author
and licence, and the truth -- `things`, each `{name, quantity, box}` with `box` as
`[x0, y0, x1, y1]` in thousandths of the photograph **as displayed** (EXIF-oriented). The
photographs themselves never enter this repository:

```bash
bash ai/eval/bulk/fetch.sh                   # downloads into ~/Pictures/taldro-eval/bulk, prints sha256s
rsync -a ~/Pictures/taldro-eval/bulk/ w0:/mnt/build/taldro-eval/bulk/
```

Thirty come from Wikimedia Commons (CC0, CC BY, CC BY-SA, public domain) and Open Images V7's
validation split (CC BY 2.0); ten are the owner's household photographs, `owner-NN.jpg`, which are
dropped into the directory by hand and carry `things: null` until their truth is written --
`ai_eval` skips an entry whose `things` is null and says so. Truth written by an AI assistant is
`provisional: true` (the #185 convention). For Open Images entries `box_from` says which boxes are
the dataset's own human boxes (`openimages`) and which were added by eye (`eye`).

**The truth rule** (2026-10-02). Every distinct household object a person would plausibly
catalogue that is clearly visible (at least half visible, larger than ~5% of the image's shorter
side) is a truth row. Parts and inserts of a listed thing, food, consumable paper and packaging are
NOT rows. Identical things side by side are ONE row with their count. Food includes drink and
commercially packed food; a reusable container is an object.

**Scoring.** A draft is a truth's thing when their names score token F1 >= 0.5 and their boxes
IoU >= 0.3, matched one-to-one, best IoU first. Recall's denominator per photograph is
`min(|truth|, cap)`, so a dense shelf that drafts `cap` right things of twenty scores full recall;
`more honest` counts the photographs with more than `cap` things that answered `more: true`.
Precision is over every drafted row. That is the STRICT score, kept as the plan wrote it. The
**lenient** score is the gate since 2026-10-02: names fold case and plurals and also match at a
multilingual-e5-small cosine >= 0.91 (`--calibrate-names` derives it from the truth and
`name-pairs.json`), a counted group the model split into rows is one hit and one drafted row, and
`unit recall` counts `min(drafted, true)` things per hit. It needs `--e5 <model dir>`. The other box reading (pixels vs thousandths) is scored too,
so the box convention is measured rather than assumed.

```bash
w0-build <ref> 'bash scripts/bulk-eval.sh claude-sonnet-5 --limit 5; echo "EXIT=$?"'
```

### The container class (2026-10-02, #376)

A second set, `ai/eval/bulk/container.json`, tests the narrowed question: one photograph of ONE
container of similar things -- a box of tools, a drawer of cutlery, a basket of yarn or toys, a tray
of watches, a shelf of board games. 25 Wikimedia Commons photographs (`ct-NN.jpg`, CC0 / CC BY /
CC BY-SA / public domain, source and author per entry), fetched with
`BULK_MANIFEST=container.json bash ai/eval/bulk/fetch.sh`, scored with
`BULK_EVAL_SET=container bash scripts/bulk-eval.sh claude-sonnet-5 --units pixels --prompt container`.
Open Images was not used: its search needs the full annotation index, and Commons alone gave 25
fitting photographs. The scorer is the shelf set's, lenient and strict, unchanged.

**The container truth rule**, written before any run and not changed after one:

1. **Rows are the things IN the container.** The container itself (the box, drawer, basket, bin,
   tray, case or shelf that holds them) is the place they go, not a row; neither are its dividers or
   inserts, nor anything outside it (the table, the room, things beside it).
2. **The shelf rule otherwise holds**: a row is a household thing a person would plausibly
   catalogue, at least half visible; parts and inserts of a listed thing, food, consumable paper
   (cards, sandpaper, labels) and packaging are not rows.
3. **Grouping (decision 7): one row per entry a person would catalogue.**
   - Things of one KIND side by side are ONE row with their count when a person would not catalogue
     them apart: the same utility thing in different colours, patterns or sizes of one set --
     crayons, pencils, yarn balls, light bulbs, sockets of a set, chisels, forks, teaspoons,
     drinking glasses, plush bears. The kind is the name a person would give it ("Fork",
     "Teaspoon", "Screwdriver"); a different kind is a different row ("Dessert fork" beside "Fork",
     "Precision screwdriver" beside "Screwdriver").
   - Things that are each individually distinct -- collected or valued one by one, or a title or
     edition -- are one row EACH: every pocket watch, every wristwatch, every collectible mug, every
     board game.
   - The same kind in two places of the photo (not side by side) is two rows.
4. **Box** around all the things of a counted row; **quantity** is the visible count, estimated
   for a heap (quantity is a diagnostic, it does not gate).
5. The truth is `provisional: true` (written by an AI assistant from the photographs, unreviewed).

**The container prompt** (`ai_eval --prompt container`, not shipped) is the shelf prompt
`BULK_SYSTEM` with its edits (`CONTAINER_EDITS` in `api/src/bin/ai_eval.rs`): the opening names one
container of similar things and says to list the things inside it, *Skip* starts with the
container itself, and (run 2's one adjustment) *Count* groups one kind across colour, pattern,
size and finish and lists nothing beside the container. **The bar, fixed before the run:** lenient recall >= 0.70 AND lenient precision
>= 0.80 on Sonnet 5 at cap 12; at most two runs, one prompt adjustment between them. The summary's
`per kept item` line is the "charge per kept item" lens: the share of drafted rows a person would
drop, and the run's cost per kept row.

`scripts/bulk-eval.sh` holds the environment; for a `claude-*` model it reads the key from a
mode-600 file on the build host and deletes that file when it exits. Results go in
`ai/eval/results/<date>-bulk.md`. The gate (plan `2026-10-01-bulk-intake.md`, Task 3): micro
recall >= 0.70 and micro precision >= 0.85 on Sonnet 5 at cap 12, p95 latency <= 40 s.
