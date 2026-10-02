//! Changing the login address (design, "Email verification and change"): the account moves only
//! when the new address confirms, and only with the password.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

async fn change(app: &App, token: &str, new_email: &str, password: &str) -> Resp {
    app.post(
        "/me/email",
        token,
        json!({ "new_email": new_email, "current_password": password }),
    )
    .await
}

/// Mutation: write `email = $2` in `change_email` itself -> `GET /me` shows the new address
/// before the link is used.
#[sqlx::test]
async fn the_account_moves_when_the_new_address_confirms(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    change(&app, &s.token, " New@Example.com ", "correct horse")
        .await
        .expect(StatusCode::ACCEPTED);
    let mail = app
        .mail()
        .last_to("new@example.com")
        .expect("a mail to the new address");
    assert_eq!(mail.subject, "[taldro] Confirm your new email");
    assert!(
        mail.body.contains("https://ui.test/verify?token="),
        "{}",
        mail.body
    );
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com", "not yet");

    app.post_anon("/auth/verify", json!({ "token": link_token(&mail) }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "new@example.com");
    assert!(me["email_verified_at"].as_str().is_some());
    app.post_anon(
        "/auth/login",
        json!({ "email": "new@example.com", "password": "correct horse", "token_name": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNAUTHORIZED,
        "the old address is gone"
    );
}

/// Mutation: move the password check below the taken check -> the taken case with a wrong
/// password answers 409 instead of 401, and a stolen session can probe addresses.
#[sqlx::test]
async fn a_wrong_password_or_a_taken_same_or_malformed_address_is_refused(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    direct_member(&pool, s.inventory_id, "taken@example.com", "viewer").await;
    let sent_before = app.mail().sent().len();

    let res = change(&app, &s.token, "new@example.com", "wrong").await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(res.code(), "invalid_credentials");

    let res = change(&app, &s.token, "taken@example.com", "wrong").await;
    assert_eq!(
        res.status,
        StatusCode::UNAUTHORIZED,
        "the password comes before the taken check"
    );

    let res = change(&app, &s.token, "taken@example.com", "correct horse").await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "email_taken");

    change(&app, &s.token, "owner@example.com", "correct horse")
        .await
        .expect_invalid("new_email");
    change(&app, &s.token, "nope", "correct horse")
        .await
        .expect_invalid("new_email");

    assert_eq!(
        app.mail().sent().len(),
        sent_before,
        "nothing was sent for any of them"
    );
}

/// The unique index decides at confirmation time, and the failed confirmation leaves the link
/// unused so the person sees why. Mutation: map the unique violation to a 500 instead -> this
/// reads `internal`.
#[sqlx::test]
async fn an_address_taken_meanwhile_is_a_409_at_confirmation(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    change(&app, &s.token, "fresh@example.com", "correct horse")
        .await
        .expect(StatusCode::ACCEPTED);
    let mail = app.mail().last_to("fresh@example.com").unwrap();
    direct_member(&pool, s.inventory_id, "fresh@example.com", "viewer").await;

    let res = app
        .post_anon("/auth/verify", json!({ "token": link_token(&mail) }))
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "email_taken");
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
    let unused: bool = sqlx::query_scalar(
        "select used_at is null from mail_tokens where user_id = $1 and kind = 'email_change'",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert!(unused, "the failed confirmation did not spend the link");
}

/// The verification mail at registration started the cooldown.
#[sqlx::test]
async fn change_email_within_the_cooldown_is_429(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap_verified(&app).await;
    let res = change(&app, &s.token, "new@example.com", "correct horse").await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    assert!(
        res.json()["error"]["details"]["retry_after_seconds"]
            .as_u64()
            .is_some()
    );
}

#[sqlx::test]
async fn change_email_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = change(&app, &s.token, "new@example.com", "correct horse").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
}
