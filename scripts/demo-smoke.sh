#!/usr/bin/env bash
# End-to-end smoke of a deployed demo instance, through the UI proxy like a browser
# (spec docs/superpowers/specs/2026-10-13-demo-instance-design.md, *Testing*; plan Task 9).
#
#   scripts/demo-smoke.sh https://demo.taldro.com
#
# Steps: /server says demo; a German demo starts, its token stays in the proxy's cookie and never
# reaches the body; /me carries demo_expires_at; the inventory "Zuhause" lists 38 items; a blocked
# route answers demo_disabled; logout. Prints SMOKE OK last, or names the failing step and exits
# non-zero. It spends one of the day's starts (and one of this network's five per hour).
set -euo pipefail

BASE=${1:?usage: demo-smoke.sh <base-url>}
BASE=${BASE%/}
WORK=$(mktemp -d)
trap 'rm -rf -- "${WORK:?}"' EXIT
JAR=$WORK/cookies
step=""

fail() {
  echo "SMOKE FAILED at step: $step -- $*" >&2
  exit 1
}

# call <method> <path> [json-body]: writes the body to $WORK/body and the headers to
# $WORK/headers, prints the status code.
call() {
  local method=$1 path=$2 body=${3-}
  local args=(-sS -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' -X "$method"
    -b "$JAR" -c "$JAR" -H "Origin: $BASE" -H 'Accept: application/json')
  if [[ -n $body ]]; then
    args+=(-H 'Content-Type: application/json' --data "$body")
  fi
  curl "${args[@]}" "$BASE$path" || fail "curl $method $path did not complete"
}

expect_status() { # expect_status <got> <want>
  [[ $1 == "$2" ]] || fail "status $1, wanted $2: $(head -c 500 "$WORK/body")"
}

step="1 GET /api/v1/server says demo"
code=$(call GET /api/v1/server)
expect_status "$code" 200
[[ $(jq -r '.demo.guest_minutes' "$WORK/body") == 30 ]] ||
  fail "demo.guest_minutes is not 30: $(jq -c '.demo' "$WORK/body")"

step="2 POST /api/v1/demo/session starts a German demo"
code=$(call POST '/api/v1/demo/session?remember=0' '{"lang":"de"}')
expect_status "$code" 201
[[ $(jq 'has("token")' "$WORK/body") == false ]] || fail "the token reached the body"
grep -qi '^set-cookie:' "$WORK/headers" || fail "no Set-Cookie arrived"
[[ $(jq -r '.inventory.name' "$WORK/body") == Zuhause ]] ||
  fail "inventory is not Zuhause: $(jq -c '.inventory' "$WORK/body")"
inv=$(jq -r '.inventory.id' "$WORK/body")

step="3 GET /api/v1/me carries demo_expires_at"
code=$(call GET /api/v1/me)
expect_status "$code" 200
[[ $(jq -r '.demo_expires_at' "$WORK/body") != null ]] || fail "demo_expires_at is null"

step="4 the inventory lists 38 items"
count=0
cursor=""
while :; do
  code=$(call GET "/api/v1/inventories/$inv/items?limit=100${cursor:+&cursor=$cursor}")
  expect_status "$code" 200
  count=$((count + $(jq '.items | length' "$WORK/body")))
  cursor=$(jq -r '.next_cursor // empty' "$WORK/body")
  [[ -n $cursor ]] || break
done
[[ $count == 38 ]] || fail "$count items, wanted 38"

step="5 POST /api/v1/me/tokens is demo_disabled"
code=$(call POST /api/v1/me/tokens '{"name":"smoke"}')
expect_status "$code" 403
[[ $(jq -r '.error.details.reason' "$WORK/body") == demo_disabled ]] ||
  fail "reason is not demo_disabled: $(jq -c '.error' "$WORK/body")"

step="6 POST /api/v1/auth/logout"
code=$(call POST /api/v1/auth/logout)
expect_status "$code" 204

echo "SMOKE OK"
