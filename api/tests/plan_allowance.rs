//! A plan's AI allowance: counted from the ledger per customer, paused when spent, Home seats by
//! spending, the taste only where no plan covers, and plan_expired after a lapse.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};
use taldro::plan::key::{Ai, Claims, Plan};
use taldro::plan::testing::TestSigner;
use time::Duration;
use time::format_description::well_known::Rfc3339;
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

/// One seat, `per_seat` actions a month, pooled: the smallest Teams key.
fn small_teams(signer: &TestSigner, per_seat: u32) -> Claims {
    let mut c = signer.claims(Plan::Teams);
    c.seats = 1;
    c.ai = Some(Ai {
        per_seat,
        pooled: true,
        gateway: true,
    });
    c
}

async fn count(pool: &PgPool, sql: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .fetch_one(pool)
        .await
        .unwrap()
}

fn reason(res: &Resp) -> Value {
    res.json()["error"]["details"]["reason"].clone()
}

/// A plan spends its allowance and then pauses until the next period, named in the refusal; the
/// rows are the plan's, attributed at reservation, and not one is a taste row.
/// Mutation: attribute the row to the key id instead of the customer (`plan_subject = jti`) ->
/// the third draft is admitted (the walk counts nothing under the `sub`).
#[sqlx::test]
async fn a_plan_spends_its_allowance_and_then_pauses(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let claims = small_teams(&signer, 2);
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    for _ in 0..2 {
        draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    }
    let res = draft(&app, &s, s.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(reason(&res), "plan_allowance_used");
    let next = taldro::plan::period::add_months(claims.nbf, 1)
        .format(&Rfc3339)
        .unwrap();
    assert_eq!(res.json()["error"]["details"]["resets_at"], next.as_str());
    assert_eq!(app.ai().calls(), 2, "the third never reached the provider");
    assert_eq!(
        count(&pool, "select count(*) from ai_usage where taste").await,
        0
    );
    let attributed: i64 = sqlx::query_scalar(
        "select count(*) from ai_usage where plan_subject = $1 and plan_key_id = $2 and plan_period_start = $3",
    )
    .bind(&claims.sub)
    .bind(&claims.jti)
    .bind(claims.nbf)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(attributed, 2);
}

/// A plan action the provider may have billed is spent (#293): two timeouts use a two-action
/// allowance, and the refusal comes before the provider is dialled again.
/// MUST-RUN mutation: add `and outcome = 'ok'` to the grouped count in `charge::account` -> the
/// third draft reaches the provider, answers 502, and the `FORBIDDEN` assertion fails. The
/// grouped count is the plan's only counter.
#[sqlx::test]
async fn timeouts_spend_a_plan_action_like_any_other(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &small_teams(&signer, 2)).await;
    app.ai().fail_timeout();
    for _ in 0..2 {
        draft(&app, &s, s.inventory_id)
            .await
            .expect(StatusCode::BAD_GATEWAY);
    }
    let res = draft(&app, &s, s.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(reason(&res), "plan_allowance_used");
    assert_eq!(app.ai().calls(), 2);
}

/// A request the provider refused was never billed: its row is deleted and its action is not
/// spent.
/// Mutation: `AiError::Refused { .. } => keep_unknown(...)` in `settle_failure` -> the two
/// successful drafts after it meet a spent allowance.
#[sqlx::test]
async fn a_refused_request_hands_the_plan_action_back(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &small_teams(&signer, 2)).await;
    app.ai().fail_refused("no");
    for _ in 0..2 {
        draft(&app, &s, s.inventory_id)
            .await
            .expect(StatusCode::BAD_GATEWAY);
    }
    app.ai().succeed();
    for _ in 0..2 {
        draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    }
}

/// Two calls cannot both spend a plan's last action: the reservation takes its customer's lock.
/// The test holds that lock, fires a draft, waits for it to queue, spends the allowance itself
/// and commits; the draft then counts under the lock and is refused.
/// MUST-RUN mutation: delete `lock_subject` from `reserve_on_plan` -> nothing queues and
/// `wait_until_lock_blocked` panics. Without it both would read the last action free.
#[sqlx::test]
async fn two_calls_cannot_both_spend_a_plans_last_action(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let claims = small_teams(&signer, 2);
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    let mut tx = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(&claims.sub)
        .execute(&mut *tx)
        .await
        .unwrap();
    let (router, state, ai, token, inv) = (
        app.router.clone(),
        app.state.clone(),
        app.ai.clone(),
        s.token.clone(),
        s.inventory_id,
    );
    let request = tokio::spawn(async move {
        let app = App {
            router,
            state,
            mail: None,
            ai,
        };
        draft(
            &app,
            &Session {
                token,
                user_id: Uuid::nil(),
                inventory_id: inv,
                email: String::new(),
            },
            inv,
        )
        .await
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    for _ in 0..2 {
        sqlx::query(
            "insert into ai_usage (id, action_id, user_id, spender, kind, provider, model, taste,
                                   plan_subject, plan_key_id, plan_period_start)
             values ($1, $1, $2, $2, 'draft', 'fake', 'fake-vision', false, $3, $4, $5)",
        )
        .bind(Uuid::now_v7())
        .bind(s.user_id)
        .bind(&claims.sub)
        .bind(&claims.jti)
        .bind(claims.nbf)
        .execute(&mut *tx)
        .await
        .unwrap();
    }
    tx.commit().await.unwrap();
    let res = request.await.unwrap();
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(reason(&res), "plan_allowance_used");
}

/// A lapsed plan stops AI with its expiry, and does not fall to the taste.
/// MUST-RUN mutation: `Cover::Expired { .. } => Charge::Free` in `charge::choose` -> the confirmed
/// owner gets a taste action, 200, and the `FORBIDDEN` assertion fails. `choose` is the only
/// place a lapse is turned into a refusal.
#[sqlx::test]
async fn a_lapsed_plan_stops_ai_and_spends_no_taste(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let claims = plan::lapsed(signer.claims(Plan::Teams));
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    let res = draft(&app, &s, s.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(reason(&res), "plan_expired");
    assert_eq!(
        res.json()["error"]["details"]["expired_at"],
        claims.exp.format(&Rfc3339).unwrap().as_str()
    );
    assert_eq!(count(&pool, "select count(*) from ai_usage").await, 0);
    assert_eq!(app.ai().calls(), 0);
}

/// A Home seat is taken by spending: on a one-seat plan the first person to use AI this period
/// holds it, and the second is refused -- while the first goes on.
/// MUST-RUN mutation: delete the seat check in `reserve_on_plan` -> B's draft answers 200 (B's
/// own bucket has 100). The seat check is the only thing that counts people.
#[sqlx::test]
async fn the_second_person_on_a_one_seat_home_plan_is_refused(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let b = direct_member(&pool, a.inventory_id, "b@example.com", "editor").await;
    plan::hold(&pool, &signer, a.user_id, &signer.claims(Plan::Home)).await;
    draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);
    let res = draft(&app, &b, a.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_seats_used", "seats": 1, "used": 1 })
    );
    draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);
}

/// A viewer may ask, and a question spends like a photograph: on a one-seat Home plan the viewer
/// who asks first holds the seat.
/// MUST-RUN mutation: reserve an ask outside the plan (charge it to the taste) -> the owner's
/// draft answers 200.
#[sqlx::test]
async fn a_viewer_asking_takes_a_home_seat(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let c = direct_member(&pool, a.inventory_id, "c@example.com", "viewer").await;
    plan::hold(&pool, &signer, a.user_id, &signer.claims(Plan::Home)).await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    app.post(
        &format!("/inventories/{}/ai/ask", a.inventory_id),
        &c.token,
        json!({ "question": "where is the drill?" }),
    )
    .await
    .expect(StatusCode::OK);
    app.ai().succeed();
    let res = draft(&app, &a, a.inventory_id).await;
    assert_eq!(reason(&res), "plan_seats_used");
}

/// Two Home buyers sharing an inventory each spend their own allowance, in their own customer's
/// rows.
/// Mutation: always charge the covering plan -> B is the second seat of A's plan: 403.
#[sqlx::test]
async fn two_home_buyers_sharing_an_inventory_each_spend_their_own(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let b = direct_member(&pool, a.inventory_id, "b@example.com", "owner").await;
    let mut a_home = signer.claims(Plan::Home);
    a_home.ai = Some(Ai {
        per_seat: 2,
        pooled: false,
        gateway: true,
    });
    let mut b_home = signer.claims(Plan::Home);
    b_home.ai = Some(Ai {
        per_seat: 2,
        pooled: false,
        gateway: true,
    });
    plan::hold(&pool, &signer, a.user_id, &a_home).await;
    plan::hold(&pool, &signer, b.user_id, &b_home).await;
    for _ in 0..2 {
        draft(&app, &a, a.inventory_id).await.expect(StatusCode::OK);
    }
    assert_eq!(
        reason(&draft(&app, &a, a.inventory_id).await),
        "plan_allowance_used"
    );
    draft(&app, &b, a.inventory_id).await.expect(StatusCode::OK);
    let by_customer: Vec<(String, i64)> = sqlx::query_as(
        "select plan_subject, count(*) from ai_usage group by plan_subject order by count(*) desc",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    assert_eq!(by_customer, vec![(a_home.sub, 2), (b_home.sub, 1)]);
}

/// A plan sold without AI says so, and spends nothing.
/// Mutation: fall to the taste for `ai: None` -> 200.
#[sqlx::test]
async fn a_plan_without_ai_answers_plan_no_ai(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let mut claims = signer.claims(Plan::Teams);
    claims.ai = None;
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    let res = draft(&app, &s, s.inventory_id).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(reason(&res), "plan_no_ai");
    assert_eq!(count(&pool, "select count(*) from ai_usage").await, 0);
}

/// An unbounded pool (Enterprise, pooled, no seat count) counts nothing and never pauses -- the
/// shape of the keys that replace the unlimited list -- yet every row is still attributed.
/// Mutation: treat `period::grant == None` as zero -> the first draft is refused.
#[sqlx::test]
async fn an_unbounded_plan_never_pauses_and_is_still_attributed(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let claims = signer.claims(Plan::Enterprise);
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    for _ in 0..30 {
        draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    }
    let attributed: i64 =
        sqlx::query_scalar("select count(*) from ai_usage where plan_subject = $1 and not taste")
            .bind(&claims.sub)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(attributed, 30, "past the taste's 25, and not one taste row");
}

/// Where no plan covers, AI is the taste, whatever the actor holds elsewhere; and an `all`
/// server counts no plan at all.
/// Mutation: in `choose`, charge the actor's own strongest claim when nothing covers -> B's row
/// is not a taste row.
#[sqlx::test]
async fn an_uncovered_inventory_is_the_taste_and_all_counts_nothing(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let a = bootstrap(&app).await;
    let b = direct_member(&pool, a.inventory_id, "b@example.com", "editor").await;
    plan::hold(&pool, &signer, b.user_id, &signer.claims(Plan::Teams)).await;
    draft(&app, &b, a.inventory_id).await.expect(StatusCode::OK);
    assert_eq!(
        count(&pool, "select count(*) from ai_usage where taste").await,
        1,
        "A's inventory is covered by nothing A's owners hold: B's Teams does not reach it"
    );

    let all = App::with_ai_config(
        pool.clone(),
        plan::trusting(Config::for_tests_with_ai(), &signer),
    );
    plan::hold(&pool, &signer, a.user_id, &small_teams(&signer, 1)).await;
    for _ in 0..3 {
        draft(&all, &a, a.inventory_id).await.expect(StatusCode::OK);
    }
    assert_eq!(
        count(
            &pool,
            "select count(*) from ai_usage where plan_subject is null and not taste"
        )
        .await,
        3,
        "an `all` server pays its own bill and counts no plan"
    );
}

/// The allowance rolls over: two months into a monthly plan with nothing spent, 2 + 2 roll into
/// the third month's 2.
/// Mutation: `VALID_PERIODS = 1` -> the third draft is refused.
#[sqlx::test]
async fn unused_actions_roll_into_the_next_periods(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let mut claims = small_teams(&signer, 2);
    claims.nbf -= Duration::days(60);
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    for _ in 0..6 {
        draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    }
    assert_eq!(
        reason(&draft(&app, &s, s.inventory_id).await),
        "plan_allowance_used"
    );
}

/// A claim of `claims` for `user_id`, released at once: the row a customer's earlier key leaves
/// behind. Live rows are one per customer, so an earlier key can only be here as a released one.
async fn held_and_released(pool: &PgPool, signer: &TestSigner, user_id: Uuid, claims: &Claims) {
    plan::hold(pool, signer, user_id, claims).await;
    sqlx::query("update plan_claims set released_at = now() where key_id = $1")
        .bind(&claims.jti)
        .execute(pool)
        .await
        .unwrap();
}

/// **PR 2's first open edge, end to end.** The walk counts periods, not months, so a chain with a
/// hole in it would slide the periods before the hole into the window after it: this customer's
/// first key ran three months and lapsed, and its six unspent actions must NOT be waiting when
/// they come back seven months later. Two actions this period, and then the plan pauses.
/// MUST-RUN mutation: `unbroken` returning its whole argument -> eight drafts are admitted and
/// the third is a 200.
#[sqlx::test]
async fn a_lapse_ends_the_rollover(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let mut old = small_teams(&signer, 2);
    old.nbf -= Duration::days(300);
    old.exp = old.nbf + Duration::days(90);
    let mut now_key = small_teams(&signer, 2);
    // The same customer: attribution and the chain are by `sub`, which survives a renewal.
    now_key.sub.clone_from(&old.sub);
    held_and_released(&pool, &signer, s.user_id, &old).await;
    plan::hold(&pool, &signer, s.user_id, &now_key).await;
    for _ in 0..2 {
        draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    }
    assert_eq!(
        reason(&draft(&app, &s, s.inventory_id).await),
        "plan_allowance_used",
        "a lapsed term's unspent actions do not wait seven months for the customer"
    );
}

/// Inside an inventory, `/me/ai` answers what pays there: the plan, its allowance for the
/// caller's bucket, and on a Home plan the caller's seat. After one draft both move.
/// Mutation: report the plan's grant as `remaining` -> the second `remaining` reads 5, not 4.
#[sqlx::test]
async fn me_ai_reports_a_plans_allowance_and_the_seat(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let mut claims = signer.claims(Plan::Home);
    claims.seats = 2;
    claims.ai = Some(Ai {
        per_seat: 5,
        pooled: false,
        gateway: true,
    });
    plan::hold(&pool, &signer, s.user_id, &claims).await;
    let path = format!("/me/ai?inventory={}", s.inventory_id);
    let before = app.get(&path, &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(before["plan"], "home");
    assert_eq!(before["plan_status"], "active");
    assert_eq!(before["taste_remaining"], Value::Null);
    assert_eq!(before["allowance"]["remaining"], 5);
    assert_eq!(before["allowance"]["granted"], 5);
    assert_eq!(before["allowance"]["rolled_over"], 0);
    assert_eq!(before["allowance"]["pooled"], false);
    assert_eq!(before["seat"], json!({ "held": false, "of": 2, "used": 0 }));
    draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    let after = app.get(&path, &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(after["allowance"]["remaining"], 4);
    assert_eq!(after["seat"], json!({ "held": true, "of": 2, "used": 1 }));
}

/// A lapsed plan is shown as lapsed, with no taste counter that the next action would refuse.
/// Mutation: answer `Charge::Expired` with the taste counter -> `taste_remaining` reads 25.
#[sqlx::test]
async fn me_ai_on_a_lapsed_plan_says_lapsed_and_offers_no_taste(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    plan::hold(
        &pool,
        &signer,
        s.user_id,
        &plan::lapsed(signer.claims(Plan::Teams)),
    )
    .await;
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "free");
    assert_eq!(mine["plan_status"], "lapsed");
    assert_eq!(mine["taste_remaining"], Value::Null);
    assert_eq!(mine["allowance"], Value::Null);
}

/// An unbounded plan has no counter: `remaining` is null -- "no counter", never "none left".
/// Mutation: `remaining: Some(0)` for an unbounded pool -> the assertion reads 0.
#[sqlx::test]
async fn an_unbounded_plan_shows_no_counter(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Enterprise)).await;
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "enterprise");
    assert_eq!(mine["allowance"]["remaining"], Value::Null);
    assert!(mine["allowance"]["period_start"].is_string());
}

/// **The contract note of web PR D, both shapes.** `ai: null` means ONE thing -- this key sells no
/// AI ("not included") -- so an Enterprise key with an unbounded pool must render `ai` PRESENT
/// with no numbers in it, which is what a client words as "AI actions are not counted on this
/// plan". `resets_at` is null too: nothing is counted, so nothing resets.
/// MUST-RUN mutation: `let Some(_) = period::grant(&v.claims) else { return Ok((None, [])) }` at
/// the top of `plan_ai` (an unbounded pool read as "no AI") -> the unbounded key's `ai` is null
/// and the two shapes become one.
#[sqlx::test]
async fn me_plan_tells_an_unbounded_pool_from_a_key_sold_without_ai(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    let unbounded = signer.claims(Plan::Enterprise);
    assert_eq!(unbounded.seats, 0, "an unbounded pool: seats 0, pooled");
    plan::hold(&pool, &signer, s.user_id, &unbounded).await;
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_ne!(mine["ai"], Value::Null, "present, with nothing to count");
    assert_eq!(mine["ai"]["pooled"], true);
    assert_eq!(mine["ai"]["per_seat"], 1);
    assert_eq!(mine["ai"]["remaining"], Value::Null);
    assert_eq!(mine["ai"]["granted"], Value::Null);
    assert_eq!(mine["ai"]["rolled_over"], Value::Null);
    assert_eq!(
        mine["ai"]["resets_at"],
        Value::Null,
        "nothing is counted here, so nothing resets"
    );
    assert!(mine["ai"]["period_start"].is_string());

    let other = direct_member(&pool, s.inventory_id, "noai@example.com", "editor").await;
    let mut sold_without_ai = signer.claims(Plan::Enterprise);
    sold_without_ai.ai = None;
    let inv = create_inventory(&app, &other, "theirs").await;
    plan::hold(&pool, &signer, other.user_id, &sold_without_ai).await;
    let theirs = app
        .get("/me/plan", &other.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(theirs["plan"], "enterprise");
    assert_eq!(
        theirs["ai"],
        Value::Null,
        "`ai: null` is reserved for a key that sells none"
    );
    let res = app
        .post(
            &format!("/inventories/{inv}/ai/draft"),
            &other.token,
            photo(),
        )
        .await;
    assert_eq!(reason(&res), "plan_no_ai");
}

/// `/me/plan` carries the plan's AI and, on Home, the people using AI this period.
/// Mutation: keep `SeatCount::AiUsers => 0` -> `seats.used` reads 0.
#[sqlx::test]
async fn me_plan_reports_the_ai_and_the_home_seats(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(pool.clone(), taste_with(&signer));
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Home)).await;
    draft(&app, &s, s.inventory_id).await.expect(StatusCode::OK);
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine["seats"],
        json!({ "of": 1, "used": 1, "counts": "ai_users" })
    );
    assert_eq!(mine["ai"]["per_seat"], 100);
    assert_eq!(mine["ai"]["period"], "month");
    assert_eq!(mine["ai"]["remaining"], 99);
}

/// On an `all` server the plan still names itself, and no AI is counted.
/// Mutation: fill `ai` whatever the access -> `ai` is not null.
#[sqlx::test]
async fn an_all_server_counts_no_plan_ai(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_ai_config(
        pool.clone(),
        plan::trusting(Config::for_tests_with_ai(), &signer),
    );
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Teams)).await;
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "teams");
    assert_eq!(mine["ai"], Value::Null);
    let ai = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(ai["plan"], "teams");
    assert_eq!(ai["allowance"], Value::Null);
}
