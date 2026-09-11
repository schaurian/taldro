# Task 12: Timeout, compression, body limit, graceful shutdown

**Files:**
- Modify: `api/src/lib.rs` (layers, span), `api/src/main.rs` (shutdown)
- Test: `api/tests/middleware.rs`

**Interfaces:**
- Consumes: `AppError::{Timeout, PayloadTooLarge, BadRequest}`, `Config::body_limit`, `error_finalizer`.
- Produces: the final middleware stack. No new public names.

- [ ] **Step 1: Failing tests**

Create `api/tests/middleware.rs`:

```rust
mod common;

use axum::body::Body;
use common::*;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::json;
use sqlx::PgPool;
use tower::ServiceExt;

#[sqlx::test]
async fn oversized_body_is_413_in_the_error_shape(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    // Config::for_tests: body limit is 1 MiB * 4/3 + 64 KiB; send 2 MiB.
    let big = "x".repeat(2 * 1024 * 1024);
    let res = app.post("/inventories", &s.token, json!({ "name": big })).await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE);
    assert_eq!(res.code(), "payload_too_large");
}

#[sqlx::test]
async fn malformed_json_and_wrong_content_type_are_400(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let req = Request::post("/api/v1/inventories")
        .header("authorization", format!("Bearer {}", s.token))
        .header("content-type", "application/json")
        .body(Body::from("{not json"))
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::BAD_REQUEST);
    let body = res.into_body().collect().await.unwrap().to_bytes();
    let v: serde_json::Value = serde_json::from_slice(&body).unwrap();
    assert_eq!(v["error"]["code"], "bad_request");

    let req = Request::post("/api/v1/inventories")
        .header("authorization", format!("Bearer {}", s.token))
        .header("content-type", "text/plain")
        .body(Body::from("{\"name\":\"x\"}"))
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::BAD_REQUEST);
}

#[sqlx::test]
async fn json_is_gzipped_on_request_but_images_are_not(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for i in 0..30 {
        create_item(&app, &s, inv, json!({ "name": format!("Item number {i} with a long enough name to compress") })).await;
    }
    let req = Request::get(format!("/api/v1/inventories/{inv}/items"))
        .header("authorization", format!("Bearer {}", s.token))
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(res.headers().get("content-encoding").map(|v| v.to_str().unwrap()), Some("gzip"));

    let id = create_item(&app, &s, inv, json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } })).await;
    let req = Request::get(format!("/api/v1/inventories/{inv}/items/{id}/image"))
        .header("authorization", format!("Bearer {}", s.token))
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert!(res.headers().get("content-encoding").is_none(), "images must not be compressed");
}

#[sqlx::test]
async fn timeout_is_408_in_the_error_shape(pool: PgPool) {
    // The timeout layer is exercised through a test-only route mounted by Config::for_tests();
    // see Step 3. It sleeps longer than the configured timeout.
    let app = App::new(pool);
    let res = app.req("GET", "/__slow", None, None).await;
    assert_eq!(res.status, StatusCode::REQUEST_TIMEOUT);
    assert_eq!(res.code(), "timeout");
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test middleware`
Expected: 413 arrives as plain text (no JSON code), gzip absent, `/__slow` is 404.

- [ ] **Step 3: Layers**

In `api/src/config.rs` add a field `pub request_timeout: std::time::Duration` set to 30 s in `from_lookup` (not configurable) and 1 s in `for_tests()`, plus `pub test_routes: bool`, false in `from_lookup`, true in `for_tests()`.

In `api/src/lib.rs`:

```rust
use std::time::Duration;
use tower_http::compression::CompressionLayer;
use axum::extract::DefaultBodyLimit;

async fn timeout_layer(state: AppState, req: Request, next: Next) -> Response {
    match tokio::time::timeout(state.config.request_timeout, next.run(req)).await {
        Ok(res) => res,
        Err(_) => AppError::Timeout.into_response(),
    }
}

async fn slow() -> &'static str {
    tokio::time::sleep(Duration::from_secs(5)).await;
    "done"
}
```

In `build()`:

- when `state.config.test_routes` is true, add `.route("/__slow", get(slow))` next to `/healthz`;
- extend the `ServiceBuilder` chain so the order, outermost first, is: `SetRequestIdLayer`, `PropagateRequestIdLayer`, `TraceLayer`, `CompressionLayer::new()`, `error_finalizer`, `metrics::track`, `from_fn_with_state(state.clone(), timeout_layer)`, `DefaultBodyLimit::max(state.config.body_limit())`. `CompressionLayer` sits *above* `error_finalizer` rather than below `timeout_layer` because below the finalizer no error document could ever be compressed: a failure arrives at that depth as an empty body plus an `ErrorPayload` extension, which the size predicate skips, and the JSON the finalizer builds from that extension is further out.

`CompressionLayer`'s default predicate already skips `image/*` responses, which is what the test checks. `DefaultBodyLimit` makes `AppJson` reject with `BytesRejection`, which Task 1 mapped to `PayloadTooLarge`. The timeout layer sits inside `error_finalizer` so its `AppError::Timeout` is rendered in the shared shape.

Update the span in `make_span_with` to prefer the matched route template:

```rust
let route = req.extensions().get::<axum::extract::MatchedPath>().map(|p| p.as_str().to_owned()).unwrap_or_else(|| req.uri().path().to_owned());
tracing::info_span!("request", method = %req.method(), route = %route, request_id = %request_id, user_id = tracing::field::Empty)
```

- [ ] **Step 4: Graceful shutdown**

In `api/src/main.rs` replace the `axum::serve(...).await?;` line in `serve()`:

```rust
    let (shutdown_tx, shutdown_rx) = tokio::sync::watch::channel(false);
    tokio::spawn(async move {
        shutdown_signal().await;
        tracing::info!("shutdown signal received");
        let _ = shutdown_tx.send(true);
    });
    let mut serve_rx = shutdown_rx.clone();
    let server = axum::serve(listener, taldro::router(state)).with_graceful_shutdown(async move {
        let _ = serve_rx.wait_for(|v| *v).await;
    });
    let mut grace_rx = shutdown_rx;
    tokio::select! {
        result = server => result?,
        _ = async {
            let _ = grace_rx.wait_for(|v| *v).await;
            tokio::time::sleep(std::time::Duration::from_secs(20)).await;
        } => tracing::warn!("grace period elapsed with requests in flight; exiting"),
    }
    if let Some(h) = purge {
        h.abort();
    }
    tracing::info!("stopped");
    Ok(())
```

and add:

```rust
async fn shutdown_signal() {
    let ctrl_c = async { tokio::signal::ctrl_c().await.expect("ctrl_c handler") };
    #[cfg(unix)]
    let terminate = async {
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("sigterm handler")
            .recv()
            .await;
    };
    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();
    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
    }
}
```

- [ ] **Step 5: Run tests until green, then verify shutdown by hand**

Run: `cargo test`
Expected: all pass.

Run: `cargo run -- serve` in one terminal. In another: `curl -s -o /dev/null -w "%{http_code}\n" localhost:8080/readyz` prints `200`; then `kill -TERM $(pgrep -f 'target/debug/taldro')`. The server logs `shutdown signal received` and `stopped` and exits 0 within a second.

- [ ] **Step 6: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): timeouts, compression, body limit, graceful shutdown"
```

## Plan complete

After this task the API matches the spec end to end. Remaining work lives in other plans: the delivery plan (Dockerfile, CI, chart, environments, Schemathesis) and the app plan.
