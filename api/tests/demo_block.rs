//! The demo's refusals (docs/superpowers/plans/2026-10-13-demo-instance.md, Task 5; spec D7).
//! A demo user here is made without the session route (S is not merged yet): a user, its token
//! and its inventory inserted directly, as `direct_member` does.

use crate::common;

use common::demo::demo_config;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use taldro::demo::block::BLOCKED;
use uuid::Uuid;

/// A user who owns one inventory, made by SQL only.
async fn guest(pool: &PgPool) -> Session {
    let inventory_id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Home')")
        .bind(inventory_id)
        .execute(pool)
        .await
        .unwrap();
    direct_member(pool, inventory_id, "guest@demo.invalid", "owner").await
}

#[track_caller]
fn expect_demo_disabled(res: &Resp) {
    assert_eq!(res.status, StatusCode::FORBIDDEN, "body: {}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "demo_disabled");
}

/// MB1 (must-run): a guest cannot mint an API token, which would outlive nothing but could be
/// used to script the instance. Mutation: delete the `("POST", "/api/v1/me/tokens")` row of
/// `BLOCKED` -> the handler answers 201 (the guest's token is a session, not read-only).
#[sqlx::test]
async fn a_guest_cannot_mint_a_token(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = guest(&pool).await;
    let res = app
        .post("/me/tokens", &s.token, json!({ "name": "script" }))
        .await;
    expect_demo_disabled(&res);
    let listed = app.get("/me/tokens", &s.token).await;
    expect_demo_disabled(&listed);
}

/// MB2 (must-run): a guest cannot invite anybody. Mutation: delete the
/// `("POST", "/api/v1/inventories/{inv}/invites")` row -> an owner gets 201.
#[sqlx::test]
async fn a_guest_cannot_invite(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = guest(&pool).await;
    let res = app
        .post(
            &format!("/inventories/{}/invites", s.inventory_id),
            &s.token,
            json!({ "role": "editor" }),
        )
        .await;
    expect_demo_disabled(&res);
}

/// Anonymous and with a well-formed body: the refusal comes before the handler, so it is the
/// 403, not the 401 or 422 the handler would give.
#[sqlx::test]
async fn login_and_register_are_closed(pool: PgPool) {
    let app = App::with_config(pool, demo_config());
    let login = app
        .post_anon(
            "/auth/login",
            json!({ "email": "a@example.com", "password": "correct horse", "token_name": "t" }),
        )
        .await;
    expect_demo_disabled(&login);
    let register = app
        .post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse", "display_name": "A" }),
        )
        .await;
    expect_demo_disabled(&register);
    let forgot = app
        .post_anon("/auth/forgot", json!({ "email": "a@example.com" }))
        .await;
    expect_demo_disabled(&forgot);
}

#[sqlx::test]
async fn printing_and_receipts_are_closed(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = guest(&pool).await;
    let inv = s.inventory_id;
    expect_demo_disabled(
        &app.get(&format!("/inventories/{inv}/printers"), &s.token)
            .await,
    );
    let head = app
        .req(
            "HEAD",
            &format!("/api/v1/inventories/{inv}/printers"),
            Some(&s.token),
            None,
        )
        .await;
    assert_eq!(head.status, StatusCode::FORBIDDEN, "HEAD is GET's");
    expect_demo_disabled(
        &app.post(&format!("/inventories/{inv}/receipts"), &s.token, json!({}))
            .await,
    );
    expect_demo_disabled(
        &app.get(&format!("/inventories/{inv}/export"), &s.token)
            .await,
    );
    expect_demo_disabled(
        &app.get(&format!("/inventories/{inv}/report"), &s.token)
            .await,
    );
    expect_demo_disabled(&app.delete(&format!("/inventories/{inv}"), &s.token).await);
    expect_demo_disabled(
        &app.post("/inventories", &s.token, json!({ "name": "Second" }))
            .await,
    );
}

#[sqlx::test]
async fn items_stay_open(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = guest(&pool).await;
    let inv = s.inventory_id;
    let id = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Drill" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .id();
    app.patch(
        &format!("/inventories/{inv}/items/{id}"),
        &s.token,
        json!({ "name": "Cordless drill" }),
    )
    .await
    .expect(StatusCode::OK);
    app.get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    app.patch("/me", &s.token, json!({ "display_name": "Visitor" }))
        .await
        .expect(StatusCode::OK);
    app.get(&format!("/inventories/{inv}/members"), &s.token)
        .await
        .expect(StatusCode::OK);
}

#[sqlx::test]
async fn an_unknown_path_is_still_404(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = guest(&pool).await;
    let res = app.get("/me/nothing-here", &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "body: {}", res.text());
    assert_eq!(res.code(), "not_found");
}

/// MB3: off demo nothing is blocked. Mutation: drop the `config.demo.is_some()` check in the
/// middleware -> this is a 403.
#[sqlx::test]
async fn off_demo_tokens_still_work(pool: PgPool) {
    let app = App::with_config(pool.clone(), Config::for_tests());
    let s = guest(&pool).await;
    app.post("/me/tokens", &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED);
}

/// Each `BLOCKED` pair is a method of that path in the generated document, so the table can
/// never name a route the API does not have (a typo would block nothing).
#[sqlx::test]
async fn every_blocked_operation_is_in_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    for (method, path) in BLOCKED {
        let op = &doc["paths"][*path][method.to_lowercase()];
        assert!(op.is_object(), "{method} {path} is not in the document");
    }
    let mut unique: Vec<_> = BLOCKED.to_vec();
    unique.sort();
    unique.dedup();
    assert_eq!(unique.len(), BLOCKED.len(), "BLOCKED has a duplicate row");
}
