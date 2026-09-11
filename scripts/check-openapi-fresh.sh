#!/usr/bin/env bash
# Fails when api/openapi.json differs from what the binary generates.
#
# The file is committed as of API Task 11, so its absence is a deleted file, not a tree that has
# not caught up yet. The skip that used to stand here was the one way this check could report
# success without comparing anything; `cargo run -- openapi` fails loudly instead.
set -euo pipefail
cd "$(dirname "$0")/../api"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
cargo run -q -- openapi > "$tmp"
if ! diff -u openapi.json "$tmp"; then
  echo "api/openapi.json is stale: run 'mise run api:openapi' and commit the result" >&2
  exit 1
fi
echo "api/openapi.json is fresh"
