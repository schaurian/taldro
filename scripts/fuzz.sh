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

# The document is served as of API Task 11, so anything but 200 is a real failure -- a 404 from a
# route that went missing, a 5xx, a TALDRO_DOCS that fell out of compose.test.yml, a dropped
# connection, an unwritable $SCHEMA (curl exits non-zero, so `code` becomes 000). The 404 used to
# skip the whole run with an exit 0; that was the one path by which this required check could go
# green having tested nothing, and a required check that cannot go red is worse than no check.
code=$(curl -s -o "$SCHEMA" -w '%{http_code}' "$BASE/openapi.json") || code=000
if [ "$code" != 200 ]; then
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

# Every check except the two that contradict a decision the API made on purpose. Both were found
# by the first real run, on API Task 11, which is when a served document turned this job from a
# skip into a check:
#   unsupported_method wants 405 plus an Allow header for a method a path does not have. This API
#     answers a wrong method the way it answers an unknown path, because spec section 11 has no
#     405 row -- see the `method_not_allowed_fallback` in api/src/lib.rs.
#   positive_data_acceptance wants every schema-compliant body accepted. It cannot hold here: the
#     schemas carry no section-10 limits, so `{"name": ""}` is schema-compliant and a 422, and
#     rules like "a registration that is not the first needs an invite code" are not expressible
#     in a schema at all. The missing limits are issue #30 -- they are why the run warns that most
#     operations rejected the generated data, and why this job proves less than green suggests.
#     The exclusion stays once they land; the coverage it costs does not.
# Everything that guards the contract stays on: 5xx, status-code and response-schema conformance,
# content type, response headers, negative-data rejection, resource lifecycle and ignored_auth.
# The exit code is captured rather than left to `set -e` because the EXIT trap tears the project
# down with `down -v`: once that has run the container logs are gone, so anything the API said
# about a failure has to be printed before the script exits. A Schemathesis "Network Error" names
# the request that got no answer but says nothing about why, and the answer -- a panic, an OOM
# kill, a connection closed with the request body undrained -- is only ever in the API's own log.
# Pinned, not floating: `uvx --from schemathesis` resolves the newest release at job time, so an
# upstream release that adds a check -- or changes which test phases run -- turns a required job
# red with no change in this repository. It already diverged once: the first CI run of this job
# reported "Coverage DISABLED" where the same command locally ran the coverage phase and generated
# 183 more cases. Renovate bumps the pin like any other dependency.
set +e
uvx --from schemathesis==4.26.1 schemathesis run "$BASE/openapi.json" \
  --url "$BASE" \
  --header "Authorization: Bearer $TOKEN" \
  --checks all \
  --exclude-checks unsupported_method,positive_data_acceptance \
  --max-examples 60 \
  --workers 4 \
  "${EXCLUDE[@]}"
status=$?
set -e

if [ "$status" -ne 0 ]; then
  echo "--- api container logs ---" >&2
  docker compose logs --no-color --timestamps api >&2 || true
  echo "--- api container state ---" >&2
  docker compose ps -a api >&2 || true
fi
exit "$status"
