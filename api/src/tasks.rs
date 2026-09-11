use sqlx::PgPool;
use std::time::Duration;
use tokio::task::JoinHandle;

use crate::items::trash;

/// Hourly hard-delete of trash older than `retention_days`. `0` disables the task.
pub fn spawn_purge_loop(pool: PgPool, retention_days: u32) -> Option<JoinHandle<()>> {
    if retention_days == 0 {
        tracing::info!("trash retention disabled");
        return None;
    }
    Some(tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(3600));
        loop {
            interval.tick().await;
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
    }))
}
