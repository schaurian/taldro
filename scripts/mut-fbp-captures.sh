#!/usr/bin/env bash
# Batched mutations for PR F5 (find by photo: the closing PR -- #342).
#
# Each applies a defect somebody could plausibly write, runs ONLY the check that is supposed to catch
# it, prints RED (good) or GREEN (BAD) with the check's own failing line, and reverts. One `w0-build`
# call runs the lot, and the script merges with the PR so a reviewer can rerun any of them:
#
#   w0-build <ref> 'createdb -h localhost -U taldro taldro_find 2>/dev/null; bash scripts/mut-fbp-captures.sh; echo "EXIT=$?"'
#
# PW must point at a playwright-core entry (default /home/schaurian/pw/node_modules/playwright-core/index.mjs).
set -uo pipefail
cd "$(dirname "$0")/.."
export PW="${PW:-/home/schaurian/pw/node_modules/playwright-core/index.mjs}"
export DATABASE_URL="${FIND_DATABASE_URL:-postgres://taldro:taldro@localhost:5432/taldro_find}"
export MAILPIT_URL="${MAILPIT_URL:-http://127.0.0.1:8025}" MAILPIT_SMTP="${MAILPIT_SMTP:-127.0.0.1:1025}"

fails=0
verdict() { # $1 = exit status of the check, $2 = log file, $3 = pattern of the assertion line
  if [ "$1" -eq 0 ]; then
    echo "GREEN (BAD)"
    fails=$((fails + 1))
  else
    echo "RED (good): $(grep -m1 -E "$3" "$2" | cut -c1-220)"
  fi
}

(cd ui/web && npm ci --silent >/dev/null 2>&1)

# MF13 (MUST-RUN, privacy): the photograph written to sessionStorage the moment it is picked.
echo -n "MF13 the photograph reaches page storage:        "
perl -0pi -e 's/          setPhoto\(w\)\n/          setPhoto(w)\n          sessionStorage.setItem("find.photo", w.base64)\n/' ui/web/src/ai/FindByPhoto.tsx
git diff --quiet ui/web/src/ai/FindByPhoto.tsx && echo -n "(perl DID NOT APPLY) "
(cd ui/web && npm run build >/tmp/mut-f5-build.log 2>&1 && node scripts/csp-smoke.mjs) >/tmp/mut-f5-csp.log 2>&1
verdict $? /tmp/mut-f5-csp.log 'photograph reached page storage'
git checkout ui/web/src/ai/FindByPhoto.tsx

# F5-501: the contract window's 501 put back into the find route's annotation.
echo -n "F5-501 the find route documents a 501 again:     "
perl -0pi -e 's/(              \(status = 502, description = "bad_gateway with details\.reason ai_provider)/              (status = 501, description = "not_implemented", body = ErrorBody),\n$1/' api/src/ai/find.rs
git diff --quiet api/src/ai/find.rs && echo -n "(perl DID NOT APPLY) "
(cd api && cargo nextest run --test it openapi::ask_is_true_where_its_route_answers) >/tmp/mut-f5-api.log 2>&1
verdict $? /tmp/mut-f5-api.log 'still documents a 501'
git checkout api/src/ai/find.rs

# F5-OPTIN: flow 25 left in the default selection without the owner's credentials.
echo -n "F5-OPTIN flow 25 runs without the owner:         "
perl -0pi -e "s#grep -vE '/\(21\|22\|25\)-'#grep -vE '/(21|22)-'#" app/e2e/lib.sh
git diff --quiet app/e2e/lib.sh && echo -n "(perl DID NOT APPLY) "
(cd app && bash e2e/test-lib.sh) >/tmp/mut-f5-lib.log 2>&1
# test-lib.sh runs under `set -e`: the failing case prints nothing, so the proof is that the run stopped
# after the case before it and never printed `PASS the_ai_flow_is_opt_in`.
verdict $? /tmp/mut-f5-lib.log 'PASS every_runflow_reference_resolves'
if grep -q 'PASS the_ai_flow_is_opt_in' /tmp/mut-f5-lib.log; then echo "  ...but the_ai_flow_is_opt_in PASSED"; fi
git checkout app/e2e/lib.sh

git diff --quiet || {
  echo "DIRTY: a mutation did not revert"
  fails=$((fails + 1))
}
echo "mutations that failed to go red: ${fails}"
exit "${fails}"
