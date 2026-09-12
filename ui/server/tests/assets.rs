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
    assert!(
        !text.contains("<script>"),
        "the page carries an inline script"
    );
    assert!(text.contains(r#"<script src="/boot.js""#));
}

#[tokio::test]
async fn boot_js_is_served_as_javascript() {
    let h = harness().await;
    let (status, headers, body) = send(&h.app, get("/boot.js")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        headers[header::CONTENT_TYPE],
        "text/javascript; charset=utf-8"
    );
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
    for p in ["/docs", "/metrics", "/readyz"] {
        let (status, headers, _) = send(&h.app, get(p)).await;
        assert_eq!(status, StatusCode::OK, "{p}");
        assert_eq!(
            headers[header::CONTENT_TYPE],
            "text/html; charset=utf-8",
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
