#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- receipt intake's API (issue #377, plan
# docs/superpowers/plans/2026-10-02-receipt-intake.md, tasks 9-13): MA1-MA5.
#
#   w0-build feat/receipt-api 'bash scripts/mut-receipt-api.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted. The queries
# change, so the macros check them against the live database (SQLX_OFFLINE=false).
set -uo pipefail
cd "$(dirname "$0")/.."

FILES=(api/src/items/purchase.rs api/src/receipts/handlers.rs api/src/receipts/sweep.rs api/src/ai/receipt.rs)
BAK=$(mktemp -d)
for f in "${FILES[@]}"; do cp "$f" "$BAK/$(echo "$f" | tr / _)"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$(echo "$f" | tr / _)" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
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

mutate() { # mutate <label> <file> <old> <new> <test module> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# The unmutated tests first: a red baseline would make every RED below meaningless.
echo -n "baseline: "
if (cd api && cargo nextest run --test it -E 'test(/^(purchases|receipts|receipt_route)::/)' >/dev/null 2>&1); then
  echo "GREEN (good)"
else
  echo "RED (BAD)"; fail=1
fi

# MA1 -- a purchase never points at another inventory's receipt.
mutate "MA1 receipt_exists without the inventory" api/src/items/purchase.rs \
'where id = $1 and inventory_id = $2) as "ok!""#' \
'where id = $1 and $2::uuid is not null) as "ok!""#' \
  purchases another_inventorys_receipt_is_404

# MA2 -- a viewer never gets the document.
mutate "MA2 a viewer may open the document" api/src/receipts/handlers.rs \
'pub async fn receipt_document(
    State(state): State<AppState>,
    m: Member<Editor>,' \
'pub async fn receipt_document(
    State(state): State<AppState>,
    m: Member<crate::inventories::extract::Viewer>,' \
  receipts a_viewer_gets_403_even_with_the_url

# MA3 -- the sweep never deletes a referenced receipt.
mutate "MA3 the sweep ignores references" api/src/receipts/sweep.rs \
"
           and not exists (select 1 from item_purchases p where p.receipt_id = r.id)\"" \
'"' \
  receipts the_sweep_keeps_a_referenced_receipt

# MA4 -- a refusal before reserve spends nothing.
mutate "MA4 reserve before prepare_source" api/src/ai/receipt.rs \
'    let prepared = prepare_source(&state, INPUTS, req.source, req.item_id).await?;

    let reservation =
        ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Receipt).await?;' \
'    let reservation =
        ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Receipt).await?;
    let prepared = prepare_source(&state, INPUTS, req.source, req.item_id).await?;' \
  receipt_route a_scanned_pdf_spends_nothing

# MA5 -- the AI route stores nothing.
mutate "MA5 the AI route keeps the document" api/src/ai/receipt.rs \
'    let default_warranty_months = sqlx::query_scalar!(' \
'    sqlx::query("insert into receipts (id, inventory_id, document_kind, mime, bytes, size) values ($1, $2, '"'"'text'"'"', '"'"'text/plain'"'"', '"'"'\x41'"'"'::bytea, 1)")
        .bind(Uuid::now_v7())
        .bind(m.inventory_id)
        .execute(&state.pool)
        .await?;
    let default_warranty_months = sqlx::query_scalar!(' \
  receipt_route reading_stores_nothing

exit $fail
