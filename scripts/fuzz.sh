#!/usr/bin/env bash
# Runs Schemathesis against a throwaway API started from compose.test.yml (plus compose.ci.yml in CI
# via COMPOSE_FILE). Fails on any 5xx, response-schema violation or other contract breach.
set -euo pipefail
cd "$(dirname "$0")/.."

# Preflight: uvx is only reached at the very end, after the image is built and the API is up, so a
# missing one would throw away the whole build to tell you something knowable now.
for cmd in docker curl python3 uvx; do
  command -v "$cmd" >/dev/null || { echo "$cmd is required but not on PATH" >&2; exit 1; }
done

export COMPOSE_FILE=${COMPOSE_FILE:-compose.test.yml}
BASE=${TALDRO_FUZZ_URL:-http://localhost:8090}
SCHEMA=$(mktemp)

# Armed before the stack starts: `up` brings postgres up first, so a failure creating the api
# container must still tear the project down, and `set -e` would otherwise exit past a trap
# installed on the next line. `cancel-in-progress` in ci.yml cancels a superseded run with
# SIGTERM, so the signals get a handler too, and arc-runner-taldro has a single slot -- anything
# left behind here waits for the next run on the same host. `down -v` on a project that was
# never created is a no-op, so arming early is free.
cleanup() {
  trap - EXIT INT TERM
  docker compose down -v || true
  rm -f "$SCHEMA"
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

docker compose up -d --build

for _ in $(seq 1 90); do
  curl -sf "$BASE/readyz" >/dev/null && break
  sleep 1
done
curl -sf "$BASE/readyz" >/dev/null || { docker compose logs api; echo "API did not become ready" >&2; exit 1; }

# Skip with a notice while the API catches up, the way scripts/check-openapi-fresh.sh and
# scripts/migrate-local.sh do: api:fuzz is part of `mise run check`, which has to stay green.
# From API Task 11 on the document is served and the run below happens on every change.
# Only 404 means "the route does not exist yet". Anything else -- a 5xx, a TALDRO_DOCS that fell
# out of compose.test.yml, a dropped connection, an unwritable $SCHEMA (curl exits non-zero, so
# `code` becomes 000) -- is a real failure and has to fail the job: api-fuzz becomes a required
# status check in Task 4, and a required check that cannot go red is worse than no check.
code=$(curl -s -o "$SCHEMA" -w '%{http_code}' "$BASE/openapi.json") || code=000
if [ "$code" = 404 ]; then
  echo "/openapi.json is not served yet (API Task 11); skipping the fuzz run"
  exit 0
elif [ "$code" != 200 ]; then
  echo "/openapi.json returned $code" >&2
  docker compose logs api || true
  exit 1
fi

# The instance is empty, so the first registration bootstraps an owner and returns a token.
TOKEN=$(curl -sf -X POST "$BASE/api/v1/auth/register" \
  -H 'content-type: application/json' \
  -d '{"email":"fuzz@example.com","password":"fuzz-password-1","display_name":"Fuzz","token_name":"fuzz"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')

# Operations that would invalidate the fuzzing token or the account are excluded. Their ids come
# from the document itself (utoipa uses the handler name), and each exclusion must match something.
EXCLUDE=()
for op in logout change_password delete_me revoke_token; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' "$SCHEMA" "$op"; then
    echo "operationId '$op' not found in /openapi.json; refusing to fuzz with a token that could be revoked" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' "$SCHEMA" >&2
    exit 1
  fi
  EXCLUDE+=(--exclude-operation-id "$op")
done

uvx --from schemathesis schemathesis run "$BASE/openapi.json" \
  --url "$BASE" \
  --header "Authorization: Bearer $TOKEN" \
  --checks all \
  --max-examples 60 \
  --workers 4 \
  "${EXCLUDE[@]}"
