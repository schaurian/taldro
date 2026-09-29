//! Printers and agents of an inventory (spec *Setup and pairing*, *Revocation*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use sqlx::PgConnection;
use uuid::Uuid;

use crate::AppState;
use crate::config::Config;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::items::model::Patch;
use crate::labels::{LabelText, Options, fit};
use crate::printing::PrinterPath;
use crate::printing::dto::{
    AgentQueue, LabelContent, Media, MediaKind, MediaSource, NewPrinter, Printer, PrinterAgent,
    PrinterPatch, PrintersView, QueueReport,
};
use crate::validate::Validator;

/// One printer as stored, with its agent's liveness and its waiting count.
#[derive(Debug, Clone)]
pub(crate) struct PrinterRow {
    pub id: Uuid,
    pub agent_id: Uuid,
    pub queue: String,
    pub name: String,
    pub is_default: bool,
    pub content: String,
    pub show_name: bool,
    pub media_width_mm: Option<f32>,
    pub media_length_mm: Option<f32>,
    pub media_kind: Option<String>,
    pub media_source: Option<String>,
    pub manual_media: Option<serde_json::Value>,
    pub media_margins: Option<serde_json::Value>,
    pub online: bool,
    pub waiting: i64,
}

impl PrinterRow {
    pub fn content(&self) -> LabelContent {
        LabelContent::parse(&self.content).unwrap_or(LabelContent::QrAndNumber)
    }

    pub fn reported(&self) -> Option<(Media, MediaSource)> {
        let media = Media {
            width_mm: self.media_width_mm?,
            length_mm: self.media_length_mm,
            kind: MediaKind::parse(self.media_kind.as_deref()?)?,
            margins: self
                .media_margins
                .clone()
                .and_then(|v| serde_json::from_value(v).ok()),
        };
        Some((media, MediaSource::parse(self.media_source.as_deref()?)?))
    }

    pub fn manual(&self) -> Option<Media> {
        self.manual_media
            .clone()
            .and_then(|v| serde_json::from_value(v).ok())
    }

    /// What is loaded: the report, else the owner's choice (decided question 12).
    pub fn media(&self) -> Option<(Media, MediaSource)> {
        self.reported()
            .or_else(|| self.manual().map(|m| (m, MediaSource::Manual)))
    }
}

/// A reported media's margins as the `media_margins` column stores them.
pub(crate) fn margins_json(media: Option<&Media>) -> AppResult<Option<serde_json::Value>> {
    media
        .and_then(|m| m.margins)
        .map(serde_json::to_value)
        .transpose()
        .map_err(|e| anyhow::Error::from(e).into())
}

pub(crate) async fn rows(conn: &mut PgConnection, inv: Uuid) -> AppResult<Vec<PrinterRow>> {
    Ok(sqlx::query_as!(
        PrinterRow,
        r#"select p.id, p.agent_id, p.queue, p.name, p.is_default, p.content, p.show_name,
                  p.media_width_mm, p.media_length_mm, p.media_kind, p.media_source, p.manual_media,
                  p.media_margins,
                  coalesce(a.last_seen_at > now() - interval '90 seconds', false) as "online!",
                  (select count(*) from print_jobs j where j.printer_id = p.id and j.state = 'waiting') as "waiting!"
           from printers p join print_agents a on a.id = p.agent_id
           where p.inventory_id = $1
           order by p.created_at, p.id"#,
        inv
    )
    .fetch_all(conn)
    .await?)
}

/// The printer a print goes to: the one asked for, else the default.
pub(crate) async fn pick(
    conn: &mut PgConnection,
    inv: Uuid,
    id: Option<Uuid>,
) -> AppResult<PrinterRow> {
    let all = rows(conn, inv).await?;
    match id {
        Some(id) => all
            .into_iter()
            .find(|p| p.id == id)
            .ok_or(AppError::NotFound("printer")),
        None => all
            .into_iter()
            .find(|p| p.is_default)
            .ok_or(AppError::NoPrinter),
    }
}

/// The words a real label of this server would carry, for `fits`.
pub(crate) fn sample(config: &Config) -> LabelText {
    let tag = "tt-aaaaaaaaaaaaaaaa";
    LabelText {
        link: config.tag_link(tag).unwrap_or_else(|| tag.to_owned()),
        primary: "000-000".to_owned(),
        primary_is_number: true,
        name: Some("Sample".to_owned()),
    }
}

pub(crate) fn dto(row: &PrinterRow, config: &Config) -> Printer {
    let media = row.media();
    let opts = Options {
        content: row.content(),
        show_name: row.show_name,
        large: false,
    };
    let fits = media.is_some_and(|(m, _)| fit::layout(&m, &opts, &sample(config)).is_ok());
    Printer {
        id: row.id,
        agent_id: row.agent_id,
        queue: row.queue.clone(),
        name: row.name.clone(),
        is_default: row.is_default,
        content: row.content(),
        show_name: row.show_name,
        media: media.map(|(m, _)| m),
        media_source: media.map(|(_, s)| s),
        manual_media: row.manual(),
        online: row.online,
        fits,
        waiting: row.waiting,
    }
}

async fn one(conn: &mut PgConnection, config: &Config, inv: Uuid, id: Uuid) -> AppResult<Printer> {
    let all = rows(conn, inv).await?;
    let row = all
        .iter()
        .find(|p| p.id == id)
        .ok_or(AppError::NotFound("printer"))?;
    Ok(dto(row, config))
}

/// The oldest printer becomes the default when the inventory has none left.
async fn promote_default(conn: &mut PgConnection, inv: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update printers set is_default = true
         where id = (select id from printers where inventory_id = $1 order by created_at, id limit 1)
           and not exists (select 1 from printers where inventory_id = $1 and is_default)",
        inv
    )
    .execute(conn)
    .await?;
    Ok(())
}

/// An agent without printers has nothing to print: its credential ends (spec *Revocation*).
async fn revoke_if_idle(conn: &mut PgConnection, agent: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update print_agents set revoked_at = now()
         where id = $1 and revoked_at is null
           and not exists (select 1 from printers where agent_id = $1)",
        agent
    )
    .execute(conn)
    .await?;
    Ok(())
}

/// The inventory's printers, and its agents with the queues they reported.
#[utoipa::path(get, path = "/inventories/{inv}/printers", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "Printers and agents", body = PrintersView),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn list_printers(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<PrintersView>> {
    let mut conn = state.pool.acquire().await?;
    let all = rows(&mut conn, m.inventory_id).await?;
    let agents = sqlx::query!(
        r#"select id, name, version, last_seen_at, queues,
                  coalesce(last_seen_at > now() - interval '90 seconds', false) as "online!"
           from print_agents where inventory_id = $1 and revoked_at is null
           order by created_at, id"#,
        m.inventory_id
    )
    .fetch_all(&mut *conn)
    .await?;
    let agents = agents
        .into_iter()
        .map(|a| {
            let reported: Vec<QueueReport> = serde_json::from_value(a.queues).unwrap_or_default();
            PrinterAgent {
                id: a.id,
                name: a.name,
                version: a.version,
                online: a.online,
                last_seen_at: a.last_seen_at,
                queues: reported
                    .into_iter()
                    .map(|q| AgentQueue {
                        printer_id: all
                            .iter()
                            .find(|p| p.agent_id == a.id && p.queue == q.queue)
                            .map(|p| p.id),
                        queue: q.queue,
                        make_model: q.make_model,
                        media: q.media,
                        media_source: q.media_source,
                    })
                    .collect(),
            }
        })
        .collect();
    Ok(Json(PrintersView {
        printers: all.iter().map(|r| dto(r, &state.config)).collect(),
        agents,
        setup_url: state
            .config
            .public_ui_url
            .as_ref()
            .map(|u| format!("{u}/inv/{}/printers", m.inventory_id)),
    }))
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
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn use_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<NewPrinter>,
) -> AppResult<(StatusCode, Json<Printer>)> {
    let mut v = Validator::new();
    let queue = v.text("queue", &req.queue, 1, 127);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let reported = sqlx::query_scalar!(
        "select queues from print_agents where id = $1 and inventory_id = $2 and revoked_at is null for update",
        req.agent_id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer_agent"))?;
    let reported: Vec<QueueReport> = serde_json::from_value(reported).unwrap_or_default();
    let q = reported
        .iter()
        .find(|r| r.queue == queue)
        .ok_or(AppError::NotFound("queue"))?;
    let (w, l, kind, source) = match (&q.media, q.media_source) {
        (Some(m), Some(s)) => (
            Some(m.width_mm),
            m.length_mm,
            Some(m.kind.as_str()),
            Some(s.as_str()),
        ),
        _ => (None, None, None, None),
    };
    let margins = margins_json(q.media.as_ref())?;
    let name: String = queue.chars().take(100).collect();
    let made = sqlx::query_scalar!(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default,
                               media_width_mm, media_length_mm, media_kind, media_source,
                               media_margins)
         values ($1, $2, $3, $4, $5,
                 not exists (select 1 from printers where inventory_id = $2 and is_default),
                 $6, $7, $8, $9, $10)
         on conflict (agent_id, queue) do nothing
         returning id",
        Uuid::now_v7(),
        m.inventory_id,
        req.agent_id,
        queue,
        name,
        w,
        l,
        kind,
        source,
        margins
    )
    .fetch_optional(&mut *tx)
    .await?;
    let id = match made {
        Some(id) => id,
        None => {
            sqlx::query_scalar!(
                "select id from printers where agent_id = $1 and queue = $2",
                req.agent_id,
                queue
            )
            .fetch_one(&mut *tx)
            .await?
        }
    };
    let printer = one(&mut tx, &state.config, m.inventory_id, id).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(printer)))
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
              (status = 422, description = "validation_failed: a name out of bounds, `is_default: false`, or media out of bounds", body = ErrorBody)))]
pub async fn update_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
    AppJson(req): AppJson<PrinterPatch>,
) -> AppResult<Json<Printer>> {
    let mut v = Validator::new();
    let name = match req.name {
        Patch::Absent => None,
        Patch::Null => {
            v.fail("name", "must not be null");
            None
        }
        Patch::Value(n) => Some(v.text("name", &n, 1, 100)),
    };
    let make_default = match req.is_default {
        Patch::Absent => false,
        Patch::Value(true) => true,
        _ => {
            v.fail("is_default", "make another printer the default instead");
            false
        }
    };
    let content = match req.content {
        Patch::Absent => None,
        Patch::Null => {
            v.fail("content", "must not be null");
            None
        }
        Patch::Value(c) => Some(c),
    };
    let show_name = match req.show_name {
        Patch::Absent => None,
        Patch::Null => {
            v.fail("show_name", "must not be null");
            None
        }
        Patch::Value(s) => Some(s),
    };
    let manual: Option<Option<Media>> = match req.manual_media {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(media) => {
            media.validate(&mut v, "manual_media");
            Some(Some(media))
        }
    };
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    sqlx::query_scalar!(
        "select id from printers where id = $1 and inventory_id = $2 for update",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer"))?;
    if make_default {
        // The old default first, so the partial unique index never sees two.
        sqlx::query!("update printers set is_default = false where inventory_id = $1 and is_default and id <> $2", m.inventory_id, p.id)
            .execute(&mut *tx)
            .await?;
        sqlx::query!("update printers set is_default = true where id = $1", p.id)
            .execute(&mut *tx)
            .await?;
    }
    if let Some(n) = name {
        sqlx::query!("update printers set name = $2 where id = $1", p.id, n)
            .execute(&mut *tx)
            .await?;
    }
    if let Some(c) = content {
        sqlx::query!(
            "update printers set content = $2 where id = $1",
            p.id,
            c.as_str()
        )
        .execute(&mut *tx)
        .await?;
    }
    if let Some(s) = show_name {
        sqlx::query!("update printers set show_name = $2 where id = $1", p.id, s)
            .execute(&mut *tx)
            .await?;
    }
    if let Some(mm) = manual {
        let value = mm
            .map(serde_json::to_value)
            .transpose()
            .map_err(anyhow::Error::from)?;
        sqlx::query!(
            "update printers set manual_media = $2 where id = $1",
            p.id,
            value
        )
        .execute(&mut *tx)
        .await?;
    }
    let printer = one(&mut tx, &state.config, m.inventory_id, p.id).await?;
    tx.commit().await?;
    Ok(Json(printer))
}

/// Remove a printer and its jobs. When it was its agent's last printer, the agent's credential is
/// revoked at once.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody)))]
pub async fn delete_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    let gone = sqlx::query!(
        "delete from printers where id = $1 and inventory_id = $2 returning agent_id",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer"))?;
    promote_default(&mut tx, m.inventory_id).await?;
    revoke_if_idle(&mut tx, gone.agent_id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// **Remove agent**: revoke its credential at once and remove its printers and their jobs.
#[utoipa::path(delete, path = "/inventories/{inv}/printer-agents/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Revoked and removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or agent", body = ErrorBody)))]
pub async fn delete_agent(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    // The row goes, and with it its printers and their jobs: its credential matches nothing.
    sqlx::query_scalar!(
        "delete from print_agents where id = $1 and inventory_id = $2 and revoked_at is null returning id",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer_agent"))?;
    promote_default(&mut tx, m.inventory_id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
