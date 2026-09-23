//! The request body, on disk, without ever being in memory.
//!
//! Three things had to be true at once. The archive has to be **seekable**, because the census
//! reads the central directory at its end before anything is extracted. It must not be
//! **buffered**, because a body of the size this used to admit -- a hundred megabytes -- in a pod
//! with a 256 MiB limit is the OOM `capacity.rs` exists to close; the ceiling is 12 MiB now
//! (issue #281) and the reasoning is the same one. And it must not be read *inside* the import's transaction,
//! because that would hold the transaction open for the whole upload, idle on a network this
//! process does not control. A spool satisfies all three: the body streams to a file, the census
//! and the replay read it back, and the transaction only ever does database work.
//!
//! The file is created under `TMPDIR` -- `/tmp` in the pod, an `emptyDir` with `sizeLimit: 256Mi`
//! -- and unlinked while the handle is still open, so the kernel reclaims it on every exit path
//! including a `SIGKILL` that no `Drop` would survive. That is what the `tempfile` crate does,
//! and doing it here costs ten lines instead of a dependency. It is POSIX, and this API ships as
//! a Linux container.

use axum::body::Body;
use http_body_util::BodyExt;
use tokio::io::{AsyncSeekExt, AsyncWriteExt};

use crate::error::{AppError, AppResult};

/// The body, spooled, unlinked and rewound to 0.
///
/// `max_bytes` is counted here and not taken on trust from `Content-Length`: a chunked body
/// declares nothing, and a declared length is a number the client chose.
pub async fn to_temp_file(body: Body, max_bytes: usize) -> AppResult<tokio::fs::File> {
    let path = std::env::temp_dir().join(format!("taldro-import-{}.zip", uuid::Uuid::now_v7()));
    let mut file = tokio::fs::OpenOptions::new()
        .create_new(true)
        .read(true)
        .write(true)
        .open(&path)
        .await
        .map_err(|e| AppError::Internal(anyhow::anyhow!("opening the import spool: {e}")))?;
    // Immediately, while the handle is open: from here on the file has no name, so nothing can
    // read it, nothing has to delete it, and a crash cannot leak it.
    if let Err(e) = tokio::fs::remove_file(&path).await {
        tracing::warn!(error = %e, "could not unlink the import spool");
    }

    let mut written: usize = 0;
    let mut body = body;
    // `http-body-util` rather than a stream adapter, because it is already a direct dependency
    // and `Body::frame` is the whole of what this loop needs. Trailers arrive as frames too and
    // are skipped: an archive is data, and a trailer cannot carry any of it.
    while let Some(frame) = body.frame().await {
        let frame =
            frame.map_err(|e| AppError::BadRequest(format!("the body ended early: {e}")))?;
        let Ok(chunk) = frame.into_data() else {
            continue;
        };
        written = written.saturating_add(chunk.len());
        if written > max_bytes {
            // Stop reading. The connection carries an unread body, which `close_on_unread_body`
            // already turns into a `Connection: close` on the response.
            return Err(AppError::PayloadTooLarge);
        }
        file.write_all(&chunk)
            .await
            .map_err(|e| AppError::Internal(anyhow::anyhow!("writing the import spool: {e}")))?;
    }
    file.flush()
        .await
        .map_err(|e| AppError::Internal(anyhow::anyhow!("flushing the import spool: {e}")))?;
    file.seek(std::io::SeekFrom::Start(0))
        .await
        .map_err(|e| AppError::Internal(anyhow::anyhow!("rewinding the import spool: {e}")))?;
    Ok(file)
}
