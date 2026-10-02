#!/usr/bin/env bash
# Batched must-run mutations for find by photo in the inventory's language (#342's follow-up, F2b).
#
# Each mutation removes one rule; the named test must go RED and the line it failed on is printed.
# Run on the build host from the repository root, against this lane's own database:
#
#   w0-build feat/find-language 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_flang; bash scripts/mut-find-language.sh; echo "EXIT=$?"'
#
# Files are restored from a copy taken first, so a failed run leaves the tree as it found it.
# `python3` for the substitutions because several contain SQL's `$1`/`$2`, which perl would eat.
# The SQL mutations compile against DATABASE_URL (not `.sqlx/`), so migrations must be applied.
set -uo pipefail
cd "$(dirname "$0")/.."
export MAILPIT_URL="${MAILPIT_URL:-http://127.0.0.1:8025}" MAILPIT_SMTP="${MAILPIT_SMTP:-127.0.0.1:1025}"

FIND=api/src/ai/find.rs
RETRIEVE=api/src/ai/retrieve.rs
DRAFT=api/src/ai/draft.rs
BAK=$(mktemp -d)
LOG=$(mktemp)
trap 'rm -rf "$BAK" "$LOG"' EXIT
for f in "$FIND" "$RETRIEVE" "$DRAFT"; do mkdir -p "$BAK/$(dirname "$f")" && cp "$f" "$BAK/$f"; done
restore() { for f in "$FIND" "$RETRIEVE" "$DRAFT"; do cp "$BAK/$f" "$f"; done; }

swap() { # swap <file> <old> <new>: exactly one match, or the mutation is reported as not applied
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

fail=0
run() { # run <label> <test binary> <test name>
  echo -n "$1: "
  if (cd api && cargo nextest run --test it -E "test(/^$2::/) & test($3)" --no-fail-fast) >"$LOG" 2>&1; then
    echo "GREEN (BAD)"
    fail=1
  else
    # The assertion's own line: the line after `panicked at`, or the compiler's error if it did not build.
    echo "RED (good): $(grep -A1 -m1 'panicked at' "$LOG" | tail -1 | sed 's/^ *//' | cut -c1-200)$(grep -m1 '^error' "$LOG" | cut -c1-160)"
  fi
  restore
}

# 1. PRIVACY, the cap: more than twelve names reach the provider.
swap "$RETRIEVE" 'order by updated_at desc, id desc limit $2"#,
        inventory_id,
        limit' 'order by updated_at desc, id desc limit $2"#,
        inventory_id,
        limit + 5' && run "cap: the sample is not capped at twelve        " find_privacy the_sample_of_names_is_capped_live_only_and_names_only

# 2. PRIVACY, live only: a trashed item's name reaches the provider.
swap "$RETRIEVE" 'select name as "name!" from items_view
            where inventory_id = $1 and deleted_at is null
            order by updated_at desc, id desc' 'select name as "name!" from items_view
            where inventory_id = $1
            order by updated_at desc, id desc' && run "live: a trashed name reaches the prompt          " find_privacy the_sample_of_names_is_capped_live_only_and_names_only

# 3. ISOLATION: another inventory's names reach this one's prompt.
swap "$RETRIEVE" 'select name as "name!" from items_view
            where inventory_id = $1 and deleted_at is null
            order by updated_at desc, id desc' 'select name as "name!" from items_view
            where ($1::uuid is not null) and deleted_at is null
            order by updated_at desc, id desc' && run "scope: another inventory's names reach it        " find_privacy another_inventorys_names_never_reach_the_prompt

# 4. The feature itself: only the drafted term is searched.
swap "$FIND" '    terms.push(query_of(draft));
    for alternative in alternatives {' '    terms.push(query_of(draft));
    for alternative in alternatives.iter().take(0) {' && run "terms: the alternatives are never searched       " find a_find_searches_the_alternative_names_too

# 5. Best-of: the first term's score wins, not the best.
swap "$FIND" '                                .and_modify(|held| {
                                    if score > *held {
                                        *held = score;
                                    }
                                })
                                .or_insert(score);' '                                .or_insert(score);' && run "best: the first term's score wins, not the best   " find an_item_keeps_its_best_score_across_the_terms

# 6. The draft route learns the find route's schema (its wire contract would move).
swap "$DRAFT" '        schema: prompt::schema(),
        schema_name: "draft",' '        schema: prompt::find_schema(),
        schema_name: "draft",' && run "draft: the draft route asks for alternatives      " find a_find_asks_for_the_draft_plus_the_names_this_inventory_uses

# 7. A NUL in an alternative survives into an ilike parameter.
swap "$FIND" ".filter(|c| *c != '\\u{0}' && !c.is_control())" ".filter(|_| true)" && run "nul: an alternative keeps its NUL and controls    " find_rule an_alternative_name_is_cleaned_deduplicated_and_capped

# 8. The floor, downwards: nothing the calibration measures moves, the unit test must hold it.
swap "$FIND" 'pub const FLOOR: f32 = 0.79;' 'pub const FLOOR: f32 = 0.75;' && run "floor: FLOOR drops to 0.75                        " find_rule the_list_is_cut_by_the_spread_and_never_below_two

restore
echo "mutations that failed to go red: $fail"
exit "$fail"
