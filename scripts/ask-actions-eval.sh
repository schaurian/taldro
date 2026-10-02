#!/usr/bin/env bash
# One ask actions evaluation run (issue #460, E0): `ai_eval --ask-actions` over ai/eval/ask-actions.
#
#   bash scripts/ask-actions-eval.sh <model> [ai_eval args...]     # e.g. claude-sonnet-5 --limit 5
#
# Run on the build host (w0) through w0-build: it needs DATABASE_URL (the build slot's Postgres,
# migrated) because the household is seeded and embedded like a real inventory. A `claude-*` model
# runs on Anthropic and needs the key: it is read from $ASK_EVAL_ENV (default
# /mnt/build/taldro-eval/.bulk-eval.env, mode 600, one line `TALDRO_AI_API_KEY=...`) and that file
# is DELETED when this script exits, whatever the exit. Any other model runs on the
# OpenAI-compatible endpoint $ASK_EVAL_ENDPOINT (default the w0 lab model on :8080), no key.
#
# ASK_EVAL_REPLAY=<answers dir> scores the answers a previous run kept, with no provider call and
# no key; ASK_EVAL_TAG=<word> is added to the output name.
#
# Output: the per-request TSV and the summary (every failure, the diagnostics, the GATE line) under
# $ASK_EVAL_OUT/<date>-<model>-<sha>.{tsv,log}. Every Anthropic run spends real money.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "usage: bash scripts/ask-actions-eval.sh <model> [ai_eval args...]" >&2
  exit 2
fi
model="$1"
shift

env_file="${ASK_EVAL_ENV:-/mnt/build/taldro-eval/.bulk-eval.env}"
out="${ASK_EVAL_OUT:-/mnt/build/taldro-eval/results}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$out"

if [[ "$model" == claude-* ]]; then
  if [[ -n "${ASK_EVAL_REPLAY:-}" ]]; then
    # Scoring kept answers again: no call is made, so no key is read.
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
  export TALDRO_AI_ENDPOINT="${ASK_EVAL_ENDPOINT:-http://127.0.0.1:8080/v1/chat/completions}"
  unset TALDRO_AI_API_KEY TALDRO_AI_PRICE_INPUT_PER_MTOK TALDRO_AI_PRICE_OUTPUT_PER_MTOK
fi
export TALDRO_AI_MODEL="$model"
# Retrieval reads the API's own embedding model, as production does.
export ASK_EVAL_E5="${ASK_EVAL_E5:-/mnt/build/taldro-eval/models/multilingual-e5-small}"
export TALDRO_AI_TIMEOUT="${TALDRO_AI_TIMEOUT:-25s}"
[[ -n "${DATABASE_URL:-}" ]] || { echo "DATABASE_URL is not set" >&2; exit 2; }

sha="$(git -C "$root" rev-parse --short HEAD)"
stem="$out/$(date +%Y-%m-%d)-ask-actions-${model//\//_}-$sha${ASK_EVAL_TAG:+-$ASK_EVAL_TAG}"
# Raw answers are kept beside the run; ASK_EVAL_REPLAY=<dir> scores a kept run again for free.
answers="${ASK_EVAL_REPLAY:-$stem.answers}"
cd "$root/api"
cargo build --quiet --bin ai_eval
status=0
cargo run --quiet --bin ai_eval -- --ask-actions "$root/ai/eval/ask-actions" \
  --model "$model" --answers "$answers" --e5 "$ASK_EVAL_E5" "$@" >"$stem.tsv" 2>"$stem.log" || status=$?
cat "$stem.tsv"
cat "$stem.log"
echo "written: $stem.tsv $stem.log"
exit "$status"
