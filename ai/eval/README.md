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
