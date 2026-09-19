//! Searching an inventory, by word and by meaning.
//!
//! The door a person uses; `ai::retrieve` is the machinery behind it and behind the prompt that
//! "ask taldro" assembles. One retrieval, two doors, so a hit a person sees and a hit the model
//! is told about can never disagree.

use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ItemDto, PathEntry};

/// How this item was found. `word` when the term occurs in its name, description or a tag;
/// `meaning` when only the embedding brought it. An item found both ways is `word`, because that
/// is the stronger statement to the person reading the list.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum SearchMatch {
    Word,
    Meaning,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct SearchHit {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. Comparable within one answer and meaningless between two, because it is a
    /// reciprocal-rank score over two lists and not a similarity.
    pub score: f32,
    pub matched: SearchMatch,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct SearchResults {
    pub hits: Vec<SearchHit>,
}

#[derive(Debug, serde::Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct SearchQuery {
    /// What to look for. Trimmed; empty is `422`.
    pub q: String,
    /// At most 50, 20 by default.
    pub limit: Option<i64>,
}

/// Search an inventory by word and, when this server computes embeddings, by meaning.
///
/// Not an AI route: no provider is dialled, nothing leaves this server and nothing is billed.
/// `GET /server`'s `ai.smart_search` says whether the `meaning` half exists here.
#[utoipa::path(get, path = "/inventories/{inv}/search", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), SearchQuery),
    responses((status = 200, description = "Word matches and, when this server computes embeddings, matches by meaning beneath them", body = SearchResults),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the query is malformed", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 422, description = "validation_failed: q is empty or longer than 200 characters, or limit is out of range", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn search(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppQuery(_q): AppQuery<SearchQuery>,
) -> AppResult<Json<SearchResults>> {
    Err(AppError::NotImplemented)
}
