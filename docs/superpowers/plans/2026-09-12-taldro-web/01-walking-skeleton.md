# Task 1: Walking skeleton — `taldro-ui` live on `staging.ui.taldro.com`

The point of this task is a **visible page on the public internet**, not scaffolding. When it is
done, `https://staging.ui.taldro.com` answers with a valid Let's Encrypt certificate and shows a
page whose one script fetches `/api/v1/me` through the proxy and prints the literal
`401 unauthorized` envelope the API answered with. That single screenshot proves DNS, the
certificate, Traefik, the Ingress, the Service, the NetworkPolicy, the proxy and the upstream API
Service all at once — which is the only way to find out which of them is wrong.

**Files:**
- Create: `ui/server/Cargo.toml`, `ui/server/Cargo.lock`, `ui/server/rustfmt.toml`, `ui/server/.gitignore`
- Create: `ui/server/src/lib.rs`, `src/main.rs`, `src/config.rs`, `src/error.rs`, `src/proxy.rs`, `src/assets.rs`
- Create: `ui/server/tests/common/mod.rs`, `tests/proxy.rs`, `tests/assets.rs`, `tests/config.rs`
- Create: `deploy/Dockerfile.ui`
- Create: `deploy/helm/taldro/templates/ui-deployment.yaml`, `ui-service.yaml`, `ui-ingress.yaml`
- Create: `deploy/helm/goldens/staging-no-ui.yaml`, `deploy/helm/goldens/prod-no-ui.yaml`
- Modify: `deploy/helm/taldro/templates/_helpers.tpl`, `templates/networkpolicy.yaml`, `values.yaml`
- Modify: `deploy/helm/examples/staging.yaml`, `deploy/helm/examples/prod.yaml`
- Modify: `scripts/chart-lint.sh`, `.dockerignore`, `.env.example`, `.mise.toml`, `CLAUDE.md`
- Modify: `.github/workflows/ci.yml` (the `changes` job's `ui` output and filter, and the `ui` job gated on it), `.github/workflows/build.yml` (`ui-image`, and `chart` gating on it)
- Modify (k8s repo): `~/Sync/code/k8s/clusters/main-ha/apps/taldro-staging/application.yaml`
- Test: `ui/server/tests/proxy.rs`, `tests/assets.rs`, `tests/config.rs`

**Interfaces:**
- Consumes: nothing from an earlier web task (this is the first). From `main`: the chart's
  `taldro.fullname`, `taldro.name`, `taldro.chart`, `taldro.selectorLabels`,
  `taldro.serviceAccountName`, `taldro.secretName`, `taldro.httpPort` helpers; `values.yaml`'s
  top-level `podSecurityContext`, `securityContext`, `imagePullSecrets`, `serviceAccount`,
  `service.port` and `networkPolicy.*`; `scripts/chart-lint.sh`'s `render`, `want_in`, `deny` and
  `without_chart_name` helpers and its `ANCHORED` list; `.github/workflows/ci.yml`'s job shape
  (`runs-on: arc-runner-taldro`, per-job `permissions`, SHA-pinned actions with a version comment)
  **and its `changes` job** (#54, merge-base fix #56) — its `outputs` block, its `on`/`off` shell
  helpers, its four "run everything" early exits, and the `needs: changes` plus
  `if: needs.changes.outputs.<area> == 'true'` pair that `api`, `api-fuzz`, `chart` and `app`
  each carry; `.github/workflows/build.yml`'s three-part trust gate; `deny.toml` at the repository root;
  `.mise.toml`'s `[tools]` (rust 1.94.1 already pinned) and `[tasks.check].depends`.
- Produces:
  - Rust (`taldro_ui`): `pub fn version() -> &'static str`; `pub struct AppState { pub cfg:
    Arc<Config>, pub client: HttpClient }`; `pub fn router(state: AppState) -> axum::Router`.
  - `config`: `pub struct Config { bind, api_url, public_origin, max_body_bytes, log_format }` (all
    fields `pub`), `pub enum LogFormat { Json, Text }`, `pub enum ConfigError { Missing, Invalid }`,
    `Config::from_env()`, `Config::from_source(get)`, `pub const DEFAULT_MAX_BODY_BYTES: usize =
    14_046_549`, `pub fn normalise_origin(var, raw) -> Result<String, ConfigError>`.
  - `error`: `pub struct UiError { status, code, message }` with `forbidden`, `bad_gateway`,
    `payload_too_large`, `not_found`, `bad_request`, and `IntoResponse` emitting the API's
    `ErrorBody` envelope; `pub fn request_id() -> String`.
  - `proxy`: `pub type HttpClient`, `pub fn make_client()`, `pub const HOP_BY_HOP: [&str; 8]`,
    `pub fn upstream_uri(api_url, req_uri)`, `pub async fn forward(state, req, token: Option<&str>)`,
    `pub async fn proxy(State<AppState>, Request)`.
  - `assets`: `pub const INDEX_HTML: &str`, `pub const BOOT_JS: &str`, `pub async fn serve(Uri)`.
  - Chart: `taldro.ui.fullname` (`<fullname>-ui`), `taldro.ui.selectorLabels` (`component: ui`),
    `taldro.ui.labels`, `taldro.ui.imageTag`, `taldro.ui.httpPort`; the `ui:` values block with
    `enabled: false`; a fourth NetworkPolicy `<fullname>-ui` and the UI podSelector peer in `-api`.
  - Tooling: `mise run ui`, `ui:lint`, `ui:test`, `ui:check` (`check` depends on `ui:check`);
    the `changes` job's `ui` output and the CI `ui` job gated on it; the `ui-image` job in
    `build.yml` and `chart: needs: [image, ui-image]`.

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-01-walking-skeleton -b ui-01-walking-skeleton origin/main
cd .claude/worktrees/ui-01-walking-skeleton
mise install
cargo --version
```

Expected: `cargo 1.94.x`. Everything below runs from this directory.

- [ ] **Step 2: The crate skeleton**

Create `ui/server/Cargo.toml`. The bare `[workspace]` table is load-bearing: without it cargo walks
up the tree looking for a workspace root, finds none at the repository root, and this package is
fine — but a future workspace at the root would silently absorb it and couple its lockfile to the
API's. Declaring an empty workspace here says "this is its own root" permanently.

```toml
[package]
name = "taldro-ui"
version = "0.0.0"
edition = "2024"
rust-version = "1.94"
publish = false
description = "Static server and same-origin API proxy for the taldro web UI"

# Its own workspace root on purpose: this package is NOT a member of api/'s workspace and must
# never become one. A change here cannot change api/openapi.json or the committed Kotlin client.
[workspace]

[dependencies]
axum = { version = "0.8.6", default-features = false, features = ["http1", "tokio", "query"] }
clap = { version = "4.5.51", features = ["derive"] }
http-body-util = "0.1.3"
hyper = { version = "1.7.0", features = ["client", "http1"] }
hyper-util = { version = "0.1.18", features = ["client", "client-legacy", "http1", "tokio"] }
mime_guess = "2.0.5"
serde = { version = "1.0.228", features = ["derive"] }
serde_json = "1.0.145"
thiserror = "2.0.17"
tokio = { version = "1.48.0", features = ["macros", "rt-multi-thread", "net", "signal"] }
tower = "0.5.2"
tower-http = { version = "0.6.8", features = ["compression-gzip", "trace"] }
tracing = "0.1.41"
tracing-subscriber = { version = "0.3.20", features = ["env-filter", "json"] }

[dev-dependencies]
axum = { version = "0.8.6", default-features = false, features = ["http1", "tokio", "query"] }
http-body-util = "0.1.3"
tower = { version = "0.5.2", features = ["util"] }
wiremock = "0.6.5"

[profile.release]
opt-level = "s"
lto = true
codegen-units = 1
panic = "abort"
strip = false   # the Dockerfile strips, so a local release build keeps its symbols
```

Create `ui/server/rustfmt.toml` (a copy of `api/rustfmt.toml`):

```toml
edition = "2024"
```

Create `ui/server/.gitignore`:

```gitignore
/target
```

Add to the repository-root `.gitignore`, after the `# Rust` block's `/api/target/` line:

```gitignore
/ui/server/target/
/ui/web/node_modules/
/ui/web/dist/
!/ui/web/dist/.gitkeep
```

- [ ] **Step 3: Failing tests**

Three test files, all of which fail to compile right now because nothing exists. That is the
expected first failure.

Create `ui/server/tests/common/mod.rs`:

```rust
//! A test harness: a wiremock upstream plus the real router, driven through `tower::oneshot`
//! so no listener is bound. The proxy's own outbound call does reach wiremock over TCP, which
//! is the point — the hyper client, the URI construction and the header handling are all real.

use std::sync::Arc;

use axum::Router;
use axum::body::{Body, Bytes};
use axum::http::{HeaderMap, Request, StatusCode};
use http_body_util::BodyExt;
use taldro_ui::config::{Config, DEFAULT_MAX_BODY_BYTES, LogFormat};
use taldro_ui::{AppState, proxy};
use tower::ServiceExt;
use wiremock::MockServer;

pub struct Harness {
    pub upstream: MockServer,
    pub app: Router,
}

pub async fn harness() -> Harness {
    harness_with(|c| c).await
}

pub async fn harness_with(f: impl FnOnce(Config) -> Config) -> Harness {
    let upstream = MockServer::start().await;
    let cfg = f(Config {
        bind: "127.0.0.1:0".parse().expect("bind"),
        // wiremock's uri() carries a trailing slash on some versions; the proxy requires none.
        api_url: upstream.uri().trim_end_matches('/').to_string(),
        public_origin: "https://ui.example".to_string(),
        max_body_bytes: DEFAULT_MAX_BODY_BYTES,
        log_format: LogFormat::Text,
    });
    let state = AppState { cfg: Arc::new(cfg), client: proxy::make_client() };
    Harness { upstream, app: taldro_ui::router(state) }
}

/// Sends one request through the router and reads the whole response.
pub async fn send(app: &Router, req: Request<Body>) -> (StatusCode, HeaderMap, Bytes) {
    let res = app.clone().oneshot(req).await.expect("router is infallible");
    let status = res.status();
    let headers = res.headers().clone();
    let body = res.into_body().collect().await.expect("body").to_bytes();
    (status, headers, body)
}

/// `GET <path>` with no headers.
pub fn get(path: &str) -> Request<Body> {
    Request::builder().method("GET").uri(path).body(Body::empty()).expect("request")
}
```

Create `ui/server/tests/config.rs`:

```rust
use taldro_ui::config::{Config, ConfigError, DEFAULT_MAX_BODY_BYTES, LogFormat};

fn env(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> + use<'_> {
    let owned: Vec<(String, String)> =
        pairs.iter().map(|(k, v)| ((*k).to_string(), (*v).to_string())).collect();
    move |k: &str| owned.iter().find(|(n, _)| n == k).map(|(_, v)| v.clone())
}

const MINIMAL: &[(&str, &str)] = &[
    ("TALDRO_UI_API_URL", "http://taldro-staging"),
    ("TALDRO_UI_PUBLIC_ORIGIN", "https://staging.ui.taldro.com"),
];

#[test]
fn defaults_are_the_documented_ones() {
    let c = Config::from_source(env(MINIMAL)).expect("minimal config");
    assert_eq!(c.bind.to_string(), "0.0.0.0:8080");
    assert_eq!(c.max_body_bytes, DEFAULT_MAX_BODY_BYTES);
    assert_eq!(c.max_body_bytes, 10_485_760 * 4 / 3 + 65536);
    assert_eq!(c.log_format, LogFormat::Json);
}

#[test]
fn api_url_is_required() {
    let missing: &[(&str, &str)] = &[("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example")];
    match Config::from_source(env(missing)) {
        Err(ConfigError::Missing("TALDRO_UI_API_URL")) => {}
        other => panic!("expected Missing(TALDRO_UI_API_URL), got {other:?}"),
    }
}

#[test]
fn public_origin_is_required() {
    let missing: &[(&str, &str)] = &[("TALDRO_UI_API_URL", "http://api")];
    match Config::from_source(env(missing)) {
        Err(ConfigError::Missing("TALDRO_UI_PUBLIC_ORIGIN")) => {}
        other => panic!("expected Missing(TALDRO_UI_PUBLIC_ORIGIN), got {other:?}"),
    }
}

#[test]
fn a_trailing_slash_is_trimmed_not_refused() {
    // ArgoCD values are hand-written YAML; a trailing slash there would otherwise produce
    // `http://api//api/v1/me` on every request, which upstream answers 404 for.
    let with_slash: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://taldro-staging/"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example/"),
    ];
    let c = Config::from_source(env(with_slash)).expect("config");
    assert_eq!(c.api_url, "http://taldro-staging");
    assert_eq!(c.public_origin, "https://ui.example");
}

#[test]
fn an_origin_with_a_path_is_refused() {
    // `Origin` headers never carry a path, so a configured one can never match and every
    // mutating request would 403 with no clue why. Refuse at startup instead.
    let pathy: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example/app"),
    ];
    match Config::from_source(env(pathy)) {
        Err(ConfigError::Invalid { var: "TALDRO_UI_PUBLIC_ORIGIN", .. }) => {}
        other => panic!("expected Invalid(TALDRO_UI_PUBLIC_ORIGIN), got {other:?}"),
    }
}

#[test]
fn a_scheme_other_than_http_is_refused() {
    let bad: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "ftp://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
    ];
    assert!(matches!(
        Config::from_source(env(bad)),
        Err(ConfigError::Invalid { var: "TALDRO_UI_API_URL", .. })
    ));
}

#[test]
fn log_format_text_is_accepted_and_anything_else_refused() {
    let text: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
        ("TALDRO_UI_LOG_FORMAT", "text"),
    ];
    assert_eq!(Config::from_source(env(text)).expect("config").log_format, LogFormat::Text);

    let junk: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
        ("TALDRO_UI_LOG_FORMAT", "logfmt"),
    ];
    assert!(matches!(
        Config::from_source(env(junk)),
        Err(ConfigError::Invalid { var: "TALDRO_UI_LOG_FORMAT", .. })
    ));
}
```

Create `ui/server/tests/proxy.rs`:

```rust
mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode, header};
use common::{get, harness, harness_with, send};
use wiremock::matchers::{method, path, path_regex};
use wiremock::{Mock, ResponseTemplate};

#[tokio::test]
async fn a_get_under_api_v1_reaches_upstream_and_the_body_comes_back() {
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(401).set_body_raw(
            r#"{"error":{"code":"unauthorized","message":"missing bearer","details":null,"request_id":"r1"}}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(&h.app, get("/api/v1/me")).await;

    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(headers[header::CONTENT_TYPE], "application/json");
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"unauthorized""#));
}

#[tokio::test]
async fn the_path_and_query_are_forwarded_byte_for_byte() {
    // The one property the whole lookup feature rests on. A tag may contain `/`, `#` and `%`,
    // which reach us percent-encoded; re-parsing and re-serialising the path changes them.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path_regex(r"^/api/v1/lookup/.*$"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(r#"{"matches":[]}"#, "application/json"))
        .mount(&h.upstream)
        .await;

    let hostile = "/api/v1/lookup/a%2Fb%23c%25d?x=1%2B2";
    let (status, _, _) = send(&h.app, get(hostile)).await;
    assert_eq!(status, StatusCode::OK);

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    let got = seen.url.as_str();
    assert!(
        got.ends_with("/api/v1/lookup/a%2Fb%23c%25d?x=1%2B2"),
        "upstream saw {got}, which is not the bytes we were given"
    );
}

#[tokio::test]
async fn upstream_uri_never_decodes() {
    // Unit-level guard on the same property, so a failure names the function rather than the flow.
    let uri: axum::http::Uri = "/api/v1/lookup/a%2Fb%23c".parse().expect("uri");
    let out = taldro_ui::proxy::upstream_uri("http://up", &uri).expect("upstream uri");
    assert_eq!(out.to_string(), "http://up/api/v1/lookup/a%2Fb%23c");
}

#[tokio::test]
async fn an_etag_and_a_304_pass_through_untouched() {
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/inventories/i/items/x/image"))
        .respond_with(
            ResponseTemplate::new(304)
                .insert_header("etag", "\"abc\"")
                .insert_header("cache-control", "private, max-age=31536000, immutable"),
        )
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .uri("/api/v1/inventories/i/items/x/image?size=thumb")
        .header("if-none-match", "\"abc\"")
        .body(Body::empty())
        .expect("request");
    let (status, headers, _) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::NOT_MODIFIED);
    assert_eq!(headers["etag"], "\"abc\"");
    assert_eq!(headers["cache-control"], "private, max-age=31536000, immutable");

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert_eq!(seen.headers["if-none-match"], "\"abc\"");
}

#[tokio::test]
async fn hop_by_hop_headers_are_stripped_in_both_directions() {
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(
            ResponseTemplate::new(200)
                .insert_header("connection", "keep-alive")
                .insert_header("x-request-id", "r9")
                .set_body_raw("{}", "application/json"),
        )
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .uri("/api/v1/me")
        .header("connection", "keep-alive")
        .header("te", "trailers")
        .body(Body::empty())
        .expect("request");
    let (status, headers, _) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::OK);
    assert!(!headers.contains_key("connection"), "connection leaked downstream");
    // x-request-id is NOT hop-by-hop and must survive: it is the only thing tying a visible
    // failure to a log line.
    assert_eq!(headers["x-request-id"], "r9");

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert!(!seen.headers.contains_key("te"), "te leaked upstream");
}

#[tokio::test]
async fn a_body_over_the_limit_is_refused_before_upstream_sees_it() {
    let h = harness_with(|mut c| {
        c.max_body_bytes = 64;
        c
    })
    .await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories/i/items"))
        .respond_with(ResponseTemplate::new(201))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/inventories/i/items")
        .header("content-type", "application/json")
        .body(Body::from(vec![b'x'; 128]))
        .expect("request");
    let (status, _, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"payload_too_large""#));
    assert!(
        h.upstream.received_requests().await.expect("requests").is_empty(),
        "the oversized body reached upstream"
    );
}

#[tokio::test]
async fn an_unreachable_upstream_is_a_503_in_the_api_envelope() {
    let h = harness_with(|mut c| {
        // A port nothing listens on; the connect fails immediately.
        c.api_url = "http://127.0.0.1:1".to_string();
        c
    })
    .await;

    let (status, headers, body) = send(&h.app, get("/api/v1/me")).await;

    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(headers["retry-after"], "1");
    let text = String::from_utf8_lossy(&body);
    assert!(text.contains(r#""code":"unavailable""#));
    assert!(text.contains(r#""request_id":"ui-"#), "the envelope carries no request id: {text}");
}

#[tokio::test]
async fn every_method_is_proxied_not_only_get() {
    let h = harness().await;
    for m in ["POST", "PATCH", "DELETE", "PUT", "HEAD"] {
        Mock::given(method(m))
            .and(path("/api/v1/probe"))
            .respond_with(ResponseTemplate::new(204))
            .mount(&h.upstream)
            .await;
        let req = Request::builder()
            .method(m)
            .uri("/api/v1/probe")
            .body(Body::empty())
            .expect("request");
        let (status, _, _) = send(&h.app, req).await;
        assert_eq!(status, StatusCode::NO_CONTENT, "{m} was not proxied");
    }
}
```

Create `ui/server/tests/assets.rs`:

```rust
mod common;

use axum::http::{StatusCode, header};
use common::{get, harness, send};

#[tokio::test]
async fn the_root_serves_the_page() {
    let h = harness().await;
    let (status, headers, body) = send(&h.app, get("/")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/html; charset=utf-8");
    assert_eq!(headers[header::CACHE_CONTROL], "no-cache");
    let text = String::from_utf8_lossy(&body);
    assert!(text.contains("taldro"));
    // No inline script, ever: the CSP task 2 adds forbids one, and a page that only starts
    // failing when the CSP lands is a page whose failure nobody connects to the CSP.
    assert!(!text.contains("<script>"), "the page carries an inline script");
    assert!(text.contains(r#"<script src="/boot.js""#));
}

#[tokio::test]
async fn boot_js_is_served_as_javascript() {
    let h = harness().await;
    let (status, headers, body) = send(&h.app, get("/boot.js")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/javascript; charset=utf-8");
    assert!(String::from_utf8_lossy(&body).contains("/api/v1/me"));
}

#[tokio::test]
async fn a_deep_link_falls_back_to_the_page() {
    // Client-side routing: /inv/<uuid>/items must render the SPA shell, not a 404.
    let h = harness().await;
    let (status, headers, _) = send(&h.app, get("/inv/abc/items")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/html; charset=utf-8");
}

#[tokio::test]
async fn a_missing_file_with_an_extension_is_a_404() {
    // A mistyped asset must not be answered with HTML: the browser would then try to parse
    // the page as JavaScript and report a syntax error instead of a missing file.
    let h = harness().await;
    let (status, _, body) = send(&h.app, get("/assets/nope.js")).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"not_found""#));
}

#[tokio::test]
async fn healthz_answers_the_probes() {
    let h = harness().await;
    let (status, _, body) = send(&h.app, get("/healthz")).await;
    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&body).starts_with("ok taldro-ui "));
}

#[tokio::test]
async fn the_api_operational_routes_are_not_reachable_here() {
    // /docs, /metrics, /openapi.json and /readyz exist on the API host and must not exist on
    // the UI host: the proxy carries /api/v1/** and nothing else.
    let h = harness().await;
    for p in ["/docs", "/metrics", "/openapi.json", "/readyz"] {
        let (status, headers, _) = send(&h.app, get(p)).await;
        assert_eq!(status, StatusCode::OK, "{p}");
        assert_eq!(
            headers[header::CONTENT_TYPE], "text/html; charset=utf-8",
            "{p} was answered by something other than the SPA shell"
        );
        assert!(
            h.upstream.received_requests().await.expect("requests").is_empty(),
            "{p} was forwarded upstream"
        );
    }
}
```

- [ ] **Step 4: Run to verify failure**

```bash
cd ui/server && cargo nextest run 2>&1 | tail -20
```

Expected: compilation fails with `error[E0432]: unresolved import taldro_ui` / `failed to resolve:
use of undeclared crate or module` — the crate has no `src/` yet. That is the expected failure.

- [ ] **Step 5: `error.rs` — the API's envelope, from our side**

Create `ui/server/src/error.rs`:

```rust
//! Every error this container emits uses the API's own `ErrorBody` envelope (API spec section
//! 8 and 11), so the SPA needs exactly one error normaliser and a proxy refusal is handled
//! like an API refusal. The `request_id` is prefixed `ui-` so a grep can tell the two apart.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use axum::Json;
use axum::http::{HeaderValue, StatusCode, header};
use axum::response::{IntoResponse, Response};
use serde_json::json;

static COUNTER: AtomicU64 = AtomicU64::new(0);

/// A request id in the shape the API uses, prefixed so its origin is obvious in a log.
/// Nanoseconds plus a process-local counter: unique enough to correlate one failure, and it
/// costs no dependency.
pub fn request_id() -> String {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
    let n = COUNTER.fetch_add(1, Ordering::Relaxed);
    format!("ui-{nanos:032x}-{n:08x}")
}

#[derive(Debug, Clone)]
pub struct UiError {
    pub status: StatusCode,
    /// One of the API's 17 codes. Never a code of our own: the SPA branches on this set.
    pub code: &'static str,
    pub message: String,
}

impl UiError {
    pub fn new(status: StatusCode, code: &'static str, message: impl Into<String>) -> Self {
        Self { status, code, message: message.into() }
    }

    pub fn forbidden(message: impl Into<String>) -> Self {
        Self::new(StatusCode::FORBIDDEN, "forbidden", message)
    }

    pub fn bad_request(message: impl Into<String>) -> Self {
        Self::new(StatusCode::BAD_REQUEST, "bad_request", message)
    }

    pub fn not_found() -> Self {
        Self::new(StatusCode::NOT_FOUND, "not_found", "no such resource")
    }

    pub fn payload_too_large() -> Self {
        Self::new(
            StatusCode::PAYLOAD_TOO_LARGE,
            "payload_too_large",
            "the request body is larger than this server accepts",
        )
    }

    /// The upstream API could not be reached or answered nothing usable. 503 with
    /// `Retry-After: 1`, exactly as the API answers its own capacity failures, so the SPA's
    /// existing 503 handling covers it with no extra branch.
    pub fn bad_gateway() -> Self {
        Self::new(StatusCode::SERVICE_UNAVAILABLE, "unavailable", "the API is not reachable")
    }
}

impl IntoResponse for UiError {
    fn into_response(self) -> Response {
        let id = request_id();
        let body = json!({
            "error": {
                "code": self.code,
                "message": self.message,
                "details": serde_json::Value::Null,
                "request_id": id,
            }
        });
        let mut res = (self.status, Json(body)).into_response();
        if let Ok(v) = HeaderValue::from_str(&id) {
            res.headers_mut().insert("x-request-id", v);
        }
        if self.status == StatusCode::SERVICE_UNAVAILABLE {
            res.headers_mut().insert(header::RETRY_AFTER, HeaderValue::from_static("1"));
        }
        res
    }
}
```

- [ ] **Step 6: `config.rs`**

Create `ui/server/src/config.rs`:

```rust
//! Environment only, in the style of `api/src/config.rs`. Every value that could make the
//! container silently misbehave is refused at startup instead: a public origin carrying a path
//! can never equal an `Origin` header, so every mutating request would 403 with no clue why.

use std::net::SocketAddr;

/// `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536` for the API's default 10 MiB — the API's own body
/// limit on the two image routes (API spec section 12), so the API stays authoritative and this
/// proxy refuses only what the API would have refused.
pub const DEFAULT_MAX_BODY_BYTES: usize = 14_046_549;

pub const DEFAULT_BIND: &str = "0.0.0.0:8080";
pub const DEFAULT_COOKIE_TTL_DAYS: i64 = 30;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{var} is invalid: {why}")]
    Invalid { var: &'static str, why: String },
}

#[derive(Debug, Clone)]
pub struct Config {
    pub bind: SocketAddr,
    /// Origin only, no path, no trailing slash. The proxy concatenates this with the request's
    /// `path_and_query()` verbatim.
    pub api_url: String,
    /// The exact origin the browser sees. Task 2's CSRF layer compares `Origin` against it.
    pub public_origin: String,
    pub max_body_bytes: usize,
    pub log_format: LogFormat,
}

impl Config {
    pub fn from_env() -> Result<Self, ConfigError> {
        Self::from_source(|k| std::env::var(k).ok())
    }

    /// The whole of `from_env`, over an injectable source so the tests need no process
    /// environment (which is global and racy across parallel tests).
    pub fn from_source(get: impl Fn(&str) -> Option<String>) -> Result<Self, ConfigError> {
        let bind_raw = get("TALDRO_UI_BIND").unwrap_or_else(|| DEFAULT_BIND.to_string());
        let bind = bind_raw.parse::<SocketAddr>().map_err(|e| ConfigError::Invalid {
            var: "TALDRO_UI_BIND",
            why: format!("{bind_raw:?} is not a socket address: {e}"),
        })?;

        let api_url = normalise_origin(
            "TALDRO_UI_API_URL",
            &get("TALDRO_UI_API_URL").ok_or(ConfigError::Missing("TALDRO_UI_API_URL"))?,
        )?;
        let public_origin = normalise_origin(
            "TALDRO_UI_PUBLIC_ORIGIN",
            &get("TALDRO_UI_PUBLIC_ORIGIN").ok_or(ConfigError::Missing("TALDRO_UI_PUBLIC_ORIGIN"))?,
        )?;

        let max_body_bytes = match get("TALDRO_UI_MAX_BODY_BYTES") {
            None => DEFAULT_MAX_BODY_BYTES,
            Some(raw) => raw.parse::<usize>().map_err(|e| ConfigError::Invalid {
                var: "TALDRO_UI_MAX_BODY_BYTES",
                why: format!("{raw:?} is not a byte count: {e}"),
            })?,
        };

        let log_format = match get("TALDRO_UI_LOG_FORMAT").as_deref() {
            None | Some("json") => LogFormat::Json,
            Some("text") => LogFormat::Text,
            Some(other) => {
                return Err(ConfigError::Invalid {
                    var: "TALDRO_UI_LOG_FORMAT",
                    why: format!("{other:?} is neither \"json\" nor \"text\""),
                });
            }
        };

        Ok(Self { bind, api_url, public_origin, max_body_bytes, log_format })
    }
}

/// Accepts `http://host[:port]` and `https://host[:port]`, with at most a trailing slash.
/// Returns it without the trailing slash. Anything with a path, query or fragment is refused.
pub fn normalise_origin(var: &'static str, raw: &str) -> Result<String, ConfigError> {
    let trimmed = raw.trim().trim_end_matches('/');
    let invalid = |why: String| ConfigError::Invalid { var, why };

    let uri = trimmed
        .parse::<axum::http::Uri>()
        .map_err(|e| invalid(format!("{trimmed:?} is not a URI: {e}")))?;

    match uri.scheme_str() {
        Some("http") | Some("https") => {}
        other => return Err(invalid(format!("scheme {other:?} is not http or https"))),
    }
    let authority = uri
        .authority()
        .ok_or_else(|| invalid(format!("{trimmed:?} has no host")))?
        .as_str();
    if !uri.path().is_empty() && uri.path() != "/" {
        return Err(invalid(format!("{trimmed:?} carries a path; an origin must not")));
    }
    if uri.query().is_some() {
        return Err(invalid(format!("{trimmed:?} carries a query; an origin must not")));
    }

    Ok(format!("{}://{}", uri.scheme_str().unwrap_or("http"), authority))
}
```

- [ ] **Step 7: `proxy.rs`**

Create `ui/server/src/proxy.rs`:

```rust
//! The whole proxy. No business logic lives here: it forwards bytes and manages exactly one
//! header. Two properties are load-bearing and are unit-tested in `tests/proxy.rs`:
//!
//! 1. `path_and_query()` is forwarded byte-for-byte and never re-parsed. `http::Uri` stores the
//!    path as raw bytes and neither decodes nor normalises percent-encoding, so building the
//!    upstream URI by string concatenation preserves a tag containing `%2F`, `%23` or `%25`.
//! 2. `Authorization` is removed and then re-inserted, never merged, so a page script cannot
//!    smuggle a bearer of its own through the proxy.

use axum::body::Body;
use axum::extract::{Request, State};
use axum::http::{HeaderValue, Uri, header};
use axum::response::Response;
use http_body_util::{BodyExt, Limited};
use hyper_util::client::legacy::Client;
use hyper_util::client::legacy::connect::HttpConnector;
use hyper_util::rt::TokioExecutor;

use crate::AppState;
use crate::error::UiError;

pub type HttpClient = Client<HttpConnector, Body>;

pub fn make_client() -> HttpClient {
    let mut connector = HttpConnector::new();
    connector.set_nodelay(true);
    connector.set_connect_timeout(Some(std::time::Duration::from_secs(5)));
    Client::builder(TokioExecutor::new())
        .pool_idle_timeout(std::time::Duration::from_secs(30))
        .build(connector)
}

/// RFC 9110 hop-by-hop headers. Lowercase, sorted, so the list reads as the spec does.
pub const HOP_BY_HOP: [&str; 8] = [
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailer",
    "transfer-encoding",
    "upgrade",
];

fn strip_hop_by_hop(headers: &mut axum::http::HeaderMap) {
    for name in HOP_BY_HOP {
        headers.remove(name);
    }
}

/// `api_url` + the request's path and query, concatenated. Never parsed apart, never re-encoded.
pub fn upstream_uri(api_url: &str, req_uri: &Uri) -> Result<Uri, UiError> {
    let pq = req_uri.path_and_query().map(|p| p.as_str()).unwrap_or("/");
    let raw = format!("{api_url}{pq}");
    raw.parse::<Uri>().map_err(|e| UiError::bad_request(format!("unusable request path: {e}")))
}

/// Forwards one request upstream with an explicit bearer (`None` forwards none).
pub async fn forward(
    state: &AppState,
    req: Request,
    token: Option<&str>,
) -> Result<Response, UiError> {
    let (mut parts, body) = req.into_parts();
    let uri = upstream_uri(&state.cfg.api_url, &parts.uri)?;

    // A declared length over the limit is refused before a byte is read, which is what keeps an
    // oversized upload from reaching the API at all. A chunked body without a declared length is
    // bounded below by `Limited`.
    if let Some(len) = parts.headers.get(header::CONTENT_LENGTH).and_then(|v| v.to_str().ok())
        && let Ok(len) = len.parse::<usize>()
        && len > state.cfg.max_body_bytes
    {
        return Err(UiError::payload_too_large());
    }

    strip_hop_by_hop(&mut parts.headers);
    // Hyper sets Host from the URI; a downstream Host would name the UI, not the API.
    parts.headers.remove(header::HOST);
    // Never merge: remove first, then insert only what we decided.
    parts.headers.remove(header::AUTHORIZATION);
    if let Some(t) = token {
        let value = HeaderValue::from_str(&format!("Bearer {t}"))
            .map_err(|_| UiError::forbidden("the stored session is unusable"))?;
        parts.headers.insert(header::AUTHORIZATION, value);
    }
    // We are the origin server's only client and we do not ask for compression: the API would
    // gzip a body we would immediately hand to a browser that asked for its own encoding.
    parts.headers.remove(header::ACCEPT_ENCODING);

    parts.uri = uri;
    let limited = Limited::new(body, state.cfg.max_body_bytes);
    let out = Request::from_parts(parts, Body::new(limited));

    let res = state.client.request(out).await.map_err(|e| {
        tracing::warn!(error = %e, "upstream request failed");
        UiError::bad_gateway()
    })?;

    let (mut rparts, rbody) = res.into_parts();
    strip_hop_by_hop(&mut rparts.headers);
    Ok(Response::from_parts(rparts, Body::new(rbody.map_err(axum::Error::new))))
}

/// The `/api/v1/**` handler. Task 2 replaces this with a wrapper that unseals the session cookie
/// and passes the token to `forward`; until then it forwards whatever `Authorization` arrived,
/// which for the walking skeleton is none.
pub async fn proxy(State(state): State<AppState>, req: Request) -> Result<Response, UiError> {
    forward(&state, req, None).await
}
```

Two things to know when this does not compile on the first try. `let … && let …` chains in an `if`
are stable in edition 2024; if the toolchain complains, split them into nested `if let`s — the
behaviour is identical. And `Body::new(rbody.map_err(axum::Error::new))` is needed because hyper's
incoming body has hyper's error type, which `axum::body::Body` does not accept directly.

- [ ] **Step 8: `assets.rs` — the page that proves the whole path**

Create `ui/server/src/assets.rs`. Task 2 replaces the two constants with `rust-embed` over
`../web/dist`; the routing rules below do not change.

```rust
//! The walking skeleton's static half: one page and one script, held as constants. Task 2
//! replaces both with `rust_embed::Embed` over `../web/dist` and keeps these rules verbatim.
//!
//! No inline script, deliberately. The CSP task 2 adds is `script-src 'self'`, and a page that
//! works now and breaks then is a page whose breakage nobody attributes to the CSP.

use axum::http::{HeaderValue, StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};

use crate::error::UiError;

pub const INDEX_HTML: &str = r#"<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>taldro</title>
<link rel="icon" href="data:,">
<link rel="stylesheet" href="/boot.css">
</head>
<body>
<main>
<h1>taldro</h1>
<p>This is the walking skeleton. The SPA arrives in task 2.</p>
<h2>GET /healthz</h2>
<pre id="health">&hellip;</pre>
<h2>GET /api/v1/me, through the proxy</h2>
<pre id="me">&hellip;</pre>
</main>
<script src="/boot.js"></script>
</body>
</html>
"#;

pub const BOOT_CSS: &str = r#":root { color-scheme: light dark }
body { font: 16px/1.5 system-ui, sans-serif; margin: 0; padding: 1.5rem }
main { max-width: 46rem; margin: 0 auto }
pre { padding: .75rem; border-radius: .375rem; overflow-x: auto;
      background: color-mix(in srgb, currentColor 8%, transparent) }
"#;

pub const BOOT_JS: &str = r#"const show = (id, text) => { document.getElementById(id).textContent = text };
fetch('/healthz')
  .then((r) => r.text())
  .then((t) => show('health', t))
  .catch((e) => show('health', 'network: ' + String(e)));
fetch('/api/v1/me', { headers: { accept: 'application/json' } })
  .then(async (r) => show('me', r.status + ' ' + (await r.text())))
  .catch((e) => show('me', 'network: ' + String(e)));
"#;

fn body(content: &'static str, content_type: &'static str, cache: &'static str) -> Response {
    let mut res = content.into_response();
    res.headers_mut().insert(header::CONTENT_TYPE, HeaderValue::from_static(content_type));
    res.headers_mut().insert(header::CACHE_CONTROL, HeaderValue::from_static(cache));
    res
}

pub fn index() -> Response {
    body(INDEX_HTML, "text/html; charset=utf-8", "no-cache")
}

/// The routing rules the SPA needs, and the two that keep a mistake legible:
///
/// - `/assets/*` is content-hashed by Vite, so it is immutable for a year (task 2).
/// - `index.html` is `no-cache`: it names the current asset hashes and must never be stale.
/// - A path with **no** file extension and no matching asset is a client-side route and falls
///   back to the shell, so a deep link works.
/// - A path **with** an extension and no matching asset is a 404. Answering HTML there makes a
///   mistyped script tag surface as a JavaScript syntax error instead of a missing file.
pub async fn serve(uri: Uri) -> Response {
    let path = uri.path();
    match path {
        "/" | "/index.html" => index(),
        "/boot.js" => body(BOOT_JS, "text/javascript; charset=utf-8", "no-cache"),
        "/boot.css" => body(BOOT_CSS, "text/css; charset=utf-8", "no-cache"),
        _ => {
            let last = path.rsplit('/').next().unwrap_or("");
            if last.contains('.') {
                UiError::not_found().into_response()
            } else {
                index()
            }
        }
    }
}

pub async fn healthz() -> Response {
    (StatusCode::OK, format!("ok taldro-ui {}\n", crate::version())).into_response()
}
```

- [ ] **Step 9: `lib.rs` and `main.rs`**

Create `ui/server/src/lib.rs`:

```rust
pub mod assets;
pub mod config;
pub mod error;
pub mod proxy;

use std::sync::Arc;

use axum::Router;
use axum::routing::{any, get};
use tower_http::compression::CompressionLayer;
use tower_http::trace::TraceLayer;

use crate::config::Config;
use crate::proxy::HttpClient;

/// The version baked in at build time, the way `api/` does it: the Dockerfile sets
/// `TALDRO_VERSION` to the exact image tag, so `--version` names the image it came from.
pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or("0.0.0")
}

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<Config>,
    pub client: HttpClient,
}

pub fn router(state: AppState) -> Router {
    Router::new()
        .route("/healthz", get(assets::healthz))
        // `{*rest}` is axum 0.8's wildcard syntax (0.7 used `*rest`). `/api/v1` itself matches
        // no wildcard, so it gets its own route rather than silently rendering the SPA shell.
        .route("/api/v1", any(proxy::proxy))
        .route("/api/v1/{*rest}", any(proxy::proxy))
        .fallback(assets::serve)
        // tower-http's DefaultPredicate already excludes image/* (and gRPC, and SSE, and bodies
        // under 32 bytes), which is exactly the "never compress image bytes" rule of the spec.
        .layer(CompressionLayer::new())
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
```

Create `ui/server/src/main.rs`:

```rust
use std::process::ExitCode;
use std::sync::Arc;

use clap::{Parser, Subcommand};
use taldro_ui::config::{Config, LogFormat};
use taldro_ui::{AppState, proxy, router, version};
use tracing_subscriber::EnvFilter;

#[derive(Parser)]
#[command(
    name = "taldro-ui",
    version = version(),
    about = "Static server and same-origin API proxy for the taldro web UI"
)]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Serve the bundle and proxy /api/v1/** (the default).
    Serve,
}

#[tokio::main]
async fn main() -> ExitCode {
    let _ = Cli::parse();

    let cfg = match Config::from_env() {
        Ok(c) => c,
        Err(e) => {
            eprintln!("taldro-ui: {e}");
            return ExitCode::FAILURE;
        }
    };

    let filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info"));
    match cfg.log_format {
        LogFormat::Json => {
            tracing_subscriber::fmt().json().with_env_filter(filter).init();
        }
        LogFormat::Text => {
            tracing_subscriber::fmt().with_env_filter(filter).init();
        }
    }

    let bind = cfg.bind;
    let api_url = cfg.api_url.clone();
    let public_origin = cfg.public_origin.clone();
    let state = AppState { cfg: Arc::new(cfg), client: proxy::make_client() };

    let listener = match tokio::net::TcpListener::bind(bind).await {
        Ok(l) => l,
        Err(e) => {
            eprintln!("taldro-ui: cannot bind {bind}: {e}");
            return ExitCode::FAILURE;
        }
    };
    tracing::info!(version = version(), %bind, %api_url, %public_origin, "taldro-ui listening");

    if let Err(e) = axum::serve(listener, router(state)).with_graceful_shutdown(shutdown()).await {
        tracing::error!(error = %e, "server stopped");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

async fn shutdown() {
    let ctrl_c = async { tokio::signal::ctrl_c().await.expect("ctrl-c handler") };
    #[cfg(unix)]
    let term = async {
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("SIGTERM handler")
            .recv()
            .await;
    };
    #[cfg(not(unix))]
    let term = std::future::pending::<()>();
    tokio::select! { _ = ctrl_c => {}, _ = term => {} }
    tracing::info!("shutting down");
}
```

- [ ] **Step 10: Run the tests until green; lint; commit**

```bash
cd ui/server
cargo nextest run
cargo fmt
cargo fmt --check
cargo clippy --all-targets -- -D warnings
cargo deny --config ../../deny.toml check
```

Expected: `Summary [ … ] 19 tests run: 19 passed`; `cargo fmt --check` silent; clippy clean; `cargo
deny` ends `advisories ok, bans ok, licenses ok, sources ok`. If `cargo deny` flags a licence,
**do not** add an exception here — the repository has one policy file and it is shared with the
API; raise it and pick a different crate.

```bash
cd ../..
git add ui/server .gitignore
git commit -m "feat(ui): taldro-ui container serving a page and proxying /api/v1"
```

- [ ] **Step 11: `deploy/Dockerfile.ui`**

Create `deploy/Dockerfile.ui`. Repo-root context, digest-pinned bases mirroring `deploy/Dockerfile`.
Task 2 prepends the node stage that builds `ui/web` and copies its `dist` in; there is no `ui/web`
yet, so adding it now would be a stage that cannot build.

```dockerfile
# syntax=docker/dockerfile:1@sha256:ecfaec9ed6d810b56388c508f4121597bfbba70d41a6dfeee4d8cad5f295fc32

# ---- cargo-chef caches the dependency build as its own layer, exactly as deploy/Dockerfile does
FROM rust:1.94-bookworm@sha256:6ae102bdbf528294bc79ad6e1fae682f6f7c2a6e6621506ba959f9685b308a55 AS chef
RUN cargo install cargo-chef --locked
WORKDIR /app

FROM chef AS planner
COPY ui/server/ .
RUN cargo chef prepare --recipe-path recipe.json

FROM chef AS builder
COPY --from=planner /app/recipe.json recipe.json
RUN cargo chef cook --release --recipe-path recipe.json
COPY ui/server/ .
# Task 2 adds, immediately above the build:
#   COPY --from=web /w/dist /web/dist
# `#[folder = "../web/dist"]` resolves against CARGO_MANIFEST_DIR, which is /app here and
# ui/server locally, so /web/dist is the one path that works in both.
ARG TALDRO_VERSION=dev
ENV TALDRO_VERSION=${TALDRO_VERSION}
RUN cargo build --release --locked --bin taldro-ui \
 && strip target/release/taldro-ui

# ---- runtime: distroless with libgcc/libstdc++ for Rust's std, no shell, non-root uid 65532.
# Nothing is written at runtime, so this image needs no writable mount at all -- not even /tmp,
# unlike the API container.
FROM gcr.io/distroless/cc-debian12:nonroot@sha256:9dac0a79194e45a7da0158a9c6da57b217585af0786db3845d1f0ec1a0dd182f
COPY --from=builder /app/target/release/taldro-ui /usr/local/bin/taldro-ui
USER nonroot
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/taldro-ui"]
CMD ["serve"]
```

Replace `.dockerignore` whole. The current four lines make `ui/` invisible to the build context,
so the `COPY ui/server/ .` above would copy nothing and the build would fail with *could not find
Cargo.toml*:

```gitignore
*
!api/
api/target/
!ui/
ui/server/target/
ui/web/node_modules/
ui/web/dist/
!deploy/Dockerfile
!deploy/Dockerfile.ui
```

`ui/web/dist/` is excluded here and copied in by the node stage in task 2, so a stale local build
never reaches an image.

Verify the image builds and answers, from the repository root:

```bash
docker build -f deploy/Dockerfile.ui -t taldro-ui:local --build-arg TALDRO_VERSION=v0.0.0-local .
docker run --rm taldro-ui:local --version
docker run --rm -d --name ui-probe -p 18091:8080 \
  -e TALDRO_UI_API_URL=http://127.0.0.1:1 \
  -e TALDRO_UI_PUBLIC_ORIGIN=http://localhost:18091 \
  taldro-ui:local
sleep 2
curl -fsS http://localhost:18091/healthz
curl -fsS -o /dev/null -w '%{http_code}\n' http://localhost:18091/
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:18091/api/v1/me
docker rm -f ui-probe
```

Expected: `taldro-ui v0.0.0-local`; `ok taldro-ui v0.0.0-local`; `200`; `503` (nothing listens on
port 1, which is the unreachable-upstream path). Then:

```bash
git add deploy/Dockerfile.ui .dockerignore
git commit -m "build(ui): Dockerfile.ui, cargo-chef to distroless"
```

- [ ] **Step 12: Chart — helpers, the three templates, the NetworkPolicy, values**

Append to `deploy/helm/taldro/templates/_helpers.tpl`. Note that `taldro.selectorLabels` is **not**
touched: every existing selector and the VictoriaMetrics `component =~ api` scrape must keep
matching exactly what they match today.

```gotemplate
{{- define "taldro.ui.fullname" -}}
{{- printf "%s-ui" (include "taldro.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "taldro.ui.selectorLabels" -}}
app.kubernetes.io/name: {{ include "taldro.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: ui
{{- end }}

{{- define "taldro.ui.imageTag" -}}
{{- .Values.ui.image.tag | default .Chart.AppVersion }}
{{- end }}

{{- define "taldro.ui.labels" -}}
helm.sh/chart: {{ include "taldro.chart" . }}
{{ include "taldro.ui.selectorLabels" . }}
app.kubernetes.io/version: {{ include "taldro.ui.imageTag" . | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "taldro.ui.httpPort" -}}
{{- (splitList ":" .Values.ui.config.bind) | last }}
{{- end }}

{{- /* The in-cluster API this release's UI talks to, unless values name another. */ -}}
{{- define "taldro.ui.apiUrl" -}}
{{- if .Values.ui.config.apiUrl }}
{{- .Values.ui.config.apiUrl }}
{{- else }}
{{- printf "http://%s:%v" (include "taldro.fullname" .) .Values.service.port }}
{{- end }}
{{- end }}
```

Create `deploy/helm/taldro/templates/ui-deployment.yaml`:

```gotemplate
{{- if .Values.ui.enabled }}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "taldro.ui.fullname" . }}
  labels:
    {{- include "taldro.ui.labels" . | nindent 4 }}
spec:
  replicas: {{ .Values.ui.replicaCount }}
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  selector:
    matchLabels:
      {{- include "taldro.ui.selectorLabels" . | nindent 6 }}
  template:
    metadata:
      labels:
        {{- include "taldro.ui.selectorLabels" . | nindent 8 }}
      {{- with .Values.ui.podAnnotations }}
      annotations:
        {{- toYaml . | nindent 8 }}
      {{- end }}
    spec:
      serviceAccountName: {{ include "taldro.serviceAccountName" . }}
      automountServiceAccountToken: {{ .Values.serviceAccount.automount }}
      {{- with .Values.imagePullSecrets }}
      imagePullSecrets:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      securityContext:
        {{- toYaml .Values.podSecurityContext | nindent 8 }}
      containers:
        - name: ui
          image: "{{ .Values.ui.image.repository }}:{{ include "taldro.ui.imageTag" . }}"
          imagePullPolicy: {{ .Values.ui.image.pullPolicy }}
          args: ["serve"]
          securityContext:
            {{- toYaml .Values.securityContext | nindent 12 }}
          ports:
            - name: http
              containerPort: {{ include "taldro.ui.httpPort" . }}
              protocol: TCP
          env:
            - name: TALDRO_UI_BIND
              value: {{ .Values.ui.config.bind | quote }}
            - name: TALDRO_UI_API_URL
              value: {{ include "taldro.ui.apiUrl" . | quote }}
            - name: TALDRO_UI_PUBLIC_ORIGIN
              value: {{ required "ui.config.publicOrigin is required when ui.enabled" .Values.ui.config.publicOrigin | quote }}
            {{- /* int64 before quote for the same reason the API ConfigMap does it: helm parses
            numbers from a values file as float64, and a large one would reach the container in
            scientific notation, which the usize parse rejects at startup. */}}
            - name: TALDRO_UI_MAX_BODY_BYTES
              value: {{ .Values.ui.config.maxBodyBytes | int64 | quote }}
            - name: TALDRO_UI_LOG_FORMAT
              value: {{ .Values.ui.config.logFormat | quote }}
            - name: RUST_LOG
              value: {{ .Values.ui.config.rustLog | quote }}
            {{- /* Task 2 adds TALDRO_UI_COOKIE_TTL_DAYS and the TALDRO_UI_COOKIE_KEY
            secretKeyRef here, in the same commit as the SOPS key. Adding the reference before
            the key exists would put this pod in CreateContainerConfigError. */}}
          startupProbe:
            {{- toYaml .Values.ui.startupProbe | nindent 12 }}
          livenessProbe:
            {{- toYaml .Values.ui.livenessProbe | nindent 12 }}
          readinessProbe:
            {{- toYaml .Values.ui.readinessProbe | nindent 12 }}
          resources:
            {{- toYaml .Values.ui.resources | nindent 12 }}
      {{- /* No volumes at all. The binary writes nothing, so readOnlyRootFilesystem holds with
      no emptyDir -- not even the /tmp the API container mounts. */}}
      {{- with .Values.nodeSelector }}
      nodeSelector:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      {{- with .Values.affinity }}
      affinity:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      {{- with .Values.tolerations }}
      tolerations:
        {{- toYaml . | nindent 8 }}
      {{- end }}
{{- end }}
```

Create `deploy/helm/taldro/templates/ui-service.yaml`:

```gotemplate
{{- if .Values.ui.enabled }}
apiVersion: v1
kind: Service
metadata:
  name: {{ include "taldro.ui.fullname" . }}
  labels:
    {{- include "taldro.ui.labels" . | nindent 4 }}
spec:
  type: {{ .Values.ui.service.type }}
  ports:
    - port: {{ .Values.ui.service.port }}
      targetPort: http
      protocol: TCP
      name: http
  selector:
    {{- include "taldro.ui.selectorLabels" . | nindent 4 }}
{{- end }}
```

Create `deploy/helm/taldro/templates/ui-ingress.yaml`. It is its own object rather than a host
appended to `ingress.hosts`, because `ingress.yaml` hardcodes
`name: {{ include "taldro.fullname" $ }}` as every backend — an appended host would route the UI's
traffic to the API.

```gotemplate
{{- if and .Values.ui.enabled .Values.ui.ingress.enabled }}
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: {{ include "taldro.ui.fullname" . }}
  labels:
    {{- include "taldro.ui.labels" . | nindent 4 }}
  {{- with .Values.ui.ingress.annotations }}
  annotations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
spec:
  {{- with .Values.ui.ingress.className }}
  ingressClassName: {{ . }}
  {{- end }}
  {{- with .Values.ui.ingress.tls }}
  tls:
    {{- toYaml . | nindent 4 }}
  {{- end }}
  rules:
    {{- range .Values.ui.ingress.hosts }}
    - host: {{ .host | quote }}
      http:
        paths:
          {{- range .paths }}
          - path: {{ .path }}
            pathType: {{ .pathType }}
            backend:
              service:
                name: {{ include "taldro.ui.fullname" $ }}
                port:
                  name: http
          {{- end }}
    {{- end }}
{{- end }}
```

Edit `deploy/helm/taldro/templates/networkpolicy.yaml`. Two changes.

First, inside the existing `-api` policy's `ingress[0].from` list, after the monitoring
`namespaceSelector` entry and before `ports:`:

```gotemplate
        {{- if .Values.ui.enabled }}
        {{- /* A SEPARATE list entry, which is an OR. A podSelector written as a sibling key
        under one of the namespaceSelector entries above would AND with it and match nothing --
        the namespace default-deny would then drop every ui -> api request and every page 502s.
        A bare podSelector means "pods in this policy's own namespace", which is where the UI is. */}}
        - podSelector:
            matchLabels:
              {{- include "taldro.ui.selectorLabels" . | nindent 14 }}
        {{- end }}
```

Second, append a fourth policy at the end of the file, inside the outer
`{{- if .Values.networkPolicy.enabled }}`:

```gotemplate
{{- if .Values.ui.enabled }}
---
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ include "taldro.ui.fullname" . }}
  labels:
    {{- include "taldro.ui.labels" . | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      {{- include "taldro.ui.selectorLabels" . | nindent 6 }}
  policyTypes: [Ingress, Egress]
  ingress:
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ .Values.networkPolicy.ingressNamespace }}
      ports:
        - protocol: TCP
          port: {{ include "taldro.ui.httpPort" . }}
  egress:
    - to:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: kube-system
          podSelector:
            matchLabels:
              k8s-app: kube-dns
      ports:
        - protocol: UDP
          port: 53
        - protocol: TCP
          port: 53
    {{- /* The API pod and nothing else. With no other egress rule the UI pod cannot reach the
    internet at all, which is the correct blast radius for something that terminates a session
    cookie. */}}
    - to:
        - podSelector:
            matchLabels:
              {{- include "taldro.selectorLabels" . | nindent 14 }}
      ports:
        - protocol: TCP
          port: {{ include "taldro.httpPort" . }}
{{- end }}
```

Append the `ui:` block to `deploy/helm/taldro/values.yaml`, after the `metrics:` block:

```yaml
# The web UI: a second workload in this same chart, OFF by default and deliberately so.
# taldro-prod runs targetRevision ">=0.1.0 <1.0.0" with prune and selfHeal, so it adopts the next
# released chart unattended -- the released chart must therefore render byte-identically to the
# API-only chart until an environment's own values turn this on. scripts/chart-lint.sh proves
# exactly that against a committed golden.
ui:
  enabled: false
  replicaCount: 1
  image:
    repository: ghcr.io/schaurian/taldro-ui
    pullPolicy: IfNotPresent
    # Defaults to the chart's appVersion, which both pipelines set to the exact image tag. The
    # API and UI images always carry the same tag, so one appVersion drives both.
    tag: ""
  config:
    bind: "0.0.0.0:8080"
    # Empty means this release's own API Service; set it only to point at another.
    apiUrl: ""
    # Required when enabled: the exact origin the browser sees. The CSRF check compares
    # the Origin header against this string.
    publicOrigin: ""
    # TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536 for the API's default. Keep the two in step.
    maxBodyBytes: 14046549
    cookieTtlDays: 30
    logFormat: json
    rustLog: info
  service:
    type: ClusterIP
    port: 80
  ingress:
    enabled: false
    className: ""
    annotations: {}
    hosts: []
    tls: []
  podAnnotations: {}
  resources:
    requests:
      cpu: 10m
      memory: 32Mi
    limits:
      cpu: 200m
      memory: 128Mi
  # No migrations and no database, so the UI is ready as soon as it binds.
  startupProbe:
    httpGet:
      path: /healthz
      port: http
    periodSeconds: 2
    failureThreshold: 15
  livenessProbe:
    httpGet:
      path: /healthz
      port: http
    periodSeconds: 30
  readinessProbe:
    httpGet:
      path: /healthz
      port: http
    periodSeconds: 10
```

Note `cookieTtlDays` is declared here but not yet consumed by the Deployment; task 2 wires it,
and declaring it now keeps the values shape stable across one release.

- [ ] **Step 13: Example values and the ArgoCD staging block**

The example files are `chart-lint.sh`'s only input, so they represent the intended **end state** —
both environments with the UI on. What actually runs in a cluster is the ArgoCD Application's own
values, and prod's stays off until task 12.

Append to `deploy/helm/examples/staging.yaml`:

```yaml
ui:
  enabled: true
  config:
    publicOrigin: https://staging.ui.taldro.com
  ingress:
    enabled: true
    className: traefik
    annotations:
      traefik.ingress.kubernetes.io/router.entrypoints: websecure
      cert-manager.io/cluster-issuer: letsencrypt-prod
    hosts:
      - host: staging.ui.taldro.com
        paths:
          - path: /
            pathType: Prefix
    tls:
      - hosts: [staging.ui.taldro.com]
        secretName: taldro-staging-ui-tls
```

Append to `deploy/helm/examples/prod.yaml` the same block with `ui.taldro.com` and
`taldro-prod-ui-tls`.

In the k8s repository, add the same block to the raw `values:` string of
`~/Sync/code/k8s/clusters/main-ha/apps/taldro-staging/application.yaml`, at the same indentation as
the existing `ingress:` key (8 spaces). Prod's Application is **not** touched by this task.

```bash
cd ~/Sync/code/k8s
git pull --ff-only
$EDITOR clusters/main-ha/apps/taldro-staging/application.yaml
git add clusters/main-ha/apps/taldro-staging/application.yaml
git commit -m "feat(taldro): enable the web UI on staging.ui.taldro.com"
git push
cd -
```

- [ ] **Step 14: `chart-lint.sh` — the assertions and the golden**

Four edits to `scripts/chart-lint.sh`.

**(a)** Add the three templates to `ANCHORED`:

```bash
ANCHORED=(service deployment postgresql-service postgresql-deployment postgresql-pvc ingress networkpolicy configmap ui-deployment ui-service ui-ingress)
```

**(b)** Inside the `for env in staging prod` assertion loop, extend the host variable and add the
UI block. Change the `case` to also set `ui_host`:

```bash
  case "$env" in
    staging) host=staging.api.taldro.com; ui_host=staging.ui.taldro.com; storage=5Gi ;;
    prod) host=api.taldro.com; ui_host=ui.taldro.com; storage=10Gi ;;
  esac
```

and add, after the existing `want_in "$env" ingress … 'an ingress backend pointing at the API Service'`:

```bash
  # The UI is a second workload in the same chart. Its Service name is the contract the UI
  # Ingress is written against, and its Ingress must point at the UI Service and not the API's --
  # ingress.yaml hardcodes the API Service as every backend, which is why the UI has its own.
  want_in "$env" ui-service "^  name: $name-ui\$" "the UI Service named $name-ui"
  want_in "$env" ui-deployment "^  name: $name-ui\$" "the UI Deployment named $name-ui"
  want_in "$env" ui-ingress "^ {4}- host: \"${ui_host//./\\.}\"\$" "the $ui_host rule"
  want_in "$env" ui-ingress "^ {16}name: $name-ui\$" 'a UI ingress backend pointing at the UI Service'
  # Indent 12 is the UI container's own securityContext, the same anchoring the API assertions
  # use: the pod-level one at indent 8 does not constrain the container.
  want_in "$env" ui-deployment '^ {12}readOnlyRootFilesystem: true$' 'a read-only root filesystem on the UI container'
  want_in "$env" ui-deployment '^ {12}runAsUser: 65532$' 'the UI container running as uid 65532'
  # The UI writes nothing at runtime; a volume here means someone copied the API Deployment.
  deny "$env" '^ {6}- name: tmp$' 'a volume on the UI Deployment (it writes nothing)' # see note
  want_in "$env" ui-deployment '^ {14}value: "0\.0\.0\.0:8080"$' 'TALDRO_UI_BIND on the UI container'
  # The UI peer inside the -api policy. Without it the namespace default-deny drops ui -> api
  # and every page 502s -- and the render still looks plausible, which is why it is asserted.
  grep -A24 -E "^  name: $name-api\$" "$tmp/$env.networkpolicy.yaml" \
    | grep -qE '^ {14}app\.kubernetes\.io/component: ui$' \
    || { echo "chart-lint: the $env -api NetworkPolicy has no UI podSelector peer" >&2; exit 1; }
```

The `deny` line above needs care: `deny` greps the **whole** environment render, where the API
Deployment legitimately has a `- name: tmp` volume. Use an anchored check on the UI render instead:

```bash
  grep -qE '^      volumes:$' "$tmp/$env.ui-deployment.yaml" \
    && { echo "chart-lint: the UI Deployment in the $env render declares volumes; it writes nothing" >&2; exit 1; } \
    || true
```

**(c)** Raise the NetworkPolicy count from 3 to 4:

```bash
  [ "$(grep -c '^kind: NetworkPolicy$' "$tmp/$env.yaml")" = 4 ] \
    || { echo "chart-lint: $env: expected 4 NetworkPolicies (default-deny, api, postgresql, ui)" >&2; exit 1; }
```

**(d)** The golden. Add this block **after** `without_chart_name` is defined, near the end of the
file, and before the final `echo`:

```bash
# The single most important assertion in this file. taldro-prod adopts every released chart in
# ">=0.1.0 <1.0.0" unattended (prune: true, selfHeal: true), so a chart that grows a second
# workload must still render exactly today's API-only objects whenever ui.enabled is false.
# Regenerate the goldens deliberately, never to make this pass:
#   for env in staging prod; do
#     helm template "taldro-$env" deploy/helm/taldro -f "deploy/helm/examples/$env.yaml" \
#       --namespace "taldro-$env" --set ui.enabled=false \
#       | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' \
#       > "deploy/helm/goldens/$env-no-ui.yaml"
#   done
for env in staging prod; do
  render "$env" --set ui.enabled=false | without_chart_name > "$tmp/$env.no-ui.yaml"
  diff "deploy/helm/goldens/$env-no-ui.yaml" "$tmp/$env.no-ui.yaml" \
    || { echo "chart-lint: with ui.enabled=false the $env render is no longer the committed API-only golden" >&2; exit 1; }
done
```

Generate the goldens **from `origin/main`**, not from this branch — the point is that they are
today's chart, not this branch's chart with a flag off:

```bash
mkdir -p deploy/helm/goldens
git worktree add /tmp/taldro-main origin/main
for env in staging prod; do
  helm template "taldro-$env" /tmp/taldro-main/deploy/helm/taldro \
    -f "/tmp/taldro-main/deploy/helm/examples/$env.yaml" --namespace "taldro-$env" \
    | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' \
    > "deploy/helm/goldens/$env-no-ui.yaml"
done
git worktree remove /tmp/taldro-main
wc -l deploy/helm/goldens/*.yaml
mise run chart:lint
```

Expected: two files of a few hundred lines each, then `chart ok (staging and prod assertions pass;
taldro and taldro-staging render identically apart from helm.sh/chart)`. If the diff is not empty,
this branch has changed the API-only render and that is a bug in one of the templates above —
almost always a `{{- if .Values.ui.enabled }}` missing from a new object, or a stray blank line
where a `{{- ... -}}` should have trimmed.

Prove it bites:

```bash
sed -i 's/^  enabled: false$/  enabled: true/' deploy/helm/taldro/values.yaml
mise run chart:lint; echo "exit=$?"
git checkout deploy/helm/taldro/values.yaml
```

Expected: a non-zero exit with `with ui.enabled=false the staging render is no longer the committed
API-only golden` — because `--set ui.enabled=false` still wins, so this actually proves the
opposite; instead delete the `{{- if .Values.ui.enabled }}` guard from `ui-service.yaml`, run the
lint, see it fail, and restore it. That is the mutation that the golden is there to catch.

```bash
git add deploy/helm scripts/chart-lint.sh
git commit -m "feat(ui): chart templates for the ui workload, off by default, with a render golden"
```

- [ ] **Step 15: mise tasks and `.env.example`**

Add to `.mise.toml`, after the `app:check` task:

```toml
[tasks.ui]
description = "Run taldro-ui on 127.0.0.1:8091 against the API on 127.0.0.1:8090"
dir = "ui/server"
run = "cargo run -- serve"

[tasks."ui:lint"]
description = "Lint the ui container crate"
dir = "ui/server"
run = [
  "cargo fmt --check",
  "cargo clippy --all-targets -- -D warnings",
  "cargo deny --config ../../deny.toml check",
]

[tasks."ui:test"]
dir = "ui/server"
run = "cargo nextest run"

# Everything the CI `ui` job runs. Task 2 prepends the ui/web half.
[tasks."ui:check"]
description = "The whole CI ui job: fmt, clippy, deny, tests"
depends = ["ui:lint", "ui:test"]
```

and add `"ui:check"` to `[tasks.check].depends`.

Append to `.env.example` (the `[env] _.file = ".env"` line in `.mise.toml` means `mise run ui`
reads these):

```dotenv
# --- the web UI container (ui/server). `mise run ui` reads these.
TALDRO_UI_BIND=127.0.0.1:8091
TALDRO_UI_API_URL=http://127.0.0.1:8090
# Vite's dev server, which proxies /api to TALDRO_UI_BIND. The CSRF check compares the browser's
# Origin against this exactly, so it bites locally too rather than being a production surprise.
TALDRO_UI_PUBLIC_ORIGIN=http://localhost:5173
TALDRO_UI_LOG_FORMAT=text
```

```bash
cp .env.example .env.ui-check && mise run ui:check && rm .env.ui-check
git add .mise.toml .env.example
git commit -m "chore(ui): mise tasks ui, ui:lint, ui:test, ui:check"
```

- [ ] **Step 16: CI and the image pipeline**

Two edits to `.github/workflows/ci.yml`: the `changes` job gains a `ui` output, and a new `ui` job
gated on it goes after `chart`. Task 2 inserts the node steps ahead of the toolchain step.

**(a) The `changes` job.** Add `ui` to its `outputs` block, beside the three that are there:

```yaml
    outputs:
      api: ${{ steps.filter.outputs.api }}
      app: ${{ steps.filter.outputs.app }}
      chart: ${{ steps.filter.outputs.chart }}
      ui: ${{ steps.filter.outputs.ui }}
```

Add `on ui` to **all four** of the script's "run everything" early exits — not a PR or missing
shas, an undiffable range, an empty diff, and shared configuration. Missing one of them is the
failure mode this job's own header comment calls out: skipping wrongly is the only outcome that
matters, so every ambiguous case has to resolve to running.

```bash
            on api; on app; on chart; on ui
```

Then add the filter line itself, after the `chart` line, in the file's comment convention — each
line says why those paths and not others:

```bash
          # ui: the SPA, the proxy crate, the schema generator, and the Dockerfile that assembles
          # them. api/openapi.json is here for the same reason it is on the app line: the ui job
          # runs scripts/ui-client.sh check, the only gate proving the committed
          # ui/web/src/api/schema.d.ts still matches the document, so an api-only change that
          # edits it must run this job or the committed types go stale unnoticed.
          # scripts/ui-client.sh also matches the api line's `^scripts/`, so a change to it runs
          # both jobs -- a wasted api run, accepted rather than narrowing a deliberately
          # conservative filter. deploy/Dockerfile.ui likewise matches `^deploy/` and so also runs
          # chart; the chart's own ui-*.yaml templates and the render golden are gated there and
          # are deliberately NOT on this line, because no Rust or npm test can fail on a YAML edit.
          if echo "$files" | grep -Eq '^(ui/|api/openapi\.json$|scripts/ui-client\.sh$|deploy/Dockerfile\.ui$)'; then on ui; else off ui; fi
```

**(b) The `ui` job**, gated the way `api`, `chart` and `app` are:

```yaml
  ui:
    needs: changes
    if: needs.changes.outputs.ui == 'true'
    runs-on: arc-runner-taldro
    # ~5 minutes with a warm rust-cache; the headroom is for a cold one. Far below the api job's
    # 30 because there is no database, no sqlx and no coverage instrumentation here.
    timeout-minutes: 25
    permissions:
      contents: read
    env:
      CARGO_TERM_COLOR: always
      CARGO_PROFILE_DEV_DEBUG: line-tables-only
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          persist-credentials: false
      # Task 2 inserts here: setup-node, npm ci, scripts/ui-client.sh check, and the four npm
      # scripts. The web build MUST precede the cargo build: rust-embed reads ui/web/dist at
      # compile time, so a cargo build that runs first embeds whatever was there before.
      - uses: dtolnay/rust-toolchain@d1031067263f94b142dd6c0ce24c5eb9d02d52a0 # master 2026-09-03
        with:
          toolchain: "1.94"
          components: rustfmt, clippy
      - uses: Swatinem/rust-cache@6323deb102c322ba6fcbdcafc7e3dddab59af2b6 # v2.9.2
        with:
          workspaces: ui/server
      - uses: taiki-e/install-action@fa23953489c080190314742a9b907f8e97c6767c # v2.87.10
        with:
          tool: cargo-nextest,cargo-deny
      # The runner image ships no C toolchain; rustc needs cc to link.
      - name: Install C toolchain
        run: sudo apt-get update -qq && sudo apt-get install -y -qq --no-install-recommends build-essential pkg-config
      - name: Lint and test the ui container
        working-directory: ui/server
        run: |
          cargo fmt --check
          cargo clippy --all-targets -- -D warnings
          cargo deny --config ../../deny.toml check
          cargo nextest run
```

Add the `ui-image` job to `.github/workflows/build.yml`, after `image`, and change `chart` to
`needs: [image, ui-image]`. The identical three-part trust gate is repeated rather than inherited,
because `needs:` alone would let it run on a fork's `main`-named branch.

```yaml
  ui-image:
    if: >-
      github.event.workflow_run.conclusion == 'success'
      && github.event.workflow_run.head_repository.full_name == github.repository
      && github.event.workflow_run.event == 'push'
    runs-on: arc-runner-taldro
    timeout-minutes: 30
    permissions:
      contents: read
      packages: write
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          ref: ${{ github.event.workflow_run.head_sha }}
          persist-credentials: false
      # The SAME tag as the api image, computed the same way. That is what lets one chart
      # appVersion drive both images and one targetRevision roll both back together.
      - name: Compute tag
        id: meta
        run: echo "tag=sha-${HEAD_SHA::7}" >> "$GITHUB_OUTPUT"
        env:
          HEAD_SHA: ${{ github.event.workflow_run.head_sha }}
      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
      - uses: docker/build-push-action@10e90e3645eae34f1e60eeb005ba3a3d33f178e8 # v6.19.2
        with:
          context: .
          file: deploy/Dockerfile.ui
          push: true
          platforms: linux/amd64
          tags: ${{ env.UI_IMAGE }}:${{ steps.meta.outputs.tag }}
          build-args: TALDRO_VERSION=${{ steps.meta.outputs.tag }}
          # Its own gha scope, so an api-only merge is a full cache hit here (~40 s) and the two
          # builds never evict each other's layers.
          cache-from: type=gha,scope=taldro-ui
          cache-to: type=gha,scope=taldro-ui,mode=max
          provenance: false
```

and in the same file's top-level `env:`:

```yaml
env:
  IMAGE: ghcr.io/schaurian/taldro-api
  UI_IMAGE: ghcr.io/schaurian/taldro-ui
  CHARTS: oci://ghcr.io/schaurian/charts
```

and

```yaml
  chart:
    needs: [image, ui-image]
```

`chart` reads `needs.image.outputs.tag`, which still resolves — the tag is unchanged; `ui-image` is
only a gate, so a chart is never published naming a tag one of the two images does not carry.

```bash
mise run --skip-tools workflows:lint
git add .github/workflows/ci.yml .github/workflows/build.yml
git commit -m "ci: ui job, ui-image build, and chart gating on both images"
```

Expected: `actionlint` and `zizmor --min-severity medium` print nothing.

- [ ] **Step 17: `CLAUDE.md`**

Two edits. The opening line, so the tree is named:

```markdown
Home inventory with NFC and QR tags: a Rust API (`api/`), a web UI (`ui/` — a React SPA in `ui/web` served by a Rust static-server-plus-API-proxy in `ui/server`), a Kotlin Multiplatform app (`app/`, later), one Helm chart (`deploy/helm/taldro`).
```

A pointer under **Read first**:

```markdown
- `docs/superpowers/specs/2026-09-12-taldro-web-design.md` covers the web UI in `ui/`.
```

A bullet under **Working here**, after the API bullet:

```markdown
- UI: `mise run ui` runs the `ui/server` container locally on `127.0.0.1:8091` against the API on 8090; `cd ui/web && npm run dev` serves the SPA on 5173 and proxies `/api` to 8091. `scripts/ui-client.sh generate` after any `api/openapi.json` change, and commit `ui/web/src/api/schema.d.ts`; CI and the image build both fail on it being stale. The token lives only in the proxy's httpOnly cookie — never put it in the page.
```

and under **Deploy**:

```markdown
- The same merge also ships the `ui` image; `staging.ui.taldro.com` and (from the first release that enables it) `ui.taldro.com` are the web UI. One chart, one `appVersion`, both images on the same tag.
```

```bash
git add CLAUDE.md
git commit -m "docs: name ui/ in CLAUDE.md"
```

- [ ] **Step 18: Gate**

Local, in order:

```bash
mise run ui:check
mise run chart:lint
mise run --skip-tools workflows:lint
docker build -f deploy/Dockerfile.ui -t taldro-ui:gate --build-arg TALDRO_VERSION=v0.0.0-gate .
docker run --rm taldro-ui:gate --version
```

Expected: nextest `19 tests run: 19 passed`; `chart ok (…)`; the workflow linters silent;
`taldro-ui v0.0.0-gate`.

Open the PR and wait for it:

```bash
git push -u origin ui-01-walking-skeleton
gh pr create --title "feat(ui): walking skeleton — taldro-ui container live on staging" --body-file - <<'EOF'
## What
Task 1 of docs/superpowers/plans/2026-09-12-taldro-web. The `ui/server` crate (config, envelope,
streaming proxy, static page), `deploy/Dockerfile.ui`, three chart templates plus the `taldro.ui.*`
helpers, the fourth NetworkPolicy and the UI peer in `-api`, `ui.enabled: false` with a committed
render golden, the `chart-lint.sh` extension, `.dockerignore`, the CI `ui` job, `ui-image` in
build.yml with `chart` gating on both, mise tasks, and the staging ArgoCD `ui:` block.

## Verified
(filled in from the gate above, plus the staging observation in step 19)

## Left out
The SPA, the session cookie, CSRF, the security headers and `rust-embed` (task 2 — `assets.rs`
serves a constant page and the proxy forwards no bearer). `TALDRO_UI_COOKIE_KEY` is not yet
referenced by the Deployment; it lands with the SOPS key in task 2. Prod's ArgoCD `ui:` block
(task 12).

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks --watch --fail-fast
```

- [ ] **Step 19: The staging observation, which is the real gate**

Merge, then wait for the pipeline. `build.yml` runs on the push to `main` once CI is green, pushes
both images on the same `sha-*` tag, publishes the chart, and ArgoCD polls the chart registry
(within ~3 minutes; the CI refresh call is best-effort).

```bash
gh pr merge --squash
# then, after a few minutes:
kubectl -n taldro-staging get deploy taldro-staging-ui \
  -o jsonpath='{.spec.template.spec.containers[0].image}{"\n"}'
kubectl -n taldro-staging get ingress
kubectl -n taldro-staging get certificate
curl -sSI https://staging.ui.taldro.com/ | head -1
curl -sS https://staging.ui.taldro.com/healthz
curl -sS -o /dev/null -w '%{http_code}\n' https://staging.ui.taldro.com/api/v1/me
curl -sS https://staging.ui.taldro.com/api/v1/me
```

Expected: the image is `ghcr.io/schaurian/taldro-ui:sha-<7>` and the same seven characters as the
API Deployment's tag; a `taldro-staging-ui` Ingress; a `taldro-staging-ui-tls` Certificate with
`READY: True`; `HTTP/2 200`; `ok taldro-ui sha-<7>`; `401`; and the literal envelope
`{"error":{"code":"unauthorized",...}}`.

Then **open `https://staging.ui.taldro.com` in a browser** and confirm with your own eyes: a valid
certificate in the address bar, the heading, `ok taldro-ui sha-<7>` under *GET /healthz*, and
`401 {"error":{"code":"unauthorized",…}}` under *GET /api/v1/me*. Screenshot it into the PR
description. **The task is not done until that page has been seen.**

If the page renders but `/api/v1/me` shows a 503, the NetworkPolicy is the first suspect:

```bash
kubectl -n taldro-staging describe networkpolicy taldro-staging-api | sed -n '/Allowing ingress/,/Allowing egress/p'
kubectl -n taldro-staging logs deploy/taldro-staging-ui --tail=20
```

A `-api` policy whose ingress lists only the two namespace peers means the UI podSelector landed as
a sibling key instead of its own list entry, which is the failure step 14's assertion exists to
catch before it reaches a cluster.

## Plan defects found

1. **The `changes` job arrived mid-plan.** At `7fd6a42` `ci.yml` had no path filtering at all and
   this task added `ui` as a plain job; #54, #56 and #58 landed the `changes` job, its merge-base
   fix and the `app`-filter widening while the plan was being written, so step 16 now gates `ui`
   on it. See the README's *Plan defects found* item 1 for the full timeline. The `app` filter is
   **not** touched here: the defect the architecture decision predicted was real, and #58 fixes it.
2. **`deny` in `chart-lint.sh` greps the whole-environment render.** The natural way to write "the
   UI Deployment has no volumes" — `deny "$env" '^ {6}- name: tmp$'` — fails immediately, because
   the API Deployment in the same render legitimately has that volume. Step 14 uses an anchored
   grep against `$tmp/$env.ui-deployment.yaml` instead. Any future assertion about one workload
   must be anchored the same way; that is exactly what the `ANCHORED` mechanism is for.
3. **`ui.config.cookieTtlDays` is declared one task before it is consumed.** Deliberate: the values
   shape should not change twice inside one release cycle, and an unconsumed value renders nothing.
   Task 2 adds the env var and the `secretKeyRef` together with the SOPS key, because a
   `secretKeyRef` to a key that does not exist leaves the pod in `CreateContainerConfigError` and
   ArgoCD reporting Healthy-but-Degraded, which is a confusing way to learn about ordering.
</content>
</invoke>
