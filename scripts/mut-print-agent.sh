#!/usr/bin/env bash
# Batched must-run mutations for PR P3 -- the print agent (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 21).
#
#   w0-build feat/print-agent 'bash scripts/mut-print-agent.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(print-agent/src/run.rs print-agent/src/config.rs print-agent/src/api.rs)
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

# check <how> <filter>: how is `lib`, `test:<file>` or `cups`.
check() {
  local out code
  case "$1" in
    lib) out=$(cd print-agent && cargo nextest run --lib -E "test($2)" 2>&1) ;;
    test:*) out=$(cd print-agent && cargo nextest run --test "${1#test:}" -E "test($2)" 2>&1) ;;
    cups) out=$(print-agent/tests/cups/cupsd-tests.sh -E "test($2)" 2>&1) ;;
  esac
  code=$?
  if [ $code -eq 0 ]; then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -15 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <how> <filter>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then check "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MT1 CUPS's journal is not read" print-agent/src/run.rs \
  'if let Some(existing) = cups.find_job(&job.queue, &name).await.unwrap_or(None) {' \
  'if let Some(existing) = None::<i32> {' \
  cups a_restart_does_not_print_a_job_twice

mutate "MT2 the roll is not checked" print-agent/src/run.rs \
  '            && !current.same_as(&job.media)' '            && false' \
  test:run_loop a_roll_swapped_mid_way_reports_media_changed_and_prints_nothing

mutate "MT3 the config is world-readable" print-agent/src/config.rs \
  '            .mode(0o600)' '            .mode(0o644)' \
  lib the_credential_file_is_readable_by_its_owner_only

mutate "MT4 redirects are followed" print-agent/src/api.rs \
  '.redirect(Policy::none())' '.redirect(Policy::limited(10))' \
  test:run_loop the_credential_never_follows_a_redirect

exit $fail
