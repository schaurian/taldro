#!/usr/bin/env bash
# Writes the `.env` beside this script: `.env.example` with the two secrets generated here, on this
# machine, from the system's own random source. Nothing is sent anywhere and nothing is fetched.
#
# Run it once. See ../README.md, "Run taldro yourself".
set -euo pipefail
cd "$(dirname "$0")"

command -v openssl >/dev/null || {
  echo "openssl is required but not on PATH." >&2
  echo "Either install it, or copy .env.example to .env and fill the two secrets in by hand -" >&2
  echo "the comments there say exactly what each one has to be." >&2
  exit 1
}

if [ -e .env ]; then
  cat >&2 <<'EOT'
There is already a .env here, and this script will not touch it.

Rewriting it would generate a new database password for a database that still has the old one, and
a new cookie key, which signs every browser out. If you really are starting over:

    docker compose down -v      # stops taldro and DELETES its data
    rm .env && ./setup.sh
EOT
  exit 1
fi

# 24 bytes as hex: no quoting worries in a URL, a YAML file or a shell.
password=$(openssl rand -hex 24)
# Exactly 64 bytes, standard base64 - what the web UI's AEAD key has to be, checked at startup.
cookie_key=$(openssl rand -base64 64 | tr -d '\n')

# The file holds two secrets; nobody but its owner needs to read it.
umask 077
sed \
  -e "s|^POSTGRES_PASSWORD=$|POSTGRES_PASSWORD=$password|" \
  -e "s|^TALDRO_UI_COOKIE_KEY=$|TALDRO_UI_COOKIE_KEY=$cookie_key|" \
  .env.example > .env

# Prove what was written rather than trusting the sed: an .env whose cookie key is empty produces a
# container that will not start, and the message it prints is not this one.
grep -q "^POSTGRES_PASSWORD=$password$" .env || { echo "writing .env failed" >&2; rm -f .env; exit 1; }
grep -q "^TALDRO_UI_COOKIE_KEY=$cookie_key$" .env || { echo "writing .env failed" >&2; rm -f .env; exit 1; }

cat <<'EOT'
Wrote .env, with a database password and a cookie key generated on this machine. Keep it: the
database cannot be opened without the first, and every signed-in browser is signed out by changing
the second. It is ignored by git.

Next, from this directory:

    docker compose build             # the first time only - about seven minutes
    docker compose up -d --wait      # start, and wait until everything reports healthy

Then open http://localhost:8080/register and make your account. Yours is the first on this
server, so leave the invite code empty. (If `up` says "address already in use", change
TALDRO_UI_PORT / TALDRO_API_PORT in .env; TALDRO_PUBLIC_URL must follow the UI port.)

Reaching it from a phone, or from another machine, needs a few more words: see the "Run taldro
yourself" section of ../README.md before you try.
EOT
