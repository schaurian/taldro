# Task 2: SPA scaffold, generated types, the cookie session, sign in and sign out

**Operations 1–3:** `login`, `logout`, `me`.

By the end of this task the token has left the browser for good: signing in on
`staging.ui.taldro.com` sets an AEAD-sealed `HttpOnly; Secure; SameSite=Strict` cookie that page
script cannot read, reloading keeps the session, signing out clears it, and a mutating request
whose `Origin` does not match is refused before it reaches the API.

**Files:**
- Create: `ui/web/package.json`, `package-lock.json`, `tsconfig.json`, `tsconfig.node.json`, `vite.config.ts`, `vitest.config.ts`, `eslint.config.js`, `.prettierrc`, `.gitignore`, `index.html`, `dist/.gitkeep`
- Create: `ui/web/src/main.tsx`, `App.tsx`, `router.tsx`, `styles/reset.css`, `styles/tokens.css`
- Create: `ui/web/src/api/schema.d.ts` (generated, committed), `types.ts`, `errors.ts`, `client.ts`, `queryKeys.ts`
- Create: `ui/web/src/auth/useSession.ts`, `auth/SignInPage.tsx`, `auth/SignInPage.module.css`
- Create: `ui/web/src/components/ErrorBanner.tsx`, `FieldErrors.tsx`, `Toasts.tsx` and their `.module.css`
- Create: `ui/web/test/setup.ts`, `server.ts`, `handlers.ts`, `fixtures.ts`
- Create: `ui/web/src/api/errors.test.ts`, `src/auth/useSession.test.tsx`, `src/auth/SignInPage.test.tsx`
- Create: `scripts/ui-client.sh`
- Create: `ui/server/src/session.rs`, `csrf.rs`, `auth.rs`, `headers.rs`
- Create: `ui/server/tests/session.rs`, `csrf.rs`, `auth.rs`
- Modify: `ui/server/Cargo.toml`, `src/lib.rs`, `src/config.rs`, `src/proxy.rs`, `src/assets.rs`, `tests/common/mod.rs`, `tests/assets.rs`
- Modify: `deploy/Dockerfile.ui`, `deploy/helm/taldro/templates/ui-deployment.yaml`
- Modify: `.github/workflows/ci.yml`, `.mise.toml`, `lefthook.yml`, `renovate.json`
- Modify (k8s repo): `secrets/taldro-staging-secrets.yaml`, `secrets/taldro-prod-secrets.yaml`

**Interfaces:**
- Consumes (task 1): `taldro_ui::{version, AppState, router}`; `config::{Config, ConfigError, LogFormat, DEFAULT_MAX_BODY_BYTES, normalise_origin}`; `error::{UiError, request_id}`; `proxy::{HttpClient, make_client, HOP_BY_HOP, upstream_uri, forward}`; `assets::{resolve, Resolution, healthz}`; the test harness `common::{harness, harness_with, send, get}`; the chart's `ui.config.cookieTtlDays` value and `taldro.secretName`; the CI `ui` job's step list; `.mise.toml`'s `ui:lint`, `ui:test`, `ui:check`.
- Produces: everything in the README's *Shared interfaces* marked `(task 2)` — `web/api/types.ts` (every alias), `web/api/errors.ts` (`ERROR_CODES`, `ApiErrorCode`, `ErrorCode`, `ApiError`, `toApiError`, `fromResponse`, `isRetryable`), `web/api/client.ts` (`api`, `unwrap`, `unwrapVoid`, `makeQueryClient`), `web/api/queryKeys.ts` (`qk`, `invalidateInventory`), `web/auth/useSession.ts` (`useSession`, `useUser`, `SignInInput`, `useSignIn`, `useSignOut`, `defaultTokenName`), `web/components/ErrorBanner.tsx`, `FieldErrors.tsx` (`useFieldErrors`, `FieldError`, `fieldAria`), `Toasts.tsx` (`ToastProvider`, `useToast`); server `session::{COOKIE_NAME, Session, seal, unseal, clear, now_unix}`, `csrf::require_origin`, `headers::{CSP, security_headers}`, `auth::{auth_exchange, logout}`, `proxy::authed`, `assets::Assets`; `AppState.key`; `Config.cookie_key` and `Config.cookie_ttl_days`; `scripts/ui-client.sh generate|check`; the test kit `test/{server,handlers,fixtures}.ts`.

- [ ] **Step 1: Worktree and the cookie keys**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-02-spa-session -b ui-02-spa-session origin/main
cd .claude/worktrees/ui-02-spa-session
```

Generate one 64-byte key per environment and put both in Bitwarden **first**, so the SOPS edit is
never the only copy:

```bash
STAGING_KEY="$(head -c 64 /dev/urandom | base64 -w0)"
PROD_KEY="$(head -c 64 /dev/urandom | base64 -w0)"
bw create item "$(jq -nc --arg s "$STAGING_KEY" --arg p "$PROD_KEY" '{
  organizationId: "<org-id>",
  collectionIds: ["<collection-id>"],
  type: 2, name: "taldro TALDRO_UI_COOKIE_KEY",
  notes: "AEAD key for the taldro-ui session cookie. Rotating a value signs that environment out.",
  secureNote: { type: 0 },
  fields: [
    { name: "staging", value: $s, type: 1 },
    { name: "prod", value: $p, type: 1 }
  ]
}' | base64 -w0)"
```

Expected: `bw` prints the created item as JSON with an `id`. Then add the key to both SOPS files —
the real path is `clusters/main-ha/secrets/`, not the `apps/secrets/` the delivery spec names:

```bash
cd ~/Sync/code/k8s
git pull --ff-only
sops clusters/main-ha/secrets/taldro-staging-secrets.yaml   # add TALDRO_UI_COOKIE_KEY: <staging>
sops clusters/main-ha/secrets/taldro-prod-secrets.yaml      # add TALDRO_UI_COOKIE_KEY: <prod>
sops -d clusters/main-ha/secrets/taldro-staging-secrets.yaml | grep -c TALDRO_UI_COOKIE_KEY
git add clusters/main-ha/secrets
git commit -m "feat(taldro): TALDRO_UI_COOKIE_KEY for the web UI session cookie"
git push
cd -
```

Expected: `1`. Never paste either key into a commit message, a PR body or this plan.

- [ ] **Step 2: Failing server tests**

Create `ui/server/tests/session.rs`:

```rust
mod common;

use axum_extra::extract::cookie::{Key, PrivateCookieJar};
use taldro_ui::session::{self, COOKIE_NAME, Session};

fn key() -> Key {
    Key::from(&[7u8; 64])
}

fn round_trip(s: &Session, ttl: Option<time::Duration>) -> PrivateCookieJar {
    let jar = PrivateCookieJar::new(key());
    session::seal(jar, s, ttl)
}

/// Re-reads a sealed jar the way a second request would: through the Set-Cookie value only.
fn reread(sealed: &PrivateCookieJar, k: Key) -> PrivateCookieJar {
    let raw = sealed.iter().next().expect("one cookie").value().to_string();
    let mut jar = cookie::CookieJar::new();
    jar.add_original(cookie::Cookie::new(COOKIE_NAME, raw));
    PrivateCookieJar::from(jar, k)
}

#[test]
fn a_sealed_session_unseals_to_the_same_token() {
    let s = Session { token: "tal_abc".into(), issued_at: 1_000_000 };
    let sealed = round_trip(&s, Some(time::Duration::days(30)));
    let got = session::unseal(&reread(&sealed, key()), 1_000_010, 30).expect("unseals");
    assert_eq!(got.token, "tal_abc");
    assert_eq!(got.issued_at, 1_000_000);
}

#[test]
fn the_cookie_carries_the_four_flags_that_matter() {
    let sealed = round_trip(&Session { token: "t".into(), issued_at: 0 }, Some(time::Duration::days(30)));
    let c = sealed.iter().next().expect("one cookie");
    assert_eq!(c.name(), COOKIE_NAME);
    assert_eq!(c.http_only(), Some(true), "page script could read the token");
    assert_eq!(c.secure(), Some(true));
    assert_eq!(c.same_site(), Some(cookie::SameSite::Strict));
    assert_eq!(c.path(), Some("/"));
    assert_eq!(c.max_age(), Some(time::Duration::days(30)));
}

#[test]
fn no_ttl_produces_a_session_cookie() {
    // The `?remember=0` path: a tab-lifetime cookie has no Max-Age and no Expires.
    let sealed = round_trip(&Session { token: "t".into(), issued_at: 0 }, None);
    let c = sealed.iter().next().expect("one cookie");
    assert_eq!(c.max_age(), None);
    assert_eq!(c.expires(), None);
}

#[test]
fn a_cookie_sealed_with_another_key_does_not_unseal() {
    let sealed = round_trip(&Session { token: "t".into(), issued_at: 0 }, None);
    assert!(session::unseal(&reread(&sealed, Key::from(&[9u8; 64])), 0, 30).is_none());
}

#[test]
fn a_tampered_ciphertext_does_not_unseal() {
    let sealed = round_trip(&Session { token: "t".into(), issued_at: 0 }, None);
    let raw = sealed.iter().next().expect("one cookie").value().to_string();
    let mut bytes = raw.into_bytes();
    let last = bytes.len() - 1;
    bytes[last] ^= 0x01;
    let mut jar = cookie::CookieJar::new();
    jar.add_original(cookie::Cookie::new(COOKIE_NAME, String::from_utf8_lossy(&bytes).to_string()));
    assert!(session::unseal(&PrivateCookieJar::from(jar, key()), 0, 30).is_none());
}

#[test]
fn issued_at_is_enforced_server_side() {
    // The only expiry the web surface has: the API token itself never expires. A client that
    // replays a cookie whose Max-Age it ignored must still be signed out.
    let s = Session { token: "t".into(), issued_at: 0 };
    let sealed = round_trip(&s, Some(time::Duration::days(30)));
    let jar = reread(&sealed, key());
    assert!(session::unseal(&jar, 30 * 86_400 - 1, 30).is_some(), "one second inside the window");
    assert!(session::unseal(&jar, 30 * 86_400 + 1, 30).is_none(), "one second past it");
}

#[test]
fn a_cookie_from_the_future_does_not_unseal() {
    let s = Session { token: "t".into(), issued_at: 10_000 };
    let sealed = round_trip(&s, None);
    assert!(session::unseal(&reread(&sealed, key()), 9_000, 30).is_none());
}
```

Create `ui/server/tests/csrf.rs`:

```rust
mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode};
use common::{harness, send};
use wiremock::matchers::{method, path};
use wiremock::{Mock, ResponseTemplate};

fn mutating(method_name: &str, origin: Option<&str>) -> Request<Body> {
    let mut b = Request::builder().method(method_name).uri("/api/v1/inventories");
    if let Some(o) = origin {
        b = b.header("origin", o);
    }
    b.header("content-type", "application/json")
        .body(Body::from(r#"{"name":"Kitchen"}"#))
        .expect("request")
}

#[tokio::test]
async fn a_matching_origin_is_forwarded() {
    let h = harness().await;
    Mock::given(method("POST"))
        .and(path("/api/v1/inventories"))
        .respond_with(ResponseTemplate::new(201).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;

    let (status, _, _) = send(&h.app, mutating("POST", Some("https://ui.example"))).await;
    assert_eq!(status, StatusCode::CREATED);
}

#[tokio::test]
async fn a_missing_origin_is_refused_before_upstream_sees_anything() {
    // The assertion that matters is the second one. A 403 that still forwarded the request has
    // already done the damage.
    let h = harness().await;
    let (status, _, body) = send(&h.app, mutating("POST", None)).await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert!(String::from_utf8_lossy(&body).contains(r#""code":"forbidden""#));
    assert!(h.upstream.received_requests().await.expect("requests").is_empty());
}

#[tokio::test]
async fn a_foreign_origin_is_refused() {
    let h = harness().await;
    let (status, _, _) = send(&h.app, mutating("POST", Some("https://evil.example"))).await;
    assert_eq!(status, StatusCode::FORBIDDEN);
    assert!(h.upstream.received_requests().await.expect("requests").is_empty());
}

#[tokio::test]
async fn a_prefix_of_the_real_origin_is_refused() {
    // Equality, not `starts_with`: https://ui.example.evil.com must not pass.
    let h = harness().await;
    for o in ["https://ui.example.evil.com", "https://ui.exampl", "http://ui.example"] {
        let (status, _, _) = send(&h.app, mutating("POST", Some(o))).await;
        assert_eq!(status, StatusCode::FORBIDDEN, "{o} was accepted");
    }
    assert!(h.upstream.received_requests().await.expect("requests").is_empty());
}

#[tokio::test]
async fn every_mutating_method_is_covered() {
    let h = harness().await;
    for m in ["POST", "PATCH", "DELETE", "PUT"] {
        let (status, _, _) = send(&h.app, mutating(m, None)).await;
        assert_eq!(status, StatusCode::FORBIDDEN, "{m} was not checked");
    }
    assert!(h.upstream.received_requests().await.expect("requests").is_empty());
}

#[tokio::test]
async fn get_and_head_need_no_origin() {
    // An <img src> carries no Origin. Requiring one would break every photo on the page.
    let h = harness().await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(ResponseTemplate::new(200).set_body_raw("{}", "application/json"))
        .mount(&h.upstream)
        .await;
    let (status, _, _) = send(&h.app, common::get("/api/v1/me")).await;
    assert_eq!(status, StatusCode::OK);
}
```

Create `ui/server/tests/auth.rs`:

```rust
mod common;

use axum::body::Body;
use axum::http::{Request, StatusCode, header};
use common::{harness, send};
use wiremock::matchers::{method, path, query_param_is_missing};
use wiremock::{Mock, ResponseTemplate};

const LOGIN_OK: &str = r#"{"token":"tal_secret","user":{"id":"u1","email":"a@b.c","display_name":"A","created_at":"2026-01-01T00:00:00Z"}}"#;

fn login(query: &str, origin: &str) -> Request<Body> {
    Request::builder()
        .method("POST")
        .uri(format!("/api/v1/auth/login{query}"))
        .header("origin", origin)
        .header("content-type", "application/json")
        .body(Body::from(r#"{"email":"a@b.c","password":"x","token_name":"Firefox"}"#))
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
    assert!(!text.contains("tal_secret"), "the token reached the browser: {text}");
    assert!(text.contains(r#""display_name":"A""#), "the rest of the body was lost: {text}");

    let cookie = set_cookie(&headers);
    assert!(cookie.starts_with("__Host-taldro_session="));
    assert!(cookie.contains("HttpOnly"));
    assert!(cookie.contains("Secure"));
    assert!(cookie.contains("SameSite=Strict"));
    assert!(cookie.contains("Max-Age=2592000"), "30 days: {cookie}");
    assert!(!cookie.contains("tal_secret"), "the cookie is not sealed: {cookie}");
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
    assert!(!cookie.contains("Max-Age"), "expected a tab-lifetime cookie: {cookie}");
    assert!(!cookie.contains("Expires"), "expected a tab-lifetime cookie: {cookie}");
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
        .body(Body::from(r#"{"email":"a@b.c","password":"12345678","display_name":"A"}"#))
        .expect("request");
    let (status, headers, body) = send(&h.app, req).await;

    assert_eq!(status, StatusCode::CREATED);
    let text = String::from_utf8_lossy(&body);
    assert!(!text.contains("tal_reg"));
    assert!(text.contains(r#""role":"owner""#), "the inventory was lost: {text}");
    assert!(set_cookie(&headers).starts_with("__Host-taldro_session="));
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
    assert!(cookie.starts_with("__Host-taldro_session="));
    // A removal is an empty value plus an expiry in the past.
    assert!(
        cookie.contains("Max-Age=0") || cookie.contains("Expires=Thu, 01 Jan 1970"),
        "logout did not clear the cookie: {cookie}"
    );
}
```

Add to `ui/server/tests/assets.rs`:

```rust
#[test]
fn resolve_is_the_whole_routing_rule() {
    use taldro_ui::assets::{Resolution, resolve};
    let bundle = |p: &str| matches!(p, "index.html" | "assets/index-a1b2.js" | "favicon.svg");

    assert_eq!(resolve("/", bundle), Resolution::Asset("index.html".into()));
    assert_eq!(resolve("/index.html", bundle), Resolution::Asset("index.html".into()));
    assert_eq!(resolve("/assets/index-a1b2.js", bundle), Resolution::Asset("assets/index-a1b2.js".into()));
    assert_eq!(resolve("/favicon.svg", bundle), Resolution::Asset("favicon.svg".into()));
    // Client-side routes: no extension, no asset, so the shell renders and the router takes over.
    assert_eq!(resolve("/inv/abc/items", bundle), Resolution::Shell);
    assert_eq!(resolve("/account/tokens", bundle), Resolution::Shell);
    assert_eq!(resolve("/signin", bundle), Resolution::Shell);
    // A mistyped asset must be a 404, not HTML: HTML would surface as a JavaScript syntax error.
    assert_eq!(resolve("/assets/typo.js", bundle), Resolution::NotFound);
    assert_eq!(resolve("/nope.css", bundle), Resolution::NotFound);
    // A dot in a path segment that is not the last one is not an extension.
    assert_eq!(resolve("/inv/a.b/items", bundle), Resolution::Shell);
}

#[test]
fn cache_control_is_immutable_only_for_hashed_assets() {
    use taldro_ui::assets::cache_control;
    assert_eq!(cache_control("assets/index-a1b2.js"), "public, max-age=31536000, immutable");
    assert_eq!(cache_control("index.html"), "no-cache");
    assert_eq!(cache_control("favicon.svg"), "no-cache");
}
```

- [ ] **Step 3: Run to verify failure**

```bash
cd ui/server && cargo nextest run 2>&1 | tail -20
```

Expected: `error[E0432]: unresolved import taldro_ui::session` and friends. That is the expected
failure.

- [ ] **Step 4: The server half**

Add to `ui/server/Cargo.toml` `[dependencies]`:

```toml
axum-extra = { version = "0.10.3", features = ["cookie-private"] }
base64 = "0.22.1"
cookie = { version = "0.18.1", features = ["private", "percent-encode"] }
rust-embed = { version = "8.7.2", features = ["debug-embed"] }
time = "0.3.44"
```

`debug-embed` is deliberate: without it `rust-embed` reads from disk in debug builds, so a `cargo
nextest run` would behave differently from a release container. `cookie` is a direct dependency
only because the tests construct a jar by hand; `axum-extra` re-exports the same version.

Add to `ui/server/tests/Cargo`-visible dev-dependencies:

```toml
cookie = { version = "0.18.1", features = ["private"] }
time = "0.3.44"
```

Add the two fields to `Config` in `src/config.rs`:

```rust
    /// 64 bytes, base64-encoded in the environment. Rotating it signs everyone out of the web
    /// surface, but it revokes nothing upstream: the sealed payload is a raw `tal_` bearer the
    /// API never expires. Containing a key compromise takes rotation *and* a password change
    /// per user, from a session signed in after the rotation.
    pub cookie_key: Vec<u8>,
    pub cookie_ttl_days: i64,
```

and inside `from_source`, before the `Ok(Self { … })`:

```rust
        let cookie_key = {
            use base64::Engine as _;
            let raw = get("TALDRO_UI_COOKIE_KEY").ok_or(ConfigError::Missing("TALDRO_UI_COOKIE_KEY"))?;
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(raw.trim())
                .map_err(|e| ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_KEY",
                    why: format!("not standard base64: {e}"),
                })?;
            // cookie::Key::from panics below 64 bytes, and a short key is a real weakening
            // rather than a convenience. Refuse it here, where the message can say so.
            if bytes.len() != 64 {
                return Err(ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_KEY",
                    why: format!("decodes to {} bytes; exactly 64 are required", bytes.len()),
                });
            }
            bytes
        };

        let cookie_ttl_days = match get("TALDRO_UI_COOKIE_TTL_DAYS") {
            None => DEFAULT_COOKIE_TTL_DAYS,
            Some(raw) => {
                let n = raw.parse::<i64>().map_err(|e| ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_TTL_DAYS",
                    why: format!("{raw:?} is not a day count: {e}"),
                })?;
                if !(1..=365).contains(&n) {
                    return Err(ConfigError::Invalid {
                        var: "TALDRO_UI_COOKIE_TTL_DAYS",
                        why: format!("{n} is outside 1..=365"),
                    });
                }
                n
            }
        };
```

Update `tests/config.rs`'s `MINIMAL` to carry a key, and add two cases:

```rust
const MINIMAL: &[(&str, &str)] = &[
    ("TALDRO_UI_API_URL", "http://taldro-staging"),
    ("TALDRO_UI_PUBLIC_ORIGIN", "https://staging.ui.taldro.com"),
    // 64 zero bytes.
    ("TALDRO_UI_COOKIE_KEY", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
];

#[test]
fn a_short_cookie_key_is_refused() {
    let short: Vec<(&str, &str)> = MINIMAL
        .iter()
        .map(|(k, v)| if *k == "TALDRO_UI_COOKIE_KEY" { (*k, "c2hvcnQ=") } else { (*k, *v) })
        .collect();
    assert!(matches!(
        Config::from_source(env(&short)),
        Err(ConfigError::Invalid { var: "TALDRO_UI_COOKIE_KEY", .. })
    ));
}

#[test]
fn the_cookie_ttl_defaults_to_thirty_days_and_is_bounded() {
    assert_eq!(Config::from_source(env(MINIMAL)).expect("config").cookie_ttl_days, 30);
    let zero: Vec<(&str, &str)> =
        MINIMAL.iter().copied().chain([("TALDRO_UI_COOKIE_TTL_DAYS", "0")]).collect();
    assert!(matches!(
        Config::from_source(env(&zero)),
        Err(ConfigError::Invalid { var: "TALDRO_UI_COOKIE_TTL_DAYS", .. })
    ));
}
```

Create `ui/server/src/session.rs`:

```rust
//! The whole of the session. The API's `tal_` bearer never expires and has no revocation the
//! client controls, so it lives here — AEAD-sealed, HttpOnly, unreadable by page script — and
//! `issued_at` gives the web surface the expiry the API itself cannot express.

use axum_extra::extract::cookie::{Cookie, PrivateCookieJar, SameSite};
use serde::{Deserialize, Serialize};
use time::Duration;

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
pub fn clear(jar: PrivateCookieJar) -> PrivateCookieJar {
    jar.remove(base(String::new()))
}
```

Create `ui/server/src/csrf.rs`:

```rust
//! Deny-by-default `Origin` equality on every mutating request under `/api/v1/`, in one layer
//! rather than a per-route annotation — so there is no route to forget.
//!
//! Why this is enough. A cross-site HTML form can send POST with three content types and cannot
//! set `Origin` to a foreign value; the browser sets it to the attacker's origin, which fails
//! equality. A cross-site `fetch` with JSON or a custom header triggers a preflight this proxy
//! never answers with `Access-Control-Allow-Origin`, so the real request is never sent. PATCH
//! and DELETE are not form-reachable at all. `SameSite=Strict` is the second, independent layer.
//!
//! GET and HEAD are exempt, and must be: an `<img src>` carries no `Origin`, so requiring one
//! would break every photograph on the page.

use axum::extract::{Request, State};
use axum::http::{Method, header};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};

use crate::AppState;
use crate::error::UiError;

pub async fn require_origin(State(state): State<AppState>, req: Request, next: Next) -> Response {
    if req.method() == Method::GET || req.method() == Method::HEAD {
        return next.run(req).await;
    }
    match req.headers().get(header::ORIGIN).and_then(|v| v.to_str().ok()) {
        // Equality, never a prefix: `https://ui.example.evil.com` starts with the real origin.
        Some(o) if o == state.cfg.public_origin => next.run(req).await,
        Some(_) => UiError::forbidden("request origin not allowed").into_response(),
        None => UiError::forbidden("request origin missing").into_response(),
    }
}
```

Create `ui/server/src/headers.rs`:

```rust
//! Security headers on every response, asset or proxied.
//!
//! `img-src` omits `blob:` deliberately. The design's central image simplification is that no
//! object URL is ever created; omitting `blob:` makes the CSP *enforce* that rather than merely
//! document it, so a reintroduced `URL.createObjectURL` in an `<img>` fails visibly in
//! development instead of shipping a leak. `data:` stays: the upload preview is the data URL the
//! request body was built from.
//!
//! HSTS is deliberately absent. Traefik terminates TLS and owns `Strict-Transport-Security` for
//! the whole cluster; a second, differently configured header from an origin server is how a
//! wrong `max-age` reaches a browser that then cannot be told otherwise.

use axum::extract::Request;
use axum::http::{HeaderName, HeaderValue};
use axum::middleware::Next;
use axum::response::Response;

pub const CSP: &str = "default-src 'self'; script-src 'self'; style-src 'self'; \
img-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; font-src 'self'; \
media-src 'none'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; form-action 'self'";

const HEADERS: [(HeaderName, &str); 5] = [
    (HeaderName::from_static("content-security-policy"), CSP),
    (HeaderName::from_static("x-content-type-options"), "nosniff"),
    (HeaderName::from_static("referrer-policy"), "no-referrer"),
    (
        HeaderName::from_static("permissions-policy"),
        "camera=(self), geolocation=(), microphone=(), payment=()",
    ),
    (HeaderName::from_static("cross-origin-opener-policy"), "same-origin"),
];

pub async fn security_headers(req: Request, next: Next) -> Response {
    let mut res = next.run(req).await;
    let h = res.headers_mut();
    for (name, value) in HEADERS {
        // insert, not append: one of each, and an upstream copy never wins.
        if let Ok(v) = HeaderValue::from_str(value) {
            h.insert(name, v);
        }
    }
    res
}
```

Create `ui/server/src/auth.rs`:

```rust
//! The three routes where the proxy is more than a pipe. Everything else it forwards blind.

use axum::body::Body;
use axum::extract::{Request, State};
use axum::http::{StatusCode, Uri, header};
use axum::response::Response;
use axum_extra::extract::cookie::PrivateCookieJar;
use http_body_util::{BodyExt, Limited};
use time::Duration;

use crate::error::UiError;
use crate::proxy::forward;
use crate::session::{self, Session};
use crate::{AppState, session::now_unix};

/// The API caps every JSON body at 16 KiB, so an auth response can never be larger.
const MAX_AUTH_BODY: usize = 64 * 1024;

/// `?remember=0` means a tab-lifetime cookie. Anything else, including an absent parameter,
/// means the configured TTL.
fn wants_remember(uri: &Uri) -> bool {
    uri.query()
        .map(|q| {
            !q.split('&')
                .any(|kv| kv == "remember=0" || kv.starts_with("remember=0&"))
        })
        .unwrap_or(true)
}

/// Removes `remember` from the query before forwarding. The API has never heard of it.
fn strip_remember(uri: &Uri) -> Uri {
    let path = uri.path();
    let kept: Vec<&str> = uri
        .query()
        .map(|q| q.split('&').filter(|kv| !kv.starts_with("remember=")).collect())
        .unwrap_or_default();
    let raw =
        if kept.is_empty() { path.to_string() } else { format!("{path}?{}", kept.join("&")) };
    raw.parse().unwrap_or_else(|_| uri.clone())
}

/// `POST /auth/login` and `POST /auth/register`: forward without a cookie, lift `token` out of a
/// successful response, seal it, and return the rest of the body unchanged.
pub async fn auth_exchange(
    State(state): State<AppState>,
    jar: PrivateCookieJar,
    req: Request,
) -> Result<(PrivateCookieJar, Response), UiError> {
    let (mut parts, body) = req.into_parts();
    let remember = wants_remember(&parts.uri);
    parts.uri = strip_remember(&parts.uri);

    let upstream = forward(&state, Request::from_parts(parts, body), None).await?;
    let (rparts, rbody) = upstream.into_parts();
    if !rparts.status.is_success() {
        // A failed login sets no cookie and is passed through byte-for-byte, so the SPA reads
        // the API's own `invalid_credentials` envelope.
        return Ok((jar, Response::from_parts(rparts, rbody)));
    }

    let bytes = Limited::new(rbody, MAX_AUTH_BODY)
        .collect()
        .await
        .map_err(|_| UiError::bad_gateway())?
        .to_bytes();
    let mut value: serde_json::Value =
        serde_json::from_slice(&bytes).map_err(|_| UiError::bad_gateway())?;
    let token = value
        .get("token")
        .and_then(|t| t.as_str())
        .ok_or_else(UiError::bad_gateway)?
        .to_string();
    if let Some(obj) = value.as_object_mut() {
        obj.remove("token");
    }
    let stripped = serde_json::to_vec(&value).map_err(|_| UiError::bad_gateway())?;

    let ttl = remember.then(|| Duration::days(state.cfg.cookie_ttl_days));
    let jar = session::seal(jar, &Session { token, issued_at: now_unix() }, ttl);

    let status = rparts.status;
    let mut res = Response::new(Body::from(stripped));
    *res.status_mut() = status;
    res.headers_mut().insert(header::CONTENT_TYPE, header::HeaderValue::from_static("application/json"));
    // Content-Length would be the upstream body's, which is now wrong by the length of the token.
    if let Some(id) = rparts.headers.get("x-request-id") {
        res.headers_mut().insert("x-request-id", id.clone());
    }
    Ok((jar, res))
}

/// `POST /auth/logout`: revoke upstream, then clear the cookie regardless of the answer. A
/// logout that cannot reach the API must still sign this browser out.
pub async fn logout(
    State(state): State<AppState>,
    jar: PrivateCookieJar,
    req: Request,
) -> Result<(PrivateCookieJar, Response), UiError> {
    let token = session::unseal(&jar, now_unix(), state.cfg.cookie_ttl_days).map(|s| s.token);
    let cleared = session::clear(jar);
    match forward(&state, req, token.as_deref()).await {
        Ok(res) => Ok((cleared, res)),
        Err(_) => {
            let mut res = Response::new(Body::empty());
            *res.status_mut() = StatusCode::NO_CONTENT;
            Ok((cleared, res))
        }
    }
}
```

Rewrite `ui/server/src/assets.rs`'s body-serving half (the doc comment and the rules stay):

```rust
use std::borrow::Cow;

use axum::http::{HeaderValue, StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};
use rust_embed::Embed;

use crate::error::UiError;

#[derive(Embed)]
#[folder = "../web/dist"]
pub struct Assets;

#[derive(Debug, PartialEq, Eq)]
pub enum Resolution {
    Asset(String),
    Shell,
    NotFound,
}

/// The whole routing rule, pure, so the tests need no bundle on disk.
pub fn resolve(path: &str, exists: impl Fn(&str) -> bool) -> Resolution {
    let p = path.trim_start_matches('/');
    let p = if p.is_empty() { "index.html" } else { p };
    if exists(p) {
        return Resolution::Asset(p.to_string());
    }
    let last = p.rsplit('/').next().unwrap_or("");
    // A path with an extension and no asset is a mistyped file. Answering the shell there makes
    // a mistyped <script src> surface as a JavaScript syntax error instead of a missing file.
    if last.contains('.') { Resolution::NotFound } else { Resolution::Shell }
}

pub fn cache_control(path: &str) -> &'static str {
    // Vite content-hashes everything under /assets, so those names never change meaning.
    // index.html names the current hashes and must never be stale.
    if path.starts_with("assets/") { "public, max-age=31536000, immutable" } else { "no-cache" }
}

fn respond(path: &str, bytes: Cow<'static, [u8]>, etag: String, inm: Option<&str>) -> Response {
    if inm.is_some_and(|v| v == etag) {
        let mut res = StatusCode::NOT_MODIFIED.into_response();
        res.headers_mut().insert(header::ETAG, HeaderValue::from_str(&etag).expect("ascii etag"));
        return res;
    }
    let mime = mime_guess::from_path(path).first_or_octet_stream();
    let mut res = bytes.into_owned().into_response();
    let h = res.headers_mut();
    h.insert(
        header::CONTENT_TYPE,
        HeaderValue::from_str(mime.as_ref()).unwrap_or(HeaderValue::from_static("application/octet-stream")),
    );
    h.insert(header::CACHE_CONTROL, HeaderValue::from_static(cache_control(path)));
    if let Ok(v) = HeaderValue::from_str(&etag) {
        h.insert(header::ETAG, v);
    }
    res
}

fn serve_path(path: &str, inm: Option<&str>) -> Option<Response> {
    let f = Assets::get(path)?;
    // A strong ETag, free: rust-embed already hashes every file at compile time.
    let etag = format!("\"{}\"", hex(&f.metadata.sha256_hash()[..16]));
    Some(respond(path, f.data, etag, inm))
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub async fn serve(uri: Uri, headers: axum::http::HeaderMap) -> Response {
    let inm = headers.get(header::IF_NONE_MATCH).and_then(|v| v.to_str().ok());
    match resolve(uri.path(), |p| Assets::get(p).is_some()) {
        Resolution::Asset(p) => serve_path(&p, inm).unwrap_or_else(|| UiError::not_found().into_response()),
        Resolution::Shell => {
            serve_path("index.html", inm).unwrap_or_else(|| bundle_missing().into_response())
        }
        Resolution::NotFound => UiError::not_found().into_response(),
    }
}

/// Only reachable when the crate was compiled without a bundle. Says what to do about it.
fn bundle_missing() -> UiError {
    UiError::new(
        StatusCode::INTERNAL_SERVER_ERROR,
        "internal",
        "no bundle is embedded: run `npm ci && npm run build` in ui/web and rebuild",
    )
}

pub async fn healthz() -> Response {
    (StatusCode::OK, format!("ok taldro-ui {}\n", crate::version())).into_response()
}
```

Add to `src/proxy.rs`:

```rust
/// The authenticated `/api/v1/**` handler: unseal, then forward with the bearer. Replaces
/// task 1's `proxy`, which forwarded none.
pub async fn authed(
    State(state): State<AppState>,
    jar: axum_extra::extract::cookie::PrivateCookieJar,
    req: Request,
) -> Result<Response, UiError> {
    let token = crate::session::unseal(&jar, crate::session::now_unix(), state.cfg.cookie_ttl_days)
        .map(|s| s.token);
    // No cookie means no Authorization at all, and the API answers its own 401 — which is how
    // the SPA learns it is signed out. There is no /session endpoint.
    forward(&state, req, token.as_deref()).await
}
```

Rewrite `router` in `src/lib.rs`:

```rust
pub mod assets;
pub mod auth;
pub mod config;
pub mod csrf;
pub mod error;
pub mod headers;
pub mod proxy;
pub mod session;

use std::sync::Arc;

use axum::extract::FromRef;
use axum::routing::{any, get, post};
use axum::{Router, middleware};
use axum_extra::extract::cookie::Key;
use tower_http::compression::CompressionLayer;
use tower_http::trace::TraceLayer;

use crate::config::Config;
use crate::proxy::HttpClient;

pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or("0.0.0")
}

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<Config>,
    pub client: HttpClient,
    pub key: Key,
}

/// What `PrivateCookieJar` extracts its key from.
impl FromRef<AppState> for Key {
    fn from_ref(state: &AppState) -> Self {
        state.key.clone()
    }
}

pub fn router(state: AppState) -> Router {
    // The three auth routes are static and therefore match ahead of the wildcard (matchit
    // prefers a literal segment). A GET to one of them is a 405 rather than falling through,
    // which is what the API answers for it too.
    let api = Router::new()
        .route("/api/v1/auth/login", post(auth::auth_exchange))
        .route("/api/v1/auth/register", post(auth::auth_exchange))
        .route("/api/v1/auth/logout", post(auth::logout))
        .route("/api/v1", any(proxy::authed))
        .route("/api/v1/{*rest}", any(proxy::authed))
        // route_layer, not layer: it runs only for requests that matched one of these routes,
        // so the SPA shell is never subject to it.
        .route_layer(middleware::from_fn_with_state(state.clone(), csrf::require_origin));

    Router::new()
        .route("/healthz", get(assets::healthz))
        .merge(api)
        .fallback(assets::serve)
        .layer(middleware::from_fn(headers::security_headers))
        .layer(CompressionLayer::new())
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
```

and in `src/main.rs`, build the key before the state:

```rust
    let key = axum_extra::extract::cookie::Key::from(&cfg.cookie_key);
    let state = AppState { cfg: Arc::new(cfg), client: proxy::make_client(), key };
```

Finally, extend `tests/common/mod.rs`'s `harness_with` to build the two new fields:

```rust
        cookie_key: vec![7u8; 64],
        cookie_ttl_days: 30,
```

and the state:

```rust
    let key = axum_extra::extract::cookie::Key::from(&cfg.cookie_key);
    let state = AppState { cfg: Arc::new(cfg), client: proxy::make_client(), key };
```

- [ ] **Step 5: `ui/web` scaffold**

Create `ui/web/package.json`. Exact versions, no `^`: Renovate moves them and a range would make
two machines build two bundles.

```json
{
  "name": "taldro-web",
  "private": true,
  "type": "module",
  "scripts": {
    "dev": "vite",
    "build": "vite build",
    "preview": "vite preview",
    "typecheck": "tsc --noEmit",
    "lint": "eslint . && prettier --check .",
    "format": "prettier --write .",
    "test": "vitest run",
    "test:watch": "vitest",
    "client": "bash ../../scripts/ui-client.sh generate",
    "client:check": "bash ../../scripts/ui-client.sh check"
  },
  "dependencies": {
    "@tanstack/react-query": "5.90.12",
    "@tanstack/react-router": "1.133.15",
    "openapi-fetch": "0.14.1",
    "react": "19.2.0",
    "react-dom": "19.2.0"
  },
  "devDependencies": {
    "@eslint/js": "9.38.0",
    "@testing-library/dom": "10.4.1",
    "@testing-library/jest-dom": "6.9.1",
    "@testing-library/react": "16.3.0",
    "@testing-library/user-event": "14.6.1",
    "@types/react": "19.2.2",
    "@types/react-dom": "19.2.1",
    "@vitejs/plugin-react": "5.0.4",
    "eslint": "9.38.0",
    "eslint-plugin-react-hooks": "6.1.1",
    "jsdom": "27.0.0",
    "msw": "2.12.4",
    "openapi-typescript": "7.9.1",
    "prettier": "3.6.2",
    "typescript": "5.9.3",
    "typescript-eslint": "8.46.2",
    "vite": "7.1.12",
    "vitest": "3.2.4"
  }
}
```

Create `ui/web/tsconfig.json`:

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "lib": ["ES2022", "DOM", "DOM.Iterable", "WebWorker"],
    "module": "ESNext",
    "moduleResolution": "bundler",
    "jsx": "react-jsx",
    "types": ["vite/client"],
    "strict": true,
    "noUncheckedIndexedAccess": true,
    "exactOptionalPropertyTypes": true,
    "noUnusedLocals": true,
    "noUnusedParameters": true,
    "noFallthroughCasesInSwitch": true,
    "verbatimModuleSyntax": true,
    "isolatedModules": true,
    "skipLibCheck": true,
    "noEmit": true,
    "baseUrl": ".",
    "paths": { "@/*": ["./src/*"] }
  },
  "include": ["src", "test", "vite.config.ts", "vitest.config.ts", "eslint.config.js"]
}
```

`noUncheckedIndexedAccess` is on deliberately: the API's `details` array and every `items[i]` are
exactly the places a `undefined` slips through, and the tag editor indexes by position.

Create `ui/web/vite.config.ts`:

```ts
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react()],
  resolve: { alias: { '@': new URL('./src', import.meta.url).pathname } },
  build: { target: 'es2022', sourcemap: true },
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      // Everything under /api goes to the local taldro-ui, which is the only thing that holds
      // the token. `changeOrigin: false` keeps the browser's Origin (http://localhost:5173)
      // intact, so TALDRO_UI_PUBLIC_ORIGIN=http://localhost:5173 makes the CSRF check bite in
      // development too rather than being a production-only surprise.
      '/api': { target: 'http://127.0.0.1:8091', changeOrigin: false },
    },
  },
})
```

Create `ui/web/vitest.config.ts`:

```ts
import { defineConfig, mergeConfig } from 'vitest/config'

import viteConfig from './vite.config'

export default mergeConfig(
  viteConfig,
  defineConfig({
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./test/setup.ts'],
      restoreMocks: true,
      include: ['src/**/*.test.{ts,tsx}', 'test/**/*.test.{ts,tsx}'],
    },
  }),
)
```

Create `ui/web/eslint.config.js`:

```js
import js from '@eslint/js'
import reactHooks from 'eslint-plugin-react-hooks'
import tseslint from 'typescript-eslint'

export default tseslint.config(
  { ignores: ['dist', 'src/api/schema.d.ts'] },
  js.configs.recommended,
  ...tseslint.configs.recommendedTypeChecked,
  reactHooks.configs['recommended-latest'],
  {
    languageOptions: {
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/no-floating-promises': 'error',
      // The design's central image simplification is that no object URL is ever created:
      // authenticated images are plain <img src>, previews are data: URLs. The CSP omits blob:
      // from img-src so a reintroduction fails at runtime; this makes it fail at lint time,
      // which is where a mistake is cheap.
      'no-restricted-properties': [
        'error',
        {
          object: 'URL',
          property: 'createObjectURL',
          message:
            'No object URLs. Authenticated images are <img src={image.thumb_url}> — the proxy injects the bearer. Previews are the data: URL the upload body was built from.',
        },
      ],
      // The token lives in the proxy's httpOnly cookie and must never reach page storage.
      'no-restricted-globals': [
        'error',
        { name: 'sessionStorage', message: 'No token, no server state in page storage.' },
      ],
    },
  },
  { files: ['**/*.test.{ts,tsx}', 'test/**'], rules: { '@typescript-eslint/no-non-null-assertion': 'off' } },
)
```

Create `ui/web/.prettierrc`:

```json
{ "semi": false, "singleQuote": true, "printWidth": 100, "trailingComma": "all" }
```

Create `ui/web/.gitignore`:

```gitignore
node_modules
dist
!dist/.gitkeep
coverage
.vite
playwright-report
test-results
```

Create `ui/web/dist/.gitkeep` (empty). `rust-embed`'s `#[folder]` must exist at compile time, and
`.gitkeep` is what makes the directory survive a clone.

Create `ui/web/index.html`:

```html
<!doctype html>
<html lang="en">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
    <meta name="color-scheme" content="light dark" />
    <title>taldro</title>
    <link rel="icon" href="data:," />
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

```bash
cd ui/web && npm install && cd ../..
```

Expected: `package-lock.json` written, `added N packages`. Commit the lockfile.

- [ ] **Step 6: `scripts/ui-client.sh` and the generated types**

Create `scripts/ui-client.sh`, a literal sibling of `scripts/app-client.sh`:

```bash
#!/usr/bin/env bash
# The committed TypeScript view of api/openapi.json (web spec section 3.1). That document is the
# only source of request and response types; ui/web/src/api/schema.d.ts is it in TypeScript.
#   scripts/ui-client.sh generate   regenerate in place            (mise run ui:client)
#   scripts/ui-client.sh check      regenerate and diff, no writes (mise run ui:client:check)
#
# `check` runs in the CI `ui` job, in the lefthook pre-push hook AND inside deploy/Dockerfile.ui,
# so a drifted file cannot be released even if someone pushes past the hook.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SPEC="$ROOT/api/openapi.json"
WEB="$ROOT/ui/web"
COMMITTED="$WEB/src/api/schema.d.ts"
LOCAL_BIN="$WEB/node_modules/.bin/openapi-typescript"

die() { printf 'ui-client: %s\n' "$*" >&2; exit 1; }

[ -f "$SPEC" ] || die "$SPEC is missing; run 'mise run api:openapi' and commit it"
[ -f "$WEB/package.json" ] || die "$WEB/package.json is missing"

# The pinned devDependency version, so a machine without node_modules generates the same output
# as one with it. node, not jq: jq is not pinned in .mise.toml and node is.
VERSION="$(node -e 'const p=require(process.argv[1]);process.stdout.write(p.devDependencies["openapi-typescript"]||"")' "$WEB/package.json")"
[ -n "$VERSION" ] || die "no openapi-typescript version in $WEB/package.json"

generate_into() { # out
  if [ -x "$LOCAL_BIN" ]; then
    "$LOCAL_BIN" "$SPEC" --output "$1" --root-types
  else
    npx --yes "openapi-typescript@$VERSION" "$SPEC" --output "$1" --root-types
  fi
}

case "${1:-}" in
  generate)
    mkdir -p "$(dirname "$COMMITTED")"
    generate_into "$COMMITTED"
    printf 'ui-client: regenerated %s (%s lines)\n' "${COMMITTED#"$ROOT"/}" "$(wc -l < "$COMMITTED")"
    ;;
  check)
    [ -f "$COMMITTED" ] || die "the committed schema is missing; run 'mise run ui:client'"
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT
    generate_into "$tmp/schema.d.ts"
    diff -u "$COMMITTED" "$tmp/schema.d.ts" \
      || die "the committed schema is stale: run 'mise run ui:client' and commit the result"
    printf 'ui-client: %s matches api/openapi.json\n' "${COMMITTED#"$ROOT"/}"
    ;;
  *) die "usage: ui-client.sh generate|check" ;;
esac
```

```bash
chmod +x scripts/ui-client.sh
scripts/ui-client.sh generate
scripts/ui-client.sh check
grep -c 'operationId\|: {' ui/web/src/api/schema.d.ts | head -1
node -e "const s=require('fs').readFileSync('ui/web/src/api/schema.d.ts','utf8');
  for (const k of ['ItemDto','ItemDetail','ItemsPage','CreateItem','UpdateItem','ImageWrite','InventorySummary','MemberDto','InviteDto','InvitePreview','LookupResponse','TrashEntry','UserDto','TokenDto','AuthResponse','RegisterResponse','ErrorBody','FieldError','Role'])
    if (!s.includes(k+':')) { console.error('missing schema: '+k); process.exit(1) }
  console.log('all 19 checked schema names present')"
```

Expected: the generate line, then `ui-client: ui/web/src/api/schema.d.ts matches api/openapi.json`,
then `all 19 checked schema names present`.

- [ ] **Step 7: `types.ts`, `errors.ts`, `client.ts`, `queryKeys.ts`**

Create `ui/web/src/api/types.ts` exactly as the README's *Shared interfaces* gives it.

Create `ui/web/src/api/errors.ts`:

```ts
import type { ErrorBody, FieldErrorDto } from './types'

export const ERROR_CODES = [
  'bad_request',
  'unauthorized',
  'invalid_credentials',
  'forbidden',
  'not_found',
  'email_taken',
  'tag_taken',
  'cycle',
  'last_owner',
  'not_trashed',
  'invite_expired',
  'payload_too_large',
  'unsupported_media_type',
  'validation_failed',
  'timeout',
  'unavailable',
  'internal',
] as const

export type ApiErrorCode = (typeof ERROR_CODES)[number]
export type ErrorCode = ApiErrorCode | 'network'

function isApiErrorCode(v: unknown): v is ApiErrorCode {
  return typeof v === 'string' && (ERROR_CODES as readonly string[]).includes(v)
}

export interface ApiErrorInit {
  status: number
  code: ErrorCode
  message: string
  detail?: unknown
  requestId?: string | null
  retryAfter?: number | null
}

/**
 * The one error shape the whole UI handles. Branch on `code`, never on `status`: 409 alone
 * covers email_taken, tag_taken, cycle, last_owner and not_trashed, and invite_expired is a 410.
 */
export class ApiError extends Error {
  readonly status: number
  readonly code: ErrorCode
  readonly detail: unknown
  readonly requestId: string | null
  readonly retryAfter: number | null

  constructor(init: ApiErrorInit) {
    super(init.message)
    this.name = 'ApiError'
    this.status = init.status
    this.code = init.code
    this.detail = init.detail ?? null
    this.requestId = init.requestId ?? null
    this.retryAfter = init.retryAfter ?? null
  }

  /** `details` as FieldError[] for a validation_failed, `[]` for anything else. */
  fieldErrors(): FieldErrorDto[] {
    if (this.code !== 'validation_failed' || !Array.isArray(this.detail)) return []
    return this.detail.filter(
      (d): d is FieldErrorDto =>
        typeof d === 'object' && d !== null && 'field' in d && 'message' in d,
    )
  }

  /** `details` as a record, for tag_taken / last_owner / not_found. `null` otherwise. */
  objectDetail(): Record<string, unknown> | null {
    if (typeof this.detail !== 'object' || this.detail === null || Array.isArray(this.detail)) {
      return null
    }
    return this.detail as Record<string, unknown>
  }
}

function retryAfterOf(res: Response): number | null {
  const raw = res.headers.get('retry-after')
  if (raw === null) return null
  const n = Number.parseInt(raw, 10)
  return Number.isFinite(n) ? n : null
}

/**
 * Builds an ApiError from a non-2xx response. `body` is whatever openapi-fetch parsed, which for
 * a 503 behind a proxy, or a 502 from an ingress, may not be the API envelope at all.
 */
export function fromResponse(body: unknown, res: Response): ApiError {
  const envelope = body as Partial<ErrorBody> | null | undefined
  const err = envelope?.error
  const code = isApiErrorCode(err?.code) ? err.code : fallbackCode(res.status)
  return new ApiError({
    status: res.status,
    code,
    message: err?.message ?? defaultMessage(code, res.status),
    detail: err?.details ?? null,
    requestId: err?.request_id ?? res.headers.get('x-request-id'),
    retryAfter: retryAfterOf(res),
  })
}

/** Only for a body the API did not write: an ingress 502, a 504, an HTML error page. */
function fallbackCode(status: number): ApiErrorCode {
  if (status === 401) return 'unauthorized'
  if (status === 403) return 'forbidden'
  if (status === 404) return 'not_found'
  if (status === 408 || status === 504) return 'timeout'
  if (status === 413) return 'payload_too_large'
  if (status === 415) return 'unsupported_media_type'
  if (status === 503 || status === 502) return 'unavailable'
  if (status >= 500) return 'internal'
  return 'bad_request'
}

function defaultMessage(code: ApiErrorCode, status: number): string {
  switch (code) {
    case 'unavailable':
      return 'taldro is busy. Try again in a moment.'
    case 'timeout':
      return 'That took too long.'
    case 'internal':
      return 'Something went wrong on the server.'
    default:
      return `The request failed (${status}).`
  }
}

/** Turns any thrown value into an ApiError. Never throws. */
export function toApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e
  const message =
    e instanceof Error ? e.message : typeof e === 'string' ? e : 'The network request failed.'
  return new ApiError({ status: 0, code: 'network', message })
}

/** Retry only what a retry can fix. Never a 4xx: the request is wrong, not the moment. */
export function isRetryable(e: ApiError): boolean {
  return (
    e.code === 'network' ||
    e.code === 'timeout' ||
    e.code === 'unavailable' ||
    e.code === 'internal'
  )
}
```

Create `ui/web/src/api/client.ts`:

```ts
import { QueryClient } from '@tanstack/react-query'
import createClient from 'openapi-fetch'

import { ApiError, fromResponse, isRetryable, toApiError } from './errors'
import type { paths } from './schema'

/**
 * Same-origin, always. The UI container proxies /api/v1/** and injects the bearer from the
 * sealed cookie, so nothing here ever touches a token and no base URL is ever configurable.
 */
export const api = createClient<paths>({ baseUrl: '/api/v1' })

type FetchLike = { data?: unknown; error?: unknown; response: Response }

/** Awaits a call, returns `data` on 2xx, throws an ApiError otherwise. */
export async function unwrap<T extends FetchLike>(
  p: Promise<T>,
): Promise<NonNullable<T['data']>> {
  let r: T
  try {
    r = await p
  } catch (e) {
    throw toApiError(e)
  }
  if (!r.response.ok) throw fromResponse(r.error ?? r.data, r.response)
  return r.data as NonNullable<T['data']>
}

/** The same for a 204-returning call. */
export async function unwrapVoid(p: Promise<FetchLike>): Promise<void> {
  let r: FetchLike
  try {
    r = await p
  } catch (e) {
    throw toApiError(e)
  }
  if (!r.response.ok) throw fromResponse(r.error ?? r.data, r.response)
}

export function makeQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        // Item and inventory bodies are the source of truth for the next PATCH, so they are
        // never served stale to a form. Screens that want caching invalidate explicitly.
        staleTime: 0,
        refetchOnWindowFocus: false,
        retry: (attempt, error) => attempt < 2 && isRetryable(toApiError(error)),
        retryDelay: (attempt, error) => {
          const e = toApiError(error)
          // The API's 503 always carries Retry-After: 1 (API spec section 11). Honour it
          // rather than guessing, so a busy server is not hammered by a backoff of our own.
          if (e.retryAfter !== null) return e.retryAfter * 1000
          return Math.min(1000 * 2 ** attempt, 8000)
        },
      },
      mutations: {
        // Never. Every mutation here is non-idempotent: a replayed POST /items creates two
        // items, and a replayed DELETE deletes the wrong thing after a restore.
        retry: false,
      },
    },
  })
}

export { ApiError }
```

Create `ui/web/src/api/queryKeys.ts`:

```ts
import type { QueryClient } from '@tanstack/react-query'

export const qk = {
  me: () => ['me'] as const,
  tokens: () => ['tokens'] as const,
  inventories: () => ['inventories'] as const,
  inventory: (inv: string) => ['inventory', inv] as const,
  items: (inv: string, parent: string, q: string) => ['items', inv, parent, q] as const,
  item: (inv: string, id: string) => ['item', inv, id] as const,
  /**
   * Deliberately the same tuple `items(inv, id, '')` produces: the item detail's children strip
   * and the item list at that parent are the same server query, so invalidating one invalidates
   * the other and a move can never leave two views disagreeing.
   */
  children: (inv: string, id: string) => ['items', inv, id, ''] as const,
  trash: (inv: string) => ['trash', inv] as const,
  members: (inv: string) => ['members', inv] as const,
  invites: (inv: string) => ['invites', inv] as const,
  invitePreview: (code: string) => ['invitePreview', code] as const,
  lookup: (inv: string | null, tag: string) => ['lookup', inv ?? '*', tag] as const,
}

/** Everything a write inside one inventory can have made stale, in one call. */
export async function invalidateInventory(qc: QueryClient, inv: string): Promise<void> {
  await Promise.all([
    qc.invalidateQueries({ queryKey: ['items', inv] }),
    qc.invalidateQueries({ queryKey: ['item', inv] }),
    qc.invalidateQueries({ queryKey: qk.trash(inv) }),
    qc.invalidateQueries({ queryKey: qk.inventory(inv) }),
    qc.invalidateQueries({ queryKey: qk.inventories() }),
  ])
}
```

- [ ] **Step 8: The test kit**

Create `ui/web/test/fixtures.ts`:

```ts
import type { ErrorBody, InventorySummary, UserDto } from '@/api/types'

export const user: UserDto = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'seed@taldro.test',
  display_name: 'Seed Owner',
  created_at: '2026-01-01T00:00:00Z',
}

export const inventory: InventorySummary = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 3,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-02T00:00:00Z',
}

export function envelope(
  code: string,
  message: string,
  details: unknown = null,
): ErrorBody {
  return { error: { code, message, details, request_id: 'req-test' } } as ErrorBody
}
```

Create `ui/web/test/handlers.ts`. Later tasks append to `handlers`; nothing is ever removed.

```ts
import { HttpResponse, http } from 'msw'

import { inventory, user } from './fixtures'

const base = 'http://localhost/api/v1'

/** The signed-in happy path. A test that wants another answer calls `server.use(...)`. */
export const handlers = [
  http.get(`${base}/me`, () => HttpResponse.json(user)),
  http.post(`${base}/auth/login`, () => HttpResponse.json({ user })),
  http.post(`${base}/auth/logout`, () => new HttpResponse(null, { status: 204 })),
  http.get(`${base}/inventories`, () => HttpResponse.json([inventory])),
]

export { base }
```

Note the login response has no `token`: the proxy strips it, so the browser never sees one and the
handlers must not pretend otherwise.

Create `ui/web/test/server.ts`:

```ts
import { setupServer } from 'msw/node'

import { handlers } from './handlers'

export const server = setupServer(...handlers)
```

Create `ui/web/test/setup.ts`:

```ts
import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll } from 'vitest'

import { server } from './server'

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  server.resetHandlers()
  cleanup()
})
afterAll(() => server.close())
```

`onUnhandledRequest: 'error'` is deliberate: a screen that reaches an endpoint nobody stubbed is a
screen calling something it should not, and that should fail loudly rather than hang.

- [ ] **Step 9: Failing web tests**

Create `ui/web/src/api/errors.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { ApiError, ERROR_CODES, fromResponse, isRetryable, toApiError } from './errors'

function res(status: number, headers: Record<string, string> = {}): Response {
  return new Response(null, { status, headers })
}

function envelope(code: string, details: unknown = null) {
  return { error: { code, message: `m-${code}`, details, request_id: 'req-1' } }
}

describe('fromResponse', () => {
  it.each(ERROR_CODES)('keeps the API code %s verbatim', (code) => {
    // Every one of the 17 codes of API spec section 11, so a renamed or dropped code fails here.
    const e = fromResponse(envelope(code), res(400))
    expect(e.code).toBe(code)
    expect(e.message).toBe(`m-${code}`)
    expect(e.requestId).toBe('req-1')
  })

  it('binds validation_failed details to fieldErrors', () => {
    const details = [
      { field: 'name', message: 'must not be empty' },
      { field: 'tags[1]', message: 'too long' },
      { field: 'properties.colour', message: 'too long' },
    ]
    const e = fromResponse(envelope('validation_failed', details), res(422))
    expect(e.fieldErrors()).toEqual(details)
    expect(e.objectDetail()).toBeNull()
  })

  it('exposes tag_taken details as an object', () => {
    const e = fromResponse(envelope('tag_taken', { tag: 'abc', item_id: 'i1' }), res(409))
    expect(e.objectDetail()).toEqual({ tag: 'abc', item_id: 'i1' })
    expect(e.fieldErrors()).toEqual([])
  })

  it('reads Retry-After from a 503', () => {
    const e = fromResponse(envelope('unavailable'), res(503, { 'retry-after': '1' }))
    expect(e.retryAfter).toBe(1)
    expect(isRetryable(e)).toBe(true)
  })

  it('falls back sanely when the body is not the API envelope', () => {
    // An ingress 502 answers HTML, and openapi-fetch hands us whatever it managed to parse.
    const e = fromResponse('<html>Bad Gateway</html>', res(502, { 'x-request-id': 'edge-9' }))
    expect(e.code).toBe('unavailable')
    expect(e.requestId).toBe('edge-9')
    expect(e.message).toContain('busy')
  })

  it('does not invent a code the UI cannot branch on', () => {
    const e = fromResponse({ error: { code: 'teapot', message: 'no', details: null, request_id: 'r' } }, res(418))
    expect(ERROR_CODES).toContain(e.code)
  })
})

describe('toApiError', () => {
  it('turns a transport failure into code network with status 0', () => {
    const e = toApiError(new TypeError('Failed to fetch'))
    expect(e.code).toBe('network')
    expect(e.status).toBe(0)
    expect(isRetryable(e)).toBe(true)
  })

  it('passes an ApiError through unchanged', () => {
    const original = new ApiError({ status: 404, code: 'not_found', message: 'nope' })
    expect(toApiError(original)).toBe(original)
  })
})

describe('isRetryable', () => {
  it('is false for every 4xx code', () => {
    for (const code of [
      'bad_request', 'unauthorized', 'invalid_credentials', 'forbidden', 'not_found',
      'email_taken', 'tag_taken', 'cycle', 'last_owner', 'not_trashed', 'invite_expired',
      'payload_too_large', 'unsupported_media_type', 'validation_failed',
    ] as const) {
      expect(isRetryable(new ApiError({ status: 400, code, message: '' }))).toBe(false)
    }
  })
})
```

Create `ui/web/src/auth/SignInPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { SignInPage } from '@/auth/SignInPage'
import { base } from '../../test/handlers'
import { envelope } from '../../test/fixtures'
import { server } from '../../test/server'

function wrap(node: ReactNode) {
  return render(<QueryClientProvider client={makeQueryClient()}>{node}</QueryClientProvider>)
}

describe('SignInPage', () => {
  it('sends email, password, a token name and remember, and calls onSignedIn', async () => {
    const seen: unknown[] = []
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/login`, async ({ request }) => {
        urls.push(request.url)
        seen.push(await request.json())
        return HttpResponse.json({ user: { id: 'u', email: 'a@b.c', display_name: 'A', created_at: '2026-01-01T00:00:00Z' } })
      }),
    )
    const onSignedIn = vi.fn()
    wrap(<SignInPage onSignedIn={onSignedIn} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(seen[0]).toMatchObject({ email: 'a@b.c', password: 'hunter2hunter2' })
    expect((seen[0] as { token_name: string }).token_name.length).toBeGreaterThan(0)
    // "Stay signed in" is checked by default, so no remember parameter is sent.
    expect(urls[0]).not.toContain('remember=0')
    expect(onSignedIn).toHaveBeenCalledTimes(1)
  })

  it('sends remember=0 when the box is unchecked', async () => {
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/login`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ user: { id: 'u', email: 'a@b.c', display_name: 'A', created_at: '2026-01-01T00:00:00Z' } })
      }),
    )
    wrap(<SignInPage onSignedIn={() => {}} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByLabelText(/stay signed in/i))
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(urls[0]).toContain('remember=0')
  })

  it('shows the API message on invalid_credentials and keeps the form', async () => {
    server.use(
      http.post(`${base}/auth/login`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'Email or password is wrong.'), {
          status: 401,
        }),
      ),
    )
    wrap(<SignInPage onSignedIn={() => {}} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'wrong')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is wrong.')
    expect(screen.getByLabelText(/email/i)).toHaveValue('a@b.c')
  })

  it('binds a validation_failed field error to its input', async () => {
    server.use(
      http.post(`${base}/auth/login`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'token_name', message: 'must be 1 to 100 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    wrap(<SignInPage onSignedIn={() => {}} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    const name = await screen.findByLabelText(/this device/i)
    expect(name).toHaveAttribute('aria-invalid', 'true')
    expect(await screen.findByText(/must be 1 to 100 characters/)).toBeInTheDocument()
  })
})
```

Create `ui/web/src/auth/useSession.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { defaultTokenName, useSession } from '@/auth/useSession'
import { base } from '../../test/handlers'
import { envelope, user } from '../../test/fixtures'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useSession', () => {
  it('resolves to the user when GET /me answers 200', async () => {
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual(user)
  })

  it('resolves to null on a 401 rather than erroring', async () => {
    // A 401 is the only way the SPA learns it is signed out. There is no /session endpoint, and
    // an error state here would render a banner on the sign-in page.
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
      ),
    )
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toBeNull()
  })

  it('surfaces a real failure as an error', async () => {
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isError).toBe(true), { timeout: 10_000 })
    expect(result.current.error?.code).toBe('internal')
  }, 15_000)
})

describe('defaultTokenName', () => {
  it('names the browser and platform', () => {
    const n = defaultTokenName(
      'Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0',
    )
    expect(n).toBe('Firefox on Linux')
  })

  it('never returns an empty name and never exceeds 100 characters', () => {
    // The API bounds token_name at 1..=100 and 422s outside it, so this can never be empty.
    expect(defaultTokenName('')).not.toBe('')
    expect(defaultTokenName('x'.repeat(500)).length).toBeLessThanOrEqual(100)
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -15
```

Expected: failures resolving `@/auth/SignInPage` and `@/auth/useSession`. That is the expected
failure.

- [ ] **Step 10: `useSession`, the components, the shell, the router**

Create `ui/web/src/auth/useSession.ts`:

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import { ApiError, toApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { AuthResponseNoToken, UserDto } from '@/api/types'

/** `null` means signed out. A 401 resolves; anything else throws. */
export function useSession(): UseQueryResult<UserDto | null, ApiError> {
  return useQuery<UserDto | null, ApiError>({
    queryKey: qk.me(),
    queryFn: async () => {
      try {
        return await unwrap(api.GET('/me'))
      } catch (e) {
        const err = toApiError(e)
        if (err.code === 'unauthorized') return null
        throw err
      }
    },
    // Signed-out is a legitimate answer, not a failure to retry into.
    retry: (attempt, error) => attempt < 2 && error.code !== 'unauthorized',
  })
}

export interface SignInInput {
  email: string
  password: string
  tokenName: string
  remember: boolean
}

export function useSignIn(): UseMutationResult<AuthResponseNoToken, ApiError, SignInInput> {
  const qc = useQueryClient()
  return useMutation<AuthResponseNoToken, ApiError, SignInInput>({
    mutationFn: async ({ email, password, tokenName, remember }) =>
      unwrap(
        api.POST('/auth/login', {
          body: { email, password, token_name: tokenName },
          // The proxy strips this before forwarding; the API has never heard of it. `0` means
          // a tab-lifetime cookie instead of the configured 30 days.
          params: remember ? {} : { query: { remember: '0' } },
        }),
      ) as Promise<AuthResponseNoToken>,
    onSuccess: async (data) => {
      // The proxy removed `token`; `user` is the rest of the body and is exactly what /me
      // would answer, so seed the cache with it instead of paying a round trip.
      qc.setQueryData(qk.me(), data.user)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useSignOut(): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: async () => unwrapVoid(api.POST('/auth/logout', {})),
    // Whatever happened upstream, the proxy cleared the cookie. Anything still in the cache
    // belongs to a session that no longer exists.
    onSettled: () => {
      qc.clear()
      qc.setQueryData(qk.me(), null)
    },
  })
}

const BROWSERS: [RegExp, string][] = [
  [/Firefox\/[\d.]+/, 'Firefox'],
  [/Edg\/[\d.]+/, 'Edge'],
  [/OPR\/[\d.]+/, 'Opera'],
  [/Chrome\/[\d.]+/, 'Chrome'],
  [/Version\/[\d.]+.*Safari/, 'Safari'],
]

const PLATFORMS: [RegExp, string][] = [
  [/Android/, 'Android'],
  [/iPhone|iPad|iPod/, 'iOS'],
  [/Mac OS X/, 'macOS'],
  [/Windows/, 'Windows'],
  [/Linux/, 'Linux'],
]

/**
 * The name the API stores for this device's token, shown on /account/tokens. The API bounds it
 * at 1 to 100 characters and 422s outside that, so this never returns an empty string and
 * always truncates.
 */
export function defaultTokenName(ua: string = navigator.userAgent): string {
  const browser = BROWSERS.find(([re]) => re.test(ua))?.[1]
  const platform = PLATFORMS.find(([re]) => re.test(ua))?.[1]
  const name =
    browser && platform ? `${browser} on ${platform}` : (browser ?? platform ?? 'Web browser')
  return name.slice(0, 100)
}
```

Create `ui/web/src/components/FieldErrors.tsx`:

```tsx
import { useMemo } from 'react'

import { toApiError } from '@/api/errors'

/** field path -> message, from a validation_failed. Empty for anything else. */
export function useFieldErrors(error: unknown): Map<string, string> {
  return useMemo(() => {
    if (error === null || error === undefined) return new Map<string, string>()
    const map = new Map<string, string>()
    for (const fe of toApiError(error).fieldErrors()) {
      // The API lists every failing field, not only the first, and may list one twice; the
      // first message is the one shown.
      if (!map.has(fe.field)) map.set(fe.field, fe.message)
    }
    return map
  }, [error])
}

export function fieldId(field: string): string {
  // `tags[1]` and `properties.colour` are valid API field paths and invalid id characters.
  return `err-${field.replace(/[^a-zA-Z0-9]+/g, '-')}`
}

export function FieldError({ errors, field }: { errors: Map<string, string>; field: string }) {
  const message = errors.get(field)
  if (message === undefined) return null
  return (
    <p className="fieldError" id={fieldId(field)}>
      {message}
    </p>
  )
}

/** The aria wiring for one input. Spread it onto the control. */
export function fieldAria(
  errors: Map<string, string>,
  field: string,
): { 'aria-invalid'?: 'true'; 'aria-describedby'?: string } {
  if (!errors.has(field)) return {}
  return { 'aria-invalid': 'true', 'aria-describedby': fieldId(field) }
}
```

Create `ui/web/src/components/ErrorBanner.tsx`:

```tsx
import { toApiError } from '@/api/errors'

/**
 * The form-level and page-level error surface. `request_id` is always shown: it is the only
 * string that ties a visible failure to `x-request-id` in the pod log.
 */
export function ErrorBanner({
  error,
  onRetry,
  className,
}: {
  error: unknown
  onRetry?: () => void
  className?: string
}) {
  if (error === null || error === undefined) return null
  const e = toApiError(error)
  const retryable = onRetry !== undefined
  return (
    <div className={className ?? 'banner'} role="alert">
      <p className="bannerMessage">{e.message}</p>
      {e.code === 'unavailable' && e.retryAfter !== null ? (
        <p className="bannerHint">Try again in {e.retryAfter}s.</p>
      ) : null}
      {retryable ? (
        <button type="button" onClick={onRetry}>
          Retry
        </button>
      ) : null}
      {e.requestId !== null ? (
        <p className="bannerId">
          <code>{e.requestId}</code>
        </p>
      ) : null}
    </div>
  )
}
```

Create `ui/web/src/components/Toasts.tsx`:

```tsx
import { createContext, useCallback, useContext, useMemo, useState } from 'react'
import type { ReactNode } from 'react'

interface Toast {
  id: number
  message: string
  tone: 'info' | 'error'
}

const Ctx = createContext<((message: string, tone?: 'info' | 'error') => void) | null>(null)

let nextId = 0

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([])

  const push = useCallback((message: string, tone: 'info' | 'error' = 'info') => {
    const id = nextId++
    setToasts((t) => [...t, { id, message, tone }])
    window.setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 6000)
  }, [])

  const value = useMemo(() => push, [push])

  return (
    <Ctx.Provider value={value}>
      {children}
      {/* Exactly one polite live region for the whole app. Two would interleave announcements. */}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => (
          <p key={t.id} className={t.tone === 'error' ? 'toast toastError' : 'toast'}>
            {t.message}
          </p>
        ))}
      </div>
    </Ctx.Provider>
  )
}

export function useToast(): (message: string, tone?: 'info' | 'error') => void {
  const ctx = useContext(Ctx)
  if (ctx === null) throw new Error('useToast outside a ToastProvider')
  return ctx
}
```

Create `ui/web/src/auth/SignInPage.tsx`:

```tsx
import { useState } from 'react'

import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

import { defaultTokenName, useSignIn } from './useSession'

export function SignInPage({ onSignedIn }: { onSignedIn: () => void }) {
  const signIn = useSignIn()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [tokenName, setTokenName] = useState(() => defaultTokenName())
  const [remember, setRemember] = useState(true)
  const errors = useFieldErrors(signIn.error)
  // A field error belongs on its input; anything else belongs in the banner.
  const banner = signIn.error !== null && errors.size === 0 ? signIn.error : null

  return (
    <main className="card">
      <h1>Sign in to taldro</h1>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          signIn.mutate({ email, password, tokenName, remember }, { onSuccess: onSignedIn })
        }}
        noValidate
      >
        <ErrorBanner error={banner} />

        <label htmlFor="email">Email</label>
        <input
          id="email"
          name="email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          {...fieldAria(errors, 'email')}
        />
        <FieldError errors={errors} field="email" />

        <label htmlFor="password">Password</label>
        <input
          id="password"
          name="password"
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          {...fieldAria(errors, 'password')}
        />
        <FieldError errors={errors} field="password" />

        <label htmlFor="tokenName">Name for this device</label>
        <input
          id="tokenName"
          name="token_name"
          type="text"
          maxLength={100}
          value={tokenName}
          onChange={(e) => setTokenName(e.target.value)}
          {...fieldAria(errors, 'token_name')}
        />
        <FieldError errors={errors} field="token_name" />
        <p className="hint">Shown on your Sessions page, so you can sign this browser out later.</p>

        <label className="checkbox">
          <input
            type="checkbox"
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />
          Stay signed in for 30 days
        </label>

        <button type="submit" disabled={signIn.isPending}>
          {signIn.isPending ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </main>
  )
}
```

Create `ui/web/src/router.tsx`, `App.tsx` and `main.tsx`. The router is code-defined; task 3 adds
`/register` and `/invite/$code`, and task 4 the whole signed-in tree.

```tsx
// src/router.tsx
import {
  createRootRoute,
  createRoute,
  createRouter,
  redirect,
  useNavigate,
} from '@tanstack/react-router'

import { SignInPage } from '@/auth/SignInPage'
import { App } from '@/App'

const rootRoute = createRootRoute({ component: App })

const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  // Task 4 replaces this with the inventories screen.
  beforeLoad: () => {
    throw redirect({ to: '/signin' })
  },
})

const signInRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/signin',
  validateSearch: (search: Record<string, unknown>): { next?: string } =>
    typeof search.next === 'string' ? { next: search.next } : {},
  component: function SignIn() {
    const navigate = useNavigate()
    const { next } = signInRoute.useSearch()
    return (
      <SignInPage
        onSignedIn={() => {
          // A deep link survives the sign-in hop, which is what makes an emailed or pasted
          // link to a specific item work for a signed-out reader.
          void navigate({ to: next ?? '/', replace: true })
        }}
      />
    )
  },
})

export const routeTree = rootRoute.addChildren([indexRoute, signInRoute])

export const router = createRouter({ routeTree, defaultPreload: false })

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
}
```

```tsx
// src/App.tsx
import { Outlet } from '@tanstack/react-router'

import { ToastProvider } from '@/components/Toasts'

export function App() {
  return (
    <ToastProvider>
      {/* The first focusable node on every page. Task 4's shell provides #main. */}
      <a className="skip" href="#main">
        Skip to content
      </a>
      <Outlet />
    </ToastProvider>
  )
}
```

```tsx
// src/main.tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

import { makeQueryClient } from '@/api/client'
import { router } from '@/router'

import '@/styles/reset.css'
import '@/styles/tokens.css'

const root = document.getElementById('root')
if (root === null) throw new Error('#root is missing from index.html')

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={makeQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
```

Create `ui/web/src/styles/tokens.css` and `reset.css`. Every colour is a token defined once in
light and once under `prefers-color-scheme: dark`; task 4 builds the shell on these and task 12
audits the contrast.

```css
/* src/styles/tokens.css */
:root {
  color-scheme: light dark;
  --bg: #fbfaf8;
  --surface: #ffffff;
  --line: #d9d4cc;
  --text: #1c1a17;
  --muted: #5d574e;
  --accent: #a7472c;
  --accent-text: #ffffff;
  --danger: #9b2226;
  --ok: #2d6a4f;
  --radius: 0.375rem;
  --gap: 0.75rem;
  --focus: 2px solid var(--accent);
}
@media (prefers-color-scheme: dark) {
  :root {
    --bg: #17150f;
    --surface: #201d17;
    --line: #3a352c;
    --text: #f3efe7;
    --muted: #b3ab9d;
    --accent: #e4805f;
    --accent-text: #17150f;
    --danger: #f08a8a;
    --ok: #7fc4a0;
  }
}
```

```css
/* src/styles/reset.css */
*, *::before, *::after { box-sizing: border-box }
body { margin: 0; background: var(--bg); color: var(--text);
       font: 1rem/1.5 system-ui, -apple-system, "Segoe UI", sans-serif }
/* Never below 16px for an input: iOS Safari zooms a focused field under it. */
input, select, textarea, button { font: inherit; font-size: max(1rem, 16px) }
:focus-visible { outline: var(--focus); outline-offset: 2px }
.skip { position: absolute; left: -9999px }
.skip:focus { left: 0.5rem; top: 0.5rem; position: fixed; z-index: 10;
              background: var(--surface); padding: 0.5rem 0.75rem; border-radius: var(--radius) }
button, [role="button"], a { min-height: 44px; min-width: 44px }
.fieldError { color: var(--danger); margin: 0.25rem 0 0 }
.banner { border: 1px solid var(--danger); border-radius: var(--radius); padding: var(--gap) }
.bannerId { color: var(--muted); font-size: 0.8125rem }
.toasts { position: fixed; inset-block-end: 1rem; inset-inline: 1rem; display: grid; gap: 0.5rem }
.toast { background: var(--surface); border: 1px solid var(--line);
         border-radius: var(--radius); padding: 0.5rem 0.75rem; margin: 0 }
.toastError { border-color: var(--danger) }
@media (prefers-reduced-motion: no-preference) {
  .toast { animation: fade 150ms ease-out }
  @keyframes fade { from { opacity: 0 } to { opacity: 1 } }
}
```

- [ ] **Step 11: Run everything until green**

```bash
cd ui/web
npm run lint
npm run typecheck
npm run test
npm run build
cd ../server
cargo nextest run
```

Expected: eslint and prettier silent; `tsc --noEmit` silent; vitest `Test Files N passed`; the
Vite build writing `dist/index.html` plus hashed assets; nextest `Summary [ … ] 43 tests run: 43
passed`. The Rust suite must be run **after** `npm run build`: `rust-embed` reads `ui/web/dist` at
compile time, and a stale or empty `dist` makes `serve` answer `bundle_missing`.

```bash
cd ../.. && git add ui scripts/ui-client.sh && git commit -m "feat(ui): SPA scaffold, generated types, cookie session, sign in and sign out"
```

- [ ] **Step 12: Wire the bundle into the image, CI and the chart**

Prepend the node stage to `deploy/Dockerfile.ui`, before the `chef` stage:

```dockerfile
FROM node:22.23.2-bookworm-slim@sha256:9dfc0a4dc0d25c72c86dfb6ab6a0fcd2c1cbfbcc0f5ca1e7dfa78e1e4f5f0a4b AS web
WORKDIR /w
# Its own layer: a dependency change is the only thing that should invalidate the install.
COPY ui/web/package.json ui/web/package-lock.json ./
RUN npm ci
# The contract, copied to the path scripts/ui-client.sh expects relative to the repository root.
COPY api/openapi.json /api/openapi.json
COPY scripts/ui-client.sh /scripts/ui-client.sh
COPY ui/web/ ./
# The freshness check runs INSIDE the build, not only in CI: a drifted schema cannot be released
# even by someone who pushed past the hook and past a red job.
RUN bash /scripts/ui-client.sh check 2>/dev/null || \
    (cd / && node_modules_hint=1 bash -c 'echo "schema.d.ts is stale; run mise run ui:client" >&2; exit 1')
RUN npm run build
```

The `ui-client.sh check` invocation above resolves `ROOT` from the script's own location, which
inside this stage is `/`, so `api/openapi.json` and `ui/web/` must sit at `/api/` and `/w`. Simplify
by giving the stage the repository shape instead — replace the stage body with:

```dockerfile
FROM node:22.23.2-bookworm-slim@sha256:9dfc0a4dc0d25c72c86dfb6ab6a0fcd2c1cbfbcc0f5ca1e7dfa78e1e4f5f0a4b AS web
WORKDIR /repo
COPY ui/web/package.json ui/web/package-lock.json ui/web/
RUN cd ui/web && npm ci
COPY api/openapi.json api/openapi.json
COPY scripts/ui-client.sh scripts/ui-client.sh
COPY ui/web/ ui/web/
# The freshness gate, inside the build: a drifted schema.d.ts cannot be released even by someone
# who pushed past the pre-push hook and merged past a red CI job.
RUN bash scripts/ui-client.sh check
RUN cd ui/web && npm run build
```

and add to the `builder` stage, immediately before `RUN cargo build`:

```dockerfile
COPY --from=web /repo/ui/web/dist /web/dist
```

`#[folder = "../web/dist"]` resolves against `CARGO_MANIFEST_DIR`, which is `/app` in this stage
and `ui/server` locally, so `/web/dist` is the one path that works in both.

Insert the node steps into the CI `ui` job, in place of the `# Task 2 inserts here` comment:

```yaml
      - uses: actions/setup-node@a0853c24544627f65ddf259abe73b1d18a591444 # v5.0.0
        with:
          node-version: "22"
          cache: npm
          cache-dependency-path: ui/web/package-lock.json
      - name: Install web dependencies
        working-directory: ui/web
        run: npm ci
      - name: Generated types are fresh
        run: scripts/ui-client.sh check
      - name: Lint, typecheck, test and build the SPA
        working-directory: ui/web
        run: |
          npm run lint
          npm run typecheck
          npm run test
          npm run build
```

Add the `.mise.toml` tasks and extend the existing three:

```toml
[tasks."ui:client"]
description = "Regenerate ui/web/src/api/schema.d.ts from api/openapi.json"
run = "scripts/ui-client.sh generate"

[tasks."ui:client:check"]
description = "Fail when the committed schema has drifted from api/openapi.json"
run = "scripts/ui-client.sh check"

[tasks."ui:web"]
description = "Install and build the SPA bundle into ui/web/dist"
dir = "ui/web"
run = ["npm ci", "npm run build"]
```

and rewrite `ui:lint`, `ui:test` and `ui:check` so the web half runs and, crucially, so the bundle
is built before the Rust half:

```toml
[tasks."ui:lint"]
description = "eslint, prettier, tsc, cargo fmt, clippy, deny"
run = [
  "cd ui/web && npm run lint",
  "cd ui/web && npm run typecheck",
  "cd ui/server && cargo fmt --check",
  "cd ui/server && cargo clippy --all-targets -- -D warnings",
  "cd ui/server && cargo deny --config ../../deny.toml check",
]

[tasks."ui:test"]
run = ["cd ui/web && npm run test", "cd ui/server && cargo nextest run"]

# One list, in order, because the order matters: rust-embed reads ui/web/dist at COMPILE time,
# so the bundle has to exist before cargo touches the crate. `depends` would let mise run these
# in parallel and the Rust half would embed whatever dist held last.
[tasks."ui:check"]
description = "The whole CI ui job, in order"
run = [
  "scripts/ui-client.sh check",
  "cd ui/web && npm run lint && npm run typecheck && npm run test && npm run build",
  "cd ui/server && cargo fmt --check && cargo clippy --all-targets -- -D warnings",
  "cd ui/server && cargo deny --config ../../deny.toml check && cargo nextest run",
]
```

Add the lefthook pre-push job, after `app-client-fresh`:

```yaml
    - name: ui-client-fresh
      glob: "{api/openapi.json,ui/web/**}"
      run: scripts/ui-client.sh check
```

Add the Renovate rule, after the "rust crates" rule, so Friday mornings stay readable:

```json
    {
      "description": "Group npm minor and patch bumps into one PR, mirroring the rust crates rule",
      "matchManagers": ["npm"],
      "matchUpdateTypes": ["minor", "patch"],
      "groupName": "web dependencies"
    }
```

Finally, add the two cookie settings to `ui-deployment.yaml`'s `env:`, replacing the task 1
comment:

```yaml
            - name: TALDRO_UI_COOKIE_TTL_DAYS
              value: {{ .Values.ui.config.cookieTtlDays | int64 | quote }}
            - name: TALDRO_UI_COOKIE_KEY
              valueFrom:
                secretKeyRef:
                  name: {{ include "taldro.secretName" . }}
                  key: TALDRO_UI_COOKIE_KEY
```

and assert it in `scripts/chart-lint.sh`, beside the existing `want_secret_ref`:

```bash
  # The one place the render says where the UI reads its AEAD key from. Without it the pod
  # sits in CreateContainerConfigError and ArgoCD reports the app Progressing for ever.
  block=$(grep -E -A4 '^ {12}- name: TALDRO_UI_COOKIE_KEY$' "$tmp/$env.ui-deployment.yaml") || true
  grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: TALDRO_UI_COOKIE_KEY$' <<<"$block" \
    || { echo "chart-lint: the UI Deployment in the $env render does not read TALDRO_UI_COOKIE_KEY from the $name Secret" >&2; exit 1; }
```

Regenerate the goldens? **No** — and confirming that is part of the gate. The `ui.enabled=false`
render must be unchanged by every edit in this step, because all of them are inside the
`{{- if .Values.ui.enabled }}` guard. If `mise run chart:lint` reports a golden diff, something
landed outside the guard.

```bash
mise run chart:lint
mise run --skip-tools workflows:lint
git add deploy .github .mise.toml lefthook.yml renovate.json scripts
git commit -m "ci: build the SPA into the ui image, run it in CI, read the cookie key from the Secret"
```

- [ ] **Step 13: Gate**

```bash
mise run ui:check
mise run chart:lint
docker build -f deploy/Dockerfile.ui -t taldro-ui:gate --build-arg TALDRO_VERSION=v0.0.0-gate .
docker run --rm taldro-ui:gate --version
```

Then prove the freshness gate bites, because a gate nobody has seen fail is not a gate:

```bash
printf '\n// drift\n' >> ui/web/src/api/schema.d.ts
docker build -f deploy/Dockerfile.ui -t taldro-ui:drift . ; echo "exit=$?"
git checkout ui/web/src/api/schema.d.ts
```

Expected: the build fails in the `web` stage with `ui-client: the committed schema is stale: run
'mise run ui:client' and commit the result` and a non-zero exit.

Open the PR, merge when green, and wait for staging. Then **in a browser on
`https://staging.ui.taldro.com`**:

1. The sign-in form renders.
2. Sign in with the staging seed owner (Bitwarden: "taldro staging seed owner").
3. In devtools → Console, run `document.cookie` → it must print `""`. **If it prints anything
   containing `__Host-taldro_session`, stop: the cookie is not `HttpOnly` and this task is not done.**
4. In devtools → Application → Cookies → `https://staging.ui.taldro.com`: one cookie
   `__Host-taldro_session`, with HttpOnly ✓, Secure ✓, SameSite `Strict`, Path `/`, Expires ≈ 30 days out,
   and a value that is opaque base64 and does **not** contain `tal_`.
5. In devtools → Network, the response to `GET /api/v1/me` is a 200 carrying the user, and the
   request carries **no** `Authorization` header — the browser never sends one; the proxy adds it.
6. Reload the page. Still signed in.
7. Check the response headers on the document: `Content-Security-Policy` present and matching
   `headers::CSP`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`,
   `Permissions-Policy: camera=(self)…`. No `Strict-Transport-Security` from this origin server
   (Traefik's is the one that arrives).
8. Console is clean — in particular, no CSP violation report. A violation here means an inline
   style or script slipped in.
9. Sign out. The cookie is gone and the sign-in form is back.

And the CSRF check, from a shell (this is the request a malicious page would make):

```bash
curl -sS -o /dev/null -w '%{http_code}\n' -X POST https://staging.ui.taldro.com/api/v1/inventories \
  -H 'content-type: application/json' -d '{"name":"x"}'
curl -sS -X POST https://staging.ui.taldro.com/api/v1/inventories \
  -H 'origin: https://evil.example' -H 'content-type: application/json' -d '{"name":"x"}'
```

Expected: `403`, then the envelope `{"error":{"code":"forbidden","message":"request origin not
allowed",…}}`. Paste all of it into the PR.

## Plan defects found

1. **The MSW login handler must not return a `token`.** The proxy strips it, so a fixture that
   includes one would let a component read `data.token` and pass its tests while failing in a
   browser. `test/handlers.ts` returns `{ user }` only, and `AuthResponseNoToken` in `types.ts`
   makes the missing field a type error rather than a runtime surprise.
2. **`rust-embed`'s `#[folder]` must exist at compile time**, so `ui/web/dist/.gitkeep` is
   committed and the repository `.gitignore` carries the `!` negation task 1 added. The
   `debug-embed` feature is enabled so a debug build and a release container behave identically;
   without it `rust-embed` reads from disk in debug builds and `cargo nextest run` would test
   different code from the one that ships.
3. **The bundle must be built before the Rust crate, everywhere.** `rust-embed` reads
   `ui/web/dist` at compile time. That ordering is why `ui:check` is a `run` list rather than a
   `depends` list (mise runs `depends` in parallel), why the CI job's node steps come first, and
   why the Dockerfile's `web` stage is a `COPY --from` into the builder rather than a parallel
   leg. Getting it wrong produces a container that serves a stale bundle with no error anywhere.
4. **A static auth route beside a wildcard makes a wrong method a 405, not a fall-through.**
   `GET /api/v1/auth/login` matches the static route (matchit prefers a literal segment) which
   only registers POST, so axum answers 405 instead of proxying. The API answers 405 for it too,
   so this is correct — but it is worth knowing, because the same shape applied to a route the
   API *does* serve on another method would make it unreachable.
