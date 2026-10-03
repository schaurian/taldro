#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- receipt intake's contract (issue #377, plan
# docs/superpowers/plans/2026-10-02-receipt-intake.md, tasks 7-8).
#
#   w0-build feat/receipt-contract 'bash scripts/mut-receipt-contract.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
set -uo pipefail
cd "$(dirname "$0")/.."

REC=api/src/ai/receipt.rs
DOC=api/src/receipts/handlers.rs
HAN=api/src/items/handlers.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/receipt.rs" "$REC"; cp "$BAK/rhandlers.rs" "$DOC"; cp "$BAK/handlers.rs" "$HAN"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$REC" "$BAK/receipt.rs"
cp "$DOC" "$BAK/rhandlers.rs"
cp "$HAN" "$BAK/handlers.rs"
export SQLX_OFFLINE=false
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

# Compiles first, so a mutation that does not build is reported as such and not as RED.
run_api() {
  if ! (cd api && cargo nextest run --no-run --test it >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test it -E "test(=$1::$2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# MC1 -- only an editor reads a receipt.
mutate "MC1 a viewer may read a receipt" "$REC" \
'pub async fn read_receipt(
    State(_state): State<AppState>,
    _m: Member<Editor>,' \
'pub async fn read_receipt(
    State(_state): State<AppState>,
    _m: Member<crate::inventories::extract::Viewer>,' \
  receipt_contract a_viewer_cannot_read_a_receipt

# MC2 -- only an editor opens a stored document.
mutate "MC2 a viewer may open a document" "$DOC" \
'pub async fn receipt_document(
    State(_state): State<AppState>,
    _m: Member<Editor>,' \
'pub async fn receipt_document(
    State(_state): State<AppState>,
    _m: Member<crate::inventories::extract::Viewer>,' \
  receipt_contract a_viewer_cannot_open_a_document

# MC3 -- in the 501 window a purchase writes nothing.
mutate "MC3 no purchase guard in update_item" "$HAN" \
'    if !matches!(req.purchase, Patch::Absent) {
        return Err(AppError::field("purchase", PURCHASE_NOT_YET));
    }' \
'' \
  receipt_contract a_patch_with_a_purchase_changes_nothing_yet

exit $fail
