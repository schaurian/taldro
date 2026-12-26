#!/usr/bin/env bash
# Must-run mutations of the insurance report (spec 2026-12-25-insurance-report): apply each, run
# only its named test, record red (caught) or green (survived), revert. Run from the repo root on
# the build host: `w0-build <ref> scripts/mut-insurance-report.sh`.
set -u
cd api || exit 2
fail=0

mutate() { # name file perl-substitution test-filter
  local name=$1 file=$2 sub=$3 filter=$4
  # Reverted with git, never from a copy: a copy on a full disk is an empty file, and restoring
  # it once destroyed the source it was meant to protect.
  git diff --quiet -- "$file" || { echo "MUT $name: $file is dirty, refusing"; fail=1; return; }
  perl -0pi -e "$sub" "$file"
  if git diff --quiet -- "$file"; then
    echo "MUT $name: PATTERN NOT FOUND"; fail=1
    return
  fi
  if cargo nextest run --no-fail-fast $filter > /tmp/mut-ir.log 2>&1; then
    echo "MUT $name: SURVIVED (green)"; fail=1
  elif ! grep -q '^ *FAIL \[' /tmp/mut-ir.log; then
    echo "MUT $name: INVALID (no test failed; build error?)"; fail=1
  else
    echo "MUT $name: caught (red) -- $(grep -m1 -E 'panicked at|assertion' /tmp/mut-ir.log | tr -s ' ' | cut -c1-160)"
  fi
  git checkout -- "$file"
}

M=src/inventories/report/model.rs
R=src/inventories/report/mod.rs
P=src/inventories/report/pdf.rs
C=src/inventories/report/csv.rs
it() { echo "--test it -E test(/^report::$1/)"; }
lib() { echo "--lib -E test($1)"; }

# Must-run (money, data, privacy).
mutate MR8-viewer-receipts "$R" 's/let receipts_visible = m\.role >= Role::Editor;/let receipts_visible = true;/' "$(it a_viewer_gets_the_report_without_receipts)"
mutate MR7-trashed-child "$R" 's/join scope s on c\.parent_id = s\.id\n\s*where c\.deleted_at is null/join scope s on c.parent_id = s.id/' "$(it the_csv_groups_by_room_and_totals_per_currency)"
mutate MR11-trashed-root "$R" 's/where inventory_id = \$1 and deleted_at is null\n(\s*)and \(case/where inventory_id = \$1\n$1and (case/' "$(it the_csv_groups_by_room_and_totals_per_currency)"
mutate MR9-box-scope "$R" 's/else id = \$2 end/else parent_id is null end/' "$(it a_box_scope_is_its_subtree_and_nothing_else)"
mutate MR3-quantity "$M" 's/minor: u\.minor \* i128::from\(row\.quantity\)/minor: u.minor/' "$(it the_csv_groups_by_room_and_totals_per_currency)"
mutate MR4-per-currency "$M" 's/Some\(v\) => \*self\.by_currency\.entry\(v\.currency\.clone\(\)\)/Some(v) => *self.by_currency.entry(String::from("EUR"))/' "$(lib report::model::tests::totals_are_price_times_quantity_per_currency)"

# The model's rules.
mutate MR1-priced-container "$M" 's/if kids\.is_empty\(\) \|\| item\.has_purchase \{/if kids.is_empty() {/' "$(lib report::model::tests::rooms_are_sections_and_boxes_are_locations)"
mutate MR2-loose-section "$M" 's/if root\.is_none\(\) && !has_kids \{/if false {/' "$(lib report::model::tests::rooms_are_sections_and_boxes_are_locations)"
mutate MR5-viewer-cell "$M" 's/receipt: if !receipts_visible \{/receipt: if false {/' "$(lib report::model::tests::a_viewer_sees_not_shown_never_no)"
mutate MR12-location-levels "$M" 's/if out\.len\(\) == LOCATION_LEVELS \{/if false {/' "$(lib report::model::tests::a_very_deep_chain_builds_with_short_locations)"
mutate MR13-field-cap "$M" 's/Some\(\(at, _\)\) => format!\("\{\}…", &s\[\.\.at\]\),/Some(_) => s.to_owned(),/' "$(lib report::model::tests::long_fields_are_capped)"

# The layouts.
mutate MR14-fit-budget "$P" 's/if n == budget \|\| width \+ w > max \{/if width + w > max {/' "$(lib report::pdf::tests::fitting_a_huge_name_measures_a_bounded_number_of_glyphs)"
mutate MR15-totals-paginate "$P" 's/if i > 0 \{\n\s*self\.ensure\(12\.0, cont\);\n\s*\}//' "$(lib report::pdf::tests::a_totals_block_taller_than_a_page_continues_on_the_next)"
mutate MR6-csv-defuse "$C" "s/if at_start && matches!\(c, '=' \| '\+' \| '-' \| '\@' \| '\\\\t' \| '\\\\r'\) \{/if false {/" "$(lib report::csv::tests)"
mutate MR16-csv-after-separator "$C" "s/at_start = matches!\(c, ';' \| '\\\\t' \| '\\\\n' \| '\\\\r'\);/at_start = false;/" "$(lib report::csv::tests)"

# Weight: thumbnails, slots, cooldown, rows.
mutate MR17-thumbs-stop "$R" 's/if full \{\n\s*left_out \+= chunk\.len\(\);\n\s*continue;\n\s*\}//' "$(lib report::tests::the_thumbnail_caps_stop_the_reading)"
mutate MR18-no-thumb-caps "$R" 's/if full \|\| out\.len\(\) >= max_thumbs \|\| bytes \+ t\.len\(\) > max_bytes \{/if full {/' "$(lib report::tests::the_thumbnail_caps_stop_the_reading)"
mutate MR19-cooldown "$R" 's/if let Some\(at\) = last\.get\(&key\) \{/if let Some(at) = None::<&Instant> {/' "$(it a_second_report_of_the_same_format_waits)"
mutate MR20-no-slot "$R" 's/let slot = Some\(state\.export_slots\.take\(\)\?\);/let slot = state.export_slots.take().ok();/' "$(it a_busy_server_refuses_both_formats)"
mutate MR21-slot-until-sent "$R" 's/_slot: slot,/_slot: None,/' "$(it the_slot_is_held_until_the_body_is_read)"
mutate MR22-row-cap "$R" 's/rows\.truncate\(MAX_ROWS\);//' "$(it a_huge_scope_is_cut_and_says_so)"

exit $fail
