//! `POST /inventories/import` -- an export archive back into a new inventory.
//!
//! The mirror of `export/` beside it, and deliberately its opposite in one way: the export trusts
//! its own database and streams out, while the import trusts nothing and reads in. Everything an
//! archive says is attacker-controlled -- its entry names, the sizes it declares, the bytes behind
//! them, the document's own version -- so every failure in this module is a 4xx that names what
//! was wrong, and `AppError::Internal` here is a bug the fuzz job will find.

use axum::Json;
use axum::body::Body;
use axum::extract::State;
use axum::http::{HeaderMap, StatusCode};
use serde::Serialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::model::InventorySummary;

/// The full path, under the `/api/v1` nest, because `lib.rs`'s timeout layer runs *above* the
/// router and sees the whole URI. Exported so that the layer, the document test and the fuzz
/// configuration all name the same string, and a rename cannot move two of the three.
pub const IMPORT_PATH: &str = "/api/v1/inventories/import";

/// What an import made. The inventory so a client can open it; the three counts so a client can
/// say one true sentence about what arrived without reading the whole thing back.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ImportSummary {
    pub inventory: InventorySummary,
    /// Live items. A trashed item is counted in `trashed`, not here.
    pub items: i64,
    pub photos: i64,
    pub trashed: i64,
}

// Why a type exists for the request body at all: the document has to say `type: string,
// format: binary`, which is what both generators read as "raw bytes, not a document". utoipa
// writes a `Vec<u8>` as an array of integers -- a JSON array of numbers is what a client
// generated from that would send -- and `request_body(content = String, ...)` has nowhere to put
// the format. It is inlined at the use site, so neither generator turns a one-word schema into a
// model class of its own. Nothing ever constructs one -- the handler reads the body as a stream --
// so the field is public only to keep it out of the dead-code lint; utoipa's derive needs a field
// to hang the override on and will not take a unit struct.
/// The bytes of the zip.
#[derive(utoipa::ToSchema)]
#[schema(value_type = String, format = Binary)]
pub struct ImportArchive(pub Vec<u8>);

/// An export archive, back into a new inventory owned by the caller.
///
/// Never a merge: the caller becomes the sole owner of a brand new inventory, and the archive's
/// other members do not come across -- an export carries display names and roles and deliberately
/// carries no address, so there is nobody on this server to attach a membership to.
#[utoipa::path(post, path = "/inventories/import", tag = "inventories", security(("bearer" = [])),
    request_body(content = inline(ImportArchive), content_type = "application/zip",
        description = "The zip a GET /inventories/{inv}/export produced, on this server or another one"),
    responses((status = 201, description = "The new inventory and what arrived in it", body = ImportSummary),
              (status = 400, description = "bad_request: the request could not be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a read-only token, or the archive holds more items than this server allows (details.reason)", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body is over 100 MiB, or a photograph in it is over the 8 000 000 pixels the decoder admits", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the body is not declared as a zip, or a photograph in it is a format this server does not store", body = ErrorBody),
              (status = 422, description = "validation_failed: the archive is not a taldro export, is damaged, or contradicts itself; details names the entry, or `format`, or `version`", body = ErrorBody),
              (status = 429, description = "rate_limited: one import per user per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody),
              (status = 503, description = "unavailable: another import is running, or the memory budget is spent; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn import_inventory(
    State(_state): State<AppState>,
    _current: CurrentUser,
    _headers: HeaderMap,
    _body: Body,
) -> AppResult<(StatusCode, Json<ImportSummary>)> {
    // The contract PR. The document is final apart from this row and both clients are generated
    // from it; the importer itself lands in the next PR, and until then this is the honest
    // answer, and the same one `search` and `ai/ask` gave while they were published and unbuilt:
    // the route is there and this server does not answer it yet.
    Err(AppError::NotImplemented)
}
