//! `/robots.txt` on the UI host. The UI is a signed-in app; the marketing site is what search
//! engines should index, so every crawler is told to stay out.
mod common;

use axum::http::{StatusCode, header};
use common::{get, harness, send};

#[tokio::test]
async fn robots_txt_disallows_every_crawler() {
    let h = harness().await;
    // No cookie and no Origin header: a crawler carries neither.
    let (status, headers, body) = send(&h.app, get("/robots.txt")).await;
    assert_eq!(status, StatusCode::OK);
    // Plain text, not the SPA shell the fallback would answer with.
    assert!(
        headers[header::CONTENT_TYPE]
            .to_str()
            .unwrap()
            .starts_with("text/plain"),
        "content-type was {:?}",
        headers[header::CONTENT_TYPE]
    );
    assert_eq!(
        std::str::from_utf8(&body).unwrap(),
        "User-agent: *\nDisallow: /\n"
    );
}
