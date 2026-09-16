//! `GET /inventories/{inv}/export` -- everything in one inventory as one streamed zip.

pub mod archive;
pub mod model;

use axum::body::Body;
use axum::extract::State;
use axum::http::header;
use axum::response::{IntoResponse, Response};
use sqlx::PgPool;
use tokio_util::io::ReaderStream;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};

/// One export per inventory per minute (export design, "Cooldown"). Seconds, as a float, because
/// that is what `make_interval(secs => …)` takes; a test passes 0.0 to disarm it.
pub const COOLDOWN_SECONDS: f64 = 60.0;

/// The duplex pipe between the writer task and the response body, and the export's whole memory
/// footprint besides one item page and one image row. Small on purpose: it is a backpressure
/// window, not a buffer -- the writer blocks here whenever the client stops reading, which is what
/// keeps a slow phone from turning a large inventory into a large allocation.
pub const PIPE_BYTES: usize = 64 * 1024;

/// Takes this inventory's export slot, or says how long is left.
///
/// One statement for the common case. The `update` takes the inventory's row lock, so two exports
/// starting together do not both pass: the second waits for the first to commit and then
/// re-evaluates its `where` against the new row, which by then holds `now()`. The refused caller
/// pays one extra round trip to read the number it has to report, and only the refused caller.
pub async fn claim(pool: &PgPool, inventory_id: Uuid, cooldown_seconds: f64) -> AppResult<()> {
    let taken = sqlx::query_scalar!(
        r#"update inventories set last_export_at = now()
           where id = $1
             and (last_export_at is null
                  or last_export_at <= now() - make_interval(secs => $2::double precision))
           returning id as "id!""#,
        inventory_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?;
    if taken.is_some() {
        return Ok(());
    }
    // `greatest(1, …)`: the row can tick past the cooldown between the update above and this read,
    // and 0 seconds is not an instruction a client can follow.
    let retry_after_seconds = sqlx::query_scalar!(
        r#"select greatest(1, ceil(extract(epoch from
               (last_export_at + make_interval(secs => $2::double precision) - now()))))::int
             as "retry_after!"
           from inventories where id = $1"#,
        inventory_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?
    // The inventory was deleted between the two statements; the membership check already passed,
    // so the honest answer is the one every other route gives for a vanished inventory.
    .ok_or(AppError::NotFound("inventory"))?;
    Err(AppError::RateLimited {
        // The `greatest(1, …)` above already rules out zero and anything below it; this is the
        // cast to the width `Retry-After` is built from, not a second opinion about the value.
        retry_after_seconds: u64::try_from(retry_after_seconds).unwrap_or(1),
    })
}

/// Everything in one inventory as one zip: `inventory.json` and one entry per photo.
#[utoipa::path(get, path = "/inventories/{inv}/export", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The archive, streamed; the file name is in Content-Disposition", content_type = "application/zip"),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 429, description = "rate_limited: one export per inventory per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody)))]
pub async fn export_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Response> {
    // Before the cooldown is spent: a head that cannot be read is a failure this route can still
    // answer with a document, and spending the slot on it would lock the inventory out for a
    // minute for nothing.
    let head = model::head(&state.pool, m.inventory_id, m.user.id).await?;
    claim(&state.pool, m.inventory_id, COOLDOWN_SECONDS).await?;
    let file_name = model::file_name(&head.inventory.name, head.exported_at);

    let (writer, reader) = tokio::io::duplex(PIPE_BYTES);
    let pool = state.pool.clone();
    let inventory_id = m.inventory_id;
    // Spawned, not awaited: the response head goes out now, and the archive is produced behind it.
    // When the client disappears the body is dropped, `reader` with it, and the next write here
    // fails -- which ends this task and returns its pooled connection. That is the only stop
    // condition it needs.
    tokio::spawn(async move {
        if let Err(e) = archive::write(writer, pool, inventory_id, head).await {
            tracing::warn!(error = format!("{e:#}"), %inventory_id, "the export stream ended early");
        }
    });

    Ok((
        [
            (header::CONTENT_TYPE, "application/zip".to_owned()),
            (
                header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"{file_name}\""),
            ),
        ],
        Body::from_stream(ReaderStream::new(reader)),
    )
        .into_response())
}
