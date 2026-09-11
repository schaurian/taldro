use anyhow::Context;
use sqlx::postgres::PgPoolOptions;
use sqlx::{PgPool, Postgres, Transaction};
use std::time::Duration;

use crate::config::Config;

pub static MIGRATOR: sqlx::migrate::Migrator = sqlx::migrate!("./migrations");

pub async fn connect(config: &Config) -> anyhow::Result<PgPool> {
    PgPoolOptions::new()
        .max_connections(config.db_max_connections)
        .acquire_timeout(Duration::from_secs(5))
        .connect(&config.database_url)
        .await
        .context("connecting to the database")
}

/// Begins a read-only transaction whose statements all see one snapshot of the database.
///
/// A plain `pool.begin()` runs at Postgres's default READ COMMITTED, where every statement takes
/// a *fresh* snapshot: it pins one connection and nothing more, so a handler that reads related
/// rows in two statements can still see the second one after a concurrent commit changed it.
/// REPEATABLE READ pins the snapshot taken by the first statement for the whole transaction, which
/// is what makes a multi-statement response self-consistent. A transaction that only reads can
/// never hit a serialization failure at this level (Postgres raises those on write conflicts), so
/// this costs one round trip and adds no error path the caller must handle.
///
/// Only for handlers that read. Writers stay at READ COMMITTED, where an `update` sees the latest
/// committed row instead of failing with 40001.
pub async fn begin_snapshot_read(pool: &PgPool) -> sqlx::Result<Transaction<'_, Postgres>> {
    let mut tx = pool.begin().await?;
    // Valid only before the transaction's first snapshot is taken, i.e. before any other statement.
    sqlx::query("set transaction isolation level repeatable read")
        .execute(&mut *tx)
        .await?;
    Ok(tx)
}

pub async fn migrate(pool: &PgPool) -> anyhow::Result<()> {
    MIGRATOR.run(pool).await.context("running migrations")?;
    Ok(())
}
