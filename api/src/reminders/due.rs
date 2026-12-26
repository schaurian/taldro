//! The due rules (reminders spec, "Due rules"). Pure: no clock, no database.

use serde::{Deserialize, Serialize};
use time::{Date, Duration, Month};

/// How a maintenance interval is counted.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum IntervalUnit {
    Day,
    Week,
    Month,
    Year,
}

impl IntervalUnit {
    pub fn as_str(self) -> &'static str {
        match self {
            IntervalUnit::Day => "day",
            IntervalUnit::Week => "week",
            IntervalUnit::Month => "month",
            IntervalUnit::Year => "year",
        }
    }
}

/// The largest `every` a task takes.
pub const EVERY_MAX: i32 = 1000;

/// `from` plus `every` units. Months and years land on the same day of the month, or on the
/// month's last day when it has fewer (Jan 31 + 1 month = Feb 28 or 29). Saturates at the
/// largest date `time` can hold rather than panicking.
pub fn advance(from: Date, every: i32, unit: IntervalUnit) -> Date {
    let every = every.clamp(1, EVERY_MAX);
    match unit {
        IntervalUnit::Day => from
            .checked_add(Duration::days(every.into()))
            .unwrap_or(Date::MAX),
        IntervalUnit::Week => from
            .checked_add(Duration::weeks(every.into()))
            .unwrap_or(Date::MAX),
        IntervalUnit::Month => add_months(from, every),
        IntervalUnit::Year => add_months(from, every.saturating_mul(12)),
    }
}

fn add_months(from: Date, months: i32) -> Date {
    let index = from.year() * 12 + (from.month() as i32 - 1) + months;
    let year = index.div_euclid(12);
    let month = Month::try_from((index.rem_euclid(12) + 1) as u8).expect("1..=12");
    let day = from.day();
    (day.min(28)..=day)
        .rev()
        .find_map(|d| Date::from_calendar_date(year, month, d).ok())
        .unwrap_or(Date::MAX)
}

/// Whether a warranty ending on `until` is in the reminder window of `days` days on `today`:
/// not over yet, and at most `days` days away.
pub fn warranty_due(until: Date, today: Date, days: i32) -> bool {
    let horizon = today
        .checked_add(Duration::days(days.max(0).into()))
        .unwrap_or(Date::MAX);
    today <= until && until <= horizon
}

/// Whether a maintenance task with `next_due` is due on `today`.
pub fn maintenance_due(next_due: Date, today: Date) -> bool {
    next_due <= today
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::date;

    /// Mutation: drop `.rev()` in `add_months` -> Jan 31 + 1 month reads Feb 28 still, but
    /// Mar 31 + 1 month reads Apr 28 instead of Apr 30.
    #[test]
    fn months_clamp_to_the_last_day() {
        assert_eq!(
            advance(date!(2027 - 01 - 31), 1, IntervalUnit::Month),
            date!(2027 - 02 - 28)
        );
        assert_eq!(
            advance(date!(2028 - 01 - 31), 1, IntervalUnit::Month),
            date!(2028 - 02 - 29)
        );
        assert_eq!(
            advance(date!(2026 - 12 - 25), 6, IntervalUnit::Month),
            date!(2027 - 06 - 25)
        );
        assert_eq!(
            advance(date!(2026 - 11 - 30), 3, IntervalUnit::Month),
            date!(2027 - 02 - 28)
        );
        assert_eq!(
            advance(date!(2027 - 03 - 31), 1, IntervalUnit::Month),
            date!(2027 - 04 - 30)
        );
        assert_eq!(
            advance(date!(2027 - 03 - 05), 1, IntervalUnit::Month),
            date!(2027 - 04 - 05)
        );
        assert_eq!(
            advance(date!(2028 - 02 - 29), 1, IntervalUnit::Year),
            date!(2029 - 02 - 28)
        );
    }

    /// Mutation: `IntervalUnit::Week => Duration::days` -> 2 weeks reads 2 days.
    #[test]
    fn days_and_weeks_add_exactly() {
        assert_eq!(
            advance(date!(2026 - 12 - 25), 10, IntervalUnit::Day),
            date!(2027 - 01 - 04)
        );
        assert_eq!(
            advance(date!(2026 - 12 - 25), 2, IntervalUnit::Week),
            date!(2027 - 01 - 08)
        );
        assert_eq!(
            advance(date!(2026 - 12 - 25), 1, IntervalUnit::Year),
            date!(2027 - 12 - 25)
        );
    }

    /// Mutation: `today <= until` dropped -> an expired warranty is still "ending soon";
    /// `until <= horizon` dropped -> a warranty two years out is.
    #[test]
    fn the_warranty_window_is_today_to_n_days_inclusive() {
        let today = date!(2026 - 12 - 25);
        assert!(warranty_due(today, today, 30));
        assert!(warranty_due(date!(2027 - 01 - 24), today, 30));
        assert!(!warranty_due(date!(2027 - 01 - 25), today, 30));
        assert!(!warranty_due(date!(2026 - 12 - 24), today, 30));
        assert!(!warranty_due(date!(2028 - 12 - 25), today, 30));
    }

    /// Mutation: `<=` -> `<` -> a task due today is not due.
    #[test]
    fn maintenance_is_due_on_and_after_its_date() {
        let today = date!(2026 - 12 - 25);
        assert!(maintenance_due(today, today));
        assert!(maintenance_due(date!(2026 - 12 - 01), today));
        assert!(!maintenance_due(date!(2026 - 12 - 26), today));
    }
}
