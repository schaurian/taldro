//! The TLS configuration of both HTTP clients (the taldro API and CUPS).
//!
//! reqwest 0.12 built this itself from its `rustls-tls-webpki-roots` feature. 0.13 removed that
//! feature: its `rustls` feature now means aws-lc-rs, a C build under musl, and the platform
//! verifier, which reads the system CA store -- and a `FROM scratch` image has none. So reqwest is
//! built with `rustls-no-provider` and both clients are handed this config, which is what 0.12
//! made without the `http2` feature: ring, Mozilla's roots from `webpki-roots`, TLS 1.2 and 1.3,
//! ALPN `http/1.1`. A client built without it panics in reqwest ("No rustls crypto provider is
//! configured"), which is why [`client_builder`] is the only way in.

use std::sync::Arc;

/// ring, the webpki roots, TLS 1.2 + 1.3, ALPN `http/1.1`.
pub fn client_config() -> rustls::ClientConfig {
    let roots = rustls::RootCertStore {
        roots: webpki_roots::TLS_SERVER_ROOTS.to_vec(),
    };
    let mut config = rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()
    .expect("ring supports TLS 1.2 and 1.3")
    .with_root_certificates(roots)
    .with_no_client_auth();
    config.alpn_protocols = vec![b"http/1.1".to_vec()];
    config
}

/// `reqwest::Client::builder()` with [`client_config`] already in place.
pub fn client_builder() -> reqwest::ClientBuilder {
    reqwest::Client::builder().tls_backend_preconfigured(client_config())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: hand reqwest anything but the `rustls::ClientConfig` it links -> "unknown TLS
    /// backend" and `build()` fails here; leave it out -> reqwest panics with no crypto provider.
    #[test]
    fn a_client_builds_with_it() {
        client_builder()
            .build()
            .expect("reqwest accepts the preconfigured rustls config");
    }

    /// Mutation: swap the provider -> the suites differ.
    #[test]
    fn it_speaks_http1_over_ring() {
        let config = client_config();
        assert_eq!(config.alpn_protocols, vec![b"http/1.1".to_vec()]);
        let suites = |p: &rustls::crypto::CryptoProvider| {
            p.cipher_suites
                .iter()
                .map(|s| s.suite())
                .collect::<Vec<_>>()
        };
        assert_eq!(
            suites(config.crypto_provider()),
            suites(&rustls::crypto::ring::default_provider())
        );
    }
}
