//! The per-IP limit on the four mail-triggering routes (design, "Rate limits").

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::{Config, IpLimit, MailConfig};

fn with_ip_limit(pool: PgPool, count: u32) -> App {
    App::with_mail_config(
        pool,
        Config {
            mail: Some(MailConfig {
                ip_limit: IpLimit {
                    count,
                    window: std::time::Duration::from_secs(3600),
                },
                // The per-address cooldown is off here so a 429 in these tests can only be the
                // per-IP limiter: the two answer with the same code and would be indistinguishable.
                resend_cooldown: std::time::Duration::ZERO,
                ..MailConfig::for_tests()
            }),
            ..Config::for_tests_with_mail()
        },
    )
}

/// The default, 10/1h: the eleventh forgot from one address is a 429 that says how long, and a
/// second address is not affected. Every attempt counts, existing address or not.
/// Mutation: count only when a mail went out -> ten forgots for an unknown address never trip it.
#[sqlx::test]
async fn the_eleventh_attempt_from_one_address_is_429_with_retry_after(pool: PgPool) {
    let app = App::with_mail(pool);
    for _ in 0..10 {
        app.post_anon_from(
            "198.51.100.7",
            "/auth/forgot",
            json!({ "email": "nobody@example.com" }),
        )
        .await
        .expect(StatusCode::ACCEPTED);
    }
    let res = app
        .post_anon_from(
            "198.51.100.7",
            "/auth/forgot",
            json!({ "email": "nobody@example.com" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let secs = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .unwrap();
    assert!((1..=3600).contains(&secs), "{secs}");
    assert_eq!(
        res.headers
            .get("retry-after")
            .map(|v| v.to_str().unwrap().to_owned()),
        Some(secs.to_string())
    );
    app.post_anon_from(
        "198.51.100.8",
        "/auth/forgot",
        json!({ "email": "nobody@example.com" }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
}

/// Registration counts only where it sends a mail. Mutation: hit the limiter in `register`
/// unconditionally -> the third registration without mail is a 429.
#[sqlx::test]
async fn registration_counts_toward_the_limit_only_when_mail_is_on(pool: PgPool) {
    let body = |i: usize| json!({ "email": format!("p{i}@example.com"), "password": "correct horse", "display_name": "P" });
    let app = with_ip_limit(pool.clone(), 2);
    app.post_anon_from("203.0.113.1", "/auth/register", body(1))
        .await
        .expect(StatusCode::CREATED);
    app.post_anon_from("203.0.113.1", "/auth/register", body(2))
        .await
        .expect(StatusCode::CREATED);
    let res = app
        .post_anon_from("203.0.113.1", "/auth/register", body(3))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    let login = app
        .post_anon(
            "/auth/login",
            json!({ "email": "p3@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(
        login.status,
        StatusCode::UNAUTHORIZED,
        "the refused registration created nothing"
    );

    let off = App::with_config(pool, Config::for_tests());
    for i in 4..7 {
        off.post_anon_from("203.0.113.1", "/auth/register", body(i))
            .await
            .expect(StatusCode::CREATED);
    }
}

/// Resend and email change count too, from the session's address. `bootstrap` sends no header, so
/// its registration counted under `unknown` and the one allowed hit here is still free: the first
/// resend is a 202, the second the limiter's 429, and the email change after it the same.
///
/// Mutation: drop the `hit` in `resend_verification` -> the second resend is a 202.
#[sqlx::test]
async fn resend_and_email_change_count_toward_the_limit(pool: PgPool) {
    let app = with_ip_limit(pool, 1);
    let s = bootstrap(&app).await;
    app.post_from("192.0.2.9", "/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let res = app
        .post_from("192.0.2.9", "/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert!(
        res.json()["error"]["details"]["retry_after_seconds"]
            .as_u64()
            .unwrap()
            > 0
    );
    let res = app
        .post_from(
            "192.0.2.9",
            "/me/email",
            &s.token,
            json!({ "new_email": "new@example.com", "current_password": "correct horse" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
}

/// The last forwarded entry is the client: it is the one the trusted edge appended.
/// Mutation: take the first entry -> the `10.0.0.1` request shares the exhausted key.
#[sqlx::test]
async fn the_client_address_is_the_last_forwarded_entry(pool: PgPool) {
    let app = with_ip_limit(pool, 1);
    app.post_anon_from(
        "10.0.0.1, 203.0.113.9",
        "/auth/forgot",
        json!({ "email": "x@example.com" }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    let res = app
        .post_anon_from(
            "203.0.113.9",
            "/auth/forgot",
            json!({ "email": "x@example.com" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS);
    app.post_anon_from(
        "10.0.0.1",
        "/auth/forgot",
        json!({ "email": "x@example.com" }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    // No header at all is one shared bucket, `unknown`: a bare `cargo run` still limits.
    app.post_anon("/auth/forgot", json!({ "email": "x@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    let res = app
        .post_anon("/auth/forgot", json!({ "email": "x@example.com" }))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS);
}

/// Audit L2: the mail limit keys an IPv6 address by its /64, so a subscriber who walks through
/// their own block still spends one allowance.
/// MUST-RUN mutation: `state.ip_limiter.hit(&ip.0)` in `forgot` -> every address of the /64 has
/// its own allowance and the third request is a 202.
#[sqlx::test]
async fn the_mail_limit_counts_an_ipv6_64_as_one_address(pool: PgPool) {
    let app = with_ip_limit(pool, 2);
    let forgot = json!({ "email": "nobody@example.com" });
    for ip in ["2001:db8:7:1::1", "2001:db8:7:1::2"] {
        app.post_anon_from(ip, "/auth/forgot", forgot.clone())
            .await
            .expect(StatusCode::ACCEPTED);
    }
    let res = app
        .post_anon_from("2001:db8:7:1:ffff::3", "/auth/forgot", forgot.clone())
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    app.post_anon_from("2001:db8:7:2::1", "/auth/forgot", forgot)
        .await
        .expect(StatusCode::ACCEPTED);
}
