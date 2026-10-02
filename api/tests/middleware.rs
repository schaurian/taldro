use crate::common;

use axum::body::Body;
use common::*;
use flate2::read::GzDecoder;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::json;
use sqlx::PgPool;
use std::io::Read;
use std::time::Duration;
use taldro::config::Config;
use tower::ServiceExt;

#[sqlx::test]
async fn oversized_body_is_413_in_the_error_shape(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;

    // Two body limits are wired. Every route but item create and update gets the small default,
    // `SMALL_BODY_LIMIT` (16 KiB): a body just over it on an imageless route is 413. This is what
    // keeps a flood of large bodies -- on the anonymous auth routes especially -- from buffering
    // past the pod's memory limit.
    let small = taldro::config::SMALL_BODY_LIMIT;
    let over_small = "x".repeat(small);
    let res = app
        .post("/inventories", &s.token, json!({ "name": over_small }))
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");

    // The anonymous auth routes carry the same small limit, so no credentials are needed to be
    // refused rather than to buffer.
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": over_small, "password": "x", "token_name": "p" }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");

    // Item create and update raise the limit to `body_limit()` for themselves: a body far over
    // the small cap but under `body_limit()` reaches the handler (here it is a name too long, a
    // 422 -- the point is that the body limit did not reject it). This is the inner per-route
    // override winning over the small outer default.
    let inv = s.inventory_id;
    let mid = "x".repeat(64 * 1024);
    assert!(mid.len() > small && mid.len() + 64 < Config::for_tests().body_limit());
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": mid }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "the large limit lets the body through to validation: {}",
        res.text()
    );

    // And that route still enforces `body_limit()` at its own ceiling.
    let over_large = "x".repeat(Config::for_tests().body_limit());
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": over_large }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "body: {}",
        res.text()
    );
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
    // The code, not just the status: a wrong content type that started answering
    // `unsupported_media_type` with a 400, or any other code from the section 11 table, would
    // otherwise slip through green.
    let body = res.into_body().collect().await.unwrap().to_bytes();
    let v: serde_json::Value = serde_json::from_slice(&body).unwrap();
    assert_eq!(v["error"]["code"], "bad_request");
}

#[sqlx::test]
async fn json_is_gzipped_on_request_but_images_are_not(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for i in 0..30 {
        create_item(
            &app,
            &s,
            inv,
            json!({ "name": format!("Item number {i} with a long enough name to compress") }),
        )
        .await;
    }
    let req = Request::get(format!("/api/v1/inventories/{inv}/items"))
        .header("authorization", format!("Bearer {}", s.token))
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(
        res.headers()
            .get("content-encoding")
            .map(|v| v.to_str().unwrap()),
        Some("gzip")
    );

    let id = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    let req = Request::get(format!("/api/v1/inventories/{inv}/items/{id}/image"))
        .header("authorization", format!("Bearer {}", s.token))
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert!(
        res.headers().get("content-encoding").is_none(),
        "images must not be compressed"
    );
    // Why the size matters. The default predicate has two independent reasons to leave a response
    // uncompressed -- `NotForContentType::IMAGES` and `SizeAbove(32)` -- and only the first is
    // what the assertion above means. A fixture of 32 bytes or fewer would be skipped for the
    // second reason instead, and deleting the content-type exemption would leave this test green.
    // `png_base64()` clears the threshold by construction (a PNG's signature, IHDR and IEND come
    // to 45 bytes before a single pixel), so the exemption really is the only explanation -- but
    // that is a property of the fixture, and a fixture can be swapped. So say it out loud: if
    // this ever fails, the assertion above has stopped testing what it names.
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    assert!(
        bytes.len() > 32,
        "the image has to clear tower-http's SizeAbove(32) for the content-type exemption to be \
         what keeps it uncompressed; this one is {} bytes",
        bytes.len()
    );
}

/// Spec section 12: "Responses are gzip-compressed when the client accepts it, except image
/// bytes." An error document is a response like any other, and it is the one a compression layer
/// below `error_finalizer` misses: what reaches such a layer is an empty body plus an
/// `ErrorPayload` extension, which the size predicate skips, and the JSON the finalizer then
/// builds is above it. So the layer sits above the finalizer, and this is the assertion that says
/// so -- with the body decompressed, because "it carries content-encoding: gzip" is worth little
/// unless what is inside is the error document the client has to parse.
#[sqlx::test]
async fn error_documents_are_gzipped_when_the_client_accepts_it(pool: PgPool) {
    let app = App::new(pool);
    let req = Request::post("/api/v1/not-a-route")
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(
        res.headers()
            .get("content-encoding")
            .map(|v| v.to_str().unwrap()),
        Some("gzip"),
        "an error document is not the image exception the spec names"
    );
    let body = res.into_body().collect().await.unwrap().to_bytes();
    let mut plain = Vec::new();
    GzDecoder::new(&body[..])
        .read_to_end(&mut plain)
        .expect("the body must be readable gzip");
    let v: serde_json::Value = serde_json::from_slice(&plain).unwrap();
    assert_eq!(v["error"]["code"], "not_found");

    // The one cross-layer interaction the move could break: `close_on_unread_body` sets
    // `Connection: close` innermost, `error_finalizer` carries it across the body it rebuilds,
    // and the compressor above must leave it alone while it replaces that body. A 401 on a
    // request whose body the auth extractor never read is exactly that response.
    let req = Request::post("/api/v1/inventories")
        .header("content-type", "application/json")
        .header("accept-encoding", "gzip")
        .body(Body::from(r#"{"name":"Loft"}"#))
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::UNAUTHORIZED);
    assert_eq!(
        res.headers()
            .get("content-encoding")
            .map(|v| v.to_str().unwrap()),
        Some("gzip")
    );
    assert_eq!(
        res.headers().get("connection").map(|v| v.to_str().unwrap()),
        Some("close"),
        "the close announcement must survive both the rebuild and the compressor"
    );
    let body = res.into_body().collect().await.unwrap().to_bytes();
    let mut plain = Vec::new();
    GzDecoder::new(&body[..]).read_to_end(&mut plain).unwrap();
    let v: serde_json::Value = serde_json::from_slice(&plain).unwrap();
    assert_eq!(v["error"]["code"], "unauthorized");
}

#[sqlx::test]
async fn timeout_is_408_in_the_error_shape(pool: PgPool) {
    // The timeout layer is exercised through the test-only `/__slow` route, which sleeps past
    // whatever timeout it is given. `for_tests()` leaves that at an hour, so the layer never
    // fires by accident in any other test; this app shortens it, so the assertion costs 100 ms.
    let app = App::with_config(
        pool,
        Config {
            request_timeout: Duration::from_millis(100),
            ..Config::for_tests()
        },
    );
    let res = app.req("GET", "/__slow", None, None).await;
    assert_eq!(res.status, StatusCode::REQUEST_TIMEOUT);
    assert_eq!(res.code(), "timeout");
    // RFC 9110 section 15.5.9: a 408 should announce the close. It has to here, for the reason
    // `tests/connection.rs` documents -- the handler is dropped mid-request, so whatever was left
    // of the body is still in the socket and hyper will drop the connection. `close_on_unread_body`
    // cannot say so: it runs below this layer and is dropped with the handler.
    assert_eq!(
        res.headers.get("connection").map(|v| v.to_str().unwrap()),
        Some("close")
    );
}
