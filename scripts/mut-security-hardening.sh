#!/usr/bin/env bash
# Batched must-run mutations for the security-hardening PR (security review of 2026-12-25).
#
#   w0-build security-hardening 'bash scripts/mut-security-hardening.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted with
# `git checkout` of the one file. The sqlx macros run against the slot's live database.
set -uo pipefail
cd "$(dirname "$0")/.."
if ! git diff --quiet; then
  echo "the worktree has changes; refusing to mutate it" >&2
  exit 2
fi
export SQLX_OFFLINE=false
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
import os
want_all = os.environ.get("MUT_ALL") == "1"
if (s.count(old) < 1) if want_all else (s.count(old) != 1):
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

# run <crate dir> <nextest selection args...>
run() {
  local dir=$1; shift
  if ! (cd "$dir" && cargo nextest run --no-run "$@" >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd "$dir" && cargo nextest run --no-fail-fast "$@" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -8 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <crate dir> <nextest args...>
  local label=$1 file=$2 old=$3 new=$4; shift 4
  # ONLY=C runs the mutations whose label starts with C, and skips the rest.
  if [ -n "${ONLY:-}" ] && [ "${label#"$ONLY"}" = "$label" ]; then return; fi
  echo -n "$label: "
  if swap "$file" "$old" "$new"; then run "$@"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  git checkout -q -- "$file"
}

IMP=api/src/inventories/import/mod.rs
EXP=api/src/inventories/export/mod.rs

# F1a -- the body is read before the single import slot is taken.
mutate "F1a slot taken before the upload" "$IMP" \
'    let _upload = state.import_uploads.take().await?;' \
'    let _early = state.import_slots.take().await?;
    let _upload = state.import_uploads.take().await?;' \
  api --test it -E 'test(=import::a_slow_upload_holds_no_slot_and_ends_at_its_deadline)'

# F1b -- retired numbers and tags are bounded by the item limit.
mutate "F1b no string bound" api/src/inventories/import/plan.rs \
'    let Some(limit) = limit else {
        return Ok(());
    };
    let retired' \
'    let Some(limit) = limit.filter(|_| false) else {
        return Ok(());
    };
    let retired' \
  api --lib -E 'test(=inventories::import::plan::tests::retired_numbers_and_tags_are_bounded_by_the_item_limit)'

# F1c -- a duplicate retired number is still named, on the key.
mutate "F1c batched insert misses a duplicate" api/src/inventories/import/replay.rs \
'           where r.rn > 1
              or exists' \
'           where exists' \
  api --test it -E 'test(=import::a_retired_number_listed_twice_in_another_case_is_named)'

# F2a -- the throughput floor.
mutate "F2a no throughput floor" "$EXP" \
'        if self.min_bytes == 0 || self.window_start.elapsed() < self.window {' \
'        if true || self.window_start.elapsed() < self.window {' \
  api --lib -E 'test(=inventories::export::tests::a_reader_that_trickles_is_cut_off_by_the_throughput_floor)'

# F2b -- one export per account.
mutate "F2b no per-account turn" "$EXP" \
'        if !fresh {' \
'        if !fresh && false {' \
  api --lib -E 'test(=inventories::export::tests::one_account_runs_one_export_at_a_time)'

# F3a -- the forwarded header only from a trusted peer.
mutate "F3a any peer is believed" api/src/mail/limit.rs \
'        && !is_trusted(peer)' \
'        && false' \
  api --lib -E 'test(=mail::limit::tests::the_forwarded_header_is_believed_only_from_a_trusted_peer)'

# F3b -- /metrics off the public router.
mutate "F3b /metrics back on the public router" api/src/lib.rs \
'        .route("/readyz", get(readyz));' \
'        .route("/readyz", get(readyz))
        .route("/metrics", get(metrics::render));' \
  api --test it -E 'test(=metrics_listener::metrics_are_not_served_on_the_public_listener)'

# F3c -- the UI proxy appends its peer.
mutate "F3c UI proxy forwards the header as received" ui/server/src/proxy.rs \
'    append_forwarded_for(&mut parts);
' \
'' \
  ui/server --test proxy -E 'test(=the_peer_is_appended_to_x_forwarded_for)'

# F4a -- the invisible class.
mutate "F4a allow-list only" api/src/validate.rs \
'    is_refused_format(c)
        || matches!(
            general_category(c),' \
'    is_refused_format(c)
        || false && matches!(
            general_category(c),' \
  api --lib -E 'test(=validate::tests::every_invisible_character_the_review_found_is_refused)'

# F4b -- a look-alike tag is the same tag.
mutate "F4b exact-text holders" api/src/items/tags.rs \
'           where t.inventory_id = $1
             and t.tag_key = any(select taldro_tag_key(x) from unnest($2::text[]) as x)
           order by t.tag"#,' \
'           where t.inventory_id = $1 and t.tag = any($2)
           order by t.tag"#,' \
  api --test it -E 'test(=items::a_tag_that_differs_only_in_case_or_width_is_taken)'

# F4c -- stored composed.
mutate "F4c not normalised" api/src/validate.rs \
'        nfc(&trimmed)
    }' \
'        trimmed
    }' \
  api --lib -E 'test(=validate::tests::short_text_is_stored_composed)'

# F5 -- the per-account inventory limit on create.
mutate "F5 create ignores the inventory limit" api/src/inventories/handlers.rs \
'    lock_inventory_limit(&mut tx, current.id, state.config.inventory_limit).await?;' \
'' \
  api --test it -E 'test(=import::the_inventory_limit_refuses_a_create_and_an_import_past_it)'

SHEET=api/src/inventories/import/sheet/mod.rs

# C1 -- the CSV body under the upload deadline.
mutate "C1 CSV body without a deadline" "$SHEET" \
'    let bytes = match tokio::time::timeout(
        state.config.import_upload_deadline,
        read_limited(body, MAX_CSV_BYTES),
    )
    .await
    {' \
'    let bytes = match Ok::<_, ()>(read_limited(body, MAX_CSV_BYTES).await) {' \
  api --test it -E 'test(=import_csv::a_trickling_csv_upload_ends_at_its_deadline)'

# C2 -- the CSV import counts against the inventory limit (both checks off).
MUT_ALL=1 mutate "C2 CSV ignores the inventory limit" "$SHEET" \
'state.config.inventory_limit,' \
'None,' \
  api --test it -E 'test(=import_csv::a_csv_import_past_the_inventory_limit_is_refused)'

# C3 -- the CSV planner compares tags and numbers on their key.
mutate "C3 CSV planner on exact text" api/src/inventories/import/sheet/build.rs \
'                if let Some(other) = claimed.get(&fold_key(string)) {' \
'                if let Some(other) = claimed.get(string) {' \
  api --lib -E 'test(=inventories::import::sheet::build::tests::a_number_in_another_width_is_an_error_on_the_later_row)'

# C4 -- the CSV import bounds tags.
mutate "C4 CSV without the tag bound" "$SHEET" \
'    item_limit::check_strings(&plan.doc, state.config.import_item_limit)?;' \
'' \
  api --test it -E 'test(=import_csv::a_csv_with_more_tags_than_the_limit_admits_is_refused)'

exit $fail
