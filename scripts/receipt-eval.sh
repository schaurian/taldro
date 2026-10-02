#!/usr/bin/env bash
# One receipt intake calibration run (issue #377): `ai_eval --receipts` over the calibration set.
#
#   bash scripts/receipt-eval.sh <model-label> [ai_eval args...]   # e.g. sonnet5 --limit 5
#
# Labels: `sonnet5` (Anthropic claude-sonnet-5, the gate), `lab` (the w0 lab model on the
# OpenAI-compatible endpoint, reported, never gating), `fake` (no network: the evaluator's own
# end-to-end check), or any `claude-*` model id.
#
# Run on the build host (w0) through w0-build. The documents live outside the repository in
# $RECEIPT_EVAL_DOCS (default /mnt/build/taldro-eval/receipts/synthetic, made by
# `ai/eval/receipts/gen/receipts.py --seed 377 --out ...`). An Anthropic run reads the key from
# $RECEIPT_EVAL_ENV (default /mnt/build/taldro-eval/.receipt-eval.env, mode 600, one line
# `TALDRO_AI_API_KEY=...`) and DELETES that file when this script exits, whatever the exit.
#
# RECEIPT_EVAL_TAG=<word> is added to the output name; RECEIPT_EVAL_REPLAY=<answers dir> scores
# the answers a previous run kept (no call for a cached document, no key).
#
# Output: the per-document TSV, the summary with every miss, and the raw answers under
# $RECEIPT_EVAL_OUT/receipts-<label>-<date>-<sha>[-tag]/. Every Anthropic run spends real money.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "usage: bash scripts/receipt-eval.sh <model-label> [ai_eval args...]" >&2
  exit 2
fi
label="$1"
shift

env_file="${RECEIPT_EVAL_ENV:-/mnt/build/taldro-eval/.receipt-eval.env}"
docs="${RECEIPT_EVAL_DOCS:-/mnt/build/taldro-eval/receipts/synthetic}"
out_root="${RECEIPT_EVAL_OUT:-/mnt/build/taldro-eval/results}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

case "$label" in
  sonnet5) model=claude-sonnet-5 ;;
  lab) model="${RECEIPT_EVAL_LAB_MODEL:-huihui-qwen3.8-27b-q6}" ;;
  fake) model=fake-receipts ;;
  *) model="$label" ;;
esac

if [[ "$label" == fake ]]; then
  export TALDRO_AI_PROVIDER=fake
elif [[ "$model" == claude-* ]]; then
  if [[ -n "${RECEIPT_EVAL_REPLAY:-}" ]]; then
    export TALDRO_AI_API_KEY=replay-only
  else
    trap 'rm -f "$env_file"' EXIT
    [[ -r "$env_file" ]] || { echo "no key file at $env_file" >&2; exit 2; }
    set -a
    # shellcheck disable=SC1090
    source "$env_file"
    set +a
  fi
  export TALDRO_AI_PROVIDER=anthropic
  # Sonnet 5 list prices, $ per million tokens (ai/eval/README.md).
  export TALDRO_AI_PRICE_INPUT_PER_MTOK="${TALDRO_AI_PRICE_INPUT_PER_MTOK:-2}"
  export TALDRO_AI_PRICE_OUTPUT_PER_MTOK="${TALDRO_AI_PRICE_OUTPUT_PER_MTOK:-10}"
else
  export TALDRO_AI_PROVIDER=openai-compatible
  export TALDRO_AI_ENDPOINT="${RECEIPT_EVAL_ENDPOINT:-http://127.0.0.1:8080/v1/chat/completions}"
  unset TALDRO_AI_API_KEY TALDRO_AI_PRICE_INPUT_PER_MTOK TALDRO_AI_PRICE_OUTPUT_PER_MTOK
fi
export TALDRO_AI_MODEL="$model"
# The client's ceiling; the receipt call sets 60 s per request on top of it.
export TALDRO_AI_TIMEOUT="${TALDRO_AI_TIMEOUT:-25s}"
e5="${RECEIPT_EVAL_E5:-/mnt/build/taldro-eval/models/multilingual-e5-small}"

sha="$(git -C "$root" rev-parse --short HEAD)"
dir="$out_root/receipts-$label-$(date +%Y-%m-%d)-$sha${RECEIPT_EVAL_TAG:+-$RECEIPT_EVAL_TAG}"
mkdir -p "$dir"
answers="${RECEIPT_EVAL_REPLAY:-$dir/answers}"
e5_args=()
[[ -d "$e5" ]] && e5_args=(--e5 "$e5")
cd "$root/api"
cargo build --quiet --bin ai_eval
status=0
cargo run --quiet --bin ai_eval -- --receipts "$root/ai/eval/receipts/manifest.json" --docs "$docs" \
  --model "$model" --answers-dir "$answers" "${e5_args[@]}" "$@" >"$dir/scores.tsv" 2>"$dir/summary.log" || status=$?
cat "$dir/scores.tsv"
cat "$dir/summary.log"
echo "written: $dir"
exit "$status"
