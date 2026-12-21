//! A Home seat and its allowance outlive the account that spent them (#349).
//!
//! `ai_usage.user_id` is `on delete set null` (migration 0006) and `plan_claims.user_id` is
//! `on delete cascade` (0011), so deleting an account anonymised what it had spent AND freed the
//! key it had redeemed. Counting a per-person bucket by `user_id` therefore made "spend the month,
//! delete the account, redeem the same key again" a way to buy one month and use two. The ledger
//! names a `spender` instead (0015), which has no row behind it to delete, so a deleted account
//! behaves exactly like a REMOVED member: it keeps the seat it sat in for the period it spent in,
//! and hands it back at the period boundary like everybody else.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::ledger::Kind;
use taldro::config::{AiAccess, Config};
use taldro::error::AppError;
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
    // An account that has allowed AI, as `bootstrap`'s has: these tests are about who pays.
    let user_id = Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap();
    grant_ai_consent(&app.state.pool, user_id).await;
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
    assert_eq!(row.0, None, "the deletion anonymises who did it");
    assert!(
        row.1.is_some_and(|spender| spender != a.user_id),
        "the deletion keeps that somebody spent it, under a name that is not the account's: {row:?}"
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

/// One seat and one action a month, paid by the YEAR: twelve actions for the person on day one,
/// and twelve for the whole key. `now` is `months` whole months into the term.
///
/// `TestSigner::claims` starts ten days ago. Thirty days more puts `now` in the second month (past
/// one month, at most 31 days, and short of two, at least 59); sixty more puts it in the third
/// (past 62, short of 89).
fn one_seat_home_yearly(signer: &TestSigner, months: u32) -> Claims {
    let mut c = signer.claims(Plan::Home);
    c.seats = 1;
    c.ai = Some(Ai {
        per_seat: 1,
        pooled: false,
        gateway: true,
    });
    c.period = taldro::plan::key::Period::Year;
    c.nbf -= Duration::days(30 * i64::from(months));
    c.exp = month(&c, 12);
    c
}

/// The start of the key's month `i`.
fn month(claims: &Claims, i: u32) -> time::OffsetDateTime {
    taldro::plan::period::add_months(claims.nbf, i)
}

/// Moves `who`'s rows -- or every row of the key -- into the key's month `i`: the clock cannot
/// move, so the ledger does, as in [`turn_the_period`].
async fn spent_in_month(pool: &PgPool, claims: &Claims, who: Option<Uuid>, i: u32) {
    sqlx::query(
        "update ai_usage set plan_period_start = $1
          where plan_subject = $2 and ($3::uuid is null or spender = $3)",
    )
    .bind(month(claims, i))
    .bind(&claims.sub)
    .bind(who)
    .execute(pool)
    .await
    .unwrap();
}

#[track_caller]
fn allowance_used(res: &Resp) {
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "plan_allowance_used",
        "{}",
        res.text()
    );
}

fn rfc3339(t: time::OffsetDateTime) -> String {
    t.format(&time::format_description::well_known::Rfc3339)
        .unwrap()
}

/// **The adversary's MEDIUM-1, on a yearly key.** A Home seat is held for the MONTH it was taken
/// in, on every key: A redeems a one-seat yearly key, drafts three times and deletes the account;
/// B redeems the same key and is refused `plan_seats_used` for the rest of this month -- and
/// spends next month, not a year later. What B spends from is the key's rest of the year, nine of
/// twelve: the seat frees monthly, the year does not start over. `GET /me/plan` and `GET /me/ai`
/// show the same seat and the same counter.
///
/// MUST-RUN mutation (M1): `seat_window` returning the whole slot (`if !slot.by_month` -> `if
/// true`) -> the row names the year's start, and B is still refused after the month turns.
#[sqlx::test]
async fn a_yearly_home_seat_frees_at_the_end_of_its_month(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    direct_member(&pool, a.inventory_id, "keeper@example.com", "owner").await;
    let claims = one_seat_home_yearly(&signer, 1);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    for _ in 0..3 {
        draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);
    }
    let attributed: Vec<time::OffsetDateTime> =
        sqlx::query_scalar("select distinct plan_period_start from ai_usage")
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(
        attributed,
        vec![month(&claims, 1)],
        "the row names the seat's month"
    );
    delete_account(&app, &a)
        .await
        .expect(StatusCode::NO_CONTENT);

    let b = register(&app, "b@example.com").await;
    redeem(&app, &b, &key).await.expect(StatusCode::OK);
    seats_used(&draft(&app, &b, b.inventory_id).await, 1, 1);
    assert_eq!(app.ai().calls(), 3, "B's draft never reached the provider");

    let plan = app
        .get("/me/plan", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        plan["seats"],
        json!({ "of": 1, "used": 1, "counts": "ai_users" })
    );
    assert_eq!(plan["ai"]["period"], "year");
    assert_eq!(
        plan["ai"]["period_start"],
        rfc3339(claims.nbf).as_str(),
        "the allowance's period is still the year: {plan}"
    );
    assert_eq!(plan["ai"]["period_end"], rfc3339(claims.exp).as_str());
    assert_eq!(
        (&plan["ai"]["granted"], &plan["ai"]["remaining"]),
        (&json!(12), &json!(9)),
        "B's year is what A left of the key's: {plan}"
    );
    let ai = app
        .get("/me/ai", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(ai["seat"], json!({ "held": false, "of": 1, "used": 1 }));
    assert_eq!(ai["allowance"]["remaining"], plan["ai"]["remaining"]);
    assert_eq!(ai["allowance"]["granted"], plan["ai"]["granted"]);
    assert_eq!(ai["allowance"]["period_end"], plan["ai"]["period_end"]);

    // The month turns: A's seat is free, and B spends from the key's rest of the year.
    spent_in_month(&pool, &claims, None, 0).await;
    draft(&app, &b, b.inventory_id).await.expect(StatusCode::OK);
    assert_eq!(app.ai().calls(), 4, "a new month, a free seat");
    let ai = app
        .get("/me/ai", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(ai["seat"], json!({ "held": true, "of": 1, "used": 1 }));
    assert_eq!(ai["allowance"]["remaining"], 8, "{ai}");
}

/// **Churn cannot mint years.** Three people pass through one yearly seat over three months, each
/// in the seat's own month; between them they spend exactly the key's year, twelve actions, and
/// the last of them is refused `plan_allowance_used` at twelve -- though each has a personal year
/// of twelve on paper. Nobody deletes anything: rotating through a freed seat is the whole trick.
///
/// MUST-RUN mutation (M5): drop the yearly cap in `allowance::balance` (`remaining = w.remaining`)
/// -> C drafts a third time and the total passes twelve.
#[sqlx::test]
async fn three_people_through_one_yearly_seat_share_its_year(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let holder = bootstrap(&app).await;
    let claims = one_seat_home_yearly(&signer, 2);
    redeem(&app, &holder, &signer.sign(&claims))
        .await
        .expect(StatusCode::OK);
    let inv = holder.inventory_id;
    let a = direct_member(&pool, inv, "a@example.com", "editor").await;
    let b = direct_member(&pool, inv, "b@example.com", "editor").await;
    let c = direct_member(&pool, inv, "c@example.com", "editor").await;

    for _ in 0..5 {
        draft(&app, &a, inv).await.expect(StatusCode::OK);
    }
    seats_used(&draft(&app, &b, inv).await, 1, 1);
    spent_in_month(&pool, &claims, Some(a.user_id), 0).await;
    for _ in 0..5 {
        draft(&app, &b, inv).await.expect(StatusCode::OK);
    }
    spent_in_month(&pool, &claims, Some(b.user_id), 1).await;

    let seen = app
        .get(&format!("/me/ai?inventory={inv}"), &c.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        seen["allowance"]["remaining"], 2,
        "C sees the key's rest of the year, not a year of their own: {seen}"
    );
    for _ in 0..2 {
        draft(&app, &c, inv).await.expect(StatusCode::OK);
    }
    allowance_used(&draft(&app, &c, inv).await);
    assert_eq!(
        app.ai().calls(),
        12,
        "one seat, one year: twelve actions in all"
    );
}

/// **Strategy point 3 holds:** "paying yearly unlocks the whole year's allowance at once". One
/// person on a fresh one-seat yearly key spends all twelve actions in the first month, and the
/// thirteenth is refused with the reason every spent allowance gives.
///
/// MUST-RUN mutation (M6): a monthly grant for a yearly per-person key (`Period::Year => 12` in
/// `period::grant` giving 1 when not pooled) -> the second draft is refused.
#[sqlx::test]
async fn a_yearly_home_key_unlocks_the_whole_year_on_day_one(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let claims = one_seat_home_yearly(&signer, 0);
    redeem(&app, &a, &signer.sign(&claims))
        .await
        .expect(StatusCode::OK);
    for n in 0..12 {
        let res = draft(&app, &a, a.inventory_id).await;
        assert_eq!(res.status, StatusCode::OK, "draft {n}: {}", res.text());
    }
    let res = draft(&app, &a, a.inventory_id).await;
    allowance_used(&res);
    assert_eq!(
        res.json()["error"]["details"]["resets_at"],
        Value::Null,
        "a year is the term's only period: nothing later grants"
    );
    assert_eq!(app.ai().calls(), 12);
}

/// **The adversary's LOW-1.** An account deleted while its AI action is being reserved -- after
/// the extractor let the bearer through, before the plan's reservation locks the account row --
/// has no session any more, and the answer is `401`, as the taste's reservation already says. The
/// ledger's insert would otherwise fail its foreign key and answer `500`. Driven through
/// `ledger::reserve` with an account id that has no row, in instance mode so a plan pays whoever
/// asks: nothing in the HTTP stack can pause between the extractor and the lock.
///
/// MUST-RUN mutation (M3): drop `.ok_or(AppError::Unauthorized)?` from the account-row lock in
/// `reserve_on_plan` -> the insert's foreign key fails and the error is not `Unauthorized`.
#[sqlx::test]
async fn an_account_deleted_mid_reservation_is_unauthorized_not_a_500(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let app = App::with_ai_config(
        pool.clone(),
        plan::instance(taste_with(&signer), &signer, &key),
    );
    let s = bootstrap(&app).await;
    // The instance's plan pays: a live account reserves on it.
    let ok = taldro::ai::ledger::reserve(&app.state, s.user_id, None, Kind::Draft).await;
    assert!(ok.is_ok(), "{ok:?}");
    let gone = Uuid::now_v7();
    let res = taldro::ai::ledger::reserve(&app.state, gone, None, Kind::Draft).await;
    assert!(
        matches!(res, Err(AppError::Unauthorized)),
        "a deleted account is unauthorized: {res:?}"
    );
    assert_eq!(
        count(&pool, "select count(*) from ai_usage").await,
        1,
        "and nothing was reserved for it"
    );
}

/// The same gap under `access = all`, where no plan and no taste is involved: the instance is
/// somebody's own and the reservation is one insert, whose foreign key turned an account deleted
/// between the extractor and the reservation into a `500`. It is `401` like the other two paths.
///
/// MUST-RUN mutation (M7): drop `.ok_or(AppError::Unauthorized)?` from the account-row lock in
/// the `access = all` branch of `ledger::reserve` -> the insert's foreign key fails and the error
/// is not `Unauthorized`.
#[sqlx::test]
async fn an_account_deleted_mid_reservation_under_access_all_is_unauthorized_not_a_500(
    pool: PgPool,
) {
    let app = App::with_ai_config(pool.clone(), Config::for_tests_with_ai());
    assert_eq!(
        app.state.ai().expect("ai on").0.access,
        AiAccess::All,
        "the branch under test"
    );
    let s = bootstrap(&app).await;
    let ok = taldro::ai::ledger::reserve(&app.state, s.user_id, None, Kind::Draft).await;
    assert!(ok.is_ok(), "{ok:?}");
    let gone = Uuid::now_v7();
    let res = taldro::ai::ledger::reserve(&app.state, gone, None, Kind::Draft).await;
    assert!(
        matches!(res, Err(AppError::Unauthorized)),
        "a deleted account is unauthorized: {res:?}"
    );
    assert_eq!(
        count(&pool, "select count(*) from ai_usage").await,
        1,
        "and nothing was reserved for it"
    );
}

/// **The adversary's LOW-3.** Migration 0015's check is what makes "every row that names an
/// account names a spender" true of the table and not only of today's inserts: a row with an
/// account and no spender is refused, SQLSTATE 23514.
///
/// MUST-RUN mutation (M4): delete the `add constraint ai_usage_spender_names_the_account`
/// statement from 0015 -> the insert succeeds.
#[sqlx::test]
async fn a_row_that_names_an_account_must_name_its_spender(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), Config::for_tests_with_ai());
    let a = bootstrap(&app).await;
    let err = sqlx::query(
        "insert into ai_usage (id, action_id, user_id, spender, kind, provider, model, taste,
                               outcome)
         values ($1, $1, $2, null, 'draft', 'fake', 'fake-vision', true, 'reserved')",
    )
    .bind(Uuid::now_v7())
    .bind(a.user_id)
    .execute(&pool)
    .await
    .expect_err("an account without a spender is refused");
    let db = err.as_database_error().expect("a database error");
    assert_eq!(db.code().as_deref(), Some("23514"), "{db}");
    assert_eq!(db.constraint(), Some("ai_usage_spender_names_the_account"));
}

async fn count(pool: &PgPool, sql: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .fetch_one(pool)
        .await
        .unwrap()
}
