#!/usr/bin/env bash
# Fails when api/openapi.json differs from what the binary generates.
# Skips with a notice before the openapi subcommand exists (API Task 11).
set -euo pipefail
cd "$(dirname "$0")/../api"
if [ ! -f openapi.json ]; then
  echo "api/openapi.json does not exist yet; skipping freshness check"
  exit 0
fi
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
cargo run -q -- openapi > "$tmp"
if ! diff -u openapi.json "$tmp"; then
  echo "api/openapi.json is stale: run 'mise run api:openapi' and commit the result" >&2
  exit 1
fi
echo "api/openapi.json is fresh"
