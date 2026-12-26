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

# MR8 viewer receipt rule: everybody may see receipts.
mutate MR8-viewer-receipts "$R" 's/let receipts_visible = m\.role >= Role::Editor;/let receipts_visible = true;/' \
  "--test it -E test(/^report::a_viewer_gets_the_report_without_receipts/)"
# MR7 trashed items: the recursive member forgets the trash.
mutate MR7-trashed "$R" 's/join scope s on c\.parent_id = s\.id\n\s*where c\.deleted_at is null/join scope s on c.parent_id = s.id/' \
  "--test it -E test(/^report::the_csv_groups_by_room_and_totals_per_currency/)"
# MR9 box scope: the anchor ignores the box.
mutate MR9-box-scope "$R" 's/else id = \$2 end/else parent_id is null end/' \
  "--test it -E test(/^report::a_box_scope_is_its_subtree_and_nothing_else/)"
# MR3 value is the unit price, not price x quantity.
mutate MR3-quantity "$M" 's/minor: u\.minor \* i128::from\(row\.quantity\)/minor: u.minor/' \
  "--test it -E test(/^report::the_csv_groups_by_room_and_totals_per_currency/)"
# MR4 totals summed across currencies.
mutate MR4-per-currency "$M" 's/Some\(v\) => \*self\.by_currency\.entry\(v\.currency\.clone\(\)\)/Some(v) => *self.by_currency.entry(String::from("EUR"))/' \
  "--lib -E test(report::model::tests::totals_are_price_times_quantity_per_currency)"

exit $fail
