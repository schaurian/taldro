pub mod decode;
pub mod handlers;
pub mod strip;

use sqlx::PgTransaction;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::AppState;
use crate::capacity::Budget;
use crate::error::{AppError, AppResult};
use crate::items::model::ImageWrite;
pub use decode::DecodedImage;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(handlers::get_image))
}

/// Decodes and processes an uploaded image off the async runtime. Call before opening a
/// transaction. Takes the write by value so the base64 string can move into the blocking task:
/// decoding megabytes of base64 is CPU-bound too, and doing it on the runtime stalls every other
/// request sharing that worker thread.
///
/// Three steps, and the memory budget sits between the cheap ones and the expensive one:
/// base64 and the header first (415 for a format the API does not take, 413 for an image over
/// the pixel budget, neither of which decodes a pixel); then the budget's permits for this
/// image's estimated peak, or 503 when they do not come in time; then the decode, holding them.
pub async fn prepare(
    write: ImageWrite,
    max_bytes: usize,
    budget: &Budget,
) -> AppResult<DecodedImage> {
    let (bytes, probe) = tokio::task::spawn_blocking(move || {
        let bytes = decode::decode_base64(&write.base64, max_bytes)?;
        // The base64 is a third larger than the bytes it held, and nothing reads it again.
        drop(write);
        let probe = decode::probe(&bytes)?;
        Ok::<_, AppError>((bytes, probe))
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;
    let permit = budget
        .acquire(probe.cost_mib(bytes.len()), "image decode")
        .await?;
    tokio::task::spawn_blocking(move || {
        // Moved in, so the permits go back when this thread is done with the pixels -- not when
        // the request is, which on a timeout or a disconnect is while the decode still runs.
        let _permit = permit;
        decode::decode(bytes, &probe)
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))?
}

pub async fn store(tx: &mut PgTransaction<'_>, item_id: Uuid, img: &DecodedImage) -> AppResult<()> {
    sqlx::query!(
        r#"insert into item_images (item_id, mime, bytes, thumb, size, width, height, updated_at)
           values ($1, $2, $3, $4, $5, $6, $7, now())
           on conflict (item_id) do update
             set mime = excluded.mime, bytes = excluded.bytes, thumb = excluded.thumb,
                 size = excluded.size, width = excluded.width, height = excluded.height, updated_at = now()"#,
        item_id,
        img.mime,
        img.bytes,
        img.thumb,
        img.bytes.len() as i32,
        img.width as i32,
        img.height as i32
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

pub async fn remove(tx: &mut PgTransaction<'_>, item_id: Uuid) -> AppResult<()> {
    sqlx::query!("delete from item_images where item_id = $1", item_id)
        .execute(&mut **tx)
        .await?;
    Ok(())
}
