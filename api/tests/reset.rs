//! Password reset (design, "Password reset"): who gets a mail, and what the link does.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

const RESET_SUBJECT: &str = "[taldro] Reset your password";

/// `POST /auth/forgot`, then a wait for the send it started in the background: every test below
/// asserts about a mail or a token, and both are written after the answer now.
async fn forgot(app: &App, email: &str) -> Resp {
    let res = app
        .post_anon("/auth/forgot", json!({ "email": email }))
        .await;
    app.settle().await;
    res
}

fn reset_mails(app: &App, to: &str) -> usize {
    app.mail()
        .sent()
        .iter()
        .filter(|m| m.to == to && m.subject == RESET_SUBJECT)
        .count()
}

/// Unknown, unverified, verified: three identical 202s, and one mail.
/// Mutation: remove `and email_verified_at is not null` from the lookup -> the unverified member
/// gets a reset link.
#[sqlx::test]
async fn forgot_sends_a_reset_mail_only_to_a_verified_account(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    register_with_invite(&app, &code, "unverified@example.com").await;

    for email in [
        "nobody@example.com",
        "unverified@example.com",
        "owner@example.com",
    ] {
        let res = forgot(&app, email).await.expect(StatusCode::ACCEPTED);
        assert!(res.body.is_empty(), "{email}: an empty body, whoever asked");
    }
    assert_eq!(reset_mails(&app, "nobody@example.com"), 0);
    assert_eq!(reset_mails(&app, "unverified@example.com"), 0);
    assert_eq!(reset_mails(&app, "owner@example.com"), 1);
    let mail = app.mail().last_to("owner@example.com").unwrap();
    assert!(
        mail.body.contains("https://ui.test/reset?token="),
        "{}",
        mail.body
    );
    assert!(mail.body.contains("1 hour"), "{}", mail.body);
}

/// Neither a malformed address nor a relay that is down changes the answer.
#[sqlx::test]
async fn forgot_answers_202_for_anything_and_says_nothing_about_the_relay(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    forgot(&app, "not an address")
        .await
        .expect(StatusCode::ACCEPTED);
    app.mail().set_failing(true);
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let stored: i64 = sqlx::query_scalar(
        "select count(*) from mail_tokens where user_id = $1 and kind = 'reset'",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(stored, 0, "no token for a mail that never left");
}

/// The cooldown holds here too, silently: a 429 would say the address exists. It is the reset
/// links' own (#319): the verify mail registration sent seconds ago does not hold the first reset
/// mail back, and the first reset mail holds the second.
/// Mutation: drop the cooldown check in `forgot` -> a second reset mail appears.
#[sqlx::test]
async fn forgot_within_the_cooldown_sends_nothing_and_still_answers_202(pool: PgPool) {
    let app = App::with_mail(pool);
    bootstrap_verified(&app).await;
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    assert_eq!(
        reset_mails(&app, "owner@example.com"),
        1,
        "a verify mail does not start the reset links' cooldown"
    );
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    assert_eq!(
        reset_mails(&app, "owner@example.com"),
        1,
        "the first reset mail was seconds ago"
    );
}

#[sqlx::test]
async fn forgot_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let res = forgot(&app, "owner@example.com").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
}

/// Mutation: empty the `None` arm of `replace_password`'s token `delete` -> the second session
/// survives.
#[sqlx::test]
async fn reset_sets_the_password_and_revokes_every_token(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let other = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "tablet" }),
        )
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": token, "new_password": "brand new pass" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me", &s.token).await.status,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        app.get("/me", &other).await.status,
        StatusCode::UNAUTHORIZED
    );
    app.post_anon(
        "/auth/login",
        json!({ "email": "owner@example.com", "password": "brand new pass", "token_name": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}

/// Mutation: move `v.finish()?` below `link::consume` -> the good password afterwards is a 410.
#[sqlx::test]
async fn reset_refuses_a_weak_password_without_spending_the_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": token, "new_password": "short" }),
    )
    .await
    .expect_invalid("new_password");
    app.post_anon(
        "/auth/reset",
        json!({ "token": token, "new_password": "long enough now" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
}

#[sqlx::test]
async fn reset_links_are_single_use_expire_and_are_reset_links_only(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap(&app).await;
    let verify_token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": verify_token, "new_password": "long enough now" }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a verify link is not a reset link"
    );
    app.post_anon("/auth/verify", json!({ "token": verify_token }))
        .await
        .expect(StatusCode::NO_CONTENT);

    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": token, "new_password": "long enough now" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": token, "new_password": "long enough now" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");

    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    sqlx::query("update mail_tokens set expires_at = now() - interval '1 second' where user_id = $1 and used_at is null")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": token, "new_password": "long enough now" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");

    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": "nope", "new_password": "long enough now" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "token");
}

/// The send is off the request path, which is what makes the two branches cost the same awaited
/// work: whatever the address, `forgot` hits the limiter, runs one `select` and answers.
///
/// No sleeps and no stopwatch. The sink is held shut, so the mail cannot have gone out at the
/// moment the answer arrives; releasing it and waiting for the background task is what delivers
/// it -- which only works because something other than the request is carrying the send.
///
/// Mutation: await `mail::send_link` in the handler instead of handing it to `mail_tasks` -> the
/// handler blocks on the shut gate for the whole `SEND_TIMEOUT`, the send is abandoned as failed,
/// no token is stored, and the last assertion reads `left: 0, right: 1`.
#[sqlx::test]
async fn forgot_answers_without_waiting_for_the_mailer(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;
    app.mail().hold();

    app.post_anon("/auth/forgot", json!({ "email": "owner@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    assert_eq!(
        reset_mails(&app, "owner@example.com"),
        0,
        "the gate is still shut, so the answer did not wait for the mailer"
    );

    app.mail().release();
    app.settle().await;
    assert_eq!(
        reset_mails(&app, "owner@example.com"),
        1,
        "the send outlived the request and finished once the relay let it"
    );
}
