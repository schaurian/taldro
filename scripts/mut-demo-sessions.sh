#!/usr/bin/env bash
# Batched must-run mutations for PR S -- demo sessions, expiry and the nightly reset
# (plan docs/superpowers/plans/2026-10-13-demo-instance.md, Tasks 7-9: MS1-MS5), plus MC2 again
# (its guard moved from the C stub into session.rs) and the ledger forgetting of a deleted guest.
#
#   w0-build feat/demo-sessions 'bash scripts/mut-demo-sessions.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
# The anchors are Rust source ($1 is SQL, not shell) and $target is "--test it", two words on purpose.
# shellcheck disable=SC2016,SC2086
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

SESSION=api/src/demo/session.rs
SWEEP=api/src/demo/sweep.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/session.rs" "$SESSION"; cp "$BAK/sweep.rs" "$SWEEP"; }
trap 'restore; rm -rf -- "${BAK:?}"' EXIT
cp "$SESSION" "$BAK/session.rs"
cp "$SWEEP" "$BAK/sweep.rs"
fail=0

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

# run <cargo target args> <filter>. Compiles first, so a mutation that does not build is reported
# as such and not as RED.
run() {
  local target=$1 filter=$2
  if ! (cd api && cargo nextest run --no-run $target >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run $target -E "test(=$filter)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <target> <test>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# MS1 -- the per-network limit keys on the /64.
mutate "MS1 key on the full address" "$SESSION" \
'Sha256::digest(ip.network_key().as_bytes())' \
'Sha256::digest(ip.0.as_bytes())' \
  "--test it" demo_session::the_sixth_start_from_one_64_is_refused

# MS2 -- the daily cap holds.
mutate "MS2 no daily cap" "$SESSION" \
'    if day.n >= i64::from(limits.starts_per_day) {' \
'    if false && day.n >= i64::from(limits.starts_per_day) {' \
  "--test it" demo_session::the_day_cap_says_demo_full

# MS3 -- a guest session ends at 30 minutes.
mutate "MS3 a 30-day token" "$SESSION" \
'issue_token_until(&mut tx, user_id, "demo", expires_at)' \
'crate::auth::handlers::issue_token(&mut tx, user_id, "demo")' \
  "--test it" demo_session::the_token_dies_with_the_guest

# MS4 -- expiry deletes everything the guest owned.
mutate "MS4 the guest's inventory is not deleted" "$SWEEP" \
'    sqlx::query!(
        "delete from inventories i
          where i.id in (select inventory_id from memberships where user_id = $1)
            and not exists (select 1 from memberships o where o.inventory_id = i.id and o.user_id <> $1)
            and not exists (select 1 from demo_templates t where t.inventory_id = i.id)",
        user_id
    )
    .execute(&mut *tx)
    .await?;' \
'' \
  "--test it" demo_sweep::expiry_deletes_every_row_the_guest_owned

# MS5 -- a deleted guest's AI still fills the day.
mutate "MS5 the guest's AI usage is deleted" "$SWEEP" \
'    crate::ai::retention::forget_account(&mut tx, user_id).await?;' \
'    sqlx::query("delete from ai_usage where user_id = $1").bind(user_id).execute(&mut *tx).await?;
    crate::ai::retention::forget_account(&mut tx, user_id).await?;' \
  "--test it" demo_sweep::a_deleted_guest_still_counts_toward_the_ai_day

# Privacy -- no account id stays on the ledger after a guest is deleted.
mutate "MS5b forget_account is not called" "$SWEEP" \
'    crate::ai::retention::forget_account(&mut tx, user_id).await?;' \
'' \
  "--test it" demo_sweep::a_deleted_guest_still_counts_toward_the_ai_day

# MC2 -- prod has no demo route (the guard now lives in session.rs).
mutate "MC2 the route exists off demo" "$SESSION" \
'    let Some(limits) = state.config.demo else {
        return Err(AppError::NotFound("route"));
    };' \
'    let limits = state.config.demo.unwrap_or(crate::config::DemoConfig { starts_per_hour: 5, starts_per_day: 200, live_guests: 25 });' \
  "--test it" demo_contract::the_route_is_404_off_demo

exit $fail
