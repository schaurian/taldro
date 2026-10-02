# Bulk intake, narrowed: one container of similar things — 2026-10-02 (#376)

> **PROVISIONAL.** The truth (`ai/eval/bulk/container.json`, 25 Wikimedia Commons photographs, 168
> rows, 140 under the cap) was written by an AI assistant from the photographs, to the container
> truth rule in `ai/eval/README.md`, committed before any run and not changed after one.

- Question: does bulk intake clear the bar when narrowed to ONE container of similar things (a box of
  tools, a drawer of cutlery, a basket of yarn or toys, a tray of watches, a shelf of board games)?
- Evaluator: `ai_eval --bulk container.json --prompt container --units pixels`, cap 12, Sonnet 5
  ($2 / $10 per MTok), one photograph at a time, no retries. Run 1 at `bd60a4f4`, run 2 at `ca7f19c8`.
  Raw answers and per-photo TSVs: `w0:/mnt/build/taldro-eval/results/*container-run{1,2}*`.
- **The bar, fixed before run 1:** lenient recall >= 0.70 AND lenient precision >= 0.80. At most two
  runs, one prompt adjustment between them.

| Run | Prompt | Lenient R / P | Strict R / P | Boxes alone R / P | Dropped rows | $ / kept row | p50 / p95 | $ total |
|---|---|---|---|---|---|---|---|---|
| 1 | container (2 edits) | **0.793 / 0.601** | 0.671 / 0.452 | 0.893 / 0.601 | 0.399 (73 / 183) | 0.0044 | 11.3 / 14.5 s | 0.48 |
| 2 | + Count adjustment | **0.743 / 0.560** | 0.471 / 0.384 | 0.786 / 0.640 | 0.440 (70 / 159) | 0.0049 | 8.6 / 17.1 s | 0.44 |
| shelf run 6 (for scale) | shelf rev. 2 | 0.644 / 0.524 | 0.516 / 0.425 | 0.782 / 0.645 | 0.476 | — | 10.4 / 14.9 s | 0.52 |

"Dropped rows" is the charge-per-kept-item lens: drafted rows with no lenient match, which a person
would drop (an upper bound: a real thing the truth left out counts as dropped).

The adjustment between the runs (the *Count* paragraph; run 1 split one kind into sub-kinds by
pattern, size or finish — bulbs, cutlery, hammers one by one — and listed things beside the box):

```diff
-Count: the same thing several times side by side -- the same jar, can, cup, bowl or pack, even in
-different colours -- is ONE entry with its count and one box around all of them.
+Count: things of one kind side by side -- forks, crayons, light bulbs, hammers, lures, glasses --
+are ONE entry with their count and one box around all of them, even when they differ in colour,
+pattern, size or finish. Only things that are each one of a kind (a watch, a ring, a board game, a
+collectible) get an entry each. List only what is inside the container, nothing beside it.
```

It made things worse: the tray of 18 wristwatches (ct-12) went from 0.92 / 0.92 to 0 / 0 (grouped
by colour, "Gold square watches x2"), and the box of light bulbs answered one row with no box.

Worst photographs, run 1 (lenient R / P): ct-19 crate of hammers 0 / 0 (11 single tools against
"Hammer x4"), ct-21 ice-fishing lures 0 / 0 ("metallic teardrop lures" misses the name),
ct-15 cutlery jumble 0.33 / 0.17 and ct-16 cutlery tray 0.33 / 0.20 (sub-kinds by pattern),
ct-01 craft tool box 0.25 / 0.17. Best: the trays of distinct things (pocket watches, wristwatches,
frog mugs, 0.92–1.0 both ways) and single-kind heaps (crayons, pencils, yarn, bears, 1.0 / 1.0).

**VERDICT: FAIL.** Recall clears the bar (0.793), precision does not (0.601 against 0.80); run 2
0.743 / 0.560. Narrowing lifts recall by 0.15 over the shelf, precision by 0.08. The precision gap
is grouping: where a kind should be one counted row the model splits it (by pattern, size,
finish), and where things are each distinct it does well — telling the model the truth's grouping
rule moved the errors rather than removing them.
