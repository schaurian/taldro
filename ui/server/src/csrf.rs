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
    match req
        .headers()
        .get(header::ORIGIN)
        .and_then(|v| v.to_str().ok())
    {
        // Equality, never a prefix: `https://ui.example.evil.com` starts with the real origin.
        Some(o) if o == state.cfg.public_origin => next.run(req).await,
        Some(_) => UiError::forbidden("request origin not allowed").into_response(),
        None => UiError::forbidden("request origin missing").into_response(),
    }
}
