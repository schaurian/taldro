//! Print jobs (spec *Printing*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Owner, Viewer};
use crate::items::model::ItemPath;
use crate::printing::dto::{PrintJob, PrintJobs, PrintQueued, PrintRequest};
use crate::printing::{JobPath, PrinterPath};

/// Print the item's label on the default printer, or on `printer_id`. Gives the item a taldro QR
/// tag if it has none (as `tags/generate` does), draws the label for the printer's loaded labels
/// and queues it.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/print", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    request_body = PrintRequest,
    responses((status = 202, description = "The job, waiting for its agent", body = PrintQueued),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the inventory is over its plan's item limit", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason no_printer, media_unknown, label_too_small or print_queue_full", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: the item already holds the maximum number of tags", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn print_item(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<ItemPath>,
    AppJson(_req): AppJson<PrintRequest>,
) -> AppResult<(StatusCode, Json<PrintQueued>)> {
    Err(AppError::NotImplemented)
}

/// **Test print**: a sample label (a QR code for the inventory's page and the words "taldro test").
#[utoipa::path(post, path = "/inventories/{inv}/printers/{id}/test", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 202, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason media_unknown, label_too_small or print_queue_full", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn test_print(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<(StatusCode, Json<PrintJob>)> {
    Err(AppError::NotImplemented)
}

/// A printer's waiting jobs and those that finished in the last 30 days, newest first, at most 200.
#[utoipa::path(get, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The jobs", body = PrintJobs),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn list_printer_jobs(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<Json<PrintJobs>> {
    Err(AppError::NotImplemented)
}

/// **Cancel all**: every waiting job of this printer.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn cancel_all_jobs(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// One job's state, for the note after a save.
#[utoipa::path(get, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 200, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn get_print_job(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppPath(_p): AppPath<JobPath>,
) -> AppResult<Json<PrintJob>> {
    Err(AppError::NotImplemented)
}

/// Cancel a waiting job.
#[utoipa::path(delete, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody),
              (status = 409, description = "conflict: details.reason job_not_waiting", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn cancel_job(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<JobPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
