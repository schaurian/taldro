#!/usr/bin/env bash
# Batched mutations for PR W -- the demo in the web UI and the UI proxy (plan
# docs/superpowers/plans/2026-10-13-demo-instance.md, tasks 10-13).
#
#   w0-build feat/ui-demo 'cd ui/web && npm ci >/dev/null && cd ../.. && bash scripts/mut-ui-demo.sh; echo "EXIT=$?"'
#
# Each mutation applies its defect by exact anchor, runs ONLY the test meant to catch it, prints
# RED (good) with the first failing assertion or GREEN (BAD), and restores the file. An anchor that
# does not match exactly once fails the batch. MW1 and MW2 are the plan's must-run pair; MW3 and
# MW4 are cheap and run too.
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
trap 'rm -rf "$BAK"' EXIT
fail=0

swap() {
  cp "$1" "$BAK/$(basename "$1")"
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
restore() { cp "$BAK/$(basename "$1")" "$1"; }

run_web() {
  local log="$BAK/web.log"
  if (cd ui/web && npx vitest run "$1" -t "$2" >"$log" 2>&1); then
    echo "GREEN (BAD)"
    fail=1
  else
    echo "RED (good)"
    grep -m2 -E 'AssertionError|Error:|expected' "$log" | sed 's/^/    /'
  fi
}

run_proxy() {
  local log="$BAK/proxy.log"
  if (cd ui/server && cargo nextest run --test auth "$1" >"$log" 2>&1); then
    echo "GREEN (BAD)"
    fail=1
  else
    echo "RED (good)"
    grep -m2 -E "panicked at|assertion|the demo token" "$log" | sed 's/^/    /'
  fi
}

# MW1 (MUST-RUN) -- the demo token never reaches JavaScript. Without the route line the wildcard
# proxy forwards the start blind: the API's body, token and all, goes to the browser.
F=ui/server/src/lib.rs
echo -n "MW1 no demo route in the proxy: "
if swap "$F" '        .route("/api/v1/demo/session", post(auth::auth_exchange))
' ''; then
  run_proxy demo_session_is_sealed_into_the_cookie
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
restore "$F"

# MW2 (MUST-RUN) -- the landing warns before anything is created.
F=ui/web/src/demo/DemoLanding.tsx
echo -n "MW2 the landing loses its note: "
if swap "$F" '      <Text size="sm">{LANDING_NOTE}</Text>
' ''; then
  run_web src/demo/DemoLanding.test.tsx 'says it is deleted and asks for no personal data'
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
restore "$F"

# MW3 -- at zero the demo signs out (the logout call), not merely navigates.
F=ui/web/src/demo/DemoBanner.tsx
echo -n "MW3 no logout at zero: "
if swap "$F" "    void unwrapVoid(api.POST('/api/v1/auth/logout', {}))" "    void Promise.resolve()"; then
  run_web src/demo/DemoBanner.test.tsx 'at zero it signs out and shows the ended screen'
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
restore "$F"

# MW4 -- blocked controls are disabled: DemoLock hands its child back unchanged.
F=ui/web/src/demo/DemoLock.tsx
echo -n "MW4 DemoLock does nothing: "
if swap "$F" '  if (demo === null) return children' '  if (demo === null || true) return children'; then
  run_web src/demo/DemoLock.test.tsx 'disables and explains'
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
restore "$F"

exit $fail
