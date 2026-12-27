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
use crate::inventories::import::document::ImportDocument;

/// Inclusive: a limit of 2 000 admits an archive of exactly 2 000 items.
pub fn check_items(items: u32, limit: Option<u32>) -> AppResult<()> {
    match limit {
        Some(limit) if items > limit => Err(AppError::PlanItemLimit { limit, items }),
        _ => Ok(()),
    }
}

/// Tags an archive may carry across all of its items, per item the limit admits. Four: the
/// fullest realistic item the body ceiling was measured on carries four, and each item may still
/// carry up to `tags::MAX_TAGS` as long as the archive as a whole stays inside this.
pub const TAGS_PER_ITEM: u64 = 4;

/// The strings an archive asks the import to write besides its items, bounded by the same limit
/// (security review 2026-12-25). `check_items` counted items alone, so `retired_numbers` -- one
/// insert each -- and the tags -- up to a hundred per item -- were unbounded: 100 000 retired
/// numbers in a 227 KB zip held the import slot and a transaction for 21 s, and 3.7 million fit
/// under the manifest cap. At most `limit` retired numbers (a purge retires one number per item
/// it ever numbered, so an archive cannot honestly hold more than it held items) and at most
/// [`TAGS_PER_ITEM`] tags per admitted item. A 422 naming the list, before the first insert.
pub fn check_strings(doc: &ImportDocument, limit: Option<u32>) -> AppResult<()> {
    let Some(limit) = limit else {
        return Ok(());
    };
    let retired = doc.retired_numbers.len() as u64;
    if retired > u64::from(limit) {
        return Err(AppError::field(
            "retired_numbers",
            &format!("holds {retired} numbers and this server imports at most {limit}"),
        ));
    }
    let tags: u64 = doc.items.iter().map(|i| i.tags.len() as u64).sum();
    let max_tags = u64::from(limit) * TAGS_PER_ITEM;
    if tags > max_tags {
        return Err(AppError::field(
            "items",
            &format!("carry {tags} tags and this server imports at most {max_tags}"),
        ));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn doc(retired: usize, tags_per_item: usize, items: usize) -> ImportDocument {
        let json = r#"{"format":"taldro-export","version":1,
            "exported_at":"2026-09-18T10:00:00Z","exported_by":"Owner",
            "inventory":{"id":"018f4b2c-0000-7000-8000-000000000001","name":"Home",
              "numbering":"auto","next_number":0,"reuse_numbers":false,
              "created_at":"2026-09-01T10:00:00Z"},
            "members":[],"retired_numbers":[],"items":[]}"#;
        let mut d = crate::inventories::import::document::parse(json.as_bytes()).unwrap();
        d.retired_numbers = (0..retired).map(|n| format!("r-{n}")).collect();
        d.items = (0..items)
            .map(|n| crate::inventories::import::document::ImportItem {
                id: uuid::Uuid::now_v7(),
                parent_id: None,
                name: format!("Item {n}"),
                description: String::new(),
                quantity: 1,
                number: None,
                tags: (0..tags_per_item).map(|t| format!("t-{n}-{t}")).collect(),
                properties: Default::default(),
                created_at: d.inventory.created_at,
                updated_at: d.inventory.created_at,
                deleted_at: None,
                image: None,
                purchase: None,
            })
            .collect();
        d
    }

    /// **MUST-RUN.** Mutation: `check_strings` returns `Ok(())` at once -> both refusals pass.
    #[test]
    fn retired_numbers_and_tags_are_bounded_by_the_item_limit() {
        assert!(check_strings(&doc(10, 0, 0), Some(10)).is_ok(), "inclusive");
        assert!(matches!(
            check_strings(&doc(11, 0, 0), Some(10)),
            Err(AppError::Validation(_))
        ));
        assert!(check_strings(&doc(0, 4, 10), Some(10)).is_ok());
        assert!(
            check_strings(&doc(0, 100, 1), Some(30)).is_ok(),
            "one item may carry 100"
        );
        assert!(matches!(
            check_strings(&doc(0, 5, 10), Some(10)),
            Err(AppError::Validation(_))
        ));
        assert!(
            check_strings(&doc(1_000, 100, 10), None).is_ok(),
            "0 is no limit"
        );
    }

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
