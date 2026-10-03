//! The four routes of actions from Ask taldro (issue #460). In the contract PR (C1) every one of
//! them answers `501 not_implemented` behind its real role extractor, so a client lane can be
//! built against the published shapes while the API lane writes the bodies. They read nothing,
//! write nothing and spend nothing until then.

use axum::Json;
use axum::extract::{Path, State};
use axum::http::StatusCode;
use uuid::Uuid;

use crate::AppState;
use crate::ai::actions::dto::{ConfirmRequest, ProposalView, UndoResult};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};

/// A proposal as the card draws it, re-validated against the inventory as it is now.
#[utoipa::path(get, path = "/inventories/{inv}/ai/proposals/{id}", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The proposal, with every name and path read now", body = ProposalView),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is a viewer; only an editor reads a proposal", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or no such proposal in this inventory", body = ErrorBody),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed yet", body = ErrorBody)))]
pub async fn get_proposal(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    Path((_inv, _id)): Path<(Uuid, Uuid)>,
) -> AppResult<Json<ProposalView>> {
    Err(AppError::NotImplemented)
}

/// Do it: re-validate every op under the inventory lock and write all of them or none.
#[utoipa::path(post, path = "/inventories/{inv}/ai/proposals/{id}/confirm", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), request_body = ConfirmRequest,
    responses((status = 200, description = "Done: the proposal, state confirmed, with its change", body = ProposalView),
              (status = 400, description = "bad_request: an id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is a viewer; or details.reason plan_items_exceeded (details.limit, details.used), the inventory is over its plan's item limit", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or no such proposal in this inventory", body = ErrorBody),
              (status = 409, description = "proposal_closed: the proposal is confirmed, cancelled or expired; proposal_stale: something changed since the ask, nothing was written, and details.proposal is the proposal as it is now", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the byte limit", body = ErrorBody),
              (status = 422, description = "validation_failed: a choice op without a pick, a pick that is not one of the stored choices, or every op skipped", body = ErrorBody),
              (status = 429, description = "rate_limited: more confirms, cancels and undos per minute than the server allows; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed yet", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_actions_off this server has actions switched off (TALDRO_AI_ACTIONS); or the database is at capacity", body = ErrorBody)))]
pub async fn confirm_proposal(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    Path((_inv, _id)): Path<(Uuid, Uuid)>,
    AppJson(_req): AppJson<ConfirmRequest>,
) -> AppResult<Json<ProposalView>> {
    Err(AppError::NotImplemented)
}

/// Cancel: nothing changes, and the proposal can no longer be confirmed.
#[utoipa::path(post, path = "/inventories/{inv}/ai/proposals/{id}/cancel", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is a viewer", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or no such proposal in this inventory", body = ErrorBody),
              (status = 409, description = "proposal_closed: the proposal is already confirmed, cancelled or expired", body = ErrorBody),
              (status = 429, description = "rate_limited: more confirms, cancels and undos per minute than the server allows; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed yet", body = ErrorBody)))]
pub async fn cancel_proposal(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    Path((_inv, _id)): Path<(Uuid, Uuid)>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// Undo a confirmed change, by the person who confirmed it, within 24 hours. An item changed
/// since is left as it is and named in `left`.
#[utoipa::path(post, path = "/inventories/{inv}/ai/changes/{change}/undo", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("change" = Uuid, Path)),
    responses((status = 200, description = "What was put back and what was left as it is", body = UndoResult),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is a viewer; or details.reason plan_items_exceeded (details.limit, details.used), putting back a trashed item would take the inventory over its plan's item limit, and nothing was put back", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or no change of the caller's in this inventory", body = ErrorBody),
              (status = 409, description = "proposal_closed: the change is already undone, or its 24 hours are over", body = ErrorBody),
              (status = 429, description = "rate_limited: more confirms, cancels and undos per minute than the server allows; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed yet", body = ErrorBody)))]
pub async fn undo_change(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    Path((_inv, _change)): Path<(Uuid, Uuid)>,
) -> AppResult<Json<UndoResult>> {
    Err(AppError::NotImplemented)
}
