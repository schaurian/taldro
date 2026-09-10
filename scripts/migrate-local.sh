#!/usr/bin/env bash
# Applies the API migrations to $DATABASE_URL (sqlx-cli), creating the database if missing.
set -euo pipefail
cd "$(dirname "$0")/../api"
: "${DATABASE_URL:?DATABASE_URL is not set}"
cargo sqlx database create
# sqlx-cli errors out on a missing migrations directory rather than treating it as
# "nothing to apply", and api/migrations only appears with the first migration.
if [ ! -d migrations ]; then
  echo "api/migrations does not exist yet; nothing to apply"
  exit 0
fi
cargo sqlx migrate run
