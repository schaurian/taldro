#!/usr/bin/env bash
# Fails when api/openapi.json differs from what the binary generates.
# Skips with a notice before the openapi subcommand exists (API Task 11).
#
# Carried forward from delivery Task 5, which could not do it because the subcommand does not
# exist yet: when API Task 11 adds `taldro openapi`, generate api/openapi.json with
# `mise run api:openapi` and commit it, and confirm its info.version comes from `crate::version()`
# (`TALDRO_VERSION=v9.9.9 cargo run -q -- openapi | grep '"version"'` must print v9.9.9). Until
# that file exists, nothing checks the document at all -- this script skips, the redocly lint step
# in ci.yml skips, and the release smoke test in release.yml only checks `--version`.
set -euo pipefail
cd "$(dirname "$0")/../api"
if [ ! -f openapi.json ]; then
  echo "api/openapi.json does not exist yet; skipping freshness check."
  echo "API Task 11 must add the openapi subcommand, then generate and commit api/openapi.json" \
    "with info.version coming from crate::version()."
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
