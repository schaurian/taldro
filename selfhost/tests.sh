#!/usr/bin/env bash
# What ./setup.sh has to be true about. No Docker, no network: it copies the script and the example
# into a scratch directory and runs it there, so a failure here is about the script and nothing else.
set -euo pipefail
cd "$(dirname "$0")"

scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
cp setup.sh .env.example "$scratch/"

fail() { echo "selfhost/tests.sh: $1" >&2; exit 1; }

# 1. A first run writes a usable .env.
(cd "$scratch" && ./setup.sh > setup.out)
[ -f "$scratch/.env" ] || fail "setup.sh did not write .env"

password=$(grep '^POSTGRES_PASSWORD=' "$scratch/.env" | cut -d= -f2-)
[ "${#password}" -ge 24 ] || fail "the generated database password is ${#password} characters"

key=$(grep '^TALDRO_UI_COOKIE_KEY=' "$scratch/.env" | cut -d= -f2-)
# 64 bytes, standard base64: 88 characters, and the proxy refuses anything else at startup.
[ "${#key}" -eq 88 ] || fail "the generated cookie key is ${#key} characters, not 88"
printf '%s' "$key" | base64 -d 2>/dev/null | wc -c | tr -d ' ' | grep -qx '64' \
  || fail "the generated cookie key does not decode to 64 bytes"

# 2. Two runs never produce the same secrets. A script that seeded from the clock, the hostname or
#    the PID would pass everything above and give every installation in the world the same key.
mkdir -p "$scratch/second"
cp setup.sh .env.example "$scratch/second/"
(cd "$scratch/second" && ./setup.sh > /dev/null)
second_key=$(grep '^TALDRO_UI_COOKIE_KEY=' "$scratch/second/.env" | cut -d= -f2-)
[ "$key" != "$second_key" ] || fail "two runs of setup.sh produced the same cookie key"

# 3. A second run over an existing .env refuses and changes nothing. Rewriting it would change the
#    database password of a database that already has the old one, and sign every browser out.
before=$(cat "$scratch/.env")
if (cd "$scratch" && ./setup.sh > /dev/null 2>&1); then
  fail "setup.sh overwrote an existing .env"
fi
[ "$before" = "$(cat "$scratch/.env")" ] || fail "the refused run still modified .env"

# 4. Every other setting survives the copy: .env is .env.example with two values filled in, so a
#    variable added to the example is never silently dropped from a fresh install.
for var in TALDRO_IMAGE_TAG TALDRO_PUBLIC_URL TALDRO_UI_PORT TALDRO_API_PORT TALDRO_REGISTRATION; do
  grep -q "^$var=" "$scratch/.env" || fail ".env has no $var"
done

# 5. It tells the reader what to do next, naming the command and the address.
grep -q 'docker compose' "$scratch/setup.out" || fail "setup.sh does not say what to run next"

# 6. The bundled Ollama keeps its model loaded, with a context that holds a photograph, one request
#    at a time -- each overridable from .env. Without these a draft after five idle minutes reloads
#    the model and a 2048-token default context truncates the photograph.
for setting in 'OLLAMA_KEEP_ALIVE: ${OLLAMA_KEEP_ALIVE:--1}' \
  'OLLAMA_CONTEXT_LENGTH: ${OLLAMA_CONTEXT_LENGTH:-16384}' \
  'OLLAMA_NUM_PARALLEL: ${OLLAMA_NUM_PARALLEL:-1}'; do
  grep -qF "$setting" compose.yml || fail "compose.yml's ollama service lacks $setting"
done

echo "selfhost/tests.sh: ok"
