//! Email verification (design, "Email verification and change"): the link, its single use, its
//! expiry, and the resend with its cooldown.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

async fn verify(app: &App, token: &str) -> Resp {
    app.post_anon("/auth/verify", json!({ "token": token }))
        .await
}

/// Mutation: drop the `update users set email_verified_at` -> `email_verified_at` stays null.
#[sqlx::test]
async fn the_verify_link_marks_the_address_verified(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    verify(&app, &token).await.expect(StatusCode::NO_CONTENT);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(me["email_verified_at"].as_str().is_some(), "{me}");
}

/// Mutation: drop the `used_at.is_some()` check in `link::consume` -> the second use is a 204.
#[sqlx::test]
async fn a_verify_link_works_once(pool: PgPool) {
    let app = App::with_mail(pool);
    bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    verify(&app, &token).await.expect(StatusCode::NO_CONTENT);
    let res = verify(&app, &token).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.code(), "gone");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
}

/// Mutation: drop the `expired` check -> a 204 for a link past its TTL.
#[sqlx::test]
async fn an_expired_verify_link_is_gone(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    sqlx::query(
        "update mail_tokens set expires_at = now() - interval '1 second' where user_id = $1",
    )
    .bind(s.user_id)
    .execute(&pool)
    .await
    .unwrap();
    let res = verify(&app, &token).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(me["email_verified_at"].is_null());
}

/// An unknown token and a token of another kind are the same 404: a reset link is not a verify
/// link, and nothing says which of the two a string was.
///
/// Mutation: pass `&[Kind::Verify, Kind::EmailChange, Kind::Reset]` to `consume` -> the reset
/// link verifies.
#[sqlx::test]
async fn an_unknown_or_wrong_kind_token_is_not_found(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let res = verify(&app, "definitely-not-a-token").await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["resource"], "token");
    let reset = taldro::mail::link::generate();
    sqlx::query("insert into mail_tokens (id, user_id, kind, token_hash, expires_at) values ($1, $2, 'reset', $3, now() + interval '1 hour')")
        .bind(uuid::Uuid::now_v7())
        .bind(s.user_id)
        .bind(reset.hash)
        .execute(&pool)
        .await
        .unwrap();
    let res = verify(&app, &reset.plain).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    let res = verify(&app, "").await;
    res.expect_invalid("token");
}

/// Mutation: invalidate by `id` instead of by `(user_id, kind)` -> the first link still works.
#[sqlx::test]
async fn using_a_link_invalidates_the_other_open_links_of_its_kind(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap(&app).await;
    let first = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let second = link_token(&app.mail().last_to("owner@example.com").unwrap());
    assert_ne!(first, second);
    verify(&app, &second).await.expect(StatusCode::NO_CONTENT);
    let res = verify(&app, &first).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
}

/// The registration's mail started the cooldown. Mutation: drop the cooldown check in `resend`
/// -> the first resend is a 202.
#[sqlx::test]
async fn resend_within_the_cooldown_is_429_and_says_when(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post("/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let secs = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .expect("retry_after_seconds");
    assert!((1..=60).contains(&secs), "{secs}");
    assert_eq!(
        res.headers
            .get("retry-after")
            .map(|v| v.to_str().unwrap().to_owned()),
        Some(secs.to_string())
    );
    assert_eq!(app.mail().sent().len(), 1);

    sqlx::query(
        "update mail_tokens set created_at = created_at - interval '61 seconds' where user_id = $1",
    )
    .bind(s.user_id)
    .execute(&pool)
    .await
    .unwrap();
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let sent = app.mail().sent();
    assert_eq!(sent.len(), 2);
    assert_eq!(sent[1].subject, "[taldro] Verify your email");
    assert_ne!(link_token(&sent[0]), link_token(&sent[1]));
}

/// Mutation: drop the already-verified early return -> a second mail goes out.
#[sqlx::test]
async fn resend_is_a_no_op_once_verified(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    assert_eq!(
        app.mail().sent().len(),
        1,
        "nothing was sent to a verified address"
    );
}

#[sqlx::test]
async fn resend_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post("/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
    assert!(
        res.headers.contains_key("retry-after"),
        "every 503 carries Retry-After"
    );
}

/// One link, two clicks at the same instant: the second waits for the first and then reads
/// "used". The test *is* the first click -- it takes the row lock `link::consume` takes and holds
/// it -- because a handler's transaction cannot be held open from outside.
///
/// Proved against the lock, not against a stopwatch: `wait_until_lock_blocked` returns the moment
/// the second request queues on that row, which is what says it is serialised at all.
///
/// Mutation: drop `for update` from the select in `link::consume` -> the second request reads
/// `used_at` before the first commits, its own `update ... where used_at is null` then matches
/// nothing, and the stale row it already holds carries it through to a 204: the assertion reads
/// `left: 204, right: 410`.
#[sqlx::test]
async fn a_link_cannot_be_spent_twice_at_once(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    let hash = taldro::mail::link::hash_of(&token);

    // The first click, mid-flight: the row locked, not yet marked used, not yet committed.
    let mut tx = pool.begin().await.unwrap();
    let held: Option<time::OffsetDateTime> =
        sqlx::query_scalar("select used_at from mail_tokens where token_hash = $1 for update")
            .bind(hash.as_slice())
            .fetch_one(&mut *tx)
            .await
            .unwrap();
    assert!(held.is_none(), "the link starts open");

    let router = app.router.clone();
    let state = app.state.clone();
    let second = tokio::spawn(async move {
        let app = App {
            router,
            state,
            mail: None,
            ai: None,
        };
        app.post_anon("/auth/verify", serde_json::json!({ "token": token }))
            .await
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;

    sqlx::query("update mail_tokens set used_at = now() where token_hash = $1")
        .bind(hash.as_slice())
        .execute(&mut *tx)
        .await
        .unwrap();
    tx.commit().await.unwrap();

    let res = second.await.unwrap();
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(
        me["email_verified_at"].is_null(),
        "the second click did nothing: {me}"
    );
}
