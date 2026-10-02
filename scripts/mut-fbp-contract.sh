#!/usr/bin/env bash
# Batched mutations for PR F1 -- the find-by-photo contract (issue #342, plan
# docs/superpowers/plans/2026-09-22-find-by-photo.md, task 12).
#
# Each mutation must print RED: the rule it removes has to take a named test down with it.
# Run it on the build host, from the repository root, against THIS lane's database:
#
#   w0-build feat/find-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_find_contract; bash scripts/mut-fbp-contract.sh; echo "EXIT=$?"'
#
# It edits files in place and restores them from a copy taken first, so a failed run leaves the
# tree as it found it and never touches git state on the shared checkout.
set -uo pipefail
cd "$(dirname "$0")/.."

SERVER_INFO=api/src/auth/server_info.rs
FIND=api/src/ai/find.rs
GUARD=api/src/plan/guard.rs
BAK=$(mktemp -d)
trap 'rm -rf "$BAK"' EXIT

save() { mkdir -p "$BAK/$(dirname "$1")" && cp "$1" "$BAK/$1"; }
restore() { cp "$BAK/$1" "$1"; }

# A mutation that no longer applies is a silent pass, so every substitution is checked.
edited() { ! diff -q "$BAK/$1" "$1" >/dev/null; }

# `--test it` filtered to one file and not the whole suite: a batch that ran 746 tests three times would take an
# hour, and the assertion each mutation must break is named beside it.
run_api() {
  if (cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" >/dev/null 2>&1); then
    echo "GREEN (BAD)"
  else
    echo "RED (good)"
  fi
}

save "$SERVER_INFO"
save "$FIND"
save "$GUARD"
fail=0

# MF1 (MUST-RUN) -- a server with no provider offers no find.
#
# Why nothing else keeps that assertion true: `find` is a plain `bool` on a `Serialize` struct, so
# no type check is involved; `App::new` builds a server with `state.ai == None`, and the route's
# own tests all run under `App::with_ai`, where `true` is correct. The only test that reads a
# provider-less server's `find` is this one and the whole-object assertion beside it.
# Breaks: ai_server "a_server_with_no_provider_offers_no_find" -> `"find": true` where `false`
#         was expected, at the first assert_eq!.
echo -n "MF1 api: ai.find is true without a provider: "
perl -0pi -e 's/            find: state\.ai\.is_some\(\),/            find: true,/' "$SERVER_INFO"
edited "$SERVER_INFO" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_api ai_server a_server_with_no_provider_offers_no_find
restore "$SERVER_INFO"

# MF1b (MUST-RUN) -- the 501 is behind the membership, not in front of it.
#
# Why nothing else keeps that assertion true: the route answers 501 unconditionally in this PR, so
# no handler logic distinguishes a member from a stranger -- the extractor is the whole rule. With
# `CurrentUser` the request still needs a bearer, so the anonymous test stays green; only a caller
# who holds a token and no membership can tell the two apart, which is what this test is.
# Breaks: find_contract "a_caller_who_is_not_a_member_is_told_nothing" -> 501 where 404 was
#         expected.
echo -n "MF1b api: the find takes CurrentUser instead of Member<Viewer>: "
perl -0pi -e 's/    _m: Member<Viewer>,/    _m: crate::auth::extract::CurrentUser,/' "$FIND"
edited "$FIND" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_api find_contract a_caller_who_is_not_a_member_is_told_nothing
restore "$FIND"

# MFG (MUST-RUN) -- the item limit does not gate a find, which is the class this PR chose.
#
# Why nothing else keeps that assertion true: `every_inventory_write_in_the_document_is_in_the_
# route_table` only asserts that the route is IN the table, never which class it carries, and the
# guard runs in `Member` before the handler -- so no test of the handler can see this. A find
# absent from the table would default to `Class::Create` and fail the same way; this mutation is
# the near miss, an entry with the wrong class.
# Breaks: find_contract "a_full_inventory_can_still_be_searched_by_photograph" -> 403
#         plan_items_exceeded where the 501 was expected.
echo -n "MFG api: ai/find is a Create in the item-limit guard: "
perl -0pi -e 's{\("POST", "/api/v1/inventories/\{inv\}/ai/find", Class::Exit\),}{("POST", "/api/v1/inventories/{inv}/ai/find", Class::Create),}' "$GUARD"
edited "$GUARD" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_api find_contract a_full_inventory_can_still_be_searched_by_photograph
restore "$GUARD"

# Restored, and said so: a batch that left a mutation behind would be a lane pushing one.
git diff --quiet -- "$SERVER_INFO" "$FIND" "$GUARD" || { echo "TREE NOT RESTORED"; fail=1; }
echo "tree restored"
exit "$fail"
