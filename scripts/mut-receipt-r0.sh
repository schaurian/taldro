#!/usr/bin/env bash
# Batched must-run mutations for PR R0 (receipt intake calibration, #377): MR1-MR4. Each one is
# applied by exact anchor, its named test run alone, red or green recorded with the failing
# assertion, and reverted. An anchor that no longer matches fails the batch. Run on the build host:
#   w0-build <ref> 'bash scripts/mut-receipt-r0.sh; echo "EXIT=$?"'
# Exits non-zero if any mutation survives (its test stays green) or does not apply.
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
      echo "$id: RED -- $(grep -m1 -E 'assertion|panicked|left:|expect|TIMEOUT' <<<"$log" | tr -s ' ')"
    fi
  fi
  # cp + touch, never mv: mv would give the file back its OLD mtime and cargo would keep the mutant.
  cp "$file.orig" "$file"
  rm "$file.orig"
  touch "$file"
}

mutate MR1 src/ai/receipt.rs 's/(pub fn decimal_separator\(total: Option<&str>, amounts: &\[&str\]\) -> char \{\n)/$1    return \x27.\x27;\n/' \
  --test it receipt_pure::german_amounts_are_not_a_hundred_times_off
mutate MR2 src/ai/receipt.rs 's/const LONG_RUN: usize = 12;/const LONG_RUN: usize = 13;/' \
  --test it receipt_pure::the_scrub_removes_every_number_shape
mutate MR3 src/ai/receipt.rs 's/Some\(m\) if kind == LineKind::Item && \(1\.\.=120\)/Some(m) if (1..=120)/' \
  --test it receipt_pure::a_warranty_on_a_service_line_is_not_an_item_warranty
mutate MR4 src/receipts/pdf.rs 's/pub const STREAM_CEILING: u64 = 50 \* 1024 \* 1024;/pub const STREAM_CEILING: u64 = u64::MAX;/' \
  --test it receipts_pdf::a_deflate_bomb_is_no_text

exit "$survived"
