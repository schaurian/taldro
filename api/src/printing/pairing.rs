//! Pairing codes (spec *Setup and pairing*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner};
use crate::printing::dto::Pairing;

/// A single-use pairing code for a new print agent, valid ten minutes.
#[utoipa::path(post, path = "/inventories/{inv}/printers/pairings", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 201, description = "The code and where the agent must reach this server", body = Pairing),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn create_pairing(
    State(_state): State<AppState>,
    _m: Member<Owner>,
) -> AppResult<(StatusCode, Json<Pairing>)> {
    Err(AppError::NotImplemented)
}
