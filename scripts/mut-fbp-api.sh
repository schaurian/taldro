#!/usr/bin/env bash
# Batched mutations for PR F2 -- find by photo, the handler for real (issue #342, plan
# docs/superpowers/plans/2026-09-22-find-by-photo.md, task 18).
#
# Each mutation must print RED: the rule it removes has to take a named test down with it.
# Run it on the build host, from the repository root, against THIS lane's database:
#
#   w0-build feat/find-route 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_find_route; bash scripts/mut-fbp-api.sh; echo "EXIT=$?"'
#
# It edits files in place and restores them from a copy taken first, so a failed run leaves the
# tree as it found it and never touches git state on the shared checkout.
#
# `python3` and not `perl -0pi -e` for the substitutions: three of the replacements contain `$1`
# and `$2` -- SQL placeholders -- which perl would read as capture groups.
set -uo pipefail
cd "$(dirname "$0")/.."

FIND=api/src/ai/find.rs
RETRIEVE=api/src/ai/retrieve.rs
GUARD=api/src/plan/guard.rs
BAK=$(mktemp -d)
trap 'rm -rf "$BAK"' EXIT

save() { mkdir -p "$BAK/$(dirname "$1")" && cp "$1" "$BAK/$1"; }
restore() { cp "$BAK/$1" "$1"; }

# A mutation that no longer applies is a silent pass, so every substitution is checked: `swap`
# exits non-zero when the anchor is not there exactly once.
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

# `--test it -E test(/^<file>::/) & test(<name>)` and not the whole suite: a batch that ran the whole suite seven
# times would take hours, and the assertion each mutation must break is named beside it.
run_api() {
  if (cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" >/dev/null 2>&1); then
    # A mutation the suite survives is a rule with no test, and the batch says so with its exit
    # code as well as its word: a lane reading only `EXIT=0` must not read it as six REDs.
    echo "GREEN (BAD)"
    fail=1
  else
    echo "RED (good)"
  fi
}

save "$FIND"
save "$RETRIEVE"
save "$GUARD"
fail=0

step() { # step <label> <file>
  echo -n "$1: "
  if ! swap "$2" "$3" "$4"; then echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
}

# MF2 (MUST-RUN) -- every call is counted, whatever the outcome.
#
# The mutation is the one a handler written in the obvious order would have: reserve where the
# answer is, inside the `Ok` arm, so a provider that failed costs nothing. Simply moving the
# `reserve` below the `.await` is NOT this rule -- it still reserves on every path and the suite
# stays green, which is what the first run of this batch measured.
#
# Why nothing else keeps that assertion true: the two answering outcomes (`ok`, `unparsed`) still
# write their row, so the per-outcome assertion below the count would pass on its own; the COUNT
# is what catches a call that was never reserved, and no other test in the suite counts
# `ai_usage` rows for this route. `a_provider_that_answered_keeps_the_action` also goes red,
# which is a second net rather than the reason.
# Breaks: find_money "one_ai_usage_row_per_call_kind_find_whatever_came_back" -> 2 rows where 4
#         were expected, at `assert_eq!(rows.len(), 4)`.
step "MF2 api: the action is reserved only where the answer is" "$FIND" \
'    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;
    let raw = match provider.complete(draft::request(&photo)).await {
        Ok((raw, usage)) => {' \
'    let raw = match provider.complete(draft::request(&photo)).await {
        Ok((raw, usage)) => {
            let reservation =
                ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;'
# ...and the failure path then has nothing to settle. Two substitutions, one mutation: `swap`
# directly, so the label above is printed once.
swap "$FIND" \
'            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            return Err(AppError::AiUpstream);' \
'            return Err(AppError::AiUpstream);' || { echo -n "SECOND SUBSTITUTION DID NOT APPLY "; fail=1; }
run_api find_money one_ai_usage_row_per_call_kind_find_whatever_came_back
restore "$FIND"

# MF3 (MUST-RUN) -- an accepted request is never handed back.
#
# Why nothing else keeps that assertion true: the first half of the same test (a REFUSED request
# IS released) still passes, which is exactly why the two halves are in one test with two counts.
# `one_ai_usage_row_per_call...` uses different failures and would also go red; that is a second
# net rather than the reason. `ledger::release` is private, so the mutation is the delete it
# would have made.
# Breaks: find_money "a_provider_that_answered_keeps_the_action" -> 0 rows where 3 were expected.
step "MF3 api: every provider failure hands the action back" "$FIND" \
'            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;' \
'            sqlx::query("delete from ai_usage where id = $1")
                .bind(reservation.id)
                .execute(&state.pool)
                .await
                .map_err(|e| AppError::Internal(e.into()))?;'
run_api find_money a_provider_that_answered_keeps_the_action
restore "$FIND"

# MF4 (MUST-RUN) -- a candidate is only ever this inventory's item.
#
# Why nothing else keeps that assertion true: the misfiled row is reachable only when the two
# predicates disagree, and `misfile_embedding` is the only thing in the suite that creates that
# state. Through the route it would still be excluded by `hydrate`'s own `inventory_id = $1`,
# which is exactly why `find_scope.rs` calls `meaning_scored` directly. The macro recompiles
# cleanly without the predicate against this lane's database, so no type error stands in for the
# assertion.
# Breaks: find_scope "each_scope_of_the_scored_meaning_query_holds_on_its_own" -> "an item of
#         another inventory reached A's candidates".
step "MF4 api: the scored meaning query is scoped once, not twice" "$RETRIEVE" \
'            where e.inventory_id = $1
              and i.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.score)).collect())' \
'            where e.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.score)).collect())'
run_api find_scope each_scope_of_the_scored_meaning_query_holds_on_its_own
restore "$RETRIEVE"

# MF5 (MUST-RUN) -- `sure` needs the margin, not just the floor.
#
# Why nothing else keeps that assertion true: `SURE_MARGIN` is read in exactly this one
# expression, and it stays referenced by `a_wide_margin_between_two_poor_matches_is_not_a_claim`'s
# own assertion, so there is no dead-code warning to mask the result. No integration test in this
# PR asserts `sure` for an ambiguous input -- the fake provider returns one canned draft -- so the
# fixture test is the only thing that sees the case at all.
# Breaks: find_rule "the_ambiguous_photo_is_never_sure" -> a named row was answered as a sure
#         match; and "the_measured_calibration_is_what_the_rule_claims" on the sure count.
step "MF5 api: sure is the floor alone, without the margin" "$FIND" \
'    let sure = best >= SURE_FLOOR && (kept.len() == 1 || best - kept[1].score >= SURE_MARGIN);' \
'    let sure = best >= SURE_FLOOR;'
run_api find_rule the_ambiguous_photo_is_never_sure
restore "$FIND"

# MF6 (MUST-RUN) -- the word path is never sure.
#
# Why nothing else keeps that assertion true: `matched` is read in exactly this one branch, so
# removing it leaves the parameter unused -- an `unused_variables` WARNING, which
# `cargo nextest run` does not turn into an error (only `cargo clippy -- -D warnings` does, and
# that is a separate gate step). The test therefore compiles and the assertion is what fails,
# which is the point. `find_refusals`'s word-path test is a second net, not the reason.
# Breaks: find_rule "without_embeddings_nothing_is_ever_sure" -> 0 candidates where 3 were
#         expected, because an RRF score of 0.0164 is below FLOOR.
step "MF6 api: decide applies the cosine rule to the word path" "$FIND" \
'    if matched == FindMatch::Words {
        let mut kept = scored;
        kept.truncate(CANDIDATES);
        return (kept, false);
    }
' ''
run_api find_rule without_embeddings_nothing_is_ever_sure
restore "$FIND"

# MF7 (MUST-RUN) -- the photograph reaches no table and no disk.
#
# Why nothing else keeps that assertion true: no other test in the suite asserts anything about
# `item_images` after an AI call, the write succeeds (the columns are nullable-free but the row
# it needs exists and the statement is an upsert), and the response body is unchanged -- so the
# only observable difference is the one this test looks at.
# Breaks: find_privacy "nothing_of_the_photograph_is_stored" -> "a find stored image bytes".
step "MF7 api: the photograph is written onto an item row" "$FIND" \
'    drop(photo);' \
'    sqlx::query(
        "insert into item_images (item_id, mime, bytes, thumb, size, width, height)
         select id, $1, $2, $2, $3, 1, 1 from items
          where inventory_id = $4 and deleted_at is null limit 1
         on conflict (item_id) do update set bytes = excluded.bytes",
    )
    .bind(&photo.mime)
    .bind(&photo.bytes)
    .bind(photo.bytes.len() as i32)
    .bind(m.inventory_id)
    .execute(&state.pool)
    .await
    .map_err(|e| AppError::Internal(e.into()))?;
    drop(photo);'
run_api find_privacy nothing_of_the_photograph_is_stored
restore "$FIND"

# MF8 -- the item limit does not gate a find.
#
# Why nothing else keeps that assertion true: `every_inventory_write_in_the_document_is_in_the_
# route_table` asserts only that the route is IN the table, never which class it carries, and the
# guard runs in `Member` before the handler -- so no test of the handler itself can see this.
# Breaks: find_refusals "a_full_plan_can_still_look_something_up" -> 403 plan_items_exceeded
#         where the 200 was expected. (find_contract's twin goes red too.)
step "MF8 api: ai/find is a Create in the item-limit guard" "$GUARD" \
'("POST", "/api/v1/inventories/{inv}/ai/find", Class::Exit),' \
'("POST", "/api/v1/inventories/{inv}/ai/find", Class::Create),'
run_api find_refusals a_full_plan_can_still_look_something_up
restore "$GUARD"

# Restored, and said so: a batch that left a mutation behind would be a lane pushing one.
git diff --quiet -- "$FIND" "$RETRIEVE" "$GUARD" || { echo "TREE NOT RESTORED"; fail=1; }
echo "tree restored"
exit "$fail"
