//! "Ask taldro": a question about one inventory, answered only from the items of that inventory.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::PathEntry;

/// The longest question this API will carry to a provider. Long enough for a paragraph somebody
/// dictated, short enough that it cannot be a document smuggled into a prompt.
pub const QUESTION_MAX: usize = 2000;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct AskRequest {
    /// Continue an existing thread. Omit it to start one; the answer says which.
    pub thread_id: Option<Uuid>,
    pub question: String,
}

/// An item the answer rests on. The clients render these as chips that open the item.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskItem {
    pub id: Uuid,
    pub name: String,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskAnswer {
    /// The thread this turn belongs to; pass it back to ask a follow-up.
    pub thread_id: Uuid,
    /// The answer, in the language of the question. Never an instruction and never a promise to
    /// change anything: this release answers questions and performs no actions.
    pub answer: String,
    /// The items the answer rests on, in the order the answer mentions them. Always items of this
    /// inventory that the caller may read.
    pub items: Vec<AskItem>,
}

/// Ask a question about this inventory.
#[utoipa::path(post, path = "/inventories/{inv}/ai/ask", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = AskRequest,
    responses((status = 200, description = "The answer and the items it rests on", body = AskAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. With details.reason ai_allowance_used the account has spent its free AI actions; with email_unverified the address is not confirmed and this server grants AI to confirmed accounts only", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or thread_id names no thread of theirs", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the byte limit", body = ErrorBody),
              (status = 422, description = "validation_failed: the question is empty or longer than 2000 characters", body = ErrorBody),
              (status = 429, description = "rate_limited: more questions per minute than TALDRO_AI_ASKS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn ask(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppJson(_req): AppJson<AskRequest>,
) -> AppResult<Json<AskAnswer>> {
    Err(AppError::NotImplemented)
}
