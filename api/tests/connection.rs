//! Connection reuse across a response that never read the request body.
//!
//! These are the only tests that speak to a real socket, and they have to. `oneshot` calls the
//! service directly, so it cannot observe what hyper does with the connection afterwards -- and
//! what hyper does with the connection is the whole subject. An extractor that rejects never
//! reads the request body; hyper cannot reuse a connection whose request was not consumed, so it
//! closes, and it sends no `Connection: close` on the response that did it. A pooling client gets
//! its answer, keeps the connection, and dies on the *next* request. Measured here before the
//! fix: 16 KiB unread survived, 64 KiB did not.
//!
//! The API now says `Connection: close` on exactly those responses, so what these tests assert is
//! the header: it is the contract with the client, and it is what stops the pool from reusing a
//! socket the server is about to drop.

use crate::common;

use common::*;
use sqlx::PgPool;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

/// Serves the router on an ephemeral port and returns its address.
///
/// Built through `App`, so the served router runs on the same pool as every other test's -- one
/// of its own, against this test's database, that keeps its connection rather than reopening it
/// under whatever the machine is doing.
async fn serve(pool: PgPool) -> std::net::SocketAddr {
    let app = App::new(pool).router;
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    addr
}

/// One parsed HTTP/1.1 response.
struct Res {
    status: u16,
    headers: Vec<(String, String)>,
    body: String,
}

impl Res {
    fn header(&self, name: &str) -> Option<&str> {
        self.headers
            .iter()
            .find(|(n, _)| n == name)
            .map(|(_, v)| v.as_str())
    }

    /// The error code of the section 8 error document, so a 4xx assertion can name it.
    fn code(&self) -> String {
        let body: serde_json::Value = serde_json::from_str(&self.body)
            .unwrap_or_else(|e| panic!("not json ({e}): {}", self.body));
        match body["error"]["code"].as_str() {
            Some(code) => code.to_owned(),
            None => panic!("not an error document: {}", self.body),
        }
    }

    fn says_closing(&self) -> bool {
        self.header("connection")
            .is_some_and(|v| v.eq_ignore_ascii_case("close"))
    }
}

/// Writes one request and reads exactly one response back: headers up to the blank line, then the
/// number of body bytes `Content-Length` announces. A single `read` is not framing-aware -- it can
/// return a partial head, or a head plus part of the next response -- and these tests reuse
/// sockets, so anything left in the buffer would corrupt the request after it.
async fn round_trip(sock: &mut TcpStream, request: &[u8]) -> std::io::Result<Res> {
    sock.write_all(request).await?;
    sock.flush().await?;
    read_response(sock).await
}

/// The reading half of `round_trip`, for the one test that has to write its request in two pieces
/// because the server answers before the body is finished.
async fn read_response(sock: &mut TcpStream) -> std::io::Result<Res> {
    let mut buf: Vec<u8> = Vec::new();
    let head_end = loop {
        if let Some(at) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break at + 4;
        }
        let mut chunk = [0u8; 4096];
        let n = sock.read(&mut chunk).await?;
        if n == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                format!(
                    "remote end closed the connection without a complete response (got {} bytes)",
                    buf.len()
                ),
            ));
        }
        buf.extend_from_slice(&chunk[..n]);
    };

    let head = String::from_utf8_lossy(&buf[..head_end]).into_owned();
    let mut lines = head.split("\r\n");
    let status_line = lines.next().unwrap_or_default();
    let status: u16 = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|s| s.parse().ok())
        .unwrap_or_else(|| panic!("no status in {status_line:?}"));
    let headers: Vec<(String, String)> = lines
        .filter(|l| !l.is_empty())
        .filter_map(|l| l.split_once(':'))
        .map(|(n, v)| (n.trim().to_ascii_lowercase(), v.trim().to_owned()))
        .collect();

    let len: usize = headers
        .iter()
        .find(|(n, _)| n == "content-length")
        .map(|(_, v)| v.parse().expect("numeric content-length"))
        .unwrap_or_else(|| {
            panic!("every response this API sends is content-length framed, got: {head}")
        });

    let mut body = buf.split_off(head_end);
    while body.len() < len {
        let mut chunk = vec![0u8; len - body.len()];
        let n = sock.read(&mut chunk).await?;
        if n == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                "remote end closed the connection mid-body",
            ));
        }
        body.extend_from_slice(&chunk[..n]);
    }
    assert_eq!(body.len(), len, "read past the end of the body");

    Ok(Res {
        status,
        headers,
        body: String::from_utf8_lossy(&body).into_owned(),
    })
}

fn with_body(method: &str, path: &str, host: &str, token: Option<&str>, body: &str) -> Vec<u8> {
    let auth = match token {
        Some(t) => format!("Authorization: Bearer {t}\r\n"),
        None => String::new(),
    };
    format!(
        "{method} {path} HTTP/1.1\r\nHost: {host}\r\n{auth}Content-Type: application/json\r\n\
         Content-Length: {len}\r\n\r\n{body}",
        len = body.len(),
    )
    .into_bytes()
}

fn get(path: &str, host: &str) -> Vec<u8> {
    format!("GET {path} HTTP/1.1\r\nHost: {host}\r\n\r\n").into_bytes()
}

/// 100 KiB of filler: comfortably past the 64 KiB at which an unread body used to poison the
/// connection silently.
fn filler() -> String {
    format!(r#"{{"name":"{}"}}"#, "x".repeat(100 * 1024))
}

#[sqlx::test]
async fn an_early_401_announces_the_close(pool: PgPool) {
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();
    let res = round_trip(
        &mut sock,
        &with_body(
            "PATCH",
            "/api/v1/inventories/e3e70682-c209-1cac-a29f-6fbed82c07cd",
            &host,
            Some("nope"),
            &filler(),
        ),
    )
    .await
    .expect("the 401 itself must arrive");

    assert_eq!(res.status, 401, "body: {}", res.body);
    assert_eq!(res.code(), "unauthorized");
    assert!(
        res.says_closing(),
        "a 401 that never read the body must announce the close, headers: {:?}",
        res.headers
    );
}

#[sqlx::test]
async fn a_404_from_the_fallback_announces_the_close(pool: PgPool) {
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();
    let res = round_trip(
        &mut sock,
        &with_body("POST", "/api/v1/not-a-route", &host, None, &filler()),
    )
    .await
    .expect("the 404 itself must arrive");

    assert_eq!(res.status, 404, "body: {}", res.body);
    assert_eq!(res.code(), "not_found");
    assert!(
        res.says_closing(),
        "the fallback answers without reading the body, so it must announce the close, \
         headers: {:?}",
        res.headers
    );
}

#[sqlx::test]
async fn a_body_that_is_read_leaves_the_connection_alone(pool: PgPool) {
    // The token comes from the in-process router; the pool is the same, so it is valid on the
    // socket below.
    let session = bootstrap(&App::new(pool.clone())).await;
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();

    let first = round_trip(
        &mut sock,
        &with_body(
            "POST",
            "/api/v1/inventories",
            &host,
            Some(&session.token),
            r#"{"name":"Loft"}"#,
        ),
    )
    .await
    .expect("the create must answer");
    assert_eq!(first.status, 201, "body: {}", first.body);
    assert!(
        !first.says_closing(),
        "a request whose body was read has no reason to close: {:?}",
        first.headers
    );

    // The proof that the layer closed nothing: the same socket carries another request.
    let second = round_trip(
        &mut sock,
        &with_body(
            "POST",
            "/api/v1/inventories",
            &host,
            Some(&session.token),
            r#"{"name":"Cellar"}"#,
        ),
    )
    .await
    .expect("the connection must still be usable after a body that was read");
    assert_eq!(second.status, 201, "body: {}", second.body);
    assert!(!second.says_closing(), "headers: {:?}", second.headers);
}

#[sqlx::test]
async fn a_request_without_a_body_is_left_alone(pool: PgPool) {
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();

    let first = round_trip(&mut sock, &get("/healthz", &host))
        .await
        .expect("healthz must answer");
    assert_eq!(first.status, 200, "body: {}", first.body);
    assert!(
        !first.says_closing(),
        "a request that carried no body is never wrapped and never closed: {:?}",
        first.headers
    );

    let second = round_trip(&mut sock, &get("/healthz", &host))
        .await
        .expect("the connection must still be usable");
    assert_eq!(second.status, 200, "body: {}", second.body);
    assert!(!second.says_closing(), "headers: {:?}", second.headers);
}

/// The partial-read path, which nothing else here covers.
///
/// The other four tests exercise a body that is never polled at all (the 401 and the 404) and one
/// that is polled to completion (the successful create, the bodyless GET). Neither reaches the
/// branch in `WatchedBody::poll_frame` that decides whether the body actually ended: a mutation
/// that sets the flag unconditionally passes all of them, and silently restores the original bug
/// on every request whose body is read partway and then abandoned.
///
/// A body over axum's extractor limit is exactly that shape. `AppJson` reads until the limit,
/// gives up, and answers 413 with the rest of the request still in the socket — so the response
/// has to announce the close, and before the fix it did not.
#[sqlx::test]
async fn a_body_over_the_extractor_limit_announces_the_close(pool: PgPool) {
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();

    // Far over the auth routes' small body limit (`SMALL_BODY_LIMIT`, 16 KiB), shaped as one JSON
    // string so the request is otherwise well formed and the 413 can only come from the size.
    let body = format!("{{\"email\":\"{}\"}}", "x".repeat(3 * 1024 * 1024));
    let head = format!(
        "POST /api/v1/auth/register HTTP/1.1\r\nHost: {host}\r\nContent-Type: application/json\r\n\
         Content-Length: {len}\r\n\r\n",
        len = body.len()
    );
    sock.write_all(head.as_bytes()).await.unwrap();
    // The server stops reading and answers before the body is finished, so the tail may never be
    // accepted. A write that errors or stalls here is the shape of the thing under test, not a
    // failure of it; the response is what matters.
    let _ = tokio::time::timeout(
        std::time::Duration::from_secs(10),
        sock.write_all(body.as_bytes()),
    )
    .await;

    let res = read_response(&mut sock)
        .await
        .expect("the 413 must arrive rather than a dropped connection");
    assert_eq!(res.status, 413, "body: {}", res.body);
    assert_eq!(res.code(), "payload_too_large");
    assert!(
        res.says_closing(),
        "a body the extractor abandoned partway leaves the rest in the socket, so the response \
         must announce the close, headers: {:?}",
        res.headers
    );
}

/// An upload the client abandoned is a bad request, not a payload that was too large.
///
/// `JsonRejection::BytesRejection` covers every way buffering can fail, and only one of them is a
/// size: `http_body_util::Limited` giving up at the body limit. The other is the body ending
/// before the `Content-Length` it announced — a dropped connection, a client that stopped
/// sending, a proxy that gave up — and axum's own status for that is 400. Mapping the whole
/// rejection to 413 told such a client its payload was too large, so a client that branches on
/// `payload_too_large` would shrink and retry a payload that was the right size all along.
///
/// Only a socket can produce it: `oneshot` hands the router a complete body, so no in-process
/// test can end one early. The write half is closed after a prefix of the announced length, which
/// is exactly what hyper reports as an incomplete message.
#[sqlx::test]
async fn a_body_that_stops_early_is_a_bad_request(pool: PgPool) {
    let addr = serve(pool).await;
    let host = addr.to_string();
    let mut sock = TcpStream::connect(addr).await.unwrap();

    // Half of what is announced, and both halves far below the 16 KiB body limit, so nothing
    // about this request is too large: the only fault is that it stops early.
    let sent = r#"{"email":"quits@example.com","password":"correct horse","display_name":"Q"}"#;
    let head = format!(
        "POST /api/v1/auth/register HTTP/1.1\r\nHost: {host}\r\nContent-Type: application/json\r\n\
         Content-Length: {len}\r\n\r\n",
        len = sent.len() * 2
    );
    sock.write_all(head.as_bytes()).await.unwrap();
    sock.write_all(sent.as_bytes()).await.unwrap();
    sock.flush().await.unwrap();
    // The write half only: the response still has to come back on the read half.
    sock.shutdown().await.unwrap();

    let res = read_response(&mut sock)
        .await
        .expect("an abandoned upload must still be answered");
    assert_eq!(res.status, 400, "body: {}", res.body);
    assert_eq!(
        res.code(),
        "bad_request",
        "an abandoned upload is not `payload_too_large`: {}",
        res.body
    );
}
