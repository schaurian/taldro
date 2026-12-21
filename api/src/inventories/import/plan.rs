//! The item limit an import has to respect.
//!
//! An import is the one operation that can add thousands of items in a single request, so the
//! check belongs in front of the first insert -- where an archive that is too big costs nobody any
//! work -- and not in the client, where it would be advice.
//!
//! Every instance has this cap, whether or not anybody configured one:
//! `TALDRO_IMPORT_ITEM_LIMIT` defaults to [`crate::config::DEFAULT_IMPORT_ITEM_LIMIT`], twenty-five
//! thousand -- not a price, but what keeps one request from holding the server. `0` turns it off
//! for an operator who means it. ("Plan" here is the import's plan of work, not a paid plan;
//! taldro has none.)

use crate::error::{AppError, AppResult};

/// Inclusive: a limit of 2 000 admits an archive of exactly 2 000 items.
pub fn check_items(items: u32, limit: Option<u32>) -> AppResult<()> {
    match limit {
        Some(limit) if items > limit => Err(AppError::PlanItemLimit { limit, items }),
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The hook, pure. `None` is every instance today.
    #[test]
    fn the_item_limit_admits_everything_when_no_limit_is_set() {
        assert!(check_items(50_000, None).is_ok());
        assert!(check_items(2, Some(2)).is_ok(), "the limit is inclusive");
        let err = check_items(3, Some(2)).expect_err("over the limit is refused");
        assert!(matches!(
            err,
            AppError::PlanItemLimit { limit: 2, items: 3 }
        ));
    }
}
