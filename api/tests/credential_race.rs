//! A credential change cannot be undone by a request that was already in flight when it committed
//! (issue #312).
//!
//! Every request that acts on a password reads the account's hash, verifies it -- queueing for the
//! argon2 memory budget first -- and only then writes. A password change that commits in between
//! used to be invisible to that write: a login with the old password minted a working token after
//! the reset, a thief's `POST /me/password` wrote the leaked password back over the operator's, and
//! a thief's `POST /me/email` stored an email-change link after the reset had ended every link. The
//! remedy for a leaked password did not evict a thief who kept a request in flight.
//!
//! Each race is made deterministic the way the adversary's reproductions made it: the test holds
//! the memory budget, so the request parks there right after it read the hash, and waits for
//! [`Budget::waiting`](taldro::capacity::Budget::waiting) to say it got there rather than sleeping.
//! The change then commits, the budget is let go, and the request finishes with what it read.
//! `taldro set-password` hashes on its own thread without the budget, so it simply runs while the
//! request is parked; `POST /auth/reset` needs the budget itself and has to be let through first
//! (see [`across_reset`]).

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::{Connection, PgPool};
use std::future::Future;
use std::sync::Arc;
use std::time::{Duration, Instant};
use taldro::capacity::{ARGON2_MIB, BLOCKING_BUDGET_MIB};
use uuid::Uuid;

const OWNER: &str = "owner@example.com";
/// The password the thief has: the one every test account starts with.
const LEAKED: &str = "correct horse";
/// What the operator sets with `taldro set-password`.
const OPERATOR: &str = "operator pass";
/// What the owner sets through a reset link.
const OWNERS_NEW: &str = "owner's new pass";
const THIEF_MAIL: &str = "thief@example.com";

/// Whether `candidate` is the password of `email` now, read from the row, so asking costs no
/// session and no budget.
async fn password_is(pool: &PgPool, email: &str, candidate: &str) -> bool {
    let mut conn = acquire(pool).await;
    let hash: String = sqlx::query_scalar("select password_hash from users where email = $1")
        .bind(email)
        .fetch_one(&mut *conn)
        .await
        .expect("the account exists");
    taldro::auth::password::verify(candidate, &hash)
}

async fn tokens_of(pool: &PgPool, user_id: Uuid) -> i64 {
    let mut conn = acquire(pool).await;
    sqlx::query_scalar("select count(*) from api_tokens where user_id = $1")
        .bind(user_id)
        .fetch_one(&mut *conn)
        .await
        .unwrap()
}

/// Links of `kind` that could still be redeemed.
async fn open_links(pool: &PgPool, user_id: Uuid, kind: &str) -> i64 {
    let mut conn = acquire(pool).await;
    sqlx::query_scalar(
        "select count(*) from mail_tokens where user_id = $1 and kind = $2 and used_at is null",
    )
    .bind(user_id)
    .bind(kind)
    .fetch_one(&mut *conn)
    .await
    .unwrap()
}

async fn account_exists(pool: &PgPool, user_id: Uuid) -> bool {
    let mut conn = acquire(pool).await;
    sqlx::query_scalar("select exists(select 1 from users where id = $1)")
        .bind(user_id)
        .fetch_one(&mut *conn)
        .await
        .unwrap()
}

async fn email_of(pool: &PgPool, user_id: Uuid) -> String {
    let mut conn = acquire(pool).await;
    sqlx::query_scalar("select email from users where id = $1")
        .bind(user_id)
        .fetch_one(&mut *conn)
        .await
        .unwrap()
}

async fn login(app: &App, email: &str, password: &str) -> Resp {
    app.post_anon(
        "/auth/login",
        json!({ "email": email, "password": password, "token_name": "in flight" }),
    )
    .await
}

fn token_of(res: Resp) -> String {
    res.json()["token"].as_str().expect("a token").to_owned()
}

/// The id of the one token of the account that is not the one `token` is.
async fn other_token_id(app: &App, token: &str) -> Uuid {
    let list = app.get("/me/tokens", token).await.expect(StatusCode::OK);
    let others: Vec<Value> = list
        .json()
        .as_array()
        .unwrap()
        .iter()
        .filter(|t| t["current"] == false)
        .cloned()
        .collect();
    assert_eq!(others.len(), 1, "exactly one other token: {others:?}");
    Uuid::parse_str(others[0]["id"].as_str().unwrap()).unwrap()
}

fn refused(res: &Resp, code: &str, what: &str) {
    assert_eq!(
        res.status,
        StatusCode::UNAUTHORIZED,
        "{what}: {}",
        res.text()
    );
    assert_eq!(res.code(), code, "{what}");
}

/// Waits until `n` acquisitions are queued on the app's memory budget.
async fn parked_on_budget(app: &App, n: usize) {
    let deadline = Instant::now() + LOCK_WAIT;
    while app.state.budget.waiting() < n {
        assert!(
            Instant::now() < deadline,
            "{} of {n} were queued on the budget within {LOCK_WAIT:?}",
            app.state.budget.waiting()
        );
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
}

/// Waits until `n` sends are held at the mail sink's shut gate.
async fn parked_in_send(app: &App, n: usize) {
    let deadline = Instant::now() + LOCK_WAIT;
    while app.mail().waiting() < n {
        assert!(
            Instant::now() < deadline,
            "{} of {n} sends reached the sink within {LOCK_WAIT:?}",
            app.mail().waiting()
        );
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
}

/// Waits until at least `n` backends of this test's database are waiting on a lock.
/// `wait_until_lock_blocked` with a count, for the tests that queue two requests one behind the
/// other; the poll excludes its own backend, and the transaction a test holds open is idle.
async fn lock_waiters(pool: &PgPool, n: i64) {
    let deadline = Instant::now() + LOCK_WAIT;
    let mut conn = acquire(pool).await;
    loop {
        let waiting: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
              where datname = current_database() and wait_event_type = 'Lock'
                and pid <> pg_backend_pid()",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if waiting >= n {
            return;
        }
        assert!(
            Instant::now() < deadline,
            "{waiting} of {n} backends were waiting on a lock within {LOCK_WAIT:?}"
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

/// Runs `request` until it has read the password hash and parked on the memory budget, runs
/// `taldro set-password <email>` to completion meanwhile, then lets the request finish.
async fn across_set_password<T: Send + 'static>(
    app: &Arc<App>,
    pool: &PgPool,
    email: &str,
    request: impl Future<Output = T> + Send + 'static,
) -> T {
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let task = tokio::spawn(request);
    parked_on_budget(app, 1).await;
    taldro::auth::set_password::set_password(pool, email, OPERATOR)
        .await
        .expect("set-password");
    assert!(
        password_is(pool, email, OPERATOR).await,
        "set-password committed"
    );
    drop(everything);
    task.await.expect("the request task")
}

/// The same across `POST /auth/reset` with `link`, which hashes too and so needs the budget itself.
///
/// The budget's queue is fair, so the order the three wait in is the order they are served: the
/// reset first, then a placeholder, then the request. One argon2's worth is let go, and the reset
/// takes it; when its hash is done the permit passes to the placeholder, not to the request -- so
/// the request stays parked, holding the hash it read before the reset, until the reset has
/// answered. Only then does the rest of the budget go.
async fn across_reset<T: Send + 'static>(
    app: &Arc<App>,
    link: String,
    request: impl Future<Output = T> + Send + 'static,
) -> T {
    let budget = app.state.budget.clone();
    let rest = budget.hold(BLOCKING_BUDGET_MIB - ARGON2_MIB).await;
    let one = budget.hold(ARGON2_MIB).await;
    let reset = {
        let app = app.clone();
        tokio::spawn(async move {
            app.post_anon(
                "/auth/reset",
                json!({ "token": link, "new_password": OWNERS_NEW }),
            )
            .await
        })
    };
    parked_on_budget(app, 1).await;
    let placeholder = {
        let budget = budget.clone();
        tokio::spawn(async move { budget.hold(ARGON2_MIB).await })
    };
    parked_on_budget(app, 2).await;
    let task = tokio::spawn(request);
    parked_on_budget(app, 3).await;
    drop(one);
    reset
        .await
        .expect("the reset task")
        .expect(StatusCode::NO_CONTENT);
    drop(rest);
    let out = task.await.expect("the request task");
    drop(placeholder.await.expect("the placeholder"));
    out
}

/// A reset link for the owner, from `POST /auth/forgot`.
async fn reset_link(app: &App) -> String {
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    app.settle().await;
    link_token(&app.mail().last_to(OWNER).expect("a reset mail"))
}

/// An error document without its `request_id`, which is the one field that differs between any
/// two answers.
fn without_request_id(res: &Resp) -> Value {
    let mut body = res.json();
    let id = body["error"]
        .as_object_mut()
        .expect("an error document")
        .remove("request_id");
    assert!(
        id.is_some(),
        "every error carries a request_id: {}",
        res.text()
    );
    body
}

/// A login with the password the owner just replaced must be answered exactly as a wrong password
/// is, and must leave no token behind.
async fn refused_like_a_wrong_password(app: &App, pool: &PgPool, user_id: Uuid, res: Resp) {
    let wrong = login(app, OWNER, "not the password").await;
    assert_eq!(
        res.status,
        wrong.status,
        "the login in flight: {}",
        res.text()
    );
    assert_eq!(
        without_request_id(&res),
        without_request_id(&wrong),
        "the same body as a wrong password"
    );
    assert_eq!(
        tokens_of(pool, user_id).await,
        0,
        "no token was minted with the old password"
    );
}

/// What a thief's email change in flight must have left: nothing that moves the account.
async fn no_email_change_survived(app: &App, pool: &PgPool, user_id: Uuid) {
    assert_eq!(
        open_links(pool, user_id, "email_change").await,
        0,
        "an email-change link outlived the credential change"
    );
    if let Some(mail) = app.mail().last_to(THIEF_MAIL) {
        let res = app
            .post_anon("/auth/verify", json!({ "token": link_token(&mail) }))
            .await;
        assert_ne!(
            res.status,
            StatusCode::NO_CONTENT,
            "the link mailed to the thief moved the account"
        );
    }
    assert_eq!(
        email_of(pool, user_id).await,
        OWNER,
        "the account did not move"
    );
}

fn change_email_as(app: &Arc<App>, token: &str) -> impl Future<Output = Resp> + Send + 'static {
    let (app, token) = (app.clone(), token.to_owned());
    async move {
        app.post(
            "/me/email",
            &token,
            json!({ "new_email": THIEF_MAIL, "current_password": LEAKED }),
        )
        .await
    }
}

fn change_password_as(
    app: &Arc<App>,
    token: &str,
    new: &'static str,
) -> impl Future<Output = Resp> + Send + 'static {
    let (app, token) = (app.clone(), token.to_owned());
    async move {
        app.post(
            "/me/password",
            &token,
            json!({ "current_password": LEAKED, "new_password": new }),
        )
        .await
    }
}

/// R1. A login with the old password, parked after it read the hash, while the operator runs
/// `taldro set-password`.
///
/// MUST-RUN mutation: drop the `password_unchanged` re-check from `login` -> 200, and the minted
/// token answers `GET /me`: "the login in flight" reads 200 against 401.
#[sqlx::test]
async fn r1_a_login_in_flight_across_set_password_mints_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let res = across_set_password(&app, &pool, OWNER, {
        let app = app.clone();
        async move { login(&app, OWNER, LEAKED).await }
    })
    .await;
    refused_like_a_wrong_password(&app, &pool, s.user_id, res).await;
}

/// R1 against the reset link, the remedy the design documents for a leaked password.
///
/// MUST-RUN mutation: as R1.
#[sqlx::test]
async fn r1r_a_login_in_flight_across_a_reset_mints_nothing(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let link = reset_link(&app).await;
    let res = across_reset(&app, link, {
        let app = app.clone();
        async move { login(&app, OWNER, LEAKED).await }
    })
    .await;
    refused_like_a_wrong_password(&app, &pool, s.user_id, res).await;
    assert!(password_is(&pool, OWNER, OWNERS_NEW).await);
}

/// R2. The thief's own `POST /me/password` -- current and new both the leaked password -- parked
/// after it read the hash, while the operator runs `taldro set-password`.
///
/// MUST-RUN mutation: drop `and password_hash = $3` from the `Session` arm of `replace_password`
/// -> "unauthorized" against "invalid_credentials": set-password ended the thief's session as well,
/// so the session re-check still refuses. The mutation that writes the password back is R2S's.
#[sqlx::test]
async fn r2_a_password_change_in_flight_across_set_password_changes_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let res = across_set_password(
        &app,
        &pool,
        OWNER,
        change_password_as(&app, &s.token, LEAKED),
    )
    .await;
    assert!(
        password_is(&pool, OWNER, OPERATOR).await && !password_is(&pool, OWNER, LEAKED).await,
        "the operator's password stands; the thief's answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "invalid_credentials", "the thief's password change");
    assert_eq!(tokens_of(&pool, s.user_id).await, 0);
}

/// R2 against the reset link.
///
/// MUST-RUN mutation: as R2, and red the same way.
#[sqlx::test]
async fn r2r_a_password_change_in_flight_across_a_reset_changes_nothing(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let link = reset_link(&app).await;
    let res = across_reset(&app, link, change_password_as(&app, &s.token, LEAKED)).await;
    assert!(
        password_is(&pool, OWNER, OWNERS_NEW).await && !password_is(&pool, OWNER, LEAKED).await,
        "the reset stands; the thief's answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "invalid_credentials", "the thief's password change");
    assert_eq!(tokens_of(&pool, s.user_id).await, 0);
}

/// R2 where the thief holds the owner's own bearer token, as a stolen one is: the owner changes the
/// password from that very session, which `POST /me/password` keeps, so the session re-check has
/// nothing to catch -- only the hash compared on the row it writes stops the thief's change,
/// verified with the old password, from writing that password back over the owner's.
///
/// The owner's change goes through a second app on the same database, a second replica of the
/// instance, so that it does not queue behind the thief on the budget this test holds.
///
/// MUST-RUN mutation: drop `and password_hash = $3` from the `Session` arm of `replace_password`
/// -> 204, and "the owner's new password stands" fails.
#[sqlx::test]
async fn r2s_a_password_change_in_flight_across_the_owners_own_change_changes_nothing(
    pool: PgPool,
) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let replica = App::new(pool.clone());
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let thief = tokio::spawn(change_password_as(&app, &s.token, LEAKED));
    parked_on_budget(&app, 1).await;
    replica
        .post(
            "/me/password",
            &s.token,
            json!({ "current_password": LEAKED, "new_password": OWNERS_NEW }),
        )
        .await
        .expect(StatusCode::NO_CONTENT);
    drop(everything);
    let res = thief.await.unwrap();
    assert!(
        password_is(&pool, OWNER, OWNERS_NEW).await && !password_is(&pool, OWNER, LEAKED).await,
        "the owner's new password stands; the thief's answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "invalid_credentials", "the thief's password change");
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// R3. The thief's `POST /me/email`, parked after it read the hash, while the operator runs
/// `taldro set-password` -- #241's attack, reached through a race.
///
/// MUST-RUN mutation: drop the `Still::Unchanged` check from `send_link` -> 202, the link is
/// stored after `invalidate_all` ran, and "the thief's email change" reads 202 against 401.
#[sqlx::test]
async fn r3_an_email_change_in_flight_across_set_password_leaves_no_link(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let res = across_set_password(&app, &pool, OWNER, change_email_as(&app, &s.token)).await;
    refused(&res, "invalid_credentials", "the thief's email change");
    no_email_change_survived(&app, &pool, s.user_id).await;
}

/// R3 against the reset link.
///
/// MUST-RUN mutation: as R3.
#[sqlx::test]
async fn r3r_an_email_change_in_flight_across_a_reset_leaves_no_link(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let link = reset_link(&app).await;
    let res = across_reset(&app, link, change_email_as(&app, &s.token)).await;
    refused(&res, "invalid_credentials", "the thief's email change");
    no_email_change_survived(&app, &pool, s.user_id).await;
    assert!(password_is(&pool, OWNER, OWNERS_NEW).await);
}

/// The owner revokes a stolen session while the thief's password change from it is in flight: the
/// change must not go ahead on a session that no longer exists, and must not keep it.
///
/// MUST-RUN mutation: drop the `session_live` check from the `Session` arm of `replace_password`
/// -> 204 and the thief's password is the account's.
#[sqlx::test]
async fn a_password_change_whose_session_was_revoked_in_flight_changes_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let owner = token_of(login(&app, OWNER, LEAKED).await.expect(StatusCode::OK));
    let stolen = other_token_id(&app, &owner).await;
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let thief = tokio::spawn(change_password_as(&app, &s.token, "thief's pass"));
    parked_on_budget(&app, 1).await;
    app.delete(&format!("/me/tokens/{stolen}"), &owner)
        .await
        .expect(StatusCode::NO_CONTENT);
    drop(everything);
    let res = thief.await.unwrap();
    assert!(
        password_is(&pool, OWNER, LEAKED).await && !password_is(&pool, OWNER, "thief's pass").await,
        "the password is unchanged; the thief's answer was {} {}",
        res.status,
        res.text()
    );
    refused(
        &res,
        "unauthorized",
        "a password change from a revoked session",
    );
    app.get("/me", &owner).await.expect(StatusCode::OK);
}

/// The same for `POST /me/email`: a session revoked while its email change was in flight leaves
/// no link behind.
///
/// Mutation: drop the `session` half of the `Still::Unchanged` check in `send_link` -> 202 and an
/// open email-change link.
#[sqlx::test]
async fn an_email_change_whose_session_was_revoked_in_flight_leaves_no_link(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let owner = token_of(login(&app, OWNER, LEAKED).await.expect(StatusCode::OK));
    let stolen = other_token_id(&app, &owner).await;
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let thief = tokio::spawn(change_email_as(&app, &s.token));
    parked_on_budget(&app, 1).await;
    app.delete(&format!("/me/tokens/{stolen}"), &owner)
        .await
        .expect(StatusCode::NO_CONTENT);
    drop(everything);
    let res = thief.await.unwrap();
    refused(
        &res,
        "unauthorized",
        "an email change from a revoked session",
    );
    no_email_change_survived(&app, &pool, s.user_id).await;
}

/// `DELETE /me` verifies the password too, and deleting is the one change nothing undoes: a
/// thief's deletion in flight across `set-password` must not go through.
///
/// MUST-RUN mutation: compare nothing after `delete_me` locks the account row -> "unauthorized"
/// against "invalid_credentials": set-password ended the session too, and the session re-check
/// still refuses. The mutation that deletes the account is the shared-session test's, below.
#[sqlx::test]
async fn an_account_deletion_in_flight_across_set_password_deletes_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    // An editor, not the owner: an owner's deletion is refused as `last_owner` whatever happens.
    let member = direct_member(&pool, s.inventory_id, "member@example.com", "editor").await;
    let res = across_set_password(&app, &pool, "member@example.com", {
        let (app, token) = (app.clone(), member.token.clone());
        async move {
            app.delete_with("/me", &token, json!({ "password": LEAKED }))
                .await
        }
    })
    .await;
    assert!(
        account_exists(&pool, member.user_id).await,
        "the account was deleted; the answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "invalid_credentials", "the deletion in flight");
}

/// A deletion in flight from the session the owner changes the password with -- a stolen bearer is
/// the owner's own token -- so only the hash compared on the locked row can stop it. The owner's
/// change goes through a second app on the same database, as in R2S.
///
/// MUST-RUN mutation: compare nothing after `delete_me` locks the account row -> 204 and the
/// account is gone.
#[sqlx::test]
async fn an_account_deletion_in_flight_across_the_owners_own_change_deletes_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let member = direct_member(&pool, s.inventory_id, "member@example.com", "editor").await;
    let replica = App::new(pool.clone());
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let thief = {
        let (app, token) = (app.clone(), member.token.clone());
        tokio::spawn(async move {
            app.delete_with("/me", &token, json!({ "password": LEAKED }))
                .await
        })
    };
    parked_on_budget(&app, 1).await;
    replica
        .post(
            "/me/password",
            &member.token,
            json!({ "current_password": LEAKED, "new_password": OWNERS_NEW }),
        )
        .await
        .expect(StatusCode::NO_CONTENT);
    drop(everything);
    let res = thief.await.unwrap();
    assert!(
        account_exists(&pool, member.user_id).await,
        "the account was deleted; the answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "invalid_credentials", "the deletion in flight");
}

/// And a deletion from a session revoked while it was in flight.
///
/// Mutation: drop the `session_live` check from `delete_me` -> 204 and the account is gone.
#[sqlx::test]
async fn an_account_deletion_whose_session_was_revoked_in_flight_deletes_nothing(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let member = direct_member(&pool, s.inventory_id, "member@example.com", "editor").await;
    let device = token_of(
        login(&app, "member@example.com", LEAKED)
            .await
            .expect(StatusCode::OK),
    );
    let stolen = other_token_id(&app, &device).await;
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let thief = {
        let (app, token) = (app.clone(), member.token.clone());
        tokio::spawn(async move {
            app.delete_with("/me", &token, json!({ "password": LEAKED }))
                .await
        })
    };
    parked_on_budget(&app, 1).await;
    app.delete(&format!("/me/tokens/{stolen}"), &device)
        .await
        .expect(StatusCode::NO_CONTENT);
    drop(everything);
    let res = thief.await.unwrap();
    assert!(
        account_exists(&pool, member.user_id).await,
        "the account was deleted; the answer was {} {}",
        res.status,
        res.text()
    );
    refused(&res, "unauthorized", "a deletion from a revoked session");
}

/// `POST /me/tokens` verifies no password, but it mints a credential on the strength of a session
/// -- and a reset is exactly the step that ends that session. An API token minted by a request
/// that was in flight when the reset committed would be a credential the reset did not end.
///
/// The test's own transaction stands in for the reset, because the window here is not the budget
/// but the few statements between the extractor and the insert: it holds the account row, as a
/// reset and `set-password` hold it, while the request queues behind it, then does what
/// `replace_password` does -- a new hash and every token of the account gone -- and commits.
///
/// MUST-RUN mutation: drop the `account_held` + `session_live` pair from `create_token` -> 201,
/// and the new token outlives the reset.
#[sqlx::test]
async fn an_api_token_minted_across_a_reset_does_not_outlive_it(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let mut conn = acquire(&pool).await;
    let mut reset = conn.begin().await.unwrap();
    sqlx::query("select id from users where id = $1 for update")
        .bind(s.user_id)
        .execute(&mut *reset)
        .await
        .unwrap();
    let mint = {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.post("/me/tokens", &token, json!({ "name": "persistence" }))
                .await
        })
    };
    lock_waiters(&pool, 1).await;
    let hash = taldro::auth::password::hash(OPERATOR).unwrap();
    sqlx::query("update users set password_hash = $2 where id = $1")
        .bind(s.user_id)
        .bind(hash)
        .execute(&mut *reset)
        .await
        .unwrap();
    sqlx::query("delete from api_tokens where user_id = $1")
        .bind(s.user_id)
        .execute(&mut *reset)
        .await
        .unwrap();
    reset.commit().await.unwrap();
    let res = mint.await.unwrap();
    assert_eq!(
        tokens_of(&pool, s.user_id).await,
        0,
        "a token minted across the reset survived it; the answer was {} {}",
        res.status,
        res.text()
    );
    refused(
        &res,
        "unauthorized",
        "a token minted from a session the reset ended",
    );
}

/// The mirror of R3, through `POST /auth/forgot`: a reset mail on its way to the address the
/// account is moving off. The move ends every open link (#241); a link stored after it, because its
/// mail was still in flight, would let the old mailbox reset the account it no longer names.
///
/// Mutation: drop the `Still::Unchanged` check from `send_link` -> the stale link resets the
/// password: 204 against 404.
#[sqlx::test]
async fn a_reset_link_mailed_across_an_email_change_is_never_stored(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    app.post(
        "/me/email",
        &s.token,
        json!({ "new_email": "new@example.com", "current_password": LEAKED }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    let confirm = link_token(&app.mail().last_to("new@example.com").unwrap());

    app.mail().hold();
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    parked_in_send(&app, 1).await;
    app.post_anon("/auth/verify", json!({ "token": confirm }))
        .await
        .expect(StatusCode::NO_CONTENT);
    app.mail().release();
    app.settle().await;

    let stale = link_token(&app.mail().last_to(OWNER).expect("the reset mail went out"));
    let res = app
        .post_anon(
            "/auth/reset",
            json!({ "token": stale, "new_password": "old mailbox's pass" }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "the reset link mailed to the old address: {}",
        res.text()
    );
    assert!(password_is(&pool, "new@example.com", LEAKED).await);
}

/// Spends `link` as the reset it names and returns the answer.
async fn spend_reset(app: &App, link: &str, password: &str) -> Resp {
    app.post_anon(
        "/auth/reset",
        json!({ "token": link, "new_password": password }),
    )
    .await
}

/// Asks `POST /auth/forgot` for a reset mail and holds that mail at the sink's shut gate.
async fn forgot_held_in_send(app: &App) {
    app.mail().hold();
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    parked_in_send(app, 1).await;
}

/// `taldro set-password` completes while a reset mail is on its way. It ends every open link, reset
/// links included, but only those already stored; the one in flight used to be stored after it and
/// reset the account the operator had just taken back (the adversary's
/// `probe_inflight_reset_survives_set_password`, against #389).
///
/// MUST-RUN mutation: `set_password` takes back the `credential_resets` move `replace_password`
/// made -> "the reset link mailed across set-password" reads 204 against 404.
#[sqlx::test]
async fn a_reset_link_mailed_across_set_password_is_never_stored(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    bootstrap_verified(&app).await;

    forgot_held_in_send(&app).await;
    taldro::auth::set_password::set_password(&pool, OWNER, OPERATOR)
        .await
        .expect("set-password");
    app.mail().release();
    app.settle().await;

    let stale = link_token(&app.mail().last_to(OWNER).expect("the reset mail went out"));
    let res = spend_reset(&app, &stale, "stale link's pass").await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "the reset link mailed across set-password: {}",
        res.text()
    );
    assert!(password_is(&pool, OWNER, OPERATOR).await);
}

/// The same across a completed reset: the owner spends an earlier link while a second reset mail
/// is on its way. The second link used to be stored after the reset had ended every link (the
/// adversary's `probe_inflight_reset_survives_completed_reset`, against #389).
///
/// MUST-RUN mutation: `reset` takes back the `credential_resets` move `replace_password` made ->
/// "the reset link mailed across a completed reset" reads 204 against 404. MUST-RUN mutation:
/// `send_link` does not compare `credential_resets` -> the same, and in the set-password test.
#[sqlx::test]
async fn a_reset_link_mailed_across_a_completed_reset_is_never_stored(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    bootstrap_verified(&app).await;
    let earlier = reset_link(&app).await;

    forgot_held_in_send(&app).await;
    spend_reset(&app, &earlier, OWNERS_NEW)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.mail().release();
    app.settle().await;

    let stale = link_token(&app.mail().last_to(OWNER).expect("the reset mail went out"));
    assert_ne!(stale, earlier, "the second reset mail went out");
    let res = spend_reset(&app, &stale, "stale link's pass").await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "the reset link mailed across a completed reset: {}",
        res.text()
    );
    assert!(password_is(&pool, OWNER, OWNERS_NEW).await);
}

/// The store's re-check reads the account row `for share`, which is what makes it wait for an
/// email change that is between its `update users` and its commit. A plain read saw the old
/// address, which that change had not committed yet, and stored the link after the change's own
/// `invalidate_all` had run: a live reset link in the mailbox the account had just left.
///
/// The test holds an open reset link's row, which the email change has to end, so the change stops
/// there with the account row taken and the new address written; the held reset mail is let go,
/// its store queues on the account row; the link row is let go.
///
/// MUST-RUN mutation: drop `for share` from `Still::Address`'s re-check -> "the reset link mailed
/// while an email change held the account" reads 204 against 404.
#[sqlx::test]
async fn a_reset_link_stored_while_an_email_change_commits_waits_for_it(pool: PgPool) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    reset_link(&app).await;
    let open_reset: Uuid = sqlx::query_scalar(
        "select id from mail_tokens where user_id = $1 and kind = 'reset' and used_at is null",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    app.post(
        "/me/email",
        &s.token,
        json!({ "new_email": "new@example.com", "current_password": LEAKED }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    let confirm = link_token(&app.mail().last_to("new@example.com").unwrap());

    forgot_held_in_send(&app).await;
    let mut conn = acquire(&pool).await;
    let mut blocker = conn.begin().await.unwrap();
    sqlx::query("select id from mail_tokens where id = $1 for share")
        .bind(open_reset)
        .execute(&mut *blocker)
        .await
        .unwrap();
    let change = {
        let app = app.clone();
        tokio::spawn(async move {
            app.post_anon("/auth/verify", json!({ "token": confirm }))
                .await
        })
    };
    lock_waiters(&pool, 1).await;
    app.mail().release();
    // With `for share` the store waits at its re-check; without it, at the insert's foreign-key
    // check on the same row, after the re-check already passed on the old address.
    lock_waiters(&pool, 2).await;
    blocker.commit().await.unwrap();
    change.await.unwrap().expect(StatusCode::NO_CONTENT);
    app.settle().await;

    let stale = link_token(&app.mail().last_to(OWNER).expect("the reset mail went out"));
    let res = spend_reset(&app, &stale, "old mailbox's pass").await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "the reset link mailed while an email change held the account: {}",
        res.text()
    );
    assert!(password_is(&pool, "new@example.com", LEAKED).await);
}

/// A password change holds the account row while it ends the account's tokens and links; an
/// email-change link redeemed at that moment must queue behind it and find itself ended -- not
/// take its own link row first and deadlock with the change, which would let Postgres pick which
/// of the two survives.
///
/// The test holds a second device's token row, which the change has to delete, so the change
/// stops there with the account row taken; the redemption then queues; the row is let go.
///
/// Mutation: take the link row before the account row in `link::consume` -> a deadlock, answered
/// 503 on one side: "the password change" or "the held link" reads 503.
#[sqlx::test]
async fn a_link_redeemed_while_a_password_change_holds_the_account_is_ended_not_deadlocked(
    pool: PgPool,
) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    let s = bootstrap_verified(&app).await;
    let device = token_of(login(&app, OWNER, LEAKED).await.expect(StatusCode::OK));
    let device_id = other_token_id(&app, &s.token).await;
    app.post(
        "/me/email",
        &device,
        json!({ "new_email": "elsewhere@example.com", "current_password": LEAKED }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    let held = link_token(&app.mail().last_to("elsewhere@example.com").unwrap());

    let mut conn = acquire(&pool).await;
    let mut blocker = conn.begin().await.unwrap();
    sqlx::query("select id from api_tokens where id = $1 for key share")
        .bind(device_id)
        .execute(&mut *blocker)
        .await
        .unwrap();
    let change = tokio::spawn(change_password_as(&app, &s.token, OWNERS_NEW));
    lock_waiters(&pool, 1).await;
    let redeem = {
        let app = app.clone();
        tokio::spawn(async move {
            app.post_anon("/auth/verify", json!({ "token": held }))
                .await
        })
    };
    lock_waiters(&pool, 2).await;
    blocker.commit().await.unwrap();

    let change = change.await.unwrap();
    assert_eq!(
        change.status,
        StatusCode::NO_CONTENT,
        "the password change: {}",
        change.text()
    );
    let redeem = redeem.await.unwrap();
    assert_eq!(
        redeem.status,
        StatusCode::GONE,
        "the held link: {}",
        redeem.text()
    );
    assert_eq!(redeem.json()["error"]["details"]["reason"], "token_used");
    assert_eq!(email_of(&pool, s.user_id).await, OWNER);
}

/// A reset waiting for the memory budget holds nothing of the account: `taldro set-password` run
/// meanwhile goes straight through, and the reset -- whose link the operator's change ended --
/// is then refused as used rather than overwriting the newer password.
///
/// Mutation: hash inside the transaction again, after `link::consume` -> the account row (and the
/// link row) are held across the wait, and set-password queues behind them: "set-password waited
/// on a lock".
#[sqlx::test]
async fn a_reset_waiting_for_the_budget_holds_nothing_and_does_not_undo_a_newer_change(
    pool: PgPool,
) {
    let app = Arc::new(App::with_mail_no_cooldown(pool.clone()));
    bootstrap_verified(&app).await;
    let link = reset_link(&app).await;
    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let reset = {
        let app = app.clone();
        tokio::spawn(async move {
            app.post_anon(
                "/auth/reset",
                json!({ "token": link, "new_password": OWNERS_NEW }),
            )
            .await
        })
    };
    parked_on_budget(&app, 1).await;
    tokio::select! {
        done = taldro::auth::set_password::set_password(&pool, OWNER, OPERATOR) => {
            done.expect("set-password");
        }
        () = lock_waiters(&pool, 1) => panic!("set-password waited on a lock the parked reset holds"),
    }
    drop(everything);
    let res = reset.await.unwrap();
    assert_eq!(res.status, StatusCode::GONE, "the reset: {}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
    assert!(password_is(&pool, OWNER, OPERATOR).await);
}
