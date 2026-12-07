//! Android's Digital Asset Links statement list. Without it an `autoVerify` filter on
//! `https://staging.taldro.com/t/<tag>` never verifies, and the link opens the browser instead of
//! the app with nothing anywhere saying why -- so its shape, its type and who gets it are pinned here.
mod common;

use axum::http::{StatusCode, header};
use common::{get, harness, harness_with, send};
use taldro_ui::assets::{
    DEBUG_CERT_SHA256, DEBUG_PACKAGE, LEGACY_PROD_ORIGIN, LEGACY_STAGING_ORIGIN, PROD_ORIGIN,
    RELEASE_CERT_SHA256, RELEASE_PACKAGE, STAGING_ORIGIN,
};

const PATH: &str = "/.well-known/assetlinks.json";

async fn statements(origin: &str) -> (StatusCode, Option<String>, serde_json::Value) {
    let h = harness_with(|c| taldro_ui::config::Config {
        public_origin: origin.to_string(),
        ..c
    })
    .await;
    let (status, headers, body) = send(&h.app, get(PATH)).await;
    let content_type = headers
        .get(header::CONTENT_TYPE)
        .map(|v| v.to_str().expect("ascii").to_string());
    let json = serde_json::from_slice(&body).unwrap_or(serde_json::Value::Null);
    (status, content_type, json)
}

/// The package a statement names, and its fingerprints.
fn target(statement: &serde_json::Value) -> (&str, Vec<&str>) {
    let target = &statement["target"];
    assert_eq!(target["namespace"], "android_app");
    let fingerprints = target["sha256_cert_fingerprints"]
        .as_array()
        .expect("fingerprint array")
        .iter()
        .map(|f| f.as_str().expect("string"))
        .collect();
    (
        target["package_name"].as_str().expect("package"),
        fingerprints,
    )
}

#[tokio::test]
async fn staging_claims_the_debug_build_as_json() {
    let (status, content_type, json) = statements(STAGING_ORIGIN).await;
    assert_eq!(status, StatusCode::OK);
    // The verifier wants JSON; the SPA fallback would have answered this path with text/html.
    assert_eq!(content_type.as_deref(), Some("application/json"));
    let list = json.as_array().expect("a statement LIST, not an object");
    let debug = list
        .iter()
        .find(|s| s["target"]["package_name"] == DEBUG_PACKAGE)
        .expect("staging names the debug build");
    assert_eq!(
        debug["relation"],
        serde_json::json!(["delegate_permission/common.handle_all_urls"])
    );
    assert_eq!(
        target(debug),
        (DEBUG_PACKAGE, vec![DEBUG_CERT_SHA256]),
        "the w0 debug keystore's certificate"
    );
}

/// The pre-2026-12-07 hosts still serve this file (the cluster exempts it from their 301), and an
/// instance still configured with the old origin must claim exactly what the new one does.
#[tokio::test]
async fn the_legacy_origins_claim_what_the_new_ones_do() {
    // A 404's body carries a per-request id, so a refusal is compared by its error code only.
    async fn claim(origin: &str) -> (StatusCode, Option<String>, serde_json::Value) {
        let (status, content_type, json) = statements(origin).await;
        let json = if status == StatusCode::OK {
            json
        } else {
            json["error"]["code"].clone()
        };
        (status, content_type, json)
    }
    assert_eq!(
        claim(LEGACY_STAGING_ORIGIN).await,
        claim(STAGING_ORIGIN).await
    );
    assert_eq!(claim(LEGACY_PROD_ORIGIN).await, claim(PROD_ORIGIN).await);
}

/// The origin the cluster deploys staging with since 2026-12-07 (schaurian/k8s, taldro-staging
/// `publicOrigin`), spelled out rather than through the constant: with the constant still at the old
/// host, staging answered this file with a 404 and no App Link verified.
#[tokio::test]
async fn the_deployed_staging_origin_claims_the_debug_build() {
    let (status, _, json) = statements("https://staging.taldro.com").await;
    assert_eq!(status, StatusCode::OK);
    assert!(
        json.as_array()
            .expect("a statement list")
            .iter()
            .any(|s| s["target"]["package_name"] == DEBUG_PACKAGE),
        "staging.taldro.com names the debug build"
    );
}

#[test]
fn the_fingerprints_are_well_formed_sha256() {
    // 32 upper-case hex pairs joined by colons: the only form the verifier compares against.
    let pairs: Vec<&str> = DEBUG_CERT_SHA256.split(':').collect();
    assert_eq!(pairs.len(), 32);
    assert!(pairs.iter().all(|p| {
        p.len() == 2
            && p.chars()
                .all(|c| c.is_ascii_hexdigit() && !c.is_ascii_lowercase())
    }));
    for fingerprint in RELEASE_CERT_SHA256 {
        let pairs: Vec<&str> = fingerprint.split(':').collect();
        assert_eq!(pairs.len(), 32, "{fingerprint}");
        assert!(
            pairs.iter().all(|p| p.len() == 2
                && p.chars()
                    .all(|c| c.is_ascii_hexdigit() && !c.is_ascii_lowercase())),
            "{fingerprint}"
        );
    }
}

/// Prod never claims the debug build: a debug key lives on build machines, and naming it on prod
/// would let any APK that key signs open every production link.
#[tokio::test]
async fn prod_never_names_the_debug_build() {
    let (status, _, json) = statements(PROD_ORIGIN).await;
    assert_eq!(status, StatusCode::OK);
    let list = json.as_array().expect("list");
    assert!(list.iter().all(|s| target(s).0 == RELEASE_PACKAGE));
}

/// The certificate of the release key generated 2026-12-07, spelled out rather than through the
/// constant: `apksigner verify --print-certs` on a CI-signed APK printed exactly this. With the
/// constant empty, prod answered 404 and no release build verified a single link.
const RELEASE_KEY_2026_12_07: &str = "C2:C0:66:EA:71:8E:25:85:86:2D:E5:14:22:91:0E:17:C5:C9:59:45:64:9D:A5:FC:F0:3E:E9:A4:62:5D:F1:A9";

#[tokio::test]
async fn prod_and_staging_claim_the_release_build_by_its_certificate() {
    for origin in [
        PROD_ORIGIN,
        LEGACY_PROD_ORIGIN,
        STAGING_ORIGIN,
        LEGACY_STAGING_ORIGIN,
    ] {
        let (status, content_type, json) = statements(origin).await;
        assert_eq!(status, StatusCode::OK, "{origin}");
        assert_eq!(
            content_type.as_deref(),
            Some("application/json"),
            "{origin}"
        );
        let release = json
            .as_array()
            .expect("a statement list")
            .iter()
            .find(|s| s["target"]["package_name"] == RELEASE_PACKAGE)
            .unwrap_or_else(|| panic!("{origin} names the release build"));
        assert_eq!(
            release["relation"],
            serde_json::json!(["delegate_permission/common.handle_all_urls"])
        );
        assert_eq!(
            target(release),
            (RELEASE_PACKAGE, vec![RELEASE_KEY_2026_12_07]),
            "{origin}: the 2026-12-07 release key's certificate"
        );
    }
}

/// A self-hosted instance (and the demo) must not teach phones that the official app owns its links.
#[tokio::test]
async fn any_other_origin_serves_nothing() {
    let h = harness().await;
    let (status, _, _) = send(&h.app, get(PATH)).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    let (status, _, _) = statements("https://demo.taldro.com").await;
    assert_eq!(status, StatusCode::NOT_FOUND);
}
