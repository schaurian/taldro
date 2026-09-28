//! Printers and agents of an inventory (spec *Setup and pairing*, *Revocation*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::printing::PrinterPath;
use crate::printing::dto::{NewPrinter, Printer, PrinterPatch, PrintersView};

/// The inventory's printers, and its agents with the queues they reported.
#[utoipa::path(get, path = "/inventories/{inv}/printers", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "Printers and agents", body = PrintersView),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn list_printers(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
) -> AppResult<Json<PrintersView>> {
    Err(AppError::NotImplemented)
}

/// **Use this printer**: a printer from one of an agent's reported queues. The inventory's first
/// printer becomes its default.
#[utoipa::path(post, path = "/inventories/{inv}/printers", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    request_body = NewPrinter,
    responses((status = 201, description = "The printer", body = Printer),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or agent, or the agent did not report that queue", body = ErrorBody),
              (status = 409, description = "conflict: that queue is already a printer", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn use_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppJson(_req): AppJson<NewPrinter>,
) -> AppResult<(StatusCode, Json<Printer>)> {
    Err(AppError::NotImplemented)
}

/// Rename, make default, choose what goes on the label, or choose the loaded labels by hand.
#[utoipa::path(patch, path = "/inventories/{inv}/printers/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    request_body = PrinterPatch,
    responses((status = 200, description = "The printer", body = Printer),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: a name out of bounds, `is_default: false`, or media out of bounds", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn update_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
    AppJson(_req): AppJson<PrinterPatch>,
) -> AppResult<Json<Printer>> {
    Err(AppError::NotImplemented)
}

/// Remove a printer and its jobs. When it was its agent's last printer, the agent's credential is
/// revoked at once.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn delete_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// **Remove agent**: revoke its credential at once and remove its printers and their jobs.
#[utoipa::path(delete, path = "/inventories/{inv}/printer-agents/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Revoked and removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or agent", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn delete_agent(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
