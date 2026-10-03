//! Receipts nobody kept (#377). A client stores the document before it writes the purchases that
//! point at it, so a review abandoned in between leaves a receipt no purchase names. After a day it
//! goes; one a purchase points at is never touched.

use sqlx::PgPool;

use crate::error::AppResult;

/// Deletes every receipt older than a day that no purchase points at. Called hourly.
pub async fn delete_unreferenced(pool: &PgPool) -> AppResult<u64> {
    let done = sqlx::query!(
        "delete from receipts r
         where r.created_at < now() - interval '1 day'
           and not exists (select 1 from item_purchases p where p.receipt_id = r.id)"
    )
    .execute(pool)
    .await?;
    Ok(done.rows_affected())
}
