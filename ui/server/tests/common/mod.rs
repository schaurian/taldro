//! A test harness: a wiremock upstream plus the real router, driven through `tower::oneshot`
//! so no listener is bound. The proxy's own outbound call does reach wiremock over TCP, which
//! is the point — the hyper client, the URI construction and the header handling are all real.
//!
//! Every test binary that declares `mod common` compiles the whole of it, so the helpers one
//! binary does not happen to use are dead code there. `#![allow(dead_code)]` is what keeps
//! `clippy -D warnings` honest about the crate rather than about this file.
#![allow(dead_code)]

use std::sync::Arc;

use axum::Router;
use axum::body::{Body, Bytes};
use axum::http::{HeaderMap, Request, StatusCode};
use http_body_util::BodyExt;
use taldro_ui::config::{Config, DEFAULT_MAX_BODY_BYTES, DEFAULT_MAX_IMPORT_BYTES, LogFormat};
use taldro_ui::{AppState, proxy};
use tower::ServiceExt;
use wiremock::MockServer;

/// The origin the harness configures, and therefore the only `Origin` the CSRF layer accepts.
/// Every mutating test request has to carry it; a request without one is a 403 before the
/// handler runs, which is what `tests/csrf.rs` is about.
pub const ORIGIN: &str = "https://ui.example";

pub struct Harness {
    pub upstream: MockServer,
    pub app: Router,
}

pub async fn harness() -> Harness {
    harness_with(|c| c).await
}

/// The production defaults, with an api_url nothing listens on. `harness_with` points it at
/// wiremock; a pure test that only needs the numbers (`proxy::limits_for`) uses it as it stands,
/// so there is one Config literal in the test suite rather than one per test that wants a field.
pub fn test_config() -> Config {
    Config {
        bind: "127.0.0.1:0".parse().expect("bind"),
        api_url: "http://127.0.0.1:1".to_string(),
        public_origin: ORIGIN.to_string(),
        apple_app_id: None,
        max_body_bytes: DEFAULT_MAX_BODY_BYTES,
        max_import_bytes: DEFAULT_MAX_IMPORT_BYTES,
        upstream_timeout: taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT,
        log_format: LogFormat::Text,
        cookie_key: vec![7u8; 64],
        cookie_ttl_days: 30,
    }
}

pub async fn harness_with(f: impl FnOnce(Config) -> Config) -> Harness {
    let upstream = MockServer::start().await;
    let cfg = f(Config {
        // wiremock's uri() carries a trailing slash on some versions; the proxy requires none.
        api_url: upstream.uri().trim_end_matches('/').to_string(),
        ..test_config()
    });
    let key = axum_extra::extract::cookie::Key::from(&cfg.cookie_key);
    let state = AppState {
        cfg: Arc::new(cfg),
        client: proxy::make_client(),
        key,
    };
    Harness {
        upstream,
        app: taldro_ui::router(state),
    }
}

/// Sends one request through the router and reads the whole response.
pub async fn send(app: &Router, req: Request<Body>) -> (StatusCode, HeaderMap, Bytes) {
    let res = app
        .clone()
        .oneshot(req)
        .await
        .expect("router is infallible");
    let status = res.status();
    let headers = res.headers().clone();
    let body = res.into_body().collect().await.expect("body").to_bytes();
    (status, headers, body)
}

/// `GET <path>` with no headers.
pub fn get(path: &str) -> Request<Body> {
    Request::builder()
        .method("GET")
        .uri(path)
        .body(Body::empty())
        .expect("request")
}
