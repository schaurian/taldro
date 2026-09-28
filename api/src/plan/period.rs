//! Period boundaries and grants, derived from a key's own claims.
//!
//! This is here rather than in the `plan_key` binary because the binary prints a period table and
//! the server counts an allowance over the same periods: two copies of this arithmetic would be two
//! answers to "how many actions are left", and the whole reason the tool lives in this package is
//! that it cannot drift from the server. The allowance slice builds its rollover and its
//! oldest-grant-first consumption ON these functions and writes no second `add_months`.
//!
//! Nothing here reads a clock: every boundary comes from `nbf`.

use time::{Date, Month, OffsetDateTime};

use crate::plan::key::{Claims, Period};

/// One billing period of a term, and what it grants.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PeriodSpan {
    /// 0 for the first period of the term.
    pub index: u32,
    pub start: OffsetDateTime,
    /// Exclusive: the next period's `start`, or the term's `exp` for the last one.
    pub end: OffsetDateTime,
    /// AI actions granted in this period, or `None` when the key sells no AI or the pool is
    /// unbounded (Enterprise with `seats: 0`).
    pub grant: Option<u64>,
}

/// A term that starts on the 31st has periods that start on the 31st, clamped to the last day of
/// any month that is shorter -- rolling into the next month instead would make a period start
/// before the previous one ended.
///
/// Total: a date beyond the calendar saturates rather than panicking, because `nbf` comes out of a
/// key and a key comes from outside.
pub fn add_months(from: OffsetDateTime, months: u32) -> OffsetDateTime {
    let zero_based = u32::from(u8::from(from.month()))
        .saturating_sub(1)
        .saturating_add(months);
    let year = from.year().saturating_add((zero_based / 12) as i32);
    let month = Month::try_from((zero_based % 12) as u8 + 1).unwrap_or(Month::January);
    let day = from.day().min(time::util::days_in_month(month, year));
    match Date::from_calendar_date(year, month, day) {
        Ok(date) => from.replace_date(date),
        Err(_) => from.replace_date(Date::MAX),
    }
}

/// What one period grants: `seats × per_seat` for a pooled plan, `per_seat` for a plan whose
/// buckets are per seat-holder, and twelve times either for a term paid by the year — the whole
/// year's allowance, available on day one.
pub fn grant(claims: &Claims) -> Option<u64> {
    let ai = claims.ai?;
    let months = match claims.period {
        Period::Month => 1,
        Period::Year => 12,
    };
    let per_period = u64::from(ai.per_seat).saturating_mul(months);
    if ai.pooled {
        if claims.seats == 0 {
            // Unlimited seats and a pooled allowance: there is no number to print or to count
            // against. An Enterprise contract that sells AI sells it with a seat count.
            return None;
        }
        Some(per_period.saturating_mul(u64::from(claims.seats)))
    } else {
        Some(per_period)
    }
}

/// Whether a term's per-person seats are counted by the MONTH inside its one yearly period: a
/// plan counted per seat-holder (Home) and paid by the year.
///
/// A Home seat is taken by spending and held for the period it was taken in. Held for a yearly
/// period, the seat of a person who left -- or of an account that was deleted -- would stay taken
/// for the rest of the year, so the seat is held for the month instead, on every key (#349's
/// adversary, MEDIUM-1). The ALLOWANCE stays the year's, granted at once ("paying yearly unlocks
/// the whole year's allowance at once"); what stops a seat that frees every month from minting a
/// fresh year for each person who takes it is [`yearly_cap`].
pub fn seats_by_month(claims: &Claims) -> bool {
    claims.period == Period::Year && claims.ai.is_some_and(|ai| !ai.pooled)
}

/// The most the whole key may spend in its yearly period when [`seats_by_month`]: every seat's
/// year, `seats × 12 × per_seat`, however many people passed through those seats. `None` when
/// the seats are not counted by the month, or are unlimited (`seats: 0`).
pub fn yearly_cap(claims: &Claims) -> Option<u64> {
    if !seats_by_month(claims) || claims.seats == 0 {
        return None;
    }
    grant(claims).map(|g| g.saturating_mul(u64::from(claims.seats)))
}

/// Every period of the term, in order. A yearly term is exactly one period: that is what makes a
/// year's allowance available on day one and leaves a yearly plan with no rollover question.
pub fn periods(claims: &Claims) -> Vec<PeriodSpan> {
    let grant = grant(claims);
    if claims.period == Period::Year || claims.exp <= claims.nbf {
        return vec![PeriodSpan {
            index: 0,
            start: claims.nbf,
            end: claims.exp,
            grant,
        }];
    }
    let mut spans = Vec::new();
    for index in 0..600u32 {
        let start = add_months(claims.nbf, index);
        if start >= claims.exp {
            break;
        }
        let end = add_months(claims.nbf, index + 1).min(claims.exp);
        spans.push(PeriodSpan {
            index,
            start,
            end,
            grant,
        });
    }
    spans
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::plan::key::{Ai, Period as Billing, Plan};
    use time::macros::datetime;

    fn monthly() -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: "01K6M3F0RS5T7V9XZB2D4G6H8J".to_owned(),
            sub: "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8".to_owned(),
            name: "Acme GmbH".to_owned(),
            plan: Plan::Teams,
            seats: 8,
            items: 20_000,
            ai: Some(Ai {
                per_seat: 300,
                pooled: true,
                gateway: true,
            }),
            period: Billing::Month,
            nbf: datetime!(2026-01-31 0:00 UTC),
            exp: datetime!(2026-07-31 0:00 UTC),
            grace_days: 14,
            prev: None,
        }
    }

    /// Periods derive from the term start, never from the calendar, so a term that starts on the
    /// 31st has periods that start on the 31st -- clamped to the last day where the month is
    /// shorter, because the alternative (rolling into the next month) makes a period start before
    /// the previous one ended.
    /// Mutation: add thirty days instead of a month -> the February assertion fails.
    #[test]
    fn a_month_is_a_month_and_a_short_month_clamps() {
        let start = datetime!(2026-01-31 0:00 UTC);
        assert_eq!(add_months(start, 0), start);
        assert_eq!(
            add_months(start, 1),
            datetime!(2026-02-28 0:00 UTC),
            "February has no 31st"
        );
        assert_eq!(
            add_months(start, 2),
            datetime!(2026-03-31 0:00 UTC),
            "and the 31st comes back"
        );
        assert_eq!(add_months(start, 3), datetime!(2026-04-30 0:00 UTC));
        assert_eq!(add_months(start, 12), datetime!(2027-01-31 0:00 UTC));
        assert_eq!(add_months(start, 13), datetime!(2027-02-28 0:00 UTC));
        assert_eq!(
            add_months(datetime!(2028-01-31 0:00 UTC), 1),
            datetime!(2028-02-29 0:00 UTC),
            "a leap February has a 29th"
        );
        assert_eq!(
            add_months(datetime!(2026-11-15 12:30 UTC), 2),
            datetime!(2027-01-15 12:30 UTC),
            "the time of day rides along"
        );
        // Total, not panicking: a key from the end of the calendar saturates.
        let far = add_months(datetime!(9999-12-01 0:00 UTC), 24);
        assert!(far >= datetime!(9999-12-01 0:00 UTC));
    }

    /// A monthly term is one period per month of the term; a yearly term is EXACTLY ONE period, the
    /// whole term, which is the strategy's "paying yearly unlocks the whole year's allowance at
    /// once" expressed as a boundary rather than as a special case.
    /// Mutation: give a yearly term twelve periods -> the yearly assertion fails on the count.
    #[test]
    fn a_monthly_term_has_a_period_a_month_and_a_yearly_term_has_one() {
        let spans = periods(&monthly());
        assert_eq!(spans.len(), 6, "six months");
        assert_eq!(spans[0].index, 0);
        assert_eq!(spans[0].start, datetime!(2026-01-31 0:00 UTC));
        assert_eq!(
            spans[0].end,
            datetime!(2026-02-28 0:00 UTC),
            "and the next one starts there"
        );
        assert_eq!(spans[1].start, spans[0].end, "no gap between periods");
        assert_eq!(
            spans[5].end,
            datetime!(2026-07-31 0:00 UTC),
            "the last one ends at exp"
        );
        assert!(
            spans.iter().all(|s| s.grant == Some(2400)),
            "8 seats x 300, pooled"
        );

        let mut yearly = monthly();
        yearly.period = Billing::Year;
        yearly.exp = datetime!(2027-01-31 0:00 UTC);
        let spans = periods(&yearly);
        assert_eq!(
            spans.len(),
            1,
            "a yearly plan has one period and so has no rollover question"
        );
        assert_eq!(spans[0].start, yearly.nbf);
        assert_eq!(spans[0].end, yearly.exp);
        assert_eq!(
            spans[0].grant,
            Some(28_800),
            "twelve times 8 x 300, available on day one"
        );
    }

    /// Pooled is one bucket for the plan; not pooled is one bucket per seat-holder, and the grant
    /// is then per person and says nothing about how many people there are.
    /// Mutation: multiply by `seats` in both branches -> the Home assertion fails.
    #[test]
    fn a_pool_is_seats_times_per_seat_and_a_private_bucket_is_not() {
        let mut home = monthly();
        home.plan = Plan::Home;
        home.seats = 2;
        home.ai = Some(Ai {
            per_seat: 100,
            pooled: false,
            gateway: true,
        });
        assert_eq!(
            grant(&home),
            Some(100),
            "a hundred each, not two hundred between them"
        );

        let mut teams = monthly();
        teams.ai = Some(Ai {
            per_seat: 300,
            pooled: true,
            gateway: true,
        });
        assert_eq!(grant(&teams), Some(2400));

        let mut no_ai = monthly();
        no_ai.ai = None;
        assert_eq!(grant(&no_ai), None, "this key buys no taldro AI at all");
        assert!(periods(&no_ai).iter().all(|s| s.grant.is_none()));

        let mut unlimited_seats = monthly();
        unlimited_seats.plan = Plan::Enterprise;
        unlimited_seats.seats = 0;
        assert_eq!(
            grant(&unlimited_seats),
            None,
            "an unbounded pool is not a number"
        );

        let mut yearly_home = home.clone();
        yearly_home.period = Billing::Year;
        assert_eq!(
            grant(&yearly_home),
            Some(1200),
            "twelve months of one person's hundred"
        );
    }

    /// A yearly Home key keeps its one period and its year on day one, counts its seats by the
    /// month, and caps the whole key's year at every seat's year. A monthly Home key and a
    /// yearly pool do neither.
    /// Mutation: `yearly_cap` without the `seats` factor -> the two-seat assertion reads 1200.
    #[test]
    fn a_yearly_home_key_counts_seats_by_the_month_and_caps_its_year() {
        let mut home = monthly();
        home.plan = Plan::Home;
        home.seats = 2;
        home.ai = Some(Ai {
            per_seat: 100,
            pooled: false,
            gateway: true,
        });
        assert!(
            !seats_by_month(&home),
            "a monthly key's period is a month already"
        );
        assert_eq!(yearly_cap(&home), None);
        home.period = Billing::Year;
        home.exp = add_months(home.nbf, 12);
        assert_eq!(periods(&home).len(), 1, "still one period, the year");
        assert!(seats_by_month(&home));
        assert_eq!(yearly_cap(&home), Some(2400), "two seats' years");
        home.seats = 0;
        assert_eq!(
            yearly_cap(&home),
            None,
            "unlimited seats, nothing to cap by"
        );

        let mut pool = monthly();
        pool.period = Billing::Year;
        assert!(!seats_by_month(&pool), "a pool has no per-person seat");
        assert_eq!(yearly_cap(&pool), None);
    }
}
