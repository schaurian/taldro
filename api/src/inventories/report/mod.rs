//! `GET /inventories/{inv}/report` -- the insurance report (spec
//! `docs/superpowers/specs/2026-12-25-insurance-report.md`): every live item in scope, room by room,
//! with what an insurer asks for, as a PDF or a CSV.

pub mod csv;
pub mod model;
pub mod pdf;

use std::collections::HashMap;
use std::future::Future;
use std::pin::Pin;
use std::sync::{LazyLock, Mutex};
use std::task::{Context, Poll};
use std::time::{Duration, Instant};

use axum::body::{Body, Bytes};
use axum::extract::State;
use axum::http::header;
use axum::response::{IntoResponse, Response};
use futures_lite::Stream;
use serde::Deserialize;
use sqlx::PgPool;
use time::OffsetDateTime;
use tokio::sync::OwnedSemaphorePermit;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody};
use crate::inventories::export::model::slug;
use crate::inventories::extract::{Member, Viewer};
use crate::inventories::model::Role;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Hash, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum ReportFormat {
    #[default]
    Pdf,
    Csv,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct ReportQuery {
    /// `pdf` (the default) or `csv`.
    #[param(inline)]
    pub format: Option<ReportFormat>,
    /// An item of this inventory: the report covers it and everything inside it. Absent for the
    /// whole inventory.
    #[serde(rename = "box")]
    #[param(rename = "box")]
    pub box_id: Option<Uuid>,
}

/// The most items one report reads. Past it the report says so and covers the first this many;
/// a box at a time covers the rest. Twenty thousand is several times any household inventory, and
/// bounds the rows held in memory and the length of the document.
pub const MAX_ROWS: usize = 20_000;

/// How soon the same member may ask for the same report format of the same inventory again. Short,
/// and per format, so "PDF, then CSV" works; separate from the export's minute.
pub const COOLDOWN: Duration = Duration::from_secs(10);

/// The cooldowns, in this process (one replica: chart `replicas: 1`). Expired entries are dropped on
/// every claim, so the map holds at most the claims of the last [`COOLDOWN`].
pub struct Cooldowns {
    last: Mutex<HashMap<(Uuid, Uuid, ReportFormat), Instant>>,
}

impl Cooldowns {
    pub fn new() -> Cooldowns {
        Cooldowns {
            last: Mutex::new(HashMap::new()),
        }
    }

    /// Takes this member's turn for this format, or says how many seconds are left.
    pub fn claim(
        &self,
        key: (Uuid, Uuid, ReportFormat),
        now: Instant,
        cooldown: Duration,
    ) -> AppResult<()> {
        let mut last = self.last.lock().unwrap_or_else(|p| p.into_inner());
        last.retain(|_, at| now.saturating_duration_since(*at) < cooldown);
        if let Some(at) = last.get(&key) {
            let left = cooldown.saturating_sub(now.saturating_duration_since(*at));
            return Err(AppError::RateLimited {
                retry_after_seconds: left.as_secs_f64().ceil().max(1.0) as u64,
            });
        }
        last.insert(key, now);
        Ok(())
    }
}

impl Default for Cooldowns {
    fn default() -> Self {
        Cooldowns::new()
    }
}

static COOLDOWNS: LazyLock<Cooldowns> = LazyLock::new(Cooldowns::new);

/// Every live item in scope -- below `root` (it included), or the whole inventory -- up to
/// `MAX_ROWS + 1` of them, so the caller can tell a full scope from a cut one. Brand, model and
/// serial are picked from the properties here, by the alias lists in [`model`]; the rest of an
/// item's properties never leave the database.
pub async fn rows(
    pool: &PgPool,
    inventory_id: Uuid,
    root: Option<Uuid>,
) -> AppResult<Vec<model::ItemRow>> {
    let brand: Vec<String> = model::BRAND.iter().map(|s| (*s).to_owned()).collect();
    let model_keys: Vec<String> = model::MODEL.iter().map(|s| (*s).to_owned()).collect();
    let serial: Vec<String> = model::SERIAL.iter().map(|s| (*s).to_owned()).collect();
    let limit = i64::try_from(MAX_ROWS + 1).unwrap_or(i64::MAX);
    let rows = sqlx::query!(
        r#"with recursive scope as (
               select id from items
               where inventory_id = $1 and deleted_at is null
                 and (case when $2::uuid is null then parent_id is null else id = $2 end)
               union all
               select c.id from items c join scope s on c.parent_id = s.id
               where c.deleted_at is null
           ),
           picked as (select id from scope limit $6)
           select v.id as "id!", v.parent_id, v.name as "name!", v.quantity as "quantity!",
                  v.number, v.image_mime is not null as "has_image!",
                  v.has_purchase as "has_purchase!", v.purchase_price_minor,
                  v.purchase_currency, v.purchase_purchased_on, v.purchase_warranty_until,
                  v.purchase_receipt_id is not null as "has_receipt!",
                  (select btrim(p.value, E' \t\r\n') from jsonb_each_text(v.properties) p
                   where btrim(p.value, E' \t\r\n') <> ''
                     and array_position($3::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))) is not null
                   order by array_position($3::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))), p.key
                   limit 1) as brand,
                  (select btrim(p.value, E' \t\r\n') from jsonb_each_text(v.properties) p
                   where btrim(p.value, E' \t\r\n') <> ''
                     and array_position($4::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))) is not null
                   order by array_position($4::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))), p.key
                   limit 1) as model,
                  (select btrim(p.value, E' \t\r\n') from jsonb_each_text(v.properties) p
                   where btrim(p.value, E' \t\r\n') <> ''
                     and array_position($5::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))) is not null
                   order by array_position($5::text[], lower(regexp_replace(p.key, '[^[:alnum:]]', '', 'g'))), p.key
                   limit 1) as serial
           from picked s join items_view v on v.id = s.id
           where v.inventory_id = $1"#,
        inventory_id,
        root,
        &brand,
        &model_keys,
        &serial,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| model::ItemRow {
            id: r.id,
            parent_id: r.parent_id,
            name: r.name,
            quantity: r.quantity,
            brand: r.brand,
            model: r.model,
            serial: r.serial,
            number: r.number,
            has_image: r.has_image,
            has_purchase: r.has_purchase,
            price_minor: r.purchase_price_minor,
            currency: r.purchase_currency,
            purchased_on: r.purchase_purchased_on,
            warranty_until: r.purchase_warranty_until,
            has_receipt: r.has_receipt,
        })
        .collect())
}

/// How many thumbnails one statement reads.
const THUMB_PAGE: usize = 200;

/// The thumbnails of `wanted`, in order, until the first one the caps refuse; and how many photos
/// were left out. Once one is refused no further batch is read: the caps bound what is fetched,
/// not only what is kept.
pub async fn collect_thumbs<F, Fut>(
    wanted: &[Uuid],
    max_thumbs: usize,
    max_bytes: usize,
    mut fetch: F,
) -> AppResult<(HashMap<Uuid, Vec<u8>>, usize)>
where
    F: FnMut(Vec<Uuid>) -> Fut,
    Fut: Future<Output = AppResult<Vec<(Uuid, Vec<u8>)>>>,
{
    let mut out = HashMap::new();
    let mut bytes = 0usize;
    let mut left_out = 0usize;
    let mut full = false;
    for chunk in wanted.chunks(THUMB_PAGE) {
        if full {
            left_out += chunk.len();
            continue;
        }
        let mut by: HashMap<Uuid, Vec<u8>> = fetch(chunk.to_vec()).await?.into_iter().collect();
        for id in chunk {
            let Some(t) = by.remove(id) else { continue };
            if full || out.len() >= max_thumbs || bytes + t.len() > max_bytes {
                full = true;
                left_out += 1;
                continue;
            }
            bytes += t.len();
            out.insert(*id, t);
        }
    }
    Ok((out, left_out))
}

async fn thumbs(
    pool: &PgPool,
    inventory_id: Uuid,
    report: &model::Report,
) -> AppResult<(HashMap<Uuid, Vec<u8>>, usize)> {
    let wanted: Vec<Uuid> = report
        .sections
        .iter()
        .flat_map(|s| &s.lines)
        .filter(|l| l.has_photo)
        .map(|l| l.id)
        .collect();
    collect_thumbs(
        &wanted,
        pdf::MAX_THUMBS,
        pdf::MAX_THUMB_BYTES,
        |chunk| async move {
            let rows = sqlx::query!(
                r#"select img.item_id, img.thumb from item_images img join items it on it.id = img.item_id
                   where it.inventory_id = $1 and img.item_id = any($2)"#,
                inventory_id,
                &chunk
            )
            .fetch_all(pool)
            .await?;
            Ok(rows.into_iter().map(|r| (r.item_id, r.thumb)).collect())
        },
    )
    .await
}

/// The body, holding the export slot until the last byte has gone out: the document is in memory
/// for as long as the client takes to read it, and the slot is what bounds how many are.
struct Held {
    chunk: Option<Bytes>,
    _slot: Option<OwnedSemaphorePermit>,
}

impl Stream for Held {
    type Item = Result<Bytes, std::io::Error>;

    fn poll_next(mut self: Pin<&mut Self>, _: &mut Context<'_>) -> Poll<Option<Self::Item>> {
        Poll::Ready(self.chunk.take().map(Ok))
    }
}

fn blocking_died(e: tokio::task::JoinError) -> AppError {
    AppError::Internal(anyhow::anyhow!("the report task died: {e}"))
}

/// `<slug>-insurance-<YYYY-MM-DD>.<ext>`.
pub fn file_name(inventory: &str, at: OffsetDateTime, format: ReportFormat) -> String {
    let date = at.to_offset(time::UtcOffset::UTC).date();
    let ext = match format {
        ReportFormat::Pdf => "pdf",
        ReportFormat::Csv => "csv",
    };
    format!("{}-insurance-{date}.{ext}", slug(inventory))
}

/// The insurance report of the inventory, or of one box and everything inside it.
#[utoipa::path(get, path = "/inventories/{inv}/report", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ReportQuery),
    responses((status = 200, description = "The report, `application/pdf` or `text/csv` by `format`; the file name is in Content-Disposition. At most 20 000 items; a larger scope is cut there and the report says so",
                  content(([u8] = "application/pdf"), (String = "text/csv"))),
              (status = 400, description = "bad_request: the inventory id, `box` or `format` is malformed", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or `box` is not a live item of this inventory", body = ErrorBody),
              (status = 429, description = "rate_limited: one report per member, inventory and format per 10 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 503, description = "unavailable: details.reason export_busy, as many exports and reports as this server builds at once are running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn inventory_report(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<ReportQuery>,
) -> AppResult<Response> {
    let format = q.format.unwrap_or_default();
    let pool = &state.pool;
    let inventory =
        sqlx::query_scalar!("select name from inventories where id = $1", m.inventory_id)
            .fetch_optional(pool)
            .await?
            .ok_or(AppError::NotFound("inventory"))?;
    let scope = match q.box_id {
        None => "Whole inventory".to_owned(),
        Some(id) => {
            let name = sqlx::query_scalar!(
                "select name from items where id = $1 and inventory_id = $2 and deleted_at is null",
                id,
                m.inventory_id
            )
            .fetch_optional(pool)
            .await?
            .ok_or(AppError::NotFound("item"))?;
            let mut path: Vec<String> = crate::items::tree::ancestors(pool, m.inventory_id, id)
                .await?
                .into_iter()
                .map(|p| p.name)
                .collect();
            path.push(name);
            path.join(" › ")
        }
    };
    // Both formats hold one of the export's slots, from here until the body is sent; the slot
    // before the cooldown, so a member refused because the server is busy keeps their turn.
    let slot = Some(state.export_slots.take()?);
    COOLDOWNS.claim(
        (m.inventory_id, m.user.id, format),
        Instant::now(),
        COOLDOWN,
    )?;
    let mut rows = rows(pool, m.inventory_id, q.box_id).await?;
    let truncated_at = (rows.len() > MAX_ROWS).then_some(MAX_ROWS);
    rows.truncate(MAX_ROWS);
    let generated_at = OffsetDateTime::now_utc();
    // Receipts are for editors and owners (receipt design D6), as in the export.
    let receipts_visible = m.role >= Role::Editor;
    let box_id = q.box_id;
    let name = inventory.clone();
    let report = tokio::task::spawn_blocking(move || {
        let mut r = model::build(name, scope, box_id, rows, receipts_visible, generated_at);
        r.truncated_at = truncated_at;
        r
    })
    .await
    .map_err(blocking_died)?;
    let (bytes, content_type) = match format {
        ReportFormat::Csv => (
            tokio::task::spawn_blocking(move || csv::write(&report))
                .await
                .map_err(blocking_died)?,
            "text/csv; charset=utf-8",
        ),
        ReportFormat::Pdf => {
            let (thumbs, left_out) = thumbs(pool, m.inventory_id, &report).await?;
            let bytes = tokio::task::spawn_blocking(move || pdf::write(&report, &thumbs, left_out))
                .await
                .map_err(blocking_died)?;
            (bytes, "application/pdf")
        }
    };
    let file = file_name(&inventory, generated_at, format);
    let body = Body::from_stream(Held {
        chunk: Some(Bytes::from(bytes)),
        _slot: slot,
    });
    Ok((
        [
            (header::CONTENT_TYPE, content_type.to_owned()),
            (
                header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"{file}\""),
            ),
            (header::CACHE_CONTROL, "no-store".to_owned()),
        ],
        body,
    )
        .into_response())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;
    use time::macros::datetime;

    #[test]
    fn the_file_name_says_what_it_is() {
        let at = datetime!(2026-12-25 23:30 UTC);
        assert_eq!(
            file_name("Wohnung Müller", at, ReportFormat::Pdf),
            "wohnung-m-ller-insurance-2026-12-25.pdf"
        );
        assert_eq!(
            file_name("Home", at, ReportFormat::Csv),
            "home-insurance-2026-12-25.csv"
        );
    }

    /// M4: after the first thumbnail the caps refuse, no further batch is read.
    /// Mutation (MR17): drop the chunk-level `if full { … continue }` -> all three batches are
    /// fetched and `calls` is 3. Mutation (MR18, "no thumbnail caps"): the refusal reduced to
    /// `if full` -> every photo is kept and `kept` is 450.
    #[tokio::test]
    async fn the_thumbnail_caps_stop_the_reading() {
        let wanted: Vec<Uuid> = (0..450).map(|_| Uuid::new_v4()).collect();
        let calls = Cell::new(0);
        let (kept, left_out) = collect_thumbs(&wanted, 1500, 150 * 100, |chunk| {
            calls.set(calls.get() + 1);
            async move { Ok(chunk.into_iter().map(|id| (id, vec![0u8; 100])).collect()) }
        })
        .await
        .unwrap();
        assert_eq!(kept.len(), 150);
        assert_eq!(left_out, 300);
        assert_eq!(calls.get(), 1, "batches read after the caps refused one");
        let (kept, _) = collect_thumbs(&wanted, 10, usize::MAX, |chunk| async move {
            Ok(chunk.into_iter().map(|id| (id, vec![0u8; 1])).collect())
        })
        .await
        .unwrap();
        assert_eq!(kept.len(), 10, "the count cap");
    }

    /// H3: one report per member, inventory and format per cooldown; another format, member or
    /// inventory is its own turn, and the turn comes back.
    /// Mutation (MR19): drop the `if let Some(at)` refusal -> the second claim passes.
    #[test]
    fn the_report_cooldown_is_per_member_and_format() {
        let c = Cooldowns::new();
        let (inv, user) = (Uuid::new_v4(), Uuid::new_v4());
        let t0 = Instant::now();
        let ten = Duration::from_secs(10);
        c.claim((inv, user, ReportFormat::Pdf), t0, ten).unwrap();
        c.claim((inv, user, ReportFormat::Csv), t0, ten).unwrap();
        c.claim((inv, Uuid::new_v4(), ReportFormat::Pdf), t0, ten)
            .unwrap();
        match c.claim(
            (inv, user, ReportFormat::Pdf),
            t0 + Duration::from_secs(3),
            ten,
        ) {
            Err(AppError::RateLimited {
                retry_after_seconds,
            }) => assert_eq!(retry_after_seconds, 7),
            other => panic!("{other:?}"),
        }
        c.claim(
            (inv, user, ReportFormat::Pdf),
            t0 + Duration::from_secs(11),
            ten,
        )
        .unwrap();
    }
}
