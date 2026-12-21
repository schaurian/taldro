//! Migration 0027 drops the paid plans (owner, 2026-12-22). It is the first migration that is not
//! additive, and it rewrites one table that holds data -- the anonymous monthly AI totals, whose
//! primary key loses `on_plan` -- so it is tested on a database that has rows in it, which a
//! `#[sqlx::test]` database (migrated empty) never would.

use sqlx::PgPool;
use sqlx::migrate::Migrator;

/// Applies every migration before 0027, seeds totals that differ only in `on_plan`, then 0027.
async fn migrated_with_totals(pool: &PgPool) {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("migrations");
    let mut before = Migrator::new(dir.as_path()).await.expect("the migrations");
    let earlier: Vec<_> = before
        .migrations
        .iter()
        .filter(|m| m.version < 27)
        .cloned()
        .collect();
    before.migrations = earlier.into();
    before.run(pool).await.expect("0001..0026");
    sqlx::query(
        "insert into ai_usage_monthly (month, kind, provider, model, taste, on_plan, outcome,
                                       calls, actions, input_tokens, output_tokens,
                                       cost_micro_usd, unpriced_calls)
         values ('2026-01-01', 'draft', 'anthropic', 'm', false, false, 'ok', 5, 4, 100, 10, 7, 1),
                ('2026-01-01', 'draft', 'anthropic', 'm', false, true,  'ok', 3, 2,  50,  5, 3, 0),
                ('2026-02-01', 'ask',   'anthropic', 'm', true,  false, 'ok', 1, 1,  20,  2, 1, 0)",
    )
    .execute(pool)
    .await
    .expect("the seed");
    taldro::db::MIGRATOR.run(pool).await.expect("0027");
}

/// MUST-RUN (data). Two monthly totals that differed only in `on_plan` become ONE row carrying the
/// sum of every counter; a total with no twin is untouched; and the plan tables and columns are
/// gone.
/// Mutation: in 0027, `sum(calls)` -> `max(calls)` -> the merged row reads 5 calls, not 8.
#[sqlx::test(migrations = false)]
async fn the_monthly_totals_merge_across_on_plan_and_the_plan_schema_is_gone(pool: PgPool) {
    migrated_with_totals(&pool).await;
    let rows: Vec<(String, i64, i64, i64, i64, i64, i64)> = sqlx::query_as(
        "select kind, calls, actions, input_tokens, output_tokens, cost_micro_usd, unpriced_calls
           from ai_usage_monthly order by month",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    assert_eq!(
        rows,
        vec![
            ("draft".to_owned(), 8, 6, 150, 15, 10, 1),
            ("ask".to_owned(), 1, 1, 20, 2, 1, 0),
        ]
    );
    for gone in ["plan_claims", "ai_usage_plan_spent"] {
        let exists: Option<String> = sqlx::query_scalar("select to_regclass($1)::text")
            .bind(gone)
            .fetch_one(&pool)
            .await
            .unwrap();
        assert_eq!(exists, None, "{gone}");
    }
    let columns: Vec<String> = sqlx::query_scalar(
        "select table_name || '.' || column_name from information_schema.columns
          where (table_name = 'ai_usage'
                 and column_name in ('plan_subject', 'plan_key_id', 'plan_period_start', 'spender'))
             or (table_name = 'ai_usage_monthly' and column_name = 'on_plan')",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    assert!(columns.is_empty(), "{columns:?}");
}
