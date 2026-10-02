#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- label printers, the API (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 14).
#
#   w0-build feat/printers-api 'bash scripts/mut-printers-api.sh; echo "EXIT=$?"'
#
# w0-build gives the run its own Postgres and exports DATABASE_URL (#396), so nothing is created here.
#
# The SQL mutations keep every `$n` referenced (`$1::uuid is not null`): a parameter no clause
# uses cannot be typed, the statement would not prepare, and a build failure is not a RED.
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(api/src/printing/jobs.rs api/src/printing/agent_auth.rs api/src/printing/pairing.rs api/src/printing/agent.rs)
for f in "${FILES[@]}"; do mkdir -p "$BAK/$(dirname "$f")"; cp "$f" "$BAK/$f"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$f" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_api() {
  if ! (cd api && cargo nextest run --no-run --test it >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MP1 take is not scoped to the agent" api/src/printing/jobs.rs \
  'where p.agent_id = $1' 'where $1::uuid is not null' \
  printing_jobs an_agent_never_sees_another_inventorys_jobs

mutate "MP2 a revoked credential still works" api/src/printing/agent_auth.rs \
  'where credential_hash = $1 and revoked_at is null' 'where credential_hash = $1' \
  printing_printers removing_the_last_printer_revokes_its_agent_at_once

mutate "MP3 a code pairs twice" api/src/printing/pairing.rs \
  'where code_hash = $1 and used_at is null and expires_at > now()' 'where code_hash = $1 and expires_at > now()' \
  printing_pairing a_pairing_code_pairs_once

mutate "MP4 every attempt is refunded" api/src/printing/agent.rs \
  '    state.pairing_limiter.hit(&ip.0)?;' \
  '    state.pairing_limiter.hit(&ip.0)?;
    state.pairing_limiter.refund(&ip.0);' \
  printing_pairing the_sixth_wrong_code_from_one_address_is_429

mutate "MP5 no ceiling" api/src/printing/jobs.rs \
  'if waiting >= MAX_WAITING {' 'if waiting < 0 {' \
  printing_jobs the_501st_waiting_job_is_print_queue_full

mutate "MP6 a sent job is handed out again at once" api/src/printing/jobs.rs \
  "j.sent_at < now() - interval '90 seconds'" "j.sent_at < now() - interval '0 seconds'" \
  printing_jobs a_sent_job_is_not_handed_out_again_while_its_agent_works_on_it

exit $fail
