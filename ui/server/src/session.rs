//! The whole of the session. The API's `tal_` bearer never expires and has no revocation the
//! client controls, so it lives here — AEAD-sealed, HttpOnly, unreadable by page script — and
//! `issued_at` gives the web surface the expiry the API itself cannot express.

use axum_extra::extract::cookie::{Cookie, PrivateCookieJar, SameSite};
use serde::{Deserialize, Serialize};
use time::Duration;

/// The `__Host-` prefix is a browser-enforced invariant, not a naming convention. A browser
/// refuses to *store* a cookie whose name starts with it unless the `Set-Cookie` carries
/// `Secure`, carries `Path=/` and carries **no** `Domain`, and it refuses one set over plain
/// HTTP. `base` below sets exactly those three and nothing else may be added: a `set_domain`
/// here would make every browser drop the cookie silently, and nobody would stay signed in.
///
/// What it buys us is a lock on which host may set this name. Without the prefix any host under
/// the registrable domain -- a staging box, a subdomain someone parks, an XSS on a sibling app --
/// can set `taldro_session=<a cookie of their own>; Domain=taldro.com`, and the browser then
/// sends that alongside ours. `SameSite=Strict` does not help, because those hosts are same-site.
/// The `cookie` crate keys its jar by name and the last pair in the `Cookie` header replaces the
/// earlier one, while browsers order equal-path cookies oldest-first -- so a cookie planted after
/// the victim signed in is the one we unseal, and the victim goes on working, with no visible
/// change, inside the attacker's account. With the prefix that `Set-Cookie` is never stored at
/// all, so the attack has nowhere to start.
pub const COOKIE_NAME: &str = "__Host-taldro_session";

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

/// The three attributes below are also the preconditions of the `__Host-` prefix on
/// `COOKIE_NAME`: `Secure`, `Path=/`, and no `Domain`. Do not add a `Domain` here.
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
