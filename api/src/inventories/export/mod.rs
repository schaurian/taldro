//! `GET /inventories/{inv}/export` -- everything in one inventory as one streamed zip.

pub mod archive;
pub mod model;

use std::future::Future;
use std::io;
use std::pin::Pin;
use std::sync::Arc;
use std::task::{Context, Poll};
use std::time::Duration;

use axum::body::{Body, Bytes};
use axum::extract::State;
use axum::http::header;
use axum::response::{IntoResponse, Response};
use futures_lite::StreamExt;
use sqlx::PgPool;
use tokio::io::AsyncWrite;
use tokio::sync::{OwnedSemaphorePermit, Semaphore};
use tokio::time::Sleep;
use tokio_util::io::ReaderStream;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};

/// One export per member per inventory per minute (export design, "Cooldown"). Seconds, as a float, because
/// that is what `make_interval(secs => …)` takes; a test passes 0.0 to disarm it.
pub const COOLDOWN_SECONDS: f64 = 60.0;

/// The duplex pipe between the writer task and the response body, and the export's whole memory
/// footprint besides one item page and one image row. Small on purpose: it is a backpressure
/// window, not a buffer -- the writer blocks here whenever the client stops reading, which is what
/// keeps a slow phone from turning a large inventory into a large allocation.
pub const PIPE_BYTES: usize = 64 * 1024;

/// How long one write into the pipe may make no progress before the export gives up. The client
/// stopped reading: a phone that lost its network, or somebody holding the socket open on purpose.
/// Either way the writer is holding up to one photograph (`TALDRO_MAX_IMAGE_BYTES`, plus sqlx's
/// copy of the row) and a slot, and the request timeout does not reach it -- that covers the
/// handler, which returned long ago, not the body. A minute is far longer than any network that is
/// still delivering takes to drain 64 KiB, and short against how long a stalled export would
/// otherwise live: for ever.
pub const STALL_LIMIT: Duration = Duration::from_secs(60);

/// How many exports this process streams at once. Three. Each holds at most one photograph and
/// sqlx's copy of it -- 20 MiB at the default 10 MiB image limit -- plus one item page and the
/// pipe, so three are 60-odd MiB of the half of the pod's 256 MiB that `capacity` leaves for
/// everything that is not blocking work. The cooldown does not bound this: it limits how often one
/// inventory starts an export, and a member of several inventories starts one in each.
///
/// A cap of its own and not permits from [`crate::capacity::Budget`]: an export holds its photo for
/// as long as the client takes to read it -- up to [`STALL_LIMIT`] -- and budget held that long
/// would turn one slow phone into every login on the server answering 503.
pub const SLOTS: usize = 3;

/// The export gate. Refuses at once rather than waiting: an export lasts minutes, so a waiter
/// would almost never get in within any wait worth making, and the refusal is a 503 with
/// `Retry-After` and a reason the clients can put a sentence to.
#[derive(Clone, Debug)]
pub struct Slots {
    permits: Arc<Semaphore>,
}

impl Default for Slots {
    fn default() -> Self {
        Slots::new()
    }
}

impl Slots {
    pub fn new() -> Slots {
        Slots {
            permits: Arc::new(Semaphore::new(SLOTS)),
        }
    }

    pub fn take(&self) -> AppResult<OwnedSemaphorePermit> {
        self.permits.clone().try_acquire_owned().map_err(|_| {
            tracing::info!(
                slots = SLOTS,
                "an export was refused: every export slot is taken"
            );
            AppError::ExportBusy
        })
    }

    /// How many slots are free. For tests, which need to see a slot come back.
    pub fn available(&self) -> usize {
        self.permits.available_permits()
    }
}

/// The archive as a response body, written by a task of its own behind a pipe.
///
/// **How it ends is the contract.** A body that simply stops is a complete download to every
/// browser and to Android's `ContentResolver`, so a writer that failed half way would hand the
/// person a truncated zip saved as a success. So the writer's result is the body's last word: when
/// the pipe runs dry the body asks the task how it went, and a failure is yielded as an error --
/// which hyper answers by cutting the connection instead of terminating the chunked body, and every
/// client reports as a failed download.
///
/// `slot` is held by the writer, not by the body: a stalled reader keeps only the pipe and its
/// socket once [`STALL_LIMIT`] has ended the writer, never a slot or a photograph.
pub fn stream(
    pool: PgPool,
    inventory_id: Uuid,
    head: model::ExportHead,
    slot: OwnedSemaphorePermit,
    stall: Duration,
) -> Body {
    let (writer, reader) = tokio::io::duplex(PIPE_BYTES);
    // Spawned, not awaited: the response head goes out now, and the archive is produced behind it.
    // When the client disappears the body is dropped, `reader` with it, and the next write here
    // fails -- which ends this task and returns its pooled connection.
    let task = tokio::spawn(async move {
        let _slot = slot;
        let written = archive::write(Stalled::new(writer, stall), pool, inventory_id, head)
            .await
            .map(drop);
        if let Err(e) = &written {
            tracing::warn!(error = format!("{e:#}"), %inventory_id, "the export stream ended early");
        }
        written
    });
    let verdict = futures_lite::stream::once_future(async move {
        let failure = match task.await {
            Ok(Ok(())) => return None,
            Ok(Err(e)) => format!("the export failed: {e:#}"),
            Err(e) => format!("the export task died: {e}"),
        };
        Some(Err::<Bytes, _>(io::Error::other(failure)))
    })
    .filter_map(|last| last);
    Body::from_stream(ReaderStream::new(reader).chain(verdict))
}

/// A writer whose every write must make progress within `limit`. The pipe is the only place the
/// export waits on its client, so this is the one clock the stalled reader runs into.
pub struct Stalled<W> {
    inner: W,
    limit: Duration,
    /// Armed by the first `Pending`, disarmed by any progress.
    deadline: Option<Pin<Box<Sleep>>>,
}

impl<W> Stalled<W> {
    pub fn new(inner: W, limit: Duration) -> Stalled<W> {
        Stalled {
            inner,
            limit,
            deadline: None,
        }
    }

    fn wait<T>(
        &mut self,
        cx: &mut Context<'_>,
        polled: Poll<io::Result<T>>,
    ) -> Poll<io::Result<T>> {
        if polled.is_ready() {
            self.deadline = None;
            return polled;
        }
        let limit = self.limit;
        let deadline = self
            .deadline
            .get_or_insert_with(|| Box::pin(tokio::time::sleep(limit)));
        match deadline.as_mut().poll(cx) {
            Poll::Ready(()) => Poll::Ready(Err(io::Error::new(
                io::ErrorKind::TimedOut,
                format!("the client read nothing for {}s", limit.as_secs_f64()),
            ))),
            Poll::Pending => Poll::Pending,
        }
    }
}

impl<W: AsyncWrite + Unpin> AsyncWrite for Stalled<W> {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &[u8],
    ) -> Poll<io::Result<usize>> {
        let polled = Pin::new(&mut self.inner).poll_write(cx, buf);
        self.wait(cx, polled)
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        let polled = Pin::new(&mut self.inner).poll_flush(cx);
        self.wait(cx, polled)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        let polled = Pin::new(&mut self.inner).poll_shutdown(cx);
        self.wait(cx, polled)
    }
}

/// Takes this member's export slot for this inventory, or says how long is left.
///
/// Keyed on (inventory, user), not on the inventory: a cooldown every member shares is one a
/// viewer -- or a read-only token -- spends for the owner, and one that exports every minute
/// keeps the owner out for good.
///
/// One statement for the common case. The upsert takes the row's lock, so two exports by the same
/// member starting together do not both pass: the second waits for the first to commit, and its
/// `do update ... where` is then judged against the row that holds `now()`, which refuses it and
/// returns nothing. The refused caller pays one extra round trip to read the number it has to
/// report, and only the refused caller.
pub async fn claim(
    pool: &PgPool,
    inventory_id: Uuid,
    user_id: Uuid,
    cooldown_seconds: f64,
) -> AppResult<()> {
    let taken = sqlx::query_scalar!(
        r#"insert into export_cooldowns (inventory_id, user_id, last_export_at)
           values ($1, $2, now())
           on conflict (inventory_id, user_id) do update set last_export_at = now()
           where export_cooldowns.last_export_at
                 <= now() - make_interval(secs => $3::double precision)
           returning inventory_id as "id!""#,
        inventory_id,
        user_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?;
    if taken.is_some() {
        return Ok(());
    }
    // `greatest(1, …)`: the row can tick past the cooldown between the upsert above and this read,
    // and 0 seconds is not an instruction a client can follow.
    let retry_after_seconds = sqlx::query_scalar!(
        r#"select greatest(1, ceil(extract(epoch from
               (last_export_at + make_interval(secs => $3::double precision) - now()))))::int
             as "retry_after!"
           from export_cooldowns where inventory_id = $1 and user_id = $2"#,
        inventory_id,
        user_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?
    // The inventory (or the user) was deleted between the two statements, taking the row with it;
    // the membership check already passed, so the honest answer is the one every other route
    // gives for a vanished inventory.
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
              (status = 429, description = "rate_limited: one export per member per inventory per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 503, description = "unavailable: details.reason export_busy, as many exports as this server runs at once are running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn export_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Response> {
    // Before the cooldown is spent: a head that cannot be read is a failure this route can still
    // answer with a document, and spending the cooldown on it would lock the member out for a
    // minute for nothing.
    //
    // The slot before both: a caller refused because the server is busy must not have spent the
    // member's minute on it either.
    let slot = state.export_slots.take()?;
    let head = model::head(&state.pool, m.inventory_id, m.user.id).await?;
    claim(&state.pool, m.inventory_id, m.user.id, COOLDOWN_SECONDS).await?;
    let file_name = model::file_name(&head.inventory.name, head.exported_at);

    let body = stream(state.pool.clone(), m.inventory_id, head, slot, STALL_LIMIT);
    Ok((
        [
            (header::CONTENT_TYPE, "application/zip".to_owned()),
            (
                header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"{file_name}\""),
            ),
        ],
        body,
    )
        .into_response())
}
