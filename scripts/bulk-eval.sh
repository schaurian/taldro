#!/usr/bin/env bash
# One bulk intake calibration run (issue #376): `ai_eval --bulk` over the calibration set.
#
#   bash scripts/bulk-eval.sh <model> [ai_eval args...]     # e.g. claude-sonnet-5 --limit 5
#
# Run on the build host (w0) through w0-build. The photographs live outside the repository in
# $BULK_EVAL_PHOTOS (default /mnt/build/taldro-eval/bulk; `ai/eval/bulk/fetch.sh` fills it). A
# `claude-*` model runs on Anthropic and needs the key: it is read from $BULK_EVAL_ENV (default
# /mnt/build/taldro-eval/.bulk-eval.env, mode 600, one line `TALDRO_AI_API_KEY=...`), copied there
# for the run and DELETED when this script exits, whatever the exit. Any other model runs on the
# OpenAI-compatible endpoint $BULK_EVAL_ENDPOINT (default the w0 lab model on :8080), no key.
#
# BULK_EVAL_SET=container scores `ai/eval/bulk/container.json` (one container of similar things,
# 2026-10-02) instead of the shelf set `manifest.json`; pass `--prompt container` for its prompt.
# BULK_EVAL_REPLAY=<answers dir> scores the answers a previous run kept, with no provider call and
# no key; BULK_EVAL_TAG=<word> is added to the output name.
#
# Output: the per-photo TSV and the summary (plus every miss and false positive) under
# $BULK_EVAL_OUT/<date>-<model>-<sha>.{tsv,log}. Every Anthropic run spends real money.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "usage: bash scripts/bulk-eval.sh <model> [ai_eval args...]" >&2
  exit 2
fi
model="$1"
shift

env_file="${BULK_EVAL_ENV:-/mnt/build/taldro-eval/.bulk-eval.env}"
photos="${BULK_EVAL_PHOTOS:-/mnt/build/taldro-eval/bulk}"
out="${BULK_EVAL_OUT:-/mnt/build/taldro-eval/results}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$out"

if [[ "$model" == claude-* ]]; then
  if [[ -n "${BULK_EVAL_REPLAY:-}" ]]; then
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
  export TALDRO_AI_ENDPOINT="${BULK_EVAL_ENDPOINT:-http://127.0.0.1:8080/v1/chat/completions}"
  unset TALDRO_AI_API_KEY TALDRO_AI_PRICE_INPUT_PER_MTOK TALDRO_AI_PRICE_OUTPUT_PER_MTOK
fi
export TALDRO_AI_MODEL="$model"
# The lenient score's name match reads the API's own embedding model.
export BULK_EVAL_E5="${BULK_EVAL_E5:-/mnt/build/taldro-eval/models/multilingual-e5-small}"
# The client's own ceiling; the bulk call sets 60 s per request on top of it.
export TALDRO_AI_TIMEOUT="${TALDRO_AI_TIMEOUT:-25s}"

sha="$(git -C "$root" rev-parse --short HEAD)"
stem="$out/$(date +%Y-%m-%d)-${model//\//_}-$sha${BULK_EVAL_TAG:+-$BULK_EVAL_TAG}"
# Raw answers are kept beside the run; BULK_EVAL_REPLAY=<dir> scores a kept run again for free.
answers="${BULK_EVAL_REPLAY:-$stem.answers}"
cd "$root/api"
cargo build --quiet --bin ai_eval
status=0
cargo run --quiet --bin ai_eval -- --bulk "$root/ai/eval/bulk/${BULK_EVAL_SET:-manifest}.json" --photos "$photos" \
  --model "$model" --answers "$answers" --e5 "$BULK_EVAL_E5" "$@" >"$stem.tsv" 2>"$stem.log" || status=$?
cat "$stem.tsv"
cat "$stem.log"
echo "written: $stem.tsv $stem.log"
exit "$status"
