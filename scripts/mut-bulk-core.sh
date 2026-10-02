#!/usr/bin/env bash
# Batched mutations for PR B0 (bulk intake calibration, #376). Each one is applied, its named test
# run alone, red or green recorded with the failing assertion, and reverted. Run on the build host:
#   w0-build <ref> 'bash scripts/mut-bulk-core.sh; echo "EXIT=$?"'
# Exits non-zero if any mutation survives (its test stays green).
set -uo pipefail
cd "$(dirname "$0")/../api"

survived=0
mutate() { # id file perl-substitution nextest-filter...
  local id="$1" file="$2" sub="$3"
  shift 3
  cp "$file" "$file.orig"
  perl -0pi -e "$sub" "$file"
  if cmp -s "$file" "$file.orig"; then
    echo "$id: SUBSTITUTION DID NOT APPLY"
    survived=1
  else
    local log
    log="$(cargo nextest run --no-fail-fast "$@" 2>&1)"
    if [[ $? -eq 0 ]]; then
      echo "$id: GREEN (survived)"
      survived=1
    else
      echo "$id: RED -- $(grep -m1 -E 'assertion|panicked|left:|expect' <<<"$log" | tr -s ' ')"
    fi
  fi
  # cp + touch, never mv: mv would give the file back its OLD mtime, older than the mutated
  # build, and cargo would keep running the mutant afterwards.
  cp "$file.orig" "$file"
  rm "$file.orig"
  touch "$file"
}

mutate MB1 src/ai/bulk.rs 's/if out\.len\(\) == usize::from\(cap\) \{\s*more = true;\s*break;\s*\}//' \
  --lib ai::bulk::tests::an_answer_over_the_cap_keeps_the_first_cap_and_says_more
mutate MB2 src/ai/bulk.rs 's/draft\.serial = None;//' \
  --lib ai::bulk::tests::a_bulk_draft_never_carries_a_serial_or_barcode
mutate MB4 src/bin/ai_eval.rs 's/if ut\.insert\(t\) && ud\.insert\(d\)/if { ut.insert(t); true } \&\& ud.insert(d)/' \
  --bin ai_eval tests::two_drafts_of_one_thing_count_once
mutate MT-anthropic src/ai/anthropic.rs 's/builder = builder\.timeout\(t\);/let _ = t;/' \
  --test it fake_provider::a_per_call_timeout_overrides_the_anthropic_clients_deadline
mutate MT-openai src/ai/openai.rs 's/request = request\.timeout\(t\);/let _ = t;/' \
  --test it fake_provider::a_per_call_timeout_overrides_the_openai_clients_deadline

mutate ML1 src/bin/ai_eval.rs 's/s\.drafted_rows -= parts\.len\(\) - 1;//' \
  --bin ai_eval tests::a_split_group_is_one_hit_and_one_drafted_row
mutate ML2 src/bin/ai_eval.rs 's/fn fold_word\(w: &str\) -> String \{\n    let mut w = w\.to_lowercase\(\);/fn fold_word(w: &str) -> String {\n    let mut w = w.to_lowercase();\n    return w;/' \
  --bin ai_eval tests::plurals_and_case_fold

exit "$survived"
