//! `POST /inventories/import/csv` -- a Homebox CSV export, or any spreadsheet saved as CSV, into a
//! new inventory (spec `docs/superpowers/specs/2026-12-25-homebox-csv-import.md`).
//!
//! A sibling of the archive import, not a second importer: the rows become an
//! [`ImportDocument`](crate::inventories::import::document::ImportDocument) and are written by
//! `import::replay`, through the same doors, under the same slot, cooldown, item limit and
//! all-or-nothing transaction. What this module adds is reading a table, mapping its columns, and
//! a dry run that names every bad row before anything is written.

pub mod build;
pub mod columns;
pub mod read;

use axum::Json;
use axum::body::Body;
use axum::extract::State;
use axum::http::{HeaderMap, StatusCode};
use http_body_util::BodyExt;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody, FieldError};
use crate::inventories::import::plan as item_limit;
use crate::inventories::import::{COOLDOWN_SECONDS, claim, replay};
use crate::inventories::model::InventorySummary;
use crate::validate::Validator;

use build::CsvPreviewRow;
use columns::{CsvRowError, CsvTarget, Dialect};

/// The CSV body ceiling: 8 MiB. A Homebox row with every column filled is about 300 bytes, so
/// 25 000 of them -- the default item limit -- are 7.5 MiB. Under the UI proxy's ceiling and the
/// image routes' 13.4 MiB, so no layer in front needs an exception. Read into memory whole: it
/// is text the parser needs in one piece, and 8 MiB is a third of what the archive import holds.
pub const MAX_CSV_BYTES: usize = 8 * 1024 * 1024;

/// Rows a file may have before anything is mapped, whatever the item limit says -- `0` turns the
/// item limit off, and this is what still keeps a file of 4 million one-byte rows from becoming
/// 4 million drafts.
pub const MAX_CSV_ROWS: usize = 100_000;

/// How many row errors the report lists. `errors_total` counts them all.
pub const MAX_LISTED_ERRORS: usize = 200;

/// The full path, for the timeout layer (`lib.rs`), which runs above the router.
pub const CSV_IMPORT_PATH: &str = "/api/v1/inventories/import/csv";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum CsvFormat {
    Homebox,
    Generic,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct CsvImportQuery {
    /// `homebox` or `generic`. Absent: `homebox` when the header has `HB.name`, else `generic`.
    pub format: Option<CsvFormat>,
    /// Validate and report, write nothing, and take no cooldown.
    #[serde(default)]
    pub dry_run: bool,
    /// The new inventory's name. Default `Homebox`, or `Spreadsheet import`.
    pub name: Option<String>,
    /// Three capital letters: the currency of every price in a file without a currency column.
    pub currency: Option<String>,
    /// Generic only: one target per column, comma-separated, in column order (`name`, `location`,
    /// `description`, `notes`, `quantity`, `number`, `tags`, `labels`, `price`, `currency`,
    /// `purchased_on`, `shop`, `warranty_until`, `property`, `flag`, `import_ref`, `parent_ref`,
    /// `ignore`). Absent: guessed from the headers.
    pub columns: Option<String>,
    /// Import the rows that are valid and skip the rest. Default: any row error refuses the file.
    #[serde(default)]
    pub skip_invalid: bool,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct CsvColumn {
    pub header: String,
    pub target: CsvTarget,
}

/// What a CSV import would make (a dry run) or made.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct CsvImportReport {
    pub dry_run: bool,
    pub format: CsvFormat,
    pub columns: Vec<CsvColumn>,
    /// Data rows in the file; blank rows are not counted.
    pub rows: i64,
    /// Rows that will be (or were) imported as items.
    pub items: i64,
    /// Places made from location paths, on top of `items`.
    pub containers: i64,
    /// Rows left out because they have an error (only ever imported with `skip_invalid`).
    pub skipped: i64,
    pub errors_total: i64,
    /// The first 200 row errors, in file order.
    pub errors: Vec<CsvRowError>,
    /// The first 50 rows that will be imported.
    pub preview: Vec<CsvPreviewRow>,
    /// The new inventory, after an import; null on a dry run.
    pub inventory: Option<InventorySummary>,
}

/// The CSV text.
#[derive(utoipa::ToSchema)]
#[schema(value_type = String)]
pub struct CsvBody(pub String);

/// A Homebox CSV export, or any spreadsheet saved as CSV, into a new inventory owned by the caller.
///
/// Run it with `dry_run=true` first: the report says what would be made and names every bad row,
/// and nothing is written or rate-limited. Without `dry_run` it imports, all or nothing -- or the
/// valid rows only, with `skip_invalid=true`.
#[utoipa::path(post, path = "/inventories/import/csv", tag = "inventories", security(("bearer" = [])),
    params(CsvImportQuery),
    request_body(content = inline(CsvBody), content_type = "text/csv",
        description = "UTF-8 CSV (comma, semicolon or TAB), header first, at most 8 MiB."),
    responses((status = 200, description = "A dry run: what would be made, and every row error", body = CsvImportReport),
              (status = 201, description = "The new inventory and what arrived in it", body = CsvImportReport),
              (status = 400, description = "bad_request: the request or its query could not be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a read-only token, a demo, or more items than this server allows (details.reason)", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body is over 8 MiB", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the body is not declared as CSV or text", body = ErrorBody),
              (status = 422, description = "validation_failed: the file is not UTF-8 CSV, not a Homebox export, its columns are wrong, or (not a dry run) a row has an error; details name `file`, `format`, `columns`, `name`, `currency` or `row N: <column>`", body = ErrorBody),
              (status = 429, description = "rate_limited: one import per user per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 503, description = "unavailable: another import is running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn import_csv(
    State(state): State<AppState>,
    current: CurrentUser,
    AppQuery(q): AppQuery<CsvImportQuery>,
    headers: HeaderMap,
    body: Body,
) -> AppResult<(StatusCode, Json<CsvImportReport>)> {
    let content_type = headers
        .get(axum::http::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|v| v.split(';').next().unwrap_or(v).trim().to_ascii_lowercase())
        .unwrap_or_default();
    if !matches!(
        content_type.as_str(),
        "text/csv"
            | "text/plain"
            | "text/tab-separated-values"
            | "application/vnd.ms-excel"
            | "application/octet-stream"
    ) {
        return Err(AppError::UnsupportedMediaType);
    }

    // A real import takes the slot and the minute before the body, exactly as the archive import
    // does. A dry run takes neither: it writes nothing, and a person previews and then imports.
    let _slot = if q.dry_run {
        None
    } else {
        let slot = state.import_slots.take().await?;
        claim(&state.pool, current.id, COOLDOWN_SECONDS).await?;
        Some(slot)
    };

    let bytes = read_limited(body, MAX_CSV_BYTES).await?;
    let text = read::decode(&bytes)?;
    let (header, rows) = read::rows(text, read::separator(text), MAX_CSV_ROWS)?;

    let format = q
        .format
        .unwrap_or(if header.iter().any(|h| h == "HB.name") {
            CsvFormat::Homebox
        } else {
            CsvFormat::Generic
        });
    let (cols, dialect) = match format {
        CsvFormat::Homebox => (columns::homebox(&header)?, Dialect::Homebox),
        CsvFormat::Generic => (
            columns::generic(&header, q.columns.as_deref())?,
            Dialect::Generic,
        ),
    };

    let mut v = Validator::new();
    let default_name = match format {
        CsvFormat::Homebox => "Homebox",
        CsvFormat::Generic => "Spreadsheet import",
    };
    let name = v.text("name", q.name.as_deref().unwrap_or(default_name), 1, 100);
    let currency = q.currency.as_deref().map(|c| c.trim().to_ascii_uppercase());
    if let Some(c) = &currency
        && !crate::items::purchase::is_currency(c)
    {
        v.fail("currency", "must be three capital letters, like EUR");
    }
    v.finish()?;

    let drafts = rows
        .iter()
        .map(|r| columns::draft(r, &cols, dialect))
        .collect();
    let now = time::OffsetDateTime::now_utc();
    let plan = build::plan(
        drafts,
        &build::Settings {
            inventory_name: &name,
            currency: currency.as_deref(),
            today: now.date(),
            now,
        },
    );
    // The archive import's limit, on what this import would write: rows plus the places they make.
    let writes = u32::try_from(plan.doc.items.len()).unwrap_or(u32::MAX);
    item_limit::check_items(writes, state.config.import_item_limit)?;

    let errors_total = plan.errors.len();
    let mut report = CsvImportReport {
        dry_run: q.dry_run,
        format,
        columns: cols
            .iter()
            .map(|c| CsvColumn {
                header: c.header.clone(),
                target: c.target,
            })
            .collect(),
        rows: plan.rows as i64,
        items: plan.items as i64,
        containers: plan.containers as i64,
        skipped: (plan.rows - plan.items) as i64,
        errors_total: errors_total as i64,
        errors: plan
            .errors
            .iter()
            .take(MAX_LISTED_ERRORS)
            .cloned()
            .collect(),
        preview: plan.preview.clone(),
        inventory: None,
    };
    if q.dry_run {
        return Ok((StatusCode::OK, Json(report)));
    }
    if errors_total > 0 && !q.skip_invalid {
        return Err(AppError::Validation(
            plan.errors
                .iter()
                .take(MAX_LISTED_ERRORS)
                .map(|e| FieldError {
                    field: match &e.column {
                        Some(c) => format!("row {}: {c}", e.row),
                        None => format!("row {}", e.row),
                    },
                    message: e.message.clone(),
                })
                .collect(),
        ));
    }
    if plan.items == 0 {
        return Err(AppError::field("file", "has no row that can be imported"));
    }

    let order = replay::order(&plan.doc).map_err(|e| build::relabel(e, &plan.lines))?;
    let mut tx = state.pool.begin().await?;
    let built = replay::inventory_and_items(&mut tx, current.id, &plan.doc, &order)
        .await
        .map_err(|e| build::relabel(e, &plan.lines))?;
    let inventory =
        crate::inventories::model::summary(&mut *tx, built.inventory_id, current.id).await?;
    tx.commit().await?;
    if let Some(embeddings) = &state.embeddings {
        embeddings.spawn_catch_up();
    }
    tracing::info!(
        inventory_id = %built.inventory_id,
        items = plan.items,
        containers = plan.containers,
        skipped = report.skipped,
        "a CSV was imported"
    );
    report.inventory = Some(inventory);
    Ok((StatusCode::CREATED, Json(report)))
}

/// The body, whole, refused at `max` bytes without reading further.
async fn read_limited(body: Body, max: usize) -> AppResult<Vec<u8>> {
    let mut out: Vec<u8> = Vec::new();
    let mut body = body;
    while let Some(frame) = body.frame().await {
        let frame =
            frame.map_err(|e| AppError::BadRequest(format!("the body ended early: {e}")))?;
        let Ok(chunk) = frame.into_data() else {
            continue;
        };
        if out.len().saturating_add(chunk.len()) > max {
            return Err(AppError::PayloadTooLarge);
        }
        out.extend_from_slice(&chunk);
    }
    Ok(out)
}
