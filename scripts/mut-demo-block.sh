#!/usr/bin/env bash
# Batched must-run mutations for PR B -- the demo's blocked operations
# (plan docs/superpowers/plans/2026-10-13-demo-instance.md, Tasks 5-6: MB1, MB2).
#
#   w0-build feat/demo-block 'bash scripts/mut-demo-block.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
set -uo pipefail
cd "$(dirname "$0")/.."

BLOCK=api/src/demo/block.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/block.rs" "$BLOCK"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$BLOCK" "$BAK/block.rs"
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

# run <cargo target args> <filter>. Compiles first, so a mutation that does not build is reported
# as such and not as RED.
run() {
  local target=$1 filter=$2
  if ! (cd api && cargo nextest run --no-run $target >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run $target -E "test(=$filter)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <target> <test>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# MB1 -- a guest cannot mint an API token.
mutate "MB1 POST /me/tokens is not blocked" "$BLOCK" \
'("POST", "/api/v1/me/tokens"), ' \
'' \
  "--test it" demo_block::a_guest_cannot_mint_a_token

# MB2 -- a guest cannot invite anybody.
mutate "MB2 POST invites is not blocked" "$BLOCK" \
'("POST", "/api/v1/inventories/{inv}/invites"),' \
'' \
  "--test it" demo_block::a_guest_cannot_invite

exit $fail
