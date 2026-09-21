//! Who may spend an AI action on a `taste` instance, and what happens when the answer is no.
//!
//! These are the money rules: a verified account gets a fixed number of AI actions for its
//! lifetime, the instance has a daily ceiling, and a named address is exempt until plan keys
//! exist. Every one of them is decided BEFORE a provider is dialled, and the one that can be
//! raced is proved against a lock rather than against a stopwatch.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::ledger::Kind;
use taldro::ai::provider::Usage;
use taldro::config::{AiAccess, Config};
use uuid::Uuid;

fn body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn taste(actions: u32, daily_cap: u32, unlimited: &[&str]) -> Config {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = actions;
    ai.taste_daily_cap = daily_cap;
    ai.unlimited_emails = unlimited.iter().map(|e| (*e).to_string()).collect();
    config
}

async fn outcome_of(pool: &PgPool, id: Uuid) -> String {
    sqlx::query_scalar::<_, String>("select outcome from ai_usage where id = $1")
        .bind(id)
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn taste_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage where taste")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The allowance is a lifetime one and it is counted from the ledger, so it cannot drift from what
/// was actually spent. The last refusal names the reason a client shows.
/// Mutation: compare `used > actions` instead of `used >= actions` -> the third draft succeeds and
/// `assert_eq!(res.status, StatusCode::FORBIDDEN, ...)` fails.
#[sqlx::test]
async fn a_taste_account_gets_its_actions_and_then_a_403(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2, 500, &[]));
    let s = bootstrap(&app).await;
    for _ in 0..2 {
        app.post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await
        .expect(StatusCode::OK);
    }
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
    assert_eq!(
        app.ai().calls(),
        2,
        "a refused request never reaches the provider"
    );
    assert_eq!(taste_rows(&pool).await, 2, "and never writes a row either");
}

/// The daily cap is the instance's, not the account's: a second account on a spent day is told
/// "not now", which is what 503 already means, rather than "not you".
/// Mutation: count the caller's rows instead of the instance's -> the second account's draft is a
/// 200 and `assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, ...)` fails.
#[sqlx::test]
async fn the_daily_cap_is_the_whole_instance_and_is_503_ai_busy(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(25, 1, &[]));
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        body(),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &other.token,
            body(),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
    assert_eq!(res.headers["retry-after"], "1");
    // Yesterday's rows are yesterday's: the cap is a UTC day, not a rolling window.
    sqlx::query("update ai_usage set created_at = now() - interval '2 days'")
        .execute(&pool)
        .await
        .unwrap();
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &other.token,
        body(),
    )
    .await
    .expect(StatusCode::OK);
}

/// An address on the unlimited list is exempt from both counters, and its rows carry `taste
/// false` -- so an exempt account never eats the ceiling the taste accounts share.
/// Mutation: write `taste = true` for an unlimited caller -> the `taste_rows` assertion reads 3.
#[sqlx::test]
async fn an_unlimited_address_spends_neither_counter(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(1, 1, &["owner@example.com"]));
    let s = bootstrap(&app).await;
    for _ in 0..3 {
        app.post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await
        .expect(StatusCode::OK);
    }
    assert_eq!(
        taste_rows(&pool).await,
        0,
        "no row of theirs counts against anything"
    );
    assert_eq!(
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
            .fetch_one(&pool)
            .await
            .unwrap(),
        3,
        "but every call is still in the ledger, because every call was still paid for"
    );
    // And the cap they did not spend is still there for somebody else.
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &other.token,
        body(),
    )
    .await
    .expect(StatusCode::OK);

    // **Finding 5.** An exempt address must still be a VERIFIED address. The rule is held by the
    // order of two statements in `ledger::reserve` and by nothing else, so it is asserted here:
    // exemption is "spend the operator's key freely", and an unconfirmed address has not yet
    // shown it belongs to anybody.
    // Mutation: swap the verified check and the `is_unlimited` line in `reserve` (so the exempt
    // branch returns before the check) -> this 403 reads 200 and `calls()` reads 5.
    let calls_before = app.ai().calls();
    unverify(&pool, s.user_id).await;
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "email_unverified");
    assert_eq!(
        app.ai().calls(),
        calls_before,
        "and the provider was never dialled"
    );
}

/// **MUST-RUN mutation.** An action the provider may have billed is an action spent: after two
/// timeouts a two-action allowance is gone, and the refusal happens BEFORE the provider is
/// dialled -- the fake's call counter is what proves that, because a refusal that still dialled
/// would be the money rule broken twice over.
/// Mutation: add `and outcome = 'ok'` to the lifetime counter in `ledger::reserve` -> the third
/// draft is a 502 and `assert_eq!(res.status, StatusCode::FORBIDDEN, ...)` fails.
/// Mutation: `AiError::Timeout(_) => release(...)` in `settle_failure` -> the same assertion
/// fails, because the two rows were never written.
#[sqlx::test]
async fn timeouts_exhaust_the_allowance_like_any_other_action(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2, 500, &[]));
    let s = bootstrap(&app).await;
    app.ai().fail_timeout();
    for _ in 0..2 {
        let res = app
            .post(
                &format!("/inventories/{}/ai/draft", s.inventory_id),
                &s.token,
                body(),
            )
            .await;
        assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    }
    assert_eq!(taste_rows(&pool).await, 2, "two actions, both spent");
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
    assert_eq!(
        app.ai().calls(),
        2,
        "the third request never reached the provider"
    );
    // And the counter a client reads says the same thing the refusal does.
    let remaining =
        taldro::ai::ledger::taste_remaining(&pool, app.ai_config(), s.user_id, &s.email)
            .await
            .unwrap();
    assert_eq!(remaining, Some(0));
}

/// The instance's daily cap counts them too, and for the same reason: the cap bounds what the
/// operator's key may SPEND in a day, and a call whose cost is unknown is the one it can least
/// afford to leave out.
/// Mutation: add `and outcome = 'ok'` to the daily counter in `ledger::reserve` -> the second
/// account's draft is a 502 instead of a 503 and the status assertion fails.
#[sqlx::test]
async fn timeouts_count_against_the_daily_cap_too(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(25, 2, &[]));
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.ai().fail_timeout();
    for _ in 0..2 {
        let res = app
            .post(
                &format!("/inventories/{}/ai/draft", s.inventory_id),
                &s.token,
                body(),
            )
            .await;
        assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    }
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &other.token,
            body(),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
    assert_eq!(app.ai().calls(), 2, "the capped request was never dialled");
}

/// **MUST-RUN mutation.** The dropped request: a handler dropped between `reserve` and `settle`
/// -- a client that hung up, or the outer 30 s deadline -- leaves a `reserved` row of zeroes that
/// nobody will ever settle. The hourly sweep names it `abandoned` after ten minutes. It is KEPT
/// and it stays counted, because a dropped handler is exactly the case where the provider may
/// have answered into a socket nobody was reading.
/// Mutation: skip `ledger::sweep_abandoned` in the hourly task, or make it a `delete` -> the
/// `abandoned` assertion fails, or the row count does.
#[sqlx::test]
async fn a_reservation_nobody_settled_becomes_abandoned_and_stays_counted(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2, 500, &[]));
    let s = bootstrap(&app).await;

    // A handler that never came back: `reserve` ran, `settle` never did.
    let dropped =
        taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Draft)
            .await
            .expect("the reservation");
    let fresh = taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .expect("a call that is still running");
    assert_eq!(outcome_of(&pool, dropped.id).await, "reserved");

    // Eleven minutes ago, which is past `ABANDONED_AFTER_MINUTES`.
    sqlx::query("update ai_usage set created_at = now() - interval '11 minutes' where id = $1")
        .bind(dropped.id)
        .execute(&pool)
        .await
        .unwrap();
    // Through the hourly task and not by calling the sweep directly: the wiring is half the
    // rule, and a sweep nobody runs is the bug this test exists for. The first `interval` tick
    // fires at once, so one pass happens immediately.
    let hourly = taldro::tasks::spawn_hourly(pool.clone(), 0, 0, None);
    let mut outcome = outcome_of(&pool, dropped.id).await;
    for _ in 0..100 {
        if outcome == "abandoned" {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
        outcome = outcome_of(&pool, dropped.id).await;
    }
    hourly.abort();
    assert_eq!(
        outcome, "abandoned",
        "the hourly task never named the dropped reservation"
    );
    assert_eq!(
        outcome_of(&pool, fresh.id).await,
        "reserved",
        "a call that is still running is not abandoned"
    );
    assert_eq!(taste_rows(&pool).await, 2, "and neither row was deleted");

    // Which is the point: the allowance moved, so the account is out.
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
}

/// A `taste` instance grants AI to confirmed addresses only: verification is what stops one
/// person collecting allowances by the dozen. An `all` instance asks nothing of the sort.
/// Mutation: drop the verified check -> the first assertion reads 200.
#[sqlx::test]
async fn an_unverified_address_is_refused_under_taste_and_not_under_all(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(25, 500, &[]));
    let s = bootstrap(&app).await;
    unverify(&pool, s.user_id).await;
    let res = app
        .post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            body(),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "email_unverified");
    assert_eq!(app.ai().calls(), 0);

    let open = App::with_ai(pool.clone());
    open.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        body(),
    )
    .await
    .expect(StatusCode::OK);
}

/// The race, proved against the lock rather than against a stopwatch.
///
/// The test holds `pg_advisory_xact_lock(2, 0)` on a transaction of its own, fires a draft, and
/// waits for that request to queue on the lock -- which is the proof that the reservation takes
/// it. While the request is queued the test spends the last action itself and commits; the
/// request then re-reads the count UNDER the lock and finds the allowance gone.
///
/// Mutation: remove the `pg_advisory_xact_lock` statement from `reserve` -> nothing ever queues,
/// and `wait_until_lock_blocked` panics with "nothing was waiting on a lock within ...: the
/// request under test never queued".
#[sqlx::test]
async fn two_calls_cannot_both_spend_the_last_action(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(1, 500, &[]));
    let s = bootstrap(&app).await;
    let mut tx = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, $2)")
        .bind(taldro::ai::ledger::ADVISORY_CLASS)
        .bind(taldro::ai::ledger::ADVISORY_KEY)
        .execute(&mut *tx)
        .await
        .unwrap();

    let token = s.token.clone();
    let inv = s.inventory_id;
    let router = app.router.clone();
    let request = tokio::spawn(async move {
        let app = App {
            router,
            state: app.state.clone(),
            mail: None,
            ai: app.ai.clone(),
        };
        app.post(&format!("/inventories/{inv}/ai/draft"), &token, body())
            .await
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;

    // The other caller, who got there first: the single action, spent inside the lock this test
    // is holding.
    sqlx::query(
        // `action_id = id`, the way `ledger::reserve` writes a reservation: this row is one
        // action, which is what the counter this test races is counting.
        "insert into ai_usage (id, action_id, user_id, kind, provider, model, taste)
         values ($1, $1, $2, 'draft', 'fake', 'fake-vision', true)",
    )
    .bind(Uuid::now_v7())
    .bind(s.user_id)
    .execute(&mut *tx)
    .await
    .unwrap();
    tx.commit().await.unwrap();

    let res = request.await.unwrap();
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
    assert_eq!(taste_rows(&pool).await, 1, "one action, spent once");
}

/// A call that worked says so: `reserved` before the provider answers, `ok` once it has.
/// Mutation: drop `outcome = $5` from `settle_as` -> the second assertion reads "reserved".
#[sqlx::test]
async fn a_settled_row_says_ok_and_an_unsettled_one_says_reserved(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let r = taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Draft)
        .await
        .unwrap();
    assert_eq!(outcome_of(&pool, r.id).await, "reserved");
    taldro::ai::ledger::settle(&pool, r.id, Usage::default(), app.ai_config())
        .await
        .unwrap();
    assert_eq!(outcome_of(&pool, r.id).await, "ok");
}

/// The cost arithmetic, through the whole path: the fake reports 1234 input and 87 output tokens,
/// the instance prices them at $2 and $10 per million, so the row reads 1234*2 + 87*10 = 3338
/// micro-USD -- a third of a US cent for a draft.
/// Mutation: swap the two prices in `cost_micro_usd` -> the row reads 12 427 and this fails.
#[sqlx::test]
async fn a_priced_instance_writes_the_cost_of_every_call(pool: PgPool) {
    let mut config = taste(25, 500, &[]);
    let ai = config.ai.as_mut().expect("ai on");
    ai.price_input = Some(taldro::config::parse_price("2").unwrap());
    ai.price_output = Some(taldro::config::parse_price("10").unwrap());
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        body(),
    )
    .await
    .expect(StatusCode::OK);
    let cost = sqlx::query_scalar::<_, Option<i64>>("select cost_micro_usd from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(cost, Some(3338));
}

/// **MUST-RUN mutation M2.** One AI action is one question or one photograph, however many
/// provider calls it takes. Every call keeps its own row with its own tokens and its own cost --
/// that is what the price list is built from -- and the two allowance counters count ACTIONS, by
/// counting the reservation rows that name themselves.
/// Mutation: drop `and id = action_id` from both counters in `reserve` -> the second `reserve`
/// below is refused with ai_allowance_used and `assert!(second.is_ok())` fails.
#[sqlx::test]
async fn two_provider_calls_are_one_action_against_the_allowance(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2, 100, &[]));
    let s = bootstrap(&app).await;

    // One action that took three provider calls.
    let first = taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .expect("the first action");
    for _ in 0..2 {
        taldro::ai::ledger::attach(
            &pool,
            &first,
            app.ai(),
            Usage {
                input_tokens: 10,
                output_tokens: 5,
            },
            app.ai_config(),
        )
        .await
        .expect("a further call of the same action");
    }
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 3, "three calls, three rows: the bill is per call");

    let remaining =
        taldro::ai::ledger::taste_remaining(&pool, app.ai_config(), s.user_id, &s.email)
            .await
            .unwrap();
    assert_eq!(remaining, Some(1), "and one action, so one of two is left");

    // The second action still fits, which it would not if rows were being counted.
    let second =
        taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(second.is_ok(), "two actions is two actions");
    let third =
        taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(
        matches!(third, Err(taldro::error::AppError::AiAllowanceUsed)),
        "and the third is refused"
    );
}

/// Every row of one action carries the same `action_id`, and only the first names itself. That is
/// what lets a ledger read say what one question really cost without a join table.
/// Mutation: give each attached row a fresh `action_id` -> the `distinct` assertion fails.
#[sqlx::test]
async fn the_rows_of_one_action_name_the_same_action(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let r = taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .unwrap();
    taldro::ai::ledger::attach(
        &pool,
        &r,
        app.ai(),
        Usage {
            input_tokens: 7,
            output_tokens: 3,
        },
        app.ai_config(),
    )
    .await
    .unwrap();
    let actions: i64 = sqlx::query_scalar("select count(distinct action_id) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    let firsts: i64 = sqlx::query_scalar("select count(*) from ai_usage where id = action_id")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!((actions, firsts), (1, 1));
    assert_eq!(r.id, r.action_id, "the reservation is the action");
}

/// The instance's daily cap counts actions too, for the same reason and with the same predicate.
/// Mutation: drop `and id = action_id` from the daily count -> the second reserve below answers
/// 503 ai_busy and `assert!(second.is_ok())` fails.
#[sqlx::test]
async fn the_daily_cap_counts_actions_not_calls(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(10, 2, &[]));
    let s = bootstrap(&app).await;
    let first = taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .unwrap();
    for _ in 0..3 {
        taldro::ai::ledger::attach(&pool, &first, app.ai(), Usage::default(), app.ai_config())
            .await
            .unwrap();
    }
    let second =
        taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(
        second.is_ok(),
        "four rows, one action, and the cap of two is not reached"
    );
    let third =
        taldro::ai::ledger::reserve(&app.state, s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(matches!(third, Err(taldro::error::AppError::AiBusy)));
}
