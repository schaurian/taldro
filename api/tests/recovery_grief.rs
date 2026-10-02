//! Self-service recovery cannot be griefed by a thief who holds the password and a live session
//! (issue #319).
//!
//! The reset link is the owner's way back in, and it ends the thief's session when it is spent. So
//! nothing that session can do may take the link away: not a `POST /me/password` (which used to end
//! every open link, the reset link with the rest), not one landing while the reset mail is on its
//! way (which used to keep the link from being stored), and not a `POST /me/email` (which used to
//! start the one per-account cooldown `POST /auth/forgot` also answers to).
//!
//! What still ends a reset link is unchanged: a completed reset, `taldro set-password` and a
//! completed email change (tests/credential_change.rs, tests/credential_race.rs) -- the link
//! still in the mail when one of them completes included.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use std::time::{Duration, Instant};

const OWNER: &str = "owner@example.com";
/// The password the thief has: the one every test account starts with.
const LEAKED: &str = "correct horse";
const OWNERS_NEW: &str = "owner's new pass";

async fn thief_session(app: &App) -> String {
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": OWNER, "password": LEAKED, "token_name": "thief" }),
        )
        .await
        .expect(StatusCode::OK);
    res.json()["token"].as_str().expect("a token").to_owned()
}

async fn change_password(app: &App, token: &str, current: &str, new: &str) {
    app.post(
        "/me/password",
        token,
        json!({ "current_password": current, "new_password": new }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
}

async fn forgot(app: &App) {
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    app.settle().await;
}

/// The owner spends `link` and the account is theirs again: the thief's session is gone and the
/// new password signs in.
async fn owner_recovers(app: &App, link: &str, thief: &str) {
    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": link, "new_password": OWNERS_NEW }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NO_CONTENT,
        "the owner's reset link: {}",
        res.text()
    );
    app.get("/me", thief).await.expect(StatusCode::UNAUTHORIZED);
    app.post_anon(
        "/auth/login",
        json!({ "email": OWNER, "password": OWNERS_NEW, "token_name": "owner" }),
    )
    .await
    .expect(StatusCode::OK);
}

/// The thief changes the password -- to itself, and then to something else -- after the reset mail
/// went out. Each change used to end every open link, so a thief looping on `POST /me/password`
/// voided every reset link as it was mailed.
///
/// Mutation: end every open link on a `Session` password change again (`invalidate_all` for both
/// authorities in `replace_password`) -> "the owner's reset link" reads 410 token_used.
#[sqlx::test]
async fn a_thiefs_password_changes_do_not_void_the_owners_reset_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;
    let thief = thief_session(&app).await;
    forgot(&app).await;
    let link = link_token(&app.mail().last_to(OWNER).expect("the reset mail"));

    change_password(&app, &thief, LEAKED, LEAKED).await;
    change_password(&app, &thief, LEAKED, "thief's pass").await;

    owner_recovers(&app, &link, &thief).await;
}

/// The thief's change lands while the reset mail is still on its way. The store used to re-check
/// the password hash it read, find it changed and store nothing, so the owner received a link that
/// answered 404 -- and a thief changing the password in a loop kept every send in that window.
///
/// Mutation: re-check the password for a reset link again (`Still::Unchanged` in `forgot`) -> "the
/// owner's reset link" reads 404 not_found. MUST-RUN mutation: `POST /me/password` moves
/// `credential_resets` too (the `Session` update in `replace_password`) -> the same 404.
#[sqlx::test]
async fn a_reset_link_mailed_across_a_thiefs_password_change_is_still_stored(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;
    let thief = thief_session(&app).await;

    app.mail().hold();
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    let deadline = Instant::now() + Duration::from_secs(30);
    while app.mail().waiting() < 1 {
        assert!(
            Instant::now() < deadline,
            "the reset mail never reached the sink"
        );
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    change_password(&app, &thief, LEAKED, "thief's pass").await;
    app.mail().release();
    app.settle().await;

    let link = link_token(&app.mail().last_to(OWNER).expect("the reset mail went out"));
    owner_recovers(&app, &link, &thief).await;
}

/// The thief asks for an email change, which mails a link to the thief's address. That mail used
/// to start the account's one cooldown, so `POST /auth/forgot` sent the owner nothing until it ran
/// out -- and the thief could start it again the moment it did.
///
/// Mutation: read the account-wide cooldown in `forgot` again (`cooldown_remaining` instead of
/// `reset_cooldown_remaining`) -> "no reset mail reached the owner".
#[sqlx::test]
async fn a_thiefs_email_change_does_not_mute_forgot(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap_verified(&app).await;
    // The registration's verify mail started the cooldown too; move it out of the way, so what is
    // under test is the thief's mail alone.
    sqlx::query(
        "update mail_tokens set created_at = created_at - interval '1 day' where user_id = $1",
    )
    .bind(s.user_id)
    .execute(&pool)
    .await
    .unwrap();
    let thief = thief_session(&app).await;
    app.post(
        "/me/email",
        &thief,
        json!({ "new_email": "thief@example.com", "current_password": LEAKED }),
    )
    .await
    .expect(StatusCode::ACCEPTED);

    forgot(&app).await;

    let mail = app
        .mail()
        .last_to(OWNER)
        .filter(|m| m.body.contains("/reset?token="))
        .expect("no reset mail reached the owner");
    owner_recovers(&app, &link_token(&mail), &thief).await;
}
