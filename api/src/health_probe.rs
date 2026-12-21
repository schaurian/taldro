//! The `healthcheck` subcommand's two pieces, separated from the command so both can be tested.
//!
//! The runtime image is distroless: no shell, no curl, no wget. A compose `healthcheck:` there
//! can only run the one binary in the image, so the binary grew a way to ask its own listener
//! whether it is ready. Nothing else uses this; the cluster uses the HTTP probes in the chart,
//! which reach the same route from outside.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::Duration;

/// The URL a probe inside this container dials, derived from the same `TALDRO_BIND` the server
/// listened on — one value, so the two can never disagree about the port.
///
/// `0.0.0.0` and `[::]` are addresses to LISTEN on. Connecting to `0.0.0.0` reaches loopback on
/// Linux by accident of the stack, and connecting to `[::]` does not, so an unspecified address
/// becomes the loopback of its own family here.
pub fn probe_url(bind: SocketAddr) -> String {
    let addr = if bind.ip().is_unspecified() {
        match bind {
            SocketAddr::V4(_) => SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), bind.port()),
            SocketAddr::V6(_) => SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), bind.port()),
        }
    } else {
        bind
    };
    format!("http://{addr}/readyz")
}

/// `Ok` exactly when the URL answers 2xx inside `timeout`. Every other answer, and every transport
/// failure, is an error whose message names what happened: it is printed by the command, and
/// `docker inspect` keeps the last few outputs of a failing healthcheck.
pub async fn probe(url: &str, timeout: Duration) -> anyhow::Result<()> {
    let response = crate::tls::client_builder()
        .timeout(timeout)
        .build()?
        .get(url)
        .send()
        .await?;
    let status = response.status();
    if status.is_success() {
        Ok(())
    } else {
        anyhow::bail!("{url} answered {status}")
    }
}
