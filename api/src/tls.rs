//! The TLS configuration of every outbound HTTP client (the AI providers, the health probe).
//!
//! reqwest 0.12 built this itself from its `rustls-tls-webpki-roots` feature. 0.13 removed that
//! feature: its `rustls` feature now means aws-lc-rs, a C build, and the platform verifier, which
//! reads the system CA store -- and the distroless runtime image has none. So reqwest is built with
//! `rustls-no-provider` and every client is handed this config instead, which is what 0.12 made:
//! ring as the crypto provider, Mozilla's roots from `webpki-roots`, TLS 1.2 and 1.3, and ALPN
//! offering h2 before http/1.1. A client built WITHOUT it panics in reqwest ("No rustls crypto
//! provider is configured"), which is why [`client_builder`] is the only way in.

use std::sync::Arc;

/// ring, the webpki roots, TLS 1.2 + 1.3, ALPN `h2` then `http/1.1`.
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
    config.alpn_protocols = vec![b"h2".to_vec(), b"http/1.1".to_vec()];
    config
}

/// `reqwest::Client::builder()` with [`client_config`] already in place.
pub fn client_builder() -> reqwest::ClientBuilder {
    reqwest::Client::builder().tls_backend_preconfigured(client_config())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: hand reqwest anything but a `rustls::ClientConfig` of the version it links (an
    /// `Arc` of it, say) -> it falls back to "unknown TLS backend" and `build()` fails here.
    #[test]
    fn a_client_builds_with_it() {
        client_builder()
            .build()
            .expect("reqwest accepts the preconfigured rustls config");
    }

    /// Mutation: drop the ALPN line, or swap the provider for another -> this fails. No ALPN
    /// would never negotiate h2 with a provider; another provider is another audit surface.
    #[test]
    fn it_offers_h2_first_over_ring() {
        let config = client_config();
        assert_eq!(
            config.alpn_protocols,
            vec![b"h2".to_vec(), b"http/1.1".to_vec()]
        );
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

    /// A real handshake against a public host, so the webpki roots are proven to verify a real
    /// chain. Not in the suite (CI has no promise of outbound network); run it by hand:
    /// `cargo nextest run --run-ignored only tls::tests::a_public_https_host_verifies`.
    #[tokio::test]
    #[ignore = "needs outbound network"]
    async fn a_public_https_host_verifies() {
        let response = client_builder()
            .build()
            .unwrap()
            .get("https://www.rust-lang.org/")
            .send()
            .await
            .expect("TLS to a public host verifies against the webpki roots");
        assert!(response.status().is_success(), "{}", response.status());
    }
}
