//! Open registration's abuse protection: the disposable email blocklist
//! (`TALDRO_BLOCK_DISPOSABLE_EMAIL`), the daily cap on self-service accounts
//! (`TALDRO_SIGNUP_DAILY_CAP`, per Europe/Berlin day) and the per-network limit
//! (`TALDRO_SIGNUP_IP_LIMIT`). All three apply on an OPEN server only; the last test pins that an
//! invite-only server behaves exactly as it did before them.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{Config, IpLimit, Registration};

fn body(email: &str, code: Option<&str>) -> Value {
    let mut b = json!({ "email": email, "password": "correct horse", "display_name": "Member" });
    if let Some(c) = code {
        b["invite_code"] = json!(c);
    }
    b
}

fn open_with(f: impl FnOnce(&mut Config)) -> Config {
    let mut c = Config::for_tests();
    assert_eq!(c.registration, Registration::Open);
    f(&mut c);
    c
}

async fn users(pool: &PgPool) -> i64 {
    sqlx::query_scalar("select count(*) from users")
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn homes_today(pool: &PgPool) -> Option<i32> {
    sqlx::query_scalar(
        "select homes from signup_days where day = (now() at time zone 'Europe/Berlin')::date",
    )
    .fetch_optional(pool)
    .await
    .unwrap()
}

fn assert_reason(res: &Resp, status: StatusCode, code: &str, reason: &str) {
    assert_eq!(res.status, status, "{}", res.text());
    assert_eq!(res.code(), code);
    assert_eq!(res.json()["error"]["details"]["reason"], reason);
}

/// Mutation: drop `disposable::is_disposable(&email)` from `register`'s guard -> a 201.
#[sqlx::test]
async fn an_open_server_refuses_a_disposable_address(pool: PgPool) {
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    let before = users(&pool).await;
    let res = app
        .post_anon("/auth/register", body("someone@mailinator.com", None))
        .await;
    assert_reason(&res, StatusCode::FORBIDDEN, "forbidden", "email_disposable");
    assert_eq!(users(&pool).await, before, "no account was created");
}

/// Mutation: `is_disposable` looks up the full domain only, without walking up -> a 201.
#[sqlx::test]
async fn a_subdomain_of_a_disposable_domain_is_refused_too(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    let res = app
        .post_anon("/auth/register", body("Someone@Inbox.Mailinator.COM", None))
        .await;
    assert_reason(&res, StatusCode::FORBIDDEN, "forbidden", "email_disposable");
}

/// An ordinary domain, and one that merely ends in a listed name, are let in.
/// Mutation: a suffix match (`ends_with`) instead of the label walk -> the second is a 403.
#[sqlx::test]
async fn an_ordinary_domain_is_let_in(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    app.post_anon("/auth/register", body("b@example.com", None))
        .await
        .expect(StatusCode::CREATED);
    app.post_anon("/auth/register", body("c@taldromailinator.com", None))
        .await
        .expect(StatusCode::CREATED);
}

/// `TALDRO_BLOCK_DISPOSABLE_EMAIL=false` switches the list off.
/// Mutation: drop `state.config.block_disposable_email &&` -> a 403.
#[sqlx::test]
async fn the_blocklist_can_be_switched_off(pool: PgPool) {
    let app = App::with_config(pool, open_with(|c| c.block_disposable_email = false));
    bootstrap(&app).await;
    app.post_anon("/auth/register", body("someone@mailinator.com", None))
        .await
        .expect(StatusCode::CREATED);
}

/// A cap of 2: the first account (bootstrap) is not counted, two self-service accounts are let
/// in, the third is a 503 `signups_paused_today` that says when to come back and creates nothing,
/// and an invite redemption after it still joins.
///
/// Mutations: count the invite arm too (`take_signup_place` in `(Some(code), _)`) -> the
/// redemption is a 503; never increment `signup_days` -> the third is a 201.
#[sqlx::test]
async fn the_cap_stops_the_next_new_home_but_not_an_invite(pool: PgPool) {
    let app = App::with_config(pool.clone(), open_with(|c| c.signup_daily_cap = Some(2)));
    let owner = bootstrap(&app).await;
    assert_eq!(
        homes_today(&pool).await,
        None,
        "the bootstrap is not counted"
    );
    for e in ["b@example.com", "c@example.com"] {
        app.post_anon("/auth/register", body(e, None))
            .await
            .expect(StatusCode::CREATED);
    }
    let before = users(&pool).await;
    let res = app
        .post_anon("/auth/register", body("d@example.com", None))
        .await;
    assert_reason(
        &res,
        StatusCode::SERVICE_UNAVAILABLE,
        "unavailable",
        "signups_paused_today",
    );
    let secs = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .unwrap();
    // A Berlin day is 23 to 25 hours long.
    assert!((1..=25 * 3600).contains(&secs), "{secs}");
    assert_eq!(
        res.headers
            .get("retry-after")
            .map(|v| v.to_str().unwrap().to_owned()),
        Some(secs.to_string())
    );
    assert_eq!(users(&pool).await, before, "no account was created");
    assert_eq!(homes_today(&pool).await, Some(2));

    let code = invite(&app, &owner, owner.inventory_id, "editor").await;
    let joined = app
        .post_anon("/auth/register", body("e@example.com", Some(&code)))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(joined["inventory"]["id"], owner.inventory_id.to_string());
    assert_eq!(
        homes_today(&pool).await,
        Some(2),
        "a redemption takes no place"
    );
}

/// The count under the registration lock is the one that decides, not the read before the hash:
/// four at once against a cap of one, and exactly one gets in.
///
/// Mutation: `take_signup_place` never refuses -> all four read 0 before the hash and more than
/// one is a 201.
#[sqlx::test]
async fn concurrent_signups_cannot_overrun_the_cap(pool: PgPool) {
    let app = App::with_config(pool.clone(), open_with(|c| c.signup_daily_cap = Some(1)));
    bootstrap(&app).await;
    let (a, b, c, d) = tokio::join!(
        app.post_anon("/auth/register", body("r0@example.com", None)),
        app.post_anon("/auth/register", body("r1@example.com", None)),
        app.post_anon("/auth/register", body("r2@example.com", None)),
        app.post_anon("/auth/register", body("r3@example.com", None)),
    );
    let results = [a, b, c, d];
    let created = results
        .iter()
        .filter(|r| r.status == StatusCode::CREATED)
        .count();
    for r in results.iter().filter(|r| r.status != StatusCode::CREATED) {
        assert_reason(
            r,
            StatusCode::SERVICE_UNAVAILABLE,
            "unavailable",
            "signups_paused_today",
        );
    }
    assert_eq!(created, 1);
    assert_eq!(homes_today(&pool).await, Some(1), "refusals rolled back");
}

/// The first account of an empty instance gets in however full the day is.
/// Mutation: drop `today.anyone &&` from the pre-check -> a 503 for the very first account.
#[sqlx::test]
async fn the_cap_never_refuses_the_first_account(pool: PgPool) {
    sqlx::query(
        "insert into signup_days (day, homes) values ((now() at time zone 'Europe/Berlin')::date, 9)",
    )
    .execute(&pool)
    .await
    .unwrap();
    let app = App::with_config(pool, open_with(|c| c.signup_daily_cap = Some(1)));
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// An open server limits registrations per network with mail OFF, which the mail limiter never
/// did. Mutation: gate the `signup_limiter` hit on `state.mail().is_some()` -> the third is a 201.
#[sqlx::test]
async fn an_open_server_limits_registrations_per_network_without_mail(pool: PgPool) {
    let app = App::with_config(
        pool,
        open_with(|c| {
            c.signup_ip_limit = IpLimit {
                count: 2,
                window: std::time::Duration::from_secs(3600),
            }
        }),
    );
    assert!(app.state.mail().is_none());
    for e in ["a@example.com", "b@example.com"] {
        app.post_anon_from("203.0.113.5", "/auth/register", body(e, None))
            .await
            .expect(StatusCode::CREATED);
    }
    let res = app
        .post_anon_from("203.0.113.5", "/auth/register", body("c@example.com", None))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    app.post_anon_from("203.0.113.6", "/auth/register", body("c@example.com", None))
        .await
        .expect(StatusCode::CREATED);
}

/// Invite-only is untouched by all three, with every one of them set as tight as it goes: invite
/// redemptions from one address -- one of them at a disposable domain -- all join, nothing is
/// counted, and a code-less registration is still the 403 `registration_closed` it always was.
///
/// Mutations: drop `open &&` from the blocklist guard -> the mailinator redemption is a 403; drop
/// `if open` around the `signup_limiter` hit -> the second redemption is a 429.
#[sqlx::test]
async fn invite_mode_behaves_as_before(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        Config {
            registration: Registration::Invite,
            block_disposable_email: true,
            signup_daily_cap: Some(1),
            signup_ip_limit: IpLimit {
                count: 1,
                window: std::time::Duration::from_secs(3600),
            },
            ..Config::for_tests()
        },
    );
    let owner = bootstrap(&app).await;
    for e in ["b@example.com", "c@mailinator.com", "d@example.com"] {
        let code = invite(&app, &owner, owner.inventory_id, "viewer").await;
        app.post_anon_from("203.0.113.9", "/auth/register", body(e, Some(&code)))
            .await
            .expect(StatusCode::CREATED);
    }
    let res = app
        .post_anon_from("203.0.113.9", "/auth/register", body("e@example.com", None))
        .await;
    assert_reason(
        &res,
        StatusCode::FORBIDDEN,
        "forbidden",
        "registration_closed",
    );
    let res = app
        .post_anon_from(
            "203.0.113.9",
            "/auth/register",
            body("f@mailinator.com", None),
        )
        .await;
    assert_reason(
        &res,
        StatusCode::FORBIDDEN,
        "forbidden",
        "registration_closed",
    );
    assert_eq!(homes_today(&pool).await, None, "nothing counted");
}
