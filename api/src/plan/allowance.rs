//! The AI allowance: what one bucket of a plan holds in a period, computed from the ledger.
//!
//! Nothing is stored as a balance. A stored balance is a number that can be wrong and cannot be
//! recomputed; this is recomputed from `ai_usage` on every read, so two people reading the ledger
//! get the same number, and a correction to the ledger corrects the balance. Pure: no clock, no
//! database -- the caller hands in the periods and the spending.
//!
//! The rules (plans design, *Allowances*; docs/superpowers/plans/2026-09-21-plans-api.md,
//! decided questions 25-27):
//! - A grant is valid in its own period and the [`VALID_PERIODS`]` - 1` after it.
//! - Spending consumes the OLDEST still-valid grant first, which is what makes an unused
//!   allowance expire rather than sit.
//! - A pooled plan (Teams) has one bucket; a plan counted per person (Home) has one bucket per
//!   seat-holder, and a person's grant exists only in a period they hold a seat.
//! - A term paid by the year is one period, granting twelve months on day one (`period::grant`).
//!   Its per-person seats are still counted by the month ([`seat_window`]), and the whole key's
//!   spending in that year is capped at every seat's year (`period::yearly_cap`), so a seat that
//!   frees monthly cannot hand each new person a fresh year.
//! - Periods chain across renewals: a later key of the same customer cuts the earlier key's
//!   periods at its own `nbf`, and unused grants roll across the join.

use time::OffsetDateTime;
use uuid::Uuid;

use crate::plan::key::Claims;
use crate::plan::period;

/// A grant is valid in its own period and the three after it: "monthly allowances roll over for
/// three months".
pub const VALID_PERIODS: usize = 4;

/// One bucket at its last period: that period's grant, what earlier still-valid grants carried
/// into it (before its spending), and what is left after its spending.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Walk {
    pub granted: u64,
    pub rolled_over: u64,
    pub remaining: u64,
}

fn total(xs: &[u64]) -> u64 {
    xs.iter().fold(0u64, |sum, x| sum.saturating_add(*x))
}

/// The walk: for each period in order, add its grant, expire what fell out of the window, and
/// take the period's spending from the oldest grant still valid. `grants[j]` and `spent[j]` are
/// period `j`'s; the answer is for the last period. Twelve periods is twelve short loops.
pub fn walk(grants: &[u64], spent: &[u64]) -> Walk {
    let Some(last) = grants.len().checked_sub(1) else {
        return Walk {
            granted: 0,
            rolled_over: 0,
            remaining: 0,
        };
    };
    let mut left: Vec<u64> = Vec::with_capacity(grants.len());
    let mut rolled_over = 0;
    for (j, &grant) in grants.iter().enumerate() {
        left.push(grant);
        let oldest = j.saturating_sub(VALID_PERIODS - 1);
        for expired in left.iter_mut().take(oldest) {
            *expired = 0;
        }
        if j == last {
            rolled_over = total(&left[oldest..j]);
        }
        let mut owed = spent.get(j).copied().unwrap_or(0);
        for bucket in left[oldest..=j].iter_mut() {
            let take = owed.min(*bucket);
            *bucket -= take;
            owed -= take;
            if owed == 0 {
                break;
            }
        }
    }
    let oldest = last.saturating_sub(VALID_PERIODS - 1);
    Walk {
        granted: grants[last],
        rolled_over,
        remaining: total(&left[oldest..=last]),
    }
}

/// One billing period of a customer's chain of keys.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Slot {
    pub start: OffsetDateTime,
    /// Exclusive. The next slot's `start`, or the key's `exp`, or the next key's `nbf` when a
    /// renewal cut this key short.
    pub end: OffsetDateTime,
    /// What this period grants one bucket (`period::grant`); `None` when unbounded.
    pub grant: Option<u64>,
    /// The key this period belongs to.
    pub key_id: String,
    /// Per-person seats counted by the month inside this (yearly) period: `period::seats_by_month`.
    pub by_month: bool,
    /// What ALL spenders together may spend in this period: `period::yearly_cap`.
    pub cap: Option<u64>,
}

/// The periods of a customer's keys, in order. A later key cuts the earlier one at its own
/// `nbf`: an early renewal replaces the rest of the old term rather than overlapping it, and a
/// renewal that starts where the old term ends simply continues it -- which is what carries the
/// rollover across the join (decided question 26). Keys with the same `nbf` are ordered by `jti`
/// and the later one wins, which makes the answer deterministic rather than meaningful: the
/// issuing tool never mints two keys of one customer starting the same day.
pub fn timeline(chain: &[Claims]) -> Vec<Slot> {
    let mut keys: Vec<&Claims> = chain.iter().collect();
    keys.sort_by(|a, b| (a.nbf, &a.jti).cmp(&(b.nbf, &b.jti)));
    let mut slots = Vec::new();
    for (i, claims) in keys.iter().enumerate() {
        let cut = keys.get(i + 1).map(|next| next.nbf);
        let (by_month, cap) = (period::seats_by_month(claims), period::yearly_cap(claims));
        for span in period::periods(claims) {
            if cut.is_some_and(|c| span.start >= c) {
                break;
            }
            slots.push(Slot {
                start: span.start,
                end: cut.map_or(span.end, |c| span.end.min(c)),
                grant: span.grant,
                key_id: claims.jti.clone(),
                by_month,
                cap,
            });
        }
    }
    slots
}

/// The slot `at` falls in: the last one that has started. Past the last slot's end -- the grace,
/// or the gap before a renewal arrives -- is still that slot: "in grace nothing changes".
pub fn slot_of(slots: &[Slot], at: OffsetDateTime) -> Option<usize> {
    slots.iter().rposition(|s| s.start <= at)
}

/// The window a per-person seat taken at `at` is held for, `[start, end)`: the slot itself, or --
/// in a slot whose seats are counted [`Slot::by_month`] -- the month of it `at` falls in, counted
/// from the slot's start (which is the key's `nbf`, so the months are the key's own). Past the
/// slot's end, the grace, it is the slot's last month: "in grace nothing changes".
///
/// A reservation writes the window's start as the row's `plan_period_start`, and a row maps back
/// to its slot with [`slot_of`] as before, so the allowance still sees one yearly period.
pub fn seat_window(slot: &Slot, at: OffsetDateTime) -> (OffsetDateTime, OffsetDateTime) {
    if !slot.by_month {
        return (slot.start, slot.end);
    }
    let mut start = slot.start;
    let mut end = slot.end;
    // A year is twelve months; a cut short or odd slot has fewer. The bound is only a bound.
    for i in 1..=24u32 {
        let next = period::add_months(slot.start, i);
        if next >= slot.end {
            break;
        }
        if next > at {
            end = next;
            break;
        }
        start = next;
    }
    (start, end)
}

/// Actions one spender spent in one slot.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Spend {
    /// `ai_usage.spender`: the account as the row named it at reservation. It has no foreign key
    /// (migration 0015), so it outlives the account -- which is what makes a per-person bucket
    /// and a Home seat survive a deletion (#349). `None` is a row written before that migration
    /// whose account was already gone: nothing can attribute it now, so it counts in no
    /// per-person bucket and holds no seat.
    pub spender: Option<Uuid>,
    pub slot: usize,
    /// `ai_usage.plan_period_start` as the row recorded it: the start of the seat window it was
    /// spent in ([`seat_window`]), which on a slot not counted by the month is the slot's start.
    pub window: OffsetDateTime,
    pub actions: u64,
}

/// The grants and the spending of ONE bucket over slots `0..=k`.
///
/// Pooled: every spend counts, and every slot grants. Per person: only `user`'s spends count, and
/// a slot grants only when `user` held a seat in it -- spent at least one action -- or it is `k`,
/// the slot they are acting in. A slot whose key had no bound grants nothing here and its spending
/// is forgotten: it was never counted against anything bounded.
pub fn bucket(
    slots: &[Slot],
    k: usize,
    spends: &[Spend],
    pooled: bool,
    user: Uuid,
) -> (Vec<u64>, Vec<u64>) {
    if slots.is_empty() {
        return (Vec::new(), Vec::new());
    }
    let k = k.min(slots.len() - 1);
    let mut grants = vec![0u64; k + 1];
    let mut spent = vec![0u64; k + 1];
    for s in spends {
        if s.slot <= k && (pooled || s.spender == Some(user)) {
            spent[s.slot] = spent[s.slot].saturating_add(s.actions);
        }
    }
    for (j, slot) in slots.iter().enumerate().take(k + 1) {
        match slot.grant {
            None => spent[j] = 0,
            Some(g) => {
                grants[j] = if pooled || spent[j] > 0 || j == k {
                    g
                } else {
                    0
                }
            }
        }
    }
    (grants, spent)
}

/// The people holding a per-person seat at `at`, in slot `k`: every spender in the seat window
/// `at` falls in ([`seat_window`]), once each.
///
/// A spender whose account has since been deleted still holds the seat it spent in, exactly as a
/// member who was merely removed does -- the seat is sold by the period, to whoever sat in it
/// (#349). The uuid is then a name with no row behind it, which is all a seat count needs. It
/// holds it to the end of that window -- a month, on every key -- and no longer.
pub fn seat_holders(slots: &[Slot], k: usize, spends: &[Spend], at: OffsetDateTime) -> Vec<Uuid> {
    let Some(slot) = slots.get(k) else {
        return Vec::new();
    };
    let now = seat_window(slot, at).0;
    let mut holders: Vec<Uuid> = spends
        .iter()
        .filter(|s| s.slot == k && s.actions > 0 && seat_window(slot, s.window).0 == now)
        .filter_map(|s| s.spender)
        .collect();
    holders.sort();
    holders.dedup();
    holders
}

/// A bucket's balance in slot `k`, as `GET /me/ai` shows it and `ledger::reserve` checks it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Balance {
    pub granted: u64,
    pub rolled_over: u64,
    pub remaining: u64,
    pub period_start: OffsetDateTime,
    pub period_end: OffsetDateTime,
    /// The next slot's start; `None` in the last slot, when nothing later grants.
    pub resets_at: Option<OffsetDateTime>,
}

pub fn balance(
    slots: &[Slot],
    k: usize,
    spends: &[Spend],
    pooled: bool,
    user: Uuid,
) -> Option<Balance> {
    let slot = slots.get(k)?;
    let (grants, spent) = bucket(slots, k, spends, pooled, user);
    let w = walk(&grants, &spent);
    // The key's year, whoever spent it: a person's own year never reaches past what the key has
    // left, so the people who pass through one seat share that seat's year between them.
    let remaining = match slot.cap {
        None => w.remaining,
        Some(cap) => {
            let used = spends
                .iter()
                .filter(|s| s.slot == k)
                .fold(0u64, |sum, s| sum.saturating_add(s.actions));
            w.remaining.min(cap.saturating_sub(used))
        }
    };
    Some(Balance {
        granted: w.granted,
        rolled_over: w.rolled_over,
        remaining,
        period_start: slot.start,
        period_end: slot.end,
        resets_at: slots.get(k + 1).map(|next| next.start),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::plan::key::{Ai, Period, Plan};
    use time::macros::datetime;

    /// A hand-computed ledger: grants of 100, spending 30, 0, 250, 0, 50.
    /// Period 2 spends 250 against 70 (left of period 0) + 100 + 100, oldest first, leaving 20 of
    /// period 2's grant. In period 4, period 0 has expired (nothing was left of it), 20 + 100 of
    /// periods 2 and 3 roll over, and 50 is spent from them: 170 left.
    /// Mutation: consume the newest valid grant first -> `remaining` reads 150 (period 0's 20
    /// expire unused).
    #[test]
    fn a_hand_computed_ledger_walks_to_the_numbers_by_hand() {
        let grants = [100, 100, 100, 100, 100];
        let spent = [30, 0, 250, 0, 50];
        assert_eq!(
            walk(&grants, &spent),
            Walk {
                granted: 100,
                rolled_over: 120,
                remaining: 170
            }
        );
        assert_eq!(
            walk(&grants[..3], &spent[..3]),
            Walk {
                granted: 100,
                rolled_over: 170,
                remaining: 20
            }
        );
    }

    /// Valid in its own period and the three after it -- January's actions are usable in
    /// February, March and April, and gone in May.
    /// MUST-RUN mutation: set `VALID_PERIODS` to `usize::MAX` (a grant valid for ever) -> the
    /// second assertion reads 100: `oldest` becomes 0 at every step, so period 0's grant is still
    /// inside the final sum, and nothing else ever zeroes it.
    #[test]
    fn a_grant_expires_exactly_four_periods_on() {
        assert_eq!(walk(&[100, 0, 0, 0], &[0, 0, 0, 0]).remaining, 100);
        assert_eq!(
            walk(&[100, 0, 0, 0, 0], &[0, 0, 0, 0, 0]).remaining,
            0,
            "a grant is valid in its own period and the three after it, not in the fifth"
        );
    }

    /// Oldest first is observable: spending 150 in period 3 of four grants of 100 leaves period
    /// 1's grant half used, so in period 4 -- when period 0 expires -- 350 are left. Newest first
    /// would have left period 0's grant whole, to expire unused: 250.
    /// MUST-RUN mutation: iterate the valid grants newest first (`.rev()` on the consuming
    /// loop) -> `remaining` reads 250 and `rolled_over` 150. Nothing else orders the
    /// consumption: the loop is the only place spending meets a grant.
    #[test]
    fn spending_consumes_the_oldest_valid_grant_first() {
        let w = walk(&[100, 100, 100, 100, 100], &[0, 0, 0, 150, 0]);
        assert_eq!(w.rolled_over, 250);
        assert_eq!(w.remaining, 350);
    }

    /// More spending than was granted is a ledger that went over (a race the lock was not held
    /// for, a key reissued smaller) and is nobody's debt: the balance stops at zero and never
    /// wraps.
    /// Mutation: `*bucket - owed` without the `min` -> this panics on subtraction overflow.
    #[test]
    fn spending_more_than_was_granted_leaves_zero_and_never_wraps() {
        assert_eq!(walk(&[10], &[25]).remaining, 0);
        assert_eq!(
            walk(&[u64::MAX, u64::MAX, u64::MAX, u64::MAX], &[0, 0, 0, 0]).remaining,
            u64::MAX,
            "a key with absurd numbers saturates rather than overflowing the sum"
        );
        assert_eq!(
            walk(&[], &[]),
            Walk {
                granted: 0,
                rolled_over: 0,
                remaining: 0
            }
        );
    }

    fn key(jti: &str, nbf: OffsetDateTime, exp: OffsetDateTime, pooled: bool) -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: jti.to_owned(),
            sub: "cus_test".to_owned(),
            name: "Test".to_owned(),
            plan: if pooled { Plan::Teams } else { Plan::Home },
            seats: 2,
            items: 20_000,
            ai: Some(Ai {
                per_seat: 100,
                pooled,
                gateway: true,
            }),
            period: Period::Month,
            nbf,
            exp,
            grace_days: 14,
            prev: None,
        }
    }

    fn slot(start: OffsetDateTime, end: OffsetDateTime, grant: Option<u64>) -> Slot {
        Slot {
            start,
            end,
            grant,
            key_id: "k".to_owned(),
            by_month: false,
            cap: None,
        }
    }

    /// A spend in a slot not counted by the month, where the window is the slot whatever it says.
    fn spend(user: Uuid, slot: usize, actions: u64) -> Spend {
        Spend {
            spender: Some(user),
            slot,
            window: OffsetDateTime::UNIX_EPOCH,
            actions,
        }
    }

    /// A renewal continues the timeline: key B starts where key A ended, so B's first period is
    /// period 3 of the chain and A's last three grants are still valid in it.
    /// Mutation: take only the newest key's periods -> the length assertion reads 3.
    #[test]
    fn a_renewal_continues_the_timeline() {
        let a = key(
            "a",
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-04-14 0:00 UTC),
            true,
        );
        let b = key(
            "b",
            datetime!(2026-04-14 0:00 UTC),
            datetime!(2026-07-14 0:00 UTC),
            true,
        );
        let slots = timeline(&[b.clone(), a.clone()]);
        assert_eq!(slots.len(), 6, "{slots:?}");
        assert_eq!(slots[0].start, datetime!(2026-01-14 0:00 UTC));
        assert_eq!(slots[3].start, datetime!(2026-04-14 0:00 UTC));
        assert_eq!(slots[3].key_id, "b");
        assert_eq!(slots[0].grant, Some(200), "two seats of 100, pooled");
    }

    /// An early renewal cuts the old term at the new key's `nbf`: the old period straddling it
    /// ends there, and the old periods after it are gone.
    /// Mutation: keep `span.end` instead of `min(cut)` -> the second slot ends on 14 March.
    #[test]
    fn an_early_renewal_cuts_the_old_term_at_its_start() {
        let a = key(
            "a",
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-04-14 0:00 UTC),
            true,
        );
        let b = key(
            "b",
            datetime!(2026-03-01 0:00 UTC),
            datetime!(2026-06-01 0:00 UTC),
            true,
        );
        let slots = timeline(&[a, b]);
        assert_eq!(slots[1].end, datetime!(2026-03-01 0:00 UTC));
        assert_eq!(slots[2].start, datetime!(2026-03-01 0:00 UTC));
        assert_eq!(slots[2].key_id, "b");
        assert_eq!(slots.len(), 5, "two of A, three of B: {slots:?}");
    }

    /// A yearly term is one slot granting the whole year on day one.
    /// Mutation: build yearly slots month by month -> the length reads 12.
    #[test]
    fn a_yearly_key_is_one_slot_with_the_whole_year() {
        let mut y = key(
            "y",
            datetime!(2026-10-01 0:00 UTC),
            datetime!(2027-10-01 0:00 UTC),
            true,
        );
        y.period = Period::Year;
        let slots = timeline(&[y]);
        assert_eq!(slots.len(), 1);
        assert_eq!(slots[0].grant, Some(2 * 100 * 12));
    }

    /// Which slot an instant is in: the last one that started. In the grace -- past the last
    /// slot's end -- the last slot goes on (decided question 27); before the first, none.
    /// MUST-RUN mutation: find the slot whose `[start, end)` contains the instant -> the grace
    /// assertion reads `None`, and every reservation in a grace fortnight would fail. Nothing
    /// else maps an instant to a slot.
    #[test]
    fn the_grace_continues_the_last_slot() {
        let a = key(
            "a",
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-04-14 0:00 UTC),
            true,
        );
        let slots = timeline(&[a]);
        assert_eq!(slot_of(&slots, datetime!(2026-01-13 23:59 UTC)), None);
        assert_eq!(slot_of(&slots, datetime!(2026-01-14 0:00 UTC)), Some(0));
        assert_eq!(slot_of(&slots, datetime!(2026-02-20 0:00 UTC)), Some(1));
        assert_eq!(
            slot_of(&slots, datetime!(2026-04-20 0:00 UTC)),
            Some(2),
            "in grace, the last period goes on"
        );
    }

    /// Pooled and per person, from the same ledger: Alice spent 30 and Bob 50 in the first
    /// period. The pool of 200 has 120 left for anyone; per person Alice has 70 and Bob 50.
    /// MUST-RUN mutation: count every spend in every bucket (drop `pooled ||` and the user
    /// comparison from the spend filter in `bucket`) -> Alice's remaining reads 20, not 70. The
    /// filter is the only thing that separates one person's spending from another's.
    #[test]
    fn pooled_and_per_person_read_the_same_ledger_differently() {
        let (alice, bob) = (Uuid::now_v7(), Uuid::now_v7());
        let t0 = datetime!(2026-01-14 0:00 UTC);
        let t1 = datetime!(2026-02-14 0:00 UTC);
        let ledger = [spend(alice, 0, 30), spend(bob, 0, 50)];
        let pool = [slot(t0, t1, Some(200))];
        assert_eq!(
            balance(&pool, 0, &ledger, true, alice).unwrap().remaining,
            120
        );
        let per_person = [slot(t0, t1, Some(100))];
        assert_eq!(
            balance(&per_person, 0, &ledger, false, alice)
                .unwrap()
                .remaining,
            70
        );
        assert_eq!(
            balance(&per_person, 0, &ledger, false, bob)
                .unwrap()
                .remaining,
            50
        );
    }

    /// A seat-holder earns a period's grant only in periods they hold a seat, and the period they
    /// are acting in (decided question 25): Alice spent 5 in period 0, nothing in period 1, and
    /// acts in period 2 -- she has 95 + 100, not 95 + 100 + 100. Bob, who first acts in period 2,
    /// is owed nothing for periods 0 and 1.
    /// MUST-RUN mutation: grant every period (`Some(g) => grants[j] = g`) -> Alice reads 295 and
    /// Bob 300: two people alternating months on a one-seat plan would get two allowances.
    /// The grant line is the only place a per-person grant is decided.
    #[test]
    fn a_seat_holder_earns_only_the_periods_they_hold_a_seat() {
        let (alice, bob) = (Uuid::now_v7(), Uuid::now_v7());
        let slots = [
            slot(
                datetime!(2026-01-14 0:00 UTC),
                datetime!(2026-02-14 0:00 UTC),
                Some(100),
            ),
            slot(
                datetime!(2026-02-14 0:00 UTC),
                datetime!(2026-03-14 0:00 UTC),
                Some(100),
            ),
            slot(
                datetime!(2026-03-14 0:00 UTC),
                datetime!(2026-04-14 0:00 UTC),
                Some(100),
            ),
        ];
        let ledger = [spend(alice, 0, 5)];
        let a = balance(&slots, 2, &ledger, false, alice).unwrap();
        assert_eq!((a.granted, a.rolled_over, a.remaining), (100, 95, 195));
        let b = balance(&slots, 2, &ledger, false, bob).unwrap();
        assert_eq!((b.granted, b.rolled_over, b.remaining), (100, 0, 100));
    }

    /// Spending in a slot whose key had no bound (an Enterprise pool) was never counted against
    /// anything, so it must not eat what an earlier bounded key left: 100 granted in period 0, 50
    /// spent under the unbounded key in period 1, and period 2 still has 100 + 100.
    /// Mutation: keep `spent[j]` for an unbounded slot (`None => {}`) -> `remaining` reads 150.
    #[test]
    fn spending_under_an_unbounded_key_consumes_nothing_bounded() {
        let u = Uuid::now_v7();
        let slots = [
            slot(
                datetime!(2026-01-14 0:00 UTC),
                datetime!(2026-02-14 0:00 UTC),
                Some(100),
            ),
            slot(
                datetime!(2026-02-14 0:00 UTC),
                datetime!(2026-03-14 0:00 UTC),
                None,
            ),
            slot(
                datetime!(2026-03-14 0:00 UTC),
                datetime!(2026-04-14 0:00 UTC),
                Some(100),
            ),
        ];
        let ledger = [spend(u, 1, 50)];
        assert_eq!(balance(&slots, 2, &ledger, true, u).unwrap().remaining, 200);
    }

    /// The seats in use are the distinct spenders of this period. A spender whose ACCOUNT is gone
    /// is one of them: the seat was sold by the period, to whoever sat in it, and deleting the
    /// account does not hand it back (#349) -- this is where the test used to say the opposite,
    /// that an anonymised row was nobody, which is the hole issue #349 names. Only a row from
    /// before migration 0015, which has no spender at all, is nobody.
    /// MUST-RUN mutation: `filter_map(|s| s.user_id)` -- read the foreign key again -- no longer
    /// compiles; through the ledger it is `bucket`/`seat_holders` reading `user_id`, which the
    /// integration twin `a_home_seat_and_its_allowance_outlive_the_account_that_spent_them`
    /// catches. Mutation: count rows instead of people -> `len()` reads 4.
    #[test]
    fn seat_holders_are_the_distinct_spenders_of_the_period() {
        let (a, b, gone) = (Uuid::now_v7(), Uuid::now_v7(), Uuid::now_v7());
        let ledger = [
            spend(a, 1, 2),
            spend(a, 1, 1),
            spend(b, 1, 4),
            spend(b, 0, 9),
            // The account is deleted: `ai_usage.user_id` is null now, `spender` is not.
            spend(gone, 1, 3),
            // Written before 0015 by an account that was already gone: attributable to nobody.
            Spend {
                spender: None,
                slot: 1,
                window: OffsetDateTime::UNIX_EPOCH,
                actions: 7,
            },
        ];
        let mut want = vec![a, b, gone];
        want.sort();
        let t = datetime!(2026-01-14 0:00 UTC);
        let slots = [slot(t, t, Some(1)), slot(t, t, Some(1))];
        assert_eq!(seat_holders(&slots, 1, &ledger, t), want);
        assert_eq!(seat_holders(&slots, 0, &ledger, t), vec![b]);
    }

    /// And the bucket counts what that spender spent: a Home plan whose one seat was used by an
    /// account that has since been deleted has that period's actions spent and that seat taken,
    /// so the next account to redeem the key finds neither waiting.
    /// MUST-RUN mutation: `bucket` filtering on a `user_id` that the deletion nulled (the state
    /// before this fix, modelled here by the unattributable row) -> `gone`'s remaining reads 100
    /// instead of 60 and `seat_holders` is empty. Batched as mutation (a) through
    /// `plan_deleted_account.rs`.
    #[test]
    fn a_spender_whose_account_is_gone_keeps_its_bucket_and_its_seat() {
        let gone = Uuid::now_v7();
        let slots = [slot(
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-02-14 0:00 UTC),
            Some(100),
        )];
        let ledger = [
            spend(gone, 0, 40),
            Spend {
                spender: None,
                slot: 0,
                window: OffsetDateTime::UNIX_EPOCH,
                actions: 9,
            },
        ];
        assert_eq!(
            balance(&slots, 0, &ledger, false, gone).unwrap().remaining,
            60,
            "the account is gone; what it spent is still spent"
        );
        assert_eq!(seat_holders(&slots, 0, &ledger, slots[0].start), vec![gone]);
        let fresh = Uuid::now_v7();
        assert_eq!(
            balance(&slots, 0, &ledger, false, fresh).unwrap().remaining,
            100,
            "and a different person still has their own bucket"
        );
    }

    fn yearly_home(seats: u32) -> Vec<Slot> {
        let mut y = key(
            "y",
            datetime!(2026-01-31 0:00 UTC),
            datetime!(2027-01-31 0:00 UTC),
            false,
        );
        y.period = Period::Year;
        y.seats = seats;
        timeline(&[y])
    }

    fn spent_in(user: Uuid, window: OffsetDateTime, actions: u64) -> Spend {
        Spend {
            spender: Some(user),
            slot: 0,
            window,
            actions,
        }
    }

    /// A yearly Home key is still one slot with the year's grant on it, but its seat windows are
    /// the key's months: the 31st clamps like a monthly key's periods, the window ends where the
    /// next month starts, and the grace is the last month.
    /// MUST-RUN mutation (M1, through its integration twin): `seat_window` returning the slot for
    /// every slot -> February reads the whole year.
    #[test]
    fn a_yearly_home_seat_window_is_the_month_of_the_key() {
        let slots = yearly_home(1);
        assert_eq!(slots.len(), 1);
        assert_eq!(slots[0].grant, Some(1200), "the year on day one");
        assert!(slots[0].by_month);
        assert_eq!(slots[0].cap, Some(1200));
        let s = &slots[0];
        assert_eq!(
            seat_window(s, datetime!(2026-01-31 0:00 UTC)),
            (
                datetime!(2026-01-31 0:00 UTC),
                datetime!(2026-02-28 0:00 UTC)
            )
        );
        assert_eq!(
            seat_window(s, datetime!(2026-03-15 12:00 UTC)),
            (
                datetime!(2026-02-28 0:00 UTC),
                datetime!(2026-03-31 0:00 UTC)
            )
        );
        assert_eq!(
            seat_window(s, datetime!(2027-02-05 0:00 UTC)),
            (
                datetime!(2026-12-31 0:00 UTC),
                datetime!(2027-01-31 0:00 UTC)
            ),
            "in grace, the last month goes on"
        );
    }

    /// The seat is the month's: A spent in January and holds January's seat; in February nobody
    /// holds it, and B who spends in February holds February's.
    #[test]
    fn a_yearly_home_seat_frees_when_its_month_ends() {
        let slots = yearly_home(1);
        let (a, b) = (Uuid::now_v7(), Uuid::now_v7());
        let jan = datetime!(2026-01-31 0:00 UTC);
        let feb = datetime!(2026-02-28 0:00 UTC);
        let ledger = [spent_in(a, jan, 3)];
        assert_eq!(seat_holders(&slots, 0, &ledger, jan), vec![a]);
        assert_eq!(seat_holders(&slots, 0, &ledger, feb), Vec::<Uuid>::new());
        let ledger = [spent_in(a, jan, 3), spent_in(b, feb, 1)];
        assert_eq!(seat_holders(&slots, 0, &ledger, feb), vec![b]);
    }

    /// **Churn cannot mint years.** One seat, 1200 for the year: A spends 300 and leaves, B takes
    /// the seat the next month and has 900 -- the key's rest of the year, not a fresh 1200 -- and
    /// C, a month later, has what B left. A person alone on the key has the whole year at once.
    /// MUST-RUN mutation (M5): drop the cap (`remaining = w.remaining`) -> B reads 1200.
    #[test]
    fn people_through_one_yearly_seat_share_its_year() {
        let slots = yearly_home(1);
        let (a, b, c) = (Uuid::now_v7(), Uuid::now_v7(), Uuid::now_v7());
        let jan = datetime!(2026-01-31 0:00 UTC);
        let feb = datetime!(2026-02-28 0:00 UTC);
        assert_eq!(balance(&slots, 0, &[], false, a).unwrap().remaining, 1200);
        let ledger = [spent_in(a, jan, 300)];
        let bb = balance(&slots, 0, &ledger, false, b).unwrap();
        assert_eq!((bb.granted, bb.remaining), (1200, 900));
        let ledger = [spent_in(a, jan, 300), spent_in(b, feb, 900)];
        assert_eq!(balance(&slots, 0, &ledger, false, c).unwrap().remaining, 0);
        assert_eq!(balance(&slots, 0, &ledger, false, a).unwrap().remaining, 0);

        let two = yearly_home(2);
        let ledger = [spent_in(a, jan, 1200)];
        assert_eq!(
            balance(&two, 0, &ledger, false, b).unwrap().remaining,
            1200,
            "two seats, two years: A's spent year leaves the other seat's whole"
        );
    }

    /// `resets_at` is the next slot's start, and `null` in the last one -- no later period of
    /// this term grants anything.
    /// Mutation: `resets_at: Some(slot.end)` -> the last assertion reads `Some(..)`.
    #[test]
    fn resets_at_is_the_next_grant_and_none_after_the_last() {
        let u = Uuid::now_v7();
        let a = key(
            "a",
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-03-14 0:00 UTC),
            true,
        );
        let slots = timeline(&[a]);
        assert_eq!(
            balance(&slots, 0, &[], true, u).unwrap().resets_at,
            Some(datetime!(2026-02-14 0:00 UTC))
        );
        assert_eq!(balance(&slots, 1, &[], true, u).unwrap().resets_at, None);
    }

    /// An early renewal that starts exactly where one of the old key's periods starts cuts there
    /// and leaves no empty period behind: an empty slot would still be one of a grant's four
    /// periods, and the customer would lose a month of rollover at the join.
    /// Mutation: `span.start > c` instead of `>=` in `timeline` -> the old key keeps an empty
    /// `[14 April, 14 April)` slot and the length reads 7.
    #[test]
    fn an_early_renewal_on_a_period_boundary_leaves_no_empty_period() {
        let a = key(
            "a",
            datetime!(2026-01-14 0:00 UTC),
            datetime!(2026-07-14 0:00 UTC),
            true,
        );
        let b = key(
            "b",
            datetime!(2026-04-14 0:00 UTC),
            datetime!(2026-07-14 0:00 UTC),
            true,
        );
        let slots = timeline(&[a, b]);
        assert!(slots.iter().all(|s| s.start < s.end), "{slots:?}");
        assert_eq!(slots.len(), 6, "three of A, three of B: {slots:?}");
        assert_eq!(slots[3].key_id, "b");
    }

    /// A pool grants every period whether or not anyone spent in it: a team that used no AI for
    /// two months finds those two months' grants waiting in the third.
    /// Mutation: drop `pooled ||` from the grant condition in `bucket` -> the tuple reads
    /// `(200, 0, 200)`.
    #[test]
    fn a_pool_grants_every_period_whether_or_not_anyone_spent() {
        let u = Uuid::now_v7();
        let slots = [
            slot(
                datetime!(2026-01-14 0:00 UTC),
                datetime!(2026-02-14 0:00 UTC),
                Some(200),
            ),
            slot(
                datetime!(2026-02-14 0:00 UTC),
                datetime!(2026-03-14 0:00 UTC),
                Some(200),
            ),
            slot(
                datetime!(2026-03-14 0:00 UTC),
                datetime!(2026-04-14 0:00 UTC),
                Some(200),
            ),
        ];
        let b = balance(&slots, 2, &[], true, u).unwrap();
        assert_eq!((b.granted, b.rolled_over, b.remaining), (200, 400, 600));
    }

    /// A balance is as of its own slot: it names that slot's bounds, and spending recorded in a
    /// later slot is not taken from it.
    /// Mutation: drop `s.slot <= k` from the spend filter in `bucket` -> indexing past `k`
    /// panics. Mutation: `period_end: slot.start` -> the bounds assertion fails.
    #[test]
    fn a_balance_is_as_of_its_own_slot() {
        let u = Uuid::now_v7();
        let slots = [
            slot(
                datetime!(2026-01-14 0:00 UTC),
                datetime!(2026-02-14 0:00 UTC),
                Some(100),
            ),
            slot(
                datetime!(2026-02-14 0:00 UTC),
                datetime!(2026-03-14 0:00 UTC),
                Some(100),
            ),
        ];
        let b = balance(&slots, 0, &[spend(u, 0, 10), spend(u, 1, 40)], true, u).unwrap();
        assert_eq!(b.remaining, 90);
        assert_eq!(
            (b.period_start, b.period_end),
            (
                datetime!(2026-01-14 0:00 UTC),
                datetime!(2026-02-14 0:00 UTC)
            )
        );
    }
}
