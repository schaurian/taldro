//! The operations a demo instance refuses (demo spec D7): ONE table, applied by ONE middleware
//! after routing, so a handler cannot forget it. Off demo the middleware passes everything on.

use axum::extract::{MatchedPath, Request, State};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};

use crate::AppState;
use crate::error::AppError;

/// Every operation a demo refuses (spec D7), as the router names it. Kept equal to real routes by
/// `every_blocked_operation_is_in_the_document`.
#[rustfmt::skip]
pub const BLOCKED: &[(&str, &str)] = &[
    ("POST", "/api/v1/auth/register"), ("POST", "/api/v1/auth/login"),
    ("POST", "/api/v1/auth/forgot"), ("POST", "/api/v1/auth/reset"), ("POST", "/api/v1/auth/verify"),
    ("POST", "/api/v1/me/verification/resend"), ("POST", "/api/v1/me/password"),
    ("POST", "/api/v1/me/email"), ("DELETE", "/api/v1/me"),
    ("GET", "/api/v1/me/tokens"), ("POST", "/api/v1/me/tokens"), ("DELETE", "/api/v1/me/tokens/{id}"),
    ("POST", "/api/v1/inventories"), ("POST", "/api/v1/inventories/import"),
    ("POST", "/api/v1/inventories/import/csv"),
    ("DELETE", "/api/v1/inventories/{inv}"), ("GET", "/api/v1/inventories/{inv}/export"),
    ("GET", "/api/v1/inventories/{inv}/report"),
    ("GET", "/api/v1/inventories/{inv}/invites"), ("POST", "/api/v1/inventories/{inv}/invites"),
    ("DELETE", "/api/v1/inventories/{inv}/invites/{id}"),
    ("GET", "/api/v1/invites/{code}"), ("POST", "/api/v1/invites/{code}/accept"),
    ("PATCH", "/api/v1/inventories/{inv}/members/{user}"),
    ("DELETE", "/api/v1/inventories/{inv}/members/{user}"),
    ("POST", "/api/v1/inventories/{inv}/items/{id}/print"),
    ("GET", "/api/v1/inventories/{inv}/print-jobs/{job}"),
    ("DELETE", "/api/v1/inventories/{inv}/print-jobs/{job}"),
    ("DELETE", "/api/v1/inventories/{inv}/printer-agents/{id}"),
    ("GET", "/api/v1/inventories/{inv}/printers"), ("POST", "/api/v1/inventories/{inv}/printers"),
    ("POST", "/api/v1/inventories/{inv}/printers/pairings"),
    ("PATCH", "/api/v1/inventories/{inv}/printers/{id}"),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}"),
    ("GET", "/api/v1/inventories/{inv}/printers/{id}/jobs"),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}/jobs"),
    ("POST", "/api/v1/inventories/{inv}/printers/{id}/test"),
    ("GET", "/api/v1/agent/jobs/next"), ("POST", "/api/v1/agent/jobs/{id}/result"),
    ("POST", "/api/v1/agent/pair"), ("PUT", "/api/v1/agent/printers"),
    ("POST", "/api/v1/inventories/{inv}/ai/receipt"), ("POST", "/api/v1/inventories/{inv}/receipts"),
    ("GET", "/api/v1/inventories/{inv}/receipts/{id}"),
    ("DELETE", "/api/v1/inventories/{inv}/receipts/{id}"),
    ("GET", "/api/v1/inventories/{inv}/receipts/{id}/document"),
];

/// True when `BLOCKED` names this method on this route template. HEAD is GET's.
pub fn is_blocked(method: &str, path: &str) -> bool {
    let method = if method == "HEAD" { "GET" } else { method };
    BLOCKED.iter().any(|(m, p)| *m == method && *p == path)
}

/// `403 forbidden` with reason `demo_disabled` for every operation in [`BLOCKED`], on a demo
/// instance only. A `route_layer` on the API router: `MatchedPath` is set, it runs before every
/// extractor (an anonymous blocked call is a 403, not a 401) and an unmatched path keeps its 404.
pub async fn refuse_blocked(State(state): State<AppState>, req: Request, next: Next) -> Response {
    if state.config.demo.is_some()
        && let Some(path) = req.extensions().get::<MatchedPath>()
        && is_blocked(req.method().as_str(), path.as_str())
    {
        return AppError::DemoDisabled.into_response();
    }
    next.run(req).await
}
