//! Searching an inventory, by word and by meaning.
//!
//! The door a person uses; `ai::retrieve` is the machinery behind it and behind the prompt that
//! "ask taldro" assembles. One retrieval, two doors, so a hit a person sees and a hit the model
//! is told about can never disagree.

use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::ai::retrieve;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ItemDto, PathEntry};

/// The longest search term this route accepts. A term longer than this is not a search, and the
/// `ilike` pattern it would build is a table scan somebody typed by accident.
pub const QUERY_MAX: usize = 200;
/// The most hits one call returns. The clients page by refining the term, not by paging a ranking
/// whose order is only meaningful within one answer.
pub const LIMIT_MAX: i64 = 50;

/// How this item was found. `word` when the term occurs in its name, description or a tag;
/// `meaning` when only the embedding brought it. An item found both ways is `word`, because that
/// is the stronger statement to the person reading the list.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum SearchMatch {
    Word,
    Meaning,
}

impl From<retrieve::Match> for SearchMatch {
    fn from(m: retrieve::Match) -> SearchMatch {
        match m {
            retrieve::Match::Word => SearchMatch::Word,
            retrieve::Match::Meaning => SearchMatch::Meaning,
        }
    }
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
              (status = 422, description = "validation_failed: q is empty or longer than 200 characters, or limit is out of range", body = ErrorBody)))]
pub async fn search(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<SearchQuery>,
) -> AppResult<Json<SearchResults>> {
    let term = q.q.trim();
    if term.is_empty() {
        return Err(AppError::field("q", "must not be empty"));
    }
    if term.chars().count() > QUERY_MAX {
        return Err(AppError::field("q", "must be at most 200 characters"));
    }
    let limit = q.limit.unwrap_or(retrieve::TOP_K as i64);
    if !(1..=LIMIT_MAX).contains(&limit) {
        return Err(AppError::field("limit", "must be between 1 and 50"));
    }

    // One retrieval, two doors: this is the same call the prompt behind `ask` makes, so a hit a
    // person sees and a hit the model is told about can never disagree.
    let hits = retrieve::hits(
        &state.pool,
        state.embeddings.as_deref(),
        m.inventory_id,
        term,
        limit as usize,
    )
    .await?;
    let candidates = retrieve::hydrate(&state.pool, m.inventory_id, &hits).await?;

    let hits = candidates
        .into_iter()
        .map(|c| SearchHit {
            item: c.item,
            path: c.path,
            score: c.score,
            matched: c.matched.into(),
        })
        .collect();
    Ok(Json(SearchResults { hits }))
}
