//! The contract between the CSP and the bundle that CSP is served with.
//!
//! Nothing in this repository loaded the built app under its own policy. 355 vitest tests passed
//! (jsdom evaluates no CSS and enforces no CSP) and the Rust suite asserted the CSP *string*, so
//! a policy that forbade what the bundle does at runtime was green everywhere and unstyled in a
//! browser. Asserting the string harder would not have caught it: the string was never wrong on
//! its own terms, it was wrong ABOUT THE BUNDLE.
//!
//! So these tests assert the two sides against each other, and they fail in BOTH directions:
//! a bundle that starts injecting styles under a policy that forbids it fails here, and a bundle
//! that stops injecting them while the policy still permits it fails here too — which is what
//! makes `'unsafe-inline'` something a person has to re-justify when the UI's styling strategy
//! changes, rather than something that is merely inherited for ever.
//!
//! What this cannot do is run a browser. The faithful check is `npm run csp:smoke` in `ui/web`
//! (see `scripts/csp-smoke.mjs`), which serves the real `dist` under the real header in headless
//! Chromium and asserts the app mounts AND is styled; it is manual for the same reason
//! `scripts/shots.mjs` is — Playwright is not a dependency of `ui/web` and a browser download in
//! `npm ci` is a poor trade. These tests are what runs on every PR.

mod common;

use axum::http::{StatusCode, header};
use common::{get, harness, send};
use taldro_ui::assets::Assets;
use taldro_ui::headers::CSP;

/// `rust-embed` reads `ui/web/dist` at COMPILE time. A suite run before the SPA was built would
/// be asserting about an empty bundle, and every "the bundle does not inject styles" arm below
/// would pass for the wrong reason.
fn require_bundle() {
    assert!(
        Assets::get("index.html").is_some(),
        "no bundle is embedded: run `npm ci && npm run build` in ui/web, then re-run cargo"
    );
}

/// The sources listed for one directive, or `None` when the directive is absent.
fn directive<'a>(csp: &'a str, name: &str) -> Option<Vec<&'a str>> {
    csp.split(';').map(str::trim).find_map(|d| {
        let mut parts = d.split_whitespace();
        (parts.next()? == name).then(|| parts.collect())
    })
}

/// Every `assets/*.js` in the embedded bundle, concatenated. The entry chunk is the only one
/// today, but a future `build.rollupOptions` split must not silently narrow what is searched.
fn bundle_js() -> String {
    Assets::iter()
        .filter(|p| p.starts_with("assets/") && p.ends_with(".js"))
        .filter_map(|p| Assets::get(&p))
        .map(|f| String::from_utf8_lossy(&f.data).into_owned())
        .collect()
}

/// Does the SPA apply styling at runtime rather than only through its stylesheet?
///
/// `data-mantine-styles` is the attribute Mantine puts on the `<style>` element it renders for
/// the theme's CSS custom properties — measured in a browser on the built bundle, where both
/// such elements had `.sheet === null` under `style-src 'self'`. If Mantine is ever replaced,
/// this marker disappears and `the_policy_matches_what_the_bundle_does` fails, which is the
/// point: the replacement's own behaviour then has to be measured and this function updated.
fn bundle_injects_styles_at_runtime() -> bool {
    bundle_js().contains("data-mantine-styles")
}

fn allows_inline_styles(csp: &str) -> bool {
    directive(csp, "style-src").is_some_and(|s| s.contains(&"'unsafe-inline'"))
}

#[test]
fn the_policy_matches_what_the_bundle_does() {
    require_bundle();
    assert_eq!(
        allows_inline_styles(CSP),
        bundle_injects_styles_at_runtime(),
        "`style-src` and the bundle disagree.\n\
         The bundle injects styles at runtime: {}\n\
         The policy allows inline styles:      {}\n\
         If the bundle injects and the policy forbids, the app renders unstyled in a browser \
         while every test here passes — that is the bug this test exists for. If the bundle no \
         longer injects, drop `'unsafe-inline'` from `headers::CSP` and delete this arm's \
         justification in the module docs there.",
        bundle_injects_styles_at_runtime(),
        allows_inline_styles(CSP),
    );
}

/// A nonce is the tighter answer for `<style>` ELEMENTS and does not exist for style ATTRIBUTES,
/// which is why it was not taken. If someone adds one later they must also keep
/// `'unsafe-inline'` — a nonce in the list makes a browser IGNORE `'unsafe-inline'` for
/// elements, and Mantine's attributes would go dark again.
#[test]
fn a_style_nonce_is_never_added_without_keeping_unsafe_inline() {
    let sources = directive(CSP, "style-src").expect("style-src is declared");
    let has_nonce = sources.iter().any(|s| s.starts_with("'nonce-"));
    if has_nonce {
        assert!(
            sources.contains(&"'unsafe-inline'"),
            "a nonce makes browsers ignore 'unsafe-inline' for <style> elements, and nothing \
             allows an inline style ATTRIBUTE except 'unsafe-inline' — the layout would break"
        );
    }
}

/// The directives that must never be relaxed, whatever happens to styling. `script-src` leads:
/// the styling fix must not become a licence to execute, and the app emits no inline script at
/// all (`tests/assets.rs` asserts the shell carries none).
#[test]
fn the_execution_boundary_is_never_relaxed() {
    for forbidden in ["'unsafe-inline'", "'unsafe-eval'", "data:", "blob:", "*"] {
        let sources = directive(CSP, "script-src").expect("script-src is declared");
        assert!(
            !sources.contains(&forbidden),
            "script-src must not carry {forbidden}: styling needed relaxing, execution does not"
        );
    }
    assert_eq!(directive(CSP, "object-src"), Some(vec!["'none'"]));
    assert_eq!(directive(CSP, "base-uri"), Some(vec!["'none'"]));
    assert_eq!(directive(CSP, "frame-ancestors"), Some(vec!["'none'"]));
    assert_eq!(directive(CSP, "default-src"), Some(vec!["'self'"]));
}

/// `img-src` omits `blob:` deliberately — see the module docs on `headers.rs`. It is asserted
/// here as well as there because the fix for the styling bug touched the same string, and the
/// one-line edit that relaxes styling is the one that would carry this away with it.
#[test]
fn img_src_still_refuses_blob() {
    let sources = directive(CSP, "img-src").expect("img-src is declared");
    assert!(
        !sources.contains(&"blob:"),
        "img-src must not carry blob:: the design creates no object URL and the CSP enforces it"
    );
    assert!(
        sources.contains(&"data:"),
        "the upload preview is a data URL"
    );
}

/// The end the browser actually sees: the real router, the real bundle, the real middleware.
/// The header on the shell response is what the bundle below it has to live under.
#[tokio::test]
async fn the_shell_is_served_under_the_policy_these_tests_assert() {
    require_bundle();
    let h = harness().await;
    let (status, headers, body) = send(&h.app, get("/")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers[header::CONTENT_TYPE], "text/html");
    assert_eq!(headers["content-security-policy"], CSP);

    // The shell names the bundle these tests read, so the two cannot drift apart: a CSP asserted
    // against an `index.html` that points somewhere else would prove nothing.
    let text = String::from_utf8_lossy(&body);
    let src = text
        .split_once("<script type=\"module\" crossorigin src=\"/")
        .and_then(|(_, rest)| rest.split_once('"'))
        .map(|(src, _)| src.to_string())
        .expect("the shell names a module script");
    assert!(
        Assets::get(&src).is_some(),
        "the shell names {src}, which is not in the embedded bundle"
    );
}
