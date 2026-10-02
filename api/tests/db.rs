use crate::common;

use common::*;
use sqlx::PgPool;
use taldro::db::begin_snapshot_read;

/// The self-consistency `list_trash`, `lookup_in_inventory` and `lookup_everywhere` document comes
/// from the snapshot, not from `begin()`: at Postgres's default READ COMMITTED the second read
/// below takes a fresh snapshot and sees the row the concurrent registration committed, which is
/// exactly the mid-response change those handlers must not show.
#[sqlx::test]
async fn snapshot_read_pins_one_snapshot_across_statements(pool: PgPool) {
    let mut tx = begin_snapshot_read(&pool).await.unwrap();
    let isolation: String = sqlx::query_scalar("show transaction_isolation")
        .fetch_one(&mut *tx)
        .await
        .unwrap();
    assert_eq!(isolation, "repeatable read");

    let before: i64 = sqlx::query_scalar("select count(*) from users")
        .fetch_one(&mut *tx)
        .await
        .unwrap();

    // Another connection commits a user while the read transaction is open.
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    let committed: i64 = sqlx::query_scalar("select count(*) from users")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(committed, before + 1, "the writer must have committed");

    let after: i64 = sqlx::query_scalar("select count(*) from users")
        .fetch_one(&mut *tx)
        .await
        .unwrap();
    assert_eq!(
        after, before,
        "a pinned snapshot must not see the concurrent commit"
    );
    tx.rollback().await.unwrap();
}
