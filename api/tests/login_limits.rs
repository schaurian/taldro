//! The two login limits (security audit M1; auth design, "Rate limits"): per network and per
//! email, both hit before argon2.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::capacity::BLOCKING_BUDGET_MIB;
use taldro::config::Config;

fn login(email: &str, password: &str) -> Value {
    json!({ "email": email, "password": password, "token_name": "phone" })
}

fn retry_after(res: &Resp) -> u64 {
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let secs = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .unwrap();
    assert_eq!(
        res.headers.get("retry-after").unwrap().to_str().unwrap(),
        secs.to_string()
    );
    secs
}

/// Ten attempts a minute per network, wherever in an IPv6 /64 they come from; another network
/// is not affected. Different emails each time, so only the network limit can answer.
/// MUST-RUN mutation: delete `state.login_network_limiter.hit(..)` -> the eleventh is a 401.
#[sqlx::test]
async fn the_eleventh_login_from_one_network_in_a_minute_is_429(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    for i in 0..10 {
        let res = app
            .post_anon_from(
                &format!("2001:db8:5:5::{i:x}"),
                "/auth/login",
                login(&format!("u{i}@example.com"), "wrong"),
            )
            .await;
        assert_eq!(res.code(), "invalid_credentials", "attempt {i}");
    }
    let res = app
        .post_anon_from(
            "2001:db8:5:5:abcd::1",
            "/auth/login",
            login("owner@example.com", "correct horse"),
        )
        .await;
    assert!((1..=60).contains(&retry_after(&res)));
    app.post_anon_from(
        "2001:db8:5:6::1",
        "/auth/login",
        login("owner@example.com", "correct horse"),
    )
    .await
    .expect(StatusCode::OK);
}

/// Five wrong passwords for one email in fifteen minutes, from any networks, and the sixth
/// attempt is refused even with the right password. An address with no account is refused
/// identically, so the limit enumerates nothing; a right password gives its hit back.
/// MUST-RUN mutation: delete `state.login_email_limiter.hit(..)` -> the sixth is a 200.
#[sqlx::test]
async fn five_wrong_passwords_for_one_email_lock_it_alike_known_or_not(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    // Right ones first: refunded, so they do not count toward the five.
    for i in 0..3 {
        app.post_anon_from(
            &format!("198.51.100.{i}"),
            "/auth/login",
            login("Owner@Example.com", "correct horse"),
        )
        .await
        .expect(StatusCode::OK);
    }
    let mut refusals = Vec::new();
    for email in ["owner@example.com", "nobody@example.com"] {
        for i in 0..5 {
            let res = app
                .post_anon_from(
                    &format!("203.0.113.{i}"),
                    "/auth/login",
                    login(email, "wrong"),
                )
                .await;
            assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{email} {i}");
            assert_eq!(res.code(), "invalid_credentials");
        }
        let res = app
            .post_anon_from("192.0.2.9", "/auth/login", login(email, "correct horse"))
            .await;
        let secs = retry_after(&res);
        assert!((1..=900).contains(&secs), "{secs}");
        let mut body = res.json();
        body["error"]["request_id"] = Value::Null;
        // The wait (Retry-After, details, message; `retry_after` checked the first two agree and
        // the range above) moves with the clock between the two -- it ticked under load in CI. So
        // it is masked, and everything else -- code, wording, shape -- must match byte for byte.
        body["error"]["details"]["retry_after_seconds"] = Value::Null;
        let message = body["error"]["message"]
            .as_str()
            .expect("message")
            .to_owned();
        assert!(message.contains(&format!("{secs}s")), "{message}");
        body["error"]["message"] =
            Value::String(message.replace(|c: char| c.is_ascii_digit(), "#"));
        refusals.push(body);
    }
    assert_eq!(refusals[0], refusals[1], "known and unknown refused alike");
}

/// The limit answers before argon2 runs: with the whole hashing budget held, a refused attempt is
/// a 429 at once, not the 503 an attempt that reached `verify_async` would wait out.
/// MUST-RUN mutation: move both `hit`s below `verify_async` -> the eleventh is a 503.
#[sqlx::test]
async fn a_refused_login_never_reaches_the_hashing_budget(pool: PgPool) {
    // A short budget wait, so an attempt that did reach argon2 is the 503 at once rather than a
    // wait as long as the suite's own deadline.
    let app = App::with_config(
        pool,
        Config {
            blocking_wait: std::time::Duration::from_millis(100),
            ..Config::for_tests()
        },
    );
    bootstrap(&app).await;
    for i in 0..10 {
        app.post_anon_from(
            "192.0.2.1",
            "/auth/login",
            login(&format!("x{i}@example.com"), "w"),
        )
        .await
        .expect(StatusCode::UNAUTHORIZED);
    }
    let _held = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let res = app
        .post_anon_from("192.0.2.1", "/auth/login", login("owner@example.com", "w"))
        .await;
    retry_after(&res);
}
