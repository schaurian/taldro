//! The UI container's own healthcheck. `/healthz` here is static — the proxy holds no state and
//! talks to no database — so "healthy" means "this process is serving", which is exactly what
//! `depends_on: condition: service_healthy` needs to mean for the browser to find a page.

use std::net::SocketAddr;
use std::time::Duration;

use taldro_ui::health_probe::{probe, probe_url};
use wiremock::matchers::{method, path};
use wiremock::{Mock, MockServer, ResponseTemplate};

/// Mutation: return `format!("http://{bind}/healthz")` unchanged -> the first assertion reads
/// `http://0.0.0.0:8080/healthz` and fails.
#[test]
fn the_probe_url_dials_loopback_when_the_server_listens_on_everything() {
    let v4: SocketAddr = "0.0.0.0:8080".parse().expect("valid");
    assert_eq!(probe_url(v4), "http://127.0.0.1:8080/healthz");
    let v6: SocketAddr = "[::]:8080".parse().expect("valid");
    assert_eq!(probe_url(v6), "http://[::1]:8080/healthz");
    let one: SocketAddr = "127.0.0.1:9999".parse().expect("valid");
    assert_eq!(probe_url(one), "http://127.0.0.1:9999/healthz");
}

/// Mutation: `if status.is_success()` -> `if true` -> the `unwrap_err` below panics with
/// "called `Result::unwrap_err()` on an `Ok` value".
#[tokio::test]
async fn only_a_success_is_healthy() {
    let ok = MockServer::start().await;
    Mock::given(method("GET"))
        .and(path("/healthz"))
        .respond_with(ResponseTemplate::new(200))
        .mount(&ok)
        .await;
    assert!(
        probe(&format!("{}/healthz", ok.uri()), Duration::from_secs(3))
            .await
            .is_ok(),
        "a 200 is healthy"
    );

    let broken = MockServer::start().await;
    Mock::given(method("GET"))
        .and(path("/healthz"))
        .respond_with(ResponseTemplate::new(500))
        .mount(&broken)
        .await;
    let err = probe(&format!("{}/healthz", broken.uri()), Duration::from_secs(3))
        .await
        .unwrap_err();
    assert!(
        err.contains("500"),
        "a 500 is not healthy, and the message says so: {err}"
    );
}

/// The first seconds of every `docker compose up`, and every second after a crash.
#[tokio::test]
async fn a_closed_port_is_not_healthy() {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("bind");
    let addr = listener.local_addr().expect("addr");
    drop(listener);
    assert!(
        probe(&format!("http://{addr}/healthz"), Duration::from_secs(3))
            .await
            .is_err()
    );
}
