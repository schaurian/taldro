#!/usr/bin/env bash
# The "Run taldro yourself" section of ../README.md, executed. Every step below is a sentence that
# section makes; if one of them stops being true, this goes red before anybody reads it and finds out.
#
# Destructive: it runs `docker compose down -v` on this project when it finishes, which DELETES the
# database volume. Run it against a throwaway .env, never beside an instance you use. CI gives it
# its own project name and its own ports.
set -euo pipefail
cd "$(dirname "$0")"

for cmd in docker curl python3 openssl; do
  command -v "$cmd" >/dev/null || { echo "$cmd is required but not on PATH" >&2; exit 1; }
done

UI=${TALDRO_SMOKE_UI:-http://localhost:8080}
API=${TALDRO_SMOKE_API:-http://localhost:8081}

# Armed before the stack starts: `up` brings postgres up first, so a failure creating the api
# container must still tear the project down, and `set -e` would exit past a trap installed later.
HEADERS=$(mktemp); BODY=$(mktemp)
OWN_ENV=no
cleanup() {
  trap - EXIT INT TERM
  docker compose down -v || true
  rm -f "$HEADERS" "$BODY"
  [ "$OWN_ENV" = yes ] && rm -f .env
  return 0
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

say() { printf '\n=== %s\n' "$1"; }
fail() { echo "smoke: $1" >&2; docker compose ps -a; docker compose logs --no-color --timestamps; exit 1; }
# One JSON field, by dotted path, or empty.
field() { python3 -c 'import json,sys;d=json.load(sys.stdin)
for k in sys.argv[1].split("."): d=d[k] if isinstance(d,dict) else d[int(k)]
print(d)' "$1" < "$BODY"; }

# `.env` if the caller made one; otherwise a throwaway, so the script is runnable from a clean
# checkout. Its secrets die with the container.
if [ ! -f .env ]; then
  say "no .env here: writing a throwaway one"
  ./setup.sh > /dev/null
  OWN_ENV=yes
fi

say "build"
# Once, with a retry: an image build on a loaded host fails on I/O rather than on the code, and the
# second attempt costs minutes while a false red costs a person an afternoon (scripts/fuzz.sh).
build_status=0
docker compose build || build_status=$?
if [ "$build_status" -ne 0 ]; then
  echo "image build failed with $build_status; retrying once in ${TALDRO_BUILD_RETRY_DELAY:-20}s" >&2
  sleep "${TALDRO_BUILD_RETRY_DELAY:-20}"
  docker compose build
fi

say "up, and healthy"
# `--wait` is meaningful only because both images can probe themselves; without the healthcheck
# subcommands it would return the moment the containers were merely running.
docker compose up -d --wait || fail "the stack did not become healthy"
docker compose ps

say "the first account, through the web proxy, with no invite code"
EMAIL="first-$(openssl rand -hex 6)@example.test"
PASSWORD="$(openssl rand -hex 16)"
code=$(curl -sS -o "$BODY" -D "$HEADERS" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H "Origin: $UI" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"display_name\":\"First\"}")
[ "$code" = 201 ] || fail "register answered $code, not 201: $(cat "$BODY")"

# The proxy lifts the bearer out of the body and seals it into the cookie. A body that still
# carried it would put a non-expiring token into every browser's memory.
python3 -c 'import json,sys; sys.exit(0 if "token" not in json.load(sys.stdin) else 1)' < "$BODY" \
  || fail "the register response still carries the token; the proxy did not lift it"

SET_COOKIE=$(grep -i '^set-cookie:' "$HEADERS" | head -1)
for attribute in '__Host-taldro_session=' 'Secure' 'HttpOnly' 'SameSite=Strict' 'Path=/'; do
  grep -qF "$attribute" <<<"$SET_COOKIE" || fail "the session cookie has no $attribute: $SET_COOKIE"
done
# A Domain would let any host under the registrable domain set this name, and the __Host- prefix
# would make every browser drop the cookie silently (ui/server/src/session.rs).
if grep -qiF 'Domain=' <<<"$SET_COOKIE"; then
  fail "the session cookie carries a Domain: $SET_COOKIE"
fi
echo "cookie: $SET_COOKIE"
# Replayed as a header rather than through a cookie jar: curl honours the Secure attribute and
# would refuse to send it back over plain http, which a browser on localhost does not.
COOKIE=$(sed -E 's/^[Ss]et-[Cc]ookie: *([^;]*).*/\1/' <<<"$SET_COOKIE" | tr -d '\r')
HOME_INV=$(field inventory.id)
[ -n "$HOME_INV" ] || fail "register returned no inventory"

say "a request from somewhere else is refused"
code=$(curl -sS -o "$BODY" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H 'Origin: http://not-this-taldro.example' -H 'Content-Type: application/json' \
  -d "{\"email\":\"elsewhere-$(openssl rand -hex 4)@example.test\",\"password\":\"$PASSWORD\",\"display_name\":\"No\"}")
[ "$code" = 403 ] || fail "a foreign Origin answered $code, not 403 - the CSRF layer is not in the path"

say "an inventory, an item and a tag"
api() { # method path [body]
  local method=$1 path=$2 body=${3:-}
  local args=(-sS -o "$BODY" -w '%{http_code}' -X "$method" "$UI$path"
              -H "Origin: $UI" -H "Cookie: $COOKIE")
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' -d "$body")
  fi
  curl "${args[@]}"
}
code=$(api POST /api/v1/inventories '{"name":"Garage"}')
[ "$code" = 201 ] || fail "create inventory answered $code: $(cat "$BODY")"
INV=$(field id)

code=$(api POST "/api/v1/inventories/$INV/items" '{"name":"Cordless drill"}')
[ "$code" = 201 ] || fail "create item answered $code: $(cat "$BODY")"
ITEM=$(field id)

code=$(api POST "/api/v1/inventories/$INV/items/$ITEM/tags/generate")
[ "$code" = 201 ] || fail "generate tag answered $code: $(cat "$BODY")"
TAG=$(field tag)
TAG_URL=$(field url)
echo "tag: $TAG at $TAG_URL"
# The QR on a printed label carries this. If TALDRO_PUBLIC_UI_URL were unset it would be absent,
# and every label printed by this instance would scan to nothing in a phone's camera.
PUBLIC=${TALDRO_PUBLIC_URL:-$UI}
case "$TAG_URL" in
  "$PUBLIC"/t/*) ;;
  *) fail "the tag's link is $TAG_URL, not under $PUBLIC - a printed label would scan to nothing" ;;
esac

say "the phone's path: a bearer, straight at the API port"
# The apps never go through the proxy: they carry their own token and send no Origin, which the
# proxy's CSRF layer refuses by design. This is the only step that covers the port the app uses.
# `token_name` is required on this route (api/src/auth/dto.rs), unlike on register.
code=$(curl -sS -o "$BODY" -w '%{http_code}' -X POST "$API/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"token_name\":\"smoke\"}")
[ "$code" = 200 ] || fail "login on the API port answered $code: $(cat "$BODY")"
TOKEN=$(field token)

code=$(curl -sS -o "$BODY" -w '%{http_code}' -H "Authorization: Bearer $TOKEN" \
  "$API/api/v1/lookup/$TAG")
[ "$code" = 200 ] || fail "tag lookup answered $code: $(cat "$BODY")"
grep -qF 'Cordless drill' "$BODY" || fail "tapping the tag did not find the item: $(cat "$BODY")"
echo "lookup: $(cat "$BODY")"

say "the second account needs a code"
code=$(curl -sS -o "$BODY" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H "Origin: $UI" -H 'Content-Type: application/json' \
  -d "{\"email\":\"second-$(openssl rand -hex 6)@example.test\",\"password\":\"$PASSWORD\",\"display_name\":\"Second\"}")
[ "$code" = 403 ] || fail "a second account with no invite code answered $code, not 403 - this instance is open to the world"
echo "second account: $code $(cat "$BODY")"

say "what the server tells a client about itself"
curl -sSf -o "$BODY" "$API/api/v1/server"
[ "$(field registration)" = invite ] || fail "GET /server does not report invite-only"
[ "$(field email)" = False ] || fail "GET /server reports mail on, and nothing configured one"
# A build from this checkout names the release its source is at, never a bare `dev` that a bug
# report cannot place (deploy/Dockerfile). Unless the caller named it, as `TALDRO_VERSION=$(git
# describe …) docker compose build` does.
EXPECTED_VERSION=${TALDRO_VERSION:-v$(cat ../version.txt)-source}
[ "$(field version)" = "$EXPECTED_VERSION" ] \
  || fail "GET /server reports version $(field version), not $EXPECTED_VERSION"
reported_ui=$(docker compose exec -T ui /usr/local/bin/taldro-ui --version)
grep -qF "$EXPECTED_VERSION" <<<"$reported_ui" || fail "the web UI's binary reports $reported_ui, not $EXPECTED_VERSION"
echo "version: $EXPECTED_VERSION, api and ui"
# Nothing in .env names a privacy policy, so the clients are told there is none -- not taldro.com's,
# which does not speak for this server.
[ "$(field legal.privacy_url)" = "${TALDRO_PRIVACY_URL:-None}" ] \
  || fail "GET /server names privacy policy $(field legal.privacy_url), not ${TALDRO_PRIVACY_URL:-none}"

say "a forgotten password, with mail off: set again on the server"
# README, "Somebody forgot their password". Last, because it signs the first account out everywhere.
# `-T` hands the command a pipe rather than a terminal, which is how a script gives it the password:
# one line on standard input, never an argument.
NEW_PASSWORD="$(openssl rand -hex 16)"
printf '%s\n' "$NEW_PASSWORD" | docker compose exec -T api taldro set-password "$EMAIL" \
  || fail "taldro set-password failed for the first account"
# Every bearer of the account is gone: the phone's token, and the one sealed in the browser's cookie.
code=$(curl -sS -o "$BODY" -w '%{http_code}' -H "Authorization: Bearer $TOKEN" "$API/api/v1/me")
[ "$code" = 401 ] || fail "the phone's token still answers $code after set-password"
code=$(api GET /api/v1/me)
[ "$code" = 401 ] || fail "the browser's session still answers $code after set-password"
code=$(curl -sS -o "$BODY" -w '%{http_code}' -X POST "$API/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"token_name\":\"smoke\"}")
[ "$code" = 401 ] || fail "the old password still signs in: $code"
code=$(curl -sS -o "$BODY" -w '%{http_code}' -X POST "$API/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$NEW_PASSWORD\",\"token_name\":\"smoke\"}")
[ "$code" = 200 ] || fail "the new password does not sign in: $code $(cat "$BODY")"

printf '\nsmoke: ok - registered, catalogued, tagged, looked the tag up, closed the door behind it, and let a locked-out owner back in\n'
