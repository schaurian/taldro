//! `TALDRO_REGISTRATION` (design, "Registration") and `GET /server`, which tells a client which
//! mode it is looking at.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{Config, LegalConfig, Registration};
use uuid::Uuid;

fn body(email: &str, code: Option<&str>) -> Value {
    let mut b = json!({ "email": email, "password": "correct horse", "display_name": "Member" });
    if let Some(c) = code {
        b["invite_code"] = json!(c);
    }
    b
}

fn invite_mode(pool: PgPool) -> App {
    App::with_config(
        pool,
        Config {
            registration: Registration::Invite,
            ..Config::for_tests()
        },
    )
}

/// `open`: a second person needs nobody's invite and gets a `Home` of their own, the way the
/// first user does. Mutation: drop the `(None, Registration::Open)` arm -> this is a 403.
#[sqlx::test]
async fn open_registration_gives_a_newcomer_a_home_of_their_own(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = app
        .post_anon("/auth/register", body("b@example.com", None))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["inventory"]["name"], "Home");
    assert_eq!(created["inventory"]["role"], "owner");
    assert_ne!(created["inventory"]["id"], s.inventory_id.to_string());
    let list = app
        .get("/inventories", created["token"].as_str().unwrap())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        list.as_array().unwrap().len(),
        1,
        "their Home and nothing of the owner's"
    );
}

/// `invite`: no code is a 403 that names its reason, and no account comes of it.
/// Mutation: drop the `(None, Registration::Invite)` arm and the pre-check -> a Home is created
/// and this is a 201.
#[sqlx::test]
async fn invite_mode_refuses_a_registration_without_a_code(pool: PgPool) {
    let app = invite_mode(pool);
    bootstrap(&app).await;
    let res = app
        .post_anon("/auth/register", body("b@example.com", None))
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "registration_closed"
    );
    let login = app
        .post_anon(
            "/auth/login",
            json!({ "email": "b@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(
        login.status,
        StatusCode::UNAUTHORIZED,
        "no account was created"
    );
}

/// An empty instance bootstraps in both modes: otherwise an invite-only server could never get
/// its first user. Mutation: move the mode check ahead of the `existing_users == 0` arm -> the
/// first registration on a fresh invite-only instance is a 403.
#[sqlx::test]
async fn invite_mode_still_bootstraps_an_empty_instance(pool: PgPool) {
    let app = invite_mode(pool);
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// With a code, `invite` mode is today's registration: unknown is 404, expired is 410, valid joins.
#[sqlx::test]
async fn invite_mode_answers_codes_as_before(pool: PgPool) {
    let app = invite_mode(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post_anon("/auth/register", body("b@example.com", Some("NOPE123456")))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "invite");
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, expires_at) values ($1, $2, 'EXPIRED000', 'viewer', $3, now() - interval '1 hour')")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    let res = app
        .post_anon("/auth/register", body("b@example.com", Some("EXPIRED000")))
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.code(), "invite_expired");
    let code = invite(&app, &s, s.inventory_id, "editor").await;
    let joined = app
        .post_anon("/auth/register", body("b@example.com", Some(&code)))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(joined["inventory"]["id"], s.inventory_id.to_string());
    assert_eq!(joined["inventory"]["role"], "editor");
}

/// Exactly these values, and nothing else: a client caches this per session and shows or
/// hides "Register", "Forgot password?", "Resend", "Change email" and the AI actions by it.
#[sqlx::test]
async fn the_server_route_reports_version_registration_email_and_ai(pool: PgPool) {
    let app = App::new(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info,
        json!({
            "version": taldro::version(),
            "registration": "open",
            "email": false,
            "demo": null,
            "retention": { "trash_days": 30, "ask_thread_days": 30 },
            "legal": { "privacy_url": null, "ai_privacy_url": null, "support_email": null },
            "ai": { "drafts": false, "find": false, "ask": false,
                    "smart_search": false, "generic": false, "receipts": false,
                    "receipt_inputs": { "photo": "off", "pdf": true, "text": true, "max_lines": 40 },
                    "actions": false }
        })
    );
    let info = invite_mode(pool)
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["registration"], "invite");
}

/// Mutation: report `email` from a constant `false` -> this fails.
#[sqlx::test]
async fn the_server_route_says_when_mail_is_on(pool: PgPool) {
    let info = App::with_mail(pool)
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["email"], true);
}

/// Audit L1: with a code that names no usable invite, a registered address and a free one get the
/// same answer -- the invite is decided before the account insert could say `email_taken`.
/// MUST-RUN mutation: delete the `invites::check_open` pre-check in `register` -> the registered
/// address answers 409 `email_taken` and the free one 404, and the first assertion fails.
#[sqlx::test]
async fn a_worthless_code_does_not_tell_a_registered_address_from_a_free_one(pool: PgPool) {
    let app = invite_mode(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, max_uses, uses) values ($1, $2, 'USEDUP0000', 'viewer', $3, 1, 1)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    for (code, status) in [
        ("NOPE234567", StatusCode::NOT_FOUND),
        ("USEDUP0000", StatusCode::GONE),
    ] {
        let taken = app
            .post_anon("/auth/register", body("owner@example.com", Some(code)))
            .await;
        let free = app
            .post_anon("/auth/register", body("free@example.com", Some(code)))
            .await;
        assert_eq!(
            (taken.status, taken.code()),
            (free.status, free.code()),
            "{code}: {} / {}",
            taken.text(),
            free.text()
        );
        assert_eq!(taken.status, status, "{code}");
    }
    let users: i64 = sqlx::query_scalar("select count(*) from users")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(users, 1, "nothing was inserted");
}

/// `GET /server` names the two retention clocks from the configuration, so the clients can say
/// "after 30 days" instead of "after a while" -- and a changed setting changes the sentence.
/// Mutation: hard-code `trash_days: 30` in `server_info` -> the 45 below reads 30 and fails.
#[sqlx::test]
async fn server_info_names_the_configured_retention(pool: PgPool) {
    let app = App::with_config(
        pool,
        Config {
            trash_retention_days: 45,
            ai_thread_retention_days: 0,
            ..Config::for_tests()
        },
    );
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info["retention"],
        json!({ "trash_days": 45, "ask_thread_days": 0 })
    );
}

/// `GET /server` hands the clients the operator's own links, and nulls -- not taldro.com -- when
/// the operator set none. Mutation: send `privacy_url: None` in `server_info` -> the configured
/// URL below reads null and fails.
#[sqlx::test]
async fn server_info_names_the_operators_legal_links(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        Config {
            legal: LegalConfig {
                privacy_url: Some("https://example.org/privacy".into()),
                ai_privacy_url: Some("https://example.org/privacy#ai".into()),
                support_email: Some("help@example.org".into()),
            },
            ..Config::for_tests()
        },
    );
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info["legal"],
        json!({
            "privacy_url": "https://example.org/privacy",
            "ai_privacy_url": "https://example.org/privacy#ai",
            "support_email": "help@example.org",
        })
    );
    let bare = App::with_config(pool, Config::for_tests())
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        bare["legal"],
        json!({ "privacy_url": null, "ai_privacy_url": null, "support_email": null })
    );
}
