//! `GET /inventories/{inv}/report` -- the insurance report (spec
//! `docs/superpowers/specs/2026-12-25-insurance-report.md`): every live item in scope, room by room,
//! with what an insurer asks for, as a PDF or a CSV.

pub mod csv;
pub mod model;
pub mod pdf;

use std::collections::{BTreeMap, HashMap};

use axum::extract::State;
use axum::http::header;
use axum::response::{IntoResponse, Response};
use serde::Deserialize;
use sqlx::PgPool;
use sqlx::types::Json;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody};
use crate::inventories::export::model::slug;
use crate::inventories::extract::{Member, Viewer};
use crate::inventories::model::Role;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize, utoipa::ToSchema)]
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

/// Every live item in scope: below `root` (it included), or the whole inventory.
pub async fn rows(
    pool: &PgPool,
    inventory_id: Uuid,
    root: Option<Uuid>,
) -> AppResult<Vec<model::ItemRow>> {
    let rows = sqlx::query!(
        r#"with recursive scope as (
               select id from items
               where inventory_id = $1 and deleted_at is null
                 and (case when $2::uuid is null then parent_id is null else id = $2 end)
               union all
               select c.id from items c join scope s on c.parent_id = s.id
               where c.deleted_at is null
           )
           select v.id as "id!", v.parent_id, v.name as "name!", v.quantity as "quantity!",
                  v.properties as "properties!: Json<BTreeMap<String, String>>",
                  v.number, v.image_mime is not null as "has_image!",
                  v.has_purchase as "has_purchase!", v.purchase_price_minor,
                  v.purchase_currency, v.purchase_purchased_on, v.purchase_warranty_until,
                  v.purchase_receipt_id is not null as "has_receipt!"
           from scope s join items_view v on v.id = s.id
           where v.inventory_id = $1"#,
        inventory_id,
        root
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
            properties: r.properties.0,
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

/// The thumbnails of `lines`, in report order, up to the PDF's caps; and how many photos the caps
/// kept out.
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
    let mut out = HashMap::new();
    let mut bytes = 0usize;
    let mut left_out = 0usize;
    for chunk in wanted.chunks(THUMB_PAGE) {
        if out.len() >= pdf::MAX_THUMBS || bytes >= pdf::MAX_THUMB_BYTES {
            left_out += chunk.len();
            continue;
        }
        let rows = sqlx::query!(
            r#"select img.item_id, img.thumb from item_images img join items it on it.id = img.item_id
               where it.inventory_id = $1 and img.item_id = any($2)"#,
            inventory_id,
            chunk
        )
        .fetch_all(pool)
        .await?;
        let mut by: HashMap<Uuid, Vec<u8>> =
            rows.into_iter().map(|r| (r.item_id, r.thumb)).collect();
        for id in chunk {
            let Some(t) = by.remove(id) else { continue };
            if out.len() >= pdf::MAX_THUMBS || bytes + t.len() > pdf::MAX_THUMB_BYTES {
                left_out += 1;
                continue;
            }
            bytes += t.len();
            out.insert(*id, t);
        }
    }
    Ok((out, left_out))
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
    responses((status = 200, description = "The report, `application/pdf` or `text/csv` by `format`; the file name is in Content-Disposition",
                  content((Vec<u8> = "application/pdf"), (String = "text/csv"))),
              (status = 400, description = "bad_request: the inventory id, `box` or `format` is malformed", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or `box` is not a live item of this inventory", body = ErrorBody),
              (status = 503, description = "unavailable: details.reason export_busy (PDF only), as many exports and reports as this server builds at once are running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn inventory_report(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<ReportQuery>,
) -> AppResult<Response> {
    let format = q.format.unwrap_or_default();
    // A PDF holds one of the export's slots: it carries photos and is built in memory.
    let slot = match format {
        ReportFormat::Pdf => Some(state.export_slots.take()?),
        ReportFormat::Csv => None,
    };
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
    let rows = rows(pool, m.inventory_id, q.box_id).await?;
    let generated_at = OffsetDateTime::now_utc();
    // Receipts are for editors and owners (receipt design D6), as in the export.
    let receipts_visible = m.role >= Role::Editor;
    let report = model::build(
        inventory.clone(),
        scope,
        q.box_id,
        rows,
        receipts_visible,
        generated_at,
    );
    let (body, content_type) = match format {
        ReportFormat::Csv => (csv::write(&report), "text/csv; charset=utf-8"),
        ReportFormat::Pdf => {
            let (thumbs, left_out) = thumbs(pool, m.inventory_id, &report).await?;
            let bytes = tokio::task::spawn_blocking(move || {
                let _slot = slot;
                pdf::write(&report, &thumbs, left_out)
            })
            .await
            .map_err(|e| AppError::Internal(anyhow::anyhow!("the report task died: {e}")))?;
            (bytes, "application/pdf")
        }
    };
    let name = file_name(&inventory, generated_at, format);
    Ok((
        [
            (header::CONTENT_TYPE, content_type.to_owned()),
            (
                header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"{name}\""),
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
}
