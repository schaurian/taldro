//! The print agent's credential (spec *Security and limits*): `tpa_` and 32 random bytes,
//! base64url (decided question 1), SHA-256 at rest, bound to one agent row and through it to one
//! inventory. This extractor is taken by the four `/api/v1/agent/*` routes and by nothing else;
//! `CurrentUser` accepts `tal_` tokens only, so neither credential opens the other's routes.

use axum::extract::FromRequestParts;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::error::AppError;

pub const PREFIX: &str = "tpa_";

/// A paired, unrevoked agent.
#[derive(Clone, Debug)]
pub struct Agent {
    pub id: Uuid,
    pub inventory_id: Uuid,
}

/// The bearer of an `Authorization` header, scheme case-insensitive (RFC 9110 section 11.1), as
/// `CurrentUser` reads it.
pub(crate) fn bearer(parts: &Parts) -> Option<&str> {
    parts
        .headers
        .get(AUTHORIZATION)
        .and_then(|v| v.to_str().ok())?
        .split_once(' ')
        .filter(|(scheme, _)| scheme.eq_ignore_ascii_case("Bearer"))
        .map(|(_, token)| token.trim())
}

impl FromRequestParts<AppState> for Agent {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, _state: &AppState) -> Result<Self, AppError> {
        let plain = bearer(parts).filter(|t| t.len() > PREFIX.len() && t.starts_with(PREFIX));
        if plain.is_none() {
            return Err(AppError::Unauthorized);
        }
        // PR P1 of docs/superpowers/plans/2026-09-28-label-printers.md: `POST /agent/pair`
        // answers 501, so no credential exists yet and every one is refused. PR P2 looks it up.
        Err(AppError::Unauthorized)
    }
}
