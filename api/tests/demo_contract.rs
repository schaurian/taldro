//! The demo contract (docs/superpowers/plans/2026-10-13-demo-instance.md, Task 1): the route,
//! `GET /server`'s `demo`, `UserDto.demo_expires_at` and what the document says about them.

use crate::common;

use common::demo::{demo_config, start};
use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;

/// MC2 (must-run): prod has no demo route. Off demo the route answers exactly what an unknown
/// path answers -- for a good body and for a malformed one, so nothing tells it apart.
/// Mutation: delete the `config.demo.is_none()` -> `NotFound` guard in `start_session` -> the
/// good body gets the handler's 501 and this fails on the status.
#[sqlx::test]
async fn the_route_is_404_off_demo(pool: PgPool) {
    let app = App::new(pool);
    let res = start(&app, "203.0.113.5", "en").await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "body: {}", res.text());
    assert_eq!(res.code(), "not_found");
    let unknown = app
        .post_anon("/demo/nothing-here", json!({ "lang": "en" }))
        .await;
    assert_eq!(
        res.json()["error"]["details"],
        unknown.json()["error"]["details"]
    );
    let malformed = app
        .post_anon_from("203.0.113.5", "/demo/session", json!({ "lang": "fr" }))
        .await;
    assert_eq!(
        malformed.status,
        StatusCode::NOT_FOUND,
        "body: {}",
        malformed.text()
    );
}

#[sqlx::test]
async fn the_route_is_501_on_demo(pool: PgPool) {
    let app = App::with_config(pool, demo_config());
    let res = start(&app, "203.0.113.5", "en").await;
    assert_eq!(
        res.status,
        StatusCode::NOT_IMPLEMENTED,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "not_implemented");
}

/// A `lang` that is not `en` or `de` is a body serde cannot build the request from: `400
/// bad_request`, this API's answer to every such body (`AppJson`), not a 422.
#[sqlx::test]
async fn a_bad_lang_is_400(pool: PgPool) {
    let app = App::with_config(pool, demo_config());
    let res = start(&app, "203.0.113.5", "fr").await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST, "body: {}", res.text());
    assert_eq!(res.code(), "bad_request");
}

#[sqlx::test]
async fn server_says_demo(pool: PgPool) {
    let on = App::with_config(pool.clone(), demo_config());
    let body = on
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        body["demo"],
        json!({ "guest_minutes": 30, "ai_actions": 0 })
    );

    let off = App::new(pool);
    let body = off
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let demo = body.as_object().unwrap().get("demo");
    assert_eq!(demo, Some(&Value::Null), "the key is always sent: {body}");
}

#[sqlx::test]
async fn me_carries_demo_expires_at_null(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    let key = me.as_object().unwrap().get("demo_expires_at");
    assert_eq!(key, Some(&Value::Null), "the key is always sent: {me}");
    let patched = app
        .patch("/me", &s.token, json!({ "display_name": "Renamed" }))
        .await
        .expect(StatusCode::OK)
        .json();
    let key = patched.as_object().unwrap().get("demo_expires_at");
    assert_eq!(key, Some(&Value::Null), "the key is always sent: {patched}");
}

#[sqlx::test]
async fn the_document_states_the_demo_contract(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let schemas = &doc["components"]["schemas"];
    assert!(schemas["DemoSessionResponse"].is_object());
    assert!(schemas["DemoSessionRequest"].is_object());
    assert!(schemas["DemoInfo"].is_object());
    assert!(schemas["UserDto"]["properties"]["demo_expires_at"].is_object());
    assert!(schemas["ServerInfo"]["properties"]["demo"].is_object());
    let op = &doc["paths"]["/api/v1/demo/session"]["post"];
    assert!(op.is_object(), "the route is in the document");
    assert!(op.get("security").is_none(), "the route is anonymous");
    let unavailable = op["responses"]["503"]["description"]
        .as_str()
        .unwrap_or_default();
    for reason in ["demo_full", "demo_busy"] {
        assert!(
            unavailable.contains(reason),
            "503 names {reason}: {unavailable}"
        );
    }
    let details = schemas["ErrorDetail"]["properties"]["details"]["description"]
        .as_str()
        .unwrap_or_default();
    for reason in ["demo_disabled", "demo_full", "demo_busy"] {
        assert!(
            details.contains(reason),
            "ErrorDetail.details names {reason}: {details}"
        );
    }
}
