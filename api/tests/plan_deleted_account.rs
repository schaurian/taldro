//! A Home seat and its allowance outlive the account that spent them (#349).
//!
//! `ai_usage.user_id` is `on delete set null` (migration 0006) and `plan_claims.user_id` is
//! `on delete cascade` (0011), so deleting an account anonymised what it had spent AND freed the
//! key it had redeemed. Counting a per-person bucket by `user_id` therefore made "spend the month,
//! delete the account, redeem the same key again" a way to buy one month and use two. The ledger
//! names a `spender` instead (0015), which has no row behind it to delete, so a deleted account
//! behaves exactly like a REMOVED member: it keeps the seat it sat in for the period it spent in,
//! and hands it back at the period boundary like everybody else.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};
use taldro::plan::key::{Ai, Claims, Plan};
use taldro::plan::testing::TestSigner;
use time::Duration;
use uuid::Uuid;

fn taste_with(signer: &TestSigner) -> Config {
    let mut config = plan::trusting(Config::for_tests_with_ai(), signer);
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 25;
    ai.taste_daily_cap = 500;
    // The per-minute brakes are not what these tests are about.
    ai.drafts_per_min = 1000;
    ai.asks_per_min = 1000;
    config
}

fn photo() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

async fn draft(app: &App, s: &Session, inventory_id: Uuid) -> Resp {
    app.post(
        &format!("/inventories/{inventory_id}/ai/draft"),
        &s.token,
        photo(),
    )
    .await
}

async fn redeem(app: &App, s: &Session, key: &str) -> Resp {
    app.post("/me/plan/redeem", &s.token, json!({ "key": key }))
        .await
}

/// An account of its own, registered openly: it owns a `Home` inventory of its own and is a
/// member of nothing else.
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

/// `DELETE /me`, the real route: the account, its claim and its sessions go, and its ledger rows
/// stay with `user_id` null. Refused for the last owner of an inventory, which is why every
/// account that deletes itself here shares its inventory with somebody.
async fn delete_account(app: &App, s: &Session) -> Resp {
    app.delete_with("/me", &s.token, json!({ "password": "correct horse" }))
        .await
}

/// One seat, one action a month, and a period BEHIND the current one.
///
/// `TestSigner::claims` starts ten days ago; thirty days further back puts `now` in the term's
/// second period, so [`turn_the_period`] has somewhere to move the ledger to.
fn one_seat_home(signer: &TestSigner) -> Claims {
    let mut c = signer.claims(Plan::Home);
    c.seats = 1;
    c.ai = Some(Ai {
        per_seat: 1,
        pooled: false,
        gateway: true,
    });
    c.nbf -= Duration::days(30);
    c
}

/// The start of the period `now` falls in: the term's second, for [`one_seat_home`]'s dates.
fn this_period(claims: &Claims) -> time::OffsetDateTime {
    taldro::plan::period::add_months(claims.nbf, 1)
}

/// A period boundary, crossed the only way these tests can cross one. Nothing here can move the
/// clock, so the LEDGER moves back a period instead, which is the same statement: every action
/// this customer has spent belongs to the period before the one `now` is in.
async fn turn_the_period(pool: &PgPool, claims: &Claims) {
    sqlx::query("update ai_usage set plan_period_start = $1 where plan_subject = $2")
        .bind(claims.nbf)
        .bind(&claims.sub)
        .execute(pool)
        .await
        .unwrap();
}

#[track_caller]
fn seats_used(res: &Resp, seats: u64, used: u64) {
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden", "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_seats_used", "seats": seats, "used": used }),
        "{}",
        res.text()
    );
}

/// **The adversary's reproduction (#349).** A Home key of one seat and one action a month: A
/// redeems it, spends the month, and deletes its account. The claim cascades, so B may redeem the
/// very same key -- that is intended, the customer bought the key and not the account -- but the
/// seat and the action A spent are NOT handed back inside the period: B is refused with
/// `plan_seats_used`, and `GET /me/plan` shows the one seat held. At the next period boundary B
/// spends like anyone else.
///
/// MUST-RUN mutation (a): `bucket` and `seat_holders` reading `user_id` instead of `spender` ->
/// A's anonymised row names nobody, B's draft answers 200 and the `FORBIDDEN` assertion fails.
/// MUST-RUN mutation (b): drop `spender` from the insert in `reserve_on_plan` -> the same 200
/// (with the constraint of 0015 in place, A's own draft fails first).
#[sqlx::test]
async fn a_home_seat_and_its_allowance_outlive_the_account_that_spent_them(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    // `DELETE /me` refuses the last owner of an inventory, so A shares its own with somebody who
    // holds no plan and spends nothing.
    direct_member(&pool, a.inventory_id, "keeper@example.com", "owner").await;
    let claims = one_seat_home(&signer);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);

    delete_account(&app, &a)
        .await
        .expect(StatusCode::NO_CONTENT);
    let row: (Option<Uuid>, Option<Uuid>) =
        sqlx::query_as("select user_id, spender from ai_usage where id = action_id")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        row,
        (None, Some(a.user_id)),
        "the deletion anonymises who did it and keeps who spent it"
    );
    assert_eq!(
        count(&pool, "select count(*) from plan_claims").await,
        0,
        "the claim cascaded with the account"
    );

    let b = register(&app, "b@example.com").await;
    redeem(&app, &b, &key).await.expect(StatusCode::OK);
    let res = draft(&app, &b, b.inventory_id).await;
    seats_used(&res, 1, 1);
    assert_eq!(app.ai().calls(), 1, "B's draft never reached the provider");

    let mine = app
        .get("/me/plan", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine["seats"],
        json!({ "of": 1, "used": 1, "counts": "ai_users" }),
        "the seat A sat in is held for the rest of the period, by nobody B can name"
    );
    assert_eq!(
        mine["ai"]["remaining"], 1,
        "B's own bucket is untouched -- it is the seat that is full, not the allowance"
    );

    turn_the_period(&pool, &claims).await;
    draft(&app, &b, b.inventory_id).await.expect(StatusCode::OK);
    assert_eq!(app.ai().calls(), 2, "a new period, a free seat");
}

/// The co-owner's variant: two seats, the buyer and a co-owner in one of the buyer's inventories,
/// each spending. The co-owner deletes their account, registers again and is invited back -- and
/// the seat they were sitting in is still theirs for this period, so the new account is refused.
/// Without this the spare seat of every Home plan could be refilled by anyone who could delete and
/// register, on somebody else's plan.
/// Mutation: as (a) above -- `seat_holders` over `user_id` -> C's returning account answers 200.
#[sqlx::test]
async fn a_co_owner_cannot_refill_a_seat_by_deleting_their_account(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let mut claims = signer.claims(Plan::Home);
    claims.seats = 2;
    claims.ai = Some(Ai {
        per_seat: 5,
        pooled: false,
        gateway: true,
    });
    redeem(&app, &a, &signer.sign(&claims))
        .await
        .expect(StatusCode::OK);
    // C owns nothing of their own, so `DELETE /me` accepts them.
    let c = direct_member(&pool, a.inventory_id, "c@example.com", "editor").await;
    draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);
    draft(&app, &c, a.inventory_id).await.expect(StatusCode::OK);

    delete_account(&app, &c)
        .await
        .expect(StatusCode::NO_CONTENT);
    let c2 = register(&app, "c2@example.com").await;
    let code = invite(&app, &a, a.inventory_id, "editor").await;
    app.post(&format!("/invites/{code}/accept"), &c2.token, json!({}))
        .await
        .expect(StatusCode::OK);
    seats_used(&draft(&app, &c2, a.inventory_id).await, 2, 2);
    assert_eq!(app.ai().calls(), 2, "the third never reached the provider");

    let buyer = app
        .get("/me/plan", &a.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        buyer["seats"],
        json!({ "of": 2, "used": 2, "counts": "ai_users" }),
        "the buyer sees both seats taken, one of them by an account that is gone"
    );
}

/// A Teams pool is untouched by the rule: it was always one bucket for the customer, counted over
/// every row whoever wrote it, and its seats are members, not spenders. So the account that spent
/// half the month's pool deletes itself, the next account redeems the same key, spends the other
/// half and is refused only when the POOL is used -- never for a seat.
/// Mutation: `bucket` counting a pooled row only when `spender == Some(user)` (the per-person rule
/// leaking into the pool) -> B's `remaining` reads 2 and B's second draft answers 200.
#[sqlx::test]
async fn a_teams_pool_counts_a_deleted_accounts_spend_and_frees_no_seat(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    direct_member(&pool, a.inventory_id, "keeper@example.com", "owner").await;
    let mut claims = signer.claims(Plan::Teams);
    claims.seats = 2;
    claims.ai = Some(Ai {
        per_seat: 1,
        pooled: true,
        gateway: true,
    });
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);

    delete_account(&app, &a)
        .await
        .expect(StatusCode::NO_CONTENT);
    let b = register(&app, "b@example.com").await;
    redeem(&app, &b, &key).await.expect(StatusCode::OK);
    let mine = app
        .get("/me/plan", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine["ai"]["remaining"], 1,
        "the pool still carries what the deleted account spent"
    );
    draft(&app, &b, b.inventory_id).await.expect(StatusCode::OK);
    let res = draft(&app, &b, b.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "plan_allowance_used",
        "{}",
        res.text()
    );
    assert_eq!(app.ai().calls(), 2);
}

/// **The backfill of migration 0015.** Rows written before it have a `user_id` and no `spender`,
/// and they are the rows every Home plan in flight when the API is upgraded consists of: if the
/// backfill did not attribute them, every one of those seats and every action spent in the current
/// period would be handed back by the deployment itself.
///
/// The only way to test a backfill is to be on the other side of it: this puts `ai_usage` back the
/// way 0013 left it, writes the row that version wrote, and runs 0015 exactly as the file ships
/// it -- which is what the deployment did.
/// MUST-RUN mutation (c): delete the `update ai_usage set spender = user_id ...` statement from
/// `0015_ai_usage_spender.sql` -> the migration's own constraint refuses to validate and the
/// `raw_sql` unwrap panics; with the constraint deleted too, the seat is free and the second
/// account's draft answers 200.
#[sqlx::test]
async fn the_backfill_gives_the_rows_that_predate_it_their_spender(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    direct_member(&pool, a.inventory_id, "keeper@example.com", "owner").await;
    let claims = one_seat_home(&signer);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);

    sqlx::query("alter table ai_usage drop column spender")
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query(
        "insert into ai_usage (id, action_id, user_id, kind, provider, model, taste, outcome,
                               plan_subject, plan_key_id, plan_period_start)
         values ($1, $1, $2, 'draft', 'fake', 'fake-vision', false, 'ok', $3, $4, $5)",
    )
    .bind(Uuid::now_v7())
    .bind(a.user_id)
    .bind(&claims.sub)
    .bind(&claims.jti)
    .bind(this_period(&claims))
    .execute(&pool)
    .await
    .unwrap();
    sqlx::raw_sql(include_str!("../migrations/0015_ai_usage_spender.sql"))
        .execute(&pool)
        .await
        .unwrap();
    let spender: Option<Uuid> = sqlx::query_scalar("select spender from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(spender, Some(a.user_id), "the backfill attributed the row");

    delete_account(&app, &a)
        .await
        .expect(StatusCode::NO_CONTENT);
    let b = register(&app, "b@example.com").await;
    redeem(&app, &b, &key).await.expect(StatusCode::OK);
    seats_used(&draft(&app, &b, b.inventory_id).await, 1, 1);
    assert_eq!(app.ai().calls(), 0, "no draft ever reached the provider");
}

async fn count(pool: &PgPool, sql: &str) -> i64 {
    sqlx::query_scalar(sql).fetch_one(pool).await.unwrap()
}
