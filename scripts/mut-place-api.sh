#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- placement, the API (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 8).
#
#   w0-build feat/placement-api 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place_api; bash scripts/mut-place-api.sh; echo "EXIT=$?"'
#
# python3 for the substitutions: the anchors contain `$1`, which perl would read as a capture.
# The SQL mutations keep `$1` referenced as `$1::uuid is not null`: a parameter no clause uses
# cannot be typed, the statement would not prepare, the build would fail -- and a build failure
# reads as RED for the wrong reason.
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=api/src/items/placement.rs
BAK=$(mktemp -d)
trap 'cp "$BAK/placement.rs" "$PLACE"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/placement.rs"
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
  if out=$(cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$PLACE" "$2" "$3"; then run_api "$4" "$5"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  cp "$BAK/placement.rs" "$PLACE"
}

# MP2 -- the newest box is this inventory's. BOTH predicates: the composite FK makes either one
# sufficient (placement_scope's comment). Breaks the_newest_box_is_this_inventorys (B's box).
mutate "MP2 newest_box unscoped" \
'            where c.inventory_id = $1
              and b.inventory_id = $1
              and c.deleted_at is null' \
'            where $1::uuid is not null
              and c.deleted_at is null' \
  placement_scope the_newest_box_is_this_inventorys

# MP3 -- a neighbour of another inventory never votes. The only inventory predicate in `places`.
mutate "MP3 places unscoped" \
'            where i.inventory_id = $1
              and i.id = any($2)' \
'            where $1::uuid is not null
              and i.id = any($2)' \
  placement_scope a_neighbour_of_another_inventory_never_votes

# MP4 -- a neighbour in a trashed box never votes. The only look at the PARENT's trash state.
mutate "MP4 trashed parent votes" \
'              and (i.parent_id is null or p.deleted_at is null)
' \
'' \
  placement_scope a_neighbour_in_a_trashed_box_never_votes

# MP5 -- a trashed box is never the newest. `c.deleted_at` is the child's, and it is live.
mutate "MP5 trashed box is newest" \
'              and b.deleted_at is null
' \
'' \
  placement_scope a_trashed_box_is_never_the_newest

# MP6 -- without embeddings the word neighbours still vote. Breaks
# without_embeddings_the_word_neighbours_vote: "newest" where "likes" was expected.
mutate "MP6 no embeddings, no likes" \
'        None => by_words(state, inventory_id, req).await?,' \
'        None => (Vec::new(), FindMatch::Words),' \
  placement without_embeddings_the_word_neighbours_vote

# MP7 -- no provider is needed. Breaks the_box_its_likes_live_in_is_offered_with_no_provider
# (503 where 200 was expected).
mutate "MP7 a provider is required" \
'    let suggestion = suggest(&state, m.inventory_id, &req).await?;' \
'    let _ = state.ai().ok_or(AppError::AiDisabled)?;
    let suggestion = suggest(&state, m.inventory_id, &req).await?;' \
  placement the_box_its_likes_live_in_is_offered_with_no_provider

exit $fail
