//! The healthcheck the container's own `HEALTHCHECK` runs. Both images are distroless: no shell,
//! no curl, nothing to probe with — so the binary probes itself, and these tests are the only
//! place that behaviour is pinned. A healthcheck that answered "healthy" for a server that is not
//! is worse than none: `docker compose up -d --wait` would return on a dead stack, and the
//! README's five minutes would end at a blank page.

use std::net::SocketAddr;
use std::time::Duration;

use axum::Router;
use axum::http::StatusCode;
use axum::routing::get;
use taldro::health_probe::{probe, probe_url};

/// Serves `answer` at `/readyz` on an ephemeral port and returns its base URL.
async fn server(answer: StatusCode) -> String {
    let app = Router::new().route("/readyz", get(move || async move { answer }));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("bind");
    let addr = listener.local_addr().expect("addr");
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}/readyz")
}

/// `TALDRO_BIND` is `0.0.0.0:8080` by default, and `0.0.0.0` is an address to LISTEN on. On Linux
/// a connect to it happens to reach loopback; `[::]` does not, and neither is a promise. The
/// unspecified address is replaced here rather than relied on.
///
/// Mutation: return `format!("http://{bind}/readyz")` unchanged -> the first assertion reads
/// `http://0.0.0.0:8080/readyz` and fails.
#[test]
fn the_probe_url_dials_loopback_when_the_server_listens_on_everything() {
    let v4: SocketAddr = "0.0.0.0:8080".parse().expect("valid");
    assert_eq!(probe_url(v4), "http://127.0.0.1:8080/readyz");
    let v6: SocketAddr = "[::]:8080".parse().expect("valid");
    assert_eq!(probe_url(v6), "http://[::1]:8080/readyz");
    // A concrete address is dialled as configured: an operator who bound one interface meant it.
    let one: SocketAddr = "127.0.0.1:9999".parse().expect("valid");
    assert_eq!(probe_url(one), "http://127.0.0.1:9999/readyz");
}

/// MUST-RUN mutation: `if status.is_success()` -> `if true` (or drop the check entirely) -> the
/// `is_err()` assertion below fails with "a 503 is not healthy".
#[tokio::test]
async fn only_a_success_is_healthy() {
    let ok = server(StatusCode::OK).await;
    assert!(
        probe(&ok, Duration::from_secs(3)).await.is_ok(),
        "a 200 is healthy"
    );

    let unavailable = server(StatusCode::SERVICE_UNAVAILABLE).await;
    let err = probe(&unavailable, Duration::from_secs(3))
        .await
        .unwrap_err();
    assert!(
        format!("{err}").contains("503"),
        "a 503 is not healthy, and the message says what answered: {err}"
    );
}

/// Nothing listening at all — the first seconds of every `docker compose up`, and every second
/// after a crash. A probe that hung there would let the container sit `starting` until the
/// retries ran out instead of failing fast.
#[tokio::test]
async fn a_closed_port_is_not_healthy() {
    // Bind and drop: the port was ours a moment ago, so nothing else is on it.
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("bind");
    let addr = listener.local_addr().expect("addr");
    drop(listener);
    let err = probe(&format!("http://{addr}/readyz"), Duration::from_secs(3))
        .await
        .unwrap_err();
    assert!(!format!("{err}").is_empty());
}
