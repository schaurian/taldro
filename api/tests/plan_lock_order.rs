//! One row-lock order in front of the customer's lock (#352).
//!
//! Every writer that takes a customer's lock (`plan::lock_subject`, class 3) takes the rows it will
//! touch under it FIRST: account row -> inventory row -> (invite row) -> class 3. The two that did
//! not were `ai::ledger::reserve_on_plan` and `inventories::invites::redeem`: their inserts take
//! FOR KEY SHARE on an account and an inventory through foreign keys, and they waited for those
//! rows while holding the customer's lock -- one edge of a three-way cycle with a members PATCH
//! (inventory row, then class 3) and a `DELETE /me` (account row, then inventory rows).
//!
//! Each test here holds one of those rows FOR UPDATE, as `DELETE /me` or `last_owner_guard` does,
//! starts the writer, waits until it queues, and asks from a third connection whether the
//! customer's lock is free. It must be: the writer is waiting for the row, not holding class 3.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::{Connection, PgPool};
use std::sync::Arc;
use taldro::config::{AiAccess, Config};
use taldro::plan::key::{Claims, Plan};
use taldro::plan::testing::TestSigner;
use uuid::Uuid;

const LOCK_WAIT: std::time::Duration = std::time::Duration::from_secs(60);

fn config(signer: &TestSigner) -> Config {
    let mut config = plan::trusting(Config::for_tests_with_ai(), signer);
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.drafts_per_min = 1000;
    ai.asks_per_min = 1000;
    config
}

/// A buyer on a Teams plan with AI, and the plan's claims.
async fn teams(app: &App, signer: &TestSigner) -> (Session, Claims) {
    let a = bootstrap(app).await;
    let claims = signer.claims(Plan::Teams);
    app.post(
        "/me/plan/redeem",
        &a.token,
        json!({ "key": signer.sign(&claims) }),
    )
    .await
    .expect(StatusCode::OK);
    (a, claims)
}

/// Whether the customer's lock is free right now, asked from a connection of its own.
async fn customer_lock_is_free(pool: &PgPool, sub: &str) -> bool {
    let mut conn = acquire(pool).await;
    let mut tx = conn.begin().await.unwrap();
    let free: bool = sqlx::query_scalar("select pg_try_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(sub)
        .fetch_one(&mut *tx)
        .await
        .unwrap();
    tx.rollback().await.unwrap();
    free
}

fn fire_draft(app: &Arc<App>, token: &str, inventory_id: Uuid) -> tokio::task::JoinHandle<Resp> {
    let (app, token) = (Arc::clone(app), token.to_owned());
    tokio::spawn(async move {
        app.post(
            &format!("/inventories/{inventory_id}/ai/draft"),
            &token,
            json!({ "image": { "base64": png_base64(), "mime": "image/png" } }),
        )
        .await
    })
}

fn fire_accept(app: &Arc<App>, token: &str, code: &str) -> tokio::task::JoinHandle<Resp> {
    let (app, token, code) = (Arc::clone(app), token.to_owned(), code.to_owned());
    tokio::spawn(async move {
        app.post(&format!("/invites/{code}/accept"), &token, json!({}))
            .await
    })
}

/// Holds `sql` (a `for update` of one row, bound to `id`) in a transaction of its own, starts the
/// writer, and answers whether the customer's lock was free while the writer queued on that row.
/// The writer is then let through and its response returned.
async fn while_holding(
    pool: &PgPool,
    sql: &str,
    id: Uuid,
    sub: &str,
    writer: impl FnOnce() -> tokio::task::JoinHandle<Resp>,
) -> (bool, Resp) {
    let mut conn = acquire(pool).await;
    let mut hold = conn.begin().await.unwrap();
    sqlx::query(sqlx::AssertSqlSafe(sql))
        .bind(id)
        .execute(&mut *hold)
        .await
        .unwrap();
    let task = writer();
    wait_until_lock_blocked(pool, LOCK_WAIT).await;
    let free = customer_lock_is_free(pool, sub).await;
    hold.commit().await.unwrap();
    (free, task.await.unwrap())
}

/// An open registration: an account that owns a `Home` of its own and is in nothing else.
async fn register(app: &App, email: &str) -> Session {
    let body = app
        .post_anon(
            "/auth/register",
            json!({ "email": email, "password": "correct horse", "display_name": email, "token_name": "test" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
        email: email.to_owned(),
    }
}

/// A reservation waiting for its account row -- held FOR UPDATE, as `DELETE /me` holds it -- holds
/// no customer's lock.
/// MUST-RUN mutation (a): drop the `users ... for key share` read in `reserve_on_plan` -> the
/// insert waits for the row under class 3 and `customer_lock_is_free` reads false.
#[sqlx::test]
async fn a_reservation_waiting_for_the_account_holds_no_customer_lock(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(App::with_ai_config(pool.clone(), config(&signer)));
    let (a, claims) = teams(&app, &signer).await;
    let (free, res) = while_holding(
        &pool,
        "select id from users where id = $1 for update",
        a.user_id,
        &claims.sub,
        || fire_draft(&app, &a.token, a.inventory_id),
    )
    .await;
    assert!(
        free,
        "the customer's lock is free while the reservation waits for the account"
    );
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
}

/// A reservation waiting for its inventory row -- held FOR UPDATE, as `last_owner_guard` holds it
/// before it asks for class 3 -- holds no customer's lock. Locking only the account row first
/// would leave exactly this edge.
/// MUST-RUN mutation (b): drop the `inventories ... for key share` read in `reserve_on_plan` ->
/// `customer_lock_is_free` reads false.
#[sqlx::test]
async fn a_reservation_waiting_for_the_inventory_holds_no_customer_lock(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(App::with_ai_config(pool.clone(), config(&signer)));
    let (a, claims) = teams(&app, &signer).await;
    let (free, res) = while_holding(
        &pool,
        "select id from inventories where id = $1 for update",
        a.inventory_id,
        &claims.sub,
        || fire_draft(&app, &a.token, a.inventory_id),
    )
    .await;
    assert!(
        free,
        "the customer's lock is free while the reservation waits for the inventory"
    );
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
}

/// An editor's invite accepted into a Teams inventory goes through the seat gate (class 3); while
/// the joining account's row is held, the accept waits for it without the customer's lock.
/// MUST-RUN mutation (c): drop the `users ... for key share` read in `invites::redeem` ->
/// `customer_lock_is_free` reads false.
#[sqlx::test]
async fn an_invite_waiting_for_the_account_holds_no_customer_lock(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(App::with_ai_config(pool.clone(), config(&signer)));
    let (a, claims) = teams(&app, &signer).await;
    let b = register(&app, "b@example.com").await;
    let code = invite(&app, &a, a.inventory_id, "editor").await;
    let (free, res) = while_holding(
        &pool,
        "select id from users where id = $1 for update",
        b.user_id,
        &claims.sub,
        || fire_accept(&app, &b.token, &code),
    )
    .await;
    assert!(
        free,
        "the customer's lock is free while the accept waits for the account"
    );
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
}

/// The same with the inventory row held, as a members PATCH holds it. The invite row is free
/// too: an inventory deletion holding the inventory row cascades into `invites`, so an accept
/// that held the invite row while it waited for the inventory closed a cycle of its own.
/// MUST-RUN mutation (d): drop the `inventories ... for key share` read in `invites::redeem` ->
/// `customer_lock_is_free` reads false (the invite row is then held too).
#[sqlx::test]
async fn an_invite_waiting_for_the_inventory_holds_no_customer_lock_and_no_invite(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(App::with_ai_config(pool.clone(), config(&signer)));
    let (a, claims) = teams(&app, &signer).await;
    let b = register(&app, "b@example.com").await;
    let code = invite(&app, &a, a.inventory_id, "editor").await;
    let mut conn = acquire(&pool).await;
    let mut hold = conn.begin().await.unwrap();
    sqlx::query("select id from inventories where id = $1 for update")
        .bind(a.inventory_id)
        .execute(&mut *hold)
        .await
        .unwrap();
    let task = fire_accept(&app, &b.token, &code);
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    assert!(
        customer_lock_is_free(&pool, &claims.sub).await,
        "the customer's lock is free while the accept waits for the inventory"
    );
    let invite_free: i64 = sqlx::query_scalar(
        "select count(*) from (select 1 from invites where code = $1 for update skip locked) s",
    )
    .bind(&code)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(
        invite_free, 1,
        "the invite row is not held while the accept waits"
    );
    hold.commit().await.unwrap();
    let res = task.await.unwrap();
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
}
