mod common;

use std::pin::Pin;
use std::task::{Context, Poll};

use axum::body::{Body, Bytes};
use axum::http::{Request, StatusCode, header};
use axum::response::IntoResponse;
use common::{ORIGIN, get, harness, harness_with, send, test_config};
use http_body_util::BodyExt;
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
async fn a_header_named_by_connection_is_hop_by_hop_too() {
    // RFC 9110 section 7.6.1: `Connection` is a list of field names that are single-hop for this
    // message, whatever the fixed list says. Without reading it, `Connection: x-hop` forwards
    // `x-hop` upstream, which is exactly the smuggling shape a fixed list cannot cover.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .uri("/api/v1/me")
        // Two tokens and sloppy spacing, because that is what a real `Connection` looks like.
        .header("connection", "keep-alive, x-upstream-hop")
        .header("x-upstream-hop", "leaked")
        .header("x-kept", "kept")
        .body(Body::empty())
        .expect("request");
    let (status, _, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::OK);

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert!(
        !seen.headers.contains_key("x-upstream-hop"),
        "a header named by Connection reached the API"
    );
    assert_eq!(
        seen.headers["x-kept"], "kept",
        "an unrelated header was stripped along with it"
    );
}

#[test]
fn strip_hop_by_hop_reads_the_connection_list_in_either_direction() {
    // The unit-level guard on the same property. It exists because the response direction cannot
    // be driven honestly through wiremock: whether a `Connection` written into a mock response
    // survives its own hyper server and our hyper client is the test framework's business, not
    // this proxy's, and a test that silently passed on a header that never arrived would be
    // worse than none.
    let mut h = axum::http::HeaderMap::new();
    h.insert(
        "connection",
        "keep-alive, X-Hop , x-other".parse().expect("header value"),
    );
    h.insert("x-hop", "gone".parse().expect("header value"));
    h.insert("x-other", "gone".parse().expect("header value"));
    h.insert("te", "trailers".parse().expect("header value"));
    h.insert("x-kept", "kept".parse().expect("header value"));

    taldro_ui::proxy::strip_hop_by_hop(&mut h);

    assert!(!h.contains_key("connection"), "Connection itself survived");
    // Field names are case-insensitive and the list is whitespace-padded in the wild; both have
    // to be handled or the strip is trivially bypassed by typing `X-Hop` instead of `x-hop`.
    assert!(!h.contains_key("x-hop"), "a named header survived");
    assert!(!h.contains_key("x-other"), "the second token was ignored");
    assert!(
        !h.contains_key("te"),
        "the fixed list stopped being applied"
    );
    assert_eq!(h["x-kept"], "kept", "an unrelated header was stripped");
}

#[tokio::test]
async fn an_inbound_request_id_never_reaches_the_api() {
    // The API's `SetRequestIdLayer` mints an id only when `x-request-id` is absent, so a
    // forwarded one lets a page script choose the id in the API's logs, spans and error
    // envelopes -- and collide it with someone else's on purpose.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(
            ResponseTemplate::new(200)
                .insert_header("x-request-id", "generated-upstream")
                .set_body_raw("{}", "application/json"),
        )
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .uri("/api/v1/me")
        .header("x-request-id", "chosen-by-the-browser")
        .body(Body::empty())
        .expect("request");
    let (status, headers, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::OK);

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert!(
        !seen.headers.contains_key("x-request-id"),
        "a client-chosen request id reached the API: {:?}",
        seen.headers.get("x-request-id")
    );
    // The other direction is untouched: the API's own id is what ties a failure to a log line.
    assert_eq!(headers["x-request-id"], "generated-upstream");
}

#[tokio::test]
async fn a_wedged_upstream_is_a_504_and_not_a_503_or_a_500() {
    // The default upstream timeout is 45s, which no test should sit through, so what is asserted
    // here is the answer that timeout produces rather than the clock. It has to be tellable
    // apart from three other things at a glance: a bug in this container (5xx that is not a
    // gateway status), the API's own capacity refusal (503 + `Retry-After: 1`, which the SPA
    // retries in a second), and an answer the API wrote itself (the `ui-` request id).
    let res = taldro_ui::error::UiError::gateway_timeout().into_response();
    assert_eq!(res.status(), StatusCode::GATEWAY_TIMEOUT);
    assert!(
        !res.headers().contains_key("retry-after"),
        "a wedged upstream is not a capacity blip that clears in a second"
    );
    let id = res.headers()["x-request-id"].to_str().expect("ascii");
    assert!(
        id.starts_with("ui-"),
        "the id does not name this proxy: {id}"
    );

    let body = res.into_body().collect().await.expect("body").to_bytes();
    let text = String::from_utf8_lossy(&body);
    // `timeout` is one of the API's own codes and is what the SPA's fallback already maps 504 to,
    // so no branch has to be added over there.
    assert!(text.contains(r#""code":"timeout""#), "{text}");
    assert!(text.contains(r#""request_id":"ui-"#), "{text}");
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

/// The three routes the mails and the reset flow depend on are anonymous, and this proxy has no
/// special case for them: they match `/api/v1/{*rest}`, `proxy::authed` unseals nothing, and
/// `forward(.., None)` sends them upstream with NO `Authorization` header at all.
///
/// It is a test rather than a comment because the tempting change -- making `authed` answer 401
/// when there is no session cookie, which would look like tightening the proxy -- breaks the three
/// pages a mail opens, and would do it silently in production rather than here.
///
/// The `Origin` header is the protection these three actually have, and it is the CSRF layer's,
/// not the handler's: `tests/csrf.rs` covers a request without one. Here the header is correct,
/// so the requests go through.
///
/// Mutation: make `proxy::authed` refuse an absent cookie ->
/// `assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API")` fails with 403.
#[tokio::test]
async fn anonymous_auth_routes_reach_the_api_with_no_bearer() {
    let h = harness().await;
    for p in [
        "/api/v1/auth/forgot",
        "/api/v1/auth/reset",
        "/api/v1/auth/verify",
    ] {
        Mock::given(method("POST"))
            .and(path(p))
            .respond_with(ResponseTemplate::new(202))
            .mount(&h.upstream)
            .await;
        let req = Request::builder()
            .method("POST")
            .uri(p)
            .header(header::ORIGIN, ORIGIN)
            .header(header::CONTENT_TYPE, "application/json")
            .body(Body::from(r#"{"token":"t"}"#))
            .expect("request");
        let (status, _, _) = send(&h.app, req).await;
        assert_eq!(status, StatusCode::ACCEPTED, "{p} did not reach the API");
    }

    // And not one of them carried a bearer or a cookie upstream.
    for seen in h.upstream.received_requests().await.expect("requests") {
        assert!(
            !seen.headers.contains_key("authorization"),
            "an anonymous auth route sent an Authorization upstream: {:?}",
            seen.headers.get("authorization")
        );
        assert!(
            !seen.headers.contains_key("cookie"),
            "an anonymous auth route relayed the browser's cookie upstream"
        );
    }

    // The anonymous GET the clients gate on, on the same router, with no Origin at all -- which is
    // right: `csrf::require_origin` exempts GET, and must, or every `<img src>` on the page would
    // be a 403.
    Mock::given(method("GET"))
        .and(path("/api/v1/server"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(
            r#"{"version":"0.0.0","registration":"invite","email":true}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;
    let (status, _, body) = send(&h.app, get("/api/v1/server")).await;
    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&body).contains(r#""registration":"invite""#));
}

/// The proxy's ceiling has to be ABOVE the API's own request timeout, or the proxy decides the
/// answer to a request the API was still going to answer properly.
///
/// This is not an abstract preference. `POST /inventories/{inv}/ai/draft` calls a model provider
/// with `TALDRO_AI_TIMEOUT` (25s by default, and refused at startup unless it is strictly under
/// the API's 30s request timeout), so the API always answers -- a hung provider becomes a
/// `502 bad_gateway` with `details.reason = "ai_provider"` at about 25s. The proxy's budget also
/// covers streaming the request body upstream, and a 3 MB photo on a mobile uplink is seconds of
/// it. At the old 30s the proxy would turn that 502 into a 504 the SPA reads as `timeout`, after
/// the API had already charged the person's AI allowance for the call.
///
/// Mutation: set `DEFAULT_UPSTREAM_TIMEOUT` back to 30s -> this fails on the `>` assertion.
#[test]
fn the_proxy_outlives_the_api_it_proxies() {
    assert!(
        taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT > taldro_ui::config::API_REQUEST_TIMEOUT,
        "the proxy ({:?}) must not give up before the API ({:?}) has answered",
        taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT,
        taldro_ui::config::API_REQUEST_TIMEOUT,
    );
}

/// And the timeout still bites. Raising a ceiling is only safe if the ceiling is still a ceiling:
/// an upstream that accepts the connection and then wedges must still be given up on, or a proxy
/// task and the browser connection behind it are held for as long as the kernel keeps the socket.
///
/// Mutation: drop the `tokio::time::timeout` wrapper in `proxy::authed` -> this test hangs and
/// fails on nextest's slow-timeout rather than on an assertion, which is still red and still
/// names this test.
#[tokio::test]
async fn a_configured_timeout_still_turns_a_wedged_upstream_into_a_504() {
    let h = harness_with(|mut c| {
        c.upstream_timeout = std::time::Duration::from_millis(150);
        c
    })
    .await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_delay(std::time::Duration::from_secs(2)))
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(&h.app, get("/api/v1/me")).await;
    assert_eq!(status, StatusCode::GATEWAY_TIMEOUT, "{:?}", body);
    assert!(
        !headers.contains_key("retry-after"),
        "a wedged upstream is not a capacity blip that clears in a second"
    );
    let text = String::from_utf8_lossy(&body);
    assert!(text.contains(r#""code":"timeout""#), "{text}");
}

// --- the AI routes: their deadline follows TALDRO_AI_TIMEOUT (#379) -------------------------

/// The three AI routes get twice `TALDRO_AI_TIMEOUT` plus 20 s, because the API retries a local
/// host's first call after idle once and measures their deadlines from twice the timeout: 70 s at
/// the default 25 s; a self-hoster's `TALDRO_AI_TIMEOUT=60s` moves them to 140 s, past the API's
/// own 125 s and 135 s for them, and moves nothing else.
///
/// Mutation: drop the AI arm in `deadline_for` -> the 140 s assertion fails on 45 s. Mutation:
/// drop the `* 2` -> the 140 s assertion fails on 80 s (under the API's 135 s for find). Mutation:
/// drop `cfg.upstream_timeout.max(..)` -> the 4-minute row fails on 70 s.
#[test]
fn the_ai_routes_deadline_follows_the_ai_timeout() {
    use axum::http::Method;
    use std::time::Duration;
    let inv = "/api/v1/inventories/0194e7c2-0000-7000-8000-000000000000";
    let hosted = test_config();
    for tail in ["/ai/draft", "/ai/ask", "/ai/find"] {
        assert_eq!(
            taldro_ui::proxy::deadline_for(&Method::POST, &format!("{inv}{tail}"), &hosted),
            Duration::from_secs(70),
            "{tail}"
        );
    }
    let slow = taldro_ui::config::Config {
        ai_timeout: Duration::from_secs(60),
        ..test_config()
    };
    for tail in ["/ai/draft", "/ai/ask", "/ai/find"] {
        let d = taldro_ui::proxy::deadline_for(&Method::POST, &format!("{inv}{tail}"), &slow);
        assert_eq!(d, Duration::from_secs(140), "{tail}");
        // The API's deadline for find is twice the AI timeout + 15 s: the proxy stays outside it.
        assert!(d > slow.ai_timeout * 2 + Duration::from_secs(15), "{tail}");
    }
    for (method, path) in [
        (Method::GET, format!("{inv}/ai/ask")),
        (Method::POST, format!("{inv}/ai/threads")),
        (Method::POST, format!("{inv}/items")),
        (Method::POST, "/api/v1/inventories//ai/draft".to_owned()),
        (Method::POST, format!("{inv}/x/ai/draft")),
    ] {
        assert_eq!(
            taldro_ui::proxy::deadline_for(&method, &path, &slow),
            slow.upstream_timeout,
            "{method} {path}"
        );
    }
    let long_upstream = taldro_ui::config::Config {
        upstream_timeout: Duration::from_secs(240),
        ..test_config()
    };
    assert_eq!(
        taldro_ui::proxy::deadline_for(&Method::POST, &format!("{inv}/ai/draft"), &long_upstream),
        Duration::from_secs(240),
        "never under the configured upstream timeout"
    );
}

/// `ai/receipt` (#377) reads a whole document: the API calls the provider with the AI timeout
/// plus 35 s and answers within 10 s more (70 s at the default 25 s). The proxy stays 5 s
/// outside it: 75 s hosted, 110 s for a 60 s local model, and never under the configured one.
///
/// Mutation: drop the receipt arm in `deadline_for` -> the 75 s assertion fails on 45 s.
/// Mutation: `RECEIPT_PROXY_MARGIN` 50 s -> 40 s -> the 75 s assertion fails on 65 s.
#[test]
fn the_receipt_route_outlasts_the_api_deadline() {
    use axum::http::Method;
    use std::time::Duration;
    let inv = "/api/v1/inventories/0194e7c2-0000-7000-8000-000000000000";
    let at = |method: &Method, path: &str, cfg: &taldro_ui::config::Config| {
        taldro_ui::proxy::deadline_for(method, path, cfg)
    };
    let hosted = test_config();
    assert_eq!(
        at(&Method::POST, &format!("{inv}/ai/receipt"), &hosted),
        Duration::from_secs(75)
    );
    let slow = taldro_ui::config::Config {
        ai_timeout: Duration::from_secs(60),
        ..test_config()
    };
    assert_eq!(
        at(&Method::POST, &format!("{inv}/ai/receipt"), &slow),
        Duration::from_secs(110)
    );
    for (method, path) in [
        (Method::GET, format!("{inv}/ai/receipt")),
        (Method::POST, format!("{inv}/receipts")),
        (Method::POST, "/api/v1/inventories//ai/receipt".to_owned()),
        (Method::POST, format!("{inv}/x/ai/receipt")),
    ] {
        assert_eq!(
            at(&method, &path, &hosted),
            hosted.upstream_timeout,
            "{method} {path}"
        );
    }
    let long_upstream = taldro_ui::config::Config {
        upstream_timeout: Duration::from_secs(120),
        ..test_config()
    };
    assert_eq!(
        at(&Method::POST, &format!("{inv}/ai/receipt"), &long_upstream),
        Duration::from_secs(120)
    );
}

// --- the import route: one path, one exception ---------------------------------------------

/// One path, and only one, gets the import's deadline (import plan of 2026-09-21, decided
/// question 16). A pure function, because the alternative is asserting a ten-minute timeout by
/// waiting for it.
///
/// Mutation: drop the `method == Method::POST` clause in `deadline_for` -> fails on the
/// `(Method::GET, IMPORT_PATH)` row. Mutation: return `IMPORT_UPSTREAM_TIMEOUT` for every path ->
/// fails on the first other row.
#[test]
fn only_a_post_to_the_import_path_gets_the_import_deadline() {
    use axum::http::Method;
    let cfg = test_config();
    assert_eq!(
        taldro_ui::proxy::deadline_for(&Method::POST, taldro_ui::proxy::IMPORT_PATH, &cfg),
        taldro_ui::proxy::IMPORT_UPSTREAM_TIMEOUT
    );
    // Mutation: drop `|| path == CSV_IMPORT_PATH` -> the CSV import gets the ordinary deadline
    // and this assertion fails.
    assert_eq!(
        taldro_ui::proxy::deadline_for(&Method::POST, taldro_ui::proxy::CSV_IMPORT_PATH, &cfg),
        taldro_ui::proxy::IMPORT_UPSTREAM_TIMEOUT
    );
    for (method, path) in [
        (Method::GET, taldro_ui::proxy::IMPORT_PATH),
        (Method::GET, taldro_ui::proxy::CSV_IMPORT_PATH),
        (Method::POST, "/api/v1/inventories"),
        (Method::POST, "/api/v1/inventories/import/extra"),
        (Method::POST, "/api/v1/inventories/import/"),
        (Method::PATCH, "/api/v1/inventories/import"),
    ] {
        assert_eq!(
            taldro_ui::proxy::deadline_for(&method, path, &cfg),
            cfg.upstream_timeout,
            "{method} {path}"
        );
    }
}

/// The three deadlines on this path nest outward, so the innermost one -- the API's own 600 s --
/// is the one that fires, and a slow import is answered with the API's `408 timeout` document
/// rather than a bare gateway timeout that carries no code and no request id.
///
/// Mutation: set `IMPORT_UPSTREAM_TIMEOUT` to 600 s or below -> the first assertion fails.
#[test]
fn the_import_deadline_is_outside_the_apis_own() {
    assert!(
        taldro_ui::proxy::IMPORT_UPSTREAM_TIMEOUT > std::time::Duration::from_secs(600),
        "the API's own import deadline is 600s; this one must be outside it, not inside"
    );
    assert!(
        taldro_ui::proxy::IMPORT_UPSTREAM_TIMEOUT > taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT,
        "an exception that is not longer than the rule is not an exception"
    );
}

/// The one ceiling, pinned as a literal with the reason it is that number -- because the import
/// has no ceiling of its own any more, and this is the number its 12 MiB has to stay under for
/// that to hold (decided question 16). The API pins the same pair from its side
/// (`the_size_limits_are_the_numbers_the_pod_was_sized_for`): the two ship as two containers and
/// neither can read the other's constant, so each asserts the literal and a change made to one
/// and not to the other goes red here or there.
///
/// Mutation: change `DEFAULT_MAX_BODY_BYTES` to `1_048_576` -> this fails on the literal, and the
/// const block below stops compiling, which is the stronger half.
#[test]
fn the_ordinary_ceiling_is_the_thirteen_and_a_bit_mebibytes_the_api_takes() {
    assert_eq!(
        taldro_ui::config::DEFAULT_MAX_BODY_BYTES,
        14_046_549,
        "13.4 MiB: the API's Config::body_limit() at its default TALDRO_MAX_IMAGE_BYTES"
    );
    // A const block, because clippy is right that two constants compare at compile time -- and
    // that is the stronger assertion anyway: this one cannot be built, not merely cannot pass.
    const {
        // `api/src/inventories/import/mod.rs`'s `MAX_IMPORT_BYTES`, written out in this crate.
        assert!(12_582_912 < taldro_ui::config::DEFAULT_MAX_BODY_BYTES)
    };
}

/// MUST-RUN mutation target (P1). The import path has no ceiling of its own any more: 12 MiB of
/// manifest is under the one every path has, so a body over `max_body_bytes` is refused here,
/// before the upstream connection opens, on the import path exactly as on every other -- and the
/// hundred megabytes this path used to let through reach nobody. The first half is what says the
/// path was narrowed and not closed: a body under the one ceiling still reaches the API.
#[tokio::test]
async fn the_import_path_keeps_the_ordinary_body_ceiling() {
    let h = harness_with(|mut c| {
        c.max_body_bytes = 64;
        c
    })
    .await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories/import"))
        .respond_with(ResponseTemplate::new(201).set_body_string("{}"))
        .mount(&h.upstream)
        .await;

    // Under the one ceiling: an import is still an import.
    let (status, _, body) = send(&h.app, import_post(vec![b'z'; 32])).await;
    assert_eq!(
        status,
        StatusCode::CREATED,
        "{}",
        String::from_utf8_lossy(&body)
    );

    // Over it: refused here, and the upstream count does not move.
    let (status, _, body) = send(&h.app, import_post(vec![b'z'; 128])).await;
    assert_eq!(status, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"payload_too_large""#));
    assert_eq!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .len(),
        1,
        "the oversized body reached upstream"
    );
}

/// And that ceiling governs everything else exactly as it did: the import path lost an exception,
/// it did not hand one to the rest, so a 128-byte POST to the route next door is still a 413 from
/// this container (#285's promise: every other path is byte for byte what it was).
///
/// Mutation: in `forward`, `let max_bytes = 104_857_600;` -> this fails on the 413.
#[tokio::test]
async fn the_ordinary_ceiling_still_governs_every_other_route() {
    let h = harness_with(|mut c| {
        c.max_body_bytes = 64;
        c
    })
    .await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories"))
        .respond_with(ResponseTemplate::new(201).set_body_string("{}"))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/inventories")
        .header(header::ORIGIN, ORIGIN)
        .header("content-type", "application/json")
        .body(Body::from(vec![b'z'; 128]))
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

/// MUST-RUN mutation target (P2). The deadline half, in both directions, against one wedged
/// upstream. The configured timeout is 150 ms and the upstream takes 400 ms: the import path
/// waits and gets its answer, and the route next door is a 504. This is the measured staging
/// failure in miniature -- a slow import through this proxy died at the global timeout with a
/// gateway 504 that carried no import in it.
///
/// Mutation: make `deadline_for` return `cfg.upstream_timeout` for every path -> the import half
/// fails with 504 instead of 201.
#[tokio::test]
async fn the_import_path_waits_past_the_timeout_that_still_bites_every_other_path() {
    let h = harness_with(|mut c| {
        c.upstream_timeout = std::time::Duration::from_millis(150);
        c
    })
    .await;
    let slow = std::time::Duration::from_millis(400);
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories/import"))
        .respond_with(
            ResponseTemplate::new(201)
                .set_body_string("{}")
                .set_delay(slow),
        )
        .mount(&h.upstream)
        .await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_delay(slow))
        .mount(&h.upstream)
        .await;

    let (status, _, body) = send(&h.app, import_post(b"PK\x03\x04".to_vec())).await;
    assert_eq!(
        status,
        StatusCode::CREATED,
        "the import must be allowed to outlast the global timeout: {}",
        String::from_utf8_lossy(&body)
    );

    let (status, _, body) = send(&h.app, get("/api/v1/me")).await;
    assert_eq!(status, StatusCode::GATEWAY_TIMEOUT, "{:?}", body);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"timeout""#));
}

/// `POST /api/v1/inventories/import` with a zip body and the one `Origin` the CSRF layer accepts.
fn import_post(body: Vec<u8>) -> Request<Body> {
    Request::builder()
        .method("POST")
        .uri("/api/v1/inventories/import")
        .header(header::ORIGIN, ORIGIN)
        .header("content-type", "application/zip")
        .body(Body::from(body))
        .expect("request")
}

// --- a body that fails upstream fails here too --------------------------------------------------

/// An API export that fails half way ends its chunked body with an error -- the connection is cut
/// before the terminating chunk -- and that is the only thing that tells a browser the download is
/// not complete. The proxy must pass the failure through: a proxy that turned it into a clean end
/// would save a truncated zip as a finished file. The upstream here is a raw socket, because
/// wiremock only answers whole bodies.
///
/// Mutation: in `forward`, collect the upstream body with errors mapped to an empty end (e.g.
/// `rbody.map_err(...)` replaced by a stream that stops at the first error) -> this body ends Ok.
#[tokio::test]
async fn an_upstream_body_that_breaks_off_breaks_off_downstream_too() {
    use std::io::{Read, Write};
    use tower::ServiceExt;

    // A plain thread and std sockets: nothing about this upstream is async, and it needs no
    // tokio feature the crate does not already build with.
    let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
    let addr = listener.local_addr().expect("addr");
    std::thread::spawn(move || {
        let (mut socket, _) = listener.accept().expect("accept");
        let mut request = [0u8; 4096];
        let _ = socket.read(&mut request);
        socket
            .write_all(
                b"HTTP/1.1 200 OK\r\ncontent-type: application/zip\r\n\
                  transfer-encoding: chunked\r\n\r\n4\r\nPK\x03\x04\r\n",
            )
            .expect("write the head and one chunk");
        // No terminating `0\r\n\r\n`: the API's writer failed, and hyper cut the connection.
        drop(socket);
    });
    let h = harness_with(|mut c| {
        c.api_url = format!("http://{addr}");
        c
    })
    .await;

    let res = h
        .app
        .clone()
        .oneshot(get(
            "/api/v1/inventories/0190f6a4-0000-7000-8000-000000000001/export",
        ))
        .await
        .expect("router is infallible");
    assert_eq!(res.status(), StatusCode::OK);
    let collected = res.into_body().collect().await;
    assert!(
        collected.is_err(),
        "an upstream body that broke off reached the browser as a complete download"
    );
}

/// The API trusts this container's `x-forwarded-for` (security review 2026-12-25), so what the
/// browser wrote must not be the last word in it: the proxy appends the address it was connected
/// from. **MUST-RUN.** Mutation: drop the `append_forwarded_for` call in `forward` -> upstream sees
/// the browser's `198.51.100.1` alone.
#[tokio::test]
async fn the_peer_is_appended_to_x_forwarded_for() {
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let peer: std::net::SocketAddr = "203.0.113.7:40000".parse().expect("addr");
    let mut req = Request::builder()
        .uri("/api/v1/me")
        .header("x-forwarded-for", "198.51.100.1")
        .body(Body::empty())
        .expect("request");
    req.extensions_mut()
        .insert(axum::extract::ConnectInfo(peer));
    let (status, _, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::OK);

    let mut req = Request::builder()
        .uri("/api/v1/me")
        .body(Body::empty())
        .expect("request");
    req.extensions_mut()
        .insert(axum::extract::ConnectInfo(peer));
    send(&h.app, req).await;

    let seen = h.upstream.received_requests().await.expect("requests");
    assert_eq!(
        seen[0].headers["x-forwarded-for"],
        "198.51.100.1, 203.0.113.7"
    );
    assert_eq!(seen[1].headers["x-forwarded-for"], "203.0.113.7");
}
