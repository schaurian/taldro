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
use std::sync::Arc;
use tokio::sync::{OwnedSemaphorePermit, Semaphore};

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
              (status = 403, description = "forbidden: a read-only token, a demo, more items than this server allows, or the caller already owns as many inventories as this server allows (details.reason)", body = ErrorBody),
              (status = 408, description = "timeout: the upload did not finish within 120 seconds", body = ErrorBody),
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

    // The inventory limit before anything is read, for a real import (a dry run makes nothing).
    // Checked again under the user's row lock in the transaction below.
    if !q.dry_run {
        crate::inventories::model::check_inventory_limit(
            &state.pool,
            current.id,
            state.config.inventory_limit,
        )
        .await?;
    }

    // The body first, whole and under its ceiling, and only then the slot and the minute: a
    // client trickling its upload must not hold the one import slot while it does. It is read
    // under the archive import's upload gate and its deadline (security review 2026-12-25):
    // without them, any number of trickling uploads each held up to 8 MiB of memory for as long
    // as the route's own deadline.
    let _upload = state.import_uploads.take().await?;
    let bytes = match tokio::time::timeout(
        state.config.import_upload_deadline,
        read_limited(body, MAX_CSV_BYTES),
    )
    .await
    {
        Ok(read) => read?,
        Err(_) => {
            tracing::info!(
                deadline_secs = state.config.import_upload_deadline.as_secs(),
                "a CSV upload did not finish inside its deadline"
            );
            return Err(AppError::Timeout);
        }
    };

    // A real import takes the slot and the minute, as the archive import does. A dry run writes
    // nothing and costs no minute, but reading and planning 8 MiB of table is real memory and
    // CPU, so dry runs share a small gate of their own and the overflow is told to come back.
    let _slot = if q.dry_run {
        state.csv_dry_runs.take()?
    } else {
        let slot = state.import_slots.take().await?;
        claim(&state.pool, current.id, COOLDOWN_SECONDS).await?;
        slot
    };

    // Parsing and planning are CPU-bound for as long as the file is long: off the async workers.
    let (chosen_format, chosen, name_q, currency_q) = (
        q.format,
        q.columns.clone(),
        q.name.clone(),
        q.currency.clone(),
    );
    let (format, cols, plan) = tokio::task::spawn_blocking(move || {
        let (format, cols, drafts) = prepare(&bytes, chosen_format, chosen.as_deref())?;
        let mut v = Validator::new();
        let default_name = match format {
            CsvFormat::Homebox => "Homebox",
            CsvFormat::Generic => "Spreadsheet import",
        };
        let name = v.text("name", name_q.as_deref().unwrap_or(default_name), 1, 100);
        let currency = currency_q.as_deref().map(|c| c.trim().to_ascii_uppercase());
        if let Some(c) = &currency
            && !crate::items::purchase::is_currency(c)
        {
            v.fail("currency", "must be three capital letters, like EUR");
        }
        v.finish()?;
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
        Ok::<_, AppError>((format, cols, plan))
    })
    .await
    .map_err(|e| AppError::Internal(anyhow::anyhow!("the CSV reader stopped: {e}")))??;

    // The archive import's limit, on what this import would write: rows plus the places they make.
    let writes = u32::try_from(plan.doc.items.len()).unwrap_or(u32::MAX);
    item_limit::check_items(writes, state.config.import_item_limit)?;
    // And on the tags it would write, as the archive import bounds them.
    item_limit::check_strings(&plan.doc, state.config.import_item_limit)?;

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
    crate::inventories::model::lock_inventory_limit(
        &mut tx,
        current.id,
        state.config.inventory_limit,
    )
    .await?;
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

/// Everything the import does to the attacker's bytes before it builds a plan: decode them, read
/// the table, settle the format and the columns, and draft every row. It touches no database, so
/// the seeded corpus in `tests` runs exactly the code the handler runs.
fn prepare(
    bytes: &[u8],
    format: Option<CsvFormat>,
    chosen: Option<&str>,
) -> AppResult<(CsvFormat, Vec<columns::Column>, Vec<columns::Draft>)> {
    let text = read::decode(bytes)?;
    let (header, rows) = read::rows(text, read::separator(text), MAX_CSV_ROWS)?;

    let format = format.unwrap_or(if header.iter().any(|h| h == "HB.name") {
        CsvFormat::Homebox
    } else {
        CsvFormat::Generic
    });
    let (cols, dialect) = match format {
        CsvFormat::Homebox => (columns::homebox(&header)?, Dialect::Homebox),
        CsvFormat::Generic => (columns::generic(&header, chosen)?, Dialect::Generic),
    };
    let drafts = rows
        .iter()
        .map(|r| columns::draft(r, &cols, dialect))
        .collect();
    Ok((format, cols, drafts))
}

/// How many dry runs read and plan at once in this process. A dry run takes no import slot --
/// it writes nothing, and a person previews before importing -- but it does hold up to 8 MiB of
/// table and its plan, so they are gated too.
pub const DRY_RUN_SLOTS: usize = 2;

/// The dry runs' gate. Full is a 503 at once, as the export gate answers: the preview is a
/// button a person presses again, not a queue to hold sockets open in.
#[derive(Clone, Debug)]
pub struct DryRuns {
    permits: Arc<Semaphore>,
}

impl Default for DryRuns {
    fn default() -> Self {
        DryRuns::new()
    }
}

impl DryRuns {
    pub fn new() -> DryRuns {
        DryRuns {
            permits: Arc::new(Semaphore::new(DRY_RUN_SLOTS)),
        }
    }

    pub fn take(&self) -> AppResult<OwnedSemaphorePermit> {
        self.permits.clone().try_acquire_owned().map_err(|_| {
            tracing::info!(
                slots = DRY_RUN_SLOTS,
                "a CSV dry run was refused: every dry-run slot is taken"
            );
            AppError::Unavailable
        })
    }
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

#[cfg(test)]
mod tests {
    use super::*;

    const EXPORT: &[u8] = include_bytes!("../../../../tests/fixtures/homebox/export.csv");

    /// Homebox's headers, the ones `columns::homebox` maps and two it ignores.
    const HB_HEADERS: &[&str] = &[
        "HB.name",
        "HB.location",
        "HB.description",
        "HB.notes",
        "HB.quantity",
        "HB.asset_id",
        "HB.labels",
        "HB.tags",
        "HB.purchase_price",
        "HB.purchase_from",
        "HB.purchase_date",
        "HB.purchase_time",
        "HB.warranty_expires",
        "HB.import_ref",
        "HB.parent_import_ref",
        "HB.manufacturer",
        "HB.serial_number",
        "HB.sold_price",
        "HB.sold_date",
        "HB.insured",
        "HB.archived",
        "HB.field.Colour",
        "HB.field.",
        "HB.url",
        "Unknown",
    ];

    /// Headers a spreadsheet has, for `columns::guess`, and junk it does not know.
    const GENERIC_HEADERS: &[&str] = &[
        "Name",
        "Item",
        "Location",
        "Place",
        "Room",
        "Qty",
        "Quantity",
        "Price",
        "Cost",
        "Currency",
        "Tags",
        "Labels",
        "Notes",
        "Description",
        "Bought",
        "Purchase date",
        "Shop",
        "Warranty",
        "Number",
        "ID",
        "Parent",
        "Colour",
        "",
        " ",
        "Name",
    ];

    /// Every `columns` word there is, and some there are not.
    const TARGET_WORDS: &[&str] = &[
        "name",
        "location",
        "description",
        "notes",
        "quantity",
        "number",
        "tags",
        "labels",
        "price",
        "currency",
        "purchased_on",
        "shop",
        "warranty_until",
        "property",
        "flag",
        "import_ref",
        "parent_ref",
        "ignore",
        "",
        " name ",
        "NAME",
        "bogus",
    ];

    /// Cells chosen to be wrong in every way a cell can be: numbers past every integer width,
    /// dates that do not exist or read two ways, Homebox's formula quoting, separators inside a
    /// path, control characters, and refs that repeat, point at themselves or form a cycle.
    const CELLS: &[&str] = &[
        "",
        " ",
        "0",
        "-0",
        "1",
        "-1",
        "2147483647",
        "2147483648",
        "-2147483649",
        "99999999999999999999999",
        "1e309",
        "NaN",
        "inf",
        "12,50",
        "1.234,56",
        "1,234.56",
        "€ 12",
        "12 €",
        "$-3",
        "0.001",
        ".5",
        "5.",
        "2024-02-30",
        "2024-13-01",
        "0000-00-00",
        "9999-12-31",
        "31/12/2024",
        "01/02/2024",
        "2024-03-15T10:00:00Z",
        "=\"000-001\"",
        "=\"",
        "=",
        "\"",
        "yes",
        "No",
        "TRUE",
        "a / b // c",
        " / / ",
        "/",
        ";;;",
        "a;b; ;c",
        "Ω≈ç√∫",
        "\u{0}",
        "\u{7f}\u{1b}[2J",
        "\u{feff}name",
        "a",
        "b",
        "c",
        "EUR",
        "eur",
        "XXXX",
        "https://x.example/i",
    ];

    /// xorshift64, so the corpus is the same on every machine and every run.
    struct Rng(u64);
    impl Rng {
        fn next(&mut self) -> u64 {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            self.0
        }
        fn below(&mut self, n: usize) -> usize {
            (self.next() % n.max(1) as u64) as usize
        }
        fn pick<'a>(&mut self, from: &[&'a str]) -> &'a str {
            from[self.below(from.len())]
        }
        fn cell(&mut self) -> String {
            match self.below(8) {
                // Long enough to pass every length limit a validator has.
                0 => "x".repeat(1 + self.below(3000)),
                1 => (0..self.below(40))
                    .map(|_| char::from_u32(self.next() as u32 % 0x11_0000).unwrap_or('?'))
                    .collect(),
                _ => self.pick(CELLS).to_owned(),
            }
        }
    }

    /// A table written by hand: any cell may hold the separator, a quote or a line break, and
    /// every line may be shorter or longer than the header.
    fn table(rng: &mut Rng, header: &[String], sep: char) -> Vec<u8> {
        let quote = |rng: &mut Rng, c: &str| -> String {
            if rng.below(4) == 0 {
                // Unbalanced on purpose, now and then.
                format!("\"{c}")
            } else if c.contains(['"', sep, '\n', '\r']) || rng.below(3) == 0 {
                format!("\"{}\"", c.replace('"', "\"\""))
            } else {
                c.to_owned()
            }
        };
        let newline = ["\n", "\r\n", "\r", "\n\n"];
        let mut out = String::new();
        let line: Vec<String> = header.iter().map(|h| quote(rng, h)).collect();
        out.push_str(&line.join(&sep.to_string()));
        for _ in 0..rng.below(40) {
            out.push_str(newline[rng.below(newline.len())]);
            let width = match rng.below(6) {
                0 => rng.below(header.len() + 3),
                _ => header.len(),
            };
            let cells: Vec<String> = (0..width)
                .map(|_| {
                    let c = rng.cell();
                    quote(rng, &c)
                })
                .collect();
            out.push_str(&cells.join(&sep.to_string()));
        }
        out.into_bytes()
    }

    /// The property the fuzzer was meant to check and cannot: Schemathesis has no serializer for
    /// `text/csv`, so `scripts/fuzz.sh` holds `import_csv` out (as it does `import_inventory`).
    /// **Whatever the bytes are, the answer is a sentence and never a crash.** A thousand seeded
    /// files go through everything the handler does to them before the database: `prepare`, the
    /// plan, the arithmetic the report does on it, and `replay::order` with its relabelling. Every
    /// refusal must be `AppError::Validation` -- an `Internal` here is a 500 -- and nothing may
    /// panic.
    #[test]
    fn a_thousand_malformed_csvs_are_all_sentences_and_none_is_a_crash() {
        let mut rng = Rng(0x2026_1226_0241);
        let settings = |currency| build::Settings {
            inventory_name: "Fuzz",
            currency,
            today: time::macros::date!(2026 - 12 - 26),
            now: time::macros::datetime!(2026-12-26 10:00 UTC),
        };
        let (mut refused, mut planned, mut ordered) = (0, 0, 0);

        for case in 0..1000 {
            let mut chosen: Option<String> = None;
            let mut format: Option<CsvFormat> = None;
            let bytes: Vec<u8> = match case % 6 {
                // Noise, of every length up to a few kilobytes.
                0 => (0..rng.below(4096)).map(|_| rng.next() as u8).collect(),
                // A real export, cut anywhere: a half-finished upload.
                1 => EXPORT[..rng.below(EXPORT.len())].to_vec(),
                // A real export with bytes flipped.
                2 => {
                    let mut b = EXPORT.to_vec();
                    for _ in 0..1 + rng.below(12) {
                        let at = rng.below(b.len());
                        b[at] ^= rng.next() as u8;
                    }
                    b
                }
                // A Homebox file made up: any subset of its columns, in any order, any cells.
                3 => {
                    let header: Vec<String> = (0..1 + rng.below(HB_HEADERS.len()))
                        .map(|_| rng.pick(HB_HEADERS).to_owned())
                        .collect();
                    if rng.below(3) == 0 {
                        format = Some(CsvFormat::Homebox);
                    }
                    table(&mut rng, &header, ',')
                }
                // A spreadsheet: guessed or chosen columns, any separator the reader sniffs.
                4 => {
                    let header: Vec<String> = (0..1 + rng.below(8))
                        .map(|_| rng.pick(GENERIC_HEADERS).to_owned())
                        .collect();
                    if rng.below(2) == 0 {
                        let n = match rng.below(5) {
                            0 => rng.below(header.len() + 2),
                            _ => header.len(),
                        };
                        let words: Vec<&str> = (0..n).map(|_| rng.pick(TARGET_WORDS)).collect();
                        chosen = Some(words.join(","));
                    }
                    if rng.below(4) == 0 {
                        format = Some(CsvFormat::Generic);
                    }
                    let sep = [',', ';', '\t', '|'][rng.below(4)];
                    table(&mut rng, &header, sep)
                }
                // A real export behind a byte-order mark, a Latin-1 byte or noise.
                _ => {
                    let mut b = match rng.below(3) {
                        0 => vec![0xEF, 0xBB, 0xBF],
                        1 => vec![0xE9],
                        _ => (0..rng.below(16)).map(|_| rng.next() as u8).collect(),
                    };
                    b.extend_from_slice(EXPORT);
                    b
                }
            };

            let currency = ["EUR", "USD"].get(rng.below(3)).copied();
            let run = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                let (_, _, drafts) = match prepare(&bytes, format, chosen.as_deref()) {
                    Ok(prepared) => prepared,
                    Err(e) => return Err(e),
                };
                let plan = build::plan(drafts, &settings(currency));
                // The report's arithmetic: `skipped` is rows minus items.
                assert!(
                    plan.items <= plan.rows,
                    "{} items from {} rows",
                    plan.items,
                    plan.rows
                );
                assert_eq!(plan.lines.len(), plan.doc.items.len());
                if !plan.errors.is_empty() || plan.items == 0 {
                    return Ok(false);
                }
                replay::order(&plan.doc).map_err(|e| build::relabel(e, &plan.lines))?;
                Ok(true)
            }));
            match run {
                Err(_) => panic!(
                    "case {case} panicked on {:?}",
                    String::from_utf8_lossy(&bytes)
                ),
                Ok(Err(e)) => {
                    assert!(
                        matches!(e, AppError::Validation(_)),
                        "case {case}: a malformed CSV is a 422, got {e:?}"
                    );
                    refused += 1;
                }
                Ok(Ok(false)) => planned += 1,
                Ok(Ok(true)) => ordered += 1,
            }
        }
        // A corpus every case of which is refused at the first byte tests nothing past it.
        assert!(
            refused >= 100 && planned >= 100 && ordered >= 50,
            "refused {refused}, planned with errors {planned}, ordered {ordered}"
        );
    }
}
