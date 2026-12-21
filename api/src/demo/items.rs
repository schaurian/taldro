//! The demo's item cap (spec D9): a guest's inventory holds at most [`super::DEMO_ITEMS`] live
//! items. `Config::item_limit` is `None` on every other server, and then nothing here counts.
//!
//! Counted inside the writer's own transaction, after it took the inventory's lock
//! (`items::queries::lock_inventory`): two creates in one inventory queue on that lock, so the
//! second counts what the first wrote and cannot also take the last free slot. Imports and new
//! inventories are blocked on a demo (`demo::block`), so the writes that add items to an existing
//! inventory -- a create, a restore from the trash, an undone trashing -- are all there is.

use sqlx::PgConnection;
use uuid::Uuid;

use crate::config::Config;
use crate::error::{AppError, AppResult};

/// When the count is taken, which decides where the line is.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum When {
    /// Before a write that adds ONE item: refused AT the cap, so an inventory lands exactly on it.
    Before,
    /// After a write that may have added many -- a restored subtree: refused only OVER the cap,
    /// and the refusal rolls the write back.
    After,
}

/// Refuses with `demo_item_limit` when `inventory_id` is at (or, [`When::After`], over) the cap.
pub async fn check(
    conn: &mut PgConnection,
    config: &Config,
    inventory_id: Uuid,
    when: When,
) -> AppResult<()> {
    let Some(limit) = config.item_limit else {
        return Ok(());
    };
    let used = sqlx::query_scalar!(
        r#"select count(*) as "n!" from items where inventory_id = $1 and deleted_at is null"#,
        inventory_id
    )
    .fetch_one(&mut *conn)
    .await?;
    let used = u64::try_from(used).unwrap_or(0);
    let refused = match when {
        When::Before => used >= u64::from(limit),
        When::After => used > u64::from(limit),
    };
    if refused {
        return Err(AppError::DemoItemLimit { limit, used });
    }
    Ok(())
}
