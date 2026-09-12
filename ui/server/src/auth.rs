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
        .map(|q| !q.split('&').any(|kv| kv == "remember=0"))
        .unwrap_or(true)
}

/// Removes `remember` from the query before forwarding. The API has never heard of it.
fn strip_remember(uri: &Uri) -> Uri {
    let path = uri.path();
    let kept: Vec<&str> = uri
        .query()
        .map(|q| {
            q.split('&')
                .filter(|kv| !kv.starts_with("remember="))
                .collect()
        })
        .unwrap_or_default();
    let raw = if kept.is_empty() {
        path.to_string()
    } else {
        format!("{path}?{}", kept.join("&"))
    };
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
    let jar = session::seal(
        jar,
        &Session {
            token,
            issued_at: now_unix(),
        },
        ttl,
    );

    let status = rparts.status;
    let mut res = Response::new(Body::from(stripped));
    *res.status_mut() = status;
    // Content-Length would be the upstream body's, which is now wrong by the length of the
    // token, so the whole header map is rebuilt rather than carried over.
    res.headers_mut().insert(
        header::CONTENT_TYPE,
        header::HeaderValue::from_static("application/json"),
    );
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
