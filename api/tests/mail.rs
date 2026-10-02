//! The verification mail at registration, the sink the tests read, and what a failed send does.

use crate::common;

use common::*;
use http::StatusCode;
use sha2::{Digest, Sha256};
use sqlx::PgPool;
use time::OffsetDateTime;

/// Registering on a server with mail sends exactly one `verify` mail, whose link carries a token
/// that is stored only as its SHA-256, and leaves the account unverified until that link is used.
/// Mutation: store `token.plain.as_bytes()` instead of the hash -> the hash assertion fails.
#[sqlx::test]
async fn registering_sends_one_verify_mail_and_stores_its_token_hashed(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;

    let sent = app.mail().sent();
    assert_eq!(sent.len(), 1, "{sent:?}");
    let mail = &sent[0];
    assert_eq!(mail.to, "owner@example.com");
    assert_eq!(mail.subject, "[taldro] Verify your email");
    assert!(mail.body.contains("Hi Owner,"), "{}", mail.body);
    assert!(
        mail.body.contains("24 hours"),
        "the TTL is stated: {}",
        mail.body
    );
    assert_eq!(
        mail.body.matches("https://").count(),
        1,
        "one link per mail"
    );
    let token = link_token(mail);
    assert!(
        mail.body
            .contains(&format!("https://ui.test/verify?token={token}"))
    );
    assert_eq!(token.len(), 43, "32 bytes, base64url, no padding");

    // The runtime query API, not `sqlx::query!`: `cargo sqlx prepare` caches the lib's queries
    // only, so a macro in an integration test compiles here and fails CI under `SQLX_OFFLINE`.
    // Every other test in this suite reads the database the same way.
    let (kind, token_hash, new_email, used_at, created_at, expires_at): (
        String,
        Vec<u8>,
        Option<String>,
        Option<OffsetDateTime>,
        OffsetDateTime,
        OffsetDateTime,
    ) = sqlx::query_as(
        "select kind, token_hash, new_email, used_at, created_at, expires_at
         from mail_tokens where user_id = $1",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(kind, "verify");
    assert_eq!(token_hash, Sha256::digest(token.as_bytes()).to_vec());
    assert!(new_email.is_none() && used_at.is_none());
    let ttl = expires_at - created_at;
    assert!(
        ttl > time::Duration::hours(23) && ttl <= time::Duration::hours(24),
        "{ttl}"
    );

    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(
        me["email_verified_at"].is_null(),
        "unverified until the link is used: {me}"
    );
    app.get("/inventories", &s.token)
        .await
        .expect(StatusCode::OK);
}

/// A send that fails changes nothing the caller can see: 201, the account exists, and no token is
/// stored -- so the next Resend is not blocked by a cooldown for a mail that never left.
/// Mutation: insert the token before the send -> the "no row" assertion fails.
#[sqlx::test]
async fn a_failed_send_still_answers_created_and_stores_nothing(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    app.mail().set_failing(true);
    let s = bootstrap(&app).await;
    assert!(app.mail().sent().is_empty());
    let rows: i64 = sqlx::query_scalar("select count(*) from mail_tokens where user_id = $1")
        .bind(s.user_id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0);
    let metrics = app
        .req("GET", "/metrics", None, None)
        .await
        .expect(StatusCode::OK)
        .text();
    assert!(
        metrics.contains("taldro_mail_failures_total"),
        "the failure is counted: {metrics}"
    );
    // And the account is usable: the design allows login while unverified, so a relay outage at
    // registration costs the verification mail and nothing else.
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// The cooldown reads the newest stored token, whatever its kind.
/// Mutation: read `min(created_at)` -> the aged row no longer ends the cooldown and the `None`
/// assertion fails.
#[sqlx::test]
async fn the_cooldown_is_measured_from_the_newest_stored_token(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let cooldown = std::time::Duration::from_secs(60);
    let left = taldro::mail::cooldown_remaining(&pool, s.user_id, cooldown)
        .await
        .unwrap()
        .expect("a mail just went out");
    assert!((1..=60).contains(&left), "{left}");

    // An older row of another kind must not shorten the wait: the newest stored token is the
    // clock, whatever kind it was. Without this the rule would hold for an account that has ever
    // been sent exactly one mail and for no other, and `min(created_at)` would pass.
    sqlx::query(
        "insert into mail_tokens (id, user_id, kind, token_hash, created_at, expires_at)
         values ($1, $2, 'reset', $3, now() - interval '1 hour', now() + interval '1 hour')",
    )
    .bind(uuid::Uuid::now_v7())
    .bind(s.user_id)
    .bind(b"an older link".to_vec())
    .execute(&pool)
    .await
    .unwrap();
    let still = taldro::mail::cooldown_remaining(&pool, s.user_id, cooldown)
        .await
        .unwrap()
        .expect("the newest row is what the cooldown measures from");
    assert!((1..=60).contains(&still), "{still}");

    sqlx::query(
        "update mail_tokens set created_at = now() - interval '61 seconds' where user_id = $1",
    )
    .bind(s.user_id)
    .execute(&pool)
    .await
    .unwrap();
    assert_eq!(
        taldro::mail::cooldown_remaining(&pool, s.user_id, cooldown)
            .await
            .unwrap(),
        None
    );
    let nobody = uuid::Uuid::now_v7();
    assert_eq!(
        taldro::mail::cooldown_remaining(&pool, nobody, cooldown)
            .await
            .unwrap(),
        None,
        "no token, no cooldown"
    );
}

/// With no relay there is nothing to send and nothing to wait for: the account is verified on the
/// spot and `mail_tokens` stays empty.
/// Mutation: send unconditionally in `register` -> `send_link` answers `internal` and the
/// registration is a 500.
#[sqlx::test]
async fn without_mail_registration_sends_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let links: i64 = sqlx::query_scalar("select count(*) from mail_tokens")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(links, 0);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(!me["email_verified_at"].is_null());
}
