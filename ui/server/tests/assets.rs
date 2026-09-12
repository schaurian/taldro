mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode, header};
use common::{get, harness, send};
use taldro_ui::assets::Assets;

/// `rust-embed` reads `ui/web/dist` at COMPILE time, so a suite run before the SPA was built
/// would exercise a container with no bundle in it and every assertion below would be about
/// `bundle_missing`. Say what to do instead.
fn require_bundle() {
    assert!(
        Assets::get("index.html").is_some(),
        "no bundle is embedded: run `npm ci && npm run build` in ui/web, then re-run cargo"
    );
}

/// The first content-hashed file Vite emitted, whatever it is called this build.
fn a_hashed_asset() -> String {
    Assets::iter()
        .map(|p| p.to_string())
        .find(|p| p.starts_with("assets/"))
        .expect("the bundle has no assets/ directory")
}

#[tokio::test]
async fn the_root_serves_the_spa_shell() {
    require_bundle();
    let h = harness().await;
    let (status, headers, body) = send(&h.app, get("/")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/html");
    // index.html names the current asset hashes, so it must never be cached.
    assert_eq!(headers[header::CACHE_CONTROL], "no-cache");
    let text = String::from_utf8_lossy(&body);
    assert!(text.contains(r#"id="root""#), "not the SPA shell: {text}");
    // No inline script, ever: `script-src 'self'` forbids one, and a page that only starts
    // failing in a browser is a page whose failure nobody connects to the CSP.
    assert!(
        !text.contains("<script>"),
        "the page carries an inline script"
    );
}

#[tokio::test]
async fn a_hashed_asset_is_immutable_and_revalidates_on_its_etag() {
    require_bundle();
    let h = harness().await;
    let asset = a_hashed_asset();

    let (status, headers, body) = send(&h.app, get(&format!("/{asset}"))).await;
    assert_eq!(status, StatusCode::OK, "{asset}");
    assert_eq!(
        headers[header::CACHE_CONTROL],
        "public, max-age=31536000, immutable"
    );
    assert!(!body.is_empty());
    let etag = headers[header::ETAG].to_str().expect("ascii").to_string();

    let req = Request::builder()
        .uri(format!("/{asset}"))
        .header(header::IF_NONE_MATCH, &etag)
        .body(Body::empty())
        .expect("request");
    let (status, headers, body) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::NOT_MODIFIED);
    assert_eq!(headers[header::ETAG], etag);
    assert!(body.is_empty());
}

#[tokio::test]
async fn a_deep_link_falls_back_to_the_shell() {
    // Client-side routing: /inv/<uuid>/items must render the SPA shell, not a 404.
    require_bundle();
    let h = harness().await;
    let (status, headers, _) = send(&h.app, get("/inv/abc/items")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/html");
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
    require_bundle();
    let h = harness().await;
    for p in ["/docs", "/metrics", "/readyz"] {
        let (status, headers, _) = send(&h.app, get(p)).await;
        assert_eq!(status, StatusCode::OK, "{p}");
        assert_eq!(
            headers[header::CONTENT_TYPE],
            "text/html",
            "{p} was answered by something other than the SPA shell"
        );
    }
    // `/openapi.json` carries an extension, so the rule above answers it 404 rather than with
    // the shell -- `a_missing_file_with_an_extension_is_a_404` is the same rule seen from the
    // other side. What matters for this test is identical either way: it is answered here.
    let (status, _, _) = send(&h.app, get("/openapi.json")).await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty(),
        "an API operational route was forwarded upstream"
    );
}

#[tokio::test]
async fn every_response_carries_the_security_headers() {
    // On the shell and on a proxy refusal alike: the layer sits outside both, so there is no
    // route that can be added without them.
    let h = harness().await;
    for req in [get("/healthz"), get("/assets/nope.js")] {
        let (_, headers, _) = send(&h.app, req).await;
        assert_eq!(headers["content-security-policy"], taldro_ui::headers::CSP);
        assert_eq!(headers["x-content-type-options"], "nosniff");
        assert_eq!(headers["referrer-policy"], "no-referrer");
        assert_eq!(headers["cross-origin-opener-policy"], "same-origin");
        assert!(
            headers["permissions-policy"]
                .to_str()
                .expect("ascii")
                .contains("camera=(self)")
        );
        // Traefik owns HSTS for the whole cluster. A second, differently configured header from
        // an origin server is how a wrong max-age reaches a browser that cannot be told otherwise.
        assert!(
            !headers.contains_key("strict-transport-security"),
            "this origin server must not set HSTS"
        );
    }
}

#[test]
fn resolve_is_the_whole_routing_rule() {
    use taldro_ui::assets::{Resolution, resolve};
    let bundle = |p: &str| matches!(p, "index.html" | "assets/index-a1b2.js" | "favicon.svg");

    assert_eq!(resolve("/", bundle), Resolution::Asset("index.html".into()));
    assert_eq!(
        resolve("/index.html", bundle),
        Resolution::Asset("index.html".into())
    );
    assert_eq!(
        resolve("/assets/index-a1b2.js", bundle),
        Resolution::Asset("assets/index-a1b2.js".into())
    );
    assert_eq!(
        resolve("/favicon.svg", bundle),
        Resolution::Asset("favicon.svg".into())
    );
    // Client-side routes: no extension, no asset, so the shell renders and the router takes over.
    assert_eq!(resolve("/inv/abc/items", bundle), Resolution::Shell);
    assert_eq!(resolve("/account/tokens", bundle), Resolution::Shell);
    assert_eq!(resolve("/signin", bundle), Resolution::Shell);
    // A mistyped asset must be a 404, not HTML: HTML would surface as a JavaScript syntax error.
    assert_eq!(resolve("/assets/typo.js", bundle), Resolution::NotFound);
    assert_eq!(resolve("/nope.css", bundle), Resolution::NotFound);
    // A dot in a path segment that is not the last one is not an extension.
    assert_eq!(resolve("/inv/a.b/items", bundle), Resolution::Shell);
}

#[test]
fn cache_control_is_immutable_only_for_hashed_assets() {
    use taldro_ui::assets::cache_control;
    assert_eq!(
        cache_control("assets/index-a1b2.js"),
        "public, max-age=31536000, immutable"
    );
    assert_eq!(cache_control("index.html"), "no-cache");
    assert_eq!(cache_control("favicon.svg"), "no-cache");
}
