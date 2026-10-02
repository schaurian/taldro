# The receipt calibration set (#377)

Measurement, not training. The set is synthetic and made from a seed; nothing here is a real
receipt, a real shop or a real card.

    uv run --script ai/eval/receipts/gen/receipts.py --seed 377 --out /mnt/build/taldro-eval/receipts/synthetic
    uv run --script ai/eval/receipts/gen/receipts.py --check /mnt/build/taldro-eval/receipts/synthetic
    uv run --script ai/eval/receipts/gen/receipts.py --fixtures api/tests/fixtures/receipts

- `gen/receipts.py` draws one description per document and renders the document AND writes its
  truth from it (the spec's five truth rules): 90 thermal receipts as degraded PNGs, 30 PDFs with a
  text layer and 3 scans, 30 order confirmations as text, 20 prints for the QL-700. Languages:
  half German, a fifth English, the rest French, Italian, Spanish, Dutch and Polish.
- `manifest.json` is the generator's output, committed: every document and its truth pinned by
  sha256, so a run is against exactly the truth that was written before it.
- Hand truth (public photographs, the owner's receipts) would live in `truth/`, marked
  PROVISIONAL, written before any run. None exists yet.

Run it with `scripts/receipt-eval.sh <sonnet5|lab|fake> [--limit N] [--classes pdf,text,...]`
on w0; results go to `w0:/mnt/build/taldro-eval/results/receipts-*` and the verdict to
`ai/eval/results/`. An Anthropic run spends real money (about $1.60 for the whole set).
