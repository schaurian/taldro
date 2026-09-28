//! Where does this belong? (#374): the place a new item is offered, pre-filled, before it exists.
//!
//! Free. Nothing here calls a provider, reserves an AI action or writes a row: the neighbours come
//! from this server's own embeddings (or its word search), and the tree is the inventory's own.
//! The rules are the spec's (`docs/superpowers/specs/2026-09-25-where-does-this-belong-design.md`):
//! the box its likes already live in; else the newest box; else nothing.

use std::collections::BTreeMap;

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::PathEntry;

/// The new item's words, as the form holds them right now. Nothing else: the place is what is
/// being asked for, and the photograph is not needed -- a draft has already turned it into words.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct PlacementRequest {
    /// May be empty: empty words skip the likes and answer the newest box.
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub properties: BTreeMap<String, String>,
}

/// Which rule chose the place, and therefore which sentence explains it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlacementRule {
    /// Most of the things most like this are in `place`.
    Likes,
    /// Most of the things most like this are not in a box; `place` is null.
    Top,
    /// Nothing alike decided; `place` is the box created most recently.
    Newest,
}

/// A box, as the new-item form shows it: its name, its number, and where it is.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlacementBox {
    pub id: Uuid,
    pub name: String,
    pub number: Option<String>,
    /// The box's ancestors, root first, parent last -- `GET /items/{id}`'s shape. Empty for a box
    /// at the top level.
    pub path: Vec<PathEntry>,
}

/// The place to pre-fill, and why.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct Placement {
    pub rule: PlacementRule,
    /// The box. Null only when `rule` is `top`.
    pub place: Option<PlacementBox>,
    /// How many of the neighbours that counted are in the chosen place. 0 for `newest`.
    pub likes: u32,
    /// How many neighbours counted at all. 0 for `newest`.
    pub of: u32,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct PlacementAnswer {
    /// Null when this inventory has no box: the form keeps the top level.
    pub suggestion: Option<Placement>,
}

/// Where a new item with these words most likely belongs, in this inventory.
///
/// `Editor`, because only an editor creates and the answer has no other use. A read: nothing is
/// written, nothing is billed, nothing moves -- the client pre-fills a field and the person saves.
#[utoipa::path(post, path = "/inventories/{inv}/placement", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = PlacementRequest,
    responses((status = 200, description = "The place to pre-fill and why, or null when this inventory has no box", body = PlacementAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the default body limit", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody)))]
pub async fn suggest_placement(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppJson(_req): AppJson<PlacementRequest>,
) -> AppResult<Json<PlacementAnswer>> {
    // The contract's window (PR P1 of docs/superpowers/plans/2026-09-25-where-does-this-belong.md).
    // Task 6 replaces this body.
    Err(AppError::NotImplemented)
}
