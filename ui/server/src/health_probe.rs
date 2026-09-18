//! The `healthcheck` subcommand's two pieces. Same reason as the API's: the runtime image is
//! distroless, with no shell and no curl, so the binary asks its own listener.
//!
//! The client is the same `hyper-util` legacy client the proxy is built on, not a new dependency:
//! one HTTP/1 connection, one request, no pool that outlives the process.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::Duration;

use http_body_util::BodyExt as _;
use hyper_util::client::legacy::Client;
use hyper_util::rt::TokioExecutor;

/// `0.0.0.0` and `[::]` are addresses to LISTEN on, not to connect to; an unspecified address
/// becomes the loopback of its own family. `/healthz` and not `/readyz`: this process has no
/// database and no upstream it owns, so serving is the whole of being ready.
pub fn probe_url(bind: SocketAddr) -> String {
    let addr = if bind.ip().is_unspecified() {
        match bind {
            SocketAddr::V4(_) => SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), bind.port()),
            SocketAddr::V6(_) => SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), bind.port()),
        }
    } else {
        bind
    };
    format!("http://{addr}/healthz")
}

/// `Ok` exactly when the URL answers 2xx inside `timeout`. The error is a sentence, because the
/// only reader is a human running `docker inspect` on a container stuck in `unhealthy`.
pub async fn probe(url: &str, timeout: Duration) -> Result<(), String> {
    let uri: hyper::Uri = url
        .parse()
        .map_err(|e| format!("{url} is not a URI: {e}"))?;
    let client: Client<_, axum::body::Body> = Client::builder(TokioExecutor::new()).build_http();
    let response = tokio::time::timeout(timeout, client.get(uri))
        .await
        .map_err(|_| format!("{url} did not answer within {timeout:?}"))?
        .map_err(|e| format!("{url} could not be reached: {e}"))?;
    let status = response.status();
    // The body is drained rather than dropped: dropping a partially read response resets the
    // connection, and a reset in a healthcheck shows up in the server's logs as a client error
    // every few seconds for the life of the container.
    let _ = response.into_body().collect().await;
    if status.is_success() {
        Ok(())
    } else {
        Err(format!("{url} answered {status}"))
    }
}
