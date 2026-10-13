mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode, header};
use common::{get, harness, send};
use taldro_ui::session::COOKIE_NAME;
use wiremock::matchers::{method, path, query_param_is_missing};
use wiremock::{Mock, ResponseTemplate};

const LOGIN_OK: &str = r#"{"token":"tal_secret","user":{"id":"u1","email":"a@b.c","display_name":"A","created_at":"2026-01-01T00:00:00Z"}}"#;

fn login(query: &str, origin: &str) -> Request<Body> {
    Request::builder()
        .method("POST")
        .uri(format!("/api/v1/auth/login{query}"))
        .header("origin", origin)
        .header("content-type", "application/json")
        .body(Body::from(
            r#"{"email":"a@b.c","password":"x","token_name":"Firefox"}"#,
        ))
        .expect("request")
}

fn set_cookie(headers: &axum::http::HeaderMap) -> String {
    headers
        .get(header::SET_COOKIE)
        .expect("a Set-Cookie header")
        .to_str()
        .expect("ascii")
        .to_string()
}

#[tokio::test]
async fn login_lifts_the_token_out_and_seals_it() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/login"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(LOGIN_OK, "application/json"))
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(&h.app, login("", "https://ui.example")).await;

    assert_eq!(status, StatusCode::OK);
    let text = String::from_utf8_lossy(&body);
    assert!(
        !text.contains("tal_secret"),
        "the token reached the browser: {text}"
    );
    assert!(
        text.contains(r#""display_name":"A""#),
        "the rest of the body was lost: {text}"
    );

    let cookie = set_cookie(&headers);
    assert!(cookie.starts_with(&format!("{COOKIE_NAME}=")));
    assert!(cookie.contains("HttpOnly"));
    assert!(cookie.contains("Secure"));
    assert!(cookie.contains("SameSite=Strict"));
    assert!(cookie.contains("Max-Age=2592000"), "30 days: {cookie}");
    assert!(
        !cookie.contains("tal_secret"),
        "the cookie is not sealed: {cookie}"
    );
}

#[tokio::test]
async fn remember_zero_produces_a_session_cookie_and_is_stripped_before_forwarding() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/login"))
        // The API has never heard of `remember`; forwarding it would be an unknown query
        // parameter on a route that answers 400 for one.
        .and(query_param_is_missing("remember"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(LOGIN_OK, "application/json"))
        .mount(&h.upstream)
        .await;

    let (status, headers, _) = send(&h.app, login("?remember=0", "https://ui.example")).await;

    assert_eq!(status, StatusCode::OK);
    let cookie = set_cookie(&headers);
    assert!(
        !cookie.contains("Max-Age"),
        "expected a tab-lifetime cookie: {cookie}"
    );
    assert!(
        !cookie.contains("Expires"),
        "expected a tab-lifetime cookie: {cookie}"
    );
}

#[tokio::test]
async fn a_failed_login_passes_through_and_sets_no_cookie() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/login"))
        .respond_with(ResponseTemplate::new(401).set_body_raw(
            r#"{"error":{"code":"invalid_credentials","message":"no","details":null,"request_id":"r"}}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(&h.app, login("", "https://ui.example")).await;

    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert!(!headers.contains_key(header::SET_COOKIE));
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"invalid_credentials""#));
}

#[tokio::test]
async fn register_takes_the_same_path_and_keeps_its_inventory() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/register"))
        .respond_with(ResponseTemplate::new(201).set_body_raw(
            r#"{"token":"tal_reg","user":{"id":"u","email":"a@b.c","display_name":"A","created_at":"2026-01-01T00:00:00Z"},"inventory":{"id":"i","name":"Home","role":"owner","item_count":0,"created_at":"2026-01-01T00:00:00Z","updated_at":"2026-01-01T00:00:00Z"}}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/register")
        .header("origin", "https://ui.example")
        .header("content-type", "application/json")
        .body(Body::from(
            r#"{"email":"a@b.c","password":"12345678","display_name":"A"}"#,
        ))
        .expect("request");
    let (status, headers, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::CREATED);
    let text = String::from_utf8_lossy(&body);
    assert!(!text.contains("tal_reg"));
    assert!(
        text.contains(r#""role":"owner""#),
        "the inventory was lost: {text}"
    );
    assert!(set_cookie(&headers).starts_with(&format!("{COOKIE_NAME}=")));
}

#[tokio::test]
async fn a_sealed_cookie_becomes_an_authorization_header() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/login"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(LOGIN_OK, "application/json"))
        .mount(&h.upstream)
        .await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let (_, headers, _) = send(&h.app, login("", "https://ui.example")).await;
    let jar = set_cookie(&headers);
    let raw = jar.split(';').next().expect("name=value").to_string();

    let req = Request::builder()
        .uri("/api/v1/me")
        .header(header::COOKIE, raw)
        // A page script must not be able to smuggle its own bearer through the proxy.
        .header(header::AUTHORIZATION, "Bearer tal_forged")
        .body(Body::empty())
        .expect("request");
    let (status, _, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::OK);

    let seen = h.upstream.received_requests().await.expect("requests");
    let me = seen.last().expect("the /me request");
    assert_eq!(me.headers[header::AUTHORIZATION], "Bearer tal_secret");
    // The sealed session is spent here and goes no further: the API cannot read it, and
    // relaying it would print the ciphertext in every upstream access log and tracing span.
    assert!(
        me.headers.get(header::COOKIE).is_none(),
        "the session cookie was relayed upstream: {:?}",
        me.headers.get(header::COOKIE)
    );
}

#[tokio::test]
async fn an_anonymous_invite_preview_carries_no_authorization_at_all() {
    // The complement of the test above, and the property the whole three-state invite page rests
    // on: a visitor with no session reaches GET /api/v1/invites/{code} with *no* Authorization
    // header, so the API answers the preview instead of its own 401.
    //
    // Nothing in the SPA suite can observe this -- msw echoes back whatever the request carried,
    // so a proxy that invented a header would still look right there. It is step 8.2 of the web
    // plan's task 3, which otherwise only a human with devtools could check.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/invites/kx7f2p9q"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(
            r#"{"inventory_name":"Garage","role":"editor"}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;

    let (status, _, body) = send(&h.app, get("/api/v1/invites/kx7f2p9q")).await;

    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&body).contains(r#""inventory_name":"Garage""#));

    let seen = &h.upstream.received_requests().await.expect("requests")[0];
    assert!(
        seen.headers.get(header::AUTHORIZATION).is_none(),
        "an anonymous preview carried an Authorization header: {:?}",
        seen.headers.get(header::AUTHORIZATION)
    );
    assert!(
        seen.headers.get(header::COOKIE).is_none(),
        "a cookie reached the API: {:?}",
        seen.headers.get(header::COOKIE)
    );
}

#[tokio::test]
async fn logout_clears_the_cookie_even_when_upstream_fails() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/logout"))
        .respond_with(ResponseTemplate::new(500))
        .mount(&h.upstream)
        .await;

    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/logout")
        .header("origin", "https://ui.example")
        .body(Body::empty())
        .expect("request");
    let (_, headers, _) = send(&h.app, req).await;

    let cookie = set_cookie(&headers);
    assert!(cookie.starts_with(&format!("{COOKIE_NAME}=")));
    // A removal is an empty value plus an expiry in the past.
    assert!(
        cookie.contains("Max-Age=0") || cookie.contains("Expires=Thu, 01 Jan 1970"),
        "logout did not clear the cookie: {cookie}"
    );
}

#[tokio::test]
async fn logout_revokes_the_session_token_upstream() {
    // The cookie is only half the job: the API's token outlives the browser unless the proxy
    // spends the bearer it was holding on the revocation.
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/login"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(LOGIN_OK, "application/json"))
        .mount(&h.upstream)
        .await;
    Mock::given(method("POST"))
        .and(path("/api/v1/auth/logout"))
        .respond_with(ResponseTemplate::new(204))
        .mount(&h.upstream)
        .await;

    let (_, headers, _) = send(&h.app, login("", "https://ui.example")).await;
    let raw = set_cookie(&headers)
        .split(';')
        .next()
        .expect("name=value")
        .to_string();

    let req = Request::builder()
        .method("POST")
        .uri("/api/v1/auth/logout")
        .header("origin", "https://ui.example")
        .header(header::COOKIE, raw)
        .body(Body::empty())
        .expect("request");
    let (status, _, _) = send(&h.app, req).await;
    assert_eq!(status, StatusCode::NO_CONTENT);

    let seen = h.upstream.received_requests().await.expect("requests");
    let out = seen.last().expect("the logout request");
    assert_eq!(out.headers[header::AUTHORIZATION], "Bearer tal_secret");
}

const DEMO_OK: &str = r#"{"token":"tld_x","user":{"id":"u","email":"guest-u@demo.invalid","display_name":"Demo guest","created_at":"2026-10-13T10:00:00Z","demo_expires_at":"2026-10-13T10:30:00Z"},"inventory":{"id":"i","name":"Zuhause","role":"owner","item_count":38,"created_at":"2026-10-13T10:00:00Z","updated_at":"2026-10-13T10:00:00Z"},"expires_at":"2026-10-13T10:30:00Z"}"#;

fn demo_session(query: &str, origin: Option<&str>) -> Request<Body> {
    let mut b = Request::builder()
        .method("POST")
        .uri(format!("/api/v1/demo/session{query}"))
        .header("content-type", "application/json");
    if let Some(o) = origin {
        b = b.header("origin", o);
    }
    b.body(Body::from(r#"{"lang":"de"}"#)).expect("request")
}

#[tokio::test]
async fn demo_session_is_sealed_into_the_cookie() {
    // Spec D13: a demo guest's token is a session like any other and must never reach
    // JavaScript. Without the proxy's route line the wildcard forwards this blind and the body
    // carries `token` -- which is exactly what the first assertion catches.
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/demo/session"))
        .and(query_param_is_missing("remember"))
        .respond_with(ResponseTemplate::new(201).set_body_raw(DEMO_OK, "application/json"))
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(
        &h.app,
        demo_session("?remember=0", Some("https://ui.example")),
    )
    .await;

    assert_eq!(status, StatusCode::CREATED);
    let text = String::from_utf8_lossy(&body);
    let json: serde_json::Value = serde_json::from_str(&text).expect("json");
    assert!(
        json.get("token").is_none(),
        "the demo token reached the browser: {text}"
    );
    assert!(!text.contains("tld_x"), "the demo token leaked: {text}");
    assert!(
        text.contains(r#""name":"Zuhause""#),
        "the inventory was lost: {text}"
    );
    assert!(
        text.contains(r#""expires_at":"2026-10-13T10:30:00Z""#),
        "the expiry was lost: {text}"
    );

    let cookie = set_cookie(&headers);
    assert!(cookie.starts_with(&format!("{COOKIE_NAME}=")));
    assert!(cookie.contains("HttpOnly"));
    assert!(
        !cookie.contains("Max-Age"),
        "a demo is a tab-lifetime cookie: {cookie}"
    );
    assert!(
        !cookie.contains("tld_x"),
        "the cookie is not sealed: {cookie}"
    );
}

#[tokio::test]
async fn demo_session_needs_the_origin() {
    // Inside the same route_layer as login: an anonymous POST that creates an account is the
    // CSRF case the Origin check exists for, so no Origin is refused before upstream sees it.
    let h = harness().await;
    let (status, headers, body) = send(&h.app, demo_session("?remember=0", None)).await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"forbidden""#));
    assert!(!headers.contains_key(header::SET_COOKIE));
    assert!(
        h.upstream
            .received_requests()
            .await
            .expect("requests")
            .is_empty()
    );
}
