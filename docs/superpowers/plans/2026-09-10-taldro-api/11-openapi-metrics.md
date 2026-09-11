# Task 11: OpenAPI document, Swagger UI, metrics

**Files:**
- Create: `api/src/metrics.rs`, `api/openapi.json` (generated)
- Modify: `api/src/lib.rs` (docs routes, metrics route and middleware), `api/src/main.rs` (`openapi` subcommand, recorder install)
- Test: `api/tests/openapi.rs`

**Interfaces:**
- Consumes: `build()`, `openapi::ApiDoc`, every `#[utoipa::path]` written so far.
- Produces: `GET /openapi.json`, `GET /docs`, `GET /metrics`, `taldro openapi`, `metrics::{install, track, render}`.

- [ ] **Step 1: Failing tests**

Create `api/tests/openapi.rs`:

```rust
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
    let res = app.req("GET", "/openapi.json", None, None).await.expect(StatusCode::OK);
    let doc = res.json();
    assert_eq!(doc["info"]["title"], "taldro");
    let paths = doc["paths"].as_object().unwrap();
    for p in [
        "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/logout",
        "/api/v1/me", "/api/v1/me/password", "/api/v1/me/tokens", "/api/v1/me/tokens/{id}", "/api/v1/lookup/{tag}",
        "/api/v1/inventories", "/api/v1/inventories/{inv}", "/api/v1/inventories/{inv}/members",
        "/api/v1/inventories/{inv}/members/{user}", "/api/v1/inventories/{inv}/invites",
        "/api/v1/inventories/{inv}/invites/{id}", "/api/v1/invites/{code}", "/api/v1/invites/{code}/accept",
        "/api/v1/inventories/{inv}/items", "/api/v1/inventories/{inv}/items/{id}",
        "/api/v1/inventories/{inv}/items/{id}/restore", "/api/v1/inventories/{inv}/items/{id}/image",
        "/api/v1/inventories/{inv}/trash", "/api/v1/inventories/{inv}/trash/{id}", "/api/v1/inventories/{inv}/lookup/{tag}",
    ] {
        assert!(paths.contains_key(p), "missing {p}");
    }
    // Exactly these operations are public; every other one must declare bearer security.
    let public = [("post", "/api/v1/auth/register"), ("post", "/api/v1/auth/login"), ("get", "/api/v1/invites/{code}")];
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

#[sqlx::test]
async fn swagger_ui_is_served_and_can_be_disabled(pool: PgPool) {
    let app = App::new(pool.clone());
    let res = app.req("GET", "/docs/", None, None).await;
    assert_eq!(res.status, StatusCode::OK);
    assert!(res.text().contains("swagger"));

    let mut config = Config::for_tests();
    config.docs = false;
    let off = router(AppState { pool, config: Arc::new(config) });
    let app_off = App { router: off };
    assert_eq!(app_off.req("GET", "/openapi.json", None, None).await.status, StatusCode::NOT_FOUND);
    assert_eq!(app_off.req("GET", "/docs/", None, None).await.status, StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn metrics_endpoint_renders_prometheus_text(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let res = app.req("GET", "/metrics", None, None).await.expect(StatusCode::OK);
    let text = res.text();
    assert!(text.contains("http_requests_total"), "{text}");
    assert!(text.contains("route=\"/api/v1/me\""), "{text}");
    assert!(text.contains("taldro_db_pool_size"), "{text}");
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test openapi`
Expected: 404 for `/openapi.json`, `/docs/`, `/metrics`.

- [ ] **Step 3: Metrics module**

Create `api/src/metrics.rs`:

```rust
use axum::extract::{MatchedPath, Request, State};
use axum::middleware::Next;
use axum::response::Response;
use metrics_exporter_prometheus::{Matcher, PrometheusBuilder, PrometheusHandle};
use std::sync::OnceLock;
use std::time::Instant;

use crate::AppState;

static HANDLE: OnceLock<PrometheusHandle> = OnceLock::new();

/// Installs the global recorder once per process and returns the render handle.
pub fn install() -> &'static PrometheusHandle {
    HANDLE.get_or_init(|| {
        PrometheusBuilder::new()
            .set_buckets_for_metric(
                Matcher::Full("http_request_duration_seconds".into()),
                &[0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0],
            )
            .expect("valid buckets")
            .install_recorder()
            .expect("installing the prometheus recorder")
    })
}

/// Records one counter and one histogram per request, labelled by matched route template.
pub async fn track(req: Request, next: Next) -> Response {
    let route = req
        .extensions()
        .get::<MatchedPath>()
        .map(|p| p.as_str().to_owned())
        .unwrap_or_else(|| "unmatched".to_owned());
    let method = req.method().to_string();
    let start = Instant::now();
    let res = next.run(req).await;
    let status = res.status().as_u16().to_string();
    let labels = [("method", method), ("route", route), ("status", status)];
    metrics::counter!("http_requests_total", &labels).increment(1);
    metrics::histogram!("http_request_duration_seconds", &labels).record(start.elapsed().as_secs_f64());
    res
}

pub async fn render(State(state): State<AppState>) -> String {
    metrics::gauge!("taldro_db_pool_size").set(state.pool.size() as f64);
    metrics::gauge!("taldro_db_pool_idle").set(state.pool.num_idle() as f64);
    install().render()
}
```

- [ ] **Step 4: Wire docs and metrics into the router and CLI**

In `api/src/lib.rs`:

- add `pub mod metrics;`
- in `build()`, replace the `let app = api.route(...)` chain with:

```rust
    let docs_enabled = state.config.docs;
    let mut app = api
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .route("/metrics", get(metrics::render));
    if docs_enabled {
        app = app.merge(SwaggerUi::new("/docs").url("/openapi.json", openapi.clone()));
    }
    let app = app
        .fallback(fallback)
        .layer(
            ServiceBuilder::new()
                .layer(SetRequestIdLayer::x_request_id(MakeRequestUuid))
                .layer(PropagateRequestIdLayer::x_request_id())
                .layer(TraceLayer::new_for_http().make_span_with(/* unchanged closure */))
                .layer(axum::middleware::from_fn(error::error_finalizer))
                .layer(axum::middleware::from_fn(metrics::track)),
        )
        .with_state(state);
```

with `use utoipa_swagger_ui::SwaggerUi;` at the top. `metrics::install()` must run before the first request; call it at the top of `build()`: `metrics::install();`.

In `api/src/main.rs` implement the subcommand:

```rust
async fn openapi() -> anyhow::Result<()> {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url)?;
    let (_, doc) = taldro::build(AppState { pool, config: Arc::new(config) });
    println!("{}", doc.to_pretty_json()?);
    Ok(())
}
```

and `Command::Openapi => openapi().await,`.

- [ ] **Step 5: Run tests until green**

Run: `cargo test`
Expected: all pass. Swagger UI serves at `/docs/` with a trailing slash; `/docs` redirects.

- [ ] **Step 6: Generate and commit the document**

Run from `api/`: `cargo run -q -- openapi > openapi.json && wc -l openapi.json`
Expected: a few thousand lines. Skim it: every path from the test list is present, `ErrorBody` is referenced from error responses, `UpdateItem.parent_id` and `image` are nullable.

Freshness check that CI will run: `diff <(cargo run -q -- openapi) openapi.json && echo fresh`.

- [ ] **Step 7: Confirm the cluster scrape target comes up**

The cluster's VictoriaMetrics has a `taldro` scrape job over both namespaces (k8s repo, `clusters/main-ha/apps/victoria-metrics/values.yaml`), and it has been reporting two DOWN targets since the environments came up, because `/metrics` did not exist. This task ships it. After the PR merges and staging has rolled out the new image, check the targets are up:

```bash
kubectl --context admin@k8s -n monitoring port-forward svc/victoria-metrics-victoria-metrics-single-server 8428 &
curl -s 'localhost:8428/api/v1/query?query=up%7Bjob%3D%22taldro%22%7D' | python3 -m json.tool | grep -E '"value"|namespace'
```

Expected: two results with value `1`, one per namespace. Record the outcome in the report; if they are still down, the cause is the scrape job or the NetworkPolicy, not this task, and it is reported rather than worked around.

- [ ] **Step 8: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): OpenAPI document, Swagger UI, Prometheus metrics"
```
