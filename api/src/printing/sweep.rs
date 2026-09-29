//! Hourly: finished jobs 30 days after they finished, pairings a day after they were made, revoked
//! agents 30 days after revocation. A waiting job never expires (spec *Printing*).

use sqlx::PgPool;

use crate::error::AppResult;

pub async fn run(pool: &PgPool) -> AppResult<u64> {
    let jobs = sqlx::query!(
        "delete from print_jobs
         where state in ('printed', 'failed', 'cancelled') and finished_at < now() - interval '30 days'"
    )
    .execute(pool)
    .await?
    .rows_affected();
    let pairings =
        sqlx::query!("delete from print_pairings where created_at < now() - interval '1 day'")
            .execute(pool)
            .await?
            .rows_affected();
    let agents =
        sqlx::query!("delete from print_agents where revoked_at < now() - interval '30 days'")
            .execute(pool)
            .await?
            .rows_affected();
    Ok(jobs + pairings + agents)
}
