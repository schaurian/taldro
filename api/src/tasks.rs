use sqlx::PgPool;
use std::time::Duration;
use tokio::task::JoinHandle;

use crate::auth::tokens;
use crate::items::trash;

/// The hourly housekeeping: trash older than `retention_days`, and expired tokens.
///
/// One loop for both, because the trash half can be switched off (`0`, which the fuzz stack does)
/// and expired tokens have to go regardless -- the design's hope that the token sweep could ride
/// on the retention job held only while that job was always on.
pub fn spawn_hourly(pool: PgPool, retention_days: u32) -> JoinHandle<()> {
    if retention_days == 0 {
        tracing::info!("trash retention disabled");
    }
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(3600));
        loop {
            interval.tick().await;
            if retention_days > 0 {
                // Counted before the sweep, so a run that fails is still a run: a stalled
                // `taldro_purge_runs_total` has to mean "the loop stopped", nothing else.
                metrics::counter!("taldro_purge_runs_total").increment(1);
                match trash::purge_older_than(&pool, retention_days).await {
                    Ok(rows) => {
                        metrics::counter!("taldro_purge_rows_total").increment(rows);
                        if rows > 0 {
                            tracing::info!(rows, "purged old trash");
                        }
                    }
                    Err(e) => {
                        metrics::counter!("taldro_purge_failures_total").increment(1);
                        tracing::error!(error = %e, "purge run failed");
                    }
                }
            }
            match tokens::purge_expired(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_token_purge_rows_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "purged expired tokens");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_token_purge_failures_total").increment(1);
                    tracing::error!(error = %e, "token purge failed");
                }
            }
        }
    })
}
