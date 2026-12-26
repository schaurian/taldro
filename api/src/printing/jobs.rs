//! Print jobs (spec *Printing*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use base64::Engine;
use serde::{Deserialize, Serialize};
use sqlx::{PgConnection, PgPool, Postgres, Transaction};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Owner, Viewer};
use crate::inventories::model::Role;
use crate::items::model::ItemPath;
use crate::items::queries;
use crate::labels::{self, LabelText, Options};
use crate::printing::dto::{
    AgentJob, JobState, LabelContent, Media, MediaSource, PrintJob, PrintJobs, PrintQueued,
    PrintRequest,
};
use crate::printing::printers::{self, PrinterRow};
use crate::printing::{JobPath, PrinterPath};

/// At most this many waiting jobs per inventory (spec *Security and limits*).
pub const MAX_WAITING: i64 = 500;

/// A job is redrawn for a swapped roll at most this often (decided question 11).
pub const MAX_REDRAWS: u32 = 3;

/// What a job was asked for, and -- until it finishes -- its words, for a redraw.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub(crate) struct JobOptions {
    pub content: LabelContent,
    pub show_name: bool,
    pub large: bool,
    #[serde(default)]
    pub redraws: u32,
    #[serde(default)]
    pub label: Option<LabelText>,
}

/// The media a job was drawn for, and where that reading came from.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub(crate) struct JobMedia {
    #[serde(flatten)]
    pub media: Media,
    pub source: MediaSource,
    /// The drawn page's length (`Layout::page_h`).
    pub page_length_mm: f32,
}

/// Draws a label on a blocking thread: a render is pure CPU, and the async workers serve every
/// other request meanwhile. The caller still holds its transaction, and with it the inventory
/// lock where it took one: the ceiling is counted and the job inserted under that one lock, and
/// the QR carries the tag made under it. The render is bounded (a few passes over the words, see
/// `labels::fit`'s glyph-lookup test), so the lock is held for milliseconds, not seconds.
async fn render(
    media: Media,
    opts: Options,
    text: LabelText,
) -> AppResult<Result<labels::Rendered, labels::fit::Unfit>> {
    tokio::task::spawn_blocking(move || labels::render(&media, &opts, &text))
        .await
        .map_err(|e| anyhow::Error::from(e).into())
}

pub(crate) async fn check_ceiling(conn: &mut PgConnection, inv: Uuid) -> AppResult<()> {
    let waiting = sqlx::query_scalar!(
        r#"select count(*) as "n!" from print_jobs where inventory_id = $1 and state = 'waiting'"#,
        inv
    )
    .fetch_one(conn)
    .await?;
    if waiting >= MAX_WAITING {
        return Err(AppError::PrintQueueFull);
    }
    Ok(())
}

/// Draws the label, stores the job, commits, wakes the agent. A label that does not fit is
/// refused here, before anything is stored (the caller's transaction rolls back with it).
#[allow(clippy::too_many_arguments)]
pub(crate) async fn enqueue(
    state: &AppState,
    mut tx: Transaction<'_, Postgres>,
    inv: Uuid,
    printer: &PrinterRow,
    media: (Media, MediaSource),
    item_id: Option<Uuid>,
    user: Uuid,
    opts: Options,
    text: LabelText,
) -> AppResult<PrintJob> {
    let drawn = render(media.0, opts, text.clone())
        .await?
        .map_err(|why| match why {
            labels::fit::Unfit::TooSmall => AppError::LabelTooSmall,
            labels::fit::Unfit::Unsettable => AppError::LabelUnsettable,
        })?;
    let id = Uuid::now_v7();
    let options = serde_json::to_value(JobOptions {
        content: opts.content,
        show_name: opts.show_name,
        large: opts.large,
        redraws: 0,
        label: Some(text),
    })
    .map_err(anyhow::Error::from)?;
    let media_json = serde_json::to_value(JobMedia {
        media: media.0,
        source: media.1,
        page_length_mm: drawn.layout.page_h,
    })
    .map_err(anyhow::Error::from)?;
    sqlx::query!(
        "insert into print_jobs (id, inventory_id, printer_id, item_id, created_by, options, media, pdf)
         values ($1, $2, $3, $4, $5, $6, $7, $8)",
        id,
        inv,
        printer.id,
        item_id,
        user,
        options,
        media_json,
        drawn.pdf
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    state.print_wake.notify(printer.agent_id);
    metrics::counter!("taldro_print_jobs_total", "state" => "waiting").increment(1);
    let mut conn = state.pool.acquire().await?;
    get(&mut conn, inv, id).await
}

struct JobRow {
    id: Uuid,
    printer_id: Uuid,
    printer_name: String,
    item_id: Option<Uuid>,
    item_name: Option<String>,
    state: String,
    reason: Option<String>,
    created_at: time::OffsetDateTime,
    sent_at: Option<time::OffsetDateTime>,
    finished_at: Option<time::OffsetDateTime>,
}

impl From<JobRow> for PrintJob {
    fn from(r: JobRow) -> PrintJob {
        PrintJob {
            id: r.id,
            printer_id: r.printer_id,
            printer_name: r.printer_name,
            item_id: r.item_id,
            item_name: r.item_name,
            state: JobState::parse(&r.state).unwrap_or(JobState::Failed),
            reason: r.reason,
            created_at: r.created_at,
            sent_at: r.sent_at,
            finished_at: r.finished_at,
        }
    }
}

pub(crate) async fn get(conn: &mut PgConnection, inv: Uuid, id: Uuid) -> AppResult<PrintJob> {
    let row = sqlx::query_as!(
        JobRow,
        r#"select j.id, j.printer_id, p.name as printer_name, j.item_id, i.name as "item_name?",
                  j.state, j.reason, j.created_at, j.sent_at, j.finished_at
           from print_jobs j join printers p on p.id = j.printer_id left join items i on i.id = j.item_id
           where j.id = $1 and j.inventory_id = $2"#,
        id,
        inv
    )
    .fetch_optional(conn)
    .await?
    .ok_or(AppError::NotFound("print_job"))?;
    Ok(row.into())
}

/// Print the item's label on the default printer, or on `printer_id`. Gives the item a taldro QR
/// tag if it has none (as `tags/generate` does), draws the label for the printer's loaded labels
/// and queues it.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/print", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    request_body = PrintRequest,
    responses((status = 202, description = "The job, waiting for its agent", body = PrintQueued),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason no_printer, media_unknown, label_too_small, label_text_unsettable or print_queue_full", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: the item already holds the maximum number of tags", body = ErrorBody)))]
pub async fn print_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
    AppJson(req): AppJson<PrintRequest>,
) -> AppResult<(StatusCode, Json<PrintQueued>)> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    let printer = printers::pick(&mut tx, m.inventory_id, req.printer_id).await?;
    let media = printer.media().ok_or(AppError::PrinterMediaUnknown)?;
    check_ceiling(&mut tx, m.inventory_id).await?;
    let tag = crate::items::handlers::ensure_generated_tag(&mut tx, m.inventory_id, p.id).await?;
    let item = sqlx::query!(
        r#"select i.name,
                  (select t.tag from item_tags t where t.item_id = i.id and t.kind = 'number') as "number?"
           from items i where i.id = $1"#,
        p.id
    )
        .fetch_one(&mut *tx)
        .await?;
    // A number when the item has one; its name otherwise ("with item numbering off, number
    // means the name").
    let text = LabelText {
        link: state.config.tag_link(&tag).unwrap_or(tag),
        primary: item.number.clone().unwrap_or_else(|| item.name.clone()),
        primary_is_number: item.number.is_some(),
        name: item.number.is_some().then(|| item.name.clone()),
    };
    let opts = Options {
        content: req.content.unwrap_or_else(|| printer.content()),
        show_name: req.show_name.unwrap_or(printer.show_name),
        large: req.large.unwrap_or(false),
    };
    let job = enqueue(
        &state,
        tx,
        m.inventory_id,
        &printer,
        media,
        Some(p.id),
        m.user.id,
        opts,
        text,
    )
    .await?;
    Ok((StatusCode::ACCEPTED, Json(PrintQueued { job })))
}

/// **Test print**: a sample label (a QR code for the inventory's page and the words "taldro test").
#[utoipa::path(post, path = "/inventories/{inv}/printers/{id}/test", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 202, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason media_unknown, label_too_small, label_text_unsettable or print_queue_full", body = ErrorBody)))]
pub async fn test_print(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<(StatusCode, Json<PrintJob>)> {
    let mut tx = state.pool.begin().await?;
    // The same lock `print_item` counts the ceiling under: without it two prints at once could
    // both see 499 waiting.
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    let printer = printers::pick(&mut tx, m.inventory_id, Some(p.id)).await?;
    let media = printer.media().ok_or(AppError::PrinterMediaUnknown)?;
    check_ceiling(&mut tx, m.inventory_id).await?;
    let link = state.config.public_ui_url.as_ref().map_or_else(
        || m.inventory_id.to_string(),
        |u| format!("{u}/inv/{}", m.inventory_id),
    );
    let text = LabelText {
        link,
        primary: "taldro test".to_owned(),
        primary_is_number: false,
        name: None,
    };
    let opts = Options {
        content: printer.content(),
        show_name: false,
        large: false,
    };
    let job = enqueue(
        &state,
        tx,
        m.inventory_id,
        &printer,
        media,
        None,
        m.user.id,
        opts,
        text,
    )
    .await?;
    Ok((StatusCode::ACCEPTED, Json(job)))
}

/// A printer's waiting jobs and those that finished in the last 30 days, newest first, at most 200.
#[utoipa::path(get, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The jobs", body = PrintJobs),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody)))]
pub async fn list_printer_jobs(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<Json<PrintJobs>> {
    let mut conn = state.pool.acquire().await?;
    printers::pick(&mut conn, m.inventory_id, Some(p.id)).await?;
    let rows = sqlx::query_as!(
        JobRow,
        r#"select j.id, j.printer_id, pr.name as printer_name, j.item_id, i.name as "item_name?",
                  j.state, j.reason, j.created_at, j.sent_at, j.finished_at
           from print_jobs j join printers pr on pr.id = j.printer_id left join items i on i.id = j.item_id
           where j.printer_id = $1
             and (j.state in ('waiting', 'sent') or j.finished_at > now() - interval '30 days')
           order by j.created_at desc, j.id desc
           limit 200"#,
        p.id
    )
    .fetch_all(&mut *conn)
    .await?;
    Ok(Json(PrintJobs {
        jobs: rows.into_iter().map(Into::into).collect(),
    }))
}

/// **Cancel all**: every waiting job of this printer.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody)))]
pub async fn cancel_all_jobs(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut conn = state.pool.acquire().await?;
    printers::pick(&mut conn, m.inventory_id, Some(p.id)).await?;
    let done = sqlx::query!(
        "update print_jobs set state = 'cancelled', finished_at = now(), pdf = null, options = options - 'label'
         where printer_id = $1 and state = 'waiting'",
        p.id
    )
    .execute(&mut *conn)
    .await?
    .rows_affected();
    metrics::counter!("taldro_print_jobs_total", "state" => "cancelled").increment(done);
    Ok(StatusCode::NO_CONTENT)
}

/// One job's state, for the note after a save.
#[utoipa::path(get, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 200, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody)))]
pub async fn get_print_job(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(j): AppPath<JobPath>,
) -> AppResult<Json<PrintJob>> {
    let mut conn = state.pool.acquire().await?;
    Ok(Json(get(&mut conn, m.inventory_id, j.job).await?))
}

/// Cancel a waiting job.
///
/// An owner can also cancel a job its agent took more than 90 s ago without
/// a result, once the agent itself has been silent for 90 s: one that would
/// otherwise show "sent" for good. An agent that still reports is still
/// waiting on CUPS, which may yet print the label.
#[utoipa::path(delete, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody),
              (status = 409, description = "conflict: details.reason job_not_waiting -- the job finished, or its agent took it (an owner can cancel it once it has had no result for 90 s and its agent has been silent for 90 s)", body = ErrorBody)))]
pub async fn cancel_job(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(j): AppPath<JobPath>,
) -> AppResult<StatusCode> {
    let done = sqlx::query!(
        "update print_jobs set state = 'cancelled', finished_at = now(), pdf = null, options = options - 'label'
         where id = $1 and inventory_id = $2
           and (state = 'waiting'
                or ($3 and state = 'sent' and sent_at < now() - interval '90 seconds'
                    and not exists (
                        select 1 from printers p join print_agents a on a.id = p.agent_id
                        where p.id = print_jobs.printer_id
                          and a.last_seen_at > now() - interval '90 seconds')))",
        j.job,
        m.inventory_id,
        m.role == Role::Owner
    )
    .execute(&state.pool)
    .await?
    .rows_affected();
    if done == 0 {
        let exists = sqlx::query_scalar!(
            r#"select exists (select 1 from print_jobs where id = $1 and inventory_id = $2) as "e!""#,
            j.job,
            m.inventory_id
        )
        .fetch_one(&state.pool)
        .await?;
        return Err(if exists {
            AppError::PrintJobNotWaiting
        } else {
            AppError::NotFound("print_job")
        });
    }
    metrics::counter!("taldro_print_jobs_total", "state" => "cancelled").increment(1);
    Ok(StatusCode::NO_CONTENT)
}

/// The next job for `agent`: its own printers' waiting jobs, oldest first -- and first of all a
/// job it took more than 90 s ago without a result, which only a crashed agent leaves behind
/// (decided question 5). `for update skip locked` so two long-polls never take the same job.
pub(crate) async fn take(pool: &PgPool, agent: Uuid) -> AppResult<Option<AgentJob>> {
    let row = sqlx::query!(
        r#"with next as (
               select j.id from print_jobs j join printers p on p.id = j.printer_id
               where p.agent_id = $1
                 and (j.state = 'waiting' or (j.state = 'sent' and j.sent_at < now() - interval '90 seconds'))
               order by (j.state = 'sent') desc, j.created_at, j.id
               limit 1
               for update of j skip locked
           )
           update print_jobs j set state = 'sent', sent_at = now()
           from next, printers p
           where j.id = next.id and p.id = j.printer_id
           returning j.id, p.queue, j.media, j.pdf as "pdf!""#,
        agent
    )
    .fetch_optional(pool)
    .await?;
    let Some(row) = row else { return Ok(None) };
    let media: JobMedia = serde_json::from_value(row.media).map_err(anyhow::Error::from)?;
    Ok(Some(AgentJob {
        job_id: row.id,
        queue: row.queue,
        media: media.media,
        media_source: media.source,
        page_length_mm: media.page_length_mm,
        pdf_base64: base64::engine::general_purpose::STANDARD.encode(row.pdf),
    }))
}

/// `a-z`, `0-9`, `-`, `_`, 1 to 100: a CUPS reason keyword, never prose from anywhere.
pub(crate) fn valid_reason(r: &str) -> bool {
    (1..=100).contains(&r.len())
        && r.bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_')
}

/// `printed` or `failed`, for a job this agent is printing. Final: the PDF and the words go.
pub(crate) async fn finish(
    pool: &PgPool,
    job: Uuid,
    agent: Uuid,
    state: &str,
    reason: Option<&str>,
) -> AppResult<()> {
    let done = sqlx::query!(
        r#"update print_jobs j
           set state = $3, reason = $4, finished_at = now(), pdf = null, options = j.options - 'label'
           from printers p
           where j.id = $1 and p.id = j.printer_id and p.agent_id = $2 and j.state = 'sent'"#,
        job,
        agent,
        state,
        reason
    )
    .execute(pool)
    .await?
    .rows_affected();
    if done == 0 {
        return Err(AppError::NotFound("print_job"));
    }
    metrics::counter!("taldro_print_jobs_total", "state" => state.to_owned()).increment(1);
    Ok(())
}

/// A swapped roll: the printer learns what is loaded, and the job is drawn again for it and
/// handed out again -- or fails, after `MAX_REDRAWS`, or when the new labels are too small.
pub(crate) async fn redraw(
    state: &AppState,
    job: Uuid,
    agent: Uuid,
    media: Media,
) -> AppResult<()> {
    let mut tx = state.pool.begin().await?;
    let row = sqlx::query!(
        r#"select j.options, j.media, p.id as printer_id
           from print_jobs j join printers p on p.id = j.printer_id
           where j.id = $1 and p.agent_id = $2 and j.state = 'sent'
           for update of j"#,
        job,
        agent
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("print_job"))?;
    let mut opts: JobOptions = serde_json::from_value(row.options).map_err(anyhow::Error::from)?;
    let old: JobMedia = serde_json::from_value(row.media).map_err(anyhow::Error::from)?;
    let source = if old.source == MediaSource::Manual {
        MediaSource::Printer
    } else {
        old.source
    };
    sqlx::query!(
        "update printers set media_width_mm = $2, media_length_mm = $3, media_kind = $4, media_source = $5,
                             media_margins = $6
         where id = $1",
        row.printer_id,
        media.width_mm,
        media.length_mm,
        media.kind.as_str(),
        source.as_str(),
        super::printers::margins_json(Some(&media))?
    )
    .execute(&mut *tx)
    .await?;
    opts.redraws += 1;
    let label = opts
        .label
        .clone()
        .ok_or_else(|| anyhow::anyhow!("a sent job keeps its words"))?;
    let drawn = if opts.redraws > MAX_REDRAWS {
        Err("media_changed")
    } else {
        render(
            media,
            Options {
                content: opts.content,
                show_name: opts.show_name,
                large: opts.large,
            },
            label,
        )
        .await?
        .map_err(|why| match why {
            labels::fit::Unfit::TooSmall => "label_too_small",
            labels::fit::Unfit::Unsettable => "label_text_unsettable",
        })
    };
    let options = serde_json::to_value(&opts).map_err(anyhow::Error::from)?;
    match drawn {
        Ok(r) => {
            let media_json = serde_json::to_value(JobMedia {
                media,
                source,
                page_length_mm: r.layout.page_h,
            })
            .map_err(anyhow::Error::from)?;
            sqlx::query!(
                "update print_jobs set state = 'waiting', sent_at = null, pdf = $2, media = $3, options = $4 where id = $1",
                job,
                r.pdf,
                media_json,
                options
            )
            .execute(&mut *tx)
            .await?;
            metrics::counter!("taldro_print_jobs_total", "state" => "media_changed").increment(1);
        }
        Err(reason) => {
            sqlx::query!(
                "update print_jobs set state = 'failed', reason = $2, finished_at = now(), pdf = null,
                        options = $3::jsonb - 'label'
                 where id = $1",
                job,
                reason,
                options
            )
            .execute(&mut *tx)
            .await?;
            metrics::counter!("taldro_print_jobs_total", "state" => "failed").increment(1);
        }
    }
    tx.commit().await?;
    state.print_wake.notify(agent);
    Ok(())
}
