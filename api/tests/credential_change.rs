//! A credential change ends every open mail link of the account (design, "Mail" and
//! "Security notes"): not only the links of the kind that was just spent.
//!
//! The attack this closes: a leaked password lets a thief ask for an email change towards their
//! own address and hold the confirmation link for its whole TTL. The owner's remedy -- reset the
//! password -- used to leave that link alive, so the thief could spend it afterwards, move the
//! account onto their address and reset it from there.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

async fn change_email(app: &App, token: &str, new_email: &str) -> Resp {
    app.post(
        "/me/email",
        token,
        json!({ "new_email": new_email, "current_password": "correct horse" }),
    )
    .await
}

/// `POST /auth/forgot` and the wait for the reset mail it starts in the background.
async fn forgot(app: &App, email: &str) -> Resp {
    let res = app
        .post_anon("/auth/forgot", json!({ "email": email }))
        .await;
    app.settle().await;
    res
}

async fn login(app: &App, email: &str, password: &str) -> Resp {
    app.post_anon(
        "/auth/login",
        json!({ "email": email, "password": password, "token_name": "another device" }),
    )
    .await
}

fn gone_used(res: &Resp) {
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
}

/// Mutation: drop `link::invalidate_all` from `replace_password`, which `reset` ends in -> the held
/// email-change link answers 204 and the account moves to the address in it.
#[sqlx::test]
async fn a_completed_reset_ends_an_open_email_change_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    change_email(&app, &s.token, "elsewhere@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let held = link_token(&app.mail().last_to("elsewhere@example.com").unwrap());

    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let reset = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": reset, "new_password": "brand new pass" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    let res = app
        .post_anon("/auth/verify", json!({ "token": held }))
        .await;
    gone_used(&res);
    let fresh = login(&app, "owner@example.com", "brand new pass")
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let me = app.get("/me", &fresh).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com", "the account did not move");
}

/// Mutation: drop `link::invalidate_all` from `replace_password`, which `change_password` ends in
/// -> the held email-change link answers 204 after the password was changed.
#[sqlx::test]
async fn a_password_change_ends_an_open_email_change_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    change_email(&app, &s.token, "elsewhere@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let held = link_token(&app.mail().last_to("elsewhere@example.com").unwrap());

    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "correct horse", "new_password": "brand new pass" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    let res = app
        .post_anon("/auth/verify", json!({ "token": held }))
        .await;
    gone_used(&res);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
}

/// The mirror: a reset link left behind in the address the account just moved off.
/// Mutation: drop `link::invalidate_all` from the email-change branch of `verify` -> the old
/// mailbox's reset link still sets a password on the account it no longer owns.
#[sqlx::test]
async fn a_completed_email_change_ends_an_open_reset_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let stale = link_token(&app.mail().last_to("owner@example.com").unwrap());

    change_email(&app, &s.token, "new@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let confirm = link_token(&app.mail().last_to("new@example.com").unwrap());
    app.post_anon("/auth/verify", json!({ "token": confirm }))
        .await
        .expect(StatusCode::NO_CONTENT);

    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": stale, "new_password": "brand new pass" }),
        )
        .await;
    gone_used(&res);
    login(&app, "new@example.com", "brand new pass")
        .await
        .expect(StatusCode::UNAUTHORIZED);
    login(&app, "new@example.com", "correct horse")
        .await
        .expect(StatusCode::OK);
}

/// The whole chain, as the review probed it: a thief with the password parks an email-change link,
/// the owner resets, and afterwards the link must be dead and the owner's new password must work.
/// Mutation: drop `link::invalidate_all` from `replace_password` -> `POST /auth/verify` answers 204
/// here.
#[sqlx::test]
async fn a_leaked_password_cannot_be_parked_in_an_email_change_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;

    // The thief has the password and nothing else: they sign in like anybody would.
    let thief = login(&app, "owner@example.com", "correct horse")
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    change_email(&app, &thief, "thief@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let parked = link_token(&app.mail().last_to("thief@example.com").unwrap());

    // The owner does the documented remedy.
    forgot(&app, "owner@example.com")
        .await
        .expect(StatusCode::ACCEPTED);
    let reset = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": reset, "new_password": "brand new pass" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    // The thief opens the parked link afterwards.
    let res = app
        .post_anon("/auth/verify", json!({ "token": parked }))
        .await;
    assert_ne!(
        res.status,
        StatusCode::NO_CONTENT,
        "the parked link still moved the account: {}",
        res.text()
    );
    gone_used(&res);
    assert_eq!(
        app.get("/me", &thief).await.status,
        StatusCode::UNAUTHORIZED,
        "the reset revoked the thief's session"
    );
    login(&app, "thief@example.com", "correct horse")
        .await
        .expect(StatusCode::UNAUTHORIZED);
    let owner = login(&app, "owner@example.com", "brand new pass")
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let me = app.get("/me", &owner).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
}
