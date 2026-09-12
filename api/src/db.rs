use anyhow::Context;
use sqlx::postgres::{PgConnectOptions, PgPoolOptions};
use sqlx::{Connection, PgConnection, PgPool, Postgres, Transaction};
use std::str::FromStr;
use std::time::Duration;

use crate::config::Config;

pub static MIGRATOR: sqlx::migrate::Migrator = sqlx::migrate!("./migrations");

/// How long a handler waits for a pooled connection before answering 503. The value every real
/// process uses; `Config::acquire_timeout` carries it, so a test can pick a different one.
pub const ACQUIRE_TIMEOUT: Duration = Duration::from_secs(5);

pub async fn connect(config: &Config) -> anyhow::Result<PgPool> {
    let options =
        PgConnectOptions::from_str(&config.database_url).context("parsing DATABASE_URL")?;
    pool_options(config)
        .connect_with(connect_options(config, options))
        .await
        .context("connecting to the database")
}

pub fn pool_options(config: &Config) -> PgPoolOptions {
    PgPoolOptions::new()
        .max_connections(config.db_max_connections)
        .acquire_timeout(config.acquire_timeout)
}

/// Every pooled connection starts with `statement_timeout` set, as a startup parameter so it
/// costs no round trip: no statement, and no lock wait inside one, outlives the request that
/// issued it. Without it a handler dropped by the request timeout leaves its query waiting in
/// Postgres, and the connection with it.
pub fn connect_options(config: &Config, options: PgConnectOptions) -> PgConnectOptions {
    options.options([(
        "statement_timeout",
        format!("{}ms", config.statement_timeout.as_millis()),
    )])
}

/// `SET LOCAL lock_timeout` for the rest of the transaction on `conn`. Call it before taking an
/// inventory lock; a wait past it fails the statement with `lock_not_available`, which answers
/// 503. `set_config` rather than `SET` because only a function call takes a bind parameter.
pub async fn set_lock_timeout(conn: &mut PgConnection, timeout: Duration) -> sqlx::Result<()> {
    sqlx::query("select set_config('lock_timeout', $1, true)")
        .bind(format!("{}ms", timeout.as_millis()))
        .execute(conn)
        .await?;
    Ok(())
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

/// Applies the migrations on a connection of their own, taken out of the pool, with no
/// `statement_timeout`: a migration that rewrites a table may rightly run longer than any request
/// statement, and failing it would stop the pod from starting at all. The connection is closed
/// afterwards rather than returned, so the setting never reaches a handler.
pub async fn migrate(pool: &PgPool) -> anyhow::Result<()> {
    let mut conn = pool
        .acquire()
        .await
        .context("connecting to migrate")?
        .detach();
    sqlx::query("set statement_timeout = 0")
        .execute(&mut conn)
        .await
        .context("lifting the statement timeout for migrations")?;
    MIGRATOR
        .run(&mut conn)
        .await
        .context("running migrations")?;
    conn.close()
        .await
        .context("closing the migration connection")?;
    Ok(())
}
