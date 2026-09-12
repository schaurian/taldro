//! The whole of the session. The API's `tal_` bearer never expires and has no revocation the
//! client controls, so it lives here — AEAD-sealed, HttpOnly, unreadable by page script — and
//! `issued_at` gives the web surface the expiry the API itself cannot express.

use axum_extra::extract::cookie::{Cookie, PrivateCookieJar, SameSite};
use serde::{Deserialize, Serialize};
use time::Duration;

pub const COOKIE_NAME: &str = "taldro_session";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Session {
    pub token: String,
    /// Unix seconds. Checked on every unseal, so the TTL holds even against a client that
    /// ignores Max-Age.
    pub issued_at: i64,
}

pub fn now_unix() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn base(value: String) -> Cookie<'static> {
    let mut c = Cookie::new(COOKIE_NAME, value);
    c.set_http_only(true);
    // Browsers treat http://localhost as a secure context, so `Secure` is correct in
    // development too and there is no dev-only branch to get wrong.
    c.set_secure(true);
    c.set_same_site(SameSite::Strict);
    c.set_path("/");
    c
}

/// `ttl = None` produces a tab-lifetime session cookie: the `?remember=0` path.
pub fn seal(jar: PrivateCookieJar, s: &Session, ttl: Option<Duration>) -> PrivateCookieJar {
    let value = serde_json::to_string(s).unwrap_or_default();
    let mut c = base(value);
    if let Some(d) = ttl {
        c.set_max_age(d);
    }
    jar.add(c)
}

/// `None` on absent, tampered, unparsable, expired or future-dated.
pub fn unseal(jar: &PrivateCookieJar, now: i64, ttl_days: i64) -> Option<Session> {
    let c = jar.get(COOKIE_NAME)?;
    let s: Session = serde_json::from_str(c.value()).ok()?;
    let age = now.checked_sub(s.issued_at)?;
    if age < 0 || age > ttl_days.saturating_mul(86_400) {
        return None;
    }
    Some(s)
}

/// The removal must carry the same Path the cookie was set with, or the browser keeps it.
///
/// `add`, not `PrivateCookieJar::remove`: `remove` emits a `Set-Cookie` only when the request
/// carried a cookie of that name that *decrypted*, so after a key rotation a browser holding a
/// stale cookie would ask to be signed out, be told nothing, and keep sending that cookie for
/// ever. A removal that is always emitted costs one header and closes that.
pub fn clear(jar: PrivateCookieJar) -> PrivateCookieJar {
    let mut c = base(String::new());
    c.make_removal();
    jar.add(c)
}
