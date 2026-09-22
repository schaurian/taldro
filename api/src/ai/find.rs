//! Finding an item you already have, from a photograph (#342).
//!
//! One provider call -- the DRAFT's call, with the draft's prompt and the draft's schema, reused
//! and not forked -- then the draft becomes a search term and this inventory's own embeddings
//! answer it. Everything about money is `ai::ledger`'s and nothing about it is written here.
//!
//! This module is the published contract. The handler answers `501 not_implemented` until the
//! implementation lands: both client lanes are built and tested against exactly these types in
//! the meantime, and each words the `501` the way it words every other failure.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::AiDraft;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ImageWrite, ItemDto, PathEntry};

/// One photograph. The same `image` object item create and update take, and the same one
/// `DraftRequest` takes: a client that already compresses a JPEG for an item sends exactly that,
/// and the byte limit, the `415` and the pixel `413` are the item rules and not new ones.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct FindRequest {
    pub image: ImageWrite,
}

/// Which half found these candidates.
///
/// A client needs it to know what `score` means and what it may say about the answer: only the
/// meaning half can ever be `sure`, so a server without embeddings shows "could be one of these"
/// and never a false "looks like".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum FindMatch {
    /// This server's embeddings; the scores are cosine similarities and `sure` may be true.
    Meaning,
    /// `TALDRO_EMBEDDINGS=off`: the word search, reciprocal-rank scores, `sure` never true.
    Words,
}

/// One item this could be.
///
/// It flattens a whole [`ItemDto`], exactly as `search::SearchHit` does and for the same reason:
/// the result list is the item row both clients already draw, so what a person sees here is byte
/// for byte what they see in the item list and the two cannot drift. `id`, `name`, `number` and
/// `image.thumb_url` are all fields of that object, which is why this struct adds only three
/// things to it.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindCandidate {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. A cosine similarity when `matched` is `meaning` and a reciprocal-rank score
    /// when it is `words`; comparable inside one answer and meaningless between two.
    pub score: f32,
}

/// What a photograph came back as: what it is, what of yours it could be, and whether one of
/// them is worth naming.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindAnswer {
    /// What the provider made of the photograph -- the same object `POST …/ai/draft` returns,
    /// from the same call. "Create it from this photo" fills the form from this and spends
    /// nothing, because the draft is already here.
    pub draft: AiDraft,
    /// Best first, at most five. Empty means nothing in this inventory is close.
    pub candidates: Vec<FindCandidate>,
    /// One candidate stands clear of the rest and is worth naming. Never true on the word path,
    /// and never true when `candidates` is empty.
    pub sure: bool,
    pub matched: FindMatch,
}

/// Find the item(s) this photograph is of, among the ones this inventory already holds.
///
/// `Viewer` and not `Editor`, unlike `ai/draft` and like `ai/ask`: finding what you already own
/// is reading, and a viewer may already spend the covering plan's allowance by asking a
/// question. The WRITE this screen offers afterwards -- "Create it from this photo" -- is the
/// item routes' business and the clients gate it on `caps.write`.
#[utoipa::path(post, path = "/inventories/{inv}/ai/find", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = FindRequest,
    responses((status = 200, description = "The draft, the items it could be, and whether one of them stands clear", body = FindAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or image.base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. details.reason: ai_allowance_used, the account has spent its free AI actions; email_unverified, the address is not confirmed and this server grants the taste to confirmed accounts only; plan_allowance_used (details.resets_at), plan_seats_used (details.seats, details.used), plan_expired (details.expired_at) or plan_no_ai, from the plan that pays for AI in this inventory. NEVER plan_items_exceeded: finding what you already have works at the item limit, and that refusal belongs where the create is", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 429, description = "rate_limited: more AI photographs per minute than TALDRO_AI_DRAFTS_PER_MIN, which is the same brake a draft takes; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn find(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppJson(_req): AppJson<FindRequest>,
) -> AppResult<Json<FindAnswer>> {
    // The contract's window. The implementation PR replaces this whole body; until then both
    // client lanes build against the published shape above and word this the way they word every
    // other failure. The extractors run first and on purpose: an anonymous caller is a 401 and a
    // non-member a 404, so this route never becomes the way to learn which inventories exist.
    Err(AppError::NotImplemented)
}
