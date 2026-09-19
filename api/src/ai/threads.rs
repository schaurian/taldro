//! Ask threads: what one person asked about one inventory, kept on this server so a follow-up
//! works on whichever client is to hand.
//!
//! A thread holds the person's own words and the answer as it was returned, and nothing else.
//! The assembled prompt, the candidate list and the item descriptions that went into it are not
//! stored: they are how the answer was produced, not what anybody said.

use axum::Json;
use axum::extract::{Path, State};
use axum::http::StatusCode;
use serde::Serialize;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::ai::ask::AskItem;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};

/// One conversation about one inventory, belonging to one person. Another member of the same
/// inventory cannot see it: a thread is what somebody asked, not what the inventory knows.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ThreadSummary {
    pub id: Uuid,
    /// The first question, cut to 60 characters. Taken from the person's own words rather than
    /// asked of a model: a title is not worth a provider call.
    pub title: String,
    pub message_count: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

/// One turn. `role` is `user` or `assistant`; `body` is what was typed or what came back, never
/// the prompt built around it.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ThreadMessage {
    pub id: Uuid,
    /// `user` or `assistant`.
    pub role: String,
    pub body: String,
    /// For an assistant turn, the items that answer rested on; empty for a question.
    ///
    /// The same shape a fresh answer carries, and hydrated the same way: `ai_messages` stores
    /// ids, because a thread holds references and not copies, and the name and path are read
    /// back at the moment the thread is read. So a conversation reopened a month later draws
    /// links to where things are NOW, and an item that has since been deleted, trashed, or put
    /// somewhere this caller cannot read is simply absent -- the hydration runs under the
    /// caller's membership and cannot reach across an inventory.
    pub items: Vec<AskItem>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

/// One thread with its turns, oldest first.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct Thread {
    pub id: Uuid,
    pub title: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    pub messages: Vec<ThreadMessage>,
}

/// The caller's threads in this inventory, most recently touched first.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct Threads {
    pub threads: Vec<ThreadSummary>,
}

/// The caller's ask threads in this inventory, most recently touched first.
#[utoipa::path(get, path = "/inventories/{inv}/ai/threads", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The caller's threads in this inventory", body = Threads),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn list_threads(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
) -> AppResult<Json<Threads>> {
    Err(AppError::NotImplemented)
}

/// One thread of the caller's, with its turns.
#[utoipa::path(get, path = "/inventories/{inv}/ai/threads/{id}", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The thread and its messages, oldest first", body = Thread),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or the thread is not theirs", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn get_thread(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    Path((_inv, _id)): Path<(Uuid, Uuid)>,
) -> AppResult<Json<Thread>> {
    Err(AppError::NotImplemented)
}

/// Delete one of the caller's threads.
#[utoipa::path(delete, path = "/inventories/{inv}/ai/threads/{id}", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Deleted"),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or the thread is not theirs", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn delete_thread(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    Path((_inv, _id)): Path<(Uuid, Uuid)>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// Delete every thread the caller has in this inventory.
#[utoipa::path(delete, path = "/inventories/{inv}/ai/threads", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 204, description = "Deleted"),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn delete_threads(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
