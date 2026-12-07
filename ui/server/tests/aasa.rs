//! The Apple app-site-association document (iOS design, "Host app"). Without it
//! `https://production.taldro.com/t/<tag>` opens Safari instead of the app, and nothing in either the app or
//! the OS says why — so the three things that make it work are asserted here.
mod common;

use axum::http::{StatusCode, header};
use common::{get, harness, harness_with, send};

const PATH: &str = "/.well-known/apple-app-site-association";
const APP_ID: &str = "ABCDE12345.com.taldro.app";

#[tokio::test]
async fn the_document_is_served_when_the_app_id_is_set() {
    let h = harness_with(|c| taldro_ui::config::Config {
        apple_app_id: Some(APP_ID.to_string()),
        ..c
    })
    .await;
    let (status, headers, body) = send(&h.app, get(PATH)).await;
    assert_eq!(status, StatusCode::OK);
    // Apple's fetcher requires JSON. It does NOT require the .json extension, and it ignores the
    // document without a diagnostic if it arrives as anything else -- text/html, say, which is what
    // the SPA fallback would answer for this path.
    assert_eq!(headers[header::CONTENT_TYPE], "application/json");
    let json: serde_json::Value = serde_json::from_slice(&body).expect("valid json");
    assert_eq!(json["applinks"]["details"][0]["appIDs"][0], APP_ID);
    assert_eq!(json["applinks"]["details"][0]["components"][0]["/"], "/t/*");
    // An invite link opens the app on its register/join screen with the code filled in.
    assert_eq!(
        json["applinks"]["details"][0]["components"][1]["/"],
        "/invite/*"
    );
}

#[tokio::test]
async fn the_document_is_absent_when_the_app_id_is_unset() {
    let h = harness().await;
    let (status, _, _) = send(&h.app, get(PATH)).await;
    // Not an empty 200: the OS caches a served document, and one with no appIDs in it would teach
    // every iPhone that this domain has no app -- for as long as that cache lives.
    assert_eq!(status, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn the_document_needs_no_session_and_no_origin() {
    let h = harness_with(|c| taldro_ui::config::Config {
        apple_app_id: Some(APP_ID.to_string()),
        ..c
    })
    .await;
    // `get()` carries no cookie and no Origin header, which is exactly what Apple's fetcher sends.
    let (status, _, _) = send(&h.app, get(PATH)).await;
    assert_eq!(status, StatusCode::OK, "Apple's fetcher carries no cookie");
}

/// A blank value is what a Helm chart whose `appleAppId` defaults to `""` puts in the environment;
/// it must mean "no app", not "an app whose id is the empty string".
#[tokio::test]
async fn a_blank_app_id_is_the_same_as_none() {
    let cfg = taldro_ui::config::Config::from_source(|k| match k {
        "TALDRO_UI_API_URL" => Some("https://api.example".to_string()),
        "TALDRO_UI_PUBLIC_ORIGIN" => Some("https://ui.example".to_string()),
        "TALDRO_UI_COOKIE_KEY" => {
            Some("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA==".to_string())
        }
        "TALDRO_UI_APPLE_APP_ID" => Some("   ".to_string()),
        _ => None,
    })
    .expect("config");
    assert_eq!(cfg.apple_app_id, None);
}
