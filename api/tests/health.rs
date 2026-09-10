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

#[sqlx::test]
async fn readyz_is_ready_with_a_live_database(pool: sqlx::PgPool) {
    let app = router(AppState {
        pool,
        config: Arc::new(Config::for_tests()),
    });
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ready");
}

#[sqlx::test]
async fn readyz_is_unavailable_when_the_pool_is_closed(pool: sqlx::PgPool) {
    let app = router(AppState {
        pool: pool.clone(),
        config: Arc::new(Config::for_tests()),
    });
    pool.close().await;
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(json(res).await["error"]["code"], "unavailable");
}

#[sqlx::test]
async fn migrations_create_every_table_and_the_view(pool: sqlx::PgPool) {
    for table in [
        "users",
        "api_tokens",
        "inventories",
        "memberships",
        "invites",
        "items",
        "item_tags",
        "item_images",
        "items_view",
    ] {
        let sql = format!("select count(*) from {table}");
        sqlx::query(&sql)
            .execute(&pool)
            .await
            .unwrap_or_else(|e| panic!("{table}: {e}"));
    }
}

/// `items.(parent_id, inventory_id)` is the referencing side of the self-referencing FK that
/// cascades on delete. Postgres indexes only the referenced side, and the RI trigger's lookup
/// sees trashed rows too, so the partial `items_inventory_parent_idx` cannot serve it: without a
/// non-partial index every cascade — purge one, purge all trash, delete an inventory — falls back
/// to a sequential scan of `items`, once per deleted row.
#[sqlx::test]
async fn the_item_parent_cascade_is_backed_by_a_non_partial_index(pool: sqlx::PgPool) {
    let indexed: bool = sqlx::query_scalar(
        "select exists (
           select 1 from pg_index i
           join pg_class t on t.oid = i.indrelid
           where t.relname = 'items'
             and i.indpred is null
             and (select a.attname from pg_attribute a
                    where a.attrelid = t.oid and a.attnum = i.indkey[0]) = 'parent_id'
             and (select a.attname from pg_attribute a
                    where a.attrelid = t.oid and a.attnum = i.indkey[1]) = 'inventory_id'
         )",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert!(
        indexed,
        "items needs a non-partial index leading with (parent_id, inventory_id) so the \
         on delete cascade does not sequentially scan the table"
    );
}
