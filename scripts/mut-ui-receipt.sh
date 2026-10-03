#!/usr/bin/env bash
# Batched must-run mutations for PR P3 (receipt intake, the web half -- #377).
#
# Each one applies a defect somebody could plausibly write, by exact anchor, runs ONLY the test
# that is supposed to catch it, prints RED (good) or GREEN (BAD) with the failing assertion, and
# reverts. An anchor that no longer matches fails the batch rather than passing it.
#
#   w0-build feat/ui-receipts 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-ui-receipt.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

fails=0

# mutate <file> <perl substitution> <anchor that must be present>
mutate() {
  if ! grep -qF -- "$3" "$1"; then
    echo "ANCHOR MISSING in $1: $3"
    fails=$((fails + 1))
    return 1
  fi
  perl -0pi -e "$2" "$1"
}

run_web() {
  local log
  log=$(cd ui/web && npm run test -- "$1" -t "$2" 2>&1)
  if [ $? -eq 0 ]; then
    echo "GREEN (BAD)"
    fails=$((fails + 1))
  else
    echo "RED (good)"
    echo "$log" | grep -m1 -E 'AssertionError|Expected|expected' | sed 's/^/    /'
  fi
}

STATE=ui/web/src/routes/receipts/receiptState.ts
PAGE=ui/web/src/routes/receipts/ReceiptPage.tsx

echo -n "MW1 keep off still uploads the receipt:                "
if mutate "$STATE" 's/if \(r\.keep && r\.receiptId === null && rows\.length > 0\)/if (true)/' \
  'if (r.keep && r.receiptId === null && rows.length > 0)'; then
  run_web src/routes/receipts/receiptState.test.ts 'keep off uploads nothing'
fi
git checkout -- "$STATE"

echo -n "MW2 a retry writes saved rows again:                   "
if mutate "$STATE" "s/row\.ticked && row\.saved !== 'yes' \? \[i\] : \[\]/row.ticked ? [i] : []/" \
  "row.ticked && row.saved !== 'yes' ? [i] : []"; then
  run_web src/routes/receipts/receiptState.test.ts 'retry skips written rows'
fi
git checkout -- "$STATE"

# Not must-run in the plan (MW3); run because the item limit is the plan's money boundary.
echo -n "MW3 the item limit does not stop the save:             "
if mutate "$PAGE" 's/if \(!result\.ok && result\.stop\) break/if (!result.ok \&\& result.stop) continue/' \
  'if (!result.ok && result.stop) break'; then
  run_web src/routes/receipts/ReceiptPage.test.tsx 'the item limit stops the save'
fi
git checkout -- "$PAGE"

if [ "$fails" -ne 0 ]; then
  echo "$fails mutation(s) survived or lost their anchor"
  exit 1
fi
echo "every mutation was caught"
