//! The AI ledger keeps a request twelve months (`ai::retention`, migration 0024): then the row is
//! folded into anonymous monthly totals and deleted -- and the taste gets nothing back for it. Deleting an account takes its id off the ledger.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::retention::retire_old;
use taldro::config::{AiAccess, Config};
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

fn taste(actions: u32) -> Config {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = actions;
    ai.taste_daily_cap = 500;
    ai.drafts_per_min = 1000;
    ai.asks_per_min = 1000;
    config
}

fn photo() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

async fn draft(app: &App, s: &Session) -> Resp {
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        photo(),
    )
    .await
}

async fn count(pool: &PgPool, sql: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// One `ai_usage_monthly` row: month, kind, taste, outcome, calls, actions, input and
/// output tokens, cost, unpriced calls.
type Total = (
    time::Date,
    String,
    bool,
    String,
    i64,
    i64,
    i64,
    i64,
    i64,
    i64,
);

/// Moves every ledger row `days` into the past: nothing here can move the clock.
async fn age_ledger(pool: &PgPool, days: i32) {
    sqlx::query("update ai_usage set created_at = created_at - make_interval(days => $1)")
        .bind(days)
        .execute(pool)
        .await
        .unwrap();
}

/// A row as the ledger writes it, at a chosen time.
#[allow(clippy::too_many_arguments)]
async fn row(
    pool: &PgPool,
    user: Option<Uuid>,
    kind: &str,
    created_at: OffsetDateTime,
    outcome: &str,
    tokens: (i32, i32),
    cost: Option<i64>,
    taste: bool,
) -> Uuid {
    let id = Uuid::now_v7();
    sqlx::query(
        "insert into ai_usage (id, action_id, user_id, kind, provider, model, input_tokens,
                               output_tokens, cost_micro_usd, taste, outcome, created_at)
         values ($1, $1, $2, $3, 'fake', 'fake-model', $4, $5, $6, $7, $8, $9)",
    )
    .bind(id)
    .bind(user)
    .bind(kind)
    .bind(tokens.0)
    .bind(tokens.1)
    .bind(cost)
    .bind(taste)
    .bind(outcome)
    .bind(created_at)
    .execute(pool)
    .await
    .unwrap();
    id
}

/// **MUST-RUN (money).** The taste is a lifetime allowance: an account that spent both of its two
/// actions more than a year ago has its rows retired, and is STILL refused -- through the hourly
/// task, so the wiring is proved with the rule.
/// Mutation (a): drop `+ u.ai_taste_retired` from `reserve_taste`'s count -> the third draft is a
/// 200 and the `FORBIDDEN` assertion fails.
/// Mutation (b): drop it from `taste_remaining`'s -> `remaining` reads 2, not 0.
/// Mutation (c): remove the `retire_old` call from `tasks::spawn_hourly` -> the rows are never
/// retired and the "the hourly task retired" assertion fails.
#[sqlx::test]
async fn a_retired_taste_is_still_spent(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2));
    let s = bootstrap(&app).await;
    for _ in 0..2 {
        draft(&app, &s).await.expect(StatusCode::OK);
    }
    age_ledger(&pool, 370).await;

    let hourly = taldro::tasks::spawn_hourly(pool.clone(), 0, 0);
    let mut left = count(&pool, "select count(*) from ai_usage").await;
    for _ in 0..100 {
        if left == 0 {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
        left = count(&pool, "select count(*) from ai_usage").await;
    }
    hourly.abort();
    assert_eq!(left, 0, "the hourly task retired the year-old rows");
    assert_eq!(
        count(
            &pool,
            &format!(
                "select ai_taste_retired::bigint from users where id = '{}'",
                s.user_id
            )
        )
        .await,
        2,
        "the account carries what it spent"
    );

    let res = draft(&app, &s).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
    assert_eq!(
        app.ai().calls(),
        2,
        "the refusal never reached the provider"
    );
    let remaining = taldro::ai::ledger::taste_remaining(&pool, app.ai_config(), s.user_id)
        .await
        .unwrap();
    assert_eq!(remaining, Some(0));
}

/// A row is kept twelve months to the day and retired after: a year-old row older than the cutoff
/// goes, one a day short of it stays, and the totals say what the gone ones were -- under no
/// account. Running again adds nothing.
/// Mutation (a): `months => $1` read as `months => $1 + 1` (a 13-month cutoff) -> the 370-day rows
/// are kept and `retired` reads 0.
/// Mutation (b): drop the `monthly` insert -> `ai_usage_monthly` is empty.
#[sqlx::test]
async fn rows_past_twelve_months_become_anonymous_monthly_totals(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let now = OffsetDateTime::now_utc();
    let old = now - Duration::days(370);
    let kept = now - Duration::days(360);
    let a = row(
        &pool,
        Some(s.user_id),
        "draft",
        old,
        "ok",
        (100, 20),
        Some(7),
        true,
    )
    .await;
    // A further provider call of the same action: a call, not an action.
    sqlx::query(
        "insert into ai_usage (id, action_id, user_id, kind, provider, model, input_tokens,
                               output_tokens, cost_micro_usd, taste, outcome, created_at)
         select $1, id, user_id, kind, provider, model, 10, 2, 1, taste, 'ok', created_at
           from ai_usage where id = $2",
    )
    .bind(Uuid::now_v7())
    .bind(a)
    .execute(&pool)
    .await
    .unwrap();
    row(
        &pool,
        Some(s.user_id),
        "draft",
        old,
        "ok",
        (50, 5),
        None,
        true,
    )
    .await;
    row(&pool, None, "ask", old, "timeout", (0, 0), None, false).await;
    let young = row(
        &pool,
        Some(s.user_id),
        "ask",
        kept,
        "ok",
        (1, 1),
        Some(1),
        true,
    )
    .await;

    assert_eq!(
        retire_old(&pool).await.unwrap(),
        4,
        "every row past the cutoff"
    );
    let left: Vec<Uuid> = sqlx::query_scalar("select id from ai_usage")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(left, vec![young], "a row inside the twelve months stays");

    let month = old.date().replace_day(1).unwrap();
    let totals: Vec<Total> = sqlx::query_as(
        "select month, kind, taste, outcome, calls, actions, input_tokens,
                    output_tokens, cost_micro_usd, unpriced_calls
               from ai_usage_monthly order by kind",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    assert_eq!(
        totals,
        vec![
            (
                month,
                "ask".into(),
                false,
                "timeout".into(),
                1,
                1,
                0,
                0,
                0,
                1
            ),
            (
                month,
                "draft".into(),
                true,
                "ok".into(),
                3,
                2,
                160,
                27,
                8,
                1
            ),
        ]
    );
    // Nothing in a total names anybody.
    let columns: Vec<String> = sqlx::query_scalar(
        "select column_name::text from information_schema.columns
          where table_name = 'ai_usage_monthly' order by ordinal_position",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    for who in ["user_id", "inventory_id"] {
        assert!(!columns.iter().any(|c| c == who), "{who} in {columns:?}");
    }
    assert_eq!(
        retire_old(&pool).await.unwrap(),
        0,
        "a second run finds nothing"
    );
    assert_eq!(
        count(&pool, "select sum(calls)::bigint from ai_usage_monthly").await,
        4,
        "and adds nothing"
    );
}

/// **MUST-RUN (privacy).** Deleting an account takes its id off the AI ledger: no row names it
/// any more, the rows themselves stay (they are what the instance spent), and another account's
/// rows are untouched.
/// Since the plans' `spender` column is gone (0027), `forget_account` and the foreign key's
/// `on delete set null` clear the same column; this holds the outcome both promise.
/// Mutation: `delete from ai_usage where user_id = $1` in `forget_account` -> "the spend record is
/// kept" fails.
#[sqlx::test]
async fn a_deleted_account_leaves_no_id_on_the_ledger(pool: PgPool) {
    let app = App::new(pool.clone());
    let keeper = bootstrap(&app).await;
    let gone = direct_member(&pool, keeper.inventory_id, "gone@example.com", "editor").await;
    let now = OffsetDateTime::now_utc();
    for kind in ["draft", "ask"] {
        row(
            &pool,
            Some(gone.user_id),
            kind,
            now,
            "ok",
            (1, 1),
            Some(1),
            true,
        )
        .await;
    }
    let kept = row(
        &pool,
        Some(keeper.user_id),
        "draft",
        now,
        "ok",
        (1, 1),
        Some(1),
        true,
    )
    .await;

    app.delete_with("/me", &gone.token, json!({ "password": "correct horse" }))
        .await
        .expect(StatusCode::NO_CONTENT);

    assert_eq!(
        count(
            &pool,
            &format!(
                "select count(*) from ai_usage where user_id = '{}'",
                gone.user_id
            )
        )
        .await,
        0,
        "nothing names the deleted account"
    );
    assert_eq!(
        count(&pool, "select count(*) from ai_usage").await,
        3,
        "the spend record is kept"
    );
    let owner: Option<Uuid> = sqlx::query_scalar("select user_id from ai_usage where id = $1")
        .bind(kept)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        owner,
        Some(keeper.user_id),
        "another account's rows are untouched"
    );
}
