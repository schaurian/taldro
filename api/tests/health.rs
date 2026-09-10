use axum::body::Body;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use std::sync::Arc;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;

fn app() -> axum::Router {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url).unwrap();
    router(AppState {
        pool,
        config: Arc::new(config),
    })
}

async fn json(res: axum::response::Response) -> serde_json::Value {
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    serde_json::from_slice(&bytes).unwrap()
}

#[tokio::test]
async fn healthz_returns_ok() {
    let res = app()
        .oneshot(Request::get("/healthz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ok");
}

#[tokio::test]
async fn unknown_route_is_json_not_found_carrying_the_request_id() {
    let res = app()
        .oneshot(
            Request::get("/nope")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(res.headers()["x-request-id"], "abc-123");
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "not_found");
    assert_eq!(body["error"]["request_id"], "abc-123");
    assert_eq!(body["error"]["details"]["resource"], "route");
}

#[tokio::test]
async fn request_id_is_generated_when_absent() {
    let res = app()
        .oneshot(Request::get("/nope").body(Body::empty()).unwrap())
        .await
        .unwrap();
    let id = res.headers()["x-request-id"].to_str().unwrap().to_owned();
    assert!(uuid::Uuid::parse_str(&id).is_ok(), "{id}");
    assert_eq!(json(res).await["error"]["request_id"], id);
}

#[tokio::test]
async fn wrong_method_is_json_not_found_carrying_the_request_id() {
    let res = app()
        .oneshot(
            Request::post("/healthz")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(res.headers()["x-request-id"], "abc-123");
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "not_found");
    assert_eq!(body["error"]["message"], "route not found");
    assert_eq!(body["error"]["details"]["resource"], "route");
    assert_eq!(body["error"]["request_id"], "abc-123");
}

/// A layer below `error_finalizer` answers with a bare status and an empty body: the body limit
/// and the timeout of Task 12 both do. Those failures get the shared error body too.
#[tokio::test]
async fn a_bare_failure_from_a_layer_gets_the_shared_error_body() {
    let app = axum::Router::new()
        .route(
            "/bare",
            axum::routing::get(|| async { StatusCode::PAYLOAD_TOO_LARGE }),
        )
        .layer(axum::middleware::from_fn(taldro::error::error_finalizer));
    let res = app
        .oneshot(
            Request::get("/bare")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::PAYLOAD_TOO_LARGE);
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "payload_too_large");
    assert_eq!(body["error"]["message"], "payload too large");
    assert!(body["error"]["details"].is_null());
    assert_eq!(body["error"]["request_id"], "abc-123");
}

/// A failure that brought its own body keeps it; only bare statuses are filled in.
#[tokio::test]
async fn a_failure_that_carries_a_body_is_left_alone() {
    let app = axum::Router::new()
        .route(
            "/custom",
            axum::routing::get(|| async { (StatusCode::NOT_FOUND, "custom") }),
        )
        .layer(axum::middleware::from_fn(taldro::error::error_finalizer));
    let res = app
        .oneshot(Request::get("/custom").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(&bytes[..], b"custom");
}
