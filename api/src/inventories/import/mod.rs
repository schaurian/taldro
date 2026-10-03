//! `POST /inventories/import` -- an export archive back into a new inventory.
//!
//! The mirror of `export/` beside it, and deliberately its opposite in one way: the export trusts
//! its own database and streams out, while the import trusts nothing and reads in. Everything an
//! archive says is attacker-controlled -- its entry names, the sizes it declares, the bytes behind
//! them, the document's own version -- so every failure in this module is a 4xx that names what
//! was wrong, and `AppError::Internal` here is a bug the fuzz job will find.

pub mod archive;
pub mod document;
pub mod entry;
pub mod plan;
pub mod replay;
pub mod spool;

use std::collections::BTreeMap;
use std::sync::Arc;
use std::time::Duration;

use axum::Json;
use axum::body::Body;
use axum::extract::State;
use axum::http::{HeaderMap, StatusCode};
use serde::Serialize;
use sqlx::PgPool;
use tokio::sync::{OwnedSemaphorePermit, Semaphore};
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::capacity::{BLOCKING_WAIT, RETRY_AFTER_SECS};
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::model::InventorySummary;

/// One import per user per minute (issue #207; the shape is the export's cooldown).
pub const COOLDOWN_SECONDS: f64 = 60.0;

/// The body ceiling: 12 MiB of `inventory.json`, zipped. Measured, not guessed (issue #281; the
/// import plan of 2026-09-21, "The measurement"): the fullest realistic item -- every field this
/// API stores set, a two-line name, a paragraph, six properties, four tags -- is 1 342 bytes of
/// JSON, and 20 000 of them, the Teams limit, zip to 4 353 533 bytes. Twelve MiB is three times
/// that rounded down to the MiB, 2.3 times the 25 000-item default limit's 5 444 133 bytes, and
/// under the 13.4 MiB every image route already takes, so neither the UI proxy nor the edge needs
/// an exception for this route. Not configurable, for the reason [`crate::config::SMALL_BODY_LIMIT`]
/// is not. Photographs are never in this body: they follow, one `PATCH /inventories/{inv}/items/{id}`
/// each, which is what lets an inventory of any size restore without one large request.
pub const MAX_IMPORT_BYTES: usize = 12_582_912;

/// The sentence an archive that still carries photographs earns: what a client from before issue
/// #281 sends, told what to do instead rather than imported without its pictures.
///
/// It says "update the app" because of who reads it. Releases 0.14.0 and 0.15.0 ship the Android
/// import that sends the whole archive, and those builds word a 422 naming an entry as
/// `damaged("<entry>: <message>")` -- so this string is the entire instruction that person gets,
/// and "the photographs go separately now" would leave them with no way forward (issue #281,
/// 2026-09-22).
pub const PHOTOGRAPHS_GO_SEPARATELY: &str = "is a photograph: this server takes inventory.json \
     alone and each photograph after it, one at a time, so update the app and import the file again";

/// The receipts' sentence, for the same reason and in the same words: a version-2 export keeps
/// the receipts its purchases point at under `receipts/`, and the clients send each one after the
/// manifest with `POST receipts` (#377).
pub const RECEIPTS_GO_SEPARATELY: &str = "is a receipt: this server takes inventory.json \
     alone and each receipt after it, one at a time, so update the app and import the file again";

/// `inventory.json` may declare, and may decompress to, at most 32 MiB.
///
/// Sized from [`crate::config::Config::import_item_limit`]'s default of 25 000 items: 32 MiB is
/// 1 342 bytes for each of them, and a generous real item -- a two-line name, a paragraph of
/// description, half a dozen properties, a few tags, a number, two ids and three timestamps -- is
/// about a kilobyte of JSON. It is NOT the DTO's theoretical maximum: one item may carry a 10 000
/// character description and a hundred 4 096 character properties, so 25 000 of those would be
/// forty gigabytes. An archive like that cannot be restored on this pod at any ceiling, and the
/// honest answer to it is the 422 this constant produces rather than an OOM.
///
/// **Peak memory an import may now take**, which is what this number is really for: the manifest
/// bytes (32 MiB) plus the `ImportDocument` parsed from them, which in Rust structs is roughly
/// one and a half times the JSON -- call it 80 MiB together -- plus two `usize` vectors the length
/// of the item list. The body itself is never in memory; it is spooled to `/tmp`, and it is at
/// most 12 MiB. So an import stays well inside the pod's 256 MiB while the single slot is held.
///
/// It is the only entry an archive may have, and the one a ratio bomb would hide in; the census
/// refuses an over-size manifest from the central directory, before a byte of it is extracted.
pub const MAX_MANIFEST_BYTES: u64 = 33_554_432;

/// The one route whose deadline is not [`crate::config::REQUEST_TIMEOUT`]. Ten minutes: the
/// rebuild of up to [`crate::config::DEFAULT_IMPORT_ITEM_LIMIT`] items, which is database work
/// that can outlast the 30 s every other route has -- the body itself is at most 12 MiB. It is deliberately the
/// *innermost* of the three deadlines on this path -- the UI proxy waits 620 s and the app waits
/// 660 s -- so that a slow import is answered by this API's own 408 document, with its request
/// id and its code, rather than by a bare gateway timeout that says nothing.
pub const IMPORT_TIMEOUT: Duration = Duration::from_secs(600);

/// How many imports may run in this process at once. One. Two spools and two rebuilds plus everything else
/// the pod holds is a `/tmp` volume filling where no metric watches, and an import is not a thing
/// people do concurrently: the per-user cooldown already says once a minute.
pub const SLOTS: usize = 1;

/// The one-at-a-time gate. A waiter that does not get in inside [`BLOCKING_WAIT`] is told to come
/// back, exactly as [`crate::capacity::Budget`] tells a decode to -- 503 with `Retry-After`,
/// rather than a queue that grows without bound while each waiter holds an open socket.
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

    pub async fn take(&self) -> AppResult<OwnedSemaphorePermit> {
        match tokio::time::timeout(BLOCKING_WAIT, self.permits.clone().acquire_owned()).await {
            Ok(Ok(permit)) => Ok(permit),
            // The semaphore is never closed; this arm exists because `acquire_owned` can say so.
            Ok(Err(_)) => Err(AppError::Internal(anyhow::anyhow!(
                "the import slot semaphore was closed"
            ))),
            Err(_) => {
                tracing::info!(
                    wait_secs = BLOCKING_WAIT.as_secs(),
                    retry_after_secs = RETRY_AFTER_SECS,
                    "an import waited for the slot and was refused"
                );
                Err(AppError::Unavailable)
            }
        }
    }
}

/// Takes this user's import slot, or says how long is left. `export::claim`'s statement pair,
/// against `users` rather than `inventories`: the `update` takes the user's row lock, so two
/// imports starting together do not both pass, and only the refused caller pays the second read.
pub async fn claim(pool: &PgPool, user_id: Uuid, cooldown_seconds: f64) -> AppResult<()> {
    let taken = sqlx::query_scalar!(
        r#"update users set last_import_at = now()
           where id = $1
             and (last_import_at is null
                  or last_import_at <= now() - make_interval(secs => $2::double precision))
           returning id as "id!""#,
        user_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?;
    if taken.is_some() {
        return Ok(());
    }
    let retry_after_seconds = sqlx::query_scalar!(
        r#"select greatest(1, ceil(extract(epoch from
               (last_import_at + make_interval(secs => $2::double precision) - now()))))::int
             as "retry_after!"
           from users where id = $1"#,
        user_id,
        cooldown_seconds
    )
    .fetch_optional(pool)
    .await?
    // The account was deleted between the two statements. It authenticated a moment ago, so this
    // is a race, not a caller error, and 401 is the honest answer to "who are you" now.
    .ok_or(AppError::Unauthorized)?;
    Err(AppError::RateLimited {
        retry_after_seconds: u64::try_from(retry_after_seconds).unwrap_or(1),
    })
}

/// The full path, under the `/api/v1` nest, because `lib.rs`'s timeout layer runs *above* the
/// router and sees the whole URI. Exported so that the layer, the document test and the fuzz
/// configuration all name the same string, and a rename cannot move two of the three.
pub const IMPORT_PATH: &str = "/api/v1/inventories/import";

/// What an import made. The inventory so a client can open it; the counts so a client can say one
/// true sentence about what arrived; the id map, so a client can send each photograph to its item
/// afterwards.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ImportSummary {
    pub inventory: InventorySummary,
    /// Live items. A trashed item is counted in `trashed`, not here.
    pub items: i64,
    pub trashed: i64,
    /// Items whose parent the archive did not carry, placed at the top level instead of refusing
    /// the archive: an export is not a snapshot, and a box deleted while it was being written
    /// leaves its contents behind it. Counted in `items` or `trashed` as well; 0 for any archive
    /// written while nothing moved. Not `required` in the document: a client built before it
    /// existed reads the summary exactly as it did, and one that knows it can say so.
    #[schema(required = false)]
    pub detached: i64,
    /// The archive's item id to the id of the item this import made from it, for every item the
    /// archive carried, trashed ones included. The photographs follow the import one request
    /// each -- `PATCH /inventories/{inv}/items/{id}` with `image` -- and this is how each one
    /// finds its item. Never an id the archive used: two servers importing each other's exports
    /// would otherwise collide on a primary key.
    pub ids: BTreeMap<Uuid, Uuid>,
}

// Why a type exists for the request body at all: the document has to say `type: string,
// format: binary`, which is what both generators read as "raw bytes, not a document". utoipa
// writes a `Vec<u8>` as an array of integers -- a JSON array of numbers is what a client
// generated from that would send -- and `request_body(content = String, ...)` has nowhere to put
// the format. It is inlined at the use site, so neither generator turns a one-word schema into a
// model class of its own. Nothing ever constructs one -- the handler reads the body as a stream --
// so the field is public only to keep it out of the dead-code lint; utoipa's derive needs a field
// to hang the override on and will not take a unit struct.
/// The bytes of the zip.
#[derive(utoipa::ToSchema)]
#[schema(value_type = String, format = Binary)]
pub struct ImportArchive(pub Vec<u8>);

/// An export archive, back into a new inventory owned by the caller.
///
/// Never a merge: the caller becomes the sole owner of a brand new inventory, and the archive's
/// other members do not come across -- an export carries display names and roles and deliberately
/// carries no address, so there is nobody on this server to attach a membership to.
#[utoipa::path(post, path = "/inventories/import", tag = "inventories", security(("bearer" = [])),
    request_body(content = inline(ImportArchive), content_type = "application/zip",
        description = "The zip a GET /inventories/{inv}/export produced, on this server or another one, holding inventory.json alone: at most 12 MiB. Each photograph is uploaded afterwards with PATCH /inventories/{inv}/items/{id}, to the item `ids` names; an archive that still carries a photograph is a 422."),
    responses((status = 201, description = "The new inventory, what arrived in it, and the archive's item ids mapped to the new ones", body = ImportSummary),
              (status = 400, description = "bad_request: the request could not be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a read-only token, or the archive holds more items than this server allows (details.reason)", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body is over 12 MiB", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the body is not declared as a zip", body = ErrorBody),
              (status = 422, description = "validation_failed: the archive is not a taldro export, is damaged, carries more than inventory.json, or contradicts itself; details names the entry, or `format`, or `version`", body = ErrorBody),
              (status = 429, description = "rate_limited: one import per user per 60 seconds; details.retry_after_seconds says how long is left", body = ErrorBody),
              (status = 503, description = "unavailable: another import is running; Retry-After says when to come back", body = ErrorBody,
                  headers(("Retry-After" = String, description = "Seconds to wait")))))]
pub async fn import_inventory(
    State(state): State<AppState>,
    current: CurrentUser,
    headers: HeaderMap,
    body: Body,
) -> AppResult<(StatusCode, Json<ImportSummary>)> {
    // Before anything is read. A content type is free to check and it is the one refusal a
    // client can act on without the archive ever leaving their disk.
    let content_type = headers
        .get(axum::http::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|v| v.split(';').next().unwrap_or(v).trim().to_ascii_lowercase())
        .unwrap_or_default();
    if content_type != "application/zip" && content_type != "application/octet-stream" {
        return Err(AppError::UnsupportedMediaType);
    }

    // The slot before the cooldown, and the cooldown before the body: a caller who is refused for
    // either reason should not first have uploaded the archive, and a caller refused by the slot
    // must not have spent their minute on it.
    let _slot = state.import_slots.take().await?;
    claim(&state.pool, current.id, COOLDOWN_SECONDS).await?;

    let file = spool::to_temp_file(body, MAX_IMPORT_BYTES).await?;
    let (mut archive, census) = archive::open(file).await?;

    let manifest = archive
        .read(
            0,
            census.manifest_size.min(MAX_MANIFEST_BYTES),
            entry::MANIFEST,
        )
        .await?;
    let doc = document::parse(&manifest)?;

    // Before the first insert, and on the document's own count rather than on rows already
    // written: a limit enforced after the work is a rollback, not a limit. It is also before the
    // ordering below, which is the work the limit exists to bound.
    let items = u32::try_from(doc.items.len()).unwrap_or(u32::MAX);
    plan::check_items(items, state.config.import_item_limit)?;
    // The plan's item limit, on the archive's LIVE items: a trashed item arrives trashed, and the
    // count every limit uses skips the trash (plans plan, decided question 16). Against the pool
    // the new inventory joins -- its only owner is the caller -- and before the transaction opens.
    // The number is the manifest's and nothing else: no photograph is part of it. This is the
    // cheap half of the limit -- it refuses an archive that cannot fit before a byte of it is
    // replayed -- and it is not the enforcing half: a create in the same pool can commit while
    // this import runs, which is what the count under the pool's lock below is for.
    let adding = u64::try_from(
        doc.items
            .iter()
            .filter(|item| item.deleted_at.is_none())
            .count(),
    )
    .unwrap_or(u64::MAX);
    {
        let mut conn = state.pool.acquire().await?;
        crate::plan::guard::check_import(
            &mut conn,
            &state.plans,
            current.id,
            adding,
            time::OffsetDateTime::now_utc(),
        )
        .await?;
    }

    // The tree, ordered BEFORE the transaction opens. It is pure CPU over the whole manifest, and
    // inside `pool.begin()` it was CPU spent with a connection checked out, a transaction open and
    // the single import slot held -- for a document that might still turn out to be a loop.
    let order = replay::order(&doc)?;

    let mut tx = state.pool.begin().await?;
    let built = replay::inventory_and_items(&mut tx, current.id, &doc, &order).await?;
    replay::retired_numbers(&mut tx, built.inventory_id, &doc, built.next_number).await?;
    replay::trash(&mut tx, &doc, &built.ids).await?;
    // The pool's lock, and the count again under it, inside this transaction -- the restore's
    // rule (`items::trash::restore_item`), for the same reason: the check above ran on a
    // connection of its own before this transaction existed, so a create or another import in the
    // same pool can commit between the two and the archive would land on top of it. Only a count
    // taken under the lock, where the rows this import wrote already count, is true at commit
    // time. A refusal here rolls the whole import back, which is the contract the clients repeat
    // -- nothing was created, an import is all or nothing -- rather than a new exception to it.
    // It is taken after the rows are written and after `replay::trash` (a trashed item counts
    // against no limit), so the lock is held for the two statements at the end of the transaction
    // rather than for the whole replay.
    //
    // The lock order this keeps: the `users` row first -- the foreign keys of `inventories` and
    // `memberships` took it FOR KEY SHARE above -- and class 4 after it, never the other way
    // round. Nothing on this path takes the customer's lock (class 3): `check_import` and
    // `plan::guard::lock` only read.
    let limits = crate::plan::guard::lock(
        &mut tx,
        &state.plans,
        built.inventory_id,
        time::OffsetDateTime::now_utc(),
    )
    .await?;
    crate::plan::guard::check_import_again(&mut tx, &limits, adding).await?;
    let inventory =
        crate::inventories::model::summary(&mut *tx, built.inventory_id, current.id).await?;
    // The one commit. Every `?` above drops `tx`, which rolls back -- which is what makes the
    // promise the clients repeat ("nothing was created") true by construction rather than by
    // cleanup code somebody has to remember to write.
    tx.commit().await?;
    // The imported items are rows no item write enqueued, and with embeddings on a meaning search
    // reads `item_embeddings` alone: without this they stay invisible to find-by-photo and to the
    // meaning half of search until the next boot's backfill. After the commit, because the
    // catch-up reads what is committed; off the request path, because a whole inventory is minutes
    // of forward passes.
    if let Some(embeddings) = &state.embeddings {
        embeddings.spawn_catch_up();
    }

    tracing::info!(
        inventory_id = %built.inventory_id,
        items = built.items,
        trashed = built.trashed,
        detached = built.detached,
        "an inventory was imported"
    );
    Ok((
        StatusCode::CREATED,
        Json(ImportSummary {
            inventory,
            items: built.items,
            trashed: built.trashed,
            detached: built.detached,
            ids: built.ids,
        }),
    ))
}
