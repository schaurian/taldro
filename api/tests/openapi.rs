mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use std::sync::Arc;
use taldro::config::Config;
use taldro::{AppState, router};

#[sqlx::test]
async fn openapi_document_lists_every_route_with_security(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK);
    let doc = res.json();
    assert_eq!(doc["info"]["title"], "taldro");
    let paths = doc["paths"].as_object().unwrap();
    for p in [
        "/api/v1/auth/register",
        "/api/v1/auth/login",
        "/api/v1/auth/logout",
        "/api/v1/me",
        "/api/v1/me/password",
        "/api/v1/me/tokens",
        "/api/v1/me/tokens/{id}",
        "/api/v1/lookup/{tag}",
        "/api/v1/inventories",
        "/api/v1/inventories/{inv}",
        "/api/v1/inventories/{inv}/members",
        "/api/v1/inventories/{inv}/members/{user}",
        "/api/v1/inventories/{inv}/invites",
        "/api/v1/inventories/{inv}/invites/{id}",
        "/api/v1/invites/{code}",
        "/api/v1/invites/{code}/accept",
        "/api/v1/inventories/{inv}/items",
        "/api/v1/inventories/{inv}/items/{id}",
        "/api/v1/inventories/{inv}/items/{id}/restore",
        "/api/v1/inventories/{inv}/items/{id}/image",
        "/api/v1/inventories/{inv}/trash",
        "/api/v1/inventories/{inv}/trash/{id}",
        "/api/v1/inventories/{inv}/lookup/{tag}",
    ] {
        assert!(paths.contains_key(p), "missing {p}");
    }
    // Exactly these operations are public; every other one must declare bearer security.
    let public = [
        ("post", "/api/v1/auth/register"),
        ("post", "/api/v1/auth/login"),
        ("get", "/api/v1/invites/{code}"),
    ];
    for (path, item) in paths {
        for (method, op) in item.as_object().unwrap() {
            let secured = op.get("security").is_some();
            let expect_public = public.contains(&(method.as_str(), path.as_str()));
            assert_eq!(secured, !expect_public, "{method} {path}");
        }
    }
    assert!(doc["components"]["securitySchemes"]["bearer"].is_object());
    assert!(doc["components"]["schemas"]["ErrorBody"].is_object());
}

/// Spec section 11's code table: the set a generated client branches on, so every one of them
/// has to be readable from the document alone.
const ERROR_CODES: [&str; 17] = [
    "bad_request",
    "unauthorized",
    "invalid_credentials",
    "forbidden",
    "not_found",
    "email_taken",
    "tag_taken",
    "cycle",
    "last_owner",
    "not_trashed",
    "invite_expired",
    "payload_too_large",
    "unsupported_media_type",
    "validation_failed",
    "timeout",
    "unavailable",
    "internal",
];

#[sqlx::test]
async fn every_response_is_described_and_every_error_code_is_named(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK);
    let doc = res.json();
    for (path, item) in doc["paths"].as_object().unwrap() {
        for (method, op) in item.as_object().unwrap() {
            let responses = op["responses"].as_object().unwrap();
            for (status, response) in responses {
                // `description` is required on the OpenAPI response object and is the label both
                // Swagger UI and Redoc print for the row.
                let description = response["description"].as_str().unwrap_or_default();
                assert!(
                    !description.is_empty(),
                    "{method} {path} {status}: no description"
                );
            }
            // Every JSON body arrives through `AppJson`, whose rejection of a body over the limit
            // is a 413 — so an operation taking a body can always answer one.
            if op.get("requestBody").is_some() {
                assert!(
                    responses.contains_key("413"),
                    "{method} {path} takes a body but does not document 413"
                );
            }
        }
    }
    let text = serde_json::to_string(&doc).unwrap();
    for code in ERROR_CODES {
        assert!(
            text.contains(code),
            "error code {code} is nowhere in the document"
        );
    }
}

#[sqlx::test]
async fn swagger_ui_is_served_and_can_be_disabled(pool: PgPool) {
    let app = App::new(pool.clone());
    let res = app.req("GET", "/docs/", None, None).await;
    assert_eq!(res.status, StatusCode::OK);
    assert!(res.text().contains("swagger"));

    let mut config = Config::for_tests();
    config.docs = false;
    let off = router(AppState {
        pool,
        config: Arc::new(config),
    });
    let app_off = App { router: off };
    assert_eq!(
        app_off.req("GET", "/openapi.json", None, None).await.status,
        StatusCode::NOT_FOUND
    );
    assert_eq!(
        app_off.req("GET", "/docs/", None, None).await.status,
        StatusCode::NOT_FOUND
    );
}

#[sqlx::test]
async fn metrics_endpoint_renders_prometheus_text(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    // An extension method is attacker-chosen and must not mint a series of its own.
    app.req("ZZZZZ1", "/api/v1/me", None, None).await;
    let res = app
        .req("GET", "/metrics", None, None)
        .await
        .expect(StatusCode::OK);
    let text = res.text();
    assert!(text.contains("http_requests_total"), "{text}");
    assert!(text.contains("route=\"/api/v1/me\""), "{text}");
    assert!(text.contains("taldro_db_pool_size"), "{text}");
    assert!(text.contains("method=\"other\""), "{text}");
    assert!(!text.contains("ZZZZZ1"), "{text}");
}
