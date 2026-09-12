mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode};
use common::{harness, send};
use wiremock::matchers::{method, path};
use wiremock::{Mock, ResponseTemplate};

fn mutating(method_name: &str, origin: Option<&str>) -> Request<Body> {
    let mut b = Request::builder()
        .method(method_name)
        .uri("/api/v1/inventories");
    if let Some(o) = origin {
        b = b.header("origin", o);
    }
    b.header("content-type", "application/json")
        .body(Body::from(r#"{"name":"Kitchen"}"#))
        .expect("request")
}

#[tokio::test]
async fn a_matching_origin_is_forwarded() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories"))
        .respond_with(ResponseTemplate::new(201).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let (status, _, _) = send(&h.app, mutating("POST", Some("https://ui.example"))).await;
    assert_eq!(status, StatusCode::CREATED);
}

#[tokio::test]
async fn a_missing_origin_is_refused_before_upstream_sees_anything() {
    // The assertion that matters is the second one. A 403 that still forwarded the request has
    // already done the damage.
    let h = harness().await;
    let (status, _, body) = send(&h.app, mutating("POST", None)).await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"forbidden""#));
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty()
    );
}

#[tokio::test]
async fn a_foreign_origin_is_refused() {
    let h = harness().await;
    let (status, _, _) = send(&h.app, mutating("POST", Some("https://evil.example"))).await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty()
    );
}

#[tokio::test]
async fn a_prefix_of_the_real_origin_is_refused() {
    // Equality, not `starts_with`: https://ui.example.evil.com must not pass.
    let h = harness().await;
    for o in [
        "https://ui.example.evil.com",
        "https://ui.exampl",
        "http://ui.example",
    ] {
        let (status, _, _) = send(&h.app, mutating("POST", Some(o))).await;
        assert_eq!(status, StatusCode::FORBIDDEN, "{o} was accepted");
    }
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty()
    );
}

#[tokio::test]
async fn every_mutating_method_is_covered() {
    let h = harness().await;
    for m in ["POST", "PATCH", "DELETE", "PUT"] {
        let (status, _, _) = send(&h.app, mutating(m, None)).await;
        assert_eq!(status, StatusCode::FORBIDDEN, "{m} was not checked");
    }
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty()
    );
}

#[tokio::test]
async fn get_and_head_need_no_origin() {
    // An <img src> carries no Origin. Requiring one would break every photo on the page.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;
    let (status, _, _) = send(&h.app, common::get("/api/v1/me")).await;
    assert_eq!(status, StatusCode::OK);
}

#[tokio::test]
async fn the_bare_prefix_with_a_trailing_slash_is_proxied_and_checked() {
    // `/api/v1/` matches neither `/api/v1` nor `/api/v1/{*rest}` -- matchit's wildcard needs at
    // least one character -- so without its own route it falls through to the SPA shell and a
    // mutating request there would skip the Origin check entirely.
    let h = harness().await;
    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/")
        .header("content-type", "application/json")
        .body(Body::from("{}"))
        .expect("request");
    let (status, _, body) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::FORBIDDEN, "/api/v1/ rendered the shell");
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"forbidden""#));
}
