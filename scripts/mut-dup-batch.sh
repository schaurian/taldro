#!/usr/bin/env bash
# Batched must-run mutations for #456 -- the duplicate batch embedded once and its neighbours read
# in one statement.
#
#   w0-build perf-duplicates-batch 'bash scripts/mut-dup-batch.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(api/src/items/duplicates.rs api/src/ai/retrieve.rs)
restore() { for f in "${FILES[@]}"; do cp "$BAK/$(basename "$f")" "$f"; done; }
for f in "${FILES[@]}"; do cp "$f" "$BAK/$(basename "$f")"; done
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

DUP=api/src/items/duplicates.rs
RET=api/src/ai/retrieve.rs
BATCH=a_batch_is_embedded_once_and_each_probe_keeps_its_own_neighbours
MANY=many_vectors_answer_as_each_alone_and_stay_scoped

mutate "MB1 one embed_query per probe" "$DUP" \
'match embedder.embed_queries(&wanted) {' \
'match wanted.iter().map(|t| embedder.embed_query(t)).collect::<anyhow::Result<Vec<_>>>() {' \
  duplicates "$BATCH"

mutate "MB2 lists mapped over every probe" "$DUP" \
'                    Some(_) => found.next().unwrap_or_default(),
                    None => Vec::new(),' \
'                    _ => found.next().unwrap_or_default(),' \
  duplicates "$BATCH"

mutate "MB3 farthest first" "$RET" \
'            order by q.ord, n.distance"#' \
'            order by q.ord, n.distance desc"#' \
  duplicates "$MANY"

mutate "MB4 no item scope" "$RET" \
'                    where e.inventory_id = $1
                      and i.inventory_id = $1
' \
'                    where e.inventory_id = $1
' \
  duplicates "$MANY"

mutate "MB5 no embedding scope" "$RET" \
'                    where e.inventory_id = $1
                      and i.inventory_id = $1
' \
'                    where i.inventory_id = $1
' \
  duplicates "$MANY"

exit $fail
