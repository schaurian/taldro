mod common;

use std::pin::Pin;
use std::task::{Context, Poll};

use axum::body::{Body, Bytes};
use axum::http::{Request, StatusCode, header};
use common::{ORIGIN, get, harness, harness_with, send};
// The `http_body::Body` trait and its frame type, re-exported by hyper. Aliased because
// `axum::body::Body` above already owns the name.
use hyper::body::{Body as HttpBody, Frame};
use wiremock::matchers::{body_json, method, path, path_regex};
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
        .respond_with(
            ResponseTemplate::new(200).set_body_raw(r#"{"matches":[]}"#, "application/json"),
        )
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
    assert_eq!(
        headers["cache-control"],
        "private, max-age=31536000, immutable"
    );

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
    assert!(
        !headers.contains_key("connection"),
        "connection leaked downstream"
    );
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
        .header(header::ORIGIN, ORIGIN)
        .header("content-type", "application/json")
        .body(Body::from(vec![b'x'; 128]))
        .expect("request");
    let (status, _, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"payload_too_large""#));
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty(),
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
    assert!(
        text.contains(r#""request_id":"ui-"#),
        "the envelope carries no request id: {text}"
    );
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
            // The CSRF layer refuses a mutating request with no Origin before the proxy sees
            // it; what this test is about is the forwarding behind that check.
            .header(header::ORIGIN, ORIGIN)
            .uri("/api/v1/probe")
            .body(Body::empty())
            .expect("request");
        let (status, _, _) = send(&h.app, req).await;
        assert_eq!(status, StatusCode::NO_CONTENT, "{m} was not proxied");
    }
}

#[tokio::test]
async fn an_inbound_authorization_can_never_be_smuggled_upstream() {
    // The second load-bearing property of proxy.rs: whatever a page script (or an XSS payload
    // in one) puts in `Authorization`, the API sees only what the proxy decided. Task 2 rewrites
    // `forward` to unseal a session cookie into this header, so the guard has to exist first.
    // Two more removals ride along, both of which have a justifying comment in proxy.rs and
    // would otherwise have no test: `Host`, which downstream names the UI and not the API, and
    // `accept-encoding`, which would make the API gzip a body we hand straight to a browser.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .uri("/api/v1/me")
        .header(header::AUTHORIZATION, "Bearer attacker-token")
        .header(header::HOST, "ui.example")
        .header(header::ACCEPT_ENCODING, "br")
        .body(Body::empty())
        .expect("request");
    let (status, _, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::OK);

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert!(
        !seen.headers.contains_key("authorization"),
        "an inbound Authorization reached the API: {:?}",
        seen.headers.get("authorization")
    );
    assert!(
        !seen.headers.contains_key("accept-encoding"),
        "accept-encoding leaked upstream: {:?}",
        seen.headers.get("accept-encoding")
    );
    let host = seen.headers["host"].to_str().expect("host is ascii");
    assert_ne!(host, "ui.example", "the downstream Host reached the API");
    assert!(
        h.upstream.uri().ends_with(host),
        "upstream saw Host {host}, which does not name {}",
        h.upstream.uri()
    );
}

#[tokio::test]
async fn a_request_body_under_the_limit_reaches_upstream_byte_for_byte() {
    // Every create, update and image upload goes through `Limited`. Without this the wrapper is
    // only ever exercised on its refusal branch, and a proxy that dropped request bodies
    // entirely would still pass the suite.
    let h = harness().await;
    let payload = serde_json::json!({
        "name": "Küchenschublade",
        "quantity": 3,
        "note": "umlauts and a \" quote, so the bytes are not trivially equal to their debug form"
    });
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories/i/items"))
        .and(body_json(&payload))
        .respond_with(
            ResponseTemplate::new(201).set_body_raw(r#"{"id":"it_1"}"#, "application/json"),
        )
        .mount(&h.upstream)
        .await;

    let bytes = serde_json::to_vec(&payload).expect("serialise");
    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/inventories/i/items")
        .header(header::ORIGIN, ORIGIN)
        .header(header::CONTENT_TYPE, "application/json")
        .body(Body::from(bytes.clone()))
        .expect("request");
    let (status, _, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::CREATED);
    assert!(String::from_utf8_lossy(&body).contains(r#""id":"it_1""#));

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert_eq!(
        seen.body, bytes,
        "upstream did not see the request bytes we were given"
    );
}

/// A request body whose length is not known in advance: no `Content-Length`, and `size_hint()`
/// left at its default of "0 or more". That is what `fetch` with a `ReadableStream` body and
/// what `curl -T` send, and it is the one shape `forward`'s pre-flight size check cannot see.
struct ChunkedBody {
    remaining: usize,
}

impl HttpBody for ChunkedBody {
    type Data = Bytes;
    type Error = std::io::Error;

    fn poll_frame(
        mut self: Pin<&mut Self>,
        _cx: &mut Context<'_>,
    ) -> Poll<Option<Result<Frame<Bytes>, Self::Error>>> {
        if self.remaining == 0 {
            return Poll::Ready(None);
        }
        let n = self.remaining.min(32);
        self.remaining -= n;
        Poll::Ready(Some(Ok(Frame::data(Bytes::from(vec![b'x'; n])))))
    }
}

#[tokio::test]
async fn a_streaming_body_over_the_limit_is_a_413_and_not_an_upstream_failure() {
    // `Limited` trips mid-stream here, long after the connection is open, and surfaces as a
    // hyper client error. Mapping that to the generic `bad_gateway()` would blame the API for a
    // limit we imposed, point an operator at the NetworkPolicy, and tell the SPA through
    // `Retry-After: 1` to retry a request that can never succeed.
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
        .header(header::ORIGIN, ORIGIN)
        .header(header::CONTENT_TYPE, "application/octet-stream")
        .body(Body::new(ChunkedBody { remaining: 4096 }))
        .expect("request");
    let (status, headers, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"payload_too_large""#));
    assert!(
        !headers.contains_key("retry-after"),
        "a limit we imposed must not ask the client to retry"
    );
}
