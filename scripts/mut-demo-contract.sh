#!/usr/bin/env bash
# Batched must-run mutations for PR C -- the demo contract
# (plan docs/superpowers/plans/2026-10-13-demo-instance.md, Tasks 1-2: MC1, MC2).
#
#   w0-build feat/demo-contract 'bash scripts/mut-demo-contract.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
set -uo pipefail
cd "$(dirname "$0")/.."

CFG=api/src/config.rs
# The guard lives in session.rs since PR S (plan Task 7) replaced the 501 stub.
DEMO=api/src/demo/session.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/config.rs" "$CFG"; cp "$BAK/session.rs" "$DEMO"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$CFG" "$BAK/config.rs"
cp "$DEMO" "$BAK/session.rs"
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

# MC1 -- demo mode never runs with uncounted AI.
mutate "MC1 demo boots with AI access all" "$CFG" \
'    if let Some(ai) = ai
        && ai.access != AiAccess::Taste
    {' \
'    if let Some(ai) = ai
        && false
        && ai.access != AiAccess::Taste
    {' \
  --lib config::tests::demo_refuses_ai_access_all

# MC2 -- prod has no demo route.
mutate "MC2 the route exists off demo" "$DEMO" \
'    let Some(limits) = state.config.demo else {
        return Err(AppError::NotFound("route"));
    };' \
'    let limits = state.config.demo.unwrap_or(crate::config::DemoConfig { starts_per_hour: 5, starts_per_day: 200, live_guests: 25 });' \
  "--test it" demo_contract::the_route_is_404_off_demo

exit $fail
