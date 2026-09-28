//! Where does this belong? (#374): the place a new item is offered, pre-filled, before it exists.
//!
//! Free. Nothing here calls a provider, reserves an AI action or writes a row: the neighbours come
//! from this server's own embeddings (or its word search), and the tree is the inventory's own.
//! The rules are the spec's (`docs/superpowers/specs/2026-09-25-where-does-this-belong-design.md`):
//! the box its likes already live in; else the newest box; else nothing.

use std::collections::{BTreeMap, HashMap};

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use uuid::Uuid;

use crate::AppState;
use crate::ai::find::FindMatch;
use crate::ai::retrieve;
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
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<PlacementRequest>,
) -> AppResult<Json<PlacementAnswer>> {
    let suggestion = suggest(&state, m.inventory_id, &req).await?;
    let rule = match &suggestion {
        Some(p) => match p.rule {
            PlacementRule::Likes => "likes",
            PlacementRule::Top => "top",
            PlacementRule::Newest => "newest",
        },
        None => "none",
    };
    // The live mix of rules; no content. How often rule 1 decides is the number that says
    // whether tier two would ever pay for itself (spec, *Tier two is deferred*).
    metrics::counter!("taldro_placements_total", "rule" => rule).increment(1);
    Ok(Json(PlacementAnswer { suggestion }))
}

/// The three rules, in order: the likes, the newest box, nothing.
pub async fn suggest(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<Option<Placement>> {
    let words = crate::ai::find::term(&req.name, &req.description, &req.properties);
    if !words.is_empty() {
        let (neighbours, matched) = neighbours(state, inventory_id, req, &words).await?;
        match vote(&neighbours, matched) {
            Vote::Box { id, likes, of } => {
                if let Some(place) = describe(&state.pool, inventory_id, id).await? {
                    return Ok(Some(Placement {
                        rule: PlacementRule::Likes,
                        place: Some(place),
                        likes,
                        of,
                    }));
                }
            }
            Vote::Top { likes, of } => {
                return Ok(Some(Placement {
                    rule: PlacementRule::Top,
                    place: None,
                    likes,
                    of,
                }));
            }
            Vote::Nothing => {}
        }
    }
    if let Some(id) = newest_box(&state.pool, inventory_id).await?
        && let Some(place) = describe(&state.pool, inventory_id, id).await?
    {
        return Ok(Some(Placement {
            rule: PlacementRule::Newest,
            place: Some(place),
            likes: 0,
            of: 0,
        }));
    }
    Ok(None)
}

/// The nearest items and where they are. Meaning when this server has embeddings and the words
/// embed; otherwise the word search over the NAME alone.
///
/// Only the current model's rows are asked (`retrieve::meaning_scored`'s `model`), as find asks:
/// [`NEIGHBOUR_FLOOR`] is a cosine of THIS model, and a stale row's score is on another scale.
async fn neighbours(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
    words: &str,
) -> AppResult<(Vec<Neighbour>, FindMatch)> {
    let (scored, matched) = match state.embeddings.as_deref() {
        Some(embeddings) => {
            let text = crate::ai::embed::query_text(words);
            let embedder = embeddings.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => (
                    retrieve::meaning_scored(
                        &state.pool,
                        inventory_id,
                        &v,
                        embeddings.embedder().model(),
                        NEIGHBOURS,
                    )
                    .await?,
                    FindMatch::Meaning,
                ),
                // A model that failed on one query is a narrower answer, not a failed request.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a placement failed; word neighbours only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    by_words(state, inventory_id, req).await?
                }
            }
        }
        None => by_words(state, inventory_id, req).await?,
    };
    let ids: Vec<Uuid> = scored.iter().map(|(id, _)| *id).collect();
    let places = places(&state.pool, inventory_id, &ids).await?;
    let neighbours = scored
        .into_iter()
        .filter_map(|(id, score)| {
            places.get(&id).map(|parent| Neighbour {
                score,
                parent: *parent,
            })
        })
        .collect();
    Ok((neighbours, matched))
}

/// The word search's best for the name alone. A description's words would match everything
/// that shares an adjective with it.
async fn by_words(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<(Vec<(Uuid, f32)>, FindMatch)> {
    let name = crate::ai::find::term(&req.name, "", &BTreeMap::new());
    if name.is_empty() {
        return Ok((Vec::new(), FindMatch::Words));
    }
    let hits = retrieve::hits(&state.pool, None, inventory_id, &name, NEIGHBOURS as usize).await?;
    Ok((
        hits.into_iter().map(|h| (h.id, h.score)).collect(),
        FindMatch::Words,
    ))
}

/// How many nearest items are asked. The issue's "7 of the 8": enough that one misfiled thing
/// cannot decide, few enough that the eighth is still about the same kind of thing.
pub const NEIGHBOURS: i64 = 8;

/// Below this cosine similarity a neighbour is not a like. Measured 2026-09-28 by
/// `api/tests/placement_calibrate.rs` (leave one out, 36 German items in six boxes and five loose,
/// six English names): at 0.85, 9 right, 0 wrong, 27 abstained in German; 2/0/4 in English.
///
/// Chosen as the floor with the most right answers and at most one wrong one, not as the lowest
/// such floor: the table is not monotonic. A low floor lets the far neighbours in, they split the
/// weight, and the majority fails -- 0.80 has one wrong answer too and only 6 + 2 right. 0.83 is
/// 10 + 1 right with one wrong; 0.84 is 14 + 2 right but two wrong; 0.85 is 9 + 2 right and none
/// wrong. Wrong is the error that costs trust; abstaining costs a tap and hands over to the newest
/// box. Like `find`'s numbers it belongs to `crate::ai::embed::bert::MODEL_ID` and to nothing else.
pub const NEIGHBOUR_FLOOR: f32 = 0.85;

/// A place needs at least this many likes. One is an anecdote.
pub const MIN_LIKES: u32 = 2;

/// ...and strictly more than this share of the weight. Half is a tie.
pub const MAJORITY: f32 = 0.5;

/// One nearest item, reduced to what the vote needs: how near, and where it is.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Neighbour {
    pub score: f32,
    /// Its direct parent -- the innermost box. `None` is the top level.
    pub parent: Option<Uuid>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Vote {
    Box { id: Uuid, likes: u32, of: u32 },
    Top { likes: u32, of: u32 },
    Nothing,
}

/// [`vote_with`] at [`NEIGHBOUR_FLOOR`].
pub fn vote(neighbours: &[Neighbour], matched: FindMatch) -> Vote {
    vote_with(neighbours, matched, NEIGHBOUR_FLOOR)
}

/// Where the likes live, if anywhere clearly.
///
/// Meaning: only neighbours at or above `floor` count, each weighing its similarity. Words: no
/// floor and one vote each -- reciprocal-rank scores are not similarities. The place with the
/// most weight wins if it holds at least [`MIN_LIKES`] and strictly more than [`MAJORITY`] of
/// the weight. `floor` is a parameter only so the calibration can sweep it.
pub fn vote_with(neighbours: &[Neighbour], matched: FindMatch, floor: f32) -> Vote {
    let words = matched == FindMatch::Words;
    let kept: Vec<(Option<Uuid>, f32)> = neighbours
        .iter()
        .take(NEIGHBOURS as usize)
        .filter(|n| words || n.score >= floor)
        .map(|n| (n.parent, if words { 1.0 } else { n.score }))
        .collect();
    if kept.is_empty() {
        return Vote::Nothing;
    }
    let of = kept.len() as u32;
    let total: f32 = kept.iter().map(|(_, w)| w).sum();
    // First seen first: the neighbours arrive nearest first, so on equal weight the place the
    // nearest one named stays in front.
    let mut tally: Vec<(Option<Uuid>, f32, u32)> = Vec::new();
    for (place, weight) in &kept {
        match tally.iter_mut().find(|(p, _, _)| p == place) {
            Some(t) => {
                t.1 += weight;
                t.2 += 1;
            }
            None => tally.push((*place, *weight, 1)),
        }
    }
    let mut best = tally[0];
    for t in &tally[1..] {
        if t.1 > best.1 {
            best = *t;
        }
    }
    let (place, weight, likes) = best;
    if likes < MIN_LIKES || weight <= total * MAJORITY {
        return Vote::Nothing;
    }
    match place {
        Some(id) => Vote::Box { id, likes, of },
        None => Vote::Top { likes, of },
    }
}

/// Where each of these neighbours is, for the ones that may vote: live, of THIS inventory, not
/// a box themselves, and not in a trashed box. A neighbour missing from the map does not vote.
/// `None` in the map is the top level.
pub async fn places(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, Option<Uuid>>> {
    if ids.is_empty() {
        return Ok(HashMap::new());
    }
    let rows = sqlx::query!(
        r#"select i.id as "id!", i.parent_id
             from items i
             left join items p on p.id = i.parent_id
            where i.inventory_id = $1
              and i.id = any($2)
              and i.deleted_at is null
              and (i.parent_id is null or p.deleted_at is null)
              and not exists (select 1 from items c
                               where c.parent_id = i.id and c.deleted_at is null)"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.parent_id)).collect())
}

/// The box created most recently, tie-broken by the one touched most recently (its newest live
/// child's `updated_at`), then by id. A box is an item holding at least one live item, which is
/// why the statement starts from the children: an empty item is never a box here.
///
/// Scoped twice: `c.inventory_id` and `b.inventory_id`. The composite foreign key makes either
/// one sufficient; both are written so the statement reads as scoped without knowing that.
pub async fn newest_box(pool: &PgPool, inventory_id: Uuid) -> AppResult<Option<Uuid>> {
    let id = sqlx::query_scalar!(
        r#"select b.id as "id!"
             from items c
             join items b on b.id = c.parent_id
            where c.inventory_id = $1
              and b.inventory_id = $1
              and c.deleted_at is null
              and b.deleted_at is null
            group by b.id, b.created_at
            order by b.created_at desc, max(c.updated_at) desc, b.id desc
            limit 1"#,
        inventory_id
    )
    .fetch_optional(pool)
    .await?;
    Ok(id)
}

/// A live box of this inventory as the form shows it. `None` for anything else -- the third lock
/// behind the two statements above.
pub async fn describe(
    pool: &PgPool,
    inventory_id: Uuid,
    id: Uuid,
) -> AppResult<Option<PlacementBox>> {
    let row = sqlx::query!(
        r#"select id as "id!", name as "name!", number
             from items_view
            where inventory_id = $1 and id = $2 and deleted_at is null"#,
        inventory_id,
        id
    )
    .fetch_optional(pool)
    .await?;
    let Some(row) = row else {
        return Ok(None);
    };
    let mut paths = retrieve::paths_for(pool, inventory_id, &[row.id]).await?;
    Ok(Some(PlacementBox {
        id: row.id,
        name: row.name,
        number: row.number,
        path: paths.remove(&row.id).unwrap_or_default(),
    }))
}
