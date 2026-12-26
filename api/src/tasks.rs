use sqlx::PgPool;
use std::time::Duration;
use tokio::task::JoinHandle;

use crate::ai::ledger;
use crate::auth::tokens;
use crate::error::AppResult;
use crate::items::trash;

/// Threads nobody has touched for `days`. Measured on `updated_at` and not `created_at`: a
/// conversation somebody came back to last week is a conversation they are still having, whatever
/// month it started in. The messages go by cascade.
pub async fn purge_stale_threads(pool: &PgPool, days: u32) -> AppResult<u64> {
    let rows = sqlx::query!(
        "delete from ai_threads where updated_at < now() - make_interval(days => $1)",
        i32::try_from(days).unwrap_or(i32::MAX)
    )
    .execute(pool)
    .await?;
    Ok(rows.rows_affected())
}

/// AI change rows (#460) older than [`crate::ai::actions::CHANGE_RETENTION_DAYS`]. Undo needs
/// 24 hours of them; the rest is the record of what an AI-proposed change did, kept 90 days.
pub async fn purge_old_action_changes(pool: &PgPool) -> AppResult<u64> {
    let rows = sqlx::query!(
        "delete from ai_action_changes where done_at < now() - make_interval(days => $1)",
        crate::ai::actions::CHANGE_RETENTION_DAYS
    )
    .execute(pool)
    .await?;
    Ok(rows.rows_affected())
}

/// The hourly housekeeping: trash older than `retention_days`, expired tokens, ask threads
/// nobody has touched for `thread_retention_days`, and AI reservations nobody settled.
///
/// One loop for all three, because the trash half can be switched off (`0`, which the fuzz stack
/// does) and expired tokens have to go regardless -- the design's hope that the token sweep could
/// ride on the retention job held only while that job was always on.
pub fn spawn_hourly(
    pool: PgPool,
    retention_days: u32,
    thread_retention_days: u32,
) -> JoinHandle<()> {
    if retention_days == 0 {
        tracing::info!("trash retention disabled");
    }
    if thread_retention_days == 0 {
        tracing::info!("ask thread retention disabled: threads are kept for ever");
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
            if thread_retention_days > 0 {
                match purge_stale_threads(&pool, thread_retention_days).await {
                    Ok(rows) => {
                        metrics::counter!("taldro_ai_thread_purge_rows_total").increment(rows);
                        if rows > 0 {
                            tracing::info!(rows, "purged stale ask threads");
                        }
                    }
                    Err(e) => {
                        metrics::counter!("taldro_ai_thread_purge_failures_total").increment(1);
                        tracing::error!(error = %e, "the ask thread purge failed");
                    }
                }
            }
            match purge_old_action_changes(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_ai_change_purge_rows_total").increment(rows);
                }
                Err(e) => {
                    metrics::counter!("taldro_ai_change_purge_failures_total").increment(1);
                    tracing::error!(error = %e, "the AI change purge failed");
                }
            }
            // AI reservations whose handler never came back. Unconditional, like the token
            // sweep: there is no configuration that makes a `reserved` row of zeroes correct,
            // and an instance with AI switched off simply has none.
            match ledger::sweep_abandoned(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_ai_abandoned_rows_total").increment(rows);
                    if rows > 0 {
                        // At info, and worth reading: a steady trickle here is clients being cut
                        // off mid-draft, and every one of those rows is an action somebody spent
                        // without being told what it bought them.
                        tracing::info!(rows, "named AI reservations nobody settled as abandoned");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_ai_abandoned_failures_total").increment(1);
                    tracing::error!(error = %e, "the AI reservation sweep failed");
                }
            }
            // AI ledger rows past their twelve months, folded into anonymous monthly totals.
            // Unconditional: the privacy policy promises it, so no setting turns it off.
            match crate::ai::retention::retire_old(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_ai_usage_retired_rows_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "folded AI ledger rows past retention into totals");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_ai_usage_retire_failures_total").increment(1);
                    tracing::error!(error = %e, "the AI ledger retention failed");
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
            // Receipts a review stored and no purchase came to point at (#377).
            match crate::receipts::sweep::delete_unreferenced(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_receipts_swept_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "deleted receipts no purchase points at");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_receipts_sweep_failures_total").increment(1);
                    tracing::error!(error = %e, "the receipt sweep failed");
                }
            }
            match crate::printing::sweep::run(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_print_sweep_rows_total").increment(rows);
                }
                Err(e) => {
                    metrics::counter!("taldro_print_sweep_failures_total").increment(1);
                    tracing::error!(error = %e, "the printing sweep failed");
                }
            }
        }
    })
}

/// The reminder loop (reminders spec, "The run"): every `TALDRO_REMINDER_INTERVAL`, one
/// [`crate::reminders::sweep::run_once`]. Not spawned with `TALDRO_REMINDER_CHANNELS=off`.
pub fn spawn_reminders(state: crate::AppState) -> Option<JoinHandle<()>> {
    let interval = state.config.reminders.as_ref()?.interval;
    Some(tokio::spawn(async move {
        let mut tick = tokio::time::interval(interval);
        tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
        loop {
            tick.tick().await;
            let run = crate::reminders::sweep::run_once(&state, time::OffsetDateTime::now_utc());
            match survive_panic(run).await {
                Some(Ok(report)) => {
                    if report.sent > 0 || report.failed > 0 {
                        tracing::info!(sent = report.sent, failed = report.failed, "reminder run");
                    }
                }
                Some(Err(e)) => {
                    metrics::counter!("taldro_reminder_run_failures_total").increment(1);
                    tracing::error!(error = %e, "the reminder run failed");
                }
                None => {
                    metrics::counter!("taldro_reminder_run_failures_total").increment(1);
                    tracing::error!("the reminder run panicked; the next one runs on schedule");
                }
            }
        }
    }))
}

/// `fut`'s output, or `None` when it panicked. A panic in a spawned task ends that task, and for a
/// loop that is every later run too, silently; this keeps the loop alive (the panic hook has
/// already logged where it happened).
pub async fn survive_panic<T>(fut: impl std::future::Future<Output = T>) -> Option<T> {
    use futures_lite::FutureExt;
    std::panic::AssertUnwindSafe(fut).catch_unwind().await.ok()
}

/// The demo instance's minute loop (spec D4, D11): every 60 seconds the guests whose 30 minutes
/// are over are deleted, then the nightly reset runs if the Europe/Berlin day is due. Only
/// spawned with `TALDRO_DEMO=on`. A failure is logged and counted, and the loop goes on.
pub fn spawn_demo(state: crate::AppState) -> JoinHandle<()> {
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(60));
        loop {
            interval.tick().await;
            match crate::demo::sweep::delete_expired(&state.pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_demo_guests_deleted_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "deleted expired demo guests");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_demo_sweep_failures_total").increment(1);
                    tracing::error!(error = %e, "the demo expiry sweep failed");
                }
            }
            match crate::demo::sweep::reset_if_due(&state, time::OffsetDateTime::now_utc()).await {
                Ok(true) => metrics::counter!("taldro_demo_resets_total").increment(1),
                Ok(false) => {}
                Err(e) => {
                    metrics::counter!("taldro_demo_reset_failures_total").increment(1);
                    tracing::error!(error = %e, "the nightly demo reset failed");
                }
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: `Some(fut.await)` in `survive_panic` -> the panic unwinds through this test.
    #[tokio::test]
    async fn a_panicking_run_is_survived() {
        assert_eq!(survive_panic(async { 7 }).await, Some(7));
        let boom = async {
            if std::hint::black_box(true) {
                panic!("a reminder run panics");
            }
            7
        };
        assert_eq!(survive_panic(boom).await, None);
    }
}
