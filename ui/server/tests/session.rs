use axum::http::{HeaderMap, HeaderValue, header};
use axum::response::IntoResponse;
use axum_extra::extract::cookie::{Key, PrivateCookieJar};
use taldro_ui::session::{self, COOKIE_NAME, Session};

fn key() -> Key {
    Key::from(&[7u8; 64])
}

/// Seals a session and renders the jar the way axum does, so every assertion below is made
/// against the exact `Set-Cookie` header a browser receives rather than against the jar's own
/// decrypted view of itself.
fn seal_to_header(s: &Session, ttl: Option<time::Duration>) -> String {
    session::seal(PrivateCookieJar::new(key()), s, ttl)
        .into_response()
        .headers()
        .get(header::SET_COOKIE)
        .expect("one Set-Cookie header")
        .to_str()
        .expect("ascii")
        .to_string()
}

/// The sealed value as it travels, percent-decoded out of the `Set-Cookie` header.
fn wire_value(set_cookie: &str) -> String {
    let pair = set_cookie.split(';').next().expect("name=value");
    cookie::Cookie::parse_encoded(pair.to_string())
        .expect("a name=value pair")
        .value()
        .to_string()
}

/// Re-reads a sealed value the way a second request would: through a `Cookie` header alone.
fn reread(value: &str, k: Key) -> PrivateCookieJar {
    let pair = cookie::Cookie::new(COOKIE_NAME, value.to_string())
        .encoded()
        .to_string();
    let mut headers = HeaderMap::new();
    headers.insert(header::COOKIE, HeaderValue::from_str(&pair).expect("ascii"));
    PrivateCookieJar::from_headers(&headers, k)
}

#[test]
fn a_sealed_session_unseals_to_the_same_token() {
    let s = Session {
        token: "tal_abc".into(),
        issued_at: 1_000_000,
    };
    let sealed = seal_to_header(&s, Some(time::Duration::days(30)));
    assert!(!sealed.contains("tal_abc"), "the cookie is not sealed");
    let got =
        session::unseal(&reread(&wire_value(&sealed), key()), 1_000_010, 30).expect("unseals");
    assert_eq!(got.token, "tal_abc");
    assert_eq!(got.issued_at, 1_000_000);
}

#[test]
fn the_cookie_carries_the_four_flags_that_matter() {
    let sealed = seal_to_header(
        &Session {
            token: "t".into(),
            issued_at: 0,
        },
        Some(time::Duration::days(30)),
    );
    let c = cookie::Cookie::parse(sealed).expect("a Set-Cookie value");
    assert_eq!(c.name(), COOKIE_NAME);
    assert_eq!(
        c.http_only(),
        Some(true),
        "page script could read the token"
    );
    assert_eq!(c.secure(), Some(true));
    assert_eq!(c.same_site(), Some(cookie::SameSite::Strict));
    assert_eq!(c.path(), Some("/"));
    assert_eq!(c.max_age(), Some(time::Duration::days(30)));
}

#[test]
fn the_cookie_name_carries_the_host_prefix_and_every_precondition_of_it() {
    // The prefix is what stops a sibling host under the registrable domain from planting a second
    // cookie of this name scoped `Domain=taldro.com` -- which the jar would prefer over ours,
    // silently putting the victim inside the attacker's account. A browser only honours the
    // prefix when the `Set-Cookie` is `Secure`, is `Path=/` and has **no** `Domain`, so all four
    // are asserted here against the rendered header rather than against the constant: adding a
    // `set_domain` to `base` would void the prefix, and nothing else in the suite would notice.
    let sealed = seal_to_header(
        &Session {
            token: "t".into(),
            issued_at: 0,
        },
        Some(time::Duration::days(30)),
    );
    assert!(
        sealed.starts_with("__Host-"),
        "the cookie name has no __Host- prefix: {sealed}"
    );
    let c = cookie::Cookie::parse(sealed.clone()).expect("a Set-Cookie value");
    assert_eq!(c.domain(), None, "a Domain voids the prefix: {sealed}");
    assert_eq!(c.secure(), Some(true), "the prefix needs Secure: {sealed}");
    assert_eq!(c.path(), Some("/"), "the prefix needs Path=/: {sealed}");

    // The removal has to carry the prefix too, or it names a cookie the browser does not hold
    // and signing out leaves the session cookie in place.
    let removal = session::clear(PrivateCookieJar::new(key()))
        .into_response()
        .headers()
        .get(header::SET_COOKIE)
        .expect("a removal Set-Cookie header")
        .to_str()
        .expect("ascii")
        .to_string();
    assert!(
        removal.starts_with("__Host-"),
        "the removal names an unprefixed cookie: {removal}"
    );
}

#[test]
fn no_ttl_produces_a_session_cookie() {
    // The `?remember=0` path: a tab-lifetime cookie has no Max-Age and no Expires.
    let sealed = seal_to_header(
        &Session {
            token: "t".into(),
            issued_at: 0,
        },
        None,
    );
    let c = cookie::Cookie::parse(sealed).expect("a Set-Cookie value");
    assert_eq!(c.max_age(), None);
    assert_eq!(c.expires(), None);
}

#[test]
fn a_cookie_sealed_with_another_key_does_not_unseal() {
    let sealed = seal_to_header(
        &Session {
            token: "t".into(),
            issued_at: 0,
        },
        None,
    );
    let jar = reread(&wire_value(&sealed), Key::from(&[9u8; 64]));
    assert!(session::unseal(&jar, 0, 30).is_none());
}

#[test]
fn a_tampered_ciphertext_does_not_unseal() {
    let sealed = seal_to_header(
        &Session {
            token: "t".into(),
            issued_at: 0,
        },
        None,
    );
    // One flipped character in the middle of the ciphertext, well away from the base64 padding,
    // so this tests the AEAD tag rather than the encoding.
    let mut bytes = wire_value(&sealed).into_bytes();
    let middle = bytes.len() / 2;
    bytes[middle] = if bytes[middle] == b'A' { b'B' } else { b'A' };
    let tampered = String::from_utf8(bytes).expect("ascii");
    assert!(session::unseal(&reread(&tampered, key()), 0, 30).is_none());
}

#[test]
fn issued_at_is_enforced_server_side() {
    // The only expiry the web surface has: the API token itself never expires. A client that
    // replays a cookie whose Max-Age it ignored must still be signed out.
    let s = Session {
        token: "t".into(),
        issued_at: 0,
    };
    let sealed = seal_to_header(&s, Some(time::Duration::days(30)));
    let jar = reread(&wire_value(&sealed), key());
    assert!(
        session::unseal(&jar, 30 * 86_400 - 1, 30).is_some(),
        "one second inside the window"
    );
    assert!(
        session::unseal(&jar, 30 * 86_400 + 1, 30).is_none(),
        "one second past it"
    );
}

#[test]
fn a_cookie_from_the_future_does_not_unseal() {
    let s = Session {
        token: "t".into(),
        issued_at: 10_000,
    };
    let sealed = seal_to_header(&s, None);
    assert!(session::unseal(&reread(&wire_value(&sealed), key()), 9_000, 30).is_none());
}

#[test]
fn clearing_always_emits_a_removal_even_with_no_cookie_to_remove() {
    // `PrivateCookieJar::remove` emits nothing at all unless the request carried a cookie that
    // decrypted -- so after a key rotation a browser holding a stale cookie would ask to be
    // signed out and be told nothing, and would keep sending that cookie for ever.
    let set_cookie = session::clear(PrivateCookieJar::new(key()))
        .into_response()
        .headers()
        .get(header::SET_COOKIE)
        .expect("a removal Set-Cookie header")
        .to_str()
        .expect("ascii")
        .to_string();
    assert!(set_cookie.starts_with(&format!("{COOKIE_NAME}=")));
    assert!(set_cookie.contains("Max-Age=0"), "{set_cookie}");
    assert!(set_cookie.contains("Path=/"), "{set_cookie}");
}
